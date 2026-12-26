/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*

enum class DesktopRoute { Loading, Servers, Accounts, SignIn, Home, Search, Person, Library, Detail, Player, Settings, LiveTv, HomeEditor, Photo,
    /** Stream B: MUS-01..03. */
    MusicLibrary, MusicItem, MusicNow,
    /** Stream C2: SEERR-03..06 and INFO-01..08. */
    Requests, SeerrTitle, About, Licenses, License, Supporter, ThisComputer,
    /** Stream D: OFF-01..12. */
    Downloads,
    /** Stream E: SYN-01..11 and REM-01..09. */
    WatchTogether, Remote,
    /** CAST-07/08: what a Cast device plays. */
    Cast }

/** SET-28: how Pictureshow looks on this computer. */
enum class DesktopThemeChoice { Dark, Light, System }

data class DesktopLook(
    val theme: DesktopThemeChoice = DesktopThemeChoice.Dark,
    /** The large picture behind a title. */
    val backdrops: Boolean = true,
    val logos: Boolean = true,
    val ticks: Boolean = true,
    /** Off follows the system. */
    val lessMotion: Boolean = false,
    val themeMusic: Boolean = false,
    /** In full screen alone: a window has the computer's own beside it. */
    val clock: Boolean = true
)

/** SET-30: the tab a library opens on. */
enum class DesktopLibraryOpens { Recommended, All, LastUsed }

data class DesktopSettings(
    val bitrateMbps: Int? = null,
    val conversionNotice: Boolean = true,
    val autoplayNext: Boolean = true,
    val volume: Int = 80,
    val largeInterface: Boolean = false,
    /** AUTH-31: the app opens on the faces, not on the last viewer. */
    val askWho: Boolean = false,
    /** MUS-06: "auto", "original", "256" or "128" (core MUSIC_QUALITIES). */
    val musicQuality: String = "auto",
    /** Stream A: subtitles, segments, audio output and tuning (SET-02..05, 13..19). Bitrate and notice stay above. */
    val playback: PlaybackPreferences = desktopDefaultPlayback(),
    val look: DesktopLook = DesktopLook(),
    val libraryOpens: DesktopLibraryOpens = DesktopLibraryOpens.Recommended,
    /** SET-32: null goes by the computer's own name. */
    val deviceName: String? = null,
    /** Null plays wherever the computer sends its sound. */
    val soundOutput: DesktopSoundOutput? = null,
    /** Null speaks the computer's language. */
    val language: String? = null
) {
    fun preferences() = playback.copy(bitrateMbps = PlaybackPreferences.decode(bitrateMbps = bitrateMbps).bitrateMbps, conversionNotice = conversionNotice)
}

data class DesktopPlaybackState(
    val item: MediaItem,
    val decision: PlayDecision,
    val notice: ConversionNotice? = null,
    val audioTracks: List<MediaStream> = emptyList(),
    val subtitleTracks: List<MediaStream> = emptyList(),
    val audioIndex: Int = -1,
    val subtitleIndex: Int = -1,
    val paused: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    /** How far the film has arrived. */
    val loadedSeconds: Double = 0.0,
    val ready: Boolean = false,
    /** The picture stands still until more of the title has arrived. */
    val buffering: Boolean = false,
    val nextEpisode: MediaItem? = null,
    val muted: Boolean = false,
    /** Set once the viewing reached its physical end (PLAY-17): the end card replaces the transport. */
    val end: DesktopEndCard? = null,
    val liveChannel: app.pictureshow.core.livetv.LiveChannel? = null,
    val liveWindow: ObservedLiveWindow? = null,
    val bufferExpired: Boolean = false,
    val received: DesktopReceivedFormats = DesktopReceivedFormats(),
    val extras: DesktopPlayerExtras = DesktopPlayerExtras(),
    /** PLAY-63: zoom to a wide picture saved inside a tall frame. */
    val zoom: DesktopPictureZoom = DesktopPictureZoom(),
    /** What the viewer is told while the title still hasn't opened, once that takes longer than usual. */
    val waiting: String? = null,
    /** Something the title plays on through, said once over the picture. */
    val note: DesktopPlayerNote? = null,
    /** The name of a subtitle file the viewer dropped on the picture, while it shows. */
    val ownSubtitles: String? = null
)

/** Two notes with the same words are still two notes. */
data class DesktopPlayerNote(val text: String, val at: Long = System.nanoTime())

/**
 * The card shown after a genuine end. [next] null means "Finished" (a film or the last episode).
 * [secondsLeft] counts down to the next episode; null means no countdown (autoplay off or cancelled).
 */
data class DesktopEndCard(val next: MediaItem?, val secondsLeft: Int? = null, /** PLAY-30: ask before the next episode. */ val stillWatching: Boolean = false)

/** PLAY-17: the return to a title after it played to its end, for that title's page only. */
data class DesktopFinished(val itemId: String, val line: String, val playedOut: Boolean = true)

/**
 * The Finished card's Back to title carries the line; Stop mid-viewing, an Up next card and live TV don't. Desktop has no SyncPlay,
 * so a group ending can't reach here.
 */
internal fun desktopFinished(p: DesktopPlaybackState?): DesktopFinished? = p
    ?.takeIf { it.end != null && it.end.next == null && it.liveChannel == null && !it.decision.isLive }
    ?.let { DesktopFinished(it.item.id, app.pictureshow.core.playbackFinishedLine(it.item.name)) }

/** The title page's primary action: "Play again" from the start on the return from its end; otherwise Resume or Play. */
internal fun desktopDetailPlay(item: MediaItem, finished: DesktopFinished?): Pair<String, Boolean> {
    val again = detailPlaysAgain(item, finished?.itemId == item.id && finished.playedOut)
    return detailPrimaryLabel(item, item, again) to again
}

