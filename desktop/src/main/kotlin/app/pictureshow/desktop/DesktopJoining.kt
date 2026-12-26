/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.join.*
import app.pictureshow.core.join.JoinSession.Outcome
import app.pictureshow.core.secureServerHeaderOrigin
import app.pictureshow.core.tr
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.SecureRandom
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val JOIN_SERVICE = "_pictureshow._tcp.local"

/** Tunnels, and the networks that virtual machines and containers have inside this computer. */
private val NOT_AT_HOME = Regex("^(utun|tun|tap|wg|docker|br-|veth|virbr|vmnet|vboxnet|bridge|awdl|llw|anpi|zt|tailscale|feth)|" +
    "virtual|hyper-v|vethernet|vmware|wireguard|wintun|openvpn|tailscale|zerotier|tap-windows", RegexOption.IGNORE_CASE)

/** The Wi-Fi and cable this computer is on, never a VPN. Asked again every other second: a laptop moves. */
internal class DesktopJoinHome : JoinHome {
    class Place(val network: NetworkInterface, val own: InterfaceAddress)

    private var known = emptyList<Place>()
    private var until = 0L

    @Synchronized fun places(): List<Place> {
        if (System.nanoTime() - until < 0) return known
        // The way out to everybody else goes first: that is the network people mean. Nothing is sent for it.
        val out = runCatching { DatagramSocket().use { it.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9)), 53)); it.localAddress } }.getOrNull()
        known = runCatching {
            NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.isVirtual && it.supportsMulticast() &&
                !NOT_AT_HOME.containsMatchIn(it.name) && !NOT_AT_HOME.containsMatchIn(it.displayName.orEmpty()) }
                .flatMap { net -> net.interfaceAddresses.filterNotNull().map { Place(net, it) } }
        }.getOrDefault(emptyList()).sortedWith(compareBy({ it.own.address != out }, { it.own.address !is Inet4Address }))
        until = System.nanoTime() + 2_000_000_000
        return known
    }

    override fun bind(socket: Socket, to: InetAddress) {
        val from = places().firstOrNull { it.leadsTo(to) } ?: places().firstOrNull { it.own.address.address.size == to.address.size && JoinConnection.atHome(it.own.address) }
        // Not shown: internal network error.
        socket.bind(InetSocketAddress((from ?: throw IOException("Not at home")).own.address, 0))
    }

    override fun holds(own: InetAddress) = places().any { it.own.address.address.contentEquals(own.address) }
    override fun isBeside(other: InetAddress) = !holds(other) && places().any { it.leadsTo(other) }

    private fun Place.leadsTo(to: InetAddress): Boolean {
        val scope = (to as? Inet6Address)?.scopedInterface
        if (scope != null) return scope == network
        val mine = own.address.address
        val theirs = to.address
        val bits = own.networkPrefixLength.toInt()
        return mine.size == theirs.size && bits in 1 until mine.size * 8 && (0 until bits).all { (mine[it / 8].toInt() xor theirs[it / 8].toInt()) shr (7 - it % 8) and 1 == 0 }
    }

    /** This computer's own private addresses, the ones people have at home first: what a QR says (JOIN-04). */
    fun addresses(): List<String> = places().map { it.own.address }.filter { JoinConnection.atHome(it) && !it.isLinkLocalAddress }.mapNotNull { it.hostAddress?.substringBefore('%') }

    fun first(): Place? = places().firstOrNull { it.own.address is Inet4Address && JoinConnection.atHome(it.own.address) && !it.own.address.isLinkLocalAddress }
}

/** Says at home that a new computer waits on [port], until it is cancelled (JOIN-02), and anew when it gets another address. */
private suspend fun announce(home: DesktopJoinHome, port: Int) = withContext(Dispatchers.IO) {
    while (isActive) {
        val at = home.first()
        val address = at?.own?.address as? Inet4Address
        if (at == null || address == null) { delay(2_000); continue }
        val name = JoinFound.name(JoinKind.COMPUTER, port, ByteArray(4).also(SecureRandom()::nextBytes), address)
        try {
            MdnsAnnouncement(MdnsOffer(JOIN_SERVICE, name, port, address, listOf("v=1", "k=${JoinKind.COMPUTER.wire}")), at.network).use {
                while (!it.refused && home.first()?.own?.address == address) delay(1_000)
                if (it.refused) delay(2_000)
            }
        } catch (_: IOException) {
            // The port is taken here. The QR works without it.
            delay(30_000)
        }
    }
}

