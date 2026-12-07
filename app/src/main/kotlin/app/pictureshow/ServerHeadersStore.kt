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
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
class ServerHeadersCipher(private val key: (() -> SecretKey?)? = null) {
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
        val existingKey = if (key != null) key.invoke() else serverHeadersKeyStore().getKey(alias, null) as? SecretKey
        // Keystore 1 reports null both for a missing key and for a binder disconnect.
        if (existingKey == null) throw MissingHeaderKey(confirmed = Build.VERSION.SDK_INT >= 31)
        cipher.init(Cipher.DECRYPT_MODE, existingKey, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(origin.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}

private class MalformedHeaderData : Exception()
private class MissingHeaderKey(val confirmed: Boolean) : Exception()

private const val LEGACY_KEY_ALIAS = "pictureshow.server_headers.v1"
private const val GENERATED_KEY_PREFIX = "pictureshow.server_headers.v2."
private val GENERATED_KEY_ALIAS = Regex("pictureshow\\.server_headers\\.v2\\.[0-9a-f-]{36}")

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
    val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
    }.generateKey()
    cipher.init(Cipher.ENCRYPT_MODE, key)
    return alias
}

@Serializable
internal data class SavedServerHeaders(val names: List<String>, val encryptedValues: String, val missingNames: Set<String> = emptySet())

internal val SERVER_HEADERS_PREF = stringPreferencesKey("server_headers_v1")
internal val SERVER_HEADERS_REENTRY_PREF = stringSetPreferencesKey("server_headers_reentry_v1")
internal val serverHeadersJson = Json { ignoreUnknownKeys = true }

internal fun decodeSavedServerHeaders(values: Preferences): Map<String, SavedServerHeaders> {
    val raw = values[SERVER_HEADERS_PREF] ?: return emptyMap()
    return runCatching { serverHeadersJson.decodeFromString<Map<String, SavedServerHeaders>>(raw) }.getOrDefault(emptyMap())
}

internal fun decodeReentryOrigins(values: Preferences): Set<String> = values[SERVER_HEADERS_REENTRY_PREF].orEmpty()

private fun writeReentryOrigins(values: MutablePreferences, origins: Set<String>) {
    if (origins.isEmpty()) {
        values.remove(SERVER_HEADERS_REENTRY_PREF)
    } else {
        values[SERVER_HEADERS_REENTRY_PREF] = origins
    }
}

/** Called in the same DataStore transaction as [AccountPersistence.write] when servers are removed. */
internal fun retainServerHeaders(values: MutablePreferences, snapshot: AccountSnapshot) {
    if (values[SERVER_HEADERS_PREF] != null) {
        val saved = decodeSavedServerHeaders(values)
        val kept = retainedServerHeaderOrigins(saved.keys, snapshot.rememberedServers)
        if (kept.size != saved.size) writeSavedServerHeaders(values, saved.filterKeys { it in kept })
    }
    if (values[SERVER_HEADERS_REENTRY_PREF] != null) {
        val reentry = decodeReentryOrigins(values)
        val keptReentry = retainedServerHeaderOrigins(reentry, snapshot.rememberedServers)
        if (keptReentry.size != reentry.size) writeReentryOrigins(values, keptReentry)
    }
}

