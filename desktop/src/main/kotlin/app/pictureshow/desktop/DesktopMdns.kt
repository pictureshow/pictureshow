/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.io.IOException
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.StandardProtocolFamily
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val MDNS_PORT = 5353
private val MDNS_GROUP: InetAddress = InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte()))
private const val A = 1
private const val PTR = 12
private const val TXT = 16
private const val SRV = 33
private const val ANY = 255

/** One record of an answer (RFC 1035). */
internal class DnsRecord(val owner: String, val type: Int, val seconds: Int, val target: String?, val port: Int, val address: InetAddress?, val facts: Map<String, String>)

internal class DnsPacket(val id: Int, val isAnswer: Boolean, val questions: List<Pair<String, Int>>, val records: List<DnsRecord>)

/** Reads a packet from the home network, where anybody can send anything: whatever doesn't add up throws. */
internal fun dnsPacket(data: ByteArray): DnsPacket {
    val packet = ByteBuffer.wrap(data)
    fun number() = packet.getShort().toInt() and 0xffff
    fun name(): String {
        val parts = mutableListOf<String>()
        var back = -1
        var jumps = 0
        while (true) {
            val size = packet.get().toInt() and 0xff
            if (size == 0) break
            if (size and 0xc0 == 0xc0) {
                val to = (size and 0x3f shl 8) or (packet.get().toInt() and 0xff)
                if (back < 0) back = packet.position()
                if (++jumps > 20) throw IOException("A name that points at itself")
                packet.position(to)
            } else parts += ByteArray(size).also(packet::get).decodeToString()
        }
        if (back >= 0) packet.position(back)
        return parts.joinToString(".")
    }
    val id = number()
    val flags = number()
    val asked = number()
    val told = (1..3).sumOf { number() }
    val questions = List(asked) { val of = name().lowercase(); val type = number(); number(); of to type }
    val records = List(told) {
        val owner = name().lowercase()
        val type = number()
        number()
        val seconds = packet.getInt()
        val end = number() + packet.position()
        var target: String? = null
        var port = 0
        var address: InetAddress? = null
        var facts = emptyMap<String, String>()
        when (type) {
            A -> address = InetAddress.getByAddress(ByteArray(4).also(packet::get))
            PTR -> target = name()
            SRV -> { packet.position(packet.position() + 4); port = number(); target = name() }
            TXT -> facts = buildMap {
                while (packet.position() < end) {
                    val text = ByteArray(packet.get().toInt() and 0xff).also(packet::get).decodeToString()
                    if ('=' in text) put(text.substringBefore('=').lowercase(), text.substringAfter('='))
                }
            }
        }
        packet.position(end)
        DnsRecord(owner, type, seconds, target, port, address, facts)
    }
    return DnsPacket(id, flags and 0x8000 != 0, questions, records)
}

private fun ByteBuffer.name(name: String) {
    name.split('.').forEach { put(it.length.toByte()); put(it.encodeToByteArray()) }
    put(0)
}

private fun ByteBuffer.head(id: Int, flags: Int, questions: Int, answers: Int, more: Int) {
    listOf(id, flags, questions, answers, 0, more).forEach { putShort(it.toShort()) }
}

private fun ByteBuffer.bytes(): ByteArray = array().copyOf(position())

/** "Who offers [service]? Answer me, not everybody." */
internal fun mdnsQuestion(service: String): ByteArray = ByteBuffer.allocate(512).apply {
    head(0, 0, 1, 0, 0)
    name(service)
    putShort(PTR.toShort()); putShort(0x8001.toShort())
}.bytes()

/**
 * Asks the home network for [service] until it is closed. It asks from ports of its own, so each device answers this computer directly:
 * no port to share with the system's own service, and no firewall question for listening. Asks again after 1, 2, 4… seconds, at most
 * [most] apart. [onAnswer] runs on a thread per network.
 */
internal class MdnsSearch(service: String, private val most: Long, private val onAsked: () -> Unit, private val onAnswer: (ByteArray, InetAddress) -> Unit) : AutoCloseable {
    private val question = mdnsQuestion(service)
    private val sockets = NetworkInterface.networkInterfaces().toList().filter {
        runCatching { it.isUp && !it.isLoopback && it.supportsMulticast() && !it.isPointToPoint }.getOrDefault(false)
    }.flatMap { net -> net.inetAddresses.toList().filterIsInstance<Inet4Address>().map { net to it } }.mapNotNull { (net, address) ->
        runCatching {
            MulticastSocket(InetSocketAddress(address, 0)).apply { setOption(StandardSocketOptions.IP_MULTICAST_IF, net); timeToLive = 255 }
        }.getOrNull()
    }
    private val over = CountDownLatch(1)

    init {
        sockets.forEach { socket -> thread(isDaemon = true, name = "mdns-listen") { listen(socket) } }
        thread(isDaemon = true, name = "mdns-ask") { ask() }
    }

    private fun ask() {
        var wait = 1_000L
        do {
            sockets.forEach { runCatching { it.send(DatagramPacket(question, question.size, MDNS_GROUP, MDNS_PORT)) } }
            val done = over.await(wait, TimeUnit.MILLISECONDS)
            wait = (wait * 2).coerceAtMost(most)
            if (!done) onAsked()
        } while (!done)
    }

