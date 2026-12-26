/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.playback.PlaybackPreferences
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Commit a sibling file before replacing the account snapshot. A failed read never resets sign-ins. */
class DesktopTextPersistence(private val file: File) : TextPersistence {
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        if (file.exists()) file.readText() else null
    }
    override suspend fun write(value: String) = withContext(Dispatchers.IO) {
        atomicPrivateWrite(file, value.toByteArray(Charsets.UTF_8))
    }
}

/**
 * The saved accounts, their tokens encrypted ([DesktopTokenCipher]). A file from before that is read once and encrypted; one whose
 * key the system doesn't give back asks for a new sign-in, and keeps what it has until then.
 */
internal class DesktopAccountPersistence(file: File, private val tokens: DesktopTokenCipher) : TextPersistence {
    private val under = DesktopTextPersistence(file)
    private val json = Json { ignoreUnknownKeys = true }
    /** As they stand in the file. */
    private val unopened = ConcurrentHashMap<String, Account>()

    /** Sign-outs the server hasn't heard of, whose token the system doesn't give back right now. Nobody can ask for them until it does. */
    @Volatile private var owedUnopened = emptyList<Account>()

    override suspend fun read(): String? {
        val saved = under.read() ?: return null
        return withContext(Dispatchers.IO) {
            val snapshot = json.decodeFromString<AccountSnapshot>(saved)
            val owed = mutableListOf<Account>()
            val opened = snapshot.copy(
                accounts = snapshot.accounts.map { account ->
                    tokens.open(account.key, account.accessToken)?.let { account.copy(accessToken = it) }
                        ?: account.copy(accessToken = "", expired = true).also { unopened[account.key] = account }
                },
                retiredDeviceAccounts = snapshot.retiredDeviceAccounts.mapNotNull { old -> tokens.open(old.key, old.accessToken) { owed += old }?.let { old.copy(accessToken = it) } }
            )
            owedUnopened = owed
            if ((snapshot.accounts + snapshot.retiredDeviceAccounts).any { it.accessToken.isNotBlank() && !tokens.sealed(it.accessToken) }) runCatching { write(json.encodeToString(opened)) }
            json.encodeToString(opened)
        }
    }

    override suspend fun write(value: String) = withContext(Dispatchers.IO) {
        val snapshot = json.decodeFromString<AccountSnapshot>(value)
        // Signed out or removed meanwhile: the server is told once the key is back.
        unopened.values.filter { old -> snapshot.accounts.none { it.key == old.key && !it.signedOut } }.forEach { old -> unopened.remove(old.key); owedUnopened += old }
        under.write(json.encodeToString(snapshot.copy(
            accounts = snapshot.accounts.map { account ->
                if (account.accessToken.isNotBlank()) unopened.remove(account.key)
                val kept = unopened[account.key]
                if (kept != null) account.copy(accessToken = kept.accessToken, expired = false)
                else account.copy(accessToken = tokens.seal(account.key, account.accessToken))
            },
            retiredDeviceAccounts = snapshot.retiredDeviceAccounts.map { it.copy(accessToken = tokens.seal(it.key, it.accessToken)) } + owedUnopened
        )))
    }
}

/** Access tokens as they stand on this computer, each bound to its owner. One that can't be encrypted is stored as it is. */
internal class DesktopTokenCipher(directory: File, vault: DesktopVault? = desktopVault(), key: String = "sign-ins.key") {
    private val cipher = DesktopSeerrCipher(File(directory, key), vault)
    // The account file is written often; each token needs encrypting once.
    private val known = ConcurrentHashMap<Pair<String, String>, String>()

    fun sealed(value: String) = value.startsWith(PREFIX)
    fun seal(owner: String, token: String): String {
        if (token.isBlank() || sealed(token)) return token
        return known[owner to token] ?: runCatching { PREFIX + cipher.encrypt("token:$owner", token) }
            .onFailure { recordDesktopPlayerFailure("sign-in-encryption", it) }.getOrNull()?.also { known[owner to token] = it } ?: token
    }

