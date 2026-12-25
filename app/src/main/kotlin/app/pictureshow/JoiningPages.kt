/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pictureshow.core.join.JoinDevice
import app.pictureshow.core.join.JoinHelper
import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinSession
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType

/** What a new device is told and what became of it, over the TV's pages. It takes no focus; whoever shows it hides it on Back. */
@Composable
internal fun JoinCard(step: JoinHelper.Step, modifier: Modifier = Modifier) {
    when (step) {
        JoinHelper.Step.Quiet -> Unit

        // Only a phone or tablet asks.
        is JoinHelper.Step.Question -> Unit

        // The person here has a PIN, and types it first.
        is JoinHelper.Step.Knocking -> TvJoinCard(
            tr("{device} wants to join", "device" to nameOf(step.device)),
            step.device.kind.shown,
            modifier
        ) { CardLine(tr("To let it in: Settings → Account → Add a device")) }

        is JoinHelper.Step.Showing -> TvJoinCard(
            tr("{device} wants to join", "device" to nameOf(step.device)),
            step.device.kind.shown,
            modifier
        ) {
            SpokenCode(step.code, Modifier.fillMaxWidth())
            CardLine(typeThis(step.device))
        }

        is JoinHelper.Step.LettingIn -> TvJoinCard(tr("Letting {device} in…", "device" to step.name), null, modifier) {}

        is JoinHelper.Step.Ended -> TvJoinCard(outcomeOf(step), null, modifier) {
            if (step.warns) {
                CardLine(notYours())
                CardLine(tr("Press Back to close this."))
            }
        }
    }
}

@Composable
private fun SpokenCode(code: String, modifier: Modifier) {
    val spoken = tr("Code {code}", "code" to code.toList().joinToString(" "))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        CodeFigures(code, DarkLook.text, modifier.semantics { contentDescription = spoken })
    }
}

/** The one button of "Add a device": it closes a warning first, and the page after that. */
@Composable
internal fun JoinDone(step: JoinHelper.Step, onClose: () -> Unit, onDone: () -> Unit) {
    val warning = (step as? JoinHelper.Step.Ended)?.warns == true
    Action(
        if (warning) tr("Close") else tr("Done"),
        Modifier.padding(top = 12.dp).testTag("devices:done"),
        onClick = if (warning) onClose else onDone
    )
}

/** The same on "Add a device", where the code is what the page is for: who asks, and the code as large as the sign-in page has it. */
@Composable
internal fun JoinOnPage(step: JoinHelper.Step) {
    if (step == JoinHelper.Step.Quiet) return
    Column(
        Modifier.padding(top = 12.dp).testTag("joining:page")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val head: @Composable (String) -> Unit = { androidx.tv.material3.Text(it, color = DarkLook.text, style = TvType.rowHeading) }
        when (step) {
            is JoinHelper.Step.Showing -> {
                head(tr("{device} wants to join", "device" to nameOf(step.device)))
                SpokenCode(step.code, Modifier)
                CardLine(tr("Only for your own devices: it gets in as you."))
            }

            is JoinHelper.Step.LettingIn -> head(tr("Letting {device} in…", "device" to step.name))

            is JoinHelper.Step.Ended -> {
                head(outcomeOf(step))
                if (step.warns) CardLine(notYours())
            }

            // Whoever opened this page has typed the PIN already.
            is JoinHelper.Step.Knocking, is JoinHelper.Step.Question, JoinHelper.Step.Quiet -> Unit
        }
    }
}

/** What helps against a device nobody knows: Jellyfin ends every other sign-in of a person whose password changes. */
internal fun notYours() = tr("Not one of yours? Change your password on the server. That signs your other devices out.")

private fun outcomeOf(step: JoinHelper.Step.Ended) = when (step.outcome) {
    JoinSession.Outcome.SIGNED_IN -> tr("{device} is signed in as {user}", "device" to step.name, "user" to step.person)
    JoinSession.Outcome.ASKED_FOR_PASSWORD -> tr("{device} asks for {user}'s password now", "device" to step.name, "user" to step.person)
    JoinSession.Outcome.NOT_REACHED -> tr("{device} can't reach your server", "device" to step.name)
    JoinSession.Outcome.SOMETHING_ELSE_MAY_BE_IN -> tr("Something else may have got in")
    JoinSession.Outcome.NO_ANSWER -> tr("No answer from {device}. It may be in.", "device" to step.name)
}

/** Names the device where that reads well: "the iPhone", but not "the Kim's phone" or a line of model numbers. */
private fun typeThis(device: JoinDevice): String {
    val short = device.name.isNotBlank() && device.name.length <= 12 && device.name.none { it == '\'' || it == '’' }
    return if (short) {
        tr("Type this on the {device}. Only for your own devices: it gets in as you.", "device" to device.name)
    } else {
        tr("Type this on it. Only for your own devices: it gets in as you.")
    }
}

/** A device's own name, or what it is. */
internal fun nameOf(device: JoinDevice) = device.name.ifBlank {
    when (device.kind) {
        JoinKind.PHONE -> tr("A phone")
        JoinKind.TABLET -> tr("A tablet")
        JoinKind.TV -> tr("A TV")
        JoinKind.COMPUTER -> tr("A computer")
    }
}

internal val JoinKind.shown get() = when (this) {
    JoinKind.PHONE -> DeviceKind.Phone
    JoinKind.TABLET -> DeviceKind.Tablet
    JoinKind.TV -> DeviceKind.TV
    JoinKind.COMPUTER -> DeviceKind.Computer
}

@Composable
private fun TvJoinCard(title: String, kind: DeviceKind?, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.widthIn(max = 304.dp).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(24.dp)
        .testTag("joining:card").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (kind != null) androidx.tv.material3.Icon(joinIcon(kind), contentDescription = null, Modifier.size(24.dp), tint = DarkLook.amber)
        androidx.tv.material3.Text(title, color = DarkLook.text, style = TvType.button)
    }
    content()
}

@Composable
private fun CardLine(text: String) = androidx.tv.material3.Text(text, color = DarkLook.second, style = TvType.body)

internal fun joinIcon(kind: DeviceKind) = when (kind) {
    DeviceKind.TV -> touchActionIcon("tv")
    DeviceKind.IPhone, DeviceKind.Phone -> touchActionIcon("phone")
    DeviceKind.Tablet -> TabletGlyph
    DeviceKind.Computer -> touchActionIcon("computer")
    DeviceKind.Browser -> BrowserGlyph
}

private val TabletGlyph = ImageVector.Builder("tablet", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 3f)
        lineTo(19f, 3f)
        lineTo(19f, 21f)
        lineTo(5f, 21f)
        close()
        moveTo(5f, 17f)
        lineTo(19f, 17f)
    }
}.build()

/** A globe: what every browser has in common. */
private val BrowserGlyph = ImageVector.Builder("browser", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f) {
        moveTo(3f, 12f)
        arcTo(9f, 9f, 0f, true, true, 21f, 12f)
        arcTo(9f, 9f, 0f, true, true, 3f, 12f)
        close()
        lineTo(21f, 12f)
        moveTo(12f, 3f)
        curveTo(7f, 8f, 7f, 16f, 12f, 21f)
        curveTo(17f, 16f, 17f, 8f, 12f, 3f)
        close()
    }
}.build()
