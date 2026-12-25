/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MUSIC_QUEUE_LIMIT
import app.pictureshow.core.music.MusicDisc
import app.pictureshow.core.music.MusicPageState
import app.pictureshow.core.music.MusicRequest
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.PlaylistEditEvent
import app.pictureshow.core.music.PlaylistEditState
import app.pictureshow.core.music.PlaylistWrite
import app.pictureshow.core.music.albumDiscs
import app.pictureshow.core.music.mergeMusicPage
import app.pictureshow.core.music.musicAlbumTracksRequest
import app.pictureshow.core.music.musicArtistAlbumsRequest
import app.pictureshow.core.music.musicArtistTracksRequest
import app.pictureshow.core.music.musicFavoriteArtistsRequest
import app.pictureshow.core.music.musicGenreAlbumsRequest
import app.pictureshow.core.music.musicGenreTracksRequest
import app.pictureshow.core.music.musicItemsByIdsRequest
import app.pictureshow.core.music.musicPlayedSongsRequest
import app.pictureshow.core.music.musicPlaylistItemsRequest
import app.pictureshow.core.music.musicRandomSongsRequest
import app.pictureshow.core.music.musicRecentlyAddedRequest
import app.pictureshow.core.music.musicRecentlyPlayedRequest
import app.pictureshow.core.music.musicRecentlyReleasedRequest
import app.pictureshow.core.music.musicSectionRequest
import app.pictureshow.core.music.orderTracks
import app.pictureshow.core.music.playableTracks
import app.pictureshow.core.music.reducePlaylistEdit
import app.pictureshow.core.musicInstantMixSeed
import app.pictureshow.core.musicMostPlayedAlbumIds
import app.pictureshow.core.musicMostPlayedArtistIds
import app.pictureshow.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val MUSIC_ITEM_TYPES = setOf("MusicAlbum", "MusicArtist", "MusicGenre", "Audio")

/** What opens in the music screens rather than the video grid or detail. A video playlist stays where it was. */
internal fun MediaItem.isMusic(): Boolean =
    collectionType == "music" || type in MUSIC_ITEM_TYPES || (type == "Playlist" && mediaType == "Audio")

/** An album's rows show their track numbers, a playlist numbers its own order, and an artist's songs come from many albums. */
internal fun musicRowNumber(parent: MediaItem, row: MediaItem, index: Int): String = when (parent.type) {
    "Playlist" -> (index + 1).toString()
    "MusicAlbum" -> row.indexNumber?.toString().orEmpty()
    else -> ""
}

internal fun musicRoute(item: MediaItem, role: ArtistRole? = null, library: String? = null): String =
    "music?item=${Uri.encode(Json.encodeToString(item))}&role=${role?.name.orEmpty()}&library=${library.orEmpty()}"

internal const val MUSIC_ROUTE_PATTERN = "music?item={item}&role={role}&library={library}"
internal const val MUSIC_NOW_ROUTE = "music-now"

/** The read every music screen makes: an expired session ends the account, the same as a catalog read does. */
internal suspend fun MusicService.read(account: Account, accounts: AccountStore, request: MusicRequest): ClientResult<ItemPage> {
    val result = music(account, request)
    if (result is ClientResult.Failure && result.error.kind in listOf(ErrorKind.INVALID_CREDENTIALS, ErrorKind.EXPIRED)) {
        accounts.expire(account.key, account.accessToken)
    }
    return result
}

internal data class MusicSectionState(
    val items: List<MediaItem> = emptyList(),
    val page: MusicPageState = MusicPageState(),
    val loading: Boolean = false,
    val error: ClientError? = null,
    val artistsRead: Boolean = false
)

internal data class MusicLandingState(
    val recentlyPlayed: List<MediaItem> = emptyList(),
    val mostPlayedArtists: List<MediaItem> = emptyList(),
    val mostPlayedAlbums: List<MediaItem> = emptyList(),
    val recentlyAdded: List<MediaItem> = emptyList(),
    /** The song the mix was made from. */
    val instantMixSeed: String? = null,
    val instantMix: List<MediaItem> = emptyList(),
    val recentlyReleased: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: ClientError? = null
) {
    val instantMixTitle: String
        get() = instantMixSeed?.let { tr("Instant mix · {title}", "title" to it) } ?: tr("Instant mix")

    val hasAny: Boolean
        get() = recentlyAdded.isNotEmpty() ||
            instantMix.isNotEmpty() ||
            mostPlayedArtists.isNotEmpty() ||
            mostPlayedAlbums.isNotEmpty() ||
            recentlyPlayed.isNotEmpty() ||
            recentlyReleased.isNotEmpty()
}

