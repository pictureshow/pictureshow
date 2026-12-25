/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TrailerChoice
import app.pictureshow.core.detailDiscoveryReads
import app.pictureshow.core.extraLabel
import app.pictureshow.core.moreLikeThis
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.secondBackdropUrl
import app.pictureshow.core.specialFeatureExtras
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trailerChoices
import app.pictureshow.core.trailerThumbnailUrl
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The optional rows under a title (CAT-30..32): trailers, extras and More like this. They load beside the detail read and
 * never hold it up; a failed or empty read simply leaves its row out, as other clients do.
 */
data class DetailDiscoveryState(
    val localTrailers: List<MediaItem> = emptyList(),
    val extras: List<MediaItem> = emptyList(),
    val similar: List<MediaItem> = emptyList(),
    /** CAT-36: the episodes after this one in its season. */
    val following: List<MediaItem> = emptyList()
)

class DetailDiscoveryViewModel(private val account: Account, private val item: MediaItem, private val session: CatalogSession) :
    ViewModel() {
    private val mutableState = MutableStateFlow(DetailDiscoveryState())
    val state = mutableState.asStateFlow()

    init {
        val reads = detailDiscoveryReads(item.type)
        val seriesId = item.seriesId?.takeIf { it.isNotBlank() && item.type == "Episode" }
        val seasonId = item.seasonId?.takeIf(String::isNotBlank)
        if (seriesId != null && seasonId != null) {
            viewModelScope.launch {
                val read = session.call(account) { episodesAfter(account, seriesId, seasonId, item.id, FOLLOWING_EPISODES) }
                val following = (read as? ClientResult.Success)?.value?.items.orEmpty()
                mutableState.update { it.copy(following = following) }
            }
        }
        if (reads.any) {
            viewModelScope.launch {
                val trailers = if (reads.trailers) async { session.call(account) { localTrailers(account, item.id) } } else null
                val extras = if (reads.extras) async { session.call(account) { specialFeatures(account, item.id) } } else null
                val similar = if (reads.similar) async { session.call(account) { similar(account, item.id) } } else null
                val trailerItems = (trailers?.await() as? ClientResult.Success)?.value.orEmpty()
                val extraItems = (extras?.await() as? ClientResult.Success)?.value.orEmpty()
                val similarItems = (similar?.await() as? ClientResult.Success)?.value?.items.orEmpty()
                mutableState.update { it.copy(localTrailers = trailerItems, extras = extraItems, similar = similarItems) }
            }
        }
    }
}

/** One card in a discovery row: what it shows, the line under it, and what selecting it does. */
data class DiscoveryEntry(
    val card: MediaItem,
    val subtitle: String?,
    val trailer: TrailerChoice? = null,
    val play: MediaItem? = null,
    /** Art that isn't the card's own: for an online trailer the title's second backdrop, or "" for its named tint (CAT-30a). */
    val artworkUrl: String? = null
)

data class DiscoveryRow(val key: String, val title: String, val wide: Boolean, val entries: List<DiscoveryEntry>)

internal val DISCOVERY_SECTIONS = setOf("season", "trailers", "extras", "similar")

private const val FOLLOWING_EPISODES = 20

private const val TRAILER_PICTURE_WIDTH = 640

/**
 * CAT-36: an episode's page leads on to its show and to the episodes after it. The show's card comes first and needs no
 * read of its own, so the row is there with the page and the episodes join it on the right, moving nothing.
 */
internal fun moreFromSeason(episode: MediaItem, following: List<MediaItem>): DiscoveryRow? {
    val seriesId = episode.seriesId?.takeIf { it.isNotBlank() && episode.type == "Episode" } ?: return null
    val series = MediaItem(
        id = seriesId,
        name = episode.seriesName?.takeIf(String::isNotBlank) ?: trIn("a television show", "Show"),
        type = "Series",
        // Without a wide picture of the show, its poster stands in, cropped.
        imageTags = listOfNotNull(episode.seriesPrimaryImageTag?.takeIf(String::isNotBlank)?.let { "Primary" to it }).toMap(),
        parentBackdropItemId = episode.parentBackdropItemId?.takeIf { it == seriesId },
        parentBackdropImageTags = episode.parentBackdropImageTags.takeIf { episode.parentBackdropItemId == seriesId }.orEmpty()
    )
    val title = when (val season = episode.parentIndexNumber) {
        null -> tr("More from this show")
        // For translators: a heading over more special episodes of a show, those outside its seasons.
        0 -> tr("More specials")
        // For translators: {season} is a year, for a show whose seasons are years.
        else -> if (season >= 1900) tr("More from {season}", "season" to season) else tr("More from Season {n}", "n" to season)
    }
    val show = DiscoveryEntry(series, tr("All episodes"))
    return DiscoveryRow("season", title, true, listOf(show) + following.map { DiscoveryEntry(it, null) })
}

