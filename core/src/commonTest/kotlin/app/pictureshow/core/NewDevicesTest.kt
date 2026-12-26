/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals

class NewDevicesTest {
    private fun device(id: String, app: String = "Pictureshow", user: String = "sam") = SignedInDevice(id, id, app, user, null)
    private val day = 24 * 3_600_000L

    @Test
    fun theOwnerIsAskedAboutTheirOwnNewDevicesOnly() {
        val first = listOf(device("tv"), device("here")).newSince(null, "here", "Sam", nowMs = 1)
        assertEquals(emptyList(), first.new, "The first look asks about nobody")
        val web = device("web", app = "Jellyfin Web")
        val then = listOf(device("phone"), web, device("theirs", user = "kim"), device("tv"), device("here"))
        val second = then.newSince(first.known, "here", "Sam", nowMs = day)
        assertEquals(listOf("phone"), second.new.map { it.id })
        assertEquals(second.new, then.newSince(second.known, "here", "Sam", nowMs = day).new, "Until it was answered")
        assertEquals(emptyList(), then.newSince(second.known + "phone", "here", "Sam", nowMs = day).new)
    }

    @Test
    fun theWholeListIsAskedForOnceADay() {
        val first = listOf(device("tv"), device("old")).newSince(null, "here", "sam", nowMs = day).known
        assertEquals(listOf(false, true), listOf(2 * day - 1, 2 * day).map(first::wantsWhole))
        val lately = listOf(device("phone")).newSince(first, "here", "sam", nowMs = 2 * day, whole = false)
        assertEquals(listOf("phone"), lately.new.map { it.id })
        assertEquals(true, lately.known.wantsWhole(2 * day))
    }

    @Test
    fun everybodyElsesDeviceLearnsForAMonth() {
        val known = emptyList<SignedInDevice>().newSince(null, "here", "sam", nowMs = 0, whole = false).known
        val later = listOf(device("old")).newSince(known, "here", "sam", nowMs = 29 * day, whole = false)
        assertEquals(emptyList(), later.new)
        val both = listOf(device("new"), device("old"))
        assertEquals(listOf("new"), both.newSince(later.known, "here", "sam", nowMs = 31 * day, whole = false).new.map { it.id })
    }

    @Test
    fun theFirstWholeListAsksAboutNobodyHoweverLateItComes() {
        val known = listOf(device("tv")).newSince(null, "here", "sam", nowMs = 0, whole = false).known
        val whole = listOf(device("old"), device("tv")).newSince(known, "here", "sam", nowMs = 40 * day)
        assertEquals(emptyList(), whole.new)
        val lately = listOf(device("new")).newSince(whole.known, "here", "sam", nowMs = 40 * day, whole = false)
        assertEquals(listOf("new"), lately.new.map { it.id })
    }
}
