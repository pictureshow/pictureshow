/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.net.Uri
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.cast.CastPlayItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.castIsCasting
import app.pictureshow.core.cast.castPlayItem
import app.pictureshow.core.cast.castSwitchState
import app.pictureshow.core.cast.castTitleRequest
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.tr
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

/** Sign-in steps, every playing route (downloaded or streamed) and the photo viewer own the whole screen. */
internal fun touchShowsNavigation(route: String?, signedIn: Boolean): Boolean = signedIn &&
    route != null &&
    route !in listOf("waiting", "servers") &&
    !route.startsWith("login?") &&
    !route.startsWith("quick?") &&
    !touchOwnsScreen(route)

/** Routes that draw edge to edge with no app bars over them: the players and the photo viewer (PHOTO-01). */
internal fun touchOwnsScreen(route: String?): Boolean = isPlayerRoute(route) || route?.startsWith("photo?") == true

/** The system's splash stays up at most this long on its own account; past it the app draws the mark itself. */
private const val SPLASH_HOLD_MS = 2_500L

/** From Android 12 the system's splash fades out over the first frame; before, that frame simply replaces it. */
internal val splashFades = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

/**
 * While composed, keeps the window from drawing its first frame, so the system's splash stays until a real page is ready:
 * without it a cold start went splash, blank, "Loading…", blank, Home.
 */
@Composable
internal fun HoldSplash(untilUptimeMs: Long) {
    val view = LocalView.current
    DisposableEffect(view) {
        val hold = ViewTreeObserver.OnPreDrawListener { SystemClock.uptimeMillis() >= untilUptimeMs }
        view.viewTreeObserver.addOnPreDrawListener(hold)
        onDispose { view.viewTreeObserver.removeOnPreDrawListener(hold) }
    }
}

