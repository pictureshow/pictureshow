/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cast.CastLocalMoment
import app.pictureshow.core.cast.CastLocalOutput
import app.pictureshow.core.cast.CastLocalStart
import app.pictureshow.core.cast.CastPlayItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.MS_TO_TICKS
import app.pictureshow.core.control.CastViewedItem
import app.pictureshow.core.control.QueueEntry
import app.pictureshow.core.control.QueueEvent
import app.pictureshow.core.control.QueueState
import app.pictureshow.core.control.QueueStoreEvent
import app.pictureshow.core.control.QueueStoreState
import app.pictureshow.core.control.reduceQueue
import app.pictureshow.core.control.reduceQueueStore
import app.pictureshow.core.music.MUSIC_QUEUE_LIMIT
import app.pictureshow.core.music.MUSIC_UNREACHABLE_TEXT
import app.pictureshow.core.music.MusicOutput
import app.pictureshow.core.music.MusicPlayRequest
import app.pictureshow.core.music.MusicReportEffect
import app.pictureshow.core.music.MusicReportEvent
import app.pictureshow.core.music.MusicReportState
import app.pictureshow.core.music.MusicRequest
import app.pictureshow.core.music.MusicSessionEvent
import app.pictureshow.core.music.MusicSessionState
import app.pictureshow.core.music.musicBitrateCeiling
import app.pictureshow.core.music.musicByHandWaiting
import app.pictureshow.core.music.musicDeviceProfile
import app.pictureshow.core.music.musicEntries
import app.pictureshow.core.music.musicIdBatches
import app.pictureshow.core.music.musicOutputFacts
import app.pictureshow.core.music.musicOutputRepeats
import app.pictureshow.core.music.musicPermutation
import app.pictureshow.core.music.musicPlayDecision
import app.pictureshow.core.music.musicUnreachable
import app.pictureshow.core.music.musicUpcoming
import app.pictureshow.core.music.musicWindow
import app.pictureshow.core.music.planWindow
import app.pictureshow.core.music.reduceMusicReport
import app.pictureshow.core.music.reduceMusicSession
import app.pictureshow.core.playback.AudioCodec
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackPreferences
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import app.pictureshow.core.playback.Ticks
import app.pictureshow.core.sync.SyncRequest
import app.pictureshow.core.sync.millisecondsToSyncTicks
import app.pictureshow.core.sync.syncEnqueue
import app.pictureshow.core.sync.syncMove
import app.pictureshow.core.sync.syncNewQueue
import app.pictureshow.core.sync.syncRemove
import app.pictureshow.core.sync.syncRepeat
import app.pictureshow.core.sync.syncSelect
import app.pictureshow.core.sync.syncShuffle
import app.pictureshow.core.sync.syncSourceEligible
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import com.google.common.util.concurrent.ListenableFuture
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A row of what the listener sees: the entry's identity and what to show for it. */
internal data class MusicRow(val entry: String, val track: MusicTrack)

/** What Clear took: [coming] of it was still to play. With the queue as it stood: its playing order, what played, the list's own order. */
internal data class MusicCleared(
    internal val entries: List<QueueEntry>,
    internal val automatic: List<QueueEntry>,
    internal val coming: List<String>,
    internal val order: List<String>,
    internal val current: String?,
    internal val list: List<String>
)

/** After these the queue is another one, or in another order, and a removed song has no place to go back to. */
private val REMOVAL_ENDS = setOf("play-now", "clear-upcoming", "clear-all", "shuffle", "unshuffle")

/** A choice only the listener can make before a play replaces something. */
internal data class MusicPrompt(val kind: String, val play: MusicPlay, val destination: String? = null)

internal data class MusicPlay(
    /** The account these tracks were read for. A play that outlives its account is dropped, not put in the next one's queue. */
    val owner: String,
    val tracks: List<MusicTrack>,
    val start: Int?,
    val context: String?,
    val contextName: String?,
    val shuffle: Boolean
)

/** A song taken out of Up next: where it stood in the order, and which entry it followed there and in the list. */
internal data class MusicRemoved(
    val row: MusicRow,
    internal val entry: QueueEntry,
    internal val order: Int,
    internal val follows: String?,
    internal val after: String?,
    internal val automatic: Boolean
) {
    /** Where in Up next, as it is now, the song would go back. */
    fun place(ui: MusicUi): Int {
        val followed = ui.upNext.indexOfFirst { it.entry == follows }
        val now = ui.queue?.let { it.order.indexOf(it.current) } ?: -1
        return when {
            ui.queue?.current == follows -> 0
            followed >= 0 -> followed + 1
            else -> (order - now - 1).coerceIn(0, ui.upNext.size)
        }
    }
}

internal data class MusicUi(
    val account: Account? = null,
    val queue: QueueState? = null,
    val context: String? = null,
    val contextName: String? = null,
    val tracks: Map<String, MusicTrack> = emptyMap(),
    /** Audio is coming out, or is meant to be. False when restored or stopped: the queue is here, ready to play. */
    val outputActive: Boolean = false,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val output: MusicOutput? = null,
    val message: String? = null,
    val prompt: MusicPrompt? = null,
    val canRetrySave: Boolean = false,
    /** The viewer took this queue off Home (MUS-14). It stays under Music, and the next play clears this. */
    val putAway: Boolean = false,
    /** The last song taken out of Up next here, for as long as it can be put back. */
    val removed: MusicRemoved? = null,
    /** What Clear took, while it can still be put back. At most one of the two is set. */
    val cleared: MusicCleared? = null
) {
    val current: MusicRow? get() = queue?.current?.let(::row)
    val paused: Boolean get() = !isPlaying

    /** Playing or about to be, while a song still loads: the button then stops it. [isPlaying] is only true once there is sound. */
    val sounding: Boolean get() = outputActive && queue?.paused == false
    val upNext: List<MusicRow> get() = queue?.let { musicUpcoming(it).mapNotNull(::row) }.orEmpty()
    val played: List<MusicRow> get() = queue?.let { q ->
        q.order.take(q.order.indexOf(q.current).coerceAtLeast(0)).mapNotNull(::row)
    }.orEmpty()
    val visible: Boolean get() = current != null

    private fun row(entry: String): MusicRow? {
        val media = queue?.entries?.firstOrNull { it.id == entry }?.media ?: return null
        return MusicRow(entry, tracks[media] ?: MusicTrack(media, ""))
    }
}

/** local: the track is a downloaded file on this device, and nothing about it goes to the server until the outbox syncs. */
internal data class PreparedTrack(val decision: PlayDecision, val entry: String, val media: String, val local: Boolean = false)

/** Downloaded tracks (MUS-10): what's on this device, and where its listening goes. Absent where downloads aren't built in. */
internal interface MusicLocal {
    /** A ready downloaded file for this track, as a direct-play decision on a file URI; null when it isn't here. */
    fun decision(account: Account, media: String): PlayDecision?

    /** The tracks with a ready download for this viewer. */
    fun downloaded(account: Account): Set<String>

    /** A local listen's report ("start", "progress" or "stopped"), into the same outbox video downloads use. */
    suspend fun report(account: Account, media: String, serial: Long, report: String, ticks: Long, runtimeTicks: Long?)

    /** The saved artwork of a downloaded track, as a file URI; null when it isn't downloaded or has no saved art. */
    fun art(account: Account, media: String): String? = null

    /** Emits whenever this device's downloads change, so a track that finishes downloading is picked up without a rebuild. */
    val changes: Flow<Any?> get() = emptyFlow()
}

/** The server side of the host, narrow so tests can answer with a real file on a mock server. */
internal interface MusicGateway {
    /** [converting]: the original didn't open here, so only what the server converts will do. */
    suspend fun negotiate(account: Account, media: String, ceiling: Int, converting: Boolean = false): ClientResult<PlayOutcome>

    suspend fun start(account: Account, info: PlaybackProgressInfo)

    suspend fun progress(account: Account, info: PlaybackProgressInfo)

    suspend fun stopped(account: Account, info: PlaybackStopInfo)

    /** The saved IDs this viewer can still open, or a failure. */
    suspend fun check(account: Account, media: List<String>): ClientResult<List<String>>

    /** The rows themselves, for a list a remote names by ID. */
    suspend fun items(account: Account, media: List<String>): ClientResult<List<MediaItem>>
}

internal class ClientMusicGateway(
    private val client: suspend (Account) -> PlaybackClient,
    private val music: app.pictureshow.core.music.MusicService,
    private val decoders: () -> Set<AudioCodec>
) : MusicGateway {
    override suspend fun negotiate(account: Account, media: String, ceiling: Int, converting: Boolean) = client(account).prepareFor(
        account,
        media,
        musicDeviceProfile(decoders(), ceiling),
        ceiling,
        PlaybackRequest(
            enableDirectPlay = !converting,
            enableDirectStream = !converting,
            allowAudioStreamCopy = !converting,
            audio = true
        )
    )

    override suspend fun start(account: Account, info: PlaybackProgressInfo) {
        client(account).reportStart(account, info)
    }

    override suspend fun progress(account: Account, info: PlaybackProgressInfo) {
        client(account).reportProgress(account, info)
    }

    override suspend fun stopped(account: Account, info: PlaybackStopInfo) {
        client(account).reportStopped(account, info)
    }

    override suspend fun check(account: Account, media: List<String>): ClientResult<List<String>> =
        when (val rows = read(account, media, emptyMap())) {
            is ClientResult.Failure -> rows
            is ClientResult.Success -> ClientResult.Success(rows.value.map(MediaItem::id))
        }

    override suspend fun items(account: Account, media: List<String>): ClientResult<List<MediaItem>> =
        read(account, media, mapOf("fields" to "MediaSources"))

    /** Ids go in batches, so a long queue never makes a request line the server refuses; the first failure ends it. */
    private suspend fun read(account: Account, media: List<String>, extra: Map<String, String>): ClientResult<List<MediaItem>> {
        val rows = mutableListOf<MediaItem>()
        for (batch in musicIdBatches(media)) {
            val parameters = mapOf("ids" to batch.joinToString(","), "limit" to batch.size.toString()) + extra
            when (val page = music.music(account, MusicRequest("Items", parameters))) {
                is ClientResult.Failure -> return page
                is ClientResult.Success -> rows += page.value.items
            }
        }
        return ClientResult.Success(rows)
    }
}

