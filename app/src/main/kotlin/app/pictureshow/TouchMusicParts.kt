/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cardImage
import app.pictureshow.core.imageUrl
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.trackArtistLine
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import coil3.compose.AsyncImage

/** The music screens' own marks, drawn like the app's other line icons. Anything else comes from those. */
internal fun musicIcon(kind: String): ImageVector {
    if (kind !in setOf("repeat", "repeat-one", "queue", "filter", "more", "drag", "note", "chevron-up")) {
        return when (kind) {
            "shuffle", "person", "lyrics" -> tvIcon(kind)
            "search" -> touchNavIcon(kind)
            else -> touchActionIcon(kind)
        }
    }
    if (kind == "note") return tvIcon("music")
    return ImageVector.Builder("music-$kind", 24.dp, 24.dp, 24f, 24f).apply {
        if (kind == "more") {
            path(fill = SolidColor(Color.White)) {
                for (y in listOf(5f, 12f, 19f)) {
                    moveTo(10.2f, y)
                    arcTo(1.8f, 1.8f, 0f, true, true, 13.8f, y)
                    arcTo(1.8f, 1.8f, 0f, true, true, 10.2f, y)
                    close()
                }
            }
            return@apply
        }
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            when (kind) {
                "repeat", "repeat-one" -> {
                    moveTo(4f, 11f)
                    lineTo(4f, 7f)
                    lineTo(19f, 7f)
                    moveTo(16f, 4f)
                    lineTo(19f, 7f)
                    lineTo(16f, 10f)
                    moveTo(20f, 13f)
                    lineTo(20f, 17f)
                    lineTo(5f, 17f)
                    moveTo(8f, 14f)
                    lineTo(5f, 17f)
                    lineTo(8f, 20f)
                    if (kind == "repeat-one") {
                        moveTo(11f, 11f)
                        lineTo(12.3f, 10.2f)
                        lineTo(12.3f, 13.9f)
                    }
                }
                "queue" -> {
                    moveTo(3f, 6f)
                    lineTo(14f, 6f)
                    moveTo(3f, 11f)
                    lineTo(14f, 11f)
                    moveTo(3f, 16f)
                    lineTo(9f, 16f)
                    moveTo(18f, 16f)
                    lineTo(18f, 6f)
                    lineTo(21.5f, 6f)
                    moveTo(13f, 16.5f)
                    arcTo(2.5f, 2.5f, 0f, true, true, 18f, 16.5f)
                    arcTo(2.5f, 2.5f, 0f, true, true, 13f, 16.5f)
                }
                "filter" -> {
                    moveTo(4f, 7f)
                    lineTo(20f, 7f)
                    moveTo(7f, 12f)
                    lineTo(17f, 12f)
                    moveTo(10f, 17f)
                    lineTo(14f, 17f)
                }
                "chevron-up" -> {
                    moveTo(6f, 15f)
                    lineTo(12f, 9f)
                    lineTo(18f, 15f)
                }
                "drag" -> {
                    moveTo(4f, 9.5f)
                    lineTo(20f, 9.5f)
                    moveTo(4f, 14.5f)
                    lineTo(20f, 14.5f)
                }
            }
        }
    }.build()
}

