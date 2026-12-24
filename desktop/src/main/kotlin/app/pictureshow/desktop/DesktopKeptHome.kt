/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * HOME-31: each viewer's last Home, one file per viewer beside the app's settings. It only makes a start look ready sooner,
 * so a failed read or write is nothing. Who may have one is the account list's to say: a viewer who signed out or was
 * removed loses theirs, and a Home read that outlives its session keeps nothing.
 */
internal class DesktopKeptHome(private val directory: File, private val accounts: AccountStore) {
    private val files = Mutex()
    private val written = mutableMapOf<String, String>()

    suspend fun read(account: Account): KeptHome? = locked {
        if (!owns(account)) return@locked null
        val text = file(account.key).takeIf { it.isFile && it.length() <= LARGEST }?.readText() ?: return@locked null
        decodeKeptHome(text, account)?.also { written[account.key] = text }
    }

    /** [home] null: there is nothing to open on any more. */
    suspend fun keep(account: Account, home: KeptHome?) { locked {
        if (!owns(account)) return@locked
        val text = home?.let { encodeKeptHome(it, account) }
        if (text == null) { written -= account.key; file(account.key).delete() }
        else if (written[account.key] != text) {
            directory.mkdirs()
            atomicPrivateWrite(file(account.key), text.toByteArray())
            written[account.key] = text
        }
    } }

    suspend fun retain(owners: Set<String>) { locked {
        written.keys.retainAll(owners)
        val names = owners.map { file(it).name }.toSet()
        directory.listFiles()?.filter { it.isFile && it.name !in names }?.forEach(File::delete)
    } }

    private suspend fun owns(account: Account) = accounts.load().privateStateOwners.any { it.key == account.key }

    /** The key names a server and a viewer; the file name says neither. */
    private fun file(key: String) = File(directory, MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })

    private suspend fun <T> locked(block: suspend () -> T): T? = withContext(Dispatchers.IO) {
        files.withLock {
            try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
        }
    }

    private companion object {
        /** Six shelves take tens of kilobytes; anything near this was not written by [keep]. */
        const val LARGEST = 2_000_000L
    }
}

/** Home as this viewer saw it last, on screen while every read runs as usual. False when nothing is kept or something is shown already. */
internal suspend fun DesktopController.openKeptHome(g: Long, a: Account, kept: KeptHome?): Boolean {
    if (kept == null || kept.libraries.any { kept.landing == "library:${it.id}" }) return false
    publish(g) { s ->
        if (s.homeRows.isNotEmpty() && s.catalog.homeOwner == a.key) return@publish s
        s.copy(account = a, route = DesktopRoute.Home, root = DESKTOP_ROOT_HOME, homeRows = kept.rows,
            catalog = DesktopCatalogState(homeOwner = a.key, showDatesRevision = catalogSession.showDatesRevision.get(), watchingEvidence = kept.evidence, libraries = kept.libraries))
    }
    // Nothing on the page was read just now, so the fresh Continue watching takes its place at once.
    catalogSession.settleWatching = true
    events.log("home opened=kept rows=${kept.rows.size}")
    return true
}

/** After a whole Home read: what the next start opens on. */
internal suspend fun DesktopController.keepHome(a: Account, landing: String) {
    val s = mutable.value
    if (s.account?.key != a.key || s.catalog.homeOwner != a.key) return
    val held = s.catalog.pendingWatching
    val rows = s.homeRows.mapNotNull { if (held != null && it == held.original) held.replacement else it }
    kept.keep(a, keptHome(a, rows, s.catalog.libraries, s.catalog.libraries, landing, s.catalog.watchingEvidence, null))
}
