/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.cast.CastLinkListener
import app.pictureshow.core.cast.CastLoadItem
import app.pictureshow.core.cast.CastLoadRequest
import app.pictureshow.core.cast.CastLoadTrack
import app.pictureshow.core.cast.CastStatus
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Google Cast against a device made up here: it speaks the real messages over a real encrypted line, with certificates of its own. */
class DesktopCastTest {
    private val device = PretendDevice(keys)
    private val main = Executors.newSingleThreadExecutor()
    private val finder = object : CastFinder {
        override val devices = MutableStateFlow(listOf(CastDevice("tv", "Living room", "Pretend", device.address)))
        override fun start() = Unit
        override fun stop() = Unit
    }
    private val told = CopyOnWriteArrayList<String>()
    private val statuses = CopyOnWriteArrayList<CastStatus>()

    private fun link(trust: CastTrust = CastTrust(listOf(keys.root))) = DesktopCastLink(finder, trust, main, listOf(50, 100, 200)).also { link ->
        link.setListener(object : CastLinkListener {
            override fun onConnecting() { told += "connecting" }
            override fun onConnected(deviceName: String?) { told += "connected $deviceName" }
            override fun onSuspended() { told += "suspended" }
            override fun onEnded() { told += "ended" }
            override fun onConnectFailed() { told += "failed" }
            override fun onStatus(status: CastStatus) { statuses += status }
            override fun onProgress(positionMs: Long) = Unit
        })
        until("the list") { link.routes.value.size == 1 }
    }

    @AfterTest fun close() { device.close(); main.shutdown() }

    @Test fun aFilmIsHandedOverAndControlled() {
        val link = link()
        assertFalse(link.select("gone"))
        assertTrue(link.select("tv"))
        until("connected") { "connected Living room" in told }
        assertTrue(link.launchedReceiver())
        assertEquals("tv", link.joinedRoute())

        val done = CompletableFuture<Boolean>()
        link.load(CastLoadRequest(listOf(film("a", tracks = listOf(CastLoadTrack(3, "English", "en", "https://media.test/3.vtt")), active = listOf(3))), 0, 90_000, true)) { done.complete(it) }
        assertTrue(done.get(5, TimeUnit.SECONDS))
        val load = device.heard.last { it.text("type") == "LOAD" }
        assertEquals("https://media.test/a", load["media"]!!.jsonObject.text("contentId"))
        assertEquals("90.0", load.text("currentTime"))
        assertEquals("https://media.test/3.vtt", load["media"]!!.jsonObject["tracks"]!!.jsonArray.single().jsonObject.text("trackContentId"))
        val playing = statuses.last()
        assertEquals(listOf("playing", "a", "https://media.test/a"), listOf(playing.playerState, playing.customData["entry"], playing.contentUrl))
        assertTrue(playing.positionMs in 90_000..95_000 && playing.commands.containsAll(listOf("pause", "seek", "volume")))

        assertTrue(answer { link.seek(600_000, it) })
        // The device's answer leaves the film's own facts out: they stay from before.
        assertEquals("https://media.test/a", statuses.last().contentUrl)
        assertTrue(link.positionMs()!! >= 600_000)
        assertTrue(answer { link.pause(it) })
        val paused = link.positionMs()
        Thread.sleep(50)
        assertEquals(paused, link.positionMs())
        assertTrue(answer { link.setVolume(0.3, it) })
        assertEquals(0.3, statuses.last().volume)

        link.endSession(stopReceiver = true)
        until("ended") { told.last() == "ended" }
        assertNull(link.joinedRoute())
        assertEquals("STOP", device.heard.last { it.text("sessionId") != null }.text("type"))
    }

    @Test fun aQueueMovesOnByItself() {
        val link = link()
        link.select("tv")
        until("connected") { "connected Living room" in told }
        assertTrue(answer { link.load(CastLoadRequest(listOf(film("a"), film("b")), 0, 0, true), it) })
        assertEquals(listOf("a", "b"), statuses.last().queue)
        device.next()
        until("the second film") { statuses.last().customData["entry"] == "b" }
        assertEquals("https://media.test/b", statuses.last().contentUrl)
        assertTrue(answer { link.queueJump("a", it) })
        assertFalse(answer { link.queueJump("c", it) })
    }

