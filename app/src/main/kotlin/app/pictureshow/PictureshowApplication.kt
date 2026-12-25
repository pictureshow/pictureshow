package app.pictureshow

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.datastore.preferences.preferencesDataStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.JellyfinClient
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.JvmServerDiscovery
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.SearchKind
import app.pictureshow.core.SearchService
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.tr
import app.pictureshow.core.watchOwedCancellations
import coil3.ImageLoader
import coil3.SingletonImageLoader
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

internal val Application.preferences by preferencesDataStore("pictureshow")

/** Use the same physical TV name for catalog, reports and streaming requests. */
internal fun deviceDisplayName(context: android.content.Context): String = DeviceChoices(context).name ?: systemDeviceName(context)

/** This install as the server sees it now; asked for with each request, so a new name (SET-32) needs no restart. */
private fun Context.clientIdentity(id: String) = ClientIdentity(deviceDisplayName(this), id, BuildConfig.VERSION_NAME)

internal fun systemDeviceName(context: android.content.Context): String =
    runCatching { Settings.Global.getString(context.contentResolver, "device_name") }
        .getOrNull()?.takeIf(String::isNotBlank) ?: Build.MODEL

class PictureshowApplication :
    Application(),
    SingletonImageLoader.Factory {
    private var serverHeadersStore: ServerHeadersStore? = null

    /** AUTH-21: Coil image fetches share the origin-scoped custom HTTP headers interceptor. */
    override fun newImageLoader(context: Context): ImageLoader {
        val lookup = ServerHeadersLookup { url -> serverHeadersStore?.headersFor(url).orEmpty() }
        val okHttp = OkHttpClient.Builder()
            .addNetworkInterceptor(ServerHeadersInterceptor(lookup))
            .build()
        return ImageLoader.Builder(context)
            .components {
                addPictureLoading(okHttp)
            }
            .diskCache { pictureCache(context) }
            .apply { if (StartupProbe.enabled) eventListener(imageProbe()) }
            .build()
    }

    /** AUTH-18's away clock, which the touch player also tells about picture-in-picture. */
    internal var relockObserver: ProfileRelockObserver? = null
        private set
    internal val supporter by lazy {
        storeSupporterBilling(this)?.let { billing ->
            SupporterController(
                billing,
                SupporterStore(preferences),
                CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            )
        }
    }
    private var watchNext: WatchNextCoordinator? = null

    internal fun refreshWatchNext() {
        watchNext?.refresh()
    }
    override fun onCreate() {
        super.onCreate()
        StartupProbe.mark("app:onCreate")
        AppLanguage.load(this)
        // The first image lookup reads Coil's whole disk-cache journal under a lock (~1.1 s on the projector); do it now,
        // off the main thread, so Home's first cards don't wait on it.
        startImageDiskCacheWarmup(CoroutineScope(SupervisorJob() + Dispatchers.IO)) { SingletonImageLoader.get(this).diskCache }
        warmShades(CoroutineScope(SupervisorJob()))
        val dependencyGraph = startKoin {
            androidContext(this@PictureshowApplication)
            modules(
                module {
                    single { preferences }
                    single { ServerHeadersStore(get()) }
                    single { AccountStore(AccountPersistence(get(), get<ServerHeadersStore>())) }
                    single {
                        app.pictureshow.core.ProfileLockStore(ProfileLockPersistence(get()), app.pictureshow.core.JvmProfilePinHasher())
                    }
                    single {
                        HomeKeep(
                            java.io.File(noBackupFilesDir, "home"),
                            get(),
                            CoroutineScope(SupervisorJob() + Dispatchers.Default),
                            playing = {
                                withContext(Dispatchers.Main) { PlaybackMediaSession.open || get<MusicHost>().state.value.sounding }
                            },
                            opening = { account, home ->
                                // A viewer with a PIN gets their pictures once it is typed, not before.
                                val lock = get<app.pictureshow.core.ProfileLockStore>()
                                lock.load()
                                if (lock.lock(account.key) == null) warmKeptHomePictures(this@PictureshowApplication, account, home)
                            }
                        )
                    }
                    single { SeerrStore(get()) }
                    single { DeviceIdentityStore(get()) }
                    single { PlaybackPreferencesStore(get()) }
                    single { AndroidOfflineForeground(this@PictureshowApplication) }
                    single {
                        val store = get<DeviceIdentityStore>()
                        OfflineEngine(
                            this@PictureshowApplication,
                            get(),
                            {
                                app.pictureshow.core.ClientIdentity(
                                    deviceDisplayName(this@PictureshowApplication),
                                    store.getOrCreate(),
                                    BuildConfig.VERSION_NAME
                                )
                            },
                            get<AndroidOfflineForeground>()
                        )
                    }
                    single<ServerDiscovery> { JvmServerDiscovery() }
                    single { TvJoining(this@PictureshowApplication, get(), get(), get(), get<ServerHeadersStore>()) }
                    // Lazy on purpose: only the touch interface ever resolves it, and it reaches the Cast SDK later still.
                    single { castSenderHost(this@PictureshowApplication, get(), get()) }
                    single {
                        val store = get<DeviceIdentityStore>()
                        val http = get<HttpClient>()
                        suspend fun remote() = app.pictureshow.core.control.RemoteClient(
                            http,
                            clientIdentity(store.getOrCreate())
                        )
                        RemoteControllerHost(
                            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate),
                            object : RemoteControllerGateway {
                                override suspend fun targets(account: Account) = remote().targets(account)
                                override suspend fun send(account: Account, request: app.pictureshow.core.control.RemoteRequest) =
                                    remote().send(account, request)
                            },
                            android.os.SystemClock::elapsedRealtime
                        )
                    }
                    single {
                        val store = get<DeviceIdentityStore>()
                        val http = get<HttpClient>()
                        suspend fun identity(account: Account) = clientIdentity(store.getOrCreate()).forAccount(account)
                        val headers = get<ServerHeadersStore>()
                        // Custom headers ride on the upgrade request (network interceptors don't run for WebSockets);
                        // never follow a redirect with them (OkHttpRemoteSocketFactory enforces this too).
                        val wsHttp = OkHttpClient.Builder()
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build()
                        RemoteTargetHost(
                            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate),
                            OkHttpRemoteSocketFactory(wsHttp, headers),
                            register = { account, commands ->
                                app.pictureshow.core.control.RemoteClient(http, identity(account))
                                    .registerTarget(account, commands.isNotEmpty(), commands)
                            },
                            authorization = { account ->
                                app.pictureshow.core.AuthorizationHeader.build(identity(account), account.accessToken)
                            },
                            nowMs = android.os.SystemClock::elapsedRealtime,
                            trace = PlaybackDiagnostics::write,
                            admitted = get<app.pictureshow.core.ProfileLockStore>().let { lock -> { account -> lock.admits(account.key) } }
                        )
                    }
                    single {
                        val http = get<HttpClient>()
                        val store = get<DeviceIdentityStore>()
                        suspend fun client() = app.pictureshow.core.sync.SyncClient(
                            http,
                            clientIdentity(store.getOrCreate())
                        )
                        SyncPlayHost(
                            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate),
                            object : SyncPlayGateway {
                                override suspend fun groups(account: Account) = client().groups(account)
                                override suspend fun title(account: Account, itemId: String): app.pictureshow.core.ClientResult<String?> =
                                    when (val item = get<CatalogService>().item(account, itemId)) {
                                        is app.pictureshow.core.ClientResult.Success -> app.pictureshow.core.ClientResult.Success(
                                            item.value.name
                                        )
                                        is app.pictureshow.core.ClientResult.Failure -> item
                                    }
                                override suspend fun access(account: Account) = client().access(account)
                                override suspend fun time(account: Account) = client().utcTime(account)
                                override suspend fun send(account: Account, request: app.pictureshow.core.sync.SyncRequest) =
                                    client().send(account, request)
                            },
                            diagnosticSink = { line -> android.util.Log.d("PictureshowSync", line) }
                        )
                    }
                    single {
                        createApiHttpClient(get<ServerHeadersStore>())
                    }
                    single<JellyfinService> {
                        PersistentIdentityService(get(), get(), { deviceDisplayName(this@PictureshowApplication) })
                    }
                    single<app.pictureshow.core.livetv.LiveTvService> {
                        app.pictureshow.core.livetv.LiveTvClient(
                            get(),
                            { ClientIdentity(deviceDisplayName(this@PictureshowApplication), "live-tv", BuildConfig.VERSION_NAME) },
                            LivePendingStore(this@PictureshowApplication)
                        )
                    }
                    viewModel { (account: Account) -> LiveTvViewModel(account, get()) }
                    viewModel { (account: Account) -> SeerrViewModel(account, get()) }
                    single<CatalogService> { get<JellyfinService>() as CatalogService }
                    single<app.pictureshow.core.music.MusicService> { get<JellyfinService>() as app.pictureshow.core.music.MusicService }
                    single { MusicPhotoFinder(get()) }
                    single { MusicLyricsFinder(get()) }
                    single<MusicGateway> {
                        val application = this@PictureshowApplication
                        val identity = get<DeviceIdentityStore>()
                        val http = get<HttpClient>()
                        val decoders by lazy {
                            DeviceCapabilityProbe(application).use { probe -> probe.snapshot().audioDecoders.map { it.codec }.toSet() }
                        }
                        ClientMusicGateway(
                            client = { account ->
                                app.pictureshow.core.playback.PlaybackClient(
                                    http,
                                    app.pictureshow.core.ClientIdentity(
                                        deviceDisplayName(application),
                                        identity.getOrCreate(),
                                        BuildConfig.VERSION_NAME
                                    ).forAccount(account)
                                )
                            },
                            music = get(),
                            decoders = { decoders }
                        )
                    }
                    single {
                        val application = this@PictureshowApplication
                        val playbackPreferences = get<PlaybackPreferencesStore>()
                        val controller = get<RemoteControllerHost>()
                        MusicHost(
                            application,
                            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate),
                            get(),
                            MusicStore(application),
                            get(),
                            preferences = playbackPreferences::read,
                            remoteAttached = { controller.state.value.controller?.target?.name },
                            remoteTarget = { get<RemoteTargetHost>() },
                            admitted = get<app.pictureshow.core.ProfileLockStore>().let { lock -> { account -> lock.admits(account.key) } },
                            local = EngineMusicLocal(get())
                        )
                    }
                    single<app.pictureshow.core.UserConfigurationService> {
                        get<JellyfinService>() as app.pictureshow.core.UserConfigurationService
                    }
                    viewModel { (account: Account, session: CatalogSession) -> SearchViewModel(account, session, get()) }
                    viewModel { (account: Account, item: app.pictureshow.core.MediaItem, session: CatalogSession) ->
                        PersonViewModel(account, item, session)
                    }
                    viewModel { (account: Account, item: app.pictureshow.core.MediaItem, session: CatalogSession) ->
                        DetailDiscoveryViewModel(account, item, session)
                    }
                    viewModel { parameters ->
                        PhotoViewerViewModel(parameters.get(), parameters.get(), parameters[2], parameters[3], parameters.get())
                    }
                    viewModel { SessionViewModel(get(), get()) }
                    viewModel { parameters ->
                        MusicLibraryViewModel(parameters.get(), parameters.get(), get(), get(), parameters.getOrNull<Boolean>() ?: true)
                    }
                    viewModel { parameters ->
                        val account: Account = parameters.get()
                        val item: app.pictureshow.core.MediaItem = parameters.get()
                        val role: String = parameters[2]
                        val library: String = parameters[3]
                        val session: CatalogSession = parameters.get()
                        MusicDetailViewModel(
                            account,
                            item,
                            app.pictureshow.core.music.ArtistRole.entries.firstOrNull { it.name == role }
                                ?: app.pictureshow.core.music.ArtistRole.ALBUM_ARTIST,
                            library.ifBlank { null },
                            get(),
                            get(),
                            session
                        )
                    }
                    viewModel { (account: Account, items: List<String>) -> MusicPlaylistPickerViewModel(account, items, get()) }
                    viewModel { (account: Account) -> PlaybackSettingsViewModel(account, get(), get(), get()) }
                    viewModel { ServerViewModel(get(), get(), get()) }
                    viewModel { (server: Server, saved: androidx.lifecycle.SavedStateHandle) ->
                        LoginViewModel(server, get(), get(), get(), saved)
                    }
                    viewModel { (server: Server, saved: androidx.lifecycle.SavedStateHandle) ->
                        QuickConnectViewModel(server, get(), get(), saved, get())
                    }
                    viewModel { AccountsViewModel(get(), get()) }
                    viewModel { (account: Account) -> HomeViewModel(account, get(), get()) }
                    viewModel { (account: Account, session: CatalogSession) -> CatalogHomeViewModel(account, session, get()) }
                    viewModel { params ->
                        CatalogGridViewModel(
                            params.values[0] as Account,
                            params.values[1] as app.pictureshow.core.MediaItem,
                            params.values[2] as CatalogSession,
                            // BROWSE-08: a library tab or genre page; the plain grid passes three.
                            params.values.getOrNull(3) as? GridScope ?: GridScope()
                        )
                    }
                    viewModel { (account: Account, item: app.pictureshow.core.MediaItem, session: CatalogSession) ->
                        val context = androidContext()
                        CatalogDetailViewModel(account, item, session) {
                            (
                                context.getSystemService(android.content.Context.CAPTIONING_SERVICE) as?
                                    android.view.accessibility.CaptioningManager
                                )?.isEnabled == true
                        }
                    }
                }
            )
        }
        val koin = dependencyGraph.koin
        val headersStore = koin.get<ServerHeadersStore>()
        serverHeadersStore = headersStore
        PlaybackMedia.headersLookup = headersStore
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { headersStore.load() } }
        // Now, so the viewer's last Home is in memory by the time its page is first drawn.
        koin.get<HomeKeep>().start()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            watchOwedCancellations(koin.get()) { koin.get<JellyfinService>() }
        }
        val lock = koin.get<app.pictureshow.core.ProfileLockStore>()
        followMotionSetting(this)
        if (usesTvInterface(this) && !BuildConfig.FIRE_TV) {
            watchNext = WatchNextCoordinator(
                this,
                dependencyGraph.koin.get(),
                dependencyGraph.koin.get(),
                admitted = { lock.admits(it.key) },
                lockChanges = kotlinx.coroutines.flow.combine(lock.unlocked, lock.locks) { _, _ -> },
                prepare = lock::load,
                titles = { DeviceChoices(this).launcher }
            ).also { it.start() }
        }
        // AUTH-18: five minutes with no Pictureshow screen visible locks again. The process lifecycle stops only when
        // nothing of ours is on screen, so the in-app screensaver and picture-in-picture never count as away.
        // A relock also ends what kept going while away: music and its controls, being a remote target, and following a
        // Watch-together group. The open video goes with the screens the lock replaces.
        relockObserver = ProfileRelockObserver(lock, onRelock = { profileRelocked(lock, koin.get(), koin.get(), koin.get()) })
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(requireNotNull(relockObserver))
        val remoteTarget = koin.get<RemoteTargetHost>()
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            kotlinx.coroutines.flow.combine(lock.unlocked, lock.locks) { _, _ -> }.collect { remoteTarget.lockChanged() }
        }
        StartupProbe.mark("app:onCreate-end")
    }
}

