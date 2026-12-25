/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.Serializable

/**
 * AUTH-21: a user-supplied HTTP header sent to one server's origin (Cloudflare Zero Trust, reverse proxies).
 * [toString] always redacts [value] so secrets are never leaked into logs or crash reports.
 */
@Serializable
data class CustomHeader(val name: String, val value: String) {
    // Not shown: for logs.
    override fun toString(): String = "CustomHeader(name=$name, value=<redacted>)"
}

enum class HeaderValidationError {
    EMPTY_NAME,
    INVALID_NAME,
    RESERVED_NAME,
    EMPTY_VALUE,
    INVALID_VALUE,
    TOO_MANY
}

sealed interface HeaderValidationResult {
    data class Valid(val header: CustomHeader) : HeaderValidationResult

    data class Invalid(val error: HeaderValidationError, val message: String) : HeaderValidationResult
}

const val MAX_CUSTOM_HEADERS_PER_SERVER = 16
private const val MAX_HEADER_NAME_LENGTH = 128
private const val MAX_HEADER_VALUE_LENGTH = 4096

// RFC 9110 tchar token characters.
private val HEADER_NAME_TOKEN = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")

private val RESERVED_CUSTOM_HEADERS = setOf(
    "authorization",
    "x-emby-authorization",
    "x-emby-token",
    "x-mediabrowser-token",
    "host",
    "content-length",
    "transfer-encoding",
    "connection",
    "upgrade",
    "sec-websocket-key",
    "sec-websocket-version",
    "sec-websocket-extensions",
    "sec-websocket-accept",
    "range",
    "if-range"
)

fun isReservedCustomHeader(name: String): Boolean = name.trim().lowercase() in RESERVED_CUSTOM_HEADERS

fun validateCustomHeader(name: String, value: String, existingCount: Int = 0, replacingExisting: Boolean = false): HeaderValidationResult {
    val cleanName = name.trim()
    val cleanValue = value.trim()
    if (cleanName.isEmpty()) {
        return HeaderValidationResult.Invalid(HeaderValidationError.EMPTY_NAME, tr("Enter a header name."))
    }
    if (cleanName.length > MAX_HEADER_NAME_LENGTH || !HEADER_NAME_TOKEN.matches(cleanName)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.INVALID_NAME,
            tr("Header names can only use letters, numbers and standard symbols (no spaces).")
        )
    }
    if (isReservedCustomHeader(cleanName)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.RESERVED_NAME,
            tr("That header is managed by Pictureshow.")
        )
    }
    if (cleanValue.isEmpty()) {
        return HeaderValidationResult.Invalid(HeaderValidationError.EMPTY_VALUE, tr("Enter a header value."))
    }
    if (cleanValue.length > MAX_HEADER_VALUE_LENGTH || !isSendableHeaderValue(cleanValue)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.INVALID_VALUE,
            tr(
                "Header values can only use plain letters, numbers and symbols (no accents, smart quotes, " +
                    "non-breaking spaces or line breaks)."
            )
        )
    }
    if (!replacingExisting && existingCount >= MAX_CUSTOM_HEADERS_PER_SERVER) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.TOO_MANY,
            trn(
                MAX_CUSTOM_HEADERS_PER_SERVER,
                "You can save up to {n} custom headers per server.",
                "You can save up to {n} custom headers per server."
            )
        )
    }
    return HeaderValidationResult.Valid(CustomHeader(cleanName, cleanValue))
}

/**
 * What HTTP clients will put on the wire: tab and visible ASCII (0x20-0x7E) only. OkHttp throws on anything else
 * (a pasted no-break space, smart quote or accent), which would crash every request to the server.
 */
fun isSendableHeaderValue(value: String): Boolean = value.all { it == '\t' || it.code in 0x20..0x7E }

/** A header that can be sent as-is: an RFC 9110 token name that Pictureshow doesn't manage, and a sendable value. */
fun isSendableCustomHeader(header: CustomHeader): Boolean = header.name.isNotEmpty() &&
    HEADER_NAME_TOKEN.matches(header.name) &&
    !isReservedCustomHeader(header.name) &&
    isSendableHeaderValue(header.value)

/** Add or replace [incoming] by case-insensitive header name, preserving order for remaining headers. */
fun mergeCustomHeader(existing: List<CustomHeader>, incoming: CustomHeader): List<CustomHeader> {
    val index = existing.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
    return if (index >= 0) {
        existing.toMutableList().apply { set(index, incoming) }
    } else {
        existing + incoming
    }
}