/** A video with no art of its own borrows the title's backdrop, so a trailer or extra never shows an empty card. */
private fun MediaItem.withTitleArt(title: MediaItem): MediaItem =
    if (imageTags["Thumb"].isNullOrBlank() && imageTags["Primary"].isNullOrBlank() && backdropImageTags.isEmpty()) {
        copy(parentBackdropItemId = title.id, parentBackdropImageTags = title.backdropImageTags)
    } else {
        this
    }

private fun trailerSource(choice: TrailerChoice): String = when {
    choice.item != null -> listOf(tr("Trailer"), runtimeLabel(choice.item?.runTimeTicks)).filter(String::isNotBlank).joinToString(" · ")
    choice.youTubeId != null -> "YouTube"
    // For translators: where a trailer is: on the internet, not on the server.
    else -> choice.url?.let { runCatching { it.toUri().host?.removePrefix("www.") }.getOrNull() } ?: tr("Online")
}

fun discoveryRows(title: MediaItem?, state: DetailDiscoveryState, server: Server): List<DiscoveryRow> {
    if (title == null) return emptyList()
    val reads = detailDiscoveryReads(title.type)
    return buildList {
        moreFromSeason(title, state.following)?.let(::add)
        if (reads.trailers) {
            val choices = trailerChoices(state.localTrailers, title.remoteTrailers)
            if (choices.isNotEmpty()) {
                add(
                    DiscoveryRow(
                        "trailers",
                        if (choices.size == 1) tr("Trailer") else tr("Trailers"),
                        true,
                        choices.map { choice ->
                            // CAT-30a: a trailer on the server shows its own picture. An online one asks nobody else for one: it
                            // shows the title's second backdrop, never the first, which is behind the page, or its named tint.
                            val card = choice.item ?: MediaItem(id = choice.key, name = choice.title, type = "Trailer")
                            val art = if (choice.item != null) {
                                null
                            } else {
                                choice.url?.let(::trailerThumbnailUrl) ?: secondBackdropUrl(server, title, TRAILER_PICTURE_WIDTH).orEmpty()
                            }
                            DiscoveryEntry(card, trailerSource(choice), trailer = choice, play = choice.item, artworkUrl = art)
                        }
                    )
                )
            }
        }
        val extras = specialFeatureExtras(state.extras)
        if (reads.extras && extras.isNotEmpty()) {
            add(
                DiscoveryRow(
                    "extras",
                    // For translators: a heading: deleted scenes, interviews and other videos that come with a film.
                    tr("Extras"),
                    true,
                    extras.map { extra ->
                        val line = listOfNotNull(extraLabel(extra.extraType), runtimeLabel(extra.runTimeTicks).takeIf(String::isNotBlank))
                        DiscoveryEntry(extra.withTitleArt(title), line.joinToString(" · "), play = extra)
                    }
                )
            )
        }
        val similar = moreLikeThis(title, state.similar)
        if (reads.similar && similar.isNotEmpty()) {
            add(DiscoveryRow("similar", tr("More like this"), false, similar.map { DiscoveryEntry(it, null) }))
        }
    }
}

/**
 * Opens a remote trailer in another app: YouTube's own app first when the address is a YouTube video (the TV app, then the
 * phone app), then whatever handles the address. Says so when nothing on the device can.
 */
fun openRemoteTrailer(context: Context, choice: TrailerChoice) {
    val url = choice.url ?: return
    val attempts = buildList {
        choice.youTubeId?.let { id ->
            val watch = "https://www.youtube.com/watch?v=$id".toUri()
            add(Intent(Intent.ACTION_VIEW, watch).setPackage("com.google.android.youtube.tv"))
            add(Intent(Intent.ACTION_VIEW, watch).setPackage("com.amazon.firetv.youtube"))
            add(Intent(Intent.ACTION_VIEW, watch).setPackage("com.google.android.youtube"))
            add(Intent(Intent.ACTION_VIEW, "vnd.youtube:$id".toUri()))
        }
        add(Intent(Intent.ACTION_VIEW, url.toUri()))
    }
    for (intent in attempts) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    val help = if (choice.youTubeId != null) {
        tr("This trailer is online. Install YouTube on this device to watch it.")
    } else {
        tr("This trailer is online. Install a web browser on this device to watch it.")
    }
    Toast.makeText(context, help, Toast.LENGTH_LONG).show()
}

/**
 * What choosing a discovery card does: a local trailer or an extra plays from its start (an extra resumes where the viewer
 * left it), a remote trailer opens in another app, and a More like this title opens its own page.
 */
internal fun openDiscovery(context: Context, entry: DiscoveryEntry, navigate: (String) -> Unit, open: (MediaItem) -> Unit) {
    val play = entry.play
    when {
        play != null -> navigate(playerRoute(play, resume = entry.trailer == null && resumesOnPress(play)))
        entry.trailer != null -> openRemoteTrailer(context, entry.trailer)
        else -> open(entry.card)
    }
}
