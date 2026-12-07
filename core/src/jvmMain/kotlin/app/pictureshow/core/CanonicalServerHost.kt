/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.net.IDN

internal actual fun canonicalServerHost(host: String): String? {
    if (':' in host) return canonicalIpv6(host.removeSurrounding("[", "]"))
    val ascii = try {
        IDN.toASCII(host).lowercase()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return ascii.takeIf { it.isNotEmpty() && it.none { char -> char.code !in 33..126 || char in "#%/:?@[\\]" } }
}

private fun canonicalIpv6(host: String): String? {
    if (':' !in host || host.length > 45 || host.any { it !in "0123456789abcdefABCDEF:." }) return null
    val compression = host.indexOf("::")
    val words = if (compression == -1) {
        ipv6Words(host, allowIpv4 = true)?.takeIf { it.size == 8 } ?: return null
    } else {
        val left = ipv6Words(host.substring(0, compression), allowIpv4 = false) ?: return null
        val right = ipv6Words(host.substring(compression + 2), allowIpv4 = true) ?: return null
        val omitted = 8 - left.size - right.size
        if (omitted < 1) return null
        left + List(omitted) { 0 } + right
    }
    // Preserve the same origin as the dotted address for IPv4-mapped literals.
    if (words[5] == 0xffff && words.take(5).all { it == 0 }) {
        return listOf(words[6] shr 8, words[6] and 0xff, words[7] shr 8, words[7] and 0xff).joinToString(".")
    }
    var longest = 1
    var start = 0
    var index = 0
    while (index < words.size) {
        if (words[index] != 0) {
            index++
            continue
        }
        val run = index
        while (index < words.size && words[index] == 0) index++
        if (index - run > longest) {
            start = run
            longest = index - run
        }
    }
    fun hex(range: IntRange) = range.joinToString(":") { words[it].toString(16) }
    return if (longest == 1) "[${hex(words.indices)}]" else "[${hex(0 until start)}::${hex(start + longest until words.size)}]"
}

private fun ipv6Words(text: String, allowIpv4: Boolean): List<Int>? {
    if (text.isEmpty()) return emptyList()
    val groups = text.split(':')
    val words = mutableListOf<Int>()
    for ((index, group) in groups.withIndex()) {
        if (allowIpv4 && index == groups.lastIndex && '.' in group) {
            val octets = group.split('.')
            if (octets.size != 4) return null
            val numbers = octets.map {
                if (it.length > 1 && it.startsWith('0')) return null
                it.toIntOrNull()?.takeIf { octet -> octet in 0..255 } ?: return null
            }
            words += (numbers[0] shl 8) + numbers[1]
            words += (numbers[2] shl 8) + numbers[3]
        } else {
            if (group.length !in 1..4) return null
            words += group.toIntOrNull(16) ?: return null
        }
    }
    return words
}
