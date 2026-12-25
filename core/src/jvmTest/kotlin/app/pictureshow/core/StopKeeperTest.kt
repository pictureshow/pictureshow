/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.StopKeeper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/** PLAY-62: what the two apps share about a place the server hasn't taken. */
class StopKeeperTest {
    private val kept = mutableListOf<Pair<Long, List<Long>>>()
    private val handedOver = mutableListOf<Pair<ReportedStop, List<Long>>>()
    private var landed = 0
    private val keeper = StopKeeper(
        before = { OfflineUserData(positionTicks = 100) },
        recorded = { ticks, ended -> ReportedStop(ticks, ended) },
        keep = { _, _, place, sent -> kept += place.positionTicks to sent },
        send = { _, _, place, sent -> handedOver += place to sent },
        landed = { landed++ }
    )
    private val refused = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "timeout"))

    @Test
    fun aPlaceBeingAskedAboutIsOnTheRecordBeforeTheAnswer() = runTest {
        keeper.progress(200, paused = false) { refused }
        keeper.progress(300, paused = false) {
            assertEquals(300L to listOf(200L, 300L), kept.last())
            refused
        }
        keeper.stopped(400) {
            assertEquals(400L to listOf(200L, 300L, 400L), kept.last())
            ClientResult.Success(Unit)
        }
        assertEquals(1, landed)
        assertEquals(emptyList(), handedOver)
    }

    @Test
    fun aStopGivenUpHalfWayIsHandedOver() = runTest {
        keeper.progress(200, paused = false) { ClientResult.Success(Unit) }
        assertEquals(200L, keeper.known.positionTicks)
        assertFailsWith<CancellationException> { keeper.stopped(500, ended = true) { throw CancellationException("closed") } }
        assertEquals(listOf(ReportedStop(500, true) to listOf(500L)), handedOver)
    }
}
