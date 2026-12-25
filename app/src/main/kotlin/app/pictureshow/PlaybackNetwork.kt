/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.net.ConnectivityManager
import app.pictureshow.core.playback.PlaybackNetwork
import app.pictureshow.core.playback.PlaybackNetworkPolicy
import app.pictureshow.core.tr
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Wi-Fi does not imply home: a public/reverse-proxy server remains remote on Wi-Fi. */
internal suspend fun playbackNetwork(context: Context, serverUrl: String): PlaybackNetwork =
    reachedNetwork(context, serverUrl) ?: classifyPlaybackNetwork(false, false)

/**
 * The kind of network the server is reached over, or null when that can't be told: no network just now, or no address for its
 * name. A title that plays has nothing to change to then; asking for it again would end it (PLAY-66).
 */
internal suspend fun reachedNetwork(context: Context, serverUrl: String): PlaybackNetwork? = withContext(Dispatchers.IO) {
    val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    if (connectivity != null && connectivity.activeNetwork == null) return@withContext null
    if (connectivity?.isActiveNetworkMetered == true) return@withContext PlaybackNetwork.Metered
    val addresses = runCatching { InetAddress.getAllByName(URI(serverUrl).host).toList() }.getOrDefault(emptyList())
    if (addresses.isEmpty()) return@withContext null
    classifyPlaybackNetwork(
        false,
        addresses.all {
            it.isLoopbackAddress ||
                it.isLinkLocalAddress ||
                it.isSiteLocalAddress ||
                PlaybackNetworkPolicy.isUniqueLocalAddress(it.address)
        }
    )
}

/** Unknown/unresolved/public routes use the remote cap. Metering takes precedence over a local endpoint. */
internal fun classifyPlaybackNetwork(metered: Boolean, localEndpoint: Boolean): PlaybackNetwork =
    PlaybackNetworkPolicy.classify(metered, localEndpoint)

/**
 * Reduce at most once per 30 seconds, and require two substantial samples taken while the player was short of data
 * (PLAY-26 `fallingBehind`: under 5 s buffered ahead and the buffered end gaining less media time than wall time since
 * the previous sample), with the shortage unbroken for 10 s (`shortageSustained`, counted from `shortageStart`). Never
 * auto-raise within a viewing. The first sample of a viewing only sets the baseline. A sample too small to measure
 * (under 131,072 bytes: an HLS playlist, init segment or subtitle fetch) is no evidence either way and changes nothing.
 * The cooldown starts only when the caller really applies the reduction ([applies]); a proposal the stream doesn't
 * need (`reroutes` false) keeps the shortage running, so a slower sample in the same shortage can still lower it.
 */
internal class BandwidthQualityGuard {
    private class Baseline(val atMs: Long, val bufferedPositionMs: Long, val bufferedAheadMs: Long)

    private var samples = 0
    private var lastChangeMs: Long? = null
    private var previous: Baseline? = null
    private var shortSince: Long? = null

    /** A paused viewer or a re-prepared source carries no evidence: the next sample starts a fresh baseline. */
    fun interrupt() {
        previous = null
        samples = 0
        shortSince = null
    }

    /** [bufferedPositionMs] is null when no player reports one; the sample rule then stands alone. */
    fun reduction(
        currentCap: Int,
        estimatedBitrate: Long,
        bytes: Long,
        nowMs: Long,
        bufferedPositionMs: Long? = null,
        positionMs: Long = 0,
        speed: Float = 1f,
        applies: (Long) -> Boolean = { true }
    ): Long? {
        if (bytes < 131_072 || estimatedBitrate <= 0) return null
        val baseline = previous
        val behind = if (bufferedPositionMs == null) {
            true
        } else {
            val ahead = bufferedPositionMs - positionMs
            previous = Baseline(nowMs, bufferedPositionMs, ahead)
            baseline != null &&
                PlaybackNetworkPolicy.fallingBehind(
                    ahead,
                    bufferedPositionMs - baseline.bufferedPositionMs,
                    nowMs - baseline.atMs,
                    speed
                )
        }
        val proposedCap = app.pictureshow.core.playback.PlaybackTuning.automaticCap(currentCap, estimatedBitrate)
        if (!behind || estimatedBitrate >= currentCap || proposedCap >= currentCap) {
            samples = 0
            shortSince = null
            return null
        }
        samples++
        if (baseline != null) {
            val since = shortSince
                ?: PlaybackNetworkPolicy.shortageStart(baseline.atMs, baseline.bufferedAheadMs, nowMs).also { shortSince = it }
            if (!PlaybackNetworkPolicy.shortageSustained(nowMs - since)) return null
        }
        if (!PlaybackNetworkPolicy.shouldReduce(
                currentCap,
                proposedCap,
                samples,
                bytes,
                lastChangeMs?.let {
                    nowMs - it
                } ?: Long.MAX_VALUE
            )
        ) {
            return null
        }
        if (!applies(estimatedBitrate)) return null
        samples = 0
        shortSince = null
        lastChangeMs = nowMs
        return estimatedBitrate
    }
}

/** What a converted [stream] weighs, from its pieces as they arrive (PLAY-26). The first piece only sets where counting starts. */
internal class ConvertedStreamRate {
    private var stream: Any? = null
    private var fromMs: Long? = null
    private var lastMs = 0L
    private var bytes = 0L
    private var lastPositionMs = 0L
    private var lastAtMs = 0L

    fun reset() {
        fromMs = null
    }

    fun sample(stream: Any?, bytes: Long, bufferedPositionMs: Long, positionMs: Long, nowMs: Long, speed: Float = 1f): Int? {
        if (stream !== this.stream || bufferedPositionMs < lastMs || skipped(positionMs, nowMs, speed)) fromMs = null
        this.stream = stream
        lastMs = bufferedPositionMs
        lastPositionMs = positionMs
        lastAtMs = nowMs
        val start = fromMs ?: bufferedPositionMs.also {
            fromMs = it
            this.bytes = -bytes
        }
        this.bytes += bytes
        return PlaybackNetworkPolicy.measuredBitrate(this.bytes, bufferedPositionMs - start)
    }

    /** The clock went back, or further than playing takes it: film that was skipped never arrived. */
    private fun skipped(positionMs: Long, nowMs: Long, speed: Float): Boolean {
        val moved = positionMs - lastPositionMs
        return moved < -SKIP_SLACK_MS || moved > (nowMs - lastAtMs) * speed + SKIP_SLACK_MS
    }

    private companion object {
        /** The position and the time are read a moment apart. */
        const val SKIP_SLACK_MS = 2_000L
    }
}

/** The card can appear near physical end while KeepScenes still forbids its early countdown. */
internal fun playbackNextTriggerMs(durationMs: Long, segments: List<app.pictureshow.core.MediaSegment>, earlyNext: Boolean): Long? =
    app.pictureshow.core.nextEpisodeTriggerMs(durationMs, segments, earlyNext)

internal fun qualityBitrateLabel(cap: Int): String = if (cap < 1_000) {
    tr("<1 kbps")
} else if (cap % 1_000_000 == 0) {
    tr("{n} Mbps", "n" to cap / 1_000_000)
} else {
    tr("{n} kbps", "n" to cap / 1_000)
}
