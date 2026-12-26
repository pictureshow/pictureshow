/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

import app.pictureshow.ui.look.Switch
import app.pictureshow.ui.look.Slider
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
internal val VIDEO_QUALITY_ORIGINAL: String get() = tr("Original (no conversion unless needed)")
internal val VIDEO_QUALITY_CAPTION: String get() = tr("Lower it if playback stutters. A cap below the file's bitrate makes the server convert it.")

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
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
    PageHeader(tr("Settings"))
    BoxWithConstraints(Modifier.weight(1f)) {
        val wide = maxWidth >= 760.dp && LocalDensity.current.fontScale < 1.6f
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
        Row(Modifier.fillMaxSize().padding(start = inset - 12.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            if (showMenu) Box(if (wide) Modifier.width(264.dp) else Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(menuScroll).padding(top = 8.dp, end = if (wide) 0.dp else 24.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    groups.forEach { group ->
                        val active = wide && group == shown
                        val shape = RoundedCornerShape(12.dp)
                        Surface(onClick = {
                            if (!wide) returning = group
                            c.selectSettingsGroup(group, !wide)
                        }, shape = shape, color = if (active) veil(.10f) else Color.Transparent,
                            modifier = Modifier.fillMaxWidth().pressed().focusRequester(targets.getValue(group))
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionRight) false
                                    else {
                                        returning = group
                                        c.selectSettingsGroup(group, !wide)
                                        if (wide && group == shown) page.requestFocus()
                                        true
                                    }
                                }.controlFocus(shape).probe("jump:${group.name}").semantics { this.selected = active }) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Icon(settingsIcon(group), null, Modifier.size(22.dp), tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(group.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
                                if (!wide) Icon(app.pictureshow.touchActionIcon("chevron-right"), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(menuScroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            if (wide || selected != null) pages.SaveableStateProvider(shown.name) {
                val scroll = rememberScrollState()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(scroll).widthIn(max = 920.dp)
                        .padding(start = 8.dp, end = 28.dp, top = 12.dp, bottom = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        Text(shown.title, Modifier.focusRequester(page).controlFocus(RoundedCornerShape(6.dp))
                            .probe("settings:heading").focusable().semantics { heading() }, style = MaterialTheme.typography.titleLarge)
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
}

@Composable
private fun GroupSettings(group: SettingsGroup, state: DesktopState, c: DesktopController, onSignOut: () -> Unit) {
    val s = state.settings
    when (group) {
        SettingsGroup.Account -> {
            SettingRow(state.account?.user?.name ?: tr("Signed out"), state.account?.server?.let { serverDisplayName(it, state.rememberedServers + it) }.orEmpty(), fact = true) {
                QuietButton(onClick = c::accounts, modifier = Modifier.controlFocus().probe("settings:switch")) { Text(tr("Switch user")) }
            }
            state.account?.takeIf { it.signedIn }?.let { OwnAccountSection(it, c) }
            ProfilePinSettingsSection(state, c)
            if (state.accounts.size > 1) SettingSwitch(tr("Ask who's watching when the app opens"), "", s.askWho, "ask-who") { c.saveSettings(s.copy(askWho = it)) }
            state.account?.takeIf { it.signedIn }?.let { AddDeviceSection(it, c); DevicesSection(it, c) }
            QuickConnectApprovalSection(state, c)
            if (state.account?.signedIn == true) QuietButton(onSignOut, Modifier.controlFocus().probe("sign-out")) { Text(tr("Sign out")) }
        }
        SettingsGroup.Home -> {
            val prefs = state.catalog.preferences
            SettingRow(tr("Edit Home"), tr("Choose the rows on Home and their order.")) {
                QuietButton(c::openHomeEditor, Modifier.controlFocus().probe("settings:edit-home"), enabled = prefs != null) { Text(tr("Edit")) }
            }
            SettingRow(tr("Separate Next up row"), tr("Show Next up in its own row instead of inside Continue watching.")) {
                Switch(prefs?.mergeWatching == false, { separate -> c.changeHome { it.copy(mergeWatching = !separate) } },
                    Modifier.controlFocus().probe("separate-next-up").semantics { contentDescription = tr("Separate Next up row") },
                    enabled = prefs != null && !state.catalog.saving)
            }
            ChoiceRow(tr("Open libraries on"), tr("The page a library starts with."), DesktopLibraryOpens.entries.map { it to desktopLibraryOpensLabel(it) }, s.libraryOpens, "library-opens") {
                c.saveSettings(s.copy(libraryOpens = it))
            }
            val rule = prefs?.nextUp ?: NextUpRule()
            ChoiceRow(tr("Drop shows from Next up"), tr("Clears out shows you gave up on. Watch one again and it comes back."),
                NextUpRule.DAYS.map { it to desktopNextUpDaysLabel(it) }, rule.days, "next-up-days", enabled = prefs != null && !state.catalog.saving) { days ->
                c.changeHome { it.copy(nextUp = it.nextUp.copy(days = days)) }
            }
            SettingSwitch(tr("Next up for shows you watch again"), tr("Offers the next episode of a show you've finished and started over."),
                rule.rewatches, "rewatches", prefs != null && !state.catalog.saving) { on -> c.changeHome { it.copy(nextUp = it.nextUp.copy(rewatches = on)) } }
            state.catalog.preferenceStatus?.let { Text(it) }
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Appearance -> {
            fun look(change: (DesktopLook) -> DesktopLook) = c.saveSettings(s.copy(look = change(s.look)))
            ChoiceRow(tr("Theme"), tr("Videos always play on black."), DesktopThemeChoice.entries.map { it to desktopThemeLabel(it) }, s.look.theme, "theme") { v -> look { it.copy(theme = v) } }
            // While there is only English, there is nothing to choose.
            if (DesktopLanguage.offered.size > 1) {
                val languages = listOf<Pair<String?, String>>(null to tr("Same as this computer")) + DesktopLanguage.offered.map { it to DesktopLanguage.name(it) }
                ChoiceRow(tr("Language"), "", languages, s.language, "language") { v ->
                    c.saveSettings(s.copy(language = v)); DesktopLanguage.load(v)
                }
            }
            SettingSwitch(tr("Living-room size"), tr("Larger text and controls for watching from a distance."),
                s.largeInterface, "large-interface") { c.saveSettings(s.copy(largeInterface = it)) }
            AppearancePreview(state, s.look)
            SettingSwitch(tr("Artwork behind titles"), tr("The large picture behind a film or show."), s.look.backdrops, "backdrops") { v -> look { it.copy(backdrops = v) } }
            SettingSwitch(tr("Show title logos"), tr("Shows a title's own lettering when it has any. Off writes the name out."), s.look.logos, "logos") { v -> look { it.copy(logos = v) } }
            SettingSwitch(tr("Ticks and counts on posters"), tr("Marks what you've watched and how many episodes are left."), s.look.ticks, "ticks") { v -> look { it.copy(ticks = v) } }
            SettingSwitch(tr("Clock"), tr("Only in full screen: on Home and with a film's controls."), s.look.clock, "clock") { v -> look { it.copy(clock = v) } }
            SettingSwitch(tr("Less motion"), tr("Pages and pictures change at once instead of sliding and fading."), s.look.lessMotion, "less-motion") { v -> look { it.copy(lessMotion = v) } }
            SettingSwitch(tr("Theme music"), tr("Plays a show's or film's theme quietly on its page, if your server has it."), s.look.themeMusic, "theme-music") { v -> look { it.copy(themeMusic = v) } }
        }
        SettingsGroup.Playback -> {
            val tuning = s.playback.tuning
            val rungs = PlaybackPreferences.BITRATES.map { it to bitrateLabel(it) }
            SettingsSection(tr("Video quality")) {
                SettingRow(tr("At home"), tr("On the same network as your server.")) {
                    Choice(tr("At home"), rungs.map { (value, label) -> (value ?: 0) to if (value == null) VIDEO_QUALITY_ORIGINAL else label },
                        s.bitrateMbps ?: 0, "quality", buttonValue = bitrateLabel(s.bitrateMbps), buttonWidth = 230.dp, fixedWidth = true) {
                        c.saveSettings(s.copy(bitrateMbps = it.takeIf { rate -> rate > 0 }))
                    }
                }
                ChoiceRow(tr("Away from home"), tr("When connecting to your server over the internet."), rungs, tuning.remoteBitrateMbps,
                    "remote-quality") { rate -> c.saveSettings(s.copy(playback = s.playback.copy(tuning = tuning.copy(remoteBitrateMbps = rate)))) }
                SettingSwitch(tr("Lower quality when it's slow"), tr("Keeps playing instead of stopping to load."), tuning.autoAdjustQuality, "auto-quality") { on -> c.saveSettings(s.copy(playback = s.playback.copy(tuning = tuning.copy(autoAdjustQuality = on)))) }
            }
            SettingRow(tr("Music quality"), tr("Auto and Original keep the file when this computer can play it. A kbps cap makes the server convert larger files.")) {
                val options = DESKTOP_MUSIC_QUALITY_OPTIONS
                Choice(tr("Music quality"),options,s.musicQuality,"music-quality",buttonValue = if (s.musicQuality == "auto") tr("Auto") else options.firstOrNull { it.first == s.musicQuality }?.second ?: tr("Auto"), buttonWidth = 180.dp, trailingIcon = DesktopGlyph.ChevronDown, fixedWidth = true, menuMinWidth = 340.dp) { c.saveSettings(s.copy(musicQuality=it)) }
            }
            if (desktopChangesScreenRate) SettingsSection(tr("Picture")) {
                SettingSwitch(tr("Match the film's frame rate"), tr("Smoother motion. The screen may go black for a moment when a video starts."), tuning.matchFrameRate, "frame-rate") { on -> c.saveSettings(s.copy(playback = s.playback.copy(tuning = tuning.copy(matchFrameRate = on)))) }
                SettingSwitch(tr("Trailers before films"), tr("If your server offers trailers, they play before a film starts. You can always skip them."), tuning.trailersBeforeFilms, "trailers-before") { on -> c.saveSettings(s.copy(playback = s.playback.copy(tuning = tuning.copy(trailersBeforeFilms = on)))) }
            }
            DesktopControlsRows(s, c)
            SettingsSection(tr("What plays next")) {
                SettingSwitch(tr("Play next episode"), tr("Continue to the next episode when this one ends."), s.autoplayNext, "autoplay") {
                    c.saveSettings(s.copy(autoplayNext = it))
                }
                DesktopPlaybackRows(s, c)
            }
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Subtitles -> DesktopPlaybackSections(group, state, c)
        SettingsGroup.Sound -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var level by remember(s.volume) { mutableStateOf(s.volume.toFloat()) }
                val volume = tr("Volume")
                val percent = tr("{n}%", "n" to level.toInt())
                Text("$volume · $percent", style = MaterialTheme.typography.titleMedium)
                Slider(level, { level = it }, onValueChangeFinished = { c.saveSettings(s.copy(volume = level.toInt())) },
                    valueRange = 0f..100f, modifier = Modifier.fillMaxWidth().controlFocus(RoundedCornerShape(12.dp))
                        .probe("volume").semantics { contentDescription = volume })
            }
            DesktopPlaybackSections(group, state, c)
        }
        SettingsGroup.Downloads -> {
            val offline by c.offline.state.collectAsState()
            LaunchedEffect(state.account?.key) { c.offline.refresh() }
            if (offline.accountKey == state.account?.key) {
                val used = offline.sections
                val choices = remember(used.capBytes) { c.offline.capChoices() }
                ChoiceRow(tr("Storage limit"), tr("{size} used on this computer.", "size" to offlineBytes(used.usedBytes)),
                    choices.map { it to offlineBytes(it) }, used.capBytes ?: choices.lastOrNull() ?: 0L, "settings:cap", fact = true, onChoose = c.offline::setCap)
            }
            MacStoreStorage.packaged?.let { StoreDownloadFolderRow(it) }
            QuietButton(onClick = c::downloads, modifier = Modifier.controlFocus().probe("settings:downloads")) { Text(tr("Manage downloads")) }
        }
        SettingsGroup.Devices -> {
            DesktopNameRow(s, c)
            DesktopPlaybackSections(group, state, c)
            DesktopCastSetting(c)
            SeerrSettingsSection(state, c)
            SeekPreviewSection(state, c)
        }
        SettingsGroup.Help -> {
            SettingSwitch(tr("Explain video conversion"), tr("Tell me when this computer needs a different video format."),
                s.conversionNotice, "conversion") { c.saveSettings(s.copy(conversionNotice = it)) }
            DesktopTroubleshootingRow(s, c)
            InformationSettingsSection(c)
        }
    }
}

/** A title from this viewer's own Home as the switches under it leave it. */
@Composable
private fun AppearancePreview(state: DesktopState, look: DesktopLook) {
    val account = state.account ?: return
    val item = remember(state.homeRows) { state.homeRows.flatMap { it.items }.firstOrNull { it.type == "Movie" && heroBackdrop(it) != null && heroLogo(it) != null } } ?: return
    val page = LocalLook.current.page
    Box(Modifier.fillMaxWidth().height(200.dp).clip(ArtShape).background(LocalLook.current.panel)) {
        if (look.backdrops) {
            DesktopHomeBackdrop(account, item, Modifier.fillMaxSize(), PictureAlignment)
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(0f to page.copy(alpha = .8f), .7f to page.copy(alpha = 0f))))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(WideLook.sheetPadding).widthIn(max = 360.dp)) {
            DesktopTitleArt(account, item, item.name)
            Text(listOfNotNull(item.productionYear?.toString(), runtimeLabel(item.runTimeTicks).ifBlank { null }, item.officialRating).joinToString(" · "), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = WideLook.sheetPadding).width(100.dp).aspectRatio(2f / 3f).clip(ArtShape)) {
            CatalogArtwork(item, account, false, Modifier.fillMaxSize())
            if (look.ticks) DesktopWatchedMark(item.copy(userData = item.userData.copy(played = true)), Modifier.align(Alignment.TopEnd).padding(WideLook.badgeInset))
        }
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = LocalLook.current.quiet,
            modifier = Modifier.semantics { heading() })
        content()
    }
}

/** A setting and its control. What it does stands in its name; [caption] is for a mouse resting there, unless it is a [fact] of its own. */
@Composable
internal fun SettingRow(title: String, caption: String, fact: Boolean = false, trailing: @Composable () -> Unit) {
    val description: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val name: @Composable () -> Unit = { Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)) }
            if (fact || caption.isBlank()) name() else DesktopTooltip(caption, above = true, content = name)
            if (fact && caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodySmall,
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
/** One setting with its value on the button; the choices open beside it. */
@Composable
internal fun <T> Choice(
    label: String, items: List<Pair<T, String>>, selected: T, tag: String, buttonValue: String? = null, buttonWidth: Dp = 560.dp, icon: ImageVector? = null,
    trailingIcon: ImageVector? = app.pictureshow.touchActionIcon("chevron-down"), fixedWidth: Boolean = false, menuMinWidth: Dp = Dp.Unspecified, enabled: Boolean = true, onChoose: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val current = items.firstOrNull { it.first == selected }
    val currentLabel = current?.second ?: tr("Default")
    Box {
        Button(
            { expanded = true }, enabled = enabled && items.isNotEmpty(), contentPadding = PaddingValues(start = 16.dp, end = 12.dp),
            colors = app.pictureshow.ui.look.quietButtonColors(),
            modifier = Modifier.focusRequester(opener).controlFocus(enabled = !expanded).then(if (fixedWidth) Modifier.width(buttonWidth) else Modifier.widthIn(max = buttonWidth)).heightIn(min = 40.dp).probe(tag)
                .semantics { contentDescription = "$label: $currentLabel" }
        ) {
            Row(if (fixedWidth) Modifier.fillMaxWidth() else Modifier, verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(18.dp))
                Text(buttonValue ?: "$label · $currentLabel", Modifier.weight(1f, fill = fixedWidth), maxLines = if (fixedWidth) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                if (trailingIcon != null) Icon(trailingIcon, null, Modifier.padding(start = 6.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The longest quality line keeps to one line beside its mark, also in the wider fonts some systems fall back to.
        val width = if (tag == "quality") 440.dp else if (menuMinWidth.isSpecified) menuMinWidth + 100.dp else 340.dp
        DesktopSheet(expanded, label, opener, { expanded = false }, width = width, tag = "$tag-menu") {
            items.forEachIndexed { index, (key, text) ->
                SheetChoice(text, key == selected, "$tag:$key", note = if (tag == "quality") qualitySupport((key as? Int) ?: 0) else null, entry = key == selected || index == 0 && current == null) { expanded = false; onChoose(key) }
            }
        }
    }
}

internal fun qualitySupport(mbps: Int): String? = when (mbps) {
    0 -> tr("Best on a fast connection")
    120 -> tr("For very large files on a fast network")
    4 -> tr("For slow connections; a softer picture")
    10 -> tr("A smaller cap for everyday streaming")
    20 -> tr("More detail with a steady connection")
    40 -> tr("Higher bitrate; fast connection")
    80 -> tr("Demanding video; very fast connection")
    else -> null
}
