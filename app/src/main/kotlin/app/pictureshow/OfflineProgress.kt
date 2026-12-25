/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.offline.OfflineConflict
import app.pictureshow.core.offline.OfflineOutboxEntry
import app.pictureshow.core.offline.OfflineOutboxEvent
import app.pictureshow.core.offline.OfflineOutboxResult
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.OfflineUserDataWrite
import app.pictureshow.core.offline.offlineResumeTicks
import app.pictureshow.core.offline.reduceOfflineOutbox
import java.io.File
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class OfflineProgressFile(
    val sequence: Long = 0,
    val lastKnown: Map<String, OfflineUserData> = emptyMap(),
    val outbox: Map<String, OfflineOutboxEntry> = emptyMap()
)

/** What the sync needs from the server, narrow so tests can answer with exact states. */
internal interface OfflineProgressRemote {
    suspend fun sameViewer(account: Account): Boolean
    suspend fun read(account: Account, itemId: String): OfflineUserData

    /** The HTTP status, or null when the answer never arrived. */
    suspend fun write(account: Account, itemId: String, write: OfflineUserDataWrite): Int?
}

internal class OfflineApiProgressRemote(private val api: OfflineApi) : OfflineProgressRemote {
    override suspend fun sameViewer(account: Account) = api.sameViewer(account)
    override suspend fun read(account: Account, itemId: String) = api.userData(account, itemId)
    override suspend fun write(account: Account, itemId: String, write: OfflineUserDataWrite): Int? = try {
        api.writeUserData(account, itemId, write)
        200
    } catch (e: OfflineApiException) {
        e.status
    } catch (e: IOException) {
        null
    }
}

internal enum class OfflineSettleResult { Settled, Conflict, Failed }

/** An hour of reports that got no answer. */
private const val KEPT_SENT_PLACES = 360

/** One viewer's durable outbox (OFF-07, OFF-08): writes commit to disk before anything touches the server. */
internal class OfflineProgressStore(private val file: File, account: Account, private val now: () -> Instant = Clock.System::now) {
    /** The newest credentials the app has for this viewer: a re-sign-in replaces the token this store was made with. */
    @Volatile
    var account: Account = account

    /** The viewer signed out. A player still open must not put their history back on disk. */
    @Volatile
    private var retired = false

    fun retire() {
        retired = true
    }

    /** The record in memory and on disk. Never held while the server is asked, so keeping a place waits for nobody. */
    private val mutex = Mutex()

    /** One sync at a time. */
    private val syncing = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableConflicts = MutableStateFlow(emptyMap<String, OfflineConflict>())
    private var cached: OfflineProgressFile? = null

    /** Items where the server's progress was kept. */
    val conflicts: StateFlow<Map<String, OfflineConflict>> = mutableConflicts

    private fun load(): OfflineProgressFile = cached ?: run {
        val loaded = runCatching { json.decodeFromString<OfflineProgressFile>(file.readText()) }.getOrDefault(OfflineProgressFile())
        // A crash mid-write resolves through a read first; the reducer decides.
        val restarted = loaded.copy(
            outbox = loaded.outbox.mapValues { (_, entry) ->
                reduceOfflineOutbox(entry, OfflineOutboxEvent("process-restart")).entry ?: entry
            }
        )
        cached = restarted
        publish(restarted)
        restarted
    }

    private fun save(value: OfflineProgressFile) {
        cached = value
        publish(value)
        if (retired) return
        // A full disk: this device keeps it in memory and tries again at the next save. A viewer mid-film never sees this.
        try {
            file.writeAtomically(json.encodeToString(OfflineProgressFile.serializer(), value))
        } catch (e: IOException) {
            android.util.Log.w("PictureshowOffline", "Progress not saved: ${e.javaClass.simpleName}")
        } catch (e: IllegalStateException) {
            android.util.Log.w("PictureshowOffline", "Progress not saved: ${e.javaClass.simpleName}")
        }
    }

    private fun publish(value: OfflineProgressFile) {
        mutableConflicts.value = value.outbox.mapNotNull { (id, entry) -> entry.conflict?.let { id to it } }.toMap()
    }

    /** A viewing resumes from what this device last saw. */
    suspend fun resumeTicks(itemId: String): Long = mutex.withLock {
        val saved = load()
        offlineResumeTicks(saved.outbox[itemId], saved.lastKnown[itemId])
    }