internal data class MusicLibraryState(
    val account: Account,
    val library: MediaItem,
    val section: MusicSection = MusicSection.ALBUMS,
    val sections: Map<MusicSection, MusicSectionState> = emptyMap(),
    /** View 27: TV Music opens on the Recommended landing (recently played/added/released) instead of a bare grid. */
    val onLanding: Boolean = true,
    val landing: MusicLandingState = MusicLandingState(),
    val shuffling: Boolean = false,
    val message: String? = null
) {
    val current: MusicSectionState get() = sections[section] ?: MusicSectionState()
}

/** Each tab keeps its own rows and place, so moving between tabs and coming Back loses nothing (MUS-01). */
internal class MusicLibraryViewModel(
    val account: Account,
    library: MediaItem,
    private val music: MusicService,
    private val accounts: AccountStore,
    /** The phone reads its lists through [browse], so it doesn't start the TV's. */
    preload: Boolean = true
) : ViewModel() {
    val browse by lazy { MusicBrowse(account, library.id, music, accounts, viewModelScope) }
    private val mutable = MutableStateFlow(MusicLibraryState(account, library))
    val state: StateFlow<MusicLibraryState> = mutable.asStateFlow()
    private val jobs = mutableMapOf<MusicSection, Job>()
    private var landingJob: Job? = null

    /** TV's tabs, read by what's on screen rather than from the top down. */
    val tvBrowse by lazy { TvMusicBrowse(account, library.id, music, accounts, viewModelScope) }

    init {
        if (preload) load(MusicSection.ALBUMS)
    }

    fun selectLanding() {
        mutable.update { it.copy(onLanding = true) }
        ensureLandingLoaded()
    }

    fun ensureLandingLoaded(force: Boolean = false) {
        val current = state.value.landing
        if (landingJob?.isActive == true || (current.loaded && !force)) return
        mutable.update { it.copy(landing = it.landing.copy(loading = true, error = null)) }
        landingJob = viewModelScope.launch {
            val library = state.value.library.id
            coroutineScope {
                val played = async { music.read(account, accounts, musicRecentlyPlayedRequest(library)) }
                val added = async { music.read(account, accounts, musicRecentlyAddedRequest(library)) }
                val released = async { music.read(account, accounts, musicRecentlyReleasedRequest(library)) }
                val topSongs = async { music.read(account, accounts, musicPlayedSongsRequest(library)) }
                val favorites = async { music.read(account, accounts, musicSectionRequest(MusicSection.FAVORITES, library, limit = 20)) }

                val p = played.await()
                val a = added.await()
                val r = released.await()
                val playedItems = app.pictureshow.core.music.musicRecentlyPlayedShelf((p as? ClientResult.Success)?.value?.items.orEmpty())
                val addedItems = (a as? ClientResult.Success)?.value?.items.orEmpty()
                val releasedItems = (r as? ClientResult.Success)?.value?.items.orEmpty()
                val baseFailure = listOf(p, a, r).filterIsInstance<ClientResult.Failure>().firstOrNull()?.error

                // Paint primary shelves right away while play-count hydration and Instant Mix finish in parallel.
                if (playedItems.isNotEmpty() || addedItems.isNotEmpty() || releasedItems.isNotEmpty()) {
                    mutable.update { s ->
                        s.copy(
                            landing = s.landing.copy(
                                recentlyPlayed = playedItems,
                                recentlyAdded = addedItems,
                                recentlyReleased = releasedItems,
                                loading = false,
                                error = null
                            )
                        )
                    }
                }

                val songs = (topSongs.await() as? ClientResult.Success)?.value?.items.orEmpty()
                val favItems = (favorites.await() as? ClientResult.Success)?.value?.items.orEmpty()
                val albumIds = musicMostPlayedAlbumIds(songs, limit = 16)
                val artistIds = musicMostPlayedArtistIds(songs, limit = 16)
                val mixSeed = musicInstantMixSeed(songs, favItems, addedItems)

                val albumsDef = if (albumIds.isNotEmpty()) {
                    async { music.read(account, accounts, musicItemsByIdsRequest(albumIds)) }
                } else {
                    null
                }
                val artistsDef = if (artistIds.isNotEmpty()) {
                    async { music.read(account, accounts, musicItemsByIdsRequest(artistIds)) }
                } else {
                    null
                }
                val mixDef = mixSeed?.let { seed ->
                    async { music.instantMix(account, seed.id) }
                }

                val albumsById = (albumsDef?.await() as? ClientResult.Success)?.value?.items.orEmpty().associateBy(MediaItem::id)
                val artistsById = (artistsDef?.await() as? ClientResult.Success)?.value?.items.orEmpty().associateBy(MediaItem::id)
                val mostPlayedAlbums = albumIds.mapNotNull(albumsById::get)
                val mostPlayedArtists = artistIds.mapNotNull(artistsById::get)
                val mixTracks = (mixDef?.await() as? ClientResult.Success)?.value?.items.orEmpty()
                    .filter { it.type == "Audio" }
                    .distinctBy(MediaItem::id)
                    .take(24)

                mutable.update { s ->
                    val next = MusicLandingState(
                        recentlyPlayed = playedItems,
                        mostPlayedArtists = mostPlayedArtists,
                        mostPlayedAlbums = mostPlayedAlbums,
                        recentlyAdded = addedItems,
                        instantMixSeed = mixSeed?.name?.takeIf { it.isNotBlank() && mixTracks.isNotEmpty() },
                        instantMix = mixTracks,
                        recentlyReleased = releasedItems,
                        loading = false,
                        loaded = baseFailure == null ||
                            playedItems.isNotEmpty() ||
                            addedItems.isNotEmpty() ||
                            releasedItems.isNotEmpty() ||
                            mostPlayedAlbums.isNotEmpty() ||
                            mostPlayedArtists.isNotEmpty() ||
                            mixTracks.isNotEmpty(),
                        error = null
                    )
                    s.copy(landing = if (next.hasAny) next else next.copy(error = baseFailure))
                }
            }
        }
    }

    fun select(section: MusicSection) {
        mutable.update { it.copy(onLanding = false, section = section) }
        if (state.value.current.items.isEmpty()) load(section)
    }

    fun nearEnd(index: Int) {
        val current = state.value.current
        if (index >= current.items.size - 12 && current.error == null) load(state.value.section)
    }

    fun retry() = load(state.value.section)

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    fun shuffleAll(onReady: (List<MediaItem>) -> Unit) {
        if (state.value.shuffling) return
        mutable.update { it.copy(shuffling = true, message = null) }
        viewModelScope.launch {
            val answer = music.read(account, accounts, musicRandomSongsRequest(state.value.library.id))
            mutable.update {
                it.copy(
                    shuffling = false,
                    message = when (answer) {
                        is ClientResult.Failure -> answer.error.message
                        is ClientResult.Success -> if (playableTracks(answer.value.items).isEmpty()) tr("No songs here can play.") else null
                    }
                )
            }
            if (answer is ClientResult.Success) playableTracks(answer.value.items).takeIf { it.isNotEmpty() }?.let(onReady)
        }
    }

    private fun change(section: MusicSection, edit: (MusicSectionState) -> MusicSectionState) {
        mutable.update { it.copy(sections = it.sections + (section to edit(it.sections[section] ?: MusicSectionState()))) }
    }

    private fun load(section: MusicSection) {
        val before = state.value.sections[section] ?: MusicSectionState()
        if (jobs[section]?.isActive == true || before.page.ended) return
        change(section) { it.copy(loading = true, error = null) }
        jobs[section] = viewModelScope.launch {
            val library = state.value.library.id
            var artists = emptyList<MediaItem>()
            if (section == MusicSection.FAVORITES && !before.artistsRead) {
                val answer = music.read(account, accounts, musicFavoriteArtistsRequest(library))
                if (answer is ClientResult.Failure) {
                    change(section) { it.copy(loading = false, error = answer.error) }
                    return@launch
                }
                artists = (answer as ClientResult.Success).value.items
            }
            when (val answer = music.read(account, accounts, musicSectionRequest(section, library, start = before.page.offset))) {
                is ClientResult.Failure -> change(section) { it.copy(loading = false, error = answer.error) }
                is ClientResult.Success -> change(section) {
                    val page = mergeMusicPage(it.page, answer.value.items.map(MediaItem::id), answer.value.totalRecordCount)
                    it.copy(
                        items = (it.items + artists + answer.value.items).distinctBy(MediaItem::id),
                        page = page,
                        loading = false,
                        error = null,
                        artistsRead = true
                    )
                }
            }
        }
    }
}

