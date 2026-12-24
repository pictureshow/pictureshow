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
 * PLAY-62: a streamed title's stop that the server refuses, or never gets, is kept on this device and sent later. [recorded] is
 * the stop as the server would write it. The record holds what this viewing last got through, so a place another device sets
 * meanwhile is seen as that and stands.
 */
internal class StopKeepingGateway(
    private val delegate: PlaybackGateway,
    private val before: () -> OfflineUserData,
    private val recorded: (positionTicks: Long) -> ReportedStop,
    private val keep: suspend (held: OfflineUserData, stop: ReportedStop) -> Unit,
    private val landed: suspend () -> Unit
) : PlaybackGateway by delegate {
    private var held: OfflineUserData? = null

    private fun started(result: ClientResult<Unit>) {
        // A server that hears of a start takes the title off watched.
        if (result is ClientResult.Success && held == null) held = before().copy(played = false)
    }

    private fun reached(result: ClientResult<Unit>, positionTicks: Long) {
        if (result !is ClientResult.Success) return
        val stop = recorded(positionTicks)
        held = OfflineUserData(positionTicks = if (stop.ended) 0 else stop.positionTicks, played = stop.ended)
    }

    private suspend fun ended(result: ClientResult<Unit>, positionTicks: Long) {
        try {
            if (result is ClientResult.Success) landed() else keep(held ?: before(), recorded(positionTicks))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
    }

    override suspend fun start(info: PlaybackProgressInfo) = delegate.start(info).also(::started)

    override suspend fun start(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        delegate.start(info, observe).also(::started)

    override suspend fun progress(info: PlaybackProgressInfo) = delegate.progress(info).also { reached(it, info.positionTicks) }

    override suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        delegate.progress(info, observe).also { reached(it, info.positionTicks) }

    override suspend fun stopped(info: PlaybackStopInfo) = delegate.stopped(info).also { ended(it, info.positionTicks) }

    override suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        delegate.stopped(info, observe).also { ended(it, info.positionTicks) }
}

/** Writes the stop down before anything else, so it outlives the app. */
internal suspend fun OfflineProgressStore.keepStop(itemId: String, held: OfflineUserData, stop: ReportedStop) {
    remember(itemId, held)
    val sequence = newSequence()
    if (stop.ended) completed(itemId, sequence) else viewing(itemId, sequence, stop.positionTicks)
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