/**
 * Canonical origin (`scheme://host[:non-default-port]`) for scoping custom HTTP headers strictly to one server.
 * Supports `http`, `https`, `ws`, and `wss` (normalizing `ws`/`wss` to `http`/`https` so WebSocket upgrades share
 * the server's origin key). Returns null for malformed or non-HTTP(S)/WS(S) URLs.
 */
fun serverHeaderOrigin(url: String): String? {
    val trimmed = url.trim()
    val sep = trimmed.indexOf("://")
    if (sep <= 0) return null
    val rawScheme = trimmed.substring(0, sep).lowercase()
    val scheme = when (rawScheme) {
        "http", "ws" -> "http"
        "https", "wss" -> "https"
        else -> return null
    }
    val afterScheme = trimmed.substring(sep + 3)
    val authority = afterScheme
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('@')
    if (authority.isEmpty()) return null
    val host: String
    val portText: String?
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close <= 1) return null
        host = authority.substring(0, close + 1)
        val tail = authority.substring(close + 1)
        portText = when {
            tail.isEmpty() -> null
            tail.startsWith(":") -> tail.substring(1)
            else -> return null
        }
    } else {
        val colon = authority.indexOf(':')
        if (colon < 0) {
            host = authority
            portText = null
        } else {
            if (authority.indexOf(':', colon + 1) >= 0) return null
            host = authority.substring(0, colon)
            portText = authority.substring(colon + 1)
        }
    }
    val canonicalHost = canonicalServerHost(host) ?: return null
    val port = if (portText != null) {
        val parsed = portText.toIntOrNull() ?: return null
        if (parsed !in 1..65535) return null
        parsed
    } else {
        null
    }
    val defaultPort = if (scheme == "https") 443 else 80
    return if (port == null || port == defaultPort) "$scheme://$canonicalHost" else "$scheme://$canonicalHost:$port"
}

/** Splits stored headers into sendable ones and whether any saved header had to be dropped (needs re-entry). */
data class SanitizedHeaders(val sendable: List<CustomHeader>, val droppedAny: Boolean)

fun sanitizeSavedHeaders(stored: List<CustomHeader>): SanitizedHeaders {
    val sendable = stored.filter(::isSendableCustomHeader)
    return SanitizedHeaders(sendable, sendable.size < stored.size)
}

/** The origin allowed to carry secrets. The same key covers HTTPS requests and WSS upgrades. */
fun secureServerHeaderOrigin(url: String): String? = serverHeaderOrigin(url)?.takeIf { it.startsWith("https://") }

/** Restrict the ordinary probe to TLS when the viewer has entered draft headers. */
fun secureHeaderProbeAddress(address: String): String? {
    val typed = address.trim()
    val secureAddress = if ("://" in typed) typed else "https://$typed"
    if (secureServerHeaderOrigin(secureAddress) == null) return null
    return secureAddress.takeIf {
        runCatching { AddressCandidates.build(it).all { candidate -> secureServerHeaderOrigin(candidate) != null } }
            .getOrDefault(false)
    }
}

/** Only the typed address can supply draft origins. */
fun pendingHeaderOrigins(address: String, fromDiscovery: Boolean = false): Set<String> {
    if (fromDiscovery) return emptySet()
    val secureAddress = secureHeaderProbeAddress(address) ?: return emptySet()
    return AddressCandidates.build(secureAddress).mapNotNull(::secureServerHeaderOrigin).toSet()
}

/** The exact origin and draft values captured by the sign-in that authenticated the account. */
class SignInHeaders(val origin: String, headers: List<CustomHeader>) {
    val headers: List<CustomHeader> = headers.toList()

    init {
        require(secureServerHeaderOrigin(origin) == origin)
        require(this.headers.isNotEmpty() && this.headers.all(::isSendableCustomHeader))
    }

    fun matches(serverUrl: String): Boolean = origin == secureServerHeaderOrigin(serverUrl)
}

/** Origin-scoped lookup for requests that can carry secrets. */
fun customHeadersForRequest(requestUrl: String, headersByOrigin: Map<String, List<CustomHeader>>): List<CustomHeader> {
    val origin = secureServerHeaderOrigin(requestUrl) ?: return emptyList()
    return headersByOrigin[origin].orEmpty().filter(::isSendableCustomHeader)
}

/** Retain only saved header origins that still belong to a remembered server. */
fun retainedServerHeaderOrigins(savedOrigins: Set<String>, rememberedServers: List<Server>): Set<String> {
    val active = rememberedServers.mapNotNull { serverHeaderOrigin(it.url) }.toSet()
    return savedOrigins.filterTo(mutableSetOf()) { serverHeaderOrigin(it) in active }
}
