/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.KeptHome
import app.pictureshow.core.Words
import app.pictureshow.core.decodeKeptHome
import app.pictureshow.core.encodeKeptHome
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * HOME-31: each viewer's last Home, one file per viewer in the app's own storage, outside backups. It only makes a
 * launch look ready sooner, so a failed read or write is nothing. All file work is on [io]; a write also waits until
 * nothing plays.
 *
 * Who may have one is the account list's to say ([app.pictureshow.core.AccountSnapshot.privateStateOwners]): a viewer
 * who signed out, was removed or whose server was removed loses theirs, and a Home read that outlives its session
 * keeps nothing.
 */
internal class HomeKeep(
    private val directory: File,
    private val accounts: AccountStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val playing: suspend () -> Boolean = { false },
    /** The current viewer's kept Home, as soon as a launch has read it. */
    private val opening: suspend (Account, KeptHome) -> Unit = { _, _ -> }
) {
    private val files = Mutex()
    private val held = ConcurrentHashMap<String, KeptHome>()
    private val written = ConcurrentHashMap<String, String>()
    private val writes = ConcurrentHashMap<String, Job>()

    /** The current viewer's kept Home is read while the app is still starting, and every sign-out is followed. */
    fun start() {
        scope.launch(io) {
            try {
                accounts.load().currentAccount?.let { account ->
                    read(account)?.let { home -> runCatching { opening(account, home) } }
                }
                accounts.snapshots.map { snapshot -> snapshot.privateStateOwners.map(Account::key).toSet() }
                    .distinctUntilChanged()
                    .collect(::retain)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An account list that can't be read says nothing about who signed out: every file stays.
            }
        }
    }

    /** Already in memory, for a first frame that has it; null otherwise, and when the app has changed language since. */
    fun held(account: Account): KeptHome? = held[account.key]?.takeIf { it.language == Words.language }

    suspend fun read(account: Account): KeptHome? = held(account) ?: withContext(io) {
        files.withLock {
            held(account) ?: attempt {
                if (!owns(account)) return@attempt null
                val text = file(account.key).takeIf { it.isFile && it.length() <= LARGEST_FILE }?.readText() ?: return@attempt null
                decodeKeptHome(text, account)?.also {
                    held[account.key] = it
                    written[account.key] = text
                    StartupProbe.mark("home:kept-read")
                }
            }
        }
    }

    /** [home] null: there is nothing to open on any more. The newest Home replaces one still waiting to be written. */
    fun keep(account: Account, home: KeptHome?) {
        writes[account.key]?.cancel()
        writes[account.key] = scope.launch(io) {
            while (playing()) delay(PLAYING_WAIT_MS)
            files.withLock {
                attempt {
                    if (!owns(account)) return@attempt
                    val text = home?.let { encodeKeptHome(it, account) }
                    if (home == null || text == null) {
                        forget(account.key)
                    } else if (written[account.key] != text) {
                        directory.mkdirs()
                        val target = file(account.key)
                        val next = File(directory, "${target.name}.new")
                        next.writeText(text)
                        if (next.renameTo(target)) written[account.key] = text
                        held[account.key] = home
                    }
                }
            }
        }
    }

    private suspend fun owns(account: Account) = accounts.load().privateStateOwners.any { it.key == account.key }

    private fun forget(key: String) {
        held.remove(key)
        written.remove(key)
        file(key).delete()
    }

    private suspend fun retain(owners: Set<String>) = files.withLock {
        held.keys.retainAll(owners)
        written.keys.retainAll(owners)
        val names = owners.map { file(it).name }.toSet()
        directory.listFiles()?.filter { it.name !in names }?.forEach(File::delete)
    }

    /** The key names a server and a user; the file name says neither. */
    private fun file(key: String) =
        File(directory, MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val PLAYING_WAIT_MS = 5_000L

        /** Six shelves take tens of kilobytes; anything near this was not written by [keep]. */
        const val LARGEST_FILE = 2_000_000L
    }
}
