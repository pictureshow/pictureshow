package app.pictureshow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ApiTimeouts
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Words
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isMissing
import app.pictureshow.core.readHomeWatchingEvidence
import app.pictureshow.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** Shared across an account's back stack so detail changes immediately reach existing screens. */
class CatalogSession(val service: CatalogService, private val accounts: AccountStore, private val onRefresh: () -> Unit = {}) {
    val homePreferences = app.pictureshow.core.HomePreferencesStore(service, accounts)

    /** The viewer marked this title or took it out of Continue watching: a place kept for it on disk is over too. */
    internal var onPlaceReplaced: (itemId: String) -> Unit = {}

    /** HOME-12: the show dates kept from the last launch. They only speed Home up, so a failed read or write is nothing. */
    internal suspend fun showWatched(account: Account): Map<String, String> = try {
        accounts.load().showWatched[account.key].orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyMap()
    }

    internal suspend fun keepShowWatched(account: Account, dates: Map<String, String>) {
        try {
            if (accounts.load().showWatched[account.key].orEmpty() != dates) accounts.saveShowWatched(account.key, dates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Read again on the next launch.
        }
    }

    data class Changes(
        val revision: Long = 0,
        val users: Map<String, ItemUserData> = emptyMap(),
        val refreshRevision: Long = 0,
        val pendingPlayback: Set<String> = emptySet(),
        val userRevisions: Map<String, Long> = emptyMap(),
        val completionIntents: Set<String> = emptySet(),
        /** Display only: where this device's player stopped an item whose report is still on its way. */
        val reported: Map<String, app.pictureshow.core.ReportedStop> = emptyMap(),
        /**
         * Items whose last stop the server never confirmed: its report failed, or the viewing was a download's and its
         * progress waits in the local outbox. Their [reported] stop is this device's best knowledge until the server
         * says something newer (a socket change, a watch-state choice here, or another viewing).
         */
        val unconfirmed: Set<String> = emptySet()
    )
    private val mutableChanges = MutableStateFlow(Changes())
    val changes = mutableChanges.asStateFlow()

    /**
     * PLAY-17: the last viewing that played a film or a series' last episode to its end. [serial] orders it against
     * detail pages: only a page that was already open under the player is the one the viewer returns to.
     */
    data class FinishedViewing(val serial: Long, val relatedIds: Set<String>, val title: String?)
    private var finishSerial = 0L
    private val mutableFinished = MutableStateFlow<FinishedViewing?>(null)
    val finished = mutableFinished.asStateFlow()

    internal fun finishedSerial(): Long = finishSerial

    /** The player calls this at a natural end with nothing to play next, before it exits. */
    fun playbackFinished(item: MediaItem) {
        mutableFinished.value = FinishedViewing(++finishSerial, setOfNotNull(item.id, item.seriesId, item.seasonId), item.name)
    }

    /** The line belongs to that return only: leaving the page, or starting another viewing, ends it. */
    internal fun clearFinished(detailId: String? = null) {
        mutableFinished.update { current -> current?.takeUnless { detailId == null || detailId in it.relatedIds } }
    }
    private var completedUsers = emptyMap<String, ItemUserData>()
    private var unresolvedPlayback = emptySet<String>()

    private var pendingReports = emptyMap<Pair<String, Any>, Set<String>>()
    private val playedChoiceRevisions = mutableMapOf<String, Long>()
    private val reportChoiceRevisions = mutableMapOf<Pair<String, Any>, Long>()

    fun playbackPending(
        itemId: String,
        report: Any = itemId,
        relatedIds: Set<String> = emptySet(),
        stop: app.pictureshow.core.ReportedStop? = null
    ) {
        reportChoiceRevisions.getOrPut(itemId to report) { playedChoiceRevisions[itemId] ?: 0L }
        val affected = relatedIds + itemId
        if (stop != null) lastStops[itemId] = stop else lastStops.remove(itemId)
        pendingReports = pendingReports + ((itemId to report) to affected)
        unresolvedPlayback = unresolvedPlayback + affected
        mutableChanges.update {
            it.copy(
                pendingPlayback = pendingReports.values.flatten().toSet(),
                reported = if (stop != null) it.reported + (itemId to stop) else it.reported - itemId,
                unconfirmed = it.unconfirmed - itemId
            )
        }
    }

    /**
     * Where this device's player last stopped each title, until something newer is known. A page kept from before that viewing
     * still has the older place, or none.
     */
    private val lastStops = mutableMapOf<String, app.pictureshow.core.ReportedStop>()

    /** PLAY-62: [item] as a Play press must take it, however old the card it was pressed on is. */
    internal fun newest(item: MediaItem): MediaItem {
        val stop = lastStops[item.id] ?: return item
        return item.copy(userData = app.pictureshow.core.detailDisplayedUserData(item.userData, stop, reportPending = true))
    }

    internal fun lastStopTicks(itemId: String): Long? = lastStops[itemId]?.let { if (it.ended) 0 else it.positionTicks }

    /** PLAY-62: the place of a stop the server hasn't taken yet: until then its own answer is an older one. */
    internal fun stopIsOnItsWay(itemId: String): Boolean = changes.value.let { itemId in it.pendingPlayback && itemId in it.reported }

    /** The server has the stop, or something newer than it: from here on its answer counts. */
    internal fun stopSettled(itemId: String) {
        if (itemId in changes.value.pendingPlayback || itemId !in changes.value.unconfirmed) return
        lastStops.remove(itemId)
        mutableChanges.update { it.copy(unconfirmed = it.unconfirmed - itemId, reported = it.reported - itemId) }
    }

    internal fun unsavedStopMs(itemId: String): Long? = changes.value.let { now ->
        now.reported[itemId]?.takeIf { itemId in now.pendingPlayback || itemId in now.unconfirmed }
    }?.let { if (it.ended) 0 else it.positionTicks / 10_000 }

    /** What a page shows for [item] while its report is on its way; the server's own answer once it has landed. */
    internal fun displayed(item: MediaItem, changes: Changes = this.changes.value): MediaItem {
        val stop = changes.reported[item.id] ?: return item
        val shown = app.pictureshow.core.detailDisplayedUserData(
            item.userData,
            stop,
            item.id in changes.pendingPlayback || item.id in changes.unconfirmed
        )
        return if (shown == item.userData) item else item.copy(userData = shown)
    }

    internal fun playbackUnresolved(itemId: String) = itemId in unresolvedPlayback

    internal fun playedChoice(itemId: String) {
        playedChoiceRevisions[itemId] = (playedChoiceRevisions[itemId] ?: 0L) + 1
    }

    internal fun completionChoiceRevision(itemId: String, report: Any?): Long? =
        if (report == null) playedChoiceRevisions[itemId] ?: 0L else reportChoiceRevisions[itemId to report]

    internal fun completionMayApply(itemId: String, revision: Long?): Boolean =
        app.pictureshow.core.detailCompletionMayApply(revision, playedChoiceRevisions[itemId] ?: 0L)

    private val completionIntentOwners = mutableMapOf<String, Any>()
    private val activeCompletions = mutableMapOf<String, MutableSet<Any>>()

    internal fun completionIntent(itemId: String): Any = Any().also { owner ->
        completionIntentOwners[itemId] = owner
        activeCompletions.getOrPut(itemId) { mutableSetOf() }.add(owner)
        mutableChanges.update { it.copy(completionIntents = it.completionIntents + itemId) }
    }

    internal fun completionFinished(itemId: String, owner: Any, acknowledged: Boolean) {
        activeCompletions[itemId]?.let { owners ->
            owners.remove(owner)
            if (owners.isEmpty()) activeCompletions.remove(itemId)
        }
        if (!acknowledged && completionIntentOwners[itemId] === owner) settleCompletionIntent(itemId, failed = true)
    }

    private fun settleCompletionIntent(itemId: String, failed: Boolean = false, freshRead: Boolean = false) {
        val pending = itemId in changes.value.pendingPlayback || activeCompletions[itemId]?.isNotEmpty() == true
        if (!app.pictureshow.core.detailCompletionIntentRetained(failed, pending, freshRead)) {
            completionIntentOwners.remove(itemId)
            mutableChanges.update { it.copy(completionIntents = it.completionIntents - itemId) }
        }
    }

    internal fun playbackRead(itemId: String) {
        if (itemId !in changes.value.pendingPlayback) {
            unresolvedPlayback = unresolvedPlayback - itemId
            if (itemId !in changes.value.unconfirmed) lastStops.remove(itemId)
        }
        settleCompletionIntent(itemId, freshRead = true)
    }

    /**
     * A page's read after a viewing failed (offline, a server error). Its report has finished either way, so nothing
     * more will settle the gate: the page shows what it knows (the reported stop where the report never landed) and
     * its held actions go ahead; the next read that succeeds brings the server's answer.
     */
    internal fun playbackReadFailed(itemId: String) {
        if (itemId !in changes.value.pendingPlayback) {
            unresolvedPlayback = unresolvedPlayback - itemId
        }
    }

    internal fun playbackCompleted(item: MediaItem) {
        completedUsers = completedUsers + (item.id to item.userData)
    }

    /**
     * [acknowledged] false: the stop report failed, or only reached the local outbox of a downloaded item. The reported
     * stop stays this device's best knowledge for that item ([Changes.unconfirmed]), and the pages that waited on the
     * report stop waiting, since no acknowledgement is coming.
     */
    fun refresh(finishedPlaybackId: String? = null, report: Any? = finishedPlaybackId, acknowledged: Boolean = true) {
        var affected = emptySet<String>()
        if (finishedPlaybackId != null && report != null) {
            affected = pendingReports[finishedPlaybackId to report].orEmpty()
            pendingReports = pendingReports - (finishedPlaybackId to report)
            reportChoiceRevisions.remove(finishedPlaybackId to report)
        }
        val pending = pendingReports.values.flatten().toSet()
        val unconfirmedNow = if (!acknowledged && finishedPlaybackId != null && finishedPlaybackId in changes.value.reported) {
            unresolvedPlayback = unresolvedPlayback - (affected - pending)
            setOf(finishedPlaybackId)
        } else {
            emptySet()
        }
        onRefresh()
        // Publish the acknowledged completion with the refresh atomically, so retained or newly
        // opened details cannot show pre-completion state while their fresh server read is pending.
        val confirmed = completedUsers
        completedUsers = emptyMap()
        lastStops.keys.removeAll(confirmed.keys)
        val settled = confirmed.keys.filter { it !in pending && activeCompletions[it].isNullOrEmpty() }.toSet()
        unresolvedPlayback = unresolvedPlayback - settled
        settled.forEach(completionIntentOwners::remove)
        mutableChanges.update {
            it.copy(
                revision = it.revision + 1,
                refreshRevision = it.refreshRevision + 1,
                users = confirmed,
                userRevisions = confirmed.keys.associateWith { _ -> it.revision + 1 },
                pendingPlayback = pending,
                completionIntents = it.completionIntents - settled,
                unconfirmed = it.unconfirmed - confirmed.keys + unconfirmedNow,
                reported = it.reported.filterKeys { id -> id in pending || id in (it.unconfirmed - confirmed.keys + unconfirmedNow) }
            )
        }
    }

    /** [placeStands]: only the heart moved, so a stop the server hasn't taken yet is still the newest place. */
    fun changed(item: MediaItem, placeStands: Boolean = false) {
        if (!placeStands) {
            lastStops.remove(item.id)
            onPlaceReplaced(item.id)
        }
        onRefresh()
        mutableChanges.update {
            it.copy(
                revision = it.revision + 1,
                users = it.users + (item.id to item.userData),
                userRevisions = it.userRevisions + (item.id to it.revision + 1),
                unconfirmed = if (placeStands) it.unconfirmed else it.unconfirmed - item.id,
                reported = if (item.id in it.unconfirmed && !placeStands) it.reported - item.id else it.reported
            )
        }
    }

    /**
     * PLAY-62: the server's `UserDataChanged` socket message (another device, or the web, changed watch state). Open
     * pages apply it as they apply a change made here. An item whose own playback report or completion is still
     * settling on this device keeps that path's answer; the fresh read after it settles is the authority.
     */
    internal fun userDataChanged(items: Map<String, ItemUserData>) {
        val current = changes.value
        // The message's ids are normalized (no dashes, lower case); compare this device's own ids the same way.
        val settling = (
            current.pendingPlayback + unresolvedPlayback + current.completionIntents +
                activeCompletions.filterValues { it.isNotEmpty() }.keys
            ).mapTo(mutableSetOf()) { app.pictureshow.core.normalizedItemId(it) }
        val accepted = items.filterKeys { id -> app.pictureshow.core.normalizedItemId(id) !in settling }
        if (accepted.isEmpty()) return
        val newer = accepted.keys.mapTo(mutableSetOf()) { app.pictureshow.core.normalizedItemId(it) }
        lastStops.keys.removeAll { app.pictureshow.core.normalizedItemId(it) in newer }
        onRefresh()
        mutableChanges.update {
            // The server saying something newer about an unconfirmed stop (its outbox synced, or another device) ends it.
            val acceptedIds = accepted.keys.mapTo(mutableSetOf()) { id -> app.pictureshow.core.normalizedItemId(id) }
            val superseded = it.unconfirmed.filter { id -> app.pictureshow.core.normalizedItemId(id) in acceptedIds }.toSet()
            it.copy(
                revision = it.revision + 1,
                users = it.users + accepted,
                userRevisions = it.userRevisions + accepted.keys.associateWith { _ -> it.revision + 1 },
                unconfirmed = it.unconfirmed - superseded,
                reported = it.reported - superseded
            )
        }
    }

    private data class CompletionRead(val revision: Long, val fresh: CompletableDeferred<MediaItem>)
    private var itemReadRevision = 0L
    private val completionReads = mutableMapOf<Pair<String, String>, MutableSet<CompletionRead>>()

    /** Full detail reads may also satisfy an older post-Stop completion check. */
    internal suspend fun readItem(account: Account, id: String, apply: (MediaItem) -> Unit = {}): ClientResult<MediaItem> {
        val revision = ++itemReadRevision
        val result = call(account) { item(account, id) }
        currentCoroutineContext().ensureActive()
        val fresh = (result as? ClientResult.Success)?.value
        if (fresh != null) {
            // Main.immediate may resume the report and its refresh collector inline.
            // Its originating page must own the full result before that publication.
            apply(fresh)
            currentCoroutineContext().ensureActive()
            completionReads[account.key to id]?.toList()?.forEach {
                if (app.pictureshow.core.detailReadCanReplaceCompletion(id, it.revision, fresh.id, revision, true)) {
                    it.fresh.complete(fresh)
                }
            }
        }
        return result
    }

    private val mutableTakenOut = MutableStateFlow<Map<Pair<String, String>, MediaItem>>(emptyMap())

    /**
     * HOME-32: what was taken out of Continue watching since the app started, as it was, so each can be put back. By viewer
     * and title: another profile on this device is never offered, or given, someone else's place.
     */
    internal val takenOut = mutableTakenOut.asStateFlow()

    internal data class WatchingChange(val item: MediaItem, val out: Boolean)
    private val mutableWatchingChanges = MutableSharedFlow<WatchingChange>(extraBufferCapacity = 8)
    internal val watchingChanges = mutableWatchingChanges.asSharedFlow()

    /**
     * HOME-32: forgets where the viewer stopped and nothing else: watched, the play count and the favorite stay. An episode's
     * show stays out with it, or its next episode would take the card's place at once. Gives the title as it is now;
     * [watchingChanged] then tells the pages.
     */
    internal suspend fun takeOutOfWatching(account: Account, item: MediaItem): ClientResult<MediaItem> {
        // The card's copy can be old: what is put back must be the place the server had.
        val before = when (val read = call(account) { item(account, item.id) }) {
            is ClientResult.Failure -> return read
            is ClientResult.Success -> read.value
        }
        val newest = item.seriesId?.takeIf { item.type == "Episode" && it.isNotBlank() }?.let { series ->
            val query = BrowseQuery(series, "Episode", recursive = true, sortBy = "DatePlayed", descending = true, limit = 1, fields = "")
            when (val read = call(account) { items(account, query) }) {
                is ClientResult.Failure -> return read
                is ClientResult.Success -> read.value.items.firstOrNull()?.userData?.lastPlayedDate.orEmpty()
            }
        }
        val removal = app.pictureshow.core.watchingRemoval(before, newest)
        // The show first: with only the place forgotten, its next episode would stand where this one was.
        removal.seriesId?.let { series ->
            val kept = homePreferences.change(account) { it.copy(putAway = it.putAway + (series to removal.lastWatched.orEmpty())) }
            if (series !in kept.preferences.putAway) {
                return ClientResult.Failure(ClientError(ErrorKind.SERVER, tr("Couldn’t remove it. Try again.")))
            }
        }
        val after = removal.positionTicks?.let { place ->
            when (val answer = call(account) { resumePoint(account, item.id, place) }) {
                is ClientResult.Failure -> {
                    removal.seriesId?.let { series -> homePreferences.change(account) { it.copy(putAway = it.putAway - series) } }
                    return answer
                }
                is ClientResult.Success -> answer.value
            }
        } ?: before.userData
        mutableTakenOut.update { it + ((account.key to item.id) to before) }
        return ClientResult.Success(item.copy(userData = after))
    }

    /**
     * Restores the place and the show. A title with a newer place, or finished since, here or on another device, stays as it is
     * now: see [app.pictureshow.core.watchedSince]. One only started for a moment gets its old place back.
     */
    internal suspend fun putBackInWatching(account: Account, item: MediaItem): ClientResult<MediaItem> {
        val before = takenOut.value[account.key to item.id] ?: return ClientResult.Success(item)
        val now = when (val read = call(account) { item(account, item.id) }) {
            is ClientResult.Failure -> return read
            is ClientResult.Success -> read.value.userData
        }
        val untouched = now.playbackPositionTicks <= 0 && !app.pictureshow.core.watchedSince(before.userData, now)
        val after = before.userData.playbackPositionTicks.takeIf { it > 0 && untouched }?.let { place ->
            when (val answer = call(account) { resumePoint(account, item.id, place) }) {
                is ClientResult.Failure -> return answer
                is ClientResult.Success -> answer.value
            }
        } ?: now
        before.seriesId?.let { series -> homePreferences.change(account) { it.copy(putAway = it.putAway - series) } }
        mutableTakenOut.update { it - (account.key to item.id) }
        return ClientResult.Success(item.copy(userData = after))
    }

    /** Home drops the card at once, even while the viewer is along the row, and then reads itself again. */
    internal fun watchingChanged(item: MediaItem, out: Boolean) {
        mutableWatchingChanges.tryEmit(WatchingChange(item, out))
        changed(item)
    }

    /** Keep the report's write guard, but do not wait for an obsolete read after Retry succeeds. */
    internal suspend fun completionItem(account: Account, id: String): ClientResult<MediaItem> {
        val key = account.key to id
        val waiting = CompletionRead(++itemReadRevision, CompletableDeferred())
        completionReads.getOrPut(key) { mutableSetOf() }.add(waiting)
        // Cleanup may outlive reporting: the advance path joins its report job.
        // Always cancel this transport scope in finally, including caller cancellation.
        val transport = SupervisorJob()
        val original = CoroutineScope(currentCoroutineContext() + transport).async { call(account) { item(account, id) } }
        return try {
            select {
                waiting.fresh.onAwait { ClientResult.Success(it) }
                original.onAwait { it }
            }
        } finally {
            completionReads[key]?.let {
                it.remove(waiting)
                if (it.isEmpty()) completionReads.remove(key)
            }
            transport.cancel()
        }
    }

    suspend fun <T> call(account: Account, block: suspend CatalogService.() -> ClientResult<T>): ClientResult<T> {
        val result = service.block()
        // A canceled transport can finish cleanup after a newer successful read. It no
        // longer owns account expiry or any other result side effect.
        currentCoroutineContext().ensureActive()
        if (result is ClientResult.Failure &&
            result.error.kind in listOf(ErrorKind.INVALID_CREDENTIALS, ErrorKind.EXPIRED)
        ) {
            accounts.expire(account.key, account.accessToken)
        }
        return result
    }
}

/** Refresh only retained cards, independently of paging. Never replace IDs, order or metadata.
 * A revision plus cancellation guard rejects transports that finish non-cancellably after a
 * newer change, sort or query. Explicit IDs use the same Items list projection as the grid.
 */
internal class CatalogCardRefresher(
    private val scope: CoroutineScope,
    private val account: Account,
    private val session: CatalogSession,
    private val items: () -> List<MediaItem>,
    private val apply: (Map<String, ItemUserData>) -> Unit,
    private val failed: (String?) -> Unit
) {
    private var job: Job? = null
    private var generation = 0
    var needsRetry = false
        private set

    fun cancel() {
        generation++
        job?.cancel()
        needsRetry = false
    }

    /** A second Retry while a snapshot is in flight must not fall through to page loading. */
    fun retry(): Boolean {
        if (job?.isActive == true) return true
        if (!needsRetry) return false
        refresh()
        return true
    }

    fun refresh() {
        cancel()
        val ids = items().map(MediaItem::id).distinct()
        if (ids.isEmpty()) return
        val epoch = generation
        val revision = session.changes.value.revision
        job = scope.launch {
            val users = mutableMapOf<String, ItemUserData>()
            for (batch in ids.chunked(100)) {
                val result = session.call(account) { items(account, BrowseQuery("", limit = batch.size, ids = batch)) }
                currentCoroutineContext().ensureActive()
                if (epoch != generation || revision != session.changes.value.revision) return@launch
                when (result) {
                    is ClientResult.Failure -> {
                        needsRetry = true
                        failed(result.error.message)
                        return@launch
                    }
                    is ClientResult.Success -> result.value.items.filter { it.id in batch }.forEach { users[it.id] = it.userData }
                }
            }
            // Keep the current direct leaf acknowledgement immediate. Older patches must not
            // mask a later list projection, and container counts always come from that list.
            val changes = session.changes.value
            val leaves = items().filter { !it.isFolder && it.type !in CONTAINER_TYPES }.map { it.id }.toSet()
            val direct = changes.users.filterKeys { it in leaves && changes.userRevisions[it] == revision }
            apply(users + direct)
            failed(null)
        }
    }
}

internal val CONTAINER_TYPES = setOf("Series", "Season", "BoxSet", "Playlist", "Folder", "CollectionFolder")

internal fun CatalogSession.Changes.usersAfter(revision: Long): Map<String, ItemUserData> =
    users.filterKeys { (userRevisions[it] ?: 0) > revision }

internal fun List<MediaItem>.withUserData(users: Map<String, ItemUserData>): List<MediaItem> = map { item ->
    users[item.id]?.let { item.copy(userData = it) } ?: item
}

data class CatalogHomeState(
    val rows: List<HomeRow> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false,
    val preferences: app.pictureshow.core.HomePreferences = app.pictureshow.core.HomePreferences(),
    val availableRows: List<HomeRow> = emptyList(),
    val libraries: List<MediaItem> = emptyList(),
    val preferenceStatus: String? = null,
    val preferenceRetryable: Boolean = false,
    val saving: Boolean = false,
    val preferencesReady: Boolean = false,
    /** The load failed because the server couldn't be reached, as opposed to the server saying no. */
    val unreachable: Boolean = false,
    /** A read the viewer asked for by pulling the page down is in flight (touch pull-to-refresh). */
    val refreshing: Boolean = false,
    /** HOME-14: the first rows are on the page while later rows are still being read. */
    val settling: Boolean = false,
    /** Rails can use the configured library list even while the Libraries shelf waits for the rows above it. */
    val railLibraries: List<MediaItem>? = null,
    /** HOME-31: the page is the one this viewer saw last, and nothing on it has been read again yet. */
    val kept: Boolean = false
)

/** HOME-31: Home as it was kept. The editor still waits for the read ([CatalogHomeState.preferencesReady]). */
private fun app.pictureshow.core.KeptHome.asState() = CatalogHomeState(
    rows = rows,
    loading = false,
    libraries = libraries,
    railLibraries = railLibraries,
    preferences = app.pictureshow.core.HomePreferences(landing = landing),
    kept = true
)

/** The same row with more cards after the ones on screen: nothing the viewer sees moves. */
private fun HomeRow.onlyAddsTo(shown: HomeRow) = items.size > shown.items.size && items.subList(0, shown.items.size) == shown.items

private val ClientResult<*>.unreached get() = this is ClientResult.Failure && error.kind == app.pictureshow.core.ErrorKind.NETWORK

/** HOME-09: a shelf whose own read got no answer stays as it was, where it was, among those that did. */
private fun List<HomeRow>.keeping(shown: List<HomeRow>, unanswered: Set<String>): List<HomeRow> {
    if (unanswered.isEmpty()) return this
    val result = toMutableList()
    shown.forEachIndexed { place, row ->
        if (row.key !in unanswered || row.items.isEmpty()) return@forEachIndexed
        val at = result.indexOfFirst { it.key == row.key }
        if (at >= 0) result[at] = row else result.add(place.coerceAtMost(result.size), row)
    }
    return result
}

/** What an older page still has to show under [preferences]: a shelf hidden meanwhile, or merged into another, is gone. */
private fun List<HomeRow>.stillShown(preferences: app.pictureshow.core.HomePreferences) = filter { row ->
    app.pictureshow.core.isHomeRowVisible(row.key, preferences) &&
        if (preferences.mergeWatching) row.key != "resume" && row.key != "nextup" else row.key != "watching"
}

internal fun catalogUnreachable(results: List<ClientResult<*>>): Boolean =
    results.any { it is ClientResult.Failure && it.error.kind == app.pictureshow.core.ErrorKind.NETWORK }

class CatalogHomeViewModel internal constructor(
    private val account: Account,
    private val session: CatalogSession,
    private val keep: HomeKeep?
) : ViewModel() {
    constructor(account: Account, session: CatalogSession) : this(account, session, null)

    private val mutableState = MutableStateFlow(CatalogHomeState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    /**
     * The series evidence read after Home is published (F2b) can change Continue watching while the viewer is looking
     * at it. The last evidence read is kept, so each reload publishes with it and a return to Home starts from what
     * was already shown; a change found while the row is on screen waits until it isn't (F1c). Declared before init,
     * whose first read uses them.
     */
    private var evidence = app.pictureshow.core.HomeWatchingEvidence()

    /**
     * HOME-12: when each next episode's show was last watched, by the episode's id, read before Continue watching is
     * first shown. Any change to what was watched (a play, a rewatch, marking watched) or a pull to refresh reads them
     * all again; coming back to Home with nothing changed doesn't.
     */
    private var showWatched = emptyMap<String, String>()

    /**
     * A launch opens on the dates the last one kept, so Home waits only for a next episode it hasn't seen (on the
     * projector the reads held the first card back 0.2 to 0.35 s). They are read again once Home is up.
     */
    private var showDates = ShowDates.UNREAD

    private enum class ShowDates { UNREAD, KEPT, READ }

    private fun forgetShowDates() {
        showWatched = emptyMap()
        showDates = ShowDates.READ
    }

    private suspend fun readShowDates(next: List<MediaItem>) = app.pictureshow.core.readShowsLastWatched(next) { query ->
        (session.call(account) { items(account, query) } as? ClientResult.Success)?.value?.items
    }
    private fun dated(evidence: app.pictureshow.core.HomeWatchingEvidence) = evidence.copy(showWatched = showWatched)
    private var watchingShown = false
    private var visibleRows = emptySet<String>()
    private var heldWatching: Pair<HomeRow, HomeRow?>? = null

    /** HOME-31: opening on the last Home. Every read of the server waits with its answer, never with its request. */
    private val opened: Job

    private fun open(kept: app.pictureshow.core.KeptHome) {
        if (state.value.rows.isNotEmpty()) return
        evidence = kept.evidence
        // The rail is drawn with the first card, before LiveTv/Info can answer.
        kept.liveTv?.let { if (LiveTvOfferCache.get(account.key) == null) LiveTvOfferCache.put(account.key, it) }
        mutableState.value = kept.asState()
        StartupProbe.mark("home:kept")
    }

    init {
        keep?.held(account)?.let(::open)
        opened = viewModelScope.launch { if (state.value.rows.isEmpty()) keep?.read(account)?.let(::open) }
        viewModelScope.launch {
            var revision: Long? = null
            session.changes.collect { changes ->
                if (app.pictureshow.core.catalogRevisionNeedsRefresh(revision, changes.revision)) {
                    // The first pass is the launch itself, which opens on the kept dates.
                    if (revision != null) forgetShowDates()
                    reload()
                }
                revision = changes.revision
            }
        }
    }

    init {
        viewModelScope.launch {
            session.watchingChanges.collect { change ->
                if (!change.out) return@collect
                heldWatching = null
                val gone = change.item
                val show = gone.seriesId?.takeIf { gone.type == "Episode" }
                mutableState.update { current ->
                    current.copy(
                        rows = current.rows.map { row ->
                            if (row.key !in setOf("watching", "resume", "nextup")) return@map row
                            row.copy(items = row.items.filterNot { it.id == gone.id || show != null && it.seriesId == show })
                        }
                    )
                }
            }
        }
    }

    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()

    /** Home's TV screen says whether Continue watching is on screen with Home in front. */
    fun watchingInView(shown: Boolean) {
        watchingShown = shown
        if (!shown) heldWatching?.let { (original, revised) -> replaceWatching(original, revised) }
    }

    fun rowsInView(keys: Set<String>) {
        visibleRows = keys
    }

    private fun replaceWatching(original: HomeRow, revised: HomeRow?) {
        heldWatching = null
        mutableState.update { current -> current.copy(rows = current.rows.mapNotNull { if (it == original) revised else it }) }
    }

    fun resumed() {
        if (readLifecycle.resumed()) reload()
    }

    /** Reopening is an explicit recovery opportunity; ordinary reads keep pending local edits intact. */
    fun customizationOpened() {
        if (app.pictureshow.core.retryHomeSaveOnOpen(state.value.preferencesReady, state.value.preferenceRetryable, state.value.saving)) {
            customize { it }
        }
    }

    fun customize(transform: (app.pictureshow.core.HomePreferences) -> app.pictureshow.core.HomePreferences) {
        if (state.value.saving) return
        mutableState.update { it.copy(saving = true) }
        viewModelScope.launch {
            val saved = session.homePreferences.change(account, transform)
            mutableState.update {
                it.copy(
                    preferences = saved.preferences,
                    preferenceStatus = saved.status,
                    preferenceRetryable = saved.retrySave,
                    saving = false
                )
            }
            reload()
        }
    }

    fun reload() = reload(pulled = false)

    /**
     * HOME-13: a card whose title is also on Home from another library names its library, read from the item's
     * ancestors. Only rows that mix libraries need it (a "Latest in" row already names its own); a failed read leaves
     * the card as it was.
     */
    private suspend fun namedLibraries(rows: List<HomeRow>, libraries: List<MediaItem>): List<HomeRow> = coroutineScope {
        val duplicates = app.pictureshow.core.homeDuplicateIds(rows)
        if (duplicates.isEmpty()) return@coroutineScope rows
        val mixed = rows.filter { !it.library && !it.key.startsWith("latest:") }
        val names = mixed.flatMap { it.items }.filter { it.id in duplicates }.map { it.id }.distinct().associateWith { id ->
            async {
                val ancestors = session.call(account) {
                    (this as? app.pictureshow.core.SearchService)?.searchAncestors(account, id)
                        // Not shown: only whether the read worked counts.
                        ?: ClientResult.Failure(app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.SERVER, "No library"))
                }
                (ancestors as? ClientResult.Success)?.value?.let { app.pictureshow.core.searchLibraryName(it, libraries) }
            }
        }.mapNotNull { (id, name) -> name.await()?.let { id to it } }.toMap()
        rows.map { row ->
            if (row !in mixed) return@map row
            row.copy(libraryNames = row.items.mapNotNull { item -> names[item.id]?.let { item.id to it } }.toMap())
        }
    }

    /** Pull-to-refresh: the same read, with the page's refresh indicator held until it settles. */
    fun refresh() {
        forgetShowDates()
        reload(pulled = true)
    }

    /**
     * HOME-14: every Home read starts at once, and each row is its own read (a pin or an added row is a [HomeRowSource]).
     * While the page has no rows yet, as on a cold start, each answer shows the rows it completes once every row placed
     * above them has answered ([app.pictureshow.core.homeRowsSoFar]): the first screen waits for its top row, not the
     * slowest read, and nothing on it moves down when a later row lands. A page already showing rows is replaced once,
     * when every read has answered, where HOME-09 decides what an unreachable server keeps. HOME-13's library names
     * follow in one more pass.
     */
    private fun reload(pulled: Boolean) {
        job?.cancel()
        job = viewModelScope.launch {
            // The language its rows are named in: a page that changed language on the way isn't kept.
            val language = Words.language
            // A read that replaces a pulled one still answers that pull.
            mutableState.update {
                it.copy(loading = it.rows.isEmpty(), error = null, unreachable = false, refreshing = pulled || it.refreshing)
            }
            StartupProbe.mark("home:reload")
            coroutineScope {
                val configuration = async {
                    (session.service as? app.pictureshow.core.UserConfigurationService)?.configuration(account)
                        .also { StartupProbe.mark("home:configuration") }
                }
                val resume = async { session.call(account) { resume(account) }.also { StartupProbe.mark("home:resume") } }
                val preferencesRead = async { session.homePreferences.read(account) }
                val next = async {
                    // Asked with this device's rule so the row needn't wait, and again when the one Home just loaded differs.
                    val rule = session.homePreferences.saved(account).nextUp
                    val early = session.call(account) { nextUpRow(account, rule) }
                    val loaded = preferencesRead.await().preferences.nextUp
                    (if (loaded == rule) early else session.call(account) { nextUpRow(account, loaded) }).also { page ->
                        StartupProbe.mark("home:nextUp")
                        // HOME-12: Continue watching waits for these dates, or a show watched last night would sit
                        // behind every older half-watched title until the next reload.
                        if (showDates == ShowDates.UNREAD) {
                            showWatched = session.showWatched(account)
                            showDates = if (showWatched.isEmpty()) ShowDates.READ else ShowDates.KEPT
                        }
                        val undated = (page as? ClientResult.Success)?.value?.items.orEmpty().filter { it.id !in showWatched }
                        if (undated.isNotEmpty()) {
                            showWatched = showWatched + readShowDates(undated)
                            StartupProbe.mark("home:nextUp-dated")
                        }
                    }
                }
                val viewsRead = async { session.call(account) { views(account) } }
                val libraryRead = async {
                    (viewsRead.await() as? ClientResult.Success)?.value?.items.orEmpty().also { StartupProbe.mark("home:views") }
                }
                // Preferences control publication order, not these library-scoped requests.
                val latestRead = async {
                    libraryRead.await().filter { it.collectionType in listOf("movies", "tvshows") }.associate { library ->
                        library.id to this@coroutineScope.async {
                            session.call(account) { latest(account, library.id) }.also { StartupProbe.mark("home:latest") }
                        }
                    }
                }
                val preferences = preferencesRead.await()
                StartupProbe.mark("home:preferences")
                val context = HomeRowContext(account, session, preferences.preferences, libraryRead)
                val sources = (preferences.preferences.pins.distinctBy { it.key }.map(::pinRowSource) + homeRowSources())
                    .distinctBy { it.key }
                val sourceReads = sources.associate { source ->
                    source.key to async {
                        source.read(context).also {
                            if (StartupProbe.enabled) StartupProbe.mark("home:source ${source.key.substringBefore(':')}")
                        }
                    }
                }
                val views = viewsRead.await()
                val libraries = libraryRead.await()
                val latest = latestRead.await()
                val reads: List<Deferred<*>> = listOf(configuration, resume, next) + latest.values + sourceReads.values

                suspend fun <T> Deferred<ClientResult<T>>.answer(): T? =
                    if (isCompleted) (await() as? ClientResult.Success)?.value else null

                /** Every row in source order: what has answered, and a stand-in for each row still out (the set). */
                suspend fun answered(): Pair<List<HomeRow>, Set<String>> {
                    // A Latest or Libraries row also waits for the viewer's display configuration (HOME-08).
                    val configured = configuration.isCompleted
                    val pending = buildSet {
                        if (!resume.isCompleted) add("resume")
                        if (!next.isCompleted) add("nextup")
                        latest.forEach { (id, read) -> if (!configured || !read.isCompleted) add("latest:$id") }
                        if (!configured) add("libraries")
                        sourceReads.forEach { (key, read) -> if (!read.isCompleted) add(key) }
                    }
                    val built = app.pictureshow.core.configuredHome(
                        libraries,
                        resume.answer()?.items.orEmpty(),
                        next.answer()?.items.orEmpty(),
                        latest.mapValues { (_, read) -> read.answer().orEmpty() },
                        if (configured) (configuration.await() as? ClientResult.Success)?.value?.fields else null
                    ).associateBy { it.key }
                    fun standIn(key: String) = HomeRow(key, "", emptyList())
                    val rows = (listOf("resume", "nextup") + latest.keys.map { "latest:$it" } + "libraries").mapNotNull { key ->
                        if (key in pending) standIn(key) else built[key]
                    } + sources.flatMap { source ->
                        if (source.key in pending) listOf(standIn(source.key)) else sourceReads.getValue(source.key).answer().orEmpty()
                    }
                    return rows to pending
                }

                opened.join()
                // A reload that starts while the first load is still filling the page in (a change arriving during a cold
                // start) carries on filling it in rather than holding the missing rows for the slowest read.
                val progressive = state.value.rows.isEmpty() || state.value.settling
                if (progressive) {
                    var out = reads.filterNot { it.isCompleted }
                    while (true) {
                        val (rows, pending) = answered()
                        val shown = app.pictureshow.core.homeRowsSoFar(rows, pending, preferences.preferences, dated(evidence))
                        val current = state.value
                        val committed = current.rows
                        val completed = committed + shown.filter { row -> committed.none { it.key == row.key } }
                        if (completed.size > committed.size) {
                            val rail = rows.firstOrNull { it.library }?.items.takeIf {
                                app.pictureshow.core.isHomeRowVisible("libraries", preferences.preferences)
                            }.orEmpty()
                            mutableState.update { it.copy(rows = completed, loading = false, settling = true, railLibraries = rail) }
                            if (StartupProbe.enabled) StartupProbe.mark("home:rows-so-far n=${completed.size} pending=${pending.size}")
                        }
                        // The last answer shows its rows here too, before HOME-13's library names are read.
                        if (out.isEmpty()) break
                        select<Unit> { out.forEach { read -> read.onAwait { } } }
                        out = out.filterNot { it.isCompleted }
                    }
                }
                reads.forEach { it.await() }
                StartupProbe.mark("home:answered")
                val rows = answered().first
                val unanswered = buildSet {
                    if (resume.await().unreached || next.await().unreached) addAll(listOf("watching", "resume", "nextup"))
                    latest.forEach { (id, read) -> if (read.await().unreached) add("latest:$id") }
                    sourceReads.forEach { (key, read) -> if (read.await().unreached) add(key) }
                    if (views.unreached) state.value.rows.filter { it.library || it.key.startsWith("latest:") }.forEach { add(it.key) }
                }
                val customized =
                    namedLibraries(app.pictureshow.core.customizedHome(rows, preferences.preferences, dated(evidence)), libraries)
                        .keeping(state.value.rows.stillShown(preferences.preferences), unanswered)
                StartupProbe.mark("home:named")
                currentCoroutineContext().ensureActive()
                val failures = listOf(views, resume.await(), next.await()) + latest.values.map { it.await() } +
                    sourceReads.values.map { it.await() }
                val unreachable = catalogUnreachable(failures)
                // HOME-09: a server out of reach keeps what the page showed rather than blanking it.
                val keepRows = unreachable && rows.none { row -> row.items.isNotEmpty() }
                val keepLibraries = unreachable && views is ClientResult.Failure
                val displayedWatching = state.value.rows.firstOrNull { row -> row.key == "watching" }
                val watching = customized.firstOrNull { row -> row.key == "watching" }
                val watchingEnabled = preferences.preferences.mergeWatching &&
                    app.pictureshow.core.isHomeRowVisible("watching", preferences.preferences)
                val held = if (watchingShown &&
                    watchingEnabled &&
                    displayedWatching != null &&
                    watching != displayedWatching &&
                    // A kept row holds fewer cards than the full one.
                    watching?.onlyAddsTo(displayedWatching) != true
                ) {
                    displayedWatching to watching
                } else {
                    null
                }
                if (!keepRows) heldWatching = held
                mutableState.update {
                    val published = if (!progressive || it.rows.none { row -> row.key in visibleRows }) {
                        customized
                    } else {
                        // Keep published placement and visible captions. Full library names can come in on the next read.
                        val settled = customized.associateBy { row -> row.key }
                        it.rows.map { row -> if (row.key in visibleRows) row else settled[row.key] ?: row } +
                            customized.filter { row -> it.rows.none { shown -> shown.key == row.key } }
                    }
                    it.copy(
                        loading = false,
                        settling = false,
                        refreshing = false,
                        rows = when {
                            keepRows -> it.rows.stillShown(preferences.preferences)
                            held != null -> published.toMutableList().apply {
                                val index = indexOfFirst { row -> row.key == "watching" }
                                if (index >= 0) {
                                    set(index, held.first)
                                } else {
                                    add(it.rows.indexOf(held.first).coerceIn(0, size), held.first)
                                }
                            }
                            else -> published
                        },
                        railLibraries = if (keepRows) it.railLibraries else customized.firstOrNull { row -> row.library }?.items,
                        availableRows = if (keepRows) it.availableRows else rows,
                        libraries = if (keepLibraries) it.libraries else libraries,
                        preferences = preferences.preferences,
                        preferencesReady = true,
                        preferenceStatus = preferences.status,
                        preferenceRetryable = preferences.retrySave,
                        error = failures.filterIsInstance<ClientResult.Failure>().firstOrNull()?.error?.message,
                        unreachable = unreachable,
                        kept = it.kept && keepRows
                    )
                }
                var fullest = customized
                if (!unreachable) {
                    sendKeptPlaces()
                    // HOME-32: a show watched again is an ordinary show from then on.
                    val back = app.pictureshow.core.showsWatchedAgain(rows, preferences.preferences, dated(evidence))
                    if (back.isNotEmpty()) session.homePreferences.change(account) { it.copy(putAway = it.putAway - back) }
                    val upcoming = rows.firstOrNull { it.key == "nextup" }?.items.orEmpty()
                    val shownDates = showWatched
                    if (showDates == ShowDates.KEPT) {
                        // A rewatch on another device leaves the next episode, and so the kept date, as it was.
                        showWatched = showWatched + readShowDates(upcoming)
                        showDates = ShowDates.READ
                    }
                    if (next.await() is ClientResult.Success) {
                        session.keepShowWatched(account, showWatched.filterKeys { id -> upcoming.any { it.id == id } })
                    }
                    val fresh = readHomeWatchingEvidence(rows, preferences.preferences) { query ->
                        (session.call(account) { items(account, query) } as? ClientResult.Success)?.value?.items.orEmpty()
                    }
                    if (fresh.series.isNotEmpty() || fresh.history.isNotEmpty() || showWatched != shownDates) {
                        evidence = fresh
                        val refined = app.pictureshow.core.customizedHome(rows, preferences.preferences, dated(fresh))
                        val watching = refined.firstOrNull { it.key == "watching" }
                        val original = customized.firstOrNull { it.key == "watching" }
                        if (watching != null &&
                            original != null &&
                            (watching.items != original.items || watching.captions != original.captions)
                        ) {
                            val names = original.libraryNames.filterKeys { id -> watching.items.any { it.id == id } }
                            val revised = watching.copy(libraryNames = names)
                            currentCoroutineContext().ensureActive()
                            fullest = customized.map { row -> if (row.key == "watching") revised else row }
                            val displayed = state.value.rows.firstOrNull { it.key == "watching" }
                            if (displayed != null) {
                                if (watchingShown) heldWatching = displayed to revised else replaceWatching(displayed, revised)
                            }
                        }
                    }
                    // A Home that is missing its main reads isn't one to open on.
                    if (language == Words.language &&
                        listOf(views, resume.await(), next.await()).none { it is ClientResult.Failure }
                    ) {
                        keep?.keep(
                            account,
                            app.pictureshow.core.keptHome(
                                account,
                                fullest,
                                libraries,
                                customized.firstOrNull { row -> row.library }?.items.orEmpty(),
                                preferences.preferences.landing,
                                evidence,
                                LiveTvOfferCache.get(account.key)
                            )
                        )
                    }
                }
            }
        }
    }
}

data class CatalogGridState(
    val account: Account,
    val parent: MediaItem,
    val items: List<MediaItem> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val sortBy: String = "SortName",
    val descending: Boolean = false,
    val refreshError: String? = null,
    val filters: app.pictureshow.core.LibraryFilters = app.pictureshow.core.LibraryFilters(),
    val list: Boolean = false,
    val wide: Boolean = false,
    val size: app.pictureshow.core.PosterSize = app.pictureshow.core.PosterSize.Medium,
    val preferenceStatus: String? = null,
    /** BROWSE-05: every title's id and server sort name in the grid's order, read for the letter rail under Name sort. */
    val railIds: List<String> = emptyList(),
    val railNames: List<String> = emptyList(),
    /** A title a letter jump loaded through and wants focused once. */
    val jumpTarget: String? = null,
    /** BROWSE-08: a read of this grid has found something; a later sort, filter or failed reload doesn't forget it. */
    val heldAny: Boolean = false
)

/** What the View button changes: pictures or a list, their shape and their size. */
data class LibraryView(
    val list: Boolean = false,
    val wide: Boolean = false,
    val size: app.pictureshow.core.PosterSize = app.pictureshow.core.PosterSize.Medium
)

internal val CatalogGridState.view: LibraryView get() = LibraryView(list, wide, size)

/** BROWSE-05: the rail shows under Name sort while the titles fall under at least two entries. */
internal val CatalogGridState.railLetters: List<String>
    get() = if (railIds.size == railNames.size) {
        app.pictureshow.core.letterJump(railNames, "").available
            .takeIf { app.pictureshow.core.letterRailShown(sortBy, it, railNames.size) }.orEmpty()
    } else {
        emptyList()
    }

/**
 * BROWSE-08: what a library page's grid lists beyond its parent. A tab or a genre page keeps its own saved sort under
 * [preferenceKey]; [genre] narrows the titles without becoming a filter the viewer has to clear.
 */
data class GridScope(
    val preferenceKey: String? = null,
    val genre: String? = null,
    val boxSets: Boolean = false,
    /** BROWSE-12: one row of a collection's page as a page of its own; only these types. */
    val types: List<String> = emptyList()
)

class CatalogGridViewModel(
    val account: Account,
    parent: MediaItem,
    private val session: CatalogSession,
    private val scope: GridScope = GridScope()
) : ViewModel() {
    private val preferenceKey = scope.preferenceKey ?: parent.id

    // Loading from the start: a grid still reading its saved sort isn't an empty one, whose focus goes to Sort.
    private val mutableState = MutableStateFlow(CatalogGridState(account, parent, loading = true))
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var offset = 0
    private var ended = false
    private var generation = 0
    private var railJob: Job? = null
    private var railGeneration = -1
    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()

    // The one letter jump in flight: a newer letter, a sort or a filter replaces it (review of Round 3, finding 4).
    private var jumpJob: Job? = null
    private var shuffleJob: Job? = null
    private val refresher = CatalogCardRefresher(
        viewModelScope,
        account,
        session,
        { state.value.items },
        { users -> mutableState.update { it.copy(items = it.items.withUserData(users)) } },
        { error -> mutableState.update { it.copy(refreshError = error) } }
    )

    init {
        viewModelScope.launch {
            val preferences = session.homePreferences.read(account).preferences.libraries[preferenceKey]
            if (preferences != null && generation == 0) {
                mutableState.update {
                    it.copy(
                        sortBy = preferences.sortBy,
                        descending = preferences.descending,
                        list = preferences.list,
                        wide = preferences.wide,
                        size = preferences.size
                    )
                }
                // A page the grid asked for before the saved sort arrived would have read the names in another order.
                railGeneration = -1
            }
            load()
            loadRail()
        }
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                mutableState.update { it.copy(items = it.items.withUserData(changes.usersAfter(revision))) }
                if (changes.revision != revision) {
                    revision = changes.revision
                    refresher.refresh()
                }
            }
        }
    }

    fun nearEnd(index: Int) {
        if (index >= state.value.items.size - 12 && state.value.error == null) load()
    }

    fun retry() {
        val retryPage = state.value.error != null
        val refreshing = refresher.retry()
        if (retryPage || !refreshing) load()
    }

    /** BROWSE-06: how this library is drawn; it stays that way, here and on the viewer's other devices. */
    fun display(view: LibraryView) {
        mutableState.update { it.copy(list = view.list, wide = view.wide, size = view.size) }
        saveDisplay()
    }

    /** How many titles [filters] would leave; null when the server can't say. */
    suspend fun count(filters: app.pictureshow.core.LibraryFilters): Int? =
        (session.call(account) { items(account, query(state.value.copy(filters = filters), 0, 1)) } as? ClientResult.Success)
            ?.value?.totalRecordCount

    private fun saveDisplay() {
        val display = state.value.let {
            app.pictureshow.core.LibraryDisplay(it.sortBy, it.descending, it.list, it.wide, it.size)
        }
        viewModelScope.launch {
            val saved = session.homePreferences.change(account) { it.copy(libraries = it.libraries + (preferenceKey to display)) }
            mutableState.update { it.copy(preferenceStatus = saved.status) }
        }
    }

    /** Returning to an open grid refreshes loaded cards' watched/unwatched and progress state without leaving it. */
    fun resumed() {
        if (readLifecycle.resumed()) refresher.refresh()
    }

    /** Refreshes loaded cards' user data in place (e.g. when returning to a previously loaded library tab). */
    fun refreshUserData() {
        if (state.value.items.isNotEmpty()) refresher.refresh()
    }

    /** BROWSE-06 / FEEDBACK #103: pick a random playable title in this library or collection under active filters. */
    fun shufflePlay(onReady: (MediaItem) -> Unit, onEmpty: () -> Unit = {}) {
        val playScope = app.pictureshow.core.collectionPlayScope(state.value.parent.type, state.value.parent.collectionType) ?: return
        shuffleJob?.cancel()
        val current = state.value
        shuffleJob = viewModelScope.launch {
            val result = session.call(account) {
                items(
                    account,
                    BrowseQuery(
                        parentId = current.parent.id,
                        includeItemTypes = playScope.includeItemTypes,
                        recursive = playScope.recursive,
                        sortBy = "Random",
                        descending = false,
                        startIndex = 0,
                        limit = 24,
                        filters = if (playScope.filtered) current.filters else app.pictureshow.core.LibraryFilters()
                    )
                )
            }
            val playable = (result as? ClientResult.Success)?.value?.items
                ?.firstOrNull { !it.isFolder && it.locationType != "Virtual" }
            if (playable != null) onReady(playable) else onEmpty()
        }
    }

    fun filter(filters: app.pictureshow.core.LibraryFilters) {
        if (filters == state.value.filters) return
        restart(state.value.sortBy, state.value.descending, filters)
    }

    fun sort(sortBy: String, descending: Boolean) {
        if (sortBy != "Random" && sortBy == state.value.sortBy && descending == state.value.descending) return
        restart(sortBy, descending, state.value.filters)
        saveDisplay()
    }

    private fun restart(sortBy: String, descending: Boolean, filters: app.pictureshow.core.LibraryFilters) {
        generation++
        job?.cancel()
        railJob?.cancel()
        jumpJob?.cancel()
        refresher.cancel()
        offset = 0
        ended = false
        mutableState.update {
            it.copy(
                items = emptyList(),
                total = 0,
                sortBy = sortBy,
                descending = descending,
                filters = filters,
                loading = false,
                error = null,
                refreshError = null,
                railIds = emptyList(),
                railNames = emptyList(),
                jumpTarget = null
            )
        }
        load()
        loadRail()
    }

    private fun query(from: CatalogGridState, startIndex: Int, limit: Int) = BrowseQuery(
        parentId = from.parent.id,
        includeItemTypes = if (scope.types.isNotEmpty()) {
            scope.types.joinToString(",")
        } else if (scope.boxSets) {
            "BoxSet"
        } else {
            when (from.parent.collectionType) {
                "movies" -> "Movie"
                "tvshows" -> "Series"
                "boxsets" -> "BoxSet"
                else -> null
            }
        },
        recursive = scope.boxSets || from.parent.collectionType in listOf("movies", "tvshows", "boxsets"),
        sortBy = from.sortBy,
        descending = from.descending,
        startIndex = startIndex,
        limit = limit,
        filters = if (scope.genre != null && from.filters.genre == null) from.filters.copy(genre = scope.genre) else from.filters
    )

    /**
     * BROWSE-05: one light read of every title's sort name under the grid's own scope, filters and sort, once per sort and
     * filter: from init, a restart, or the first page that lands, whichever comes first.
     */
    private fun loadRail() {
        val before = state.value
        if (before.sortBy != "SortName" || railGeneration == generation) return
        railJob?.cancel()
        railGeneration = generation
        val epoch = generation
        railJob = viewModelScope.launch {
            val result = session.call(account) { sortNames(account, query(before, 0, 0)) }
            if (epoch != generation) return@launch
            if (result !is ClientResult.Success) {
                // A failed read leaves the rail owed: the next page that lands (a Retry, a scroll) asks again (finding 6).
                railGeneration = -1
                return@launch
            }
            val titles = result.value.items
            mutableState.update { current ->
                current.copy(railIds = titles.map(MediaItem::id), railNames = titles.map { it.sortName ?: it.name })
            }
        }
    }

    /**
     * BROWSE-05: the list stays whole. Pages load through the first title filed under [letter] (in the grid's order, either
     * direction), then that title is the jump target. A sort or filter change during the loads drops the jump.
     */
    fun jump(letter: String) {
        val current = state.value
        val index = app.pictureshow.core.letterJump(current.railNames, letter).index
        val target = current.railIds.getOrNull(index) ?: return
        jumpJob?.cancel()
        if (current.items.any { it.id == target }) {
            mutableState.update { it.copy(jumpTarget = target) }
            return
        }
        val epoch = generation
        jumpJob = viewModelScope.launch {
            job?.join()
            var guard = 0
            while (epoch == generation && state.value.items.none { it.id == target } && !ended && guard++ < JUMP_PAGE_CAP) {
                val missing = index - state.value.items.size + 1
                loadPage(limit = (missing + GRID_PAGE).coerceIn(GRID_PAGE, 200))
                job?.join()
                if (state.value.error != null) return@launch
            }
            currentCoroutineContext().ensureActive()
            if (epoch == generation && state.value.items.any { it.id == target }) {
                mutableState.update { it.copy(jumpTarget = target) }
            }
        }
    }

    fun jumpDone() = mutableState.update { it.copy(jumpTarget = null) }

    private fun load() = loadPage(GRID_PAGE)

    private fun loadPage(limit: Int) {
        if (job?.isActive == true || ended) return
        val before = state.value
        val epoch = generation
        val revision = session.changes.value.revision
        val query = query(before, offset, limit)
        mutableState.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            val result = session.call(account) { items(account, query) }
            currentCoroutineContext().ensureActive()
            if (epoch != generation) return@launch
            when (result) {
                is ClientResult.Failure -> mutableState.update { it.copy(loading = false, error = result.error.message) }
                is ClientResult.Success -> if (epoch == generation) {
                    val page = result.value
                    offset += page.items.size
                    ended = offset >= page.totalRecordCount || page.items.isEmpty()
                    mutableState.update { current ->
                        current.copy(
                            loading = false,
                            total = page.totalRecordCount,
                            heldAny = current.heldAny || page.totalRecordCount > 0,
                            items = (current.items + page.items.withUserData(session.changes.value.usersAfter(revision))).distinctBy {
                                it.id
                            }
                        )
                    }
                    if (revision != session.changes.value.revision) refresher.refresh()
                    loadRail()
                }
            }
        }
    }
}