    @Test fun aDroppedLineComesBackToTheSameFilmAndAClosedReceiverEndsIt() {
        val link = link()
        link.select("tv")
        until("connected") { "connected Living room" in told }
        assertTrue(answer { link.load(CastLoadRequest(listOf(film("a")), 0, 0, true), it) })
        device.drop()
        until("back") { told.takeLast(3) == listOf("suspended", "connecting", "connected Living room") }
        assertTrue(answer { link.pause(it) })
        device.quit()
        until("ended") { told.last() == "ended" }
    }

    @Test fun oneThatIsNotGenuineLearnsNothing() {
        val link = link(CastTrust())
        link.select("tv")
        until("refused") { told.lastOrNull() == "failed" }
        assertEquals(emptyList(), device.heard)
        assertFalse(answer { link.load(CastLoadRequest(listOf(film("a")), 0, 0, true), it) })
    }

    @Test fun theCheckHoldsOnlyForThisConnectionAndThisQuestion() {
        val nonce = ByteArray(16) { it.toByte() }
        val now = Instant.now()
        CastTrust(listOf(keys.root)).check(keys.answer(nonce, keys.line), nonce, keys.line)
        // Devices that are too old to repeat the number.
        CastTrust(listOf(keys.root)).check(keys.answer(ByteArray(0), keys.line), nonce, keys.line)
        // Its certificate ran out a year ago, but it was sold with one for ten years. After fifteen more it no longer counts.
        CastTrust(listOf(keys.root)) { now + Duration.ofDays(4_051) }.check(keys.answer(nonce, keys.lateLine), nonce, keys.lateLine)
        assertFailsWith<CastNotGenuine> { CastTrust(listOf(keys.root)) { now + Duration.ofDays(9_501) }.check(keys.answer(nonce, keys.lastLine), nonce, keys.lastLine) }
        assertFailsWith<CastNotGenuine> { CastTrust(listOf(keys.root)).check(keys.answer(ByteArray(16), keys.line), nonce, keys.line) }
        assertFailsWith<CastNotGenuine> { CastTrust(listOf(keys.root)).check(keys.answer(nonce, keys.root), nonce, keys.line) }
        assertFailsWith<CastNotGenuine> { CastTrust(listOf(keys.root)) { now + Duration.ofDays(3) }.check(keys.answer(nonce, keys.line), nonce, keys.line) }
        assertFailsWith<CastNotGenuine> { CastTrust().check(keys.answer(nonce, keys.line), nonce, keys.line) }
    }

    @Test fun aDeviceIsFoundWithItsNameAndAddress() {
        val answer = answerPacket("Living room", "0123abcd", "Pretend TV", byteArrayOf(192.toByte(), 0, 2, 7), 8009)
        val found = castAnswers(answer, InetAddress.getLoopbackAddress()).single()
        assertEquals(CastDevice("0123abcd", "Living room", "Pretend TV", InetSocketAddress(InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 7)), 8009)), found)
        assertFailsWith<Exception> { castAnswers(answer.copyOf(60), InetAddress.getLoopbackAddress()) }
    }

    private fun film(entry: String, tracks: List<CastLoadTrack> = emptyList(), active: List<Long> = emptyList()) = CastLoadItem(
        "https://media.test/$entry", "video/mp4", "Film $entry", null, 3_600_000, false, tracks, mapOf("entry" to entry, "nonce" to "n"), activeTracks = active
    )

    private fun answer(ask: ((Boolean) -> Unit) -> Unit): Boolean = CompletableFuture<Boolean>().also { done -> ask { done.complete(it) } }.get(5, TimeUnit.SECONDS)

    private fun until(what: String, limitMs: Long = 8_000, true_: () -> Boolean) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (!true_()) { check(System.nanoTime() < end) { "$what never came; told: $told" }; Thread.sleep(10) }
    }

    private companion object { val keys by lazy { PretendKeys() } }
}

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content