private const val POSITION_SAVE_MS = 5_000L
private const val PROGRESS_REPORT_MS = 10_000L

/** How long a paused queue waits, coming back, to hear from the server what it still lets this viewer open. */
private const val RESTORE_CHECK_MS = 4_000L

/**
 * The one music player: the reducer owns the queue, this file owns the output, and every change takes the same road.
 * An edit is reduced, saved, published, and only then reaches the player, so what's on disk is never behind what's heard.
 */
internal class MusicHost(
    private val context: Context,
    private val scope: CoroutineScope,
    private val accounts: AccountStore,
    private val store: MusicStore,
    private val gateway: MusicGateway,
    private val preferences: suspend () -> PlaybackPreferences,
    private val remoteAttached: () -> String?,
    private val remoteTarget: () -> RemoteTargetHost?,
    private val newPlayer: (Context) -> ExoPlayer = ::createMusicPlayer,
    private val startService: (MusicHost) -> Unit = ::connectMusicService,
    private val seed: () -> Long = { Random.nextLong(Long.MAX_VALUE) },
    private val metered: () -> Boolean = {
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    },
    /** Whether the viewer is past its profile lock (AUTH-18); a locked one's music doesn't start from any control. */
    private val admitted: (Account) -> Boolean = { true },
    private val local: MusicLocal? = null
) {
    /** The Cast device in use. The touch interface sets this, because a TV must never load the sender. */
    var castAttached: () -> String? = { null }
    private var castHost: CastSenderHost? = null
    private var castUpdates: Job? = null
    private fun remoteMusic(): CastSenderHost? = castHost?.takeIf { host ->
        val ui = host.state.value
        val cast = ui.cast
        cast?.owner?.owner?.kind == "cast" &&
            ui.queue.any { it.music && it.entry == (cast.observed?.entry ?: cast.owner.intent.entry) }
    }

    internal fun castDestination(): String? = remoteMusic()?.state?.value?.deviceName

    fun bindCast(host: CastSenderHost) {
        if (castHost === host) return
        castHost = host
        castAttached = { host.state.value.deviceName.takeIf { host.state.value.cast?.owner?.owner?.kind == "cast" } }
        castUpdates?.cancel()
        castUpdates = scope.launch { host.state.collect { publish() } }
    }

    fun openCastChooser() {
        val sender = castHost ?: return
        val ui = mutable.value
        val q = ui.queue ?: return
        val entries = q.order.mapNotNull { entry ->
            val media = q.entries.firstOrNull { it.id == entry }?.media ?: return@mapNotNull null
            val track = tracks[media] ?: ui.tracks[media] ?: return@mapNotNull null
            CastPlayItem(
                track.id,
                track.title,
                castArt(track.artUrl),
                track.durationTicks?.div(MS_TO_TICKS),
                music = true,
                artist = track.artist,
                album = track.album,
                entry = entry
            )
        }
        val index = entries.indexOfFirst { it.entry == q.current }.takeIf { it >= 0 } ?: return
        sender.openChooser(
            CastPlayRequest(
                entries,
                index,
                positionMs(),
                paused = q.paused,
                repeat = q.repeat,
                shuffled = q.shuffled,
                continueEpisodes = false,
                local = if (remoteMusic() != null) {
                    null
                } else {
                    object : CastLocalOutput {
                        private var pausedAtTransfer = q.paused
                        override suspend fun pauseAndRead(): CastLocalMoment {
                            val answer = kotlinx.coroutines.CompletableDeferred<CastLocalMoment>()
                            enqueue {
                                val moment = CastLocalMoment(positionMs(), player?.playWhenReady != true)
                                pausedAtTransfer = moment.paused
                                player?.pause()
                                answer.complete(moment)
                            }
                            return answer.await()
                        }
                        override fun release() {
                            enqueue { endOutput("video-start", (player?.currentPosition ?: 0) * MS_TO_TICKS) }
                        }
                        override fun resume() {
                            if (!pausedAtTransfer) play()
                        }
                    }
                }
            )
        )
    }

    fun resumeCast(returning: CastLocalStart) = enqueue {
        val owner = account ?: return@enqueue
        val rows = returning.items.map {
            castTrack(it, tracks[it.itemId])
        }
        start(MusicPlay(owner.key, rows, returning.items.indexOfFirst { it.entry == returning.entry }.coerceAtLeast(0), null, null, false))
        commit { QueueEvent("repeat", revision = it.revision, generation = it.generation, repeat = returning.repeat) }
        commit { QueueEvent("position", revision = it.revision, generation = it.generation, ticks = returning.positionMs * MS_TO_TICKS) }
        if (returning.paused) commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
    }

    /** Bound by the application graph; both OS and in-app controls take the same group path. */
    var syncHost: () -> SyncPlayHost? = { null }

    private fun group(): SyncPlayHost? = syncHost()?.takeIf {
        it.participating && account?.key == accounts.snapshots.value.currentAccount?.key
    }

    private fun groupTransport(command: String, positionMs: Long? = null): Boolean = group()?.transport(command, positionMs) == true

    /** Consumed even without a usable snapshot: no stale local queue edit may escape into this participant. */
    private fun groupEdit(request: (SyncPlayHost) -> SyncRequest?): Boolean {
        val host = group() ?: return false
        val edit = request(host)
        if (edit != null) {
            host.queueRequest(edit)
        } else {
            publish {
                it.copy(message = tr("Open Watch together to edit the server's current queue."))
            }
        }
        return true
    }

    private fun groupEntry(host: SyncPlayHost, entry: String): String? {
        val shared = host.membership.queue ?: return null
        if (shared.entries.any { it.playlistItemId == entry }) return entry
        val local = queue.committed
        val media = local.entries.firstOrNull { it.id == entry }?.media
        return shared.current?.takeIf { local.current == entry && it.itemId == media }?.playlistItemId
    }

    private fun groupPlay(play: MusicPlay): Boolean {
        val host = group() ?: return false
        val limited = play.tracks.take(MUSIC_QUEUE_LIMIT)
        if (limited.isEmpty()) return true
        host.queueRequest(syncNewQueue(limited.map(MusicTrack::id), play.start?.coerceIn(limited.indices) ?: 0))
        if (play.shuffle) host.queueRequest(syncShuffle(true))
        return true
    }

    private val mutable = MutableStateFlow(MusicUi())
    val state = mutable.asStateFlow()

    private val jobs = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var account: Account? = null
    private var queue = QueueStoreState(QueueState("", ""))
    private var session = MusicSessionState()
    private var reports = MusicReportState()
    private var playContext: String? = null
    private var contextName: String? = null
    private var putAway = false
    private var sequence = 0L
    private var tracks: Map<String, MusicTrack> = emptyMap()
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var controller: ListenableFuture<MediaController>? = null
    private val prepared = HashMap<String, PreparedTrack>()

    /** Songs whose original file didn't open here, by media: the server converts them (MUS-06, [convertInstead]). */
    private val converted = HashSet<String>()
    private val viewings = HashMap<Long, PreparedTrack>()

    /** The queue entry being opened again as the server converts it: still the same listen, with one start and one stop. */
    private var converting: String? = null
    private var preparing: Job? = null
    private var ticker: Job? = null
    private var syncUpdates: Job? = null
    private var ceiling = 0
    private var pendingTransitions = 0
    private var windowHeldBack = false
    private var endedHandled = false
    private var binding = 0L
    private var restoring: Job? = null

    /** A step belongs to the account that was bound when it was asked for; once another is bound it no longer runs. */
    private fun enqueue(job: suspend () -> Unit) {
        val asked = binding
        val requestedGroup = group()
        val groupGeneration = requestedGroup?.membership?.generation
        jobs.trySend {
            val sameGroup = requestedGroup == null ||
                (requestedGroup.participating && requestedGroup.membership.generation == groupGeneration)
            if (asked == binding && sameGroup) {
                job()
            }
        }
    }

    /**
     * A step a screen asked for on behalf of one account runs for that account or not at all. A screen can be ahead of this
     * host: it may already show the account the viewer just switched to, so that switch is made here first rather than the
     * step being dropped for arriving before it.
     */
    private fun enqueueFor(owner: String, job: suspend () -> Unit) {
        val requestedGroup = syncHost()?.takeIf { it.participating }
        val groupGeneration = requestedGroup?.membership?.generation
        jobs.trySend {
            if (owner != account?.key && accounts.snapshots.value.currentAccount?.key == owner) bindLatest()
            val sameGroup = requestedGroup == null ||
                (requestedGroup.participating && requestedGroup.membership.generation == groupGeneration)
            if (owner == account?.key && sameGroup) {
                job()
            }
        }
    }

    // Accounts

    /** Always the latest accounts, so a switch a step already made is not undone by an older one still in line. */
    private suspend fun bindLatest() {
        val snapshot = accounts.snapshots.value
        bind(snapshot.currentAccount, snapshot.privateStateOwners.map(Account::key).toSet())
        // Any viewer no longer saved here, or signed out of it (AUTH-10), current or not, takes their saved queue with them.
        store.retain(snapshot.privateStateOwners)
    }

    private suspend fun bind(next: Account?, known: Set<String>) {
        val previous = account
        if (previous != null && previous.key != next?.key) {
            if (session.intent != "stopped") applySession("sign-out")
            teardown()
            if (previous.key !in known) store.delete(previous)
        }
        if (previous?.key == next?.key) {
            account = next
            if (previous != null && next != null && previous.accessToken != next.accessToken) renewed()
            return
        }
        account = next
        binding++
        converted.clear()
        restoring?.cancel()
        reports = MusicReportState()
        session = MusicSessionState()
        playContext = null
        contextName = null
        putAway = false
        sequence = 0
        tracks = emptyMap()
        queue = QueueStoreState(QueueState(next?.server?.id ?: "", next?.user?.id ?: ""))
        readDownloads()
        publish { MusicUi(account = next, queue = next?.let { queue.committed }) }
        if (next != null) {
            val bound = binding
            val empty = queue
            // The server check is off the step road, so Play and Stop never wait on it.
            restoring = scope.launch { restore(next, bound, empty) }
        }
    }

    /**
     * The same viewer with a new token, after a sign-in again or a device upgrade: nothing opened with the old one is used
     * again. What's playing is reopened where it is, and what was prepared is asked for again.
     */
    private suspend fun renewed() {
        preparing?.cancel()
        val running = player
        val playing = running?.currentMediaItem?.mediaId?.let(prepared::get)
        prepared.clear()
        if (running == null) return
        if (playing != null && playing.local) {
            // A downloaded file doesn't use the token, so reopening it would only cut into what's heard (MUS-10). It plays on;
            // what's held around it is let go and asked for again with the new token.
            prepared[playing.entry] = playing
            val index = running.currentMediaItemIndex
            if (index + 1 < running.mediaItemCount) running.removeMediaItems(index + 1, running.mediaItemCount)
            if (index > 0) running.removeMediaItems(0, index)
            sync()
            return
        }
        val at = currentTicks()
        // Stopped first, so the empty player is idle rather than ended, which would read as the track finishing.
        running.stop()
        running.clearMediaItems()
        if (queue.committed.current != null) {
            commit { QueueEvent("position", revision = it.revision, generation = it.generation, ticks = at) }
        }
        sync()
    }

    /**
     * A saved queue comes back paused, without what the server no longer lets this viewer open (QUE-07, MUS-08). It lands
     * only on the queue it was read for: not after a switch, and not over something the viewer started meanwhile.
     */
    private suspend fun restore(account: Account, bound: Long, empty: QueueStoreState) {
        val saved = store.load(account) ?: return
        if (saved.queue.server != account.server.id || saved.queue.viewer != account.user.id) return
        val media = saved.queue.entries.map(QueueEntry::media).distinct()
        // A server that doesn't answer mustn't keep the paused song away: like a failure, it can't say what's gone.
        val accessible = withTimeoutOrNull(RESTORE_CHECK_MS) {
            val pages = mutableListOf<ClientResult<List<String>>>()
            for (batch in musicIdBatches(media)) {
                val page = gateway.check(account, batch)
                pages += page
                // One failure already means every saved track stays, so the rest needn't be asked.
                if (page !is ClientResult.Success) break
            }
            accessibleAfter(media.toSet(), pages)
        } ?: media.toSet()
        jobs.trySend {
            if (binding == bound && this.account?.key == account.key && queue === empty) applyRestore(account, saved, accessible)
        }
    }

    private suspend fun applyRestore(account: Account, saved: MusicSnapshot, accessible: Set<String>) {
        val ids = saved.queue.entries.filter { it.media in accessible }.map(QueueEntry::id)
        val restored = reduceQueueStore(queue, QueueStoreEvent("restore", saved = saved.queue, accessible = ids))
        if (restored.effect != "persist") return
        queue = restored
        tracks = saved.tracks.associateBy(MusicTrack::id)
        playContext = saved.context
        contextName = saved.contextName
        putAway = saved.putAway
        sequence = saved.sequence
        val removed = restored.removed.size
        commitPending(account)
        if (removed >
            0
        ) {
            publish {
                it.copy(
                    message = trn(removed, "{n} saved track is no longer available.", "{n} saved tracks are no longer available.")
                )
            }
        }
    }

    // What the screens and the session call.

    fun request(play: MusicPlay) = enqueueFor(play.owner) {
        if (groupPlay(play)) return@enqueueFor
        val q = queue.committed
        val decision = musicPlayDecision(
            MusicPlayRequest(
                context = play.context,
                queueEntries = q.entries.size,
                queueContext = playContext,
                byHandWaiting = musicByHandWaiting(q),
                remoteAttached = remoteAttached() != null,
                castAttached = castAttached() != null
            )
        )
        when (decision) {
            "play" -> start(play)
            "jump" -> jumpOrStart(play)
            "confirm-replace" -> publish { it.copy(prompt = MusicPrompt("replace", play)) }
            else -> publish { it.copy(prompt = MusicPrompt("destination", play, remoteAttached() ?: castAttached())) }
        }
    }

    fun confirm() = enqueue {
        val prompt = mutable.value.prompt ?: return@enqueue
        publish { it.copy(prompt = null) }
        val q = queue.committed
        if (prompt.kind == "destination" && musicByHandWaiting(q) && prompt.play.context != playContext) {
            // Choosing this device is one question; replacing its own queue is still another.
            publish { it.copy(prompt = MusicPrompt("replace", prompt.play)) }
        } else {
            start(prompt.play)
        }
    }

    /** The chooser's "This device": the question was already answered, so nothing is asked again. */
    fun playHere(play: MusicPlay) = enqueueFor(play.owner) { start(play) }

    /**
     * A remote's Play on this device, when what it named is music: true means it's handled here, since the video route
     * can't open an audio item. Anything else, or a failed read, goes on to the video path as before.
     */
    suspend fun openFromRemote(account: Account, ids: List<String>, index: Int): Boolean {
        val rows = (gateway.items(account, ids) as? ClientResult.Success)?.value?.associateBy(MediaItem::id) ?: return false
        val chosen = ids.getOrNull(index)?.let(rows::get)
        if (chosen?.type != "Audio") return false
        val tracks = ids.mapNotNull(rows::get).filter { it.type == "Audio" }
        val play =
            MusicPlay(
                account.key,
                tracks.map(account::musicTrack),
                tracks.indexOf(chosen),
                "remote:${ids.joinToString(",").hashCode()}",
                null,
                false
            )
        enqueueFor(account.key) { start(play) }
        return true
    }

    /**
     * A server-selected audio item uses this participant's own access, decoder and reporting session.
     * The local queue is only a paused rendering slot; the group panel owns the full authoritative queue.
     */
    suspend fun openSync(owner: Account, id: String, ticks: Long): Boolean {
        val host = syncHost()?.takeIf { it.participating } ?: return false
        if (accounts.snapshots.value.currentAccount?.key != owner.key) return false
        val entry = host.membership.queue?.current?.takeIf { it.itemId == id } ?: return false
        val generation = host.membership.generation
        val rows = (gateway.items(owner, listOf(id)) as? ClientResult.Success)?.value ?: return false
        val item = rows.firstOrNull { it.id == id && it.type == "Audio" } ?: return false
        enqueueFor(owner.key) {
            if (
                !host.participating ||
                host.membership.generation != generation ||
                host.membership.queue?.current?.playlistItemId != entry.playlistItemId
            ) {
                return@enqueueFor
            }
            if (queue.committed.current == entry.playlistItemId && player != null) return@enqueueFor
            val track = owner.musicTrack(item)
            val next = QueueState(
                owner.server.id,
                owner.user.id,
                entries = listOf(QueueEntry(entry.playlistItemId, id)),
                current = entry.playlistItemId,
                positionTicks = ticks.coerceAtLeast(0),
                paused = true
            )
            val before = snapshot(queue.committed)
            // Not shown: kept with the queue, whose own list is the group's.
            val saved = store.save(owner, MusicSnapshot(next, null, "Watch together", sequence, listOf(track)))
            if (
                !host.participating ||
                host.membership.generation != generation ||
                host.membership.queue?.current?.playlistItemId != entry.playlistItemId ||
                accounts.snapshots.value.currentAccount?.key != owner.key
            ) {
                // Leave or viewer change won during disk I/O; the old local resume still owns this file.
                if (saved) store.save(owner, before)
                return@enqueueFor
            }
            if (!saved) {
                host.resolved(SyncOpen(generation, entry.playlistItemId, id, ticks), false)
                publish { it.copy(message = tr("Couldn't save this device's paused music position. Leave the group and try again.")) }
                return@enqueueFor
            }
            restoring?.cancel()
            preparing?.cancel()
            queue = QueueStoreState(next)
            tracks = mapOf(id to track)
            playContext = null
            // Not shown: as saved above.
            contextName = "Watch together"
            applySession("viewer-play")
            applySession("viewer-pause")
            activate()
            sync()
            publish { it.copy(prompt = null, message = null, canRetrySave = false) }
        }
        return true
    }

    fun dismissPrompt() = enqueue { publish { it.copy(prompt = null) } }

    fun dismissMessage() = enqueue { publish { it.copy(message = null) } }

    private suspend fun jumpOrStart(play: MusicPlay) {
        if (groupPlay(play)) return
        val q = queue.committed
        val media = play.start?.let(play.tracks::getOrNull)?.id
        val entry = q.entries.firstOrNull { it.media == media }?.id
        if (play.shuffle || entry == null) {
            if (musicByHandWaiting(q)) return publish { it.copy(prompt = MusicPrompt("replace", play)) }
            return start(play)
        }
        activate()
        commit { QueueEvent("jump", revision = it.revision, generation = it.generation, entry = entry) }
    }

    private suspend fun start(play: MusicPlay) {
        if (play.owner != account?.key) return
        if (groupPlay(play)) return
        val limited = play.tracks.take(MUSIC_QUEUE_LIMIT)
        if (limited.isEmpty()) return
        val entries = musicEntries(limited.map(MusicTrack::id), sequence)
        sequence += entries.size
        tracks = (tracks + limited.associateBy(MusicTrack::id))
        playContext = play.context
        contextName = play.contextName
        val ids = entries.map(QueueEntry::id)
        val selected = play.start?.let(ids::getOrNull)
        val order = if (play.shuffle) {
            val shuffled = musicPermutation(ids, seed())
            // A chosen first track stays first, so Shuffle from a row plays that row.
            if (selected != null) listOf(selected) + shuffled.filter { it != selected } else shuffled
        } else {
            emptyList()
        }
        activate()
        commit {
            QueueEvent(
                "play-now",
                revision = it.revision,
                generation = it.generation,
                entries = entries,
                entry = selected,
                permutation = order
            )
        }
        if (limited.size < play.tracks.size) {
            publish { it.copy(message = trn(MUSIC_QUEUE_LIMIT, "Playing the first {n} track.", "Playing the first {n} tracks.")) }
        }
    }

    private fun add(owner: Account, items: List<MusicTrack>, op: String) = enqueueFor(owner.key) {
        remoteMusic()?.let { host ->
            host.append(
                items.map {
                    CastPlayItem(
                        it.id,
                        it.title,
                        castArt(it.artUrl),
                        it.durationTicks?.div(MS_TO_TICKS),
                        music = true,
                        artist = it.artist,
                        album = it.album
                    )
                },
                next =
                op == "play-next"
            )
            return@enqueueFor
        }
        if (groupEdit {
                items.take(MUSIC_QUEUE_LIMIT).takeIf { it.isNotEmpty() }?.let {
                    syncEnqueue(it.map(MusicTrack::id), op == "play-next")
                }
            }
        ) {
            return@enqueueFor
        }
        val limited = items.take((MUSIC_QUEUE_LIMIT - queue.committed.entries.size).coerceAtLeast(0))
        if (limited.isEmpty()) {
            if (items.isNotEmpty()) publish { it.copy(message = tr("The queue is full.")) }
            return@enqueueFor
        }
        val entries = musicEntries(limited.map(MusicTrack::id), sequence)
        sequence += entries.size
        tracks = tracks + limited.associateBy(MusicTrack::id)
        val wasEmpty = queue.committed.current == null
        // The first thing added to an empty queue is ready to play, and adding never starts it by itself.
        val added = if (wasEmpty) {
            // Unseen until it is paused: followed in between, the player took the sound from another app and could start the song.
            commit(settled = false) {
                QueueEvent("play-now", revision = it.revision, generation = it.generation, entries = entries, byHand = true)
            } &&
                commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
        } else {
            commit { QueueEvent(op, revision = it.revision, generation = it.generation, entries = entries) }
        }
        // A refused or unsaved edit has already said so; claiming it was added would hide that.
        if (!added) return@enqueueFor
        val count = limited.size
        publish {
            it.copy(
                message = if (count == 1) {
                    tr("Added {title} to the queue.", "title" to limited[0].title)
                } else {
                    trn(count, "Added {n} track to the queue.", "Added {n} tracks to the queue.")
                }
            )
        }
    }

    fun playNext(owner: Account, items: List<MusicTrack>) = add(owner, items, "play-next")

    fun append(owner: Account, items: List<MusicTrack>) = add(owner, items, "append")

    fun remove(entry: String) = enqueue {
        remoteMusic()?.let {
            it.remove(listOf(entry))
            return@enqueue
        }
        if (groupEdit { host -> groupEntry(host, entry)?.let { syncRemove(listOf(it)) } }) return@enqueue
        val before = queue.committed
        val upcoming = mutable.value.upNext
        val index = upcoming.indexOfFirst { it.entry == entry }
        val removed = commit { QueueEvent("remove", revision = it.revision, generation = it.generation, entry = entry) }
        if (queue.committed.current == null) endOutput("stop-clear")
        val at = before.entries.indexOfFirst { it.id == entry }
        if (!removed || index < 0 || at < 0) return@enqueue
        val gone = MusicRemoved(
            upcoming[index],
            before.entries[at],
            before.order.indexOf(entry),
            before.order.getOrNull(before.order.indexOf(entry) - 1),
            before.entries.getOrNull(at - 1)?.id,
            entry in before.automatic
        )
        publish { it.copy(removed = gone, cleared = null) }
    }

    /** Puts the last removed song back where it stood. */
    fun putBack() = enqueue {
        val gone = mutable.value.removed ?: return@enqueue
        publish { it.copy(removed = null) }
        if (remoteMusic() != null || group() != null) return@enqueue
        val back = listOf(gone.entry)
        commit {
            QueueEvent(
                "put-back",
                revision = it.revision,
                generation = it.generation,
                entries = if (gone.automatic) emptyList() else back,
                automatic = if (gone.automatic) back else emptyList(),
                entry = gone.after,
                index = gone.order,
                follows = gone.follows
            )
        }
    }

    /** Puts back what Clear took: the songs before this one too, and the coming ones after whatever has come in since. */
    fun putBackCleared() = enqueue {
        val gone = mutable.value.cleared ?: return@enqueue
        publish { it.copy(cleared = null) }
        if (remoteMusic() != null || group() != null) return@enqueue
        commit {
            QueueEvent(
                "put-back-upcoming",
                revision = it.revision,
                generation = it.generation,
                entries = gone.entries,
                automatic = gone.automatic,
                permutation = gone.order,
                entry = gone.current,
                list = gone.list
            )
        }
    }

    /** The viewer has moved on from the list, so its Undo goes. */
    fun forgetRemoved() {
        if (mutable.value.removed != null || mutable.value.cleared != null) publish { it.copy(removed = null, cleared = null) }
    }

    fun move(entry: String, index: Int) = enqueue {
        remoteMusic()?.let {
            it.move(entry, index)
            return@enqueue
        }
        if (groupEdit { host -> groupEntry(host, entry)?.let { syncMove(it, index.coerceAtLeast(0)) } }) return@enqueue
        commit { QueueEvent("move", revision = it.revision, generation = it.generation, entry = entry, index = index) }
    }

    fun clearUpcoming() = enqueue {
        remoteMusic()?.let {
            it.clearUpcoming()
            return@enqueue
        }
        if (groupEdit { host ->
                host.membership.queue?.let { shared ->
                    val ids = shared.entries.drop(shared.currentIndex + 1).map { it.playlistItemId }
                    ids.takeIf { it.isNotEmpty() }?.let { syncRemove(it) }
                }
            }
        ) {
            return@enqueue
        }
        val before = queue.committed
        val cleared = commit { QueueEvent("clear-upcoming", revision = it.revision, generation = it.generation) }
        // One heard already stays in the queue, wherever it stands.
        val gone = before.order.toSet() - queue.committed.order.toSet()
        val upcoming = before.order.drop(before.order.indexOf(before.current) + 1)
        if (!cleared || upcoming.none { it in gone }) return@enqueue
        val (automatic, chosen) = before.entries.filter { it.id in gone }.partition { it.id in before.automatic }
        val taken = MusicCleared(
            chosen,
            automatic,
            coming = upcoming.filter { it in gone },
            order = before.order,
            current = before.current,
            list = before.entries.map { it.id }
        )
        publish { it.copy(cleared = taken) }
    }

    fun clear() = enqueue {
        remoteMusic()?.stop()
        if (groupEdit { syncRemove(emptyList(), clearPlaylist = true, clearPlayingItem = true) }) return@enqueue
        applySession("queue-clear")
        commit { QueueEvent("clear-all", revision = it.revision, generation = it.generation) }
        teardown()
        playContext = null
        contextName = null
    }

    fun jump(entry: String, positionMs: Long = 0) {
        remoteMusic()?.let {
            it.jump(entry)
            return
        }
        enqueue {
            if (groupEdit { host -> groupEntry(host, entry)?.let(::syncSelect) }) return@enqueue
            activate()
            val jumped = commit { QueueEvent("jump", revision = it.revision, generation = it.generation, entry = entry) }
            if (jumped && positionMs > 0) {
                val ticks = positionMs * Ticks.PER_MILLISECOND
                commit { QueueEvent("position", revision = it.revision, generation = it.generation, ticks = ticks) }
            }
        }
    }

    private fun lockedOut(): Boolean = account?.let { !admitted(it) } ?: false

    fun play() {
        // The notification, a Bluetooth button, Assistant or a remote command can't start music behind the lock.
        if (lockedOut()) return
        remoteMusic()?.let {
            it.play()
            return
        }
        enqueue {
            if (lockedOut()) return@enqueue
            if (groupTransport("play")) return@enqueue
            if (queue.committed.current == null) return@enqueue
            applySession("viewer-play")
            val fromIdle = player == null
            activate()
            val existing = player
            commit { QueueEvent("play", revision = it.revision, generation = it.generation) }
            // An empty player would be "ended" at once, which reads as the song finishing; it is prepared when it gets one.
            if (!fromIdle && existing?.playbackState == Player.STATE_IDLE && existing.mediaItemCount > 0) existing.prepare()
        }
    }

    fun pause() {
        remoteMusic()?.let {
            it.pause()
            return
        }
        enqueue {
            if (groupTransport("pause")) return@enqueue
            applySession("viewer-pause")
            savePosition()
            commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
        }
    }

    fun toggle() {
        remoteMusic()?.let {
            if (it.state.value.cast?.observed?.playerState == "paused") it.play() else it.pause()
            return
        }
        // A group Leave pauses the actual renderer before its local paused-resume save finishes.
        val intendsPlay = player?.playWhenReady ?: (mutable.value.sounding)
        if (mutable.value.isPlaying || intendsPlay) pause() else play()
    }

    fun next() {
        remoteMusic()?.let {
            it.next()
            return
        }
        enqueue {
            if (groupTransport("next")) return@enqueue
            activateIfPlaying()
            commit { QueueEvent("next", revision = it.revision, generation = it.generation, completion = it.completion) }
        }
    }

    fun previous() {
        remoteMusic()?.let {
            it.previous()
            return
        }
        enqueue {
            if (groupTransport("previous")) return@enqueue
            val at = player?.currentPosition
            if (at != null) {
                commit {
                    QueueEvent("position", revision = it.revision, generation = it.generation, ticks = at * Ticks.PER_MILLISECOND)
                }
            }
            val before = queue.committed.current
            commit { QueueEvent("previous", revision = it.revision, generation = it.generation) }
            if (queue.committed.current == before) player?.seekTo(0)
        }
    }

    fun seekTo(positionMs: Long) {
        remoteMusic()?.let {
            it.seekTo(positionMs * MS_TO_TICKS)
            return
        }
        enqueue {
            if (groupTransport("seek", positionMs.coerceAtLeast(0))) return@enqueue
            val target = positionMs.coerceAtLeast(0)
            // A player still empty while a paused song carried on waits for the server would drop the seek: the saved
            // position is what the song starts from once it's filled.
            val running = player?.takeIf { it.currentMediaItem != null }
            if (running != null) {
                running.seekTo(target)
            } else {
                commit {
                    QueueEvent("position", revision = it.revision, generation = it.generation, ticks = target * Ticks.PER_MILLISECOND)
                }
            }
        }
    }

    fun cycleRepeat() = enqueue {
        remoteMusic()?.let { host ->
            host.setRepeat(
                when (host.state.value.repeat) {
                    "off" -> "all"
                    "all" -> "one"
                    else -> "off"
                }
            )
            return@enqueue
        }
        if (groupEdit { host ->
                syncRepeat(
                    when (host.state.value.repeat) {
                        "RepeatNone" -> "RepeatAll"
                        "RepeatAll" -> "RepeatOne"
                        else -> "RepeatNone"
                    }
                )
            }
        ) {
            return@enqueue
        }
        val next = when (queue.committed.repeat) {
            "off" -> "all"
            "all" -> "one"
            else -> "off"
        }
        commit { QueueEvent("repeat", revision = it.revision, generation = it.generation, repeat = next) }
    }

    fun setRepeat(mode: String) {
        remoteMusic()?.let {
            it.setRepeat(mode)
            return
        }
        enqueue {
            if (groupEdit {
                    syncRepeat(
                        when (mode) {
                            "one" -> "RepeatOne"
                            "all" -> "RepeatAll"
                            else -> "RepeatNone"
                        }
                    )
                }
            ) {
                return@enqueue
            }
            commit { QueueEvent("repeat", revision = it.revision, generation = it.generation, repeat = mode) }
        }
    }

    fun toggleShuffle() = setShuffle(
        remoteMusic()?.state?.value?.shuffled?.not() ?: group()?.state?.value?.shuffle?.let {
            it != "Shuffle"
        } ?: !queue.committed.shuffled
    )

    fun setShuffle(on: Boolean) {
        remoteMusic()?.let {
            it.setShuffle(on)
            return
        }
        enqueue {
            if (groupEdit { syncShuffle(on) }) return@enqueue
            val q = queue.committed
            if (on == q.shuffled) return@enqueue
            if (on) {
                val upcoming = musicUpcoming(q).filter { it !in q.visited }
                commit {
                    QueueEvent(
                        "shuffle",
                        revision = it.revision,
                        generation = it.generation,
                        permutation = musicPermutation(upcoming, seed())
                    )
                }
            } else {
                commit { QueueEvent("unshuffle", revision = it.revision, generation = it.generation) }
            }
        }
    }

    fun retrySave() = enqueue {
        if (group() != null) {
            publish { it.copy(message = tr("The server owns the Watch together queue. Leave the group before retrying a local edit.")) }
            return@enqueue
        }
        val active = account ?: return@enqueue
        val retried = reduceQueueStore(queue, QueueStoreEvent("retry-persist"))
        if (retried.effect != "persist") return@enqueue
        queue = retried
        commitPending(active)
    }

    /** Stop means the sound, the notification and the session end. The queue stays, ready to play. */
    fun stop() = enqueue {
        remoteMusic()?.let {
            it.stop()
            return@enqueue
        }
        if (!groupTransport("stop")) endOutput("stop")
    }

    /** Off Home: the sound ends where it is, and the queue is kept under Music until something plays again. */
    fun putAway() = enqueue {
        val active = account ?: return@enqueue
        if (queue.committed.current == null) return@enqueue
        putAway = true
        remoteMusic()?.stop()
        if (player != null && !groupTransport("stop")) endOutput("stop")
        store.save(active, snapshot(queue.committed))
        publish()
    }

    /**
     * Pictureshow locked again (AUTH-18): the sound, the notification and the media session end, so nothing can resume
     * it until the viewer is unlocked. The position is saved and the queue stays. A Cast receiver is left alone: it is
     * another screen, and the lock only stops it starting again from here.
     */
    fun lockOut() = enqueue {
        if (lockedOut() && player != null) endOutput("stop")
    }

    /** Called before a video opens. Twice is harmless: the second finds nothing to stop. */
    fun beforeVideo() {
        val asked = binding
        // A lifecycle teardown must still happen if membership changes before this queued step runs.
        jobs.trySend { if (asked == binding) endOutput("video-start") }
    }

    /** What the session's button handler calls with the press's own stamp, so one press acts once by any route. */
    fun acceptKey(stamp: String): Boolean {
        session = reduceMusicSession(session, MusicSessionEvent("key", stamp))
        return session.effect == "accept"
    }

    /**
     * Carrying on a paused song starts an empty player and fills it once the server answers; until it holds a song,
     * its 0 isn't where the song is, so the saved position stands. The same goes while it still holds the song before.
     */
    fun positionMs(): Long = remoteMusic()?.state?.value?.cast?.let { (it.observed?.ticks ?: it.owner.intent.ticks) / MS_TO_TICKS }
        ?: player?.takeIf { it.currentMediaItem?.mediaId.let { held -> held != null && held == queue.committed.current } }?.currentPosition
        ?: (queue.committed.positionTicks / Ticks.PER_MILLISECOND)

    fun durationMs(): Long? {
        remoteMusic()?.let { return it.state.value.cast?.observed?.durationTicks?.div(MS_TO_TICKS) }
        val known = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }
        if (known != null) return known
        val media = queue.committed.entries.firstOrNull { it.id == queue.committed.current }?.media
        return tracks[media]?.durationTicks?.let { it / Ticks.PER_MILLISECOND }?.takeIf { it > 0 }
    }

    // The queue's one road.

    /** The output exists from the first Play until Stop. */
    private fun activate() {
        putAway = false
        if (player == null) {
            createOutput()
            startService(this)
        }
    }

    private fun activateIfPlaying() {
        if (!queue.committed.paused) activate()
    }

    private suspend fun commit(settled: Boolean = true, event: (QueueState) -> QueueEvent): Boolean {
        val active = account ?: return false
        val edit = event(queue.committed)
        val outcome = reduceQueue(queue.committed, edit).outcome
        val next = reduceQueueStore(queue, QueueStoreEvent("edit", edit = edit))
        if (next.effect != "persist") {
            // Not shown: a log line.
            android.util.Log.w("MusicHost", "${edit.op} refused: ${next.reason ?: outcome}")
            return false
        }
        queue = next
        // The player still holds the song that ended; following the queue to its first song would load that one.
        val playedOut = outcome == "stopped" && edit.op == "end"
        if (!commitPending(active, follow = !playedOut, settled)) return false
        if (edit.op in REMOVAL_ENDS) forgetRemoved()
        when (outcome) {
            // Next on the last song: Play starts it again. A queue that played out stands at its first song (MUS-08).
            "stopped" -> if (playedOut) endPlayedOut(active) else endOutput("stop", 0)

            "exhausted" -> {
                endOutput("stop")
                publish { it.copy(message = tr("None of the tracks left in this queue could play.")) }
            }

            "skipped-unavailable" -> publish { it.copy(message = tr("Skipped a track that couldn't play.")) }
        }
        return true
    }

    private suspend fun commitPending(active: Account, follow: Boolean = true, settled: Boolean = true): Boolean {
        val pending = queue.pending ?: return false
        val saved = store.save(active, snapshot(pending))
        val acknowledged = reduceQueueStore(queue, QueueStoreEvent(if (saved) "persisted" else "persist-failed", ticket = queue.ticket))
        queue = acknowledged
        if (!saved) {
            publish { it.copy(message = tr("Couldn't save the queue on this device, so that change didn't apply."), canRetrySave = true) }
            return false
        }
        if (!settled) return true
        publish { it.copy(canRetrySave = false) }
        if (follow) sync()
        return true
    }

    private fun snapshot(q: QueueState): MusicSnapshot {
        val media = q.entries.map(QueueEntry::media).toSet()
        return MusicSnapshot(q, playContext, contextName, sequence, media.mapNotNull(tracks::get), putAway)
    }

    /** The viewer's downloaded tracks as last read, and a count that moves each time they're read, so shown art follows. */
    private var downloadedNow: Set<String> = emptySet()
    private var downloadsRead = 0
    private var shownFor: Pair<Map<String, MusicTrack>, Int>? = null
    private var shown: Map<String, MusicTrack> = emptyMap()

    private fun readDownloads() {
        downloadedNow = account?.let { active -> local?.downloaded(active) }.orEmpty()
        downloadsRead++
    }

    /**
     * The queue's tracks as the screens and the media session show them: a downloaded track's art is its saved file, so it
     * shows with no server wherever the track was queued from (MUS-10). What's saved with the queue keeps the server's URL.
     */
    private fun shownTracks(): Map<String, MusicTrack> {
        val active = account
        val files = local
        if (active == null || files == null || downloadedNow.isEmpty()) return tracks
        val last = shownFor
        if (last == null || last.first !== tracks || last.second != downloadsRead) {
            shown = tracks.mapValues { (media, track) ->
                if (media in downloadedNow) files.art(active, media)?.let { track.copy(artUrl = it) } ?: track else track
            }
            shownFor = tracks to downloadsRead
        }
        return shown
    }

    private inline fun publish(change: (MusicUi) -> MusicUi = { it }) {
        val cast = remoteMusic()?.state?.value
        if (cast != null) {
            val observed = cast.cast?.observed
            val entries = cast.queue.map { QueueEntry(it.entry, it.itemId) }
            val q = queue.committed.copy(
                entries = entries,
                order = entries.map { it.id },
                current =
                observed?.entry ?: cast.cast?.owner?.intent?.entry,
                positionTicks = observed?.ticks ?: 0,
                paused = observed?.playerState !in listOf("playing", "loading", "buffering"),
                repeat = cast.repeat,
                shuffled = cast.shuffled
            )
            val remoteTracks = cast.queue.associate {
                it.itemId to castTrack(it, tracks[it.itemId])
            }
            mutable.update {
                change(it).copy(
                    account = account,
                    queue = q,
                    tracks = tracks + remoteTracks,
                    outputActive = cast.cast?.owner?.phase == "active",
                    isPlaying = observed?.playerState == "playing",
                    buffering = observed?.playerState in listOf("loading", "buffering"),
                    output = MusicOutput(tr("Playing on {device}", "device" to cast.deviceName.orEmpty()), false, false),
                    // Another list is played there, so a song taken out of this one has no Undo.
                    removed = null,
                    cleared = null
                )
            }
            return
        }
        val running = player
        val shared = group()?.state?.value
        val q = queue.committed.let {
            if (shared == null) {
                it
            } else {
                it.copy(
                    repeat = when (shared.repeat) {
                        "RepeatOne" -> "one"
                        "RepeatAll" -> "all"
                        else -> "off"
                    },
                    shuffled = shared.shuffle == "Shuffle",
                    paused = running?.playWhenReady != true
                )
            }
        }
        mutable.update {
            val changed = change(it)
            changed.copy(
                removed = changed.removed.takeIf { shared == null },
                cleared = changed.cleared.takeIf { shared == null },
                account = account,
                queue = q.takeIf { account != null },
                context = playContext,
                contextName = contextName,
                putAway = putAway,
                tracks = shownTracks(),
                outputActive = running != null,
                isPlaying = running?.isPlaying == true,
                buffering = running?.playbackState == Player.STATE_BUFFERING
            )
        }
    }

    // The output.

    private fun sync() {
        preparing?.cancel()
        val running = player ?: return
        running.repeatMode = if (group() == null && musicOutputRepeats(queue.committed)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        followQueue(running)
        // The player may have advanced again while the previous queue edit was on disk.
        // Persist every end in order, but never replace the playlist with an intermediate window.
        if (pendingTransitions == 0 || group() != null) {
            windowHeldBack = false
            preparing = scope.launch { prepareWindow() }
        } else {
            windowHeldBack = true
        }
    }

    /**
     * A paused player is left alone: once another app holds the sound, Media3 answers every repeated pause with a fresh
     * "focus lost", and pausing again for that answer never ended. Play is always asked, so it can take the sound back.
     */
    private fun followQueue(running: ExoPlayer) {
        val play = !queue.committed.paused
        if (play || running.playWhenReady) running.playWhenReady = play
    }

    private suspend fun prepareWindow() {
        val active = account ?: return
        val q = queue.committed
        val target = if (group() != null) listOfNotNull(q.current) else musicWindow(q)
        if (target.isEmpty()) return
        val next = musicBitrateCeiling(preferences().musicQuality, metered())
        if (next != ceiling) {
            // A quality change applies from what hasn't been opened yet.
            prepared.keys.retainAll(setOfNotNull(player?.currentMediaItem?.mediaId))
            ceiling = next
        }
        val entries = q.entries.associateBy(QueueEntry::id)
        prepared.keys.retainAll(target.toSet())
        adoptDownloads(active)
        target.forEachIndexed { index, entry ->
            if (entry !in prepared) {
                val media = entries[entry]?.media ?: return
                // A downloaded track plays from this device and asks the server nothing, connected or not (MUS-10).
                val offline = local?.decision(active, media)
                val outcome = if (offline == null) gateway.negotiate(active, media, ceiling, media in converted) else null
                when {
                    offline != null -> prepared[entry] = PreparedTrack(offline, entry, media, local = true)

                    outcome is ClientResult.Success && outcome.value is PlayOutcome.Play ->
                        // A download that finished while the server was answering wins: it's the same track, from here.
                        prepared[entry] = local?.decision(active, media)?.let { PreparedTrack(it, entry, media, local = true) }
                            ?: PreparedTrack((outcome.value as PlayOutcome.Play).decision, entry, media)

                    index > 0 -> return applyWindow(active, target)

                    outcome is ClientResult.Failure -> return negotiationFailed(outcome.error, entry)

                    else -> {
                        // The server has no way to give this device this file: skipping it is the honest move.
                        enqueue { failCurrent() }
                        return
                    }
                }
            }
            applyWindow(active, target)
        }
    }

    private fun negotiationFailed(error: ClientError, entry: String) {
        if (group() != null && error.kind != ErrorKind.EXPIRED) {
            enqueue { failCurrent() }
            return
        }
        when {
            error.kind == ErrorKind.EXPIRED -> enqueue { revoked() }

            error.status == 403 || error.status == 404 -> enqueue { failCurrent() }

            else -> enqueue { unreachable(entry, always = true) }
        }
    }

    /**
     * The current track needs the server and the server can't be reached, whether that showed while asking for the track or
     * while streaming it (MUS-10). With [always] false, a queue with nothing downloaded in it, or a failure of a downloaded track
     * itself, is left to the caller. [entry] is the queue entry that failed: once the queue has moved on (the viewer pressed Next
     * before this ran), the failure is old news and changes nothing. Returns whether this handled it.
     */
    private suspend fun unreachable(entry: String?, always: Boolean): Boolean {
        val active = account
        val q = queue.committed
        if (entry != null && entry != q.current) return true
        val media = q.entries.firstOrNull { it.id == q.current }?.media
        val title = media?.let(tracks::get)?.title.orEmpty()
        val downloaded = active?.let { local?.downloaded(it) }.orEmpty()
        if (!always && (media in downloaded || q.entries.none { it.media in downloaded })) return false
        val unreachable = musicUnreachable(q, downloaded, title)
        // A paused queue isn't moved by a failure the viewer didn't start: it stays put and says why.
        if (unreachable.step == "skip" && !q.paused) {
            // One skip per track per pass: the reducer marks this one failed, so a queue that comes round again stops.
            commit {
                QueueEvent("error", revision = it.revision, generation = it.generation, completion = it.completion, music = true)
            }
            publish { it.copy(message = unreachable.message) }
        } else {
            player?.playWhenReady = false
            // Saving a pause asks for the track again. Once paused, a failure asks for nothing, or the two would go round for as
            // long as the server is away.
            if (!q.paused) commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
            publish { it.copy(message = if (unreachable.step == "skip") MUSIC_UNREACHABLE_TEXT else unreachable.message) }
        }
        return true
    }

    /**
     * MUS-06: a streamed file that doesn't open is asked for once more as the server converts it, from the same place. False when
     * it was converted already or lies on this device; then it is skipped.
     */
    private suspend fun convertInstead(entry: String?, at: Long): Boolean {
        val running = player ?: return false
        val track = prepared[entry]?.takeIf { it.entry == queue.committed.current } ?: return false
        if (track.local || track.decision.method == PlayMethod.Transcode || !converted.add(track.media)) return false
        // Also the same song further on, which would fail the same way.
        prepared.values.removeAll { !it.local && it.media == track.media }
        converting = track.entry
        running.stop()
        running.clearMediaItems()
        commit { QueueEvent("position", revision = it.revision, generation = it.generation, ticks = at) }
        sync()
        return true
    }

    private suspend fun failCurrent() {
        val host = group()
        if (host == null && reports.viewing?.entry == queue.committed.current) {
            report(MusicReportEvent("stop", ticks = currentTicks(), failed = true))
        }
        if (host != null) {
            player?.playWhenReady = false
            host.membership.queue?.current?.let {
                host.resolved(SyncOpen(host.membership.generation, it.playlistItemId, it.itemId, currentTicks()), false)
            }
            publish { it.copy(message = tr("This track could not play. Watch together is paused; leave the group to recover.")) }
            return
        }
        commit { QueueEvent("error", revision = it.revision, generation = it.generation, completion = it.completion, music = true) }
    }

    /**
     * The server refused this account's token. As with video, the account is marked expired, so signing in again replaces the
     * token rather than adding a second viewer, and the same viewer's saved queue waits for them, paused.
     */
    private suspend fun revoked() {
        val active = account
        endOutput("revoked")
        if (active != null && active.accessToken.isNotEmpty()) accounts.expire(active.key, active.accessToken)
        publish { it.copy(message = tr("This account needs to sign in again. Your queue is saved for when it does.")) }
    }

    /**
     * Tracks held as streams that have since finished downloading play from the file instead, the next time they start
     * (MUS-10). The track being heard is never swapped: it keeps its stream to the end, and only a later start uses the file.
     */
    private fun adoptDownloads(active: Account) {
        val running = player ?: return
        val files = local ?: return
        val playing = running.currentMediaItem?.mediaId
        prepared.values.filter { !it.local && it.entry != playing }.forEach { held ->
            val file = files.decision(active, held.media) ?: return@forEach
            val swapped = PreparedTrack(file, held.entry, held.media, local = true)
            prepared[held.entry] = swapped
            val at = (0 until running.mediaItemCount).firstOrNull { running.getMediaItemAt(it).mediaId == held.entry } ?: return@forEach
            running.removeMediaItem(at)
            running.addMediaSource(at, source(active, swapped))
        }
    }

    private fun applyWindow(active: Account, target: List<String>) {
        val running = player ?: return
        val ready = target.takeWhile { it in prepared }
        if (ready.isEmpty()) return
        val held = (0 until running.mediaItemCount).map { running.getMediaItemAt(it).mediaId }
        val playing = running.currentMediaItem?.mediaId
        val plan = planWindow(held, playing, ready)
        if (plan.replace) {
            val start = if (queue.committed.positionTicks > 0) queue.committed.positionTicks / Ticks.PER_MILLISECOND else 0
            running.setMediaSources(plan.add.map { source(active, prepared.getValue(it)) }, 0, start)
            running.prepare()
        } else {
            if (plan.removeAfter > 0) running.removeMediaItems(held.size - plan.removeAfter, held.size)
            if (plan.removeBefore > 0) running.removeMediaItems(0, plan.removeBefore)
            if (plan.add.isNotEmpty()) running.addMediaSources(plan.add.map { source(active, prepared.getValue(it)) })
        }
        followQueue(running)
        updateOutputLabel()
    }

    private fun source(active: Account, track: PreparedTrack) = run {
        val ticks = track.decision.mediaSource.runTimeTicks?.takeIf { it > 0 }
            ?: tracks[track.media]?.durationTicks?.takeIf { it > 0 }
        val lengthUs = ticks?.div(10)?.takeIf { it > 0 } ?: C.TIME_UNSET
        DefaultMediaSourceFactory(context, MusicExtractorsFactory(lengthUs))
            .apply { if (!track.local) setDataSourceFactory(PlaybackMedia.httpFactory(active.server, track.decision)) }
            .createMediaSource(
                ExoItem.Builder()
                    .setUri(track.decision.url)
                    .setMediaId(track.entry)
                    .setMimeType(if (track.decision.method == PlayMethod.Transcode) MimeTypes.APPLICATION_M3U8 else null)
                    .setMediaMetadata(metadata(shownTracks()[track.media]))
                    .build()
            )
    }

    private fun metadata(track: MusicTrack?) = MediaMetadata.Builder()
        .setTitle(track?.title)
        .setArtist(track?.artist)
        .setAlbumTitle(track?.album)
        .setArtworkUri(track?.artUrl?.let(Uri::parse))
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setIsPlayable(true)
        .build()

    private fun updateOutputLabel() {
        val entry = player?.currentMediaItem?.mediaId ?: return
        val track = prepared[entry] ?: return
        val facts = musicOutputFacts(
            track.decision.mediaSource,
            track.decision.method,
            currentRoute(),
            ceiling,
            track.decision.transcodeReasons
        )
        val said = if (track.media in converted && facts.converted) {
            facts.copy(reason = tr("The original file didn't open, so the server converts it."))
        } else {
            facts
        }
        publish { it.copy(output = said) }
    }

    private fun currentRoute(): String {
        if (castAttached() != null) return "cast"
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val types = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map(AudioDeviceInfo::getType)
        return when {
            types.any { it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } -> "bluetooth"
            types.any { it == AudioDeviceInfo.TYPE_USB_HEADSET || it == AudioDeviceInfo.TYPE_USB_DEVICE } -> "usb"
            types.any { it == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it == AudioDeviceInfo.TYPE_WIRED_HEADSET } -> "wired"
            else -> "device"
        }
    }

    private fun createOutput() {
        val created = newPlayer(context)
        player = created
        endedHandled = false
        created.addListener(listener)
        ticker = scope.launch { tick() }
        remoteTarget()?.setPlayer(this, remoteBridge)
        syncHost()?.let { host ->
            host.bindRenderer(this, syncBridge)
            syncUpdates = scope.launch { host.state.collect { publish() } }
        }
        publish()
    }

    /** Incoming group corrections bypass the viewer/OS command functions, so they never echo. */
    internal val syncBridge = object : SyncRenderer {
        override val sourceIdentity: Any get() = player ?: this
        override fun snapshot(): SyncRendererState {
            val running = player
            val q = queue.committed
            val media = q.entries.firstOrNull { it.id == q.current }?.media.orEmpty()
            val matches = running?.currentMediaItem?.mediaId == q.current
            val isPrepared = running != null && running.playbackState == Player.STATE_READY
            val unsuppressed = running?.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            val available = matches && isPrepared && unsuppressed
            val duration = durationMs()?.let(::millisecondsToSyncTicks) ?: 0
            val position = running?.currentPosition?.coerceAtLeast(0)?.let(::millisecondsToSyncTicks)
            val preparedTrack = running?.currentMediaItem?.mediaId?.let(prepared::get)
            return SyncRendererState(
                media,
                position ?: 0,
                duration,
                ready = available && position != null,
                buffering = !matches || running?.playbackState == Player.STATE_BUFFERING || !unsuppressed,
                playing = matches && running?.isPlaying == true,
                seekable = syncSourceEligible(
                    duration,
                    matches && running?.isCurrentMediaItemSeekable == true && preparedTrack?.decision?.mediaSource != null,
                    preparedTrack?.decision?.mediaSource?.liveStreamId != null,
                    preparedTrack?.decision?.mediaSource?.isInfiniteStream == true,
                    // This gateway negotiates server sources; downloaded Audio uses the local video host.
                    offline = false
                ),
                // Exact encoded-output rates have not been qualified. Use the required bounded seek fallback.
                rateSupported = false,
                playlistItemId = running?.currentMediaItem?.mediaId,
                playWhenReady = matches && running?.playWhenReady == true,
                native = running?.takeIf { BuildConfig.DEBUG }?.let {
                    SyncNativeRendererState(
                        System.identityHashCode(it).toLong(),
                        it.playbackState,
                        it.playWhenReady,
                        it.playbackSuppressionReason,
                        it.isLoading,
                        it.currentPosition,
                        it.bufferedPosition,
                        it.totalBufferedDuration
                    )
                }
            )
        }

        override fun apply(positionTicks: Long?, playing: Boolean?, rate: Double): Boolean =
            applyPosition(positionTicks, playing, rate, null)

        override fun correct(positionTicks: Long, playing: Boolean, rate: Double, sampledAtMillis: Long): Boolean =
            applyPosition(positionTicks, playing, rate, sampledAtMillis)

        private fun applyPosition(requestedTicks: Long?, playing: Boolean?, rate: Double, sampledAtMillis: Long?): Boolean {
            val running = player ?: return false
            if (group() != null) {
                // A preloaded local album must not advance or repeat while membership is being acquired.
                running.repeatMode = Player.REPEAT_MODE_OFF
                val after = running.currentMediaItemIndex + 1
                if (after in 0 until running.mediaItemCount) running.removeMediaItems(after, running.mediaItemCount)
            }
            if (running.currentMediaItem?.mediaId != queue.committed.current) {
                running.playWhenReady = false
                return false
            }
            val positionTicks = if (sampledAtMillis != null && requestedTicks != null) {
                app.pictureshow.core.sync.syncCorrectionPosition(
                    running.currentPosition.coerceAtLeast(0) * Ticks.PER_MILLISECOND,
                    requestedTicks,
                    playing == true,
                    sampledAtMillis,
                    SystemClock.elapsedRealtime(),
                    durationMs()?.let(::millisecondsToSyncTicks) ?: 0,
                    resolutionTicks = Ticks.PER_MILLISECOND
                )
            } else {
                requestedTicks
            }
            val positionChanged = positionTicks != null &&
                kotlin.math.abs(running.currentPosition - positionTicks / Ticks.PER_MILLISECOND) > 1
            if (positionChanged) {
                running.seekTo((requireNotNull(positionTicks) / Ticks.PER_MILLISECOND).coerceAtLeast(0))
            }
            if (running.playbackParameters.speed != rate.toFloat()) running.setPlaybackSpeed(rate.toFloat())
            if (playing != null) {
                applySession(if (playing) "viewer-play" else "viewer-pause")
                if (running.playWhenReady != playing) running.playWhenReady = playing
            }
            val localPause = playing == false && group() == null
            if (positionChanged || localPause) {
                val entry = queue.committed.current
                val generation = queue.committed.generation
                val at = running.currentPosition.coerceAtLeast(0).let(::millisecondsToSyncTicks) ?: return positionChanged
                enqueue {
                    if (
                        player !== running ||
                        queue.committed.current != entry ||
                        queue.committed.generation != generation ||
                        (localPause && group() != null)
                    ) {
                        return@enqueue
                    }
                    val owner = account ?: return@enqueue
                    // A paused seek emits no onIsPlayingChanged callback. Persist its actual masked
                    // renderer position, and always refresh it on Leave even if the slot was paused.
                    store.savePosition(owner, MusicPosition(entry, at))
                    if (localPause && !queue.committed.paused) {
                        commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
                    }
                }
            }
            return positionChanged
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: ExoItem?, reason: Int) {
            val entry = mediaItem?.mediaId ?: return
            endedHandled = false
            val previous = reports.viewing
            val leaving = tracks[previous?.media]?.durationTicks ?: 0
            val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val track = prepared[entry]
            val again = converting == entry && previous?.entry == entry && track?.decision?.method == PlayMethod.Transcode
            converting = null
            if (track != null && previous != null && again) {
                viewings[previous.serial] = track
                updateOutputLabel()
                return
            }
            if (track != null) {
                report(MusicReportEvent("load", entry, track.media, ticks = lastTicks, natural = natural, durationTicks = leaving))
                reports.viewing?.let { viewings[it.serial] = track }
                if (player?.isPlaying == true) report(MusicReportEvent("playing", ticks = 0))
            }
            lastTicks = 0
            if (natural && group() == null) {
                preparing?.cancel()
                pendingTransitions++
                val output = player
                enqueue {
                    if (player !== output) return@enqueue
                    pendingTransitions--
                    if (group() == null) {
                        commit { QueueEvent("end", revision = it.revision, generation = it.generation, completion = it.completion) }
                    }
                    // A window held back while the player ran ahead is applied once its ends have caught up, even when
                    // this end changed nothing (so a viewer's edit made meanwhile still reaches the player).
                    if (pendingTransitions == 0 && windowHeldBack) sync()
                }
            }
            updateOutputLabel()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            publish()
            if (reports.viewing == null) return
            val at = currentTicks()
            report(if (isPlaying) MusicReportEvent("playing", ticks = at) else MusicReportEvent("progress", ticks = at, paused = true))
            if (!isPlaying) scope.launch { savePosition() }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            publish()
            if (playbackState == Player.STATE_ENDED && !endedHandled) {
                endedHandled = true
                val endingGroup = group()
                val endingPlayer = player
                val endingBinding = binding
                val generation = endingGroup?.membership?.generation ?: -1
                val entryId = endingGroup?.membership?.queue?.current?.playlistItemId
                enqueue {
                    if (binding != endingBinding || player !== endingPlayer) return@enqueue
                    if (endingGroup != null) {
                        if (endingPlayer == null ||
                            endingGroup.rendererEnded(this@MusicHost, syncBridge, endingPlayer, generation, entryId)
                        ) {
                            return@enqueue
                        }
                        // SYN-08: membership stays (the group stops waiting for this device); this stop only tears down local audio/reporting.
                        endOutput("stop")
                        return@enqueue
                    }
                    if (group() != null) return@enqueue
                    endedHandled = false
                    commit { QueueEvent("end", revision = it.revision, generation = it.generation, completion = it.completion) }
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) return
            val cause = when (reason) {
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "focus-lost"
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "noisy"
                else -> return
            }
            enqueue {
                applySession(cause)
                if (groupTransport("pause")) return@enqueue
                // Another app taking the sound from music that is already paused changes nothing.
                if (queue.committed.paused) return@enqueue
                commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
            }
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            // The player itself holds and resumes for a transient loss; this records why, for the viewer-pause rule.
            enqueue { applySession(if (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) "interruption-ended" else "interrupted") }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (group() != null) {
                enqueue {
                    report(MusicReportEvent("stop", ticks = currentTicks(), failed = true))
                    failCurrent()
                }
                return
            }
            val cause = error.cause
            when {
                cause is HttpDataSource.InvalidResponseCodeException && cause.responseCode == 401 -> enqueue { revoked() }

                error.errorCode in NETWORK_ERRORS -> {
                    val failed = player?.currentMediaItem?.mediaId
                    enqueue {
                        savePosition()
                        // A stream that drops in a queue with downloads in it follows the offline rule, not a bare pause.
                        if (unreachable(failed, always = false)) return@enqueue
                        commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
                        publish { it.copy(message = tr("Lost the connection. Your place is saved: press Play to try again.")) }
                    }
                }

                else -> {
                    val failed = player?.currentMediaItem?.mediaId
                    val at = currentTicks()
                    enqueue {
                        // The viewer went on to another song just then: it isn't the one that failed.
                        if (failed != null && failed != queue.committed.current) return@enqueue
                        if (convertInstead(failed, at)) return@enqueue
                        failCurrent()
                    }
                }
            }
        }
    }

    private var lastTicks = 0L

    /** Where the song is. A player that is empty while its song is asked for again says zero; the queue still knows. */
    private fun currentTicks(): Long {
        val running = player ?: return 0
        return if (running.mediaItemCount > 0) running.currentPosition * Ticks.PER_MILLISECOND else queue.committed.positionTicks
    }

    private suspend fun tick() {
        var sinceReport = 0L
        var sincePosition = 0L
        while (true) {
            delay(1_000)
            val running = player ?: return
            if (!running.isPlaying) continue
            lastTicks = currentTicks()
            sinceReport += 1_000
            sincePosition += 1_000
            if (sinceReport >= PROGRESS_REPORT_MS) {
                sinceReport = 0
                report(MusicReportEvent("progress", ticks = lastTicks))
            }
            if (sincePosition >= POSITION_SAVE_MS) {
                sincePosition = 0
                savePosition()
            }
            remoteBridge.report()
        }
    }

    private suspend fun savePosition() {
        val active = account ?: return
        val running = player ?: return
        store.savePosition(active, MusicPosition(running.currentMediaItem?.mediaId ?: queue.committed.current, currentTicks()))
    }

    private fun report(event: MusicReportEvent) {
        val active = account ?: return
        reports = reduceMusicReport(reports, event)
        reports.effects.forEach { effect -> send(active, effect) }
    }

    private fun send(active: Account, effect: MusicReportEffect) {
        val track = viewings[effect.serial]
        val decision = track?.decision
        // Reports leave in the order they happened, on a queue of their own, so a slow server can't hold the player.
        reportJobs.trySend {
            if (track != null && track.local) {
                // A downloaded listen is written down here and synced later, never sent live (MUS-10, OFF-08).
                local?.report(active, effect.media, effect.serial, effect.report, effect.ticks, decision?.mediaSource?.runTimeTicks)
            } else if (decision != null) {
                when (effect.report) {
                    "start" -> gateway.start(active, progressInfo(decision, effect))

                    "progress" -> gateway.progress(active, progressInfo(decision, effect))

                    else -> gateway.stopped(
                        active,
                        PlaybackStopInfo(
                            itemId = effect.media,
                            mediaSourceId = decision.mediaSource.id,
                            playSessionId = decision.playSessionId,
                            positionTicks = effect.ticks,
                            failed = effect.failed
                        )
                    )
                }
            }
        }
        if (effect.report == "stopped") viewings.remove(effect.serial)
    }

    private val reportJobs = Channel<suspend () -> Unit>(Channel.UNLIMITED).also { channel ->
        scope.launch {
            for (job in channel) {
                runCatching { job() }
            }
        }
    }

    private fun progressInfo(decision: PlayDecision, effect: MusicReportEffect) = PlaybackProgressInfo(
        itemId = effect.media,
        mediaSourceId = decision.mediaSource.id,
        playSessionId = decision.playSessionId,
        playMethod = decision.method,
        positionTicks = effect.ticks,
        isPaused = effect.paused
    )

    private fun applySession(op: String) {
        session = reduceMusicSession(session, MusicSessionEvent(op))
    }

    private suspend fun endOutput(cause: String, ticks: Long = currentTicks()) {
        applySession(cause)
        val active = account
        if (player != null && active != null) {
            store.savePosition(active, MusicPosition(queue.committed.current, ticks))
            commit { QueueEvent("pause", revision = it.revision, generation = it.generation) }
            commit { QueueEvent("position", revision = it.revision, generation = it.generation, ticks = ticks) }
        }
        teardown()
    }

    private suspend fun endPlayedOut(active: Account) {
        val ended = tracks[reports.viewing?.media]?.durationTicks ?: 0
        report(MusicReportEvent("ended", ticks = currentTicks(), natural = true, durationTicks = ended))
        applySession("stop")
        store.savePosition(active, MusicPosition(queue.committed.current, 0))
        teardown()
    }

    private fun teardown() {
        pendingTransitions = 0
        windowHeldBack = false
        preparing?.cancel()
        ticker?.cancel()
        syncUpdates?.cancel()
        syncUpdates = null
        val running = player ?: return publish()
        report(MusicReportEvent("stop", ticks = currentTicks()))
        player = null
        remoteTarget()?.clearPlayer(this)
        syncHost()?.clearRenderer(this)
        running.removeListener(listener)
        running.stop()
        running.clearMediaItems()
        mediaSession?.release()
        mediaSession = null
        controller?.let(MediaController::releaseFuture)
        controller = null
        running.release()
        if (remoteMusic() == null) context.stopService(Intent(context, MusicPlaybackService::class.java))
        prepared.clear()
        publish { it.copy(output = null) }
    }

    // The session service's side.

    internal fun openSession(service: MusicPlaybackService, build: (Player) -> MediaSession): MediaSession? {
        mediaSession?.let { return it }
        val running = player ?: return null
        val created = build(MusicSessionPlayer(running, this))
        mediaSession = created
        return created
    }

    internal fun closeSession(session: MediaSession) {
        if (mediaSession === session) mediaSession = null
    }

    internal fun attachController(future: ListenableFuture<MediaController>) {
        controller?.let(MediaController::releaseFuture)
        controller = future
    }

    internal fun appContext(): Context = context

    internal fun hasNext(): Boolean =
        remoteMusic()?.state?.value?.let { it.queue.lastOrNull()?.entry != it.cast?.observed?.entry || it.repeat == "all" }
            ?: group()?.membership?.queue?.let {
                it.currentIndex + 1 < it.entries.size || it.repeatMode == "RepeatAll"
            } ?: queue.committed.let { q ->
            q.current != null && (musicUpcoming(q).isNotEmpty() || q.repeat == "all")
        }

    internal val remoteBridge = object : RemotePlayerBridge {
        override fun pause() = this@MusicHost.pause()

        override fun unpause() = this@MusicHost.play()

        override fun report() {
            val running = player ?: return
            val q = queue.committed
            val media = q.entries.firstOrNull { it.id == q.current }?.media ?: return
            remoteTarget()?.report(
                this@MusicHost,
                app.pictureshow.core.control.RemoteViewing(
                    media,
                    ready = running.playbackState == Player.STATE_READY,
                    durationTicks = (durationMs() ?: 0) * Ticks.PER_MILLISECOND,
                    ticks = currentTicks(),
                    paused = !running.playWhenReady,
                    canSeek = running.isCurrentMediaItemSeekable
                )
            )
        }

        override fun seekTo(positionMs: Long) = this@MusicHost.seekTo(positionMs)

        override fun stop() = this@MusicHost.stop()

        override fun next(item: String?) = this@MusicHost.next()

        override fun previous(): Boolean {
            this@MusicHost.previous()
            return true
        }

        override fun enqueue(items: List<String>, next: Boolean): Boolean {
            val active = account ?: return false
            scope.launch {
                // Only tracks join a music queue; the reply to the phone is the queue it reads back.
                val rows = (gateway.items(active, items) as? ClientResult.Success)?.value?.associateBy(MediaItem::id) ?: return@launch
                val tracks = items.mapNotNull(rows::get).filter { it.type == "Audio" }.map(active::musicTrack)
                if (next) playNext(active, tracks) else append(active, tracks)
            }
            return true
        }

        override fun audio(index: Int) = Unit

        override fun subtitle(index: Int) = Unit
    }

    // Last, so a step that runs at once finds every property above already built.
    init {
        scope.launch {
            for (job in jobs) {
                // One failed step mustn't end the only road the queue has.
                try {
                    job()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // Not shown: a log line.
                    android.util.Log.w("MusicHost", "A music step failed", failure)
                }
            }
        }
        local?.let { files ->
            scope.launch {
                files.changes
                    .map { account?.let(files::downloaded) }
                    .distinctUntilChanged()
                    .collect {
                        enqueue {
                            readDownloads()
                            account?.let(::adoptDownloads)
                            publish()
                        }
                    }
            }
        }
        scope.launch {
            accounts.load()
            accounts.snapshots
                .distinctUntilChangedBy {
                    Triple(it.currentAccount?.key, it.currentAccount?.accessToken, it.privateStateOwners.map(Account::key))
                }
                .collect {
                    // The one step that always runs: it is what moves the queue to the next account.
                    jobs.trySend { bindLatest() }
                }
        }
    }
}

/** A song as the Cast queue names it. Cast carries no artist or album ids, so they come from the song this device already [known]. */
internal fun castTrack(item: CastViewedItem, known: MusicTrack?) = MusicTrack(
    item.itemId,
    item.title.orEmpty(),
    artist = item.artist,
    album = item.album,
    albumId = known?.albumId,
    artUrl = item.imageUrl,
    durationTicks = known?.durationTicks,
    artistId = known?.artistId,
    albumArtistId = known?.albumArtistId
)

/** A Cast receiver can't open this device's files, so a saved-art file URI is sent as no art. */
private fun castArt(url: String?): String? = url?.takeUnless { it.startsWith("file:") }

private val NETWORK_ERRORS = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT,
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED
)

/**
 * The music output. No video or text tracks: art inside a file is not worth a decoder, and background audio holds none
 * (MUS-11). The player owns focus, ducking and the headphone rule, and tells the host what it did.
 */
internal fun createMusicPlayer(context: Context): ExoPlayer {
    val player = ExoPlayer.Builder(context, PictureshowRenderersFactory(context, passthroughEnabled = false))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        .build()
    return player
}

/** Binding starts the service, and Media3 takes it to the foreground once something plays. */
private fun connectMusicService(host: MusicHost) {
    val context = host.appContext()
    host.attachController(
        MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicPlaybackService::class.java))).buildAsync()
    )
}
