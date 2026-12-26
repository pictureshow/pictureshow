/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cast.CastEnvironment
import app.pictureshow.core.cast.CastLink
import app.pictureshow.core.cast.CastLocalMoment
import app.pictureshow.core.cast.CastLocalOutput
import app.pictureshow.core.cast.CastLocalStart
import app.pictureshow.core.cast.CastPlayItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastUi
import app.pictureshow.core.cast.ClientCastGateway
import app.pictureshow.core.cast.castIsCasting
import app.pictureshow.core.cast.castNotAddedMessage
import app.pictureshow.core.cast.castPlayItem
import app.pictureshow.core.cast.castTitleRequest
import app.pictureshow.core.control.CastSenderVpn
import app.pictureshow.core.control.CastStoredSessions
import app.pictureshow.core.control.CastViewedItem
import app.pictureshow.core.control.CastViewingRecord
import app.pictureshow.core.counted
import app.pictureshow.core.playback.PlayChoices
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import io.ktor.client.HttpClient
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URI
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Google Cast from this computer: the sender all apps share (core/cast), with this computer's player, music and storage around it. */
internal class DesktopCasting(
    private val c: DesktopController,
    private val scope: CoroutineScope,
    environment: CastEnvironment,
    http: HttpClient,
    identity: ClientIdentity
) {
    val host = CastSenderHost(scope, environment, ClientCastGateway(http, { identity.deviceId }, identity.version) { identity.name }) { System.nanoTime() / 1_000_000 }
        .also { it.admitted = { account -> c.pins.admits(account.key) && !c.pins.gated() } }
    private val playback = c.togetherPlayback

    fun start(accounts: Flow<Account?>) {
        host.setForeground(true)
        c.music.elsewhere = ::takes
        scope.launch { accounts.distinctUntilChanged().collect(host::bind) }
        scope.launch { host.state.map { it.queueError }.distinctUntilChanged().filter { it }.collect { say(tr("Couldn’t change the device’s queue. Try again.")) } }
        scope.launch { host.state.map { it.localStart }.distinctUntilChanged().filterNotNull().collect(::comesBack) }
        scope.launch {
            host.state.map { it.droppedFrom }.distinctUntilChanged().filterNotNull().collect { device ->
                val words = tr("Didn't start on {device}, because this title finished first.", "device" to device)
                if (c.state.value.playback != null) c.note(words) else say(words)
                host.droppedHandled()
            }
        }
        scope.launch {
            // While the question about the ended playback is up, it says so itself.
            host.state.map { ui -> ui.notAddedOn?.takeUnless { castEnded(ui) } }.distinctUntilChanged().filterNotNull().collect { device ->
                say(castNotAddedMessage(device))
                host.notAddedHandled()
            }
        }
    }

    /** A word about the device in its bar, or in the bar's place when it's gone. Nothing to do about it, so it goes by itself. */
    val said = MutableStateFlow<String?>(null)
    private fun say(text: String) { said.value = text; scope.launch { delay(6_000); said.compareAndSet(text, null) } }

    /** Songs the viewer adds go where the music plays. */
    private fun takes(songs: List<DesktopMusicTrack>, next: Boolean): Boolean {
        val ui = host.state.value
        if (songs.isEmpty() || !castIsCasting(ui) || ui.queue.none { it.music }) return false
        val device = ui.deviceName ?: tr("the Cast device")
        val items = songs.map { CastPlayItem(it.id, it.title, it.artUrl?.takeUnless { url -> url.startsWith("file:") }, it.durationTicks?.div(10_000), music = true, artist = it.artist, album = it.album) }
        onHost {
            host.append(items, next) {
                say(if (songs.size == 1) tr("Added {title} to the queue on {device}.", "title" to songs[0].title, "device" to device) else trn(songs.size, "Added {n} song to the queue on {device}.", "Added {n} songs to the queue on {device}.", "n" to counted(songs.size), "device" to device))
            }
        }
        return true
    }

    /** "Play here", with no player left open: a new one at the device's place. */
    private fun comesBack(start: CastLocalStart) {
        host.localStartHandled(start.serial)
        if (!start.music) { c.openFor(start.itemId, start.positionMs) { it }; return }
        val account = c.state.value.account ?: return
        c.music.comesBack(DesktopMusicPlay(account.key, start.items.map(::track), start.items.indexOfFirst { it.entry == start.entry }.coerceAtLeast(0)), start.positionMs, start.repeat, start.paused)
        c.nowPlaying()
    }

    private fun track(item: CastViewedItem) = c.music.state.value.tracks[item.itemId]
        ?: DesktopMusicTrack(item.itemId, item.title.orEmpty(), item.artist, item.album, artUrl = item.imageUrl)

    /** The film last sent from here, for the page that shows it. */
    var sent: MediaItem? = null
        private set

    /** A title from its page. */
    fun title(item: MediaItem, fromStart: Boolean): CastPlayRequest? {
        val account = c.state.value.account ?: return null
        sent = item
        val place = item.userData.playbackPositionTicks.coerceAtLeast(0) / 10_000
        return castTitleRequest(castPlayItem(account.server, item), place.takeUnless { fromStart }, c.choices.of(account, item.id)) { c.play(item, fromStart) }
    }

    private var film: Film? = null

    /** The film on the screen, or null without one. The same answer for as long as it is the same viewing. */
    fun film(): CastLocalOutput? {
        val viewing = c.viewingToken() ?: return null
        return film?.takeIf { it.viewing === viewing } ?: Film(viewing).also { film = it }
    }

    fun filmRequest(): CastPlayRequest? {
        val account = c.state.value.account ?: return null
        val p = c.state.value.playback?.takeIf { it.end == null } ?: return null
        sent = p.item
        // What the viewer picked for this film goes along; what they left alone the device decides, so it can play the file as it is.
        val picked = c.choices.of(account, p.item.id)?.let(PlayChoices::picked)?.takeIf { it.sourceId == null || it.sourceId == p.decision.mediaSourceId }
        return CastPlayRequest(listOf(castPlayItem(account.server, p.item)), startMs = (p.positionSeconds * 1000).toLong(),
            mediaSourceId = p.decision.mediaSourceId, audioStreamIndex = picked?.audioIndex, subtitleStreamIndex = picked?.subtitleIndex, local = film() ?: return null)
    }

    /** [viewing] is one time of playing a film: what comes too late for it never touches the next. */
    private inner class Film(val viewing: Any) : CastLocalOutput {
        override suspend fun pauseAndRead(): CastLocalMoment = withContext(Dispatchers.IO) {
            val now = playback.video()?.takeIf { it.token === viewing } ?: return@withContext CastLocalMoment(0, true)
            playback.enginePlaying(false)
            CastLocalMoment(now.positionMs, now.paused)
        }
        override fun release() { if (c.viewingToken() === viewing) { c.stopPlayback(); c.castControls() } }
        override fun resume() { if (c.viewingToken() === viewing) playback.enginePlaying(true) }
    }

    fun songs(): CastPlayRequest? {
        val ui = c.music.state.value
        val queue = ui.queue ?: return null
        val items = queue.order.mapNotNull { entry ->
            ui.row(entry)?.track?.let { CastPlayItem(it.id, it.title, it.artUrl?.takeUnless { url -> url.startsWith("file:") }, it.durationTicks?.div(10_000), music = true, artist = it.artist, album = it.album, entry = entry) }
        }
        val at = items.indexOfFirst { it.entry == queue.current }.takeIf { it >= 0 } ?: return null
        return CastPlayRequest(items, at, ui.positionMs, paused = queue.paused, repeat = queue.repeat, shuffled = queue.shuffled, continueEpisodes = false, local = Songs())
    }

    private inner class Songs : CastLocalOutput {
        private var paused = true
        override suspend fun pauseAndRead(): CastLocalMoment {
            val now = c.music.state.value
            paused = !now.isPlaying
            c.music.pause()
            return CastLocalMoment(now.positionMs, paused)
        }
        override fun release() = c.music.stop()
        override fun resume() { if (!paused) c.music.play() }
    }

    /** What the player tells: it is leaving, or its title is over. A device still starting from it has nothing to take over then. */
    fun leaving(viewing: Any?) = onScreen(viewing) { onHost { host.localLeaving(it) } }
    fun over(viewing: Any?) = onScreen(viewing) { onHost { host.localAdvancing(it) } }
    fun closed(viewing: Any?) = onScreen(viewing) { onHost { host.localClosed(it) } }
    private inline fun onScreen(viewing: Any?, tell: (CastLocalOutput) -> Unit) { film?.takeIf { it.viewing === viewing }?.let(tell) }
    private fun onHost(tell: () -> Unit) { scope.launch { tell() } }

    /** The viewer is choosing where the film goes, or it is on its way there: the next episode waits. */
    fun holds(): Boolean = film?.let(host::holdsNextStep) == true

    /** The keyboard, for what the device plays. */
    fun plays(): Boolean = castIsCasting(host.state.value)
    private fun now() = host.state.value.takeIf { castIsCasting(it) && it.cast?.commands?.fresh == true }
    fun toggle() { now()?.takeIf { it.controls?.pause == true }?.let { if (it.cast?.observed?.playerState == "paused") host.play() else host.pause() } }
    fun seekBy(seconds: Int) { if (now()?.controls?.seek == true) host.seekBy(seconds * 10_000_000L) }
    fun mute() { now()?.takeIf { it.controls?.volume == true }?.let { host.setMuted(!it.muted) } }

    /** The system's media panel and the keyboard's media keys, while a device plays and nothing plays here. */
    fun panel(): Flow<PanelSource?> = host.state.map { ui -> c.state.value.account?.takeIf { castIsCasting(ui) }?.let { Panel(it, ui.cast?.observed?.entry, ui) } }
        .distinctUntilChanged { a, b -> a?.key == b?.key }

    private inner class Panel(override val account: Account, private val entry: String?, start: CastUi) : PanelSource {
        override val key = "cast:${account.key}:$entry"
        override val artUrl = start.queue.firstOrNull { it.entry == entry }?.imageUrl
        private val now get() = host.state.value.takeIf { castIsCasting(it) && it.cast?.observed?.entry == entry }
        override fun info(art: String): MusicPanelInfo? {
            val ui = now ?: return null
            val seen = ui.cast?.observed ?: return null
            val at = ui.queue.indexOfFirst { it.entry == entry }
            return MusicPanelInfo(ui.title.orEmpty(), ui.queue.getOrNull(at)?.artist ?: ui.deviceName.orEmpty(), "", art, (seen.durationTicks ?: 0) / 1e7, seen.ticks / 1e7,
                seen.playerState != "paused", true, at in 0 until ui.queue.lastIndex, key, ((ui.volume ?: 1.0) * 100).toInt())
        }
        override fun act(event: MusicPanelEvent) = onHost {
            val paused = now?.cast?.observed?.playerState == "paused"
            when (event.code) {
                1 -> if (paused) host.play()
                2 -> if (!paused) host.pause()
                3 -> if (paused) host.play() else host.pause()
                4 -> host.previous()
                5 -> host.next()
                6 -> if (event.seconds.isFinite()) host.seekTo((event.seconds.coerceAtLeast(0.0) * 1e7).toLong())
                7 -> host.stop()
                8 -> if (event.seconds.isFinite()) host.seekBy((event.seconds * 1e7).toLong())
                9 -> if (event.seconds.isFinite()) host.setVolume(event.seconds.coerceIn(0.0, 100.0) / 100)
            }
        }
    }
}

