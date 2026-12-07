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
import app.pictureshow.core.isSendableCustomHeader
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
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
class ServerHeadersCipher(private val key: () -> SecretKey = ::serverHeadersKey) {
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

internal fun decodeSavedServerHeaders(values: Preferences): Map<String, SavedServerHeaders> {
    val raw = values[SERVER_HEADERS_PREF] ?: return emptyMap()
    return runCatching { serverHeadersJson.decodeFromString<Map<String, SavedServerHeaders>>(raw) }.getOrDefault(emptyMap())
}

/** Called in the same DataStore transaction as [AccountPersistence.write] when servers are removed. */
internal fun retainServerHeaders(values: MutablePreferences, snapshot: AccountSnapshot) {
    if (values[SERVER_HEADERS_PREF] == null) return
    val saved = decodeSavedServerHeaders(values)
    val kept = retainedServerHeaderOrigins(saved.keys, snapshot.rememberedServers)
    if (kept.size == saved.size) return
    writeSavedServerHeaders(values, saved.filterKeys { it in kept })
}

/** Adds or replaces [entries] in the same transaction that remembers their server ([AccountPersistence.write]). */
internal fun mergeServerHeaders(values: MutablePreferences, entries: Map<String, SavedServerHeaders>) {
    if (entries.isEmpty()) return
    writeSavedServerHeaders(values, decodeSavedServerHeaders(values) + entries)
}

private fun writeSavedServerHeaders(values: MutablePreferences, entries: Map<String, SavedServerHeaders>) {
    if (entries.isEmpty()) {
        values.remove(SERVER_HEADERS_PREF)
    } else {
        values[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(entries)
    }
}

/**
 * The origins a Connect attempt may send draft headers to. Draft headers are secrets, so they go only to `https`
 * candidates, unless the viewer typed `http://` themselves: an address with no scheme also probes `http://`, and a
 * failed https probe (a mistyped token, a TLS error) must not fall back to sending them in plaintext.
 */
internal fun pendingHeaderOrigins(address: String): Set<String> {
    val explicitHttp = address.trim().startsWith("http://", ignoreCase = true)
    val candidates = runCatching { AddressCandidates.build(address) }.getOrElse { listOf(address.trim()) }
    return candidates.mapNotNull(::serverHeaderOrigin)
        .filter { it.startsWith("https://") || explicitHttp }
        .toSet()
}

/**
 * AUTH-21: encrypted store of custom HTTP headers keyed by canonical server origin (`scheme://host[:port]`).
 * UI code observes only [headerNames] (never values). Network transports query [headersFor] lock-free via an
 * in-memory snapshot kept synchronized with encrypted DataStore persistence.
 *
 * Headers entered before connecting live in memory only: [setPendingForAddress] while the address is probed, then
 * [stageForServer] for the server that answered, until [AccountPersistence] remembers that server and writes them in
 * the same transaction. An abandoned Connect never leaves a secret on disk, and no account write in between can
 * delete them.
 */
class ServerHeadersStore(private val preferences: DataStore<Preferences>, private val cipher: ServerHeadersCipher = ServerHeadersCipher()) :
    ServerHeadersLookup {
    private val writeMutex = Mutex()
    private val loaded = AtomicBoolean(false)
    private val persisted = AtomicReference<Map<String, List<CustomHeader>>>(emptyMap())
    private val pending = ConcurrentHashMap<String, List<CustomHeader>>()
    private val staged = AtomicReference<Pair<String, List<CustomHeader>>?>(null)
    private val unreadable = MutableStateFlow<Set<String>>(emptySet())

    /** Saved header names by canonical server origin; secret values are never exposed to the UI. */
    val headerNames: Flow<Map<String, List<String>>> = preferences.data.map { prefs ->
        decodeSavedServerHeaders(prefs).mapValues { it.value.names }
    }

    /**
     * Origins whose saved headers could no longer be decrypted (the AndroidKeyStore key was lost). Their entries are
     * deleted, so [headerNames] no longer lists them as saved; the viewer has to enter them again.
     */
    val needsReentry: StateFlow<Set<String>> = unreadable.asStateFlow()

    suspend fun load() {
        val prefs = preferences.data.first()
        val lost = hydrate(prefs)
        if (lost.isEmpty()) return
        unreadable.update { it + lost }
        writeMutex.withLock {
            preferences.edit { values ->
                val current = decodeSavedServerHeaders(values)
                val kept = current.filterKeys { it !in lost }
                if (kept.size != current.size) writeSavedServerHeaders(values, kept)
            }
        }
    }

    /** Decrypts every saved origin into memory; returns the origins that could not be decrypted. */
    private fun hydrate(prefs: Preferences): Set<String> {
        val saved = decodeSavedServerHeaders(prefs)
        val lost = mutableSetOf<String>()
        val decoded = buildMap {
            saved.forEach { (origin, entry) ->
                val list = runCatching {
                    serverHeadersJson.decodeFromString<List<CustomHeader>>(cipher.decrypt(origin, entry.encryptedValues))
                }.getOrElse {
                    lost += origin
                    null
                }.orEmpty().filter(::isSendableCustomHeader)
                if (list.isNotEmpty()) put(origin, list)
            }
        }
        persisted.set(decoded)
        loaded.set(true)
        return lost
    }

    private fun ensureLoaded() {
        if (loaded.get()) return
        runCatching { runBlocking { load() } }
    }

    override fun headersFor(url: String): List<CustomHeader> {
        val origin = serverHeaderOrigin(url) ?: return emptyList()
        pending[origin]?.let { draft -> return draft.filter(::isSendableCustomHeader) }
        staged.get()?.takeIf { it.first == origin }?.let { (_, draft) -> return draft.filter(::isSendableCustomHeader) }
        ensureLoaded()
        return customHeadersForRequest(url, persisted.get())
    }

    /** Temporarily attach draft headers to the [pendingHeaderOrigins] of [address] while it is probed. */
    fun setPendingForAddress(address: String, headers: List<CustomHeader>) {
        pending.clear()
        val clean = headers.filter(::isSendableCustomHeader)
        if (clean.isEmpty()) return
        pendingHeaderOrigins(address).forEach { origin -> pending[origin] = clean }
    }

    fun clearPending() {
        pending.clear()
    }

    /**
     * Holds [headers] in memory for the server that answered at [serverUrl], until signing in remembers it (they are
     * then written with the account, see [stagedFor]). A later Connect replaces them.
     */
    fun stageForServer(serverUrl: String, headers: List<CustomHeader>) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        val clean = headers.filter(::isSendableCustomHeader)
        staged.set(if (clean.isEmpty()) null else origin to clean)
    }

    /** Encrypted entries for staged headers whose server [snapshot] remembers, for [AccountPersistence.write]. */
    internal fun stagedFor(snapshot: AccountSnapshot): Map<String, SavedServerHeaders> {
        val (origin, headers) = staged.get() ?: return emptyMap()
        if (snapshot.rememberedServers.none { serverHeaderOrigin(it.url) == origin }) return emptyMap()
        val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(headers))
        return mapOf(origin to SavedServerHeaders(headers.map(CustomHeader::name), encrypted))
    }

