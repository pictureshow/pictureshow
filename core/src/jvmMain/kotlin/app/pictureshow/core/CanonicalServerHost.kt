/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.net.IDN
import java.net.InetAddress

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
    // Only parse literals here. A hostname must never go through the DNS resolver.
    if (':' !in host || host.any { it !in "0123456789abcdefABCDEF:." }) return null
    val bytes = try {
        InetAddress.getByName(host).address
    } catch (_: java.net.UnknownHostException) {
        return null
    }
    if (bytes.size == 4) return bytes.joinToString(".") { (it.toInt() and 0xff).toString() }
    val words = IntArray(8) { (bytes[it * 2].toInt() and 0xff) * 256 + (bytes[it * 2 + 1].toInt() and 0xff) }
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
