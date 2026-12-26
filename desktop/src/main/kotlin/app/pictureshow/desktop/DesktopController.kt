/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.core.livetv.*
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.StopKeeper
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.Window
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock


/** Desktop owns lifecycle and I/O; server policy, catalog rules and playback decisions come directly from core. */
class DesktopController(
    private val directory: File = desktopDataDirectory(),
    private val http: HttpClient = HttpClient(OkHttp) { expectSuccess = false; followRedirects = false; jellyfinApiTransport(); engine { addInterceptor(DesktopWhoAnswers.interceptor); addNetworkInterceptor(DesktopWhoAnswers.interceptor); addNetworkInterceptor(ServerHeaders.interceptor) } },
    internal val store: AccountStore = AccountStore(DesktopAccountPersistence(File(directory, "accounts.json"), DesktopTokenCipher(directory))),
    private val discovery: ServerDiscovery = JvmServerDiscovery(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val playbackFactory: (File) -> DesktopPlaybackEngine = { NativeDesktopPlayback(it) },
    /** PLAY-17's countdown after a genuine end before the next episode opens. */
    /** Tests pin the end countdown; null follows Settings (PLAY-30). */
    private val endCountdownSeconds: Int? = null,
    /** PLAY-66's waits; tests don't sit through the five minutes. */
    private val reconnectWaitMs: (Int, Boolean, Boolean) -> Long? = PlaybackReconnect::waitMs,
    private val look: suspend (Server) -> ServerReach = DesktopServerLook::look
) : AutoCloseable {
    internal val scope = CoroutineScope(SupervisorJob() + dispatcher)
    internal val mutable = MutableStateFlow(DesktopState())
    val state: StateFlow<DesktopState> = mutable.asStateFlow()
    private val settingsStore = DesktopSettingsStore(File(directory, "settings.properties"))
    /** PLAY-65: what the viewer picked on a title's page, read again at every Play. */
    internal val choices = DesktopPlayChoices(File(directory, "play-choices.json"))
    internal val libraryTabs = DesktopLibraryTabs(File(directory, "library-tabs.properties"))
    /** AUTH-21 */
    internal val serverHeaders = DesktopServerHeaders(directory).also { ServerHeaders.lookup = it::headersFor; DesktopWhoAnswers.saved = { store.snapshots.value } }
    // Not shown: default client device name sent to the server.
    internal val computerName: String = desktopComputerName() ?: "Pictureshow Desktop"
    private val identity = ClientIdentity(computerName, installationId(), rename = { mutable.value.settings.deviceName }).let {
        System.getProperty("jpackage.app-version")?.let { version -> it.copy(version = version) } ?: it
    }
    /** What a title's More menu asks: playlists, collections and ratings. */
    internal val titles by lazy { app.pictureshow.core.TitleClient(http, identity) }
    /** AUTH-24 (DesktopDevices.kt). */
    internal val devices by lazy { DevicesClient(http, identity) }
    /** JOIN-10 (DesktopNewDevice.kt). */
    internal val knownDevices by lazy { DesktopKnownDevices(File(directory, "known-devices.json")) }
    internal val installationDevice: String get() = identity.deviceId
    internal val client = JellyfinClient(http, identity) { url, failure -> if (serverHeaders.lost(url)) tr("The custom headers saved for this server can't be read on this computer. Enter them again in Manage profiles.") else macLocalNetworkHint(url, failure) }
    /** Stream C1 (catalog): Home preferences, queues, filters and the landing view (DesktopCatalogStream.kt). */
    internal val catalogSession by lazy { DesktopCatalogSession(HomePreferencesStore(client, store)) }
    /** HOME-31 (DesktopKeptHome.kt). */
    internal val kept by lazy { DesktopKeptHome(File(directory, "home"), store) }
    internal val watching by lazy { DesktopWatching(client, catalogSession.preferences) }
    private val playbackClient = PlaybackClient(http, identity)
    private val previewMemory by lazy { SeekPreviewMemory(File(directory, "seek-previews.properties")) }
    internal fun seekPreviews(account: Account) = SeekPreviewModel(app.pictureshow.core.previews.SeekPreviewClient(http, identity), account, previewMemory, scope)
    val liveTv = DesktopLiveTv(LiveTvClient(http, identity, DesktopLivePendingWrites(File(directory, "live-pending"))), scope, { mutable.value.account })
    private val extras = PlaybackExtrasClient(http, identity)
    /** AUTH-16/18/19 (DesktopProfileLock.kt): PINs, the lock and the time away. */
    val pins = DesktopProfileLock(directory, scope, log = { events.log(it) })
    /** AUTH-15 (DesktopQuickConnectApproval.kt). */
    val approval = DesktopQuickConnectApproval(QuickConnectApprovalClient(http, identity), scope, { mutable.value.account }, log = { events.log(it) })
    /** SEERR-01..07 (DesktopSeerr.kt). Its own HTTP client: the Jellyfin token never goes to Seerr. */
    val seerr = DesktopSeerr(DesktopSeerrStore(directory), scope, { mutable.value.account }, log = { events.log(it) })
    /** INFO-01..08 (DesktopInformation.kt). */
    val information = DesktopInformation(scope, { mutable.value.settings }, nativeMpvProbe(File(directory, "probe")))
    internal val appVersion: String get() = identity.version
    /** Stream E (DesktopTogether.kt): remote control both ways and Watch together. The app starts it; tests don't. */
    @Volatile internal var together: DesktopTogether? = null
    /** Google Cast (DesktopCasting.kt), started with [together]. */
    private val castings = MutableStateFlow<DesktopCasting?>(null)
    internal val casting: DesktopCasting? get() = castings.value
    internal val generation = AtomicLong()
    internal fun homeFrames(account: Account) = DesktopHomeFrames(account, http, identity)
    private val extrasLoader = DesktopPlayerExtrasLoader(http, identity)
    internal val viewerInput = DesktopViewerInput()
    internal val serverPreferences by lazy { DesktopServerPreferences(UserConfigurationClient(http, identity), scope) { mutable.value.account } }
    private val subtitleClient = app.pictureshow.core.subtitles.RemoteSubtitleClient(http, identity)
    private val offlineApi = DesktopOfflineApi(identity)
    /** OFF-01..12: downloads and offline viewing, under this computer's own data directory (OFF-10). */
    internal val offline = DesktopOffline(DesktopOfflineEngine(directory, store, identity, { line -> events.log(line) }, api = offlineApi,
        scope = scope, storageBase = MacStoreStorage.packaged?.downloadFolder ?: directory),
        offlineApi, scope, state.map { it.account }, { mutable.value.account })
    private var pageJob: Job? = null
    private val searchTitles = ConcurrentHashMap<Account, Deferred<List<String>?>>()
    private var submittedSearch: Long? = null
    private var discoveryJob: Job? = null
    internal val history = mutableListOf<DesktopState>()
    private var pendingQuick: PendingQuickConnect? = null
    private var quickOwner: Server? = null
    @Volatile private var window: Window? = null
    @Volatile private var engine: DesktopPlaybackEngine? = null
    private var reportJob: Job? = null
    @Volatile private var viewing: Viewing? = null
    @Volatile private var closing = false
    @Volatile private var nextPageIndex = 0
    internal fun setNextPage(index: Int) { nextPageIndex = index }
    private val viewingMutex = kotlinx.coroutines.sync.Mutex()
    internal val events = DesktopEventLog(File(directory, "app.log"))
    /** AUTH-31: the faces are up and nobody has been chosen since the start. */
    private val nobodyYet = MutableStateFlow(false)
    /** Music (leg 172 stream B): its own audio-only engine and queue, apart from the video player. */
    val music = DesktopMusic(scope, store, DesktopMusicStore(File(directory, "music")), ClientDesktopMusicGateway(playbackClient, client),
        { volume -> MpvMusicOutput(File(directory, "music-output"), volume) { mutable.value.settings.soundOutput } }, { mutable.value.settings.musicQuality }, events::log, nobodyYet = nobodyYet)
    internal val musicPanel = DesktopMusicPanel(music, File(directory, "music")) {
        combine(DesktopFilmPanel.of(this), castings.flatMapLatest { it?.panel() ?: flowOf(null) }) { film, cast -> film ?: cast }
    }
    private val awake = DesktopAwake()
    val musicBrowse = DesktopMusicBrowse(client, store, scope)
    init {
        DesktopWhoAnswers.signingInOn = { mutable.value.let { s -> s.server.takeIf { s.route == DesktopRoute.SignIn } } }
        // MUS-10: downloaded tracks play from their files and their listening goes to the offline outbox; Downloads' Play on music opens the queue.
        music.local = DesktopEngineMusicLocal(offline.engine)
        music.admitted = { pins.admits(it.key) && !pins.gated() }
        offline.musicPlayer = music::request
    }
    private val inputDiagnostics = DesktopInputDiagnostics(events::log)
    private val inputListener = java.awt.event.AWTEventListener { event ->
        val source = event.source as? java.awt.Component
        val eventWindow = source?.let { if (it is Window) it else javax.swing.SwingUtilities.getWindowAncestor(it) }
        val ourWindow = window
        if (ourWindow != null && generateSequence(eventWindow) { it.owner }.any { it === ourWindow }) {
            when (event) {
                is java.awt.event.KeyEvent -> { inputDiagnostics.key(); if (event.id == java.awt.event.KeyEvent.KEY_PRESSED) viewerInput.input() }
                is java.awt.event.MouseEvent -> { inputDiagnostics.pointer(); if (event.id == java.awt.event.MouseEvent.MOUSE_PRESSED) viewerInput.input() }
            }
        }
    }
    private var inputAttached = false
    init {
        // AUTH-18: a relock closes the open player; the lock screen then asks like a fresh start.
        scope.launch { watchFailure() }
        pins.onRelock = { if (mutable.value.route == DesktopRoute.Player) stopPlayback(); music.lockOut() }
        // AUTH-18: music playing in an unfocused window is not time away, as video isn't.
        scope.launch { music.state.map { it.isPlaying }.distinctUntilChanged().collect { pins.playing(desktopVideoPlaying(mutable.value) || it) } }
        inputDiagnostics.route(mutable.value.route)
        scope.launch { while (isActive) { delay(10_000); inputDiagnostics.heartbeat() } }
    }
    /** A report error from a viewing that has closed; shown by whatever opens next instead of being wiped (D-4). */
    @Volatile private var carriedReportError: String? = null
    private var endJob: Job? = null
    @Volatile private var informationOpen = false
    fun playbackInformationOpen(open: Boolean) { informationOpen = open }
    /** The title page's line about a stop the server hasn't taken: it is kept here and sent later. */
    @Volatile private var keptLine: DesktopFinished? = null
    /** The last streamed viewing and what the server knew at its end: the same title opening again (another quality or track) goes on from that. */
    @Volatile private var told: Triple<String, ItemUserData, OfflineUserData>? = null
    /** The viewer said something newer about the title: watched, not watched, or out of Continue watching. */
    internal fun forgetPlace(a: Account, itemId: String) { offline.engine.placeReplaced(a, itemId) }
    /** Where a title starts whose last stop the server hasn't taken, also after the app was closed. */
    private suspend fun keptPlace(a: Account, itemId: String): Long? = offline.engine.keptStart(a, itemId, 2500)
    private fun stopKeeper(a: Account, item: MediaItem, lengthTicks: Long?): StopKeeper {
        val engine = offline.engine; val store = engine.progressStore(a); val number = engine.nextViewing()
        // A download's own unsent place goes only once this viewing's last word is known.
        var ours = false
        val before = told?.takeIf { it.first == "${a.key}/${item.id}" && it.second == item.userData }?.third
            ?: OfflineUserData(item.userData.playbackPositionTicks, item.userData.played, item.userData.playCount, item.userData.lastPlayedDate)
        return StopKeeper(
            before = { before },
            recorded = { ticks, ended -> reportedStop(ticks, lengthTicks, ended) },
            keep = { held, was, place, sent ->
                if (ours || store.unsentTicks(item.id) == null || !engine.downloaded(a, item.id)) { store.keepPlace(item.id, held, was, place, sent, number); ours = true }
            },
            send = { held, was, place, sent ->
                if (store.keepPlace(item.id, held, was, place, sent, number)) {
                    ours = true
                    // Not shown: event log.
                    engine.sendStop(a, item.id) { events.log("playback stop item=${item.id} report=ok later") }
                }
            },
            landed = { if (ours || !engine.downloaded(a, item.id)) engine.stopLanded(a, item.id, number); ours = false },
            began = { adopt -> engine.ownStart(a, item.id, adopt) })
    }
    /** The same title closing and opening again (another quality, sound or subtitles). A jump or a pause asked for meanwhile waits here. */
    private class Change(val item: String, val wasPaused: Boolean, val duration: Double?, from: Double) {
        @Volatile var place = from
        @Volatile var jumped = false
        @Volatile var paused: Boolean? = null
    }
    @Volatile private var change: Change? = null
    /** Jumps made before it is known where the title begins. */
    @Volatile private var earlyJump = 0.0
    @Volatile private var seekTarget: Double? = null
    @Volatile private var seekTargetAt = 0L
    /** Tracks the viewer picked that haven't proved to play yet: where, whether the sound too, and the subtitles from before. */
    private data class TrackPick(val at: Double, val audio: Boolean = false, val subtitleBefore: Pair<Int, Boolean>? = null)
    private data class Viewing(
        val account: Account, val item: MediaItem, @Volatile var decision: PlayDecision, val engine: DesktopPlaybackEngine,
        var startReported: Boolean = false, var startAttempted: Boolean = false, var audioChosen: Boolean = false, var subtitleChosen: Boolean = false,
        @Volatile var stopped: Boolean = false, @Volatile var closing: Boolean = false,
        val reports: Mutex = Mutex(),
        /** The engine reached the physical end of the media (PLAY-18): watched state completes on close. */
        @Volatile var ended: Boolean = false, @Volatile var endPosition: Double = 0.0,
        /** The media itself failed (decoder/stream error). Only this is reported to the server as Failed. */
        @Volatile var playbackFailed: Boolean = false,
        @Volatile var muted: Boolean = false,
        /** PLAY-20: ready isn't played. A film opened paused, or sent away while it loaded, is ready too. */
        @Volatile var clock: PlayedClock = PlayedClock(),
        /** PLAY-65: the title's saved choice, which follows what the viewer changes here. */
        val saved: PlayChoice? = null,
        @Volatile var pick: TrackPick? = null,
        /** A downloaded copy playing from this computer: progress goes to its outbox, never to a play session (OFF-05/07). */
        val local: DesktopLocalPlay? = null,
        /** PLAY-62: what the server hasn't been told, for everything it keeps a place of. */
        val keeper: StopKeeper? = null,
        /** Stream E: where this viewing started, for a title picked while in a Watch-together group. */
        val startMs: Long = 0,
        /** PLAY-63's band watch; an internal reopen of the same picture carries it over. */
        val pictureWatch: DesktopPictureWatch = DesktopPictureWatch(),
        /** The one sampling job of this viewing; closing the viewing stops it and waits for a copy in flight. */
        @Volatile var pictureJob: Job? = null,
        /** The report loop has ended (an error, a timeout, the end): the picture watch ends with it. */
        @Volatile var reportEnded: Boolean = false,
        /** What this viewing asks the server for, so that asking again asks for the same (PLAY-66). */
        val asked: Asked? = null,
        /** PLAY-66: set from the moment the stream broke off until the picture is back. */
        @Volatile var lost: Lost? = null,
        @Volatile var reconnecting: Job? = null, @Volatile var progressing: Job? = null,
        /** Why nothing comes, while the player waits for the server. */
        @Volatile var reach: ServerReach? = null, @Volatile var looking: Job? = null,
        /** Both start over as soon as it has played again. */
        @Volatile var tries: Int = 0, @Volatile var breaks: Int = 0,
        @Volatile var again: PlayedClock = PlayedClock(),
        /** PLAY-02: what has been tried by itself since the viewer asked for this title, and whether this try has the server convert. */
        val starting: StartTries = StartTries(), val converted: Boolean = false
    )
    private class Asked(val profile: DeviceProfile, val maxBitrate: Int, val asOriginal: Boolean, val asStream: Boolean)
    /** [place] and [paused] are the viewer's, who may still move and pause while the server is away. */
    private class Lost(@Volatile var place: Double, @Volatile var paused: Boolean) {
        /** The server has answered and the player has the title again. */
        @Volatile var opened = false
        /** Why it is over. */
        @Volatile var refusal: String? = null
    }
    private fun takeCarriedReportError(): String? = carriedReportError.also { carriedReportError = null }

    private fun installationId(): String {
        val file = File(directory, "device-id")
        if (file.exists()) return file.readText().trim().also { require(it.isNotEmpty()) }
        return UUID.randomUUID().toString().also { atomicPrivateWrite(file, it.toByteArray()) }
    }
    private fun identityClient() = JellyfinClient(http, identity.copy(deviceId = UUID.randomUUID().toString()))
    internal fun newSignInClient(): JellyfinService = identityClient()
    /** Record every committed transition, including quick intermediate routes that StateFlow can conflate. */
    @Synchronized internal fun updateState(change: (DesktopState) -> DesktopState) {
        val previous = mutable.value
        val next = change(previous)
        mutable.value = if (previous.route == DesktopRoute.Player && next.route != DesktopRoute.Player) next.copy(sleep = SleepTimer()) else next
        inputDiagnostics.route(next.route)
        desktopAccountsObserve(previous, next, pins, seerr, music.state.value.isPlaying)
    }
    private fun snapshotAccounts() {
        val s = store.snapshots.value; updateState { it.copy(accounts = s.accounts, rememberedServers = s.rememberedServers) }
        scope.launch { kept.retain(s.privateStateOwners.map(Account::key).toSet()) }
        scope.launch(Dispatchers.IO) { runCatching { serverHeaders.retain(s.rememberedServers + s.retiredDeviceAccounts.map { it.server }) } }
        searchTitles.keys.retainAll(s.accounts.filter { it.signedIn }.toSet())
        watching.retain(s.accounts.filter { it.signedIn }.map { it.key }.toSet())
        pins.retain(s.accounts.map { it.key }.toSet()); seerr.retain(s.accounts.filter { !it.signedOut }.map { it.key }.toSet())
    }
    /** The player's last opening, for "Try again" when it never got as far as a viewing. */
    private var opened: (suspend (Long) -> Unit)? = null
    @Synchronized internal fun page(route: DesktopRoute, remember: Boolean = false, block: suspend (Long) -> Unit) {
        val before = mutable.value
        if (remember && before.route !in setOf(DesktopRoute.Loading, DesktopRoute.Player)) synchronized(history) { history.add(before) }
        val g = generation.incrementAndGet()
        pageJob?.cancel()
        if (route == DesktopRoute.Player) opened = block
        if (route != DesktopRoute.SignIn) { pendingQuick = null; quickOwner = null }
        updateState { it.copy(route = route, busy = true, error = null, errorKind = null, unencrypted = null, root = desktopRootFor(route, it.root), finished = null, opening = it.opening.takeIf { before.route == DesktopRoute.Player && route == DesktopRoute.Player },
            openingItem = it.openingItem.takeIf { route == DesktopRoute.Player }) }
        pageJob = scope.launch {
            try {
                if (before.route == DesktopRoute.Player && route != DesktopRoute.Player) {
                    finishViewing()
                    publish(g) { it.copy(playback = null) }
                }
                block(g)
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { publish(g) { it.copy(error = tr("Could not complete this action. Check the connection or local storage and try again."), errorKind = null) } }
            finally { publish(g) { it.copy(busy = false) } }
        }
    }
    /** The page read under way, for a press that has to wait for it. */
    internal fun pageJobNow(): Job? = pageJob
    @Synchronized internal fun publish(g: Long, change: (DesktopState) -> DesktopState) { if (generation.get() == g && !closing) updateState(change) }
    private suspend fun <T> result(account: Account? = null, call: suspend () -> ClientResult<T>): T {
        val response = call()
        currentCoroutineContext().ensureActive()
        return when (response) {
            is ClientResult.Success -> response.value
            is ClientResult.Failure -> {
                if (account != null && response.error.kind in setOf(ErrorKind.INVALID_CREDENTIALS, ErrorKind.EXPIRED)) {
                    store.expire(account.key, account.accessToken)
                    if (mutable.value.account?.accessToken == account.accessToken) {
                        synchronized(history) { history.clear() }
                        updateState { it.copy(account = null, server = account.server, route = DesktopRoute.SignIn,
                            homeRows = emptyList(), items = emptyList(), library = null, detail = null,
                            seasons = emptyList(), episodes = emptyList(), selectedSeason = null, playback = null) }
                    }
                    snapshotAccounts()
                    throw DesktopFailure(tr("Your session ended. Sign in again."), ErrorKind.EXPIRED)
                }
                throw DesktopFailure(account?.let { DesktopWhoAnswers.words(it.server, response.error) } ?: response.error.message, response.error.kind)
            }
        }
    }
    private class DesktopFailure(override val message: String, val kind: ErrorKind) : Exception(message)
    internal suspend fun <T> attempt(g: Long, account: Account? = null, call: suspend () -> ClientResult<T>): T? = try { result(account, call) }
    catch (e: DesktopFailure) { publish(g) { it.copy(error = e.message, errorKind = e.kind, strangerAt = account?.server?.takeIf { e.message == anotherServerText }) }; null }

    fun clearError() { updateState { it.copy(error = null, errorKind = null) } }
    /** The page that honoured [DesktopState.returnFocus] clears it, so it applies once. */
    fun returnFocusDone() { updateState { it.copy(returnFocus = null) } }

    fun start() = page(DesktopRoute.Loading) { g ->
        // Before the accounts are read: whatever follows them would take up the last viewer's things at once.
        val settings = settingsStore.read(); nobodyYet.value = settings.askWho
        val s = store.load()
        nobodyYet.value = settings.askWho && s.accounts.size > 1
        if (nobodyYet.value) scope.launch { state.first { it.account != null }; nobodyYet.value = false }
        // AUTH-10: a sign-out the server didn't hear about, now and for as long as the app runs.
        scope.launch { retireDeviceCredentials(store, client, withinMs = 30_000); watchOwedCancellations(store) { client } }
        pins.load(); DesktopProfilePictures.load(directory)
        snapshotAccounts()
        publish(g) { it.copy(settings = settings, server = s.lastServer) }
        offline.start()
        // AUTH-31: until somebody is chosen nothing of the last viewer is opened or asked for.
        val account = s.currentAccount.takeUnless { nobodyYet.value }
        if (account != null && !account.expired && account.accessToken.isNotBlank()) {
            val last = kept.read(account)
            val shown = openKeptHome(g, account, last)
            when (val checked = client.me(account)) {
                is ClientResult.Success -> { offline.serverReach(false); updateState { it.copy(account = account) }; if (!openLanding(account, last)) loadHome(g) }
                is ClientResult.Failure -> if (checked.error.kind == ErrorKind.INVALID_CREDENTIALS) {
                    store.expire(account.key, account.accessToken); snapshotAccounts()
                    publish(g) { it.copy(route = DesktopRoute.SignIn, account = null, homeRows = emptyList(), server = account.server, signInUsername = account.user.name, error = tr("Your session ended. Sign in again."), errorKind = ErrorKind.EXPIRED) }
                } else if (shown && checked.error.kind == ErrorKind.NETWORK) {
                    // The last Home stays, says the server is away and offers what is downloaded; it tries again by itself.
                    offline.serverReach(true)
                    publish(g) { it.copy(catalog = it.catalog.copy(homeNotice = homeNotice(true, checked.error.message, true, offline.state.value.hasReady, account.server.name, DesktopWhoAnswers.reach(account.server), THIS_COMPUTER).text)) }
                } else if (checked.error.kind in setOf(ErrorKind.NETWORK, ErrorKind.SERVER) && offline.readyFor(account)) {
                    // Offline start: the server is out of reach and something saved can play (OFF-04, HOME_UNREACHABLE).
                    // Not shown: event log.
                    offline.serverReach(true); events.log("offline start route=downloads kind=${checked.error.kind}")
                    publish(g) { it.copy(route = DesktopRoute.Downloads, account = account, root = DESKTOP_ROOT_DOWNLOADS) }
                } else publish(g) { it.copy(route = DesktopRoute.Home, account = account, error = DesktopWhoAnswers.words(account.server, checked.error), errorKind = checked.error.kind, strangerAt = account.server) }
            }
        } else publish(g) { it.copy(route = if (s.accounts.isNotEmpty()) DesktopRoute.Accounts else DesktopRoute.Servers, returnFocus = s.currentAccount?.let { last -> "account:${last.key}" }) }
    }
    /** HOME-05: a start that opens on a library goes there at once, not by way of Home. */
    private suspend fun openLanding(a: Account, last: KeptHome?): Boolean {
        val library = last?.libraries?.firstOrNull { last.landing == "library:${it.id}" } ?: return false
        val prefs = catalogSession.preferences.read(a).preferences
        if (prefs.landing != last.landing) return false
        catalogSession.landingAppliedFor = a.key
        updateState { it.copy(catalog = DesktopCatalogState(homeOwner = a.key, preferences = prefs, libraries = last.libraries)) }
        browseRoot(library)
        return true
    }
    /** [quietly]: the page looks again by itself and says nothing of it. */
    fun discover(quietly: Boolean = false) {
        if (discoveryJob?.isActive == true && (quietly || mutable.value.discovering)) return
        discoveryJob?.cancel()
        if (!quietly) updateState { it.copy(discovering = true, discovered = emptyList()) }
        discoveryJob = scope.launch {
            try { discovery.discover { found -> updateState { it.copy(discovered = (it.discovered + found).distinctBy(DiscoveredServer::id)) } } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { } // The page says that none was found and offers the address.
            finally { if (!quietly) updateState { it.copy(discovering = false) } }
        }
    }
    /** [lookUp]: what is asked when it isn't [address] as the page shows it. */
    fun connect(address: String, headers: List<CustomHeader> = emptyList(), lookUp: String = address) {
        updateState { it.copy(serverAddress = address, signInUsername = null) }
        page(DesktopRoute.Servers) { g ->
            serverHeaders.type(address, headers)
            // With headers only https is tried: they are as good as a password.
            val asked = if (headers.isEmpty()) lookUp else secureHeaderProbeAddress(address)
            if (asked == null) { publish(g) { it.copy(error = tr("Use an HTTPS address for custom headers.")) }; return@page }
            val network = DesktopNetworkNow.now()
            val answer = client.probe(asked)
            (answer as? ClientResult.Failure)?.error?.takeIf { it.kind == ErrorKind.UNENCRYPTED }?.let { e -> publish(g) { it.copy(unencrypted = e.address) }; return@page }
            val server = attempt(g) { answer } ?: return@page
            // The yes was for the address that was shown: another one that answers instead is asked about again.
            if (lookUp != address && lookUp.startsWith("http://") && server.url.startsWith("http://") && server.url != lookUp) { publish(g) { it.copy(unencrypted = server.url) }; return@page }
            DesktopWhoAnswers.connected(server, network)
            publish(g) { it.copy(server = server, route = DesktopRoute.SignIn, publicUsers = emptyList(), quickCode = null, signInUsername = null) }
            val users = attempt(g) { client.publicUsers(server) }.orEmpty()
            publish(g) { it.copy(publicUsers = users) }
        }
    }
    /** The viewer's yes to "Connect without encryption?", for the address that was shown and no other. */
    fun connectUnencrypted() { val s = mutable.value; val shown = s.unencrypted ?: return; connect(s.serverAddress ?: shown, lookUp = shown) }
    fun leaveUnencrypted() { updateState { it.copy(unencrypted = null) } }
    internal fun keepHeaders(server: Server, headers: List<CustomHeader>) {
        scope.launch(Dispatchers.IO) {
            try { serverHeaders.save(server.url, headers) } catch (e: java.io.IOException) { updateState { it.copy(error = tr("The custom headers couldn't be saved on this computer.")) } }
        }
    }
    fun signIn(username: String, password: String) {
        if (mutable.value.busy || username.isBlank()) return
        val server = mutable.value.server ?: return
        page(DesktopRoute.SignIn) { g ->
            val account = attempt(g) {
                if (DesktopWhoAnswers.ahead(server)) identityClient().authenticate(server, username, password)
                else ClientResult.Failure(ClientError(ErrorKind.NETWORK, tr("Could not reach the server. Check your connection and try again.")))
            } ?: return@page setUpAgain(g, server)
            acceptAccount(g, account)
        }
    }
    /** A sign-in that another server answered, which may not know the viewer: said in those words, with the way to add that one. */
    private suspend fun setUpAgain(g: Long, server: Server) {
        if (strangerBehind(mutable.value.errorKind, server)) publish(g) { it.withStranger(server) }
    }
    /** Not sent at all because of a stranger, or answered by one. */
    private suspend fun strangerBehind(kind: ErrorKind?, server: Server) = when (kind) {
        ErrorKind.NETWORK -> DesktopWhoAnswers.reach(server) != null
        ErrorKind.INVALID_RESPONSE, ErrorKind.INVALID_CREDENTIALS -> strangerAnswers(server)
        else -> false
    }
    private suspend fun strangerAnswers(server: Server) = client.probe(server.url).success()?.let { it.id != server.id } == true
    private fun DesktopState.withStranger(server: Server) = copy(error = anotherServerText, errorKind = null, strangerAt = server)
    /** The server that answers at [server]'s address now, as a new one; the old entry stays until the viewer removes it. When it is [server] again there is nothing to add. */
    internal fun addServerAt(server: Server) {
        scope.launch {
            val network = DesktopNetworkNow.now()
            val there = client.probe(server.url).success()
            if (there?.id == server.id) { DesktopWhoAnswers.connected(there, network); clearError(); retry() }
            else connect(server.url, authActions().headersOf(server).orEmpty())
        }
    }
    private suspend fun acceptAccount(g: Long, account: Account) {
        currentCoroutineContext().ensureActive()
        liveTv.clear()
        pins.provenByPassword(account.key)
        store.remember(account)
        withContext(Dispatchers.IO) { runCatching { serverHeaders.signedIn(account.server.url) } }
        snapshotAccounts()
        synchronized(history) { history.clear() }
        pendingQuick = null; quickOwner = null
        publish(g) { it.copy(search = DesktopSearchState(), account = account, server = account.server, quickCode = null, signInUsername = null, detail = null, playback = null, homeRows = emptyList(), catalog = DesktopCatalogState()) }
        loadHome(g)
    }
    /** JOIN-06: another device let this computer in as [account]. */
    internal fun letIn(account: Account) = page(mutable.value.route) { g -> acceptAccount(g, account) }
    /** JOIN-06: another device handed over address and name, and the viewer said that it's their server. */
    internal fun askPasswordOn(server: Server, user: String) = page(DesktopRoute.SignIn, remember = true) { g ->
        publish(g) { it.copy(server = server, publicUsers = emptyList(), quickCode = null, signInUsername = user) }
    }
    /** Letting other devices in (DesktopJoining.kt), for whoever is signed in. */
    private var letting: DesktopLettingIn? = null
    internal val joinNotice = MutableStateFlow<JoinNotice?>(null)
    @Synchronized internal fun lettingIn(account: Account): DesktopLettingIn =
        letting?.takeIf { it.account == account } ?: DesktopLettingIn(this, account).also { letting = it }
    /** The window is minimized, or the app is hidden. */
    internal val outOfSight = MutableStateFlow(false)
    /** The code beside the sign-in form: whichever is used first signs in. A server without Quick Connect says nothing here. */
    internal fun quickCodes(server: Server): Flow<String> = flow {
        if (quickOwner != server) { pendingQuick = null; quickOwner = server }
        DesktopWhoAnswers.ahead(server)
        identityClient().quickConnect(server, pendingQuick) { pendingQuick = it }.collect { q ->
            when (q) {
                is QuickConnectState.Code -> { updateState { it.copy(quickCode = q.code) }; emit(q.code) }
                // The code is used up: it waits for what the page is doing, and only a sign-in that worked goes before it.
                is QuickConnectState.Authorized -> if (state.first { it.route != DesktopRoute.SignIn || !it.busy }.route == DesktopRoute.SignIn) page(DesktopRoute.SignIn) { g -> acceptAccount(g, q.account) }
                is QuickConnectState.Failed -> {
                    emit("")
                    if (strangerBehind(q.error.kind, server)) updateState { if (it.route == DesktopRoute.SignIn && it.server == server) it.withStranger(server) else it }
                }
                else -> emit("")
            }
        }
    }
    // Back from the picker returns to the page it was opened from (D-6); re-opening it doesn't stack.
    fun accounts() = page(DesktopRoute.Accounts, remember = mutable.value.route != DesktopRoute.Accounts) { _ -> snapshotAccounts() }
    fun addServer() = page(DesktopRoute.Servers) { g -> publish(g) { it.copy(signInUsername = null) } }
    /** AUTH-07: another viewer on a saved server goes straight to its sign-in; Back returns to the chooser. */
    fun addAccountOn(server: Server) {
        if (mutable.value.busy && mutable.value.route == DesktopRoute.SignIn) return
        page(DesktopRoute.SignIn, remember = true) { g ->
            publish(g) { it.copy(server = server, publicUsers = emptyList(), quickCode = null, signInUsername = null) }
            val users = attempt(g) { client.publicUsers(server) }.orEmpty()
            publish(g) { it.copy(publicUsers = users) }
        }
    }
    /** AUTH-30. */
    internal val ownAccount by lazy { app.pictureshow.core.OwnAccountClient(http, identity) }
    /** AUTH-16: the chooser asks for a viewer's PIN before switching to it. */
    fun selectAccount(key: String) {
        val account = store.snapshots.value.accounts.firstOrNull { it.key == key }
        if (account != null && account.signedIn && pins.neededOnSwitch(key, mutable.value.account?.key)) pins.askBeforeSwitch(account) { selectAccountNow(key) }
        else selectAccountNow(key)
    }
    /** Forgot PIN: the viewer's own sign-in page, with its name filled; the password sign-in unlocks it. */
    fun signInAgain(key: String) {
        val account = store.snapshots.value.accounts.firstOrNull { it.key == key } ?: return
        page(DesktopRoute.SignIn, remember = mutable.value.account != null) { g ->
            publish(g) { it.copy(server = account.server, signInUsername = account.user.name, publicUsers = emptyList(), quickCode = null) }
        }
    }
    /** The lock screen's ways out: neither opens anything of the locked viewer. */
    fun lockedSwitchUser() = leaveLocked { page(DesktopRoute.Accounts) { _ -> snapshotAccounts() } }
    fun lockedUsePassword() {
        val account = mutable.value.account ?: return
        leaveLocked { page(DesktopRoute.SignIn) { g -> publish(g) { it.copy(server = account.server, signInUsername = account.user.name, publicUsers = emptyList(), quickCode = null) } } }
    }
    private fun leaveLocked(then: () -> Unit) {
        if (!pins.gated()) return
        synchronized(history) { history.clear() }
        scope.launch {
            finishViewing()
            runCatching { store.select(null) }; snapshotAccounts()
            updateState { it.copy(account = null, homeRows = emptyList(), items = emptyList(), detail = null, playback = null, search = DesktopSearchState()) }
            liveTv.clear()
            then()
        }
    }
    /** A page of another stream's feature, remembered for Back like Settings. */
    internal fun openPage(route: DesktopRoute, block: suspend () -> Unit = {}) = page(route, remember = mutable.value.route != route) { _ -> block() }
    private fun selectAccountNow(key: String) = page(DesktopRoute.Accounts) { g ->
        val account = store.snapshots.value.accounts.firstOrNull { it.key == key } ?: return@page
        if (account.expired || account.accessToken.isBlank()) {
            publish(g) { it.copy(server = account.server, route = DesktopRoute.SignIn, signInUsername = account.user.name,
                publicUsers = emptyList(), quickCode = null, returnFocus = null) }
            return@page
        }
        if (attempt(g, account) { client.me(account) } == null) {
            if (store.snapshots.value.accounts.firstOrNull { it.key == key }?.expired == true) {
                publish(g) { it.copy(server = account.server, route = DesktopRoute.SignIn, signInUsername = account.user.name,
                    error = tr("Your session ended. Sign in again."), errorKind = ErrorKind.EXPIRED) }
            }
            return@page
        }
        liveTv.clear()
        store.select(key); snapshotAccounts(); synchronized(history) { history.clear() }
        publish(g) { it.copy(search = DesktopSearchState(), account = account, server = account.server, signInUsername = null, detail = null, playback = null, homeRows = emptyList(), catalog = DesktopCatalogState()) }; loadHome(g)
    }
    fun signOut() {
        val account = mutable.value.account ?: return
        page(DesktopRoute.Accounts) { g ->
            finishViewing()
            store.signOutKeepingAccount(account.key, owed = true); app.pictureshow.ui.CollageCache.forgetAccount(account.key); snapshotAccounts(); synchronized(history) { history.clear() }
            publish(g) { DesktopState(route = if (store.snapshots.value.accounts.isEmpty()) DesktopRoute.SignIn else DesktopRoute.Accounts,
                server = account.server, accounts = store.snapshots.value.accounts, rememberedServers = store.snapshots.value.rememberedServers,
                returnFocus = "account:${account.key}", settings = it.settings) }
            liveTv.clear()
            cancelCredentials(store, client, listOf(account))
        }
    }
    fun removeAccount(key: String) = page(DesktopRoute.Accounts) { g ->
        if (mutable.value.account?.key == key) finishViewing()
        val leaving = store.snapshots.value.accounts.filter { it.key == key }
        store.removeAccount(key, owed = true); snapshotAccounts()
        publish(g) { if (it.account?.key == key) it.copy(account = null, homeRows = emptyList(), items = emptyList(), detail = null) else it }
        cancelCredentials(store, client, leaving)
    }
    @Synchronized fun search() {
        if (mutable.value.account == null || pins.gated()) return
        if (mutable.value.route == DesktopRoute.Search) {
            updateState { it.copy(returnFocus = "search-field") }
            return
        }
        val a = mutable.value.account ?: return
        val previous = synchronized(history) {
            val index = history.indexOfLast { it.route == DesktopRoute.Search && it.account?.key == a.key }
            if (index < 0) null else history[index].also { while (history.size > index) history.removeAt(history.lastIndex) }
        }
        if (previous != null) {
            generation.incrementAndGet(); pageJob?.cancel()
            updateState { previous.copy(busy = false, settings = mutable.value.settings, returnFocus = "search-field",
                search = previous.search.copy(recent = store.snapshots.value.recentSearches[a.key].orEmpty(), storageError = mutable.value.search.storageError)) }
            searchQuery(previous.search.query, immediate = true, retainResults = true)
            return
        }
        page(DesktopRoute.Search, remember = true) { g ->
            publish(g) { it.copy(search = DesktopSearchState(recent = store.snapshots.value.recentSearches[a.key].orEmpty()), returnFocus = "search-field") }
        }
    }
    @Synchronized fun searchQuery(value: String, immediate: Boolean = false, retainResults: Boolean = false) {
        if (mutable.value.route != DesktopRoute.Search) return
        val bounded = value.take(SEARCH_QUERY_LIMIT)
        val term = normalizeSearch(bounded)
        // What was found stays until the next answer: a page that empties with every letter flickers, and is blank for as long as the server takes.
        val keeps = retainResults || term.length >= 2
        updateState { it.copy(search = it.search.copy(query = bounded, rows = if (keeps) it.search.rows else emptyList(), loading = term.length >= 2,
            showingFor = if (retainResults) it.search.showingFor else null,
            completed = false, someFailed = false, allFailed = false, libraries = if (keeps) it.search.libraries else emptyMap(), libraryError = false)) }
        page(DesktopRoute.Search) { g ->
            if (term.length < 2) return@page
            if (!immediate) delay(300)
            val a = mutable.value.account ?: return@page
            // Music always stands below the rest, so films, shows and people needn't wait for it.
            var results = searchAll(a, term) { first ->
                // Back on a page that shows its music already, nothing goes away for a moment.
                if (retainResults) return@searchAll
                val rows = searchRows(first, term)
                if (rows.isNotEmpty() && first.values.all { it is ClientResult.Success }) publish(g) { it.copy(search = it.search.copy(rows = rows, showingFor = null)) }
            }
            if (searchSessionEnded(g, a, results.values)) return@page
            var rows = searchRows(results, term)
            var showingFor: String? = null
            val meant = if (rows.isEmpty() && results.values.all { it is ClientResult.Success }) corrected(a, term) else null
            if (meant != null) {
                val found = searchAll(a, meant)
                if (searchSessionEnded(g, a, found.values)) return@page
                val correctedRows = searchRows(found, meant)
                if (correctedRows.isNotEmpty()) {
                    rows = correctedRows
                    results = found
                    showingFor = meant
                }
            }
            val duplicates = searchDuplicateIds(rows.flatMap { it.items })
            val ancestors = coroutineScope {
                duplicates.map { id -> async { id to client.searchAncestors(a, id) } }.awaitAll().toMap()
            }
            if (searchSessionEnded(g, a, ancestors.values)) return@page
            val labels = ancestors.mapValues { (_, response) ->
                (response as? ClientResult.Success)?.value?.let { parents ->
                    searchLibraryName(parents, mutable.value.sidebarLibraries())
                } ?: if (response is ClientResult.Failure) tr("Library unavailable") else tr("Library not provided")
            }
            publish(g) {
                if (submittedSearch == g) saveSearch(a, showingFor ?: term)
                it.copy(search = it.search.copy(rows = rows, showingFor = showingFor, loading = false, completed = true,
                    someFailed = results.values.any { result -> result is ClientResult.Failure },
                    allFailed = results.values.all { result -> result is ClientResult.Failure },
                    libraries = labels, libraryError = ancestors.values.any { response -> response is ClientResult.Failure }))
            }
        }
    }
    private suspend fun searchAll(account: Account, term: String, first: (Map<SearchKind, ClientResult<ItemPage>>) -> Unit = {}) = coroutineScope {
        val asked = SearchKind.entries.associateWith { kind -> async { client.search(account, term, kind) } }
        val music = setOf(SearchKind.ALBUMS, SearchKind.ARTISTS, SearchKind.SONGS)
        val leading = asked.filterKeys { it !in music }.mapValues { it.value.await() }
        if (asked.any { (kind, read) -> kind in music && !read.isCompleted }) first(leading)
        asked.mapValues { it.value.await() }
    }

    private suspend fun corrected(account: Account, term: String): String? {
        // A new query can reuse a title read that its predecessor started.
        val read = searchTitles.computeIfAbsent(account) {
            scope.async {
                val query = BrowseQuery(parentId = "", includeItemTypes = "Movie,Series,BoxSet", recursive = true)
                (client.sortNames(account, query) as? ClientResult.Success)?.value?.items?.map(MediaItem::name)?.distinct()
            }
        }
        val titles = read.await()
        if (titles == null) {
            searchTitles.remove(account, read)
            return null
        }
        return correctedSearch(term, titles)
    }
    private suspend fun searchSessionEnded(g: Long, account: Account, results: Collection<ClientResult<*>>): Boolean {
        currentCoroutineContext().ensureActive()
        if (generation.get() != g) return true
        val failure = results.filterIsInstance<ClientResult.Failure>().firstOrNull {
            it.error.kind in setOf(ErrorKind.EXPIRED, ErrorKind.INVALID_CREDENTIALS)
        } ?: return false
        attempt<Unit>(g, account) { failure }
        return true
    }
    @Synchronized fun rememberSearch(clear: Boolean = false) {
        val a = mutable.value.account ?: return
        val search = mutable.value.search
        if (!clear && search.loading && search.rows.isEmpty()) {
            submittedSearch = generation.get()
            return
        }
        submittedSearch = null
        saveSearch(a, if (clear) null else search.showingFor ?: normalizeSearch(search.query))
    }
    private fun saveSearch(a: Account, term: String?) {
        scope.launch {
            try {
                if (term == null) store.clearSearches(a.key) else if (term.length >= 2) store.recordSearch(a.key, term)
                updateState { if (it.account?.key == a.key) it.copy(search = it.search.copy(recent = store.snapshots.value.recentSearches[a.key].orEmpty(), storageError = null)) else it }
            } catch (_: Exception) {
                updateState { if (it.account?.key == a.key) it.copy(search = it.search.copy(storageError = tr("Could not save recent searches."))) else it }
            }
        }
    }
    fun openSearchResult(item: MediaItem) { rememberSearch(); open(item) }
    fun person(item: MediaItem) = page(DesktopRoute.Person, remember = true) { g ->
        publish(g) { it.copy(person = item, items = emptyList(), total = 0) }
        loadPerson(g, item)
    }
    /** Who they are, and all of their titles: rows by kind have no end to load more at. */
    private suspend fun loadPerson(g: Long, item: MediaItem) = coroutineScope {
        val a = mutable.value.account ?: return@coroutineScope
        launch { (client.item(a, item.id) as? ClientResult.Success)?.let { r -> publish(g) { it.copy(person = r.value) } } }
        val fresh = mutable.value.items.isEmpty()
        val titles = mutableListOf<MediaItem>()
        var read = 0
        while (true) {
            val p = attempt(g, a) { client.personItems(a, item.id, read, 200) } ?: return@coroutineScope
            read += p.items.size
            titles += p.items
            val more = p.items.isNotEmpty() && read < p.totalRecordCount && read < 2_000
            if (fresh || !more) { val shown = titles.distinctBy(MediaItem::id); publish(g) { it.copy(items = shown, total = shown.size) } }
            if (!more) return@coroutineScope
        }
    }
    /** The side bar's Home: from Home itself, back to its top and read again. */
    fun homePressed() {
        if (mutable.value.route == DesktopRoute.Home) { updateState { it.copy(catalog = it.catalog.copy(homeTop = it.catalog.homeTop + 1)) }; refreshHome() } else home()
    }
    fun home() = page(DesktopRoute.Home) { g -> synchronized(history) { history.clear() }; loadHome(g) }
    @Synchronized internal fun retryHome(owner: String) {
        val s = mutable.value
        if (s.route == DesktopRoute.Home && s.account?.key == owner && !s.busy && s.catalog.homeNotice != null) refreshHome()
    }
    fun refreshHome() {
        catalogSession.showDatesRevision.incrementAndGet()
        home()
    }
    private suspend fun loadHome(g: Long) = loadCatalogHome(g)
    /** A sidebar library: its top page, lit as its own root (TOUCH-02). Folders opened inside it keep this root. */
    fun browseRoot(library: MediaItem) { if (library.isDesktopMusic()) { musicLibrary(library); return }; browse(library); updateState { it.copy(root = desktopLibraryRoot(library.id)) } }
    /** Live TV (gap C34) has its own leg; until then the view opens an honest interim page, never "empty". */
    internal fun isLiveTvView(item: MediaItem) = item.collectionType.equals("livetv", ignoreCase = true)
    fun openLiveTv(item: MediaItem? = null) = page(DesktopRoute.LiveTv, remember = mutable.value.route != DesktopRoute.LiveTv) { g ->
        val a = mutable.value.account ?: return@page
        publish(g) { it.copy(library = item, root = item?.let { view -> desktopLibraryRoot(view.id) } ?: "live-tv") }
        liveTv.open(a)
    }
    fun open(item: MediaItem) {
        if (item.type == "Person") { person(item); return }
        if (isLiveTvView(item)) { openLiveTv(item); return }
        if (item.isDesktopMusic()) { if (item.collectionType == "music") musicLibrary(item) else musicItem(item); return }
        if (item.type == "Photo") { openPhoto(item); return }
        // A library is the same place from a card as from the side bar, so its name there is the one that lights.
        if (item.type == "CollectionFolder") { browseRoot(item); return }
        if (item.type in setOf("Folder", "BoxSet", "Playlist") || item.isFolder && item.type !in setOf("Series", "Season")) browse(item) else detail(item)
    }
    /** BROWSE-01..06, HOME-06: [sortBy]/[descending] null use this viewer's remembered display for the library. */
    fun browse(item: MediaItem, sortBy: String? = null, descending: Boolean? = null) = browseLibrary(item, sortBy, descending)
    fun loadMore() {
        val before = mutable.value
        if (before.route != DesktopRoute.Library || before.busy || nextPageIndex >= before.total || before.library?.let(::isLiveTvView) == true) return
        val a = before.account ?: return; val library = before.library ?: return
        val g = generation.get(); val startIndex = nextPageIndex; updateState { it.copy(busy = true) }
        pageJob = scope.launch {
            try {
                val p = attempt(g, a) { client.items(a, libraryQuery(library, before.sortBy, before.descending, before.catalog.filters, startIndex = startIndex)) }
                if (p != null && generation.get() == g) {
                    nextPageIndex = if (p.items.isEmpty()) p.totalRecordCount else startIndex + p.items.size
                    publish(g) { it.copy(items = (it.items + p.items).distinctBy(MediaItem::id), total = p.totalRecordCount) }
                }
            } finally { publish(g) { it.copy(busy = false) } }
        }
    }
    fun detail(item: MediaItem) = page(DesktopRoute.Detail, remember = true) { g -> loadDetail(g, item) }
    /** MUS-01: a music library opens its own tabbed page, lit as its sidebar root. */
    fun musicLibrary(library: MediaItem) = page(DesktopRoute.MusicLibrary, remember = mutable.value.library?.id != library.id || mutable.value.route != DesktopRoute.MusicLibrary) { g ->
        publish(g) { it.copy(library = library, root = desktopLibraryRoot(library.id)) }
    }
    /** MUS-02: an album, artist, genre, playlist or song. [role] is the credit an artist page reads. */
    fun musicItem(item: MediaItem, role: app.pictureshow.core.music.ArtistRole? = null, library: String? = null) = page(DesktopRoute.MusicItem, remember = true) { g ->
        mutable.value.account?.let { musicBrowse.forget(it, item) }
        publish(g) { it.copy(detail = item, detailLibrary = library ?: it.library?.takeIf { l -> l.collectionType == "music" }?.id, musicRole = role?.name) }
    }
    /** MUS-03: Now playing and the queue. */
    fun nowPlaying() { if (mutable.value.route != DesktopRoute.MusicNow) page(DesktopRoute.MusicNow, remember = true) { _ -> } }
    internal suspend fun loadDetail(g: Long, item: MediaItem, selected: MediaItem? = null) {
        val a = mutable.value.account ?: return
        // A page that is read again keeps what it shows until the answers are in.
        publish(g) { if (it.detail?.id == item.id) it.copy(detail = item, detailLibrary = null)
            else it.copy(detail = item, seriesNext = null, seriesUpcoming = emptyList(), seasonEpisode = null, detailLibrary = null, seasons = emptyList(), episodes = emptyList(), selectedSeason = null) }
        val fresh = attempt(g, a) { client.item(a, item.id) } ?: return
        publish(g) { it.copy(detail = fresh) }
        loadDetailDiscovery(g, a, fresh)
        val series = when (fresh.type) { "Series" -> fresh.id; "Season" -> fresh.seriesId; else -> null } ?: return
        val seasons = attempt(g, a) { client.seasons(a, series) }?.items.orEmpty()
        val next = (client.nextUp(a, series) as? ClientResult.Success)?.value?.items.orEmpty()
        publish(g) { it.copy(seasons = seasons, seriesUpcoming = next, seriesNext = if (fresh.type == "Series") detailPlayItem(fresh, next, emptyList()) else null) }
        val wanted = selected?.id ?: if (fresh.type == "Season") fresh.id else mutable.value.seriesNext?.seasonId
        val season = seasons.firstOrNull { it.id == wanted } ?: if (fresh.type == "Season") fresh else seasons.firstOrNull()
        season?.let { loadSeason(g, a, series, it) }
    }
    fun selectSeason(season: MediaItem) = page(DesktopRoute.Detail) { g ->
        val a = mutable.value.account ?: return@page
        val seriesId = mutable.value.detail?.let { if (it.type == "Series") it.id else it.seriesId } ?: season.seriesId ?: return@page
        loadSeason(g, a, seriesId, season, chosen = true)
    }
    private suspend fun loadSeason(g: Long, a: Account, seriesId: String, season: MediaItem, chosen: Boolean = false) {
        publish(g) { if (it.selectedSeason?.id == season.id) it.copy(selectedSeason = season) else it.copy(selectedSeason = season, episodes = emptyList()) }
        val episodes = attempt(g, a) { client.episodes(a, seriesId, season.id) }?.items ?: return
        publish(g) { it.copy(episodes = episodes) }
        val s = mutable.value
        if (!s.isShowPage) return
        // A show nobody started is about itself until the viewer goes to one of its episodes.
        val shown = if (s.detail?.type == "Series" && !chosen && !begun(s.detail, s.seriesNext)) null
            else s.seriesNext?.takeIf { next -> episodes.any { it.id == next.id } } ?: seasonPageEpisode(season, episodes, null, s.seriesUpcoming)
        publish(g) { if (it.seasonEpisode?.id == shown?.id) it else it.copy(seasonEpisode = shown) }
        // The list's copy has no files or tracks.
        shown?.let { episode -> attempt(g, a) { client.item(a, episode.id) } }?.let { full -> publish(g) { it.copy(seasonEpisode = full) } }
    }
    private var showing: Job? = null
    /** The words of a show's page go to the episode the viewer rests on; its files and tracks follow. */
    fun showEpisode(episode: MediaItem) {
        val s = mutable.value
        val a = s.account ?: return
        if (!s.isShowPage || s.seasonEpisode?.id == episode.id || s.episodes.none { it.id == episode.id }) return
        updateState { it.copy(seasonEpisode = episode) }
        showing?.cancel()
        showing = scope.launch {
            val full = (client.item(a, episode.id) as? ClientResult.Success)?.value ?: return@launch
            updateState { if (it.account?.key == a.key && it.seasonEpisode?.id == full.id) it.copy(seasonEpisode = full) else it }
        }
    }
    /** The show as a whole, from its page's More menu. */
    fun toggleShow(watched: Boolean) { mutable.value.detail?.takeIf { it.type == "Series" }?.let { userDataAction(it, watched) } }
    fun toggleFavorite() { mutable.value.shownTitle?.let { userDataAction(it, false) } }
    fun toggleWatched() { mutable.value.shownTitle?.let { userDataAction(it, true) } }
    /** CAT-06b: the season as a whole, from its page's More menu. */
    fun toggleSeason(watched: Boolean) { mutable.value.selectedSeason?.let { userDataAction(it, watched) } }
    /** The titles whose mark the server is being asked to change; a second click meanwhile would undo the first. */
    private val marking = ConcurrentHashMap.newKeySet<String>()
    /** Beside the page's own reads, so that marking a title never stops the rest of its page from loading. */
    private fun userDataAction(d: MediaItem, watched: Boolean) { if (watched && d.type == "Series") askAboutShow(d) else mark(d, watched) }
    /** A whole show asks first: one click would write over what was seen of every episode, and nothing brings that back. */
    internal class ShowMark(val show: MediaItem, val episodes: Int?, val done: () -> Unit)
    internal val showMark = MutableStateFlow<ShowMark?>(null)
    internal fun askAboutShow(show: MediaItem, done: () -> Unit = {}) {
        val a = mutable.value.account ?: return
        scope.launch {
            val page = (client.items(a, BrowseQuery(show.id, "Episode", recursive = true, limit = 1_000, fields = "")) as? ClientResult.Success)?.value
            val count = page?.let { if (it.items.size < it.totalRecordCount) it.totalRecordCount else it.items.count { e -> !e.isMissing } }
            if (mutable.value.account?.key == a.key) showMark.value = ShowMark(show, count, done)
        }
    }
    internal fun answerAboutShow(yes: Boolean) { showMark.getAndUpdate { null }?.takeIf { yes }?.let { mark(it.show, true, it.done) } }
    private fun mark(d: MediaItem, watched: Boolean, done: () -> Unit = {}) {
        val a = mutable.value.account ?: return
        if (!marking.add(d.id)) return
        val g = generation.get()
        scope.launch {
            try {
                val ud = attempt(g, a) { if (watched) client.played(a, d.id, !d.isWatched, watchedNow()) else client.favorite(a, d.id, !d.userData.isFavorite) } ?: return@launch
                if (mutable.value.account?.key != a.key) return@launch
                if (watched) { forgetPlace(a, d.id); catalogSession.showDatesRevision.incrementAndGet() }
                patchItemUserData(d.id) { ud }
                // A season or a show takes its episodes with it.
                if (watched && d.type in setOf("Series", "Season")) refreshChildren(a, d)
                done()
            } finally { marking.remove(d.id) }
        }
    }
    private suspend fun refreshChildren(a: Account, d: MediaItem) {
        val series = if (d.type == "Series") d.id else d.seriesId ?: return
        val season = mutable.value.selectedSeason ?: return
        val seasons = (client.seasons(a, series) as? ClientResult.Success)?.value?.items ?: return
        val episodes = (client.episodes(a, series, season.id) as? ClientResult.Success)?.value?.items ?: return
        val next = (client.nextUp(a, series) as? ClientResult.Success)?.value?.items.orEmpty()
        updateState { s ->
            if (s.account?.key != a.key || s.route != DesktopRoute.Detail || s.selectedSeason?.id != season.id) return@updateState s
            s.copy(seasons = seasons, episodes = episodes, seriesUpcoming = next, selectedSeason = seasons.firstOrNull { it.id == season.id } ?: s.selectedSeason,
                seriesNext = s.detail?.takeIf { it.type == "Series" }?.let { detailPlayItem(it, next, emptyList()) },
                seasonEpisode = s.seasonEpisode?.let { shown -> episodes.firstOrNull { it.id == shown.id }?.let { shown.copy(userData = it.userData) } ?: shown })
        }
    }
    fun settings() {
        if (pins.gated()) return
        DesktopUiProbe.lastFocus.remove(DesktopRoute.Settings.name)
        page(DesktopRoute.Settings, remember = mutable.value.route != DesktopRoute.Settings) { g ->
            publish(g) { it.copy(settingsGroup = null, settingsNested = false) }
        }
    }

    internal fun selectSettingsGroup(group: SettingsGroup, nested: Boolean) {
        updateState { if (it.route == DesktopRoute.Settings) it.copy(settingsGroup = group, settingsNested = nested) else it }
    }
    fun downloads() = page(DesktopRoute.Downloads, remember = mutable.value.route != DesktopRoute.Downloads) { _ -> }
    /** Downloads' "Try the server again": the same check a launch makes, landing on Home when it answers. */
    fun retryServer() = start()
    /** Plays a ready download from Downloads, with or without the server (OFF-05). */
    fun playDownload(entry: app.pictureshow.core.offline.OfflineEntry) {
        if (opensAlready() || !pins.admits(mutable.value.account?.key) || pins.gated()) return
        page(DesktopRoute.Player, remember = true) { g ->
            finishViewing()
            val a = mutable.value.account ?: return@page
            playLocal(g, a, entry, fromStart = false, server = null)
        }
    }
    private suspend fun playLocal(g: Long, a: Account, entry: app.pictureshow.core.offline.OfflineEntry, fromStart: Boolean, server: ItemUserData?, startTicks: Long? = null, picks: PickedRows? = null) {
        val local = offline.prepareLocal(a, entry, fromStart, server)
        if (local == null) { publish(g) { it.copy(error = tr("This download is no longer on this computer. Download it again from its title.")) }; return }
        // Not shown: event log.
        events.log("playback local item=${entry.itemId}")
        prepareViewing(g, a, local.item, startTicks?.div(10_000_000.0) ?: local.startSeconds,
            picks?.audioIndex, picks?.subtitleIndex, local = local)
    }
    /** A title's own Play uses its ready download unless the server is the only way (offlineDetailPlaySource). Returns true when it did. */
    private suspend fun playLocalCopy(g: Long, a: Account, item: MediaItem, fromStart: Boolean, startTicks: Long? = null): Boolean {
        val entry = offline.state.value.readyFor(item.id) ?: return false
        if (offline.detailSource(a, item.id) != app.pictureshow.core.offline.OfflineDetailSource.local) return false
        val away = offline.state.value.serverUnreachable
        val picks = choices.of(a, item.id)?.let(PlayChoices::picked)
        fun has(type: String, index: Int) = entry.tracks.any { it.available && it.type == type && it.serverIndex == index }
        val same = picks == null || (picks.sourceId == null || picks.sourceId == (entry.sourceId ?: entry.itemId)) &&
            picks.audioIndex?.let { has("audio", it) } != false && picks.subtitleIndex?.let { it < 0 || has("subtitle", it) } != false
        // Another file or track was picked, and the server has it. Without the server the copy that is here still plays.
        if (!same && !away) return false
        playLocal(g, a, entry, fromStart, item.userData.takeIf { !away }, startTicks, picks.takeIf { same })
        return true
    }
    fun saveSettings(settings: DesktopSettings) = page(DesktopRoute.Settings) { g -> settingsStore.write(settings); publish(g) { it.copy(settings = settings) }; engine?.volume(settings.volume) }
    /** A choice made while something else is on screen: kept like one made in Settings, without going there. */
    internal fun keepSettings(change: (DesktopSettings) -> DesktopSettings) {
        updateState { it.copy(settings = change(it.settings)) }
        scope.launch { runCatching { settingsStore.write(mutable.value.settings) } }
    }
    /** PLAY-35 and the subtitle look (SET-03/04/15) while a title plays: seen and heard at once, and kept for the next one. */
    internal fun tunePlaying(change: (PlaybackPreferences) -> PlaybackPreferences) {
        keepSettings { it.copy(playback = change(it.playback)) }
        engine?.let { e -> runCatching { e.restyle(mutable.value.settings.preferences()) } }
    }
    @Synchronized fun back() {
        val s = mutable.value
        if (pins.gated()) return
        if (s.unencrypted != null) { leaveUnencrypted(); return }
        if (s.route == DesktopRoute.Settings && s.settingsNested) {
            updateState { it.copy(settingsGroup = null, settingsNested = false) }
            return
        }
        if (s.route == DesktopRoute.Player) { stopPlayback(); return }
        val previous = synchronized(history) { if (history.isEmpty()) null else history.removeAt(history.lastIndex) }
        generation.incrementAndGet(); pageJob?.cancel()
        if (previous != null) {
            updateState { previous.copy(busy = false, error = null, errorKind = null, settings = s.settings,
                search = previous.search.copy(recent = store.snapshots.value.recentSearches[previous.account?.key].orEmpty(), storageError = s.search.storageError),
                catalog = previous.catalog.copy(preferences = s.catalog.preferences ?: previous.catalog.preferences, saving = s.catalog.saving, queueBusy = false)) }
            refreshReturnedPage(previous)
        } else when (s.route) {
            // A saved viewer's sign-in was opened from the chooser, any other from the list of servers.
            DesktopRoute.SignIn -> if (s.signInUsername != null && store.snapshots.value.accounts.any { it.user.name == s.signInUsername && it.server.id == s.server?.id }) accounts() else addServer()
            DesktopRoute.Accounts, DesktopRoute.Servers -> if (s.account != null) home() else addServer()
            else -> if (s.account != null) home() else addServer()
        }
    }
    /** Layout/history may be cached; user data never becomes authoritative just because Back restored it. */
    private fun refreshReturnedPage(previous: DesktopState) {
        when (catalogReturnRefresh(previous.route.name)) {
            CatalogReturnRefresh.HomeRows -> page(DesktopRoute.Home) { g -> loadHome(g) }
            CatalogReturnRefresh.TitleAndChildren -> previous.detail?.let { item -> page(DesktopRoute.Detail) { g -> loadDetail(g, item, previous.selectedSeason) } }
            CatalogReturnRefresh.LoadedCards -> page(previous.route) { g ->
                val a = mutable.value.account ?: return@page
                previous.library?.takeIf { previous.route == DesktopRoute.Library && isTitleList(it) }?.let { loadTitleList(g, a, it, previous.sortBy, previous.descending); return@page }
                if (previous.route == DesktopRoute.Person) { previous.person?.let { loadPerson(g, it) }; return@page }
                val count = maxOf(60, previous.items.size)
                val result = if (previous.route == DesktopRoute.Library) previous.library?.let {
                    attempt(g, a) { client.items(a, libraryQuery(it, previous.sortBy, previous.descending, previous.catalog.filters, limit = count.coerceAtMost(200))) }
                } else null
                if (result != null) {
                    nextPageIndex = result.startIndex + result.items.size
                    publish(g) { it.copy(items = result.items.distinctBy(MediaItem::id), total = result.totalRecordCount) }
                }
            }
            CatalogReturnRefresh.SearchResults -> searchQuery(previous.search.query, immediate = true, retainResults = true)
            CatalogReturnRefresh.None -> Unit
        }
    }

    /** Patch every cached occurrence before a slow/offline return can paint a pre-play badge or resume label. */
    private fun patchPlaybackData(item: MediaItem, position: Double, ended: Boolean) {
        catalogSession.showDatesRevision.incrementAndGet()
        patchItemUserData(item.id) { playbackReturnData(it, (position.coerceAtLeast(0.0) * 10_000_000).toLong(), ended) }
    }
    internal fun patchItemUserData(itemId: String, update: (ItemUserData) -> ItemUserData) = patchCards { card -> if (card.id == itemId) card.copy(userData = update(card.userData)) else card }

    private var elsewhereJob: Job? = null
    /**
     * PLAY-62: the open pages follow what this viewer does on another device. What plays here keeps this computer's own
     * account of it. Home reads itself again once, a moment later, when Continue watching may have changed with it.
     */
    internal fun watchedElsewhere(change: UserDataChange, from: String? = null) {
        val a = mutable.value.account ?: return
        if (from != null && from != a.key || normalizedItemId(a.user.id) != change.userId || pins.gated()) return
        val here = viewing?.item?.id?.let(::normalizedItemId)
        val news = change.items.filterKeys { it != here }
        if (news.isEmpty()) return
        val shown = mutable.value.homeRows.flatMap { it.items }.associateBy { normalizedItemId(it.id) }
        val moved = news.any { (id, data) -> shown[id]?.let { it.userData.played != data.played || it.userData.playbackPositionTicks != data.playbackPositionTicks }
            ?: (data.played || data.playbackPositionTicks > 0) }
        patchCards { card -> news[normalizedItemId(card.id)]?.let { card.copy(userData = it) } ?: card }
        if (!moved) return
        // Home reads the shows' last days again when it comes back, also from another page.
        catalogSession.showDatesRevision.incrementAndGet()
        if (here != null) return
        elsewhereJob?.cancel()
        elsewhereJob = scope.launch {
            delay(1500)
            val s = mutable.value
            if (s.route == DesktopRoute.Home && !s.busy && s.account?.key == a.key && !pins.gated()) refreshHome()
        }
    }
    private fun patchCards(patch: (MediaItem) -> MediaItem) {
        fun row(r: HomeRow) = r.copy(items = r.items.map(patch))
        fun whole(s: DesktopState) = s.copy(detail = s.detail?.let(patch), library = s.library?.let(patch), seasonEpisode = s.seasonEpisode?.let(patch), selectedSeason = s.selectedSeason?.let(patch), seriesNext = s.seriesNext?.let(patch),
            seriesUpcoming = s.seriesUpcoming.map(patch), catalog = s.catalog.copy(similar = s.catalog.similar.map(patch), extras = s.catalog.extras.map(patch),
                availableRows = s.catalog.availableRows.map(::row), recommended = s.catalog.recommended?.let { it.copy(rows = it.rows.map(::row)) },
                pendingWatching = s.catalog.pendingWatching?.let { it.copy(original = row(it.original), replacement = it.replacement?.let(::row)) }), items = s.items.map(patch),
            seasons = s.seasons.map(patch), episodes = s.episodes.map(patch),
            homeRows = s.homeRows.map(::row),
            search = s.search.copy(rows = s.search.rows.map { it.copy(items = it.items.map(patch)) }))
        updateState(::whole)
        synchronized(history) { history.indices.forEach { history[it] = whole(history[it]) } }
    }

    fun retry() {
        val s = mutable.value
        when (s.route) {
            DesktopRoute.Loading -> start()
            DesktopRoute.Home -> refreshHome()
            DesktopRoute.Search -> searchQuery(s.search.query, immediate = true)
            DesktopRoute.Person -> s.person?.let { item -> page(DesktopRoute.Person) { g -> loadPerson(g, item) } }
            DesktopRoute.LiveTv -> liveTv.refresh()
            DesktopRoute.MusicLibrary -> s.account?.let { a -> s.library?.let { musicBrowse.library(a, it).retry() } }
            DesktopRoute.MusicItem -> s.account?.let { a -> s.detail?.let { musicBrowse.detail(a, it, desktopMusicRole(s.musicRole), s.detailLibrary).reload() } }
            DesktopRoute.Library -> s.library?.let { if (isTitleList(it)) browse(it) else browse(it, s.sortBy, s.descending) }
            DesktopRoute.Detail -> s.detail?.let { page(DesktopRoute.Detail) { g -> loadDetail(g, it, s.selectedSeason) } }
            DesktopRoute.Servers -> s.serverAddress?.let(::connect)
            else -> updateState { it.copy(error = null, errorKind = null) }
        }
    }
    /** Supply the desktop Supporter screen with the provider for its current package. */
    internal fun packagedSupporterStore(): StoreKitBridge? = packagedStoreKit ?: window?.let(::windowsSupporterStore)

    fun attachWindow(window: Window) {
        this.window = window
        musicPanel.attach(window, scope)
        scope.launch {
            try { state.map { s -> s.playback?.let { it.ready && !it.paused && it.end == null } ?: s.trailer?.let { it.ready && !it.paused } ?: false }.distinctUntilChanged().collect(awake::hold) }
            finally { awake.hold(false) }
        }
        attachPinWindow(window, pins)
        if (!inputAttached) {
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(inputListener,
                java.awt.AWTEvent.KEY_EVENT_MASK or java.awt.AWTEvent.MOUSE_EVENT_MASK or
                    java.awt.AWTEvent.MOUSE_MOTION_EVENT_MASK or java.awt.AWTEvent.MOUSE_WHEEL_EVENT_MASK)
            inputAttached = true
        }
        engine?.attach(window)
    }
    fun detachWindow() {
        if (inputAttached) java.awt.Toolkit.getDefaultToolkit().removeAWTEventListener(inputListener)
        inputAttached = false; window = null
    }

    /** A second Play while a film opens does nothing. A page that is still loading doesn't stand in the way: Play leaves it. */
    private fun opensAlready() = mutable.value.let { it.busy && it.route == DesktopRoute.Player }
    /** [queue] (BROWSE-06) advances like episodes; [returnToOpener] makes Stop return to the page that started it. */
    fun play(item: MediaItem, fromStart: Boolean = false, queue: List<MediaItem> = emptyList(), returnToOpener: Boolean = false, startTicks: Long? = null, allEpisodes: Boolean = false, queueName: String? = null) {
        if (opensAlready() || !pins.admits(mutable.value.account?.key) || pins.gated()) return
        catalogSession.queueRest?.cancel(); catalogSession.queueCut = false
        catalogSession.queue = queue; catalogSession.queueAt = 0; catalogSession.queueName = queueName; catalogSession.returnToOpener = returnToOpener
        page(DesktopRoute.Player, remember = true) { g ->
            finishViewing()
            // What the title before was waiting for isn't said of this one.
            earlyJump = 0.0
            publish(g) { it.copy(playback = null, opening = null, openingItem = item, openingAt = null) }
            val a = mutable.value.account ?: return@page
            if (playLocalCopy(g, a, item, fromStart, startTicks)) return@page
            // PLAY-36: asked for beside the opening, so the film never waits for the answer.
            val asked = if (trailersMayPlay(item, startTicks?.div(10_000) ?: if (fromStart) 0 else item.userData.playbackPositionTicks / 10_000, mutable.value.settings.preferences().tuning.trailersBeforeFilms,
                    together?.sync?.participating == true, casting?.plays() == true)) scope.async { TrailersClient(http, identity).before(a, item) } else null
            val fresh = attempt(g, a) { client.item(a, item.id) } ?: return@page
            val playable = if (fresh.type in setOf("Series", "Season")) {
                val next = if (!allEpisodes && fresh.type == "Series") attempt(g, a) { client.nextUp(a, fresh.id) }?.items.orEmpty() else emptyList()
                val seasons = if (fresh.type == "Series") attempt(g, a) { client.seasons(a, fresh.id) }?.items.orEmpty() else listOf(fresh)
                val episodes = mutableListOf<MediaItem>()
                for (season in seasons) {
                    val seriesId = if (fresh.type == "Series") fresh.id else fresh.seriesId ?: break
                    episodes += (attempt(g, a) { client.episodes(a, seriesId, season.id) } ?: return@page).items
                    if (!allEpisodes && episodes.any { !it.isWatched }) break
                }
                if (allEpisodes) {
                    val ordered = desktopSeriesQueue(episodes)
                    if (generation.get() != g) return@page
                    catalogSession.queue = ordered
                    ordered.firstOrNull()
                } else detailPlayItem(fresh, next, episodes)
            } else if (fresh.type == "Trailer") fresh else detailPlayItem(fresh, emptyList(), emptyList())
            if (playable == null || playable.isFolder || playable.type !in setOf("Movie", "Episode", "Video", "MusicVideo", "Recording", "Trailer")) {
                publish(g) { it.copy(error = tr("There is no playable video in this item.")) }; return@page
            }
            publish(g) { it.copy(openingItem = playable) }
            val resumes = !fromStart && startTicks == null
            val opens = opening(a, playable, if (item.id == playable.id) item.userData.playbackPositionTicks else playable.userData.playbackPositionTicks, resumes)
            val place = (if (resumes) keptPlace(a, playable.id) else null) ?: opens.ticks
            // SET-18: rewind applies once, to a fresh resume only.
            val tuning = mutable.value.settings.preferences().tuning.normalized()
            val start = when { startTicks != null -> startTicks / 10_000_000.0; fromStart -> 0.0; tuning.rewindSeconds == 0 -> place / 10_000_000.0; else -> tuning.resumedPositionMs(place / 10_000) / 1000.0 }
            prepareOpening(g, a, playable, start, opens) {
                val trailers = if (start > 0 || asked?.isCompleted != true) emptyList() else runCatching { asked.await() }.getOrDefault(emptyList())
                asked?.cancel()
                if (trailers.isNotEmpty()) showTrailers(g, a, trailers)
            }
        }
    }

    @Volatile private var trailersOver: CompletableDeferred<Unit>? = null
    fun skipTrailers() { trailersOver?.complete(Unit) }
    fun toggleTrailer() { if (mutable.value.trailer?.ready == true) runCatching { engine?.togglePause() } }

    /** PLAY-36: one after the other, until the last has played or the viewer wants the film. The server hears nothing of them. */
    private suspend fun showTrailers(g: Long, a: Account, trailers: List<MediaItem>) {
        val over = CompletableDeferred<Unit>().also { trailersOver = it }
        try {
            coroutineScope {
                val showing = launch { trailers.forEachIndexed { at, item -> publish(g) { it.copy(trailer = DesktopTrailer(item, at + 1, trailers.size)) }; showTrailer(g, a, item) } }
                showing.invokeOnCompletion { over.complete(Unit) }
                over.await()
                showing.cancelAndJoin()
            }
        } finally { trailersOver = null; updateState { it.copy(trailer = null) } }
    }

    /** One that fails, doesn't begin or stands still is passed over. */
    private suspend fun showTrailer(g: Long, a: Account, item: MediaItem) {
        fun now() = System.nanoTime() / 1_000_000
        val patience = TrailerPatience(now())
        var player: DesktopPlaybackEngine? = null; var decision: PlayDecision? = null
        try {
            val settings = mutable.value.settings; val prefs = settings.preferences()
            val maxBitrate = prefs.deviceSettings(desktopPlaybackNetwork(a.server.url)).maxStreamingBitrate
            val own = playbackFactory(File(directory, "playback")).also { player = it }
            val profile = own.profile(settings).forDesktopPreferences(prefs, maxBitrate).forDesktopSubtitle(null)
            val answer = withTimeoutOrNull(4_000L) { playbackClient.prepareFor(a, item.id, profile, maxBitrate, PlaybackRequest()) }
            val found = ((answer as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision ?: return
            decision = found
            window?.let(own::attach)
            engine = own
            own.preferences(prefs)
            own.soundOutput { mutable.value.settings.soundOutput }
            own.open(a, found, 0.0, openingAudioIndex(found.mediaSource, java.util.Locale.getDefault().language), -1, settings.volume)
            while (true) {
                delay(200)
                val snap = own.snapshot()
                if (snap.ended || snap.error != null || snap.gaveUp || snap.lost || snap.exitRequested) return
                if (patience.givesWay(now(), (snap.positionSeconds * 1000).toLong().takeIf { snap.ready }, snap.paused)) return
                publish(g) { s -> s.copy(trailer = s.trailer?.copy(ready = snap.ready, paused = snap.paused)) }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { recordDesktopPlayerFailure("trailer", e) } catch (e: LinkageError) { recordDesktopPlayerFailure("trailer", e) }
        finally {
            withContext(NonCancellable) {
                updateState { s -> s.copy(trailer = s.trailer?.copy(ready = false)) }
                if (engine === player) engine = null
                runCatching { player?.close() }
                decision?.takeIf { it.method == PlayMethod.Transcode }?.playSessionId?.let { id -> runCatching { playbackClient.stopEncoding(a, id) } }
            }
        }
    }
    private suspend fun prepareOpening(g: Long, a: Account, item: MediaItem, start: Double, opens: DesktopOpening, before: (suspend () -> Unit)? = null) =
        prepareViewing(g, a, item, start, opens.choice?.audioIndex, opens.choice?.subtitleIndex, opens.sourceId,
            opens.choice?.audioPicked == true, opens.choice?.subtitlePicked == true, saved = opens.choice, before = before)

    /**
     * PLAY-65: what [item] opens with, checked against the files it has now: the viewer's choice, or for a resume with
     * several versions the one the server will pick, because each may have a place of its own. [pageTicks] is the place its
     * page showed; it stands when the version's can't be read.
     */
    private suspend fun opening(a: Account, item: MediaItem, pageTicks: Long, resumes: Boolean): DesktopOpening {
        val own = item.userData.playbackPositionTicks.coerceAtLeast(0)
        suspend fun ticks(version: String) = if (version == item.id || !resumes) own else
            PlayChoices.start(pageTicks, item.userData, versionPlace(a, version)).coerceAtLeast(0)
        val choice = choices.of(a, item.id)?.let { if (item.mediaSources.isEmpty()) it else PlayChoices.resolve(it, item.mediaSources) }
        if (choice != null) return DesktopOpening(choice, choice.sourceId, ticks(choice.sourceId))
        if (!resumes || PlayChoices.choosable(item.mediaSources).size < 2) return DesktopOpening(null, null, own)
        val version = opensWith(a, item) ?: return DesktopOpening(null, null, pageTicks.coerceAtLeast(0))
        return DesktopOpening(null, version, ticks(version))
    }

    /** With several versions the server picks by what this computer can play, so it is asked, as Play itself will ask. */
    private suspend fun opensWith(a: Account, item: MediaItem): String? = withTimeoutOrNull(2500L) {
        val prefs = mutable.value.settings.preferences()
        val maxBitrate = prefs.deviceSettings(desktopPlaybackNetwork(a.server.url)).maxStreamingBitrate
        val profile = try { playbackFactory(File(directory, "playback")).use { it.profile(mutable.value.settings) }.forDesktopPreferences(prefs, maxBitrate).forDesktopSubtitle(null) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { return@withTimeoutOrNull null } catch (_: LinkageError) { return@withTimeoutOrNull null }
        val answer = (playbackClient.prepareFor(a, item.id, profile, maxBitrate, PlaybackRequest()) as? ClientResult.Success)?.value
        (answer as? PlayOutcome.Play)?.decision?.mediaSourceId?.takeIf { id -> item.mediaSources.any { it.id == id } }
    }

    /** What the title plays when nothing was picked, worked out the way the player will: the server's own version and the series' last tracks. */
    internal suspend fun usualChoice(a: Account, item: MediaItem): PlayChoice? {
        val sources = PlayChoices.choosable(item.mediaSources)
        val source = (if (sources.size > 1) opensWith(a, item)?.let { id -> sources.firstOrNull { it.id == id } } else null) ?: sources.firstOrNull() ?: return null
        val usual = desktopUsual(source)
        val carried = if (item.type == "Episode" && item.seriesId != null) seriesCarry(a, item, source) else return usual
        return PlayChoices.of(source, carried.audioIndex ?: usual.audioIndex, carried.subtitleIndex ?: usual.subtitleIndex)
    }

    /** PLAY-31: the tracks last chosen in this series, for the file about to open. An optional read: without it the file's own stand. */
    private suspend fun seriesCarry(a: Account, item: MediaItem, target: MediaSourceInfo): TrackCarry.Choice = try {
        withTimeoutOrNull(1250L) {
            val lang = java.util.Locale.getDefault().language
            val config = async { (UserConfigurationClient(http, identity).configuration(a) as? ClientResult.Success)?.value }
            val recent = (extras.recentlyPlayedEpisodes(a, requireNotNull(item.seriesId)) as? ClientResult.Success)?.value.orEmpty()
            val sources = TrackCarry.sources(recent, item.id).map { it.mediaSources.first() }
            val rules = config.await()
            TrackCarry.choose(sources, target, openingAudioIndex(target, lang), openingSubtitleIndex(target, lang, null),
                rules?.rememberAudioSelections ?: true, rules?.rememberSubtitleSelections ?: true,
                rules?.let { TrackCarry.SubtitleRules(it.subtitleMode, it.subtitleLanguage) })
        } ?: TrackCarry.Choice()
    } catch (e: CancellationException) { throw e } catch (_: Exception) { TrackCarry.Choice() }

    fun tuneChannel(channel: LiveChannel) {
        if (!liveTv.state.value.actionsAvailable(System.currentTimeMillis()) || channel.id !in liveTv.state.value.channels.map { it.id }) return
        watchLive(channel)
    }
    /** The channel a running recording is made from, when Play should ask where to start. */
    internal suspend fun recordingChannel(item: MediaItem): LiveChannel? =
        mutable.value.account?.takeUnless { together?.participating == true }?.let { LiveTvClient(http, identity).recordingChannel(it, item) }
    /** A channel the server has just named; whether this viewer may watch it is asked once more on the way. */
    internal fun watchLive(channel: LiveChannel) {
        val a = mutable.value.account ?: return
        if (!pins.admits(a.key) || pins.gated()) return
        page(DesktopRoute.Player, remember = true) { g ->
            finishViewing()
            val policy = attempt(g, a) { LiveTvClient(http, identity).policy(a) } ?: return@page
            if (!policy.access) { publish(g) { it.copy(error = tr("Live TV access is disabled for this viewer.")) }; return@page }
            val fresh = attempt(g, a) { LiveTvClient(http, identity).channel(a, channel.id) } ?: return@page
            prepareViewing(g, a, MediaItem(fresh.id, fresh.name, "TvChannel"), 0.0, liveChannel = fresh)
        }
    }
    private suspend fun prepareViewing(g: Long, a: Account, item: MediaItem, start: Double, audio: Int? = null, subtitle: Int? = null, sourceId: String? = null, audioChosen: Boolean = audio != null, subtitleChosen: Boolean = subtitle != null, subtitleCodec: String? = null, liveChannel: LiveChannel? = null, carry: DesktopViewingCarry? = null, local: DesktopLocalPlay? = null, saved: PlayChoice? = null, pick: TrackPick? = null, convert: Boolean = false, starting: StartTries = StartTries(),
        /** What comes between the server's answer and the first picture (PLAY-36). */
        before: (suspend () -> Unit)? = null) {
        music.beforeVideo() // MUS-04: a video start stops music, which resumes only by the viewer's Play.
        val early = earlyJump; earlyJump = 0.0
        if (liveChannel == null && change?.item != item.id) change = Change(item.id, false, item.runTimeTicks?.div(10_000_000.0)?.takeIf { it > 0 }, start)
        publish(g) { it.copy(detail = item, playback = null, opening = it.playback?.waiting, openingAt = null, openingWaited = starting.waited) }
        if (early != 0.0) seekBy(early)
        val player = try { playbackFactory(File(directory, "playback")) }
        catch (e: LinkageError) { recordDesktopPlayerFailure("factory", e); publish(g) { it.copy(error = tr("The desktop player is not installed correctly. Check libmpv and its native adapter.")) }; return }
        val prefs = mutable.value.settings.preferences()
        val maxBitrate = prefs.deviceSettings(desktopPlaybackNetwork(a.server.url), carry?.lowered?.estimate, carry?.qualityMbps).maxStreamingBitrate
        val profile = try { player.profile(mutable.value.settings).forDesktopPreferences(prefs, maxBitrate).forDesktopSubtitle(subtitleCodec) }
        catch (e: Throwable) {
            recordDesktopPlayerFailure("profile", e)
            runCatching { player.close() }
            if (e is CancellationException || e is VirtualMachineError) throw e
            publish(g) { it.copy(error = tr("The desktop player could not load its decoder capabilities. Check the installed libmpv build.")) }; return
        }
        // SET-34: what the viewer has the server convert although this computer could play it.
        val everything = prefs.tuning.convert == ConvertVideo.Everything
        val asOriginal = !convert && !everything && prefs.tuning.playOriginals
        val asStream = !convert && !everything
        val rejectedDecisions = mutableListOf<PlayDecision>()
        suspend fun discardPreparedPlayer() {
            runCatching { player.close() }
            withContext(NonCancellable) {
                rejectedDecisions.mapNotNull { it.ownedLiveStreamId }.distinct().forEach { id -> runCatching { playbackClient.closeLiveStream(a, id) } }
                rejectedDecisions.distinctBy { it.playSessionId }.filter { it.method == PlayMethod.Transcode && it.playSessionId != null }
                    .forEach { decision -> runCatching { playbackClient.stopEncoding(a, requireNotNull(decision.playSessionId)) } }
            }
        }
        // A bounded negotiation may open a server source. Capture its ownership before observing a
        // cancelled page job, then close it if this selection lost the race. Never discard an owned ID.
        suspend fun negotiate(call: suspend () -> ClientResult<PlayOutcome>): PlayOutcome? {
            try {
                val answer = withContext(NonCancellable) {
                    attempt(g, a, call).also { outcome ->
                        (outcome as? PlayOutcome.Play)?.decision?.let(rejectedDecisions::add)
                    }
                }
                currentCoroutineContext().ensureActive()
                return answer
            } catch (e: Throwable) { discardPreparedPlayer(); throw e }
        }
        // A download needs no negotiation: its decision is the file on this computer (OFF-05).
        var outcome = if (local != null) PlayOutcome.Play(local.decision) else negotiate { playbackClient.prepareFor(a, item.id, profile, maxBitrate,
            PlaybackRequest(startPosition = start.seconds, audioStreamIndex = audio, subtitleStreamIndex = subtitle, mediaSourceId = sourceId, enableDirectPlay = asOriginal, enableDirectStream = asStream, allowVideoStreamCopy = asStream)) }
        var negotiatedAudio = audio
        var negotiatedSubtitle = subtitle
        var carried = TrackCarry.Choice()
        if (outcome is PlayOutcome.Play && local == null && item.type == "Episode" && item.seriesId != null &&
            audio == null && subtitle == null && carry == null) {
            val target = outcome.decision.mediaSource
            try { carried = seriesCarry(a, item, target) } catch (e: CancellationException) { discardPreparedPlayer(); throw e }
            if (carried.changes) {
                negotiatedAudio = carried.audioIndex
                negotiatedSubtitle = carried.subtitleIndex
                outcome = negotiate { playbackClient.prepareFor(a, item.id, profile, maxBitrate,
                    PlaybackRequest(startPosition = start.seconds, audioStreamIndex = negotiatedAudio,
                        subtitleStreamIndex = negotiatedSubtitle, mediaSourceId = target.id, enableDirectPlay = asOriginal, enableDirectStream = asStream, allowVideoStreamCopy = asStream)) }
            }
        }
        if (outcome is PlayOutcome.Play && local == null) {
            val firstDecision = outcome.decision
            rejectedDecisions += firstDecision
            val firstStreams = firstDecision.mediaSource.mediaStreams
            val initialAudio = negotiatedAudio ?: openingAudioIndex(firstDecision.mediaSource, java.util.Locale.getDefault().language)
            val initialSubtitle = negotiatedSubtitle ?: StreamDefaults.choose(firstStreams, MediaStreamType.Subtitle, firstDecision.mediaSource.defaultSubtitleStreamIndex, java.util.Locale.getDefault().language)
            val selected = firstStreams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == initialSubtitle }
            if (selected != null) {
                val delivery = selected.deliveryUrl?.takeIf { it.isNotBlank() }
                val safeDelivery = delivery?.let { candidate ->
                    runCatching { PlayDecisions.isSameOrigin(a.server, PlayDecisions.resolve(a.server, candidate)) }.getOrDefault(false)
                } ?: false
                if (selected.requiresExternalSubtitleDelivery() && delivery != null && !safeDelivery) {
                    discardPreparedPlayer()
                    publish(g) { it.copy(error = tr("The selected subtitle could not be loaded safely. Choose another subtitle or turn subtitles off.")) }
                    return
                }

                val bitmapFormat = desktopBitmapSubtitleFormat(selected.codec)
                    ?.takeIf { !selected.isExternal && selected.deliveryMethod != SubtitleDeliveryMethod.Embed }
                val needsExternalRetry = selected.requiresExternalSubtitleDelivery() && delivery == null
                val needsBitmapRetry = bitmapFormat != null
                if (needsExternalRetry || needsBitmapRetry) {
                    val retryProfile = if (needsBitmapRetry) profile.forDesktopSubtitle(selected.codec) else profile.forDesktopSubtitle(null)
                    outcome = negotiate {
                        playbackClient.prepareFor(a, item.id, retryProfile, maxBitrate,
                            PlaybackRequest(startPosition = start.seconds, audioStreamIndex = initialAudio,
                                subtitleStreamIndex = initialSubtitle, mediaSourceId = firstDecision.mediaSourceId, enableDirectPlay = asOriginal, enableDirectStream = asStream, allowVideoStreamCopy = asStream))
                    }
                    val retryDecision = (outcome as? PlayOutcome.Play)?.decision
                    if (retryDecision != null) rejectedDecisions += retryDecision
                    val retriedSubtitle = retryDecision?.mediaSource?.mediaStreams?.firstOrNull {
                        it.type == MediaStreamType.Subtitle && it.index == initialSubtitle
                    }
                    val retryUrl = retriedSubtitle?.deliveryUrl?.takeIf { it.isNotBlank() }
                    val retryUrlIsSafe = retryUrl?.let { candidate ->
                        runCatching { PlayDecisions.isSameOrigin(a.server, PlayDecisions.resolve(a.server, candidate)) }.getOrDefault(false)
                    } ?: false
                    val bitmapReady = retriedSubtitle != null &&
                        desktopBitmapSubtitleFormat(retriedSubtitle.codec) == bitmapFormat &&
                        !retriedSubtitle.isExternal && retriedSubtitle.deliveryMethod == SubtitleDeliveryMethod.Embed
                    val externalReady = retriedSubtitle?.requiresExternalSubtitleDelivery() == true && retryUrlIsSafe
                    if (outcome == null) {
                        discardPreparedPlayer()
                        return
                    }
                    if (outcome !is PlayOutcome.Play || (needsBitmapRetry && !bitmapReady) || (needsExternalRetry && !externalReady)) {
                        discardPreparedPlayer()
                        val message = (outcome as? PlayOutcome.Unplayable)?.message
                            ?: if (needsBitmapRetry)
                                tr("The server could not prepare the selected bitmap subtitle for this player. Choose another subtitle or turn subtitles off.")
                            else tr("The server did not provide a safe URL for the selected text subtitle. Choose another subtitle or turn subtitles off.")
                        publish(g) { it.copy(playback = null, error = message) }
                        return
                    }
                    negotiatedAudio = initialAudio
                    negotiatedSubtitle = initialSubtitle
                }
            }
        }
        if (outcome !is PlayOutcome.Play) {
            discardPreparedPlayer()
            if (outcome is PlayOutcome.Unplayable) publish(g) { it.copy(error = outcome.message) }
            return
        }
        informationOpen = false
        val decision = outcome.decision
        // A subtitle retry may allocate a different owned live source. Release superseded
        // ownership before adoption, while preserving identities shared with the final decision.
        var supersededClean = true
        try {
            withContext(NonCancellable) {
                rejectedDecisions.mapNotNull { it.ownedLiveStreamId }.distinct()
                    .filter { it != decision.ownedLiveStreamId }
                    .forEach { id -> if (runCatching { playbackClient.closeLiveStream(a, id) }.getOrNull() !is ClientResult.Success) supersededClean = false }
                rejectedDecisions.distinctBy { it.playSessionId }
                    .filter { it.method == PlayMethod.Transcode && it.playSessionId != null && it.playSessionId != decision.playSessionId }
                    .forEach { old -> if (runCatching { playbackClient.stopEncoding(a, requireNotNull(old.playSessionId)) }.getOrNull() !is ClientResult.Success) supersededClean = false }
                if (supersededClean) {
                    rejectedDecisions.clear()
                    rejectedDecisions += decision
                }
            }
            currentCoroutineContext().ensureActive()
        } catch (e: Throwable) { discardPreparedPlayer(); throw e }
        if (!supersededClean) {
            discardPreparedPlayer()
            // Not shown: event log.
            events.log("playback superseded-source cleanup=failed")
            publish(g) { it.copy(error = tr("The previous live source could not be released. Playback did not start. Check the server connection before tuning again.")) }
            return
        }
        val streams = decision.mediaSource.mediaStreams
        val ai = negotiatedAudio ?: openingAudioIndex(decision.mediaSource, java.util.Locale.getDefault().language)
        val si = negotiatedSubtitle ?: StreamDefaults.choose(streams, MediaStreamType.Subtitle, decision.mediaSource.defaultSubtitleStreamIndex, java.util.Locale.getDefault().language)
        try { before?.invoke() } catch (e: Throwable) { discardPreparedPlayer(); throw e }
        window?.let(player::attach)
        engine = player
        val v = Viewing(a, item, decision, player, audioChosen = audioChosen || carried.audioIndex != null,
            subtitleChosen = subtitleChosen || (carried.subtitleIndex != null && !carried.subtitleComputed), local = local, keeper = if (local != null || liveChannel != null || decision.isLive || item.type == "TvChannel") null else stopKeeper(a, item, decision.mediaSource.runTimeTicks ?: item.runTimeTicks), startMs = (start * 1000).toLong(), asked = Asked(profile, maxBitrate, asOriginal, asStream),
            pictureWatch = carry?.pictureWatch ?: DesktopPictureWatch(), saved = saved, pick = pick, starting = starting, converted = convert || decision.method == PlayMethod.Transcode)
        val zoom = (carry?.zoom ?: DesktopPictureZoom()).copy(zoomable = desktopPictureZoomable(decision, si))
        viewing = v
        // Not shown: device name for ConversionNotice.
        val notice = if (mutable.value.settings.conversionNotice) ConversionNotice.of(decision, si, "this computer", prefs.tuning) else null
        val speed = carry?.speed ?: desktopOpeningSpeed(prefs, streams.firstOrNull { it.type == MediaStreamType.Audio && it.index == ai }?.codec, decision.method, liveChannel != null || decision.isLive, together?.sync?.participating == true)
        publish(g) { it.copy(playback = DesktopPlaybackState(item, decision, notice, streams.filter { t -> t.type == MediaStreamType.Audio }, streams.filter { t -> t.type == MediaStreamType.Subtitle }, ai, si, positionSeconds = change?.takeIf { h -> h.item == item.id && h.jumped }?.place ?: start, durationSeconds = (item.runTimeTicks ?: 0).toDouble() / 10_000_000, liveChannel = liveChannel,
            muted = carry?.muted == true, paused = carry?.paused == true,
            extras = DesktopPlayerExtras(audioDelayMs = carry?.audioDelayMs ?: 0, qualityMbps = carry?.qualityMbps, speed = speed, subtitleDelayMs = carry?.subtitleDelayMs ?: 0, autoSkipped = carry?.autoSkipped.orEmpty(), lowered = carry?.lowered, creditsCancelled = carry?.nextCancelled == true, nextPutAway = carry?.nextPutAway == true), zoom = zoom,
            note = takeCarriedReportError()?.let { t -> DesktopPlayerNote(t) }), error = null) }
        seekTarget = null; pausedLivePosition = null
        try {
            viewingMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (viewing !== v) return
                player.informationQuality(carry?.qualityMbps ?: mutable.value.settings.bitrateMbps)
                player.preferences(prefs)
                player.soundOutput { mutable.value.settings.soundOutput }
                // Only a plain converted stream has to begin where the server was told; anything else opens where the viewer has gone meanwhile.
                val from = change?.takeIf { it.item == item.id && it.jumped && (decision.method != PlayMethod.Transcode || listsPieces(decision)) }?.place ?: start
                player.open(a, decision, from, ai, si, mutable.value.settings.volume)
                val held = change; change = null
                if (held?.item == item.id && held.jumped && held.place != from) player.seek(held.place)
                if ((held?.takeIf { it.item == item.id }?.paused ?: carry?.paused) == true) player.togglePause()
                if (carry?.muted == true) { player.mute(true); v.muted = true }
                carry?.audioDelayMs?.takeIf { it != 0 }?.let(player::audioDelay)
                if (speed != 1f && !player.speed(speed)) updateExtras { it.copy(speed = 1f) }
                carry?.subtitleDelayMs?.takeIf { it != 0 }?.let(player::subtitleDelay)
            }
            currentCoroutineContext().ensureActive()
        }
        catch (e: Throwable) {
            if (e is CancellationException) {
                withContext(NonCancellable) { finishViewing() }
                throw e
            }
            if (e is VirtualMachineError || e is ThreadDeath) throw e
            recordDesktopPlayerFailure("open", e)
            runCatching { player.close() }
            withContext(NonCancellable) { releaseEncoding(v) }
            v.stopped = true
            if (viewing === v) viewing = null
            if (engine === player) engine = null
            publish(g) { it.copy(error = tr("The video player could not start. Check that the matching libmpv and native surface adapter are installed.")) }
            return
        }
        reportJob = scope.launch {
            try {
                var elapsed = 0
                var start = DesktopStartWait(); var subtitleMissed = false
                val patience = if (local != null || liveChannel != null || decision.isLive || decision.method == PlayMethod.Transcode || convert) null
                    else StartPatience(decision.mediaSource.bitrate?.toLong(), starting.stuckSeconds)
                var second = System.nanoTime(); var came = 0L; var answered = false
                val network = DesktopNetworkQuality(PlaybackInformation.streamBitrate(decision), carry?.lowered != null)
                while (isActive && viewing === v && !v.closing && !v.stopped) {
                    if (v.startAttempted) delay(500) else { delay(PLAYED_SAMPLE_MS); v.look(player.snapshot()); delay(PLAYED_SAMPLE_MS) }
                    if (v.closing || viewing !== v) break
                    val snap = player.snapshot()
                    v.look(snap)
                    v.lost?.let { lost ->
                        val refusal = lost.refusal
                        // Not shown: event log.
                        if (refusal != null) { v.playbackFailed = true; events.log("playback reconnect item=${v.item.id} result=over"); updateState { it.copy(error = refusal) } }
                        else if (snap.exitRequested) stopPlayback()
                        else if (!lost.opened) {
                            start = DesktopStartWait()
                            sleepTick(v, ended = false, paused = lost.paused)
                        }
                    }
                    if (v.lost?.refusal != null || v.lost != null && snap.exitRequested) break
                    if (v.lost?.opened == false) { reachText(v)?.let { say -> updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(waiting = say)) else s } }; continue }
                    // A first picture that stands there for want of more isn't a film that plays.
                    val stands = snap.ready && snap.buffering && !snap.paused && !v.startAttempted && v.lost == null
                    val opening = patience != null && (!snap.ready || stands) && !v.startAttempted && v.lost == null
                    if (opening && System.nanoTime() - second >= 1_000_000_000) {
                        val bytes = snap.cameBytes; val first = !answered && snap.heard != false
                        second = System.nanoTime()
                        if (first) { answered = true; patience!!.heard() }
                        else if (!snap.gaveUp && patience!!.second(answered, snap.durationSeconds > 0, (snap.bufferedSeconds ?: 0.0) < v.startMs / 1000.0 + 10, bytes?.minus(came)) == StartPatience.Next.Convert &&
                            startAgain(v, snap, StartTries.End.Slow)) break
                        came = bytes ?: 0
                    }
                    val wait = start.poll(snap.ready && !(stands && opening), snap.heard != false, v.startAttempted, snap.gaveUp, patient = opening)
                    if (!v.startAttempted && (snap.lost || wait.stop != null) && startAgain(v, snap, when {
                            snap.lineBroke && (snap.cameBytes ?: 1) == 0L && (snap.lost || snap.gaveUp) && stillThere(v.account.server) -> StartTries.End.Cut
                            snap.lost || snap.gaveUp && !snap.refused && (snap.cameBytes ?: 1) == 0L -> StartTries.End.Silent
                            snap.gaveUp -> StartTries.End.Broke
                            snap.heard == false -> StartTries.End.Silent
                            else -> StartTries.End.Slow
                        })) break
                    // Before it has played there is nothing to go on with: the title didn't start, and says so.
                    if (snap.lost || v.startAttempted && wait.stop != null) {
                        if (loseConnection(v, snap)) continue
                        // Not shown: event log.
                        v.playbackFailed = true; events.log("playback stopped-loading item=${v.item.id}"); updateState { it.copy(error = STOPPED_LOADING) }; break
                    }
                    if (snap.ready) v.lost?.let { lost ->
                        v.lost = null
                        if (lost.paused != snap.paused) player.togglePause()
                        if (kotlin.math.abs(lost.place - snap.positionSeconds) > 2) player.seek(lost.place)
                        // Not shown: event log.
                        events.log("playback reconnect item=${v.item.id} result=back position=${lost.place.toLong()}")
                    }
                    if (v.tries > 0) {
                        v.again = v.again.next((snap.positionSeconds * 1000).toLong(), snap.ready && !snap.paused && !snap.buffering)
                        if (v.again.played) { v.tries = 0; v.breaks = 0 }
                    }
                    updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(positionSeconds = if (v.lost != null) s.playback.positionSeconds else snap.place(s.playback.positionSeconds), durationSeconds = snap.durationSeconds.takeIf { it > 0 } ?: s.playback.durationSeconds,
                        loadedSeconds = snap.bufferedSeconds ?: 0.0, paused = v.lost?.paused ?: snap.paused, ready = snap.ready && !stands, buffering = snap.buffering, liveWindow = snap.liveWindow, bufferExpired = snap.liveWindow?.pausedPositionExpired(pausedLivePosition) == true, received = snap.received)) else s }
                    // Not shown: event log.
                    if (snap.error != null && !snap.ended) { v.playbackFailed = true; events.log("playback error item=${v.item.id}"); updateState { it.copy(error = snap.error) }; break }
                    if (wait.stop != null) { updateState { it.copy(error = wait.stop) }; break }
                    if (lowersQuality(v, snap, network)) break
                    val waits = v.lost != null || v.startAttempted && snap.buffering && snap.unreachable || wait.say != null
                    if (!waits) { v.looking?.cancel(); v.looking = null; v.reach = null }
                    val say = if (!waits) null else reachText(v) ?: wait.say ?: RECONNECTING
                    if (viewing === v && mutable.value.playback?.waiting != say) updateState { s -> s.copy(playback = s.playback?.copy(waiting = say)) }
                    if (snap.ready && v.clock.played && !v.startAttempted) v.reports.withLock {
                        if (!v.closing && !v.startAttempted) {
                            val p = mutable.value.playback
                            if (p != null && viewing === v) {
                                val observed = v.engine.snapshot()
                                v.startAttempted = true
                                val report = PlaybackReports(v.decision).progress(observed.positionSeconds.seconds, observed.paused,
                                    p.audioIndex.takeIf { v.audioChosen }, p.subtitleIndex.takeIf { v.subtitleChosen })
                                when (val sent = if (v.local != null) ClientResult.Success(Unit) else v.keeper?.start { playbackClient.reportStart(a, report) } ?: playbackClient.reportStart(a, report)) {
                                    // Not shown: event log.
                                    is ClientResult.Failure -> { events.log("playback start item=${v.item.id} report=failed:${sent.error.kind}") }
                                    // Not shown: event log.
                                    is ClientResult.Success -> { v.startReported = true; events.log("playback start item=${v.item.id} method=${v.decision.method} report=ok") }
                                }
                            }
                        }
                    }
                    if (snap.ready && !snap.subtitleLoading && v.pick?.let { kotlin.math.abs(snap.positionSeconds - it.at) >= 1 } == true) keepPick(v, snap.subtitleArrived)
                    if (snap.ready && !snap.subtitleArrived && !subtitleMissed) say(
                        if (v.local != null) tr("These subtitles didn't arrive from this download. You can choose others.")
                        else tr("These subtitles didn't arrive from the server. You can choose others.")
                    )
                    subtitleMissed = snap.ready && !snap.subtitleArrived
                    elapsed++
                    // On its own: a server that is silent for half a minute must not stop the clock on the screen.
                    if (v.startAttempted && elapsed % 10 == 0 && v.progressing?.isActive != true) v.progressing = scope.launch { sendProgress(v) }
                    // Until it plays nothing is reported, and the server ends a conversion it hasn't heard about for a minute.
                    if (!v.startAttempted && v.local == null && v.decision.method == PlayMethod.Transcode && elapsed % 20 == 0) v.decision.playSessionId?.let { playbackClient.keepEncoding(a, it) }
                    if (snap.exitRequested) { stopPlayback(); break }
                    sleepTick(v, snap.ended, snap.paused)
                    if (!snap.ended && !mutable.value.sleep.asleep) extrasTick(v, snap)
                    if (snap.ended && !informationOpen) {
                        if (liveChannel != null || v.decision.isLive) {
                            updateState { it.copy(error = tr("The live stream ended. Return to Live TV and tune again.")) }
                            scope.launch { finishViewing() }
                        } else if (PlaybackStops.endedEarly(v.startAttempted || v.clock.played, v.startMs * 10_000, v.decision.mediaSource.runTimeTicks ?: v.item.runTimeTicks)) endedEarly(v, snap)
                        else onPhysicalEnd(v, snap)
                        break
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (viewing === v && !v.ended) {
                    // Not shown: event log.
                    events.log("playback loop-failed item=${v.item.id} type=${e.javaClass.simpleName}")
                    updateState { it.copy(error = tr("Playback stopped unexpectedly. Try again, or go back.")) }
                }
            } finally { v.reportEnded = true }
        }
        v.pictureJob = scope.launch { watchPicture(v, player) }
        if (liveChannel == null && !decision.isLive && local == null) scope.launch {
            val loaded = extrasLoader.load(a, item, decision.mediaSourceId)
            if (viewing === v) updateExtras { it.copy(chapters = loaded.chapters, trickplay = loaded.trickplay, segments = loaded.segments) }
        }
        if (catalogSession.queue.any { it.id == item.id }) {
            catalogSession.queueAt = listPlace(catalogSession.queue.map(MediaItem::id), catalogSession.queueAt, item.id)
            publish(g) { it.copy(playback = it.playback?.copy(nextEpisode = desktopQueueNext(catalogSession.queue, item, catalogSession.queueAt))) }
            listCut()
        } else if (item.type == "Episode" && item.seriesId != null) {
            // A local viewing never asks the server: the next downloaded episode, by the downloads' own order.
            val next = if (local != null) offline.localNext(a, local, serverAnswered = false, serverNext = null) else attempt(g, a) { extras.nextEpisode(a, item) }
            publish(g) { it.copy(playback = it.playback?.copy(nextEpisode = next)) }
        }
    }
    /** More of the list being played has been read: the title on screen may have one after it now. */
    internal fun listGrew(queue: List<MediaItem>) {
        catalogSession.queue = queue
        updateState { s ->
            val p = s.playback ?: return@updateState s
            val next = p.nextEpisode ?: desktopQueueNext(queue, p.item, catalogSession.queueAt)
            s.copy(playback = p.copy(nextEpisode = next, end = p.end?.let { if (it.next == null) it.copy(next = next) else it }))
        }
    }
    /** Said once, on the last title there is. */
    internal fun listCut() {
        val p = mutable.value.playback ?: return
        if (!catalogSession.queueCut || desktopQueueNext(catalogSession.queue, p.item, catalogSession.queueAt) != null) return
        catalogSession.queueCut = false
        say(tr("Couldn't reach the server to play the rest of this list."))
    }
    private fun sleepTick(v: Viewing, ended: Boolean, paused: Boolean) {
        val timer = mutable.value.sleep
        if (!timer.due(System.nanoTime() / 1_000_000, ended)) return
        if (!ended && !paused) playerToggle()
        updateState { if (it.sleep == timer) it.copy(sleep = timer.fire(v.item.id)) else it }
    }
    /**
     * PLAY-66: what was loaded has played and no more comes. That isn't the end of the viewing: the same file with the same
     * tracks is asked for again at this place until the server answers. False when it is over instead.
     */
    private fun loseConnection(v: Viewing, snap: EngineSnapshot): Boolean {
        if (v.asked == null || v.local != null || ++v.breaks > PlaybackReconnect.STREAM_BREAKS) return false
        val first = reconnectWaitMs(v.tries, v.startAttempted, v.decision.isLive || v.item.type == "TvChannel") ?: return false
        val known = mutable.value.playback ?: return false
        // The player pauses at what it takes for the end, so the last look before it says whether the viewer had paused.
        val lost = v.lost ?: Lost(snap.place(known.positionSeconds), known.paused)
        lost.opened = false
        v.lost = lost
        // Not shown: event log.
        events.log("playback reconnect item=${v.item.id} position=${lost.place.toLong()} break=${v.breaks}")
        updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(positionSeconds = lost.place, paused = lost.paused, ready = false, buffering = false, waiting = RECONNECTING)) else s }
        v.reconnecting = scope.launch {
            var wait: Long? = first
            while (true) {
                // Also where a seek meanwhile went: the app may be closed before the server is back.
                v.reports.withLock { v.keeper?.write((lost.place * 10_000_000).toLong()) }
                delay(wait ?: run {
                    val reach = v.reach ?: look(v.account.server)
                    lost.refusal = playbackReachText(reach, failed = true, played = true, watching = true, THIS_COMPUTER, v.account.server.name) ?: STOPPED_LOADING; return@launch
                })
                v.tries++
                val asked = System.nanoTime()
                if (askAgain(v, lost)) return@launch
                // A try that was long in failing has done some of the waiting already.
                wait = reconnectWaitMs(v.tries, true, false)?.let { (it - (System.nanoTime() - asked) / 1_000_000).coerceAtLeast(0) }
            }
        }
        return true
    }
    /** One try. True when there is nothing left to try: it plays again, or [Lost.refusal] says why not. */
    private suspend fun askAgain(v: Viewing, lost: Lost): Boolean {
        val asked = v.asked ?: return true
        val p = mutable.value.playback ?: return true
        val codec = p.subtitleTracks.firstOrNull { it.index == p.subtitleIndex }?.codec
        val answer = withTimeoutOrNull(RECONNECT_ANSWER_MS) {
            playbackClient.prepareFor(v.account, v.item.id, asked.profile.forDesktopSubtitle(codec), asked.maxBitrate,
                PlaybackRequest(startPosition = lost.place.seconds, audioStreamIndex = p.audioIndex.takeIf { it >= 0 }, subtitleStreamIndex = p.subtitleIndex, mediaSourceId = v.decision.mediaSourceId,
                    enableDirectPlay = asked.asOriginal, enableDirectStream = asked.asStream, allowVideoStreamCopy = asked.asStream))
        }
        val decision = when (answer) {
            null -> return false
            is ClientResult.Failure -> {
                if (PlaybackReconnect.unanswered(answer.error.kind == ErrorKind.NETWORK, answer.error.status)) return false
                lost.refusal = answer.error.message
                return true
            }
            is ClientResult.Success -> when (val outcome = answer.value) {
                is PlayOutcome.Play -> outcome.decision
                is PlayOutcome.Unplayable -> { lost.refusal = outcome.message; return true }
            }
        }
        withContext(NonCancellable) {
            val before = v.decision
            if (v.closing || viewing !== v) return@withContext
            v.reports.withLock { v.decision = decision }
            if (before.method == PlayMethod.Transcode) before.playSessionId?.let { runCatching { playbackClient.stopEncoding(v.account, it) } }
            if (v.closing) return@withContext
            v.again = PlayedClock()
            try {
                v.engine.reopen(v.account, decision, lost.place, p.audioIndex, p.subtitleIndex, lost.paused)
                updateState { s -> if (viewing === v) s.copy(playback = s.playback?.let { it.copy(decision = decision, ownSubtitles = it.ownSubtitles.takeIf { streamOffset(decision, lost.place) == 0.0 }) }) else s }
                lost.opened = true
            } catch (e: Exception) {
                recordDesktopPlayerFailure("reopen", e)
                lost.refusal = STOPPED_LOADING
            }
        }
        return true
    }
    /** PLAY-66: which of the three it is, once a small question to the server has shown it. It is asked again as long as the wait lasts. */
    private fun reachText(v: Viewing): String? {
        if (v.local != null) return null
        if (v.looking?.isActive != true) v.looking = scope.launch {
            var looks = 0; val since = System.nanoTime()
            while (true) {
                val now = look(v.account.server); looks++
                v.reach = now
                delay(PlaybackReconnect.lookMs(looks, (System.nanoTime() - since) / 1_000_000, now != ServerReach.NoNetwork) ?: break)
            }
        }
        return v.reach?.let { playbackReachText(it, failed = false, played = v.startAttempted, watching = true, THIS_COMPUTER, v.account.server.name) }
    }
    /** A title that failed for want of the server says so and goes on by itself when the server is back, for half an hour. */
    private suspend fun watchFailure() = state.map { it.route == DesktopRoute.Player && it.error != null && !it.busy }.distinctUntilChanged().collectLatest { failed ->
        val s = mutable.value; val a = s.account
        if (!failed || a == null || viewing?.local != null || s.playback?.liveChannel != null) return@collectLatest
        val played = viewing?.startAttempted == true
        var looks = 0; val since = System.nanoTime()
        while (true) {
            val now = look(a.server); looks++
            // The server was there all along: then it is about the title, and that has been said.
            if (looks == 1 && !now.lost) return@collectLatest
            // Not shown: event log.
            if (!now.lost) { events.log("playback server-back"); offline.engine.syncSoon(); retryPlayback(); return@collectLatest }
            val next = PlaybackReconnect.lookMs(looks, (System.nanoTime() - since) / 1_000_000, now != ServerReach.NoNetwork)
            playbackReachText(now, failed = true, played = played, watching = next != null, THIS_COMPUTER, a.server.name)
                ?.let { text -> updateState { if (it.route == DesktopRoute.Player && it.error != null) it.copy(error = text) else it } }
            delay(next ?: return@collectLatest)
        }
    }
    /** HOME-09: why Home can't be read, once that is known. */
    internal suspend fun explainHome(a: Account) {
        val reach = look(a.server)
        updateState { s ->
            if (s.route != DesktopRoute.Home || s.account?.key != a.key || s.catalog.homeNotice == null) s
            else s.copy(catalog = s.catalog.copy(homeNotice = homeNotice(true, null, s.homeRows.isNotEmpty(), offline.state.value.hasReady, a.server.name, reach, THIS_COMPUTER).text ?: s.catalog.homeNotice))
        }
    }
    internal fun note(text: String) = say(text)
    /** This time of playing a film, until it closes. */
    internal fun viewingToken(): Any? = viewing?.takeIf { !it.closing && !it.stopped }
    private fun say(text: String) = updateState { s -> s.copy(playback = s.playback?.copy(note = DesktopPlayerNote(text))) }
    private fun Viewing.look(snap: EngineSnapshot) {
        if (!startAttempted) clock = clock.next((snap.positionSeconds * 1000).toLong(), snap.ready && !snap.paused && !snap.ended)
    }
    private suspend fun sendProgress(v: Viewing) = v.reports.withLock {
        if (!v.startAttempted || v.stopped || v.closing || viewing !== v) return@withLock
        if (v.lost != null) return@withLock
        val p = mutable.value.playback ?: return@withLock
        v.local?.let { local -> runCatching { v.engine.snapshot() }.getOrNull()?.let { offline.localProgress(local, it.place(p.positionSeconds)) }; return@withLock }
        val observed = runCatching { v.engine.snapshot() }.getOrElse {
            // Not shown: event log.
            events.log("playback progress item=${v.item.id} read=failed") // the report loop says so if the player is really gone
            return@withLock
        }
        val info = PlaybackReports(v.decision).progress(observed.place(p.positionSeconds).seconds, observed.paused,
            p.audioIndex.takeIf { v.audioChosen }, p.subtitleIndex.takeIf { v.subtitleChosen }).copy(isMuted = v.muted)
        val r = v.keeper?.progress(info.positionTicks, info.isPaused) { playbackClient.reportProgress(v.account, info) } ?: playbackClient.reportProgress(v.account, info)
        // A report that got lost is nothing the viewer can act on: the next one says where they are now, and Stop is tried twice.
        // Not shown: event log.
        if (r is ClientResult.Failure) events.log("playback progress item=${v.item.id} report=failed:${r.error.kind}")
    }
    fun fullscreen(enabled: Boolean) { engine?.fullscreen(enabled) }
    /** SET-20, read while the film really runs. */
    internal fun filmFrameRate(): Float? = engine?.let { if (it.picturePlaying() == null) null else it.frameRate() }
    /** The viewing whose picture is on this screen; the next episode is another one. */
    internal fun filmOnScreen(): Any? = viewing?.takeIf { it.lost == null }
    /** The pause is ours and nobody has said anything about playing since. */
    @Volatile private var waitsForScreen = false
    /** The film waits while the screen changes and for the second a television takes to show a picture again. In a group nobody waits for one screen. */
    internal suspend fun whileScreenChanges(change: () -> Unit) {
        val waits = engine?.takeIf { together?.participating != true && it.picturePlaying() != null }
        if (waits != null) { waitsForScreen = true; waits.togglePause() }
        try { change(); if (waits != null) delay(1_500) }
        finally {
            val ours = waitsForScreen; waitsForScreen = false
            if (ours && waits === engine && viewing?.closing != true && runCatching { waits?.snapshot()?.paused }.getOrNull() == true) runCatching { waits?.togglePause() }
        }
    }
    /** Width over height of what the viewer sees: the picture, without the black bars it is zoomed past. Null until there is one. */
    fun filmAspect(): Float? {
        val frame = engine?.pictureAspect() ?: return null
        val zoom = mutable.value.playback?.zoom ?: return frame
        return zoom.band?.takeIf { zoom.zoomed }?.aspect(frame) ?: frame
    }
    /** When the picture last started a zoom in or out: samples wait it out, so mpv's writes for the motion never queue behind a frame copy. */
    @Volatile private var pictureMovedAt = 0L
    private val PICTURE_POLL_MS = 100L
    private val pictureSettleNanos = (PICTURE_ZOOM_MILLIS + 250) * 1_000_000L
    private fun updateZoom(v: Viewing, change: (DesktopPictureZoom) -> DesktopPictureZoom) = updateState { s ->
        val p = s.playback
        if (viewing !== v || p == null) s else {
            val next = change(p.zoom)
            if (next.zoomed != p.zoom.zoomed) pictureMovedAt = System.nanoTime()
            if (next == p.zoom) s else s.copy(playback = p.copy(zoom = next))
        }
    }
    /** PLAY-63's control: "Whole frame" / "Zoom to picture". The viewer's choice holds for the rest of this viewing. */
    fun togglePictureZoom() {
        val v = viewing ?: return
        if (v.closing || v.stopped || mutable.value.playback?.zoom?.offered != true) return
        updateZoom(v) { it.toggle() }
        // Not shown: event log.
        events.log("playback picture-zoom chosen=${mutable.value.playback?.zoom?.chosen}")
    }
    /** The page's 450 ms motion, frame by frame. */
    fun pictureZoom(band: PictureBand?, progress: Float, zoomed: Boolean) { engine?.pictureZoom(band, progress, zoomed) }
    /**
     * PLAY-63: while the picture plays, a 72-px-wide grey copy every 0.5 s of playback (2 s once settled) feeds the
     * band watch, which decides the zoom until the viewer chooses. One job per viewing: it waits while burned-in
     * subtitles make the picture ineligible, and ends on the viewer's choice, the fifth unreadable copy in a row (kept
     * across reopens), or the end of the viewing. The engine is asked right before each copy whether the picture is
     * playing; copies are paced on the playback clock (so 2x speed samples twice as often in wall time), a seek
     * starts the pacing over, and a position that hasn't moved (a stalled stream) is never copied twice.
     */
    private suspend fun watchPicture(v: Viewing, player: DesktopPlaybackEngine) {
        val run = v.pictureWatch
        var logged: PictureBand? = null
        var timed = 0
        var due: Double? = null
        fun live(): Boolean = viewing === v && !v.closing && !v.stopped && !v.playbackFailed && !v.reportEnded && !run.disabled &&
            mutable.value.playback?.zoom?.chosen == null
        while (currentCoroutineContext().isActive && live()) {
            delay(PICTURE_POLL_MS)
            if (!live()) break
            val p = mutable.value.playback ?: continue
            if (!p.zoom.zoomable || !p.ready || p.end != null) continue
            if (System.nanoTime() - pictureMovedAt < pictureSettleNanos) continue
            val position = player.picturePlaying() ?: continue
            val last = run.lastPosition
            if (last != null && kotlin.math.abs(last - position) < 0.001) continue
            // Not yet due on the playback clock, unless the position jumped (a seek) and the pacing starts over.
            val jumped = last != null && (position < last || position > last + 10.0)
            if (!jumped && due != null && position < due) continue
            val aspect = player.pictureAspect() ?: continue
            updateZoom(v) { run.restart(aspect, it) }
            val watch = run.watch ?: continue
            if (!watch.applies) continue
            val started = System.nanoTime()
            val frame = player.pictureSample(PictureBandRules.SAMPLE_WIDTH, PictureBandRules.sampleHeight(aspect))
            val tookMs = (System.nanoTime() - started) / 1_000_000
            // The copy can take a while: the viewing may have ended, been replaced or been decided by the viewer since.
            currentCoroutineContext().ensureActive()
            if (!live() || mutable.value.playback?.zoom?.zoomable != true) continue
            run.lastPosition = position
            due = position + run.nextDelayMs() / 1000.0
            if (frame == null) {
                // Not shown: event log.
                if (++run.failures >= DesktopPictureWatch.MAX_FAILURES) { events.log("playback picture-band copies-failing"); break }
                continue
            }
            run.failures = 0
            val found = watch.offer(frame)
            if (timed < 3 || found != logged) {
                timed++
                // Not shown: event log.
                events.log("playback picture-band band=${found?.let { "%.3f-%.3f".format(it.top, it.bottom) }} samples=${watch.samples} copyMs=$tookMs position=${"%.1f".format(p.positionSeconds)}")
            }
            logged = found
            updateZoom(v) { it.decide(found) }
        }
    }
    fun videoViewport(topRatio: Double, bottomRatio: Double) { engine?.viewport(topRatio,bottomRatio) }
    fun subtitleLift(ratio: Double) { engine?.subtitleLift(ratio) }
    fun videoViewportReceipt(): String? = engine?.viewportReceipt()
    fun nativeTrackSelection(): DesktopSelectedTracks? = engine?.selectedTracks()
    fun pauseForBackground() {
        waitsForScreen = false
        val active = engine ?: return
        if (mutable.value.route == DesktopRoute.Player && runCatching { !active.snapshot().paused }.getOrDefault(false)) {
            runCatching { active.togglePause() }
            viewing?.let { v -> scope.launch { delay(100); if (viewing === v) sendProgress(v) } }
        }
    }
    @Volatile private var pausedLivePosition: Long? = null
    fun goLive() {
        val p = mutable.value.playback ?: return
        val w = runCatching { engine?.snapshot()?.liveWindow }.getOrNull() ?: return
        val edge = w.goLivePosition() ?: return
        engine?.seek((w.offsetMs + edge) / 1000.0)
        pausedLivePosition = null
        if (p.paused) runCatching { engine?.togglePause() }
    }
    fun playerToggle() {
        waitsForScreen = false
        val p = mutable.value.playback
        if (p?.liveChannel != null || p?.decision?.isLive == true) {
            val snap = runCatching { engine?.snapshot() }.getOrNull() ?: return
            val w = snap.liveWindow ?: return
            if (!w.canTimeShift) return
            if (snap.paused && w.pausedPositionExpired(pausedLivePosition)) { goLive(); return }
            pausedLivePosition = if (!snap.paused) (snap.positionSeconds * 1000).toLong() else null
        }
        change?.let { held -> if (together?.participating != true) held.paused = !(held.paused ?: held.wasPaused); return }
        if (viewing?.closing == true) return
        if (together?.transport(if (p?.paused == true) "play" else "pause") == true) return
        viewing?.lost?.let { lost ->
            lost.paused = !lost.paused
            updateState { s -> s.copy(playback = s.playback?.copy(paused = lost.paused)) }
            return
        }
        runCatching { engine?.togglePause() }; viewing?.let { v -> scope.launch { delay(100); if (viewing === v) sendProgress(v) } } }
    fun seek(seconds: Double) {
        if (!seconds.isFinite()) return
        change?.let { held ->
            if (together?.participating == true) return
            held.place = seconds.coerceAtLeast(0.0).let { if (held.duration != null) it.coerceAtMost(held.duration) else it }
            held.jumped = true
            updateState { s -> s.copy(playback = s.playback?.copy(positionSeconds = held.place), openingAt = held.place) }
            return
        }
        if (viewing?.closing == true) return
        val p = mutable.value.playback
        if (p?.liveChannel != null || p?.decision?.isLive == true) {
            val w = runCatching { engine?.snapshot()?.liveWindow }.getOrNull() ?: return
            val edge = w.goLivePosition() ?: return
            if (!w.canTimeShift || p.bufferExpired) return
            val target = (seconds * 1000).toLong().coerceIn(w.offsetMs, w.offsetMs + edge) / 1000.0
            engine?.seek(target)
            seekTarget = target; seekTargetAt = System.nanoTime()
            if (p.paused) pausedLivePosition = (target * 1000).toLong()
            return
        }
        val duration = mutable.value.playback?.durationSeconds?.takeIf { it > 0 }
        val target = seconds.coerceAtLeast(0.0).let { if (duration != null) it.coerceAtMost(duration) else it }
        if (together?.transport("seek", (target * 1000).toLong()) == true) return
        viewing?.lost.let { lost -> if (lost != null) lost.place = target else runCatching { engine?.seek(target) } }
        seekTarget = target; seekTargetAt = System.nanoTime()
        updateState { s -> s.copy(playback = s.playback?.copy(positionSeconds = target), openingAt = if (s.playback?.ready == false) target else s.openingAt) }
    }
    /** Relative seek for keys and the 10 s buttons. Repeats inside 1.5 s build on the last target, so the
     * 500 ms clock poll cannot swallow a second press (PLAY-07's intent, desktop's version). */
    fun seekBy(deltaSeconds: Double) {
        change?.let { seek(it.place + deltaSeconds); return }
        if (mutable.value.playback == null) { earlyJump += deltaSeconds; return }
        val recent = seekTarget?.takeIf { System.nanoTime() - seekTargetAt < 1_500_000_000L }
        seek((recent ?: mutable.value.playback?.positionSeconds ?: return) + deltaSeconds)
    }
    fun toggleMute() {
        val v = viewing ?: return
        if (v.closing || v.stopped) return
        val muted = !v.muted
        if (runCatching { v.engine.mute(muted) }.isFailure) return
        v.muted = muted
        updateState { s -> s.copy(playback = s.playback?.copy(muted = muted)) }
        scope.launch { if (viewing === v) sendProgress(v) }
    }
    /** Arrow-key volume: saved like the Settings volume, without leaving the player. Raising it unmutes. */
    fun changeVolume(delta: Int) {
        val settings = mutable.value.settings
        val volume = (settings.volume + delta).coerceIn(0, 100)
        val updated = settings.copy(volume = volume)
        updateState { it.copy(settings = updated) }
        engine?.let { e -> runCatching { e.volume(volume) } }
        if (delta > 0 && viewing?.muted == true) toggleMute()
        scope.launch { runCatching { settingsStore.write(mutable.value.settings) } }
    }
    fun sleepAfter(choice: SleepTimerChoice) = updateState {
        it.copy(sleep = it.sleep.choose(choice, System.nanoTime() / 1_000_000))
    }

    fun wakePlayer() = updateState { it.copy(sleep = it.sleep.wake()) }

    fun stepAudioDelay(direction: Int) {
        val p = mutable.value.playback ?: return
        val ms = if (direction == 0) 0 else SubtitleTiming.step(p.extras.audioDelayMs, direction)
        val e = engine ?: return
        if (runCatching { e.audioDelay(ms) }.isSuccess) updateExtras { it.copy(audioDelayMs = ms) }
    }

    /** PLAY-26: true once a title the connection can't carry has been asked for again at a rate it can. */
    private fun lowersQuality(v: Viewing, snap: EngineSnapshot, network: DesktopNetworkQuality): Boolean {
        val p = mutable.value.playback ?: return false
        val prefs = mutable.value.settings.preferences()
        val arrived = v.engine.arrived()
        if (arrived == null || !prefs.tuning.autoAdjustQuality || p.extras.qualityMbps != null || v.local != null || p.isLiveChannel || p.decision.isLive || together?.sync?.participating == true) return false
        val buffered = snap.bufferedSeconds
        if (!snap.ready || snap.paused || snap.ended || buffered == null || !v.startAttempted || v.lost != null || snap.unreachable) { network.interrupt(); return false }
        val on = desktopPlaybackNetwork(v.account.server.url)
        fun cap(estimate: Long?) = prefs.deviceSettings(on, estimate).maxStreamingBitrate
        val lowered = network.look(arrived, (buffered * 1000).toLong(), (snap.positionSeconds * 1000).toLong(), p.extras.speed, cap(p.extras.lowered?.estimate), System.nanoTime() / 1_000_000) { cap(it) } ?: return false
        // Not shown: event log.
        events.log("playback quality item=${v.item.id} lowered to=${cap(lowered.estimate)} measured=${lowered.estimate} stream=${lowered.streamBitrate}")
        val again = p.extras.carry(p.zoom, v.pictureWatch).copy(lowered = lowered, muted = p.muted)
        page(DesktopRoute.Player) { g ->
            finishViewing(LOWERING_QUALITY)
            prepareViewing(g, v.account, p.item, snap.positionSeconds, p.audioIndex.takeIf { it >= 0 }, p.subtitleIndex,
                p.decision.mediaSourceId, v.audioChosen, v.subtitleChosen, carry = again, saved = v.saved, pick = v.pick)
        }
        return true
    }
    /** What the quality choice says while automatic quality holds the title below the viewer's own limit. */
    internal fun loweredNotice(p: DesktopPlaybackState): String? = p.extras.lowered?.let { l ->
        val prefs = mutable.value.settings.preferences(); val on = desktopPlaybackNetwork(mutable.value.account?.server?.url ?: return null)
        PlaybackQualityPresentation.reductionNotice(p.extras.qualityMbps, prefs.deviceSettings(on, l.estimate).maxStreamingBitrate, prefs.deviceSettings(on).maxStreamingBitrate, l.streamBitrate)
    }
    fun quality(mbps: Int?) {
        val p = mutable.value.playback ?: return
        val v = viewing ?: return
        if (mbps !in PlaybackPreferences.BITRATES || mbps == p.extras.qualityMbps && p.extras.lowered == null || v.local != null ||
            p.isLiveChannel || !p.ready && v.lost == null && mutable.value.error == null || v.closing || v.stopped) return
        val snapshot = v.engine.snapshot()
        // A film that has lost its server stands where it was lost, whatever the player says since.
        val lost = v.lost
        val previous = p.extras.carry(p.zoom, v.pictureWatch).copy(qualityMbps = mbps, lowered = null, paused = lost?.paused ?: (p.ready && snapshot.paused), muted = p.muted)
        page(DesktopRoute.Player) { g ->
            finishViewing(tr("Changing the quality…"))
            prepareViewing(g, v.account, p.item, lost?.place ?: if (p.ready) snapshot.place(p.positionSeconds) else p.positionSeconds, p.audioIndex.takeIf { it >= 0 }, p.subtitleIndex,
                p.decision.mediaSourceId, v.audioChosen, v.subtitleChosen, carry = previous, saved = v.saved, pick = v.pick)
        }
    }

    /**
     * PLAY-65: a title with a choice of its own follows what the viewer changes while watching it, once that has played: a
     * track that can't play would fail again at the next Play. Without one the server remembers what was reported.
     */
    private fun keepPick(v: Viewing, subtitleArrived: Boolean) {
        val pick = v.pick ?: return
        // A subtitle whose file never comes plays like none at all: not this title's choice, unlike the sound picked with it.
        val before = pick.subtitleBefore.takeUnless { subtitleArrived }
        if (before != null && !pick.audio) return
        v.pick = before?.let { pick.copy(audio = false) }
        val saved = v.saved ?: return; val p = mutable.value.playback ?: return
        runCatching { choices.save(v.account, v.item.id, PlayChoices.of(v.decision.mediaSource, p.audioIndex, before?.first ?: p.subtitleIndex, saved.versionPicked, v.audioChosen, before?.second ?: v.subtitleChosen)) }
            // Not shown: event log.
            .onFailure { events.log("play-choice item=${v.item.id} save=failed:${it.javaClass.simpleName}") }
    }
    /** The page's own pick. The usual picked again is no choice. */
    internal fun choose(a: Account, item: MediaItem, choice: PlayChoice?) {
        runCatching { choices.save(a, item.id, choice) }.onFailure { e ->
            // Not shown: event log.
            events.log("play-choice item=${item.id} save=failed:${e.javaClass.simpleName}")
            updateState { it.copy(error = tr("Your choice holds until Pictureshow closes. It couldn't be saved on this computer.")) }
        }
    }
    /** A version's own place on the server. Null when it keeps none, or can't say soon. */
    internal suspend fun versionPlace(account: Account, sourceId: String): ItemUserData? = withTimeoutOrNull(1250L) {
        (client.item(account, sourceId) as? ClientResult.Success)?.value?.userData
    }
    fun selectAudio(index: Int) = changeTrack(index, null)
    fun selectSubtitle(index: Int) = changeTrack(null, index)
    /** A subtitle file dropped on the running picture shows at once, for this viewing. */
    fun showSubtitleFile(file: File) {
        val p = mutable.value.playback?.takeIf { it.ready && it.end == null } ?: return
        val v = viewing ?: return
        // The file can lie on a slow disk, and the window doesn't wait for it.
        scope.launch {
            val shown = runCatching { v.engine.subtitleFile(file) }.getOrDefault(false)
            if (viewing !== v) return@launch
            if (shown) updateState { it.copy(playback = it.playback?.copy(ownSubtitles = file.name, note = DesktopPlayerNote(tr("Subtitles: {track}", "track" to file.name)))) }
            else say(if (p.decision.method == PlayMethod.Transcode) tr("These subtitles can't be shown while the server converts the video.") else tr("Couldn’t read these subtitles."))
        }
    }
    private fun changeTrack(audio: Int?, subtitle: Int?) {
        val p = mutable.value.playback ?: return; val a = mutable.value.account ?: return
        if (audio != null && p.audioTracks.none { it.index == audio }) return
        if (subtitle != null && subtitle != -1 && p.subtitleTracks.none { it.index == subtitle }) return
        val current = viewing ?: return
        if (current.closing || current.stopped) return
        // The row that plays already is a choice too: it is told to the server, and nothing is switched or opened again.
        val same = if (audio != null) audio == p.audioIndex else subtitle == p.subtitleIndex && p.ownSubtitles == null
        val pick = TrackPick(p.positionSeconds, audio != null || current.pick?.audio == true,
            current.pick?.subtitleBefore ?: (p.subtitleIndex to current.subtitleChosen).takeIf { subtitle != null })
        // PLAY-66: while the server is away the pick waits with the place, and is asked for with it.
        val applied = same || current.lost?.opened == false || if (audio != null) engine?.selectAudio(audio) == true else engine?.selectSubtitle(requireNotNull(subtitle)) == true
        if (applied) {
            if (audio != null) current.audioChosen = true else current.subtitleChosen = true
            current.pick = pick
            updateState { it.copy(playback = it.playback?.copy(audioIndex = audio ?: p.audioIndex, subtitleIndex = subtitle ?: p.subtitleIndex, ownSubtitles = it.playback.ownSubtitles.takeIf { subtitle == null })) }
            // PLAY-63: a subtitle switched in place can change whether the picture may zoom.
            if (subtitle != null) updateZoom(current) { it.copy(zoomable = desktopPictureZoomable(current.decision, subtitle)) }
            scope.launch { if (viewing === current) sendProgress(current) }
            return
        }
        if (current.local != null) { say(tr("That track can't be switched in this download.")); return }
        val requestedSubtitleCodec = subtitle?.takeIf { it >= 0 }?.let { index -> p.subtitleTracks.firstOrNull { it.index == index }?.codec }
        page(DesktopRoute.Player) { g ->
            finishViewing(if (audio != null) tr("Changing the sound…") else tr("Changing the subtitles…"))
            prepareViewing(g, a, p.item, if (p.isLiveChannel) 0.0 else p.positionSeconds, audio ?: p.audioIndex, subtitle ?: p.subtitleIndex, p.decision.mediaSourceId,
                current.audioChosen || audio != null, current.subtitleChosen || subtitle != null, requestedSubtitleCodec, p.liveChannel, p.extras.carry(p.zoom, current.pictureWatch).copy(paused = p.paused, muted = p.muted), saved = current.saved, pick = pick)
        }
    }
    // Stream A player extras (PLAY-11/13/14/15/25/30, SUB-DL). Rules live in DesktopPlayerExtras.kt.
    private fun updateExtras(change: (DesktopPlayerExtras) -> DesktopPlayerExtras) =
        updateState { s -> s.copy(playback = s.playback?.let { it.copy(extras = change(it.extras)) }) }
    @Volatile private var creditsWallMs = 0L
    @Volatile private var creditsAdvanced: Any? = null
    private fun extrasTick(v: Viewing, snap: EngineSnapshot) {
        val p = mutable.value.playback ?: return
        if (viewing !== v || v.closing || p.end != null || p.isLiveChannel) return
        val prefs = mutable.value.settings.preferences()
        val positionMs = (snap.positionSeconds * 1000).toLong()
        val action = desktopSegmentAction(p.extras, positionMs, prefs.segmentModes)
        if (action is DesktopSegmentAction.Skip) {
            updateExtras { it.copy(autoSkipped = it.autoSkipped + action.segment.id) }
            // Not shown: event log.
            events.log("playback segment-skip type=${action.segment.type} mode=automatic")
            seek(action.segment.endMs / 1000.0)
            return
        }
        // PLAY-17: the card for the next episode. With "Next episode when credits start" it counts down over the credits
        // (PLAY-30 / SET-17); otherwise it only stands there with them, and for the last seconds says how many are left; the end moves on.
        val tuning = prefs.tuning.normalized()
        val durationMs = (p.durationSeconds * 1000).toLong()
        val credits = creditsStartMs(durationMs, p.extras.segments)
        val count = endCountdownSeconds ?: tuning.nextEpisodeCountdownSeconds
        val early = tuning.postCredits == PostCredits.NextEpisode
        val card = if (p.nextEpisode == null || together?.participating == true || p.extras.creditsCancelled) NextCard.None
            else nextCard(positionMs, durationMs, p.extras.segments, early, p.extras.nextPutAway)
        val moves = card == NextCard.Counting && mutable.value.sleep.allowsAutomaticNext(p.item.id) && mutable.value.settings.autoplayNext && count > 0 && !viewerInput.due(tuning.stillWatching)
        val overCredits = moves && early && credits != null
        if (!overCredits) {
            creditsWallMs = 0
            val left = if (moves) nextEpisodeCardSeconds(count.toLong(), false, durationMs - positionMs, p.extras.speed.toDouble(), autoPlay = true, ended = false, suspended = false)?.toInt() else null
            if (card != p.extras.nextCard || left != p.extras.creditsSecondsLeft) updateExtras { it.copy(nextCard = card, creditsSecondsLeft = left) }
            return
        }
        // Choosing where the film goes on holds the next episode, as a pause does.
        val held = snap.paused || casting?.holds() == true
        if (p.extras.creditsSecondsLeft != null && !held) creditsWallMs += 500
        val left = nextEpisodeCardSeconds((count - creditsWallMs / 1000).coerceAtLeast(0), true, (durationMs - positionMs).coerceAtLeast(0),
            p.extras.speed.toDouble(), autoPlay = true, ended = false, suspended = held)?.toInt() ?: p.extras.creditsSecondsLeft ?: count
        if (left != p.extras.creditsSecondsLeft || p.extras.nextCard != NextCard.Counting) updateExtras { it.copy(nextCard = NextCard.Counting, creditsSecondsLeft = left) }
        if (left <= 0 && creditsAdvanced !== v) {
            creditsAdvanced = v
            // Not shown: event log.
            events.log("playback credits-advance item=${v.item.id}")
            viewerInput.automaticallyAdvanced()
            nextEpisode()
        }
    }
    /** The card's Cancel holds for the whole viewing (PLAY-17): the episode plays to its end and nothing starts after it. */
    fun cancelCreditsCountdown() = updateExtras { it.copy(nextCard = NextCard.None, creditsSecondsLeft = null, creditsCancelled = true) }
    /** Not now, while nothing counts yet: the card comes back for the last seconds. */
    fun putNextAway() = updateExtras { it.copy(nextCard = NextCard.None, nextPutAway = true) }
    /** "Are you still watching?" answered yes. */
    fun continueWatching() { viewerInput.input(); nextEpisode() }
    /** PLAY-15 Ask: the Skip button jumps to the segment's end, once. */
    fun skipSegment() {
        val p = mutable.value.playback ?: return
        val action = desktopSegmentAction(p.extras, (p.positionSeconds * 1000).toLong(), mutable.value.settings.preferences().segmentModes)
        // Not shown: event log.
        if (action is DesktopSegmentAction.Ask) { events.log("playback segment-skip type=${action.segment.type} mode=ask"); seek(action.segment.endMs / 1000.0) }
    }
    /** PLAY-13: one seek to the chapter's start. */
    fun seekChapter(index: Int) {
        val chapter = mutable.value.playback?.extras?.chapters?.getOrNull(index) ?: return
        seek(chapter.startMs / 1000.0)
    }
    internal fun stepSpeed(direction: Int) {
        val p = mutable.value.playback ?: return
        if (!p.isLiveChannel) {
            val rates = PlaybackSpeeds.choices
            rates.getOrNull(rates.indexOf(p.extras.speed) + direction)?.let(::setSpeed)
        }
    }

    /** SET-28: a player of its own for a title's theme, so the viewer's queue is never touched. */
    internal fun themeOutput(): DesktopMusicOutput = MpvMusicOutput(File(directory, "theme-output"), 0) { mutable.value.settings.soundOutput }
    internal fun soundOutputs(): List<DesktopSoundOutput> =
        runCatching { desktopSoundOutputs(nativeMpvProbe(File(directory, "probe")).read(listOf("audio-device-list"))["audio-device-list"]) }.getOrDefault(emptyList())
    internal suspend fun themeDecision(account: Account, song: String, decoders: Set<app.pictureshow.core.playback.AudioCodec>): PlayDecision? =
        ((ClientDesktopMusicGateway(playbackClient, client).negotiate(account, song, 320_000, decoders) as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision
    internal fun soundPassesThrough(): Boolean = runCatching { engine?.passthroughActive() == true }.getOrDefault(false)
    /** PLAY-25: the seven speeds; never claims a rate the engine refused or encoded audio can't follow. */
    fun setSpeed(speed: Float) {
        val p = mutable.value.playback ?: return
        val e = engine ?: return
        val encoded = runCatching { e.passthroughActive() }.getOrDefault(false)
        if (!PlaybackSpeeds.allowed(speed, encoded)) { updateExtras { it.copy(speedMessage = PlaybackSpeeds.ENCODED_AUDIO) }; return }
        val applied = runCatching { e.speed(speed) }.getOrDefault(false)
        updateExtras {
            if (applied) it.copy(speed = speed, speedMessage = if (speed != 1f && p.decision.method == PlayMethod.Transcode) PlaybackSpeeds.TRANSCODE else null)
            else it.copy(speedMessage = tr("This player couldn't change speed."))
        }
    }
    /** TOUCH-17: double speed for as long as the picture is held. The chosen speed stays what it was. False when it can't be now. */
    fun holdFast(on: Boolean): Boolean {
        val p = mutable.value.playback ?: return false
        val e = engine ?: return false
        if (!on) return runCatching { e.speed(p.extras.speed) }.getOrDefault(false)
        if (!p.ready || p.paused || p.end != null || p.isLiveChannel || p.decision.isLive || together?.participating == true || p.extras.speed >= HELD_SPEED) return false
        return PlaybackSpeeds.allowed(HELD_SPEED, runCatching { e.passthroughActive() }.getOrDefault(false)) && runCatching { e.speed(HELD_SPEED) }.getOrDefault(false)
    }
    /** PLAY-11: Earlier (-1), Later (+1) or Reset (0). */
    fun stepSubtitleDelay(direction: Int) {
        val e = engine ?: return
        val current = mutable.value.playback?.extras?.subtitleDelayMs ?: return
        val next = if (direction == 0) 0 else SubtitleTiming.step(current, direction)
        runCatching { e.subtitleDelay(next) }
        updateExtras { it.copy(subtitleDelayMs = next) }
    }
    /** PLAY-14: one trickplay sheet for the preview, or null. */
    suspend fun trickplaySheet(sheet: Int): ByteArray? {
        val p = mutable.value.playback ?: return null
        val a = mutable.value.account ?: return null
        val info = p.extras.trickplay ?: return null
        val source = p.decision.mediaSourceId ?: return null
        return extrasLoader.sheet(a, p.item.id, source, info.width, sheet)
    }
    /** SUB-DL from the player: a search bound to this viewing's item and source. */
    internal fun subtitleSearch(): app.pictureshow.core.subtitles.RemoteSubtitleSearch? {
        val a = mutable.value.account ?: return null
        val p = mutable.value.playback ?: return null
        if (p.isLiveChannel || p.decision.isLive) return null
        return app.pictureshow.core.subtitles.RemoteSubtitleSearch(subtitleClient, a, scope, java.util.Locale.getDefault().language).also {
            it.open(app.pictureshow.core.subtitles.RemoteSubtitleTarget(p.item.id, p.item.type, true, p.decision.mediaSourceId, p.decision.mediaSource.mediaStreams, p.audioIndex))
        }
    }
    /** SUB-DL-04 from a title's page: the search for the version its Play button opens. */
    internal fun subtitleSearch(item: MediaItem, source: MediaSourceInfo?, audioIndex: Int): app.pictureshow.core.subtitles.RemoteSubtitleSearch? {
        val a = mutable.value.account ?: return null
        return app.pictureshow.core.subtitles.RemoteSubtitleSearch(subtitleClient, a, scope, java.util.Locale.getDefault().language).also {
            it.open(app.pictureshow.core.subtitles.RemoteSubtitleTarget(item.id, item.type, true, source?.id, source?.mediaStreams.orEmpty(), audioIndex))
        }
    }
    /** The open title as the server has it now. */
    internal fun refreshTitle(item: MediaItem) {
        if (mutable.value.route == DesktopRoute.Detail && mutable.value.detail?.id == item.id) page(DesktopRoute.Detail) { g -> loadDetail(g, item, mutable.value.selectedSeason) }
    }
    /** SUB-DL: the server listed the downloaded file; reopen at the same place with it selected (speed and timing kept). */
    fun adoptDownloadedSubtitle(subtitleIndex: Int, audioIndex: Int) {
        val p = mutable.value.playback ?: return; val a = mutable.value.account ?: return
        val current = viewing ?: return
        if (current.closing || current.stopped || current.local != null) return
        page(DesktopRoute.Player) { g ->
            finishViewing(tr("Changing the subtitles…"))
            prepareViewing(g, a, p.item, p.positionSeconds, audioIndex.takeIf { it >= 0 } ?: p.audioIndex, subtitleIndex, p.decision.mediaSourceId,
                current.audioChosen, true, null, null, p.extras.carry(p.zoom, current.pictureWatch).copy(paused = p.paused, muted = p.muted),
                saved = current.saved, pick = TrackPick(p.positionSeconds, current.pick?.audio == true, -1 to false)) // the server renumbered the streams
        }
    }
    /** The same title once more after it failed: where it was, with the tracks it had. */
    /** [stuck]: the opening itself hangs, so the one under way is given up. */
    fun retryPlayback(stuck: Boolean = false) {
        val s = mutable.value; val v = viewing; val p = s.playback
        if (s.route != DesktopRoute.Player || s.busy && !stuck) return
        if (v == null || p == null) { opened?.let { page(DesktopRoute.Player, block = it) }; return }
        page(DesktopRoute.Player) { g ->
            finishViewing(OPENING_VIDEO)
            prepareViewing(g, v.account, v.item, if (p.isLiveChannel) 0.0 else p.positionSeconds, p.audioIndex.takeIf { it >= 0 }, p.subtitleIndex, v.decision.mediaSourceId, v.audioChosen, v.subtitleChosen,
                liveChannel = p.liveChannel, carry = p.extras.carry(p.zoom, v.pictureWatch).copy(muted = p.muted, paused = v.lost?.paused == true), local = v.local, saved = v.saved, pick = v.pick)
        }
    }
    /** PLAY-67: another episode of the season, or the title at [place] of the list, from where the viewer left it. */
    internal fun playBeside(item: MediaItem, place: Int? = null) {
        val a = mutable.value.account ?: return
        if (mutable.value.playback == null || mutable.value.busy) return
        if (place != null) catalogSession.queueAt = place
        page(DesktopRoute.Player) { g ->
            finishViewing(OPENING_VIDEO)
            if (playLocalCopy(g, a, item, false)) return@page
            val fresh = attempt(g, a) { client.item(a, item.id) } ?: return@page
            val opens = opening(a, fresh, fresh.userData.playbackPositionTicks, resumes = true)
            prepareOpening(g, a, fresh, (keptPlace(a, fresh.id) ?: opens.ticks) / 10_000_000.0, opens)
        }
    }
    /** Manual "Next episode" in the control bar, or Play now on the end card. */
    fun nextEpisode() {
        val p = mutable.value.playback ?: return
        if (p.end == null && together?.transport("next") == true) return
        val next = p.end?.next ?: p.nextEpisode
        if (next == null) { stopPlayback(); return }
        val a = mutable.value.account ?: return
        // PLAY-18: moving on while the next card is due, or put away, completes the episode. Otherwise this is a stop like any other, also
        // after credits in the middle of a file that holds two episodes.
        val left = viewing?.takeIf { it.item.id == p.item.id }
        val completes = nextCompletes((p.positionSeconds * 1000).toLong(), (p.durationSeconds * 1000).toLong(), p.extras.segments,
            earlyNext = mutable.value.settings.preferences().tuning.postCredits == PostCredits.NextEpisode, ended = p.end != null)
        casting?.over(viewing)
        page(DesktopRoute.Player) { g -> if (completes) left?.ended = true; finishViewing(); if (!playLocalCopy(g, a, next, true)) prepareOpening(g, a, next, 0.0, opening(a, next, 0, resumes = false)) }
    }
    /** End card Cancel: the countdown stops and the card stays, offering Play now and Back to title. */
    fun cancelEndCountdown() {
        countdownCancelled = true
        updateState { s -> s.copy(playback = s.playback?.let { p -> p.end?.let { p.copy(end = it.copy(secondsLeft = null)) } ?: p }) }
    }
    @Volatile private var countdownCancelled = false
    /** End card Replay: a new viewing of the same item from the start. */
    fun replay() {
        val item = mutable.value.playback?.item ?: return
        val a = mutable.value.account ?: return
        page(DesktopRoute.Player) { g -> finishViewing(); if (!playLocalCopy(g, a, item, true)) prepareOpening(g, a, item, 0.0, opening(a, item, 0, resumes = false)) }
    }
    fun stopPlayback() {
        casting?.leaving(viewing)
        together?.closing(if (mutable.value.playback?.end != null) app.pictureshow.core.sync.SyncCloseReason.CLOSE else app.pictureshow.core.sync.SyncCloseReason.STOP_BUTTON)
        // A channel that didn't open has no playback yet; it has no page of its own to go back to either.
        if (mutable.value.playback?.let { it.liveChannel != null || it.decision.isLive } ?: (mutable.value.detail?.type == "TvChannel")) {
            // Joined live from a recording's page: that page is where the viewer was.
            if (synchronized(history) { history.lastOrNull()?.route == DesktopRoute.Detail }) { catalogSession.returnToOpener = true; if (returnToOpener()) return }
            synchronized(history) { if (history.lastOrNull()?.route == DesktopRoute.LiveTv) history.removeAt(history.lastIndex) }
            page(DesktopRoute.LiveTv) { g ->
                finishViewing()
                publish(g) { it.copy(playback = null, detail = null) }
            }
            return
        }
        if (viewing?.local != null && synchronized(history) { history.lastOrNull()?.route == DesktopRoute.Downloads }) {
            synchronized(history) { history.removeAt(history.lastIndex) }
            page(DesktopRoute.Downloads) { g -> finishViewing(); publish(g) { it.copy(playback = null, root = DESKTOP_ROOT_DOWNLOADS) } }
            return
        }
        val playback = mutable.value.playback
        val finished = desktopFinished(playback)
        val old = playback?.item ?: mutable.value.detail
        // Before the first picture nothing was reported, so the server still has the viewer's place and the page keeps it too.
        if (old != null && playback != null && (playback.end != null || viewing?.startAttempted == true)) patchPlaybackData(old, playback.positionSeconds, playback.end != null)
        if (returnToOpener()) return
        // Stop replaces the playback opener, including after an autoplay chain; Back must reach its parent.
        synchronized(history) { if (history.lastOrNull()?.route == DesktopRoute.Detail) history.removeAt(history.lastIndex) }
        page(DesktopRoute.Detail) { g ->
            // page() finishes/report-stops first. Use its patched final engine position, not the poll's older item.
            val patched = mutable.value.detail?.takeIf { it.id == old?.id } ?: old
            publish(g) { it.copy(playback = null, returnFocus = "play", finished = finished ?: keptLine?.takeIf { line -> line.itemId == old?.id }) }
            keptLine = null
            takeCarriedReportError()?.let { e -> publish(g) { it.copy(error = e) } }
            if (patched != null) loadDetail(g, patched)
        }
    }
    /**
     * PLAY-17/18 at the physical end: show the end card at once, close the viewing (one Stop, then one watched
     * mark) without waiting for the viewer, then count down to the next episode when autoplay is on.
     */
    /** PLAY-20: a file that is cut off before the viewer's place is not a finished viewing. The server may still have a way to play it. */
    private fun endedEarly(v: Viewing, snap: EngineSnapshot) {
        // Not shown: event log.
        events.log("playback ended-before-start item=${v.item.id} method=${v.decision.method}")
        if (!startAgain(v, snap, StartTries.End.Broke, v.startMs / 1000.0)) {
            v.playbackFailed = true
            updateState { it.copy(error = if (v.local != null) tr("This download ends before the place you were at. Delete it and download it again.") else tr("This file ends before the place you were at. Play it from the start, or check the file on your server.")) }
            return
        }
    }
    /**
     * PLAY-02: this try to start the title came to nothing. True when another follows by itself: the same title, version, tracks and
     * place, asked for once more, converted by the server, or as the file again. What the viewer asks for begins with fresh tries.
     */
    /** A line can also break because the network or the server went; converting would help neither. */
    private suspend fun stillThere(server: Server) = withTimeoutOrNull(3_000) { client.probe(server.url).success() } != null
    private fun startAgain(v: Viewing, snap: EngineSnapshot, end: StartTries.End, place: Double? = null): Boolean {
        val p = mutable.value.playback ?: return false
        if (v.local != null || v.decision.isLive || p.isLiveChannel || v.closing || viewing !== v) return false
        val next = v.starting.next(if (v.converted) StartTries.Stream.Conversion else StartTries.Stream.Original, end, (snap.cameBytes ?: 1) > 0)
        // Not shown: event log.
        events.log("playback start-failed item=${v.item.id} converted=${v.converted} end=$end bytes=${snap.cameBytes} next=$next")
        if (next == StartTries.Next.Stop) return false
        page(DesktopRoute.Player) { g ->
            finishViewing(p.waiting ?: OPENING_VIDEO)
            prepareViewing(g, v.account, v.item, place ?: p.positionSeconds, p.audioIndex.takeIf { it >= 0 }, p.subtitleIndex, v.decision.mediaSourceId, v.audioChosen, v.subtitleChosen,
                carry = p.extras.carry(p.zoom, v.pictureWatch).copy(paused = p.paused, muted = p.muted), saved = v.saved, pick = v.pick, convert = next == StartTries.Next.Convert, starting = v.starting)
        }
        return true
    }
    private fun onPhysicalEnd(v: Viewing, snap: EngineSnapshot) {
        if (v.ended || viewing !== v) return
        v.endPosition = maxOf(snap.positionSeconds, snap.durationSeconds)
        v.ended = true
        casting?.over(v)
        patchPlaybackData(v.item, v.endPosition, true)
        val next = mutable.value.playback?.nextEpisode
        val configured = endCountdownSeconds?.coerceAtLeast(0) ?: mutable.value.settings.preferences().tuning.nextEpisodeCountdownSeconds.takeIf { it > 0 }
        // SYN: in a group the group decides what plays next; this device doesn't continue on its own.
        val grouped = together?.ended() == true
        val autoplay = mutable.value.sleep.allowsAutomaticNext(v.item.id) && !grouped && next != null && mutable.value.settings.autoplayNext && configured != null
        // PLAY-30: after enough episodes in a row, or long enough without a key press, ask instead of counting down.
        val ask = autoplay && viewerInput.due(mutable.value.settings.preferences().tuning.stillWatching)
        val extras = mutable.value.playback?.extras
        val countdown = if (autoplay && !ask && extras?.creditsCancelled != true) configured else null
        countdownCancelled = false
        // PLAY-17: the card has counted down to this moment already, so the end moves on at once.
        if (countdown != null && extras?.nextCard == NextCard.Counting) {
            updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(positionSeconds = v.endPosition)) else s }
            // Not shown: event log.
            events.log("playback end item=${v.item.id} next=${next?.id} countdown=shown")
            viewerInput.automaticallyAdvanced()
            nextEpisode()
            return
        }
        updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(end = DesktopEndCard(next, countdown, stillWatching = ask),
            positionSeconds = v.endPosition, paused = true)) else s }
        // Not shown: event log.
        events.log("playback end item=${v.item.id} next=${next?.id ?: "none"} countdown=${countdown ?: if (ask) "ask" else "off"}")
        val g = generation.get()
        endJob = scope.launch {
            finishViewing()
            if (countdown == null || next == null) return@launch
            var left = countdown
            while (left > 0) {
                delay(1000)
                if (generation.get() != g || countdownCancelled || mutable.value.playback?.end?.next?.id != next.id) return@launch
                left--
                updateState { s -> s.copy(playback = s.playback?.let { p -> p.end?.takeIf { it.secondsLeft != null }?.let { p.copy(end = it.copy(secondsLeft = left)) } ?: p }) }
            }
            if (generation.get() == g && !countdownCancelled && mutable.value.route == DesktopRoute.Player &&
                mutable.value.playback?.end?.let { it.next?.id == next.id && it.secondsLeft != null } == true) { viewerInput.automaticallyAdvanced(); nextEpisode() }
        }
    }
    private suspend fun releaseEncoding(v: Viewing): Boolean {
        val live = v.decision.ownedLiveStreamId
        val closed = live == null || runCatching { playbackClient.closeLiveStream(v.account, live) }.getOrNull() is ClientResult.Success
        val encoding = releaseEncodingOnly(v)
        return closed && encoding
    }
    private suspend fun releaseEncodingOnly(v: Viewing): Boolean {
        val session = v.decision.playSessionId ?: return true
        if (v.decision.method != PlayMethod.Transcode) return true
        return runCatching { playbackClient.stopEncoding(v.account, session) }.getOrNull() is ClientResult.Success
    }
    /** Marks a genuinely finished item watched once (PLAY-18). The Stop report usually did it already; then no mutation. */
    private suspend fun completeWatched(v: Viewing, kept: Boolean = false) {
        val current = runCatching { client.item(v.account, v.item.id) }.getOrNull()
        if (current is ClientResult.Success && current.value.isWatched) {
            // Not shown: event log.
            events.log("playback mark item=${v.item.id} result=already-played"); if (kept) forgetPlace(v.account, v.item.id); return
        }
        var marked = runCatching { client.played(v.account, v.item.id, true) }.getOrNull()
        if (marked !is ClientResult.Success) marked = runCatching { client.played(v.account, v.item.id, true) }.getOrNull()
        when (marked) {
            // Not shown: event log.
            is ClientResult.Success -> { events.log("playback mark item=${v.item.id} result=marked"); if (kept) forgetPlace(v.account, v.item.id) }
            is ClientResult.Failure -> {
                // Not shown: event log.
                events.log("playback mark item=${v.item.id} result=failed:${marked.error.kind}")
                if (!kept) carriedReportError = sentences(listOf(tr("{title} finished, but it could not be marked as watched.", "title" to v.item.name), marked.error.message))
            }
            null -> {
                // Not shown: event log.
                events.log("playback mark item=${v.item.id} result=failed:exception")
                if (!kept) carriedReportError = tr("{title} finished, but it could not be marked as watched. Check the connection.", "title" to v.item.name)
            }
        }
        carriedReportError?.let { e -> updateState { it.copy(error = e) } }
    }
    /** [next]: what the player says from now until what follows is there. The server's answer to the stop can take a while. */
    private suspend fun finishViewing(next: String? = null) = withContext(NonCancellable) {
        change = mutable.value.playback?.takeIf { next != null && it.liveChannel == null && !it.decision.isLive }
            ?.let { Change(it.item.id, it.paused, it.durationSeconds.takeIf { d -> d > 0 }, it.positionSeconds) }
        fun announce(v: Viewing) { if (next != null) updateState { s -> if (viewing === v) s.copy(playback = s.playback?.copy(ready = false, waiting = next)) else s } }
        viewingMutex.withLock {
            val v = viewing ?: return@withLock
            if (v.stopped) return@withLock
            v.closing = true
            casting?.closed(v)
            announce(v)
            // PLAY-66: nothing opens in this player any more.
            runCatching { v.reconnecting?.cancelAndJoin(); v.progressing?.cancelAndJoin() }
            // PLAY-63: the sampling stops, and a frame copy in flight ends, before the player closes or a reopen
            // carries the watch over to the next viewing.
            runCatching { v.pictureJob?.cancelAndJoin() }
            // Cleanup is local housekeeping. Its failure is logged and never sent to the server as a failed
            // playback: Jellyfin skips every play-state update for a Failed stop, which left finished episodes
            // unwatched (D-4). Failed is for a title that never played because of a media error.
            val cleanupFailures = mutableListOf<String>()
            var observed: EngineSnapshot? = null
            try {
                // Each phase is independent: an unavailable property, failed GPU drain or
                // rejected report must not prevent the other resources being released.
                runCatching { v.engine.snapshot() }.onSuccess { observed = it }.onFailure { cleanupFailures += "snapshot" }
                if (observed?.paused == false && observed?.ended != true) runCatching { v.engine.togglePause() }.onFailure { cleanupFailures += "pause" }
                runCatching { reportJob?.join() }.onFailure { cleanupFailures += "report-loop" }
                reportJob = null
                announce(v) // the last sample may have come after the first one
                runCatching { v.engine.snapshot() }.onSuccess { observed = it }.onFailure { cleanupFailures += "final-snapshot" }
                runCatching { v.engine.close() }.onFailure { cleanupFailures += "close" }
                if (engine === v.engine) engine = null
                v.reports.withLock {
                    var missed = false
                    // Leaving soon after a pick keeps it, as long as it was ready to play.
                    if (!v.playbackFailed && (v.startAttempted || observed?.ready == true)) keepPick(v, observed?.subtitleArrived != false)
                    // What plays to its end has played, however short it was.
                    if (!v.startAttempted && !v.ended) {
                        // It never played, so the viewer's place is where it was. A channel still lets go of its tuner.
                        if (v.local == null && PlaybackStops.reports(false, v.playbackFailed, v.decision.isLive || v.item.type == "TvChannel")) runCatching {
                            playbackClient.reportStopped(v.account, PlaybackReports(v.decision).stopped((v.startMs / 1000.0).seconds, failed = v.playbackFailed))
                        }
                        // Not shown: event log.
                        events.log("playback stop item=${v.item.id} played=false")
                    } else {
                        val seen = v.lost?.place ?: observed?.takeIf { it.ready }?.positionSeconds?.takeIf { it > 0 } ?: mutable.value.playback?.positionSeconds ?: 0.0
                        val position = if (v.ended) maxOf(seen, v.endPosition) else seen
                        patchPlaybackData(v.item, position, v.ended)
                        // It did play, so it stops like any other: the server keeps no place from a stop that failed. Only a
                        // title without a length stays failed, because any other stop marks it watched.
                        val failed = v.playbackFailed && !v.ended && (v.decision.mediaSource.runTimeTicks ?: v.item.runTimeTicks ?: 0L) <= 0L
                        val local = v.local
                        if (local != null) {
                            // OFF-07: durable here first; settled with the server when it answers (OFF-08).
                            offline.localProgress(local, position)
                            if (v.ended) offline.localCompleted(local)
                            offline.localEnded(local)
                            // Not shown: event log.
                            events.log("playback stop item=${v.item.id} position=${position.toLong()} ended=${v.ended} local=outbox")
                        } else {
                            val stop = PlaybackReports(v.decision).stopped(position.seconds, failed = failed)
                            suspend fun report(): ClientResult<Unit> {
                                // This much the server takes even then.
                                if (failed) playbackClient.reportProgress(v.account, PlaybackReports(v.decision).progress(position.seconds, true, null, null))
                                return playbackClient.reportStopped(v.account, stop).let { if (it is ClientResult.Failure) playbackClient.reportStopped(v.account, stop) else it }
                            }
                            // Kept, a title without a length would count as watched.
                            val keeper = v.keeper.takeIf { !failed }
                            val answer = runCatching { keeper?.stopped(stop.positionTicks, v.ended) { report() } ?: report() }
                            val trouble = answer.fold({ (it as? ClientResult.Failure)?.error?.kind?.name }, { it.javaClass.simpleName })
                            // Not shown: event log.
                            events.log("playback stop item=${v.item.id} position=${position.toLong()} failed=$failed ended=${v.ended} report=${trouble?.let { "failed:$it" } ?: "ok"}")
                            v.keeper?.let { told = Triple("${v.account.key}/${v.item.id}", v.item.userData, it.known) }
                            if (trouble == null) offline.onlineViewingEnded(v.account, v.item.id)
                            else if (keeper != null) { missed = true; if (!v.ended) keptLine = DesktopFinished(v.item.id, OFFLINE_PROGRESS_KEPT, playedOut = false) }
                            else if (!v.ended) {
                                carriedReportError = tr("Playback ended, but progress could not be saved. Check the connection.")
                                updateState { it.copy(error = carriedReportError) }
                            }
                        }
                    }
                    if (v.ended && v.local == null) completeWatched(v, kept = missed)
                }
            } finally {
                // The encoder may already exist even if native startup or Start failed.
                if (!releaseEncoding(v)) cleanupFailures += "encoding"
                v.stopped = true
                if (engine === v.engine) engine = null
                if (viewing === v) viewing = null
                // Whoever left for another page in the meantime takes no record of the film along.
                updateState { if (it.route != DesktopRoute.Player && it.playback?.item?.id == v.item.id) it.copy(playback = null) else it }
                if (cleanupFailures.isNotEmpty()) {
                    // Not shown: event log.
                    events.log("playback cleanup item=${v.item.id} failed=${cleanupFailures.joinToString(",")}")
                    // After a genuine end the viewer has nothing to do about it; otherwise keep the existing hint.
                    if (!v.ended) updateState { it.copy(error = tr("Playback ended, but the player could not finish every cleanup step. You can return to the title and try again.")) }
                }
            }
        }
    }
    /** Stream E: start being a remote target, a remote controller and a Watch-together member (DesktopTogether.kt). */
    fun startTogether(hostDispatcher: CoroutineDispatcher = Dispatchers.Main) {
        if (together != null) return
        val t = DesktopTogether(togetherPlayback, http, identity, hostDispatcher, log = { events.log(it) }, look = Dispatchers.IO, admitted = { pins.admits(it.key) },
            allowed = { a -> mutable.value.account?.key == a.key && pins.admits(a.key) && !pins.gated() })
        t.lookups(item = { a, id -> client.item(a, id) }, items = { a, ids -> desktopItemsById(client, a, ids) })
        t.remote.userData = { owner, change -> watchedElsewhere(change, owner) }
        together = t
        castings.value = DesktopCasting(this, t.scope, DesktopCastEnvironment(File(directory, "cast.json"), DesktopTokenCipher(directory), { mutable.value.account?.server?.url }) {
            desktopCastLink(javax.swing.SwingUtilities::invokeLater)
        }, http, identity).also { cast ->
            cast.host.beforeExternalRoute = t.sync::confirmExternalRoute
            cast.start(combine(store.snapshots, nobodyYet) { s, nobody -> s.currentAccount.takeUnless { nobody } })
        }
        t.scope.launch {
            t.start(state.map { it.account }.distinctUntilChanged(), state.map { it.settings.playback.remoteReceiver }.distinctUntilChanged())
            pins.state.map { pins.gated() || !pins.admits(mutable.value.account?.key) }.distinctUntilChanged().collect { t.lockChanged(it) }
        }
    }
    /** What the remote and group hosts may do to playback; the group's corrections go straight to the engine. */
    internal val togetherPlayback = object : DesktopTogetherPlayback {
        override fun video(): DesktopTogetherVideo? {
            val v = viewing?.takeIf { !it.closing && !it.stopped } ?: return null
            val p = mutable.value.playback?.takeIf { it.item.id == v.item.id } ?: return null
            val snap = runCatching { v.engine.snapshot() }.getOrNull()
            val duration = snap?.durationSeconds?.takeIf { it > 0 } ?: p.durationSeconds
            return DesktopTogetherVideo(v, v.item.id, v.item.type, ((v.lost?.place ?: snap?.place(p.positionSeconds) ?: p.positionSeconds) * 1000).toLong(), (duration * 1000).toLong(),
                (snap?.ready ?: p.ready) && p.end == null && v.lost == null, v.lost?.paused ?: snap?.paused ?: p.paused, p.liveChannel != null || p.decision.isLive, v.playbackFailed || snap?.error != null, v.startMs, offline = v.local != null)
        }
        override fun music(): DesktopMusic = this@DesktopController.music
        override fun playMusic(play: DesktopMusicPlay) { this@DesktopController.music.request(play) }
        override fun queueMusic(owner: Account, tracks: List<DesktopMusicTrack>, next: Boolean) {
            if (next) this@DesktopController.music.playNext(owner, tracks) else this@DesktopController.music.append(owner, tracks)
        }
        override fun open(itemId: String, startMs: Long?, admit: suspend (Boolean) -> Boolean) { openFor(itemId, startMs, admit) }
        override fun toggle() = playerToggle()
        override fun seek(positionMs: Long) = seek(positionMs / 1000.0)
        override fun stop() = stopPlayback()
        override fun nextEpisode() = this@DesktopController.nextEpisode()
        override fun audio(index: Int) = selectAudio(index)
        override fun subtitle(index: Int) = selectSubtitle(index)
        override fun engineSeek(positionMs: Long) { viewing?.lost.let { lost -> if (lost != null) lost.place = positionMs / 1000.0 else engine?.seek(positionMs / 1000.0) } }
        override fun enginePlaying(playing: Boolean) {
            waitsForScreen = false
            viewing?.lost?.let { it.paused = !playing; return }
            val e = engine ?: return
            if (runCatching { e.snapshot().paused }.getOrDefault(playing) == playing) e.togglePause()
        }
        override fun engineSpeed(rate: Double): Boolean = runCatching { engine?.speed(rate.toFloat()) == true }.getOrDefault(false)
    }
    /**
     * Stream E: a title a remote or the Watch-together group opens. It resolves first and asks [admit] (on the host's thread)
     * before anything changes on screen, so a stale or refused command leaves the page as it is.
     */
    internal fun openFor(itemId: String, startMs: Long?, admit: suspend (Boolean) -> Boolean) {
        val host = together?.hostDispatcher
        suspend fun decide(ok: Boolean): Boolean = if (host == null) admit(ok) else withContext(host) { admit(ok) }
        scope.launch {
            val a = mutable.value.account?.takeIf { pins.admits(it.key) && !pins.gated() }
            val fresh = a?.let { (client.item(it, itemId) as? ClientResult.Success)?.value }
            val playable = fresh?.takeIf { !it.isFolder && it.type in DESKTOP_REMOTE_VIDEO_TYPES }
            if (!decide(playable != null) || a == null || playable == null) {
                // Not shown: event log.
                events.log("together open refused resolved=${playable != null}")
                return@launch
            }
            val opens = opening(a, playable, playable.userData.playbackPositionTicks, resumes = startMs == null)
            val start = (startMs ?: (opens.ticks / 10_000)) / 1000.0
            catalogSession.queue = emptyList(); catalogSession.returnToOpener = false
            page(DesktopRoute.Player, remember = mutable.value.route != DesktopRoute.Player) { g -> finishViewing(); prepareOpening(g, a, playable, start, opens) }
        }
    }
    suspend fun shutdown() { together?.close(); musicPanel.shutdown(); music.closeNow(); detachWindow(); inputDiagnostics.heartbeat(); closing = true; generation.incrementAndGet(); pageJob?.cancelAndJoin(); withContext(NonCancellable) { finishViewing() }; scope.cancel(); http.close() }
    override fun close() { runBlocking { shutdown() } }
}

