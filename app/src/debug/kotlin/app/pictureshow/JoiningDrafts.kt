/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.TouchLook

/* Pages a phone gets once it can join by itself or let others in. No release has them; JoiningFixtureActivity shows them. */

private const val CODE_LENGTH = 6

/** The six digits another screen shows. [wrong] is said under them and clears nothing by itself. */
@Composable
internal fun TouchCodePage(
    screenName: String,
    kind: DeviceKind,
    code: String,
    onCode: (String) -> Unit,
    wrong: String?,
    checking: Boolean,
    onBack: () -> Unit
) = TouchPage("", onBack) {
    val field = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(joinIcon(kind), contentDescription = null, Modifier.size(56.dp), tint = LocalLook.current.amber)
        Text(
            tr("Enter the code on {screen}", "screen" to screenName),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        CodeField(code, onCode, checking, Modifier.focusRequester(field))
        if (wrong != null) {
            Text(
                wrong,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center
            )
        }
    }
    LaunchedEffect(Unit) { field.requestFocus() }
}

/** One field drawn as six boxes, so a paste, a keyboard and a screen reader all find one place to type. */
@Composable
private fun CodeField(code: String, onCode: (String) -> Unit, checking: Boolean, modifier: Modifier) {
    val label = tr("Code, six digits")
    var focused by remember { mutableStateOf(false) }
    // Digits are read from left to right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = code,
            onValueChange = { typed -> onCode(typed.filter(Char::isDigit).take(CODE_LENGTH)) },
            modifier = modifier.onFocusChanged { focused = it.isFocused }.testTag("joining:code").semantics { contentDescription = label },
            readOnly = checking,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            decorationBox = {
                Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(CODE_LENGTH) { at ->
                        if (at == CODE_LENGTH / 2) Spacer(Modifier.size(8.dp))
                        Digit(code.getOrNull(at), next = focused && !checking && at == code.length, Modifier.weight(1f, fill = false))
                    }
                }
            }
        )
    }
}

@Composable
private fun Digit(digit: Char?, next: Boolean, modifier: Modifier) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(TouchLook.pictureRadius)
    Box(
        modifier.widthIn(max = 48.dp).fillMaxWidth().heightIn(min = 56.dp).background(look.panel, shape)
            .border(if (next) 2.dp else 0.dp, if (next) look.amber else Color.Transparent, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(digit?.toString().orEmpty(), style = MaterialTheme.typography.titleLarge, color = look.text)
    }
}

/** Another device asks to be signed in as this viewer. [owner]: they run the server, so it could change its settings too. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LetInSheet(deviceName: String, kind: DeviceKind, viewer: String, owner: Boolean, onLetIn: () -> Unit, onNotNow: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onNotNow,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(joinIcon(kind), contentDescription = null, Modifier.size(48.dp), tint = LocalLook.current.amber)
            Text(
                tr("Let {device} in?", "device" to deviceName),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Text(
                if (owner) {
                    tr("It signs in as {user} and can do everything you can, including changing your server's settings.", "user" to viewer)
                } else {
                    tr("It signs in as {user} and can do everything you can.", "user" to viewer)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Text(
                tr("Only go on if you're looking at that screen."),
                Modifier.padding(bottom = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            TouchAction(tr("Let it in"), onClick = onLetIn)
            TouchSecondaryAction(tr("Not now"), onClick = onNotNow)
        }
    }
}
