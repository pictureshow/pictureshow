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
import app.pictureshow.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp

internal val SUPPORTER_DESCRIPTION: String get() = tr("Pictureshow is free and open source. Supporters pay monthly to have their feature requests read and considered first.")
internal val SUPPORTER_NO_GUARANTEE: String get() = tr("Requests are not guaranteed to be built or delivered by a particular date.")

private enum class SupporterNotice {
    Pending,
    Restoring,
    Unavailable,
    Failure,
    NoActiveSubscription,
    PaymentsRestricted,
    Network,
}

internal enum class SupporterStore(
    val termsUrl: String,
) {
    APPLE("https://www.apple.com/legal/internet-services/itunes/dev/stdeula/"),
    MICROSOFT("https://www.microsoft.com/en-us/store/b/terms-of-sale");

    val manageInstructions: String
        get() = when (this) {
            APPLE -> tr("To manage or cancel, open the App Store, then choose your name, Account Settings, and Subscriptions.")
            MICROSOFT -> tr("To manage or cancel, open the Microsoft Store, select your profile, then Subscriptions, or go to account.microsoft.com/services.")
        }

    val manageLabel: String
        get() = when (this) {
            APPLE -> tr("Manage or cancel in the App Store")
            MICROSOFT -> tr("Manage or cancel in the Microsoft Store")
        }

    val renewsNote: String
        get() = when (this) {
            APPLE -> tr("Renews monthly until cancelled. Cancel anytime in the App Store.")
            MICROSOFT -> tr("Renews monthly until cancelled. Cancel anytime in the Microsoft Store.")
        }

    val checkingLabel: String
        get() = when (this) {
            APPLE -> tr("Checking the App Store…")
            MICROSOFT -> tr("Checking the Microsoft Store…")
        }
}

private fun SupporterStore.message(kind: SupporterNotice): String = when (kind) {
    SupporterNotice.Pending -> when (this) {
        SupporterStore.APPLE -> tr("Waiting for the App Store to confirm your payment.")
        SupporterStore.MICROSOFT -> tr("Waiting for the Microsoft Store to confirm your payment.")
    }
    SupporterNotice.Restoring -> tr("Restoring purchases…")
    SupporterNotice.Unavailable -> when (this) {
        SupporterStore.APPLE -> tr("The Supporter subscription is not available in the App Store.")
        SupporterStore.MICROSOFT -> tr("The Supporter subscription is not available in the Microsoft Store.")
    }
    SupporterNotice.Failure -> when (this) {
        SupporterStore.APPLE -> tr("Could not complete the App Store request. Try again later.")
        SupporterStore.MICROSOFT -> tr("Could not complete the Microsoft Store request. Try again later.")
    }
    SupporterNotice.NoActiveSubscription -> when (this) {
        SupporterStore.APPLE -> tr("No active Supporter subscription was found for this Apple Account.")
        SupporterStore.MICROSOFT -> tr("No active Supporter subscription was found for this Microsoft account.")
    }
    SupporterNotice.PaymentsRestricted -> when (this) {
        SupporterStore.APPLE -> tr("Purchases are unavailable on this device or Apple Account.")
        SupporterStore.MICROSOFT -> tr("Purchases are unavailable on this device or Microsoft account.")
    }
    SupporterNotice.Network -> when (this) {
        SupporterStore.APPLE -> tr("Could not reach the App Store. Check your connection and try again later.")
        SupporterStore.MICROSOFT -> tr("Could not reach the Microsoft Store. Check your connection and try again later.")
    }
}

