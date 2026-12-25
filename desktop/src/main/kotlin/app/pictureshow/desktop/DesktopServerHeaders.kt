/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import java.io.File
import java.io.IOException
import java.net.http.HttpRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Interceptor

/** Saved headers that this computer can't open any more. Nothing goes to their server without them. */
internal class ServerHeadersLost : IOException("Saved custom headers can't be read") // Not shown: internal exception; callers check serverHeaders.lost().

/**
 * AUTH-21, for every connection the app opens itself: the headers a viewer's reverse proxy asks for. They go to the exact https
 * address they were typed for and nowhere else, asked again for each request, so a redirect can't carry them away.
 */
internal object ServerHeaders {
    @Volatile var lookup: (String) -> List<CustomHeader> = { emptyList() }
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val headers = lookup(request.url.toString())
        chain.proceed(if (headers.isEmpty()) request else request.newBuilder().apply { headers.forEach { header(it.name, it.value) } }.build())
    }
}

/** For a request that is sent at once, not from the window's own thread: a sign-in over plain http first asks who answers. */
internal fun HttpRequest.Builder.serverHeaders(url: String): HttpRequest.Builder = apply { DesktopWhoAnswers.pass(url); ServerHeaders.lookup(url).forEach { setHeader(it.name, it.value) } }

/**
 * The headers of each server, in `server-headers.json`: their names readable, their values [DesktopSeerrCipher] ciphertext bound to
 * the address. What was typed for a sign-in is only held here until that sign-in has worked.
 */
internal class DesktopServerHeaders(directory: File) {
    @Serializable private data class Kept(val names: List<String>, val values: String)
    /** [headers] is null when the values can't be opened. */
    class Entry(val names: List<String>, val headers: List<CustomHeader>?)
    private class Draft(val headers: Map<String, List<CustomHeader>>) { val origins get() = headers.keys }

    private val file = File(directory, "server-headers.json")
    private val cipher = DesktopSeerrCipher(File(directory, "server-headers.key"))
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(read())
    val entries: StateFlow<Map<String, Entry>> = mutable
    @Volatile private var draft: Draft? = null

    private fun read(): Map<String, Entry> = runCatching {
        if (!file.exists()) return emptyMap()
        json.decodeFromString<Map<String, Kept>>(file.readText()).mapValues { (origin, kept) ->
            Entry(kept.names, runCatching { json.decodeFromString<List<CustomHeader>>(cipher.decrypt(origin, kept.values)) }.getOrNull())
        }
    }.getOrDefault(emptyMap())

    fun headersFor(url: String): List<CustomHeader> {
        val origin = secureServerHeaderOrigin(url) ?: return emptyList()
        draft?.takeIf { origin in it.origins }?.let { return customHeadersForRequest(url, it.headers) }
        val entry = mutable.value[origin] ?: return emptyList()
        return customHeadersForRequest(url, mapOf(origin to (entry.headers ?: throw ServerHeadersLost())))
    }
    fun lost(url: String): Boolean {
        val origin = secureServerHeaderOrigin(url) ?: return false
        if (draft?.origins?.contains(origin) == true) return false
        val entry = mutable.value[origin]
        return entry != null && entry.headers == null
    }

    /** What was typed beside [address]; nothing typed forgets what was typed before. */
    fun type(address: String, headers: List<CustomHeader>) { draft = if (headers.isEmpty()) null else Draft(pendingHeaderOrigins(address).associateWith { headers }) }
    /** What another device handed over for each origin (JOIN-06), until this one is in; nothing forgets it. */
    fun handedOver(headers: Map<String, List<CustomHeader>>) { draft = if (headers.isEmpty()) null else Draft(headers) }
    /** The sign-in on [url] worked. */
    fun signedIn(url: String) {
        val typed = draft ?: return
        val origin = secureServerHeaderOrigin(url)
        if (origin != null) typed.headers[origin]?.let { save(origin, it) }
        draft = null
    }
    @Synchronized fun save(url: String, headers: List<CustomHeader>) {
        val origin = secureServerHeaderOrigin(url) ?: return
        write(if (headers.isEmpty()) mutable.value - origin else mutable.value + (origin to Entry(headers.map { it.name }, headers.toList())))
    }
    @Synchronized fun retain(servers: List<Server>) {
        val kept = retainedServerHeaderOrigins(mutable.value.keys, servers)
        if (kept.size < mutable.value.size) write(mutable.value.filterKeys { it in kept })
    }
    private fun write(next: Map<String, Entry>) {
        // One that can't be opened keeps the bytes it has: the key may only be out of reach for now.
        val before = runCatching { json.decodeFromString<Map<String, Kept>>(file.readText()) }.getOrDefault(emptyMap())
        val kept = next.mapNotNull { (origin, entry) ->
            (entry.headers?.let { runCatching { Kept(entry.names, cipher.encrypt(origin, json.encodeToString(it))) }.getOrNull() } ?: before[origin])?.let { origin to it }
        }.toMap()
        atomicPrivateWrite(file, json.encodeToString(kept).toByteArray(Charsets.UTF_8))
        mutable.value = next
    }
}

internal fun customHeadersLabel(count: Int, lost: Boolean = false): String = when {
    lost -> tr("Custom headers: enter them again")
    count == 0 -> tr("Custom headers")
    else -> trn(count, "{n} custom header", "{n} custom headers")
}

/** The names stand there to be recognised; a value, once added, is never shown again. */
@Composable
internal fun ServerHeadersDialog(before: List<CustomHeader>, lost: Boolean, close: () -> Unit, save: (List<CustomHeader>) -> Unit) {
    var headers by remember { mutableStateOf(before) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    fun add(): Boolean = when (val result = validateCustomHeader(name, value, headers.size, headers.any { it.name.equals(name.trim(), ignoreCase = true) })) {
        is HeaderValidationResult.Valid -> { headers = mergeCustomHeader(headers, result.header); name = ""; value = ""; problem = null; first.requestFocus(); true }
        is HeaderValidationResult.Invalid -> { problem = result.message; false }
    }
    DesktopDialog(onDismissRequest = close, title = { Text(tr("Custom headers")) },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (lost) tr("The saved headers can't be read on this computer. Enter them again.") else tr("For a server behind Cloudflare Access or another login in front of it. They are sent to this address only."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                headers.forEach { h ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(h.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton({ headers = headers - h }, Modifier.controlFocus(allowInModal = true).probe("header-remove:${h.name}")) { Text(tr("Remove")) }
                    }
                }
                // For translators: the name of a custom HTTP header.
                OutlinedTextField(name, { name = it; problem = null }, Modifier.fillMaxWidth().focusRequester(first).probe("header-name"), label = { Text(tr("Name")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
                // For translators: the value of a custom HTTP header.
                OutlinedTextField(value, { value = it; problem = null }, Modifier.fillMaxWidth().probe("header-value"), label = { Text(tr("Value")) }, singleLine = true, isError = problem != null,
                    supportingText = problem?.let { words -> { Text(words, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
                // For translators: add another custom HTTP header.
                TextButton({ add() }, Modifier.controlFocus(allowInModal = true).probe("header-add"), enabled = name.isNotBlank() && value.isNotBlank()) { Text(tr("Add another")) }
            }
        },
        dismissButton = { TextButton(close, Modifier.controlFocus(allowInModal = true).probe("headers-cancel")) { Text(tr("Cancel")) } },
        confirmButton = { TextButton({ if ((name.isBlank() && value.isBlank()) || add()) { save(headers); close() } }, Modifier.controlFocus(allowInModal = true).probe("headers-save")) { Text(tr("Save")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
}
