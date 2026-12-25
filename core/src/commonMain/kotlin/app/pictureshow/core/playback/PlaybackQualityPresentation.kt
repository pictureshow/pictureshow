/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.tr

/** Viewer wording describes the requested ceiling, never a measured speed or guaranteed output bitrate. */
object PlaybackQualityPresentation {
    val choices: List<Int?> = PlaybackPreferences.BITRATES

    // For translators: the video quality the app picks by itself.
    fun choiceLabel(mbps: Int?): String = if (mbps == null) tr("Auto") else bitrate(mbps * 1_000_000)

    fun automaticContext(network: PlaybackNetwork, configuredBitrate: Int): String {
        val rate = "rate" to bitrate(configuredBitrate)
        return when (network) {
            // For translators: {rate} is a speed: "Up to 20 Mbps on your home network".
            PlaybackNetwork.Home -> tr("Up to {rate} on your home network", rate)
            PlaybackNetwork.Remote -> tr("Up to {rate} away from home", rate)
            PlaybackNetwork.Metered -> tr("Up to {rate} on mobile data or a metered hotspot", rate)
        }
    }

    fun affectsStream(activeBitrate: Int, streamBitrate: Int?): Boolean =
        streamBitrate != null && streamBitrate > 0 && activeBitrate < streamBitrate

    fun reductionNotice(overrideMbps: Int?, activeBitrate: Int, configuredBitrate: Int, streamBitrate: Int? = null): String? =
        if (overrideMbps == null && activeBitrate < configuredBitrate && affectsStream(activeBitrate, streamBitrate)) {
            tr(
                "Lowered to {rate} because the connection slowed. Choose Quality → Auto to try again.",
                "rate" to bitrate(activeBitrate)
            )
        } else {
            null
        }

    private fun bitrate(bits: Int): String = if (bits < 1_000) {
        tr("<1 kbps")
    } else if (bits % 1_000_000 == 0) {
        tr("{n} Mbps", "n" to bits / 1_000_000)
    } else {
        tr("{n} kbps", "n" to bits / 1_000)
    }
}

/** Temporary choices belong to a viewing. Re-entering Auto tries its network limit with fresh samples. */
data class PlaybackQualitySelection(val overrideMbps: Int? = null, val estimatedBandwidth: Long? = null) {
    fun choose(mbps: Int?): PlaybackQualitySelection {
        require(mbps in PlaybackQualityPresentation.choices)
        return copy(overrideMbps = mbps, estimatedBandwidth = null)
    }
}
