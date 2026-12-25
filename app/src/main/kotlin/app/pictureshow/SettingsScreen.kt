/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pictureshow.core.SettingsGroup
import app.pictureshow.core.settingsGroups
import app.pictureshow.core.tr
import app.pictureshow.tv.LocalOnWhite
import app.pictureshow.tv.Rest
import app.pictureshow.tv.Surface
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType

/** Below this a second column would squeeze both; the groups and the open group take turns instead. */
private val TWO_PANE_WIDTH = 640.dp

private fun SettingsEnv.groups(): List<SettingsGroup> = settingsGroups(downloads = downloads != null)

/**
 * SET-25 on TV: the groups on one side, the open one on the other. Moving through the groups shows each; Right or OK goes
 * in, and Left or Back comes out to the group it belongs to.
 */
@Composable
internal fun TvSettings(env: SettingsEnv, start: SettingsGroup = SettingsGroup.Account, onBack: () -> Unit) {
    val groups = env.groups()
    var open by rememberSaveable { mutableStateOf(start) }
    val returning = rememberSettingsReturn()
    val rows = remember { SettingsGroup.entries.associateWith { FocusRequester() } }
    val page = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val inward = if (rtl) Key.DirectionLeft else Key.DirectionRight
    val outward = if (rtl) Key.DirectionRight else Key.DirectionLeft
    fun out() = runCatching { rows.getValue(open).requestFocus() }
    BackHandler { if (inside) out() else onBack() }
    Row(
        Modifier.fillMaxSize().background(AppBackground).padding(horizontal = 36.dp).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) returning.pressed()
            false
        },
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(Modifier.width(244.dp)) {
            androidx.tv.material3.Text(
                tr("Settings"),
                style = TvPageName,
                modifier = Modifier.padding(start = 12.dp, top = TvLook.marginTop, bottom = 12.dp).semantics { heading() }
            )
            TvSettingsList(Modifier.testTag("settings:groups"), contentTopPadding = 4.dp, fill = AppBackground) {
                groups.forEach { group ->
                    TvGroup(
                        group,
                        selected = group == open,
                        Modifier.focusRequester(rows.getValue(group)).testTag("settings:group:${group.name}")
                            .semantics { role = Role.Tab }
                            .onFocusChanged { if (it.isFocused && !returning.travelling) open = group }
                            .onPreviewKeyEvent { event ->
                                val enter = event.key == inward
                                if (enter && event.type == KeyEventType.KeyDown) runCatching { page.requestFocus() }
                                enter
                            }
                    ) { runCatching { page.requestFocus() } }
                }
            }
        }
        CompositionLocalProvider(LocalSettingsReturn provides returning, LocalTvChoiceStepping provides false) {
            key(open) {
                val sample = if (open == SettingsGroup.Appearance) rememberAppearanceSample() else null
                Column(Modifier.weight(1f)) {
                    // It stays while the rows move, so each change shows as it is made.
                    if (sample != null) {
                        Box(Modifier.padding(start = 12.dp, end = 12.dp, top = TvLook.marginTop)) {
                            AppearancePreview(sample, touch = false)
                        }
                    }
                    TvSettingsList(
                        Modifier.weight(1f).semantics { paneTitle = open.title }.testTag("settings:page:${open.name}")
                            .onFocusChanged { inside = it.hasFocus }
                            .onKeyEvent { event ->
                                val leave = event.key == outward
                                if (leave && event.type == KeyEventType.KeyDown) out()
                                leave
                            }
                            .focusRequester(page).focusGroup(),
                        // Rows alone start level with the groups.
                        contentTopPadding = if (sample != null) 14.dp else 80.dp,
                        fill = AppBackground
                    ) { SettingsGroupPage(open, env, touch = false) }
                }
            }
        }
    }
    // A page opened from here lands back on the row that opened it; otherwise the group list has the focus.
    LaunchedEffect(Unit) { if (!returning.due) out() }
}

