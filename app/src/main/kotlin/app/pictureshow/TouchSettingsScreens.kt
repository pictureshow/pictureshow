/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.core.trn

/** The same width split Android itself documents for tablets; TV uses its own screen. */
internal fun isTablet(smallestWidthDp: Int) = smallestWidthDp >= 600

internal fun touchDeviceName(smallestWidthDp: Int): String = if (isTablet(smallestWidthDp)) tr("This tablet") else tr("This phone")

/** The TV report in touch form: same capture and privacy (capabilities only), named for this device. */
@Composable
internal fun TouchThisDevice(
    preferences: PlaybackPreferencesStore,
    capture: suspend (Context, PlaybackPreferences) -> ThisTvReport = ::captureThisTv,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val device = touchDeviceName(LocalConfiguration.current.smallestScreenWidthDp)
    var report by remember { mutableStateOf<ThisTvReport?>(null) }
    var error by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var showJson by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(generation) {
        error = false
        try {
            report = capture(context, preferences.read())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    TouchPage(device, onBack) {
        Text(tr("Reported capabilities, not a playback benchmark. Shared diagnostics contain no account or server information."))
        TouchSecondaryAction(tr("Refresh capabilities")) { generation++ }
        val captured = report
        if (captured != null) {
            val share = onThisDevice(true, "", tr("Share This phone"), tr("Share This tablet"))
            TouchAction(tr("Share diagnostics and profile JSON")) {
                context.startActivity(Intent.createChooser(thisTvShareIntent(captured, device), share))
            }
            TouchSecondaryAction(if (showJson) tr("Hide device profile JSON") else tr("View device profile JSON")) { showJson = !showJson }
            SelectionContainer {
                Text(
                    if (showJson) captured.profileJson else captured.summary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("touch:this-device:report")
                )
            }
        } else if (!error) {
            Text(tr("Reading device capabilities…"))
        }
        TouchMessage(tr("Could not read capabilities. Select Refresh to try again.").takeIf { error })
    }
}

/** A group dialog hosts its picker in place; main-page choices still use one native AlertDialog. */
internal data class TouchChoicePanel(
    val title: String,
    val selectedIndex: Int,
    val labels: List<String>,
    val notes: List<String?>,
    val enabled: Boolean,
    val onSelect: (Int) -> Unit
)

internal val LocalTouchChoicePanel = staticCompositionLocalOf<((TouchChoicePanel) -> Unit)?> { null }

@Composable
internal fun TouchChoiceOptions(panel: TouchChoicePanel, onSelected: (Int) -> Unit) {
    val shortWindow = isShortTouchWindow()
    LazyColumn(Modifier.testTag("touch:choice-options").semantics { if (shortWindow) stateDescription = tr("Scroll for more options") }) {
        items(panel.labels.size) { index ->
            val note = panel.notes[index]
            TouchRadioRow(
                index == panel.selectedIndex,
                modifier = Modifier.testTag("touch:choice-option:$index"),
                enabled = panel.enabled,
                onClick = { onSelected(index) },
                alignToFirstLine = note != null
            ) {
                Column(Modifier.weight(1f).then(if (note != null) Modifier.alignBy(TouchRadioLabelCenter) else Modifier)) {
                    Text(
                        panel.labels[index],
                        modifier = Modifier.testTag("touch:choice-label:$index").touchRadioLabelCenter(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    note?.let {
                        Text(
                            it,
                            modifier = Modifier.padding(top = 4.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> TouchChoice(
    title: String,
    value: T,
    values: List<T>,
    label: (T) -> String,
    enabled: Boolean = true,
    supporting: String? = null,
    optionSupporting: ((T) -> String?)? = null,
    onSelect: (T) -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val host = LocalTouchChoicePanel.current
    fun panel() = TouchChoicePanel(
        title,
        values.indexOf(value),
        values.map(label),
        values.map { optionSupporting?.invoke(it) },
        enabled
    ) { index -> onSelect(values[index]) }
    TouchValueRow(title, label(value), enabled, supporting) {
        if (host != null) host(panel()) else open = true
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                TouchChoiceOptions(panel()) { index ->
                    onSelect(values[index])
                    open = false
                }
            },
            confirmButton = { TextButton(onClick = { open = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Cancel")) } }
        )
    }
}

@Composable
internal fun TouchAbout(onLicenses: () -> Unit, onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    TouchPage(tr("About Pictureshow"), onBack) {
        Text("Pictureshow", style = MaterialTheme.typography.headlineLarge)
        Text(tr("Your Jellyfin library, wherever you watch."))
        Text(tr("Version {version} ({build})", "version" to BuildConfig.VERSION_NAME, "build" to BuildConfig.VERSION_CODE))
        Text(tr("Free and open-source under the Mozilla Public License 2.0"))
        Text(tr("Made by Legitimate LLC"))
        Column {
            TouchNavRow(tr("Source code")) { uri.openUri("https://github.com/pictureshow/pictureshow") }
            TouchNavRow(tr("Privacy policy")) { uri.openUri("https://pictureshow.app/privacy/") }
            TouchNavRow(tr("Open-source licenses"), onClick = onLicenses)
        }
    }
}

@Composable
internal fun TouchLicenses(libraries: List<LicenseEntry>, onOpen: (Int) -> Unit, onBack: () -> Unit) {
    TouchPage(tr("Open-source licenses"), onBack) {
        Text(
            trn(
                libraries.size,
                "{n} library. Tap a library to read its license and notices.",
                "{n} libraries. Tap a library to read its license and notices."
            )
        )
        Column {
            libraries.forEachIndexed { index, library ->
                TouchNavRow("${library.name} ${library.version} · ${library.license}") { onOpen(index) }
            }
        }
    }
}

@Composable
internal fun TouchLicense(library: LicenseEntry, onBack: () -> Unit) {
    TouchPage(library.name, onBack) {
        Text("${library.name} ${library.version}", style = MaterialTheme.typography.titleLarge)
        Text(library.license)
        SelectionContainer { Text(library.text) }
    }
}

@Composable
internal fun TouchSupporter(state: SupporterState, onPurchase: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val management = remember { supporterManagementIntent() }
    var canManage by remember { mutableStateOf(management.resolveActivity(context.packageManager) != null) }
    TouchPage(tr("Support Pictureshow"), onBack) {
        Text(tr("Pictureshow is free and open source. Supporters pay monthly to have their feature requests read and considered first."))
        Text(tr("Requests are not guaranteed to be built or delivered by a particular date."))
        when (state) {
            SupporterState.Loading -> Text(tr("Checking Google Play…"))

            is SupporterState.Offer -> {
                Text(tr("{price} / month", "price" to state.product.price), style = MaterialTheme.typography.headlineMedium)
                Text(tr("Renews monthly until cancelled. Cancel anytime in Google Play."))
                TouchAction(tr("Become a supporter"), onClick = onPurchase)
            }

            SupporterState.Pending -> Text(tr("Waiting for Google Play to confirm your payment."))

            is SupporterState.Active -> {
                Text(tr("Thank you for supporting Pictureshow!"), style = MaterialTheme.typography.titleLarge)
                Text(tr("Your supporter code"))
                SelectionContainer {
                    Text(
                        state.orderId ?: tr("Google Play has not returned your code. Reopen this screen later."),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("touch:supporter-code")
                    )
                }
                Text(tr("Email info@legitimateapps.com with your request and supporter code."))
                if (canManage) {
                    TouchAction(tr("Manage or cancel in Google Play")) {
                        try {
                            context.startActivity(management)
                        } catch (_: ActivityNotFoundException) {
                            canManage = false
                        } catch (_: SecurityException) {
                            canManage = false
                        }
                    }
                } else {
                    Text(tr("To manage or cancel, open Google Play Store → Payments and subscriptions → Subscriptions."))
                }
            }

            is SupporterState.Unavailable -> TouchMessage(
                when (state.reason) {
                    BillingFailure.Unavailable ->
                        tr("Subscribing needs Google Play billing, which is unavailable on this device or its Google account.")

                    BillingFailure.Network -> tr("Could not reach Google Play. Check your connection and try again later.")

                    BillingFailure.ProductMissing -> tr("The Supporter subscription is not available in Google Play.")

                    BillingFailure.Other -> tr("Could not complete the Google Play request. Try again later.")
                }
            )
        }
    }
}