    /** [resumeTicks] for a list of downloads at once. */
    suspend fun resumeTicks(itemIds: List<String>): Map<String, Long> = mutex.withLock {
        val saved = load()
        itemIds.associateWith { offlineResumeTicks(saved.outbox[it], saved.lastKnown[it]) }
    }

    /** The outbox record and last-known server data for [itemId], for a title's own page to work out where its local Play starts. */
    suspend fun place(itemId: String): Pair<OfflineOutboxEntry?, OfflineUserData?> = mutex.withLock {
        val saved = load()
        saved.outbox[itemId] to saved.lastKnown[itemId]
    }

    suspend fun watched(itemIds: List<String>): Set<String> = mutex.withLock {
        val saved = load()
        itemIds.filter { id -> saved.outbox[id]?.played ?: saved.lastKnown[id]?.played ?: false }.toSet()
    }

    suspend fun remember(itemId: String, data: OfflineUserData) = mutex.withLock {
        val saved = load()
        save(saved.copy(lastKnown = saved.lastKnown + (itemId to data)))
    }

    suspend fun newSequence(): Long = mutex.withLock {
        val saved = load()
        val next = saved.sequence + 1
        save(saved.copy(sequence = next))
        next
    }

    suspend fun viewing(itemId: String, sequence: Long, positionTicks: Long) = apply(itemId, "viewing", positionTicks, sequence)

    suspend fun completed(itemId: String, sequence: Long) = apply(itemId, "completed", null, sequence)

    private suspend fun apply(itemId: String, op: String, positionTicks: Long?, sequence: Long) = mutex.withLock {
        val saved = load()
        val base = saved.lastKnown[itemId] ?: OfflineUserData()
        val result = reduceOfflineOutbox(
            saved.outbox[itemId],
            OfflineOutboxEvent(
                op,
                server = account.server.id,
                viewer = account.user.id,
                itemId = itemId,
                positionTicks = positionTicks,
                sequence = sequence,
                base = base,
                // Whole milliseconds: what the server keeps and gives back unchanged.
                watchedAt = Instant.fromEpochMilliseconds(now().toEpochMilliseconds()).toString()
            )
        )
        if (result.ignored == null) save(saved.copy(outbox = saved.outbox.withEntry(itemId, result.entry)))
    }

    /** What the server holds now that an online viewing here stopped. */
    suspend fun onlineViewingEnded(itemId: String, data: OfflineUserData) = mutex.withLock {
        val saved = load()
        val result = reduceOfflineOutbox(saved.outbox[itemId], OfflineOutboxEvent("online-viewing", current = data))
        save(
            saved.copy(
                lastKnown = saved.lastKnown + (itemId to data),
                outbox = if (result.ignored == null) saved.outbox.withEntry(itemId, result.entry) else saved.outbox
            )
        )
    }

    /** The place of a stop kept here that the server hasn't taken, or null. */
    suspend fun unsentTicks(itemId: String): Long? = mutex.withLock {
        load().outbox[itemId]?.takeIf { it.phase != "conflict" && it.phase != "synced" }
            ?.let { if (it.played == true) 0 else it.positionTicks }
    }

    /** Whether any place here is still owed to the server. */
    suspend fun unsent(): Boolean = mutex.withLock { load().outbox.values.any { it.phase != "conflict" && it.phase != "synced" } }