    /** After [AccountPersistence.write] commits: staged headers in [committedOrigins] become saved; removed servers go. */
    internal fun committed(snapshot: AccountSnapshot, committedOrigins: Set<String>) {
        val stagedNow = staged.get()
        if (stagedNow != null && stagedNow.first in committedOrigins) {
            persisted.set(persisted.get() + stagedNow)
            unreadable.update { it - stagedNow.first }
            staged.compareAndSet(stagedNow, null)
        }
        syncRetained(snapshot)
    }

    /** Persist headers for [serverUrl]'s origin (replacing existing ones for that origin) and clear transient drafts. */
    suspend fun saveForServer(serverUrl: String, headers: List<CustomHeader>) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        val clean = headers.filter(::isSendableCustomHeader)
        writeMutex.withLock {
            if (!loaded.get()) hydrate(preferences.data.first())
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
                writeSavedServerHeaders(prefs, current)
            }
            persisted.set(nextMemory)
            unreadable.update { it - origin }
            pending.clear()
        }
    }

    suspend fun addHeader(serverUrl: String, header: CustomHeader) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        if (!isSendableCustomHeader(header)) return
        writeMutex.withLock {
            if (!loaded.get()) hydrate(preferences.data.first())
            val updated = mergeCustomHeader(persisted.get()[origin].orEmpty(), header)
            val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(updated))
            preferences.edit { prefs ->
                val current = decodeSavedServerHeaders(prefs).toMutableMap()
                current[origin] = SavedServerHeaders(updated.map(CustomHeader::name), encrypted)
                writeSavedServerHeaders(prefs, current)
            }
            persisted.set(persisted.get() + (origin to updated))
            unreadable.update { it - origin }
        }
    }

    suspend fun removeHeader(serverUrl: String, name: String) {
        val origin = serverHeaderOrigin(serverUrl) ?: return
        writeMutex.withLock {
            if (!loaded.get()) hydrate(preferences.data.first())
            val remaining = persisted.get()[origin].orEmpty().filterNot { it.name.equals(name, ignoreCase = true) }
            preferences.edit { prefs ->
                val current = decodeSavedServerHeaders(prefs).toMutableMap()
                if (remaining.isEmpty()) {
                    current.remove(origin)
                } else {
                    val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(remaining))
                    current[origin] = SavedServerHeaders(remaining.map(CustomHeader::name), encrypted)
                }
                writeSavedServerHeaders(prefs, current)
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
 * A header OkHttp would refuse is skipped, never thrown: an exception here would crash the app on every request.
 */
internal class ServerHeadersInterceptor(private val lookup: ServerHeadersLookup) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val incoming = chain.request()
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
