/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.PROFILE_PIN_MAX
import app.pictureshow.core.PROFILE_PIN_MIN
import app.pictureshow.core.ProfileLockStore
import app.pictureshow.core.ProfilePinResult
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.core.validProfilePin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the pad says under the dots after a try. Words live in strings.xml. */
internal enum class PinPadNote { NONE, WRONG, WAIT, TOO_SHORT, MISMATCH }

/**
 * A number pad, the same on a TV remote (D-pad focus, or the remote's number keys) and a touch screen. A pad instead
 * of a text field: no keyboard that differs per TV, and a TV keyboard would show the digits on screen.
 */
@Composable
internal fun ProfilePinPad(
    title: String,
    subtitle: String?,
    tv: Boolean,
    busy: Boolean,
    note: PinPadNote,
    waitSeconds: Int,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    clearSignal: Int = 0,
    /** Ten wrong tries: the pad goes away and only the actions (the password route) remain. */
    lockedOut: Boolean = false,
    actions: @Composable () -> Unit = {}
) {
    val palette = pinPalette(tv)
    var pin by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val ok = remember { FocusRequester() }
    // A digit from the remote's number keys moves focus to OK, so the remote's OK/Enter submits instead of pressing the
    // key focus rested on (rc39: Enter typed another "1"). Requested after the digit lands, when OK is enabled. A digit
    // typed by pressing a focused key (D-pad only) leaves focus where it is.
    var focusOk by remember { mutableStateOf(0) }
    var okFocused by remember { mutableStateOf(false) }
    var deleteFocused by remember { mutableStateOf(false) }
    var focusFirst by remember { mutableStateOf(0) }
    LaunchedEffect(focusOk) { if (focusOk > 0) runCatching { ok.requestFocus() } }
    LaunchedEffect(focusFirst) { if (focusFirst > 0) runCatching { first.requestFocus() } }
    // During a wait the keys rest too, so nobody types a PIN that would be thrown away.
    val keysOn = !busy && waitSeconds == 0
    LaunchedEffect(clearSignal) { pin = "" }
    // After each try (a wrong PIN, or the first entry of a new one) the pad starts over, so focus does too: on a
    // remote it would otherwise stay on OK, which the empty PIN just disabled.
    LaunchedEffect(clearSignal, keysOn) { if (clearSignal > 0 && keysOn && !lockedOut) runCatching { first.requestFocus() } }
    LaunchedEffect(lockedOut) { runCatching { first.requestFocus() } }
    fun type(digit: Char) {
        if (!busy && waitSeconds == 0 && !lockedOut && pin.length < PROFILE_PIN_MAX) pin += digit
    }
    fun submit() {
        if (!busy && waitSeconds == 0 && !lockedOut && pin.isNotEmpty()) onSubmit(pin)
    }
    val noteText = when {
        lockedOut -> tr("Too many wrong PINs, so the PIN is off. Sign in with the password, then set a new PIN in Settings.")
        waitSeconds >= 60 -> tr("Too many tries. Try again in {n} min.", "n" to (waitSeconds + 59) / 60)
        waitSeconds > 0 -> tr("Too many tries. Try again in {n} s.", "n" to waitSeconds)
        note == PinPadNote.WRONG -> tr("That PIN didn't match. Try again.")
        note == PinPadNote.TOO_SHORT -> tr("A PIN is {least} to {most} digits.", "least" to PROFILE_PIN_MIN, "most" to PROFILE_PIN_MAX)
        note == PinPadNote.MISMATCH -> tr("Those PINs didn't match. Type the new PIN again.")
        else -> ""
    }
    Column(
        modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            pinDigit(event.key)?.let {
                val before = pin.length
                type(it)
                if (pin.length > before) focusOk++
                true
            } ?: when (event.key) {
                Key.Backspace, Key.Delete -> {
                    pin = pin.dropLast(1)
                    // OK turns off with an empty PIN; don't leave focus on a disabled key.
                    if (pin.isEmpty() && okFocused) focusFirst++
                    true
                }
                Key.NumPadEnter -> {
                    submit()
                    true
                }
                else -> false
            }
        }.testTag("pin:pad"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 12.dp)
    ) {
        Text(
            title,
            style = if (tv) TvPageName else MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        subtitle?.let { Text(it, textAlign = TextAlign.Center, color = palette.variant, minLines = 2) }
        val entered = trn(pin.length, "{n} digit entered", "{n} digits entered")
        Text(
            if (pin.isEmpty()) "–" else "●".repeat(pin.length),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.heightIn(min = 40.dp).testTag("pin:dots").clearAndSetSemantics { contentDescription = entered }
        )
        Text(
            noteText,
            color = palette.error,
            textAlign = TextAlign.Center,
            modifier = Modifier.heightIn(min = 24.dp).testTag("pin:note").semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (lockedOut) {
            Column(
                Modifier.focusRequester(first).focusGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { actions() }
            return@Column
        }
        val rows = listOf("123", "456", "789")
        rows.forEachIndexed { index, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                keys.forEach { digit ->
                    PinKey(
                        digit.toString(),
                        tv,
                        keysOn,
                        Modifier.testTag("pin:key:$digit").then(
                            if (index == 0 &&
                                digit == '1'
                            ) {
                                Modifier.focusRequester(first)
                            } else {
                                Modifier
                            }
                        )
                    ) { type(digit) }
                }
            }
        }
        val clearLabel = tr("Delete last digit")
        val okLabel = tr("OK")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val deleteModifier = Modifier.testTag("pin:delete").semantics { contentDescription = clearLabel }
                .onFocusChanged { deleteFocused = it.isFocused }
            PinKey("⌫", tv, keysOn && pin.isNotEmpty(), deleteModifier) {
                pin = pin.dropLast(1)
                // ⌫ turns off with an empty PIN; a D-pad remote would be left with no focus, so the pad starts over at "1".
                if (pin.isEmpty() && deleteFocused) focusFirst++
            }
            PinKey("0", tv, keysOn, Modifier.testTag("pin:key:0")) { type('0') }
            val okModifier = Modifier.testTag("pin:ok").focusRequester(ok).onFocusChanged { okFocused = it.isFocused }
            PinKey(okLabel, tv, keysOn && pin.isNotEmpty(), okModifier, primary = true) { submit() }
        }
        actions()
    }
}