    /**
     * PLAY-62: where an online viewing is, for a server that hasn't taken it. [held] is what the server took last from this
     * viewing; null when it took nothing, and then an older record's own base still says what the server has. [sent] are places it
     * was told since without an answer.
     */
    suspend fun keepPlace(
        itemId: String,
        held: OfflineUserData?,
        before: OfflineUserData,
        stop: app.pictureshow.core.ReportedStop,
        sent: List<Long> = emptyList(),
        viewing: Long? = null
    ): Boolean = mutex.withLock {
        if (!newest(itemId, viewing)) return@withLock false
        val saved = load()
        val previous = saved.outbox[itemId]
        val older = previous?.takeIf { held == null && it.phase != "conflict" && it.phase != "synced" }
        val base = held ?: older?.base ?: before
        val sequence = saved.sequence + 1
        val entry = reduceOfflineOutbox(
            null,
            OfflineOutboxEvent(
                if (stop.ended) "completed" else "viewing",
                server = account.server.id,
                viewer = account.user.id,
                itemId = itemId,
                positionTicks = stop.positionTicks,
                sequence = sequence,
                base = base,
                watchedAt = Instant.fromEpochMilliseconds(now().toEpochMilliseconds()).toString()
            )
        ).entry
        // A sync may be sending the older place right now: what it carries stays known as this device's own.
        val sending = previous?.takeIf { it.phase == "writing" }
        val kept = entry?.copy(
            phase = sending?.phase ?: entry.phase,
            writing = sending?.writing ?: older?.writing,
            sent = (older?.sent.orEmpty() + sent).distinct().takeLast(KEPT_SENT_PLACES)
        )
        save(
            saved.copy(
                sequence = sequence,
                lastKnown = saved.lastKnown + (itemId to base),
                outbox = saved.outbox.withEntry(itemId, kept)
            )
        )
        true
    }

    private val viewings = mutableMapOf<String, Long>()

    /** A slow answer to an earlier viewing says nothing about the record of a later one. */
    private fun newest(itemId: String, viewing: Long?): Boolean {
        if (viewing == null) return true
        if (viewing < (viewings[itemId] ?: 0)) return false
        viewings[itemId] = viewing
        return true
    }

    /** OFF-08: a playback began here and the server took it. [data] is what it says now, dated by that start. */
    suspend fun started(itemId: String, data: OfflineUserData) = mutex.withLock {
        val saved = load()
        val entry = saved.outbox[itemId]
        val result = reduceOfflineOutbox(entry, OfflineOutboxEvent("started", current = data))
        val known = saved.lastKnown[itemId]?.takeIf { it.played || !data.played }
        if (known == null && result.entry == entry) return@withLock
        save(
            saved.copy(
                lastKnown = if (known == null) {
                    saved.lastKnown
                } else {
                    saved.lastKnown + (itemId to known.copy(lastPlayedDate = data.lastPlayedDate))
                },
                outbox = saved.outbox.withEntry(itemId, result.entry)
            )
        )
    }

    /** A later viewing online has told the server where it stopped, which is newer than anything kept here. */
    /** False when a later viewing has the record now. */
    suspend fun forget(itemId: String, viewing: Long? = null): Boolean = mutex.withLock {
        if (!newest(itemId, viewing)) return@withLock false
        if (itemId in load().outbox) persist(itemId, null)
        true
    }

    suspend fun dismissConflict(itemId: String) = mutex.withLock {
        val saved = load()
        val entry = saved.outbox[itemId] ?: return@withLock
        val result = reduceOfflineOutbox(entry, OfflineOutboxEvent("dismiss-conflict"))
        save(saved.copy(outbox = saved.outbox.withEntry(itemId, result.entry)))
    }

    private suspend fun entry(itemId: String): OfflineOutboxEntry? = mutex.withLock { load().outbox[itemId] }

    /**
     * Same viewer first, then read before every write. A failure leaves the record to try again later; a crash during a
     * write is read first by the reducer, so an unknown outcome can't bump PlayCount.
     */
    suspend fun sync(remote: OfflineProgressRemote): Boolean = syncing.withLock {
        val dirty = mutex.withLock { load().outbox.filterValues { it.phase != "conflict" && it.phase != "synced" }.keys }
        if (dirty.isEmpty()) return@withLock true
        val same = try {
            remote.sameViewer(account)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock false
        }
        if (!same || retired) return@withLock false
        var clean = true
        dirty.forEach { itemId ->
            try {
                syncOne(remote, itemId)
            } catch (e: IOException) {
                clean = false
            }
        }
        clean
    }

