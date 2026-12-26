/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import app.pictureshow.core.ApiTimeouts
import app.pictureshow.core.DETAIL_PENDING_LABEL_GRACE_MILLIS
import app.pictureshow.core.DETAIL_READY_AFTER_PENDING_CUE_MILLIS
import app.pictureshow.core.DetailFailurePresentation
import app.pictureshow.core.DetailPendingFeedback
import app.pictureshow.core.DetailReadyFeedback
import app.pictureshow.core.MediaItem
import app.pictureshow.core.detailActionDescription
import app.pictureshow.core.detailFailureKey
import app.pictureshow.core.detailHeldActionLabel
import app.pictureshow.core.detailPendingPlainLabel
import app.pictureshow.core.detailPendingPresentationLabel
import app.pictureshow.core.detailPendingPresentationVisible
import app.pictureshow.core.detailPlayedRequestNotice
import app.pictureshow.core.detailPlaysAgain
import app.pictureshow.core.detailReadHasFailure
import app.pictureshow.core.detailReadyCue
import app.pictureshow.core.detailRequestedActionLabel
import app.pictureshow.core.detailUnavailableActionLabel
import app.pictureshow.core.episodeCode
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isMissing
import app.pictureshow.core.isWatched
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.offline.OfflineDetailSource
import app.pictureshow.core.offline.OfflineServerReach
import app.pictureshow.core.offline.offlineDetailPlaySource
import app.pictureshow.core.presentDetailFailure
import app.pictureshow.core.resumeLabel
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.seasonPageEpisode
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val NOTICE_MILLIS = 6_000L

/** What the page says for a few seconds. Each has a name, because the page asks which one is up. */
internal enum class TouchDetailNotice {
    RequestExpired,
    WhenLoaded,
    CouldNotSave,
    CouldNotSaveReload,
    NoEpisodes,
    ChangesLater,
    ReloadFirst,
    AlreadyWatched,
    AlreadyUnwatched,

    /** Said by a server-only action when the server is known to be out of reach: it explains rather than failing or looking live. */
    TvNeedsServer,
    StreamNeedsServer,
    StreamNotLoaded;

    val text: String
        get() = when (this) {
            RequestExpired -> tr("The request expired. Try again when the item loads.")
            WhenLoaded -> tr("Actions will be available when the item loads.")
            CouldNotSave -> tr("The request could not be saved. Try again.")
            CouldNotSaveReload -> tr("The request could not be saved. Reload the item and try again.")
            NoEpisodes -> tr("No playable episodes are available.")
            ChangesLater -> tr("Changes will be available when loading finishes.")
            ReloadFirst -> tr("Reload the item before changing it.")
            AlreadyWatched -> detailPlayedRequestNotice(wanted = true, current = true).orEmpty()
            AlreadyUnwatched -> detailPlayedRequestNotice(wanted = false, current = false).orEmpty()
            TvNeedsServer -> tr("Play on TV needs your server, and Pictureshow can't reach it right now.")
            StreamNeedsServer -> tr("Streaming needs your server, and Pictureshow can't reach it right now. The download still plays.")
            StreamNotLoaded -> tr("The server hasn't answered yet. Try again in a moment, or play the download.")
        }
}

private val needServer = setOf(TouchDetailNotice.TvNeedsServer, TouchDetailNotice.StreamNeedsServer, TouchDetailNotice.StreamNotLoaded)

private fun notLoaded() = tr("The server has not finished loading. Retry to reload the item.")

/** A ready download of this title: the page's Play, Resume and Play from start use it, starting at [startTicks]. */
internal data class TouchDetailLocal(val startTicks: Long, val play: (fromStart: Boolean) -> Unit)

/** What is left of a downloaded title from [startTicks], or where it stopped when its length is unknown. */
private fun localResumeLabel(item: MediaItem?, startTicks: Long): String =
    item?.let { app.pictureshow.core.detailPillTimeLeft(it.copy(userData = it.userData.copy(playbackPositionTicks = startTicks))) }
        ?.let { tr("Resume") + " · " + it } ?: resumeLabel(startTicks)

/** Why a Play is disabled once another was accepted: the label keeps its plain name, so a reader hears the reason here. */
private fun otherPlayRequested() = tr("Disabled, another play is already requested")

/** A button's words, and the name drawn alone over a quiet "when ready" where they say that. */
internal data class TouchWording(val text: String, val name: String = text)

