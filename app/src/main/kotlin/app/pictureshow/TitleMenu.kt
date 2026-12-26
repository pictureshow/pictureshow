/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.TitleClient
import app.pictureshow.core.Words
import app.pictureshow.core.decimal
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isMissing
import app.pictureshow.core.isResumable
import app.pictureshow.core.isWatched
import app.pictureshow.core.locale
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackStopInfo
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** One line of the menu. [selected] makes it a choice among its neighbours. */
internal class TitleMenuRow(
    val key: String,
    val label: String,
    val value: String? = null,
    val selected: Boolean? = null,
    val opens: Boolean = false,
    val onClick: () -> Unit
)

/** A page of the menu, the same words on a phone and a TV; each draws it its own way. */
internal class TitleMenuPage(
    val title: String,
    val rows: List<TitleMenuRow> = emptyList(),
    val note: String? = null,
    val facts: List<Pair<String, String>> = emptyList(),
    /** Set where a name is being typed: what it is for, and what to do with it. */
    val naming: Pair<String, (String) -> Unit>? = null,
    /** Which page this is, whatever its title says: two titles can read the same in another language. */
    val key: String = title
)

/** CAT-06b: what a Season page's More does to the whole season, as its buttons act on one episode. */
internal class SeasonMenuActions(
    val onPlayed: () -> Unit,
    val onFavorite: () -> Unit,
    /** Marks one season (true) or keeps it as a favorite (false) from its show's page, where the first two are the show's. */
    val onSeason: (MediaItem, Boolean) -> Unit = { _, _ -> },
    val onDownload: ((MediaItem) -> Unit)?
)

/**
 * CAT-09: marking a whole show asks first, whichever way: the places in its episodes, or which of them were watched, are
 * gone afterwards. The question, then what is lost.
 */
internal fun wholeShowQuestion(show: MediaItem): Pair<String, String> {
    val count = show.recursiveItemCount?.takeIf { it > 0 }
    return if (show.isWatched) {
        val question = count?.let { trn(it, "Mark {n} episode unwatched?", "Mark all {n} episodes unwatched?") }
        (question ?: tr("Mark the whole show unwatched?")) to tr("The show starts again from its first episode.")
    } else {
        val question = count?.let { trn(it, "Mark {n} episode watched?", "Mark all {n} episodes watched?") }
        (question ?: tr("Mark the whole show watched?")) to tr("Episodes you are partway through lose their place.")
    }
}

/** [wholeShowQuestion] as a page of a menu. */
internal fun wholeShowPage(show: MediaItem, cancel: () -> Unit, mark: () -> Unit): TitleMenuPage {
    val (question, lost) = wholeShowQuestion(show)
    return TitleMenuPage(
        question,
        listOf(
            // First, so it has the focus: one press too many changes nothing.
            TitleMenuRow("show-cancel", tr("Cancel"), onClick = cancel),
            TitleMenuRow("show-mark", if (show.isWatched) tr("Mark unwatched") else tr("Mark watched"), onClick = mark)
        ),
        note = lost,
        key = "show"
    )
}

/** A menu of pages over a title's page or its card, drawn as a side sheet on TV and a bottom sheet on touch. */
internal interface TitleMenuHost {
    val isOpen: Boolean

    /** One page in, so Back steps out of it rather than closing. */
    val inside: Boolean
    val page: TitleMenuPage

    fun close()
    fun back()
}