internal data class MusicDetailState(
    val account: Account,
    val item: MediaItem,
    val role: ArtistRole = ArtistRole.ALBUM_ARTIST,
    val library: String? = null,
    val albums: List<MediaItem> = emptyList(),
    val tracks: List<MediaItem> = emptyList(),
    val discs: List<MusicDisc> = emptyList(),
    val tracksComplete: Boolean = true,
    val loading: Boolean = true,
    val error: ClientError? = null,
    val canEdit: Boolean = false,
    val edit: PlaylistEditState = PlaylistEditState(),
    val busy: Boolean = false,
    val message: String? = null
) {
    val isPlaylist: Boolean get() = item.type == "Playlist"
    val isAlbum: Boolean get() = item.type == "MusicAlbum"
    val isArtist: Boolean get() = item.type == "MusicArtist"
    val isGenre: Boolean get() = item.type == "MusicGenre"
    val isTrack: Boolean get() = item.type == "Audio"
    val context: String get() = "${item.type}:${item.id}"
}

/** Reads back after every list write, so what the screen shows is what the server holds (MUS-09). */
internal class PlaylistEditor(
    private val account: Account,
    private val playlist: String,
    private val music: MusicService,
    private val scope: CoroutineScope,
    private val publish: (PlaylistEditState, List<MediaItem>?) -> Unit
) {
    var state = PlaylistEditState()
        private set

    private fun apply(event: PlaylistEditEvent, rows: List<MediaItem>? = null) {
        state = reducePlaylistEdit(state, event)
        publish(state, rows)
    }

    private suspend fun readAll(): List<MediaItem>? {
        val rows = mutableListOf<MediaItem>()
        var page = MusicPageState()
        while (!page.ended && rows.size < MUSIC_QUEUE_LIMIT) {
            val answer = music.music(account, musicPlaylistItemsRequest(playlist, page.offset)) as? ClientResult.Success ?: return null
            page = mergeMusicPage(page, answer.value.items.map(MediaItem::id), answer.value.totalRecordCount)
            rows += answer.value.items
        }
        return rows
    }

    private fun entries(rows: List<MediaItem>) = rows.map { it.playlistItemId ?: it.id }

    /** The first read, which every edit is compared against. Null means the list couldn't be read. */
    suspend fun load(): List<MediaItem>? = readAll()?.also { apply(PlaylistEditEvent("loaded", entries = entries(it)), it) }

    private suspend fun readBack() {
        val rows = readAll()
        if (rows == null) apply(PlaylistEditEvent("read-failed")) else apply(PlaylistEditEvent("read", entries = entries(rows)), rows)
    }

    fun readOnly() = apply(PlaylistEditEvent("read-only"))

    fun submit(name: String, write: suspend () -> PlaylistWrite, done: () -> Unit = {}) {
        apply(PlaylistEditEvent("submit", edit = name))
        when (state.effect) {
            "read-back" -> scope.launch { readBack() }
            "send" -> scope.launch {
                when (write().outcome) {
                    "ok" -> {
                        apply(PlaylistEditEvent("sent"))
                        readBack()
                        if (state.phase == "idle" && state.message == null) done()
                    }
                    "denied" -> apply(PlaylistEditEvent("denied"))
                    "failed" -> apply(PlaylistEditEvent("failed"))
                    else -> {
                        apply(PlaylistEditEvent("ambiguous"))
                        readBack()
                    }
                }
            }
        }
    }
}

