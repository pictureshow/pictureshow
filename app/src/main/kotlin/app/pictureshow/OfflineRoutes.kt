/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.isMissing
import app.pictureshow.core.offline.OfflineEntry
import app.pictureshow.core.offline.OfflinePhase
import app.pictureshow.core.offline.OfflineResourceRole
import app.pictureshow.core.offline.OfflineSettleResult
import app.pictureshow.core.playback.FRESH_START_TIMEOUT_MS
import org.koin.compose.koinInject
import org.koin.core.context.GlobalContext

internal const val OFFLINE_DOWNLOADS_ROUTE = "downloads"
internal const val OFFLINE_STORAGE_ROUTE = "downloads-storage"

/** [startMs] is where a title's own page said Play starts; without it the player resumes from the device's own place, as Downloads does. */
internal fun offlinePlayerRoute(entry: OfflineEntry, startMs: Long? = null) =
    "offline-player?entry=${Uri.encode(entry.id)}" + (startMs?.let { "&start=${it.coerceAtLeast(0)}" } ?: "")

internal const val OFFLINE_PLAYER_ROUTE = "offline-player?entry={entry}&start={start}"

private val offlinePlayerArguments = listOf(
    navArgument("entry") { type = NavType.StringType },
    navArgument("start") {
        type = NavType.LongType
        defaultValue = -1L
    }
)

