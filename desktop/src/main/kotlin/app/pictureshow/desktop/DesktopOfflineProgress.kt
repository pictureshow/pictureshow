/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.offline.OfflineProgressRemote
import app.pictureshow.core.offline.OfflineUserDataWrite
import app.pictureshow.core.offline.offlineEntryDir
import app.pictureshow.core.offline.offlineSafePath
import app.pictureshow.core.offline.offlineSha256Hex
import app.pictureshow.core.tr
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Every viewer's private bytes live under one directory named by a hash, under the desktop data directory (OFF-10). */
internal class OfflineFiles(private val base: File) {
    val root: File get() = File(base, "offline")
    val trash: File get() = File(root, "trash")

    fun accountDir(accountKey: String) = File(root, "a-" + offlineSha256Hex(accountKey.encodeToByteArray()).take(32))
    fun accountDirs(): List<File> = root.listFiles()?.filter { it.isDirectory && it.name.startsWith("a-") }.orEmpty()
    fun mediaDir(accountKey: String) = File(accountDir(accountKey), "media")
    fun manifest(accountKey: String) = File(accountDir(accountKey), "manifest.json")
    fun progress(accountKey: String) = File(accountDir(accountKey), "progress.json")
    fun sessions() = File(root, "sessions.json")

    fun resource(accountKey: String, entryId: String, path: String): File {
        // Not shown: internal path check.
        require(offlineSafePath(path)) { "Unsafe offline path" }
        return File(File(mediaDir(accountKey), offlineEntryDir(entryId)), path)
    }

    /** Relative path -> size, as the manifest reconcile expects it. */
    fun inventory(accountKey: String): Map<String, Long> {
        val media = mediaDir(accountKey)
        return media.walkTopDown().filter(File::isFile).associate { it.relativeTo(media).invariantSeparatorsPath to it.length() }
    }

    /** A rename makes the viewer's data unreachable first; the slow delete follows and is retried at next start. */
    fun moveToTrash(dir: File): Boolean {
        if (!dir.exists()) return true
        trash.mkdirs()
        return dir.renameTo(File(trash, dir.name + "-" + System.nanoTime()))
    }

    fun emptyTrash() {
        trash.listFiles()?.forEach { it.deleteRecursively() }
    }
}

/** A crash leaves the old file or the new one, never a torn one; owner-only like every private file here. */
internal fun File.writeAtomically(text: String) = atomicPrivateWrite(this, text.encodeToByteArray())

internal fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal class OfflineApiProgressRemote(private val api: DesktopOfflineApi) : OfflineProgressRemote {
    override suspend fun sameViewer(account: Account) = api.sameViewer(account)
    override suspend fun read(account: Account, itemId: String) = api.userData(account, itemId)
    override suspend fun write(account: Account, itemId: String, write: OfflineUserDataWrite): Int? = try {
        api.writeUserData(account, itemId, write)
        200
    } catch (e: DesktopOfflineHttpException) {
        e.status
    } catch (e: IOException) {
        null
    }
}

/** Whole milliseconds: what the server keeps and gives back unchanged. */
internal fun watchedNow(): String = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString()

/** What a viewer hears after leaving a local viewing (P-11): progress reached the server, or it's kept here until the server is back. */
internal val OFFLINE_PROGRESS_KEPT get() = tr("Progress saved on this computer. It syncs when your server is back.")