/** The new devices announced at home right now, for as long as somebody collects. */
private fun newDevices(): Flow<Set<JoinFound>> = callbackFlow {
    val seen = mutableMapOf<JoinFound, Long>()
    fun tell(change: () -> Unit) = synchronized(seen) { change(); trySend(seen.keys.toSet()) }
    trySend(emptySet())
    val search = MdnsSearch(JOIN_SERVICE, 5_000, onAsked = { tell { seen.values.removeIf { System.nanoTime() - it > 16_000_000_000 } } }) { bytes, _ ->
        val found = dnsPacket(bytes).records.filter { it.owner == JOIN_SERVICE }.mapNotNull { r -> r.target?.let { JoinFound.parse(it.substringBefore('.')) to r.seconds } }
        if (found.isNotEmpty()) tell { found.forEach { (one, seconds) -> if (one != null) if (seconds == 0) seen -= one else if (one in seen || seen.size < MOST_FOUND) seen[one] = System.nanoTime() } }
    }
    awaitClose(search::close)
}.conflate().distinctUntilChanged()

/** Anybody can announce any number of names. */
private const val MOST_FOUND = 256

/** What others at home hear before a code is right: a name somebody gave this computer in the app, or what it is. */
private fun DesktopController.atHome() = JoinDevice(JoinKind.COMPUTER, state.value.settings.deviceName ?: System.getProperty("os.name").let {
    // Not shown: OS and product names.
    when { it.startsWith("Mac") -> "Mac"; it.startsWith("Windows") -> tr("Windows PC"); else -> tr("Linux PC") }
})
private val DesktopController.nameOnServer get() = state.value.settings.deviceName ?: computerName

private fun clock() = System.nanoTime() / 1_000_000

/**
 * Whether Windows' firewall keeps others from this app. It enters the block while its question is open and leaves it there after
 * "Cancel", and then never asks again.
 */
internal fun windowsKeepsOthersOut(): Boolean = runCatching {
    val app = ProcessHandle.current().info().command().orElse(null) ?: return false
    val rules = desktopSaid("reg", "query", "HKLM\\SYSTEM\\CurrentControlSet\\Services\\SharedAccess\\Parameters\\FirewallPolicy\\FirewallRules", "/f", app, "/d").orEmpty()
        .lines().filter { "|Active=TRUE|" in it && "|Dir=In|" in it && "|App=$app|".lowercase() in it.lowercase() }
    rules.any { "|Action=Block|" in it } && rules.none { "|Action=Allow|" in it }
}.getOrDefault(false)

/** This computer while nobody is signed in on it, for as long as its first page is open. */
internal class DesktopNewComputer(private val c: DesktopController) {
    private val home = DesktopJoinHome()
    val device = JoinNewDevice(c.atHome(), "pictureshow", home, ::clock, home::addresses, ::signIn)
    val typing: JoinNewPhone = checkNotNull(device.typing)
    val typed = Channel<JoinSecret>(1)

    /** Windows asks whether others may reach this app, so it waits until somebody wants that. */
    val asksFirst = System.getProperty("os.name").startsWith("Windows") // Not shown: OS name.

    suspend fun wait(): Nothing = withContext(Dispatchers.Default) {
        device.openedByPerson()
        device.run { port -> announce(home, port) }
    }

    private suspend fun signIn(session: JoinSession): JoinArrival {
        val arrival = session.signIn(c.nameOnServer) { headers, work ->
            c.serverHeaders.handedOver(headers.groupBy({ it.origin }, { CustomHeader(it.name, it.value) }))
            work(DesktopWhoAnswers.known(c.newSignInClient()))
        }
        if (arrival !is JoinArrival.SignedIn && arrival !is JoinArrival.Password) c.serverHeaders.handedOver(emptyMap())
        return arrival
    }

    fun declined() { c.serverHeaders.handedOver(emptyMap()); device.declined() }
    fun accept(arrival: JoinArrival.SignedIn) = c.letIn(arrival.account)
    fun accept(arrival: JoinArrival.Password) = c.askPasswordOn(arrival.server, arrival.user)
}

/** What became of a device after its page was closed. A warning stays until somebody has read it. */
internal class JoinNotice(val words: String, val warns: Boolean)

/**
 * This computer letting others in while "Add a device" is open (JOIN-08). [DesktopController] keeps it as long as the same person is
 * signed in: its limits outlive the page, and so does what somebody said yes to.
 */
internal class DesktopLettingIn(private val c: DesktopController, val account: Account) {
    private val home = DesktopJoinHome()

    /** New televisions and computers: they show a code, and it is typed here. */
    val typing: JoinPhoneHelper = JoinPhoneHelper(c.atHome(), "pictureshow", home) { session, agreed -> letIn(session, agreed, (typing().step.value as? JoinPhoneHelper.Step.LettingIn)?.name.orEmpty()) }

