/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.pictureshow.playerActionIcon
import app.pictureshow.touchActionIcon
import kotlinx.coroutines.launch

internal val SheetColor: Color @Composable @androidx.compose.runtime.ReadOnlyComposable get() = if (LocalDesktopLight.current) Color.White else Color(0xFF1C1B22)

/** A question or a short form in the middle of the window, in the sheets' colour and shape. Escape is for it and not for the page behind it. */
@Composable
internal fun DesktopDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null
) {
    val menus = LocalDesktopMenus.current
    val dismiss by rememberUpdatedState(onDismissRequest)
    DisposableEffect(menus) {
        val key = Any()
        // One that is still busy stays, and so does its hold on Escape.
        fun hold() { menus?.register(key) { hold(); dismiss() } }
        hold()
        onDispose { menus?.remove(key) }
    }
    AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, title = title, text = text, shape = RoundedCornerShape(24.dp), containerColor = SheetColor, tonalElevation = 0.dp)
}

/** The row a sheet opens on for people on the keyboard. */
private val LocalSheetEntry = compositionLocalOf<FocusRequester?> { null }

/**
 * A panel of rows that opens beside the button it belongs to: above it when the button is low in the window, below it
 * otherwise, always whole inside the window. Escape or a click outside closes it and gives the button focus again.
 *
 * It stays in the composition while closed. Put it in the button's own [Box], so it knows where the button is. [page]
 * changes when the same sheet shows another list, and [onBack] then leads to the list before it.
 */
@Composable
internal fun BoxScope.DesktopSheet(
    open: Boolean,
    title: String,
    opener: FocusRequester,
    onClose: () -> Unit,
    width: Dp = 400.dp,
    tag: String = "sheet",
    page: Any? = title,
    onBack: (() -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    var anchor by remember { mutableStateOf(IntRect.Zero) }
    Spacer(Modifier.matchParentSize().onGloballyPositioned { at -> anchor = at.boundsInWindow().let { IntRect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) } })
    val keys = DesktopMenuRegistration(open, opener, onClose)
    if (!open) return
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val gap = with(density) { 10.dp.roundToPx() }
    val edge = with(density) { 12.dp.roundToPx() }
    val above = anchor.center.y > window.height / 2
    val room = with(density) { (if (above) anchor.top - gap - edge else window.height - anchor.bottom - gap - edge).coerceAtLeast(200.dp.roundToPx()).toDp().coerceAtMost(620.dp) }
    // Larger lettering gets a wider sheet, as far as the window goes.
    val across = with(density) { minOf(width * fontScale.coerceIn(1f, 1.6f), (window.width - 2 * edge).coerceAtLeast(1).toDp()) }
    val position = remember(gap, edge) { BesideButton(gap, edge) }
    Popup(popupPositionProvider = position, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        val entry = remember(page) { FocusRequester() }
        val closing = remember { FocusRequester() }
        val focus = LocalFocusManager.current
        val scroll = remember(page) { ScrollState(0) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(page) {
            withFrameNanos { }
            if (runCatching { entry.requestFocus() }.getOrDefault(false) != true) runCatching { closing.requestFocus() }
        }
        CompositionLocalProvider(LocalSheetEntry provides entry, LocalModalOpen provides false) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = SheetColor.copy(alpha = .98f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 12.dp,
                border = BorderStroke(1.dp, veil(.08f)),
                modifier = Modifier.width(across).heightIn(max = room).onPreviewKeyEvent(keys).onKeyEvent { e ->
                    val direction = when (e.key) {
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionLeft -> FocusDirection.Left
                        Key.DirectionRight -> FocusDirection.Right
                        else -> null
                    }
                    val target = playbackInfoScrollTarget(e.key, scroll.value, scroll.maxValue)
                    if (direction == null && target == null) return@onKeyEvent false
                    // A page of plain text has no rows to walk through, so the same keys scroll it.
                    if (e.type == KeyEventType.KeyDown && (direction == null || !focus.moveFocus(direction))) target?.let { scope.launch { scroll.scrollTo(it) } }
                    true
                }.probe(tag)
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = if (onBack != null) 8.dp else 20.dp, end = 8.dp).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onBack != null) IconButton(onBack, Modifier.controlFocus(CircleShape).probe("$tag:back")) { Icon(touchActionIcon("back"), "Back", Modifier.size(20.dp)) }
                        Text(title, Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 0.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp))
                        action?.invoke(this)
                        IconButton(onClose, Modifier.focusRequester(closing).controlFocus(CircleShape).probe("$tag:close")) { Icon(touchActionIcon("close"), "Close", Modifier.size(20.dp)) }
                    }
                    Box(Modifier.weight(1f, fill = false)) {
                        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 8.dp)) { content() }
                        if (scroll.maxValue in 1 until Int.MAX_VALUE) VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 2.dp))
                    }
                    if (footer != null) {
                        HorizontalDivider(Modifier.padding(top = 8.dp), color = veil(.08f))
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = footer)
                    }
                }
            }
        }
    }
}

