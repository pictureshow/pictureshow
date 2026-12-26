/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * Whether an address can only lead to this device or a machine at home: a private number, a bare name, or a name that
 * no public directory hands out. 100.64/10 isn't one of them, because mobile networks use it as well.
 */
internal fun leadsHome(address: String): Boolean {
    val host = address.trim().removePrefix("[").removeSuffix("]").substringBefore('%').trimEnd('.').lowercase()
    if (host.isEmpty()) return false
    if (':' in host) return host == "::1" || HOME_V6.any(host::startsWith)
    val v4 = parseIpv4(host)
    if (v4 != null) return v4 ushr 24 == 127L || v4 ushr 16 == 0xA9FEL || isPrivateV4(v4)
    // "3232235777" and "0x7f.1" are numbers to some systems, and public ones too.
    if (host.last().isDigit() && host.substringAfterLast('.').all(Char::isDigit) || host.startsWith("0x")) return false
    return '.' !in host || HOME_NAMES.any(host::endsWith)
}

private val HOME_NAMES = listOf(".localhost", ".local", ".lan", ".home", ".home.arpa", ".internal")

/** fc00::/7 and fe80::/10. */
private val HOME_V6 = listOf("fc", "fd", "fe8", "fe9", "fea", "feb")

internal fun parseIpv4(host: String): Long? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    var value = 0L
    parts.forEach { part ->
        val octet = part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return null
        value = value shl 8 or octet.toLong()
    }
    return value
}

internal fun isPrivateV4(v: Long) = v ushr 24 == 10L || v ushr 20 == 0xAC1L || v ushr 16 == 0xC0A8L