/** A certificate authority, a device it vouches for, and the device's own short-lived certificate for the line. Made by the JDK's keytool. */
internal class PretendKeys {
    private val folder: File = Files.createTempDirectory("pretend-cast").toFile()
    private val store: KeyStore
    val root: X509Certificate
    val device: X509Certificate
    val line: X509Certificate
    val lateLine: X509Certificate
    val lastLine: X509Certificate

    init {
        val file = File(folder, "keys.p12")
        fun tool(vararg args: String) {
            val run = ProcessBuilder(listOf(File(System.getProperty("java.home"), "bin/keytool").path) + args + listOf("-keystore", file.path, "-storepass", "pretend", "-storetype", "PKCS12"))
                .directory(folder).redirectErrorStream(true).start()
            val said = run.inputStream.readBytes().decodeToString()
            check(run.waitFor() == 0) { said }
        }
        fun pair(name: String, days: String, vararg more: String) = tool("-genkeypair", "-alias", name, "-dname", "CN=$name", "-keyalg", "RSA", "-keysize", "2048", "-validity", days, *more)
        pair("root", "3650", "-ext", "bc:c")
        pair("device", "3650")
        pair("line", "2")
        pair("late", "2", "-startdate", "+4050d")
        pair("last", "2", "-startdate", "+9500d")
        tool("-certreq", "-alias", "device", "-file", "ask.csr")
        tool("-gencert", "-alias", "root", "-infile", "ask.csr", "-outfile", "device.crt", "-validity", "3650", "-ext", "ku:c=digitalSignature")
        tool("-importcert", "-noprompt", "-alias", "device", "-file", "device.crt")
        store = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, SECRET) } }
        root = store.getCertificate("root") as X509Certificate
        device = store.getCertificate("device") as X509Certificate
        line = store.getCertificate("line") as X509Certificate
        lateLine = store.getCertificate("late") as X509Certificate
        lastLine = store.getCertificate("last") as X509Certificate
        folder.deleteRecursively()
    }

    fun server(): SSLContext {
        val only = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry("line", store.getKey("line", SECRET), SECRET, arrayOf(line)) }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(only, SECRET) }.keyManagers
        return SSLContext.getInstance("TLS").apply { init(managers, null, null) }
    }

    fun answer(nonce: ByteArray, about: X509Certificate): ByteArray {
        val signature = Signature.getInstance("SHA256withRSA").run { initSign(store.getKey("device", SECRET) as PrivateKey); update(nonce); update(about.encoded); sign() }
        val answer = CastFields().bytes(1, signature).bytes(2, device.encoded).number(4, 1)
        if (nonce.isNotEmpty()) answer.bytes(5, nonce)
        return CastFields().bytes(2, answer.number(6, 1).done()).done()
    }

    private companion object { val SECRET = "pretend".toCharArray() }
}

private class PretendDevice(private val keys: PretendKeys) : AutoCloseable {
    private val server = keys.server().serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val address = InetSocketAddress(server.inetAddress, server.localPort)
    val heard = CopyOnWriteArrayList<JsonObject>()
    @Volatile private var line: SSLSocket? = null
    @Volatile private var running = false
    private var items = emptyList<JsonObject>()
    private var current = 0
    private var state = "IDLE"
    private var time = 0.0
    private var volume = 1.0

    init {
        thread(isDaemon = true) { while (true) { val next = try { server.accept() as SSLSocket } catch (_: IOException) { break }; line = next; thread(isDaemon = true) { runCatching { serve(next) } } } }
    }

