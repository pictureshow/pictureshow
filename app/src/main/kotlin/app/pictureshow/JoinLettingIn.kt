/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.pictureshow.core.Account
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.join.JoinHelper
import app.pictureshow.core.join.JoinPhoneHelper
import app.pictureshow.core.join.JoinPhoneHelper.Step
import app.pictureshow.core.join.JoinPhoneHelper.Why
import app.pictureshow.core.join.JoinSecret
import app.pictureshow.core.join.JoinServer
import app.pictureshow.core.join.JoinSession
import app.pictureshow.core.join.JoinSession.Outcome
import app.pictureshow.core.join.JoinTicket
import app.pictureshow.core.join.handOver
import app.pictureshow.core.tr
import app.pictureshow.ui.TvType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * A signed-in phone or tablet that lets others in while "Add a device" is open (JOIN-02). It lives as long as the page is on the way back,
 * so that what somebody said yes to is told when they come back to it.
 */
internal class LettingIn(
    private val context: Application,
    val account: Account,
    private val service: JellyfinService,
    private val headers: ServerHeadersLookup
) : ViewModel() {
    private val home = AndroidJoinHome(context)
    private val me = phoneAtHome(context)

    /** New televisions and computers: they show a code, this phone types it. */
    val typing: JoinPhoneHelper = JoinPhoneHelper(me, "pictureshow", home) { session, agreed -> letIn(session, agreed, typedName()) }

    /** New phones and tablets: they type the code that is shown here, and then the person here is asked (JOIN-08). */
    val showing: JoinHelper = JoinHelper(
        me,
        "pictureshow",
        home,
        SystemClock::elapsedRealtime,
        busy = { typing.step.value != Step.Looking },
        person = { account },
        letIn = { session, _, agreed -> letIn(session, agreed, shownName()) },
        asks = true
    )
    val typed = Channel<JoinSecret>(1)
    private val answers = Channel<Boolean>(1)
    private var access = emptyList<JoinServer.Header>()
    private val accessGoes = MutableStateFlow(false)

    /** The server is behind something that wants custom headers, and they go along. The question says so. */
    val withAccess: StateFlow<Boolean> = accessGoes.asStateFlow()

    /** Somebody sees the page. */
    @Volatile
    var seen = false

    // Not the page's: after the yes it goes on when the page is left, and it ends by itself.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val once = Mutex()
    private var work: Job? = null

    private fun typedName() = (typing.step.value as? Step.LettingIn)?.name.orEmpty()

    private fun shownName() = (showing.step.value as? JoinHelper.Step.LettingIn)?.name.orEmpty()

    /** [agreed]: somebody at this phone said yes to [name]. Nothing goes over before that. */
    private suspend fun letIn(session: JoinSession, agreed: Boolean, name: String): Outcome {
        check(agreed)
        val end = try {
            session.handOver(account, service, headers = access)
        } catch (e: JoinSession.SessionException) {
            // The page has words for it only when the code was typed here.
            if (!seen || typing.step.value !is Step.LettingIn) tell(tr("{device} isn't in. Try again.", "device" to called(name)))
            throw e
        }
        if (!seen) tell(outcomeWords(name, account.user.name, end))
        return end
    }

    private suspend fun tell(words: String) = withContext(Dispatchers.Main) { Toast.makeText(context, words, Toast.LENGTH_LONG).show() }

    /** While the page is on screen. */
    suspend fun run() = once.withLock {
        home.start()
        showing.openedByPerson()
        try {
            access = headers.toHandOver(account)
            accessGoes.value = access.isNotEmpty()
            withContext(Dispatchers.Default) {
                coroutineScope {
                    val found = newDevices(context).stateIn(this, SharingStarted.Eagerly, emptySet())
                    launch { typing.run(found) }
                    showing.run(found)
                }
            }
        } finally {
            // A question nobody sees is over.
            work?.cancel()
            showing.closedByPerson()
            home.stop()
        }
    }

    private fun free() = work?.isActive != true && typing.step.value == Step.Looking && showing.step.value == JoinHelper.Step.Quiet

    private fun start(step: suspend () -> Unit) {
        val before = work
        work = scope.launch {
            before?.cancelAndJoin()
            step()
        }
    }

    fun pick(one: JoinPhoneHelper.NewDevice) {
        if (free()) start { typing.letIn(one, typed, answers) }
    }

    /** [text]: what a QR says. The camera keeps seeing the same one, and others that aren't ours. */
    fun scan(text: String) {
        val ticket = if (free()) JoinTicket.parse(text) else null
        if (ticket != null) start { typing.letIn(ticket, answers) }
    }

    /** The phone's own camera read it and opened the app: the page may be seconds old, and the Wi-Fi not known to it yet. */
    fun arrived(ticket: JoinTicket) {
        back()
        start {
            home.ready()
            typing.letIn(ticket, answers)
        }
    }

    fun answer(yes: Boolean) {
        if (showing.step.value is JoinHelper.Step.Question) showing.answer(yes) else answers.trySend(yes)
    }

    /** Back to looking, whatever was going on. Whoever waited for a code here doesn't come back by themselves. */
    fun back() {
        work?.cancel()
        typing.again()
        showing.sendAway()
    }
}