    /** New phones and tablets: they type the code that is shown here, and then the person here is asked. */
    val showing: JoinHelper = JoinHelper(c.atHome(), "pictureshow", home, ::clock,
        busy = { typing().step.value != JoinPhoneHelper.Step.Looking }, person = { account },
        letIn = { session, _, agreed -> letIn(session, agreed, (showing().step.value as? JoinHelper.Step.LettingIn)?.name.orEmpty()) }, asks = true)
    private fun typing() = typing
    private fun showing() = showing

    val typed = Channel<JoinSecret>(1)
    private val answers = Channel<Boolean>(1)
    private var access = emptyList<JoinServer.Header>()
    private val accessGoes = MutableStateFlow(false)

    /** The server is behind something that wants custom headers, and they go along. The question says so. */
    val withAccess: StateFlow<Boolean> = accessGoes.asStateFlow()

    /** Somebody sees the page. */
    @Volatile var seen = false
    private val once = Mutex()
    private var work: Job? = null

    /** [agreed]: somebody at this computer said yes to [name]. Only then does it need no password on top. */
    private suspend fun letIn(session: JoinSession, agreed: Boolean, name: String): Outcome {
        val end = try {
            session.handOver(account, c.client, headers = access)
        } catch (e: JoinSession.SessionException) {
            // The page has words for it only when the code was typed here.
            if (!seen || typing.step.value !is JoinPhoneHelper.Step.LettingIn) c.joinNotice.value = JoinNotice(tr("{device} isn't in. Try again.", "device" to joinedName(name)), warns = true)
            throw e
        }
        session.newcomer?.let { c.knownDevices.know(account, it) }
        if (!seen) c.joinNotice.value = JoinNotice(outcomeWords(name, account.user.name, end), warns = end != Outcome.SIGNED_IN && end != Outcome.ASKED_FOR_PASSWORD)
        return end
    }

    /** While the page is on screen. */
    suspend fun run() = once.withLock {
        showing.openedByPerson()
        try {
            access = withContext(Dispatchers.IO) {
                val origin = secureServerHeaderOrigin(account.server.url)
                // They can't be read right now; the new device then asks for them itself.
                if (origin == null) emptyList() else runCatching { c.serverHeaders.headersFor(account.server.url) }.getOrDefault(emptyList()).map { JoinServer.Header(origin, it.name, it.value) }
            }
            accessGoes.value = access.isNotEmpty()
            withContext(Dispatchers.Default) {
                coroutineScope {
                    val found = newDevices().stateIn(this, SharingStarted.Eagerly, emptySet())
                    launch { typing.run(found) }
                    showing.run(found)
                }
            }
        } finally {
            // A question nobody sees is over.
            work?.cancel()
            showing.closedByPerson()
        }
    }

    fun pick(one: JoinPhoneHelper.NewDevice) {
        if (work?.isActive == true || typing.step.value != JoinPhoneHelper.Step.Looking || showing.step.value != JoinHelper.Step.Quiet) return
        val before = work
        work = c.scope.launch {
            before?.cancelAndJoin()
            typing.letIn(one, typed, answers)
        }
    }

    fun answer(yes: Boolean) { if (showing.step.value is JoinHelper.Step.Question) showing.answer(yes) else answers.trySend(yes) }

    /** Back to looking, whatever was going on. Whoever waited for a code here doesn't come back by themselves. */
    fun back() {
        work?.cancel()
        typing.again()
        showing.sendAway()
    }
}

internal fun joinedName(name: String) = name.ifEmpty { tr("The new device") }

/** A device's own name, or what it is. */
internal fun nameOf(device: JoinDevice) = device.name.ifBlank {
    when (device.kind) {
        JoinKind.PHONE -> tr("A phone")
        JoinKind.TABLET -> tr("A tablet")
        JoinKind.TV -> tr("A TV")
        JoinKind.COMPUTER -> tr("A computer")
    }
}

internal fun outcomeWords(name: String, person: String, outcome: Outcome): String {
    val who = joinedName(name)
    return when (outcome) {
        Outcome.SIGNED_IN -> tr("{device} is in as {user}.", "device" to who, "user" to person)
        Outcome.ASKED_FOR_PASSWORD -> tr("{device} has the address. It asks for {user}'s password.", "device" to who, "user" to person)
        Outcome.NOT_REACHED -> tr("{device} couldn't reach your server. Connect it to the same Wi-Fi as your server, then try again.", "device" to who)
        Outcome.NO_ANSWER -> tr("{device} was approved but didn't answer. Check that it's in.", "device" to who)
        Outcome.SOMETHING_ELSE_MAY_BE_IN -> tr("{device} isn't in, but something was approved. Look at the devices on your server.", "device" to who)
    }
}

/** Returns when this computer slept: the clock on the wall went on without us. */
internal suspend fun untilItSlept() {
    var before = System.currentTimeMillis()
    while (true) {
        delay(5_000)
        val now = System.currentTimeMillis()
        if (abs(now - before) > 30_000) return
        before = now
    }
}
