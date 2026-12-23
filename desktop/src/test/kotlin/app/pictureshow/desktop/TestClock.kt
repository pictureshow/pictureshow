/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

/** A test engine's clock. The first look at a playing title is a moment before its place, so the next one has seen it move. */
internal class TestClock {
    private var moving = false
    fun open() { moving = false }
    @Synchronized fun at(position: Double, playing: Boolean): Double = if (!playing || moving) position else (position - .3).also { moving = true }
}