private fun writeSavedServerHeaders(values: MutablePreferences, entries: Map<String, SavedServerHeaders>) {
    if (entries.isEmpty()) {
        values.remove(SERVER_HEADERS_PREF)
    } else {
        values[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(entries)
    }
}

internal enum class HeaderProblem(val message: String) {
    NEEDS_REENTRY("Custom headers need re-entry."),
    RETRY("Custom headers are unavailable. Try again."),
    HTTPS_REQUIRED("Use an HTTPS address for custom headers."),
    SERVER_REMOVED("This server is no longer remembered.")
}

internal const val SIGN_IN_HEADERS = "auth.staged_headers"

internal sealed interface SignInHeaderState {
    data class Ready(val headers: SignInHeaders?) : SignInHeaderState
    data class Blocked(val reason: HeaderProblem) : SignInHeaderState
}

/** Loaded credentials and their problems are published together after each serialized write. */
class ServerHeadersStore(private val preferences: DataStore<Preferences>, private val cipher: ServerHeadersCipher = ServerHeadersCipher()) :
    ServerHeadersLookup {
    private data class Memory(val headers: Map<String, List<CustomHeader>>, val reentry: Set<String>, val retry: Set<String>)

    private sealed interface Read {
        data class Values(val headers: List<CustomHeader>) : Read
        data object Lost : Read
        data object Retry : Read
    }

    private val writeMutex = Mutex()
    private val memory = AtomicReference<Memory?>(null)
    private val mutableProblems = MutableStateFlow<Map<String, HeaderProblem>>(emptyMap())
    internal val problems: StateFlow<Map<String, HeaderProblem>> = mutableProblems.asStateFlow()

    /** Only names of usable or temporarily unavailable headers. Missing names are represented by a recovery message. */
    val headerNames: Flow<Map<String, List<String>>> = preferences.data.map { prefs ->
        decodeSavedServerHeaders(prefs).mapValues { (origin, entry) ->
            if (secureServerHeaderOrigin(origin) == null) emptyList() else entry.names
        }
    }

    private fun publish(next: Memory) {
        memory.set(next)
        mutableProblems.value =
            (next.reentry.associateWith { HeaderProblem.NEEDS_REENTRY } + next.retry.associateWith { HeaderProblem.RETRY })
    }

    suspend fun load() {
        serializeWrite { loadLocked() }
    }

    private suspend fun <T> serializeWrite(write: suspend () -> T): T = writeMutex.withLock { withContext(NonCancellable) { write() } }

    private suspend fun loadLocked() {
        val prefs = preferences.data.first()
        val saved = decodeSavedServerHeaders(prefs)
        val repaired = saved.toMutableMap()
        val reentry = decodeReentryOrigins(prefs).toMutableSet()
        val retry = mutableSetOf<String>()
        val decoded = buildMap {
            saved.forEach { (origin, entry) ->
                if (secureServerHeaderOrigin(origin) == null) {
                    reentry += origin
                    return@forEach
                }
                when (val result = read(origin, entry)) {
                    Read.Lost -> {
                        repaired[origin] = SavedServerHeaders(emptyList(), "", entry.missingNames + entry.names)
                        reentry += origin
                    }
                    Read.Retry -> retry += origin
                    is Read.Values -> {
                        val checked = sanitizeSavedHeaders(result.headers)
                        if (checked.sendable.isNotEmpty()) put(origin, checked.sendable)
                        val dropped = result.headers.filterNot(::isSendableCustomHeader).map(CustomHeader::name)
                        if (dropped.isNotEmpty()) reentry += origin
                        val names = checked.sendable.map(CustomHeader::name)
                        if (checked.droppedAny || names != entry.names) {
                            try {
                                repaired[origin] = encode(origin, checked.sendable, entry.missingNames + dropped)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                retry += origin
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
        publish(Memory(decoded, reentry, retry))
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

    private fun ensureLoaded() {
        if (memory.get() == null) {
            runCatching {
                runBlocking { serializeWrite { if (memory.get() == null) loadLocked() } }
            }
        }
    }

    override fun headersFor(url: String): List<CustomHeader> {
        val origin = secureServerHeaderOrigin(url) ?: return emptyList()
        ensureLoaded()
        return memory.get()?.headers?.get(origin).orEmpty()
    }

    internal fun sealSignInHeaders(attempt: SignInHeaders): String = encode(attempt.origin, attempt.headers).encryptedValues

    internal suspend fun signInHeaders(serverUrl: String, sealed: String?): SignInHeaderState {
        val origin = secureServerHeaderOrigin(serverUrl)
        if (sealed != null) {
            if (origin == null) return SignInHeaderState.Blocked(HeaderProblem.NEEDS_REENTRY)
            return when (val result = decode(origin, sealed)) {
                Read.Lost -> SignInHeaderState.Blocked(HeaderProblem.NEEDS_REENTRY)
                Read.Retry -> SignInHeaderState.Blocked(HeaderProblem.RETRY)
                is Read.Values -> {
                    val checked = sanitizeSavedHeaders(result.headers)
                    if (checked.droppedAny || checked.sendable.isEmpty()) {
                        SignInHeaderState.Blocked(HeaderProblem.NEEDS_REENTRY)
                    } else {
                        SignInHeaderState.Ready(SignInHeaders(origin, checked.sendable))
                    }
                }
            }
        }
        val storageOrigin = serverHeaderOrigin(serverUrl)
        serializeWrite {
            if (memory.get() == null || (storageOrigin != null && storageOrigin in memory.get()?.retry.orEmpty())) loadLocked()
        }
        return storageOrigin?.let(problems.value::get)?.let { SignInHeaderState.Blocked(it) } ?: SignInHeaderState.Ready(null)
    }

    /** The account snapshot, pruning, and the exact sign-in values share one DataStore edit and writer lock. */
    internal suspend fun writeAccounts(snapshot: AccountSnapshot, attempt: SignInHeaders?, write: (MutablePreferences) -> Unit) {
        serializeWrite {
            if (attempt != null && memory.get() == null) loadLocked()
            var committed: List<CustomHeader>? = null
            val after = preferences.edit { prefs ->
                write(prefs)
                if (attempt != null) {
                    committed = updateHeaders(prefs, attempt.origin, suppliedNames = attempt.headers.map(CustomHeader::name)) { existing ->
                        attempt.headers.fold(existing, ::mergeCustomHeader)
                    }
                }
                retainServerHeaders(prefs, snapshot)
            }
            val current = memory.get() ?: return@serializeWrite
            val active =
                retainedServerHeaderOrigins(
                    current.headers.keys + current.retry + listOfNotNull(attempt?.origin),
                    snapshot.rememberedServers
                )
            val headers = current.headers.filterKeys { it in active }.toMutableMap()
            if (attempt != null) headers[attempt.origin] = checkNotNull(committed)
            val retry = current.retry.filterTo(mutableSetOf()) { it in active && it != attempt?.origin }
            publish(Memory(headers, decodeReentryOrigins(after), retry))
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
        val origin = secureServerHeaderOrigin(serverUrl) ?: throw HeaderEditException(HeaderProblem.HTTPS_REQUIRED)
        changeHeaders(origin) { values -> values.filterNot { it.name.equals(name, ignoreCase = true) } }
    }

    private suspend fun changeHeaders(origin: String, replace: Boolean = false, change: (List<CustomHeader>) -> List<CustomHeader>) {
        serializeWrite {
            if (memory.get() == null) loadLocked()
            var headers = emptyList<CustomHeader>()
            try {
                val after = preferences.edit { prefs ->
                    if (!replace &&
                        prefs[ACCOUNTS_PREF]?.let { raw ->
                            val snapshot = serverHeadersJson.decodeFromString<AccountSnapshot>(raw)
                            snapshot.rememberedServers.any { serverHeaderOrigin(it.url) == origin }
                        } != true
                    ) {
                        throw HeaderEditException(HeaderProblem.SERVER_REMOVED)
                    }
                    headers = updateHeaders(prefs, origin, replace, change = change)
                }
                val before = checkNotNull(memory.get())
                val all = if (headers.isEmpty()) before.headers - origin else before.headers + (origin to headers)
                publish(Memory(all, decodeReentryOrigins(after), before.retry - origin))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HeaderEditException || e.problem == HeaderProblem.RETRY) {
                    val before = checkNotNull(memory.get())
                    publish(before.copy(retry = before.retry + origin))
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
        change: (List<CustomHeader>) -> List<CustomHeader>
    ): List<CustomHeader> {
        val saved = decodeSavedServerHeaders(prefs).toMutableMap()
        val previous = saved[origin]
        val missing = if (replace) mutableSetOf() else previous?.missingNames.orEmpty().toMutableSet()
        val existing = if (replace || previous == null) {
            emptyList()
        } else {
            when (val result = read(origin, previous)) {
                Read.Retry -> {
                    // A successful sign-in with a complete set of explicitly entered values can replace an unreadable entry.
                    val allNames = previous.names + previous.missingNames
                    if (allNames.isEmpty() || allNames.any { name -> suppliedNames.none { it.equals(name, ignoreCase = true) } }) {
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
        missing.removeAll { name -> updated.any { it.name.equals(name, ignoreCase = true) } }
        if (updated.isEmpty() && missing.isEmpty()) saved.remove(origin) else saved[origin] = encode(origin, updated, missing)
        writeSavedServerHeaders(prefs, saved)
        val reentry = decodeReentryOrigins(prefs)
        writeReentryOrigins(prefs, if (missing.isEmpty()) reentry - origin else reentry + origin)
        return updated
    }
}

internal class HeaderEditException(val problem: HeaderProblem) : Exception()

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