/** One slot of the action grid. [reserve] holds every wording Play can take, so a label change never moves a neighbor. */
internal data class TouchDetailAction(
    val target: String,
    val label: String,
    val reserve: List<TouchWording> = emptyList(),
    val enabled: Boolean,
    val state: String?,
    val onClick: () -> Unit,
    /** Accepted, and still to be done: the label is its requested wording. */
    val requested: Boolean = false,
    /** Known to be on: watched, or a favorite. */
    val on: Boolean = false,
    /** The name alone while [label] says "when ready"; null otherwise. */
    val waiting: String? = null,
    val visible: Boolean = true,
    val icon: String? = null
)

internal data class TouchDetailPresentation(
    val header: MediaItem?,
    val recovery: Boolean,
    val retryWorking: Boolean,
    val failure: String?,
    val writeFailure: String?,
    val status: String?,
    /** The status only says what the page is doing by itself: readable to a screen reader, drawn as nothing. */
    val statusPassive: Boolean,
    val cue: String,
    val additions: List<String>,
    val actions: List<TouchDetailAction>,
    val onRetry: () -> Unit,
    /** Play uses the download, so a failed read leaves Play live and Retry is no longer the page's one primary. */
    val localPlay: Boolean = false,
    /** Stream from server instead: deliberate, and it explains itself when it can't work. Null without a ready download. */
    val streamInstead: (() -> Unit)? = null,
    val abandon: () -> Unit,
    /** The episode a Season page's Favorite, Download and Mark watched act on; null on every other page. */
    val marked: MediaItem? = null
)

private data class TouchDetailCommand(val generation: Int, val mutation: Boolean, val action: () -> Unit)

/**
 * CAT-08..13 in touch form. Touch has no focus or key queue, so a tap during the wait captures its request
 * here, with the desired value, and an ordered consumer runs it once the page is fresh. The composition owns
 * the consumer, so leaving the destination drops anything not yet started.
 */
