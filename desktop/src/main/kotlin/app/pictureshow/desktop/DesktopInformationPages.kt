/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import app.pictureshow.core.commas
import app.pictureshow.core.decimal
import app.pictureshow.core.tr
import app.pictureshow.core.videoCodecName

/** Stream C2's pages, for DesktopApp's route `when`, the Back button and entry focus. */
internal val DESKTOP_ACCOUNTS_ROUTES = setOf(DesktopRoute.Requests, DesktopRoute.SeerrTitle, DesktopRoute.About, DesktopRoute.Licenses,
    DesktopRoute.License, DesktopRoute.Supporter, DesktopRoute.ThisComputer)

internal const val DESKTOP_ROOT_REQUESTS = "requests"

@Composable
internal fun DesktopAccountsPage(state: DesktopState, c: DesktopController) = when (state.route) {
    DesktopRoute.Requests -> DesktopRequestsPage(c)
    DesktopRoute.SeerrTitle -> DesktopSeerrTitlePage(c)
    DesktopRoute.About -> DesktopAboutPage(c)
    DesktopRoute.Licenses -> DesktopLicensesPage(c)
    DesktopRoute.License -> DesktopLicensePage(c)
    DesktopRoute.Supporter -> DesktopSupporterPage(remember(c) { c.packagedSupporterStore() })
    DesktopRoute.ThisComputer -> DesktopThisComputerPage(c)
    else -> Unit
}

internal fun desktopAccountsEntryTarget(state: DesktopState): String? = when (state.route) {
    DesktopRoute.Requests -> "requests:tab:Trending"
    // A series starts at its seasons: the button under them would scroll its name away at a large text size.
    DesktopRoute.SeerrTitle -> if (DesktopUiProbe.requestFocus.containsKey("seerr-season-all")) "seerr-season-all" else "seerr-request"
    DesktopRoute.About -> "about:licenses"
    DesktopRoute.Licenses -> "licenses:0"
    DesktopRoute.License -> "license-text"
    DesktopRoute.Supporter -> null
    DesktopRoute.ThisComputer -> "this-computer:details"
    else -> null
}

/** Any of this stream's dialogs is open: the page behind it leaves the focus order. */
@Composable
internal fun desktopAccountsModalOpen(c: DesktopController): Boolean {
    val pins by c.pins.state.collectAsState()
    val approval by c.approval.state.collectAsState()
    val seerr by c.seerr.state.collectAsState()
    return pins.prompt != null || pins.setup != null || approval.open || seerr.connectOpen
}

fun DesktopController.openAbout() = openPage(DesktopRoute.About)
fun DesktopController.openLicenses() = openPage(DesktopRoute.Licenses) { information.loadLicenses() }
fun DesktopController.openLicense(id: String) { information.openLicense(id); openPage(DesktopRoute.License) }
fun DesktopController.openSupporter() = openPage(DesktopRoute.Supporter)
fun DesktopController.openThisComputer() = openPage(DesktopRoute.ThisComputer) { information.loadReport() }

/** Settings → About (INFO-01..08). */
@Composable
internal fun InformationSettingsSection(c: DesktopController) {
    SettingsSection(tr("About")) {
        SettingRow(tr("About Pictureshow"), tr("Version {version}", "version" to c.appVersion), fact = true) {
            QuietButton(onClick = { rememberOpener("settings:about"); c.openAbout() }, modifier = Modifier.controlFocus().probe("settings:about")) { Text(tr("About")) }
        }
        SettingRow(tr("This computer"), tr("What this computer can play without the server converting it")) {
            QuietButton(onClick = c::openThisComputer, modifier = Modifier.controlFocus().probe("settings:this-computer")) { Text(tr("Open")) }
        }
        SettingRow(tr("Support Pictureshow"), tr("How monthly supporters help")) {
            QuietButton(onClick = c::openSupporter, modifier = Modifier.controlFocus().probe("settings:supporter")) { Text(tr("Learn more")) }
        }
    }
}

/** A page on the web: what it is, where it goes, and the button that opens it in the browser. */
@Composable
private fun LinkRow(label: String, openDescription: String, url: String, tag: String) {
    SettingRow(label, url.removePrefix("https://").removeSuffix("/"), fact = true) {
        QuietButton(onClick = { desktopOpenLink(url) }, modifier = Modifier.controlFocus().probe(tag).semantics { contentDescription = openDescription }) { Text(tr("Open")) }
    }
}

