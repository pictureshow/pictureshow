/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.requestFocus
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.tv.Rest
import app.pictureshow.tv.RowShape
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.look.PanelShape
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** A requester may still be detached during a window or lazy-list handoff. */
internal fun FocusRequester.requestIfAttached(): Boolean = try {
    requestFocus()
} catch (_: IllegalStateException) {
    false
}

/** Wait for the screen reader's initial target, rather than guessing when its queued window events finish. */
internal suspend fun awaitInitialPlayerPanelFocus(view: View, targetId: String? = null): Boolean {
    var acknowledged = false
    kotlinx.coroutines.withTimeoutOrNull(1_500) {
        while (!acknowledged) {
            val node = view.accessibilityNodeProvider?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            val focused = node?.let {
                it.isVisibleToUser &&
                    it.isFocusable &&
                    it.isClickable &&
                    (targetId == null || it.viewIdResourceName == targetId)
            } == true
            @Suppress("DEPRECATION")
            node?.recycle()
            acknowledged = focused
            if (!acknowledged) androidx.compose.runtime.withFrameNanos { }
        }
    }
    return acknowledged
}

/** Focus can be taken by a system overlay; wait for an event without rendering a busy loop. */
internal suspend fun awaitPlayerActivityFocus(host: View): Boolean = withTimeoutOrNull(3_000) {
    if (host.hasWindowFocus()) return@withTimeoutOrNull true
    suspendCancellableCoroutine { continuation ->
        val observer = host.viewTreeObserver
        lateinit var listener: ViewTreeObserver.OnWindowFocusChangeListener
        listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused && continuation.isActive) {
                if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
                continuation.resume(true)
            }
        }
        observer.addOnWindowFocusChangeListener(listener)
        continuation.invokeOnCancellation { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
        if (host.hasWindowFocus() && continuation.isActive) {
            observer.removeOnWindowFocusChangeListener(listener)
            continuation.resume(true)
        }
    }
} ?: false

internal class PlayerPanelScope(private val requestClose: (() -> Unit, () -> Unit) -> Unit) {
    /** Keep the window alive until input focus has safely returned to the activity. */
    fun close(action: () -> Unit) = requestClose({}, action)

    /** Commit the viewer's selection immediately; only window removal waits for the handoff. */
    fun select(action: () -> Unit, onClosed: () -> Unit) = requestClose(action, onClosed)
}

/** Same-window Seek is a sibling of the hidden player, never a descendant of that hidden tree. */
@Composable
internal fun PlayerSeekHost(open: Boolean, player: @Composable () -> Unit, seek: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (open) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)) { player() }
        // A sibling modal owns the whole hit-test surface, including outside its sheet.
        // Child gestures consume their taps first; uncovered taps stop at this shield.
        if (open) Box(Modifier.fillMaxSize().playerTouchClick { }) { seek() }
    }
}