    private fun listen(socket: MulticastSocket) {
        val buffer = ByteArray(9_000)
        while (over.count > 0) {
            val packet = DatagramPacket(buffer, buffer.size)
            try { socket.receive(packet) } catch (_: IOException) { return }
            runCatching { onAnswer(buffer.copyOf(packet.length), packet.address) }
        }
    }

    override fun close() { over.countDown(); sockets.forEach { it.close() } }
}

/** What this computer offers at home: one name of one service, at one of its own addresses. */
internal class MdnsOffer(val service: String, val name: String, val port: Int, val address: Inet4Address, val facts: List<String>) {
    private val instance = "$name.$service"

    /** Whether [packet] asks for it. One who says that they know it already gets no answer. */
    fun isAsked(packet: DnsPacket): Boolean = !packet.isAnswer &&
        packet.questions.any { (of, type) ->
            when (of) {
                service -> type == PTR || type == ANY
                instance -> type == SRV || type == TXT || type == ANY
                "$name.local" -> type == A || type == ANY
                else -> false
            }
        } && packet.records.none { it.type == PTR && it.target.equals(instance, ignoreCase = true) && it.seconds >= LIVES / 2 }

    /**
     * The whole of it in one packet (RFC 6763, 12.1). [to] is the question of somebody who asked from a port of their own: they get it
     * back with the answer (RFC 6762, 6.7). [seconds] is 0 for "not there any more".
     */
    fun answer(seconds: Int = LIVES, to: DnsPacket? = null): ByteArray = ByteBuffer.allocate(1_024).apply {
        head(to?.id ?: 0, 0x8400, to?.questions?.size ?: 0, 1, 3)
        to?.questions?.forEach { (of, type) -> name(of); putShort(type.toShort()); putShort(1) }
        val lives = if (to == null) seconds else minOf(seconds, 10)
        // "Forget what you knew under this name", but only to everybody.
        val own = if (to == null) 0x8001 else 1
        fun record(owner: String, type: Int, group: Int, data: ByteBuffer.() -> Unit) {
            name(owner); putShort(type.toShort()); putShort(group.toShort()); putInt(lives)
            val at = position()
            putShort(0)
            data()
            putShort(at, (position() - at - 2).toShort())
        }
        record(service, PTR, 1) { name(instance) }
        record(instance, SRV, own) { putInt(0); putShort(port.toShort()); name("$name.local") }
        record(instance, TXT, own) { facts.forEach { put(it.length.toByte()); put(it.encodeToByteArray()) } }
        record("$name.local", A, own) { put(address.address) }
    }.bytes()

    companion object {
        const val LIVES = 120
    }
}

/**
 * Tells the home network about [offer] until it is closed, and then that it's gone. The answers have to come from the one port the
 * system's own service has too; both sides allow that. Throws an IOException when this computer doesn't.
 */
internal class MdnsAnnouncement(private val offer: MdnsOffer, network: NetworkInterface) : AutoCloseable {
    private val everybody = InetSocketAddress(MDNS_GROUP, MDNS_PORT)
    private val channel = DatagramChannel.open(StandardProtocolFamily.INET)
    private val over = CountDownLatch(1)

    /** The system let nothing out, as macOS does until somebody has answered its question about the home network. */
    @Volatile var refused = false
        private set

    init {
        try {
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, true)
            if (StandardSocketOptions.SO_REUSEPORT in channel.supportedOptions()) channel.setOption(StandardSocketOptions.SO_REUSEPORT, true)
            channel.bind(InetSocketAddress(InetAddress.getByAddress(ByteArray(4)), MDNS_PORT))
            channel.setOption(StandardSocketOptions.IP_MULTICAST_IF, network)
            channel.setOption(StandardSocketOptions.IP_MULTICAST_TTL, 255)
            channel.join(MDNS_GROUP, network)
        } catch (e: IOException) {
            channel.close()
            throw e
        }
        thread(isDaemon = true, name = "mdns-answer") { answer() }
        thread(isDaemon = true, name = "mdns-tell") {
            // Said three times: a single one gets lost on many a Wi-Fi.
            for (wait in listOf(1L, 2L, 0L)) {
                if (!tell(offer.answer())) refused = true
                if (over.await(wait, TimeUnit.SECONDS)) break
            }
        }
    }

    private fun tell(bytes: ByteArray, to: InetSocketAddress = everybody) = runCatching { channel.send(ByteBuffer.wrap(bytes), to) }.isSuccess

    private fun answer() {
        val buffer = ByteBuffer.allocate(9_000)
        while (over.count > 0) {
            buffer.clear()
            val from = try { channel.receive(buffer) as InetSocketAddress } catch (_: IOException) { return }
            val packet = runCatching { dnsPacket(buffer.array().copyOf(buffer.position())) }.getOrNull() ?: continue
            if (!offer.isAsked(packet)) continue
            if (from.port == MDNS_PORT) tell(offer.answer()) else tell(offer.answer(to = packet), from)
        }
    }

    override fun close() {
        if (over.count == 0L) return
        over.countDown()
        tell(offer.answer(seconds = 0))
        channel.close()
    }
}