/** A library grid page; a letter jump asks for up to 200 at once. */
private const val GRID_PAGE = 60

/** Most page reads one letter jump makes before it gives up (12,000 titles at 200 a page). */
private const val JUMP_PAGE_CAP = 60

data class CatalogDetailState(
    val account: Account,
    val item: MediaItem? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: String? = null,
    val nextUp: List<MediaItem> = emptyList(),
    val seasons: List<MediaItem> = emptyList(),
    val selectedSeasonId: String? = null,
    val episodes: List<MediaItem> = emptyList(),
    val playbackPending: Boolean = false,
    // The stale-data guard outlives reporting (including exhausted failures) until a fresh read.
    val playbackReportFinished: Boolean = false,
    // Failure category and attempt identity survive StateFlow coalescing a fast loading frame.
    val readFailed: Boolean = false,
    // The failed read never got an answer (no route, refused, timed out): the server is out of reach, not refusing.
    val readUnreachable: Boolean = false,
    // An authoritative read may succeed before the playback report finishes.
    val readSucceeded: Boolean = false,
    val readAttempt: Long = 0,
    // Presentation identity survives a fast optimistic/error round trip coalesced by StateFlow.
    val writeAttempt: Long = 0,
    /** PLAY-17: "Finished. You watched {title} to the end." on the page a completed viewing returned to. */
    val finishedLine: String? = null,
    /** PLAY-10: the language the TV's system captions fill a missing subtitle with; null while they are off (CAT-05a). */
    val captionLanguage: String? = null,
    /**
     * CAT-06b: full reads of the episodes the Season page's header has described, by id, for the file facts an episode
     * list doesn't carry. Decoration only: the list's own entries stay authoritative for watch state.
     */
    val episodeDetails: Map<String, MediaItem> = emptyMap(),
    /** How many times a whole season or show was marked here: the page then names the episode that comes next, afresh. */
    val wholeMarks: Int = 0
) {
    /** The season whose episodes the page shows. */
    val shownSeason: MediaItem?
        get() = seasons.firstOrNull { it.id == selectedSeasonId } ?: item?.takeIf { it.type == "Season" }
}