internal fun desktopOpenLink(url: String) {
    runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}

/** A page opened from Settings: its name on the window's first line, what it is about, then its rows. */
@Composable
internal fun InformationPage(title: String, about: String, width: Dp = 760.dp, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        PageHeader(title)
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = LocalPageInset.current).padding(top = 12.dp, bottom = 32.dp).widthIn(max = width),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(about, Modifier.widthIn(max = 640.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(bottom = 4.dp, end = 2.dp))
        }
    }
}

/** INFO-03. */
@Composable
internal fun DesktopAboutPage(c: DesktopController) = InformationPage(tr("About Pictureshow"), tr("Version {version}. Free and open source under the Mozilla Public License 2.0. Made by Legitimate LLC.", "version" to c.appVersion)) {
    SettingRow(tr("Open-source licenses"), tr("The libraries Pictureshow is built with")) {
        QuietButton(onClick = c::openLicenses, modifier = Modifier.controlFocus().probe("about:licenses")) { Text(tr("View")) }
    }
    LinkRow(tr("Source code"), tr("Open Source code"), PICTURESHOW_SOURCE_URL, "about:source")
    LinkRow(tr("Privacy"), tr("Open Privacy"), PICTURESHOW_PRIVACY_URL, "about:privacy")
}

/** INFO-04: every library the app runs with, from the generated catalog, plus Pictureshow's own license. */
@Composable
internal fun DesktopLicensesPage(c: DesktopController) {
    val s by c.information.state.collectAsState()
    val list = rememberLazyListState()
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
        PageHeader(tr("Open-source licenses"))
        Box(Modifier.weight(1f)) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().probe("licenses"), contentPadding = PaddingValues(start = inset, end = inset, top = 12.dp, bottom = 32.dp)) {
                item { Text(tr("Pictureshow is MPL-2.0. It is built with these libraries; choose one for its full license and notices."), Modifier.widthIn(max = 640.dp).padding(bottom = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { LicenseRow("Pictureshow", "${c.appVersion} · MPL-2.0", "licenses:pictureshow") { c.openLicense(PICTURESHOW_LICENSE_ID) } }
                val rows = s.licenses
                when {
                    rows == null -> item { Text(tr("Loading…"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    s.licensesMissing -> item { Text(tr("The license list is missing from this build."), color = MaterialTheme.colorScheme.error) }
                }
                items(rows.orEmpty().withIndex().toList(), key = { it.value.id }) { (i, row) -> LicenseRow(row.name, "${row.version} · ${row.license}", "licenses:$i") { c.openLicense(row.id) } }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(bottom = 4.dp, end = 2.dp))
        }
    }
}

@Composable
private fun LicenseRow(name: String, detail: String, tag: String, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Row(Modifier.offset(x = (-12).dp).widthIn(max = 760.dp).fillMaxWidth().controlFocus(shape).clip(shape).clickable(role = Role.Button, onClick = onClick).probe(tag).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(app.pictureshow.touchActionIcon("chevron-right"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal const val PICTURESHOW_LICENSE_ID = "pictureshow"

/** INFO-05: the full text, selectable, keyboard-scrollable. */
@Composable
internal fun DesktopLicensePage(c: DesktopController) {
    val s by c.information.state.collectAsState()
    val own = remember { desktopOwnLicense() }
    val row = s.license ?: DesktopLicense(PICTURESHOW_LICENSE_ID, "Pictureshow", c.appVersion, "MPL-2.0", own ?: tr("The license text is missing from this build. It is at {url}", "url" to "$PICTURESHOW_SOURCE_URL/blob/main/LICENSE"))
    InformationPage(row.name, "${row.version} · ${row.license}", width = 900.dp) {
        if (row.id == "mac-playback") desktopPlaybackSources()?.let { sources ->
            QuietButton(onClick = { java.awt.Desktop.getDesktop().open(sources) }, modifier = Modifier.controlFocus()) { Text(tr("Open playback source files")) }
        }
        SelectionContainer {
            Text(row.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.controlFocus(MaterialTheme.shapes.small).focusable().probe("license-text"))
        }
    }
}

internal val DESKTOP_SUPPORTER_NO_PURCHASE: String get() = tr("Subscribing isn't available in Pictureshow for computers. On Android, Pictureshow offers the Supporter subscription through Google Play.")

/** INFO-06..08 on a computer, with an offer when the package has a store provider. */
@Composable
internal fun DesktopSupporterPage(bridge: StoreKitBridge?) {
    if (bridge != null) {
        StoreSupporterPage(bridge)
        return
    }
    InformationPage(tr("Support Pictureshow"), SUPPORTER_DESCRIPTION, width = 640.dp) {
        Text(SUPPORTER_NO_GUARANTEE, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(DESKTOP_SUPPORTER_NO_PURCHASE, modifier = Modifier.probe("supporter-unavailable"))
        Text(tr("Already a supporter? Email info@legitimateapps.com with your request and the supporter code from Pictureshow on Android."))
    }
}

/** INFO-01/02: what this computer reported, starting with the plain answer. */
@Composable
internal fun DesktopThisComputerPage(c: DesktopController) {
    val s by c.information.state.collectAsState()
    InformationPage(tr("This computer"), tr("What Pictureshow found when it checked this computer just now.")) {
        val report = s.report
        if (report == null || s.reportLoading) { Text(tr("Checking this computer…"), color = MaterialTheme.colorScheme.onSurfaceVariant); return@InformationPage }
        Text(desktopComputerVerdict(report), style = MaterialTheme.typography.titleMedium, modifier = Modifier.probe("this-computer:verdict").semantics { liveRegion = LiveRegionMode.Polite })
        SettingsSection(tr("Formats it plays")) {
            InfoLine(tr("Video"), commas(report.videoDecoders.map { videoCodecName(it.codec) ?: it.codec }.distinct()).ifEmpty { tr("None reported") })
            InfoLine(tr("Audio"), commas(report.audioDecoders.map { it.codec }.filterNot { it.startsWith("pcm_") || it.startsWith("adpcm_") }.map { it.replace('_', ' ').uppercase() }).ifEmpty { tr("None reported") })
        }
        SettingsSection(tr("Displays")) {
            if (report.displays.isEmpty()) Text(tr("No display was reported."))
            report.displays.forEachIndexed { i, d ->
                InfoLine(tr("Display {n}", "n" to i + 1), listOfNotNull("${d.width} × ${d.height}", d.refreshHz?.let { tr("{n} Hz", "n" to it) }, d.bitDepth?.let { tr("{n}-bit", "n" to it) }, d.scale?.takeIf { it != 1.0 }?.let { tr("scaled {scale}×", "scale" to decimal(it, 2, fixed = true)) }).joinToString(" · "))
            }
            Text(tr("Whether a film plays in HDR here is under Playback info while it plays."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var details by remember { mutableStateOf(false) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton(onClick = { details = !details }, modifier = Modifier.controlFocus().probe("this-computer:details")) { Text(if (details) tr("Hide technical details") else tr("Technical details")) }
            QuietButton(onClick = { c.information.loadReport() }, modifier = Modifier.controlFocus().probe("this-computer:refresh")) { Text(tr("Check again")) }
        }
        if (details) {
            SettingsSection(tr("Video player")) {
                InfoLine("libmpv", report.mpvVersion ?: tr("Not loaded"))
                InfoLine("FFmpeg", report.ffmpegVersion ?: tr("Not reported"))
                InfoLine(tr("License of this libmpv"), when (report.mpvLgpl) { true -> tr("LGPL (built without GPL parts)"); false -> tr("GPL (built with GPL parts)"); null -> tr("Not reported by this build") })
                InfoLine(tr("Hardware decoding"), report.hwdec?.let { if (it == "no") tr("Off") else it } ?: tr("Not reported"))
            }
            SettingsSection(tr("System")) {
                InfoLine(tr("Operating system"), report.os)
                // Not shown: product name.
                InfoLine("Java", report.java)
                InfoLine("Pictureshow", c.appVersion)
            }
            SettingsSection(tr("What your server is told")) {
                Text(tr("The device profile Pictureshow sends, so the server knows what to convert:"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(report.profileJson ?: tr("No profile: libmpv isn't loaded."), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.probe("this-computer:profile")) }
            }
        }
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.width(180.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer(Modifier.weight(1f)) { Text(value) }
    }
}

/**
 * A pointer click doesn't move focus, so Back would restore the page's entry control and scroll to it. Recording
 * the opener as the page's last focus brings Back to where the viewer was (pilot 172: Settings → About → Back).
 */
internal fun rememberOpener(tag: String) {
    DesktopUiProbe.pageOfTag[tag]?.takeIf { it.isNotBlank() }?.let { DesktopUiProbe.lastFocus[it] = tag }
}