/** PLAY-36: which trailer plays, and whether its picture is there yet. */
data class DesktopTrailer(val item: MediaItem, val number: Int, val count: Int, val ready: Boolean = false, val paused: Boolean = false)

data class DesktopState(
    val route: DesktopRoute = DesktopRoute.Loading,
    val account: Account? = null,
    val accounts: List<Account> = emptyList(),
    val server: Server? = null,
    val serverAddress: String? = null,
    /** AUTH-29: only this address answered, without encryption. Nobody goes on there before the viewer says so. */
    val unencrypted: String? = null,
    val rememberedServers: List<Server> = emptyList(),
    val discovered: List<DiscoveredServer> = emptyList(),
    val discovering: Boolean = false,
    val publicUsers: List<User> = emptyList(),
    /** Saved-card reauthentication supplies only the username; passwords stay local to SignInForm. */
    val signInUsername: String? = null,
    val quickCode: String? = null,
    /** The sign-in's server, when another one answers at its address: it may have been set up again. */
    val strangerAt: Server? = null,
    /** Automatic quality is asking for a smaller stream: the picture is gone, so the wait says why. */
    /** What the player says until the next picture is there, when it is more than opening a video. */
    val opening: String? = null,
    /** Where the viewer has jumped to while the title is still opening. */
    val openingAt: Double? = null,
    /** PLAY-02: the viewer has waited through a try already, so what is said and the ways out stay. */
    val openingWaited: Boolean = false,
    /** PLAY-36: the trailer that plays before the film opens. */
    val trailer: DesktopTrailer? = null,
    /** What Play was pressed on, so its picture and name stand there until the film does. */
    val openingItem: MediaItem? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val errorKind: ErrorKind? = null,
    val homeRows: List<HomeRow> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    val total: Int = 0,
    val library: MediaItem? = null,
    val sortBy: String = "SortName",
    val descending: Boolean = false,
    val detail: MediaItem? = null,
    val seriesNext: MediaItem? = null,
    /** CAT-06a: the show's own Next up, which [seriesNext] leads. */
    val seriesUpcoming: List<MediaItem> = emptyList(),
    /** CAT-06b: the episode a season's page is about; Play, Favorite, Download and Mark watched act on it. */
    val seasonEpisode: MediaItem? = null,
    val sleep: SleepTimer = SleepTimer(),
    val detailLibrary: String? = null,
    val seasons: List<MediaItem> = emptyList(),
    val episodes: List<MediaItem> = emptyList(),
    val selectedSeason: MediaItem? = null,
    val settings: DesktopSettings = DesktopSettings(),
    val settingsGroup: SettingsGroup? = null,
    val settingsNested: Boolean = false,
    val playback: DesktopPlaybackState? = null,
    /** TOUCH-02: the sidebar root this page was opened under, stored when it opens; Detail keeps its opener's root. */
    val root: String? = null,
    /** A control tag the next page focuses once, e.g. "play" on the title after a film finishes (PLAY-17). */
    val returnFocus: String? = null,
    /** PLAY-17: set by Back to title after a genuine end; any other page change clears it. */
    val finished: DesktopFinished? = null,
    val search: DesktopSearchState = DesktopSearchState(),
    val person: MediaItem? = null,
    /** Stream C1: home layout, library filters and rail, title discovery rows, photos (DesktopCatalogStream.kt). */
    val catalog: DesktopCatalogState = DesktopCatalogState(),
    /** MusicItem: the credit an artist page reads (core ArtistRole name); null on every other page. */
    val musicRole: String? = null
)

/** A show and its seasons are one page: tabs, episodes, and words that follow the episode the viewer rests on. */
internal val DesktopState.isShowPage: Boolean get() = detail?.type == "Series" || detail?.type == "Season"
/** What a title's page is about: on a show's page one of its episodes, or the show itself before anything of it was watched (CAT-06b). */
internal val DesktopState.shownTitle: MediaItem? get() = detail?.let { if (isShowPage) seasonEpisode ?: it else it }
/** Whether the viewer has started this show, going by the episode its Play names. */
internal fun begun(show: MediaItem, next: MediaItem?): Boolean = show.isWatched || next != null && (next.isResumable || next.isWatched || (next.indexNumber ?: 1) > 1 || (next.parentIndexNumber ?: 1) > 1)

internal const val DESKTOP_ROOT_HOME = "home"
internal const val DESKTOP_ROOT_SEARCH = "search"
internal const val DESKTOP_ROOT_SETTINGS = "settings"
internal const val DESKTOP_ROOT_DOWNLOADS = "downloads"
internal const val DESKTOP_ROOT_TOGETHER = "watch-together"
internal const val DESKTOP_ROOT_REMOTE = "remote"
internal fun desktopLibraryRoot(id: String) = "library:$id"
/** A root page owns itself; any other page keeps the root it was opened from. */
internal fun desktopRootFor(route: DesktopRoute, previous: String?): String? = when (route) {
    DesktopRoute.Home -> DESKTOP_ROOT_HOME
    DesktopRoute.Search -> DESKTOP_ROOT_SEARCH
    DesktopRoute.Settings -> DESKTOP_ROOT_SETTINGS
    DesktopRoute.Requests -> DESKTOP_ROOT_REQUESTS
    DesktopRoute.Downloads -> DESKTOP_ROOT_DOWNLOADS
    DesktopRoute.WatchTogether -> DESKTOP_ROOT_TOGETHER
    DesktopRoute.Remote, DesktopRoute.Cast -> DESKTOP_ROOT_REMOTE
    else -> previous
}
