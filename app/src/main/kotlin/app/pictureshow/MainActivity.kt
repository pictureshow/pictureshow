package app.pictureshow

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isEditable
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.playback.PassthroughEncoding
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

class MainActivity : ComponentActivity() {
    internal val playbackExitHandoff = PlaybackExitHandoff()

    // Activity's framework callback is inherited through the restricted AndroidX core base.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) ViewerInput.input()
        // A press that wakes the screensaver only wakes it: neither its down nor its up reaches the screen beneath.
        if (TvScreensaver.active && event.action == android.view.KeyEvent.ACTION_DOWN) {
            TvScreensaver.active = false
            screensaverWakeKey = event.keyCode
            return true
        }
        if (screensaverWakeKey == event.keyCode) {
            if (event.action == android.view.KeyEvent.ACTION_UP) screensaverWakeKey = null
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            playbackExitHandoff.input(event.keyCode)
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN || event.action == android.view.KeyEvent.ACTION_UP) {
            val copy = android.view.KeyEvent(event)
            if (playbackExitHandoff.defer(copy.keyCode, copy.action == android.view.KeyEvent.ACTION_DOWN, copy.repeatCount) {
                    dispatchKeyEvent(copy)
                }
            ) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private var screensaverWakeKey: Int? = null

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) ViewerInput.input()
        return super.dispatchTouchEvent(event)
    }

    private var playbackEntry by mutableStateOf<ParsedPlaybackEntry?>(null)
    private var searchEntry by mutableStateOf<String?>(null)
    private var entrySequence by mutableStateOf(0L)
    private val remoteTarget: RemoteTargetHost by lazy { org.koin.core.context.GlobalContext.get().get() }

    // A new language arrives as a new activity, so the words are read here, before its first screen.
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        AppLanguage.load(base)
        AppLanguage.override(base)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StartupProbe.mark("activity:onCreate")
        AppLanguage.nameChannels(this)
        if (BuildConfig.DEBUG) {
            detailTimingSink = { phase, fields ->
                // Not shown: for the log.
                PlaybackDiagnostics.write("detail-timing phase=$phase uptime=${android.os.SystemClock.uptimeMillis()} $fields")
            }
        }
        if (savedInstanceState == null) {
            acceptPlaybackIntent(intent)
        } else {
            searchEntry = savedInstanceState.getString("searchEntry")
            entrySequence = savedInstanceState.getLong("playbackEntrySequence")
            playbackEntry = when (savedInstanceState.getString("playbackEntryKind")) {
                "invalid" -> ParsedPlaybackEntry.Invalid

                "play" -> parsePlaybackEntry(
                    Intent(PLAY_ACTION).putExtra("itemId", savedInstanceState.getString("playbackEntryId")).apply {
                        if (savedInstanceState.containsKey("playbackEntryPosition")) {
                            putExtra("positionMs", savedInstanceState.getLong("playbackEntryPosition"))
                        }
                    }
                )

                else -> null
            }
        }
        val touch = !usesTvInterface(this)
        if (touch) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        }
        val cardMenus = CardMenus()
        setContent {
            if (touch) {
                TouchTheme {
                    CompositionLocalProvider(LocalCardMenus provides cardMenus) {
                        TouchPictureshow(
                            searchEntry = searchEntry,
                            consumeSearchEntry = { searchEntry = null },
                            playbackEntry = playbackEntry,
                            entrySequence = entrySequence,
                            consumePlaybackEntry = { playbackEntry = null }
                        )
                    }
                }
            } else {
                PictureshowTheme {
                    CompositionLocalProvider(LocalCardMenus provides cardMenus) {
                        Pictureshow(
                            searchEntry = searchEntry,
                            consumeSearchEntry = { searchEntry = null },
                            playbackEntry = playbackEntry,
                            entrySequence = entrySequence,
                            consumePlaybackEntry = { playbackEntry = null }
                        )
                    }
                }
            }
        }
        // The starting window carried the logo mark (values-v26); from here the window behind every page is plain navy.
        window.setBackgroundDrawable(getColor(R.color.app_background).toDrawable())
        StartupProbe.mark("activity:onCreate-end")
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { (application as PictureshowApplication).supporter?.refresh() }
        remoteTarget.setForeground(true)
    }

    override fun onStop() {
        // No background receiver: a TV that is asleep or left this app is simply not a target.
        remoteTarget.setForeground(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("searchEntry", searchEntry)
        outState.putLong("playbackEntrySequence", entrySequence)
        when (val pending = playbackEntry) {
            ParsedPlaybackEntry.Invalid -> outState.putString("playbackEntryKind", "invalid")

            is ParsedPlaybackEntry.Play -> {
                outState.putString("playbackEntryKind", "play")
                outState.putString("playbackEntryId", pending.entry.itemId)
                pending.entry.positionMs?.let { outState.putLong("playbackEntryPosition", it) }
            }

            else -> Unit
        }
        super.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        PlaybackMediaSession.dispatchKeyEvent(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean =
        PlaybackMediaSession.dispatchKeyEvent(event) || super.onKeyUp(keyCode, event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptPlaybackIntent(intent)
    }

    private fun acceptPlaybackIntent(intent: Intent) {
        searchEntry = parseSearchIntent(intent)
        playbackEntry = parsePlaybackEntry(intent).takeUnless { it == ParsedPlaybackEntry.Ignore }
        entrySequence++
    }
}

/** Jellyfin's live UserView is a destination, not an ordinary item collection. */
internal fun MediaItem.isLiveTvLibrary() =
    type in setOf("UserView", "CollectionFolder") && collectionType.equals("livetv", ignoreCase = true)

internal fun liveOrdinaryLibraries(libraries: List<MediaItem>) = libraries.filterNot { it.isLiveTvLibrary() }

internal fun itemRoute(item: MediaItem) = when {
    item.isLiveTvLibrary() -> "live-tv"
    item.isMusic() -> musicRoute(item)
    item.type == "Photo" -> photoRoute(item)
    else -> "item?item=${Uri.encode(Json.encodeToString(item))}"
}
internal fun liveRecordingItemRoute(item: MediaItem) = itemRoute(item) + if (item.isMusic()) "" else "&liveRecording=true"

/**
 * [resume] is a resume-style press: a saved resume, whose start the player reads from the server at press time (PLAY-62),
 * with this item's copy only as the fallback. False is "Play from start", an exact zero.
 */
/** PLAY-62: whether a Play press on [item] is resume-style or starts at zero ([app.pictureshow.core.pressResumes]). */
internal fun resumesOnPress(item: MediaItem, playsAgain: Boolean = false) =
    app.pictureshow.core.pressResumes(playsAgain, item.userData.played, item.userData.playbackPositionTicks)

internal fun playerRoute(item: MediaItem, resume: Boolean) = playerRoute(
    item,
    app.pictureshow.core.resumeStartPositionMs(item.userData.playbackPositionTicks, resume),
    if (resume) PlaybackStartOrigin.SavedResume else PlaybackStartOrigin.ExplicitPosition
)

internal fun playerRoute(item: MediaItem, positionMs: Long, startOrigin: PlaybackStartOrigin = PlaybackStartOrigin.ExplicitPosition) =
    "player?item=${Uri.encode(Json.encodeToString(item))}&start=$positionMs&savedResume=${startOrigin == PlaybackStartOrigin.SavedResume}"

/** A Play that had to ask the server first opens the player only while the page it was pressed on is still in front. */
internal fun NavHostController.ifFront(entry: androidx.navigation.NavBackStackEntry, open: () -> Unit) {
    if (isFront(entry)) open()
}

internal fun NavHostController.isFront(entry: androidx.navigation.NavBackStackEntry) = currentBackStackEntry?.id == entry.id

/** Pictureshow's own navigation only: these keys go to this activity, never to the system. */
internal fun remoteKeyCode(name: String): Int? = when (name) {
    "MoveUp" -> android.view.KeyEvent.KEYCODE_DPAD_UP
    "MoveDown" -> android.view.KeyEvent.KEYCODE_DPAD_DOWN
    "MoveLeft" -> android.view.KeyEvent.KEYCODE_DPAD_LEFT
    "MoveRight" -> android.view.KeyEvent.KEYCODE_DPAD_RIGHT
    "Select" -> android.view.KeyEvent.KEYCODE_DPAD_CENTER
    "Back" -> android.view.KeyEvent.KEYCODE_BACK
    else -> null
}

/** Text from a phone reaches this composable's sink only while it is composed: leaving by any path withdraws it. */
@Composable
internal fun RemoteTextDestination(register: (((String) -> Unit)?) -> Unit, sink: (String) -> Unit) {
    val current by androidx.compose.runtime.rememberUpdatedState(sink)
    DisposableEffect(register) {
        register { current(it) }
        onDispose { register(null) }
    }
}

/** A phone's press takes the same route as the TV remote's, one key down and one key up, to this activity only. */
internal fun android.app.Activity.pressRemoteKey(code: Int) {
    dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
    dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
}

internal fun navigatePlaybackEntry(nav: NavHostController, entry: ResolvedPlaybackEntry.Open) {
    nav.navigate("home") {
        popUpTo(nav.graph.id) { inclusive = true }
        launchSingleTop = true
    }
    nav.navigate(itemRoute(entry.item))
    nav.navigate(
        playerRoute(
            entry.item,
            entry.positionMs,
            if (entry.syncOpen !=
                null
            ) {
                PlaybackStartOrigin.ExplicitPosition
            } else {
                entry.startOrigin
            }
        )
    )
    nav.currentBackStackEntry?.savedStateHandle?.saveSyncOpen(entry.syncOpen)
}

/** CAT-21: a link to an episode the library doesn't have opens its page, which says so; no player. */
internal fun navigateMissingEntry(nav: NavHostController, item: MediaItem) {
    nav.navigate("home") {
        popUpTo(nav.graph.id) { inclusive = true }
        launchSingleTop = true
    }
    nav.navigate(itemRoute(item))
}

/** Remove the player during recovery; reuse a matching detail or open the current auto-next item. */
internal fun recoverPlaybackEntry(nav: NavHostController, item: MediaItem) {
    val player = nav.currentBackStackEntry?.takeIf { it.destination.route?.startsWith("player?") == true } ?: return
    val previous = nav.previousBackStackEntry
    val previousItem = previous?.arguments?.getString("item")
        ?.takeIf { previous?.destination?.route?.startsWith("item?") == true }
        ?.let { Json.decodeFromString<MediaItem>(it) }
    if (previousItem?.id == item.id) {
        nav.popBackStack()
    } else {
        nav.navigate(itemRoute(item)) {
            popUpTo(player.destination.id) { inclusive = true }
        }
    }
}

/** On a sign-in's entry: the viewer chose the password form, so it no longer goes to the code by itself. */
internal const val SIGN_IN_WITH_PASSWORD = "signInWithPassword"

/** On a sign-in's entry: the viewer opened the code from the form, so Back from it lands on that button. */
private const val SIGN_IN_FROM_CODE = "signInFromCode"

/** Expired sessions start directly on login; their Back still needs an account-management exit. */
internal fun leaveLogin(nav: NavHostController) {
    if (!nav.popBackStack()) {
        nav.navigate("accounts") {
            popUpTo(nav.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

/** The code's page, saying who signs in when that is known, and that their session ended when it did. */
private fun quickRoute(server: Server, username: String, ended: Boolean): String =
    serverRoute("quick", server) + "&username=${Uri.encode(username)}&ended=$ended"

internal fun serverRoute(screen: String, server: Server) = "$screen?server=${Uri.encode(Json.encodeToString(server))}"

internal fun navigateToSignIn(
    nav: NavHostController,
    connectEntry: NavBackStackEntry,
    connected: ConnectedServer,
    username: String = "",
    withPassword: Boolean = false
) {
    if (nav.currentBackStackEntry != connectEntry) return
    nav.navigate(serverRoute("login", connected.server) + "&username=${Uri.encode(username)}")
    val opened = checkNotNull(nav.currentBackStackEntry).savedStateHandle
    if (withPassword) opened[SIGN_IN_WITH_PASSWORD] = true
    connected.sealedHeaders?.let { opened[SIGN_IN_HEADERS] = it }
}

internal fun accountDestination(snapshot: AccountSnapshot): String {
    val account = snapshot.currentAccount
    return when {
        account?.expired == true -> serverRoute("login", account.server) + "&username=${Uri.encode(account.user.name)}"
        account != null -> "home"
        snapshot.accounts.isEmpty() -> "servers"
        else -> "accounts"
    }
}

/** Complete a persisted sign-in/selection only after the installed session has its credential.
 * Identity/expiry changes still bootstrap the graph; this also handles unchanged identities.
 */
@Composable
internal fun SignInCompletion(
    completed: Boolean,
    entryId: String,
    nav: NavHostController,
    snapshot: AccountSnapshot,
    installedKey: String?,
    installedExpired: Boolean?,
    accounts: AccountStore
) {
    LaunchedEffect(completed, snapshot, installedKey, installedExpired) {
        val saved = accounts.snapshots.value
        if (completed &&
            saved.currentAccount?.expired == false &&
            installedKey == saved.currentKey &&
            installedExpired == saved.currentAccount?.expired &&
            snapshot.currentKey == saved.currentKey &&
            snapshot.currentAccount?.expired == saved.currentAccount?.expired &&
            snapshot.currentAccount?.accessToken == saved.currentAccount?.accessToken &&
            nav.currentBackStackEntry?.id == entryId
        ) {
            nav.navigate("home") {
                popUpTo(nav.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
}

/** A start that hasn't found its first page by then shows whatever there is. */
private const val START_MARK_HOLD_MS = 5_000L

@Composable
internal fun Pictureshow(
    session: SessionViewModel = koinViewModel(),
    searchEntry: String? = null,
    consumeSearchEntry: () -> Unit = {},
    playbackEntry: ParsedPlaybackEntry? = null,
    entrySequence: Long = 0,
    consumePlaybackEntry: () -> Unit = {}
) {
    val state by session.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val exitHandoff = (LocalActivity.current as? MainActivity)?.playbackExitHandoff
    val exitPlayback = rememberPlaybackExit(nav, exitHandoff)
    val backStackEntry by nav.currentBackStackEntryAsState()
    var searchKeyboardRequest by remember { mutableStateOf(0) }
    val context = LocalContext.current
    val catalogService: CatalogService = koinInject()
    val accounts: AccountStore = koinInject()
    val offlineEngine = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>()
    LaunchedEffect(offlineEngine) { offlineEngine?.start() }
    val catalog =
        remember(state.snapshot.currentKey, state.snapshot.currentAccount?.accessToken) {
            CatalogSession(catalogService, accounts) {
                (context.applicationContext as? PictureshowApplication)?.refreshWatchNext()
            }.also { session ->
                val viewer = state.snapshot.currentAccount
                session.onPlaceReplaced = { id -> viewer?.let { offlineEngine?.placeReplaced(it, id) } }
            }
        }
    if (!state.loading) StartupProbe.first("accounts:loaded")
    if (state.loading) {
        StartupMark()
        return
    }
    if (state.error != null) {
        Page("Pictureshow") {
            Message(state.error)
            Action(tr("Retry"), initial = true, onClick = session::load)
        }
        return
    }
    // AUTH-16: a viewer with a PIN opens nothing until it's typed. "Use the password" leaves the viewer and opens
    // its sign-in once the account bootstrap below has installed the chooser.
    var pendingPassword by remember { mutableStateOf<app.pictureshow.core.Account?>(null) }
    // Who an outside entry (Watch Next, a link, Assistant) arrived for, noted before the lock can change who is current.
    val entryHeldFor by rememberSaveable(entrySequence) { mutableStateOf(state.snapshot.currentKey) }
    if (profileLockGate(state.snapshot, accounts, tv = true) { pendingPassword = it }) return
    // The route leaves the start's page a frame before Home is composed, and Home's first frame is a long one: the mark
    // stays on the screen until that frame is ready, or an empty page would stand there meanwhile (HOME-31). Before
    // Android 12 the start's own page is drawn first: with nothing drawn before it, Home's frame took a second longer.
    val firstRoute = backStackEntry?.destination?.route
    val markUntil = remember { android.os.SystemClock.uptimeMillis() + START_MARK_HOLD_MS }
    var markHeld by remember { mutableStateOf(true) }
    if (markHeld && (splashFades || (firstRoute != null && firstRoute != "waiting"))) HoldSplash(markUntil)
    LaunchedEffect(firstRoute) {
        if (firstRoute == null || firstRoute == "waiting") return@LaunchedEffect
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        markHeld = false
    }
    // Navigation restores its own stack. Save the identity that installed it too: the first
    // composition after recreation is not an account change. Do not put credentials in saved state.
    var landingApplied by rememberSaveable(state.snapshot.currentKey) { mutableStateOf(false) }
    var accountInstalled by rememberSaveable { mutableStateOf(false) }
    var installedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var installedExpired by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state.snapshot.currentKey, state.snapshot.currentAccount?.expired) {
        val key = state.snapshot.currentKey
        val expired = state.snapshot.currentAccount?.expired
        if (accountInstalled && installedKey == key && installedExpired == expired) return@LaunchedEffect
        installedKey = key
        installedExpired = expired
        accountInstalled = true
        StartupProbe.first("route:start")
        val destination = offlineStartRoute(accountDestination(state.snapshot), offlineEngine, state.snapshot.currentKey, context)
        // The screen's name only: a sign-in route carries the server and the user name.
        if (StartupProbe.enabled) StartupProbe.first("route:${destination.substringBefore('?').substringBefore('/')}")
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
        if (account == null || !entryForViewer(entryHeldFor, account.key)) {
            consumePlaybackEntry()
            return@LaunchedEffect
        }
        when (entry) {
            ParsedPlaybackEntry.Ignore -> Unit

            ParsedPlaybackEntry.Invalid -> Toast.makeText(context, ENTRY_INVALID, Toast.LENGTH_SHORT).show()

            // A television shows such a code, it doesn't read one.
            is ParsedPlaybackEntry.Join -> Unit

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
    SyncPlayCoordinator(state.snapshot.currentAccount, catalog, onMusicOpen = {
        nav.navigate(MUSIC_NOW_ROUTE) {
            popUpTo("home")
            launchSingleTop = true
        }
    }) { navigatePlaybackEntry(nav, it) }
    val sync: SyncPlayHost = koinInject()
    val remoteTarget: RemoteTargetHost = koinInject()
    RemoteTargetBinding(state.snapshot.currentAccount, catalog, nav, remoteTarget)
    val music: MusicHost = koinInject()
    // Absent only in test hosts that build their own graph without it.
    val joining = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<TvJoining>() }
    val openNow: () -> Unit = { nav.navigate(MUSIC_NOW_ROUTE) { launchSingleTop = true } }
    val accessibleNavigation = rememberAssistiveServiceInUse()
    val musicState by music.state.collectAsStateWithLifecycle()
    val tvRoute = backStackEntry?.destination?.route
    val musicBarShown = tvShowsMusicBar(musicState.visible, musicState.sounding, tvRoute)
    val syncStayShown = tvShowsSyncStay(tvRoute)
    var musicBarHeight by remember { mutableIntStateOf(0) }
    val cardFrameHttp = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<io.ktor.client.HttpClient>()
    val cardFrameIdentities = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<DeviceIdentityStore>()
    val cardFrameContext = LocalContext.current
    val activeAccount = state.snapshot.currentAccount?.takeIf { !it.expired }
    val cardFrames = remember(activeAccount?.key, activeAccount?.accessToken, cardFrameHttp, cardFrameIdentities) {
        if (activeAccount != null && cardFrameHttp != null && cardFrameIdentities != null) {
            CardFrames(cardFrameHttp, activeAccount) {
                ClientIdentity(
                    deviceDisplayName(cardFrameContext),
                    activeAccount.deviceId?.takeIf(String::isNotBlank) ?: cardFrameIdentities.getOrCreate(),
                    BuildConfig.VERSION_NAME
                )
            }
        } else {
            null
        }
    }
    DisposableEffect(cardFrames) { onDispose { cardFrames?.close() } }
    NavHost(
        navController = nav,
        startDestination = "waiting",
        enterTransition = {
            catalogEnterTransition(accessibleNavigation, initialState.destination.route, targetState.destination.route)
        },
        exitTransition = {
            catalogExitTransition(accessibleNavigation, initialState.destination.route, targetState.destination.route)
        },
        // Returning from the player must not spend the focus budget in a decorative fade.
        popEnterTransition = {
            catalogEnterTransition(accessibleNavigation, initialState.destination.route, targetState.destination.route, returning = true)
        },
        popExitTransition = {
            catalogExitTransition(accessibleNavigation, initialState.destination.route, targetState.destination.route, returning = true)
        },
        // The bar sits below the screens rather than over them, so it never covers a focused row.
        modifier = Modifier.fillMaxSize().padding(
            bottom = if (musicBarShown || syncStayShown) {
                with(LocalDensity.current) {
                    musicBarHeight.toDp()
                }
            } else {
                0.dp
            }
        ).musicPlayKey(music, enabled = !isPlayerRoute(tvRoute)).catalogSearchKey(
            enabled = state.snapshot.currentAccount?.expired == false && isCatalogSearchRoute(backStackEntry?.destination?.route),
            onSearch = {
                if (backStackEntry?.destination?.route?.startsWith("search?") == true) {
                    searchKeyboardRequest++
                } else {
                    nav.navigate(searchRoute())
                }
            }
        )
    ) {
        StartupProbe.first("nav:graph")
        composable("waiting") { StartupMark() }
        composable("servers") { entry ->
            val vm: ServerViewModel = koinViewModel()
            val screen by vm.state.collectAsStateWithLifecycle()
            // The found server a viewer chose, until they say it is theirs (AUTH-02).
            var asking by rememberSaveable { mutableStateOf<String?>(null) }
            var editingHeaders by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { vm.scan() }
            val activity = LocalActivity.current
            DisposableEffect(vm, activity) { onDispose { vm.leave(preserveDrafts = activity?.isChangingConfigurations == true) } }
            LaunchedEffect(screen.connected) {
                if (screen.connected != null) {
                    asking = null
                    vm.consumeConnected()?.let { navigateToSignIn(nav, entry, it) }
                }
            }
            if (editingHeaders) {
                TvServerHeadersDialog(
                    serverTitle = null,
                    savedNames = screen.draftHeaderNames,
                    onAdd = { vm.addDraftHeader(it) },
                    onRemove = { vm.removeDraftHeader(it) },
                    onDismiss = { editingHeaders = false }
                )
            }
            val choices = app.pictureshow.core.serverChoices(
                state.snapshot.rememberedServers,
                state.snapshot.serverAtHand,
                screen.discovered
            )
            val room = state.snapshot.serverAtHand ?: choices.used.firstOrNull()
            val none = choices.used.isEmpty() && choices.found.isEmpty()
            val discoveryFocus =
                rememberDiscoveryFocus(choices.found.firstOrNull()?.id.takeIf { choices.used.isEmpty() }, screen.connecting)
            var typing by rememberSaveable { mutableStateOf(false) }
            var searched by remember { mutableStateOf(false) }
            // Back from the address stands on the button that opened it.
            var typed by rememberSaveable { mutableStateOf(false) }
            // And back from "Is this yours?" on the server it was asked of.
            var asked by rememberSaveable { mutableStateOf<String?>(null) }
            asking?.let { address ->
                val leave = {
                    asking = null
                    vm.cancelConnect()
                    // What went wrong there says nothing about the list.
                    vm.address(screen.address)
                }
                BackHandler(onBack = leave)
                TvAskPage(address) {
                    screen.error?.let { RoomLine(it, error = true) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Action(
                            if (screen.connecting) tr("Connecting…") else tr("Yes, that's mine"),
                            initial = true,
                            enabled = !screen.connecting
                        ) { vm.connectDiscovered(address) }
                        Action(tr("Go back"), onClick = leave)
                    }
                }
                return@composable
            }
            if (typing) {
                BackHandler {
                    typing = false
                    vm.cancelConnect()
                }
                TvAddressPage(room) {
                    RemoteField(
                        tr("Server address"),
                        screen.address,
                        vm::address,
                        initial = true,
                        typing = screen.address.isBlank(),
                        onDone = { vm.connect() }
                    )
                    screen.error?.let { RoomLine(it, error = true) }
                    RoomButtons { first ->
                        Action(
                            if (screen.connecting) tr("Connecting…") else tr("Connect"),
                            first,
                            enabled = !screen.connecting
                        ) { vm.connect() }
                        // Few need them: a proxy in front of the server asks for them (AUTH-21).
                        Action(
                            customHeadersTitle(screen.draftHeaderNames.size),
                            enabled = !screen.connecting,
                            modifier = Modifier.testTag("servers:custom-headers")
                        ) { editingHeaders = true }
                    }
                }
                return@composable
            }
            // Once: a server that drops out of the search and comes back doesn't take the remote.
            var stood by remember { mutableStateOf(false) }
            var joined by remember { mutableStateOf(false) }
            SignInCompletion(joined, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
            Box {
                TvServerPage(room, discoveryFocus.container) {
                    choices.used.forEachIndexed { index, server ->
                        val (named, where) = usedServerLines(state.snapshot, server)
                        val card = remember { FocusRequester() }
                        TvServerCard(
                            named,
                            where,
                            Modifier.focusRequester(card),
                            enabled = !screen.connecting
                        ) {
                            nav.navigate(serverRoute("login", server)) { launchSingleTop = true }
                        }
                        if (index == choices.start) {
                            LaunchedEffect(Unit) { if (!screen.connecting && !typed && asked == null) card.requestFocus() }
                        }
                    }
                    if (choices.found.isNotEmpty() || screen.scanning) FoundHere()
                    choices.found.forEachIndexed { index, server ->
                        val (name, address) = foundServerLines(server, screen.discovered)
                        val card = remember { FocusRequester() }
                        TvServerCard(
                            name,
                            address,
                            (if (index == 0) discoveryFocus.firstServer else Modifier).focusRequester(card),
                            enabled = !screen.connecting
                        ) {
                            typed = false
                            asked = server.address
                            asking = server.address
                        }
                        LaunchedEffect(Unit) {
                            if (asked == server.address && !stood) card.requestFocus()
                        }
                    }
                    when {
                        screen.scanning -> LookingForServers(any = choices.found.isNotEmpty())
                        none && screen.error == null -> RoomLine(tr("No server found on this network"))
                    }
                    screen.error?.let { RoomLine(it, error = true) }
                    val address = remember { FocusRequester() }
                    TvServerCard(
                        tr("Type an address"),
                        null,
                        Modifier.focusRequester(address),
                        enabled = !screen.connecting,
                        icon = KeyboardGlyph
                    ) {
                        vm.address(screen.address)
                        asked = null
                        typed = true
                        typing = true
                    }
                    val gone = asked != null && choices.found.none { it.address == asked }
                    LaunchedEffect(Unit) { stood = true }
                    LaunchedEffect(Unit) { if (typed || gone || choices.start < 0) address.requestFocus() }
                    RoomButtons { first ->
                        // A search the viewer started keeps its button, or the remote would lose its place.
                        val searching = screen.scanning && !searched
                        if (!searching) {
                            Action(
                                if (screen.scanning) tr("Searching…") else tr("Search again"),
                                first,
                                enabled = !screen.connecting
                            ) {
                                searched = true
                                vm.scan()
                            }
                        }
                        if (choices.used.isNotEmpty()) {
                            Action(tr("Who's watching?"), if (searching) first else Modifier) {
                                // Reuse the original chooser; discard this entire Add a server flow.
                                if (!nav.popBackStack("accounts", false)) {
                                    nav.navigate("accounts") {
                                        popUpTo(nav.graph.id) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                            }
                        }
                    }
                }
                NewTvCode(
                    onSignedIn = { joined = true },
                    onPassword = { connected, user -> navigateToSignIn(nav, entry, connected, user, withPassword = true) },
                    Modifier.align(Alignment.TopStart).padding(start = 600.dp, end = TvLook.margin, top = 104.dp)
                )
            }
        }
        composable("accounts") { entry ->
            val pinStore = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<app.pictureshow.core.ProfileLockStore>() }
            val headersStore = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ServerHeadersStore>() }
            val savedHeadersByOrigin by remember(headersStore) {
                headersStore?.headerNames ?: kotlinx.coroutines.flow.flowOf(emptyMap())
            }.collectAsStateWithLifecycle(emptyMap())
            val headerIssues by remember(headersStore) { headersStore?.issues ?: kotlinx.coroutines.flow.flowOf(HeaderIssues()) }
                .collectAsStateWithLifecycle(HeaderIssues())
            var headersForServer by remember { mutableStateOf<Server?>(null) }
            headersForServer?.let { target ->
                if (headersStore != null) {
                    SavedServerHeadersDialog(
                        headersStore,
                        target,
                        state.snapshot.serverDisplayName(target),
                        tv = true,
                        onDismiss = { headersForServer = null }
                    )
                }
            }
            var pinFor by remember { mutableStateOf<app.pictureshow.core.Account?>(null) }
            val accountsVm: AccountsViewModel = koinViewModel()
            pinFor?.takeIf { pinStore != null }?.let { target ->
                ProfilePinDialog(
                    pinStore!!,
                    target.key,
                    target.user.name,
                    tv = true,
                    onUnlocked = {
                        pinFor = null
                        accountsVm.select(target.key)
                    },
                    onPassword = {
                        pinFor = null
                        nav.navigate(serverRoute("login", target.server) + "&username=${Uri.encode(target.user.name)}") {
                            launchSingleTop = true
                        }
                    },
                    onCancel = { pinFor = null }
                )
            }
            val vm: AccountsViewModel = koinViewModel()
            val screen by vm.state.collectAsStateWithLifecycle()
            SignInCompletion(screen.selected, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
            var returnFocus by rememberSaveable { mutableStateOf<String?>(SignOutFocus.take()) }
            var removalOpenerLabel by rememberSaveable { mutableStateOf<String?>(null) }
            // AUTH-20: the picker and its Manage profiles page share this route, so removal focus returns stay here.
            var manage by rememberSaveable { mutableStateOf(false) }
            var returningFromRemoval by rememberSaveable { mutableStateOf(false) }
            var removeKey by rememberSaveable { mutableStateOf<String?>(null) }
            var removeServerId by rememberSaveable { mutableStateOf<String?>(null) }
            var removeServerUrl by rememberSaveable { mutableStateOf<String?>(null) }
            val removingAccount = state.snapshot.accounts.firstOrNull { it.key == removeKey }
            val removingServer = state.snapshot.rememberedServers.firstOrNull { it.id == removeServerId && it.url == removeServerUrl }
            LaunchedEffect(state.snapshot, removeKey, removeServerId, removeServerUrl) {
                // Once a removal commits, the old target must not reopen if that viewer signs in again.
                if (removeKey != null && removingAccount == null) removeKey = null
                if (removeServerId != null && removingServer == null) {
                    removeServerId = null
                    removeServerUrl = null
                }
            }
            fun cancelRemoval() {
                // A removal attempt may clear returnFocus before persistence fails.
                // Rebuild the exact opener from the still-present confirmation target.
                returnFocus = when {
                    removingAccount != null -> "remove:${removingAccount.key}"
                    removingServer != null -> "remove:server:${removingServer.id}:${removingServer.url}"
                    else -> returnFocus
                }
                returningFromRemoval = true
                removeKey = null
                removeServerId = null
                removeServerUrl = null
            }
            if (removingAccount != null || removingServer != null) {
                androidx.compose.runtime.key("removal") {
                    ConfirmationFocus(tr("Cancel")) {
                        BackHandler(enabled = !screen.busy) { cancelRemoval() }
                        // While committing, hardware Back must not expose controls from the parent page.
                        BackHandler(enabled = screen.busy) { }
                        val removal = removingAccount?.let { accountRemoval(state.snapshot, it) }
                            ?: serverRemoval(state.snapshot, requireNotNull(removingServer))
                        Page(removal.question, announceTitle = false) {
                            // The first button reads all of it, so nothing is said twice.
                            for (line in listOf(removal.takes, removal.stays, removal.downloads)) {
                                Text(line, modifier = Modifier.semantics { hideFromAccessibility() })
                            }
                            Message(screen.error)
                            Action(
                                tr("Cancel"),
                                initial = true,
                                enabled = !screen.busy,
                                modifier = Modifier.semantics { contentDescription = removal.spoken }
                            ) { cancelRemoval() }
                            Action(removal.confirm, enabled = !screen.busy) {
                                // The account-store publication drives navigation and dismisses this page.
                                returnFocus = null
                                if (removingAccount != null) {
                                    vm.removeAccount(removingAccount.key)
                                } else {
                                    removingServer?.let(vm::removeServer)
                                }
                            }
                        }
                    }
                }
            } else if (!manage) {
                androidx.compose.runtime.key("picker") {
                    // AUTH-20: who is watching. Removal and other servers' sign-ins live in Manage profiles.
                    val servers = state.snapshot.rememberedServers.distinctBy { it.id to it.url }
                    val severalServers = servers.distinctBy { it.id }.size > 1
                    val offerSignedOutServer = state.snapshot.currentAccount == null && state.snapshot.lastServer != null
                    val initialAccount = state.snapshot.currentAccount ?: state.snapshot.accounts.firstOrNull()
                    val tiles = state.snapshot.accounts.map { account ->
                        val serverName = state.snapshot.serverDisplayName(account.server)
                        ProfileTile(
                            key = account.key,
                            name = account.user.name,
                            server = serverName.takeIf { severalServers },
                            status = accountCardStatus(account),
                            account = account,
                            spoken = listOfNotNull(
                                serverName?.let { tr("{user} on {server}", "user" to account.user.name, "server" to it) }
                                    ?: account.user.name,
                                accountCardStatus(account)
                            ).joinToString(" · ")
                        )
                    }
                    val initialKey = returnFocus ?: when {
                        offerSignedOutServer || initialAccount == null -> "add-user"
                        else -> initialAccount.key
                    }
                    WhoIsWatchingPage(
                        tiles = tiles,
                        serverName = servers.singleOrNull()?.let { state.snapshot.serverDisplayName(it) },
                        initialKey = initialKey,
                        enabled = !screen.busy,
                        message = screen.error,
                        onPick = { tile ->
                            val account = tile.account
                            // A card with no session opens sign-in with its name filled; selecting it first
                            // would make it current and show the expired-session warning (AUTH-10).
                            if (account.expired || account.signedOut) {
                                returnFocus = account.key
                                nav.navigate(serverRoute("login", account.server) + "&username=${Uri.encode(account.user.name)}") {
                                    launchSingleTop = true
                                }
                            } else if (profilePinOnSwitch(pinStore, account.key, state.snapshot.currentKey)) {
                                returnFocus = account.key
                                pinFor = account
                            } else {
                                vm.select(account.key)
                            }
                        },
                        onManageProfile = { tile ->
                            returnFocus = "remove:${tile.key}"
                            manage = true
                        },
                        onAddUser = {
                            returnFocus = "add-user"
                            // Add a viewer where this TV is: the server just signed out of, else the current one, else
                            // the only one. Another server's sign-in is under Switch server or Manage profiles.
                            val target = if (offerSignedOutServer) {
                                state.snapshot.lastServer
                            } else {
                                state.snapshot.currentAccount?.server ?: servers.singleOrNull()
                            }
                            if (target != null) {
                                nav.navigate(serverRoute("login", target)) { launchSingleTop = true }
                            } else {
                                nav.navigate("servers") { launchSingleTop = true }
                            }
                        },
                        onSwitchServer = {
                            returnFocus = "servers"
                            nav.navigate("servers") { launchSingleTop = true }
                        },
                        onManage = {
                            returnFocus = null
                            manage = true
                        }
                    )
                }
            } else {
                androidx.compose.runtime.key("manage") {
                    BackHandler(enabled = !screen.busy) {
                        returnFocus = "manage"
                        manage = false
                    }
                    ConfirmationFocus(
                        removalOpenerLabel.takeIf { returningFromRemoval },
                        onRestored = { returningFromRemoval = false }
                    ) {
                        val offerSignedOutServer = state.snapshot.currentAccount == null && state.snapshot.lastServer != null
                        val servers = state.snapshot.rememberedServers
                        val severalServers = servers.distinctBy { it.id }.size > 1
                        val profileEntries = state.snapshot.accounts.mapIndexed { index, account ->
                            val label = removeAccountLabel(state.snapshot, account)
                            val serverName = state.snapshot.serverDisplayName(account.server)
                            val sub = listOfNotNull(
                                serverName.takeIf { severalServers },
                                accountCardStatus(account)
                            ).joinToString(" · ").takeIf(String::isNotBlank)
                            ManageProfileEntry(
                                key = account.key,
                                account = account,
                                name = account.user.name,
                                subtitle = sub,
                                removeLabel = label,
                                initialProfile = returnFocus == "profile:${account.key}" ||
                                    (returnFocus == null && !offerSignedOutServer && index == 0),
                                initialRemove = returnFocus == "remove:${account.key}",
                                onSelect = {
                                    returnFocus = "profile:${account.key}"
                                    if (account.expired || account.signedOut) {
                                        nav.navigate(serverRoute("login", account.server) + "&username=${Uri.encode(account.user.name)}") {
                                            launchSingleTop = true
                                        }
                                    } else if (profilePinOnSwitch(pinStore, account.key, state.snapshot.currentKey)) {
                                        manage = false
                                        pinFor = account
                                    } else {
                                        manage = false
                                        vm.select(account.key)
                                    }
                                },
                                onRemove = {
                                    returnFocus = "remove:${account.key}"
                                    removalOpenerLabel = label
                                    removeKey = account.key
                                }
                            )
                        }
                        val serverEntries = servers.mapIndexed { index, server ->
                            val identity = "server:${server.id}:${server.url}"
                            val signInLabel = signInAnotherLabel(state.snapshot, server)
                            val removeLabel = removeServerLabel(state.snapshot, server)
                            val origin = app.pictureshow.core.serverHeaderOrigin(server.url)
                            val headerCount = origin?.let { savedHeadersByOrigin[it]?.size } ?: 0
                            ManageServerEntry(
                                identity = identity,
                                displayName = state.snapshot.serverDisplayName(server) ?: tr("Jellyfin server"),
                                signInLabel = signInLabel,
                                removeLabel = removeLabel,
                                initialSignIn = returnFocus == identity ||
                                    (returnFocus == null && (offerSignedOutServer || state.snapshot.accounts.isEmpty()) && index == 0),
                                initialRemove = returnFocus == "remove:$identity",
                                onSignIn = {
                                    returnFocus = identity
                                    nav.navigate(serverRoute("login", server)) { launchSingleTop = true }
                                },
                                onRemove = {
                                    returnFocus = "remove:$identity"
                                    removalOpenerLabel = removeLabel
                                    removeServerId = server.id
                                    removeServerUrl = server.url
                                },
                                headersLabel = customHeadersLabel(headerCount, headerIssues.forDialog(server.url)),
                                onHeaders = headersStore?.let { { headersForServer = server } }
                            )
                        }
                        ManageProfilesPage(
                            profiles = profileEntries,
                            servers = serverEntries,
                            enabled = !screen.busy,
                            error = screen.error,
                            initialAddServer = returnFocus == "add" ||
                                (returnFocus == null && state.snapshot.accounts.isEmpty() && servers.isEmpty()),
                            initialDone = false,
                            onAddServer = {
                                returnFocus = "add"
                                nav.navigate("servers") { launchSingleTop = true }
                            },
                            onDone = {
                                returnFocus = "manage"
                                manage = false
                            }
                        )
                    }
                }
            }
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
            DisposableEffect(vm, activity) {
                onDispose { vm.leave(preserveInput = activity?.isChangingConfigurations == true) }
            }
            val focusManager = LocalFocusManager.current
            val quickFocus by entry.savedStateHandle.getStateFlow(SIGN_IN_FROM_CODE, false).collectAsStateWithLifecycle()
            val sessionEnded = state.snapshot.currentAccount?.let {
                it.expired &&
                    !it.signedOut &&
                    it.server.id == server.id &&
                    it.server.url == server.url &&
                    it.user.name == entry.arguments?.getString("username")
            } == true
            BackHandler(enabled = nav.previousBackStackEntry == null) { leaveLogin(nav) }
            // Approving on a phone beats typing a password with a remote, so a new viewer, and a saved one who has to sign in
            // again, goes straight to the code (AUTH-04). It is only known once the server answers; until then "Use a
            // password" is the one other way on.
            val savedName = entry.arguments?.getString("username").orEmpty()
            val usePassword by entry.savedStateHandle.getStateFlow(SIGN_IN_WITH_PASSWORD, false).collectAsStateWithLifecycle()
            val untouched = (screen.username.isBlank() || screen.username == savedName) && screen.password.isBlank()
            val toCode = !usePassword && untouched && (screen.loading || screen.quickConnect)
            LaunchedEffect(toCode, screen.loading) {
                if (toCode && !screen.loading && nav.currentBackStackEntry == entry) {
                    nav.navigate(quickRoute(server, savedName, sessionEnded)) { launchSingleTop = true }
                }
            }
            val title = tr("Sign in to {server}", "server" to (state.snapshot.serverDisplayName(server) ?: "Jellyfin"))
            if (toCode) {
                TvCodePage(title, server, sessionEnded, code = null, waiting = true) {
                    Action(tr("Use a password"), initial = true) { entry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true }
                }
                return@composable
            }
            // Sign in again after Sign out (AUTH-10): the saved name is filled, so Password is where the viewer starts.
            val knownUser = state.snapshot.accounts.any {
                it.signedOut &&
                    it.server.id == server.id &&
                    it.server.url == server.url &&
                    it.user.name == entry.arguments?.getString("username")
            }
            TvPasswordPage(title, server, screen.users, enabled = !screen.busy, onUser = { vm.username(it.name) }) {
                if (sessionEnded) RoomLine(tr("Your session ended. Sign in again."))
                RemoteField(
                    tr("Username"),
                    screen.username,
                    vm::username,
                    initial = !quickFocus && !knownUser && !sessionEnded,
                    enabled = !screen.busy,
                    fills = ContentType.Username,
                    onDone = { focusManager.moveFocus(FocusDirection.Down) }
                )
                RemoteField(
                    tr("Password"),
                    screen.password,
                    vm::password,
                    password = true,
                    initial = !quickFocus && (knownUser || sessionEnded),
                    enabled = !screen.busy,
                    fills = ContentType.Password,
                    onDone = vm::signIn
                )
                Message(screen.error)
                Message(screen.notice)
                RoomButtons { first ->
                    Action(
                        if (screen.busy) tr("Signing in…") else tr("Sign in"),
                        first,
                        enabled = !screen.busy,
                        onClick = vm::signIn
                    )
                    if (screen.quickConnect) {
                        Action(tr("Use a code"), initial = quickFocus, enabled = !screen.busy) {
                            entry.savedStateHandle[SIGN_IN_FROM_CODE] = true
                            // Back from the code comes back here from now on.
                            entry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true
                            nav.navigate(quickRoute(server, savedName, sessionEnded)) { launchSingleTop = true }
                        }
                    }
                    if (screen.retryHeaders) Action(tr("Try again"), enabled = !screen.busy, onClick = vm::loadOptions)
                }
            }
        }
        composable(
            "quick?server={server}&username={username}&ended={ended}",
            arguments = listOf(
                navArgument("server") { type = NavType.StringType },
                navArgument("username") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("ended") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { entry ->
            val signingIn = entry.arguments?.getString("username").orEmpty()
            val sessionEnded = entry.arguments?.getBoolean("ended") == true
            val server = remember(entry) { Json.decodeFromString<Server>(requireNotNull(entry.arguments?.getString("server"))) }
            val loginEntry = remember(entry) {
                nav.getBackStackEntry("login?server={server}&username={username}")
            }
            val vm: QuickConnectViewModel = koinViewModel(
                viewModelStoreOwner = loginEntry,
                parameters = { parametersOf(server, loginEntry.savedStateHandle) }
            )
            val screen by vm.state.collectAsStateWithLifecycle()
            // The parent sign-in entry keeps this attempt across Back. Android saves its short-lived
            // code and secret with that entry for process restoration, never in account persistence.
            // Leaving the sign-in flow clears the owner and cancels polling.
            LaunchedEffect(vm) { vm.start() }
            // A code that opened by itself has no page of its own to go back to: Back leaves signing in.
            val back = {
                val openedItself = loginEntry.savedStateHandle.get<Boolean>(SIGN_IN_WITH_PASSWORD) != true
                nav.popBackStack()
                if (openedItself) leaveLogin(nav)
            }
            BackHandler(onBack = back)
            SignInCompletion(screen.signedIn, entry.id, nav, state.snapshot, installedKey, installedExpired, accounts)
            val title = if (signingIn.isNotBlank()) {
                tr("Sign in as {name}", "name" to signingIn)
            } else {
                tr("Sign in to {server}", "server" to (state.snapshot.serverDisplayName(server) ?: "Jellyfin"))
            }
            val qrUrl = remember(server.url, screen.code) {
                screen.code?.let { app.pictureshow.core.quickConnectApprovalUrl(server.url, it) }
            }
            TvCodePage(
                title,
                server,
                sessionEnded,
                screen.code.takeUnless { screen.disabled },
                waiting = screen.busy,
                qrUrl = qrUrl.takeUnless { screen.disabled },
                note = {
                    if (screen.renewed) StatusLine(tr("New code ready"), flushStart = true)
                    if (screen.disabled) StatusLine(tr("Quick Connect is disabled on this server."), flushStart = true)
                    screen.error?.let { StatusLine(it, color = DarkLook.error, flushStart = true) }
                }
            ) {
                // Trying again takes its button away: the remote steps to the next one first.
                val password = remember { FocusRequester() }
                if (screen.error != null) {
                    Action(tr("Try again"), initial = screen.code == null) {
                        password.requestFocus()
                        vm.start()
                    }
                }
                Action(
                    tr("Use a password"),
                    Modifier.focusRequester(password),
                    initial = screen.error == null || screen.code != null
                ) {
                    loginEntry.savedStateHandle[SIGN_IN_WITH_PASSWORD] = true
                    loginEntry.savedStateHandle[SIGN_IN_FROM_CODE] = false
                    nav.popBackStack()
                }
            }
        }

        listOf("home", "libraries").forEach { destination ->
            composable(destination) {
                state.snapshot.currentAccount?.let { account ->
                    val profile: HomeViewModel = koinViewModel(key = account.key, parameters = { parametersOf(account) })
                    val vm = homeModel(account, catalog)
                    val screen by vm.state.collectAsStateWithLifecycle()
                    val profileState by profile.state.collectAsStateWithLifecycle()
                    val headerRecovery = homeHeaderRecovery(account.server, state.snapshot.serverDisplayName(account.server), tv = true) {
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
                    val watchDownloads = rememberHomeDownloadsOffer(screen, account.key) { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) }
                    val seerrConnected = rememberSeerrConnection(account.key) != null
                    val liveTvOffered = rememberLiveTvOffered(account)
                    if (editing) HomeCustomization(screen, account, catalogService, vm::customize) { editing = false }
                    CompositionLocalProvider(LocalCardFrames provides cardFrames) {
                        CatalogHome(
                            screen.copy(
                                busy = profileState.busy,
                                error = headerRecovery?.message ?: screen.error ?: profileState.error,
                                rows = if (destination ==
                                    "libraries"
                                ) {
                                    listOf(app.pictureshow.core.HomeRow("libraries", tr("Libraries"), screen.libraries, library = true))
                                } else {
                                    screen.rows
                                },
                                railLibraries = screen.railLibraries.takeUnless { destination == "libraries" }
                            ),
                            profileState.account.copy(server = account.server),
                            serverLabel = state.snapshot.serverDisplayName(account.server),
                            onOpen = { nav.navigate(itemRoute(it)) },
                            onRetry = {
                                profile.verify()
                                vm.reload()
                            },
                            onHeaderSettings = headerRecovery?.open,
                            onSwitchUser = { nav.navigate("accounts") { launchSingleTop = true } },
                            onSignOut = profile::signOut,
                            onSearch = { nav.navigate(searchRoute()) },
                            onResume = vm::resumed,
                            onSettings = { nav.navigate("settings") },
                            onCustomize = {
                                if (app.pictureshow.core.canOpenHomeEditor(screen.preferencesReady)) {
                                    vm.customizationOpened()
                                    editing = true
                                }
                            },
                            onLiveTv = { nav.navigate("live-tv") },
                            liveTv = liveTvOffered,
                            onFavorites = { nav.navigate("favorites") },
                            onWatchingInView = vm::watchingInView,
                            onRowsInView = vm::rowsInView,
                            onDownloads = { nav.navigate(OFFLINE_DOWNLOADS_ROUTE) },
                            onWatchDownloads = watchDownloads,
                            onRequests = if (seerrConnected) {
                                { nav.navigate(SEERR_ROUTE) }
                            } else {
                                null
                            },
                            music = rememberHomeMusic(music, openNow).takeUnless { destination == "libraries" }
                        )
                    }
                }
            }
        }
        composable("favorites") {
            state.snapshot.currentAccount?.takeUnless { it.expired }?.let { account ->
                val vm: FavoritesViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "favorites:${account.key}") {
                    FavoritesViewModel(account, catalog)
                }
                TvFavoritesScreen(vm) { nav.navigate(itemRoute(it)) }
            }
        }
        composable("live-tv") {
            state.snapshot.currentAccount?.takeUnless { it.expired }?.let { account ->
                val vm: LiveTvViewModel = koinViewModel(key = "live:${account.key}", parameters = { parametersOf(account) })
                LiveTvScreen(vm, account, tv = true, onPlay = {
                    nav.navigate(playerRoute(it, true))
                }, onRecording = { nav.navigate(liveRecordingItemRoute(it)) }, onBack = { nav.popBackStack() })
            }
        }
        offlineTvScreens(nav, { state.snapshot.currentAccount }, { catalog }, music::beforeVideo)
        aboutScreens(nav)
        supporterScreen(nav)
        seerrTvScreens(nav) { state.snapshot.currentAccount?.takeUnless { it.expired } }
        composable(ADD_DEVICE_ROUTE) {
            state.snapshot.currentAccount?.let { account ->
                joining?.let { TvAddDevice(it, koinInject(), account) { nav.popBackStack() } }
            }
        }
        composable(DEVICES_ROUTE) {
            state.snapshot.currentAccount?.let { account ->
                val http: io.ktor.client.HttpClient = koinInject()
                if (joining != null) {
                    TvDevicesScreen(
                        remember { signedInDevices(context, http) },
                        joining,
                        account,
                        onAdd = { nav.navigate(ADD_DEVICE_ROUTE) { launchSingleTop = true } }
                    ) { nav.popBackStack() }
                }
            }
        }
        composable("this-tv") {
            ThisTvScreen(koinInject()) { nav.popBackStack() }
        }
        composable("settings") {
            state.snapshot.currentAccount?.let { account ->
                val vm: PlaybackSettingsViewModel = koinViewModel(key = account.key, parameters = { parametersOf(account) })
                val screen by vm.state.collectAsStateWithLifecycle()
                // The Account group signs out through the same model as Home's Sign out button.
                val profile: HomeViewModel = koinViewModel(key = "settings:${account.key}", parameters = { parametersOf(account) })
                val profileState by profile.state.collectAsStateWithLifecycle()
                val settingsContext = LocalContext.current
                var supportedPassthrough by remember { mutableStateOf(emptySet<PassthroughEncoding>()) }
                DisposableEffect(Unit) {
                    val probe = DeviceCapabilityProbe(settingsContext)
                    fun update(capabilities: app.pictureshow.core.playback.DeviceCapabilities) {
                        supportedPassthrough = capabilities.audioOutput.passthrough
                    }
                    probe.start(onChanged = ::update)
                    onDispose { probe.close() }
                }
                val home = rememberHomeLayout(catalog, state.snapshot.currentAccount)
                TvSettings(
                    SettingsEnv(
                        state = screen,
                        onLocal = vm::local,
                        onServer = { name, value -> vm.server(name, value) },
                        onSwitch = { name, value -> vm.server(name, value) },
                        onRetry = vm::reload,
                        supportedPassthrough = supportedPassthrough,
                        account = SettingsAccount(
                            profileState.account.user.name,
                            state.snapshot.serverDisplayName(account.server),
                            account.server.url,
                            account.server.version
                        ),
                        signingOut = profileState.busy,
                        onSwitchUser = { nav.navigate("accounts") { launchSingleTop = true } },
                        onSwitchServer = { nav.navigate("servers") { launchSingleTop = true } },
                        onSignOut = profile::signOut,
                        onAddDevice = { nav.navigate(ADD_DEVICE_ROUTE) }.takeIf { joinWorks && account.signedIn },
                        onDevices = { nav.navigate(DEVICES_ROUTE) }.takeIf { account.signedIn },
                        home = home.first,
                        onHome = home.second,
                        onEditHome = rememberHomeEditor(nav, account, catalog, catalogService),
                        downloads = account.takeIf { offlineEngine != null },
                        seerrUser = rememberSeerrConnection(account.key)?.user?.name.orEmpty(),
                        onSeerr = { nav.navigate(SEERR_CONNECT_ROUTE) },
                        onThisDevice = { nav.navigate("this-tv") },
                        onSupport = { nav.navigate("supporter") },
                        onAbout = { nav.navigate("about") }
                    ),
                    onBack = { nav.popBackStack() }
                )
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
                LaunchedEffect(entry) {
                    vm.initialize(entry.savedStateHandle, entry.arguments?.getString("query").orEmpty())
                }
                // Search is the only field a controller can type into; sign-in and Quick Connect never register.
                RemoteTextDestination(remoteTarget::setSearchField) { vm.query(it, immediate = true) }
                val offers = rememberSeerrOffers(account, screen)
                SearchScreen(
                    screen, account, entry.arguments?.getBoolean("keyboard") ?: true,
                    vm::query, vm::submit, { vm.query(it, immediate = true) }, vm::clearRecent, vm::retry,
                    onOpen = {
                        vm.opened()
                        nav.navigate(seerrTitleRoute(it) ?: itemRoute(it))
                    },
                    keyboardRequest = searchKeyboardRequest,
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
                // Recover to detail rather than replaying the route's original start offset.
                PlayerRestoration(item, onRestore = {
                    if (nav.currentBackStackEntry?.id == entry.id) recoverPlaybackEntry(nav, it)
                }) { onCurrentItem ->
                    var playing by remember(entry) { mutableStateOf(item) }
                    CompositionLocalProvider(
                        LocalPlayingList provides remember(entry) { PlayingLists.find(entry.arguments?.getInt("list") ?: 0) },
                        LocalSyncOpen provides entry.savedStateHandle.syncOpen(),
                        LocalPlaybackStartOrigin provides playbackStartOrigin(entry.arguments?.getBoolean("savedResume") == true)
                    ) {
                        PlayerScreen(account, item, entry.arguments?.getLong("start") ?: 0, catalog, {
                            playing = it
                            onCurrentItem(it)
                        }, onExit = { exitPlayback(playing) })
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
                    val vm: MusicLibraryViewModel = koinViewModel(parameters = { parametersOf(account, item) })
                    TvMusicLibrary(vm, music, openNow) { next, role -> nav.navigate(musicRoute(next, role, item.id)) }
                } else {
                    val role = entry.arguments?.getString("role").orEmpty()
                    val vm: MusicDetailViewModel = koinViewModel(parameters = { parametersOf(account, item, role, library, catalog) })
                    TvMusicDetail(vm, music, {
                        nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { launchSingleTop = true }
                    }, openNow) { next, nextRole ->
                        nav.navigate(musicRoute(next, nextRole, library))
                    }
                }
            }
        }
        composable(MUSIC_NOW_ROUTE) {
            TvMusicNow(
                music,
                catalog,
                onOpen = { item, role ->
                    // The page takes the player's place, so Back goes to where the player was opened from.
                    nav.navigate(musicRoute(item, role)) { popUpTo(MUSIC_NOW_ROUTE) { inclusive = true } }
                }
            ) { nav.popBackStack() }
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
                PhotoViewer(account, vm, tv = true) { nav.popBackStack() }
            }
        }
        composable(
            "item?item={item}&liveRecording={liveRecording}&genre={genre}&kind={kind}",
            arguments = listOf(
                navArgument("item") { type = NavType.StringType },
                navArgument("liveRecording") {
                    type = NavType.BoolType
                    defaultValue = false
                },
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
                    PersonScreen(screen, { nav.navigate(itemRoute(it)) }, vm::nearEnd, vm::retry)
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
                        vm.shuffle({
                            nav.ifFront(entry) { nav.navigate(listPlayerRoute(it, shuffled = true, name = item.name)) }
                        }, nothing, wanted)
                    }
                    val open = { title: MediaItem -> nav.navigate(itemRoute(title)) }
                    val openKind = { kind: String -> nav.navigate(itemRoute(item) + "&kind=$kind") }
                    if (item.type == "Playlist") {
                        CompositionLocalProvider(LocalLeftOn provides rememberLeftOn(entry)) {
                            TvPlaylistPage(screen, { vm.play(it, play, nothing, wanted) }, shuffle, vm::sort, vm::favorite, open, vm::retry)
                        }
                    } else {
                        TvCollectionPage(screen, { vm.play(0, play, nothing, wanted) }, shuffle, vm::favorite, open, openKind, vm::retry)
                    }
                } else if (!opensDetail(item)) {
                    CompositionLocalProvider(LocalCardFrames provides cardFrames) {
                        TvLibraryPage(
                            account,
                            item,
                            entry.arguments?.getString("genre"),
                            catalog,
                            catalogService,
                            onOpen = { opened, screen ->
                                val photo = opened.type == "Photo"
                                nav.navigate(if (photo) photoRoute(opened, screen.sortBy, screen.descending) else itemRoute(opened))
                            },
                            onOpenGenre = { genre -> nav.navigate(genreRoute(item, genre)) },
                            onShufflePlay = { playable -> nav.ifFront(entry) { nav.navigate(playerRoute(playable, false)) } },
                            kind = entry.arguments?.getString("kind")
                        )
                    }
                } else {
                    val vm: CatalogDetailViewModel = koinViewModel(parameters = { parametersOf(account, item, catalog) })
                    val screen by vm.state.collectAsStateWithLifecycle()
                    val discoveryVm: DetailDiscoveryViewModel = koinViewModel(parameters = { parametersOf(account, item, catalog) })
                    val discovery by discoveryVm.state.collectAsStateWithLifecycle()
                    val context = LocalContext.current
                    var subtitleTarget by remember { mutableStateOf<MediaItem?>(null) }
                    val frameHttp: io.ktor.client.HttpClient = koinInject()
                    val identities: DeviceIdentityStore = koinInject()
                    val chapterFrames = remember(account.key, item.id) {
                        ChapterFrames(frameHttp, account) {
                            ClientIdentity(
                                deviceDisplayName(context),
                                account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
                                BuildConfig.VERSION_NAME
                            )
                        }
                    }
                    DisposableEffect(chapterFrames) { onDispose { chapterFrames.close() } }
                    // PLAY-17: leaving this page (or opening the player from it) ends its finished line.
                    DisposableEffect(vm) { onDispose { vm.leftPage() } }
                    LaunchedEffect(entry) {
                        entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            vm.resumed()
                            awaitCancellation()
                        }
                    }
                    CompositionLocalProvider(
                        LocalCardFrames provides cardFrames,
                        LocalLeftOn provides rememberLeftOn(entry),
                        LocalLeftInSeason provides rememberLeftInSeason(entry)
                    ) {
                        val choice = rememberPlayChoice(account, screen, catalog, local = false)
                        val opened = choice?.applied(screen) ?: screen
                        val menu = rememberTitleMenu(
                            account,
                            opened,
                            choice,
                            touch = false,
                            onFindSubtitles = { subtitleTarget = it },
                            onPlay = { playable, resume -> nav.navigate(playerRoute(playable, resume)) },
                            onChanged = vm::reload,
                            session = catalog,
                            onWatchTogether = sync::show,
                            season = SeasonMenuActions(vm::played, vm::favorite, vm::season) { season ->
                                offlineDownloadRoute(season, season.id, app.pictureshow.core.seasonTitle(season))?.let { nav.navigate(it) }
                            }
                        )
                        ThemeMusic(account, screen.item ?: item, catalog)
                        CatalogDetail(
                            opened,
                            { nav.navigate(itemRoute(it)) },
                            vm::season,
                            vm::played,
                            vm::favorite,
                            vm::reload,
                            onPlay = { playable, resume -> nav.navigate(playerRoute(playable, resume)) },
                            onFocusRestored = { target, focused -> exitHandoff?.finish(entry.id, target, focused) },
                            onPendingAction = { action -> exitHandoff?.accessibleSelect(entry.id, action) ?: false },
                            onPendingFocus = { exitHandoff?.accessibleFocus(entry.id) },
                            onPendingQueueNeeded = {
                                if (nav.currentBackStackEntry?.id == entry.id) exitHandoff?.prepare(entry.id)
                            },
                            onPendingControlsReady = { exitHandoff?.live(entry.id, it) },
                            onControlsShown = { exitHandoff?.shown(entry.id) },
                            onPendingQueueExpired = { exitHandoff?.expired(entry.id) == true },
                            onPlayedRequest = vm::playedRequested,
                            origin = item,
                            recordingContext = entry.arguments?.getBoolean("liveRecording") == true,
                            onDownload = { shown, season, seasonName ->
                                offlineDownloadRoute(shown, season, seasonName)?.let { nav.navigate(it) }
                            },
                            discovery = discoveryRows(screen.item ?: item, discovery, account.server),
                            onDiscovery = { chosen ->
                                openDiscovery(context, chosen, { nav.navigate(it) }) { nav.navigate(itemRoute(it)) }
                            },
                            onSubtitleDownload = { subtitleTarget = it },
                            onPlayAt = { playable, positionMs -> nav.navigate(playerRoute(playable, positionMs)) },
                            onEpisodeShown = vm::episodeShown,
                            onShuffle = {
                                vm.shufflePlay(
                                    onReady = { nav.ifFront(entry) { nav.navigate(playerRoute(it, false)) } },
                                    onNothing = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                                )
                            },
                            chapterFrame = chapterFrames::frame,
                            choice = choice,
                            menu = menu,
                            onEpisodeMark = vm::episode
                        )
                    }
                    subtitleTarget?.let { target ->
                        TvSubtitleDownloadDialog(account, target) { subtitleTarget = null }
                    }
                }
            }
        }
    }
    CardMenuHost(activeAccount, catalog, nav, touch = false)
    TvMusicDock(
        music,
        barShown = musicBarShown,
        stayShown = syncStayShown,
        onHeight = { musicBarHeight = it },
        onOpen = openNow
    ) { TvSyncStayReminder(tvRoute) }
    val tvRemote: RemoteControllerHost = koinInject()
    TvMusicPrompts(music) { play -> tvRemote.playNow(play.tracks.drop(play.start ?: 0).map(MusicTrack::id)) }
    // Not over a player, a photo or Live TV's guide preview: there the picture on screen is the point.
    TvScreensaverHost(
        state.snapshot.currentAccount?.takeUnless { it.expired || it.signedOut },
        catalog,
        suppressed = isPlayerRoute(tvRoute) || tvRoute?.startsWith("photo?") == true || tvRoute == "live-tv"
    )
    // Over the screensaver too: whoever picked this TV on a new phone is waiting for the code.
    joining?.let { TvJoiningHost(it, activeAccount?.takeUnless { account -> account.signedOut }, tvRoute, musicState.sounding) }
}

@Composable
internal fun Page(
    title: String,
    modifier: Modifier = Modifier,
    announceTitle: Boolean = true,
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit
) {
    val restoring = LocalRestoringConfirmationFocus.current
    Box(modifier.fillMaxSize().background(AppBackground).padding(horizontal = 48.dp, vertical = 32.dp)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.semantics {
                    if (announceTitle && !restoring) heading() else hideFromAccessibility()
                }
            )
            content()
        }
    }
}

@Composable
internal fun Action(label: String, modifier: Modifier = Modifier, initial: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    val restoring = LocalRestoringConfirmationFocus.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.focusRequester(focus).focusProperties {
            // The acknowledgement predicate assumes the offered action owns both cursors.
            // Hiding siblings from TalkBack alone still lets a fast remote key reach them.
            canFocus = !restoring || initial
        }.semantics {
            if (restoring && !initial) hideFromAccessibility()
        }
    ) { Text(label) }
    LaunchedEffect(Unit) {
        if (initial && enabled) {
            focus.requestFocus()
        }
    }
}

@Composable
internal fun Message(message: String?) {
    if (message != null) StatusLine(message, color = DarkLook.error)
}

@Composable
internal fun QuickConnectCode(code: String, announce: ((String) -> Unit)? = null) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val host = LocalView.current
    val announcer by rememberUpdatedState(announce)
    var published by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val label = tr("Quick Connect code {code}", "code" to code.toList().joinToString(" "))
    CodeFigures(
        code,
        DarkLook.text,
        if (published) {
            Modifier.semantics { contentDescription = label }
        } else {
            Modifier.clearAndSetSemantics { hideFromAccessibility() }
        }
    )
    LaunchedEffect(lifecycle) {
        do {
            published = false
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            published = true
            repeat(2) { withFrameNanos { } }
        } while (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        ready = true
    }
    LaunchedEffect(label, ready, lifecycle) {
        if (ready) {
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            val deliver = announcer
            if (deliver != null) {
                deliver(label)
            } else {
                // A bounded announcement handles arrival and renewal without moving either
                // cursor. Live-region delivery is unreliable for this TV code label.
                @Suppress("DEPRECATION")
                host.announceForAccessibility(label)
            }
        }
    }
}

@Composable
internal fun StatusLine(
    message: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    announce: Boolean = true,
    flushStart: Boolean = false
) {
    val restoring = LocalRestoringConfirmationFocus.current
    // Focus changes must not look like content updates to a live region. Keep the text on
    // its own semantics node; the focusable container reads its non-actionable child.
    // A very wide line can lose spatial Up/Down to a more distant narrow button.
    // Keep status centres near the left-aligned controls, including at larger text sizes.
    Box(
        Modifier.widthIn(max = 360.dp).focusProperties { canFocus = !restoring }.then(
            if (restoring) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        ).then(
            if (flushStart) Modifier.padding(vertical = 4.dp) else Modifier.readableFocus().padding(12.dp)
        )
    ) {
        Text(
            message,
            color = color,
            modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
        )
    }
}

@Composable
internal fun RemoteField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    initial: Boolean = false,
    password: Boolean = false,
    enabled: Boolean = true,
    focus: FocusRequester = remember { FocusRequester() },
    /** Opens the keyboard at once, for a page that was opened to type on. */
    typing: Boolean = false,
    /** What a password manager may fill in here. */
    fills: ContentType? = null,
    onDone: () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    // Read-only until the remote's center button is pressed: a writable text field opens the keyboard as soon as it is
    // focused, and on a TV the keyboard then takes the D-pad and the first press types its highlighted key.
    var editing by remember { mutableStateOf(false) }
    val navigation = remember { RemoteFieldNavigation() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The field supplies this label in both traversal directions. Clear the caption
        // text too: TalkBack counts hidden text when deciding whether a group is a stop.
        Text(label, Modifier.clearAndSetSemantics {}, color = DarkLook.second, style = TvType.cardTitle)
        BasicTextField(
            value = value,
            onValueChange = onValue,
            enabled = enabled,
            readOnly = !editing,
            singleLine = true,
            textStyle = TvType.body.copy(color = DarkLook.text),
            cursorBrush = SolidColor(DarkLook.amber),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = {
                keyboard?.hide()
                editing = false
                onDone()
            }),
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    focused = it.isFocused
                    if (!it.isFocused) {
                        editing = false
                        navigation.clear()
                    }
                }
                .onPreviewKeyEvent {
                    when {
                        !enabled -> false

                        navigation.handle(it) { key ->
                            editing = false
                            keyboard?.hide()
                            focusManager.moveFocus(if (key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down)
                        } -> true

                        // Nothing to move a cursor through until the field is edited; what is beside it is the next stop.
                        !editing && it.type == KeyEventType.KeyDown && (it.key == Key.DirectionLeft || it.key == Key.DirectionRight) ->
                            focusManager.moveFocus(if (it.key == Key.DirectionLeft) FocusDirection.Left else FocusDirection.Right)

                        // Consume both halves so opening the keyboard on release cannot type a key into it.
                        it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter -> {
                            if (it.type == KeyEventType.KeyUp) {
                                if (editing) keyboard?.show() else editing = true
                            }
                            true
                        }

                        else -> false
                    }
                }
                .border(
                    if (focused) 2.dp else 1.dp,
                    if (focused) DarkLook.focus else DarkLook.fieldEdge,
                    RoundedCornerShape(TvLook.panelRadius)
                )
                .background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius))
                .padding(horizontal = 16.dp, vertical = 13.dp)
                .semantics {
                    contentDescription = label
                    fills?.let { contentType = it }
                    // The field remains read-only for hardware focus until activated, but is editable
                    // through accessibility. Preserve BasicTextField's password transformation.
                    isEditable = enabled
                    setText {
                        if (enabled) onValue(it.text)
                        enabled
                    }
                }
                .editWithKeyboard {
                    focus.requestFocus()
                    editing = true
                    keyboard?.show()
                }
        )
    }
    LaunchedEffect(Unit) {
        if (initial) focus.requestFocus()
        if (initial && typing) {
            withFrameNanos { }
            editing = true
        }
    }
}

/**
 * What shows while saved sign-ins load: the same navy and centred mark as the starting window, so a cold start reads as
 * one splash rather than a splash, then a blank page with "Loading…". The mark is an API 26 vector; older TVs get navy.
 */
@Composable
internal fun StartupMark() {
    Box(
        Modifier.fillMaxSize().background(AppBackground).semantics { contentDescription = tr("Pictureshow is loading") },
        contentAlignment = Alignment.Center
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                // Android 12 draws its own starting window with the mark on a 288 dp canvas.
                modifier = Modifier.size(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 288.dp else 160.dp).testTag("startup:mark")
            )
        }
    }
}