    /**
     * One item's progress, now, for a viewer waiting on it. Unlike a background sync this answers what happened; a Failed record stays in the
     * outbox for later, and a write whose answer never came is read first by the reducer as always.
     */
    suspend fun settle(itemId: String, remote: OfflineProgressRemote): OfflineSettleResult = syncing.withLock {
        val start = entry(itemId)?.takeIf { it.phase != "synced" } ?: return@withLock OfflineSettleResult.Settled
        if (start.phase == "conflict") return@withLock OfflineSettleResult.Conflict
        if (retired) return@withLock OfflineSettleResult.Failed
        try {
            if (!remote.sameViewer(account)) return@withLock OfflineSettleResult.Failed
            syncOne(remote, itemId)
        } catch (e: IOException) {
            return@withLock OfflineSettleResult.Failed
        } catch (e: IllegalArgumentException) {
            return@withLock OfflineSettleResult.Failed
        }
        val after = entry(itemId)
        when {
            after == null || after.phase == "synced" -> OfflineSettleResult.Settled
            after.phase == "conflict" -> OfflineSettleResult.Conflict
            else -> OfflineSettleResult.Failed
        }
    }

    /** The record as it is now, which a viewing may have moved on during the request, goes through the reducer and to disk. */
    private suspend fun advance(itemId: String, event: OfflineOutboxEvent, learned: OfflineUserData? = null): OfflineOutboxResult? =
        mutex.withLock {
            val saved = load()
            val entry = saved.outbox[itemId] ?: return@withLock null
            if (learned != null) cached = saved.copy(lastKnown = saved.lastKnown + (itemId to learned))
            reduceOfflineOutbox(entry, event).also { if (it.ignored == null && it.entry != entry) persist(itemId, it.entry) }
        }

    private suspend fun syncOne(remote: OfflineProgressRemote, itemId: String) {
        var step = advance(itemId, OfflineOutboxEvent("reconnect", server = account.server.id, viewer = account.user.id)) ?: return
        // Bounded: read, write, read back, and one reconcile if the answer was lost.
        repeat(6) {
            if (step.ignored != null) return
            // A sign-out while this viewer's progress was in flight: no further request goes out with their credentials.
            if (retired) throw IOException("Viewer signed out")
            step = when (step.effect) {
                "read" -> {
                    val current = remote.read(account, itemId)
                    advance(itemId, OfflineOutboxEvent("server-state", current = current), current)
                }
                "write" -> {
                    // On disk before the request leaves ([advance]): a kill between the two is an ambiguous write, read first.
                    val status = remote.write(account, itemId, requireNotNull(step.write))
                    if (status == null || status !in 200..299) throw IOException("Write unconfirmed")
                    advance(itemId, OfflineOutboxEvent("write-result", status = status))
                }
                "readback" -> {
                    val current = remote.read(account, itemId)
                    advance(itemId, OfflineOutboxEvent("readback", current = current), current)
                }
                else -> return
            } ?: return
        }
    }

    private fun persist(itemId: String, entry: OfflineOutboxEntry?) {
        val saved = load()
        save(saved.copy(outbox = saved.outbox.withEntry(itemId, entry)))
    }

    private fun Map<String, OfflineOutboxEntry>.withEntry(itemId: String, entry: OfflineOutboxEntry?) =
        if (entry == null) this - itemId else this + (itemId to entry)
}

/** What a viewer hears after leaving a local viewing (P-11): progress reached the server, or it's kept here until the server is back. */
internal const val OFFLINE_PROGRESS_KEPT = "Progress saved on this phone. It syncs when your server is back."

/**
 * A local viewing's last word, sent now when the server answers. Calls for one item run in order and only the newest reports: a viewing
 * that ends writes its stop and then its completion, and the viewer should hear one result, for the completion. [settle] is
 * [OfflineProgressStore.settle] bounded by a deadline, or Failed at once with no network.
 */
internal class OfflineViewingSettler(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val settle: suspend (Account, String) -> OfflineSettleResult
) {
    private val latest = mutableMapOf<String, kotlinx.coroutines.Job>()
    private val revisions = MutableStateFlow(0L)

    /** Bumps after every settle, whatever it found, so a page showing a local place reads it again. */
    val revision: StateFlow<Long> = revisions

    fun ended(account: Account, itemId: String, onResult: (OfflineSettleResult) -> Unit) {
        val key = "${account.key}|$itemId"
        synchronized(latest) {
            val previous = latest[key]
            lateinit var job: kotlinx.coroutines.Job
            job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                previous?.join()
                val result = settle(account, itemId)
                revisions.value = revisions.value + 1
                val newest = synchronized(latest) { (latest[key] === job).also { if (it) latest.remove(key) } }
                if (newest) onResult(result)
            }
            latest[key] = job
            job.start()
        }
    }
}
