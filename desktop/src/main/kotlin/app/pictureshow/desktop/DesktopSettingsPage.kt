/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.ui.*
import java.util.concurrent.ConcurrentHashMap

/** D-15: "Original" means the file plays as it is unless this computer can't decode it. */
internal const val VIDEO_QUALITY_ORIGINAL = "Original (no conversion unless needed)"
internal const val VIDEO_QUALITY_CAPTION = "Lower it if playback stutters. A cap below the file's bitrate makes the server convert it."

@Composable
internal fun SettingsPage(state: DesktopState, c: DesktopController, onSignOut: () -> Unit) {
    val groups = settingsGroups(downloads = true)
    val selected = state.settingsGroup
    val shown = selected ?: groups.first()
    val pages = rememberSaveableStateHolder()
    val menuScroll = rememberScrollState()
    val page = remember { FocusRequester() }
    val targets = remember { groups.associateWith { FocusRequester() } }
    var returning by remember { mutableStateOf<SettingsGroup?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 820.dp && LocalDensity.current.fontScale < 1.6f
        val showMenu = wide || selected == null
        LaunchedEffect(wide, selected) {
            if (!wide && selected != null) returning = selected
            if (selected != null && state.settingsNested != !wide) c.selectSettingsGroup(selected, !wide)
            if (selected == null && returning != null) {
                withFrameNanos { }
                returning?.let { targets.getValue(it).requestFocus() }
                returning = null
            }
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            if (showMenu) Box(if (wide) Modifier.width(272.dp) else Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(menuScroll).padding(start = 4.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CatalogHeading("Settings", Modifier.padding(start = 12.dp, bottom = 12.dp))
                    groups.forEach { group ->
                        val active = wide && group == shown
                        val shape = RoundedCornerShape(12.dp)
                        Surface(onClick = {
                            if (!wide) returning = group
                            c.selectSettingsGroup(group, !wide)
                        }, shape = shape, color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth().focusRequester(targets.getValue(group))
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionRight) false
                                    else {
                                        returning = group
                                        c.selectSettingsGroup(group, !wide)
                                        if (wide && group == shown) page.requestFocus()
                                        true
                                    }
                                }.controlFocus(shape).probe("jump:${group.name}").semantics { this.selected = active }) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Icon(settingsIcon(group), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(group.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (!wide) Text("›", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(menuScroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            if (wide || selected != null) pages.SaveableStateProvider(shown.name) {
                val scroll = rememberScrollState()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxWidth().widthIn(max = 800.dp).verticalScroll(scroll)
                        .padding(start = 8.dp, end = 22.dp, top = 18.dp, bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        CatalogHeading(shown.title, Modifier.focusRequester(page).controlFocus(RoundedCornerShape(6.dp))
                            .probe("settings:heading").focusable())
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        GroupSettings(shown, state, c, onSignOut)
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
                LaunchedEffect(shown, wide) {
                    if (!wide || returning == shown) {
                        withFrameNanos { }
                        page.requestFocus()
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupSettings(group: SettingsGroup, state: DesktopState, c: DesktopController, onSignOut: () -> Unit) {
    val s = state.settings
    when (group) {
        SettingsGroup.Account -> {
            SettingRow(state.account?.user?.name ?: "Signed out", spokenServerName(state.account?.server?.name)) {
                OutlinedButton(onClick = c::accounts, modifier = Modifier.controlFocus().probe("settings:switch")) { Text("Switch user") }
            }
            ProfilePinSettingsSection(state, c)
            QuickConnectApprovalSection(state, c)
            if (state.account?.signedIn == true) OutlinedButton(onSignOut, Modifier.controlFocus().probe("sign-out")) { Text("Sign out") }
        }
        SettingsGroup.Home -> {
            val prefs = state.catalog.preferences
            SettingRow("Edit Home", "Choose the rows on Home and their order.") {
                OutlinedButton(c::openHomeEditor, Modifier.controlFocus().probe("settings:edit-home"), enabled = prefs != null) { Text("Edit") }
            }
            SettingRow("Separate Next up row", "Show Next up in its own row instead of inside Continue watching.") {
                Switch(prefs?.mergeWatching == false, { separate -> c.changeHome { it.copy(mergeWatching = !separate) } },
                    Modifier.controlFocus().probe("separate-next-up").semantics { contentDescription = "Separate Next up row" },
                    enabled = prefs != null && !state.catalog.saving)
            }
            state.catalog.preferenceStatus?.let { Text(it) }
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Appearance -> SettingSwitch("Living-room size", "Larger text and controls for watching from a distance.",
            s.largeInterface, "large-interface") { c.saveSettings(s.copy(largeInterface = it)) }
        SettingsGroup.Playback -> {
            val tuning = s.playback.tuning
            val rungs = PlaybackPreferences.BITRATES.map { it to bitrateLabel(it) }
            SettingsSection("Video quality") {
                SettingRow("At home", "On the same network as your server.") {
                    Choice("At home", rungs.map { (value, label) -> (value ?: 0) to if (value == null) VIDEO_QUALITY_ORIGINAL else label },
                        s.bitrateMbps ?: 0, "quality", buttonValue = bitrateLabel(s.bitrateMbps), buttonWidth = 230.dp, fixedWidth = true) {
                        c.saveSettings(s.copy(bitrateMbps = it.takeIf { rate -> rate > 0 }))
                    }
                }
                ChoiceRow("Away from home", "When connecting to your server over the internet.", rungs, tuning.remoteBitrateMbps,
                    "remote-quality") { rate -> c.saveSettings(s.copy(playback = s.playback.copy(tuning = tuning.copy(remoteBitrateMbps = rate)))) }
            }
            SettingRow("Music quality", "Auto and Original keep the file when this computer can play it. A kbps cap makes the server convert larger files.") {
                Choice("Music quality",DESKTOP_MUSIC_QUALITY_OPTIONS,s.musicQuality,"music-quality",buttonValue = DESKTOP_MUSIC_QUALITY_OPTIONS.firstOrNull { it.first == s.musicQuality }?.second?.substringBefore(" (") ?: "Auto", buttonWidth = 180.dp, trailingIcon = DesktopGlyph.ChevronDown, fixedWidth = true, menuMinWidth = 340.dp) { c.saveSettings(s.copy(musicQuality=it)) }
            }
            SettingSwitch("Play next episode", "Continue to the next episode when this one ends.", s.autoplayNext, "autoplay") {
                c.saveSettings(s.copy(autoplayNext = it))
            }
            DesktopPlaybackRows(s, c)
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Subtitles -> DesktopPlaybackSections(group, state, c)
        SettingsGroup.Sound -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var level by remember(s.volume) { mutableStateOf(s.volume.toFloat()) }
                Text("Volume · ${level.toInt()}%", style = MaterialTheme.typography.titleMedium)
                Slider(level, { level = it }, onValueChangeFinished = { c.saveSettings(s.copy(volume = level.toInt())) },
                    valueRange = 0f..100f, modifier = Modifier.fillMaxWidth().controlFocus(RoundedCornerShape(12.dp))
                        .probe("volume").semantics { contentDescription = "Volume" })
            }
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Downloads -> {
            val offline by c.offline.state.collectAsState()
            LaunchedEffect(state.account?.key) { c.offline.refresh() }
            if (offline.accountKey == state.account?.key) {
                val used = offline.sections
                val choices = remember(used.capBytes) { c.offline.capChoices() }
                ChoiceRow("Storage limit", "${offlineBytes(used.usedBytes)} used on this computer.",
                    choices.map { it to offlineBytes(it) }, used.capBytes ?: choices.lastOrNull() ?: 0L, "settings:cap", onChoose = c.offline::setCap)
            }
            MacStoreStorage.packaged?.let { StoreDownloadFolderRow(it) }
            OutlinedButton(onClick = c::downloads, modifier = Modifier.controlFocus().probe("settings:downloads")) { Text("Manage downloads") }
        }
        SettingsGroup.Devices -> {
            DesktopPlaybackSections(group, state, c)
            SeerrSettingsSection(state, c)
        }
        SettingsGroup.Help -> {
            SettingSwitch("Explain video conversion", "Tell me when this computer needs a different video format.",
                s.conversionNotice, "conversion") { c.saveSettings(s.copy(conversionNotice = it)) }
            InformationSettingsSection(c)
        }
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
internal fun SettingRow(title: String, caption: String, trailing: @Composable () -> Unit) {
    val description: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("caption:$title"))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 475.dp || LocalDensity.current.fontScale >= 1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { description(); trailing() }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.weight(1f)) { description() }
            trailing()
        }
    }
}

@Composable
internal fun SettingSwitch(title:String,caption:String,value:Boolean,tag:String,enabled:Boolean=true,onChange:(Boolean)->Unit) {
    SettingRow(title, caption) { Switch(value,onChange,Modifier.controlFocus().probe(tag).semantics { contentDescription=title },enabled=enabled) }
}
@Composable
internal fun <T> Choice(label:String,items:List<Pair<T,String>>,selected:T,tag:String,buttonValue:String?=null,buttonWidth:Dp=560.dp,icon:ImageVector?=null,trailingIcon:ImageVector?=DesktopGlyph.ChevronDown,fixedWidth:Boolean=false,menuMinWidth:Dp=Dp.Unspecified,enabled:Boolean=true,onChoose:(T)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val initialFocus = remember { FocusRequester() }
    val initialKey = items.firstOrNull { it.first == selected }?.first ?: items.firstOrNull()?.first
    // Quality has a label and a supporting line; preserve their room on every desktop font.
    val popupWidth = if (tag == "quality" && (!menuMinWidth.isSpecified || menuMinWidth < 360.dp)) 360.dp else menuMinWidth
    Box {
        OutlinedButton(onClick={expanded=true},enabled=enabled && items.isNotEmpty(),contentPadding = if (icon != null) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding,modifier = Modifier.focusRequester(opener).controlFocus(enabled = !expanded).then(if (fixedWidth) Modifier.width(buttonWidth) else Modifier.widthIn(max=buttonWidth)).probe(tag).semantics { contentDescription = "$label: ${items.firstOrNull{it.first==selected}?.second ?: "Default"}" }) {
            Row(if (fixedWidth) Modifier.fillMaxWidth() else Modifier, verticalAlignment = Alignment.CenterVertically) {
                if(icon!=null) { Icon(icon,contentDescription=null,modifier=Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                Text(buttonValue ?: "$label · ${items.firstOrNull{it.first==selected}?.second ?: "Default"}",modifier=Modifier.weight(1f, fill=fixedWidth),maxLines=if (fixedWidth) Int.MAX_VALUE else 1,overflow=TextOverflow.Ellipsis,fontWeight=MaterialTheme.typography.labelLarge.fontWeight)
                if (trailingIcon != null) { Spacer(Modifier.width(8.dp)); Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(16.dp)) }
            }
        }
        DesktopDropdownMenu(expanded,onDismissRequest={expanded=false},opener=opener,initialFocus=initialFocus,modifier=Modifier.widthIn(min=popupWidth).probe("$tag-menu")) { items.forEach { (key,text) -> DropdownMenuItem(text={Column { Text(text); if (tag == "quality") qualitySupport((key as? Int) ?: 0)?.let { Text(it, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant) } }},onClick={expanded=false;onChoose(key)},leadingIcon={RadioButton(selected==key,null)},modifier=Modifier.then(if (key == initialKey) Modifier.focusRequester(initialFocus) else Modifier).menuItemFocus().then(if (tag == "quality") Modifier.heightIn(min=64.dp) else Modifier).probe("$tag:$key")) } }
    }
}

internal fun qualitySupport(mbps: Int): String? = when (mbps) {
    0 -> "Best on a fast connection"
    120 -> "For very large files on a fast network"
    4 -> "For slow connections; a softer picture"
    10 -> "A smaller cap for everyday streaming"
    20 -> "More detail with a steady connection"
    40 -> "Higher bitrate; fast connection"
    80 -> "Demanding video; very fast connection"
    else -> null
}