/** Casting's notes on this computer. The sign-ins made for the devices are encrypted like the viewer's own. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DesktopCastEnvironment(
    private val file: File,
    private val tokens: DesktopTokenCipher,
    private val server: () -> String?,
    private val connect: () -> CastLink
) : CastEnvironment {
    @Serializable private data class Kept(val enabled: Boolean = true, val mayBeLive: Boolean = false, val sessions: String? = null, val viewing: CastViewingRecord? = null)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val later = CoroutineScope(SupervisorJob() + disk)
    @Volatile private var kept = runCatching { json.decodeFromString<Kept>(file.readText()) }.getOrDefault(Kept())

    /** Shown at once. The disk follows one write at a time, each with what is true by then, so an older one can't win. */
    @Synchronized private fun keep(change: (Kept) -> Kept) { kept = change(kept) }
    private fun write() { atomicPrivateWrite(file, json.encodeToString(kept).toByteArray()) }
    private fun note(change: (Kept) -> Kept) { keep(change); later.launch { runCatching { write() } } }

    override val tvInterface = false
    override val osSupported = true
    override suspend fun services() = "ok"
    override fun localNetworkAllowed() = true

    override var enabled: Boolean
        get() = kept.enabled
        set(value) = note { it.copy(enabled = value) }
    override var mayBeLive: Boolean
        get() = kept.mayBeLive
        set(value) = note { it.copy(mayBeLive = value) }

    override val sessions: CastStoredSessions
        get() = kept.sessions?.let { tokens.open(OWNER, it) }?.let { runCatching { json.decodeFromString<CastStoredSessions>(it) }.getOrNull() }?.also(::known) ?: CastStoredSessions()

    /** A device's own sign-in goes only to its server, as a viewer's does. */
    private fun known(value: CastStoredSessions) = value.secrets.values.forEach { DesktopWhoAnswers.belongs(it.accessToken, it.server) }

    override suspend fun saveSessions(value: CastStoredSessions) = withContext(disk) {
        known(value)
        val sealed = tokens.seal(OWNER, json.encodeToString(value))
        keep { it.copy(sessions = sealed) }
        write()
    }

    override val viewing: CastViewingRecord? get() = kept.viewing
    override suspend fun saveViewing(record: CastViewingRecord) { keep { it.copy(viewing = record) }; withContext(disk) { write() } }
    override fun clearViewing() = note { it.copy(viewing = null) }

    override fun link(): CastLink = connect()

    /**
     * Whether the way to the server goes through this computer's VPN, where a device at home can't follow. Asking the system for a
     * way sends nothing. A server with a name isn't looked up for this: the check only knows addresses.
     */
    override fun senderVpn(): CastSenderVpn = runCatching {
        val name = server()?.let { URI(it).host }?.removeSurrounding("[", "]") ?: return CastSenderVpn()
        if (':' !in name && !name.all { it.isDigit() || it == '.' }) return CastSenderVpn()
        val address = InetAddress.getByName(name)
        val way = DatagramSocket().use { it.connect(InetSocketAddress(address, 9)); NetworkInterface.getByInetAddress(it.localAddress) }
        if (way == null || !isTunnel(way)) CastSenderVpn() else CastSenderVpn(true, listOf("${address.hostAddress}/${address.address.size * 8}"))
    }.getOrDefault(CastSenderVpn())

    private fun isTunnel(way: NetworkInterface) = way.isPointToPoint ||
        listOf("utun", "tun", "tap", "wg", "ppp", "tailscale").any { way.name.startsWith(it) } ||
        listOf("vpn", "wireguard", "tailscale", "zerotier", "tap-").any { it in way.displayName.orEmpty().lowercase() }

    private companion object { const val OWNER = "cast" }
}

internal fun desktopCastLink(main: Executor): CastLink = DesktopCastLink(DesktopCastFinder(), CastTrust(), main)
