/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.TextPersistence
import app.pictureshow.core.playback.PlaybackPreferences
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Commit a sibling file before replacing the account snapshot. A failed read never resets sign-ins. */
class DesktopTextPersistence(private val file: File) : TextPersistence {
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        if (file.exists()) file.readText() else null
    }
    override suspend fun write(value: String) = withContext(Dispatchers.IO) {
        atomicPrivateWrite(file, value.toByteArray(Charsets.UTF_8))
    }
}

internal fun atomicPrivateWrite(file: File, bytes: ByteArray) {
    Files.createDirectories(file.parentFile.toPath())
    runCatching { Files.setPosixFilePermissions(file.parentFile.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)) }
    val temporary = Files.createTempFile(file.parentFile.toPath(), ".pictureshow-", ".tmp")
    try {
        runCatching { Files.setPosixFilePermissions(temporary, setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)) }
        java.io.FileOutputStream(temporary.toFile()).use { stream -> stream.write(bytes); stream.fd.sync() }
        Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

class DesktopSettingsStore(private val file: File) {
    fun read(): DesktopSettings {
        if (!file.exists()) return DesktopSettings()
        val p = Properties().apply { file.inputStream().use(::load) }
        return DesktopSettings(
            bitrateMbps = PlaybackPreferences.decode(bitrateMbps = p.getProperty("bitrate")?.toIntOrNull()).bitrateMbps,
            conversionNotice = p.getProperty("conversionNotice")?.toBooleanStrictOrNull() ?: true,
            autoplayNext = p.getProperty("autoplayNext")?.toBooleanStrictOrNull() ?: true,
            volume = (p.getProperty("volume")?.toIntOrNull() ?: 80).coerceIn(0, 100),
            largeInterface = p.getProperty("largeInterface")?.toBooleanStrictOrNull() ?: false,
            musicQuality = p.getProperty("musicQuality")?.takeIf { it in app.pictureshow.core.music.MUSIC_QUALITIES } ?: "auto",
            playback = readDesktopPlayback(p),
            look = DesktopLook(
                theme = DesktopThemeChoice.entries.find { it.name == p.getProperty("theme") } ?: DesktopThemeChoice.Dark,
                backdrops = p.getProperty("backdrops")?.toBooleanStrictOrNull() ?: true,
                logos = p.getProperty("logos")?.toBooleanStrictOrNull() ?: true,
                ticks = p.getProperty("ticks")?.toBooleanStrictOrNull() ?: true,
                lessMotion = p.getProperty("lessMotion")?.toBooleanStrictOrNull() ?: false,
                themeMusic = p.getProperty("themeMusic")?.toBooleanStrictOrNull() ?: false
            ),
            libraryOpens = DesktopLibraryOpens.entries.find { it.name == p.getProperty("libraryOpens") } ?: DesktopLibraryOpens.Recommended,
            deviceName = app.pictureshow.core.cleanDeviceName(p.getProperty("deviceName"))
        )
    }
    @Synchronized fun write(settings: DesktopSettings) {
        PlaybackPreferences.validateBitrate(settings.bitrateMbps)
        require(settings.volume in 0..100)
        require(settings.musicQuality in app.pictureshow.core.music.MUSIC_QUALITIES)
        val p = Properties().apply {
            setProperty("bitrate", settings.bitrateMbps?.toString().orEmpty())
            setProperty("conversionNotice", settings.conversionNotice.toString())
            setProperty("autoplayNext", settings.autoplayNext.toString())
            setProperty("volume", settings.volume.toString())
            setProperty("largeInterface", settings.largeInterface.toString())
            setProperty("musicQuality", settings.musicQuality)
            writeDesktopPlayback(this, settings.playback)
            setProperty("theme", settings.look.theme.name)
            setProperty("backdrops", settings.look.backdrops.toString())
            setProperty("logos", settings.look.logos.toString())
            setProperty("ticks", settings.look.ticks.toString())
            setProperty("lessMotion", settings.look.lessMotion.toString())
            setProperty("themeMusic", settings.look.themeMusic.toString())
            setProperty("libraryOpens", settings.libraryOpens.name)
            setProperty("deviceName", settings.deviceName.orEmpty())
        }
        val bytes = java.io.ByteArrayOutputStream().use { out -> p.store(out, "Pictureshow desktop preferences"); out.toByteArray() }
        atomicPrivateWrite(file, bytes)
    }
}

/** SET-30: the tab each viewer left each library on. Losing it costs a click, so it never stands in the way. */
internal class DesktopLibraryTabs(private val file: File) {
    private val tabs = Properties().apply { runCatching { if (file.exists()) file.inputStream().use(::load) } }
    private fun key(account: app.pictureshow.core.Account, library: String) = "${account.key}|$library"
    @Synchronized fun last(account: app.pictureshow.core.Account, library: String): String? = tabs.getProperty(key(account, library))
    @Synchronized fun remember(account: app.pictureshow.core.Account, library: String, tab: String) {
        if (tabs.setProperty(key(account, library), tab) == tab) return
        runCatching { atomicPrivateWrite(file, java.io.ByteArrayOutputStream().use { out -> tabs.store(out, "Pictureshow library tabs"); out.toByteArray() }) }
    }
}

/** What the computer calls itself, as its owner sees it in the system's settings. */
internal fun desktopComputerName(): String? = runCatching {
    val os = System.getProperty("os.name")
    val name = when {
        os.startsWith("Windows") -> System.getenv("COMPUTERNAME")
        os.startsWith("Mac") -> ProcessBuilder("/usr/sbin/scutil", "--get", "ComputerName").redirectErrorStream(false).start().run {
            if (!waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) { destroyForcibly(); null }
            else if (exitValue() == 0) inputStream.bufferedReader().use { it.readText() } else null
        }
        else -> File("/etc/hostname").takeIf(File::canRead)?.readText()
    }
    app.pictureshow.core.cleanDeviceName(name)
}.getOrNull()

fun desktopDataDirectory(): File {
    MacStoreStorage.packaged?.let { return it.applicationData() }
    System.getenv("PICTURESHOW_DATA_DIR")?.let { return File(it) }
    val os = System.getProperty("os.name")
    val base = when {
        os.startsWith("Windows") -> File(System.getenv("APPDATA") ?: System.getProperty("user.home"))
        os.startsWith("Mac") -> File(System.getProperty("user.home"), "Library/Application Support")
        else -> File(System.getenv("XDG_DATA_HOME") ?: File(System.getProperty("user.home"), ".local/share").path)
    }
    return File(base, "Pictureshow")
}
