/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class DesktopSheetTest {
    @Composable private fun Sample(rows: Int, open: MutableState<Boolean>, selected: Int = 2) {
        val opener = remember { FocusRequester() }
        Box(Modifier.size(900.dp, 600.dp)) {
            Box(Modifier.align(Alignment.BottomStart)) {
                Button({ open.value = true }, Modifier.focusRequester(opener).probe("open")) { Text("Open") }
                DesktopSheet(open.value, "Sample", opener, { open.value = false }, tag = "sample") {
                    repeat(rows) { SheetChoice("Row $it", it == selected, "row:$it") {} }
                    if (rows == 0) PlaybackInfo((1..30).map { PlaybackInfoSection("Section $it", listOf("Detail $it")) })
                }
            }
        }
    }

    @Test fun opensOnTheChoiceInForceAndGivesTheButtonFocusBack() = runComposeUiTest {
        val open = mutableStateOf(false)
        setContent { DesktopTheme { Sample(6, open) } }
        onNodeWithTag("open").requestFocus().performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag("row:2").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag("row:3").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag("sample").assertDoesNotExist()
        onNodeWithTag("open").assertIsFocused()
    }

    @Test fun aPageOfTextScrollsWithTheKeyboard() = runComposeUiTest {
        val open = mutableStateOf(true)
        setContent { DesktopTheme { Sample(0, open) } }
        waitForIdle()
        onNodeWithTag("sample:close").assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
        waitForIdle()
        onNodeWithText("Detail 30").assertIsDisplayed()
    }

    @Test fun standsBesideItsButtonAndNeverLeavesTheWindow() {
        val place = BesideButton(10, 12)
        val window = IntSize(1000, 700)
        val panel = IntSize(400, 300)
        assertEquals(IntOffset(100, 340), place.calculatePosition(IntRect(100, 650, 200, 690), window, LayoutDirection.Ltr, panel), "above a low button")
        assertEquals(IntOffset(100, 90), place.calculatePosition(IntRect(100, 40, 200, 80), window, LayoutDirection.Ltr, panel), "below a high one")
        assertEquals(588, place.calculatePosition(IntRect(900, 40, 990, 80), window, LayoutDirection.Ltr, panel).x)
        assertEquals(IntOffset(12, 12), place.calculatePosition(IntRect(0, 650, 90, 690), IntSize(300, 700), LayoutDirection.Ltr, IntSize(400, 800)), "a sheet too big for the window keeps its start on screen")
    }
}