    /** [outOfReach]: the key is still there, but the system won't give it back now. The Keychain is locked, or somebody pressed Deny. */
    fun open(owner: String, stored: String, outOfReach: () -> Unit = {}): String? {
        if (!sealed(stored)) return stored
        return runCatching { cipher.decrypt("token:$owner", stored.removePrefix(PREFIX)) }
            .onFailure { if (it is IOException && it !is KeyGone) outOfReach() }.getOrNull()?.also { known[owner to it] = stored }
    }
    private companion object { const val PREFIX = "sealed1:" }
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
            askWho = p.getProperty("askWho")?.toBooleanStrictOrNull() ?: false,
            musicQuality = p.getProperty("musicQuality")?.takeIf { it in app.pictureshow.core.music.MUSIC_QUALITIES } ?: "auto",
            playback = readDesktopPlayback(p),
            look = DesktopLook(
                theme = DesktopThemeChoice.entries.find { it.name == p.getProperty("theme") } ?: DesktopThemeChoice.Dark,
                backdrops = p.getProperty("backdrops")?.toBooleanStrictOrNull() ?: true,
                logos = p.getProperty("logos")?.toBooleanStrictOrNull() ?: true,
                ticks = p.getProperty("ticks")?.toBooleanStrictOrNull() ?: true,
                lessMotion = p.getProperty("lessMotion")?.toBooleanStrictOrNull() ?: false,
                themeMusic = p.getProperty("themeMusic")?.toBooleanStrictOrNull() ?: false,
                clock = p.getProperty("clock")?.toBooleanStrictOrNull() ?: true
            ),
            libraryOpens = DesktopLibraryOpens.entries.find { it.name == p.getProperty("libraryOpens") } ?: DesktopLibraryOpens.Recommended,
            deviceName = app.pictureshow.core.cleanDeviceName(p.getProperty("deviceName")),
            soundOutput = p.getProperty("soundOutput")?.takeIf(String::isNotBlank)?.let { DesktopSoundOutput(it, p.getProperty("soundOutputLabel").orEmpty().ifBlank { it }) },
            language = p.getProperty("language")?.takeIf(String::isNotBlank)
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
            setProperty("askWho", settings.askWho.toString())
            setProperty("musicQuality", settings.musicQuality)
            writeDesktopPlayback(this, settings.playback)
            setProperty("theme", settings.look.theme.name)
            setProperty("backdrops", settings.look.backdrops.toString())
            setProperty("logos", settings.look.logos.toString())
            setProperty("ticks", settings.look.ticks.toString())
            setProperty("lessMotion", settings.look.lessMotion.toString())
            setProperty("themeMusic", settings.look.themeMusic.toString())
            setProperty("clock", settings.look.clock.toString())
            setProperty("libraryOpens", settings.libraryOpens.name)
            setProperty("deviceName", settings.deviceName.orEmpty())
            setProperty("language", settings.language.orEmpty())
            settings.soundOutput?.let { setProperty("soundOutput", it.name); setProperty("soundOutputLabel", it.label) }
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

/**
 * What the computer calls itself, as its owner sees it in the system's settings. A Mac that met its own name at home counts itself up,
 * "MacBook Pro (4)"; nobody called it that.
 */
internal fun desktopComputerName(): String? = runCatching {
    val os = System.getProperty("os.name")
    val name = when {
        os.startsWith("Windows") -> System.getenv("COMPUTERNAME")
        os.startsWith("Mac") -> ProcessBuilder("/usr/sbin/scutil", "--get", "ComputerName").redirectErrorStream(false).start().run {
            if (!waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) { destroyForcibly(); null }
            else if (exitValue() == 0) inputStream.bufferedReader().use { it.readText() }.trim().replace(Regex(" \\(\\d+\\)$"), "") else null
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
