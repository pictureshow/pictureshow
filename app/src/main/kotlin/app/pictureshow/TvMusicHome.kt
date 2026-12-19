/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import coil3.compose.AsyncImage

/*
 * MUS-14: the song that is playing or paused stands on Home as a card in its first row, second in line, so the place the
 * remote starts on and the order of what was watched stay as they were.
 */

/** One id whatever the song: the card stays itself, and keeps the remote, when the next song starts. */
internal const val HOME_MUSIC_ID = "music:now"
private const val HOME_MUSIC_ROW = "music"
private const val HOME_MUSIC_PLACE = 1

internal data class HomeMusic(
    /** Stands in the row and carries the artist's photo to the hero, which reads it as any title's backdrop. */
    val item: MediaItem,
    val track: MusicTrack,
    val photo: MusicPhoto,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val onOpen: () -> Unit,
    val onPutAway: () -> Unit
) {
    val place: String get() = listOfNotNull(
        if (playing) "Playing now" else "Paused at ${formatMusicTime(positionMs)}",
        track.album?.takeIf(String::isNotBlank)?.let { "on $it" }
    ).joinToString(" ")
    val fraction: Float? get() = (positionMs.toFloat() / durationMs).takeIf { !playing && durationMs > 0 }?.coerceIn(0f, 1f)
}

/** The music Home shows, or null. Nothing here ticks: while a song plays, the card says so and Home stays still. */
@Composable
internal fun rememberHomeMusic(host: MusicHost, onNow: () -> Unit): HomeMusic? {
    val ui by host.state.collectAsStateWithLifecycle()
    val row = ui.current?.takeIf { !ui.putAway } ?: return null
    val track = row.track
    val photo = rememberMusicPhoto(ui.account, remember(track) { track.photoSource() })
    val playing = ui.outputActive && ui.queue?.paused == false
    return remember(row, photo, playing, ui.queue?.positionTicks, ui.outputActive) {
        val backdrop = (photo as? MusicPhoto.Artist)?.ref
        HomeMusic(
            MediaItem(
                id = HOME_MUSIC_ID,
                name = track.title,
                type = "Audio",
                album = track.album,
                parentBackdropItemId = backdrop?.itemId,
                parentBackdropImageTags = listOfNotNull(backdrop?.tag)
            ),
            track,
            photo,
            playing,
            host.positionMs(),
            host.durationMs() ?: track.durationTicks?.div(10_000) ?: 0L,
            onOpen = {
                host.play()
                onNow()
            },
            onPutAway = host::putAway
        )
    }
}

/** The row of what's unfinished, which the music joins. */
internal fun List<HomeRow>.musicRow(): HomeRow? = firstOrNull { it.key == "watching" } ?: firstOrNull { it.key == "resume" }

/**
 * The first row with the music in second place. With nothing to continue watching, the music is a row of its own under
 * the first, so nothing the viewer sees first moves.
 */
internal fun List<HomeRow>.withMusic(music: HomeMusic?): List<HomeRow> {
    if (music == null || isEmpty()) return this
    val at = indexOf(musicRow())
    if (at < 0) return take(1) + HomeRow(HOME_MUSIC_ROW, "Continue listening", listOf(music.item), wide = true) + drop(1)
    return toMutableList().apply {
        this[at] = this[at].let { it.copy(items = it.items.take(HOME_MUSIC_PLACE) + music.item + it.items.drop(HOME_MUSIC_PLACE)) }
    }
}

/** The song's card: its cover over a soft copy of itself, as wide as the row's other cards. */
@Composable
internal fun HomeMusicCard(music: HomeMusic, wide: Boolean, modifier: Modifier = Modifier) {
    val focused = remember { mutableStateOf(false) }
    val track = music.track
    val line = listOfNotNull(track.artist?.takeIf(String::isNotBlank), if (music.playing) "playing" else "paused").joinToString(", ")
    Card(
        onClick = music.onOpen,
        onLongClick = music.onPutAway,
        colors = CardDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = CardTitle,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = Color.White
        ),
        scale = CardDefaults.scale(focusedScale = CARD_FOCUS_SCALE, pressedScale = CARD_FOCUS_SCALE),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        modifier = modifier.width(if (wide) 240.dp else 144.dp).onFocusChanged { focused.value = it.isFocused }.semantics {
            contentDescription = "${track.title}, $line"
            onClick(label = if (music.playing) "Open the player" else "Play", action = null)
            onLongClick(label = "Remove from Home", action = null)
            customActions = listOf(
                CustomAccessibilityAction("Remove from Home") {
                    music.onPutAway()
                    true
                }
            )
        }
    ) {
        Column(Modifier.clearAndSetSemantics {}) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 2f / 3f).clip(CardArtShape).background(Color(0xFF262D3D))
                    .then(if (focused.value) Modifier.border(CardRingWidth, Color.White, CardArtShape) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                val context = LocalContext.current
                track.artUrl?.let { url ->
                    AsyncImage(remember(url) { softCover(context, url) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(MusicInk.copy(alpha = .3f)))
                }
                MusicCover(track.artUrl, track.album ?: track.title, if (wide) 112.dp else 116.dp, seed = track.albumId ?: track.title)
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(8.dp).size(28.dp).background(Color(0xD910131C), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (music.playing) {
                        MusicBars(true, Color.White, size = 16.dp)
                    } else {
                        Icon(tvIcon("play"), null, Modifier.size(16.dp), tint = Color.White)
                    }
                }
                music.fraction?.let { CardProgress(it) }
            }
            Column(Modifier.padding(start = 2.dp, end = 2.dp, top = CardTitleGap), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ShelfCardTitle(track.title, focused)
                Text(line, style = MaterialTheme.typography.bodySmall, color = CatalogMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BoxScope.CardProgress(fraction: Float) {
    Box(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = CardBadgeInset, end = 44.dp, bottom = CardBadgeInset)
            .height(CardProgressHeight).background(BadgeScrim, RoundedCornerShape(50))
    ) { Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(AccentMark, RoundedCornerShape(50))) }
}

/** The hero's words for the song. */
@Composable
internal fun HomeMusicHero(music: HomeMusic, fade: Float, compact: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.testTag("home:hero:music"), verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 5.dp)) {
        Text(
            music.track.title,
            style = MusicType.title(music.track.title, if (compact) 26.sp else 36.sp),
            color = Color.White.copy(alpha = fade),
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis
        )
        music.track.artist?.takeIf(String::isNotBlank)?.let {
            Text(it, style = MusicType.song, color = Color.White.copy(alpha = fade), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!compact) {
            Text(music.place, style = MusicType.facts, color = MusicSoft.copy(alpha = fade), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Hold OK to remove it from Home", style = MusicType.facts, color = MusicSoft.copy(alpha = fade), maxLines = 1)
        }
    }
}

/** Behind the hero when the artist has no photo: the cover, softened, melting into the page as any backdrop does. */
@Composable
internal fun HomeMusicWash(music: HomeMusic, account: Account, fade: () -> Float, modifier: Modifier) {
    val cover = music.photo as? MusicPhoto.Cover ?: return
    Box(modifier) {
        MusicPhotoImage(cover, account, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0f to CatalogBackground, .35f to CatalogBackground.copy(alpha = .7f), 1f to Color.Transparent)
            )
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.3f to Color.Transparent, 1f to CatalogBackground)))
        Box(Modifier.fillMaxSize().background(CatalogBackground.copy(alpha = (1f - fade()).coerceIn(0f, 1f))))
    }
}