/** Track/chapter Dialogs supply a native modal boundary; same-window Seek supplies an explicit focus boundary. */
@Composable
internal fun PlayerPanel(
    title: String,
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    onHandoff: () -> Unit = {},
    inActivityWindow: Boolean = false,
    /** Where an unscrolled panel sits; a side sheet unless it says otherwise. */
    alignment: Alignment = Alignment.CenterEnd,
    /** Over a page, which darkens behind the sheet; over video nothing does. */
    overPage: Boolean = false,
    /** Seek opens without its name being read: its first button says it. */
    announcePane: Boolean = true,
    content: @Composable PlayerPanelScope.() -> Unit
) {
    val activityHost = LocalView.current
    val layoutReceipt = remember(title, inActivityWindow) { booleanArrayOf(false) }
    val firstLayout = Modifier.onGloballyPositioned {
        if (!layoutReceipt[0]) {
            layoutReceipt[0] = true
            // Not shown: a log line.
            PlaybackDiagnostics.write("panel-open title=$title inActivityWindow=$inActivityWindow")
        }
    }
    var closingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val panelScope = remember {
        PlayerPanelScope { before, after ->
            if (closingAction == null) {
                closingAction = after
                before()
            }
        }
    }
    if (inActivityWindow) {
        // Seek stays in this window so Done/Back speaks the position without an app-title
        // announcement. Its caller hides the underlying player; this group traps remote focus.
        BackHandler { panelScope.close(onDismiss) }
        LaunchedEffect(closingAction) {
            closingAction?.let {
                onHandoff()
                it()
            }
        }
        val paneHost = LocalView.current
        PlayerPanelContent(
            title,
            scrollable,
            firstLayout.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
            announcePane = announcePane,
            paneTitleText = remember(paneHost, title) { nextInWindowPaneTitle(paneHost, title) }
        ) { panelScope.content() }
        return
    }
    Dialog(onDismissRequest = {
        panelScope.close(onDismiss)
    }, properties = DialogProperties(usePlatformDefaultWidth = false, windowTitle = title)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            val original = window?.callback
            val bridge = original?.let { PanelMediaKeyCallback(it) }
            if (bridge != null) window?.callback = bridge
            onDispose { if (window?.callback === bridge) window?.callback = original }
        }
        LaunchedEffect(closingAction) {
            val action = closingAction ?: return@LaunchedEffect
            onHandoff()
            // Let the return target join the activity's layout before its native focus event.
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            // Transfer input focus while this window and its callback are still alive. Keys
            // already addressed here use the same session bridge as keys in the activity.
            val started = SystemClock.uptimeMillis()
            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            val focused = awaitPlayerActivityFocus(activityHost)
            // Not shown: a log line.
            PlaybackDiagnostics.write("panel-close title=$title waitMs=${SystemClock.uptimeMillis() - started} focused=$focused")
            // The remote is back already; the sheet finishes leaving on its own.
            if (!motionOff()) kotlinx.coroutines.delay((Motion.sheetOut - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0))
            action()
        }
        SideEffect {
            // Keep the original right-hand panel shading; the modal must not dim the whole player.
            window?.let {
                val attributes = it.attributes
                if (attributes.dimAmount != 0f || attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
                    attributes.dimAmount = 0f
                    attributes.flags = attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
                    it.attributes = attributes
                }
            }
        }
        val leaving = closingAction != null
        var arrived by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { arrived = true }
        val shade by animateFloatAsState(
            if (overPage && arrived && !leaving) SHEET_SHADE else 0f,
            tween(if (leaving) Motion.sheetOut else Motion.sheetIn)
        )
        CompositionLocalProvider(LocalSheetLeaving provides leaving) {
            PlayerPanelContent(
                title,
                scrollable,
                firstLayout.drawBehind { if (shade > 0f) drawRect(DarkLook.page, alpha = shade) },
                alignment = alignment
            ) { panelScope.content() }
        }
    }
}

/** How far a page darkens behind an open sheet. */
private const val SHEET_SHADE = .5f

@Composable
internal fun PlayerPanelContent(
    title: String,
    scrollable: Boolean,
    modifier: Modifier = Modifier,
    announcePane: Boolean = true,
    paneTitleText: String = title,
    alignment: Alignment = Alignment.CenterEnd,
    content: @Composable () -> Unit
) {
    val scroll = rememberScrollState()
    val side = alignment == Alignment.CenterEnd
    Box(modifier.fillMaxSize(), contentAlignment = alignment) {
        Column(
            Modifier.then(if (side) Modifier.widthIn(max = 680.dp).fillMaxWidth(.85f).fillMaxHeight() else Modifier).testTag("player:panel")
                .then(
                    if (scrollable) {
                        Modifier.background(DarkLook.panel, PanelShape).verticalScroll(scroll).padding(32.dp)
                    } else {
                        Modifier
                    }
                )
                .semantics {
                    isTraversalGroup = true
                    if (announcePane) paneTitle = paneTitleText
                    testTagsAsResourceId = true
                },
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = if (scrollable) Alignment.Start else Alignment.End
        ) { content() }
    }
}

internal class PanelMediaKeyCallback(private val original: Window.Callback) : Window.Callback by original {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        PlaybackMediaSession.dispatchKeyEvent(event) || original.dispatchKeyEvent(event)
}