/** Everything a title offers beyond its buttons, in one order, and only what applies to it. */
internal class TitleMenuState(
    private val item: MediaItem,
    private val account: Account,
    private val source: MediaSourceInfo?,
    private val client: TitleClient,
    private val scope: CoroutineScope,
    private val memory: Memory,
    private val touch: Boolean,
    private val onFindSubtitles: (() -> Unit)?,
    private val onPlayAll: ((MediaItem) -> Unit)?,
    private val onOpenWith: (() -> Unit)?,
    private val onWatchTogether: (() -> Unit)?,
    /** Set on a Season page, whose menu is these three and nothing else, and on a show's, which has them after its own. */
    private val season: SeasonMenuActions? = null,
    /** The season a show's page has open. */
    private val shownSeason: MediaItem? = null,
    private val watching: WatchingChoice?,
    private val onShare: () -> Unit
) : TitleMenuHost {
    enum class Place { Closed, Menu, Playlists, NewPlaylist, Collections, NewCollection, Rating, File, WholeShow }

    /** Outlives the page's refreshes, which make a new menu around the same open sheet. */
    class Memory {
        var place by mutableStateOf(Place.Closed)

        /** The question about the whole show is all that was asked for: leaving it leaves the menu. */
        var onlyShow by mutableStateOf(false)
        var lists by mutableStateOf<List<MediaItem>?>(null)
        var note by mutableStateOf<String?>(null)
        var busy by mutableStateOf(false)
        var likes by mutableStateOf<Pair<String, Boolean?>?>(null)
        var collections by mutableStateOf(false)
    }

    override val isOpen get() = memory.place != Place.Closed
    override val inside get() = memory.place != Place.Menu && !memory.onlyShow

    fun open() = go(Place.Menu)

    /** CAT-09: the page's own Watched button when it stands for the whole show. */
    fun askWholeShow() {
        go(Place.WholeShow)
        memory.onlyShow = true
    }
    override fun close() = go(Place.Closed)
    override fun back() = go(
        when (memory.place) {
            Place.NewPlaylist -> Place.Playlists
            Place.NewCollection -> Place.Collections
            Place.Menu, Place.Closed -> Place.Closed
            else -> if (memory.onlyShow) Place.Closed else Place.Menu
        }
    )

    private fun go(place: Place) {
        memory.place = place
        memory.onlyShow = false
        memory.note = null
        if (place == Place.Playlists || place == Place.Collections) load(place == Place.Collections)
    }

    private val likes get() = memory.likes?.takeIf { it.first == item.id }.let { if (it == null) item.userData.likes else it.second }

    override val page: TitleMenuPage
        get() = when (memory.place) {
            Place.Playlists -> lists(collections = false)
            Place.Collections -> lists(collections = true)
            Place.NewPlaylist -> naming(collections = false)
            Place.NewCollection -> naming(collections = true)
            Place.Rating -> TitleMenuPage(
                // For translators: a button and the heading of its page: say whether you liked this title.
                tr("Rate"),
                listOf(true to tr("I like it"), false to tr("Not for me"), null to tr("No rating")).map { (value, label) ->
                    TitleMenuRow("rate:$value", label, selected = likes == value) { rate(value) }
                },
                memory.note,
                key = "rate"
            )
            Place.WholeShow -> wholeShowPage(item, cancel = ::back) {
                close()
                season?.onPlayed?.invoke()
            }
            Place.File -> TitleMenuPage(tr("File details"), facts = source?.let(::fileFacts).orEmpty(), key = "file")
            else -> TitleMenuPage(item.name, menu(), memory.note, key = "menu")
        }

    private fun closing(key: String, label: String, run: () -> Unit) = TitleMenuRow(key, label) {
        close()
        run()
    }

    private fun seasonMenu(season: MediaItem, actions: SeasonMenuActions, played: () -> Unit, favorite: () -> Unit) = listOfNotNull(
        closing("season-played", if (season.isWatched) tr("Mark season unwatched") else tr("Mark season watched"), played)
            .takeUnless { season.isEmptyContainer },
        closing(
            "season-favorite",
            if (season.userData.isFavorite) tr("Remove season from favorites") else tr("Add season to favorites"),
            favorite
        ),
        actions.onDownload?.let { download -> closing("season-download", tr("Download season")) { download(season) } }
    )

    /** A show's buttons on TV are its episode's, so the show itself is marked here; on touch they are the show's. */
    private fun showMenu(actions: SeasonMenuActions) = if (touch) {
        emptyList()
    } else {
        listOfNotNull(
            TitleMenuRow("show-played", if (item.isWatched) tr("Mark show unwatched") else tr("Mark show watched"), opens = true) {
                go(Place.WholeShow)
            }.takeUnless { item.isEmptyContainer },
            closing(
                "show-favorite",
                if (item.userData.isFavorite) tr("Remove show from favorites") else tr("Add show to favorites"),
                actions.onFavorite
            )
        )
    }

    private fun menu(): List<TitleMenuRow> {
        val actions = season ?: return titleMenu()
        if (item.type == "Season") return seasonMenu(item, actions, actions.onPlayed, actions.onFavorite)
        val shown = shownSeason?.let {
            seasonMenu(it, actions, { actions.onSeason(it, true) }, { actions.onSeason(it, false) })
        }
        return showMenu(actions) + titleMenu() + shown.orEmpty()
    }

    private fun titleMenu(): List<TitleMenuRow> = buildList {
        val playable = item.type in PLAY_CHOICE_TYPES
        onPlayAll?.let { play ->
            add(
                TitleMenuRow("play-all", tr("Play all from episode 1")) {
                    task {
                        when (val first = client.firstEpisode(account, item.id)) {
                            is ClientResult.Failure -> memory.note = first.error.message
                            is ClientResult.Success -> first.value?.let {
                                close()
                                play(it)
                            } ?: run { memory.note = tr("There are no episodes to play.") }
                        }
                    }
                }
            )
        }
        add(TitleMenuRow("playlist", tr("Add to playlist"), opens = true) { go(Place.Playlists) })
        if (memory.collections && item.type in setOf("Movie", "Series", "Video")) {
            add(TitleMenuRow("collection", tr("Add to collection"), opens = true) { go(Place.Collections) })
        }
        val rated = when (likes) {
            // For translators: what the viewer said about this title, beside "Rate".
            true -> tr("Liked")
            false -> tr("Not for me")
            null -> null
        }
        add(TitleMenuRow("rate", tr("Rate"), rated, opens = true) { go(Place.Rating) })
        watching?.let { choice ->
            add(
                TitleMenuRow("watching", if (choice.out) PUT_BACK_IN_WATCHING else REMOVE_FROM_WATCHING) {
                    task {
                        val answer = choice.change()
                        memory.note = when {
                            answer is ClientResult.Failure -> answer.error.message
                            choice.out -> null
                            else -> removedNote(item)
                        }
                    }
                }
            )
        }
        onFindSubtitles?.let { find ->
            add(
                TitleMenuRow("subtitles", tr("Find subtitles")) {
                    close()
                    find()
                }
            )
        }
        onOpenWith?.takeIf { playable && source != null }?.let { open ->
            add(
                TitleMenuRow("open-with", tr("Open in another app")) {
                    close()
                    open()
                }
            )
        }
        onWatchTogether?.takeIf { playable }?.let { show ->
            add(
                TitleMenuRow("watch-together", tr("Watch together")) {
                    close()
                    show()
                }
            )
        }
        if (touch) {
            add(
                // For translators: a button: send a link to this title to somebody.
                TitleMenuRow("share", tr("Share")) {
                    close()
                    onShare()
                }
            )
        }
        if (playable && source != null) add(TitleMenuRow("file", tr("File details"), opens = true) { go(Place.File) })
    }

    private fun lists(collections: Boolean): TitleMenuPage {
        val rows = buildList {
            val new = if (collections) tr("New collection") else tr("New playlist")
            add(TitleMenuRow("new", new, opens = true) { go(if (collections) Place.NewCollection else Place.NewPlaylist) })
            memory.lists?.forEach { list ->
                add(
                    TitleMenuRow("list:${list.id}", list.name) {
                        write(list.name) { client.add(account, collections, list.id, item.id) }
                    }
                )
            }
        }
        val note = memory.note ?: tr("Loading…").takeIf { memory.lists == null }
        val title = if (collections) tr("Add to collection") else tr("Add to playlist")
        return TitleMenuPage(title, rows, note, key = "lists:$collections")
    }

    private fun naming(collections: Boolean) = TitleMenuPage(
        if (collections) tr("New collection") else tr("New playlist"),
        note = memory.note
            ?: if (collections) tr("Everyone who can see this title sees the collection.") else tr("Only you can see a new playlist."),
        // For translators: what a new playlist or collection will be called.
        naming = tr("Name") to { typed ->
            val name = typed.trim()
            if (name.isNotEmpty()) write(name) { client.create(account, collections, name, item.id) }
        },
        key = "naming:$collections"
    )

    private fun load(collections: Boolean) {
        memory.lists = null
        val asked = memory.place
        scope.launch {
            val answer = client.lists(account, collections)
            if (memory.place != asked) return@launch
            when (answer) {
                is ClientResult.Failure -> {
                    memory.lists = emptyList()
                    memory.note = answer.error.message
                }
                is ClientResult.Success -> memory.lists = answer.value
            }
        }
    }

    private fun write(name: String, send: suspend () -> ClientResult<Unit>) = task {
        when (val answer = send()) {
            is ClientResult.Failure -> memory.note = refusal(answer.error.status, answer.error.message)
            is ClientResult.Success -> {
                go(Place.Menu)
                memory.note = tr("Added to {list}.", "list" to name)
            }
        }
    }

    private fun rate(value: Boolean?) = task {
        when (val answer = client.rate(account, item.id, value)) {
            is ClientResult.Failure -> memory.note = refusal(answer.error.status, answer.error.message)
            is ClientResult.Success -> {
                memory.likes = item.id to value
                memory.note = null
            }
        }
    }

    private fun refusal(status: Int?, message: String) = if (status == 403) {
        tr("Your account can't change this on the server.")
    } else {
        message
    }

    /** One change at a time: a second tap while the server answers would send it twice. */
    private fun task(run: suspend () -> Unit) {
        if (memory.busy) return
        memory.busy = true
        scope.launch {
            try {
                run()
            } finally {
                memory.busy = false
            }
        }
    }
}

