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
 * the place as the server would write it. It is written down before the last report leaves, and before one made while paused,
 * so a closed or killed app loses nothing; and after any report that fails. The record holds what the server last took from
 * this viewing, so a place another device sets meanwhile is seen as that and stands.
 */
internal class StopKeepingGateway(
    private val delegate: PlaybackGateway,
    private val before: () -> OfflineUserData,
    private val recorded: (positionTicks: Long) -> ReportedStop,
    private val keep: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop) -> Unit,
    /** The viewing is over and its last report didn't land. */
    private val send: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop) -> Unit,
    private val landed: suspend () -> Unit
) : PlaybackGateway by delegate {
    private var held: OfflineUserData? = null
    private var written: Long? = null

    /** Keeping a place never gets in the way of the viewing. */
    private suspend fun quietly(run: suspend () -> Unit) = try {
        run()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Unit
    }

    private suspend fun write(positionTicks: Long) {
        if (written == positionTicks) return
        quietly {
            keep(held, before(), recorded(positionTicks))
            written = positionTicks
        }
    }

    private suspend fun during(info: PlaybackProgressInfo, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        if (info.isPaused) write(info.positionTicks)
        val result = report()
        if (result is ClientResult.Success) {
            val first = held == null
            val place = recorded(info.positionTicks)
            // A server keeps a watched title watched while it is played again.
            held = OfflineUserData(
                positionTicks = if (place.ended) 0 else place.positionTicks,
                played = place.ended || (held ?: before()).played
            )
            if (first || written != null) quietly { landed() }
            written = null
        } else {
            write(info.positionTicks)
        }
        return result
    }

    private suspend fun ending(info: PlaybackStopInfo, report: suspend () -> ClientResult<Unit>): ClientResult<Unit> {
        write(info.positionTicks)
        val result = report()
        quietly { if (result is ClientResult.Success) landed() else send(held, before(), recorded(info.positionTicks)) }
        if (result is ClientResult.Success) written = null
        return result
    }

    override suspend fun progress(info: PlaybackProgressInfo) = during(info) { delegate.progress(info) }

    override suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        during(info) { delegate.progress(info, observe) }

    override suspend fun stopped(info: PlaybackStopInfo) = ending(info) { delegate.stopped(info) }

    override suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        ending(info) { delegate.stopped(info, observe) }
}

/** Offers a kept stop until the server has it, or has something newer of its own. */
internal suspend fun sendKeptStop(settle: suspend () -> OfflineSettleResult): OfflineSettleResult {
    repeat(KEPT_STOP_TRIES) {
        delay(KEPT_STOP_EVERY_MILLIS)
        val result = settle()
        if (result != OfflineSettleResult.Failed) return result
    }
    return OfflineSettleResult.Failed
}