private fun pinDigit(key: Key): Char? = when (key) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}

@Composable
private fun PinKey(label: String, tv: Boolean, enabled: Boolean, modifier: Modifier, primary: Boolean = false, onClick: () -> Unit) {
    // The key is as wide as it looks: the look's side padding would leave a longer "OK" no room.
    val size = if (tv) Modifier.size(width = 80.dp, height = 44.dp) else Modifier.size(width = 80.dp, height = 56.dp)
    if (tv) {
        app.pictureshow.tv.Button(onClick = onClick, enabled = enabled, modifier = modifier.then(size), contentPadding = PaddingValues()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { androidx.tv.material3.Text(label) }
        }
    } else if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier.then(size), contentPadding = PaddingValues()) { Text(label) }
    } else {
        FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.then(size), contentPadding = PaddingValues()) {
            Text(label, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
internal fun PinTextAction(label: String, tv: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (tv) {
        app.pictureshow.tv.Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
            androidx.tv.material3.Text(label)
        }
    } else {
        TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) { Text(label) }
    }
}

/** Runs a PIN check off the main thread (the hash takes real time on a slow TV) and keeps the pad's note and wait. */
internal class PinCheck {
    var busy by mutableStateOf(false)
    var note by mutableStateOf(PinPadNote.NONE)
    var waitSeconds by mutableStateOf(0)
    var tries by mutableStateOf(0)
    var lockedOut by mutableStateOf(false)
}