/**
 * Settings → Account → Add a device on a phone or tablet. [onQuickConnect]: the server's own code, for other apps; it hears whether a new
 * device is on the list.
 */
@Composable
internal fun TouchLettingIn(
    account: Account,
    onQuickConnect: (Boolean) -> Unit,
    scanned: JoinTicket? = null,
    onScanned: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current.applicationContext as Application
    val service: JellyfinService = koinInject()
    val headers: ServerHeadersStore = koinInject()
    val letting = viewModel(key = account.key) { LettingIn(context, account, service, headers) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleStartEffect(letting) {
        letting.seen = true
        onStopOrDispose { letting.seen = false }
    }
    LaunchedEffect(letting) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { letting.run() } }
    val step by letting.typing.step.collectAsStateWithLifecycle()
    val card by letting.showing.step.collectAsStateWithLifecycle()
    val found by letting.typing.found.collectAsStateWithLifecycle()
    val access by letting.withAccess.collectAsStateWithLifecycle()
    StaysOn(step is Step.Typing || card is JoinHelper.Step.Showing)
    LaunchedEffect(scanned) {
        if (scanned != null) {
            letting.arrived(scanned)
            onScanned()
        }
    }
    val looking = step == Step.Looking && card == JoinHelper.Step.Quiet
    // After the yes nothing takes it back: the page may be left, and it is told how it ended.
    val away = looking || step is Step.LettingIn || card is JoinHelper.Step.LettingIn
    BackHandler(enabled = !away, onBack = letting::back)
    TouchPage(tr("Add a device"), if (away) onBack else letting::back) {
        when {
            card != JoinHelper.Step.Quiet -> ShownHere(card, account.user.name, access, letting::answer, letting::back)
            looking -> {
                Text(tr("Open Pictureshow on the new device."), style = MaterialTheme.typography.titleMedium)
                if (hasCamera(context)) Scanner(letting::scan)
                LookingForNew(found, { onQuickConnect(found.isNotEmpty()) }, letting::pick)
            }
            else -> {
                val twin = (step as? Step.Typing)?.let { typing -> found.count { it.device == typing.device } > 1 } == true
                TypedHere(step, account.user.name, access, twin, { letting.typed.trySend(it) }, letting::answer, letting::back)
            }
        }
    }
}

/**
 * Somebody looks from one screen to the other here: neither goes dark while there is a [code], nor in the first two minutes, when
 * somebody opens the app on the new device.
 */
@Composable
private fun StaysOn(code: Boolean) {
    var early by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(120_000)
        early = false
    }
    val view = LocalView.current
    val on = code || early
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

private enum class Camera { ASK, ON, REFUSED, BROKEN }

/** Android asks for the camera only once somebody wants to scan. After that the picture is there as soon as the page is. */
@Composable
private fun Scanner(onText: (String) -> Unit) {
    val context = LocalContext.current
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var camera by remember { mutableStateOf(if (allowed()) Camera.ON else Camera.ASK) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        camera = if (it) Camera.ON else Camera.REFUSED
    }
    // Back from the system's settings, or from the app that had the camera.
    LifecycleResumeEffect(Unit) {
        if (camera == Camera.BROKEN || (camera == Camera.REFUSED && allowed())) camera = Camera.ON
        onPauseOrDispose {}
    }
    when (camera) {
        Camera.ASK -> TouchAction(tr("Scan its code")) { ask.launch(Manifest.permission.CAMERA) }

        Camera.ON -> {
            val spoken = tr("Camera. Point it at the square code on the new device.")
            // All of it is in sight on a phone on its side too, with the start of the list.
            val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
            val most = minOf(420.dp, window * 3 / 5)
            QrCamera(
                Modifier.widthIn(max = most).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large)
                    .semantics { contentDescription = spoken },
                onBroken = { camera = Camera.BROKEN },
                onText
            )
        }

        Camera.REFUSED -> {
            JoinWords(tr("To scan the code on it, turn on Camera for Pictureshow in the settings of this device."))
            TouchSecondaryAction(tr("Open app settings"), onClick = context::openAppSettings)
        }

        Camera.BROKEN -> JoinWords(tr("The camera can't be used right now. Pick the new device below."))
    }
}

