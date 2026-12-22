/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.os.Environment
import app.pictureshow.core.offline.offlineEntryDir
import app.pictureshow.core.offline.offlineSafePath
import app.pictureshow.core.offline.offlineSha256Hex
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Every viewer's private bytes live under one directory named by a hash, in storage excluded from backup. The lists and
 * places always stay on the device; the media of a download may be on a memory card (OFF-16), and each download remembers
 * which, so choosing the other place later leaves what's saved where it is.
 */
internal class OfflineFiles(
    private val base: File,
    /** The app's own folder on each memory card that is in the device now. */
    private val cards: () -> List<File> = { emptyList() }
) {
    val root: File get() = File(base, "offline")
    val trash: File get() = File(root, "trash")
    private val json = Json { ignoreUnknownKeys = true }
    private val placesLock = Any()
    private val places by lazy { MutableStateFlow(readPlaces()) }

    /** An index that can't be read is made again from the cards that are in, so what's on them isn't looked for on the device. */
    private fun readPlaces(): OfflinePlaces {
        if (!placesFile().exists()) return OfflinePlaces()
        return runCatching { json.decodeFromString<OfflinePlaces>(placesFile().readText()) }.getOrElse {
            OfflinePlaces(
                entries = cards().flatMap { card ->
                    File(card, "offline").listFiles().orEmpty().filter { it.name.startsWith("a-") }.flatMap { account ->
                        File(account, "media").list().orEmpty().map { "${account.name}/$it" to card.path }
                    }
                }.toMap()
            )
        }
    }

    private fun placesFile() = File(root, "places.json")

    fun mountedCards(): List<File> = cards()

    /** Where new downloads go; the device itself while the chosen card is out. */
    fun chosenCard(): File? = places.value.chosen?.let { path -> cards().firstOrNull { it.path == path } }

    /** False when it couldn't be written; the choice is then what it was. */
    fun choosePlace(card: File?): Boolean = changePlaces { it.copy(chosen = card?.path) }

    /** One writer at a time, and nothing counts until it's on disk. False leaves everything as it was. */
    private fun changePlaces(change: (OfflinePlaces) -> OfflinePlaces): Boolean = synchronized(placesLock) {
        val now = places.value
        val next = change(now)
        val saved = next == now ||
            runCatching { placesFile().writeAtomically(json.encodeToString(OfflinePlaces.serializer(), next)) }.isSuccess
        if (saved) places.value = next
        saved
    }

    /** Remembers where new downloads go, before their first byte. False when that couldn't be written: they must not start. */
    fun place(accountKey: String, entryIds: List<String>): Boolean {
        val card = chosenCard()?.path
        val keys = entryIds.map { placeKey(accountKey, it) }
        return changePlaces { it.copy(entries = if (card == null) it.entries - keys.toSet() else it.entries + keys.associateWith { card }) }
    }

    private fun placeKey(accountKey: String, entryId: String) = "${accountDir(accountKey).name}/${offlineEntryDir(entryId)}"

    /** Which of these downloads are on a card that isn't in the device. */
    fun away(accountKey: String, entryIds: List<String>): Set<String> {
        val placed = entryIds.mapNotNull { id -> places.value.entries[placeKey(accountKey, id)]?.let { id to it } }
        if (placed.isEmpty()) return emptySet()
        val mounted = cards().map(File::getPath).toSet()
        return placed.filter { (_, card) -> card !in mounted }.map { it.first }.toSet()
    }

    /** True while this download is on a card that isn't in the device. */
    fun away(accountKey: String, entryId: String): Boolean {
        val card = places.value.entries[placeKey(accountKey, entryId)] ?: return false
        return cards().none { it.path == card }
    }

    private fun roots(): List<File> = listOf(root) + cards().map { File(it, "offline") }

    private fun accountName(accountKey: String) = "a-" + offlineSha256Hex(accountKey.encodeToByteArray()).take(32)

    fun accountDir(accountKey: String) = File(root, accountName(accountKey))
    fun accountDirs(): List<File> =
        roots().flatMap { place -> place.listFiles()?.filter { it.isDirectory && it.name.startsWith("a-") }.orEmpty() }

    private fun mediaDirs(accountKey: String): List<File> = roots().map { File(File(it, accountName(accountKey)), "media") }
    fun manifest(accountKey: String) = File(accountDir(accountKey), "manifest.json")
    fun progress(accountKey: String) = File(accountDir(accountKey), "progress.json")
    fun sessions() = File(root, "sessions.json")

    fun entryDir(accountKey: String, entryId: String): File {
        val card = places.value.entries[placeKey(accountKey, entryId)]
        val account = if (card == null) accountDir(accountKey) else File(File(card, "offline"), accountName(accountKey))
        return File(File(account, "media"), offlineEntryDir(entryId))
    }

    fun resource(accountKey: String, entryId: String, path: String): File {
        require(offlineSafePath(path)) { "Unsafe offline path" }
        return File(entryDir(accountKey, entryId), path)
    }

    /** Relative path -> size, as the manifest reconcile expects it. */
    fun inventory(accountKey: String): Map<String, Long> = mediaDirs(accountKey).flatMap { media ->
        media.walkTopDown().filter(File::isFile).map { it.relativeTo(media).invariantSeparatorsPath to it.length() }
    }.toMap()

    fun deleteMedia(accountKey: String, path: String) = mediaDirs(accountKey).forEach { File(it, path).delete() }

    /** Removes a download's bytes from wherever they are. False when some couldn't be; a card that is out is swept when it's back. */
    fun deleteEntry(accountKey: String, entryId: String): Boolean {
        val removed = mediaDirs(accountKey).map { File(it, offlineEntryDir(entryId)).deleteRecursively() }.all { it }
        val key = placeKey(accountKey, entryId)
        changePlaces { it.copy(entries = it.entries - key) }
        return removed
    }

    fun entryBytes(accountKey: String, entryId: String): Long =
        entryDir(accountKey, entryId).walkTopDown().filter(File::isFile).sumOf(File::length)

    fun moveAccountToTrash(accountKey: String) {
        val name = accountName(accountKey)
        roots().forEach { moveToTrash(File(it, name)) }
        changePlaces { places -> places.copy(entries = places.entries.filterKeys { !it.startsWith("$name/") }) }
    }

    /** A rename makes the viewer's data unreachable first; the slow delete follows and is retried at next start. */
    fun moveToTrash(dir: File): Boolean {
        if (!dir.exists()) return true
        val bin = File(requireNotNull(dir.parentFile), "trash")
        bin.mkdirs()
        return dir.renameTo(File(bin, dir.name + "-" + System.nanoTime()))
    }

    fun emptyTrash() {
        roots().forEach { place -> File(place, "trash").listFiles()?.forEach { it.deleteRecursively() } }
    }
}

@Serializable
private data class OfflinePlaces(val chosen: String? = null, val entries: Map<String, String> = emptyMap())

/** The app's folder on each memory card in [context]'s device. The first place Android lists is the device's own. */
internal fun memoryCards(context: Context): List<File> = runCatching {
    context.getExternalFilesDirs(null).drop(1).filterNotNull().filter {
        Environment.isExternalStorageRemovable(it) && Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED
    }
}.getOrDefault(emptyList())

/** A crash leaves the old file or the new one, never a torn one: sync, then rename over. */
internal fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val temp = File(parentFile, "$name.tmp")
    FileOutputStream(temp).use { out ->
        out.write(text.encodeToByteArray())
        out.fd.sync()
    }
    check(temp.renameTo(this)) { "Could not commit $name" }
}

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
