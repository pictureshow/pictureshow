/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.offline

import app.pictureshow.core.ClientResult
import app.pictureshow.core.ReportedStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A stop the server didn't take is offered again this often, for half an hour, and once more whenever the app starts. */
const val KEPT_STOP_EVERY_MILLIS = 30_000L
private const val KEPT_STOP_TRIES = 60

/**
 * PLAY-62: a streamed title's place that the server refuses, or never gets, is kept on this device and sent later. [recorded] is the
 * place as the server would write it, and whether the title ran to its end. It is written down before the last reports leave, before one
 * made while paused, and before any once the server has left one unanswered, so a closed or killed app loses nothing; after any report
 * that fails; and where the title stands while the server is gone. The record holds what the server last took from this viewing, and
 * every place reported since without an answer: the server may have taken one of those too. Any other place is one another device set
 * meanwhile, and stands.
 */
class StopKeeper(
    /** What the server said about the title before this viewing. */
    private val before: () -> OfflineUserData,
    private val recorded: (positionTicks: Long, ended: Boolean) -> ReportedStop,
    private val keep: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    /** The viewing is over and its last report didn't land. */
    private val send: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    private val landed: suspend () -> Unit,
    /** The server took this playback's start, which dates the title: reads what it says now. */
    private val began: ((OfflineUserData) -> Unit) -> Unit = {}
) {
    private var held: OfflineUserData? = null
    private var written: Pair<ReportedStop, Int>? = null

    /** Places the server was told without an answer yet. One given up half way may have arrived too. */
    private val sent = mutableListOf<Long>()

    /** Whether this viewing ran to its end, asked anew at every write. */
    private var isEnded: () -> Boolean = { false }

    /** What the server said after this viewing's start: its date is this device's own. */
    @Volatile
    private var dated: OfflineUserData? = null

    private fun OfflineUserData.asBase() = dated?.let { copy(lastPlayedDate = it.lastPlayedDate) } ?: this
    private fun readStart() = began { if (!it.played || before().played) dated = it }
    private fun ReportedStop.ticks() = if (ended) 0 else positionTicks

    /** What the server has now, as far as this viewing knows: where the next one of the same title begins. */
    val known: OfflineUserData get() = (held ?: before()).asBase()

    /** Keeping a place never gets in the way of the viewing. */
    private suspend fun quietly(run: suspend () -> Unit) = try {
        run()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Unit
    }

    /** On disk before anything is sent: the server may be slow to answer, and the app may be gone by then. */
    suspend fun write(positionTicks: Long) {
        val place = recorded(positionTicks, isEnded())
        val now = place to sent.size
        if (written == now) return
        quietly {
            keep(held?.asBase(), before().asBase(), place, sent.toList())
            written = now
        }
    }

    suspend fun write(positionTicks: Long, ended: Boolean) {
        isEnded = { ended }
        write(positionTicks)
    }

    suspend fun write(positionTicks: Long, ended: () -> Boolean) {
        isEnded = ended
        write(positionTicks)
    }

    private fun unanswered(positionTicks: Long) {
        val place = recorded(positionTicks, false).ticks()
        if (place !in sent) sent += place
    }

    /** A server keeps a watched title watched while it is played again. */
    private fun took(place: ReportedStop) {
        held = OfflineUserData(positionTicks = place.ticks(), played = place.ended || (held ?: before()).played)
        sent.clear()
    }

    suspend fun start(report: suspend () -> ClientResult<Unit>): ClientResult<Unit> =
        report().also { if (it is ClientResult.Success) readStart() }

    suspend fun progress(positionTicks: Long, paused: Boolean, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        // A long pause reports the same place every few seconds; once the server has it there is nothing to keep.
        val waiting = sent.isNotEmpty()
        unanswered(positionTicks)
        // A silent server takes as long as its time limit to fail each one, and the title plays on meanwhile.
        if (waiting || paused && held?.positionTicks != recorded(positionTicks, false).ticks()) write(positionTicks)
        val result = report()
        if (result is ClientResult.Success) {
            val first = held == null
            took(recorded(positionTicks, false))
            if (dated == null) readStart()
            if (first || written != null) quietly { landed() }
            written = null
        } else {
            write(positionTicks)
        }
        return result
    }

    suspend fun stopped(positionTicks: Long, ended: Boolean, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        isEnded = { ended }
        return stopped(positionTicks, report)
    }

    suspend fun stopped(positionTicks: Long, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        unanswered(positionTicks)
        write(positionTicks)
        val result = try {
            report()
        } catch (e: Exception) {
            withContext(NonCancellable) { handOver(positionTicks) }
            throw e
        }
        if (result is ClientResult.Success) {
            took(recorded(positionTicks, isEnded()))
            quietly { landed() }
            written = null
        } else {
            handOver(positionTicks)
        }
        return result
    }

    private suspend fun handOver(positionTicks: Long) =
        quietly { send(held?.asBase(), before().asBase(), recorded(positionTicks, isEnded()), sent.toList()) }
}

/** Offers a kept stop until the server has it, or has something newer of its own. */
suspend fun sendKeptStop(settle: suspend () -> OfflineSettleResult): OfflineSettleResult {
    var last = OfflineSettleResult.Failed
    offerKept {
        last = settle()
        last != OfflineSettleResult.Failed
    }
    return last
}

/** Runs [offer] at each turn until it says nothing is left. */
suspend fun offerKept(offer: suspend () -> Boolean) {
    repeat(KEPT_STOP_TRIES) {
        delay(KEPT_STOP_EVERY_MILLIS)
        if (offer()) return
    }
}
