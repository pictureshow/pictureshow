/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.isSendableCustomHeader
import app.pictureshow.core.mergeCustomHeader
import app.pictureshow.core.retainedServerHeaderOrigins
import app.pictureshow.core.sanitizeSavedHeaders
import app.pictureshow.core.secureServerHeaderOrigin
import app.pictureshow.core.serverHeaderOrigin
import app.pictureshow.core.tr
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Read-only origin-scoped custom header lookup used by OkHttp network interceptors. */
fun interface ServerHeadersLookup {
    fun headersFor(url: String): List<CustomHeader>
}

internal val EmptyServerHeadersLookup = ServerHeadersLookup { emptyList() }

/**
 * AUTH-21: AndroidKeyStore AES-GCM cipher for per-server custom HTTP headers.
 * Each ciphertext is authenticated to the normalized server origin via AAD; key material never leaves AndroidKeyStore.
 */
class ServerHeadersCipher(private val legacyKeyMissing: ((String) -> Boolean)? = null, private val key: (() -> SecretKey?)? = null) {
    fun encrypt(origin: String, plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val alias = if (key == null) {
            initHeaderEncryption(cipher)
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key.invoke()))
            LEGACY_KEY_ALIAS
        }
        cipher.updateAAD(origin.toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(cipher.iv + sealed, Base64.NO_WRAP)
        return if (alias == LEGACY_KEY_ALIAS) encoded else "$alias:$encoded"
    }

    fun decrypt(origin: String, ciphertext: String): String {
        val alias = ciphertext.substringBefore(':', LEGACY_KEY_ALIAS)
        if (alias != LEGACY_KEY_ALIAS && !GENERATED_KEY_ALIAS.matches(alias)) throw MalformedHeaderData()
        val bytes = try {
            Base64.decode(ciphertext.substringAfter(':'), Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            throw MalformedHeaderData()
        }
        if (bytes.size <= 28) throw MalformedHeaderData()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val store = if (key == null) serverHeadersKeyStore() else null
        val existingKey = if (key != null) key.invoke() else store?.getKey(alias, null) as? SecretKey
        if (existingKey == null) {
            // Keystore 1 collapses a failed lookup and an absent alias. A successful alias listing can distinguish them.
            val confirmed = Build.VERSION.SDK_INT >= 31 ||
                legacyKeyMissing?.invoke(alias) == true ||
                (
                    store != null &&
                        runCatching {
                            proveLegacyAliasMissing(alias, { store.aliases().toList() }) { generateHeaderKey(HEADER_PROBE_ALIAS) }
                        }.getOrDefault(false)
                    )
            throw MissingHeaderKey(confirmed)
        }
        cipher.init(Cipher.DECRYPT_MODE, existingKey, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(origin.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}

private class MalformedHeaderData : Exception()
private class MissingHeaderKey(val confirmed: Boolean) : Exception()

private const val HEADER_PROBE_ALIAS = "pictureshow.server_headers.probe"
private const val LEGACY_KEY_ALIAS = "pictureshow.server_headers.v1"
private const val GENERATED_KEY_PREFIX = "pictureshow.server_headers.v2."
private val GENERATED_KEY_ALIAS = Regex("pictureshow\\.server_headers\\.v2\\.[0-9a-f-]{36}")

internal fun proveLegacyAliasMissing(alias: String, aliases: () -> List<String>, createProbe: () -> Unit): Boolean {
    val known = aliases()
    if (known.isNotEmpty()) return alias !in known
    createProbe()
    // One listing includes the canary and excludes the missing key. A failed list returns an empty set.
    val afterProbe = aliases()
    return HEADER_PROBE_ALIAS in afterProbe && alias !in afterProbe
}

private fun serverHeadersKeyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

@Synchronized
private fun initHeaderEncryption(cipher: Cipher): String {
    val store = serverHeadersKeyStore()
    val aliases = store.aliases().toList().filter(GENERATED_KEY_ALIAS::matches)
    for (alias in listOf(LEGACY_KEY_ALIAS) + aliases) {
        try {
            val key = store.getKey(alias, null) as? SecretKey ?: continue
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return alias
        } catch (_: KeyPermanentlyInvalidatedException) {
            // Existing ciphertext still refers to this alias. New writes use a different key.
        } catch (_: java.security.UnrecoverableKeyException) {
            // Some providers wrap both invalidation and temporary failure in this exception.
        }
    }
    // Use a fresh alias so an ambiguous read cannot overwrite a live key.
    val alias = "$GENERATED_KEY_PREFIX${UUID.randomUUID()}"
    cipher.init(Cipher.ENCRYPT_MODE, generateHeaderKey(alias))
    return alias
}

private fun generateHeaderKey(alias: String): SecretKey =
    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
    }.generateKey()

@Serializable
internal data class SavedServerHeaders(val names: List<String>, val encryptedValues: String, val missingNames: Set<String> = emptySet())

internal val SERVER_HEADERS_PREF = stringPreferencesKey("server_headers_v1")
internal val SERVER_HEADERS_REENTRY_PREF = stringSetPreferencesKey("server_headers_reentry_v1")
internal val serverHeadersJson = Json { ignoreUnknownKeys = true }

internal fun decodeSavedServerHeaders(values: Preferences): Map<String, SavedServerHeaders> {
    val raw = values[SERVER_HEADERS_PREF] ?: return emptyMap()
    return serverHeadersJson.decodeFromString<Map<String, SavedServerHeaders>>(raw)
}

private fun decodeSavedServerHeadersOrNull(values: Preferences): Map<String, SavedServerHeaders>? = try {
    decodeSavedServerHeaders(values)
} catch (_: SerializationException) {
    null
}

internal fun decodeReentryOrigins(values: Preferences): Set<String> = values[SERVER_HEADERS_REENTRY_PREF].orEmpty()

private fun writeReentryOrigins(values: MutablePreferences, origins: Set<String>) {
    if (origins.isEmpty()) {
        values.remove(SERVER_HEADERS_REENTRY_PREF)
    } else {
        values[SERVER_HEADERS_REENTRY_PREF] = origins
    }
}

/** A server that still has to cancel a token is only reached with its headers, though it is off the list. */
private fun AccountSnapshot.serversAsked(): List<app.pictureshow.core.Server> = rememberedServers + retiredDeviceAccounts.map { it.server }

/** Called in the same DataStore transaction as [AccountPersistence.write] when servers are removed. */
private fun retainServerHeaders(values: MutablePreferences, snapshot: AccountSnapshot): Boolean {
    val saved = decodeSavedServerHeadersOrNull(values)
    if (saved == null) {
        values.remove(SERVER_HEADERS_PREF)
    } else if (saved.isNotEmpty()) {
        val kept = retainedServerHeaderOrigins(saved.keys, snapshot.serversAsked())
        if (kept.size != saved.size) writeSavedServerHeaders(values, saved.filterKeys { it in kept })
    }
    if (values[SERVER_HEADERS_REENTRY_PREF] != null) {
        val reentry = decodeReentryOrigins(values)
        val keptReentry = retainedServerHeaderOrigins(reentry, snapshot.serversAsked())
        if (keptReentry.size != reentry.size) writeReentryOrigins(values, keptReentry)
    }
    return saved == null
}

private fun writeSavedServerHeaders(values: MutablePreferences, entries: Map<String, SavedServerHeaders>) {
    if (entries.isEmpty()) {
        values.remove(SERVER_HEADERS_PREF)
    } else {
        values[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(entries)
    }
}

internal enum class HeaderProblem {
    NEEDS_REENTRY,
    RETRY,
    HTTPS_REQUIRED,
    SERVER_REMOVED;

    val message get() = when (this) {
        NEEDS_REENTRY -> tr("Custom headers need re-entry.")
        RETRY -> tr("Custom headers are unavailable. Try again.")
        HTTPS_REQUIRED -> tr("Use an HTTPS address for custom headers.")
        SERVER_REMOVED -> tr("This server is no longer remembered.")
    }
}

internal data class SavedHeaderNames(val names: List<String>, val missing: Set<String>)

internal data class HeaderIssues(val byOrigin: Map<String, HeaderProblem> = emptyMap(), val unavailable: Boolean = false) {
    fun forRequest(url: String): HeaderProblem? = secureServerHeaderOrigin(url)?.let { origin ->
        if (unavailable) HeaderProblem.RETRY else byOrigin[origin]
    }

    fun forDialog(url: String): HeaderProblem? = byOrigin[serverHeaderOrigin(url)] ?: forRequest(url)
}

internal fun customHeadersLabel(count: Int, problem: HeaderProblem?): String = when (problem) {
    HeaderProblem.NEEDS_REENTRY -> tr("Custom headers · needs re-entry")
    HeaderProblem.RETRY -> tr("Custom headers · unavailable")
    HeaderProblem.HTTPS_REQUIRED -> tr("Custom headers · HTTPS required")
    else -> customHeadersTitle(count)
}

internal const val SIGN_IN_HEADERS = "auth.staged_headers"

internal sealed interface SignInHeaderState {
    data class Ready(val headers: SignInHeaders?) : SignInHeaderState
    data class Blocked(val reason: HeaderProblem) : SignInHeaderState
}

/** Loaded credentials and their problems are published together after each serialized write. */
class ServerHeadersStore(private val preferences: DataStore<Preferences>, private val cipher: ServerHeadersCipher = ServerHeadersCipher()) :
    ServerHeadersLookup {
    private data class Memory(
        val headers: Map<String, List<CustomHeader>> = emptyMap(),
        val issues: HeaderIssues = HeaderIssues(),
        val savedNames: Map<String, SavedHeaderNames> = emptyMap()
    )

    private sealed interface Read {
        data class Values(val headers: List<CustomHeader>) : Read
        data object Lost : Read
        data object Retry : Read
    }

    private val writeMutex = Mutex()
    private val memory = MutableStateFlow<Memory?>(null)
    private val retryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var retryJob: Job? = null
    internal val issues: Flow<HeaderIssues> = memory.map { it?.issues ?: HeaderIssues() }.distinctUntilChanged()
    internal val problems: Flow<Map<String, HeaderProblem>> = issues.map { it.byOrigin }

    internal val savedNames = memory.map { it?.savedNames.orEmpty() }.distinctUntilChanged()
    val headerNames: Flow<Map<String, List<String>>> = savedNames.map { entries -> entries.mapValues { it.value.names } }

    suspend fun load() {
        serializeWrite {
            try {
                reloadLocked()
            } finally {
                scheduleRetryLocked()
            }
        }
    }

    internal suspend fun reloadIfRetryable() {
        if (!needsRetry()) return
        withContext(Dispatchers.IO) {
            serializeWrite {
                if (needsRetry()) reloadForRecoveryLocked()
            }
        }
    }

    private suspend fun reloadForRecoveryLocked() {
        try {
            reloadLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The published failure continues to block requests.
        } finally {
            scheduleRetryLocked()
        }
    }

    private suspend fun <T> serializeWrite(write: suspend () -> T): T = writeMutex.withLock { withContext(NonCancellable) { write() } }

    private suspend fun reloadLocked() {
        try {
            loadLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val current = memory.value ?: Memory()
            memory.value = current.copy(issues = current.issues.copy(unavailable = true))
            throw e
        }
    }

    private fun scheduleRetryLocked() {
        if (retryJob?.isActive == true || !needsRetry()) return
        retryJob = retryScope.launch {
            for (pause in listOf(150L, 500L, 1_500L)) {
                delay(pause)
                val retry = serializeWrite {
                    if (needsRetry()) runCatching { reloadLocked() }
                    needsRetry()
                }
                if (!retry) return@launch
            }
        }
    }

    private fun needsRetry(): Boolean = memory.value?.issues?.let { it.unavailable || HeaderProblem.RETRY in it.byOrigin.values } == true

    private suspend fun loadLocked() {
        val prefs = preferences.data.first()
        val saved = decodeSavedServerHeaders(prefs)
        val repaired = saved.toMutableMap()
        val reentry = decodeReentryOrigins(prefs).mapNotNull(::secureServerHeaderOrigin).toMutableSet()
        val problems = mutableMapOf<String, HeaderProblem>()
        val decoded = buildMap {
            canonicalEntries(saved).forEach { (origin, stored) ->
                val (aad, entry) = stored
                if (secureServerHeaderOrigin(origin) == null) {
                    problems[origin] = HeaderProblem.HTTPS_REQUIRED
                    return@forEach
                }
                when (val result = read(aad, entry)) {
                    Read.Lost -> {
                        repaired[aad] = SavedServerHeaders(emptyList(), "", entry.missingNames + entry.names)
                        reentry += origin
                    }
                    Read.Retry -> problems[origin] = HeaderProblem.RETRY
                    is Read.Values -> {
                        val checked = sanitizeSavedHeaders(result.headers)
                        if (checked.sendable.isNotEmpty()) put(origin, checked.sendable)
                        val dropped = result.headers.filterNot(::isSendableCustomHeader).map(CustomHeader::name)
                        if (dropped.isNotEmpty() || entry.missingNames.isNotEmpty()) reentry += origin
                        val names = checked.sendable.map(CustomHeader::name)
                        if (checked.droppedAny || names != entry.names) {
                            try {
                                repaired[aad] = encode(aad, checked.sendable, entry.missingNames + dropped)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                problems[origin] = HeaderProblem.RETRY
                            }
                        }
                    }
                }
            }
        }
        if (repaired != saved || reentry != decodeReentryOrigins(prefs)) {
            preferences.edit {
                writeSavedServerHeaders(it, repaired)
                writeReentryOrigins(it, reentry)
            }
        }
        memory.value =
            Memory(decoded, HeaderIssues(reentry.associateWith { HeaderProblem.NEEDS_REENTRY } + problems), headerNamesFor(repaired))
    }

    private fun read(origin: String, entry: SavedServerHeaders): Read =
        if (entry.encryptedValues.isEmpty() && entry.names.isEmpty()) Read.Values(emptyList()) else decode(origin, entry.encryptedValues)

    private fun decode(origin: String, sealed: String): Read {
        val plaintext = try {
            cipher.decrypt(origin, sealed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // AndroidKeyStore also wraps temporary service errors in InvalidKeyException,
            // UnrecoverableKeyException and IllegalBlockSizeException. Unknown failures are retryable.
            return when (e) {
                is AEADBadTagException, is KeyPermanentlyInvalidatedException, is MalformedHeaderData -> Read.Lost
                is MissingHeaderKey -> if (e.confirmed) Read.Lost else Read.Retry
                else -> Read.Retry
            }
        }
        return try {
            Read.Values(serverHeadersJson.decodeFromString<List<CustomHeader>>(plaintext))
        } catch (_: SerializationException) {
            Read.Lost
        } catch (_: IllegalArgumentException) {
            Read.Lost
        }
    }

    private fun encode(origin: String, headers: List<CustomHeader>, missingNames: Set<String> = emptySet()): SavedServerHeaders =
        SavedServerHeaders(
            headers.map(CustomHeader::name),
            if (headers.isEmpty()) "" else cipher.encrypt(origin, serverHeadersJson.encodeToString(headers)),
            missingNames
        )

    private suspend fun ensureLoadedLocked() {
        if (memory.value != null) return
        try {
            reloadLocked()
        } finally {
            scheduleRetryLocked()
        }
    }

    override fun headersFor(url: String): List<CustomHeader> {
        val origin = secureServerHeaderOrigin(url) ?: return emptyList()
        if (memory.value == null) {
            try {
                runBlocking { serializeWrite { ensureLoadedLocked() } }
            } catch (e: Exception) {
                throw HeaderRequestBlocked(HeaderProblem.RETRY, e)
            }
        }
        val current = checkNotNull(memory.value)
        current.issues.forRequest(origin)?.let { throw HeaderRequestBlocked(it) }
        return current.headers[origin].orEmpty()
    }

    internal fun sealSignInHeaders(attempt: SignInHeaders): String = encode(attempt.origin, attempt.headers).encryptedValues

    /** The scoped request gets the same admissibility check as the account write. */
    internal suspend fun headersWithDrafts(origin: String, drafts: List<CustomHeader>): List<CustomHeader> = serializeWrite {
        ensureLoadedLocked()
        val current = checkNotNull(memory.value)
        val problem = current.issues.forRequest(origin)
        if (problem != null) {
            if (current.issues.unavailable) throw HeaderEditException(problem)
            val entry = current.savedNames[origin]
            val required = if (problem == HeaderProblem.NEEDS_REENTRY) {
                entry?.missing.orEmpty()
            } else {
                entry?.let { it.names + it.missing }.orEmpty()
            }
            if (!coversNames(drafts.map(CustomHeader::name), required)) throw HeaderEditException(problem)
        }
        drafts.fold(current.headers[origin].orEmpty(), ::mergeCustomHeader)
    }

    internal suspend fun signInHeaders(serverUrl: String, sealed: String?): SignInHeaderState {
        val origin = secureServerHeaderOrigin(serverUrl)
        if (origin == null) {
            return if (sealed == null) SignInHeaderState.Ready(null) else SignInHeaderState.Blocked(HeaderProblem.HTTPS_REQUIRED)
        }
        if (sealed == null) {
            serializeWrite { ensureLoadedLocked() }
            val problem = memory.value?.issues?.forRequest(origin)
            return if (problem == null) SignInHeaderState.Ready(null) else SignInHeaderState.Blocked(problem)
        }
        return when (val result = decode(origin, sealed)) {
            Read.Lost -> SignInHeaderState.Blocked(HeaderProblem.NEEDS_REENTRY)
            Read.Retry -> SignInHeaderState.Blocked(HeaderProblem.RETRY)
            is Read.Values -> {
                val checked = sanitizeSavedHeaders(result.headers)
                if (checked.droppedAny || checked.sendable.isEmpty()) {
                    SignInHeaderState.Blocked(HeaderProblem.NEEDS_REENTRY)
                } else {
                    try {
                        headersWithDrafts(origin, checked.sendable)
                        SignInHeaderState.Ready(SignInHeaders(origin, checked.sendable))
                    } catch (e: HeaderEditException) {
                        SignInHeaderState.Blocked(e.problem)
                    }
                }
            }
        }
    }

    /** The account snapshot, pruning, and the exact sign-in values share one DataStore edit and writer lock. */
    internal suspend fun writeAccounts(snapshot: AccountSnapshot, attempt: SignInHeaders?, write: (MutablePreferences) -> Unit) {
        serializeWrite {
            if (attempt != null) ensureLoadedLocked()
            var committed: List<CustomHeader>? = null
            var resetCorruption = false
            val after = preferences.edit { prefs ->
                write(prefs)
                if (attempt != null) {
                    committed = updateHeaders(prefs, attempt.origin, suppliedNames = attempt.headers.map(CustomHeader::name)) { existing ->
                        attempt.headers.fold(existing, ::mergeCustomHeader)
                    }
                }
                resetCorruption = retainServerHeaders(prefs, snapshot)
            }
            if (resetCorruption) {
                reloadForRecoveryLocked()
                return@serializeWrite
            }
            val current = memory.value ?: return@serializeWrite
            val active = retainedServerHeaderOrigins(
                current.headers.keys + current.issues.byOrigin.keys + listOfNotNull(attempt?.origin),
                snapshot.serversAsked()
            )
            val headers = current.headers.filterKeys { it in active }.toMutableMap()
            if (attempt != null) headers[attempt.origin] = checkNotNull(committed)
            val problems = current.issues.byOrigin.filterKeys { it in active && it != attempt?.origin }
            memory.value =
                Memory(
                    headers,
                    current.issues.copy(byOrigin = persistedReentry(after) + problems),
                    headerNamesFor(decodeSavedServerHeaders(after))
                )
        }
    }

    internal suspend fun saveForServer(serverUrl: String, headers: List<CustomHeader>) {
        val origin = secureServerHeaderOrigin(serverUrl) ?: return
        changeHeaders(origin, replace = true) { headers.filter(::isSendableCustomHeader) }
    }

    internal suspend fun addHeader(serverUrl: String, header: CustomHeader) {
        val origin = secureServerHeaderOrigin(serverUrl) ?: throw HeaderEditException(HeaderProblem.HTTPS_REQUIRED)
        if (isSendableCustomHeader(header)) changeHeaders(origin) { mergeCustomHeader(it, header) }
    }

    internal suspend fun removeHeader(serverUrl: String, name: String) {
        val origin = serverHeaderOrigin(serverUrl) ?: throw HeaderEditException(HeaderProblem.HTTPS_REQUIRED)
        changeHeaders(origin, removedName = name) { values -> values.filterNot { it.name.equals(name, ignoreCase = true) } }
    }

    internal suspend fun clearHeaders(serverUrl: String) {
        val origin = serverHeaderOrigin(serverUrl) ?: throw HeaderEditException(HeaderProblem.HTTPS_REQUIRED)
        changeHeaders(origin, replace = true, requireRemembered = true) { emptyList() }
    }

    private suspend fun changeHeaders(
        origin: String,
        replace: Boolean = false,
        requireRemembered: Boolean = !replace,
        removedName: String? = null,
        change: (List<CustomHeader>) -> List<CustomHeader>
    ) {
        serializeWrite {
            // Clear is a recovery path even when reading or decrypting the old entry has failed.
            if (!replace) ensureLoadedLocked()
            var headers = emptyList<CustomHeader>()
            var resetCorruption = false
            try {
                val after = preferences.edit { prefs ->
                    if (requireRemembered &&
                        prefs[ACCOUNTS_PREF]?.let { raw ->
                            val snapshot = serverHeadersJson.decodeFromString<AccountSnapshot>(raw)
                            snapshot.rememberedServers.any { serverHeaderOrigin(it.url) == origin }
                        } != true
                    ) {
                        throw HeaderEditException(HeaderProblem.SERVER_REMOVED)
                    }
                    val saved = if (replace) decodeSavedServerHeadersOrNull(prefs) else decodeSavedServerHeaders(prefs)
                    resetCorruption = saved == null
                    headers = updateHeaders(prefs, origin, replace, removedName = removedName, saved = saved.orEmpty(), change = change)
                }
                val before = memory.value
                if (resetCorruption || before == null || before.issues.unavailable) {
                    // Rebuild other origins too when startup could not read their entries.
                    reloadForRecoveryLocked()
                } else {
                    val all = if (headers.isEmpty() || secureServerHeaderOrigin(origin) == null) {
                        before.headers - origin
                    } else {
                        before.headers + (origin to headers)
                    }
                    val saved = decodeSavedServerHeaders(after)
                    val legacy = canonicalEntries(saved).keys.filter { secureServerHeaderOrigin(it) == null }
                    val problems =
                        persistedReentry(after) + (before.issues.byOrigin - origin) + legacy.associateWith { HeaderProblem.HTTPS_REQUIRED }
                    memory.value = Memory(all, HeaderIssues(problems), headerNamesFor(saved))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HeaderEditException || e.problem == HeaderProblem.RETRY) {
                    val before = memory.value
                    if (before != null) {
                        val issues = before.issues.copy(byOrigin = before.issues.byOrigin + (origin to HeaderProblem.RETRY))
                        memory.value = before.copy(issues = issues)
                        scheduleRetryLocked()
                    }
                }
                throw e
            }
        }
    }

    private fun updateHeaders(
        prefs: MutablePreferences,
        origin: String,
        replace: Boolean = false,
        suppliedNames: List<String> = emptyList(),
        removedName: String? = null,
        saved: Map<String, SavedServerHeaders> = decodeSavedServerHeaders(prefs),
        change: (List<CustomHeader>) -> List<CustomHeader>
    ): List<CustomHeader> {
        val stored = canonicalEntries(saved)[origin]
        val previous = stored?.value
        val missing = if (replace) mutableSetOf() else previous?.missingNames.orEmpty().toMutableSet()
        val existing = if (replace || previous == null) {
            emptyList()
        } else {
            when (val result = read(checkNotNull(stored).key, previous)) {
                Read.Retry -> {
                    // A successful sign-in with a complete set of explicitly entered values can replace an unreadable entry.
                    val allNames = previous.names + previous.missingNames
                    if (!coversNames(suppliedNames, allNames)) {
                        throw HeaderEditException(HeaderProblem.RETRY)
                    }
                    emptyList()
                }
                Read.Lost -> {
                    missing += previous.names
                    emptyList()
                }
                is Read.Values -> {
                    missing += result.headers.filterNot(::isSendableCustomHeader).map(CustomHeader::name)
                    result.headers.filter(::isSendableCustomHeader)
                }
            }
        }
        val updated = change(existing)
        missing.removeAll { name -> name.equals(removedName, ignoreCase = true) || updated.any { it.name.equals(name, ignoreCase = true) } }
        if (suppliedNames.isNotEmpty() && missing.isNotEmpty()) throw HeaderEditException(HeaderProblem.NEEDS_REENTRY)
        val entries = saved.filterKeys { serverHeaderOrigin(it) != origin }.toMutableMap()
        if (updated.isNotEmpty() || missing.isNotEmpty()) entries[origin] = encode(origin, updated, missing)
        writeSavedServerHeaders(prefs, entries)
        val reentry = decodeReentryOrigins(prefs).filterNot { serverHeaderOrigin(it) == origin }.toSet()
        writeReentryOrigins(prefs, if (missing.isEmpty() || secureServerHeaderOrigin(origin) == null) reentry else reentry + origin)
        return updated
    }
}

private fun canonicalEntries(saved: Map<String, SavedServerHeaders>): Map<String, Map.Entry<String, SavedServerHeaders>> = buildMap {
    for (entry in saved.entries) {
        val origin = serverHeaderOrigin(entry.key) ?: continue
        // Keep the old spelling as AAD when reading. Explicit edits write the canonical origin.
        if (origin == entry.key || origin !in this) put(origin, entry)
    }
}

private fun headerNamesFor(saved: Map<String, SavedServerHeaders>): Map<String, SavedHeaderNames> =
    canonicalEntries(saved).mapValues { (_, stored) -> SavedHeaderNames(stored.value.names, stored.value.missingNames) }

private fun coversNames(supplied: List<String>, required: Collection<String>): Boolean =
    required.isNotEmpty() && required.all { name -> supplied.any { it.equals(name, ignoreCase = true) } }

private fun persistedReentry(prefs: Preferences): Map<String, HeaderProblem> =
    decodeReentryOrigins(prefs).mapNotNull(::secureServerHeaderOrigin).associateWith { HeaderProblem.NEEDS_REENTRY }

internal class HeaderEditException(val problem: HeaderProblem) : Exception(problem.message)

internal class HeaderRequestBlocked(val problem: HeaderProblem, cause: Throwable? = null) : IOException(problem.message, cause)

/**
 * AUTH-21: OkHttp network interceptor attaching custom headers strictly for the matching server origin.
 * Installed as a network interceptor so headers added for hop 1 are never carried by OkHttp onto a cross-origin redirect.
 * A header OkHttp would refuse is skipped, never thrown: an exception here would crash the app on every request.
 */
internal class ServerHeadersInterceptor(private val lookup: ServerHeadersLookup) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val incoming = chain.request()
        if (!incoming.url.isHttps) return chain.proceed(incoming)
        val custom = lookup.headersFor(incoming.url.toString())
        if (custom.isEmpty()) return chain.proceed(incoming)
        val builder = incoming.newBuilder()
        custom.forEach { header -> builder.safeHeader(header) }
        return chain.proceed(builder.build())
    }
}

/** Sets [header] when it is sendable; skips it otherwise (OkHttp throws IllegalArgumentException on a bad header). */
internal fun Request.Builder.safeHeader(header: CustomHeader) {
    if (!isSendableCustomHeader(header)) return
    try {
        header(header.name, header.value)
    } catch (_: IllegalArgumentException) {
        // Unreachable while isSendableCustomHeader matches OkHttp's rules; a skipped header beats a crash.
    }
}
