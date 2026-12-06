/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AddressCandidates
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.customHeadersForRequest
import app.pictureshow.core.isReservedCustomHeader
import app.pictureshow.core.mergeCustomHeader
import app.pictureshow.core.retainedServerHeaderOrigins
import app.pictureshow.core.serverHeaderOrigin
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response

/** Read-only origin-scoped custom header lookup used by OkHttp network interceptors. */
internal fun interface ServerHeadersLookup {
    fun headersFor(url: String): List<CustomHeader>
}

internal val EmptyServerHeadersLookup = ServerHeadersLookup { emptyList() }

/**
 * AUTH-21: AndroidKeyStore AES-GCM cipher for per-server custom HTTP headers.
 * Each ciphertext is authenticated to the normalized server origin via AAD; key material never leaves AndroidKeyStore.
 */
internal class ServerHeadersCipher(private val key: () -> SecretKey = ::serverHeadersKey) {
    fun encrypt(origin: String, plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(origin.toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + sealed, Base64.NO_WRAP)
    }

    fun decrypt(origin: String, ciphertext: String): String {
        val bytes = Base64.decode(ciphertext, Base64.NO_WRAP)
        require(bytes.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(origin.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}

@Synchronized
private fun serverHeadersKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
    }.generateKey()
}

private const val KEY_ALIAS = "pictureshow.server_headers.v1"

@Serializable
internal data class SavedServerHeaders(val names: List<String>, val encryptedValues: String)

internal val SERVER_HEADERS_PREF = stringPreferencesKey("server_headers_v1")
internal val serverHeadersJson = Json { ignoreUnknownKeys = true }

internal fun decodeSavedServerHeaders(values: Preferences): Map<String, SavedServerHeaders> =
    values[SERVER_HEADERS_PREF]?.let { raw ->
        runCatching { serverHeadersJson.decodeFromString<Map<String, SavedServerHeaders>>(raw) }.getOrNull()
    }.orEmpty()

/** Called in the same DataStore transaction as [AccountPersistence.write] when servers are removed. */
internal fun retainServerHeaders(values: MutablePreferences, snapshot: AccountSnapshot) {
    if (values[SERVER_HEADERS_PREF] == null) return
    val saved = decodeSavedServerHeaders(values)
    val kept = retainedServerHeaderOrigins(saved.keys, snapshot.rememberedServers)
    if (kept.size == saved.size) return
    val filtered = saved.filterKeys { it in kept }
    if (filtered.isEmpty()) {
        values.remove(SERVER_HEADERS_PREF)
    } else {
        values[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(filtered)
    }
}

/**
 * AUTH-21: encrypted store of custom HTTP headers keyed by canonical server origin (`scheme://host[:port]`).
 * UI code observes only [headerNames] (never values). Network transports query [headersFor] lock-free via an
 * in-memory snapshot kept synchronized with encrypted DataStore persistence.
 */
internal class ServerHeadersStore(
    private val preferences: DataStore<Preferences>,
    private val cipher: ServerHeadersCipher = ServerHeadersCipher()
) : ServerHeadersLookup {
    private val writeMutex = Mutex()
    private val loaded = AtomicBoolean(false)
    private val persisted = AtomicReference<Map<String, List<CustomHeader>>>(emptyMap())
    private val pending = ConcurrentHashMap<String, List<CustomHeader>>()

    /** Saved header names by canonical server origin; secret values are never exposed to the UI. */
    val headerNames: Flow<Map<String, List<String>>> = preferences.data.map { prefs ->
        decodeSavedServerHeaders(prefs).mapValues { it.value.names }
    }

    suspend fun load() {
        val prefs = preferences.data.first()
        hydrate(prefs)
    }

    private fun hydrate(prefs: Preferences) {
        val saved = decodeSavedServerHeaders(prefs)
        val decoded = buildMap {
            saved.forEach { (origin, entry) ->
                val list = runCatching {
                    serverHeadersJson.decodeFromString<List<CustomHeader>>(cipher.decrypt(origin, entry.encryptedValues))
                }.getOrNull().orEmpty().filterNot { isReservedCustomHeader(it.name) }
                if (list.isNotEmpty()) put(origin, list)
            }
        }
        persisted.set(decoded)
        loaded.set(true)
    }

    private fun ensureLoaded() {
        if (loaded.get()) return
        runCatching { runBlocking { load() } }
    }

    override fun headersFor(url: String): List<CustomHeader> {
        val origin = serverHeaderOrigin(url) ?: return emptyList()
        pending[origin]?.let { draft ->
            return draft.filterNot { isReservedCustomHeader(it.name) }
        }
        ensureLoaded()
        return customHeadersForRequest(url, persisted.get())
    }

    /** Temporarily attach draft headers to every candidate origin while probing an address before saving. */
    fun setPendingForAddress(address: String, headers: List<CustomHeader>) {
        pending.clear()
        if (headers.isEmpty()) return
        val candidates = runCatching { AddressCandidates.build(address) }.getOrElse { listOf(address) }
        candidates.mapNotNull(::serverHeaderOrigin).distinct().forEach { origin ->
            pending[origin] = headers
        }
    }

    fun clearPending() {
        pending.clear()
    }

    /** Persist headers for [serverUrl]'s origin (replacing existing ones for that origin) and clear transient drafts. */
    suspend fun saveForServer(serverUrl: String, headers: List<CustomHeader>) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        val clean = headers.filterNot { isReservedCustomHeader(it.name) }
        writeMutex.withLock {
            if (!loaded.get()) load()
            val nextMemory = persisted.get().toMutableMap()
            if (clean.isEmpty()) {
                nextMemory.remove(origin)
            } else {
                nextMemory[origin] = clean
            }
            preferences.edit { prefs ->
                val current = decodeSavedServerHeaders(prefs).toMutableMap()
                if (clean.isEmpty()) {
                    current.remove(origin)
                } else {
                    val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(clean))
                    current[origin] = SavedServerHeaders(clean.map(CustomHeader::name), encrypted)
                }
                if (current.isEmpty()) {
                    prefs.remove(SERVER_HEADERS_PREF)
                } else {
                    prefs[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(current)
                }
            }
            persisted.set(nextMemory)
            pending.clear()
        }
    }

    suspend fun addHeader(serverUrl: String, header: CustomHeader) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        writeMutex.withLock {
            if (!loaded.get()) load()
            val updated = mergeCustomHeader(persisted.get()[origin].orEmpty(), header)
            val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(updated))
            preferences.edit { prefs ->
                val current = decodeSavedServerHeaders(prefs).toMutableMap()
                current[origin] = SavedServerHeaders(updated.map(CustomHeader::name), encrypted)
                prefs[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(current)
            }
            persisted.set(persisted.get() + (origin to updated))
        }
    }