@Composable
internal fun TouchPictureshow(
    session: SessionViewModel = koinViewModel(),
    searchEntry: String? = null,
    consumeSearchEntry: () -> Unit = {},
    playbackEntry: ParsedPlaybackEntry? = null,
    entrySequence: Long = 0,
    consumePlaybackEntry: () -> Unit = {}
) {
    val state by session.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val exitPlayback = rememberPlaybackExit(nav)
    val backStackEntry by nav.currentBackStackEntryAsState()
    val context = LocalContext.current
    val catalogService: CatalogService = koinInject()
    val accounts: AccountStore = koinInject()
    val offlineEngine = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>()
    LaunchedEffect(offlineEngine) { offlineEngine?.start() }
    val catalog =
        remember(state.snapshot.currentKey, state.snapshot.currentAccount?.accessToken) {
            CatalogSession(catalogService, accounts) {
                // Touch catalog has no TV launcher channels.
            }.also { session ->
                val viewer = state.snapshot.currentAccount
                session.onPlaceReplaced = { id -> viewer?.let { offlineEngine?.placeReplaced(it, id) } }
            }
        }
    val holdUntil = remember { SystemClock.uptimeMillis() + SPLASH_HOLD_MS }
    if (state.loading) {
        HoldSplash(holdUntil)
        StartupMark()
        return
    }
    if (state.error != null) {
        TouchShell(false, null, {}) {
            TouchPage("Pictureshow") {
                TouchMessage(state.error)
                TouchAction(tr("Retry"), onClick = session::load)
            }
        }
        return
    }
    // AUTH-16: see the TV host. Nothing below (rows, deep links, playback entries) composes while locked.
    var pendingPassword by remember { mutableStateOf<app.pictureshow.core.Account?>(null) }
    // Who an outside entry (Watch Next, a link, Assistant) arrived for, noted before the lock can change who is current.
    val entryHeldFor by rememberSaveable(entrySequence) { mutableStateOf(state.snapshot.currentKey) }
    // New with every outside entry: a scanned code, and the PIN typed at the lock after it came.
    val scanned = remember(entrySequence) { ScannedCode() }
    WhenAppLeaves(scanned::drop)
    if (profileLockGate(state.snapshot, accounts, tv = false, onTyped = scanned::unlocked) { pendingPassword = it }) return
    // Navigation restores its own stack. Save the identity that installed it too: the first
    // composition after recreation is not an account change. Do not put credentials in saved state.
    var landingApplied by rememberSaveable(state.snapshot.currentKey) { mutableStateOf(false) }
    var accountInstalled by rememberSaveable { mutableStateOf(false) }
    var installedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var installedExpired by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // Credentials stay in memory. Recreated navigation already belongs to the loaded account.
    var installedToken by remember { mutableStateOf(state.snapshot.currentAccount?.accessToken) }
    val route = backStackEntry?.destination?.route
    // A new device stood on "Add a device" when somebody went on to Quick Connect.
    var newDeviceHere by remember { mutableStateOf(false) }
    var splashHeld by remember { mutableStateOf(true) }
    if (splashHeld) HoldSplash(holdUntil)
    LaunchedEffect(route) {
        if (route == null || route == "waiting") return@LaunchedEffect
        // The route changes a frame before its page is composed; letting go at once drew the bar over nothing.
        repeat(2) { withFrameNanos { } }
        splashHeld = false
    }
    val signedIn = state.snapshot.currentAccount?.expired == false
    // Closing a player changes the route some frames before its page replaces the picture. Until the player has really left,
    // the screen is still its own, or the app's bars flash beside the last picture.
    val shownEntries by nav.visibleEntries.collectAsStateWithLifecycle()
    val inPlayer = touchOwnsScreen(route) || shownEntries.any { touchOwnsScreen(it.destination.route) }
    val showNavigation = touchShowsNavigation(route, signedIn) && !inPlayer
    val sync: SyncPlayHost = koinInject()
    val player = rememberMusicPlayerSheet()
    // Anything that opens a page opens it on top: a page under the player would look like a press that did nothing.
    var playerOver by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(backStackEntry?.id) {
        if (playerOver != null && playerOver != backStackEntry?.id) player.close()
        playerOver = backStackEntry?.id
    }
    SyncPlayCoordinator(state.snapshot.currentAccount, catalog, onMusicOpen = { player.open() }) { navigatePlaybackEntry(nav, it) }
    val remoteTarget: RemoteTargetHost = koinInject()
    val remote: RemoteControllerHost = koinInject()
    val remoteState by remote.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.snapshot.currentAccount) { remote.bind(state.snapshot.currentAccount) }
    LifecycleResumeEffect(remote) {
        remote.setForeground(true)
        onPauseOrDispose { remote.setForeground(false) }
    }
    val cast: CastSenderHost = koinInject()
    val castState by cast.state.collectAsStateWithLifecycle()
    DisposableEffect(cast, sync) {
        cast.beforeExternalRoute = sync::confirmExternalRoute
        onDispose { cast.beforeExternalRoute = null }
    }
    LaunchedEffect(state.snapshot.currentAccount) { cast.bind(state.snapshot.currentAccount) }
    LifecycleResumeEffect(cast) {
        cast.setForeground(true)
        onPauseOrDispose { cast.setForeground(false) }
    }
    // What the viewer asked to play while choosing. Picking runs it once; closing the chooser forgets it.
    var remotePending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var remoteWays by remember { mutableStateOf<ChooserWays?>(null) }
    fun chooseRemote(castRequest: CastPlayRequest? = null, ways: ChooserWays? = null, then: (() -> Unit)?) {
        remotePending = then
        remoteWays = ways
        cast.openChooser(castRequest)
    }
    // The header's button opens the same list with nothing waiting to play.
    var everywhere by remember { mutableStateOf(false) }
    val syncState by sync.state.collectAsStateWithLifecycle()
    LaunchedEffect(castState.chooserOpen) {
        remote.setPicker(castState.chooserOpen)
        if (!castState.chooserOpen) everywhere = false
    }
    if (castState.chooserOpen) {
        TouchPlayOnDialog(
            remoteState,
            castState,
            cast,
            attachRemote = remote::attach,
            pendingRemote = { remotePending },
            forgetPending = {
                remotePending = null
                remoteWays = null
            },
            openRemote = { if (nav.currentBackStackEntry?.destination?.route != "remote") nav.navigate("remote") },
            openCast = { nav.navigate("cast") { launchSingleTop = true } },
            ways = remoteWays,
            everywhere = everywhere,
            onDetachRemote = remote::detach,
            watchTogether = ChooserWatchTogether(syncState.groupName?.takeIf { syncState.groupId != null }, sync::show)
                .takeIf { everywhere || cast.chooserRequest?.local != null }
        )
    }
    val music: MusicHost = koinInject()
    LaunchedEffect(music, cast) { music.bindCast(cast) }
    val playElsewhere: (MusicPlay) -> Unit = { play ->
        val tracks = play.tracks.drop(play.start ?: 0)
        if (remoteState.controller?.phase == "attached") {
            remote.playNow(tracks.map(MusicTrack::id))
        } else {
            cast.openChooser(
                CastPlayRequest(
                    tracks.map {
                        CastPlayItem(
                            it.id,
                            it.title,
                            it.artUrl,
                            it.durationTicks?.let { ticks ->
                                ticks / 10_000
                            },
                            music = true,
                            artist = it.artist,
                            album = it.album
                        )
                    },
                    shuffled = play.shuffle,
                    continueEpisodes = false,
                    onThisDevice = { music.playHere(play) }
                )
            )
        }
    }
    TouchMusicPrompts(music, playElsewhere)
    TouchCastAttention(castState, cast)
    TouchCastDroppedNotice(castState, cast)
    // Play here, or Resume here with no player left open: the receiver's position, in a new local player.
    LaunchedEffect(castState.localStart?.serial) {
        val start = castState.localStart ?: return@LaunchedEffect
        if (start.music) {
            music.resumeCast(start)
            player.open()
            cast.localStartHandled(start.serial)
            return@LaunchedEffect
        }
        val account = state.snapshot.currentAccount
        val item = account?.let { catalogService.item(it, start.itemId) } as? app.pictureshow.core.ClientResult.Success
        cast.localStartHandled(start.serial)
        item?.let { nav.navigate(playerRoute(it.value, start.positionMs)) }
    }
    // The shell subcomposes its content; keep effects with the host so its graph exists first.
    val seerrTabs = rememberSeerrConnection(state.snapshot.currentKey) != null
    // For translators: a tab at the foot of the phone's screen: films and shows asked for on Seerr. As short as you can.
    val requestsLabel = tr("Requests")
    val covered by remember { derivedStateOf { player.open >= 1f } }
    val litTab = rememberTouchLitTab(backStackEntry)
    // Tapping Settings while in it goes back to the groups, as it leaves any page opened from there.
    var settingsTaps by remember { mutableIntStateOf(0) }
    TouchShell(showNavigation, litTab, {
        if (it == "home") landingApplied = true
        if (it == "settings" && litTab == "settings") settingsTaps++
        selectTouchTab(nav, it)
    }, fullscreen = inPlayer || isSignInRoute(route), titlePage = route?.startsWith("item?") == true, above = {
        if (!inPlayer && !isSignInRoute(route)) TouchMusicBar(music, player) { player.open() }
        if (!inPlayer && route != "remote") TouchRemoteBar(remoteState, remote.now()) { nav.navigate("remote") { launchSingleTop = true } }
        if (!inPlayer && route != "cast") TouchCastBar(castState) { nav.navigate("cast") { launchSingleTop = true } }
        if (!inPlayer) TouchSyncStayReminder(route)
    }, tabs = if (seerrTabs) touchTabsWithRequests(requestsLabel) else touchTabs, covered = covered, over = {
        if (!inPlayer) {
            TouchMusicPlayer(music, player, catalog) { item, role ->
                player.close()
                nav.navigate(musicRoute(item, role))
            }
        }
    }) {
        LaunchedEffect(state.snapshot.currentKey, state.snapshot.currentAccount?.expired, state.snapshot.currentAccount?.accessToken) {
            val key = state.snapshot.currentKey
            val expired = state.snapshot.currentAccount?.expired
            val token = state.snapshot.currentAccount?.accessToken
            if (accountInstalled && installedKey == key && installedExpired == expired && installedToken == token) return@LaunchedEffect
            // Saved tab stacks retain their ViewModels and queries; they belong to this account.
            if (accountInstalled) nav.graph.forEach { nav.clearBackStack(it.id) }
            installedKey = key
            installedExpired = expired
            installedToken = token
            accountInstalled = true
            val destination = offlineStartRoute(accountDestination(state.snapshot), offlineEngine, state.snapshot.currentKey, context)
            nav.navigate(destination) {
                popUpTo(nav.graph.id) { inclusive = true }
                launchSingleTop = true
            }
            pendingPassword?.takeIf { key == null }?.let {
                pendingPassword = null
                nav.navigate(serverRoute("login", it.server) + "&username=${Uri.encode(it.user.name)}")
            }
        }
        // Account bootstrap above installs the normal graph first. An entry never waits for a future login.
        LaunchedEffect(entrySequence, state.snapshot.currentKey, state.snapshot.currentAccount?.accessToken) {
            val entry = playbackEntry ?: return@LaunchedEffect
            val account = state.snapshot.currentAccount?.takeUnless { it.expired }
            if (entry is ParsedPlaybackEntry.Join) {
                // Whoever is past the lock: the page asks, and names who the new screen signs in as.
                val trouble = when {
                    account == null -> tr("Sign in here first, then scan the code again.")
                    !joinWorks -> tr(
                        "This needs Android 8. On the new device, choose “Use a code”, then type the code here under Settings → Account."
                    )
                    entry.ticket == null -> tr("Pictureshow can't read this code. Scan it again, or update Pictureshow.")
                    else -> null
                }
                if (trouble != null) {
                    Toast.makeText(context, trouble, Toast.LENGTH_LONG).show()
                } else if (account != null && entry.ticket != null) {
                    scanned.came(entry.ticket, account.key)
                    nav.navigate(ADD_DEVICE_ROUTE) { launchSingleTop = true }
                }
                consumePlaybackEntry()
                return@LaunchedEffect
            }
            if (account == null || !entryForViewer(entryHeldFor, account.key)) {
                consumePlaybackEntry()
                return@LaunchedEffect
            }
            when (entry) {
                ParsedPlaybackEntry.Ignore, is ParsedPlaybackEntry.Join -> Unit

                ParsedPlaybackEntry.Invalid -> Toast.makeText(context, ENTRY_INVALID, Toast.LENGTH_SHORT).show()

                is ParsedPlaybackEntry.Play -> when (val resolved = resolvePlaybackEntry(entry.entry, account, catalog)) {
                    ResolvedPlaybackEntry.NormalStartup -> Unit

                    ResolvedPlaybackEntry.Unavailable -> {
                        Toast.makeText(context, ENTRY_UNAVAILABLE, Toast.LENGTH_SHORT).show()
                        nav.navigate("home") {
                            popUpTo(nav.graph.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    }

                    is ResolvedPlaybackEntry.Missing -> navigateMissingEntry(nav, resolved.item)

                    is ResolvedPlaybackEntry.Open -> navigatePlaybackEntry(nav, resolved)
                }
            }
            consumePlaybackEntry()
        }
        LaunchedEffect(entrySequence, state.snapshot.currentKey, state.snapshot.currentAccount?.accessToken) {
            val query = searchEntry ?: return@LaunchedEffect
            val destination = searchIntentDestination(state.snapshot, query)
            if (destination.startsWith("search?")) navigateSearchEntry(nav, query)
            consumeSearchEntry()
        }
        RemoteTargetBinding(state.snapshot.currentAccount, catalog, nav, remoteTarget)
        CardMenuHost(state.snapshot.currentAccount?.takeUnless { it.expired }, catalog, nav, touch = true)
        NavHost(
            navController = nav,
            startDestination = "waiting",
            enterTransition = { touchEnterTransition(initialState.destination.route) },
            exitTransition = { touchExitTransition(initialState.destination.route) }
        ) {
            offlineTouchScreens(nav, { state.snapshot.currentAccount }, { catalog }, music::beforeVideo, player::open)
            seerrTouchScreens(nav) { state.snapshot.currentAccount?.takeUnless { it.expired } }
            composable("waiting") { StartupMark() }
            composable("servers") { entry ->
                val vm: ServerViewModel = koinViewModel()
                val screen by vm.state.collectAsStateWithLifecycle()
                var editingHeaders by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { vm.scan() }
                val activity = LocalActivity.current
                DisposableEffect(vm, activity) { onDispose { vm.leave(preserveDrafts = activity?.isChangingConfigurations == true) } }
                LaunchedEffect(screen.connected) {
                    if (screen.connected != null) vm.consumeConnected()?.let { navigateToSignIn(nav, entry, it) }
                }
                if (editingHeaders) {
                    TouchServerHeadersDialog(
                        serverTitle = screen.address.trim().takeIf(String::isNotBlank)?.let { app.pictureshow.core.shortServerHost(it) },
                        savedNames = screen.draftHeaderNames,
                        onAdd = { vm.addDraftHeader(it) },
                        onRemove = { vm.removeDraftHeader(it) },
                        onDismiss = { editingHeaders = false }
                    )
                }
                val joining = rememberNewPhone()
                var joined by remember(entry) { mutableStateOf(false) }
                SignInCompletion(joined, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
                joining.picked?.let { picked ->
                    TouchJoinCode(joining, picked, { joined = true }) { connected, user -> navigateToSignIn(nav, entry, connected, user) }
                    return@composable
                }
                TouchServers(
                    screen,
                    state.snapshot,
                    vm::address,
                    vm::connect,
                    { nav.navigate(serverRoute("login", it)) },
                    vm::scan,
                    { nav.navigate("accounts") { launchSingleTop = true } },
                    onBack = if (nav.previousBackStackEntry != null) {
                        (
                            {
                                nav.popBackStack()
                                Unit
                            }
                            )
                    } else {
                        null
                    },
                    onCustomHeaders = { editingHeaders = true },
                    onLeave = vm::cancelConnect,
                    onDiscovered = vm::connectDiscovered,
                    signedIn = joining
                )
            }
            composable("accounts") { entry ->
                val vm: AccountsViewModel = koinViewModel()
                val headersStore = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ServerHeadersStore>() }
                val headerIssues by remember(headersStore) { headersStore?.issues ?: kotlinx.coroutines.flow.flowOf(HeaderIssues()) }
                    .collectAsStateWithLifecycle(HeaderIssues())
                val headerNames by remember(headersStore) { headersStore?.headerNames ?: kotlinx.coroutines.flow.flowOf(emptyMap()) }
                    .collectAsStateWithLifecycle(emptyMap())
                var headersForServer by remember { mutableStateOf<Server?>(null) }
                headersForServer?.let { target ->
                    if (headersStore != null) {
                        SavedServerHeadersDialog(
                            headersStore,
                            target,
                            state.snapshot.serverDisplayName(target),
                            tv = false,
                            onDismiss = { headersForServer = null }
                        )
                    }
                }
                val pinStore = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<app.pictureshow.core.ProfileLockStore>() }
                var pinFor by remember { mutableStateOf<app.pictureshow.core.Account?>(null) }
                pinFor?.takeIf { pinStore != null }?.let { target ->
                    ProfilePinDialog(
                        pinStore!!,
                        target.key,
                        target.user.name,
                        tv = false,
                        onUnlocked = {
                            pinFor = null
                            vm.select(target.key)
                        },
                        onPassword = {
                            pinFor = null
                            nav.navigate(serverRoute("login", target.server) + "&username=${Uri.encode(target.user.name)}")
                        },
                        onCancel = { pinFor = null }
                    )
                }
                val screen by vm.state.collectAsStateWithLifecycle()
                SignInCompletion(screen.selected, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
                TouchAccounts(
                    screen,
                    state.snapshot,
                    onSelect = { account ->
                        if (account.expired || account.signedOut) {
                            nav.navigate(serverRoute("login", account.server) + "&username=${Uri.encode(account.user.name)}")
                        } else if (profilePinOnSwitch(pinStore, account.key, state.snapshot.currentKey)) {
                            pinFor = account
                        } else {
                            vm.select(account.key)
                        }
                    },
                    onRemoveAccount = vm::removeAccount,
                    onRemoveServer = vm::removeServer,
                    onSignIn = { nav.navigate(serverRoute("login", it)) },
                    onAddServer = { nav.navigate("servers") },
                    onHeaders = headersStore?.let { { server -> headersForServer = server } },
                    headersLabel = { server ->
                        val count = app.pictureshow.core.serverHeaderOrigin(server.url)?.let { headerNames[it]?.size } ?: 0
                        customHeadersLabel(count, headerIssues.forDialog(server.url))
                    },
                    onBack = if (nav.previousBackStackEntry != null) {
                        (
                            {
                                nav.popBackStack()
                                Unit
                            }
                            )
                    } else {
                        null
                    }
                )
            }
            composable(
                "login?server={server}&username={username}",
                arguments = listOf(
                    navArgument("server") { type = NavType.StringType },
                    navArgument("username") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { entry ->
                val server = remember(entry) { Json.decodeFromString<Server>(requireNotNull(entry.arguments?.getString("server"))) }
                val vm: LoginViewModel = koinViewModel(parameters = { parametersOf(server, entry.savedStateHandle) })
                val screen by vm.state.collectAsStateWithLifecycle()
                SignInCompletion(screen.signedIn, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
                LaunchedEffect(entry) { vm.prefillUsername(entry.arguments?.getString("username").orEmpty()) }
                val activity = LocalActivity.current
                DisposableEffect(vm, activity) { onDispose { vm.leave(preserveInput = activity?.isChangingConfigurations == true) } }
                val expired = state.snapshot.currentAccount?.let {
                    it.expired && it.server.id == server.id && it.server.url == server.url
                } == true
                BackHandler(enabled = nav.previousBackStackEntry == null) { leaveLogin(nav) }
                // As on a TV (AUTH-04): the code first, once the server says it has one, with the password a tap below it.
                val usePassword by entry.savedStateHandle.getStateFlow(SIGN_IN_WITH_PASSWORD, false).collectAsStateWithLifecycle()
                val savedName = entry.arguments?.getString("username").orEmpty()
                val untouched = (screen.username.isBlank() || screen.username == savedName) && screen.password.isBlank()
                // Said on the code's page too, with whose session it was.
                val ended = savedName.takeIf {
                    expired && state.snapshot.currentAccount?.let { !it.signedOut && it.user.name == savedName } == true
                }
                val toCode = !usePassword && untouched && (screen.loading || screen.quickConnect)
                LaunchedEffect(toCode, screen.loading) {
                    if (toCode && !screen.loading && nav.currentBackStackEntry == entry) {
                        nav.navigate(serverRoute("quick", server)) { launchSingleTop = true }
                    }
                }
                if (toCode) {
                    TouchQuickConnect(
                        QuickState(busy = true),
                        server,
                        onRetry = {},
                        onBack = { leaveLogin(nav) },
                        onPassword = { entry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true },
                        serverLabel = state.snapshot.serverDisplayName(server) ?: "Jellyfin",
                        endedFor = ended
                    )
                    return@composable
                }
                TouchLogin(
                    screen,
                    server,
                    expired,
                    vm::username,
                    vm::password,
                    vm::signIn,
                    {
                        // Back from the code comes back here from now on.
                        entry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true
                        nav.navigate(serverRoute("quick", server))
                    },
                    { leaveLogin(nav) },
                    // The same heading as TV: the server's name, or "Jellyfin" for one named like a machine, never its address.
                    state.snapshot.serverDisplayName(server) ?: "Jellyfin",
                    onRetryHeaders = vm::loadOptions
                )
            }
            composable("quick?server={server}", arguments = listOf(navArgument("server") { type = NavType.StringType })) { entry ->
                val server = remember(entry) { Json.decodeFromString<Server>(requireNotNull(entry.arguments?.getString("server"))) }
                val loginEntry = remember(entry) { nav.getBackStackEntry("login?server={server}&username={username}") }
                val vm: QuickConnectViewModel = koinViewModel(
                    viewModelStoreOwner = loginEntry,
                    parameters = { parametersOf(server, loginEntry.savedStateHandle) }
                )
                val screen by vm.state.collectAsStateWithLifecycle()
                LaunchedEffect(vm) { vm.start() }
                SignInCompletion(screen.signedIn, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
                // A code that opened by itself has no page of its own to go back to: Back leaves signing in.
                val back: () -> Unit = {
                    val openedItself = loginEntry.savedStateHandle.get<Boolean>(SIGN_IN_WITH_PASSWORD) != true
                    nav.popBackStack()
                    if (openedItself) leaveLogin(nav)
                }
                BackHandler(onBack = back)
                val savedName = loginEntry.arguments?.getString("username")
                val ended = state.snapshot.currentAccount?.takeIf {
                    it.expired && !it.signedOut && it.server.id == server.id && it.server.url == server.url && it.user.name == savedName
                }
                TouchQuickConnect(
                    screen,
                    server,
                    onRetry = vm::start,
                    onBack = back,
                    onPassword = {
                        loginEntry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true
                        nav.popBackStack()
                    },
                    serverLabel = state.snapshot.serverDisplayName(server) ?: "Jellyfin",
                    endedFor = ended?.user?.name
                )
            }
            composable("live-tv") {
                state.snapshot.currentAccount?.takeUnless { it.expired }?.let { account ->
                    val vm: LiveTvViewModel = koinViewModel(key = "live:${account.key}", parameters = { parametersOf(account) })
                    LiveTvScreen(vm, account, tv = false, onPlay = {
                        nav.navigate(playerRoute(it, true))
                    }, onRecording = { nav.navigate(itemRoute(it)) }, onBack = { nav.popBackStack() })
                }
            }
            listOf("home", "libraries").forEach { destination ->
                composable(destination) {
                    state.snapshot.currentAccount?.let { account ->
                        val profile: HomeViewModel = koinViewModel(key = account.key, parameters = { parametersOf(account) })
                        val vm = homeModel(account, catalog)
                        val screen by vm.state.collectAsStateWithLifecycle()
                        val profileState by profile.state.collectAsStateWithLifecycle()
                        val headerRecovery =
                            homeHeaderRecovery(account.server, state.snapshot.serverDisplayName(account.server), tv = false) {
                                profile.verify()
                                vm.reload()
                            }
                        var editing by remember { mutableStateOf(false) }
                        // Not while the viewer is rearranging Home: a reload would replace the rows in their hands.
                        HomeReachRetry(!editing && (screen.unreachable || profileState.unverified), profile::serverAnswers) {
                            profile.verify()
                            vm.reload()
                        }
                        // The kept Home already knows where to open: a viewer looking at it is never sent off later.
                        LaunchedEffect(screen.preferencesReady || screen.kept) {
                            val landing = app.pictureshow.core.homeLanding(
                                screen.preferencesReady || screen.kept,
                                landingApplied,
                                screen.preferences.landing,
                                screen.libraries.map { it.id }.toSet()
                            )
                            if (landing != null && destination == "home") {
                                landingApplied = true
                                if (landing == "libraries") nav.navigate("libraries")
                                if (landing.startsWith("library:")) {
                                    screen.libraries.firstOrNull { it.id == landing.removePrefix("library:") }
                                        ?.let { nav.navigate(itemRoute(it)) }
                                }
                            }
                        }
                        if (editing) HomeCustomization(screen, account, catalogService, vm::customize) { editing = false }
                        val watchDownloads = rememberTouchHomeDownloads(account.key) { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) }
                        TouchCatalogHome(
                            screen.copy(busy = profileState.busy, error = headerRecovery?.message ?: screen.error ?: profileState.error),
                            profileState.account.copy(server = account.server),
                            onHeaderSettings = headerRecovery?.open,
                            onDevices = {
                                everywhere = true
                                chooseRemote(then = null)
                            },
                            devicesActive = remoteState.controller?.target != null || castIsCasting(castState) || syncState.groupId != null,
                            onOpen = { nav.navigate(itemRoute(it)) },
                            onRetry = {
                                profile.verify()
                                vm.reload()
                            },
                            onRefresh = {
                                profile.verify()
                                vm.refresh()
                            },
                            onLibraries = { selectTouchTab(nav, "libraries") },
                            onResume = vm::resumed,
                            librariesOnly = destination == "libraries",
                            onLiveTv = { nav.navigate("live-tv") },
                            liveTv = rememberLiveTvOffered(account),
                            onCustomize = {
                                if (app.pictureshow.core.canOpenHomeEditor(screen.preferencesReady)) {
                                    vm.customizationOpened()
                                    editing = true
                                }
                            },
                            onWatchDownloads = watchDownloads,
                            downloads = if (destination == "libraries") rememberDownloadsCard(account) else null,
                            onDownloads = { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { launchSingleTop = true } },
                            serverLabel = state.snapshot.serverDisplayName(account.server),
                            onSwitchUser = { nav.navigate("accounts") { launchSingleTop = true } },
                            onSignOut = profile::signOut,
                            onPlay = { nav.navigate(playerRoute(it, resumesOnPress(it))) }
                        )
                    }
                }
            }
            composable(
                "search?query={query}&keyboard={keyboard}",
                arguments = listOf(
                    navArgument("query") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("keyboard") {
                        type = NavType.BoolType
                        defaultValue = true
                    }
                )
            ) { entry ->
                state.snapshot.currentAccount?.takeUnless { it.expired }?.let { account ->
                    val vm: SearchViewModel = koinViewModel(parameters = { parametersOf(account, catalog) })
                    val screen by vm.state.collectAsStateWithLifecycle()
                    LaunchedEffect(entry) { vm.initialize(entry.savedStateHandle, entry.arguments?.getString("query").orEmpty()) }
                    RemoteTextDestination(remoteTarget::setSearchField) { vm.query(it, immediate = true) }
                    val offers = rememberSeerrOffers(account, screen)
                    TouchSearchScreen(
                        screen,
                        account,
                        vm::query,
                        vm::submit,
                        { vm.query(it, immediate = true) },
                        vm::clearRecent,
                        vm::retry,
                        {
                            vm.opened()
                            nav.navigate(seerrTitleRoute(it) ?: itemRoute(it))
                        },
                        extraRows = offers.rows,
                        artwork = offers.artwork
                    )
                }
            }
            composable(
                "player?item={item}&start={start}&savedResume={savedResume}&list={list}",
                arguments = listOf(
                    navArgument("item") { type = NavType.StringType },
                    navArgument("start") {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                    navArgument("savedResume") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    // BROWSE-06: the playlist or collection this title was started from, if any.
                    navArgument("list") {
                        type = NavType.IntType
                        defaultValue = 0
                    }
                )
            ) { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val item = remember(entry) { Json.decodeFromString<MediaItem>(requireNotNull(entry.arguments?.getString("item"))) }
                    // Video and music never share the speakers: the queue stays saved for a deliberate return (MUS-11).
                    LaunchedEffect(entry) { music.beforeVideo() }
                    PlayerRestoration(item, onRestore = {
                        if (nav.currentBackStackEntry?.id == entry.id) recoverPlaybackEntry(nav, it)
                    }) { onCurrentItem ->
                        var playing by remember(entry) { mutableStateOf(item) }
                        CompositionLocalProvider(
                            LocalTouchPlayerCast provides TouchPlayerCast(cast, remote),
                            LocalPlayingList provides remember(entry) { PlayingLists.find(entry.arguments?.getInt("list") ?: 0) },
                            LocalSyncOpen provides entry.savedStateHandle.syncOpen(),
                            LocalPlaybackStartOrigin provides playbackStartOrigin(entry.arguments?.getBoolean("savedResume") == true)
                        ) {
                            AlwaysDark {
                                TouchPlayerScreen(
                                    account,
                                    item,
                                    entry.arguments?.getLong("start") ?: 0,
                                    catalog,
                                    {
                                        playing = it
                                        onCurrentItem(it)
                                    },
                                    onExit = { exitPlayback(playing) }
                                )
                            }
                        }
                    }
                }
            }
            composable(
                MUSIC_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument("item") { type = NavType.StringType },
                    navArgument("role") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("library") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val item = remember(entry) { Json.decodeFromString<MediaItem>(requireNotNull(entry.arguments?.getString("item"))) }
                    val library = entry.arguments?.getString("library").orEmpty()
                    if (item.collectionType == "music") {
                        val vm: MusicLibraryViewModel = koinViewModel(parameters = { parametersOf(account, item, false) })
                        TouchMusicLibrary(vm, music) { next, role -> nav.navigate(musicRoute(next, role, item.id)) }
                    } else {
                        val role = entry.arguments?.getString("role").orEmpty()
                        val vm: MusicDetailViewModel = koinViewModel(parameters = { parametersOf(account, item, role, library, catalog) })
                        TouchMusicDetail(vm, music, { next, nextRole ->
                            nav.navigate(musicRoute(next, nextRole, library))
                        }, { nav.popBackStack() }, playElsewhere) { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { launchSingleTop = true } }
                    }
                }
            }
            // The player isn't a page any more. A stack saved by an older version may still name it.
            composable(MUSIC_NOW_ROUTE) {
                LaunchedEffect(Unit) {
                    nav.popBackStack()
                    player.open()
                }
            }
            composable(
                PHOTO_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument("item") { type = NavType.StringType },
                    navArgument("sort") {
                        type = NavType.StringType
                        defaultValue = "SortName"
                    },
                    navArgument("desc") {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val item = remember(entry) { Json.decodeFromString<MediaItem>(requireNotNull(entry.arguments?.getString("item"))) }
                    val sort = entry.arguments?.getString("sort") ?: "SortName"
                    val descending = entry.arguments?.getBoolean("desc") == true
                    val vm: PhotoViewerViewModel = koinViewModel(parameters = { parametersOf(account, item, sort, descending, catalog) })
                    AlwaysDark { PhotoViewer(account, vm, tv = false) { nav.popBackStack() } }
                }
            }
            composable(
                "item?item={item}&genre={genre}&kind={kind}",
                arguments = listOf(
                    navArgument("item") { type = NavType.StringType },
                    // BROWSE-08: a genre card's page, the library narrowed to that genre.
                    navArgument("genre") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    // BROWSE-12: one row of a collection's page, opened whole.
                    navArgument("kind") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val item = remember(entry) { Json.decodeFromString<MediaItem>(requireNotNull(entry.arguments?.getString("item"))) }
                    if (item.type == "Person") {
                        val vm: PersonViewModel = koinViewModel(parameters = { parametersOf(account, item, catalog) })
                        val screen by vm.state.collectAsStateWithLifecycle()
                        TouchPersonScreen(screen, { nav.navigate(itemRoute(it)) }, vm::nearEnd, vm::retry) { nav.popBackStack() }
                    } else if (isTitleList(item) && entry.arguments?.getString("kind") == null) {
                        val vm: TitleListViewModel =
                            viewModel(key = "titles:${account.key}:${item.id}") { TitleListViewModel(account, item, catalog) }
                        val screen by vm.state.collectAsStateWithLifecycle()
                        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.resumed() }
                        val nothing = rememberListFailure()
                        val wanted = { nav.isFront(entry) }
                        val play = { titles: List<MediaItem> ->
                            nav.ifFront(entry) { nav.navigate(listPlayerRoute(titles.newestFirst(catalog), name = item.name)) }
                        }
                        val shuffle = {
                            vm.shuffle({ titles ->
                                nav.ifFront(entry) { nav.navigate(listPlayerRoute(titles, shuffled = true, name = item.name)) }
                            }, nothing, wanted)
                        }
                        val open = { title: MediaItem -> nav.navigate(itemRoute(title)) }
                        val openKind = { kind: String -> nav.navigate(itemRoute(item) + "&kind=$kind") }
                        if (item.type == "Playlist") {
                            TouchPlaylistPage(
                                screen,
                                { vm.play(it, play, nothing, wanted) },
                                shuffle,
                                vm::sort,
                                vm::favorite,
                                open,
                                vm::retry
                            ) { nav.popBackStack() }
                        } else {
                            TouchCollectionPage(
                                screen,
                                { vm.play(0, play, nothing, wanted) },
                                shuffle,
                                vm::favorite,
                                open,
                                openKind,
                                vm::retry
                            ) { nav.popBackStack() }
                        }
                    } else if ((
                            item.isFolder &&
                                item.type !in listOf("Series", "Season")
                            ) ||
                        item.type in listOf("CollectionFolder", "BoxSet", "Folder")
                    ) {
                        TouchLibraryPage(
                            account,
                            item,
                            entry.arguments?.getString("genre"),
                            catalog,
                            catalogService,
                            onOpen = { opened, grid ->
                                val photo = opened.type == "Photo"
                                nav.navigate(if (photo) photoRoute(opened, grid.sortBy, grid.descending) else itemRoute(opened))
                            },
                            onOpenGenre = { nav.navigate(genreRoute(item, it)) },
                            onShufflePlay = { nav.ifFront(entry) { nav.navigate(playerRoute(it, false)) } },
                            kind = entry.arguments?.getString("kind"),
                            onBack = { nav.popBackStack() }
                        )
                    } else {
                        val vm: CatalogDetailViewModel = koinViewModel(parameters = { parametersOf(account, item, catalog) })
                        val screen by vm.state.collectAsStateWithLifecycle()
                        val discoveryVm: DetailDiscoveryViewModel = koinViewModel(parameters = { parametersOf(account, item, catalog) })
                        val discovery by discoveryVm.state.collectAsStateWithLifecycle()
                        val context = LocalContext.current
                        // PLAY-17: leaving this page (or opening the player from it) ends its finished line.
                        DisposableEffect(vm) { onDispose { vm.leftPage() } }
                        LaunchedEffect(entry) {
                            entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                // The model's arrival read and a deliberate Retry own the budget; this only refreshes a real return.
                                vm.resumed()
                                awaitCancellation()
                            }
                        }
                        // A ready download is what this page plays, with or without the server (offline.md, the detail page).
                        var subtitleTarget by remember { mutableStateOf<MediaItem?>(null) }
                        val download = rememberTouchDetailDownload(
                            account,
                            item.id,
                            screen.item?.type ?: item.type,
                            screen,
                            play = { ready, startMs -> nav.navigate(offlinePlayerRoute(ready, startMs)) },
                            openDownloads = { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { launchSingleTop = true } }
                        )
                        val choice = rememberPlayChoice(account, screen, catalog, local = download?.local != null)
                        val opened = choice?.applied(screen) ?: screen
                        val frameHttp: io.ktor.client.HttpClient = koinInject()
                        val identities: DeviceIdentityStore = koinInject()
                        val chapterFrames = remember(account.key, item.id) {
                            ChapterFrames(frameHttp, account) {
                                app.pictureshow.core.ClientIdentity(
                                    deviceDisplayName(context),
                                    account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
                                    BuildConfig.VERSION_NAME
                                )
                            }
                        }
                        DisposableEffect(chapterFrames) { onDispose { chapterFrames.close() } }
                        val menu = rememberTitleMenu(
                            account,
                            opened,
                            choice,
                            touch = true,
                            onFindSubtitles = { subtitleTarget = it },
                            onPlay = { playable, resume -> nav.navigate(playerRoute(playable, resume)) },
                            onChanged = vm::reload,
                            session = catalog,
                            season = SeasonMenuActions(vm::played, vm::favorite, vm::season) { season ->
                                offlineDownloadRoute(season, season.id, app.pictureshow.core.seasonTitle(season))?.let { nav.navigate(it) }
                            }
                        )
                        ThemeMusic(account, screen.item ?: item, catalog)
                        TouchCatalogDetail(
                            opened,
                            { nav.navigate(itemRoute(it)) },
                            vm::season,
                            vm::played,
                            vm::favorite,
                            vm::reload,
                            onPlay = { playable, resume -> nav.navigate(playerRoute(playable, resume)) },
                            download = download,
                            onPlayOnTv = { playable ->
                                fun ask(fromStart: Boolean) {
                                    val position = playable.userData.playbackPositionTicks.coerceAtLeast(0)
                                    chooseRemote(
                                        castTitleRequest(
                                            castPlayItem(account.server, playable),
                                            placeMs = (position / 10_000).takeUnless { fromStart },
                                            choice = choice?.current,
                                            // On this phone a ready download is what plays, as the page's own Play does.
                                            onThisDevice = {
                                                download?.local?.play?.invoke(fromStart) ?: nav.navigate(playerRoute(playable, !fromStart))
                                            }
                                        ),
                                        ChooserWays(
                                            resume = app.pictureshow.core.resumeLabel(position).takeIf { position > 0 },
                                            fromStart = fromStart,
                                            onFromStart = { ask(it) },
                                            onQueue = { target, next ->
                                                remote.attach(target)
                                                remote.queue(listOf(playable.id), next)
                                            }
                                        )
                                        // Without a position the TV applies this viewer's own resume, which is newer than this screen.
                                    ) { remote.playNow(listOf(playable.id), 0L.takeIf { fromStart }) }
                                }
                                ask(false)
                            },
                            onBack = { nav.popBackStack() },
                            origin = item,
                            onPlayedRequest = vm::playedRequested,
                            onDownload = { shown, season, seasonName ->
                                offlineDownloadRoute(shown, season, seasonName)?.let { nav.navigate(it) }
                            },
                            discovery = discoveryRows(screen.item ?: item, discovery, account.server),
                            onDiscovery = { chosen ->
                                openDiscovery(context, chosen, { nav.navigate(it) }) { nav.navigate(itemRoute(it)) }
                            },
                            onSubtitleDownload = { subtitleTarget = it },
                            choice = choice,
                            menu = menu,
                            onPlayAt = { playable, positionMs -> nav.navigate(playerRoute(playable, positionMs)) },
                            chapterFrame = chapterFrames::frame,
                            onEpisodeMark = vm::episode
                        )
                        subtitleTarget?.let { target ->
                            TouchSubtitleDownloadDialog(account, target) { subtitleTarget = null }
                        }
                    }
                }
            }
            composable("remote") {
                TouchRemoteScreen(remoteState, remote, onChoose = { chooseRemote(then = null) }, onBack = { nav.popBackStack() })
            }
            composable("cast") {
                // Only from this screen: Play here may already have opened a player above it.
                TouchCastScreen(castState, cast, onBack = {
                    if (nav.currentBackStackEntry?.destination?.route ==
                        "cast"
                    ) {
                        nav.popBackStack()
                    }
                })
            }
            composable("settings") {
                state.snapshot.currentAccount?.let { account ->
                    val vm: PlaybackSettingsViewModel = koinViewModel(key = account.key, parameters = { parametersOf(account) })
                    val screen by vm.state.collectAsStateWithLifecycle()
                    var checkingAudio by remember { mutableStateOf(true) }
                    var supportedPassthrough by remember { mutableStateOf(emptySet<app.pictureshow.core.playback.PassthroughEncoding>()) }
                    DisposableEffect(Unit) {
                        val probe = DeviceCapabilityProbe(context)
                        fun update(value: app.pictureshow.core.playback.DeviceCapabilities) {
                            checkingAudio = false
                            supportedPassthrough = value.audioOutput.passthrough
                        }
                        probe.start(onChanged = ::update)
                        onDispose { probe.close() }
                    }
                    // Coming back from the Play Store is how an update gets here.
                    LifecycleResumeEffect(cast) {
                        cast.refreshCapability()
                        onPauseOrDispose { }
                    }
                    val castStored by cast.castEnabled.collectAsStateWithLifecycle()
                    val settingsContext = LocalContext.current
                    val home = rememberHomeLayout(catalog, state.snapshot.currentAccount)
                    val profile: HomeViewModel = koinViewModel(key = "settings:${account.key}", parameters = { parametersOf(account) })
                    val profileState by profile.state.collectAsStateWithLifecycle()
                    TouchSettings(
                        SettingsEnv(
                            state = screen,
                            onLocal = vm::local,
                            onServer = { name, value -> vm.server(name, value) },
                            onSwitch = { name, value -> vm.server(name, value) },
                            onRetry = vm::reload,
                            supportedPassthrough = supportedPassthrough,
                            checkingAudio = checkingAudio,
                            account = SettingsAccount(
                                account.user.name,
                                state.snapshot.serverDisplayName(account.server),
                                account.server.url,
                                account.server.version
                            ),
                            signingOut = profileState.busy,
                            onSwitchUser = { nav.navigate("accounts") },
                            onSwitchServer = { nav.navigate("servers") { launchSingleTop = true } },
                            onSignOut = profile::signOut,
                            onAddDevice = { nav.navigate(ADD_DEVICE_ROUTE) }.takeIf { joinWorks && account.signedIn },
                            onQuickConnectCode = { nav.navigate("approve-sign-in") }.takeIf { !joinWorks && account.signedIn },
                            onDevices = { nav.navigate(DEVICES_ROUTE) }.takeIf { account.signedIn },
                            home = home.first,
                            onHome = home.second,
                            onEditHome = rememberHomeEditor(nav, account, catalog, catalogService),
                            downloads = account.takeIf { offlineEngine != null },
                            castEnabled = castSwitchState(castState.capability, castStored),
                            onCastEnabled = cast::setEnabled,
                            onUpdateServices = settingsContext::openPlayServicesListing.takeIf {
                                castState.capability.state == "services-update-required"
                            },
                            seerrUser = rememberSeerrConnection(account.key)?.user?.name.orEmpty(),
                            onSeerr = { nav.navigate(SEERR_CONNECT_ROUTE) },
                            onThisDevice = { nav.navigate("this-device") },
                            onSupport = { nav.navigate("supporter") },
                            onAbout = { nav.navigate("about") }
                        ),
                        taps = settingsTaps
                    )
                }
            }
            composable(ADD_DEVICE_ROUTE) { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val leave = {
                        scanned.drop()
                        nav.popBackStack()
                        Unit
                    }
                    val proof = androidx.lifecycle.viewmodel.compose.viewModel(entry) { PinProof() }
                    PinFirst(koinInject(), account, proof, leave, known = scanned.opens(account.key)) {
                        TouchLettingIn(
                            account,
                            onQuickConnect = {
                                newDeviceHere = it
                                nav.navigate("approve-sign-in")
                            },
                            scanned = scanned.of(account.key),
                            onScanned = {
                                if (scanned.opens(account.key)) proof.key = account.key
                                scanned.drop()
                            },
                            onBack = leave
                        )
                    }
                }
            }
            composable(DEVICES_ROUTE) {
                state.snapshot.currentAccount?.let { account ->
                    val http: io.ktor.client.HttpClient = koinInject()
                    TouchDevicesScreen(
                        remember { signedInDevices(context, http) },
                        account,
                        onAdd = { nav.navigate(ADD_DEVICE_ROUTE) { launchSingleTop = true } }.takeIf { joinWorks }
                    ) { nav.popBackStack() }
                }
            }
            composable("approve-sign-in") { entry ->
                state.snapshot.currentAccount?.let { account ->
                    val service: JellyfinService = koinInject()
                    // From Add a device the PIN was typed there.
                    val asked = remember(entry) { runCatching { nav.getBackStackEntry(ADD_DEVICE_ROUTE) }.getOrDefault(entry) }
                    TouchQuickConnectApproval(
                        account,
                        state.snapshot.serverDisplayName(account.server),
                        service::authorizeQuickConnect,
                        koinInject(),
                        androidx.lifecycle.viewmodel.compose.viewModel(asked) { PinProof() },
                        newDevice = newDeviceHere
                    ) { nav.popBackStack() }
                }
            }
            composable("this-device") { TouchThisDevice(koinInject()) { nav.popBackStack() } }
            composable("about") { TouchAbout({ nav.navigate("licenses") }, { nav.popBackStack() }) }
            composable("licenses") {
                val libraries = remember { readLicenseCatalog(context) }
                TouchLicenses(libraries, { nav.navigate("license/$it") }, { nav.popBackStack() })
            }
            composable("license/{index}") { entry ->
                val library = remember(entry) { readLicenseCatalog(context)[entry.arguments!!.getString("index")!!.toInt()] }
                TouchLicense(library) { nav.popBackStack() }
            }
            composable("supporter") {
                if (BuildConfig.FIRE_TV) {
                    FireSupporterScreen { nav.popBackStack() }
                } else {
                    val owner = checkNotNull((context.applicationContext as PictureshowApplication).supporter)
                    val screen by owner.state.collectAsStateWithLifecycle()
                    val activity = LocalActivity.current
                    LaunchedEffect(owner) { owner.refresh() }
                    TouchSupporter(screen, { activity?.let(owner::purchase) }) { nav.popBackStack() }
                }
            }
        }
    }
}