internal class MusicDetailViewModel(
    val account: Account,
    item: MediaItem,
    role: ArtistRole,
    library: String?,
    private val music: MusicService,
    private val accounts: AccountStore,
    private val session: CatalogSession
) : ViewModel() {
    private val mutable = MutableStateFlow(MusicDetailState(account, item, role, library))
    val state: StateFlow<MusicDetailState> = mutable.asStateFlow()
    private var job: Job? = null
    private val editor = PlaylistEditor(account, item.id, music, viewModelScope) { edit, rows ->
        mutable.update { state ->
            state.copy(edit = edit, tracks = rows ?: state.tracks, message = edit.message ?: state.message)
        }
    }

    init {
        reload()
        viewModelScope.launch {
            MusicFavorites.changes.collect { (owner, id, data) -> if (owner == account.key) applyFavorite(id, data) }
        }
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun applyFavorite(id: String, data: ItemUserData) = mutable.update { current ->
        current.copy(
            item = if (id == current.item.id) current.item.copy(userData = data) else current.item,
            tracks = current.tracks.map { if (it.id == id) it.copy(userData = data) else it }
        )
    }

    /**
     * A page opened from a song knows only a name. Its year, its picture and whether it is a favorite come from the
     * server; without an answer the page keeps what it has.
     */
    private fun refreshItem() {
        val item = state.value.item
        if (item.type !in setOf("MusicAlbum", "MusicArtist")) return
        viewModelScope.launch {
            val answer = music.music(account, musicItemsByIdsRequest(listOf(item.id)))
            val read =
                (answer as? ClientResult.Success)?.value?.items?.firstOrNull { it.id == item.id && it.type == item.type } ?: return@launch
            mutable.update { it.copy(item = read) }
        }
    }

    fun reload() {
        job?.cancel()
        mutable.update { it.copy(loading = true, error = null) }
        refreshItem()
        job = viewModelScope.launch {
            val before = state.value
            when {
                before.isTrack -> {
                    mutable.update { it.copy(tracks = listOf(before.item), loading = false) }
                }
                before.isPlaylist -> {
                    val rows = editor.load()
                    if (rows == null) {
                        // Reads the error itself so the screen can tell failed from inaccessible.
                        val answer = music.read(account, accounts, musicPlaylistItemsRequest(before.item.id))
                        mutable.update { it.copy(loading = false, error = (answer as? ClientResult.Failure)?.error) }
                    } else {
                        val canEdit = music.playlistCanEdit(account, before.item.id)
                        if (!canEdit) editor.readOnly()
                        mutable.update { it.copy(tracks = rows, canEdit = canEdit, loading = false) }
                    }
                }
                before.isAlbum -> {
                    val (tracks, failure) = pages { start -> musicAlbumTracksRequest(before.item.id, start) }
                    val ordered = orderTracks(tracks)
                    mutable.update { it.copy(tracks = ordered, discs = albumDiscs(ordered), loading = false, error = failure) }
                }
                before.isArtist -> {
                    val albums = music.read(account, accounts, musicArtistAlbumsRequest(before.item.id, before.role, before.library))
                    fun songs(role: ArtistRole) = musicArtistTracksRequest(before.item.id, role, before.library)
                    var tracks = music.read(account, accounts, songs(before.role))
                    // An album can be credited to someone its songs aren't: the songs they appear on are then what Play means.
                    if (before.role == ArtistRole.ALBUM_ARTIST && (tracks as? ClientResult.Success)?.value?.totalRecordCount == 0) {
                        tracks = music.read(account, accounts, songs(ArtistRole.ARTIST))
                    }
                    mutable.update {
                        it.copy(
                            albums = (albums as? ClientResult.Success)?.value?.items.orEmpty(),
                            tracks = (tracks as? ClientResult.Success)?.value?.items.orEmpty(),
                            tracksComplete = (tracks as? ClientResult.Success)?.value?.let { page ->
                                page.items.size >= page.totalRecordCount
                            } ?: true,
                            loading = false,
                            error = (albums as? ClientResult.Failure)?.error ?: (tracks as? ClientResult.Failure)?.error
                        )
                    }
                }
                before.isGenre -> {
                    val albums = music.read(account, accounts, musicGenreAlbumsRequest(before.item.id, before.library.orEmpty()))
                    mutable.update {
                        it.copy(
                            albums = (albums as? ClientResult.Success)?.value?.items.orEmpty(),
                            tracksComplete = false,
                            loading = false,
                            error = (albums as? ClientResult.Failure)?.error
                        )
                    }
                }
                else -> mutable.update { it.copy(loading = false) }
            }
        }
    }

    private suspend fun pages(request: (Int) -> MusicRequest): Pair<List<MediaItem>, ClientError?> {
        val rows = mutableListOf<MediaItem>()
        var page = MusicPageState()
        while (!page.ended && rows.size < MUSIC_QUEUE_LIMIT) {
            when (val answer = music.read(account, accounts, request(page.offset))) {
                is ClientResult.Failure -> return rows to answer.error
                is ClientResult.Success -> {
                    page = mergeMusicPage(page, answer.value.items.map(MediaItem::id), answer.value.totalRecordCount)
                    rows += answer.value.items
                }
            }
        }
        return rows to null
    }

    /**
     * Everything Play means on a page that shows only some of it. An artist's first read covers most artists and a
     * genre reads nothing until asked, since a big genre would otherwise cost several requests just to look at it.
     */
    fun allTracks(onReady: (List<MediaItem>) -> Unit) {
        val before = state.value
        if (before.tracksComplete) return onReady(before.tracks)
        if (before.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            val (tracks, failure) = pages { start ->
                if (before.isGenre) {
                    musicGenreTracksRequest(before.item.id, before.library.orEmpty(), start)
                } else {
                    musicArtistTracksRequest(before.item.id, before.role, before.library, start)
                }
            }
            mutable.update {
                it.copy(
                    busy = false,
                    tracks = if (failure == null && before.isArtist) tracks else it.tracks,
                    tracksComplete = failure == null,
                    message = failure?.message
                )
            }
            if (failure == null) onReady(tracks)
        }
    }

    fun instantMix(id: String, onReady: (List<MediaItem>) -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val answer = music.instantMix(account, id)
            val tracks = (answer as? ClientResult.Success)?.value?.items?.let(::playableTracks).orEmpty()
            mutable.update {
                it.copy(
                    busy = false,
                    message = when {
                        answer is ClientResult.Failure -> answer.error.message
                        tracks.isEmpty() -> tr("The server has no mix for this yet.")
                        else -> null
                    }
                )
            }
            if (tracks.isNotEmpty()) onReady(tracks)
        }
    }

    fun favorite(id: String = state.value.item.id) {
        val before = state.value
        val target = if (id == before.item.id) before.item else before.tracks.firstOrNull { it.id == id } ?: return
        val value = !target.userData.isFavorite
        viewModelScope.launch {
            when (val answer = session.call(account) { favorite(account, id, value) }) {
                is ClientResult.Failure -> mutable.update { it.copy(message = answer.error.message) }
                is ClientResult.Success -> {
                    applyFavorite(id, answer.value)
                    MusicFavorites.changes.tryEmit(Triple(account.key, id, answer.value))
                }
            }
        }
    }

    /** The name isn't in the rows, so a rename has its own read-back, of the playlist itself. */
    fun rename(name: String) {
        val clean = name.trim()
        val before = state.value.item
        if (clean.isEmpty() || clean == before.name || state.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val write = music.renamePlaylist(account, before.id, clean)
            val read = if (write.outcome == "ok" || write.outcome == "unknown") {
                (session.call(account) { item(account, before.id) } as? ClientResult.Success)?.value
            } else {
                null
            }
            mutable.update {
                it.copy(
                    busy = false,
                    item = read?.let { fresh -> it.item.copy(name = fresh.name) } ?: it.item,
                    message = when {
                        write.outcome == "denied" -> tr("The server didn't allow that change.")
                        write.outcome == "failed" -> tr("That change didn't save. Try again.")
                        read == null -> tr("Couldn't read the playlist back. Check it before changing it again.")
                        read.name != clean -> tr("The server didn't apply that change.")
                        else -> tr("Renamed to {name}.", "name" to clean)
                    }
                )
            }
        }
    }

    fun removeEntry(entry: String) = editor.submit("remove", write = {
        music.removeFromPlaylist(account, state.value.item.id, listOf(entry))
    })

    fun moveEntry(entry: String, index: Int) = editor.submit("move", write = {
        music.movePlaylistEntry(account, state.value.item.id, entry, index)
    })
}

