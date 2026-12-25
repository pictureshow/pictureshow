/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.pictureshow.core.playback.Ticks
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.ui.LocalLook

private val ROW_SPACE = 6.dp

/**
 * What plays after this song, and under it what played. The mouse drags a song to its place; the keyboard has arrows for it on
 * the row it is on. What is dragged moves only on screen until it is let go, so the queue changes once.
 */
@Composable
internal fun UpNextList(c: DesktopController, ui: DesktopMusicUi, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val real = ui.upNext
    var shown by remember { mutableStateOf(real) }
    var held by remember { mutableStateOf<String?>(null) }
    var pull by remember { mutableFloatStateOf(0f) }
    // A song that starts meanwhile, or a phone that adds one, ends the drag: the list under the mouse is no longer the one it began on.
    LaunchedEffect(real.map { it.entry }) { shown = real; held = null; pull = 0f }
    val order = ui.queue?.order.orEmpty()
    DisposableEffect(Unit) { onDispose { c.music.forgetRemoved() } }
    fun drop() {
        val entry = held ?: return
        held = null; pull = 0f
        val place = shown.indexOfFirst { it.entry == entry }
        val first = order.indexOf(real.firstOrNull()?.entry)
        if (place >= 0 && first >= 0 && real.getOrNull(place)?.entry != entry) c.music.move(entry, first + place)
    }
    val space = with(LocalDensity.current) { ROW_SPACE.toPx() }
    fun drag(by: Float) {
        val entry = held ?: return
        pull += by
        val step = (list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == entry }?.size ?: return) + space
        while (true) {
            val at = shown.indexOfFirst { it.entry == entry }
            val to = when { pull > step / 2 -> at + 1; pull < -step / 2 -> at - 1; else -> break }
            if (at < 0 || to !in shown.indices) break
            pull -= step * (to - at)
            // The list otherwise follows its first row to where that went.
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            shown = shown.toMutableList().apply { add(to, removeAt(at)) }
        }
    }
    EdgeScroll(list, held, { pull }) { drag(it) }
    Box(modifier) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 18.dp), state = list, verticalArrangement = Arrangement.spacedBy(ROW_SPACE)) {
            ui.cleared?.let { gone -> item(key = "undo-clear") { ClearedRow(c, gone, Modifier.animateItem()) } }
            if (shown.isEmpty() && ui.cleared == null) item { Text(if (ui.repeat == "all") tr("The queue starts over after this song.") else tr("Nothing after this song."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            // Undo stands where the song was, and goes while another one is carried.
            val gone = ui.removed.takeIf { held == null }
            val split = gone?.place(ui)?.coerceAtMost(shown.size) ?: shown.size
            fun songs(range: IntRange) = itemsIndexed(shown.slice(range), key = { _, it -> it.entry }) { at, row ->
                val index = range.first + at
                val lifted = held == row.entry
                UpNextRow(
                    c, row, order.indexOf(row.entry), index, shown.size, lifted = lifted,
                    modifier = (if (lifted) Modifier.zIndex(1f).graphicsLayer { translationY = pull } else Modifier.animateItem())
                        .pointerInput(row.entry) {
                            detectDragGestures(onDragStart = { held = row.entry; pull = 0f }, onDragEnd = { drop() }, onDragCancel = { drop() }) { change, by -> change.consume(); drag(by.y) }
                        }
                )
            }
            songs(0 until split)
            if (gone != null) item(key = "undo") { RemovedRow(c, gone, Modifier.animateItem()) }
            if (split < shown.size) songs(split until shown.size)
            val played = ui.played
            if (played.isNotEmpty()) {
                // For translators: heading above songs that have already played in the queue.
                item { Text(tr("Played"), Modifier.padding(start = 8.dp, top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
                items(played, key = { it.entry }) { row -> UpNextRow(c, row, order.indexOf(row.entry), 0, 1, played = true) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun RemovedRow(c: DesktopController, gone: DesktopMusicRemoved, modifier: Modifier) {
    UndoRow(gone.entry.id, tr("Removed {title}", "title" to gone.row.track.title), modifier) {
        if (DesktopInputMode.keyboard) DesktopUiProbe.requestFocus["music:queue:${gone.row.entry}"]?.let { runCatching { it.requestFocus() } }
        c.music.putBack()
    }
}

@Composable
private fun ClearedRow(c: DesktopController, gone: DesktopMusicCleared, modifier: Modifier) =
    UndoRow(gone, trn(gone.count, "{n} song removed", "{n} songs removed"), modifier, c.music::putBackCleared)

@Composable
private fun UndoRow(of: Any, line: String, modifier: Modifier, act: () -> Unit) {
    val undo = remember(of) { FocusRequester() }
    // The keyboard was on what left.
    LaunchedEffect(of) { if (DesktopInputMode.keyboard) { withFrameNanos { }; runCatching { undo.requestFocus() } } }
    Row(modifier.fillMaxWidth().height(48.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(line, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 1, overflow = TextOverflow.Ellipsis, color = LocalLook.current.second)
        TextButton(act, Modifier.focusRequester(undo).controlFocus().probe("music:queue:undo")) { Text(tr("Undo")) }
    }
}

/** A song held at the top or the foot of the list brings the rest of it into view. */
@Composable
private fun EdgeScroll(list: LazyListState, held: String?, pull: () -> Float, moved: (Float) -> Unit) {
    val most = with(LocalDensity.current) { 9.dp.toPx() }
    LaunchedEffect(held) {
        while (held != null) {
            withFrameNanos { }
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == held } ?: continue
            val top = row.offset + pull()
            val way = when { top < list.layoutInfo.viewportStartOffset -> -most; top + row.size > list.layoutInfo.viewportEndOffset -> most; else -> 0f }
            if (way != 0f) moved(list.scrollBy(way))
        }
    }
}

@Composable
private fun UpNextRow(c: DesktopController, row: DesktopMusicRow, index: Int, place: Int, count: Int, modifier: Modifier = Modifier, lifted: Boolean = false, played: Boolean = false) {
    val tag = "music:queue:${row.entry}"
    val look = LocalLook.current
    val mouse = remember { MutableInteractionSource() }
    val hovered by mouse.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val keys = focused && DesktopInputMode.keyboard
    val self = remember { FocusRequester() }
    val shape = RoundedCornerShape(8.dp)
    val height = with(LocalDensity.current) { 48.sp.toDp().coerceAtLeast(56.dp) }
    Row(
        modifier.fillMaxWidth().height(height).clip(shape).background(if (lifted) look.raised else if (hovered) veil(.06f) else Color.Transparent)
            .hoverable(mouse).onFocusChanged { focused = it.hasFocus }.alpha(if (played) .6f else 1f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(onClick = { c.music.jump(row.entry) }, shape = shape, color = Color.Transparent, contentColor = look.text,
            modifier = Modifier.weight(1f).fillMaxHeight().pressed().focusRequester(self).controlFocus(shape, insetRing = true).probe(tag)
                .semantics { contentDescription = listOfNotNull(tr("Play {name}", "name" to row.track.title), row.track.artist).joinToString(", ") }) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicArt(row.track.artUrl, Modifier.size(40.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row.track.artist?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = look.second) }
                }
                Text(row.track.durationTicks?.let { formatDesktopMusicTime(it / Ticks.PER_MILLISECOND) }.orEmpty(), color = look.second)
            }
        }
        if (keys && !played) {
            // At an end the arrow goes away; the keyboard then stays on the song.
            if (place > 0) MusicIcon(DesktopGlyph.ArrowUp, tr("Move up"), "$tag:up") { c.music.move(row.entry, index - 1); if (place == 1) self.requestFocus() }
            if (place < count - 1) MusicIcon(DesktopGlyph.ArrowDown, tr("Move down"), "$tag:down") { c.music.move(row.entry, index + 1); if (place == count - 2) self.requestFocus() }
        }
        // The place stays free, so nothing shifts under the mouse.
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (hovered && !lifted || keys) MusicIcon(DesktopGlyph.Remove, tr("Remove"), "$tag:remove") { c.music.remove(row.entry) }
            else if (!played) Icon(app.pictureshow.touchActionIcon("drag"), null, Modifier.size(20.dp), tint = look.second.copy(alpha = if (lifted) 1f else .5f))
        }
    }
}