@Composable
internal fun rememberPinCheck(
    store: ProfileLockStore,
    key: String,
    onUnlocked: () -> Unit,
    // Unlocking by default; Settings passes [ProfileLockStore.confirmForChange], which counts the same way (AUTH-19).
    attempt: suspend (key: String, pin: String, now: Long) -> ProfilePinResult = store::verify
): Pair<PinCheck, (String) -> Unit> {
    val check = remember(key) { PinCheck() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) {
        // A wait carried over from a restart shows straight away.
        val lock = store.lock(key) ?: return@LaunchedEffect
        if (app.pictureshow.core.profilePinLockedOut(lock)) {
            check.lockedOut = true
            return@LaunchedEffect
        }
        tickWait(check) { app.pictureshow.core.profilePinCooldown(store.lock(key) ?: lock, android.os.SystemClock.elapsedRealtime()) }
    }
    val submit: (String) -> Unit = { pin ->
        scope.launch {
            check.busy = true
            // A save that fails (storage full) must not crash the lock screen or hand back a fresh pad: the store has
            // already counted the try in memory, so the result is read from that count.
            val result = try {
                withContext(Dispatchers.Default) { attempt(key, pin, android.os.SystemClock.elapsedRealtime()) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pinResultAfterFailedCheck(store.lock(key), android.os.SystemClock.elapsedRealtime())
            } finally {
                check.busy = false
            }
            check.tries++
            when (result) {
                ProfilePinResult.UNLOCKED -> {
                    check.note = PinPadNote.NONE
                    onUnlocked()
                }
                ProfilePinResult.WRONG -> check.note = PinPadNote.WRONG
                ProfilePinResult.LOCKED_OUT -> check.lockedOut = true
                ProfilePinResult.WAIT -> {
                    check.note = PinPadNote.WAIT
                    tickWait(check) {
                        store.lock(key)?.let { app.pictureshow.core.profilePinCooldown(it, android.os.SystemClock.elapsedRealtime()) }
                            ?: 0
                    }
                }
            }
        }
    }
    return check to submit
}

/**
 * What the pad shows when a check threw: never a fresh pad. A locked-out or waiting count stays so; otherwise the try
 * reads as wrong, since the viewer was not unlocked.
 */
internal fun pinResultAfterFailedCheck(lock: app.pictureshow.core.ProfileLock?, now: Long): ProfilePinResult = when {
    lock == null -> ProfilePinResult.WRONG
    app.pictureshow.core.profilePinLockedOut(lock) -> ProfilePinResult.LOCKED_OUT
    app.pictureshow.core.profilePinCooldown(lock, now) > 0 -> ProfilePinResult.WAIT
    else -> ProfilePinResult.WRONG
}

private suspend fun tickWait(check: PinCheck, remaining: () -> Long) {
    while (true) {
        val left = remaining()
        check.waitSeconds = ((left + 999) / 1000).toInt()
        if (left <= 0) break
        delay(250)
    }
    if (check.note == PinPadNote.WAIT) check.note = PinPadNote.NONE
}

/**
 * Asks for a viewer's PIN before switching to it (AUTH-16). "Use the password instead" signs in again, which unlocks
 * the viewer so a forgotten PIN can be changed in Settings.
 */
@Composable
internal fun ProfilePinDialog(
    store: ProfileLockStore,
    key: String,
    name: String,
    tv: Boolean,
    onUnlocked: () -> Unit,
    onPassword: (() -> Unit)?,
    onCancel: () -> Unit,
    title: String = tr("Enter the PIN for {user}", "user" to name),
    attempt: suspend (key: String, pin: String, now: Long) -> ProfilePinResult = store::verify
) {
    val (check, submit) = rememberPinCheck(store, key, onUnlocked, attempt)
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PinSurface(tv, Modifier) {
            ProfilePinPad(
                title,
                null,
                tv,
                check.busy,
                check.note,
                check.waitSeconds,
                submit,
                clearSignal = check.tries,
                lockedOut = check.lockedOut
            ) {
                onPassword?.let { PinTextAction(tr("Forgot the PIN? Sign in with the password"), tv, Modifier.testTag("pin:password"), it) }
                PinTextAction(tr("Cancel"), tv, Modifier.testTag("pin:cancel"), onCancel)
            }
        }
    }
}

