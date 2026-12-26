/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.music

import app.pictureshow.core.playback.AudioCodec
import app.pictureshow.core.playback.DeviceProfile
import app.pictureshow.core.playback.DirectPlayProfile
import app.pictureshow.core.playback.DlnaProfileType
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamProtocol
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.TranscodingProfile
import app.pictureshow.core.tr
import kotlinx.serialization.Serializable

/** "auto", "original", "256", "128". Anything else is treated as Auto. */
const val MUSIC_QUALITY_AUTO = "auto"
val MUSIC_QUALITIES = listOf(MUSIC_QUALITY_AUTO, "original", "256", "128")

private const val UNCAPPED = 320_000_000

/** Auto on a metered network asks for 256 kbps, and only a file above that converts. Everything else is what was picked. */
fun musicBitrateCeiling(quality: String, metered: Boolean): Int = when (quality) {
    "original" -> UNCAPPED
    "256" -> 256_000
    "128" -> 128_000
    else -> if (metered) 256_000 else UNCAPPED
}

private val lossless = setOf("flac", "alac", "ape", "wavpack", "tak", "truehd", "mlp")

fun audioCodecIsLossless(codec: String?): Boolean {
    val name = codec?.lowercase() ?: return false
    return name in lossless || name.startsWith("pcm_")
}

/** Containers a music file arrives in, and the codecs Media3 reads from each. A profile lists only those this device decodes. */
private val MUSIC_CONTAINERS: List<Pair<String, Set<AudioCodec>>> = listOf(
    "flac" to setOf(AudioCodec.FLAC),
    "mp3" to setOf(AudioCodec.MP3),
    "aac" to setOf(AudioCodec.AAC),
    "m4a,m4b,mp4,mov" to setOf(AudioCodec.AAC, AudioCodec.ALAC, AudioCodec.FLAC, AudioCodec.MP3, AudioCodec.OPUS),
    "ogg,oga" to setOf(AudioCodec.VORBIS, AudioCodec.OPUS, AudioCodec.FLAC),
    "opus" to setOf(AudioCodec.OPUS),
    "webm,webma" to setOf(AudioCodec.OPUS, AudioCodec.VORBIS),
    "wav" to setOf(AudioCodec.PCM),
    "mka,mkv" to setOf(AudioCodec.AAC, AudioCodec.ALAC, AudioCodec.FLAC, AudioCodec.MP3, AudioCodec.OPUS, AudioCodec.VORBIS, AudioCodec.PCM)
)

// Not shown: for the server.
private const val MUSIC_PROFILE = "Pictureshow music"

/**
 * The server converts only what this device can't decode, or what's above [ceiling]. Conversion is one audio stream in
 * HLS, so it seeks, and no profile here names a video codec, so it can't encode video (MUS-06).
 */
fun musicDeviceProfile(decoders: Set<AudioCodec>, ceiling: Int, name: String = MUSIC_PROFILE): DeviceProfile {
    val direct = MUSIC_CONTAINERS.mapNotNull { (containers, supported) ->
        val codecs = AudioCodec.entries.filter { it in supported && it in decoders }
        if (codecs.isEmpty()) {
            null
        } else {
            DirectPlayProfile(containers, codecs.flatMap { it.serverNames }.joinToString(","), type = DlnaProfileType.Audio)
        }
    }
    val conversion = if (AudioCodec.AAC in decoders) {
        listOf(
            TranscodingProfile(
                container = "ts",
                type = DlnaProfileType.Audio,
                videoCodec = "",
                audioCodec = "aac",
                protocol = MediaStreamProtocol.Hls,
                maxAudioChannels = "2",
                breakOnNonKeyFrames = true
            )
        )
    } else {
        emptyList()
    }
    return DeviceProfile(
        name = name,
        maxStreamingBitrate = ceiling,
        maxStaticBitrate = ceiling,
        musicStreamingTranscodingBitrate = ceiling.coerceAtMost(256_000),
        maxStaticMusicBitrate = ceiling,
        directPlayProfiles = direct,
        transcodingProfiles = conversion
    )
}