/** P-11: a settled viewing refreshes what the catalog shows; one the server didn't take says it's kept here. */
private fun offlineViewingSettled(
    context: Context,
    nav: NavController,
    catalog: () -> CatalogSession,
    notify: Boolean
): (OfflineSettleResult) -> Unit = { result ->
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        when (result) {
            OfflineSettleResult.Settled, OfflineSettleResult.Conflict -> catalog().refresh()
            // Said once the viewer has left: the next downloaded episode of a binge on a plane doesn't need it each time.
            OfflineSettleResult.Failed -> if (notify && !isPlayerRoute(nav.currentDestination?.route)) {
                android.widget.Toast.makeText(context, OFFLINE_PROGRESS_KEPT, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Movies and episodes download as themselves; a series offers the season on screen. */
internal fun offlineOffersDownload(item: MediaItem): Boolean = item.type != "Recording" &&
    // CAT-21: there is no file to download for an episode the library doesn't have.
    !item.isMissing &&
    // A container offers episodes; its own file-download flag says nothing about those children.
    // Its Status isn't a recording's either: a show's is "Continuing" or "Ended", which hid Download on most shows.
    (
        item.type in listOf("Series", "Season") ||
            item.canDownload != false &&
            !app.pictureshow.core.offline.offlineRecordingIncomplete(item.isInProgress, item.recordingStatus)
        )

internal fun offlineDownloadRoute(item: MediaItem, seasonId: String?, seasonName: String?): String? {
    if (!offlineOffersDownload(item)) return null
    val series = if (item.type == "Series") item.id else item.seriesId
    return when {
        item.type in listOf("Movie", "Episode", "Video") -> offlineRoute(item.id, null, null, item.name)
        item.type in listOf("Series", "Season") && seasonId != null && series != null ->
            offlineRoute(
                seasonId,
                series,
                seasonId,
                listOfNotNull(
                    item.seriesName ?: item.name.takeIf {
                        item.type == "Series"
                    },
                    seasonName
                ).joinToString(", ")
            )
        else -> null
    }
}

private fun offlineRoute(item: String, series: String?, season: String?, title: String) = "download?item=${Uri.encode(
    item
)}&series=${Uri.encode(series.orEmpty())}&season=${Uri.encode(season.orEmpty())}&title=${Uri.encode(title)}"

private val previewArguments = listOf(
    navArgument("item") { type = NavType.StringType },
    navArgument("series") {
        type = NavType.StringType
        defaultValue = ""
    },
    navArgument("season") {
        type = NavType.StringType
        defaultValue = ""
    },
    navArgument("title") {
        type = NavType.StringType
        defaultValue = ""
    }
)

private fun NavBackStackEntry.text(name: String) = arguments?.getString(name)?.takeIf(String::isNotEmpty)

/** Downloads as the first screen has nothing behind it: Back leaves the app rather than showing an empty graph. */
@Composable
private fun rememberDownloadsBack(nav: NavController): () -> Unit {
    val activity = LocalActivity.current
    return { if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack() }
}

private fun NavController.openLibrary() = navigate("home") {
    popUpTo(graph.id) { inclusive = true }
    launchSingleTop = true
}

/** Everything the local player needs, loaded with no network. */
@Composable
private fun OfflineLocalPlayer(
    account: Account?,
    entryId: String,
    startMs: Long,
    onSettled: (OfflineSettleResult) -> Unit,
    onGone: () -> Unit,
    onLeave: (String) -> Unit,
    content: @Composable (Account, MediaItem, Long) -> Unit
) {
    val engine: OfflineEngine = koinInject()
    val context = LocalContext.current
    val identity: DeviceIdentityStore = koinInject()
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf<Triple<OfflineEntry, OfflinePlaybackBinding, Long>?>(null) }
    LaunchedEffect(entryId) {
        val current = account ?: return@LaunchedEffect onGone()
        val entry =
            engine.ready()[current.key]?.manifest?.entries?.firstOrNull { it.id == entryId }
                ?.takeIf { it.job.phase == OfflinePhase.ready && it.id !in engine.away.value[current.key].orEmpty() }
                ?: return@LaunchedEffect onGone()
        val media = entry.resources.firstOrNull { it.role == OfflineResourceRole.media } ?: return@LaunchedEffect onGone()
        val store = engine.progressStore(current)
        val file = { path: String -> engine.files.resource(current.key, entry.id, path) }
        val gateway = OfflinePlaybackGateway(
            entry,
            file(media.path),
            { id -> entry.resources.firstOrNull { it.id == id }?.let { file(it.path) } },
            store,
            store.newSequence()
        ) {
            engine.syncSoon()
            engine.viewings.ended(current, entry.itemId, onSettled)
        }
        val api = offlineInteractiveApi(context, current, identity)
        val reconnect = OfflineReconnect(
            entry,
            scope,
            { measuredNetwork(context).name },
            OfflineApiReconnectProbe(api, current, entry),
            OfflineStoreHandoff(gateway, store, entry.itemId, OfflineApiProgressRemote(api))
        ) { start -> onLeave(offlineStreamRoute(entry, start)) }
        val next = OfflineNext(
            { engine.libraries.value[current.key]?.manifest?.entries.orEmpty() },
            entry,
            { onLeave(offlinePlayerRoute(it)) },
            onGone
        )
        val binding = OfflinePlaybackBinding(gateway, entry.sidecarAudio(file), offlineUndownloadedStreams(entry), reconnect, next)
        ready = Triple(entry, binding, startMs.takeIf { it >= 0 } ?: (store.resumeTicks(entry.itemId) / 10_000))
    }
    val loaded = ready ?: return
    val current = account ?: return
    CompositionLocalProvider(LocalOfflinePlayback provides loaded.second) {
        content(current, loaded.first.playerItem(), loaded.third)
    }
}

/** PLAY-62: [server] with this viewing's stop kept when it can't be delivered ([StopKeepingGateway]). */
internal fun stopKeepingGateway(
    account: Account,
    item: MediaItem,
    server: PlaybackGateway,
    recorded: (Long, Boolean) -> app.pictureshow.core.ReportedStop,
    /** The server has the stop, or something newer: this device's own memory of it is over. */
    onSettled: () -> Unit,
    /** The viewer went on here from the download itself, so this place is newer than the one it left behind. */
    fromDownload: Boolean,
    /** What the server last said about this title: the page's copy, or the read this viewing started with. */
    onServer: () -> app.pictureshow.core.ItemUserData,
    startMs: () -> Long
): PlaybackGateway {
    val engine = GlobalContext.getOrNull()?.getOrNull<OfflineEngine>() ?: return server
    if (item.type == "TvChannel") return server
    // A download's own unsent place goes only once a read of the server shows this viewing got through ([offlineAwareGateway]).
    var ours = fromDownload
    val viewing = engine.nextViewing()

    // A download's own page carries no server data; what its last sync read does.
    suspend fun known(before: app.pictureshow.core.offline.OfflineUserData) =
        if (fromDownload) engine.progressStore(account).place(item.id).second ?: before else before
    return StopKeepingGateway(
        server,
        before = {
            // The place as the server gave it; a start in whole milliseconds has lost the rest of it.
            val server = onServer()
            val known = server.playbackPositionTicks
            val start = startMs()
            app.pictureshow.core.offline.OfflineUserData(
                positionTicks = if (start == 0L || known / 10_000 == start) known else start * 10_000,
                played = server.played,
                lastPlayedDate = server.lastPlayedDate
            )
        },
        recorded = recorded,
        keep = { held, before, place, sent ->
            val store = engine.progressStore(account)
            if (ours || store.unsentTicks(item.id) == null || !engine.downloaded(account, item.id)) {
                store.keepPlace(item.id, held, known(before), place, sent, viewing)
                ours = true
            }
        },
        send = { held, before, place, sent ->
            if (engine.progressStore(account).keepPlace(item.id, held, known(before), place, sent, viewing)) {
                ours = true
                engine.sendStop(account, item.id) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onSettled() }
                }
            }
        },
        landed = {
            if (ours || !engine.downloaded(account, item.id)) engine.stopLanded(account, item.id, viewing)
            ours = false
        },
        began = { adopt -> engine.ownStart(account, item.id, adopt) }
    )
}

