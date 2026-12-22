/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp

internal const val SUPPORTER_DESCRIPTION = "Pictureshow is free and open source. Supporters pay monthly to have their feature requests read and considered first."
internal const val SUPPORTER_NO_GUARANTEE = "Requests are not guaranteed to be built or delivered by a particular date."
private const val RESTORING = "Restoring purchases…"

internal enum class SupporterStore(
    val displayName: String,
    val accountName: String,
    val manageInstructions: String,
    val termsUrl: String,
) {
    APPLE("App Store", "Apple Account",
        "To manage or cancel, open the App Store, then choose your name, Account Settings, and Subscriptions.",
        "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/"),
    MICROSOFT("Microsoft Store", "Microsoft account",
        "To manage or cancel, open the Microsoft Store, select your profile, then Subscriptions, or go to account.microsoft.com/services.",
        "https://www.microsoft.com/en-us/store/b/terms-of-sale"),
}

@Composable
internal fun StoreSupporterPage(bridge: StoreKitBridge) {
    val model = remember(bridge) { StoreSupporter(bridge) }
    val store = bridge.store
    val pending = model.pendingMessage
    val scope = rememberCoroutineScope()
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(model, focused) { if (focused || model.product == null) model.load() }
    LaunchedEffect(model) { model.observe() }

    InformationPage("Support Pictureshow", SUPPORTER_DESCRIPTION, width = 640.dp) {
        Text(SUPPORTER_NO_GUARANTEE, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val entitlement = model.entitlement
        val product = model.product
        if (entitlement != null) {
            Text("Thank you for supporting Pictureshow!", style = MaterialTheme.typography.titleLarge)
            val code = entitlement.supporterCode
            if (code != null) {
                Text("Your supporter code", color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(code, fontFamily = FontFamily.Monospace) }
                Text("Email info@legitimateapps.com with your request and supporter code.")
            } else if (store == SupporterStore.APPLE) {
                Text("Reopen this screen later.")
            }
            QuietButton(
                onClick = { scope.launch { model.manage() } },
                modifier = Modifier.controlFocus().probe("supporter:manage")
            ) { Text("Manage or cancel in the ${store.displayName}") }
            if (model.showManageInstructions) {
                Text(store.manageInstructions)
            }
        } else if (product != null) {
            Text(product.name)
            Text("${product.displayPrice} / month", style = MaterialTheme.typography.headlineSmall)
            Text("Renews monthly until cancelled. Cancel anytime in the ${store.displayName}.")
            if (model.notice == pending && model.operation == null) {
                Text(pending, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                Button(
                    onClick = { scope.launch { model.purchase() } },
                    modifier = Modifier.controlFocus().probe("supporter:purchase"),
                    enabled = model.operation == null && !model.loading
                ) { Text("Become a supporter") }
            }
        } else {
            val checking = "Checking the ${store.displayName}…"
            Text(if (model.loading) checking else model.offerMessage ?: checking)
        }
        (model.operation ?: model.notice?.takeUnless { it == pending && product != null })?.let {
            Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        QuietButton(
            onClick = { scope.launch { model.restore() } },
            modifier = Modifier.controlFocus().probe("supporter:restore"),
            enabled = model.operation == null
        ) { Text("Restore purchases") }
        TextButton(onClick = { desktopOpenLink(store.termsUrl) },
            modifier = Modifier.controlFocus()) { Text("Terms of Use") }
        TextButton(onClick = { desktopOpenLink(PICTURESHOW_PRIVACY_URL) },
            modifier = Modifier.controlFocus()) { Text("Privacy Policy") }
    }
}

private class StoreSupporter(private val bridge: StoreKitBridge) {
    private val store = bridge.store
    val pendingMessage = "Waiting for the ${store.displayName} to confirm your payment."
    private val unavailableMessage = "The Supporter subscription is not available in the ${store.displayName}."
    private val failureMessage = "Could not complete the ${store.displayName} request. Try again later."
    var entitlement by mutableStateOf<StoreEntitlement?>(null)
        private set
    var product by mutableStateOf<StoreProduct?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var offerMessage by mutableStateOf<String?>(null)
        private set
    var operation by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var showManageInstructions by mutableStateOf(false)
        private set

    private var entitlementRead = 0

    suspend fun load() {
        if (loading) return
        loading = true
        try {
            refreshEntitlement()
            product = bridge.products().firstOrNull { it.id == bridge.supporterProductId }
            offerMessage = if (product == null) unavailableMessage else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            product = null
            offerMessage = failure.messageForSupporter() ?: failureMessage
        } finally {
            loading = false
        }
    }

    suspend fun purchase() {
        if (operation != null || product == null || entitlement != null) return
        runStoreOperation(pendingMessage) {
            refreshEntitlement()
            if (entitlement == null) {
                when (bridge.purchase(bridge.supporterProductId)) {
                    StorePurchase.PURCHASED -> {
                        refreshEntitlement()
                        if (entitlement == null) notice = pendingMessage
                    }
                    StorePurchase.PENDING -> if (entitlement == null) notice = pendingMessage
                    StorePurchase.CANCELLED -> Unit
                }
            }
        }
    }

    suspend fun restore() = runStoreOperation(RESTORING) {
        bridge.restore()
        refreshEntitlement()
        if (entitlement == null) {
            notice = "No active Supporter subscription was found for this ${store.accountName}."
        }
    }

    suspend fun manage() {
        showManageInstructions = try {
            !bridge.manage()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            true
        }
    }

    suspend fun observe() {
        bridge.transactionUpdates.collect {
            try {
                refreshEntitlement()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (operation == null) notice = failure.messageForSupporter()
            }
        }
    }

    private suspend fun refreshEntitlement() {
        val read = ++entitlementRead
        val result = bridge.currentEntitlements()
        if (read != entitlementRead) return
        entitlement = result.firstOrNull { it.productId == bridge.supporterProductId && it.active }
        if (entitlement != null) notice = null
    }

    private suspend fun runStoreOperation(message: String, action: suspend () -> Unit) {
        if (operation != null) return
        operation = message
        if (notice != pendingMessage) notice = null
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.messageForSupporter()
            if (message != null) notice = message
        } finally {
            operation = null
        }
    }

    private fun Exception.messageForSupporter() = when ((this as? StoreRequestException)?.failure) {
        StoreFailure.PAYMENTS_RESTRICTED -> "Purchases are unavailable on this device or ${store.accountName}."
        StoreFailure.PRODUCT_UNAVAILABLE -> unavailableMessage
        StoreFailure.NETWORK -> "Could not reach the ${store.displayName}. Check your connection and try again later."
        StoreFailure.CANCELLED -> null
        null -> failureMessage
    }
}
