/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ReportedStop
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.offline.OfflineProgressRemote
import app.pictureshow.core.offline.OfflineProgressStore
import app.pictureshow.core.offline.OfflineSettleResult
import app.pictureshow.core.offline.OfflineUserData
import app.pictureshow.core.offline.OfflineUserDataWrite
import app.pictureshow.core.offline.StopKeeper
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopOfflineProgressTest {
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
            val (positionTicks, played) = write
            writes += positionTicks to played
            write.lastPlayedDate?.let { data = data.copy(lastPlayedDate = it) }
            if (!ignoreWrites) {
                data = data.copy(positionTicks = positionTicks ?: data.positionTicks, played = played ?: data.played)
                if (played == true) data = data.copy(playCount = data.playCount + 1)
            }
            return if (loseAnswer) null else 204
        }
    }

    private val file: File get() = File(folder.root, "progress.json")
    private fun store() = OfflineProgressStore(file, account, write = File::writeAtomically)

    private fun keeper(store: OfflineProgressStore) = StopKeeper(
        { OfflineUserData(positionTicks = 100) }, { ticks, ended -> ReportedStop(ticks, ended) },
        keep = { held, before, place, sent -> store.keepPlace("i", held, before, place, sent) },
        send = { held, before, place, sent -> store.keepPlace("i", held, before, place, sent) },
        landed = { store.forget("i") }
    )
    private val taken: ClientResult<Unit> = ClientResult.Success(Unit)
    private val refused: ClientResult<Unit> = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "timeout"))

    @Test
    fun `a stop the server didn't take outlives the app, and yields to another device's`() = runBlocking<Unit> {
        val store = store(); val keeper = keeper(store)
        keeper.start { taken }
        keeper.progress(400, false) { taken }
        keeper.stopped(500, false) { refused }
        assertEquals("after a restart", 500L, store().unsentTicks("i"))
        val remote = Remote(OfflineUserData(positionTicks = 400)).apply { reachable = false }
        assertEquals(OfflineSettleResult.Failed, store.settle("i", remote))
        remote.reachable = true
        assertEquals(OfflineSettleResult.Settled, store.settle("i", remote))
        assertEquals(500L, remote.data.positionTicks)
        assertEquals(null, store.unsentTicks("i"))
        keeper.stopped(600, false) { refused }
        remote.data = OfflineUserData(positionTicks = 900)
        assertEquals(OfflineSettleResult.Conflict, store.settle("i", remote))
        assertEquals(900L, remote.data.positionTicks)
        store.dismissConflict("i")
        keeper.progress(700, false) { refused }
        assertEquals("killed during an outage", 700L, store().unsentTicks("i"))
        keeper.stopped(990, false) { taken }
        assertEquals(null, store.unsentTicks("i"))
    }

    @Test
    fun `a place the server took without answering is this computer's own`() = runBlocking<Unit> {
        val store = store(); val keeper = keeper(store); val remote = Remote(OfflineUserData(positionTicks = 100))
        keeper.progress(200, false) { taken }
        keeper.progress(300, false) { remote.data = remote.data.copy(positionTicks = 300); refused }
        val onDisk = mutableListOf<Long?>()
        runCatching { keeper.stopped(500, false) { onDisk += store().unsentTicks("i"); throw IOException("gone") } }
        assertEquals("on disk before the report leaves", listOf<Long?>(500), onDisk)
        assertEquals(OfflineSettleResult.Settled, store().settle("i", remote))
        assertEquals(500L, remote.data.positionTicks)
        // A film that ran to its end short of its listed length is watched, not half seen.
        keeper.stopped(600, true) { refused }
        assertEquals(OfflineSettleResult.Settled, store().settle("i", remote))
        assertEquals(true to 0L, remote.data.played to remote.data.positionTicks)
    }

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

    @Test
    fun `a viewing that began at another device's place is saved, with its date`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100, lastPlayedDate = "2026-12-01T10:00:00Z"))
        val there = OfflineUserData(positionTicks = 900, lastPlayedDate = "2026-12-02T10:00:00Z")
        store.startsFrom("i", there)
        store.viewing("i", 1, 1_500)
        val remote = Remote(there)
        assertTrue(store.sync(remote))
        assertEquals(1_500L, remote.data.positionTicks)
        assertTrue(store.conflicts.value.isEmpty())
        assertTrue(remote.data.lastPlayedDate!! > "2026-12-03")
    }

    @Test
    fun `a value already there is not written again`() = runBlocking<Unit> {
        val store = store()
        store.remember("i", OfflineUserData(positionTicks = 100))
        store.completed("i", 1)
        val remote = Remote(OfflineUserData(positionTicks = 0, played = true, playCount = 3, lastPlayedDate = "2999-01-01T00:00:00Z"))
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