/** The server answers: places kept for it go now, not at the next try. Asks it nothing when there are none. */
internal fun sendKeptPlaces() {
    GlobalContext.getOrNull()?.getOrNull<OfflineEngine>()?.sendPlaces()
}

/** Where a title starts whose last stop the server hasn't taken, also after the app was closed ([OfflineEngine.keptStart]). */
internal suspend fun keptStartMs(account: Account, itemId: String): Long? =
    GlobalContext.getOrNull()?.getOrNull<OfflineEngine>()?.keptStart(account, itemId, FRESH_START_TIMEOUT_MS)?.let { it / 10_000 }

/** Viewing online here moves the server's position; a later local viewing starts there and doesn't see it as someone else's progress. */
internal fun offlineAwareGateway(
    context: Context,
    account: Account,
    itemId: String,
    identity: DeviceIdentityStore,
    server: PlaybackGateway
): PlaybackGateway {
    val engine = GlobalContext.getOrNull()?.getOrNull<OfflineEngine>() ?: return server
    return OfflineOnlineViewingGateway(server) {
        engine.onlineViewingEnded(account, itemId) {
            offlineInteractiveApi(context, account, identity).placeAfterOnlineViewing(account, itemId)
        }
    }
}

internal suspend fun offlineInteractiveApi(context: Context, account: Account, identity: DeviceIdentityStore) = OfflineApi(
    offlineReconnectHttp,
    ClientIdentity(
        deviceDisplayName(context),
        account.deviceId?.takeIf(String::isNotBlank) ?: identity.getOrCreate(),
        BuildConfig.VERSION_NAME
    )
)

/** The player owns the whole screen on every route that plays, downloaded or streamed, on touch and TV. */
internal fun isPlayerRoute(route: String?): Boolean =
    listOf("player?", "offline-player?", "online-player?").any { route?.startsWith(it) == true }

/**
 * TV's music bar sits under the other screens while music sounds, never on Home, which has the song's card, nor on a music
 * page, a player or a photo. On Downloads it stays while paused too: with no server that page is all there is (MUS-11).
 */
internal fun tvShowsMusicBar(musicVisible: Boolean, sounding: Boolean, route: String?): Boolean = when {
    !musicVisible || route == null || isPlayerRoute(route) -> false
    route == OFFLINE_DOWNLOADS_ROUTE -> true
    route == "home" || route == "libraries" || route == MUSIC_NOW_ROUTE || route.startsWith("music?") || route.startsWith("photo?") -> false
    else -> sounding
}

internal fun offlineStreamRoute(entry: OfflineEntry, start: OfflineStreamStart) =
    "online-player?entry=${Uri.encode(entry.id)}&start=${start.positionMs}" +
        "&audio=${start.audioIndex ?: ""}&subtitle=${start.subtitleIndex ?: ""}"

