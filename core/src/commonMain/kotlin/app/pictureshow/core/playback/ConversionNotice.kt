/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * PLAY-27: a brief notice when the server must convert the *video* because this device cannot play it.
 *
 * It fires only for a device limit that forces video encoding. Viewer quality caps, audio-only
 * conversion, remux (container or codec-tag changes) and direct play never produce a notice;
 * Playback info (PLAY-26) explains those and carries the full remedy.
 *
 * [title], [reason] and [fix] are short on purpose: the notice is on screen for 10 s. [reason] says why, [fix] is the one
 * true thing the viewer (or whoever keeps the server's files) can do about it. Each platform shows them as one line and
 * appends its own path to Playback info (for example "Press Down, then choose Playback info.").
 */
data class ConversionNotice(val title: String, val reason: String, val fix: String) {
    companion object {
        /** The default device noun; each platform passes its own ("this TV", "this phone", "this browser"). */
        const val DEVICE = "this device"

        /**
         * Ordered by how useful fixing it is: the first category is what lets the video play directly. Nothing on the
         * device fixes a video limit, so the reason says the server converts it and the fix names a copy that needs none: every
         * platform this app runs on decodes 8-bit SDR H.264 at 1080p.
         */
        private val categories: List<Triple<Set<String>, String, String>> = listOf(
            Triple(
                setOf("videocodecnotsupported"),
                "Its video format won't play on %s, so the server converts it.",
                copy("A 1080p H.264 copy")
            ),
            Triple(setOf("videorangetypenotsupported"), "Its HDR format won't play on %s, so the server converts it.", copy("An SDR copy")),
            Triple(
                setOf("videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported"),
                "Its encoding is too demanding for %s, so the server converts it.",
                copy("An 8-bit 1080p H.264 copy")
            ),
            Triple(
                setOf("videoresolutionnotsupported"),
                "Its resolution is too high for %s, so the server converts it.",
                copy("A 1080p copy")
            ),
            Triple(
                setOf("videoframeratenotsupported"),
                "Its frame rate is too high for %s, so the server converts it.",
                copy("A 30 fps copy")
            ),
            Triple(
                setOf("interlacedvideonotsupported"),
                "Its interlaced video won't play on %s, so the server converts it.",
                copy("A deinterlaced copy")
            ),
            Triple(
                setOf("anamorphicvideonotsupported"),
                "Its non-square pixels won't display on %s, so the server converts it.",
                copy("A square-pixel copy")
            ),
            Triple(
                setOf("videorotationnotsupported"),
                "Its rotation won't display on %s, so the server converts it.",
                copy("An upright copy")
            )
        )
        private const val SUBTITLE = "The selected subtitles must be burned in for %s."

        /** Text subtitles are sent alongside the picture, so choosing them, or none, stops the burn-in. */
        const val SUBTITLE_FIX = "Choose text subtitles, such as SRT, or turn them off to avoid it."

        private fun copy(what: String) = "$what would play as it is."

        fun title(device: String = DEVICE): String = "Converting this video for $device"

        /**
         * [subtitleIndex] is the selected subtitle stream (-1 for Off). Reason codes compare case-insensitively.
         * Returns null when no notice applies.
         */
        fun of(
            decision: PlayDecision,
            subtitleIndex: Int,
            device: String = DEVICE,
            tuning: PlaybackTuning = PlaybackTuning()
        ): ConversionNotice? {
            if (decision.method != PlayMethod.Transcode) return null
            val reasons = decision.transcodeReasons.map { it.lowercase() }.toSet()
            val burnedIn = "subtitlecodecnotsupported" in reasons &&
                PlaybackInformation.subtitle(decision.mediaSource, subtitleIndex) == "Burned in"
            // A copied video stream is a remux, so its video reasons did not force encoding. Burning subtitles
            // into the picture always re-encodes it, so a burn-in report wins over a `VideoCodec=copy` URL.
            val copied = PlaybackInformation.method(decision) != "Transcode" || PlaybackInformation.videoCopied(decision)
            val subtitleFix = when (tuning.subtitleBurnIn) {
                SubtitleBurnIn.Always -> "Set subtitle burn-in to Automatic in Playback settings, or turn subtitles off."
                SubtitleBurnIn.Automatic, SubtitleBurnIn.ImageOnly -> SUBTITLE_FIX
            }
            val subtitleReason = if (tuning.subtitleBurnIn == SubtitleBurnIn.Always) {
                "Your subtitle burn-in setting requires conversion for %s."
            } else {
                SUBTITLE
            }
            val subtitle = (subtitleReason to subtitleFix).takeIf { burnedIn }
            val (why, fix) = when {
                copied -> subtitle
                else -> categories.firstOrNull { (codes) -> codes.any(reasons::contains) }?.let { it.second to it.third } ?: subtitle
            } ?: return null
            if (why == categories[1].second &&
                (tuning.hdr == CapabilityOverride.Disable || tuning.dolbyVision == CapabilityOverride.Disable) &&
                !copied
            ) {
                return ConversionNotice(
                    title(device),
                    "HDR or Dolby Vision is disabled in Playback settings.",
                    "Use detected HDR and Dolby Vision support in Playback settings to try original video."
                )
            }
            return ConversionNotice(title(device), why.replace("%s", device), fix)
        }
    }
}
