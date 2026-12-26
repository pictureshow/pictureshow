/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/** A television nobody is signed in on: the code and the QR a phone lets it in with (JOIN-02 to JOIN-06). */
package app.pictureshow

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import app.pictureshow.core.AccountStore
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.join.JoinArrival
import app.pictureshow.core.join.JoinDevice
import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinNewDevice
import app.pictureshow.core.join.JoinNewDevice.Step
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvType
import org.koin.compose.koinInject

/** This television as a new device, between two visits of its first page. */
private class NewTv(private val context: Context, private val service: JellyfinService) {
    private val home = AndroidJoinHome(context)

    // Before the code is right a phone hears the name somebody gave this TV here or its model, never the system's: that one often holds a person's.
    // Afterwards it hears the one this TV will have in the server's list of devices.
    val device = JoinNewDevice(
        me = JoinDevice(JoinKind.TV, DeviceChoices(context).name ?: Build.MODEL),
        app = "pictureshow",
        home = home,
        now = SystemClock::elapsedRealtime,
        addresses = home::addresses,
        signIn = { it.signInHere(context, service) }
    )

    suspend fun wait() {
        home.start()
        try {
            device.run { port -> announceNewDevice(context, home, JoinKind.TV, port) }
        } finally {
            home.stop()
        }
    }
}

/**
 * The right half of the television's first page. Nothing until a phone could come in with it, and nothing the remote stops on.
 * [onPassword]: the phone handed over address and name, and this TV asks for the password itself (JOIN-06).
 */
@Composable
internal fun NewTvCode(onSignedIn: () -> Unit, onPassword: (ConnectedServer, String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val service: JellyfinService = koinInject()
    val accounts: AccountStore = koinInject()
    // Without it, as in a test of the page around this, no phone is waited for.
    val headersStore = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ServerHeadersStore>() } ?: return
    val tv = remember { NewTv(context, service) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tv) {
        if (!joinWorks) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            tv.device.openedByPerson()
            tv.wait()
        }
    }
    val step by tv.device.step.collectAsStateWithLifecycle()
    val signedIn by rememberUpdatedState(onSignedIn)
    val password by rememberUpdatedState(onPassword)
    LaunchedEffect(step) {
        when (val arrival = (step as? Step.Ended)?.arrival) {
            is JoinArrival.SignedIn -> arrival.keep(accounts, service) { signedIn() }
            is JoinArrival.Password -> password(arrival.connected(headersStore), arrival.user)
            else -> Unit
        }
    }
    val shown by tv.device.shown.collectAsStateWithLifecycle()
    if (shown != null || step == Step.SigningIn) NewTvCodeWords(shown, step, modifier)
}

@Composable
internal fun NewTvCodeWords(shown: JoinNewDevice.Shown?, step: Step, modifier: Modifier = Modifier) {
    val ended = (step as? Step.Ended)?.let { endedWords(it.arrival) }
    Column(modifier.testTag("join:new-tv"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (shown == null || step == Step.SigningIn) {
            Text(tr("Continue on your other device"), style = TvType.rowHeading, modifier = Modifier.semantics { heading() })
            Text(
                tr("It asks whether to let this TV in."),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = TvType.body,
                color = DarkLook.second
            )
            return@Column
        }
        Text(tr("Already have Pictureshow on another device?"), style = TvType.rowHeading, modifier = Modifier.semantics { heading() })
        Text(
            ended ?: tr("Open Settings → Account → Add a device there. Scan this, or type the code."),
            if (ended == null) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = TvType.body,
            color = if (ended == null) DarkLook.second else DarkLook.text
        )
        val words = tr("QR code for Pictureshow on your other device")
        QuickConnectQrCard(shown.ticket, Modifier.clearAndSetSemantics { contentDescription = words }, size = 200.dp)
        shown.code?.let { digits ->
            val spoken = tr("Code {code}", "code" to digits.toList().joinToString(" "))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                CodeFigures(digits, DarkLook.text, Modifier.testTag("join:code").semantics { contentDescription = spoken })
            }
        }
    }
}

/** What went wrong with the last one, above the next code. Null while there is nothing to say. */
private fun endedWords(arrival: JoinArrival?): String? = when (arrival) {
    null -> tr("The connection to your other device broke off. Try again.")
    JoinArrival.NotReached -> tr("This TV can't reach your server. Check that both are on the same network.")
    JoinArrival.Refused -> tr("Your other device didn't let this TV in.")
    JoinArrival.SomethingElse -> tr("Something else was let in, not this TV. Look at the devices on your server.")
    is JoinArrival.SignedIn, is JoinArrival.Password -> null
}