class CatalogDetailViewModel(
    private val account: Account,
    private val original: MediaItem,
    private val session: CatalogSession,
    /** Whether the TV's system captions are on, read as the player reads it (PLAY-10). */
    private val captionsEnabled: () -> Boolean = { false }
) : ViewModel() {
    private val initialChanges = session.changes.value
    private val completionPresentationBases = mutableMapOf<String, Boolean>()

    /** Keep the raw played value separate so ending an intent can undo an existing projection. */
    private fun MediaItem.withCompletionIntent(intents: Set<String>, authoritative: Boolean = false): MediaItem {
        if (authoritative) completionPresentationBases.remove(id)
        val played = if (id in intents) {
            completionPresentationBases.getOrPut(id) { userData.played }
            app.pictureshow.core.detailCompletionPresentedPlayed(userData.played, true)
        } else {
            completionPresentationBases.remove(id) ?: userData.played
        }
        return copy(userData = userData.copy(played = played))
    }

    private val mutableState = MutableStateFlow(
        CatalogDetailState(
            account,
            item = (
                initialChanges.users[original.id]?.let { original.copy(userData = it) }
                    ?: original.takeUnless {
                        (original.id in initialChanges.pendingPlayback || session.playbackUnresolved(original.id)) &&
                            original.id !in initialChanges.completionIntents
                    }
                )?.withCompletionIntent(initialChanges.completionIntents),
            playbackPending = original.id in initialChanges.pendingPlayback || session.playbackUnresolved(original.id),
            playbackReportFinished = original.id !in initialChanges.pendingPlayback
        )
    )
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var action: Job? = null
    private var seasonJob: Job? = null
    private var episodeDetailJob: Job? = null
    private var seasonGeneration = 0
    private var retryDeadline: Job? = null
    private var parentReadPending = false
    private var lastReadUserData: ItemUserData? = null
    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()

    /** Finishes after this serial happened while this page was open, under the player. */
    private val arrivalFinishSerial = session.finishedSerial()

    private var shuffleJob: Job? = null

    /**
     * CAT-05: Shuffle on a Series page; a random playable episode of the series, handed to [onReady]. When the read fails
     * or finds nothing playable, [onNothing] gets what to tell the viewer (review-f1 #8), instead of the button doing nothing.
     */
    fun shufflePlay(onReady: (MediaItem) -> Unit, onNothing: (String) -> Unit = {}) {
        shuffleJob?.cancel()
        shuffleJob = viewModelScope.launch {
            val result = session.call(account) {
                items(
                    account,
                    BrowseQuery(
                        parentId = original.id,
                        includeItemTypes = "Episode",
                        recursive = true,
                        sortBy = "Random",
                        descending = false,
                        startIndex = 0,
                        limit = 24
                    )
                )
            }
            when (result) {
                is ClientResult.Failure -> onNothing(SHUFFLE_FAILED)
                is ClientResult.Success ->
                    result.value.items
                        .firstOrNull { !it.isFolder && !it.isMissing && it.locationType != "Virtual" }
                        ?.let(onReady)
                        ?: onNothing(SHUFFLE_NOTHING)
            }
        }
    }

    init {
        reload(retainRows = false)
        // CAT-05a: with system captions on, Play fills a missing subtitle in the viewer's language; Detail's chip says so.
        if (captionsEnabled()) {
            viewModelScope.launch {
                val configuration = (session.service as? app.pictureshow.core.UserConfigurationService)?.configuration(account)
                val language = app.pictureshow.core.playback.captionSubtitleLanguage(
                    true,
                    (configuration as? ClientResult.Success)?.value,
                    java.util.Locale.getDefault().toLanguageTag()
                )
                mutableState.update { it.copy(captionLanguage = language) }
            }
        }
        viewModelScope.launch {
            session.finished.collect { finished ->
                val line = finished?.takeIf { it.serial > arrivalFinishSerial && original.id in it.relatedIds }
                    ?.let { app.pictureshow.core.playbackFinishedLine(it.title) }
                mutableState.update { it.copy(finishedLine = line) }
            }
        }
        viewModelScope.launch {
            var revision = initialChanges.revision
            var refreshRevision = initialChanges.refreshRevision
            session.changes.collect { changes ->
                val changed = app.pictureshow.core.catalogRevisionNeedsRefresh(revision, changes.revision)
                val refreshed = changes.refreshRevision != refreshRevision
                // A refresh republishes the whole overlay; an ordinary revision carries only the entries written since
                // this page last looked, so an older overlay entry (say a socket update from before this page's own
                // fresh read) is never applied again over that read.
                val users = when {
                    refreshed -> changes.users
                    changed -> changes.usersAfter(revision)
                    else -> emptyMap()
                }
                revision = changes.revision
                refreshRevision = changes.refreshRevision
                val alreadyConfirmed = app.pictureshow.core.detailHasConfirmedLeafRead(
                    state.value.readSucceeded,
                    app.pictureshow.core.detailReadMatchesAcknowledgement(lastReadUserData, changes.users[original.id]),
                    original.type in CONTAINER_TYPES
                )
                // Refresh discards older local mutations and carries only a just-acknowledged
                // playback completion. Apply that state while loading; the fresh read then wins.
                mutableState.update { state ->
                    state.copy(
                        item = (
                            state.item ?: original.takeIf {
                                it.id in users || it.id in changes.completionIntents || it.id in changes.reported
                            }
                            )?.let { item ->
                            session.displayed(
                                (users[item.id]?.let { item.copy(userData = it) } ?: item)
                                    .withCompletionIntent(changes.completionIntents, authoritative = item.id in users),
                                changes
                            )
                        },
                        episodes = state.episodes.map { item ->
                            session.displayed(
                                (users[item.id]?.let { item.copy(userData = it) } ?: item)
                                    .withCompletionIntent(changes.completionIntents, authoritative = item.id in users),
                                changes
                            )
                        },
                        nextUp = state.nextUp.map { session.displayed(it, changes) },
                        playbackPending = original.id in changes.pendingPlayback ||
                            session.playbackUnresolved(original.id) ||
                            (state.playbackPending && !(refreshed && original.id in changes.users)),
                        playbackReportFinished = original.id !in changes.pendingPlayback,
                        readSucceeded = state.readSucceeded &&
                            !(original.id in changes.pendingPlayback && !state.playbackPending)
                    )
                }
                if (app.pictureshow.core.detailSessionNeedsRead(changed, refreshed, original.type in CONTAINER_TYPES, alreadyConfirmed)) {
                    reload(retainRows = !refreshed && state.value.item != null)
                }
            }
        }
    }

    fun reload() {
        // This belongs to the viewer's request, not to any individual transport job.
        // A post-report refresh must replace stale reads without extending this budget.
        retryDeadline?.cancel()
        retryDeadline = viewModelScope.launch {
            delay(ApiTimeouts.REQUEST_MILLIS)
            retryDeadline = null
            job?.cancel()
            seasonJob?.cancel()
            seasonGeneration++
            parentReadPending = false
            mutableState.update {
                it.copy(
                    loading = false,
                    error = tr("The server took too long to respond. Try again."),
                    readFailed = true,
                    readUnreachable = true,
                    readSucceeded = false
                )
            }
        }
        reload(retainRows = false)
    }

    /** PLAY-17: the finished line is for the return from that viewing, not a later visit to this page. */
    fun leftPage() = session.clearFinished(original.id)

    // Lifecycle reads replace stale work but inherit any viewer-owned Retry deadline.
    fun resumed() {
        // init already started the arrival read. Restarting it at the first RESUMED
        // cancels useful work during navigation; later returns still replace stale data.
        val refresh = readLifecycle.resumed()
        detailTiming("resume", "refresh=$refresh")
        if (refresh) reload(retainRows = false)
    }

    private fun readFinished() {
        retryDeadline?.cancel()
        retryDeadline = null
    }

    private fun readFailure(message: String, unreachable: Boolean = false) {
        if (!parentReadPending) readFinished()
        mutableState.update {
            it.copy(loading = false, error = message, readFailed = true, readUnreachable = unreachable, readSucceeded = false)
        }
    }

    private fun reload(retainRows: Boolean) {
        job?.cancel()
        seasonJob?.cancel()
        seasonGeneration++
        parentReadPending = true
        job = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    loading = !retainRows || retryDeadline != null,
                    error = null,
                    readFailed = false,
                    readUnreachable = false,
                    readSucceeded = false,
                    readAttempt =
                    it.readAttempt + 1
                )
            }
            detailTiming("item-start")
            val result = session.readItem(account, original.id) { item ->
                // Presentation intent is not evidence that an older wire read matched the ACK.
                lastReadUserData = item.userData
                if (item.type != "Series") parentReadPending = false
                // A full leaf read can acknowledge completion immediately. Containers
                // still require their episode and Next up reads before becoming ready.
                if (!app.pictureshow.core.detailReadRequiresDependents(item.type)) playbackRead()
                mutableState.update {
                    it.copy(
                        item = session.displayed(item.withCompletionIntent(session.changes.value.completionIntents, authoritative = true))
                    )
                }
            }
            detailTiming("item-end", "success=${result is ClientResult.Success}")
            // A canceled RESUMED request must not overwrite the post-report refresh, even when
            // its transport finishes cancellation in a non-cancellable cleanup block.
            currentCoroutineContext().ensureActive()
            when (result) {
                is ClientResult.Failure -> {
                    parentReadPending = false
                    playbackReadFailed()
                    readFailure(result.error.message, result.error.kind == app.pictureshow.core.ErrorKind.NETWORK)
                }
                is ClientResult.Success -> {
                    val item = result.value
                    if (item.type == "Series") {
                        detailTiming("next-start")
                        val next = session.call(account) { nextUp(account, item.id) }
                        detailTiming("next-end", "success=${next is ClientResult.Success}")
                        currentCoroutineContext().ensureActive()
                        detailTiming("seasons-start")
                        val seasons = session.call(account) { seasons(account, item.id) }
                        detailTiming("seasons-end", "success=${seasons is ClientResult.Success}")
                        currentCoroutineContext().ensureActive()
                        parentReadPending = false
                        mutableState.update {
                            it.copy(
                                nextUp = (next as? ClientResult.Success)?.value?.items.orEmpty().map(session::displayed),
                                seasons = (seasons as? ClientResult.Success)?.value?.items.orEmpty(),
                                error = listOf(next, seasons).filterIsInstance<ClientResult.Failure>().firstOrNull()?.error?.message,
                                readFailed = listOf(next, seasons).any { result -> result is ClientResult.Failure }
                            )
                        }
                        // A show opens on the season the viewer is in, the one its next episode belongs to.
                        val selected = state.value.seasons.firstOrNull { it.id == state.value.selectedSeasonId }
                            ?: state.value.seasons.firstOrNull { it.id == state.value.nextUp.firstOrNull()?.seasonId }
                            // Specials come first or last; a show nobody is in the middle of starts at its first numbered season.
                            ?: state.value.seasons.firstOrNull { (it.indexNumber ?: 0) > 0 }
                            ?: state.value.seasons.firstOrNull()
                        if (selected !=
                            null
                        ) {
                            loadSeason(selected, preserveError = true, retainRows = retainRows)
                        } else {
                            mutableState.update { it.copy(loading = false) }
                            if (state.value.error == null) playbackRead() else readFinished()
                        }
                    } else if (item.type == "Season") {
                        // CAT-06b: the series' other seasons, for the tabs. Optional: without them the page is the season.
                        val siblings = item.seriesId?.let { seriesId ->
                            (session.call(account) { seasons(account, seriesId) } as? ClientResult.Success)?.value?.items
                        }.orEmpty()
                        currentCoroutineContext().ensureActive()
                        // Where the viewer is in the show, which the page opens on. Optional too.
                        val next = item.seriesId?.let { seriesId ->
                            (session.call(account) { nextUp(account, seriesId) } as? ClientResult.Success)?.value?.items
                        }.orEmpty()
                        currentCoroutineContext().ensureActive()
                        mutableState.update { it.copy(nextUp = next.map(session::displayed)) }
                        mutableState.update { it.copy(seasons = siblings.takeIf { list -> list.any { s -> s.id == item.id } }.orEmpty()) }
                        val shown = state.value.seasons.firstOrNull { it.id == state.value.selectedSeasonId } ?: item
                        loadSeason(shown, preserveError = false, retainRows = retainRows)
                    } else {
                        mutableState.update { it.copy(loading = false) }
                    }
                }
            }
        }
    }

    fun season(season: MediaItem) = loadSeason(season, preserveError = false)

    /**
     * CAT-06b: the Season page's header describes the episode in focus (or the one Play would start) with its file facts,
     * which only a full read carries. One read at a time, each episode once per page.
     */
    fun episodeShown(episode: MediaItem) {
        if (episode.id in state.value.episodeDetails || episode.isMissing) return
        episodeDetailJob?.cancel()
        episodeDetailJob = viewModelScope.launch {
            val result = session.call(account) { item(account, episode.id) }
            if (result is ClientResult.Success) {
                mutableState.update { it.copy(episodeDetails = it.episodeDetails + (episode.id to result.value)) }
            }
        }
    }

    private fun loadSeason(season: MediaItem, preserveError: Boolean, retainRows: Boolean = false) {
        seasonJob?.cancel()
        val generation = ++seasonGeneration
        mutableState.update {
            it.copy(
                selectedSeasonId = season.id,
                // The same season's episodes stay on screen while they are read again (a return from the player
                // reloads them); the fresh list replaces them whole. Another season starts empty.
                episodes = if (it.selectedSeasonId == season.id) it.episodes else emptyList(),
                loading = !retainRows || retryDeadline != null,
                error = if (preserveError) it.error else null,
                readSucceeded = false
            )
        }
        seasonJob = viewModelScope.launch {
            val seriesId = if (original.type == "Series") original.id else season.seriesId
            if (seriesId == null) {
                readFailure(tr("This season has no series information."))
                return@launch
            }
            detailTiming("episodes-start")
            val result = session.call(account) { episodes(account, seriesId, season.id) }
            detailTiming("episodes-end", "success=${result is ClientResult.Success}")
            if (generation != seasonGeneration) return@launch
            when (result) {
                is ClientResult.Failure -> readFailure(result.error.message)
                is ClientResult.Success -> {
                    result.value.items.forEach { session.playbackRead(it.id) }
                    val episodes = result.value.items.map {
                        session.displayed(it.withCompletionIntent(session.changes.value.completionIntents, authoritative = true))
                    }
                    mutableState.update { it.copy(loading = parentReadPending, episodes = episodes) }
                    // A viewer selection may finish before the Series header/Next up reads.
                    // Only the complete authoritative page can settle Retry and release guards.
                    if (!parentReadPending) {
                        if (state.value.error == null) playbackRead() else readFinished()
                    }
                }
            }
        }
    }

    /** A read that fails after a viewing still ends the wait; see [CatalogSession.playbackReadFailed]. */
    private fun playbackReadFailed() {
        session.playbackReadFailed(original.id)
        mutableState.update {
            it.copy(
                item = it.item?.let(session::displayed),
                playbackPending = original.id in session.changes.value.pendingPlayback
            )
        }
    }

    private fun playbackRead() {
        detailTiming("read-settled")
        readFinished()
        session.playbackRead(original.id)
        mutableState.update {
            it.copy(playbackPending = original.id in session.changes.value.pendingPlayback, readFailed = false, readSucceeded = true)
        }
    }

    fun playedRequested() = session.playedChoice(original.id)
    fun played() = mutate(true)
    fun favorite() = mutate(false)

    /**
     * CAT-06b: a Season page's buttons change the [episode] the page names; the season itself is marked from its More menu
     * ([played], [favorite]). The list's own copy says what the change starts from, so a second press undoes the first.
     */
    fun episode(episode: MediaItem, watched: Boolean) {
        if (action?.isActive == true || state.value.loading || state.value.playbackPending) return
        val old = state.value.episodes.firstOrNull { it.id == episode.id }?.userData ?: return
        // The viewer's own mark outlasts a viewing of this episode that is still being reported.
        if (watched) session.playedChoice(episode.id)
        val optimistic = if (watched) old.copy(played = !old.played) else old.copy(isFavorite = !old.isFavorite)
        fun withEpisode(episodes: List<MediaItem>, data: ItemUserData) =
            episodes.map { if (it.id == episode.id) it.copy(userData = data) else it }
        mutableState.update {
            it.copy(episodes = withEpisode(it.episodes, optimistic), busy = true, error = null, writeAttempt = it.writeAttempt + 1)
        }
        action = viewModelScope.launch {
            val result = session.call(account) {
                if (watched) played(account, episode.id, !old.played, markedNow()) else favorite(account, episode.id, !old.isFavorite)
            }
            when (result) {
                is ClientResult.Failure -> mutableState.update {
                    it.copy(episodes = withEpisode(it.episodes, old), busy = false, error = result.error.message)
                }
                is ClientResult.Success -> {
                    mutableState.update { it.copy(episodes = withEpisode(it.episodes, result.value), busy = false) }
                    session.changed(episode.copy(userData = result.value), placeStands = !watched)
                }
            }
        }
    }

    private fun mutate(watched: Boolean) {
        if (action?.isActive == true || state.value.loading || state.value.playbackPending) return
        val page = state.value.item ?: return
        // CAT-06b: a Season page showing a sibling from its tabs marks that sibling, not the season it opened on.
        val item = state.value.seasons.firstOrNull { page.type == "Season" && it.id == state.value.selectedSeasonId && it.id != page.id }
            ?.let { sibling -> return mutateSibling(sibling, watched) }
            ?: page
        if (watched && item.isEmptyContainer) return
        val old = item.userData
        val optimistic = if (watched) old.copy(played = !old.played) else old.copy(isFavorite = !old.isFavorite)
        mutableState.update {
            it.copy(item = item.copy(userData = optimistic), busy = true, error = null, writeAttempt = it.writeAttempt + 1)
        }
        action = viewModelScope.launch {
            val result = session.call(account) {
                if (watched) played(account, item.id, !old.played, markedNow()) else favorite(account, item.id, !old.isFavorite)
            }
            when (result) {
                is ClientResult.Failure -> mutableState.update { it.copy(item = item, busy = false, error = result.error.message) }
                is ClientResult.Success -> {
                    val updated = item.copy(userData = result.value)
                    mutableState.update { it.copy(item = updated, busy = false) }
                    session.changed(updated, placeStands = !watched)
                    // Marking a whole show changes the marks of the episodes on its page too.
                    if (watched && updated.type == "Series") {
                        state.value.shownSeason?.let { shown -> loadSeason(shown, preserveError = true, retainRows = true) }
                    }
                    if (watched && updated.type in setOf("Series", "Season")) wholeMarked(updated.seriesId ?: updated.id)
                }
            }
        }
    }

    /** CAT-06b: a show's page marks one of its seasons, from its More menu. */
    fun season(season: MediaItem, watched: Boolean) {
        if (action?.isActive == true || state.value.loading || state.value.playbackPending) return
        if (watched && season.isEmptyContainer) return
        mutateSibling(season, watched)
    }

    private fun mutateSibling(sibling: MediaItem, watched: Boolean) {
        val old = sibling.userData
        val optimistic = if (watched) old.copy(played = !old.played) else old.copy(isFavorite = !old.isFavorite)
        fun withSibling(seasons: List<MediaItem>, data: ItemUserData) =
            seasons.map { if (it.id == sibling.id) it.copy(userData = data) else it }
        mutableState.update {
            it.copy(seasons = withSibling(it.seasons, optimistic), busy = true, error = null, writeAttempt = it.writeAttempt + 1)
        }
        action = viewModelScope.launch {
            val result = session.call(account) {
                if (watched) played(account, sibling.id, !old.played, markedNow()) else favorite(account, sibling.id, !old.isFavorite)
            }
            when (result) {
                is ClientResult.Failure -> mutableState.update {
                    it.copy(seasons = withSibling(it.seasons, old), busy = false, error = result.error.message)
                }
                is ClientResult.Success -> {
                    mutableState.update { it.copy(seasons = withSibling(it.seasons, result.value), busy = false) }
                    session.changed(sibling.copy(userData = result.value), placeStands = !watched)
                    // Marking a whole season changes its episodes' marks too.
                    if (watched) {
                        state.value.seasons.firstOrNull { it.id == sibling.id }?.let(::season)
                        wholeMarked(sibling.seriesId ?: original.id)
                    }
                }
            }
        }
    }

    /** What the show plays next is another episode now; the page names it once the server has said which. */
    private fun wholeMarked(seriesId: String) {
        viewModelScope.launch {
            val next = (session.call(account) { nextUp(account, seriesId) } as? ClientResult.Success)?.value?.items
            mutableState.update { it.copy(nextUp = next?.map(session::displayed) ?: it.nextUp, wholeMarks = it.wholeMarks + 1) }
        }
    }
}

internal val SHUFFLE_NOTHING get() = tr("No episodes of this show are ready to play.")
internal val SHUFFLE_FAILED get() = tr("Couldn't reach the server to shuffle. Try again.")