/** mpv's bundled FFmpeg demuxes these originals; output adaptation remains with the qualified native renderer. */
internal val DESKTOP_EXTERNAL_TEXT_SUBTITLE_FORMATS = setOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt")
internal val DESKTOP_BITMAP_SUBTITLE_FORMATS = mapOf(
    "pgssub" to "pgssub", "hdmv_pgs_subtitle" to "pgssub",
    "dvdsub" to "dvdsub", "dvd_subtitle" to "dvdsub",
    "dvbsub" to "dvbsub", "dvb_subtitle" to "dvbsub"
)
private val AV1_DECODERS = setOf("av1", "libdav1d", "libaom-av1", "av1_cuvid", "av1_qsv")
private val RECONNECTING: String get() = tr("Lost the connection. Reconnecting…")
private val STOPPED_LOADING: String get() = tr("The video stopped loading. Try again, or go back.")
/** A server on its way up may take this long to say what it has; one that takes longer is asked again. */
private const val RECONNECT_ANSWER_MS = 20_000L

internal fun desktopBitmapSubtitleFormat(codec: String?): String? = codec?.lowercase()?.let(DESKTOP_BITMAP_SUBTITLE_FORMATS::get)

/** Keep profile formats disjoint: Jellyfin can convert text into an advertised bitmap Embed format. */
internal fun DeviceProfile.forDesktopSubtitle(codec: String?): DeviceProfile {
    val bitmapFormat = desktopBitmapSubtitleFormat(codec)
    val subtitleProfiles = if (bitmapFormat != null) {
        listOf(SubtitleProfile(bitmapFormat, SubtitleDeliveryMethod.Embed))
    } else {
        DESKTOP_EXTERNAL_TEXT_SUBTITLE_FORMATS.sorted().map { SubtitleProfile(it, SubtitleDeliveryMethod.External) }
    }
    return copy(subtitleProfiles = subtitleProfiles)
}

