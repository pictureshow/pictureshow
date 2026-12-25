/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.*
import app.pictureshow.core.tr

internal val OPENING_VIDEO: String get() = tr("Opening video…")
internal val LOWERING_QUALITY: String get() = tr("The connection is slow. Lowering the quality…")

/** What came in from the server for the title since the last look, and how long the reads for it waited. */
data class DesktopArrived(val bytes: Long, val nanos: Long) {
    val bitsPerSecond: Long get() = if (nanos <= 0) 0 else (bytes * 8.0 / (nanos / 1e9)).toLong()
}

/** What automatic quality has done to this viewing: the rate it measured, and the rate of the stream that was too heavy for it. */
data class DesktopLowered(val estimate: Long, val streamBitrate: Int?)

/**
 * PLAY-26: lowers the quality of a title the connection can't carry. The rules are core's [PlaybackNetworkPolicy]; the numbers
 * are this player's own: the relay sees every byte of the title arrive, and mpv says how far it has loaded. One of these
 * belongs to one viewing, so a title that was asked for again starts from nothing and has half a minute to settle.
 */
internal class DesktopNetworkQuality(private val streamBitrate: Int?, loweredBefore: Boolean = false) {
    private class Seen(val atMs: Long, val bufferedMs: Long, val aheadMs: Long)
    private var bytes = 0L
    private var nanos = 0L
    private var samples = 0
    private var changedAt: Long? = if (loweredBefore) System.nanoTime() / 1_000_000 else null
    private var previous: Seen? = null
    private var shortSince: Long? = null
    private val converted = DesktopStreamRate()

    /** A paused viewer, a seek or a wait for the server says nothing about the connection. */
    fun interrupt() { bytes = 0; nanos = 0; previous = null; samples = 0; shortSince = null; converted.reset() }

    /** The bandwidth to go on with, or null to leave the title as it is. */
    fun look(arrived: DesktopArrived, bufferedMs: Long, positionMs: Long, speed: Float, ceiling: Int, nowMs: Long, lower: (Long) -> Int): DesktopLowered? {
        bytes += arrived.bytes; nanos += arrived.nanos
        // Less than this is a list of pieces or a subtitle: no evidence either way.
        if (bytes < SAMPLE_BYTES || nanos <= 0) return null
        val sample = DesktopArrived(bytes, nanos)
        bytes = 0; nanos = 0
        val estimate = sample.bitsPerSecond
        val stream = streamBitrate ?: converted.sample(sample.bytes, bufferedMs, positionMs, nowMs, speed)
        val before = previous
        val ahead = bufferedMs - positionMs
        previous = Seen(nowMs, bufferedMs, ahead)
        val behind = before != null && PlaybackNetworkPolicy.fallingBehind(ahead, bufferedMs - before.bufferedMs, nowMs - before.atMs, speed)
        val cap = PlaybackTuning.automaticCap(ceiling, estimate)
        if (!behind || estimate >= ceiling || cap >= ceiling) { samples = 0; shortSince = null; return null }
        samples++
        val since = shortSince ?: PlaybackNetworkPolicy.shortageStart(before!!.atMs, before.aheadMs, nowMs).also { shortSince = it }
        if (!PlaybackNetworkPolicy.shortageSustained(nowMs - since)) return null
        if (!PlaybackNetworkPolicy.shouldReduce(ceiling, cap, samples, sample.bytes, changedAt?.let { nowMs - it } ?: Long.MAX_VALUE)) return null
        if (!PlaybackNetworkPolicy.reroutes(lower(estimate), estimate, stream)) return null
        changedAt = nowMs; samples = 0; shortSince = null
        return DesktopLowered(estimate, stream)
    }

    private companion object { const val SAMPLE_BYTES = 131_072L }
}

/** What a converted stream weighs, from its pieces as they arrive. The first piece only sets where counting starts. */
private class DesktopStreamRate {
    private var from: Long? = null
    private var last = 0L
    private var bytes = 0L
    private var lastPosition = 0L
    private var lastAt = 0L

    fun reset() { from = null }

    fun sample(arrived: Long, bufferedMs: Long, positionMs: Long, nowMs: Long, speed: Float): Int? {
        val moved = positionMs - lastPosition
        // The clock went back, or further than playing takes it: film that was skipped never arrived.
        if (bufferedMs < last || moved < -SLACK_MS || moved > (nowMs - lastAt) * speed + SLACK_MS) from = null
        last = bufferedMs; lastPosition = positionMs; lastAt = nowMs
        val start = from ?: bufferedMs.also { from = it; bytes = -arrived }
        bytes += arrived
        return PlaybackNetworkPolicy.measuredBitrate(bytes, bufferedMs - start)
    }

    /** The position and the time are read a moment apart. */
    private companion object { const val SLACK_MS = 2_000L }
}