/** The open group keeps its amber icon and white name while the remote is in its page. */
@Composable
private fun TvGroup(group: SettingsGroup, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = modifier.fillMaxWidth().semantics { this.selected = selected },
    rest = Rest.Clear,
    tint = if (selected) DarkLook.text else DarkLook.second
) {
    Row(
        Modifier.heightIn(min = 38.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val ink = androidx.tv.material3.LocalContentColor.current
        androidx.tv.material3.Icon(
            settingsIcon(group),
            contentDescription = null,
            Modifier.size(18.dp),
            tint = if (selected && !LocalOnWhite.current) DarkLook.amber else ink
        )
        androidx.tv.material3.Text(group.title, Modifier.weight(1f), style = TvType.button)
    }
}

/** SET-25 on phones and tablets: the groups, and the open one beside them where there is room or after them where not. */
@Composable
internal fun TouchSettings(env: SettingsEnv, start: SettingsGroup? = null, taps: Int = 0) {
    val groups = env.groups()
    var open by rememberSaveable { mutableStateOf(start) }
    var inner by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val pages = rememberSaveableStateHolder()
    var seenTaps by rememberSaveable { mutableIntStateOf(taps) }
    LaunchedEffect(taps) {
        if (taps != seenTaps) {
            open = start
            inner = null
            seenTaps = taps
        }
    }
    BackHandler(enabled = inner != null) { inner = null }
    CompositionLocalProvider(LocalSettingsInnerPage provides { inner = it }) {
        TouchSettingsPanes(env, groups, open, inner, pages, { inner = null }) {
            open = it
            inner = null
        }
    }
}

@Composable
private fun TouchSettingsPanes(
    env: SettingsEnv,
    groups: List<SettingsGroup>,
    open: SettingsGroup?,
    inner: SettingsPage?,
    pages: SaveableStateHolder,
    onInnerBack: () -> Unit,
    onOpen: (SettingsGroup?) -> Unit
) {
    @Composable
    fun Group(group: SettingsGroup, onBack: (() -> Unit)?) = pages.SaveableStateProvider(inner ?: group) {
        if (inner != null) {
            TouchPage(inner.title, onBack = onInnerBack) { Column { TouchSettingsInnerPage(inner, env.state.local, env.onLocal) } }
        } else {
            TouchPage(group.title, onBack) { TouchGroupContent(group, env) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= TWO_PANE_WIDTH) {
            val shown = open?.takeIf { it in groups } ?: SettingsGroup.Account
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
                Column(Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 12.dp, top = 20.dp)) {
                    Text(
                        tr("Settings"),
                        Modifier.padding(start = 16.dp, bottom = 12.dp).semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium
                    )
                    groups.forEach { group -> TouchGroupTab(group, group == shown) { onOpen(group) } }
                }
                Box(Modifier.weight(1f, fill = false).widthIn(max = 720.dp).testTag("settings:page:${shown.name}")) {
                    Group(shown, null)
                }
            }
        } else {
            val shown = open?.takeIf { it in groups }
            BackHandler(enabled = shown != null && inner == null) { onOpen(null) }
            if (shown != null) {
                Group(shown) { onOpen(null) }
            } else {
                pages.SaveableStateProvider("groups") {
                    TouchPage(tr("Settings")) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            groups.forEach { group -> TouchGroupRow(group) { onOpen(group) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TouchGroupContent(group: SettingsGroup, env: SettingsEnv) {
    // Rows sit against each other; only a heading opens a gap.
    Column { SettingsGroupPage(group, env, touch = true) }
}

@Composable
private fun TouchGroupRow(group: SettingsGroup, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchLook.settingsRow).testTag("touch:settings:group:${group.name}")
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(settingsIcon(group), contentDescription = null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(group.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(
            touchActionIcon("chevron-right"),
            contentDescription = null,
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TouchGroupTab(group: SettingsGroup, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(TouchLook.panelRadius))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick).testTag("touch:settings:group:${group.name}")
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(settingsIcon(group), contentDescription = null, Modifier.size(24.dp), tint = ink)
        Text(group.title, style = MaterialTheme.typography.bodyLarge, color = ink)
    }
}
