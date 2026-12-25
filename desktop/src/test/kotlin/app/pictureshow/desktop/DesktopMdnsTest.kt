/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.net.Inet4Address
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Assume.assumeTrue

/** Announcing shares a port with the system's own service, on each system differently, and nothing on the screen says when it fails. */
class DesktopMdnsTest {
    @Test fun whatThisComputerAnnouncesIsFound() {
        val at = DesktopJoinHome().first()
        assumeTrue("Not on a home network", at != null)
        val service = "_pictureshowtest._tcp.local"
        val offer = MdnsOffer(service, "129cbb01020304ac100028", 40_123, at!!.own.address as Inet4Address, listOf("v=1", "k=computer"))
        val answers = LinkedBlockingQueue<DnsPacket>()
        MdnsAnnouncement(offer, at.network).use { told ->
            MdnsSearch(service, 1_000, onAsked = {}) { bytes, _ -> dnsPacket(bytes).takeIf { it.isAnswer }?.let(answers::add) }.use {
                val answer = answers.poll(20, TimeUnit.SECONDS)
                assumeTrue("macOS keeps this Java off the home network", answer != null || !told.refused)
                val packet = assertNotNull(answer, "Nobody answered")
                assertEquals("129cbb01020304ac100028.$service", packet.records.first { it.owner == service }.target)
                assertEquals(40_123, packet.records.first { it.port != 0 }.port)
                assertEquals(offer.address, packet.records.firstNotNullOf { it.address })
            }
        }
    }
}