internal const val OFFLINE_STREAM_ROUTE = "online-player?entry={entry}&start={start}&audio={audio}&subtitle={subtitle}"

internal val offlineStreamArguments = listOf(
    navArgument("entry") { type = NavType.StringType },
    navArgument("start") {
        type = NavType.LongType
        defaultValue = 0L
    },
    navArgument("audio") {
        type = NavType.StringType
        defaultValue = ""
    },
    navArgument("subtitle") {
        type = NavType.StringType
        defaultValue = ""
    }
)

/**
 * The normal online player after a handoff: the local player is gone from the back stack, so Back lands on Downloads, and a later local viewing
 * reads where this one ended. A process restored here returns to Downloads rather than replaying the old offset.
 */
@Composable
private fun OfflineStreamPlayer(
    nav: NavController,
    route: NavBackStackEntry,
    account: Account?,
    content: @Composable (Account, MediaItem, Long, (MediaItem) -> Unit) -> Unit
) {
    val engine: OfflineEngine = koinInject()
    val context = LocalContext.current
    val identity: DeviceIdentityStore = koinInject()
    var loaded by remember { mutableStateOf<Pair<OfflineEntry, OfflineHandoffStart>?>(null) }
    LaunchedEffect(route.id) {
        val current = account ?: return@LaunchedEffect Unit.also { nav.popBackStack() }
        val id = route.text("entry").orEmpty()
        val entry = engine.ready()[current.key]?.manifest?.entries?.firstOrNull { it.id == id }
        if (entry == null) {
            nav.popBackStack()
            return@LaunchedEffect
        }
        val tracks = PlaybackStartTracks(entry.sourceId, route.text("audio")?.toIntOrNull(), route.text("subtitle")?.toIntOrNull())
        loaded = entry to OfflineHandoffStart(entry.itemId, tracks) { server ->
            offlineAwareGateway(context, current, entry.itemId, identity, server)
        }
    }
    val (entry, handoff) = loaded ?: return
    val current = account ?: return
    val item = remember(entry) { entry.playerItem() }
    PlayerRestoration(item, onRestore = { if (nav.currentBackStackEntry?.id == route.id) nav.popBackStack() }) { onCurrentItem ->
        CompositionLocalProvider(LocalOfflineHandoff provides handoff) {
            content(current, item, route.arguments?.getLong("start") ?: 0L, onCurrentItem)
        }
    }
}

internal fun NavController.leaveLocalPlayer(from: NavBackStackEntry, route: String) = navigate(route) {
    popUpTo(from.destination.id) { inclusive = true }
}

/** [beforeVideo] ends music before a downloaded or streamed title plays: video and music never share the speakers (MUS-11). */
internal fun NavGraphBuilder.offlineTvScreens(
    nav: NavController,
    account: () -> Account?,
    catalog: () -> CatalogSession,
    beforeVideo: () -> Unit
) {
    composable(OFFLINE_DOWNLOADS_ROUTE) {
        val current = account() ?: return@composable
        val back = rememberDownloadsBack(nav)
        val playMusic = rememberOfflineMusicPlay(current)
        OfflineDownloadsTvScreen(
            current,
            nav.previousBackStackEntry == null,
            // A track plays in the music player with its album or playlist around it; a film or episode in the video player.
            onPlay = { entry, collection ->
                if (playMusic(entry, collection)) nav.navigate(MUSIC_NOW_ROUTE) else nav.navigate(offlinePlayerRoute(entry))
            },
            onStorage = { nav.navigate(OFFLINE_STORAGE_ROUTE) },
            onOnline = nav::openLibrary,
            onBack = back
        )
    }
    composable(OFFLINE_STORAGE_ROUTE) {
        val current = account() ?: return@composable
        OfflineStorageTvScreen(current) { nav.popBackStack() }
    }
    composable("download?item={item}&series={series}&season={season}&title={title}", previewArguments) { entry ->
        val current = account() ?: return@composable
        OfflineDownloadTvScreen(
            current,
            entry.text("item").orEmpty(),
            entry.text("series"),
            entry.text("season"),
            entry.text("title").orEmpty(),
            onDone = {
                nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { popUpTo(entry.destination.id) { inclusive = true } }
            },
            onBack = { nav.popBackStack() }
        )
    }
    composable(OFFLINE_PLAYER_ROUTE, offlinePlayerArguments) { entry ->
        LaunchedEffect(entry) { beforeVideo() }
        val context = LocalContext.current.applicationContext
        OfflineLocalPlayer(
            account(),
            entry.text("entry").orEmpty(),
            entry.arguments?.getLong("start") ?: -1L,
            // TV refreshes what it shows; Downloads already says what the server kept there.
            offlineViewingSettled(context, nav, catalog, notify = false),
            { nav.popBackStack() },
            { nav.leaveLocalPlayer(entry, it) }
        ) { current, item, start ->
            PlayerScreen(current, item, start, catalog(), onExit = { nav.popBackStack() })
        }
    }
    composable(OFFLINE_STREAM_ROUTE, offlineStreamArguments) { entry ->
        LaunchedEffect(entry) { beforeVideo() }
        OfflineStreamPlayer(nav, entry, account()) { current, item, start, onCurrentItem ->
            PlayerScreen(current, item, start, catalog(), onCurrentItem, onExit = { nav.popBackStack() })
        }
    }
}

