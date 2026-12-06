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

fun validateCustomHeader(
    name: String,
    value: String,
    existingCount: Int = 0,
    replacingExisting: Boolean = false
): HeaderValidationResult {
    val cleanName = name.trim()
    val cleanValue = value.trim()
    if (cleanName.isEmpty()) {
        return HeaderValidationResult.Invalid(HeaderValidationError.EMPTY_NAME, "Enter a header name.")
    }
    if (cleanName.length > MAX_HEADER_NAME_LENGTH || !HEADER_NAME_TOKEN.matches(cleanName)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.INVALID_NAME,
            "Header names can only use letters, numbers and standard symbols (no spaces)."
        )
    }
    if (isReservedCustomHeader(cleanName)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.RESERVED_NAME,
            "That header is managed by Pictureshow."
        )
    }
    if (cleanValue.isEmpty()) {
        return HeaderValidationResult.Invalid(HeaderValidationError.EMPTY_VALUE, "Enter a header value.")
    }
    if (cleanValue.length > MAX_HEADER_VALUE_LENGTH || cleanValue.any(::isIllegalHeaderValueChar)) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.INVALID_VALUE,
            "Header values cannot contain line breaks or control characters."
        )
    }
    if (!replacingExisting && existingCount >= MAX_CUSTOM_HEADERS_PER_SERVER) {
        return HeaderValidationResult.Invalid(
            HeaderValidationError.TOO_MANY,
            "You can save up to $MAX_CUSTOM_HEADERS_PER_SERVER custom headers per server."
        )
    }
    return HeaderValidationResult.Valid(CustomHeader(cleanName, cleanValue))
}

private fun isIllegalHeaderValueChar(ch: Char): Boolean {
    val code = ch.code
    if (ch == '\r' || ch == '\n' || ch == '\u0000') return true
    if (code < 0x20 && ch != '\t') return true
    return code == 0x7F
}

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
        host = authority.substring(0, close + 1).lowercase()
        val tail = authority.substring(close + 1)
        portText = when {
            tail.isEmpty() -> null
            tail.startsWith(":") -> tail.substring(1)
            else -> return null
        }
    } else {
        val colon = authority.indexOf(':')
        if (colon < 0) {
            host = authority.lowercase()
            portText = null
        } else {
            if (authority.indexOf(':', colon + 1) >= 0) return null
            host = authority.substring(0, colon).lowercase()
            portText = authority.substring(colon + 1)
        }
    }
    if (host.isEmpty() || host.any(Char::isWhitespace)) return null
    val port = if (portText != null) {
        val parsed = portText.toIntOrNull() ?: return null
        if (parsed !in 1..65535) return null
        parsed
    } else {
        null
    }
    val defaultPort = if (scheme == "https") 443 else 80
    return if (port == null || port == defaultPort) "$scheme://$host" else "$scheme://$host:$port"
}

/** Origin-scoped header lookup: only requests to the exact saved origin receive its headers. */
fun customHeadersForRequest(requestUrl: String, headersByOrigin: Map<String, List<CustomHeader>>): List<CustomHeader> {
    val origin = serverHeaderOrigin(requestUrl) ?: return emptyList()
    return headersByOrigin[origin].orEmpty().filterNot { isReservedCustomHeader(it.name) }
}

/** Retain only saved header origins that still belong to a remembered server. */
fun retainedServerHeaderOrigins(savedOrigins: Set<String>, rememberedServers: List<Server>): Set<String> {
    val active = rememberedServers.mapNotNull { serverHeaderOrigin(it.url) }.toSet()
    return savedOrigins.intersect(active)
}