/** Starts where the button starts, [gap] from it, and never closer than [edge] to the window's sides. */
internal class BesideButton(private val gap: Int, private val edge: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val start = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val x = start.coerceIn(edge, (windowSize.width - popupContentSize.width - edge).coerceAtLeast(edge))
        val y = if (anchorBounds.center.y > windowSize.height / 2) anchorBounds.top - gap - popupContentSize.height else anchorBounds.bottom + gap
        return IntOffset(x, y.coerceIn(edge, (windowSize.height - popupContentSize.height - edge).coerceAtLeast(edge)))
    }
}

private val RowShape = RoundedCornerShape(12.dp)

@Composable
private fun Modifier.sheetTarget(tag: String?, entry: Boolean): Modifier {
    val target = LocalSheetEntry.current
    return fillMaxWidth().then(if (entry && target != null) Modifier.focusRequester(target) else Modifier)
        .controlFocus(RowShape, allowInModal = true, insetRing = true).then(if (tag != null) Modifier.probe(tag) else Modifier).clip(RowShape)
}

/** A name with its value at the right. With [opens] it leads to a list and says so with an arrow. */
@Composable
internal fun SheetRow(
    title: String, value: String? = null, tag: String? = null, note: String? = null, icon: ImageVector? = null,
    opens: Boolean = true, entry: Boolean = false, enabled: Boolean = true, onClick: () -> Unit
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.sheetTarget(tag, entry).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val tint = if (enabled) LocalContentColor.current else LocalContentColor.current.copy(alpha = .38f)
        icon?.let { Icon(it, null, Modifier.size(22.dp), tint = tint) }
        // The name keeps its room; a long value gives way first.
        Column(if (value == null || note != null) Modifier.weight(1.4f) else Modifier) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), color = tint)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet) }
        }
        value?.let {
            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        }
        if (opens) Icon(touchActionIcon("chevron-right"), null, Modifier.size(18.dp), tint = quiet)
    }
}

/** One of several: the round mark says which. */
@Composable
internal fun SheetChoice(title: String, selected: Boolean, tag: String? = null, note: String? = null, trailing: String? = null, entry: Boolean = selected, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.sheetTarget(tag, entry).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).heightIn(min = 44.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected, null, Modifier.size(22.dp), enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), color = LocalContentColor.current.copy(alpha = if (enabled) 1f else .5f))
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        trailing?.let { Text(it, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun SheetSwitch(title: String, checked: Boolean, tag: String? = null, note: String? = null, entry: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.sheetTarget(tag, entry).toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp))
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, null)
    }
}

/** A value with a minus and a plus beside it, and Reset only once it has been moved. */
@Composable
internal fun SheetStepper(
    title: String, value: String, tag: String, less: String, more: String, canLess: Boolean, canMore: Boolean, moved: Boolean, step: (Int) -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (moved) TextButton({ step(0) }, Modifier.controlFocus(allowInModal = true).probe("$tag-reset")) { Text("Reset") }
            IconButton({ step(-1) }, Modifier.controlFocus(CircleShape, allowInModal = true, insetRing = true).probe("$tag-earlier"), enabled = canLess) { Icon(DesktopGlyph.Minus, less, Modifier.size(20.dp)) }
            Text(value, Modifier.widthIn(min = 72.dp).probe("$tag-timing").semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.Center, maxLines = 1)
            IconButton({ step(1) }, Modifier.controlFocus(CircleShape, allowInModal = true, insetRing = true).probe("$tag-later"), enabled = canMore) { Icon(DesktopGlyph.Plus, more, Modifier.size(20.dp)) }
        }
    }
}

@Composable
internal fun SheetHeading(text: String) = Text(
    text, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.primary
)

@Composable
internal fun SheetNote(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
internal fun SheetDivider() = HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = veil(.08f))

/** Where a scrolling page goes for this key, or null when the key doesn't scroll. */
internal fun playbackInfoScrollTarget(key: Key, value: Int, max: Int): Int? = when (key) {
    Key.DirectionDown -> value + 64
    Key.DirectionUp -> value - 64
    Key.PageDown -> value + 300
    Key.PageUp -> value - 300
    Key.MoveHome -> 0
    Key.MoveEnd -> max
    else -> null
}?.coerceIn(0, max)

/** Icons the shared set draws under other names. */
internal val AudioSubtitlesIcon: ImageVector get() = playerActionIcon("cc")