    private fun serve(line: SSLSocket) {
        while (true) {
            val message = line.inputStream.readCast()
            message.bytes?.let { asked ->
                val nonce = CastFields.read(CastFields.read(asked).bytes(1)!!).bytes(2)!!
                line.outputStream.writeCast(CastMessage(CAST_DEVICE, message.source, message.namespace, bytes = keys.answer(nonce, keys.line)))
                return@let
            }
            val body = Json.parseToJsonElement(message.text ?: continue).jsonObject
            val id = body.text("requestId") ?: continue
            heard += body
            val media = message.namespace.endsWith(".media")
            var film = false
            when (body.text("type")) {
                "LAUNCH" -> running = true
                "STOP" -> if (!media) running = false
                "SET_VOLUME" -> volume = body["volume"]!!.jsonObject.text("level")!!.toDouble()
                "LOAD" -> {
                    items = body["queueData"]?.jsonObject?.get("items")?.jsonArray?.map { it.jsonObject } ?: listOf(JsonObject(mapOf("media" to body["media"]!!)))
                    current = 0; state = "PLAYING"; time = body.text("currentTime")!!.toDouble(); film = true
                }
                "PAUSE" -> state = "PAUSED"
                "SEEK" -> time = body.text("currentTime")!!.toDouble()
                "QUEUE_UPDATE" -> { current = body.text("currentItemId")!!.toInt() - 1; time = 0.0 }
            }
            if (media) say(message.source, id, film) else sayReceiver(message.source, id)
        }
    }

    private fun sayReceiver(to: String, id: String) {
        val app = if (running) """{"appId":"CC1AD845","sessionId":"s1","transportId":"t1"}""" else ""
        send(CAST_DEVICE, to, "urn:x-cast:com.google.cast.receiver", """{"type":"RECEIVER_STATUS","requestId":$id,"status":{"applications":[$app],"volume":{"level":$volume,"muted":false,"controlType":"attenuation"}}}""")
    }

    private fun say(to: String, id: String, film: Boolean) {
        val queue = items.mapIndexed { index, item -> JsonObject(item + ("itemId" to JsonPrimitive(index + 1))) }
        val more = if (film) ""","media":${items[current]["media"]},"items":[${queue.joinToString(",")}]""" else ""
        val status = if (items.isEmpty()) "" else """{"mediaSessionId":1,"currentItemId":${current + 1},"playerState":"$state","currentTime":$time,"playbackRate":1,"supportedMediaCommands":4111$more}"""
        send("t1", to, "urn:x-cast:com.google.cast.media", """{"type":"MEDIA_STATUS","requestId":$id,"status":[$status]}""")
    }

    private fun send(from: String, to: String, about: String, text: String) = line!!.outputStream.let { out -> synchronized(this) { out.writeCast(CastMessage(from, to, about, text)) } }

    fun next() { current++; time = 0.0; say("*", "0", film = false) }
    fun drop() { line?.close() }
    fun quit() { running = false; sayReceiver("*", "0") }
    override fun close() { server.close(); line?.close() }
}

/** One answer as devices send it: the service, its place and facts, and the address, with names that point back at earlier ones. */
private fun answerPacket(name: String, id: String, model: String, address: ByteArray, port: Int): ByteArray {
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    fun label(text: String) { out.writeByte(text.length); out.writeBytes(text) }
    fun record(type: Int, body: ByteArray, owner: () -> Unit) { owner(); out.writeShort(type); out.writeShort(1); out.writeInt(120); out.writeShort(body.size); out.write(body) }
    listOf(0, 0x8400, 0, 1, 0, 3).forEach(out::writeShort)
    val service = out.size()
    label("_googlecast"); label("_tcp"); label("local"); out.writeByte(0)
    val owned = "Pretend-TV-$id"
    out.writeShort(12); out.writeShort(1); out.writeInt(120); out.writeShort(owned.length + 3)
    val instance = out.size()
    label(owned); out.writeShort(0xc000 or service)
    val facts = listOf("id=$id", "fn=$name", "md=$model", "ca=4101").fold(ByteArray(0)) { all, it -> all + it.length.toByte() + it.encodeToByteArray() }
    record(16, facts) { out.writeShort(0xc000 or instance) }
    val host = byteArrayOf(2) + "tv".encodeToByteArray() + 0
    record(33, byteArrayOf(0, 0, 0, 0, (port shr 8).toByte(), port.toByte()) + host) { out.writeShort(0xc000 or instance) }
    record(1, address) { label("tv"); out.writeByte(0) }
    return bytes.toByteArray()
}
