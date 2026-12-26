/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme as TvMaterialTheme
import app.pictureshow.core.counted
import app.pictureshow.core.sync.SyncAccessNotice
import app.pictureshow.core.sync.SyncPhase
import app.pictureshow.core.sync.SyncQuality
import app.pictureshow.core.sync.syncChipName
import app.pictureshow.core.sync.syncChipShowsQuality
import app.pictureshow.core.sync.syncDirectionAvailable
import app.pictureshow.core.sync.syncPanelQuality
import app.pictureshow.core.sync.syncPeople
import app.pictureshow.core.sync.syncPhase
import app.pictureshow.core.sync.syncShowsLocalPlayback
import app.pictureshow.core.sync.syncTransportAvailable
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.tv.Rest
import app.pictureshow.ui.look.CircularProgressIndicator
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.SegmentedButton
import app.pictureshow.ui.look.Switch
import app.pictureshow.ui.look.TopAppBar
import kotlinx.coroutines.flow.first

/** Preserve the production three-argument API, including its trailing dismiss lambda. */
@Composable
internal fun SyncPlayPanel(state: SyncPlayPresentation, onAction: (String, String?) -> Unit, onDismiss: () -> Unit) {
    SyncPlayPanel(state, onAction, onDismiss, fixtureLabel = null)
}

