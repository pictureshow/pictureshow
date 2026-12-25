/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ClientResult
import app.pictureshow.core.ReportedStop
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.playback.PlaybackHttpOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackStopInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** A stop the server didn't take is offered again this often, for half an hour, and once more whenever the app starts. */
internal const val KEPT_STOP_EVERY_MILLIS = 30_000L
private const val KEPT_STOP_TRIES = 60

/**
 * PLAY-62: a streamed title's place that the server refuses, or never gets, is kept on this device and sent later. [recorded] is
 * the place as the server would write it, and whether the title ran to its end. It is written down before the last reports leave,
 * before one made while paused, and before any once the server has left one unanswered, so a closed or killed app loses nothing;
 * after any report that fails; and where the title stands while the server is gone. The record holds
 * what the server last took from this viewing, and every place reported since without an answer: the server may have taken one
 * of those too. Any other place is one another device set meanwhile, and stands.
 */
internal class StopKeepingGateway(
    private val delegate: PlaybackGateway,
    private val before: () -> OfflineUserData,
    private val recorded: (positionTicks: Long, ended: Boolean) -> ReportedStop,
    private val keep: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    /** The viewing is over and its last report didn't land. */
    private val send: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    private val landed: suspend () -> Unit,
    /** The server took this playback's start, which dates the title: reads what it says now. */
    private val began: ((OfflineUserData) -> Unit) -> Unit = {}
) : PlaybackGateway by delegate {
    private var held: OfflineUserData? = null
    private var written: Pair<ReportedStop, Int>? = null

    /** Places the server was told without an answer yet. One given up half way may have arrived too. */
    private val sent = mutableListOf<Long>()

    /** This viewing ran to its end. */
    private var ended: () -> Boolean = { false }

    /** What the server said after this viewing's start: its date is this device's own. */
    @Volatile private var dated: OfflineUserData? = null

    private fun OfflineUserData.asBase() = dated?.let { copy(lastPlayedDate = it.lastPlayedDate) } ?: this

    private fun readStart() = began { if (!it.played || before().played) dated = it }

    private fun ReportedStop.ticks() = if (this.ended) 0 else positionTicks

    /** Keeping a place never gets in the way of the viewing. */
    private suspend fun quietly(run: suspend () -> Unit) = try {
        run()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Unit
    }

    private suspend fun write(positionTicks: Long) {
        val place = recorded(positionTicks, ended())
        val now = place to sent.size
        if (written == now) return
        quietly {
            keep(held?.asBase(), before().asBase(), place, sent.toList())
            written = now
        }
    }

    private fun unanswered(positionTicks: Long) {
        val place = recorded(positionTicks, false).ticks()
        if (place !in sent) sent += place
    }

    /** On disk before anything is sent: the server may be slow to answer, and the app may be gone by then. */
    override suspend fun leaving(positionTicks: Long, ended: () -> Boolean) {
        this.ended = ended
        write(positionTicks)
        delegate.leaving(positionTicks, ended)
    }

    override suspend fun standing(positionTicks: Long) {
        write(positionTicks)
        delegate.standing(positionTicks)
    }

    private suspend fun during(info: PlaybackProgressInfo, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        // A long pause reports the same place every few seconds; once the server has it there is nothing to keep.
        val waiting = sent.isNotEmpty()
        unanswered(info.positionTicks)
        // A silent server takes as long as its time limit to fail each one, and the title plays on meanwhile.
        if (waiting || info.isPaused && held?.positionTicks != recorded(info.positionTicks, false).ticks()) write(info.positionTicks)
        val result = report()
        if (result is ClientResult.Success) {
            val first = held == null
            val place = recorded(info.positionTicks, false)
            // A server keeps a watched title watched while it is played again.
            held = OfflineUserData(
                positionTicks = place.ticks(),
                played = place.ended || (held ?: before()).played
            )
            sent.clear()
            if (dated == null) readStart()
            if (first || written != null) quietly { landed() }
            written = null
        } else {
            write(info.positionTicks)
        }
        return result
    }

    private suspend fun ending(info: PlaybackStopInfo, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        unanswered(info.positionTicks)
        write(info.positionTicks)
        val result = report()
        if (result is ClientResult.Success) {
            quietly { landed() }
            sent.clear()
            written = null
        } else {
            quietly { send(held?.asBase(), before().asBase(), recorded(info.positionTicks, ended()), sent.toList()) }
        }
        return result
    }

    private fun starting(result: ClientResult<Unit>) = result.also { if (it is ClientResult.Success) readStart() }

    override suspend fun start(info: PlaybackProgressInfo) = starting(delegate.start(info))

    override suspend fun start(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) = starting(delegate.start(info, observe))

    override suspend fun progress(info: PlaybackProgressInfo) = during(info) { delegate.progress(info) }

    override suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        during(info) { delegate.progress(info, observe) }

    override suspend fun stopped(info: PlaybackStopInfo) = ending(info) { delegate.stopped(info) }

    override suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        ending(info) { delegate.stopped(info, observe) }
}

/** Offers a kept stop until the server has it, or has something newer of its own. */
internal suspend fun sendKeptStop(settle: suspend () -> OfflineSettleResult): OfflineSettleResult {
    var last = OfflineSettleResult.Failed
    offerKept {
        last = settle()
        last != OfflineSettleResult.Failed
    }
    return last
}

/** Runs [offer] at each turn until it says nothing is left. */
internal suspend fun offerKept(offer: suspend () -> Boolean) {
    repeat(KEPT_STOP_TRIES) {
        delay(KEPT_STOP_EVERY_MILLIS)
        if (offer()) return
    }
}
