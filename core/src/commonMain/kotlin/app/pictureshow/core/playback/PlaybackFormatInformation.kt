/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.tr

/** Report source metadata separately from received frames and the display's current output evidence. */
object PlaybackFormatInformation {
    fun range(range: VideoRangeType?, profile: Int? = null): String {
        val numbered = profile?.takeIf { it in 1..10 }
        val dv = if (numbered == null) "Dolby Vision" else tr("Dolby Vision profile {n}", "n" to numbered)

        // For translators: a Dolby Vision picture is stored as an ordinary HDR or SDR picture plus more: "HDR10 base layer".
        fun base(format: String) = "$dv · " + tr("{format} base layer", "format" to format)
        return when (range) {
            null, VideoRangeType.Unknown -> tr("Not reported")
            VideoRangeType.SDR -> "SDR"
            VideoRangeType.HDR10 -> "HDR10"
            VideoRangeType.HDR10Plus -> "HDR10+"
            VideoRangeType.HLG -> "HLG"
            VideoRangeType.DOVI -> dv
            VideoRangeType.DOVIWithHDR10 -> base("HDR10")
            VideoRangeType.DOVIWithHLG -> base("HLG")
            VideoRangeType.DOVIWithSDR -> base("SDR")
            VideoRangeType.DOVIWithEL -> "$dv · " + tr("enhancement layer")
            VideoRangeType.DOVIWithHDR10Plus -> base("HDR10+")
            VideoRangeType.DOVIWithELHDR10Plus -> "$dv · " + tr("{format} enhancement layer", "format" to "HDR10+")
            VideoRangeType.DOVIInvalid -> tr("Dolby Vision (invalid metadata)")
        }
    }

    fun profile(value: String?): String = value?.takeIf { it.matches(Regex("[A-Za-z0-9_. ()-]{1,48}")) } ?: tr("Not reported")

    fun transfer(value: String?): String = when (value?.lowercase()) {
        "pq", "smpte2084" -> "HDR (PQ)"
        "hlg", "arib-std-b67" -> "HDR (HLG)"
        "bt.1886", "bt.709", "srgb", "gamma2.2", "gamma2.4" -> "SDR"
        "linear" -> tr("Linear light")
        else -> tr("Not reported")
    }

    /** A requested HDR target is not evidence of a display switch or physical panel output. */
    fun display(receivedTransfer: String?, output: HdrOutput): String {
        val received = transfer(receivedTransfer)
        if (received == "SDR") return tr("SDR video")
        if (!received.startsWith("HDR")) return tr("Not reported")
        return when (output) {
            HdrOutput.HdrEdR -> tr("HDR active ({format})", "format" to "EDR")
            HdrOutput.HdrScRgb -> tr("HDR active ({format})", "format" to "scRGB")
            HdrOutput.Sdr -> tr("SDR display · mapped to SDR")
            HdrOutput.HdrInactive -> tr("HDR display, HDR not active right now · mapped to SDR")
            HdrOutput.WaylandPq -> tr("HDR sent to compositor (PQ / BT.2020) · display HDR not reported")
            HdrOutput.Unknown -> tr("Not reported")
        }
    }

    fun decoder(hwdec: String?): String = when {
        hwdec == "no" -> tr("Software ({name})", "name" to "mpv")
        hwdec != null && hwdec.matches(Regex("[a-zA-Z0-9_-]{1,40}")) -> tr("Hardware ({name})", "name" to "mpv · $hwdec")
        else -> tr("Not reported")
    }
}

enum class HdrOutput { Unknown, Sdr, HdrInactive, HdrEdR, HdrScRgb, WaylandPq }