/** HOME-32: a started title can be taken [out] of Continue watching, and one just taken out can be put back. */
internal class WatchingChoice(val out: Boolean, val change: suspend () -> ClientResult<Unit>)

/** What a person might want to know about the file, in the order they would ask. */
internal fun fileFacts(source: MediaSourceInfo): List<Pair<String, String>> = buildList {
    source.path?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf(String::isNotBlank)?.let { add(tr("Name") to it) }
    source.size?.takeIf { it > 0 }?.let { add(tr("Size") to offlineBytes(it)) }
    source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }?.let { video ->
        val size = if (video.width != null && video.height != null) "${video.width} \u00D7 ${video.height}" else null
        val rate = (video.realFrameRate ?: video.averageFrameRate)
            ?.let { tr("{n} fps", "n" to String.format(Words.locale, "%.3g", it)) }
        add(tr("Video") to listOfNotNull(video.codec?.uppercase(), size, rate, video.videoRangeType?.name).joinToString(" \u00B7 "))
    }
    source.bitrate?.takeIf { it > 0 }?.let { add(tr("Bitrate") to tr("{n} Mbps", "n" to decimal(it / 1_000_000.0, 1, fixed = true))) }
    val menus = preparePlayerTrackMenus(source.mediaStreams)
    if (menus.audio.choices.isNotEmpty()) add(tr("Audio") to menus.audio.choices.joinToString("\n") { it.second })
    menus.subtitles.choices.filter { it.first >= 0 }.takeIf { it.isNotEmpty() }
        ?.let { rows -> add(tr("Subtitles") to rows.joinToString("\n") { it.second }) }
    // For translators: the file format that holds the picture and sound, such as MKV.
    source.container?.takeIf(String::isNotBlank)?.let { add(tr("Container") to it.uppercase()) }
}

