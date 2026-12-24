/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ReportedStop
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.OfflineUserDataWrite
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import java.io.File
import java.io.IOException
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineProgressTest {
    @get:Rule val folder = TemporaryFolder()
    private val account = Account(Server("s", "S", "http://s", "12.4"), User("viewer-a", "A"), "token")

    private inner class Remote(var data: OfflineUserData = OfflineUserData()) : OfflineProgressRemote {
        var viewer = true
        val writes = mutableListOf<Pair<Long?, Boolean?>>()
        var loseAnswer = false
        var reachable = true
        var ignoreWrites = false

        override suspend fun sameViewer(account: Account): Boolean {
            if (!reachable) throw IOException("down")
            return viewer
        }

        override suspend fun read(account: Account, itemId: String): OfflineUserData = data

        override suspend fun write(account: Account, itemId: String, write: OfflineUserDataWrite): Int? {
            writes += write.positionTicks to write.played
            if (!ignoreWrites) {
                data = data.copy(
                    positionTicks = write.positionTicks ?: data.positionTicks,
                    played = write.played ?: data.played,
                    lastPlayedDate = write.lastPlayedDate ?: data.lastPlayedDate
                )
                if (write.played == true) data = data.copy(playCount = data.playCount + 1)
            }
            return if (loseAnswer) null else 204
        }
    }

    private val file: File get() = File(folder.root, "progress.json")
    private var clock = Instant.parse("2026-12-18T20:00:00.123456789Z")
    private fun store() = OfflineProgressStore(file, account) { clock }

    @Test
    fun `an unchanged server takes the new position and only that`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 500)
        val remote = Remote(OfflineUserData(positionTicks = 100))
        assertTrue(store.sync(remote))
        assertEquals(listOf(500L to null), remote.writes)
        assertEquals(500L, remote.data.positionTicks)
    }

    @Test
    fun `a server that moved wins and the viewer is told`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 500)
        val remote = Remote(OfflineUserData(positionTicks = 900))
        store.sync(remote)
        assertTrue(remote.writes.isEmpty())
        assertEquals(900L, remote.data.positionTicks)
        assertEquals(setOf("i"), store.conflicts.value.keys)
        store.dismissConflict("i")
        assertTrue(store.conflicts.value.isEmpty())
    }

    /** PLAY-62: an online viewing whose stop the server won't take. */
    @Test
    fun `a refused stop is kept, survives a restart and is sent later`() = runBlocking<Unit> {
        val store = store()
        var refuses = false
        val server = object : PlaybackGateway {
            private fun answer(): ClientResult<Unit> = if (refuses) {
                ClientResult.Failure(ClientError(ErrorKind.SERVER, "500"))
            } else {
                ClientResult.Success(Unit)
            }
            override suspend fun prepare(request: PlaybackRequest) = error("not asked")
            override suspend fun start(info: PlaybackProgressInfo) = answer()
            override suspend fun progress(info: PlaybackProgressInfo) = answer()
            override suspend fun stopped(info: PlaybackStopInfo) = answer()
            override suspend fun stopEncoding(sessionId: String) = answer()
        }
        val gateway = StopKeepingGateway(
            server,
            before = { OfflineUserData(positionTicks = 100) },
            recorded = { ReportedStop(it, ended = false) },
            keep = { held, before, place -> store.keepPlace("i", held, before, place) },
            send = { held, before, place -> store.keepPlace("i", held, before, place) },
            landed = { store.forget("i") }
        )
        gateway.start(PlaybackProgressInfo(itemId = "i", playMethod = PlayMethod.DirectPlay, positionTicks = 100))
        gateway.progress(PlaybackProgressInfo(itemId = "i", playMethod = PlayMethod.DirectPlay, positionTicks = 400))
        refuses = true
        gateway.stopped(PlaybackStopInfo(itemId = "i", positionTicks = 500))
        assertEquals("the next start uses it", 500L, store.unsentTicks("i"))

        val reopened = store()
        assertEquals("also after the app was closed", 500L, reopened.unsentTicks("i"))
        val remote = Remote(OfflineUserData(positionTicks = 400)).apply { reachable = false }
        assertEquals(OfflineSettleResult.Failed, reopened.settle("i", remote))
        remote.reachable = true
        assertEquals(OfflineSettleResult.Settled, reopened.settle("i", remote))
        assertEquals(500L, remote.data.positionTicks)
        assertEquals(null, reopened.unsentTicks("i"))

        // Another device went further before it could be sent: that place stands.
        gateway.stopped(PlaybackStopInfo(itemId = "i", positionTicks = 600))
        remote.data = OfflineUserData(positionTicks = 900)
        assertEquals(OfflineSettleResult.Conflict, store.settle("i", remote))
        assertEquals(900L, remote.data.positionTicks)
        assertEquals(null, store.unsentTicks("i"))

        // Marked watched since, there or with its whole season: it doesn't come back as half seen.
        store.dismissConflict("i")
        gateway.stopped(PlaybackStopInfo(itemId = "i", positionTicks = 610))
        remote.data = OfflineUserData(positionTicks = 400, played = true)
        assertEquals(OfflineSettleResult.Conflict, store.settle("i", remote))
        assertEquals(OfflineUserData(positionTicks = 400, played = true), remote.data)

        // The app killed in the middle of an outage: the last report that failed is on disk.
        store.dismissConflict("i")
        gateway.progress(PlaybackProgressInfo(itemId = "i", playMethod = PlayMethod.DirectPlay, positionTicks = 700))
        assertEquals(700L, store().unsentTicks("i"))

        // Another viewer of the same server neither sees it nor can end it.
        val other = OfflineProgressStore(File(folder.root, "other.json"), account.copy(user = User("viewer-b", "B"))) { clock }
        assertEquals(null, other.unsentTicks("i"))
        other.forget("i")
        assertEquals(700L, store().unsentTicks("i"))

        // And a later stop that lands replaces one still waiting.
        gateway.stopped(PlaybackStopInfo(itemId = "i", positionTicks = 950))
        refuses = false
        gateway.stopped(PlaybackStopInfo(itemId = "i", positionTicks = 990))
        assertEquals(null, store.unsentTicks("i"))
    }

    @Test
    fun `a value already there is not written again`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.completed("i", 1)
        val remote = Remote(OfflineUserData(played = true, playCount = 3, lastPlayedDate = "2026-12-18T20:00:00.123Z"))
        store.sync(remote)
        assertTrue(remote.writes.isEmpty())
        assertEquals(3, remote.data.playCount)
    }

    @Test
    fun `a lost answer is reconciled by a read and never written blind`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData())
        store.completed("i", 1)
        val remote = Remote()
        remote.loseAnswer = true
        assertFalse(store.sync(remote))
        assertEquals(1, remote.writes.size)
        val count = remote.data.playCount
        // Process died here. The new process reads first and finds the write took.
        remote.loseAnswer = false
        val reopened = store()
        reopened.sync(remote)
        assertEquals("no second write", 1, remote.writes.size)
        assertEquals(count, remote.data.playCount)
    }

    @Test
    fun `a write the server didn't keep is not acknowledged`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 500)
        val remote = Remote(OfflineUserData(positionTicks = 100))
        remote.ignoreWrites = true
        store.sync(remote)
        assertEquals(setOf("i"), store.conflicts.value.keys)
    }

    @Test
    fun `the server learns when an offline viewing happened, not when it synced`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 300)
        clock = Instant.parse("2026-12-18T20:21:00.5Z")
        store.viewing("i", 1, 500)
        // Hours later, after a restart, the server is back.
        clock = Instant.parse("2026-12-19T09:00:00Z")
        val remote = Remote(OfflineUserData(positionTicks = 100, lastPlayedDate = "2026-12-01T08:00:00.0000000Z"))
        assertTrue(store().sync(remote))
        assertEquals("2026-12-18T20:21:00.500Z", remote.data.lastPlayedDate)
        assertEquals(500L, remote.data.positionTicks)
    }

    @Test
    fun `a newer date from another device stays`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 500)
        val remote = Remote(OfflineUserData(positionTicks = 100, lastPlayedDate = "2026-12-19T08:00:00.0000000Z"))
        assertTrue(store.sync(remote))
        assertEquals("2026-12-19T08:00:00.0000000Z", remote.data.lastPlayedDate)
        assertEquals(500L, remote.data.positionTicks)
    }

    @Test
    fun `the outbox survives a restart before any sync`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.viewing("i", 1, 500)
        val reopened = store()
        assertEquals(500L, reopened.resumeTicks("i"))
        val remote = Remote(OfflineUserData(positionTicks = 100))
        reopened.sync(remote)
        assertEquals(listOf(500L to null), remote.writes)
    }

    @Test
    fun `nothing is written for another viewer or an unreachable server`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData())
        store.viewing("i", 1, 500)
        val remote = Remote()
        remote.viewer = false
        assertFalse(store.sync(remote))
        remote.viewer = true
        remote.reachable = false
        assertFalse(store.sync(remote))
        assertTrue(remote.writes.isEmpty())
    }

    @Test
    fun `an older viewing can't overwrite a newer one`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData())
        store.viewing("i", 5, 900)
        store.viewing("i", 4, 100)
        assertEquals(900L, store.resumeTicks("i"))
    }

    @Test
    fun `resume is the local position, zero once watched`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 300))
        assertEquals(300L, store.resumeTicks("i"))
        store.viewing("i", 1, 700)
        assertEquals(700L, store.resumeTicks("i"))
        store.completed("i", 2)
        assertEquals(0L, store.resumeTicks("i"))
    }
}