/**
 * Own the selected arrival row before a key can reach the panel. Android can immediately re-enter
 * during a forced owner-focus clear, followed by another parent request while the group is already
 * active; that second request skips onEnter. Keep only the preferred row eligible during entry.
 * User input opens all rows synchronously, before key search, pointer handling or accessibility
 * focus actions. Window/a11y acknowledgment only opens eligibility; it never requests focus later.
 */
internal class PlayerPanelEntryFocus {
    private val rows = linkedMapOf<Int, FocusRequester>()
    private var focusedIndex: Int? = null
    private var initialIndex: Int? = null
    private var requestingIndex: Int? = null
    private var entered = false
    private var entryPending = true
    var userNavigated by mutableStateOf(false)
        private set

    @Composable
    fun Modifier.row(index: Int): Modifier {
        val requester = remember(index) { FocusRequester() }
        DisposableEffect(index, requester) {
            rows[index] = requester
            onDispose { if (rows[index] === requester) rows.remove(index) }
        }
        return this.focusProperties { canFocus = !entryPending || index == preferredIndex() }
            .focusRequester(requester).onFocusChanged {
                if (it.isFocused) {
                    focusedIndex = index
                    entered = true
                }
            }.semantics {
                requestFocus {
                    allowNavigation(fromInput = true)
                    requester.requestIfAttached()
                }
            }
    }

    private fun preferredIndex(): Int? = requestingIndex ?: focusedIndex?.takeIf(rows::containsKey)
        // Do not latch another row while the selected row is still joining the first layout.
        ?: initialIndex?.takeIf { !entered || rows.containsKey(it) }
        ?: rows.keys.firstOrNull()

    fun requestInitial(index: Int?) {
        if (userNavigated || index == null) return
        val requester = rows[index] ?: return
        // The previous focused row can still be pinned in the lazy list after selection changes.
        requestingIndex = index
        try {
            requester.requestIfAttached()
        } finally {
            requestingIndex = null
        }
    }

    fun allowNavigation(fromInput: Boolean = false) {
        entryPending = false
        if (fromInput) userNavigated = true
    }

    fun Modifier.entry(initialIndex: Int?, claimFocus: Boolean = true): Modifier {
        this@PlayerPanelEntryFocus.initialIndex = initialIndex
        return this.onPreviewKeyEvent {
            allowNavigation(fromInput = true)
            false
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) allowNavigation(fromInput = true)
                }
            }
        }.focusProperties {
            onEnter = { preferredIndex()?.let(rows::get)?.requestIfAttached() }
        }.onFocusChanged {
            if (!it.hasFocus) entryPending = true
        }.focusGroup().onGloballyPositioned { if (!entered && claimFocus) requestInitial(initialIndex) }
    }
}

