/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodeTest {
    @Test fun encodesTypicalQuickConnectUrlWithValidFinderAndTimingPatterns() {
        val url = requireNotNull(quickConnectApprovalUrl("https://media.example.com/jellyfin", "482913"))
        val qr = assertNotNull(encodeQrCode(url))
        assertTrue(qr.size in 21..57)
        // Top-left, top-right, bottom-left 7x7 finder outer ring and 3x3 center must be dark.
        listOf(0 to 0, qr.size - 7 to 0, 0 to qr.size - 7).forEach { (ox, oy) ->
            for (i in 0..6) {
                assertTrue(qr[ox + i, oy], "top ring ($ox+$i,$oy)")
                assertTrue(qr[ox + i, oy + 6], "bottom ring")
                assertTrue(qr[ox, oy + i], "left ring")
                assertTrue(qr[ox + 6, oy + i], "right ring")
            }
            for (dx in 2..4) {
                for (dy in 2..4) {
                    assertTrue(qr[ox + dx, oy + dy], "center ($ox+$dx,$oy+$dy)")
                }
            }
            // Inner white ring.
            for (i in 1..5) {
                assertFalse(qr[ox + i, oy + 1])
                assertFalse(qr[ox + i, oy + 5])
                assertFalse(qr[ox + 1, oy + i])
                assertFalse(qr[ox + 5, oy + i])
            }
        }
        // Timing patterns alternate dark/light starting dark at index 8.
        for (i in 8 until qr.size - 8) {
            assertEquals(i % 2 == 0, qr[i, 6], "horizontal timing $i")
            assertEquals(i % 2 == 0, qr[6, i], "vertical timing $i")
        }
        // Fixed dark module at (8, size - 8).
        assertTrue(qr[8, qr.size - 8])
    }

    @Test fun encodesLongReverseProxyUrlIntoVersion7PlusWithVersionInfo() {
        val longUrl = "https://media.sub.example.com/very/long/reverse/proxy/prefix/for/household/jellyfin/web/#/quickconnect?code=123456"
        val qr = assertNotNull(encodeQrCode(longUrl))
        assertTrue(qr.size >= 45, "Expected Version 7+ (size >= 45), got ${qr.size}")
    }

    @Test fun rejectsEmptyOrOversizedPayload() {
        assertNull(encodeQrCode(""))
        assertNull(encodeQrCode("a".repeat(300)))
    }
}
