/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.tr
import app.pictureshow.core.trIn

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
        /** The default device noun; each platform passes its own in English ("this TV", "this phone"), as a name and not as text. */
        const val DEVICE = "this device" // Not shown: deviceOn and its neighbours say it.

        /** The reason codes of one limit, why it converts on a device, and the copy that wouldn't. */
        private class Limit(val codes: Set<String>, val reason: (String) -> String, val fix: () -> String)

        private val range = Limit(
            setOf("videorangetypenotsupported"),
            { tr("Its HDR format won't play on {device}, so the server converts it.", "device" to deviceOn(it)) },
            { tr("An SDR copy would play as it is.") }
        )

        /**
         * Ordered by how useful fixing it is: the first category is what lets the video play directly. Nothing on the
         * device fixes a video limit, so the reason says the server converts it and the fix names a copy that needs none: every
         * platform this app runs on decodes 8-bit SDR H.264 at 1080p.
         */
        private val limits: List<Limit> = listOf(
            Limit(
                setOf("videocodecnotsupported"),
                // For translators: "Its" is the video's, in all of these.
                { tr("Its video format won't play on {device}, so the server converts it.", "device" to deviceOn(it)) },
                // For translators: a copy of the video on the server that this device could play without converting.
                { tr("A 1080p H.264 copy would play as it is.") }
            ),
            range,
            Limit(
                setOf("videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported"),
                { tr("Its encoding is too demanding for {device}, so the server converts it.", "device" to deviceFor(it)) },
                { tr("An 8-bit 1080p H.264 copy would play as it is.") }
            ),
            Limit(
                setOf("videoresolutionnotsupported"),
                { tr("Its resolution is too high for {device}, so the server converts it.", "device" to deviceFor(it)) },
                { tr("A 1080p copy would play as it is.") }
            ),
            Limit(
                setOf("videoframeratenotsupported"),
                { tr("Its frame rate is too high for {device}, so the server converts it.", "device" to deviceFor(it)) },
                { tr("A 30 fps copy would play as it is.") }
            ),
            Limit(
                setOf("interlacedvideonotsupported"),
                { tr("Its interlaced video won't play on {device}, so the server converts it.", "device" to deviceOn(it)) },
                { tr("A deinterlaced copy would play as it is.") }
            ),
            Limit(
                setOf("anamorphicvideonotsupported"),
                { tr("Its non-square pixels won't display on {device}, so the server converts it.", "device" to deviceOn(it)) },
                { tr("A square-pixel copy would play as it is.") }
            ),
            Limit(
                setOf("videorotationnotsupported"),
                { tr("Its rotation won't display on {device}, so the server converts it.", "device" to deviceOn(it)) },
                { tr("An upright copy would play as it is.") }
            )
        )

        /** Text subtitles are sent alongside the picture, so choosing them, or none, stops the burn-in. */
        val SUBTITLE_FIX: String get() = tr("Choose text subtitles, such as SRT, or turn them off to avoid it.")

        fun title(device: String = DEVICE): String = tr("Converting this video for {device}", "device" to deviceFor(device))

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
                PlaybackInformation.burnedIn(decision.mediaSource, subtitleIndex)
            // A copied video stream is a remux, so its video reasons did not force encoding. Burning subtitles
            // into the picture always re-encodes it, so a burn-in report wins over a `VideoCodec=copy` URL.
            val copied = !PlaybackInformation.converts(decision) || PlaybackInformation.videoCopied(decision)
            val limit = if (copied) null else limits.firstOrNull { it.codes.any(reasons::contains) }
            if (limit === range && (tuning.hdr == CapabilityOverride.Disable || tuning.dolbyVision == CapabilityOverride.Disable)) {
                return ConversionNotice(
                    title(device),
                    tr("HDR or Dolby Vision is disabled in Playback settings."),
                    tr("Use detected HDR and Dolby Vision support in Playback settings to try original video.")
                )
            }
            return when {
                limit != null -> ConversionNotice(title(device), limit.reason(device), limit.fix())
                !burnedIn -> null
                tuning.subtitleBurnIn == SubtitleBurnIn.Always -> ConversionNotice(
                    title(device),
                    tr("Your subtitle burn-in setting requires conversion for {device}.", "device" to deviceFor(device)),
                    tr("Set “Draw subtitles into the video” to Automatic in Settings, or turn subtitles off.")
                )
                else -> ConversionNotice(
                    title(device),
                    tr("The selected subtitles must be burned in for {device}.", "device" to deviceFor(device)),
                    SUBTITLE_FIX
                )
            }
        }
    }
}

// The sentences about a device take its noun as each platform passes it, in English ("this TV"). Many languages bend that
// noun, so each place it can stand in has its own word, and the context shows the translator the place.

/** "won't play on this TV". */
fun deviceOn(device: String): String = when (device) {
    "this TV" -> trIn("won't play on …", "this TV")
    "this phone" -> trIn("won't play on …", "this phone")
    "this tablet" -> trIn("won't play on …", "this tablet")
    "this computer" -> trIn("won't play on …", "this computer")
    "this device" -> trIn("won't play on …", "this device")
    else -> device
}

/** "too high for this TV", "converting this video for this TV". */
fun deviceFor(device: String): String = when (device) {
    "this TV" -> trIn("too high for …", "this TV")
    "this phone" -> trIn("too high for …", "this phone")
    "this tablet" -> trIn("too high for …", "this tablet")
    "this computer" -> trIn("too high for …", "this computer")
    "this device" -> trIn("too high for …", "this device")
    else -> device
}

/** "this TV can't play it". */
fun deviceDoing(device: String): String = when (device) {
    "this TV" -> trIn("… can't play it", "this TV")
    "this phone" -> trIn("… can't play it", "this phone")
    "this tablet" -> trIn("… can't play it", "this tablet")
    "this computer" -> trIn("… can't play it", "this computer")
    "this device" -> trIn("… can't play it", "this device")
    else -> device
}

/** "decoded by this TV". */
fun deviceBy(device: String): String = when (device) {
    "this TV" -> trIn("decoded by …", "this TV")
    "this phone" -> trIn("decoded by …", "this phone")
    "this tablet" -> trIn("decoded by …", "this tablet")
    "this computer" -> trIn("decoded by …", "this computer")
    "this device" -> trIn("decoded by …", "this device")
    else -> device
}
