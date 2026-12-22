/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.view.accessibility.CaptioningManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.PlaybackExtrasClient
import app.pictureshow.core.UserConfigurationClient
import app.pictureshow.core.isMissing
import app.pictureshow.core.mediaBadges
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackEngineContext
import app.pictureshow.core.playback.PlaybackEngineRule
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.trackLanguage
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Rows a sheet shows without scrolling on the smallest phone and on a TV. */
private const val CHOICE_ROWS_IN_VIEW = 5

internal val PLAY_CHOICE_TYPES = setOf("Movie", "Episode", "Video")

/** One heading of the sheet and its rows; the pair is the row's key and its words. */
internal data class PlayChoiceGroup(val title: String, val tag: String, val rows: List<Pair<String, String>>, val selected: String?)

/** What Play will open on a title's page, and everything it could open instead (PLAY-65). */
internal class PlayChoiceState(
    val current: PlayChoice,
    val sources: List<MediaSourceInfo>,
    /** The chosen version's own place, once read; null leaves the page's. */
    val version: ItemUserData?,
    languages: PlayerTrackLanguages,
    private val onChoose: (PlayChoice) -> Unit
) {
    private val source = sources.first { it.id == current.sourceId }
    val line = PlayChoices.line(current, sources, ::trackLanguage)
    val groups: List<PlayChoiceGroup> = buildList {
        if (sources.size > 1) {
            add(PlayChoiceGroup("Version", "version", sources.map { it.id.orEmpty() to versionLabel(it) }, current.sourceId))
        }
        val menus = preparePlayerTrackMenus(source.mediaStreams, preferredLanguages = languages.subtitles, audioLanguages = languages.audio)
        fun rows(menu: PlayerTrackMenu) = menu.choices.map { (index, label) -> index.toString() to label }
        if (menus.audio.choices.size > 1) add(PlayChoiceGroup("Audio", "audio", rows(menus.audio), current.audioIndex?.toString()))
        if (menus.subtitles.choices.isNotEmpty()) {
            add(PlayChoiceGroup("Subtitles", "subtitles", rows(menus.subtitles), (current.subtitleIndex ?: -1).toString()))
        }
    }

    /** The list the sheet opens at. */
    val leading get() = groups.firstOrNull { it.tag == "audio" } ?: groups.last()

    /**
     * Where the sheet opens in a list of headings and rows: at the top while the chosen audio is near it, else a couple of
     * rows above that one.
     */
    val opensAt: Int
        get() {
            var index = 0
            groups.forEach { group ->
                val chosen = index + 1 + group.rows.indexOfFirst { it.first == group.selected }.coerceAtLeast(0)
                if (group === leading) return if (chosen > CHOICE_ROWS_IN_VIEW) chosen - 2 else 0
                index += 1 + group.rows.size
            }
            return 0
        }

    /** One pick saves all three as the page shows them, so what the line says is what opens. */
    fun choose(group: PlayChoiceGroup, key: String) {
        val next = when (group.tag) {
            "version" -> PlayChoices.onVersion(current, source, sources.first { it.id == key }, Locale.getDefault().language)
            "audio" -> PlayChoices.of(source, key.toInt(), current.subtitleIndex)
            else -> PlayChoices.of(source, current.audioIndex, key.toInt())
        }
        if (next != current) onChoose(next)
    }

    /** The page as the chosen version sees it: its facts, and its own resume point where the server keeps one. */
    fun applied(screen: CatalogDetailState): CatalogDetailState {
        val item = screen.item ?: return screen
        val opening = source.copy(defaultAudioStreamIndex = current.audioIndex, defaultSubtitleStreamIndex = current.subtitleIndex)
        val facts = item.copy(mediaSources = listOf(opening) + (item.mediaSources - source))
        val place = version?.takeUnless { screen.playbackPending }
            ?.let { item.userData.copy(playbackPositionTicks = PlayChoices.position(item.userData, it), playedPercentage = null) }
        return screen.copy(item = if (place == null) facts else facts.copy(userData = place))
    }

    private fun versionLabel(source: MediaSourceInfo): String {
        val name = PlayChoices.versionName(source, sources) ?: "Version ${sources.indexOf(source) + 1}"
        val size = source.size?.takeIf { it > 0 }?.let { String.format(Locale.getDefault(), "%.1f GB", it / 1_000_000_000.0) }
        return (listOf(name) + (mediaBadges(source) - name) + listOfNotNull(size)).joinToString(" · ")
    }
}

/**
 * Null while there is nothing to choose, or nothing known yet. The usual pick is worked out the way the player will: the
 * series' last choice for an episode, the system's captions, and with several versions the server's own answer for this device.
 */
