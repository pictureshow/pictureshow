/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ReportedStop
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.StopKeeper
import app.pictureshow.core.playback.PlaybackHttpOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackStopInfo

/** PLAY-62: [PlaybackGateway] around [StopKeeper], keeping places the server refuses or never gets. */
internal class StopKeepingGateway(
    private val delegate: PlaybackGateway,
    before: () -> OfflineUserData,
    recorded: (positionTicks: Long, ended: Boolean) -> ReportedStop,
    keep: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    /** The viewing is over and its last report didn't land. */
    send: suspend (held: OfflineUserData?, before: OfflineUserData, place: ReportedStop, sent: List<Long>) -> Unit,
    landed: suspend () -> Unit,
    /** The server took this playback's start, which dates the title: reads what it says now. */
    began: ((OfflineUserData) -> Unit) -> Unit = {}
) : PlaybackGateway by delegate {
    private val keeper = StopKeeper(before, recorded, keep, send, landed, began)

    /** On disk before anything is sent: the server may be slow to answer, and the app may be gone by then. */
    override suspend fun leaving(positionTicks: Long, ended: () -> Boolean) {
        keeper.write(positionTicks, ended)
        delegate.leaving(positionTicks, ended)
    }

    override suspend fun standing(positionTicks: Long) {
        keeper.write(positionTicks)
        delegate.standing(positionTicks)
    }

    override suspend fun start(info: PlaybackProgressInfo) = keeper.start { delegate.start(info) }

    override suspend fun start(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        keeper.start { delegate.start(info, observe) }

    override suspend fun progress(info: PlaybackProgressInfo) = keeper.progress(info.positionTicks, info.isPaused) {
        delegate.progress(info)
    }

    override suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        keeper.progress(info.positionTicks, info.isPaused) { delegate.progress(info, observe) }

    override suspend fun stopped(info: PlaybackStopInfo) = keeper.stopped(info.positionTicks) { delegate.stopped(info) }

    override suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        keeper.stopped(info.positionTicks) { delegate.stopped(info, observe) }
}
