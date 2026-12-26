/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.pictureshow.core.AccountStore
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.join.JoinArrival
import app.pictureshow.core.join.JoinDevice
import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinNewPhone
import app.pictureshow.core.join.JoinNewPhone.Step
import app.pictureshow.core.join.JoinSecret
import app.pictureshow.core.join.JoinSession.Answer
import app.pictureshow.core.tr
import app.pictureshow.ui.LocalLook
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

/** What others at home hear before a code is right: a name somebody gave this device in the app or its model, as with a television. */
internal fun phoneAtHome(context: Context) = JoinDevice(
    if (context.resources.configuration.smallestScreenWidthDp >= 600) JoinKind.TABLET else JoinKind.PHONE,
    DeviceChoices(context).name ?: Build.MODEL
)

/** This phone or tablet as a new device, for as long as its first page is open. */
internal class NewPhone(private val context: Context, service: JellyfinService) {
    private val home = AndroidJoinHome(context)
    private val me = phoneAtHome(context)
    val device = JoinNewPhone(
        me = me,
        app = "pictureshow",
        home = home,
        signIn = { it.signInHere(context, service) }
    )
    val typed = Channel<JoinSecret>(1)

    /** The one whose code is typed. */
    var picked by mutableStateOf<JoinNewPhone.Helper?>(null)

    suspend fun wait() {
        home.start()
        try {
            device.run { port -> announceNewDevice(context, home, me.kind, port) }
        } finally {
            home.stop()
        }
    }
}

