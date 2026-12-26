/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class RemembersCardTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule
    val compose = createComposeRule()

    // Back from Season 5's page asked for Season 5 and got Season 2, the card that had held focus for a frame before.
    @Test fun aCardAskedForByNameGetsTheFocusAndTheRemoteGoesBackToTheLastOne() {
        val cards = listOf("a", "b", "c").associateWith { FocusRequester() }
        val below = FocusRequester()
        lateinit var focus: FocusManager
        compose.setContent {
            focus = LocalFocusManager.current
            Column {
                LazyRow(Modifier.remembersCard()) {
                    items(cards.keys.toList()) { Box(Modifier.size(80.dp).testTag(it).focusRequester(cards.getValue(it)).focusable()) }
                }
                Box(Modifier.size(80.dp).testTag("below").focusRequester(below).focusable())
            }
        }
        fun ask(requester: FocusRequester) = compose.runOnIdle { requester.requestFocus() }
        ask(cards.getValue("b"))
        ask(below)
        ask(cards.getValue("c"))
        compose.onNodeWithTag("c").assertIsFocused()
        ask(below)
        compose.runOnIdle { focus.moveFocus(FocusDirection.Up) }
        compose.onNodeWithTag("c").assertIsFocused()
    }
}
