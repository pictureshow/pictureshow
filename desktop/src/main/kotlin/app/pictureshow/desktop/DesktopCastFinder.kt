/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.net.InetAddress
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CastDevice(val id: String, val name: String, val model: String?, val address: InetSocketAddress) {
    override fun toString() = "CastDevice($name)"
}

internal interface CastFinder {
    val devices: StateFlow<List<CastDevice>>
    fun start()
    fun stop()
}

/**
 * Asks the home network for Cast devices, and only while someone looks at the list. It asks from a port of its own, so each device
 * answers this computer directly: no port to share with the system's own service, and no firewall question for listening.
 */
internal class DesktopCastFinder : CastFinder {
    private val mutable = MutableStateFlow<List<CastDevice>>(emptyList())
    override val devices: StateFlow<List<CastDevice>> = mutable.asStateFlow()
    private var search: Search? = null

    @Synchronized override fun start() {
        if (search == null) search = Search()
    }

    @Synchronized override fun stop() {
        search?.close()
        search = null
        mutable.value = emptyList()
    }

    private inner class Search : AutoCloseable {
        private val seen = mutableMapOf<String, Pair<CastDevice, Long>>()
        private var open = true
        private val search = MdnsSearch(CAST_SERVICE, 10_000, onAsked = { publish { seen.values.removeIf { System.nanoTime() - it.second > 35_000_000_000 } } }) { bytes, from ->
            val found = castAnswers(bytes, from)
            if (found.isNotEmpty()) publish { found.forEach { seen[it.id] = it to System.nanoTime() } }
        }

        private fun publish(change: () -> Unit) = synchronized(this@DesktopCastFinder) {
            if (open) { change(); mutable.value = seen.values.map { it.first }.sortedWith(compareBy({ it.name.lowercase() }, { it.id })) }
        }

        override fun close() { open = false; search.close() }
    }
}

private const val CAST_SERVICE = "_googlecast._tcp.local"

/** The devices in one answer (RFC 1035 and 6763). [from] is where it came from, for an answer that leaves the address out. */
internal fun castAnswers(data: ByteArray, from: InetAddress): List<CastDevice> {
    val records = dnsPacket(data).records
    val facts = records.filter { it.facts.isNotEmpty() }.associate { it.owner to it.facts }
    val hosts = records.mapNotNull { r -> r.address?.let { r.owner to it } }.toMap()
    return records.filter { it.port != 0 && it.owner.endsWith(".$CAST_SERVICE") }.distinctBy { it.owner }.mapNotNull { place ->
        val about = facts[place.owner] ?: return@mapNotNull null
        val id = about["id"]?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        CastDevice(id, about["fn"]?.takeIf(String::isNotBlank) ?: about["md"] ?: return@mapNotNull null, about["md"], InetSocketAddress(hosts[place.target?.lowercase()] ?: from, place.port))
    }
}