/** An icon with its words kept for a screen reader, in a full-size touch target. */
@Composable
internal fun MusicIconButton(
    icon: String,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    target: Dp = 48.dp,
    enabled: Boolean = true,
    on: Boolean = false,
    /** Said after the label, for a control that is in a state: "On", "All songs". */
    state: String? = null,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(target).semantics { state?.let { stateDescription = it } }
    ) {
        val tint = if (on) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
        Icon(remember(icon) { musicIcon(icon) }, label, Modifier.size(size), tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

/**
 * A cover at any size: the server's small color picture while it loads, and for an album with none, its name on a color
 * of its own, so two missing covers still look like two albums. [label] is null where the name is already beside it.
 */
@Composable
internal fun MusicCover(
    url: String?,
    seed: String,
    label: String?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    hash: String? = null,
    missing: String = "note"
) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.clip(shape).clearAndSetSemantics {}) {
        if (url == null || failed) {
            MissingCover(seed, label, missing)
        } else {
            val blur = rememberBlurHash(hash, 16, 16)
            if (blur != null) {
                androidx.compose.foundation.Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
            }
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun MissingCover(seed: String, label: String?, icon: String) {
    BoxWithConstraints(Modifier.fillMaxSize().background(remember(seed) { missingCoverColor(seed) })) {
        if (label == null || maxWidth < 72.dp) {
            Icon(
                remember(icon) { musicIcon(icon) },
                null,
                Modifier.align(Alignment.Center).size(maxWidth * 0.45f),
                tint = DarkLook.second
            )
        } else {
            // Printed on the cover, so it is sized to the cover and not to the viewer's text: the name itself is beside it.
            val size = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth * 0.115f).coerceAtMost(22.dp).toSp() }
            Text(
                label,
                Modifier.align(Alignment.BottomStart).padding(maxWidth * 0.08f),
                color = DarkLook.text,
                fontSize = size,
                lineHeight = size * 1.2f,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Deep enough for white words at 4.5 to 1 in every hue. */
private fun missingCoverColor(seed: String): Color =
    Color.hsl(((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat(), saturation = 0.38f, lightness = 0.30f)

@Composable
internal fun MusicItemCover(
    item: MediaItem,
    account: Account,
    modifier: Modifier = Modifier,
    label: String? = null,
    shape: Shape = MaterialTheme.shapes.small,
    missing: String = "note"
) {
    val url = remember(item, account.server) { imageUrl(account.server, item, MUSIC_COVER_PIXELS) }
    val hash = remember(item) { cardImage(item, wide = false)?.let { app.pictureshow.core.blurHashFor(item, it) } }
    MusicCover(url, item.albumId ?: item.id, label, modifier, shape, hash, missing)
}

/** Three bars where the playing song's number was. They move only while it sounds. */
@Composable
internal fun MusicPlayingBars(moving: Boolean, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.tertiary) {
    val still = listOf(0.45f, 1f, 0.65f)
    val heights = if (moving) {
        val beat = rememberInfiniteTransition(label = "bars")
        listOf(520, 410, 630).map { millis ->
            beat.animateFloat(0.3f, 1f, infiniteRepeatable(tween(millis, easing = LinearEasing), RepeatMode.Reverse), label = "bar")
        }
    } else {
        null
    }
    Box(
        modifier.size(18.dp).drawBehind {
            val width = size.width / 5f
            repeat(3) { at ->
                val height = size.height * (heights?.get(at)?.value ?: still[at])
                drawRect(color, Offset(width * 2 * at, size.height - height), Size(width, height))
            }
        }
    )
}

/**
 * One song. A tap plays it, its menu holds the rest, and a screen reader gets the menu as named actions. The song that
 * is playing is lit wherever it is listed.
 */
@Composable
internal fun TouchMusicSongRow(
    item: MediaItem,
    /** The page's own artist, so each row names one only when it differs; null in a mixed list, which names them all. */
    pageArtist: String?,
    account: Account,
    host: MusicHost,
    onPlay: () -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    modifier: Modifier = Modifier,
    onFavorite: (() -> Unit)? = null,
    /** Empty in a mixed list, where the cover stands in its place and also tells songs apart. */
    number: String = item.indexNumber?.toString().orEmpty(),
    inAlbum: Boolean = false,
    /** Replaces the time and the menu while a playlist is being edited. */
    edits: List<MusicRowEdit> = emptyList()
) {
    val available = trackIsAvailable(item)
    val ui by host.state.collectAsState()
    val current = ui.current?.track?.id == item.id
    var picking by rememberSaveable { mutableStateOf(false) }
    val track = remember(item) { account.musicTrack(item) }
    val actions = buildList {
        if (available) {
            add(MusicPageAction(tr("Play next"), "music:song:next", true) { host.playNext(account, listOf(track)) })
            add(MusicPageAction(tr("Add to queue"), "music:song:queue", true) { host.append(account, listOf(track)) })
            add(MusicPageAction(tr("Add to playlist"), "music:song:playlist", true) { picking = true })
            onFavorite?.let {
                val label = if (item.userData.isFavorite) tr("Remove from favorites") else tr("Add to favorites")
                add(MusicPageAction(label, "music:song:favorite", true, it))
            }
        }
        item.albumId?.takeIf { !inAlbum }?.let {
            add(MusicPageAction(tr("Go to album"), "music:song:album", true) { onOpen(albumOf(item, it), null) })
        }
        item.artistItems.firstOrNull()?.takeIf { it.id.isNotBlank() }?.let { artist ->
            add(
                MusicPageAction(tr("Go to artist"), "music:song:artist", true) {
                    onOpen(MediaItem(id = artist.id, name = artist.name, type = "MusicArtist"), ArtistRole.ARTIST)
                }
            )
        }
    }
    val lit = MaterialTheme.colorScheme.tertiary
    Row(
        modifier.fillMaxWidth().background(if (current) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .heightIn(min = 56.dp)
            .clickable(enabled = available, onClickLabel = tr("Play"), onClick = onPlay)
            .testTag("music:track:${item.playlistItemId ?: item.id}").semantics {
                customActions = (actions.map { it.label to it.run } + edits.map { it.label to it.run }).map { (name, run) ->
                    CustomAccessibilityAction(name) {
                        run()
                        true
                    }
                }
                if (!available) stateDescription = tr("Not available")
                if (current) stateDescription = if (ui.sounding) tr("Playing") else tr("Paused")
            }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (number.isBlank()) {
            Box(Modifier.padding(end = 14.dp), contentAlignment = Alignment.Center) {
                MusicItemCover(item, account, Modifier.size(44.dp).testTag("music:art:${item.id}"))
                if (current) {
                    Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(PlayerLook.shade.copy(alpha = 0.6f)))
                    MusicPlayingBars(ui.sounding)
                }
            }
        } else {
            Box(Modifier.widthIn(min = 26.dp).padding(end = 12.dp), contentAlignment = Alignment.Center) {
                if (current) {
                    MusicPlayingBars(ui.sounding)
                } else {
                    Text(number, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                item.name,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    current -> lit
                    available -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            val line = listOfNotNull(trackArtistLine(item, pageArtist), if (available) null else tr("Not available")).joinToString(", ")
            if (line.isNotBlank()) {
                Text(
                    line,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (edits.isNotEmpty()) {
            edits.forEach { edit ->
                MusicIconButton(
                    edit.icon,
                    edit.label,
                    Modifier.testTag("music:edit:${edit.name}:${item.playlistItemId}"),
                    size = 20.dp,
                    enabled = edit.enabled,
                    onClick = edit.run
                )
            }
        } else {
            item.runTimeTicks?.takeIf { it > 0 }?.let {
                Text(
                    formatMusicTime(it / 10_000),
                    Modifier.padding(start = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End
                )
            }
            MusicMenuButton(
                tr("More for {name}", "name" to item.name),
                Modifier.testTag("music:menu:${item.id}"),
                enabled = actions.isNotEmpty()
            ) { actions }
        }
    }
    if (picking) TouchPlaylistPicker(account, listOf(item.id)) { picking = false }
}

internal data class MusicRowEdit(val name: String, val label: String, val icon: String, val enabled: Boolean, val run: () -> Unit)

internal fun albumOf(item: MediaItem, album: String) = MediaItem(
    id = album,
    name = item.album.orEmpty(),
    type = "MusicAlbum",
    albumArtist = item.albumArtist,
    albumArtists = item.albumArtists,
    imageTags = item.albumPrimaryImageTag?.let { mapOf("Primary" to it) }.orEmpty(),
    imageBlurHashes = item.imageBlurHashes
)

/** Three dots and what they open. */
@Composable
internal fun MusicMenuButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disc: Boolean = false,
    fade: () -> Float = { 1f },
    actions: () -> List<MusicPageAction>
) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (disc) {
            MusicDiscButton("more", label, modifier, fade = fade) { open = true }
        } else {
            IconButton(onClick = { open = true }, enabled = enabled, modifier = modifier.size(48.dp)) {
                Icon(remember { musicIcon("more") }, label, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = MaterialTheme.shapes.medium) {
            actions().forEach { action ->
                DropdownMenuItem(text = { Text(action.label) }, enabled = action.enabled, onClick = {
                    open = false
                    action.run()
                }, modifier = Modifier.heightIn(min = 48.dp).testTag(action.tag))
            }
        }
    }
}

/** A control over a photo, on its own dark disc so it reads against any picture. [fade] takes the disc away once the page is under it. */
@Composable
internal fun MusicDiscButton(
    icon: String,
    label: String,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    fade: () -> Float = { 1f },
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp).drawBehind { drawCircle(PlayerLook.shade.copy(alpha = 0.48f * fade())) }
    ) {
        Icon(
            remember(icon) { musicIcon(icon) },
            label,
            Modifier.size(24.dp),
            tint = if (on) MaterialTheme.colorScheme.tertiary else DarkLook.text
        )
    }
}

/** A title that keeps to the screen: the longer it is, the smaller it starts. */
internal fun musicTitleSize(title: String, largest: Int) = when {
    title.length <= 18 -> largest
    title.length <= 36 -> largest - 5
    title.length <= 80 -> largest - 10
    else -> largest - 14
}.coerceAtLeast(16).sp

/** A song title is never drawn smaller than this, in sp, to keep a word whole; the album's line under it is this size. */
internal const val MUSIC_TITLE_SMALLEST = 14f

/**
 * The parts of [title] a line can't break inside. Chinese, Japanese, Korean, Thai and their like break between letters by
 * themselves, so a word of those is left out, however long.
 */
internal fun unbrokenWords(title: String): List<String> = title.split(Regex("[\\s\u3000\u200B]+|(?<=[-/])"))
    .filter { word -> word.isNotEmpty() && word.none { breaksAnywhere(Character.UnicodeBlock.of(it)) } }

private fun breaksAnywhere(block: Character.UnicodeBlock?) = block in BREAKS_ANYWHERE

private val BREAKS_ANYWHERE = setOf(
    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A,
    Character.UnicodeBlock.HIGH_SURROGATES,
    Character.UnicodeBlock.HIRAGANA,
    Character.UnicodeBlock.KATAKANA,
    Character.UnicodeBlock.HANGUL_SYLLABLES,
    Character.UnicodeBlock.THAI,
    Character.UnicodeBlock.LAO,
    Character.UnicodeBlock.KHMER,
    Character.UnicodeBlock.MYANMAR
)