/**
 * [left] runs when Pictureshow leaves the screen: another app, the home screen, sleep. The activity's stop, not the page's, so
 * going on to another page isn't it, and neither is a rotation or a system dialog, which only pauses the activity.
 */
@Composable
internal fun WhenAppLeaves(left: () -> Unit) {
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP, activity as? LifecycleOwner ?: LocalLifecycleOwner.current) {
        if (activity?.isChangingConfigurations != true) left()
    }
}

/**
 * That the PIN was typed for the pages under one entry. It ends when the app leaves the screen, so whoever opens it from the
 * recent apps later is asked. Process memory only: a restored page asks again.
 */
internal class PinProof : androidx.lifecycle.ViewModel() {
    var key by mutableStateOf<String?>(null)
}

/** So long a page that lets others in stays open without anybody at it. */
private const val LEFT_ALONE = 300_000L

/** Runs [over] when nobody touched [content] or pressed a key on it for [LEFT_ALONE]: devices lie about, open. */
@Composable
internal fun UntilLeftAlone(over: () -> Unit, content: @Composable () -> Unit) {
    var touches by remember { mutableIntStateOf(0) }
    val end by rememberUpdatedState(over)
    LaunchedEffect(touches) {
        delay(LEFT_ALONE)
        end()
    }
    Box(
        Modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent(PointerEventPass.Initial).type != PointerEventType.Move) touches++
                }
            }
            .onPreviewKeyEvent {
                touches++
                false
            },
        propagateMinConstraints = true
    ) { content() }
}

/**
 * [content] signs others in as [account], so a viewer's PIN is asked before any of it is there, and again once nobody touched it for a
 * while. [known]: it was typed for this very visit, at the lock.
 */
@Composable
internal fun PinFirst(
    locks: ProfileLockStore,
    account: app.pictureshow.core.Account,
    proof: PinProof,
    onBack: () -> Unit,
    known: Boolean = false,
    content: @Composable () -> Unit
) {
    WhenAppLeaves { proof.key = null }
    if (known || proof.key == account.key || locks.lock(account.key) == null) {
        UntilLeftAlone({ proof.key = null }, content)
    } else {
        ProfilePinDialog(
            locks,
            account.key,
            account.user.name,
            tv = false,
            { proof.key = account.key },
            onPassword = null,
            onCancel = onBack
        )
    }
}

/**
 * The whole-app lock when Pictureshow opens on a viewer with a PIN, or lands on one by any route other than the
 * chooser. Nothing behind it is composed, so no row, deep link or playback entry runs until it opens.
 */
@Composable
internal fun ProfileLockScreen(
    store: ProfileLockStore,
    key: String,
    name: String,
    tv: Boolean,
    onUnlocked: () -> Unit,
    onSwitch: () -> Unit,
    onPassword: () -> Unit
) {
    val (check, submit) = rememberPinCheck(store, key, onUnlocked)
    BackHandler(onBack = onSwitch)
    PinSurface(tv, Modifier.testTag("pin:lock")) {
        ProfilePinPad(
            tr("Enter the PIN for {user}", "user" to name),
            tr("This viewer has a PIN on this device."),
            tv,
            check.busy,
            check.note,
            check.waitSeconds,
            submit,
            clearSignal = check.tries,
            lockedOut = check.lockedOut
        ) {
            PinTextAction(tr("Switch user"), tv, Modifier.testTag("pin:switch"), onSwitch)
            PinTextAction(tr("Forgot the PIN? Sign in with the password"), tv, Modifier.testTag("pin:password"), onPassword)
        }
    }
}