@Composable
private fun LookingForNew(found: List<JoinPhoneHelper.NewDevice>, onQuickConnect: () -> Unit, onPick: (JoinPhoneHelper.NewDevice) -> Unit) {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(found.isEmpty()) {
        long = false
        delay(10_000)
        long = true
    }
    if (found.isEmpty()) {
        Row(
            Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 2.dp)
            Text(
                if (long) {
                    tr("Nothing yet. Check that both devices are on the same Wi-Fi, and that Pictureshow is open on the new one.")
                } else {
                    tr("Looking for new devices at home…")
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        found.forEach { one -> JoinDeviceCard(one.device, tr("Wants to join")) { onPick(one) } }
    }
    JoinWords(tr("To type a code shown on a TV, pick the TV above."))
    SettingsNav(tr("Enter a Quick Connect code"), touch = true, "settings:quick-connect-code", onClick = onQuickConnect)
}

/** A new phone wants the code from this screen. */
@Composable
internal fun ShownHere(step: JoinHelper.Step, person: String, access: Boolean, onAnswer: (Boolean) -> Unit, onBack: () -> Unit) {
    when (step) {
        is JoinHelper.Step.Showing -> {
            Title(tr("{device} wants to join", "device" to nameOf(step.device)))
            val spoken = tr("Code {code}", "code" to step.code.toList().joinToString(" "))
            CodeFigures(
                step.code,
                MaterialTheme.colorScheme.onSurface,
                Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
                TvType.code.copy(textAlign = TextAlign.Center)
            )
            JoinWords(tr("Type this there. For your own devices only: it can do everything you can."))
        }

        is JoinHelper.Step.Question -> Question(step.name, person, access, onAnswer)
        is JoinHelper.Step.LettingIn -> GoingIn(step.name)
        is JoinHelper.Step.Ended -> Outcome(step.name, person, step.outcome, onBack)
        else -> JoinWaiting()
    }
}

/** This phone types the code of a new television or computer. */
@Composable
internal fun TypedHere(
    step: Step,
    person: String,
    access: Boolean,
    twin: Boolean,
    onCode: (JoinSecret) -> Unit,
    onAnswer: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    when (step) {
        is Step.Typing -> {
            // For translators: the code is on the screen of {tv} and is typed here.
            Title(
                step.device.name.ifBlank { null }?.let { tr("Enter the code shown on {tv}", "tv" to it) }
                    ?: tr("Enter the code shown on the other device")
            )
            CodeField(step, step.wrong, onCode)
            if (twin) JoinWords(tr("Two devices here have the same name. If the code is wrong for one, pick the other."))
        }

        is Step.Question -> Question(step.name, person, access, onAnswer)

        is Step.LettingIn -> GoingIn(step.name)

        is Step.Ended -> Outcome(step.name, person, step.outcome, onBack)

        is Step.Failed -> {
            TouchMessage(
                when (step.why) {
                    Why.NO_CODE -> tr("It isn't showing a code any more. Close Pictureshow there and open it again.")
                    Why.TOO_MANY_TRIES -> tr("That wasn't the code. Check that you picked the right screen.")
                    Why.OLD_QR -> tr("That code isn't valid any more. Use the one on the screen now.")
                    Why.NOT_REACHED -> tr("Couldn't reach it. Check that both are on the same Wi-Fi.")
                    Why.SERVER_SAID_NO -> tr("Your server didn't let it in. Try again.")
                    Why.BROKE_OFF -> tr("The connection broke off. Try again.")
                }
            )
            TouchAction(tr("Try again"), onClick = onBack)
        }

        Step.Looking, Step.Working -> JoinWaiting()
    }
}

/** Nobody is in without this yes, however the code came (JOIN-08). */
@Composable
private fun Question(name: String, person: String, access: Boolean, onAnswer: (Boolean) -> Unit) {
    Title(if (name.isEmpty()) tr("Let the new device in?") else tr("Let {device} in?", "device" to name))
    JoinWords(tr("It signs in as {user} and can do everything you can. Only go on if you're looking at that screen.", "user" to person))
    if (access) JoinWords(tr("It also gets the access key for your server."))
    TouchAction(tr("Let it in")) { onAnswer(true) }
    TouchSecondaryAction(tr("Not now")) { onAnswer(false) }
}

@Composable
private fun GoingIn(name: String) {
    Title(if (name.isEmpty()) tr("Letting the new device in…") else tr("Letting {device} in…", "device" to name))
    JoinWaiting()
}

private fun called(name: String) = name.ifEmpty { tr("The new device") }

@Composable
private fun Title(text: String) = Text(
    text,
    Modifier.semantics {
        heading()
        liveRegion = LiveRegionMode.Polite
    },
    style = MaterialTheme.typography.titleLarge
)

private fun outcomeWords(name: String, person: String, outcome: Outcome): String {
    val who = called(name)
    return when (outcome) {
        Outcome.SIGNED_IN -> tr("{device} is in as {user}.", "device" to who, "user" to person)
        Outcome.ASKED_FOR_PASSWORD -> tr("{device} has the address. It asks for {user}'s password.", "device" to who, "user" to person)
        Outcome.NOT_REACHED ->
            tr("{device} couldn't reach your server. Connect it to the same Wi-Fi as your server, then try again.", "device" to who)
        Outcome.NO_ANSWER -> tr("{device} was approved but didn't answer. Check that it's in.", "device" to who)
        Outcome.SOMETHING_ELSE_MAY_BE_IN ->
            tr("{device} isn't in, but something was approved. Look at the devices on your server.", "device" to who)
    }
}

@Composable
private fun Outcome(name: String, person: String, outcome: Outcome, onBack: () -> Unit) {
    val words = outcomeWords(name, person, outcome)
    if (outcome == Outcome.SIGNED_IN || outcome == Outcome.ASKED_FOR_PASSWORD) Title(words) else TouchMessage(words)
    TouchSecondaryAction(tr("Add another device"), onClick = onBack)
}