internal data class MusicPlaylistPickerState(
    val playlists: List<MediaItem> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val done: Boolean = false
)

/** Add to a playlist: nothing is sent twice after a silence, since it could add the songs twice (MUS-09). */
internal class MusicPlaylistPickerViewModel(
    private val account: Account,
    private val items: List<String>,
    private val music: MusicService
) : ViewModel() {
    private val mutable = MutableStateFlow(MusicPlaylistPickerState())
    val state: StateFlow<MusicPlaylistPickerState> = mutable.asStateFlow()

    init {
        load()
    }

    fun load() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val answer = music.music(account, musicSectionRequest(MusicSection.PLAYLISTS, "", limit = 200))
            mutable.update {
                when (answer) {
                    is ClientResult.Failure -> it.copy(loading = false, error = answer.error.message)
                    is ClientResult.Success -> it.copy(loading = false, playlists = answer.value.items.filter { row -> row.isMusic() })
                }
            }
        }
    }

    fun add(playlist: MediaItem) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val editor = PlaylistEditor(account, playlist.id, music, this) { edit, _ ->
                edit.message?.let { text -> mutable.update { it.copy(message = text) } }
                if (edit.phase != "sending" && edit.phase != "reading") mutable.update { it.copy(busy = false) }
            }
            if (editor.load() == null) {
                mutable.update { it.copy(busy = false, message = tr("Couldn't read that playlist. Try again.")) }
                return@launch
            }
            if (!music.playlistCanEdit(account, playlist.id)) {
                mutable.update { it.copy(busy = false, message = tr("You can't edit this playlist.")) }
                return@launch
            }
            mutable.update { it.copy(busy = true) }
            editor.submit("append", { music.addToPlaylist(account, playlist.id, items) }) {
                mutable.update { it.copy(busy = false, done = true, message = tr("Added to {playlist}.", "playlist" to playlist.name)) }
            }
        }
    }

    fun create(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || state.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val write = music.createPlaylist(account, clean, items)
            mutable.update {
                when (write.outcome) {
                    "ok" -> it.copy(busy = false, done = true, message = tr("Created {name}.", "name" to clean))
                    "denied" -> it.copy(busy = false, message = tr("The server didn't allow that change."))
                    "failed" -> it.copy(busy = false, message = tr("That playlist didn't save. Try again."))
                    else -> it.copy(
                        busy = false,
                        done = true,
                        message = tr("The server didn't answer, so check Playlists before trying again.")
                    )
                }
            }
        }
    }
}

