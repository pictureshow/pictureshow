/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 *
 * The rules follow Google's open Cast library (openscreen, BSD-3-Clause; notice in third_party/openscreen).
 */
package app.pictureshow.desktop

import java.io.IOException
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.time.Duration
import java.time.Instant

internal class CastNotGenuine(why: String) : IOException(why)

/**
 * Anything on the network can call itself a Cast device. A real one holds a key certified by Google and signs with it: our random
 * number and the certificate of this very connection. No address of a film goes to one that can't.
 *
 * The list of withdrawn devices that a device may send along isn't read: Google's library treats it as optional, so an impostor
 * would simply leave it out.
 */
internal class CastTrust(private val roots: List<X509Certificate> = googleRoots, private val now: () -> Instant = Instant::now) {
    fun challenge(nonce: ByteArray): ByteArray =
        CastFields().bytes(1, CastFields().number(1, RSA_PKCS1).bytes(2, nonce).number(3, SHA256).done()).done()

    fun check(reply: ByteArray, nonce: ByteArray, connection: X509Certificate) {
        // Not shown: logged Cast verification error.
        val answer = CastFields.read(reply).bytes(2)?.let(CastFields::read) ?: throw CastNotGenuine("It refused the check")
        val at = now()
        // Not shown: logged Cast verification error. The device makes this certificate itself every few days; its dates say how long the signature over it holds.
        if (at < connection.notBefore.toInstant() || at > connection.notAfter.toInstant()) throw CastNotGenuine("Its connection has expired")
        // Not shown: logged Cast verification error.
        if (connection.notAfter.toInstant() > at + CONNECTION_LIFE) throw CastNotGenuine("Its connection would hold too long")
        // Old devices sign without our number.
        val signed = answer.bytes(5) ?: ByteArray(0)
        // Not shown: logged Cast verification error.
        if (signed.isNotEmpty() && !signed.contentEquals(nonce)) throw CastNotGenuine("It answered another question")
        val chain = (listOfNotNull(answer.bytes(2)) + answer.all(3)).map(::certificate)
        // Not shown: logged Cast verification error.
        val device = chain.firstOrNull() ?: throw CastNotGenuine("It has no certificate")
        // Not shown: logged Cast verification error.
        if (device.keyUsage?.getOrNull(0) != true) throw CastNotGenuine("Its certificate isn't for signing")
        vouched(device, chain.drop(1), validAt(chain, at))
        // Not shown: logged Cast verification error.
        if ((answer.numbers[4] ?: RSA_PKCS1.toLong()) != RSA_PKCS1.toLong()) throw CastNotGenuine("It signs in an unknown way")
        val valid = Signature.getInstance(if (answer.numbers[6] == SHA256.toLong()) "SHA256withRSA" else "SHA1withRSA").run {
            initVerify(device.publicKey)
            update(signed)
            update(connection.encoded)
            runCatching { verify(answer.bytes(1) ?: ByteArray(0)) }.getOrDefault(false)
        }
        // Not shown: logged Cast verification error.
        if (!valid) throw CastNotGenuine("Its signature is wrong")
    }

    /** From the device's certificate up to one of Google's. */
    private fun vouched(device: X509Certificate, between: List<X509Certificate>, at: Instant) {
        var current = device
        val left = between.toMutableList()
        var below = 0
        while (true) {
            // Not shown: logged Cast verification error.
            if ((current.publicKey as? RSAPublicKey)?.let { it.modulus.bitLength() >= 2048 } != true) throw CastNotGenuine("Its key is too short")
            // Not shown: logged Cast verification error.
            if (at < current.notBefore.toInstant() || at > current.notAfter.toInstant()) throw CastNotGenuine("Its certificate has expired")
            if (roots.any { it.issued(current, at, below) }) return
            // Not shown: logged Cast verification error.
            val next = left.firstOrNull { it.issued(current, at, below) } ?: throw CastNotGenuine("Google doesn't vouch for it")
            left -= next
            current = next
            below++
        }
    }

    private fun X509Certificate.issued(other: X509Certificate, at: Instant, below: Int) = subjectX500Principal == other.issuerX500Principal &&
        basicConstraints >= below && keyUsage?.getOrNull(5) != false &&
        at >= notBefore.toInstant() && at <= notAfter.toInstant() && runCatching { other.verify(publicKey) }.isSuccess

    /** Devices sold with certificates for many years can't renew them: they count for 15 years past their date. */
    private fun validAt(chain: List<X509Certificate>, at: Instant): Instant {
        val first = chain.minOf { it.notAfter.toInstant() }
        val shortest = chain.minOf { Duration.between(it.notBefore.toInstant(), it.notAfter.toInstant()) }
        val grace = first <= at && at <= chain.first().notAfter.toInstant() + YEARS_15 && shortest > YEARS_5
        return if (grace) first - Duration.ofDays(7) else at
    }

    companion object {
        private const val RSA_PKCS1 = 1
        private const val SHA256 = 1
        private val CONNECTION_LIFE = Duration.ofDays(4)
        private val YEARS_5 = Duration.ofDays(5 * 365)
        private val YEARS_15 = Duration.ofDays(15 * 365)

        private fun certificate(der: ByteArray) = try {
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
        // Not shown: logged Cast verification error.
        } catch (_: Exception) { throw CastNotGenuine("Its certificate can't be read") }

        val googleRoots: List<X509Certificate> by lazy {
            listOf("cast-root", "eureka-root").map { certificate(CastTrust::class.java.getResourceAsStream("/cast/$it.der")!!.readBytes()) }
        }
    }
}