/** SET-34, in the shared words of the rule: 4K is anything larger than 1080p, and wide films keep their full 1920 across. */
private val FULL_HD = listOf(
    ProfileCondition(ProfileConditionType.LessThanEqual, ProfileConditionValue.Width, "1920"),
    ProfileCondition(ProfileConditionType.LessThanEqual, ProfileConditionValue.Height, "1080")
)

fun desktopMpvProfile(settings: DesktopSettings, availableCodecs: Set<String>? = null): DeviceProfile {
    val tuning = settings.preferences().tuning
    val bitrate = settings.preferences().deviceSettings().maxStreamingBitrate
    // Decoder codec names are FFmpeg's names used by Jellyfin. Lists match the source's
    // actual codec; a decoder of another media type cannot invent a missing codec.
    // Keep every real decoder (including FFV1/ProRes), not an Android-shaped whitelist.
    val video = (availableCodecs ?: setOf("h264", "hevc", "vp8", "vp9", "av1", "mpeg2video", "mpeg4", "vc1")).filterNot { tuning.convert.av1 && it in AV1_DECODERS }.sorted().joinToString(",")
    val audio = (availableCodecs ?: setOf("aac", "ac3", "eac3", "truehd", "dts", "flac", "alac", "opus", "vorbis", "mp3", "mp2", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le")).sorted().joinToString(",")
    // mpv's decoder-list reports FFmpeg video/audio decoders, not the separate
    // libass/text-subtitle pipeline. Negotiate known text tracks as URL delivery
    // and bitmap tracks only when embedded in a format mpv can render.
    // Start with text-only profiles. Selected bitmap tracks get a targeted
    // profile after PlaybackInfo identifies their codec.
    val subtitleDeliveryProfiles = DESKTOP_EXTERNAL_TEXT_SUBTITLE_FORMATS.sorted().map { SubtitleProfile(it, SubtitleDeliveryMethod.External) }
    return DeviceProfile(
        // Not shown: device profile name sent to the server.
        name = "Pictureshow Desktop libmpv", maxStreamingBitrate = bitrate, maxStaticBitrate = bitrate,
        directPlayProfiles = listOf(DirectPlayProfile("mkv,matroska,mp4,m4v,mov,avi,ts,mpegts,m2ts,webm,mpg,mpeg,ogv,asf,wmv", audio, video, DlnaProfileType.Video)),
        transcodingProfiles = listOf(TranscodingProfile("ts", DlnaProfileType.Video, when {
            availableCodecs != null && "hevc" !in availableCodecs || tuning.convertedFormat == ConvertedFormat.H264 -> "h264"
            tuning.convertedFormat == ConvertedFormat.Hevc -> "hevc,h264"
            // Repacking must not turn into converting: a picture that can be copied is.
            else -> if (tuning.playOriginals) "h264" else "h264,hevc"
        }, listOf("aac", "ac3", "mp3").filter { availableCodecs == null || it in availableCodecs }.joinToString(","), MediaStreamProtocol.Hls, maxAudioChannels = "8", minSegments = 1, segmentLength = 3, conditions = if (tuning.convert.fourK) FULL_HD else emptyList())),
        codecProfiles = listOf(CodecProfile(CodecType.Video, conditions = listOf(ProfileCondition(ProfileConditionType.EqualsAny, ProfileConditionValue.VideoRangeType, "SDR|HDR10|HDR10Plus|HLG|DOVIWithHDR10|DOVIWithHLG|DOVIWithSDR")) +
            if (tuning.convert.fourK) FULL_HD else emptyList())),
        subtitleProfiles = subtitleDeliveryProfiles
    )
}

/** TOUCH-17. */
internal const val HELD_SPEED = 2f