@Composable
internal fun StoreSupporterPage(bridge: StoreKitBridge) {
    val model = remember(bridge) { StoreSupporter(bridge) }
    val store = bridge.store
    val scope = rememberCoroutineScope()
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(model, focused) { if (focused || model.product == null) model.load() }
    LaunchedEffect(model) { model.observe() }

    InformationPage(tr("Support Pictureshow"), SUPPORTER_DESCRIPTION, width = 640.dp) {
        Text(SUPPORTER_NO_GUARANTEE, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val entitlement = model.entitlement
        val product = model.product
        if (entitlement != null) {
            Text(tr("Thank you for supporting Pictureshow!"), style = MaterialTheme.typography.titleLarge)
            val code = entitlement.supporterCode
            if (code != null) {
                Text(tr("Your supporter code"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(code, fontFamily = FontFamily.Monospace) }
                Text(tr("Email info@legitimateapps.com with your request and supporter code."))
            } else if (store == SupporterStore.APPLE) {
                Text(tr("Reopen this screen later."))
            }
            QuietButton(
                onClick = { scope.launch { model.manage() } },
                modifier = Modifier.controlFocus().probe("supporter:manage")
            ) { Text(store.manageLabel) }
            if (model.showManageInstructions) {
                Text(store.manageInstructions)
            }
        } else if (product != null) {
            Text(product.name)
            Text(tr("{price} / month", "price" to product.displayPrice), style = MaterialTheme.typography.headlineSmall)
            Text(store.renewsNote)
            if (model.notice == SupporterNotice.Pending && model.operation == null) {
                Text(store.message(SupporterNotice.Pending), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                Button(
                    onClick = { scope.launch { model.purchase() } },
                    modifier = Modifier.controlFocus().probe("supporter:purchase"),
                    enabled = model.operation == null && !model.loading
                ) { Text(tr("Become a supporter")) }
            }
        } else {
            Text(if (model.loading) store.checkingLabel else model.offerMessage?.let { store.message(it) } ?: store.checkingLabel)
        }
        (model.operation ?: model.notice?.takeUnless { it == SupporterNotice.Pending && product != null })?.let {
            Text(store.message(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        QuietButton(
            onClick = { scope.launch { model.restore() } },
            modifier = Modifier.controlFocus().probe("supporter:restore"),
            enabled = model.operation == null
        ) { Text(tr("Restore purchases")) }
        TextButton(onClick = { desktopOpenLink(store.termsUrl) },
            modifier = Modifier.controlFocus()) { Text(tr("Terms of Use")) }
        TextButton(onClick = { desktopOpenLink(PICTURESHOW_PRIVACY_URL) },
            modifier = Modifier.controlFocus()) { Text(tr("Privacy Policy")) }
    }
}

private class StoreSupporter(private val bridge: StoreKitBridge) {
    var entitlement by mutableStateOf<StoreEntitlement?>(null)
        private set
    var product by mutableStateOf<StoreProduct?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var offerMessage by mutableStateOf<SupporterNotice?>(null)
        private set
    var operation by mutableStateOf<SupporterNotice?>(null)
        private set
    var notice by mutableStateOf<SupporterNotice?>(null)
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
            offerMessage = if (product == null) SupporterNotice.Unavailable else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            product = null
            offerMessage = failure.messageForSupporter() ?: SupporterNotice.Failure
        } finally {
            loading = false
        }
    }

    suspend fun purchase() {
        if (operation != null || product == null || entitlement != null) return
        runStoreOperation(SupporterNotice.Pending) {
            refreshEntitlement()
            if (entitlement == null) {
                when (bridge.purchase(bridge.supporterProductId)) {
                    StorePurchase.PURCHASED -> {
                        refreshEntitlement()
                        if (entitlement == null) notice = SupporterNotice.Pending
                    }
                    StorePurchase.PENDING -> if (entitlement == null) notice = SupporterNotice.Pending
                    StorePurchase.CANCELLED -> Unit
                }
            }
        }
    }

    suspend fun restore() = runStoreOperation(SupporterNotice.Restoring) {
        bridge.restore()
        refreshEntitlement()
        if (entitlement == null) {
            notice = SupporterNotice.NoActiveSubscription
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

    private suspend fun runStoreOperation(message: SupporterNotice, action: suspend () -> Unit) {
        if (operation != null) return
        operation = message
        if (notice != SupporterNotice.Pending) notice = null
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
        StoreFailure.PAYMENTS_RESTRICTED -> SupporterNotice.PaymentsRestricted
        StoreFailure.PRODUCT_UNAVAILABLE -> SupporterNotice.Unavailable
        StoreFailure.NETWORK -> SupporterNotice.Network
        StoreFailure.CANCELLED -> null
        null -> SupporterNotice.Failure
    }
}
