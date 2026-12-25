/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.ProfileLockStore
import app.pictureshow.core.join.JoinDevice
import app.pictureshow.core.join.JoinHelper
import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinSession
import app.pictureshow.core.join.handOver
import app.pictureshow.ui.TvLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A signed-in TV that lets new devices in (JOIN-02). One for the whole process: its limits count for everybody who uses this TV,
 * whatever page they are on.
 */
internal class TvJoining(
    private val context: Context,
    private val accounts: AccountStore,
    private val locks: ProfileLockStore,
    private val service: JellyfinService,
    private val headers: ServerHeadersLookup
) {
    /** "Add a device" is open for [account]. [proven]: its PIN was typed for it. [access]: the server's custom headers may go along. */
    data class Asked(val account: String, val proven: Boolean, val access: Boolean = false)

    private val home = AndroidJoinHome(context)
    private val open = MutableStateFlow<Asked?>(null)
    val asked: StateFlow<Asked?> = open.asStateFlow()

    /** A film, a trailer, music or a dialog: no card comes up by itself. */
    @Volatile
    var busy = true

    /** The open person's pages are on the screen: not the PIN, not "Who's watching?", not signing in. */
    @Volatile
    var inView = false

    /** Who is signed in and in front of this TV right now. Asked under the helper's lock, so it answers from memory. */
    private fun whoIsHere(): Account? {
        val account = accounts.snapshots.value.currentAccount?.takeIf { inView && it.signedIn } ?: return null
        // Open only once its PIN was typed, or found not to exist; and gone from the moment "Sign out" is pressed.
        return account.takeIf { locks.unlocked.value == it.key && SignOutFocus.key != it.key }
    }

    /**
     * Somebody with a PIN types it again, on "Add a device", before any digits: a TV stands open in the living room, and nobody
     * becomes that person by reading six digits off it.
     */
    private fun asksFirst(account: Account): Boolean =
        locks.lock(account.key) != null && open.value?.let { it.account == account.key && it.proven } != true

    private val helper = JoinHelper(
        // A name given in the app or the model, never the system's own name for the device: that often holds a person's.
        JoinDevice(JoinKind.TV, DeviceChoices(context).name ?: Build.MODEL),
        "pictureshow",
        home,
        SystemClock::elapsedRealtime,
        { busy },
        ::whoIsHere,
        // The digits were on this television: whoever read them is in the room, and the PIN or the password says the rest.
        { session, account, _ -> letIn(session, account) },
        ::asksFirst
    )
    val step: StateFlow<JoinHelper.Step> = helper.step

    /** Somebody pressed Back on the card: that device doesn't bring it up again by itself. On a result it means "read". */
    fun sendAway() = helper.sendAway()

    /** A film or a dialog begins. A result is shown afterwards. */
    fun hide() = helper.hide()

    fun opened(account: Account, proven: Boolean) {
        open.value = Asked(account.key, proven)
        helper.openedByPerson()
    }

    fun closed() {
        open.value = null
        helper.closedByPerson()
    }

    private val findableNow = MutableStateFlow(DeviceChoices(context).findable)

    /** Off: only while "Add a device" is open. */
    val findable: StateFlow<Boolean> = findableNow.asStateFlow()

    fun letFind(value: Boolean) {
        DeviceChoices(context).findable = value
        findableNow.value = value
    }

    fun handAccess(value: Boolean) = open.update { it?.copy(access = value) }

    /** Whether this server is behind something that wants custom headers. */
    suspend fun wantsAccess(account: Account): Boolean = headers.toHandOver(account).isNotEmpty()

    /** Meets new devices for [account] until it is cancelled. */
    suspend fun run(account: Account) {
        home.start()
        try {
            withContext(Dispatchers.Default) { helper.run(newDevices(context)) }
        } finally {
            home.stop()
        }
    }

    /** [account] is the one the card came up for, whoever has sat down since. */
    private suspend fun letIn(session: JoinSession, account: Account): JoinSession.Outcome {
        // A PIN counts for the person who typed it, not for whoever came before or after.
        val asked = open.value?.takeIf { it.account == account.key }
        return session.handOver(
            account,
            service,
            // A secret of its own: it only goes along when somebody at this TV said so.
            headers = if (asked?.access == true) headers.toHandOver(account) else emptyList()
        )
    }
}

/** Where a card may come up by itself: Home, the pages somebody browses and Settings, never over a picture that is the point. */
internal fun tvMeetsNewDevices(route: String?): Boolean =
    route in setOf("home", "libraries", "favorites", SEERR_ROUTE, "settings", DEVICES_ROUTE) ||
        listOf("item?", "search?", "music?").any { route?.startsWith(it) == true }

/** Keeps [joining] going while its pages are up, and draws its card over them. */
@Composable
internal fun TvJoiningHost(joining: TvJoining, account: Account?, route: String?, music: Boolean) {
    val step by joining.step.collectAsStateWithLifecycle()
    val asked by joining.asked.collectAsStateWithLifecycle()
    val findable by joining.findable.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    // A dialog is a window of its own.
    val inFront = LocalWindowInfo.current.isWindowFocused
    val sounding = isPlayerRoute(route) || music
    val browsing = tvMeetsNewDevices(route)
    val started = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    SideEffect {
        joining.busy = sounding || !inFront
        joining.inView = started && account != null && route != null && route != "accounts" && !isSignInRoute(route)
    }
    DisposableEffect(joining) { onDispose { joining.inView = false } }
    val wanted by rememberUpdatedState(
        Meeting(
            account?.takeIf { joinWorks && started && (asked != null || browsing && findable) },
            sounding || !inFront
        )
    )
    LaunchedEffect(joining) {
        var job: Job? = null
        var running: Account? = null
        snapshotFlow { wanted }.collect { now ->
            // Before the meeting ends, so that a result isn't lost with it.
            if (now.covered) joining.hide()
            if (now.account != running) {
                job?.cancelAndJoin()
                running = now.account
                job = now.account?.let { launch { joining.run(it) } }
            }
        }
    }
    if (step == JoinHelper.Step.Quiet) return
    // New for each page, so that Back finds the card before the page under it. On "Add a device" Back leaves the page, except from a
    // warning, which somebody has to have seen.
    key(route) { BackHandler(enabled = asked == null || (step as? JoinHelper.Step.Ended)?.warns == true, onBack = joining::sendAway) }
    // "Add a device" has it on the page.
    if (asked != null) return
    Box(Modifier.fillMaxSize().padding(top = 66.dp, end = TvLook.margin), contentAlignment = Alignment.TopEnd) {
        JoinCard(step)
    }
}

private data class Meeting(val account: Account?, val covered: Boolean)