@Composable
internal fun rememberTouchDetailPresentation(
    state: CatalogDetailState,
    origin: MediaItem?,
    onPlayed: () -> Unit,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (MediaItem, Boolean) -> Unit,
    onPlayOnTv: (MediaItem) -> Unit,
    onPlayedRequest: () -> Unit,
    local: TouchDetailLocal? = null,
    server: OfflineServerReach = OfflineServerReach.unknown,
    /** CAT-06b: marks the episode a Season page's Play names; null marks the season. */
    onEpisodeMark: ((MediaItem, Boolean) -> Unit)? = null
): TouchDetailPresentation {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle == Lifecycle.State.RESUMED
    val context = LocalContext.current
    val accessibility = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }

    // Every loading frame guards commands: taps are captured, so nothing is lost, and nothing acts on stale data.
    val waiting = state.playbackPending || (state.loading && state.error == null)
    var mutationDataReady by remember {
        mutableStateOf(!state.loading && !state.playbackPending && state.error == null && state.item != null)
    }
    var recoveryMessage by remember { mutableStateOf<String?>(null) }
    var pendingExpired by remember { mutableStateOf(false) }
    var expiryReported by remember { mutableStateOf(false) }
    var retryWorking by remember { mutableStateOf(false) }
    var retryBudget by remember { mutableIntStateOf(0) }
    var commandNotice by remember { mutableStateOf<TouchDetailNotice?>(null) }
    var waitHadRequest by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(state.playbackPending) }
    var frozenHeader by remember { mutableStateOf<MediaItem?>(null) }
    var cue by remember { mutableStateOf("") }

    val readFailure = detailReadHasFailure(state.readFailed, state.error, mutationDataReady)
    val readSettled = !state.loading && state.error == null && !state.readFailed && (!state.playbackPending || state.readSucceeded)
    val recoveryActive = !readSettled && (recoveryMessage != null || readFailure || (pendingExpired && waiting))
    SideEffect {
        if (readFailure && state.error != null) recoveryMessage = state.error
        if (readSettled) {
            if (pendingExpired && recoveryMessage != null) commandNotice = null
            recoveryMessage = null
            pendingExpired = false
        }
        if (state.loading || waiting || state.readFailed) {
            mutationDataReady = false
        } else if (state.error == null && state.item != null) {
            mutationDataReady = true
            if (commandNotice == TouchDetailNotice.ChangesLater) commandNotice = null
        }
        if (state.playbackPending && state.error == null) returning = true
    }

    val item = state.item ?: origin.takeIf { waiting || recoveryActive }
    SideEffect { if (returning && waiting && frozenHeader == null) frozenHeader = state.item ?: origin }
    val header = frozenHeader ?: item
    val fresh = !waiting && !recoveryActive
    // CAT-06b: marking the episode a Season page's Play names keeps the page on it, so the same button takes the mark back;
    // coming back from the player moves on to the next one.
    var heldEpisode by rememberSaveable(state.selectedSeasonId) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.playbackPending) { if (state.playbackPending) heldEpisode = null }
    val playItem = touchDetailPlayItem(state, heldEpisode).takeIf { fresh }
    val marked = if (onEpisodeMark == null) null else seasonPageEpisode(state.item, state.episodes, heldEpisode, state.nextUp)
    // A new returning model deliberately clears stale data; the route still names what this page can do.
    val pendingItem = state.item ?: origin
    val pendingCanPlay = when (pendingItem?.type) {
        "Movie", "Episode", "Video" -> pendingItem?.isMissing != true
        "Series" -> state.nextUp.isNotEmpty() || state.episodes.isNotEmpty() || !pendingItem.isEmptyContainer
        "Season" -> state.episodes.isNotEmpty() || !pendingItem.isEmptyContainer
        else -> false
    }

    var commandGeneration by remember { mutableIntStateOf(0) }
    val commands = remember { Channel<TouchDetailCommand>(Channel.BUFFERED) }
    var readyQueued by remember { mutableStateOf(emptySet<String>()) }
    var playQueued by remember { mutableStateOf<String?>(null) }
    var pendingQueued by remember { mutableStateOf(emptySet<String>()) }

    val latestError by rememberUpdatedState(state.error)
    val latestBusy by rememberUpdatedState(state.busy)
    val latestItem by rememberUpdatedState(state.item)
    val latestEpisodes by rememberUpdatedState(state.episodes)

    // The episode is the one Play named when the button was pressed, which a tap that waits its turn keeps.
    // A lambda, not a local fun: two references to one local fun count as equal, so rememberUpdatedState would keep the first.
    val mark: (MediaItem?, Boolean) -> Unit = { episode, watched ->
        if (episode != null) {
            if (watched) heldEpisode = episode.id
            onEpisodeMark?.invoke(episode, watched)
        } else if (watched) {
            onPlayed()
        } else {
            onFavorite()
        }
    }
    val latestResumed by rememberUpdatedState(resumed)
    val latestPlayItem by rememberUpdatedState(playItem)
    val latestPlaybackReady by rememberUpdatedState(fresh && !state.loading && state.error == null)
    val latestMutationReady by rememberUpdatedState(fresh && !state.readFailed && mutationDataReady && !state.loading && state.item != null)
    val latestMark by rememberUpdatedState(mark)
    val latestOnPlay by rememberUpdatedState(onPlay)
    // PLAY-17: back from this title's natural end, Play reads "Play again", starts at the beginning, and From start goes.
    val playsAgain = pendingItem?.let { detailPlaysAgain(it, state.finishedLine != null) } == true
    val latestPlaysAgain by rememberUpdatedState(playsAgain)
    val latestOnPlayOnTv by rememberUpdatedState(onPlayOnTv)

    LaunchedEffect(Unit) {
        for ((generation, mutation, command) in commands) {
            snapshotFlow {
                generation != commandGeneration ||
                    (latestError != null && (!mutation || !latestMutationReady)) ||
                    ((if (mutation) latestMutationReady else latestPlaybackReady) && !latestBusy && latestResumed)
            }.first { it }
            if (generation == commandGeneration) {
                if (latestError == null || (mutation && latestMutationReady)) {
                    command()
                } else {
                    commandNotice = TouchDetailNotice.CouldNotSaveReload
                }
            }
            // Give optimistic busy/loading state a composition before taking another command.
            repeat(2) { withFrameNanos { } }
        }
    }

    fun abandon() {
        commandGeneration++
        readyQueued = emptySet()
        playQueued = null
        pendingQueued = emptySet()
    }

    fun expirePending() {
        val hadRequest = waitHadRequest
        abandon()
        expiryReported = true
        pendingExpired = true
        recoveryMessage = notLoaded()
        commandNotice = if (hadRequest) TouchDetailNotice.RequestExpired else TouchDetailNotice.WhenLoaded
    }

    // A new playback exit starts over. A plain reload does not: a change queued behind a busy write still runs after it.
    LaunchedEffect(state.playbackPending) {
        if (state.playbackPending) {
            commandGeneration++
            readyQueued = emptySet()
        }
    }
    LaunchedEffect(waiting) {
        if (waiting) {
            waitHadRequest = false
            commandNotice = null
            pendingExpired = false
            expiryReported = false
        } else {
            playQueued = null
            pendingQueued = emptySet()
        }
    }
    // Retry owns a new budget; the model's own deadline and this one end in the same recovery state.
    LaunchedEffect(waiting, retryBudget) {
        if (waiting) {
            delay(ApiTimeouts.REQUEST_MILLIS)
            if (latestError == null && !expiryReported) expirePending()
        }
    }
    LaunchedEffect(state.loading, state.error, state.readAttempt) {
        if (!state.loading || state.error != null) retryWorking = false
    }
    LaunchedEffect(commandNotice) {
        val notice = commandNotice
        if (notice != null) {
            cue = notice.text
            delay(NOTICE_MILLIS)
            commandNotice = null
        }
    }
    LaunchedEffect(state.error) {
        if (state.error == null && commandNotice in setOf(TouchDetailNotice.CouldNotSaveReload, TouchDetailNotice.ReloadFirst)) {
            commandNotice = null
        }
    }

    fun capture(requested: String, command: () -> Unit): Boolean {
        val generation = commandGeneration
        val accepted = !pendingExpired &&
            !expiryReported &&
            commands.trySend(TouchDetailCommand(generation, false, command)).isSuccess
        if (accepted) {
            waitHadRequest = true
            cue = requested
        } else {
            commandNotice = TouchDetailNotice.RequestExpired
            pendingExpired = true
        }
        return accepted
    }

    var askingWholeShow by rememberSaveable(item?.id) { mutableStateOf(false) }

    fun alreadyMarked(watched: Boolean) = if (watched) TouchDetailNotice.AlreadyWatched else TouchDetailNotice.AlreadyUnwatched

    /** Ready controls stay live while a write is busy: a tap joins the same ordered consumer. */
    fun queueReadyMutation(watched: Boolean) {
        if (!mutationDataReady) {
            commandNotice = if (state.error != null) TouchDetailNotice.ReloadFirst else TouchDetailNotice.ChangesLater
            return
        }
        val episode = marked
        val offered = episode ?: state.item ?: return
        val target = if (watched) "played" else "favorite"
        if (target in readyQueued) return
        val desired = if (watched) !offered.isWatched else !offered.userData.isFavorite
        val queued = commands.trySend(
            TouchDetailCommand(commandGeneration, true) {
                readyQueued = readyQueued - target
                val current = if (episode != null) latestEpisodes.firstOrNull { it.id == episode.id } else latestItem
                if (current != null) {
                    if (watched && !current.isEmptyContainer) {
                        if (desired != current.isWatched) latestMark(episode, true) else commandNotice = alreadyMarked(desired)
                    }
                    if (!watched && current.userData.isFavorite != desired) latestMark(episode, false)
                }
            }
        )
        if (queued.isFailure) {
            commandNotice = TouchDetailNotice.CouldNotSave
        } else {
            readyQueued = readyQueued + target
            if (watched) onPlayedRequest()
            commandNotice = null
        }
    }

    fun runOnFresh(action: (MediaItem) -> Unit) {
        val target = latestPlayItem
        if (latestPlaybackReady) {
            if (target != null) action(target) else commandNotice = TouchDetailNotice.NoEpisodes
        }
    }

    fun capturePlay(target: String, requested: String, action: (MediaItem) -> Unit) {
        if (playQueued == null && capture(requested) { runOnFresh(action) }) playQueued = target
    }

    fun captureMutation(watched: Boolean) {
        val target = if (watched) "played" else "favorite"
        if (target in pendingQueued) return
        val episode = marked
        val offered = episode ?: pendingItem
        val wanted = if (watched) offered?.isWatched != true else offered?.userData?.isFavorite != true
        val accepted = capture(detailRequestedActionLabel(target, true)) {
            val current = if (episode != null) latestEpisodes.firstOrNull { it.id == episode.id } else latestItem
            if (latestPlaybackReady && !latestBusy && current != null) {
                if (watched && !current.isEmptyContainer) {
                    if (wanted != current.isWatched) latestMark(episode, true) else commandNotice = alreadyMarked(wanted)
                }
                if (!watched && current.userData.isFavorite != wanted) latestMark(episode, false)
            }
        }
        if (accepted) {
            pendingQueued = pendingQueued + target
            if (watched) onPlayedRequest()
        }
    }

    // A short read keeps its plain wording; only a wait the viewer can notice says "when ready".
    val presentationVisible = detailPendingPresentationVisible(waiting, resumed, published = true)
    var heldLabels by remember(presentationVisible) { mutableStateOf(false) }
    LaunchedEffect(presentationVisible) {
        if (presentationVisible) {
            delay(DETAIL_PENDING_LABEL_GRACE_MILLIS)
            heldLabels = true
        }
    }

    val pendingEnabled = !recoveryActive && waiting && state.error == null && pendingCanPlay
    val captureOpen = pendingEnabled && !pendingExpired && !expiryReported
    val known = state.item != null
    val watchedNow = (marked ?: pendingItem)?.isWatched == true
    val favoriteNow = (marked ?: pendingItem)?.userData?.isFavorite == true

    fun plain(target: String) = detailPendingPlainLabel(target, known, watchedNow, favoriteNow)

    fun label(target: String, requested: Boolean, pending: String) =
        detailPendingPresentationLabel(heldLabels, requested, captureOpen, plain(target), pending)

    val position = playItem?.userData?.playbackPositionTicks ?: 0L
    val primaryFresh = when {
        playsAgain -> tr("Play again")
        // A show's Play names the episode it starts, as on the TV; the page below shows that episode's title.
        playItem != null && (position > 0 || item?.type in setOf("Series", "Season")) ->
            keepEpisodeCodeTogether(
                app.pictureshow.core.detailPrimaryLabel(requireNotNull(item), playItem).let { label ->
                    // What is left stays; the name of an episode nobody has started is too long for a phone's button.
                    if ((playItem?.userData?.playbackPositionTicks ?: 0) > 0) label else label.substringBefore(" · ")
                }
            )
        else -> detailHeldActionLabel("primary")
    }
    // Play alone, naming no episode, place or time left.
    val plainPlay = !playsAgain &&
        position == 0L &&
        (playItem == null || item?.type != "Series" || playItem.type != "Episode" || episodeCode(playItem) == null)
    // Each way to play says "when ready" while none has been accepted; a download plays now.
    val waits = captureOpen && heldLabels && playQueued == null
    val playWaits = local == null && waits
    val primaryPending = when {
        !captureOpen -> detailUnavailableActionLabel("primary")
        playQueued == "primary" -> detailRequestedActionLabel("primary", true)
        playsAgain -> tr("Play again when ready")
        else -> tr("Play when ready")
    }

    fun played(): String {
        val wording = if ((marked ?: state.item)?.isWatched == true) tr("Mark unwatched") else tr("Mark watched")
        return when {
            recoveryActive -> detailUnavailableActionLabel("played")
            !pendingEnabled && waiting -> if (heldLabels) detailUnavailableActionLabel("played") else plain("played")
            pendingEnabled -> label(
                "played",
                "played" in pendingQueued,
                when {
                    !captureOpen -> detailUnavailableActionLabel("played")
                    "played" in pendingQueued -> detailRequestedActionLabel("played", true)
                    else -> if (watchedNow) tr("Mark unwatched when ready") else tr("Mark watched when ready")
                }
            )
            "played" in readyQueued -> detailRequestedActionLabel("played", true)
            else -> wording
        }
    }

    fun favorite(): String {
        val wording = if ((marked ?: state.item)?.userData?.isFavorite == true) tr("Unfavorite") else tr("Favorite")
        return when {
            recoveryActive -> detailUnavailableActionLabel("favorite")
            !pendingEnabled && waiting -> if (heldLabels) detailUnavailableActionLabel("favorite") else plain("favorite")
            pendingEnabled -> label(
                "favorite",
                "favorite" in pendingQueued,
                when {
                    !captureOpen -> detailUnavailableActionLabel("favorite")
                    "favorite" in pendingQueued -> detailRequestedActionLabel("favorite", true)
                    else -> if (favoriteNow) tr("Unfavorite when ready") else tr("Favorite when ready")
                }
            )
            "favorite" in readyQueued -> detailRequestedActionLabel("favorite", true)
            else -> wording
        }
    }

    val serverOut = server == OfflineServerReach.unreachable

    // Opens the list of places to play; how it should start there is asked in that list.
    fun remote(): TouchDetailAction {
        val requested = playQueued == "on-tv"
        return TouchDetailAction(
            target = "on-tv",
            label = when {
                pendingEnabled && requested -> tr("Play on TV requested")
                waits -> tr("Play on TV when ready")
                else -> tr("Play on TV")
            },
            enabled = when {
                // Tappable so it can say why; a dead control on a page that otherwise works reads as broken.
                serverOut -> true
                pendingEnabled -> captureOpen && (playQueued == null || requested)
                else -> fresh && playItem != null
            },
            state = if (serverOut) {
                tr("Needs your server")
            } else {
                otherPlayRequested().takeIf { pendingEnabled && playQueued != null && !requested }
            },
            requested = pendingEnabled && requested,
            onClick = {
                when {
                    serverOut -> commandNotice = TouchDetailNotice.TvNeedsServer
                    pendingEnabled -> capturePlay("on-tv", tr("Play on TV requested")) { latestOnPlayOnTv(it) }
                    else -> playItem?.let(onPlayOnTv)
                }
            }
        )
    }

    /** A change of [target] was accepted and hasn't been made yet, in step with [played] and [favorite]. */
    fun changeRequested(target: String) = when {
        recoveryActive || !pendingEnabled && waiting -> false
        pendingEnabled -> captureOpen && target in pendingQueued
        else -> target in readyQueued
    }

    val canFreshPlay = fresh && playItem != null

    // One rule for the play slot: once a Play is accepted, every other Play is disabled under its plain name.
    fun playOpen(target: String) = captureOpen && (playQueued == null || playQueued == target)
    val pendingPosition = pendingItem?.userData?.playbackPositionTicks ?: 0L
    val currentItem = marked ?: state.item
    val playedEnabled = when {
        pendingEnabled -> captureOpen
        else -> fresh && currentItem != null && !currentItem.isEmptyContainer
    }
    val favoriteEnabled = if (pendingEnabled) captureOpen else fresh && currentItem != null
    val stateKnown = fresh && currentItem != null
    // P-15: in a Watch together group, a plain Play starts the item for everyone, so it says so.
    val syncGroup = syncGroupForPlay()
    val groupPlay = syncGroup?.let { tr("Play with {group}", "group" to it) }
    val actions = buildList {
        add(
            TouchDetailAction(
                target = "primary",
                label = when {
                    local != null -> when {
                        playsAgain -> tr("Play again")
                        local.startTicks > 0 -> localResumeLabel(item, local.startTicks)
                        else -> tr("Play")
                    }
                    !pendingEnabled -> if (groupPlay != null && plainPlay) groupPlay else primaryFresh
                    playQueued != null && playQueued != "primary" -> if (playsAgain) tr("Play again") else plain("primary")
                    playsAgain -> detailPendingPresentationLabel(
                        heldLabels,
                        playQueued == "primary",
                        captureOpen,
                        tr("Play again"),
                        primaryPending
                    )
                    else -> label("primary", playQueued == "primary", primaryPending)
                },
                // The longest resume wording stands in for any position, so fresh data arriving moves nothing.
                reserve = listOfNotNull(
                    TouchWording(tr("Play")),
                    TouchWording(tr("Resume from {time}", "time" to "0:00:00")),
                    TouchWording(primaryFresh),
                    TouchWording(tr("Play when ready"), tr("Play")),
                    TouchWording(tr("Play again")),
                    TouchWording(tr("Play again when ready"), tr("Play again")),
                    TouchWording(detailRequestedActionLabel("primary", true)),
                    TouchWording(detailUnavailableActionLabel("primary")),
                    groupPlay?.let { TouchWording(it) }
                ),
                enabled = local != null || if (pendingEnabled) playOpen("primary") else canFreshPlay,
                state = otherPlayRequested().takeIf {
                    local == null && pendingEnabled && playQueued != null && playQueued != "primary"
                },
                requested = local == null && pendingEnabled && playQueued == "primary",
                waiting = (if (playsAgain) tr("Play again") else tr("Play")).takeIf { playWaits },
                onClick = {
                    if (local != null) {
                        local.play(playsAgain)
                    } else if (pendingEnabled) {
                        capturePlay("primary", detailRequestedActionLabel("primary", true)) {
                            latestOnPlay(it, resumesOnPress(it, latestPlaysAgain))
                        }
                    } else {
                        playItem?.let { onPlay(it, resumesOnPress(it, playsAgain)) }
                    }
                },
                icon = "play"
            )
        )
        add(
            TouchDetailAction(
                target = "played",
                label = played(),
                enabled = playedEnabled,
                state = detailActionDescription(if (currentItem?.isWatched == true) tr("Watched") else tr("Unwatched"), stateKnown),
                requested = changeRequested("played"),
                on = stateKnown && currentItem?.isWatched == true,
                icon = "check",
                onClick = {
                    // The page's own episode is marked at once; a whole show asks first (CAT-09).
                    if (marked == null && currentItem?.type == "Series") {
                        askingWholeShow = true
                    } else if (pendingEnabled) {
                        captureMutation(true)
                    } else {
                        queueReadyMutation(true)
                    }
                }
            )
        )
        add(
            TouchDetailAction(
                target = "favorite",
                label = favorite(),
                enabled = favoriteEnabled,
                state = detailActionDescription(
                    if (currentItem?.userData?.isFavorite == true) trIn("title", "Favorite") else tr("Not favorite"),
                    stateKnown
                ),
                requested = changeRequested("favorite"),
                on = favoriteNow,
                icon = if (favoriteNow) "heart" else "heart-outline",
                onClick = { if (pendingEnabled) captureMutation(false) else queueReadyMutation(false) }
            )
        )
        add(
            TouchDetailAction(
                target = "from-start",
                label = when {
                    local != null || !pendingEnabled -> tr("Play from start")
                    playQueued != null && playQueued != "from-start" -> tr("Play from start")
                    else -> label(
                        "from-start",
                        playQueued == "from-start",
                        when {
                            !captureOpen -> detailUnavailableActionLabel("from-start")
                            playQueued == "from-start" -> detailRequestedActionLabel("from-start", true)
                            else -> tr("Play from start when ready")
                        }
                    )
                },
                enabled = local != null || if (pendingEnabled) playOpen("from-start") else canFreshPlay,
                state = otherPlayRequested().takeIf {
                    local == null && pendingEnabled && playQueued != null && playQueued != "from-start"
                },
                requested = local == null && pendingEnabled && playQueued == "from-start",
                waiting = tr("Play from start").takeIf { playWaits },
                // CAT: a resume-only action; the returning layout keeps its place until the fresh position is known.
                visible = if (playsAgain) {
                    false
                } else if (local != null) {
                    local.startTicks > 0
                } else {
                    (returning && waiting) || recoveryActive || position > 0 || pendingPosition > 0 || playQueued == "from-start"
                },
                onClick = {
                    if (local != null) {
                        local.play(true)
                    } else if (pendingEnabled) {
                        capturePlay("from-start", detailRequestedActionLabel("from-start", true)) { latestOnPlay(it, false) }
                    } else {
                        playItem?.let { onPlay(it, false) }
                    }
                }
            )
        )
        add(remote())
    }

    val wholeShow = item?.takeIf { it.type == "Series" }
    if (askingWholeShow && wholeShow != null) {
        val (question, lost) = wholeShowQuestion(wholeShow)
        AlertDialog(
            onDismissRequest = { askingWholeShow = false },
            title = { Text(question) },
            text = { Text(lost) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askingWholeShow = false
                        if (pendingEnabled) captureMutation(true) else queueReadyMutation(true)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:confirm-show-mark")
                ) { Text(if (wholeShow.isWatched) tr("Mark unwatched") else tr("Mark watched")) }
            },
            dismissButton = {
                TextButton(onClick = { askingWholeShow = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Cancel")) }
            }
        )
    }

    // Failure text keeps one truthful reason for an episode; a transport refinement cannot contradict it.
    val rawReason = (state.error ?: recoveryMessage ?: notLoaded()) +
        if (waitHadRequest && pendingExpired) " " + tr("The previous request expired and will not run.") else ""
    var previousFailure by remember { mutableStateOf<DetailFailurePresentation?>(null) }
    val failureKey = detailFailureKey(
        readRecovery = recoveryActive,
        retrying = retryWorking,
        writeAttempt = state.writeAttempt.takeIf { !recoveryActive && state.error != null }
    )
    val presented = presentDetailFailure(previousFailure, failureKey, if (recoveryActive) rawReason else state.error)
    SideEffect { previousFailure = presented }
    val failure = if (recoveryActive) presented?.message ?: rawReason else null
    val writeFailure = presented?.message?.takeIf { failureKey?.startsWith("write:") == true }

    val status = when {
        // The reason a server-only action can't work is the page's state, even beside a failed read.
        commandNotice in needServer -> commandNotice?.text
        recoveryActive -> null
        commandNotice != null -> commandNotice?.text
        !waiting || !(state.playbackPending || heldLabels || header == null) -> null
        state.readSucceeded && !state.loading && state.playbackPending && !state.playbackReportFinished ->
            tr("Item loaded. Saving progress…")
        state.playbackPending && !state.playbackReportFinished -> tr("Saving progress…")
        header?.type in listOf("Series", "Season") -> tr("Loading episodes…")
        else -> tr("Loading item…")
    }

    // The cue node is one polite live region: pending, request, failure and Ready take turns on it.
    val active = resumed && accessibility.isEnabled
    val pendingFeedback = remember { DetailPendingFeedback() }
    val readiness = remember { DetailReadyFeedback() }
    var pendingCueRevision by remember { mutableIntStateOf(0) }
    var pendingCueQueued by remember { mutableStateOf(false) }
    var readyDelivery by remember { mutableStateOf(false) }
    val primaryPendingLabel = actions.first().label
    SideEffect {
        val cancelled = recoveryActive || state.error != null || waitHadRequest
        if (pendingEnabled && pendingFeedback.update(waiting, heldLabels, "primary", active, cancelled) != null) {
            pendingFeedback.submitted()
            readiness.presented("primary")
            cue = primaryPendingLabel
            pendingCueQueued = true
            pendingCueRevision++
        }
        val ready = readiness.update(
            held = waiting,
            focused = "primary",
            resumed = active,
            usable = playItem != null,
            cancelled = cancelled || readyQueued.isNotEmpty() || state.busy
        )
        if (ready != null) {
            readiness.submitted()
            readyDelivery = true
        }
    }
    LaunchedEffect(pendingCueRevision) {
        if (pendingCueRevision > 0) {
            // TalkBack keeps one waiting utterance per node, so a newer one discards it: let the pending cue finish.
            delay(DETAIL_READY_AFTER_PENDING_CUE_MILLIS)
            pendingCueQueued = false
        }
    }
    LaunchedEffect(cue) {
        if (cue.isNotEmpty()) {
            // The band and labels stay readable; an old cue should not linger as a stop in the swipe order.
            delay(NOTICE_MILLIS)
            cue = ""
        }
    }
    val latestPrimary by rememberUpdatedState(primaryFresh)
    val latestWaitHadRequest by rememberUpdatedState(waitHadRequest)
    LaunchedEffect(readyDelivery) {
        if (readyDelivery) {
            snapshotFlow { pendingCueQueued }.first { !it }
            if (latestError == null && !latestWaitHadRequest) cue = detailReadyCue(latestPrimary)
            readyDelivery = false
        }
    }
    LaunchedEffect(recoveryActive, retryWorking, failure) {
        if (recoveryActive && failure != null) {
            cue = if (retryWorking) {
                tr("Loading item. Please wait.")
            } else {
                tr("Loading failed. {reason}. Retry is available.", "reason" to failure.trim().trimEnd('.', '。'))
            }
        }
    }
    LaunchedEffect(writeFailure) {
        if (writeFailure != null) cue = tr("Change failed. {reason} Retry is available.", "reason" to writeFailure)
    }

    val additions = if (!waiting && frozenHeader != null && item != null) {
        val before = frozenHeader!!
        buildList {
            if (item.name != before.name) add(item.name)
            if (item.productionYear != before.productionYear) item.productionYear?.let { add(it.toString()) }
            if (item.officialRating != before.officialRating) item.officialRating?.let { add(it) }
            if (item.communityRating != before.communityRating) item.communityRating?.let { add(communityRatingLabel(it)) }
            if (item.runTimeTicks != before.runTimeTicks) {
                item.runTimeTicks?.let(::runtimeLabel)?.takeIf(String::isNotBlank)?.let { add(it) }
            }
            if (item.overview != before.overview) app.pictureshow.core.nextCardOverview(item.overview)?.let { add(it) }
            if (item.genres != before.genres && item.genres.isNotEmpty()) add(item.genres.joinToString(" · "))
        }
    } else {
        emptyList()
    }

    val streamInstead: (() -> Unit)? = local?.let {
        {
            when {
                offlineDetailPlaySource(true, server, explicitStream = true) == OfflineDetailSource.unavailable ->
                    commandNotice = TouchDetailNotice.StreamNeedsServer
                canFreshPlay -> playItem?.let { onPlay(it, resumesOnPress(it, playsAgain)) }
                else -> commandNotice = TouchDetailNotice.StreamNotLoaded
            }
        }
    }
    return TouchDetailPresentation(
        localPlay = local != null,
        streamInstead = streamInstead,
        header = header,
        recovery = recoveryActive,
        retryWorking = retryWorking,
        failure = failure,
        writeFailure = writeFailure,
        status = status,
        statusPassive = commandNotice == null && header != null,
        cue = cue,
        additions = additions,
        marked = marked,
        // CAT-21: an episode the library doesn't have says so where Play would be, and offers no play, TV or queue action.
        actions = header?.let { missingItemLabel(it, localToday()) }?.let { missing ->
            actions.map { action ->
                when (action.target) {
                    "primary" -> action.copy(
                        label = missing,
                        reserve = listOf(TouchWording(missing)),
                        enabled = false,
                        state = null,
                        requested = false,
                        waiting = null,
                        icon = null
                    )
                    "played", "favorite" -> action
                    else -> action.copy(visible = false)
                }
            }
        } ?: actions,
        onRetry = {
            if (recoveryActive) {
                if (!retryWorking) {
                    previousFailure = null
                    retryWorking = true
                    retryBudget++
                    onRetry()
                }
            } else {
                onRetry()
            }
        },
        abandon = ::abandon
    )
}

/** The joined Watch together group's name, shortened for a button, or null when not in one. */
@Composable
private fun syncGroupForPlay(): String? {
    val host = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<SyncPlayHost>() ?: return null
    val sync by host.state.collectAsStateWithLifecycle()
    val name = sync.groupName?.takeIf { sync.groupId != null }?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (name.length > 20) name.take(19).trimEnd() + "…" else name
}

private val episodeCodeSpace = Regex("""\bS(\d+) E(\d+)""")

/** Large text wraps the Play pill as "Resume" / "S6 E1", never "Resume S6" / "E1". */
internal fun keepEpisodeCodeTogether(label: String): String = label.replace(episodeCodeSpace, "S$1\u00A0E$2")