/** Set or change: type the new PIN twice. The caller has already unlocked this viewer. */
@Composable
internal fun ProfilePinSetup(tv: Boolean, name: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var firstPin by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf(PinPadNote.NONE) }
    var tries by remember { mutableStateOf(0) }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PinSurface(tv, Modifier.testTag("pin:setup")) {
            ProfilePinPad(
                if (firstPin == null) tr("Choose a PIN") else tr("Type the PIN again"),
                // Both steps keep a subtitle so the keys stay where they were.
                if (firstPin == null) {
                    tr(
                        "{least} to {most} digits. Pictureshow asks for it before anyone opens {user} on this device.",
                        "user" to name,
                        "least" to PROFILE_PIN_MIN,
                        "most" to PROFILE_PIN_MAX
                    )
                } else {
                    tr("Type the same PIN again to turn it on for {user}.", "user" to name)
                },
                tv,
                busy = false,
                note = note,
                waitSeconds = 0,
                clearSignal = tries,
                onSubmit = { pin ->
                    val chosen = firstPin
                    tries++
                    when {
                        chosen == null && !validProfilePin(pin) -> note = PinPadNote.TOO_SHORT
                        chosen == null -> {
                            firstPin = pin
                            note = PinPadNote.NONE
                        }
                        chosen != pin -> {
                            firstPin = null
                            note = PinPadNote.MISMATCH
                        }
                        else -> onDone(pin)
                    }
                }
            ) {
                PinTextAction(tr("Cancel"), tv, Modifier.testTag("pin:cancel"), onCancel)
            }
        }
    }
}

/** Reading the saved PINs takes a moment; past this the app draws its own mark instead of holding the system's. */
private const val LOCK_HOLD_MS = 2_500L

/**
 * Renders the app-wide lock when the current viewer needs its PIN and returns true; the caller then composes nothing
 * else. Also drops PINs of viewers no longer saved here. A signed-out or expired viewer needs its password anyway.
 */
@Composable
internal fun profileLockGate(
    snapshot: app.pictureshow.core.AccountSnapshot,
    accounts: app.pictureshow.core.AccountStore,
    tv: Boolean,
    // Whose PIN was just typed right at the lock.
    onTyped: (key: String) -> Unit = {},
    onPassword: (app.pictureshow.core.Account) -> Unit
): Boolean {
    // Absent only in test hosts that build their own Koin graph without it: then there is nothing to lock.
    val store = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ProfileLockStore>() } ?: return false
    val ready by androidx.compose.runtime.produceState(false, store) {
        store.load()
        value = true
    }
    val unlocked by store.unlocked.collectAsStateWithLifecycle()
    val locks by store.locks.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val saved = snapshot.accounts.map { it.key }.toSet()
    LaunchedEffect(ready, saved) { if (ready) store.retain(saved) }
    val holdUntil = remember { android.os.SystemClock.uptimeMillis() + LOCK_HOLD_MS }
    if (!ready) {
        // Every start passes here, PIN or not: the start's own page, so nothing flashes between the mark and Home. The
        // system's splash stays over it, or its mark would fade out just as this one arrives.
        if (!tv || splashFades) HoldSplash(holdUntil)
        StartupMark()
        return true
    }
    if (tv) StartupProbe.first("lock:ready")
    val account = snapshot.currentAccount?.takeUnless { it.expired || it.signedOut }
    val needed = remember(unlocked, locks, account?.key) { store.gateNeeded(account?.key) }
    // Past the gate the current viewer is the open one, so leaving it locks it again behind its PIN.
    LaunchedEffect(needed, account?.key) {
        if (!needed && account != null && store.unlocked.value != account.key) store.markUnlocked(account.key)
    }
    if (!needed || account == null) return false
    ProfileLockScreen(
        store,
        account.key,
        account.user.name,
        tv,
        onUnlocked = { onTyped(account.key) },
        onSwitch = { scope.launch { accounts.select(null) } },
        onPassword = {
            onPassword(account)
            scope.launch { accounts.select(null) }
        }
    )
    return true
}

/** The chooser asks before switching to a viewer with a PIN, unless that viewer is the open one already. */
internal fun profilePinOnSwitch(store: ProfileLockStore?, key: String, currentKey: String?): Boolean =
    store != null && store.lock(key) != null && !(key == currentKey && store.unlocked.value == key)