@Composable
internal fun TrackChoices(
    choices: List<Pair<Int, String>>,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    title: String? = null,
    touchEnabled: Boolean = false,
    rowDescription: (Int, String) -> String? = { _, _ -> null },
    /** A text-only footer stays under the list instead of scrolling with it, where D-pad focus could never reach it. */
    pinnedFooter: Boolean = false,
    /** False inside a sheet that draws its own surface (PLAY-32's two columns). */
    sheet: Boolean = title != null,
    /** Only one list in a sheet takes focus when it opens; the other is entered with the D-pad. */
    claimFocus: Boolean = true,
    /** Audio or subtitle tracks, whose descriptive titles go on the name line ([trackRowLines]). */
    tracks: Boolean = false,
    footer: (@Composable () -> Unit)? = null
) {
    val entry = remember { PlayerPanelEntryFocus() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val host = LocalView.current
    val accessible = rememberAssistiveServiceInUse()
    var initialFocusReady by remember(accessible) { mutableStateOf(!accessible) }
    val initialOffset = choices.indexOfFirst { it.first == selectedIndex }.coerceAtLeast(0)
    val initialIndex = choices.getOrNull(initialOffset)?.first
    // Start at index 0 so "Off" (and the top of every picker) stays visible; scroll after first layout only
    // when the selected row is off-screen, and then by the minimum so it lands as the last visible row.
    val list = rememberLazyListState(initialFirstVisibleItemIndex = 0)
    val mayPlaceSelection = !entry.userNavigated
    LaunchedEffect(initialIndex, initialOffset, claimFocus, mayPlaceSelection) {
        if (initialIndex == null || !mayPlaceSelection) return@LaunchedEffect
        val layout = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        if (entry.userNavigated) return@LaunchedEffect
        val viewportStart = layout.viewportStartOffset
        val viewportEnd = layout.viewportEndOffset
        val alreadyVisible = layout.visibleItemsInfo.any {
            it.key == initialIndex && it.offset >= viewportStart && it.offset + it.size <= viewportEnd
        }
        if (!alreadyVisible) {
            val rowSize = layout.visibleItemsInfo.first().size
            val step = (rowSize + layout.mainAxisItemSpacing).coerceAtLeast(1)
            val viewportHeight = (viewportEnd - viewportStart).coerceAtLeast(rowSize)
            val desiredTop = (initialOffset * step + rowSize - viewportHeight).coerceAtLeast(0)
            list.scrollToItem(desiredTop / step, desiredTop % step)
        }
        if (claimFocus) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == initialIndex } }.first { it }
            androidx.compose.runtime.withFrameNanos { }
            entry.requestInitial(initialIndex)
        }
    }
    // Keep the selected row composed even in a long list. Other targets join the
    // accessibility tree once the screen reader has acknowledged this initial target.
    Column(
        (
            if (title != null && sheet) {
                // One side sheet for every TV list (audio, subtitles, speed, quality, settings): full height, same width.
                Modifier.tvSheetSurface(TV_SHEET_WIDTH)
                    .padding(horizontal = TV_SHEET_EDGE, vertical = TvLook.marginTop)
            } else {
                Modifier
            }
            )
            .then(with(entry) { Modifier.entry(initialIndex, claimFocus) }),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                // The window/pane already names the modal. Keeping this duplicate title
                // in the tree lets TV TalkBack choose it instead of the selected row.
                modifier = Modifier.padding(start = 12.dp, bottom = 8.dp).clearAndSetSemantics { hideFromAccessibility() }
            )
        }
        val sheetColor = tvSheetColor()
        val nameFit = remember { TrackNameFit() }
        androidx.compose.runtime.CompositionLocalProvider(LocalTrackNameFit provides nameFit.takeIf { tracks }) {
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().drawWithContent {
                    drawContent()
                    val fade = 24.dp.toPx().coerceAtMost(size.height / 2)
                    val surface = sheetColor
                    if (list.canScrollBackward) {
                        drawRect(
                            Brush.verticalGradient(listOf(surface, Color.Transparent), endY = fade),
                            size = Size(size.width, fade)
                        )
                    }
                    if (list.canScrollForward) {
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Transparent, surface), startY = size.height - fade, endY = size.height),
                            topLeft = Offset(0f, size.height - fade),
                            size = Size(size.width, fade)
                        )
                    }
                }.semantics {
                    isTraversalGroup = true
                    traversalIndex = 0f
                },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(choices, key = { _, choice -> choice.first }) { _, (index, label) ->
                    Button(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = { onSelect(index) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = TV_SHEET_ROW_HEIGHT).then(
                            if (touchEnabled) Modifier.playerTouchClick { onSelect(index) } else Modifier
                        ).testTag("track:$index").semantics {
                            selected = index == selectedIndex
                            traversalIndex = if (index == initialIndex) -1f else 0f
                            // A row may be the panel's only focus stop; it then carries what the footer explains.
                            rowDescription(index, label)?.let { contentDescription = it }
                        }.then(with(entry) { Modifier.row(index) })
                            .then(
                                if (!initialFocusReady && index != initialIndex) {
                                    Modifier.clearAndSetSemantics { hideFromAccessibility() }
                                } else {
                                    Modifier
                                }
                            ),
                        rest = Rest.Clear,
                        shape = RowShape
                    ) {
                        TvSheetRowContent(
                            label,
                            selected = index == selectedIndex,
                            textSemantics = touchEnabled,
                            track = tracks
                        )
                    }
                }
                if (footer != null && !pinnedFooter) {
                    item {
                        Column(
                            modifier = (if (!initialFocusReady) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
                                .padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) { footer() }
                    }
                }
            }
        }
        if (footer != null && pinnedFooter) {
            Column(
                modifier = (if (!initialFocusReady) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
                    .padding(start = 12.dp, top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalContentColor provides DarkLook.second,
                    androidx.tv.material3.LocalTextStyle provides MaterialTheme.typography.bodySmall
                ) { footer() }
            }
        }
    }
    LaunchedEffect(windowFocused, accessible) {
        if (windowFocused) {
            if (!initialFocusReady) {
                awaitInitialPlayerPanelFocus(host)
                initialFocusReady = true
                entry.allowNavigation()
            }
        }
    }
}