/** What a play button hands the host: unavailable rows are never queued, and the start index follows what remains. */
internal fun Account.musicPlay(
    tracks: List<MediaItem>,
    start: MediaItem?,
    context: String,
    contextName: String,
    shuffle: Boolean = false
): MusicPlay? {
    val playable = playableTracks(tracks)
    if (playable.isEmpty()) return null
    val index = start?.let { chosen ->
        playable.indexOfFirst { it.id == chosen.id && it.playlistItemId == chosen.playlistItemId }
    }?.takeIf {
        it >=
            0
    }
    return MusicPlay(key, playable.map(::musicTrack), index, context, contextName, shuffle)
}

internal fun formatMusicTime(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0) / 1000)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

internal fun musicRepeatLabel(mode: String): String = when (mode) {
    "one" -> tr("Repeat: this track")
    "all" -> tr("Repeat: all")
    else -> tr("Repeat: off")
}

internal val musicQualityOptions
    get() = listOf(
        "auto" to tr("Auto (256 kbps on metered networks)"),
        "original" to tr("Original"),
        "256" to tr("{n} kbps", "n" to 256),
        "128" to tr("{n} kbps", "n" to 128)
    )

internal fun musicQualityLabel(value: String): String = musicQualityOptions.firstOrNull { it.first == value }?.second ?: value