    suspend fun removeHeader(serverUrl: String, name: String) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        writeMutex.withLock {
            if (!loaded.get()) load()
            val remaining = persisted.get()[origin].orEmpty().filterNot { it.name.equals(name, ignoreCase = true) }
            preferences.edit { prefs ->
                val current = decodeSavedServerHeaders(prefs).toMutableMap()
                if (remaining.isEmpty()) {
                    current.remove(origin)
                } else {
                    val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(remaining))
                    current[origin] = SavedServerHeaders(remaining.map(CustomHeader::name), encrypted)
                }
                if (current.isEmpty()) {
                    prefs.remove(SERVER_HEADERS_PREF)
                } else {
                    prefs[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(current)
                }
            }
            val nextMemory = persisted.get().toMutableMap()
            if (remaining.isEmpty()) nextMemory.remove(origin) else nextMemory[origin] = remaining
            persisted.set(nextMemory)
        }
    }

    /** Synchronize in-memory cache immediately after [AccountPersistence] drops removed servers. */
    fun syncRetained(snapshot: AccountSnapshot) {
        val current = persisted.get()
        if (current.isEmpty()) return
        val kept = retainedServerHeaderOrigins(current.keys, snapshot.rememberedServers)
        if (kept.size < current.size) {
            persisted.set(current.filterKeys { it in kept })
        }
    }
}

/**
 * AUTH-21: OkHttp network interceptor attaching custom headers strictly for the matching server origin.
 * Installed as a network interceptor so headers added for hop 1 are never carried by OkHttp onto a cross-origin redirect.
 */
internal class ServerHeadersInterceptor(private val lookup: ServerHeadersLookup) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val incoming = chain.request()
        val custom = lookup.headersFor(incoming.url.toString())
        if (custom.isEmpty()) return chain.proceed(incoming)
        val builder = incoming.newBuilder()
        custom.forEach { header ->
            if (!isReservedCustomHeader(header.name)) {
                builder.header(header.name, header.value)
            }
        }
        return chain.proceed(builder.build())
    }
}
