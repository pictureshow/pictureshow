/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.MaterialTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

private const val ABOUT =
    "Pictureshow is free and open source. Supporters pay monthly to have their feature requests read " +
        "and considered first."
private const val NO_BILLING =
    "You can't subscribe on this TV. Subscribing needs Google Play billing, which isn't available on " +
        "this TV or its Google account."
private const val NO_PROMISE = "Requests are not guaranteed to be built or delivered by a particular date."

/** A TV without Play billing still explains supporting, says why it can't subscribe, and lands the remote somewhere. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class SupporterUnavailableTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun billingUnavailableExplainsSupportingAndWhyWithAFocusedReason() {
        var backs = 0
        compose.setContent { MaterialTheme { SupporterScreen(SupporterState.Unavailable(BillingFailure.Unavailable), {}, { backs++ }) } }
        // What supporting is and what supporters get: the Offer screen's approved copy, word for word.
        listOf("Support Pictureshow", ABOUT, NO_PROMISE).forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        compose.onNodeWithText(NO_BILLING).assertIsDisplayed()
        compose.onNodeWithTag("supporter:unavailable").assertIsFocused()
        // Remote keys keep focus on the screen instead of landing nowhere.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("supporter:unavailable").assertIsFocused()
        compose.onNodeWithTag("supporter:purchase").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun everyUnavailableReasonKeepsTheExplanationAndItsOwnReason() {
        mapOf(
            BillingFailure.Network to "Could not reach Google Play. Check your connection and try again later.",
            BillingFailure.ProductMissing to "The Supporter subscription is not available in Google Play.",
            BillingFailure.Other to "Could not complete the Google Play request. Try again later."
        ).let { reasons ->
            val state = androidx.compose.runtime.mutableStateOf<SupporterState>(SupporterState.Loading)
            compose.setContent { MaterialTheme { SupporterScreen(state.value, {}, {}) } }
            reasons.forEach { (reason, message) ->
                compose.runOnIdle { state.value = SupporterState.Unavailable(reason) }
                compose.onNodeWithText(ABOUT).assertIsDisplayed()
                compose.onNodeWithText(message).assertIsDisplayed()
                compose.onNodeWithTag("supporter:unavailable").assertIsFocused()
            }
        }
    }

    @Test
    fun billingAvailableOfferIsUnchanged() {
        compose.setContent { MaterialTheme { SupporterScreen(SupporterState.Offer(SupporterProduct("$2.99", "P1M")), {}, {}) } }
        listOf(
            "Support Pictureshow",
            ABOUT,
            NO_PROMISE,
            "Renews monthly until cancelled. Cancel anytime in Google Play."
        ).forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("$2.99 / month").assertIsDisplayed()
        compose.onNodeWithTag("supporter:purchase").assertIsFocused()
        compose.onNodeWithTag("supporter:back").assertExists()
        compose.onNodeWithTag("supporter:unavailable").assertDoesNotExist()
        compose.onNodeWithText(NO_BILLING).assertDoesNotExist()
    }
}
