/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook

/** The activity and focus regression use the same route. */
internal fun NavGraphBuilder.supporterScreen(nav: NavHostController, controller: SupporterController? = null) {
    composable("supporter") {
        if (BuildConfig.FIRE_TV) {
            FireSupporterScreen { nav.popBackStack() }
        } else {
            val context = LocalContext.current
            val owner = controller ?: checkNotNull((context.applicationContext as PictureshowApplication).supporter)
            val state by owner.state.collectAsStateWithLifecycle()
            LaunchedEffect(owner) { owner.refresh() }
            SupporterScreen(state, onPurchase = { context.activity()?.let(owner::purchase) }, onBack = { nav.popBackStack() })
        }
    }
}

@Composable
internal fun FireSupporterScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    var browserUnavailable by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(DarkLook.page).verticalScroll(rememberScrollState()).padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            tr("Support Pictureshow"),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() }
        )
        Text(tr("Pictureshow is free and open source. Visit the project website."))
        if (browserUnavailable) {
            UnavailableReason(
                tr("This TV couldn’t open the website. Visit pictureshow.app on another device."),
                Modifier.focusRequester(first)
            )
        } else {
            Button(
                onClick = {
                    val website = Intent(Intent.ACTION_VIEW, "https://pictureshow.app/".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
                    try {
                        context.startActivity(website)
                    } catch (_: ActivityNotFoundException) {
                        browserUnavailable = true
                    } catch (_: SecurityException) {
                        browserUnavailable = true
                    }
                },
                modifier = Modifier.focusRequester(first).testTag("supporter:website")
            ) {
                Text(tr("Visit pictureshow.app"))
            }
        }
        Button(onClick = onBack, modifier = Modifier.testTag("supporter:back")) { Text(tr("Back")) }
    }
    LaunchedEffect(browserUnavailable) { first.requestFocus() }
}

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

internal fun supporterManagementIntent() = Intent(
    Intent.ACTION_VIEW,
    "https://play.google.com/store/account/subscriptions?sku=supporter&package=app.pictureshow".toUri()
)

@Composable
internal fun SupporterScreen(state: SupporterState, onPurchase: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val management = remember { supporterManagementIntent() }
    var canManage by remember { mutableStateOf(management.resolveActivity(context.packageManager) != null) }
    Column(
        Modifier.fillMaxSize().background(DarkLook.page).verticalScroll(rememberScrollState()).padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // TalkBack on TV moves by spatial search, scoring candidates by their horizontal center as well as distance.
        // A short line (the price) between wide ones lost to the line after it, so reading lines span the full width;
        // left-aligned text without a background looks the same.
        // Unavailable still says what supporting is (the approved Offer copy, unchanged) and why this TV can't
        // subscribe, in a focused panel so the remote lands somewhere visible. Remote Back leaves; there is no
        // alternative payment route.
        if (state is SupporterState.Unavailable) {
            Text(
                tr("Support Pictureshow"),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.fillMaxWidth().semantics {
                    heading()
                }
            )
            Text(
                tr("Pictureshow is free and open source. Supporters pay monthly to have their feature requests read and considered first."),
                Modifier.fillMaxWidth()
            )
            Text(tr("Requests are not guaranteed to be built or delivered by a particular date."), Modifier.fillMaxWidth())
            UnavailableReason(state.reason.message(), Modifier.focusRequester(first))
        } else {
            Text(
                tr("Support Pictureshow"),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.fillMaxWidth().semantics {
                    heading()
                }
            )
            when (state) {
                SupporterState.Loading -> Text(tr("Checking Google Play…"), Modifier.focusRequester(first).focusable())
                is SupporterState.Offer -> {
                    Text(
                        tr(
                            "Pictureshow is free and open source. Supporters pay monthly to have their feature requests read and considered first."
                        ),
                        Modifier.fillMaxWidth()
                    )
                    Text(tr("Requests are not guaranteed to be built or delivered by a particular date."), Modifier.fillMaxWidth())
                    // Only the P1M recurring base plan is accepted at the ProductDetails boundary.
                    Text(
                        tr("{price} / month", "price" to state.product.price),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(tr("Renews monthly until cancelled. Cancel anytime in Google Play."), Modifier.fillMaxWidth())
                    Button(onClick = onPurchase, modifier = Modifier.focusRequester(first).testTag("supporter:purchase")) {
                        Text(tr("Become a supporter"))
                    }
                }
                SupporterState.Pending -> Text(
                    tr("Waiting for Google Play to confirm your payment."),
                    Modifier.focusRequester(first).focusable()
                )
                is SupporterState.Active -> {
                    Text(tr("Thank you for supporting Pictureshow!"), Modifier.fillMaxWidth())
                    Text(tr("Your supporter code"), Modifier.fillMaxWidth())
                    Text(
                        state.orderId ?: tr("Google Play has not returned your code. Reopen this screen later."),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.fillMaxWidth().focusRequester(first).focusable().testTag("supporter:code")
                    )
                    Text(tr("Email info@legitimateapps.com with your request and supporter code."), Modifier.fillMaxWidth())
                    Text(tr("Requests are not guaranteed to be built or delivered by a particular date."), Modifier.fillMaxWidth())
                    if (canManage) {
                        Button(onClick = {
                            try {
                                context.startActivity(management)
                            } catch (_: ActivityNotFoundException) {
                                canManage = false
                            } catch (_: SecurityException) {
                                canManage = false
                            }
                        }, modifier = Modifier.testTag("supporter:manage")) {
                            Text(tr("Manage or cancel in Google Play"))
                        }
                    } else {
                        Text(
                            tr("To manage or cancel, open Google Play Store → Payments and subscriptions → Subscriptions."),
                            modifier = Modifier.fillMaxWidth().focusable()
                        )
                    }
                }
                is SupporterState.Unavailable -> Unit
            }
            Button(onClick = onBack, modifier = Modifier.testTag("supporter:back")) { Text(tr("Back")) }
        }
    }
    LaunchedEffect(state::class) { first.requestFocus() }
}

@Composable
private fun UnavailableReason(text: String, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    // The same focus outline as the About screen's readable panels; nothing here is pressable.
    Text(
        text,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.focusable()
            .border(2.dp, if (focused) DarkLook.focus else DarkLook.quiet, RoundedCornerShape(TvLook.pictureRadius))
            .padding(16.dp).testTag("supporter:unavailable")
    )
}

private fun BillingFailure.message(): String = when (this) {
    BillingFailure.Unavailable -> tr(
        "You can't subscribe on this TV. Subscribing needs Google Play billing, which isn't available on this TV or its Google account."
    )
    BillingFailure.Network -> tr("Could not reach Google Play. Check your connection and try again later.")
    BillingFailure.ProductMissing -> tr("The Supporter subscription is not available in Google Play.")
    BillingFailure.Other -> tr("Could not complete the Google Play request. Try again later.")
}