/** [beforeVideo] as for TV. */
internal fun NavGraphBuilder.offlineTouchScreens(
    nav: NavController,
    account: () -> Account?,
    catalog: () -> CatalogSession,
    beforeVideo: () -> Unit,
    openMusic: () -> Unit
) {
    composable(OFFLINE_DOWNLOADS_ROUTE) {
        val current = account() ?: return@composable
        val back = rememberDownloadsBack(nav)
        val root = nav.previousBackStackEntry == null
        val playMusic = rememberOfflineMusicPlay(current)
        OfflineDownloadsTouchScreen(
            current,
            root,
            // A track plays in the music player with its album or playlist around it; a film or episode in the video player.
            onPlay = { entry, collection ->
                if (playMusic(entry, collection)) openMusic() else nav.navigate(offlinePlayerRoute(entry))
            },
            onStorage = { nav.navigate(OFFLINE_STORAGE_ROUTE) },
            onOnline = nav::openLibrary,
            onBack = if (root) null else back
        )
    }
    composable(OFFLINE_STORAGE_ROUTE) {
        val current = account() ?: return@composable
        OfflineStorageTouchScreen(current) { nav.popBackStack() }
    }
    composable("download?item={item}&series={series}&season={season}&title={title}", previewArguments) { entry ->
        val current = account() ?: return@composable
        OfflineDownloadTouchScreen(
            current,
            entry.text("item").orEmpty(),
            entry.text("series"),
            entry.text("season"),
            entry.text("title").orEmpty(),
            onDone = {
                nav.navigate(OFFLINE_DOWNLOADS_ROUTE) { popUpTo(entry.destination.id) { inclusive = true } }
            },
            onBack = { nav.popBackStack() }
        )
    }
    composable(OFFLINE_PLAYER_ROUTE, offlinePlayerArguments) { entry ->
        LaunchedEffect(entry) { beforeVideo() }
        val context = LocalContext.current.applicationContext
        // Held from the route, not the player: the seconds it takes to load the next episode mustn't rotate the screen and back.
        TouchPlayerWindow()
        OfflineLocalPlayer(
            account(),
            entry.text("entry").orEmpty(),
            entry.arguments?.getLong("start") ?: -1L,
            offlineViewingSettled(context, nav, catalog, notify = true),
            { nav.popBackStack() },
            { nav.leaveLocalPlayer(entry, it) }
        ) { current, item, start ->
            TouchPlayerScreen(current, item, start, catalog(), {}, onExit = { nav.popBackStack() })
        }
    }
    composable(OFFLINE_STREAM_ROUTE, offlineStreamArguments) { entry ->
        LaunchedEffect(entry) { beforeVideo() }
        TouchPlayerWindow()
        OfflineStreamPlayer(nav, entry, account()) { current, item, start, onCurrentItem ->
            TouchPlayerScreen(current, item, start, catalog(), onCurrentItem, onExit = { nav.popBackStack() })
        }
    }
}