/** What the Settings PIN rows are doing: a pad for setting a new PIN, or nothing. */
/** What Settings is doing with the PIN; the CONFIRM_* steps first ask for the current PIN (AUTH-19). */
private enum class PinSettingsStep { NONE, CONFIRM_CHANGE, SETUP, CONFIRM_REMOVE, CONFIRM_ASK_ON, CONFIRM_ASK_OFF }

/**
 * AUTH-16 Settings rows for the current viewer: set, change, ask-when-opening and turn off. Every change but the first
 * PIN asks for the current PIN (AUTH-19), since the viewer may be open without anyone having typed it. [row] and [toggle] draw a row
 * in the host's style (TV settings rows or touch rows).
 */
@Composable
internal fun ProfilePinSettings(
    tv: Boolean,
    row: @Composable (title: String, supporting: String?, tag: String, onClick: () -> Unit) -> Unit,
    toggle: @Composable (title: String, supporting: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) -> Unit
) {
    val store = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ProfileLockStore>() } ?: return
    val accounts: app.pictureshow.core.AccountStore = org.koin.compose.koinInject()
    val snapshot by accounts.snapshots.collectAsStateWithLifecycle()
    val locks by store.locks.collectAsStateWithLifecycle()
    val unlocked by store.unlocked.collectAsStateWithLifecycle()
    val account = snapshot.currentAccount?.takeUnless { it.expired || it.signedOut } ?: return
    if (unlocked != account.key) return
    val scope = rememberCoroutineScope()
    var step by remember(account.key) { mutableStateOf(PinSettingsStep.NONE) }
    val lock = locks[account.key]
    val name = account.user.name
    row(
        if (lock == null) tr("Set a PIN") else tr("Change PIN"),
        if (lock == null) trIn("a PIN", "Off") else trIn("a PIN", "On"),
        "settings:pin"
    ) { step = if (store.changeNeedsPin(account.key)) PinSettingsStep.CONFIRM_CHANGE else PinSettingsStep.SETUP }
    fun remove() = scope.launch { runCatching { store.remove(account.key) } }
    fun askOnStart(value: Boolean) = scope.launch { runCatching { store.setAskOnStart(account.key, value) } }
    if (lock != null) {
        toggle(
            tr("Ask when Pictureshow opens"),
            if (tv) {
                ""
            } else if (lock.askOnStart) {
                tr("On: the PIN is asked every time Pictureshow starts on {user}.", "user" to name)
            } else {
                tr(
                    "Off: asked only when someone switches to {user}.",
                    "user" to name
                )
            },
            lock.askOnStart,
            "settings:pin-ask-on-open"
        ) { value ->
            when {
                !store.changeNeedsPin(account.key) -> askOnStart(value)
                value -> step = PinSettingsStep.CONFIRM_ASK_ON
                else -> step = PinSettingsStep.CONFIRM_ASK_OFF
            }
        }
        row(
            tr("Turn off PIN"),
            if (tv) {
                null
            } else {
                tr(
                    "The PIN stays on this device. Ratings, libraries and viewing hours are set for each user on your Jellyfin server."
                )
            },
            "settings:pin-remove"
        ) {
            if (store.changeNeedsPin(account.key)) step = PinSettingsStep.CONFIRM_REMOVE else remove()
        }
    }
    if (step in
        setOf(
            PinSettingsStep.CONFIRM_CHANGE,
            PinSettingsStep.CONFIRM_REMOVE,
            PinSettingsStep.CONFIRM_ASK_ON,
            PinSettingsStep.CONFIRM_ASK_OFF
        )
    ) {
        val confirming = step
        ProfilePinDialog(
            store,
            account.key,
            name,
            tv,
            onUnlocked = {
                step = PinSettingsStep.NONE
                when (confirming) {
                    PinSettingsStep.CONFIRM_CHANGE -> step = PinSettingsStep.SETUP
                    PinSettingsStep.CONFIRM_REMOVE -> remove()
                    PinSettingsStep.CONFIRM_ASK_ON -> askOnStart(true)
                    PinSettingsStep.CONFIRM_ASK_OFF -> askOnStart(false)
                    else -> Unit
                }
            },
            onPassword = null,
            onCancel = { step = PinSettingsStep.NONE },
            title = tr("Enter the current PIN for {user}", "user" to name),
            attempt = store::confirmForChange
        )
    }
    if (step == PinSettingsStep.SETUP) {
        ProfilePinSetup(
            tv,
            name,
            onDone = { pin ->
                step = PinSettingsStep.NONE
                scope.launch {
                    withContext(Dispatchers.Default) {
                        runCatching { store.set(account.key, pin, askOnStart = lock?.askOnStart ?: true) }
                    }
                }
            },
            onCancel = {
                step = PinSettingsStep.NONE
                store.dropChangeGrant()
            }
        )
    }
    // Leaving Settings, or the viewer changing, ends a permission the new-PIN screen never used (AUTH-19).
    androidx.compose.runtime.DisposableEffect(account.key) { onDispose { store.leftPinSettings() } }
}

