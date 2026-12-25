/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.io.IOException
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/** The encrypted line to one Cast device. [open] returns only once the device has shown that it is a genuine one. */
internal class CastConnection(private val device: CastDevice, private val trust: CastTrust) {
    private val raw = Socket()
    private val writing = ReentrantLock()
    private var line: SSLSocket? = null
    @Volatile private var heard = System.nanoTime()
    @Volatile private var closed = false

    fun open() {
        raw.tcpNoDelay = true
        raw.connect(device.address, CONNECT_MS)
        raw.soTimeout = CONNECT_MS
        val secure = tls.socketFactory.createSocket(raw, device.address.hostString, device.address.port, true) as SSLSocket
        secure.startHandshake()
        // Not shown: logged Cast verification error.
        val certificate = secure.session.peerCertificates.firstOrNull() as? X509Certificate ?: throw CastNotGenuine("It has no certificate")
        line = secure
        val nonce = ByteArray(16).also(SecureRandom()::nextBytes)
        send(CastMessage(CAST_US, CAST_DEVICE, TRUST, bytes = trust.challenge(nonce)))
        while (true) {
            val reply = secure.inputStream.readCast()
            if (reply.namespace != TRUST) continue
            // Not shown: logged Cast verification error.
            trust.check(reply.bytes ?: throw CastNotGenuine("It gave no answer"), nonce, certificate)
            break
        }
        raw.soTimeout = 0
        thread(isDaemon = true, name = "cast-pulse") { pulse() }
    }

    /** Hands on every message until the line ends, which it says by throwing. */
    fun listen(hear: (CastMessage) -> Unit): Nothing {
        // Not shown: internal connection error.
        val input = (line ?: throw IOException("Not open")).inputStream
        heard = System.nanoTime()
        while (true) {
            val message = input.readCast()
            heard = System.nanoTime()
            if (message.namespace != PULSE) hear(message)
            else if (message.text?.contains("PING") == true) send(CastMessage(CAST_US, message.source, PULSE, """{"type":"PONG"}"""))
        }
    }

    // Not shown: internal connection error.
    fun send(message: CastMessage) = writing.withLock { (line ?: throw IOException("Not open")).outputStream.writeCast(message) }

    /** A device that was switched off, or a computer that slept, leaves a line that looks open. */
    private fun pulse() {
        heard = System.nanoTime()
        while (!closed) {
            try { Thread.sleep(PULSE_MS) } catch (_: InterruptedException) { return }
            if (System.nanoTime() - heard > SILENCE_MS * 1_000_000) return close()
            if (writing.tryLock()) try { send(CastMessage(CAST_US, CAST_DEVICE, PULSE, """{"type":"PING"}""")) } catch (_: IOException) { return close() } finally { writing.unlock() }
        }
    }

    /** The plain socket: closing the encrypted one waits for a write that a dead device never takes. */
    fun close() { closed = true; runCatching { raw.close() } }

    private companion object {
        const val TRUST = "urn:x-cast:com.google.cast.tp.deviceauth"
        const val PULSE = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val CONNECT_MS = 5_000
        const val PULSE_MS = 5_000L
        const val SILENCE_MS = 15_000L

        /** A Cast device's own certificate proves nothing by itself; [CastTrust] checks it with the device's answer. */
        val tls: SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509ExtendedTrustManager() {
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) = Unit
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String, engine: SSLEngine) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String, engine: SSLEngine) = Unit
                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }), null)
        }
    }
}

internal const val CAST_US = "sender-0"
internal const val CAST_DEVICE = "receiver-0"