@Serializable
data class MusicOutput(
    val label: String,
    val lossless: Boolean,
    val converted: Boolean,
    /** Why the server converted, for the notice owed by the conversion rule; null when it didn't. */
    val reason: String? = null,
    /** [label] without the word lossless, for a screen that shows [lossless] its own way. */
    val name: String = label
)

private fun audioStream(source: MediaSourceInfo): MediaStream? = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Audio }

/**
 * What the listener is really getting. Lossless is claimed only for a lossless source played as it is over a route that
 * carries it: Bluetooth and Cast re-encode, so they never get the word (MUS-06). Route is "device", "wired", "usb",
 * "bluetooth", "cast" or "remote".
 */
fun musicOutputFacts(
    source: MediaSourceInfo,
    method: PlayMethod,
    route: String,
    ceiling: Int,
    reasons: List<String> = emptyList()
): MusicOutput {
    val stream = audioStream(source)
    val codec = stream?.codec?.uppercase().orEmpty().ifBlank { source.container?.uppercase().orEmpty() }
    val converted = method == PlayMethod.Transcode
    val lossyRoute = route in setOf("bluetooth", "cast", "remote")
    val sourceLossless = audioCodecIsLossless(stream?.codec)
    val lossless = !converted && sourceLossless && !lossyRoute
    val rate = ceiling.coerceAtMost(256_000) / 1000
    // For translators: stands where a format's name would (FLAC, AAC) when nobody knows it.
    val format = codec.ifBlank { tr("Original file") }
    val label = when {
        converted -> tr("Converted to AAC, up to {n} kbps (lossy)", "n" to rate)
        lossless -> tr("{format} (lossless)", "format" to format)
        sourceLossless && route == "bluetooth" -> tr("{format} sent over Bluetooth (lossy)", "format" to format)
        sourceLossless -> tr("{format} sent to another device", "format" to format)
        // For translators: {format} is the file as it is, not converted: "AAC (original)".
        else -> tr("{format} (original)", "format" to format)
    }
    val reason = if (!converted) {
        null
    } else if (reasons.any { "Bitrate" in it }) {
        tr("It's above the Music quality you picked. Change Music quality in Settings to hear the original.")
    } else {
        // The next step is a copy the device plays as it is. A shape it can't take (channels, rate, depth) names the
        // shape; otherwise nothing here decodes the format, and FLAC keeps a lossless source lossless while AAC, the
        // format the server converts to, always plays.
        // For translators: stands where a format's name would: "This device can't decode this file".
        val name = "format" to codec.ifBlank { tr("this file") }
        when {
            "AudioChannelsNotSupported" in reasons -> tr(
                "This device can't play {format} at its channel count, so the server converts it. " +
                    "It still plays, and a stereo copy on the server plays directly.",
                name
            )
            "AudioSampleRateNotSupported" in reasons -> tr(
                "This device can't play {format} at its sample rate, so the server converts it. " +
                    "It still plays, and a 48 kHz copy on the server plays directly.",
                name
            )
            "AudioBitDepthNotSupported" in reasons -> tr(
                "This device can't play {format} at its bit depth, so the server converts it. " +
                    "It still plays, and a 16-bit copy on the server plays directly.",
                name
            )
            sourceLossless && stream?.codec?.lowercase() != "flac" -> tr(
                "This device can't decode {format}, so the server converts it. " +
                    "It still plays, and a FLAC copy on the server plays directly.",
                name
            )
            else -> tr(
                "This device can't decode {format}, so the server converts it. " +
                    "It still plays, and an AAC copy on the server plays directly.",
                name
            )
        }
    }
    return MusicOutput(label, lossless, converted, reason, if (lossless) format else label)
}