/** Findable at home while this page is on screen (JOIN-02). */
@Composable
internal fun rememberNewPhone(): NewPhone {
    val context = LocalContext.current.applicationContext
    val service: JellyfinService = koinInject()
    val phone = remember { NewPhone(context, service) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(phone) {
        if (joinWorks) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { phone.wait() }
    }
    return phone
}

/** The signed-in Pictureshows at home, above the servers. */
@Composable
internal fun ColumnScope.SignedInHere(phone: NewPhone) {
    val cards by phone.device.cards.collectAsStateWithLifecycle()
    cards.forEach { one ->
        JoinDeviceCard(one.device, tr("Signed in. Type the code it shows.")) { phone.picked = one }
    }
}

@Composable
internal fun JoinDeviceCard(device: JoinDevice, line: String, onClick: () -> Unit) {
    val look = LocalLook.current
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = look.panel,
        contentColor = look.text,
        modifier = Modifier.fillMaxWidth().testTag("join:device")
    ) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(joinIcon(device.kind.shown), contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(nameOf(device), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(line, style = MaterialTheme.typography.bodySmall, color = look.second)
            }
            Icon(touchActionIcon("chevron-right"), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The code on the television or computer that was picked, typed here. [onPassword]: address and name came over and the password is asked
 * for, once the person says that this is their server (JOIN-06).
 */
@Composable
internal fun TouchJoinCode(
    phone: NewPhone,
    picked: JoinNewPhone.Helper,
    onSignedIn: () -> Unit,
    onPassword: (ConnectedServer, String) -> Unit
) {
    val service: JellyfinService = koinInject()
    val accounts: AccountStore = koinInject()
    val headersStore: ServerHeadersStore = koinInject()
    val step by phone.device.step.collectAsStateWithLifecycle()
    val signedIn by rememberUpdatedState(onSignedIn)
    val back = { phone.picked = null }
    // It stays on its page however long the code takes.
    LaunchedEffect(picked) { phone.device.join(picked, phone.typed) }
    LaunchedEffect(step) {
        ((step as? Step.Ended)?.arrival as? JoinArrival.SignedIn)?.keep(accounts, service) { signedIn() }
    }
    BackHandler(onBack = back)
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val offered = (step as? Step.Ended)?.arrival as? JoinArrival.Password
    if (offered != null) {
        TouchRoom(tr("Is this your server?"), null, onBack = back) {
            Text(offered.server.url, style = MaterialTheme.typography.titleMedium)
            TouchAction(tr("Yes, go on")) {
                phone.picked = null
                onPassword(offered.connected(headersStore), offered.user)
            }
            TouchSecondaryAction(tr("No"), onClick = back)
        }
        return
    }
    TouchJoinCodeWords(step, picked.device, { phone.typed.trySend(it) }, back)
}

@Composable
internal fun TouchJoinCodeWords(step: Step, helper: JoinDevice, onCode: (JoinSecret) -> Unit, onBack: () -> Unit) {
    val name = nameOf(helper)
    val title = if (step == Step.NoCode) tr("No code on {tv} yet", "tv" to name) else tr("Enter the code shown on {tv}", "tv" to name)
    TouchRoom(title, null, onBack) {
        val ended = endedWords(step, name)
        when {
            ended != null -> {
                TouchMessage(ended)
                TouchAction(tr("Back"), onClick = onBack)
            }

            step == Step.NoCode -> {
                JoinWords(tr("Open Settings → Account → Add a device there."))
                JoinWaiting()
            }

            else -> {
                val typing = step as? Step.Typing
                CodeField(typing, typing?.wrong, onCode)
                if (step == Step.Checking || step == Step.SigningIn || step is Step.Ended) JoinWaiting()
                // A television doesn't ask any more.
                if (step == Step.SigningIn && (helper.kind == JoinKind.PHONE || helper.kind == JoinKind.TABLET)) {
                    JoinWords(tr("Now tap “Let it in” on {device}.", "device" to name))
                }
                if (typing?.twin == true) {
                    JoinWords(tr("Another device here has the same name. If this one shows no code, go back and pick the other."))
                }
            }
        }
    }
}

@Composable
internal fun JoinWords(text: String) = Text(
    text,
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
internal fun JoinWaiting() = Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 3.dp)
}

/** Six boxes over one field. [typing]: the question it answers, null while nothing can be typed. */
@Composable
internal fun CodeField(typing: Any?, wrong: Answer?, onCode: (JoinSecret) -> Unit) {
    // Every new question starts empty.
    var digits by remember(typing) { mutableStateOf("") }
    val field = remember { FocusRequester() }
    val look = LocalLook.current
    val spoken = tr("Code, six digits")
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(typing) {
        if (typing == null) return@LaunchedEffect
        field.requestFocus()
        // The field takes the keyboard only once it has been drawn.
        withFrameNanos {}
        keyboard?.show()
    }
    // On a phone on its side the keyboard leaves room for the boxes and this sentence, no more.
    val both = remember { BringIntoViewRequester() }
    val words = when (wrong) {
        Answer.WRONG -> tr("That wasn't the code. Try again.")
        Answer.WRONG_NEW_CODE -> tr("That wasn't the code. There's a new one now.")
        else -> null
    }
    LaunchedEffect(typing) {
        if (words == null) return@LaunchedEffect
        // The empty field asks to be seen first.
        delay(300)
        both.bringIntoView()
    }
    Column(Modifier.bringIntoViewRequester(both), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BasicTextField(
                value = digits,
                onValueChange = { new ->
                    val plain = new.mapNotNull { it.digitToIntOrNull() }.take(6).joinToString("")
                    if (typing != null && plain != digits) {
                        digits = plain
                        JoinSecret.typed(plain)?.let(onCode)
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(field).testTag("join:code-field")
                    .semantics { contentDescription = spoken },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
                singleLine = true,
                cursorBrush = SolidColor(Color.Transparent),
                decorationBox = {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp).alpha(if (typing == null) .5f else 1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        repeat(6) { place ->
                            val here = typing != null && place == digits.length
                            Box(
                                Modifier.weight(1f, fill = false).widthIn(max = 56.dp).fillMaxWidth().heightIn(min = 60.dp)
                                    .background(look.panel, MaterialTheme.shapes.small)
                                    .border(if (here) 2.dp else 1.dp, if (here) look.text else look.second, MaterialTheme.shapes.small),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    digits.getOrNull(place)?.toString().orEmpty(),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            )
        }
        TouchMessage(words)
    }
}

/** Why it is over without this phone being in. Null while there is nothing to say. */
@Composable
private fun endedWords(step: Step, name: String): String? = when (step) {
    Step.TooManyTries -> tr("That wasn't the code. Check that you picked the right screen.")

    is Step.Ended -> when (step.arrival) {
        null -> tr("The connection to {tv} broke off. Try again.", "tv" to name)
        JoinArrival.NotReached -> tr("This phone can't reach your server. Check that both are on the same Wi-Fi.")
        JoinArrival.Refused -> tr("{tv} didn't let this phone in.", "tv" to name)
        JoinArrival.SomethingElse ->
            tr("Something else answered instead of your server. You're not signed in. Look at your devices on {tv}.", "tv" to name)
        is JoinArrival.SignedIn, is JoinArrival.Password -> null
    }

    else -> null
}