/** Native role components on each surface; every action remains a server request. */
@OptIn(ExperimentalMaterial3Api::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
internal fun SyncPlayPanel(
    state: SyncPlayPresentation,
    onAction: (String, String?) -> Unit,
    onDismiss: () -> Unit,
    fixtureLabel: String?,
    onDeparturePresented: ((Long) -> Unit)? = null
) {
    val tv = usesTvInterface(LocalContext.current)
    val pane = tr("Watch together")
    var touchName by rememberSaveable(state.server, state.viewer) { mutableStateOf("") }
    val tvName = key(state.server, state.viewer) { rememberTextFieldState() }
    val name = if (tv) tvName.text.toString() else touchName
    var tvKeyboardRequested by remember { mutableStateOf(false) }
    var touchWindowSize by remember { mutableStateOf(IntSize.Zero) }
    val first = remember { FocusRequester() }
    val createFocus = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }
    val refreshFocus = remember { FocusRequester() }
    val joinFocus = remember { FocusRequester() }
    val waitFocus = remember { FocusRequester() }
    val queueFocus = remember(state.server, state.viewer, state.groupId) { mutableMapOf<String, SyncQueueTarget>() }
    val joined = state.groupId != null
    val uncertain = !joined && state.phase == "Reconnecting"
    val bodyScroll = key(state.server, state.viewer, state.groupId, uncertain) { rememberScrollState() }
    val canCreate = !joined && !uncertain && state.groupList.canCreate
    val usable = joined && !state.busy && state.phase !in setOf("Joining", "Reconnecting", "Leaving", "Error")
    val transport = syncTransportAvailable(usable, state.queue.size)
    val notice = effectiveSyncNotice(state)
    val recovery = notice?.action?.takeUnless { it == SyncNoticeAction.LEAVE }
    val departureChooser = !joined && !uncertain && (state.departure != null || notice?.kind == SyncNoticeKind.LEFT)
    var nameContract by remember(state.server, state.viewer, joined, uncertain) { mutableStateOf(false) }
    SideEffect { if (departureChooser) nameContract = true }
    var chooserUserMoved by remember(state.server, state.viewer, joined, uncertain) { mutableStateOf(false) }
    var chooserSettled by remember(state.server, state.viewer, joined, uncertain) { mutableStateOf(state.policyKnown && !state.busy) }
    var chooserFocusGeneration by remember(state.server, state.viewer, joined, uncertain) { mutableStateOf(0) }
    val initialChooserTarget = remember(state.server, state.viewer, joined, uncertain) {
        when {
            departureChooser && canCreate -> "name"
            state.busy || !state.accessAllowed -> "refresh"
            state.groups.isNotEmpty() -> "join"
            canCreate -> "name"
            else -> "refresh"
        }
    }
    LaunchedEffect(tv, state.server, state.viewer, joined, uncertain, state.policyKnown, state.busy, state.groups.isEmpty(), canCreate) {
        if (tv && !joined && !uncertain && !chooserSettled && state.policyKnown && !state.busy) {
            chooserSettled = true
            // A settled populated load keeps Refresh; only the empty chooser's new task earns one promotion.
            if (!chooserUserMoved && state.groups.isEmpty() && canCreate && initialChooserTarget == "refresh") {
                chooserFocusGeneration++
            }
        }
    }
    val chooserInput = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown &&
            event.key in setOf(
                Key.DirectionUp,
                Key.DirectionDown,
                Key.DirectionLeft,
                Key.DirectionRight,
                Key.DirectionCenter,
                Key.Enter,
                Key.NumPadEnter
            )
        ) {
            chooserUserMoved = true
        }
        false
    }.pointerInput(state.server, state.viewer, joined, uncertain) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.pressed && !it.previousPressed }) chooserUserMoved = true
            }
        }
    }
    val chooserFocus = when {
        joined || uncertain || recovery != null -> first
        (departureChooser || nameContract) && canCreate -> nameFocus
        (initialChooserTarget == "name" || chooserFocusGeneration > 0) && canCreate -> nameFocus
        initialChooserTarget == "join" && state.accessAllowed && state.groups.isNotEmpty() -> joinFocus
        else -> refreshFocus
    }
    val departureModifier = if (notice?.kind == SyncNoticeKind.DEPARTURE && onDeparturePresented != null) {
        state.departure?.let { Modifier.syncDeparturePresentation(it.id, onDeparturePresented) } ?: Modifier
    } else {
        Modifier
    }

    // Async populated data preserves focus. An untouched empty chooser gets one settled-data promotion.
    // Membership, usable transport and newly offered recovery do change the useful primary.
    val focusKey = listOf(state.groupId, uncertain, usable, transport, notice?.action, chooserFocusGeneration)
    var removedEntry by remember(state.server, state.viewer, state.groupId) { mutableStateOf<Pair<String, Int>?>(null) }
    val action: (String, String?) -> Unit = { op, value ->
        if (op == "remove-entry" && value != null) removedEntry = value to state.queue.indexOfFirst { it.id == value }
        onAction(op, value)
    }
    val queueRevision = state.queue.map { it.id }
    LaunchedEffect(state.server, state.viewer, state.groupId, queueRevision) {
        val removed = removedEntry
        if (tv && removed != null && state.queue.none { it.id == removed.first }) {
            val neighbour = state.queue.getOrNull(removed.second) ?: state.queue.lastOrNull()
            if (neighbour !=
                null
            ) {
                val target = queueFocus[neighbour.id]
                if (target != null) {
                    snapshotFlow { target.placedQueue == queueRevision }.first { it }
                    target.focus.requestFocus()
                    // Compose first gives the lost focus to the row above and starts scrolling there. This row is on screen when
                    // asked at once, so nothing stops that scroll from carrying it off: ask again while it moves.
                    repeat(3) {
                        withFrameNanos { }
                        target.reveal.bringIntoView()
                    }
                }
            } else if (usable) {
                waitFocus.requestFocus()
            } else {
                first.requestFocus()
            }
            removedEntry = null
        }
        queueFocus.keys.retainAll(state.queue.map { it.id }.toSet())
    }
    val create: @Composable (Modifier) -> Unit = { modifier ->
        if (tv) {
            app.pictureshow.tv.Button(
                onClick = { action("create", name.trim()) },
                enabled = !state.busy && name.isNotBlank(),
                modifier = modifier.focusRequester(createFocus).testTag("sync:create")
            ) { androidx.tv.material3.Text(tr("Create and join")) }
        } else {
            Button(onClick = {
                action("create", name.trim())
            }, enabled = !state.busy && name.isNotBlank(), modifier = modifier.testTag("sync:create")) {
                Text(tr("Create and join"), maxLines = 2)
            }
        }
    }
    val leave: @Composable (Modifier) -> Unit = { base ->
        val modifier = base.testTag("sync:leave").then(
            if ((!usable || notice?.action == SyncNoticeAction.LEAVE) &&
                recovery == null
            ) {
                Modifier.focusRequester(first)
            } else {
                Modifier
            }
        )
        if (tv) {
            app.pictureshow.tv.Button(
                onClick = { action("leave", null) },
                modifier = modifier,
                enabled = state.phase != "Leaving"
            ) { androidx.tv.material3.Text(tr("Leave group")) }
        } else {
            TextButton(
                onClick = { action("leave", null) },
                modifier = modifier,
                enabled = state.phase != "Leaving",
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                contentPadding = PaddingValues(0.dp)
            ) {
                Text(tr("Leave group"))
            }
        }
    }
    val footer: @Composable (Boolean) -> Unit = { compactHeight ->
        if (joined || uncertain) {
            if (compactHeight || !tv) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(syncLeaveExplanation(tv), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    leave(Modifier)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 4.dp)) {
                    if (tv) {
                        SyncText(syncLeaveExplanation(tv), true, small = true)
                    } else {
                        Text(syncLeaveExplanation(tv), style = MaterialTheme.typography.bodySmall)
                    }
                    leave(if (tv) Modifier.fillMaxWidth() else Modifier.align(Alignment.Start))
                }
            }
        } else if (canCreate) {
            create(Modifier.fillMaxWidth())
        }
    }
    val scope = state.server.ifBlank { tr("This server") } + " · " + state.viewer.ifBlank { tr("Signed-in account") }
    val body: @Composable ColumnScope.(Boolean, Boolean) -> Unit = { compactHeight, compactIme ->
        if (!tv && !compactHeight) {
            fixtureLabel?.let {
                SyncText(syncFixtureText(it), false, Modifier.testTag("sync:fixture"), small = true)
            }
        }
        if (!tv && !compactIme) SyncText(scope, false, small = true)
        if (!compactIme && !(tv && !joined && !uncertain)) {
            notice?.takeUnless {
                !tv && it.kind == SyncNoticeKind.SPEED && it.tone == SyncNoticeTone.INFO && it.action == null
            }?.let {
                SyncNoticeBanner(state, it, action, tv, if (recovery != null) first else null, modifier = departureModifier)
            }
        }
        if (joined) {
            SyncJoined(
                state,
                action,
                tv,
                first,
                waitFocus,
                queueFocus,
                usable,
                transport,
                recovery != null,
                notice,
                compactHeight,
                bodyScroll,
                touchWindowSize
            )
        } else if (uncertain) {
            if (notice?.kind != SyncNoticeKind.LEAVE_UNCONFIRMED) SyncText(syncLeaveUnconfirmed(tv), tv)
        } else {
            SyncGroups(state, action, tv, first, name, {
                touchName = it.take(200)
            }, compactHeight, compactIme, create, refreshFocus, joinFocus)
        }
    }
    if (tv) {
        app.pictureshow.ui.PictureshowTheme {
            TvSettingsPanel(
                tr("Watch together"),
                onDismiss,
                chooserFocus, modifier = Modifier.testTag("sync:panel").then(chooserInput),
                contentFocusRequestAllowed = { joined || uncertain || recovery != null || !chooserUserMoved },
                preview = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fixtureLabel?.let {
                            androidx.tv.material3.Text(
                                syncFixtureText(it),
                                Modifier.testTag("sync:fixture"),
                                style = TvMaterialTheme.typography.bodySmall,
                                color = TvMaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.tv.material3.Text(
                            scope,
                            style = TvMaterialTheme.typography.bodyMedium,
                            color = TvMaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                pinnedNotice = if (!joined && !uncertain && notice != null) {
                    (
                        {
                            SyncNoticeBanner(
                                state,
                                notice,
                                action,
                                true,
                                if (recovery !=
                                    null
                                ) {
                                    first
                                } else {
                                    null
                                },
                                pinned = true,
                                modifier = departureModifier
                            )
                        }
                        )
                } else {
                    null
                },
                pinnedEditor = if (canCreate) {
                    (
                        {
                            Column {
                                TvSettingsSectionHeader(
                                    tr("Create a group"),
                                    Modifier.testTag("sync:create-heading"),
                                    supportingText = tr("People on this server can see your group and members. No public invite link.")
                                )
                                Spacer(Modifier.height(8.dp))
                                SyncTvNameField(
                                    state,
                                    tvName,
                                    nameFocus,
                                    createFocus,
                                    tvKeyboardRequested,
                                    { tvKeyboardRequested = it },
                                    action
                                )
                            }
                        }
                        )
                } else {
                    null
                },
                footer = if (joined || uncertain || canCreate) ({ footer(false) }) else null,
                contentFocusKey = focusKey, panelWidth = 560.dp, footerHorizontalPadding = 12.dp,
                footerBottomPadding = 28.dp, edgeToEdge = true,
                minimalFocusScroll = true, repairLostContentFocus = true, bodyScrollState = bodyScroll, footerDivider = true, content = {
                    body(false, false)
                }
            )
        }
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            app.pictureshow.ui.PictureshowTheme {
                // Resolve window size and IME inside this Dialog, where its insets are delivered.
                val compactHeight = isShortTouchWindow()
                val compactIme = compactHeight && WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val scrollBehavior = if (compactHeight) {
                    TopAppBarDefaults.enterAlwaysScrollBehavior()
                } else {
                    TopAppBarDefaults.pinnedScrollBehavior()
                }
                // Backings fill the window; only readable body/footer content is bounded to600dp.
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize().imePadding().onSizeChanged { touchWindowSize = it }
                            .nestedScroll(scrollBehavior.nestedScrollConnection).testTag("sync:panel").semantics { paneTitle = pane },
                        topBar = {
                            TopAppBar(title = {
                                Column {
                                    Text(pane, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (compactHeight) {
                                        fixtureLabel?.let {
                                            Text(
                                                syncFixtureText(it),
                                                Modifier.testTag("sync:fixture"),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }, navigationIcon = {
                                IconButton(onClick = onDismiss, modifier = Modifier.testTag("sync:close")) {
                                    Icon(syncIcon("close"), tr("Close"))
                                }
                            }, expandedHeight = if (compactHeight) 48.dp else 64.dp, scrollBehavior = scrollBehavior)
                        },
                        bottomBar = {
                            if (!compactIme && (joined || uncertain || (canCreate && !compactHeight))) {
                                Surface(
                                    tonalElevation = 3.dp,
                                    modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                                ) {
                                    Box(Modifier.fillMaxWidth().testTag("sync:touch-footer"), contentAlignment = Alignment.Center) {
                                        Box(
                                            Modifier.widthIn(max = 600.dp).fillMaxWidth().windowInsetsPadding(
                                                WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                                            )
                                                .padding(horizontal = 16.dp, vertical = if (compactHeight) 4.dp else 12.dp)
                                        ) { footer(compactHeight) }
                                        if (bodyScroll.canScrollForward) {
                                            Box(
                                                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(1.dp)
                                                    .background(MaterialTheme.colorScheme.outlineVariant)
                                                    .testTag("sync:touch-footer-divider")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    ) { insets ->
                        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                            SyncTouchBody(Modifier.widthIn(max = 600.dp), compactHeight, scrollState = bodyScroll) {
                                body(compactHeight, compactIme)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Drawing and focus reveal share the live viewport's actual fade boundaries. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SyncTouchBody(
    modifier: Modifier,
    compactHeight: Boolean,
    scrollState: ScrollState? = null,
    body: @Composable ColumnScope.() -> Unit
) {
    val rememberedScroll = rememberScrollState()
    val scroll = scrollState ?: rememberedScroll
    val surface = MaterialTheme.colorScheme.surface
    val density = LocalDensity.current
    val bottomFade = 20.dp
    val topFade = 16.dp
    val endPadding = bottomFade + 8.dp
    val paddingPx = with(density) { endPadding.toPx() }
    val topClearance = with(density) { (topFade + 8.dp).toPx() }
    val bottomClearance = with(density) { endPadding.toPx() }
    val showBottomFade by remember(scroll, paddingPx) { derivedStateOf { scroll.maxValue - scroll.value > paddingPx } }
    val reveal = remember(scroll, topClearance, bottomClearance, paddingPx) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val top = if (scroll.canScrollBackward) topClearance else 0f
                val bottom = containerSize - if (scroll.maxValue - scroll.value > paddingPx) bottomClearance else 0f
                return when {
                    size > bottom - top -> 0f
                    offset < top -> offset - top
                    offset + size > bottom -> offset + size - bottom
                    else -> 0f
                }
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides reveal) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(top = if (compactHeight) 4.dp else 12.dp, bottom = endPadding),
                verticalArrangement = Arrangement.spacedBy(if (compactHeight) 4.dp else 12.dp),
                content = body
            )
        }
        if (scroll.canScrollBackward) {
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(topFade)
                    .background(Brush.verticalGradient(listOf(surface, Color.Transparent))).testTag("sync:fade-top")
            )
        }
        if (showBottomFade) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomFade)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, surface))).testTag("sync:fade-bottom")
            )
        }
        if (scroll.canScrollBackward || scroll.canScrollForward) {
            val indicator = MaterialTheme.colorScheme.onSurfaceVariant
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                // An explicit position cue survives a clean row boundary or a padding-only fade.
                Canvas(Modifier.width(3.dp).fillMaxHeight().testTag("sync:touch-scroll-indicator")) {
                    val viewport = size.height
                    val thumb = (viewport * viewport / (viewport + scroll.maxValue)).coerceAtLeast(24.dp.toPx()).coerceAtMost(viewport)
                    val top = if (scroll.maxValue > 0) (viewport - thumb) * scroll.value / scroll.maxValue else 0f
                    drawRoundRect(
                        indicator,
                        topLeft = androidx.compose.ui.geometry.Offset(0f, top),
                        size = androidx.compose.ui.geometry.Size(size.width, thumb),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width / 2)
                    )
                }
            }
        }
    }
}

/** A focused TV field is a navigation target until Select explicitly requests editing. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SyncTvNameField(
    state: SyncPlayPresentation,
    name: TextFieldState,
    first: FocusRequester,
    createFocus: FocusRequester,
    keyboardRequested: Boolean,
    requestKeyboard: (Boolean) -> Unit,
    action: (String, String?) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val editorFocus = remember { FocusRequester() }
    val inputMethod = remember(view) { view.context.getSystemService(InputMethodManager::class.java) }
    val select = remember { RemoteFieldNavigation(setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)) }
    // A floating TV keyboard can be visible with no overlap/bottom inset.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeWasVisible = true
            requestKeyboard(true)
        } else if (imeWasVisible) {
            imeWasVisible = false
            requestKeyboard(false)
        }
    }
    LaunchedEffect(keyboardRequested) {
        if (keyboardRequested) {
            view.requestFocus()
            editorFocus.requestFocus()
            withFrameNanos { }
            keyboard?.show()
            // An explicit remote edit gesture requests the dialog's accepting Android view too.
            // The Compose controller is best-effort; keep this request after the state editor's
            // keyboard options have established its input session, never on initial focus.
            inputMethod?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        } else {
            keyboard?.hide()
        }
    }
    BackHandler(enabled = imeVisible) {
        keyboard?.hide()
        requestKeyboard(false)
    }
    androidx.compose.material3.OutlinedTextField(
        state = name,
        shape = MaterialTheme.shapes.large,
        colors = app.pictureshow.ui.look.fieldColors(),
        label = { Text(tr("Group name"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        enabled = !state.busy || state.departure != null || state.notice?.kind == SyncNoticeKind.LEFT,
        lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = { if (length > 200) replace(200, length, "") },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Go,
            showKeyboardOnFocus = keyboardRequested
        ),
        onKeyboardAction = {
            if (!state.busy && name.text.isNotBlank()) action("create", name.text.toString().trim())
            keyboard?.hide()
            requestKeyboard(false)
        },
        modifier = Modifier.fillMaxWidth().testTag("sync:name").focusRequester(editorFocus)
            .focusRequester(first)
            .onFocusChanged {
                if (!it.isFocused) {
                    select.clear()
                    requestKeyboard(false)
                }
            }
            .onPreviewKeyEvent { event ->
                if (select.handle(event) { requestKeyboard(true) }) {
                    true
                } else if (!keyboardRequested &&
                    !state.busy &&
                    name.text.isNotBlank() &&
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown
                ) {
                    createFocus.requestFocus()
                    true
                } else {
                    false
                }
            }
    )
}

@Composable
private fun SyncGroups(
    state: SyncPlayPresentation,
    action: (String, String?) -> Unit,
    tv: Boolean,
    first: FocusRequester,
    name: String,
    onName: (String) -> Unit,
    compactHeight: Boolean,
    compactEditing: Boolean,
    create: @Composable (Modifier) -> Unit,
    refreshFocus: FocusRequester,
    joinFocus: FocusRequester
) {
    val canCreate = state.groupList.canCreate
    val primaryGroup = state.groups.firstOrNull()?.id.takeIf { state.accessAllowed && !state.busy }
    val namePrimary = primaryGroup == null && state.accessAllowed && !state.busy && canCreate
    val fieldReveal = remember { BringIntoViewRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(fieldFocused, imeHeight) {
        if (fieldFocused) {
            withFrameNanos { }
            fieldReveal.bringIntoView()
        }
    }
    val mountedForm = remember { movableContentOf<@Composable () -> Unit> { it() } }
    val form: @Composable () -> Unit = {
        SyncHeading(tr("Create a group"), false)
        Layout(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            content = {
                OutlinedTextField(
                    name,
                    onName,
                    label = { Text(tr("Group name"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (!state.busy && name.isNotBlank()) action("create", name.trim()) }),
                    modifier = Modifier.testTag("sync:name").bringIntoViewRequester(fieldReveal)
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .then(if (namePrimary) Modifier.focusRequester(first) else Modifier)
                )
                if (compactHeight) create(Modifier)
            }
        ) { children, constraints ->
            val width = constraints.maxWidth
            val gap = 8.dp.roundToPx()
            val actionWidth = children.getOrNull(1)?.maxIntrinsicWidth(Constraints.Infinity)?.coerceAtMost(width) ?: 0
            val inline = children.size > 1 && width - actionWidth - gap >= 200.dp.roundToPx()
            val editorWidth = if (inline) width - actionWidth - gap else width
            val editor = children[0].measure(Constraints.fixedWidth(editorWidth))
            val button = children.getOrNull(1)?.measure(Constraints.fixedWidth(if (inline) actionWidth else width))
            val height = if (button ==
                null
            ) {
                editor.height
            } else if (inline) {
                maxOf(editor.height, button.height)
            } else {
                editor.height + gap + button.height
            }
            layout(width, constraints.constrainHeight(height)) {
                editor.placeRelative(0, if (inline) (height - editor.height) / 2 else 0)
                button?.placeRelative(
                    if (inline) editorWidth + gap else 0,
                    if (inline) {
                        (height - button.height) / 2
                    } else {
                        editor.height +
                            gap
                    }
                )
            }
        }
    }
    // A compact chooser always has its action beside the editor, even before IME insets arrive.
    // Empty choosers lead with creation at every touch height. Never reparent on keyboard changes.
    val formFirst = !tv && canCreate && state.groups.isEmpty()
    if (formFirst) mountedForm(form)
    if (!compactEditing) {
        if (state.accessAllowed && !(tv && canCreate)) {
            SyncText(tr("People on this server can see your group and members. No public invite link."), tv, small = true)
        }
        val accessNotice = when (state.access.notice) {
            SyncAccessNotice.CHECKING -> tr("Checking access…")
            SyncAccessNotice.UNKNOWN -> tr("Refresh to check whether your account can join groups.")
            SyncAccessNotice.UNAVAILABLE -> tr("Could not check access. Refresh to try again.")
            SyncAccessNotice.DENIED -> tr("Your account cannot join groups. Ask your server admin to turn on SyncPlay for your account.")
            SyncAccessNotice.ALLOWED -> null
        }
        accessNotice?.let {
            Row(
                Modifier.then(if (tv) Modifier.tvSettingsVisualBlock() else Modifier).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.busy) CircularProgressIndicator(Modifier.size(24.dp))
                if (tv) {
                    androidx.tv.material3.Text(it, Modifier.testTag("sync:access"))
                } else {
                    Text(it, Modifier.testTag("sync:access"))
                }
            }
            if (tv) Spacer(Modifier.height(8.dp))
        }
        if (state.accessAllowed && state.policy == "JoinGroups") {
            SyncText(tr("Your account can join existing groups. Ask your server admin about creating a group."), tv, small = true)
        }
        if (state.accessAllowed) SyncHeading(tr("Groups on this server"), tv)
        val groupRows: @Composable () -> Unit = {
            if (tv || !state.busy) {
                SyncSecondaryAction(
                    tr("Refresh groups"),
                    { action("refresh", null) },
                    tv,
                    Modifier.testTag("sync:refresh").then(
                        if (tv) {
                            Modifier.focusRequester(refreshFocus)
                        } else if (primaryGroup == null && !namePrimary) {
                            Modifier.focusRequester(first)
                        } else {
                            Modifier
                        }
                    ),
                    enabled = state.canRefresh,
                    refreshIcon = true
                )
            }
            when (state.groupList.state) {
                app.pictureshow.core.sync.SyncGroupListState.EMPTY -> {
                    if (tv) Spacer(Modifier.height(12.dp))
                    SyncText(tr("No groups are available on this server."), tv, Modifier.testTag("sync:empty"), small = tv)
                }
                // The error notice says the same thing when it is still up; this line stays once it's dismissed.
                app.pictureshow.core.sync.SyncGroupListState.FAILED -> if (state.notice?.kind != SyncNoticeKind.GROUPS_FAILED) {
                    if (tv) Spacer(Modifier.height(12.dp))
                    SyncText(
                        tr("Couldn't reach the server, so groups can't be shown. Refresh to try again."),
                        tv,
                        Modifier.testTag("sync:groups-failed"),
                        small = tv
                    )
                }
                else -> Unit
            }
            if (state.accessAllowed) {
                Column {
                    state.groups.forEach { group ->
                        val count = trn(group.members, "{n} person watching", "{n} people watching", "n" to counted(group.members))
                        val modifier = Modifier.testTag("sync:join:${group.id}").then(
                            if (primaryGroup == group.id) Modifier.focusRequester(if (tv) joinFocus else first) else Modifier
                        )
                        if (tv) {
                            TvSettingsRow(
                                group.name,
                                count,
                                modifier,
                                enabled = !state.busy,
                                onClick = { action("join", group.id) },
                                trailing = {
                                    androidx.tv.material3.Text(
                                        tr("Join"),
                                        style = TvMaterialTheme.typography.labelLarge
                                    )
                                }
                            )
                        } else {
                            ListItem(
                                headlineContent = { Text(group.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(count) },
                                modifier = modifier,
                                trailingContent = {
                                    FilledTonalButton(onClick = { action("join", group.id) }, enabled = !state.busy) {
                                        Text(tr("Join"))
                                    }
                                }
                            )
                        }
                    }
                }
            }
            if (tv && state.busy && !state.accessAllowed) {
                repeat(2) { TvSettingsRowPlaceholder(Modifier.testTag("sync:group-placeholder")) }
            }
        }
        if (tv) Column { groupRows() } else groupRows()
    }
    if (!tv && canCreate && !formFirst) mountedForm(form)
}

@OptIn(ExperimentalMaterial3Api::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun SyncJoined(
    state: SyncPlayPresentation,
    action: (String, String?) -> Unit,
    tv: Boolean,
    first: FocusRequester,
    waitFocus: FocusRequester,
    queueFocus: MutableMap<String, SyncQueueTarget>,
    usable: Boolean,
    transport: Boolean,
    hasRecovery: Boolean,
    notice: SyncNotice?,
    compactHeight: Boolean,
    bodyScroll: ScrollState,
    touchWindowSize: IntSize
) {
    val previousAvailable = syncDirectionAvailable(transport, state.queue.size, true, state.navigation)
    val nextAvailable = syncDirectionAvailable(transport, state.queue.size, false, state.navigation)
    var previousFocused by remember(state.server, state.viewer, state.groupId) { mutableStateOf(false) }
    var nextFocused by remember(state.server, state.viewer, state.groupId) { mutableStateOf(false) }
    var previousWasAvailable by remember(state.server, state.viewer, state.groupId) { mutableStateOf(previousAvailable) }
    var nextWasAvailable by remember(state.server, state.viewer, state.groupId) { mutableStateOf(nextAvailable) }
    // Capture ownership before disabling the node can clear focus during apply.
    // A later deliberate focus on an already-disabled arrow is not an availability transition.
    val recoverDisabledDirectionFocus = tv &&
        transport &&
        !hasRecovery &&
        (
            (previousWasAvailable && !previousAvailable && previousFocused) ||
                (nextWasAvailable && !nextAvailable && nextFocused)
            )
    SideEffect {
        previousWasAvailable = previousAvailable
        nextWasAvailable = nextAvailable
        if (recoverDisabledDirectionFocus) first.requestFocus()
    }
    val density = LocalDensity.current
    val touchReveal = remember(state.server, state.viewer, state.groupId, touchWindowSize, density.density, density.fontScale) {
        BringIntoViewRequester()
    }
    var touchTransportPlaced by remember(touchReveal) { mutableStateOf(false) }
    var initiallyRevealed by remember(touchReveal) { mutableStateOf(false) }
    val initialRevealAllowed = !tv &&
        transport &&
        !hasRecovery &&
        (notice == null || (notice.tone == SyncNoticeTone.INFO && notice.action == null))
    LaunchedEffect(touchReveal, touchTransportPlaced, initialRevealAllowed) {
        if (initialRevealAllowed && touchTransportPlaced && touchWindowSize != IntSize.Zero && !initiallyRevealed) {
            withFrameNanos { }
            touchReveal.bringIntoView()
            initiallyRevealed = true
        }
    }
    val groupName = state.groupName ?: tr("Your group")
    val peopleCount = state.participants.size
    val peopleText = trn(peopleCount, "{n} person watching", "{n} people watching", "n" to counted(peopleCount))
    if (tv) {
        Row(
            Modifier.tvSettingsVisualBlock().fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.tv.material3.Text(
                groupName,
                Modifier.weight(1f).alignByBaseline().testTag("sync:group").semantics { heading() },
                style = TvMaterialTheme.typography.headlineSmall.copy(lineBreak = LineBreak.Heading),
                maxLines = if (groupName.any { it.isWhitespace() }) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            androidx.tv.material3.Text(
                peopleText,
                Modifier.alignByBaseline().testTag("sync:people-count"),
                style = TvMaterialTheme.typography.bodyMedium,
                color = TvMaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Text(
            groupName,
            Modifier.padding(horizontal = 16.dp).testTag("sync:group").semantics { heading() },
            style = (if (compactHeight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall).copy(
                lineBreak = LineBreak.Heading
            ),
            maxLines = if (!compactHeight && groupName.any { it.isWhitespace() }) 2 else 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    val current = state.queue.firstOrNull { it.current }
    val currentTitle = if (state.queue.isEmpty()) {
        tr("Nothing playing yet")
    } else if (current == null) {
        tr("Title unavailable")
    } else {
        syncQueueTitle(current)
    }
    val titlePlaceholder = state.queue.isEmpty() || current == null || current.titleUnavailable
    val titleModifier = Modifier.padding(horizontal = 16.dp).testTag("sync:now-playing")
    if (tv) {
        androidx.tv.material3.Text(
            currentTitle,
            titleModifier.tvSettingsVisualBlock(),
            style = if (titlePlaceholder) TvMaterialTheme.typography.bodyLarge else TvMaterialTheme.typography.titleMedium,
            color = if (titlePlaceholder) {
                TvMaterialTheme.colorScheme.onSurfaceVariant
            } else {
                TvMaterialTheme.colorScheme.onSurface
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    } else {
        Text(
            currentTitle,
            titleModifier,
            style = if (compactHeight) {
                MaterialTheme.typography.bodyMedium
            } else if (titlePlaceholder) {
                MaterialTheme.typography.bodyLarge
            } else {
                MaterialTheme.typography.titleMedium
            },
            color = if (titlePlaceholder) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = if (compactHeight) 1 else 2,
            overflow = TextOverflow.Ellipsis
        )
    }
    val panelQuality = syncPanelQuality(state.quality, hasRecovery)
    if ((notice == null || state.phase !in setOf("Error", "Reconnecting")) && syncPhase(state.phase, state.waitReason) != SyncPhase.EMPTY) {
        val phase = syncPhaseText(state, tv)
        val status = if (panelQuality == SyncQuality.UNKNOWN) phase else "$phase\u00a0·\u00a0${syncQualityText(panelQuality)}"
        SyncText(status, tv, Modifier.testTag("sync:phase").semantics { liveRegion = LiveRegionMode.Polite }, small = compactHeight)
    }
    if (!tv) SyncText(peopleText, false, Modifier.testTag("sync:people-count"), small = true)
    if (tv && state.queue.isEmpty()) {
        SyncText(
            tr("Play something from your library for everyone."),
            true,
            Modifier.padding(top = 8.dp).testTag("sync:empty-next-step"),
            small = true
        )
    }
    if (tv && state.queue.isNotEmpty()) {
        SyncText(
            tr("Playback and queue are shared."),
            true,
            Modifier.padding(top = 8.dp).testTag("sync:personal"),
            small = true
        )
    }
    val local = when (state.localPlayback) {
        SyncLocalPlayback.UNAVAILABLE -> tr("Playback status unavailable")
        SyncLocalPlayback.PREPARING -> tr("Preparing playback…")
        SyncLocalPlayback.BUFFERING -> tr("Buffering")
        SyncLocalPlayback.READY -> tr("Ready")
    }
    if (syncShowsLocalPlayback(state.queue.size)) {
        SyncText(
            // For translators: "This device: Ready".
            tr("{device}: {status}", "device" to if (tv) tr("This TV") else tr("This device"), "status" to local),
            tv,
            Modifier.testTag("sync:local"),
            small = compactHeight
        )
    }
    if (!compactHeight &&
        state.quality != SyncQuality.UNKNOWN
    ) {
        SyncText(syncEstimateExplanation(tv), tv, small = true)
    }
    var topControlFocused by remember(state.groupId, transport) { mutableStateOf(false) }
    LaunchedEffect(tv, topControlFocused, state.groupId) {
        if (tv && topControlFocused) {
            withFrameNanos { }
            bodyScroll.scrollTo(0)
        }
    }
    if (state.queue.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().then(
                if (tv) {
                    Modifier.tvSettingsVisualBlock().padding(vertical = 8.dp)
                } else {
                    Modifier.bringIntoViewRequester(touchReveal)
                        .onPlaced { touchTransportPlaced = true }
                }
            ),
            horizontalArrangement = if (tv) Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally) else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SyncTransport(
                "previous",
                tr("Previous"),
                {
                    action("previous", null)
                },
                tv,
                Modifier.testTag("sync:previous").onFocusChanged {
                    previousFocused = it.isFocused
                },
                previousAvailable
            )
            val play = state.phase != "Playing"
            SyncTransport(
                if (play) "play" else "pause",
                if (play) tr("Play") else tr("Pause"),
                { action(if (play) "play" else "pause", null) },
                tv,
                Modifier.testTag(if (play) "sync:play" else "sync:pause").onFocusChanged {
                    if (transport) topControlFocused = it.isFocused
                }.then(
                    if (transport &&
                        !hasRecovery
                    ) {
                        Modifier.focusRequester(first)
                    } else {
                        Modifier
                    }
                ),
                transport,
                primary = true
            )
            SyncTransport(
                "next",
                trIn("the next title", "Next"),
                { action("next", null) },
                tv,
                Modifier.testTag("sync:next").onFocusChanged {
                    nextFocused = it.isFocused
                },
                nextAvailable
            )
        }
    }
    if (compactHeight &&
        state.quality != SyncQuality.UNKNOWN
    ) {
        SyncText(syncEstimateExplanation(tv), tv, small = true)
    }
    val waitSetting: @Composable () -> Unit = {
        SyncToggle(
            if (tv) tr("Wait for this TV") else tr("Wait for this device"),
            when {
                !usable -> tr("Available when connected and playback is ready.")
                tv -> tr("When off, the group does not wait for this TV.")
                else -> tr("When off, the group does not wait for this device.")
            },
            !state.ignoreWait,
            { action("ignore-wait", (!state.ignoreWait).toString()) },
            tv,
            Modifier.testTag("sync:ignore-wait").focusRequester(waitFocus).onFocusChanged {
                if (!transport &&
                    usable
                ) {
                    topControlFocused = it.hasFocus
                }
            }.then(
                if (usable &&
                    !transport &&
                    !hasRecovery
                ) {
                    Modifier.focusRequester(first)
                } else {
                    Modifier
                }
            ),
            usable
        )
        if (!tv) SyncText(tr("Group playback and queue are shared. Audio, subtitles and quality stay personal."), false, small = true)
    }
    val playbackSettings: @Composable () -> Unit = {
        if (tv) {
            androidx.tv.material3.Text(
                tr("Repeat"),
                Modifier.tvSettingsVisualBlock().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                style = TvMaterialTheme.typography.bodyLarge,
                color = TvMaterialTheme.colorScheme.onSurface
            )
        } else {
            SyncHeading(tr("Repeat"), false, compact = true)
        }
        val repeats = listOf(
            "RepeatNone" to trIn("repeat", "Off"),
            // For translators: repeats the title that is playing.
            "RepeatOne" to trIn("repeat", "One"),
            // For translators: repeats everything in the queue.
            "RepeatAll" to trIn("repeat", "All")
        )
        if (tv) {
            val repeatFocus = remember { List(3) { FocusRequester() } }
            Row(
                Modifier.padding(bottom = 8.dp).tvSettingsVisualBlock().fillMaxWidth().focusProperties {
                    onEnter = { if (usable) repeatFocus[repeats.indexOfFirst { it.first == state.repeat }.coerceAtLeast(0)].requestFocus() }
                }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeats.forEach { (value, label) ->
                    app.pictureshow.tv.FilterChip(
                        selected = state.repeat == value,
                        onClick = { action("repeat", value) },
                        enabled = usable,
                        modifier = Modifier.testTag("sync:repeat:$value").focusRequester(
                            repeatFocus[
                                repeats.indexOfFirst {
                                    it.first ==
                                        value
                                }
                            ]
                        ),
                        leadingIcon = if (state.repeat ==
                            value
                        ) {
                            (
                                {
                                    androidx.tv.material3.Icon(touchActionIcon("check"), null, Modifier.size(18.dp))
                                }
                                )
                        } else {
                            null
                        }
                    ) {
                        androidx.tv.material3.Text(label)
                    }
                }
            }
        } else {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                repeats.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = state.repeat == value,
                        onClick = { action("repeat", value) },
                        enabled = usable,
                        shape = SegmentedButtonDefaults.itemShape(index, repeats.size),
                        modifier = Modifier.testTag("sync:repeat:$value")
                    ) {
                        Text(label)
                    }
                }
            }
        }
        SyncToggle(
            tr("Shuffle"),
            null,
            state.shuffle == "Shuffle",
            { action("shuffle", if (state.shuffle == "Shuffle") "Sorted" else "Shuffle") },
            tv,
            Modifier.testTag("sync:shuffle"),
            usable
        )
    }
    val queue: @Composable () -> Unit = {
        SyncHeading(tr("Group queue"), tv)
        if (state.queue.isEmpty()) SyncText(tr("Play a movie, episode or song while you're in this group, and it starts for everyone."), tv)
        Column {
            state.queue.forEach { entry ->
                key(entry.id) {
                    val title = syncQueueTitle(entry)
                    val current = if (entry.current) tr("Now playing") else null
                    val remove = tr("Remove {title} from the group queue", "title" to title)
                    if (tv) {
                        val entryTarget = remember { SyncQueueTarget() }
                        val placedQueue = state.queue.map { it.id }
                        SideEffect { queueFocus[entry.id] = entryTarget }
                        Row(Modifier.tvSettingsVisualBlock().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TvSettingsRow(
                                title,
                                current,
                                Modifier.weight(1f).testTag("sync:entry:${entry.id}").focusRequester(entryTarget.focus)
                                    .bringIntoViewRequester(entryTarget.reveal).onPlaced { entryTarget.placedQueue = placedQueue },
                                enabled = usable,
                                selected = entry.current,
                                titleMaxLines = 2,
                                onClick = { action("select-entry", entry.id) }
                            )
                            SyncTransport("remove", remove, {
                                action("remove-entry", entry.id)
                            }, true, Modifier.testTag("sync:remove:${entry.id}"), usable)
                        }
                    } else {
                        val rowColor = if (entry.current) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                        ListItem(
                            headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = current?.let { { Text(it) } },
                            colors = ListItemDefaults.colors(containerColor = rowColor),
                            trailingContent = {
                                IconButton(onClick = {
                                    action("remove-entry", entry.id)
                                }, enabled = usable, modifier = Modifier.testTag("sync:remove:${entry.id}")) {
                                    Icon(syncIcon("remove"), remove)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("sync:entry:${entry.id}")
                                .clickable(enabled = usable) { action("select-entry", entry.id) }
                        )
                    }
                }
            }
        }
    }
    val roster: @Composable () -> Unit = {
        SyncHeading(tr("People watching"), tv)
        SyncText(tr("Jellyfin shares names only, not who is ready."), tv, small = true)
        val people = syncPeople(state.participants)
        Column {
            people.names.forEachIndexed { index, person ->
                if (tv) {
                    TvSettingsRow(person, null, Modifier.testTag("sync:participant:$index"), readOnly = true, titleMaxLines = 1, onClick = {
                    })
                } else {
                    ListItem(headlineContent = {
                        Text(person, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }, modifier = Modifier.testTag("sync:participant:$index"))
                }
            }
            val remaining = people.remaining
            if (remaining > 0) {
                val more = trn(remaining, "+{n} more person", "+{n} more people", "n" to counted(remaining))
                if (tv) TvSettingsRow(more, null, readOnly = true, onClick = {}) else SyncText(more, false, small = true)
            }
        }
    }
    if (tv) {
        // Section labels explain scope without changing Play → Wait → Repeat → Shuffle.
        TvSettingsSectionHeader(
            tr("Your settings"),
            Modifier.testTag("sync:personal-scope"),
            supportingText = tr("Choose whether the group waits for this TV.")
        )
        waitSetting()
        TvSettingsSectionHeader(
            tr("Group playback"),
            Modifier.testTag("sync:group-scope"),
            supportingText = tr("Changes here apply to everyone.")
        )
        playbackSettings()
        queue()
        roster()
    } else {
        // Shared media leads; a large personal row must not imply the end of this scrollable page.
        queue()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SyncHeading(tr("Group playback"), false, Modifier.testTag("sync:group-scope"), compact = true)
            SyncText(tr("Changes here apply to everyone."), false, small = true)
        }
        playbackSettings()
        roster()
        SyncHeading(tr("Your settings"), false)
        waitSetting()
    }
}

/** Both panel and queue use account-filtered metadata; unavailable always wins over a stale title. */
@Composable
private fun syncQueueTitle(entry: SyncPlayQueueRow): String = when {
    entry.titleUnavailable -> tr("Title unavailable")
    !entry.title.isNullOrBlank() -> entry.title
    else -> tr("Loading…")
}

@Composable
private fun SyncToggle(
    title: String,
    supporting: String?,
    checked: Boolean,
    onToggle: () -> Unit,
    tv: Boolean,
    modifier: Modifier,
    enabled: Boolean
) {
    if (tv) {
        TvSettingsToggleRow(title, checked, modifier, supporting, enabled) { onToggle() }
    } else {
        val headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
        val supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else .38f)
        Box(modifier) {
            ListItem(
                headlineContent = { Text(title) },
                supportingContent = supporting?.let { { Text(it) } },
                colors = ListItemDefaults.colors(
                    headlineColor = headlineColor,
                    supportingColor = supportingColor
                ),
                trailingContent = {
                    Switch(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.clearAndSetSemantics {})
                },
                modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch) { onToggle() }
            )
        }
    }
}

@Composable
private fun SyncTransport(
    kind: String,
    label: String,
    onClick: () -> Unit,
    tv: Boolean,
    modifier: Modifier,
    enabled: Boolean,
    primary: Boolean = false
) {
    if (tv) {
        app.pictureshow.tv.IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.size(if (primary) 56.dp else 48.dp),
            rest = Rest.Clear
        ) {
            androidx.tv.material3.Icon(syncIcon(kind), label, Modifier.size(24.dp))
        }
    } else {
        if (primary) {
            FilledIconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(56.dp)) {
                Icon(syncIcon(kind), label, Modifier.size(24.dp))
            }
        } else {
            IconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(48.dp)) {
                Icon(syncIcon(kind), label, Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun SyncSecondaryAction(
    label: String,
    onClick: () -> Unit,
    tv: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    refreshIcon: Boolean = false
) {
    if (tv) {
        TvSettingsRow(
            label,
            null,
            modifier,
            enabled = enabled,
            onClick = onClick
        )
    } else {
        TextButton(onClick = onClick, modifier = modifier.padding(start = 4.dp), enabled = enabled) {
            Text(label)
            if (refreshIcon) {
                Spacer(Modifier.size(8.dp))
                Icon(syncIcon("refresh"), null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SyncHeading(text: String, tv: Boolean, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (tv) {
        TvSettingsSectionHeader(text, modifier)
    } else {
        Text(
            text,
            modifier.padding(horizontal = 16.dp).padding(top = 12.dp).semantics {
                heading()
            },
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge
        )
    }
}

@Composable
private fun SyncText(text: String, tv: Boolean, modifier: Modifier = Modifier, small: Boolean = false) {
    if (tv) {
        androidx.tv.material3.Text(
            text,
            modifier.tvSettingsVisualBlock().padding(horizontal = 16.dp),
            style = if (small) TvMaterialTheme.typography.bodyMedium else TvMaterialTheme.typography.bodyLarge,
            color = if (small) TvMaterialTheme.colorScheme.onSurfaceVariant else TvMaterialTheme.colorScheme.onSurface
        )
    } else {
        Text(
            text,
            modifier.padding(horizontal = 16.dp),
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
internal fun syncPhaseText(state: SyncPlayPresentation, tv: Boolean = usesTvInterface(LocalContext.current)): String =
    when (syncPhase(state.phase, state.waitReason)) {
        SyncPhase.JOINING -> tr("Joining the group…")
        SyncPhase.WAITING_BUFFER -> tr("Waiting for everyone to be ready")
        SyncPhase.WAITING_SEEK -> tr("Waiting after a group seek.")
        SyncPhase.WAITING -> tr("Waiting for the group…")
        SyncPhase.PLAYING -> tr("Playing with the group")
        SyncPhase.PAUSED -> tr("Paused by the group")
        SyncPhase.RECONNECTING -> tr("Reconnecting…")
        SyncPhase.LEAVING -> tr("Leaving the group…")
        SyncPhase.ERROR -> syncPlaybackError(tv)
        SyncPhase.EMPTY -> tr("Nothing playing yet")
    }

internal fun syncQualityText(quality: SyncQuality): String = when (quality) {
    SyncQuality.UNKNOWN -> tr("Sync estimate unavailable")
    SyncQuality.IN_SYNC -> tr("Looks in sync")
    SyncQuality.CATCHING_UP -> tr("Catching up")
    SyncQuality.OUT_OF_SYNC -> tr("Out of sync · Rejoin")
}

@Composable
private fun SyncNoticeBanner(
    state: SyncPlayPresentation,
    notice: SyncNotice,
    action: (String, String?) -> Unit,
    tv: Boolean,
    first: FocusRequester?,
    modifier: Modifier = Modifier,
    pinned: Boolean = false
) {
    val message = if (notice.kind == SyncNoticeKind.DEPARTURE) {
        syncDepartureText(state, tv)
    } else {
        when (notice.kind) {
            SyncNoticeKind.ACCESS_FAILED -> tr("Could not check access. Refresh to try again.")
            SyncNoticeKind.GROUPS_FAILED -> tr("Could not load groups. Refresh to try again.")
            SyncNoticeKind.REJOIN -> syncLostText(notice.tone, tv)
            SyncNoticeKind.PREPARING -> tr("Preparing playback…")
            SyncNoticeKind.LIBRARY_DENIED -> tr("This title is unavailable to your account. Leave the group to keep watching on your own.")
            SyncNoticeKind.CONNECTION -> tr("Waiting for a server connection. Try again when connected.")
            SyncNoticeKind.SOURCE_UNAVAILABLE ->
                tr("Watch together needs an online movie, episode or song. Leave the group to play this source separately.")
            SyncNoticeKind.CHECK_ACCESS -> tr("Refresh to check whether your account can join groups.")
            SyncNoticeKind.ACCESS_DENIED ->
                tr("Your account cannot join groups. Ask your server admin to turn on SyncPlay for your account.")
            SyncNoticeKind.REQUEST_FAILED -> tr("The server didn't answer the group. Try again.")
            SyncNoticeKind.REQUEST_DENIED -> tr("The server denied this group request.")
            SyncNoticeKind.SNAPSHOT -> tr("The group has not finished loading. Rejoin to try again.")
            SyncNoticeKind.LEFT, SyncNoticeKind.DEPARTURE -> syncLeft(tv)
            SyncNoticeKind.LEAVE_UNCONFIRMED -> syncLeaveUnconfirmed(tv)
            SyncNoticeKind.SPEED -> tr("Speed is fixed at 1× while watching together.")
            SyncNoticeKind.CLOCK -> syncLostText(notice.tone, tv)
            SyncNoticeKind.QUEUE_PENDING -> tr("Waiting for the group queue to update…")
            SyncNoticeKind.GROUP_UNAVAILABLE -> tr("This group is no longer available. Leave it, then choose another group.")
            SyncNoticeKind.PLAYBACK_FAILED -> syncPlaybackError(tv)
        }
    }
    val isError = notice.tone == SyncNoticeTone.ERROR
    val background = if (tv) {
        if (isError) TvMaterialTheme.colorScheme.errorContainer else TvMaterialTheme.colorScheme.surfaceVariant
    } else if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val foreground = if (tv) {
        if (isError) TvMaterialTheme.colorScheme.onErrorContainer else TvMaterialTheme.colorScheme.onSurface
    } else if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier.then(if (tv) Modifier.tvSettingsVisualBlock() else Modifier).padding(horizontal = if (tv) 0.dp else 16.dp)
            .padding(top = 0.dp, bottom = if (tv && !pinned) 8.dp else 0.dp).fillMaxWidth()
            .clip(
                if (tv) TvMaterialTheme.shapes.medium else MaterialTheme.shapes.medium
            ).background(background).padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("sync:status").semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (notice.tone != SyncNoticeTone.INFO) Icon(syncIcon("warning"), null, tint = foreground, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tv) androidx.tv.material3.Text(message, color = foreground) else Text(message, color = foreground)
            if (notice.kind == SyncNoticeKind.DEPARTURE &&
                state.departure?.cause == app.pictureshow.core.sync.SyncDepartureCause.MANUAL_LEAVE
            ) {
                state.departure.groupName?.let { name ->
                    val context = tr("Former group: {group}", "group" to name)
                    if (tv) {
                        androidx.tv.material3.Text(context, color = foreground, style = TvMaterialTheme.typography.bodyMedium)
                    } else {
                        Text(context, color = foreground, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            notice.action?.takeUnless { it == SyncNoticeAction.LEAVE }?.let { recovery ->
                val label = if (recovery == SyncNoticeAction.REJOIN) tr("Rejoin") else tr("Refresh groups")
                val invoke = {
                    when (recovery) {
                        SyncNoticeAction.REJOIN -> if (state.groupId != null) action("join", state.groupId) else action("leave", null)
                        SyncNoticeAction.REFRESH -> action("refresh", null)
                        SyncNoticeAction.LEAVE -> Unit // The only Leave action is the pinned footer.
                    }
                }
                val target = Modifier.testTag("sync:recovery").then(if (first != null) Modifier.focusRequester(first) else Modifier)
                if (tv) {
                    app.pictureshow.tv.Button(
                        onClick = invoke,
                        modifier = target,
                        rest = Rest.Clear
                    ) { androidx.tv.material3.Text(label) }
                } else {
                    OutlinedButton(
                        onClick = invoke,
                        modifier = target
                    ) { Text(label) }
                }
            }
        }
    }
}

/** Kept outside the ordinary control overlay, so group status remains visible when controls hide. */
@Composable
internal fun SyncPlayerChip(sync: SyncPlayHost?, modifier: Modifier = Modifier, tv: Boolean = false) {
    if (sync == null) return
    val state by sync.state.collectAsState()
    if (state.groupId == null && state.phase != "Reconnecting") return
    SyncPlayerStatusChip(state, sync::show, modifier, tv)
}

/** Status and context have their own rows; separators never become orphaned lines. */
@Composable
internal fun SyncPlayerStatusChip(state: SyncPlayPresentation, onOpen: () -> Unit, modifier: Modifier = Modifier, tv: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val contextColor = if (tv) {
        if (focused) TvMaterialTheme.colorScheme.inverseOnSurface else TvMaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val count = trn(state.participants.size, "{n} person watching", "{n} people watching", "n" to counted(state.participants.size))
    val name = state.groupName ?: tr("Your group")
    val phase = if (syncPhase(state.phase, state.waitReason) ==
        SyncPhase.EMPTY
    ) {
        tr("Group: nothing playing yet")
    } else {
        syncPhaseText(state, tv)
    }
    val quality = syncQualityText(state.quality)
    val displayedQuality = quality.takeIf { state.phase in setOf("Playing", "Paused") && syncChipShowsQuality(state.quality) }
    val content: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tv) {
                androidx.tv.material3.Icon(syncIcon("group"), null, Modifier.size(20.dp).testTag("sync:chip-icon"))
            } else {
                Icon(syncIcon("group"), null, Modifier.size(20.dp).testTag("sync:chip-icon"))
            }
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SyncChipStatus(phase, displayedQuality, tv)
                SyncChipContext(name, count, tv, contextColor)
            }
        }
    }
    if (tv) {
        app.pictureshow.tv.Button(
            onClick = onOpen,
            modifier = modifier.onFocusChanged { focused = it.hasFocus }.testTag("sync:player-chip").semantics {
                liveRegion =
                    LiveRegionMode.Polite
            }
        ) { content() }
    } else {
        Surface(tonalElevation = 6.dp, shape = MaterialTheme.shapes.medium, modifier = modifier.testTag("sync:player-chip")) {
            TextButton(onClick = onOpen, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { content() }
        }
    }
}

/** Acknowledges actual clipped placement, never composition or disposal. */
internal fun Modifier.syncDeparturePresentation(id: Long, onPresented: (Long) -> Unit): Modifier = onGloballyPositioned { coordinates ->
    if (coordinates.isAttached) {
        val visible = coordinates.boundsInWindow()
        val window = coordinates.findRootCoordinates().boundsInWindow()
        if (!visible.isEmpty && !window.isEmpty && visible.overlaps(window)) onPresented(id)
    }
}

private fun syncDepartureText(state: SyncPlayPresentation, tv: Boolean): String {
    val departure = state.departure ?: return syncLeft(tv)
    val group = departure.groupName
    return when (departure.cause) {
        app.pictureshow.core.sync.SyncDepartureCause.MANUAL_LEAVE -> syncLeft(tv)
        app.pictureshow.core.sync.SyncDepartureCause.PLAYBACK_STOPPED ->
            if (group == null) {
                tr("You left the group when you stopped playback.")
            } else {
                tr("You left {group} when you stopped playback.", "group" to group)
            }
        app.pictureshow.core.sync.SyncDepartureCause.PLAYBACK_ENDED ->
            if (group == null) {
                tr("You left the group when playback ended.")
            } else {
                tr("You left {group} when playback ended.", "group" to group)
            }
        app.pictureshow.core.sync.SyncDepartureCause.PLAYBACK_CLOSED ->
            if (group == null) {
                tr("You left the group when you closed playback.")
            } else {
                tr("You left {group} when you closed playback.", "group" to group)
            }
        app.pictureshow.core.sync.SyncDepartureCause.EXTERNAL_ROUTE ->
            if (group == null) tr("You left the group to cast.") else tr("You left {group} to cast.", "group" to group)
        app.pictureshow.core.sync.SyncDepartureCause.MEMBERSHIP_LOST ->
            if (group == null) tr("You’re no longer in the group.") else tr("You’re no longer in {group}.", "group" to group)
    }
}

private fun syncLeft(tv: Boolean): String =
    if (tv) tr("You left the group. This TV is paused.") else tr("You left the group. This device is paused.")

private fun syncLeaveExplanation(tv: Boolean): String = if (tv) tr("Leaving pauses this TV.") else tr("Leaving pauses this device.")

private fun syncLeaveUnconfirmed(tv: Boolean): String = if (tv) {
    tr("This TV is paused. Leaving was not confirmed. Connect again and choose Leave group.")
} else {
    tr("This device is paused. Leaving was not confirmed. Connect again and choose Leave group.")
}

private fun syncEstimateExplanation(tv: Boolean): String = if (tv) {
    tr("Sync is estimated from this TV. Other devices may differ.")
} else {
    tr("Sync is estimated from this device. Other devices may differ.")
}

private fun syncPlaybackError(tv: Boolean): String = if (tv) {
    tr("Playback couldn't start on this TV. Leave the group and join again to retry.")
} else {
    tr("Playback couldn't start on this device. Leave the group and join again to retry.")
}

private fun syncLostText(tone: SyncNoticeTone, tv: Boolean): String = when {
    tone != SyncNoticeTone.WARNING -> tr("Lost sync with the group. Rejoin to catch up.")
    tv -> tr("This TV is out of sync with the group. Rejoin to catch up.")
    else -> tr("This device is out of sync with the group. Rejoin to catch up.")
}

// Not shown: only in the debug fixture.
private fun syncFixtureText(preset: String): String = "UI fixture · $preset"

/** One real native text layout preserves introspection while wrapping only between known phrases. */
@Composable
private fun SyncChipStatus(phase: String, quality: String?, tv: Boolean) {
    val style = if (tv) TvMaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall
    val color = if (tv) androidx.tv.material3.LocalContentColor.current else MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    SubcomposeLayout { constraints ->
        val inline = if (quality == null) phase else "$phase · $quality"
        val fits =
            quality == null || measurer.measure(inline, style = style, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
        val text = if (fits) inline else "$phase\n$quality"
        val status = subcompose("status") {
            SyncChipText(text, tv, style, color, Modifier.testTag("sync:chip-status"), maxLines = 2, softWrap = quality == null)
        }.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.constrainWidth(status.width), constraints.constrainHeight(status.height)) {
            status.placeRelative(0, 0)
        }
    }
}

@Composable
private fun SyncChipText(
    text: String,
    tv: Boolean,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    softWrap: Boolean = false
) {
    if (tv) {
        androidx.tv.material3.Text(
            text,
            modifier,
            color = color,
            style = style,
            maxLines = maxLines,
            softWrap = softWrap,
            overflow = TextOverflow.Ellipsis
        )
    } else {
        Text(text, modifier, color = color, style = style, maxLines = maxLines, softWrap = softWrap, overflow = TextOverflow.Ellipsis)
    }
}

/** Reserve the count, then measure a useful name instead of exposing a weighted ellipsis box. */
@Composable
private fun SyncChipContext(name: String, count: String, tv: Boolean, color: Color) {
    val style = if (tv) TvMaterialTheme.typography.bodySmall else MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    val boundaries = remember(name) { syncNameGraphemeEnds(name) }
    SubcomposeLayout { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val countRun = subcompose("count") {
            SyncChipText(count, tv, style, color, Modifier.testTag("sync:chip-count"))
        }.single().measure(loose)
        val separator = subcompose("separator") {
            SyncChipText("·", tv, style, color, Modifier.clearAndSetSemantics {})
        }.single().measure(loose)
        val gap = 8.dp.roundToPx()
        val budget = (constraints.maxWidth - countRun.width - separator.width - gap * 2).coerceAtLeast(0)
        fun fits(text: String): Boolean = measurer.measure(text, style = style, maxLines = 1, softWrap = false).size.width <= budget
        val shown = syncChipName(name, boundaries, ::fits)
        val nameRun = shown?.let { visible ->
            subcompose("name") {
                SyncChipText(visible, tv, style, color, Modifier.testTag("sync:chip-name"))
            }.single().measure(Constraints(maxWidth = budget))
        }
        val width = countRun.width + if (nameRun == null) 0 else nameRun.width + separator.width + gap * 2
        val height = maxOf(countRun.height, nameRun?.height ?: 0, if (nameRun == null) 0 else separator.height)
        layout(constraints.constrainWidth(width), constraints.constrainHeight(height)) {
            if (nameRun != null) {
                nameRun.placeRelative(0, (height - nameRun.height) / 2)
                separator.placeRelative(nameRun.width + gap, (height - separator.height) / 2)
            }
            countRun.placeRelative(if (nameRun == null) 0 else nameRun.width + separator.width + gap * 2, (height - countRun.height) / 2)
        }
    }
}

/** ICU supplies extended character boundaries; API23 safely omits unproven non-ASCII prefixes. */
private fun syncNameGraphemeEnds(name: String): List<Int> {
    if (android.os.Build.VERSION.SDK_INT < 24) return if (name.all { it.code in 32..126 }) (1..name.length).toList() else emptyList()
    val iterator = android.icu.text.BreakIterator.getCharacterInstance(java.util.Locale.getDefault())
    iterator.setText(name)
    val ends = mutableListOf<Int>()
    var end = iterator.next()
    while (end != android.icu.text.BreakIterator.DONE) {
        ends += end
        end = iterator.next()
    }
    return ends
}

/** A keyed native row survives recomposition; placement belongs to an authoritative queue revision. */
private class SyncQueueTarget {
    val focus = FocusRequester()
    val reveal = BringIntoViewRequester()
    var placedQueue by mutableStateOf<List<String>?>(null)
}
