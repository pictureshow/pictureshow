/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.pictureshow.desktop

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.LayoutDirection
import app.pictureshow.core.Words
import app.pictureshow.ui.LookType
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import app.pictureshow.ui.PictureshowTheme
import app.pictureshow.ui.WideSizes

private fun face(name: String, weight: FontWeight) = Font(
    name, requireNotNull(DesktopInputMode::class.java.getResourceAsStream("/fonts/$name.ttf")) { "$name is missing" }.use { it.readBytes() }, weight
)

/** The letters Android and the web app use, so the three read alike on every system (third_party/roboto/OFL.txt). */
private val Roboto: FontFamily by lazy {
    FontFamily(face("roboto-regular", FontWeight.Normal), face("roboto-medium", FontWeight.Medium), face("roboto-bold", FontWeight.Bold))
}

/** Page names, and a title without a logo of its own (spec/design/fonts/OFL.txt). */
private val Fraunces: FontFamily by lazy { FontFamily(face("fraunces", FontWeight.Bold)) }

private val sizes: LookType by lazy {
    WideSizes.run {
        LookType(title, pageName, rowHeading.copy(fontFamily = Roboto), body.copy(fontFamily = Roboto), button.copy(fontFamily = Roboto),
            cardTitle.copy(fontFamily = Roboto), facts.copy(fontFamily = Roboto), small.copy(fontFamily = Roboto))
    }
}

/** SET-28. Without a look, as in the film's own window, it is the dark one. */
@Composable
internal fun DesktopTheme(look: DesktopLook = DesktopLook(), route: DesktopRoute = DesktopRoute.Player, content: @Composable () -> Unit) {
    val light = desktopIsLight(look, route)
    PictureshowTheme(light, Fraunces, sizes) {
        // Text is worked out when it is drawn, so another language draws everything anew.
        key(DesktopLanguage.spoken) {
            CompositionLocalProvider(LocalDesktopLook provides look, LocalDesktopLight provides light, LocalLessMotion provides desktopLessMotion(look),
                LocalLayoutDirection provides if (Words.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalRippleConfiguration provides if (DesktopInputMode.keyboard) withKeys else withMouse, content = content)
        }
    }
}

private fun feedback(focused: Float) = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = .16f, focusedAlpha = focused, hoveredAlpha = .08f, pressedAlpha = .10f))
private val withKeys = feedback(focused = .10f)
/** A control clicked last keeps the focus: with a mouse it mustn't look as if the pointer were still on it. */
private val withMouse = feedback(focused = 0f)

/** The focus ring is for people on the keyboard: a click puts it away, the next key brings it back. */
internal object DesktopInputMode {
    var keyboard by mutableStateOf(true)
    /** False while a page changes or scrolls under a mouse that lies still: that enters a control too, but nobody pointed at it. */
    @Volatile var moved = true
}

/** A Surface that can be clicked tells a screen reader only its words; this says that it is a button. */
internal fun Modifier.pressed(): Modifier = semantics { role = Role.Button }