@Composable
internal fun rememberPlayChoice(account: Account, screen: CatalogDetailState, catalog: CatalogSession, local: Boolean): PlayChoiceState? {
    val item = screen.item?.takeIf { it.type in PLAY_CHOICE_TYPES && !it.isMissing && !local && PlayChoices.offered(it.mediaSources) }
    val http: HttpClient = koinInject()
    val identities: DeviceIdentityStore = koinInject()
    val preferences: PlaybackPreferencesStore = koinInject()
    val store = preferences.choices
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sources = item?.mediaSources.orEmpty()
    // A return from the player may have moved this version's place, or the series' last choice.
    var visit by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            visit++
            awaitCancellation()
        }
    }
    val savedFlow = remember(account.key, item?.id) { store.choice(account, item?.id.orEmpty()).map { SavedChoice(it) } }
    val saved by androidx.compose.runtime.produceState<SavedChoice?>(null, savedFlow) { savedFlow.collect { value = it } }
    var usual by remember(account.key, item?.id, sources) { mutableStateOf<PlayChoice?>(null) }
    var languages by remember(account.key) { mutableStateOf(PlayerTrackLanguages.of(null, null)) }
    LaunchedEffect(account.key, item?.id, sources, visit) {
        val shown = item ?: return@LaunchedEffect
        val identity = ClientIdentity(
            deviceDisplayName(context),
            account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
            BuildConfig.VERSION_NAME
        )
        usualChoice(context, http, identity, account, shown, preferences) { languages = it }?.let { usual = it }
    }
    val chosen = saved?.choice?.let { PlayChoices.resolve(it, sources) }
    val current = when {
        item == null || saved == null -> null
        chosen != null -> {
            // A kind of track the file no longer has goes back to that file's own.
            val own = PlayChoices.usual(sources.first { it.id == chosen.sourceId }, Locale.getDefault().language)
            PlayChoices.of(
                sources.first { it.id == chosen.sourceId },
                chosen.audioIndex ?: own.audioIndex,
                chosen.subtitleIndex ?: own.subtitleIndex
            )
        }
        else -> usual?.takeIf { pick -> sources.any { it.id == pick.sourceId } }
    }
    var version by remember(item?.id, current?.sourceId) { mutableStateOf<ItemUserData?>(null) }
    LaunchedEffect(item?.id, current?.sourceId, item?.userData, screen.playbackPending, visit) {
        val id = current?.sourceId?.takeIf { it != item?.id } ?: return@LaunchedEffect
        (catalog.call(account) { this.item(account, id) } as? ClientResult.Success)?.value?.let { version = it.userData }
    }
    val plain by rememberUpdatedState(usual)
    return if (item == null || current == null) {
        null
    } else {
        remember(current, sources, version, languages) {
            PlayChoiceState(current, sources, version, languages) { next ->
                scope.launch { store.save(account, item.id, next.takeIf { it != plain }) }
            }
        }
    }
}

/** Told apart from a choice that hasn't been read yet. */
private class SavedChoice(val choice: PlayChoice?)

private suspend fun usualChoice(
    context: Context,
    http: HttpClient,
    identity: ClientIdentity,
    account: Account,
    item: MediaItem,
    store: PlaybackPreferencesStore,
    /** The viewer's own languages lead each list, as in the player (PLAY-32). */
    onLanguages: (PlayerTrackLanguages) -> Unit
): PlayChoice? = coroutineScope {
    val device = Locale.getDefault()
    val captions = (context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager)?.isEnabled == true
    val configuration = async {
        (UserConfigurationClient(http, identity).configuration(account) as? ClientResult.Success)?.value
    }
    val recent = item.seriesId?.takeIf { it.isNotBlank() && item.type == "Episode" }
        ?.let { series -> async { PlaybackExtrasClient(http, identity).recentlyPlayedEpisodes(account, series) } }
    val captionLanguage = if (captions) captionSubtitleLanguage(true, configuration.await(), device.toLanguageTag()) else null
    val source = if (item.mediaSources.size > 1) {
        opensWith(context, http, identity, account, item, store) ?: item.mediaSources.first()
    } else {
        item.mediaSources.first()
    }
    val usual = PlayChoices.usual(source, device.language)
    val carried = recent?.let {
        seriesTrackCarry(item.id, it, configuration, source, usual.audioIndex ?: -1, usual.subtitleIndex ?: -1, log = {})
    }
    val subtitle = carried?.subtitleIndex ?: usual.subtitleIndex
    // The player's order: a carried choice first, then the system's captions where the server left subtitles empty (PLAY-10).
    val filled = captionLanguage?.takeIf { subtitle == null || subtitle == -1 }
        ?.takeIf { carried?.subtitleIndex == null || carried.subtitleComputed }
        ?.let { captionSubtitleIndex(source, it) }
    configuration.await()?.let {
        onLanguages(PlayerTrackLanguages.of(it.subtitleLanguage.takeIf(String::isNotBlank), it.audioLanguage.takeIf(String::isNotBlank)))
    }
    PlayChoices.of(source, carried?.audioIndex ?: usual.audioIndex, filled ?: subtitle)
}

/** With several versions the server picks by what this device can play, so it is asked, as Play itself will ask. */
internal suspend fun opensWith(
    context: Context,
    http: HttpClient,
    identity: ClientIdentity,
    account: Account,
    item: MediaItem,
    store: PlaybackPreferencesStore
): MediaSourceInfo? = try {
    val network = playbackNetwork(context, account.server.url)
    val settings = store.read()
    val capabilities = DeviceCapabilityProbe(context, settings.deviceSettings(network)).use { it.capture().capabilities }
    val engine = PlaybackEngineRule.first(PlaybackEngineContext(settings.tuning.engine, MpvAvailability.available))
    val answer = PlaybackClient(http, identity).prepare(account, item.id, capabilities, PlaybackRequest(engine = engine))
    val opened = ((answer as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision?.mediaSourceId
    item.mediaSources.firstOrNull { it.id == opened }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