/** The PIN screens draw on the host's theme: TV Material on a TV, Material 3 on touch (TV leaves M3 at its light default). */
private data class PinPalette(
    val surface: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
    val variant: androidx.compose.ui.graphics.Color,
    val error: androidx.compose.ui.graphics.Color
)

@Composable
private fun pinPalette(tv: Boolean): PinPalette = if (tv) {
    val c = androidx.tv.material3.MaterialTheme.colorScheme
    PinPalette(c.background, c.onSurface, c.onSurfaceVariant, c.error)
} else {
    val c = MaterialTheme.colorScheme
    PinPalette(c.background, c.onSurface, c.onSurfaceVariant, c.error)
}

/** A full-screen PIN surface with the right colors for [tv]. */
@Composable
private fun PinSurface(tv: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val palette = pinPalette(tv)
    Box(
        modifier.fillMaxSize().background(palette.surface).padding(if (tv) 16.dp else 24.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides palette.content,
            content = content
        )
    }
}

/**
 * AUTH-18 wiring: tells the store when Pictureshow leaves the screen and comes back, on the monotonic clock. Attach it
 * to the process lifecycle, which stops only when no Pictureshow activity is visible (a PiP window or the in-app
 * screensaver keeps it started).
 */
internal class ProfileRelockObserver(
    private val store: ProfileLockStore,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val onRelock: () -> Unit = {}
) : androidx.lifecycle.DefaultLifecycleObserver {
    override fun onStop(owner: androidx.lifecycle.LifecycleOwner) = away(sceneVisible = false, pictureInPicture = false, playing = false)

    override fun onStart(owner: androidx.lifecycle.LifecycleOwner) = away(sceneVisible = true, pictureInPicture = false, playing = false)

    /**
     * A picture-in-picture window keeps Pictureshow started, so it counts as in use only while it plays: paused or
     * ended, the away time runs as if it had left the screen; playing again, or back to full screen, ends it (and locks
     * if it ran five minutes). Closing the window ([started] false) leaves the time running for ON_STOP to keep.
     */
    fun pictureInPicture(active: Boolean, playing: Boolean, started: Boolean) {
        if (!active && !started) return
        // In the window no Pictureshow screen shows; back at full screen ([active] false) the player does.
        away(sceneVisible = !active, pictureInPicture = active, playing = playing)
    }

    /** AUTH-18's one rule, shared with every platform through the profile-pin-away vectors. */
    internal fun away(sceneVisible: Boolean, pictureInPicture: Boolean, playing: Boolean) {
        if (app.pictureshow.core.profilePinAwayRuns(sceneVisible, pictureInPicture, playing)) {
            store.backgrounded(clock())
        } else {
            inUse()
        }
    }

    private fun inUse() {
        // Locked again: whatever kept playing for the viewer while away stops, so the lock isn't only a screen.
        if (store.foregrounded(clock())) onRelock()
    }
}