@Composable
internal fun SeekPanel(positionMs: Long, durationMs: Long, onSeekBy: (Long) -> Unit, onDismiss: () -> Unit) =
    SeekPanel(positionMs, durationMs, onSeekBy, forwardEnabled = true, onDismiss = onDismiss)

@Composable
internal fun SeekPanel(
    positionMs: Long,
    durationMs: Long,
    onSeekBy: (Long) -> Unit,
    forwardEnabled: Boolean,
    backMs: Long = 10_000,
    forwardMs: Long = 10_000,
    onDismiss: () -> Unit
) {
    val first = remember { FocusRequester() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val host = LocalView.current
    val latestPosition = rememberUpdatedState(spokenPlaybackPosition(positionMs, durationMs))
    CurrentPositionAccessibility(setOf("seek:position", "seek:back", "seek:forward")) { latestPosition.value }
    var step by remember { mutableStateOf(0) }
    val position = remember(step) { spokenPlaybackPosition(positionMs, durationMs) }
    var previousPosition by remember { mutableStateOf<String?>(null) }
    fun seek(delta: Long) {
        previousPosition = position
        onSeekBy(delta)
        step++
    }
    LaunchedEffect(step) {
        // A clamp can move within the same displayed second. Repeated clamps likewise have
        // no semantics change; speak the resulting clock once when that feedback is absent.
        if (step > 0 && previousPosition == position) {
            @Suppress("DEPRECATION")
            host.announceForAccessibility(position)
        }
    }
    // For translators: the verb, to move to another place in the video. Heading and button name.
    Text(tr("Seek"), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
    Text(
        spokenPlaybackPosition(positionMs, durationMs),
        modifier = Modifier.testTag("seek:position").clearAndSetSemantics {
            contentDescription = tr("Playback position")
            stateDescription = position
        }
    )
    Button(
        onClick = { seek(-backMs) },
        modifier = Modifier.focusRequester(first).testTag("seek:back")
            .semantics { stateDescription = position }
    ) {
        val back = skipLabel(forward = false, backMs)
        Text(back, modifier = Modifier.clearAndSetSemantics { contentDescription = tr("Seek") + ". $back" })
    }
    Button(
        onClick = { seek(forwardMs) },
        enabled = forwardEnabled,
        modifier = Modifier.testTag("seek:forward")
            .semantics { stateDescription = position }
    ) { Text(skipLabel(forward = true, forwardMs)) }
    Button(onClick = onDismiss) { Text(tr("Done")) }
    LaunchedEffect(windowFocused) {
        if (windowFocused) {
            androidx.compose.runtime.withFrameNanos { }
            first.requestFocus()
        }
    }
}

/**
 * PLAY-08: a track panel with nothing to pick (T-10). The line says why, and Close takes the panel's focus so the remote
 * always has somewhere to land and Back or OK leaves.
 */
@Composable
internal fun EmptyTrackPanel(notice: String, onClose: () -> Unit, action: Pair<String, () -> Unit>? = null) {
    val close = remember { FocusRequester() }
    Column(
        Modifier.background(DarkLook.panel, PanelShape).padding(32.dp).testTag("player:track-empty"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(notice, style = MaterialTheme.typography.titleMedium)
        // SUB-DL: a subtitle panel with nothing to pick can still offer to find one.
        action?.let { (label, onAction) ->
            Button(onClick = onAction, modifier = Modifier.testTag("player:track-empty-action")) { Text(label) }
        }
        Button(onClick = onClose, modifier = Modifier.focusRequester(close)) { Text(tr("Close")) }
    }
    LaunchedEffect(Unit) { runCatching { close.requestFocus() } }
}