/** The page's menu, or null for what isn't a title. [choice] says which file and tracks the page is about to play. */
@Composable
internal fun rememberTitleMenu(
    account: Account,
    screen: CatalogDetailState,
    choice: PlayChoiceState?,
    touch: Boolean,
    onFindSubtitles: ((MediaItem) -> Unit)?,
    onPlay: (MediaItem, Boolean) -> Unit,
    onChanged: () -> Unit,
    session: CatalogSession,
    /** Null where watching together has a home of its own: the phone's device list. */
    onWatchTogether: (() -> Unit)? = null,
    season: SeasonMenuActions? = null
): TitleMenuState? {
    val http: HttpClient = koinInject()
    val identities: DeviceIdentityStore = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val memory = remember(account.key, screen.item?.id) { TitleMenuState.Memory() }
    // The other app may outlive this screen's process, so what was opened is kept with the screen.
    var away by rememberSaveable { mutableStateOf<String?>(null) }
    val changed by rememberUpdatedState(onChanged)
    val item = screen.item
    val external = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val (itemId, sourceId, runtime) = away?.split('|') ?: return@rememberLauncherForActivityResult
        away = null
        if (result.resultCode == Activity.RESULT_CANCELED && result.data == null) return@rememberLauncherForActivityResult
        val stopped = ExternalPlayer.stoppedAt(result.data, runtime.toLongOrNull()) ?: return@rememberLauncherForActivityResult
        scope.launch {
            val client = PlaybackClient(http, clientIdentity(context, account, identities))
            val ticks = stopped * 10_000
            client.reportStart(account, PlaybackProgressInfo(itemId, sourceId, playMethod = PlayMethod.DirectPlay, positionTicks = ticks))
            client.reportStopped(account, PlaybackStopInfo(itemId, sourceId, positionTicks = ticks))
            changed()
        }
    }
    val openable = remember { ExternalPlayer.available(context) }
    if (item == null || item.isMissing || item.type !in setOf("Movie", "Episode", "Video", "Series", "Season")) return null
    val source = item.mediaSources.firstOrNull { it.id == choice?.current?.sourceId } ?: item.mediaSources.firstOrNull()
    // A Season page showing a sibling from its tabs offers that one, as its own episodes and Play do.
    val shown = if (item.type != "Season") {
        item
    } else {
        if (season == null) return null
        app.pictureshow.core.detailSeasonShownWatched(
            screen.seasons.firstOrNull { it.id == screen.selectedSeasonId && it.id != item.id } ?: item,
            screen.episodes,
            screen.playbackPending
        )
    }
    // Episode one from the start is already what Play does on a show nobody has begun.
    val begun = app.pictureshow.core.detailPlayItem(item, screen.nextUp, screen.episodes)
        ?.let { it.parentIndexNumber != 1 || it.indexNumber != 1 || it.userData.playbackPositionTicks > 0 } == true
    val client = remember(http, account.key) {
        TitleClient(http, ClientIdentity(deviceDisplayName(context), account.deviceId.orEmpty(), BuildConfig.VERSION_NAME))
    }
    val takenOut by session.takenOut.collectAsStateWithLifecycle()
    val out = (account.key to shown.id) in takenOut && !shown.isResumable
    val watching = if (shown.type in PLAY_CHOICE_TYPES && (out || shown.isResumable)) {
        WatchingChoice(out) {
            when (val answer = if (out) session.putBackInWatching(account, shown) else session.takeOutOfWatching(account, shown)) {
                is ClientResult.Failure -> answer
                is ClientResult.Success -> {
                    session.watchingChanged(answer.value, out = !out)
                    ClientResult.Success(Unit)
                }
            }
        }
    } else {
        null
    }
    LaunchedEffect(client, memory) { memory.collections = client.managesCollections(account) }
    return TitleMenuState(
        shown,
        account,
        source,
        client,
        scope,
        memory,
        touch,
        onFindSubtitles?.takeIf { subtitleDownloadOffered(shown.type) }?.let { find -> { find(shown) } },
        if (shown.type == "Series" && begun) ({ first -> onPlay(first, false) }) else null,
        if (openable && source?.id != null) {
            {
                val subtitle = source.mediaStreams.firstOrNull {
                    it.type == MediaStreamType.Subtitle && it.index == choice?.current?.subtitleIndex
                }
                away = "${shown.id}|${source.id}|${(shown.runTimeTicks ?: 0) / 10_000}"
                val start = shown.userData.playbackPositionTicks / 10_000
                try {
                    external.launch(
                        Intent.createChooser(
                            ExternalPlayer.intent(account.server, shown.id, source.id.orEmpty(), shown.name, start, subtitle),
                            tr("Open in another app")
                        )
                    )
                } catch (_: ActivityNotFoundException) {
                    away = null
                }
            }
        } else {
            null
        },
        onWatchTogether,
        season?.takeIf { shown.type in setOf("Season", "Series") },
        screen.shownSeason?.let { app.pictureshow.core.detailSeasonShownWatched(it, screen.episodes, screen.playbackPending) },
        watching
    ) { share(context, account, shown) }
}

internal suspend fun clientIdentity(context: Context, account: Account, identities: DeviceIdentityStore) = ClientIdentity(
    deviceDisplayName(context),
    account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
    BuildConfig.VERSION_NAME
)

/** The title's page on the viewer's own server: anyone who can sign in there can open it. */
private fun share(context: Context, account: Account, item: MediaItem) {
    val name = if (item.type == "Episode") listOfNotNull(item.seriesName, item.name).joinToString(" \u00B7 ") else item.name
    val link = "${account.server.url.trimEnd('/')}/web/#/details?id=${item.id}&serverId=${account.server.id}"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, name)
        .putExtra(Intent.EXTRA_TEXT, "$name\n$link")
    context.startActivity(Intent.createChooser(send, null))
}