/** A song's heart is on its album's page and in the player at once: a change in one shows in the other. */
internal object MusicFavorites {
    val changes = kotlinx.coroutines.flow.MutableSharedFlow<Triple<String, String, ItemUserData>>(extraBufferCapacity = 16)
}

internal class MusicHeart(val on: Boolean, val toggle: () -> Unit)

/** The playing song's heart, read from the server; null until it is known, as with no server or a song on this device only. */
@androidx.compose.runtime.Composable
internal fun rememberMusicHeart(account: Account?, song: String, catalog: CatalogSession?): MusicHeart? {
    val music = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<MusicService>() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var on by remember(account?.key, song) { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    if (account == null || catalog == null || music == null) return null
    androidx.compose.runtime.LaunchedEffect(account.key, song) {
        val answer = music.music(account, musicItemsByIdsRequest(listOf(song)))
        (answer as? ClientResult.Success)?.value?.items?.firstOrNull()?.let { on = it.userData.isFavorite }
        MusicFavorites.changes.collect { (owner, id, data) -> if (owner == account.key && id == song) on = data.isFavorite }
    }
    val now = on ?: return null
    return MusicHeart(now) {
        on = !now
        scope.launch {
            when (val answer = catalog.call(account) { favorite(account, song, !now) }) {
                is ClientResult.Failure -> on = now
                is ClientResult.Success -> MusicFavorites.changes.tryEmit(Triple(account.key, song, answer.value))
            }
        }
    }
}