/**
 * AUTH-18: what a relock ends besides the screens, when the viewer on screen is really behind its PIN (a viewer with
 * none, or with the opening question off, carries on). Being a remote target follows the lock state on its own.
 */
internal fun profileRelocked(lock: app.pictureshow.core.ProfileLockStore, accounts: AccountStore, music: MusicHost, sync: SyncPlayHost) {
    if (lock.admits(accounts.snapshots.value.currentAccount?.key)) return
    music.lockOut()
    sync.background()
}

/** Avoid blocking Application.onCreate on a disk read just to construct the protocol client. */
internal class PersistentIdentityService(
    private val http: HttpClient,
    private val identity: DeviceIdentityStore,
    /** Asked for with every request, so a new name (SET-32) needs no restart. */
    private val deviceName: () -> String,
    private val createAuthHttp: (ServerHeadersLookup) -> HttpClient = ::createApiHttpClient
) : JellyfinService,
    CatalogService,
    SearchService,
    app.pictureshow.core.music.MusicService,
    app.pictureshow.core.UserConfigurationService {
    internal suspend fun <T> withHeaders(lookup: ServerHeadersLookup, call: suspend (JellyfinService) -> T): T {
        val authHttp = createAuthHttp(lookup)
        try {
            return call(PersistentIdentityService(authHttp, identity, deviceName))
        } finally {
            authHttp.close()
        }
    }

    private suspend fun client(deviceId: String? = null): JellyfinClient = withContext(Dispatchers.IO) {
        JellyfinClient(
            http,
            ClientIdentity(deviceName(), deviceId?.takeIf(String::isNotBlank) ?: identity.getOrCreate(), BuildConfig.VERSION_NAME)
        )
    }

    private suspend fun <T> call(deviceId: String? = null, block: suspend (JellyfinClient) -> ClientResult<T>): ClientResult<T> = try {
        block(client(deviceId))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ClientResult.Failure(identityError())
    }

    override suspend fun music(account: Account, request: app.pictureshow.core.music.MusicRequest) =
        call(account.deviceId) { it.music(account, request) }

    override suspend fun instantMix(account: Account, item: String) = call(account.deviceId) { it.instantMix(account, item) }

    override suspend fun lyrics(account: Account, song: String) = call(account.deviceId) { it.lyrics(account, song) }

    override suspend fun playlistCanEdit(account: Account, playlist: String) =
        runCatching { client(account.deviceId) }.getOrNull()?.playlistCanEdit(account, playlist) ?: false

    private suspend fun playlistWrite(account: Account, block: suspend (JellyfinClient) -> app.pictureshow.core.music.PlaylistWrite) =
        runCatching { client(account.deviceId) }.getOrNull()?.let { block(it) } ?: app.pictureshow.core.music.PlaylistWrite("failed")

    override suspend fun createPlaylist(account: Account, name: String, items: List<String>, isPublic: Boolean) =
        playlistWrite(account) { it.createPlaylist(account, name, items, isPublic) }

    override suspend fun renamePlaylist(account: Account, playlist: String, name: String) =
        playlistWrite(account) { it.renamePlaylist(account, playlist, name) }

    // A playlist's card collage is drawn from its first entries, so any change to them redraws it (BROWSE-09).
    override suspend fun addToPlaylist(account: Account, playlist: String, items: List<String>) =
        playlistWrite(account) { it.addToPlaylist(account, playlist, items) }
            .also { app.pictureshow.ui.CollageCache.forget(account.key, playlist) }

    override suspend fun removeFromPlaylist(account: Account, playlist: String, entries: List<String>) =
        playlistWrite(account) { it.removeFromPlaylist(account, playlist, entries) }
            .also { app.pictureshow.ui.CollageCache.forget(account.key, playlist) }

    override suspend fun movePlaylistEntry(account: Account, playlist: String, entry: String, index: Int) =
        playlistWrite(account) { it.movePlaylistEntry(account, playlist, entry, index) }
            .also { app.pictureshow.ui.CollageCache.forget(account.key, playlist) }

    override suspend fun probe(address: String) = call { it.probe(address) }
    override suspend fun publicUsers(server: Server) = call { it.publicUsers(server) }
    override suspend fun authenticate(server: Server, username: String, password: String) =
        call { client(newSignInId()).authenticate(server, username, password) }
    override suspend fun quickConnectEnabled(server: Server) = call { it.quickConnectEnabled(server) }
    override fun quickConnect(server: Server) = quickConnect(server, null) {}
    override fun quickConnect(
        server: Server,
        pending: app.pictureshow.core.PendingQuickConnect?,
        onPending: (app.pictureshow.core.PendingQuickConnect?) -> Unit
    ) = kotlinx.coroutines.flow.flow {
        val resolved = try {
            client(pending?.deviceId?.takeIf(String::isNotBlank) ?: if (pending == null) newSignInId() else null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(QuickConnectState.Failed(identityError()))
            return@flow
        }
        resolved.quickConnect(server, pending, onPending).collect {
            // A pre-upgrade pending code is still bound to the legacy install identity.
            emit(
                if (pending != null && pending.deviceId.isNullOrBlank() && it is QuickConnectState.Authorized) {
                    QuickConnectState.Authorized(it.account.copy(deviceId = null))
                } else {
                    it
                }
            )
        }
    }
    override suspend fun authorizeQuickConnect(account: Account, code: String): app.pictureshow.core.QuickConnectApprovalResult = try {
        client(account.deviceId).authorizeQuickConnect(account, code)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        app.pictureshow.core.QuickConnectApprovalResult.FAILED
    }
    override suspend fun me(account: Account) = call(account.deviceId) { it.me(account) }
    override suspend fun ownsServer(account: Account): Boolean? =
        (call(account.deviceId) { client -> ClientResult.Success(client.ownsServer(account)) } as? ClientResult.Success)?.value
    override suspend fun separateDevice(account: Account) = call(account.deviceId) {
        it.renewDevice(account, java.util.UUID.randomUUID().toString())
    }
    override suspend fun logout(account: Account) = call(account.deviceId) { it.logout(account) }
    override suspend fun configuration(account: Account) = call(account.deviceId) { it.configuration(account) }
    override suspend fun saveConfiguration(account: Account, configuration: app.pictureshow.core.UserConfiguration) =
        call(account.deviceId) { it.saveConfiguration(account, configuration) }

    override suspend fun search(account: Account, query: String, kind: SearchKind) = call(account.deviceId) {
        it.search(account, query, kind)
    }
    override suspend fun searchAncestors(account: Account, itemId: String) = call(account.deviceId) { it.searchAncestors(account, itemId) }
    override suspend fun personItems(account: Account, personId: String, startIndex: Int, limit: Int) =
        call(account.deviceId) { it.personItems(account, personId, startIndex, limit) }

    override suspend fun displayPreferences(account: Account) = call(account.deviceId) { it.displayPreferences(account) }
    override suspend fun saveDisplayPreferences(account: Account, document: kotlinx.serialization.json.JsonObject) =
        call(account.deviceId) { it.saveDisplayPreferences(account, document) }
    override suspend fun facets(account: Account, parentId: String) = call(account.deviceId) { it.facets(account, parentId) }

    override suspend fun languages(account: Account, library: app.pictureshow.core.MediaItem) =
        call(account.deviceId) { it.languages(account, library) }
    override suspend fun namedItems(account: Account, kind: String, parentId: String, term: String, startIndex: Int) =
        call(account.deviceId) { it.namedItems(account, kind, parentId, term, startIndex) }

    override suspend fun views(account: Account) = call(account.deviceId) { it.views(account) }
    override suspend fun resume(account: Account) = call(account.deviceId) { it.resume(account) }
    override suspend fun libraryResume(account: Account, parentId: String) = call(account.deviceId) { it.libraryResume(account, parentId) }
    override suspend fun nextUp(account: Account, seriesId: String?) = call(account.deviceId) { it.nextUp(account, seriesId) }
    override suspend fun libraryNextUp(account: Account, parentId: String) = call(account.deviceId) { it.libraryNextUp(account, parentId) }
    override suspend fun nextUpRow(account: Account, rule: app.pictureshow.core.NextUpRule, parentId: String) =
        call(account.deviceId) { it.nextUpRow(account, rule, parentId) }

    override suspend fun themeSongs(account: Account, itemId: String) = call(account.deviceId) { it.themeSongs(account, itemId) }

    override suspend fun favoritePeople(account: Account, limit: Int) = call(account.deviceId) { it.favoritePeople(account, limit) }
    override suspend fun latest(account: Account, parentId: String) = call(account.deviceId) { it.latest(account, parentId) }
    override suspend fun items(account: Account, query: BrowseQuery) = call(account.deviceId) { it.items(account, query) }
    override suspend fun sortNames(account: Account, query: BrowseQuery) = call(account.deviceId) { it.sortNames(account, query) }
    override suspend fun localTrailers(account: Account, id: String) = call(account.deviceId) { it.localTrailers(account, id) }
    override suspend fun specialFeatures(account: Account, id: String) = call(account.deviceId) { it.specialFeatures(account, id) }
    override suspend fun similar(account: Account, id: String) = call(account.deviceId) { it.similar(account, id) }
    override suspend fun screensaverItems(account: Account) = call(account.deviceId) { it.screensaverItems(account) }
    override suspend fun parentalRatings(account: Account) = call(account.deviceId) { it.parentalRatings(account) }
    override suspend fun photos(account: Account, parentId: String, sortBy: String, descending: Boolean) =
        call(account.deviceId) { it.photos(account, parentId, sortBy, descending) }
    override suspend fun movieRecommendations(account: Account, parentId: String, categoryLimit: Int, itemLimit: Int) =
        call(account.deviceId) { it.movieRecommendations(account, parentId, categoryLimit, itemLimit) }
    override suspend fun suggestions(account: Account, itemTypes: String, limit: Int) =
        call(account.deviceId) { it.suggestions(account, itemTypes, limit) }
    override suspend fun historyItems(
        account: Account,
        parentId: String,
        includeItemTypes: String,
        filters: String,
        sortBy: String,
        limit: Int
    ) = call(account.deviceId) { it.historyItems(account, parentId, includeItemTypes, filters, sortBy, limit) }
    override suspend fun itemsWithPeople(account: Account, ids: List<String>) = call(account.deviceId) { it.itemsWithPeople(account, ids) }
    override suspend fun nextUpAll(account: Account, parentId: String, limit: Int) =
        call(account.deviceId) { it.nextUpAll(account, parentId, limit) }
    override suspend fun item(account: Account, id: String) = call(account.deviceId) { it.item(account, id) }
    override suspend fun seasons(account: Account, seriesId: String) = call(account.deviceId) { it.seasons(account, seriesId) }
    override suspend fun episodes(account: Account, seriesId: String, seasonId: String) =
        call(account.deviceId) { it.episodes(account, seriesId, seasonId) }
    override suspend fun episodesAfter(account: Account, seriesId: String, seasonId: String, itemId: String, limit: Int) =
        call(account.deviceId) { it.episodesAfter(account, seriesId, seasonId, itemId, limit) }
    override suspend fun played(account: Account, id: String, value: Boolean, at: String?) =
        call(account.deviceId) { it.played(account, id, value, at) }
    override suspend fun favorite(account: Account, id: String, value: Boolean) = call(account.deviceId) { it.favorite(account, id, value) }
    override suspend fun resumePoint(account: Account, id: String, positionTicks: Long) =
        call(account.deviceId) { it.resumePoint(account, id, positionTicks) }

    private suspend fun newSignInId(): String {
        // Check identity storage before starting sign-in; legacy accounts continue to use its saved id.
        identity.getOrCreate()
        return java.util.UUID.randomUUID().toString()
    }

    private fun identityError() =
        ClientError(ErrorKind.LOCAL_STORAGE, tr("Could not read this device's identity. Restart Pictureshow and try again."))
}
