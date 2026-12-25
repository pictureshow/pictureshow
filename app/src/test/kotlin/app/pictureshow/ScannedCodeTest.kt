/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinSecret
import app.pictureshow.core.join.JoinTicket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** JOIN-08: a scanned code or a PIN left over from an earlier visit opens nothing. */
class ScannedCodeTest {
    private val ticket = JoinTicket(JoinKind.TV, 45_000, listOf("127.0.0.1"), assertNotNull(JoinSecret.qr(ByteArray(16) { 1 })))

    @Test fun theLocksPinStandsForTheCodeThatCameWithIt() {
        val scanned = ScannedCode()
        scanned.unlocked("sam")
        assertFalse(scanned.opens("sam"), "A PIN alone")
        scanned.came(ticket, "sam")
        assertTrue(scanned.opens("sam"))
        assertEquals(ticket, scanned.of("sam"))
        assertNull(scanned.of("bella"), "Somebody else is signed in now")
        assertFalse(scanned.opens("bella"))
    }

    @Test fun nothingIsLeftForALaterVisit() {
        val scanned = ScannedCode()
        scanned.unlocked("sam")
        scanned.came(ticket, "sam")
        // Cancel, Back, the app was left, or the page has taken it.
        scanned.drop()
        assertNull(scanned.of("sam"))
        assertFalse(scanned.opens("sam"))
        scanned.came(ticket, "sam")
        assertFalse(scanned.opens("sam"), "The PIN has to be typed again")
    }
}
