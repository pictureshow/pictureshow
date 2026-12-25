/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.decimal
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import io.ktor.http.Url

/** Portable wording: no server URLs, raw reason strings, or guessed output codecs reach the panel. */
object PlaybackInformation {
    fun method(decision: PlayDecision): String = when {
        // For translators: the server sends the file as it is.
        decision.method == PlayMethod.DirectPlay -> tr("Direct play")
        // For translators: the server repackages the file without converting it. "Remux" is the technical word for that.
        !converts(decision) -> tr("Direct stream (remux)")
        // For translators: a noun, the way the server plays this: it converts the file while it plays.
        else -> tr("Transcode")
    }

    /** The server encodes the picture or the sound again, rather than sending or repackaging them. */
    internal fun converts(decision: PlayDecision): Boolean = decision.method == PlayMethod.Transcode &&
        !(parameter(decision, "VideoCodec") == "copy" && parameter(decision, "AudioCodec") == "copy")

    private fun subtitleStream(source: MediaSourceInfo, index: Int): MediaStream? =
        if (index < 0) null else source.mediaStreams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == index }

    internal fun burnedIn(source: MediaSourceInfo, index: Int): Boolean =
        subtitleStream(source, index)?.deliveryMethod == SubtitleDeliveryMethod.Encode

    fun subtitle(source: MediaSourceInfo, index: Int): String {
        if (index < 0) return trIn("subtitles", "Off")
        val stream = subtitleStream(source, index) ?: return tr("Not reported")
        return when {
            // For translators: subtitles the server draws into the picture.
            stream.deliveryMethod == SubtitleDeliveryMethod.Encode -> tr("Burned in")
            // For translators: a subtitle or sound track in a file of its own beside the video.
            stream.isExternal || stream.deliveryMethod == SubtitleDeliveryMethod.External -> tr("External")
            // For translators: subtitles inside the video file.
            else -> tr("Embedded")
        }
    }

    fun bitrate(bits: Int?): String {
        if (bits == null || bits <= 0) return tr("Not reported")
        if (bits < 1_000) return tr("<1 kbps")
        if (bits < 1_000_000) return tr("{n} kbps", "n" to bits / 1_000)
        val hundredths = (bits.toLong() + 5_000) / 10_000
        // ".48" or ",48": only the point follows the language.
        return tr("{n} Mbps", "n" to "${hundredths / 100}${decimal(hundredths % 100 / 100.0, 2, fixed = true).drop(1)}")
    }

    fun resolution(width: Int?, height: Int?): String =
        if (width != null && height != null && width > 0 && height > 0) "$width × $height" else tr("Not reported")

    fun codec(value: String?): String = codecName(value) ?: tr("Not reported")

    private fun codecName(value: String?): String? = value?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,32}")) }?.uppercase()

    /** URL bitrate parameters are ceilings, not output measurements. Only unchanged source bytes establish a rate. */
    fun streamBitrate(decision: PlayDecision?): Int? {
        if (decision == null) return null
        val sourceRate = decision.mediaSource.bitrate?.takeIf { it > 0 }
        if (decision.method != PlayMethod.Transcode) return sourceRate
        if (!videoCopied(decision)) return null
        // Remux can omit unselected audio tracks. Copied video alone is a safe lower bound; file total and encoder ceilings are not.
        return decision.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }?.bitRate?.takeIf { it > 0 }
    }

    data class ReceivedVideo(val width: Int? = null, val height: Int? = null, val codec: String? = null)

    /** Observations only: dimensions and codecs do not prove which display/decoder/server setting caused conversion. */
    fun observations(
        decision: PlayDecision,
        received: ReceivedVideo,
        device: String = ConversionNotice.DEVICE,
        receiverAudio: Boolean = false
    ): List<String> = buildList {
        val source = decision.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
        val codes = decision.transcodeReasons.map { it.lowercase() }.toSet()
        if (source?.width != null &&
            source.height != null &&
            source.width > 0 &&
            source.height > 0 &&
            received.width != null &&
            received.height != null &&
            received.width > 0 &&
            received.height > 0 &&
            (source.width != received.width || source.height != received.height) &&
            "videoresolutionnotsupported" !in codes
        ) {
            add(
                tr(
                    "Scaled from {before} to {after} during playback. The server did not report a resolution reason.",
                    "before" to "${source.width}×${source.height}",
                    "after" to "${received.width}×${received.height}"
                )
            )
        }
        val before = codecName(source?.codec)
        val after = codecName(received.codec)
        fun canonical(value: String) = when (value) {
            "AVC", "AVC1" -> "H264"
            "H265", "HVC1", "HEV1" -> "HEVC"
            else -> value
        }
        if (before != null &&
            after != null &&
            canonical(before) != canonical(after) &&
            codes.none {
                it in
                    setOf(
                        "videocodecnotsupported",
                        "videoprofilenotsupported",
                        "videolevelnotsupported",
                        "videobitdepthnotsupported",
                        "videocodectagnotsupported"
                    )
            }
        ) {
            add(
                tr(
                    "Video changed from {before} to {after} during playback. The server did not report a codec reason.",
                    "before" to before,
                    "after" to after
                )
            )
        }
        if (decision.method == PlayMethod.DirectPlay) {
            val by = "device" to deviceBy(device)
            add(
                if (receiverAudio) {
                    // For translators: "receiver" is the amplifier a TV sends its sound to.
                    tr("Video decoded by {device}. Audio sent to your receiver for decoding.", by)
                } else {
                    tr("Decoded by {device}.", by)
                }
            )
        }
    }

    fun reasons(
        decision: PlayDecision,
        qualityMbps: Int? = null,
        tuning: PlaybackTuning = PlaybackTuning(),
        activeBitrate: Int? = null,
        audioIndex: Int? = null,
        /** False leaves out the viewer's own quality limit, for a page that has said it already. */
        withQualityLimit: Boolean = true
    ): List<String> {
        if (decision.method != PlayMethod.Transcode) return emptyList()
        val video = decision.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
        val audio = decision.mediaSource.mediaStreams.firstOrNull {
            it.type == MediaStreamType.Audio && it.index == (audioIndex ?: decision.mediaSource.defaultAudioStreamIndex)
        }
        val videoName = codecName(video?.codec)?.let { name ->
            val profile = video?.profile?.takeIf { it.matches(Regex("[A-Za-z0-9 ._-]{1,40}")) }
            if (profile == null) name else "$name $profile"
        }
        if (decision.transcodeReasons.isEmpty()) return listOf(tr("The server did not report why it is converting this stream."))
        return decision.transcodeReasons
            .filter { withQualityLimit || qualityLimit(it.lowercase(), qualityMbps, activeBitrate) == null }
            .map { reason(it, qualityMbps, tuning, activeBitrate, videoName, codecName(audio?.codec)) }
            .distinct()
    }

    /** Keep unknown future codes honest, and never echo a raw server-supplied value. */
    fun reason(
        code: String,
        qualityMbps: Int? = null,
        tuning: PlaybackTuning = PlaybackTuning(),
        activeBitrate: Int? = null,
        videoCodec: String? = null,
        audioCodec: String? = null
    ): String {
        val normalized = code.lowercase()
        if (normalized == "videocodecnotsupported" && videoCodec != null) {
            return tr(
                "This device cannot decode {codec}. The server converts the video. Try a version with a supported video codec.",
                "codec" to videoCodec
            )
        }
        if (normalized == "audiocodecnotsupported" && audioCodec != null) {
            return tr(
                "This device cannot decode {codec}. The server converts the audio. Choose a compatible audio track if available.",
                "codec" to audioCodec
            )
        }
        if (videoCodec != null) {
            when (normalized) {
                "videoprofilenotsupported" ->
                    return tr(
                        "This device does not support the {codec} codec profile. The server converts the video.",
                        "codec" to videoCodec
                    )
                "videolevelnotsupported" ->
                    return tr(
                        "{codec} exceeds the decoder's supported codec level. The server converts the video.",
                        "codec" to videoCodec
                    )
                "videocodectagnotsupported" ->
                    return tr(
                        "This device does not recognize the {codec} codec tag. The server makes a compatible stream.",
                        "codec" to videoCodec
                    )
                "videobitdepthnotsupported" ->
                    return tr(
                        "This device cannot decode {codec} at this bit depth. The server converts the video.",
                        "codec" to videoCodec
                    )
            }
        }
        if (normalized == "audioprofilenotsupported" && audioCodec != null) {
            return tr(
                "This device does not support the {codec} codec profile. The server converts the audio. " +
                    "Choose another audio track if available.",
                "codec" to audioCodec
            )
        }
        if (normalized == "subtitlecodecnotsupported" && tuning.subtitleBurnIn == SubtitleBurnIn.Always) {
            return tr("Your subtitle burn-in setting requires conversion of the video.")
        }
        if (normalized == "videorangetypenotsupported" &&
            (tuning.hdr == CapabilityOverride.Disable || tuning.dolbyVision == CapabilityOverride.Disable)
        ) {
            return tr("HDR or Dolby Vision is disabled in Playback settings. The server converts the video.")
        }
        qualityLimit(normalized, qualityMbps, activeBitrate)?.let { return it }
        return when (normalized) {
            "containernotsupported" ->
                tr("This device cannot open the file's container. The server repackages the stream into a compatible container.")
            "videocodecnotsupported" ->
                tr("This device cannot decode this video format. The server converts the video.")
            "audiocodecnotsupported" ->
                tr("This device cannot decode this audio format. The server converts the audio.")
            "subtitlecodecnotsupported" ->
                tr("This device cannot display this subtitle format. The server converts the subtitles or burns them into the video.")
            "audioisexternal" -> tr("The audio is in a separate file. The server combines it with the video.")
            "secondaryaudionotsupported" ->
                tr("This device cannot play the selected secondary audio directly. The server converts the audio.")
            "streamcountexceedslimit" ->
                tr("The file contains more streams than this device supports. The server selects compatible streams.")
            "videoprofilenotsupported" -> tr("This device does not support the video's codec profile. The server converts the video.")
            "videorangetypenotsupported" ->
                tr("This device does not support this video's HDR or color range. The server converts the video.")
            "videocodectagnotsupported" -> tr("This device does not recognize the video's codec tag. The server makes a compatible stream.")
            "videolevelnotsupported" -> tr("This video exceeds the decoder's supported codec level. The server converts the video.")
            "videoresolutionnotsupported" -> tr("This video's resolution exceeds this device's limit. The server reduces the resolution.")
            "videobitdepthnotsupported" -> tr("This device cannot decode the video's bit depth. The server converts the video.")
            "videoframeratenotsupported" -> tr("This video's frame rate exceeds this device's limit. The server reduces the frame rate.")
            "videorotationnotsupported" -> tr("This device cannot apply the video's rotation. The server rotates the video.")
            "refframesnotsupported" ->
                tr("This video needs more reference frames than the decoder supports. The server converts the video.")
            "anamorphicvideonotsupported" ->
                tr("This device cannot display the video's non-square pixels correctly. The server converts the video.")
            "interlacedvideonotsupported" -> tr("This device cannot display this interlaced video directly. The server deinterlaces it.")
            "audiochannelsnotsupported" ->
                tr("The selected audio has more channels than the current output supports. The server converts the audio.")
            "audioprofilenotsupported" ->
                tr("This device does not support the audio's codec profile. The server converts the audio.")
            "audiosampleratenotsupported" -> tr("This device does not support the audio's sample rate. The server converts the audio.")
            "audiobitdepthnotsupported" -> tr("This device does not support the audio's bit depth. The server converts the audio.")
            "containerbitrateexceedslimit", "videobitratenotsupported" ->
                tr("This stream exceeds a device or server bitrate limit. The server lowers its bitrate.")
            "audiobitratenotsupported" ->
                tr("The audio exceeds a supported bitrate limit. The server lowers its bitrate.")
            "unknownvideostreaminfo" ->
                tr("The server could not identify the video's properties.")
            "unknownaudiostreaminfo" ->
                tr("The server could not identify the audio's properties.")
            // Jellyfin 12 sends this whenever no direct-play profile matched, not only after a failure.
            "directplayerror" -> tr("This device can't play the file as it is, so the server provides a stream it can play.")
            else -> tr("The server reported an additional conversion requirement that this client does not recognize.")
        }
    }

    /** The viewer's own limit behind a bitrate reason: this viewing's, else the one in Settings. */
    private fun qualityLimit(code: String, qualityMbps: Int?, activeBitrate: Int?): String? = when {
        code != "containerbitrateexceedslimit" && code != "videobitratenotsupported" -> null
        activeBitrate != null && activeBitrate > 0 ->
            tr("Quality is capped at {rate} for this viewing. The server lowers the bitrate.", "rate" to bitrate(activeBitrate))
        qualityMbps != null && qualityMbps > 0 ->
            tr("Quality is capped at {n} Mbps in Settings. The server lowers the bitrate.", "n" to qualityMbps)
        else -> null
    }

    /** PLAY-26: what Playback info leads with. [remedies] are shared; a platform adds its own for a video limit. */
    /** [method] and [heading] follow [kind], so a Transcode that only repackages reads as a direct stream. */
    data class Explanation(val kind: String, val method: String, val heading: String?, val summary: String, val remedies: List<String>)

    /** What the device can't play, by the reason that says so; the text beside it names the format itself, where one is known. */
    private class VideoLimit(val codes: Set<String>, val summary: (Pair<String, String>, String?) -> String)

    private val videoLimits: List<VideoLimit> = listOf(
        VideoLimit(setOf("videocodecnotsupported")) { device, format ->
            if (format == null) {
                tr("The server is converting this video because {device} can't play its video format.", device)
            } else {
                tr(
                    "The server is converting this video because {device} can't play its video format ({format}).",
                    device,
                    "format" to format
                )
            }
        },
        VideoLimit(setOf("videorangetypenotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its HDR format.", device)
        },
        VideoLimit(
            setOf("videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported")
        ) { device, _ ->
            tr("The server is converting this video because {device} can't play its video encoding.", device)
        },
        VideoLimit(setOf("videoresolutionnotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its resolution.", device)
        },
        VideoLimit(setOf("videoframeratenotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its frame rate.", device)
        },
        VideoLimit(setOf("interlacedvideonotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its interlaced video.", device)
        },
        VideoLimit(setOf("anamorphicvideonotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its non-square pixels.", device)
        },
        VideoLimit(setOf("videorotationnotsupported")) { device, _ ->
            tr("The server is converting this video because {device} can't play its rotation.", device)
        }
    )
    private val bitrateCodes = setOf("containerbitrateexceedslimit", "videobitratenotsupported", "audiobitratenotsupported")
    private val audioFormatCodes = setOf(
        "audiocodecnotsupported",
        "audioprofilenotsupported",
        "audiosampleratenotsupported",
        "audiobitdepthnotsupported",
        "secondaryaudionotsupported"
    )

    /**
     * Reasons that only change the package. The server re-encodes a stream only when a reason says that stream must
     * change; Jellyfin 12 sends DirectPlayError alone for a file no direct-play profile matched, with both streams copied.
     */
    private val repackageCodes = setOf("directplayerror", "containernotsupported", "videocodectagnotsupported")

    fun explanation(
        decision: PlayDecision,
        subtitleIndex: Int,
        device: String = ConversionNotice.DEVICE,
        qualityMbps: Int? = null,
        videoFormat: String? = null
    ): Explanation {
        val codes = decision.transcodeReasons.map { it.lowercase() }.toSet()
        val video = videoLimits.firstOrNull { it.codes.any(codes::contains) }
        val kind = when {
            decision.method == PlayMethod.DirectPlay -> "direct"
            !converts(decision) -> "remux"
            !videoCopied(decision) && video != null -> "video"
            // Burning subtitles in always re-encodes the picture, and Jellyfin often reports it without
            // SubtitleCodecNotSupported (an image subtitle on the web), so the delivery method alone decides.
            burnedIn(decision.mediaSource, subtitleIndex) -> "burn-in"
            codes.any(bitrateCodes::contains) -> "bitrate"
            codes.any(audioFormatCodes::contains) -> "audio"
            "audiochannelsnotsupported" in codes -> "audio-channels"
            codes.isNotEmpty() && codes.all(repackageCodes::contains) -> "remux"
            else -> "unexplained"
        }
        val doing = "device" to deviceDoing(device)
        val on = "device" to deviceFor(device)
        val summary = when (kind) {
            "direct" -> tr("{device} is playing the file directly, with no conversion.", doing).replaceFirstChar { it.uppercase() }
            "remux" -> tr("The server is repackaging this video for {device} without converting it, so the quality is unchanged.", on)
            "video" -> requireNotNull(video).summary(doing, videoFormat)
            "burn-in" -> tr("The server is converting this video to burn the selected subtitles into the picture.")
            "bitrate" -> if (qualityMbps != null && qualityMbps > 0) {
                tr("The server is converting this video to keep it under your {n} Mbps quality limit.", "n" to qualityMbps)
            } else {
                tr("The server is converting this video to keep it under a bitrate limit.")
            }
            "audio" -> tr("The server is converting this video's sound into a format {device} can play.", doing)
            "audio-channels" -> when (val channels = parameter(decision, "TranscodingMaxAudioChannels")) {
                "1" -> tr("The server is mixing this video's sound down to mono for {device}, and nothing needs fixing.", on)
                "2" -> tr("The server is mixing this video's sound down to stereo for {device}, and nothing needs fixing.", on)
                "6", "8" -> tr(
                    "The server is mixing this video's sound down to {layout} for {device}, and nothing needs fixing.",
                    "layout" to if (channels == "6") "5.1" else "7.1",
                    on
                )
                else -> tr("The server is mixing this video's sound down to fewer channels for {device}, and nothing needs fixing.", on)
            }
            else -> tr("The server is converting this video and did not say why.")
        }
        val audioTracks = playableOtherAudioTracks(decision)
        val remedies = when (kind) {
            "burn-in" -> listOf(tr("Turn subtitles off, or choose a text subtitle track, so they don't need to be burned in."))
            "bitrate" -> listOf(tr("Raise the limit under Settings › Playback › Quality to play the original."))
            // A remedy that names another track needs one that plays without conversion.
            "audio" -> if (audioTracks >= 1) {
                listOf(
                    // For translators: "Audio" is the button in the player that lists the sound tracks.
                    tr("Choose another audio track in Audio; one that {device} can play needs no conversion.", doing)
                )
            } else {
                emptyList()
            }
            else -> emptyList()
        }
        val (shownMethod, heading) = when {
            kind == "direct" -> tr("Direct play") to null
            kind == "remux" -> tr("Direct stream (repackaged)") to tr("Why the server repackages")
            else -> tr("Transcode") to tr("Why the server converts")
        }
        return Explanation(kind, shownMethod, heading, summary, remedies)
    }

    /**
     * How many of the source's other audio tracks the server would copy as they are. The transcoding URL names the
     * formats its stream carries (`AudioCodec`) and the track being converted (`AudioStreamIndex`); a track in another
     * format is converted too, so advice to switch tracks needs one in a carried format. No list, no advice.
     */
    fun playableOtherAudioTracks(decision: PlayDecision): Int {
        fun name(codec: String?) = codec.orEmpty().trim().lowercase().let { if (it == "dca") "dts" else it }
        val carried = parameter(decision, "AudioCodec").orEmpty().split(',').map(::name)
            .filter { it.isNotEmpty() && it != "copy" }.toSet()
        val selected = parameter(decision, "AudioStreamIndex")?.toIntOrNull()
        return decision.mediaSource.mediaStreams.count {
            it.type == MediaStreamType.Audio && it.index != selected && name(it.codec) in carried
        }
    }

    /** An explicit `VideoCodec=copy` means the server repackages the video without re-encoding it. */
    internal fun videoCopied(decision: PlayDecision): Boolean = parameter(decision, "VideoCodec") == "copy"

    private fun parameter(decision: PlayDecision, name: String): String? = runCatching {
        Url(decision.url).parameters.entries().firstOrNull { it.key.equals(name, true) }?.value?.singleOrNull()?.lowercase()
    }.getOrNull()
}

/** A viewing starts at normal speed; media time and countdown wall time are never rescaled. */
object PlaybackSpeeds {
    val choices = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    val ENCODED_AUDIO: String
        get() = tr(
            "Speed is limited to 1× while audio passthrough or encoded offload is active. Turn off " +
                "“Let a receiver decode the sound” in Settings and reopen playback to use other speeds."
        )
    val TRANSCODE: String get() = tr("Faster speeds may buffer while the server converts.")
    fun label(speed: Float): String = "${decimal(speed.toString().toDouble(), 8)}×"
    fun allowed(speed: Float, encodedAudio: Boolean): Boolean = speed in choices && (!encodedAudio || speed == 1f)
}
