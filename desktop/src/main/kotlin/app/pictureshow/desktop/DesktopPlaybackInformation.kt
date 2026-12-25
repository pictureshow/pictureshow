/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.*
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import kotlinx.serialization.json.*

/** Only allowlisted mpv properties enter UI state; never URLs, filenames or arbitrary log lines. */
data class DesktopReceivedFormats(
    val videoCodec: String? = null, val width: Int? = null, val height: Int? = null,
    val transfer: String? = null, val primaries: String? = null, val pixelFormat: String? = null,
    val audioCodec: String? = null, val audioChannels: Int? = null, val audioSampleRate: Int? = null,
    val hwdec: String? = null, val output: HdrOutput = HdrOutput.Unknown,
    val audioDecoder: String? = null
)

private fun mpvInfoToken(value: String?): String? = value?.takeIf { it.matches(Regex("[a-zA-Z0-9_.+-]{1,40}")) }

internal fun receivedFormats(get: (String) -> String?, output: HdrOutput): DesktopReceivedFormats {
    fun token(key: String) = mpvInfoToken(get(key))
    return DesktopReceivedFormats(
        token("current-tracks/video/codec"), get("video-params/w")?.toIntOrNull(), get("video-params/h")?.toIntOrNull(),
        token("video-params/gamma"), token("video-params/primaries"), token("video-params/pixelformat"),
        token("current-tracks/audio/codec"), get("audio-params/channel-count")?.toIntOrNull(), get("audio-params/samplerate")?.toIntOrNull(),
        token("hwdec-current"), output, token("current-tracks/audio/decoder")
    )
}

/** Parse current native receipts. Target options, max luminance and potential EDR alone prove nothing. */
internal fun nativeHdrOutput(platform: String, receipt: String?): HdrOutput = runCatching {
    val d = Json.parseToJsonElement(receipt ?: return HdrOutput.Unknown).jsonObject
    fun n(key: String) = d[key]?.jsonPrimitive?.doubleOrNull
    fun b(key: String) = d[key]?.jsonPrimitive?.booleanOrNull
    when (platform) {
        "mac" -> when {
            b("wantsEDR") != true || n("screenMaxEDR") == null -> HdrOutput.Unknown
            n("screenMaxEDR")!! > 1.0 -> HdrOutput.HdrEdR
            n("screenPotentialEDR")?.let { it > 1.0 } == true -> HdrOutput.HdrInactive
            n("screenPotentialEDR") == 1.0 -> HdrOutput.Sdr
            else -> HdrOutput.Unknown
        }
        "windows" -> when {
            n("SetColorSpace1HRESULT") != 0.0 || ((n("CheckColorSpaceSupport")?.toInt() ?: 0) and 1) == 0 -> HdrOutput.Unknown
            n("outputColorSpace") == 12.0 -> HdrOutput.HdrScRgb // DXGI_COLOR_SPACE_RGB_FULL_G2084_NONE_P2020
            n("outputColorSpace") == 0.0 -> HdrOutput.Sdr
            else -> HdrOutput.Unknown
        }
        else -> HdrOutput.Unknown
    }
}.getOrDefault(HdrOutput.Unknown)

internal data class PlaybackInfoSection(
    val title: String, val lines: List<String> = emptyList(),
    val fields: List<Pair<String, String>> = emptyList(), val note: String? = null
)

internal fun playbackInfoSections(p: DesktopPlaybackState, qualityMbps: Int?): List<PlaybackInfoSection> {
    val source = p.decision.mediaSource
    val video = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
    val audio = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Audio && it.index == p.audioIndex }
    val f = p.received
    // Not shown: core tells the devices apart by it.
    val explanation = PlaybackInformation.explanation(p.decision, p.subtitleIndex, "this computer", qualityMbps, PlaybackInformation.codec(video?.codec))
    fun channels(n: Int?) = n?.takeIf { it > 0 }?.let { trn(it, "{n} channel", "{n} channels") } ?: tr("Not reported")
    fun sampleRate(n: Int?) = n?.takeIf { it > 0 }?.let { tr("{n} Hz", "n" to it) } ?: tr("Not reported")
    return buildList {
        add(PlaybackInfoSection(explanation.method, listOf(explanation.summary) + explanation.remedies))
        if (p.decision.method == PlayMethod.Transcode) add(PlaybackInfoSection(explanation.heading ?: tr("Why the server converts"), PlaybackInformation.reasons(p.decision, qualityMbps)))
        add(PlaybackInfoSection(tr("Display output"), listOf(PlaybackFormatInformation.display(f.transfer, f.output)),
            note = tr("Reported by the operating system and mpv, not measured from the screen.")))
        add(PlaybackInfoSection(tr("Source · server metadata"), fields = listOf(
            tr("Container") to PlaybackInformation.codec(source.container),
            tr("Total bitrate") to PlaybackInformation.bitrate(source.bitrate),
            tr("Video") to "${PlaybackInformation.codec(video?.codec)} · ${PlaybackInformation.resolution(video?.width, video?.height)}",
            tr("Source range") to PlaybackFormatInformation.range(video?.videoRangeType, video?.dvProfile),
            tr("Video bitrate") to PlaybackInformation.bitrate(video?.bitRate),
            // For translators: the video codec profile, such as High or Main 10.
            tr("Profile") to PlaybackFormatInformation.profile(video?.profile),
            tr("Audio") to if (p.audioIndex < 0) tr("Off") else "${PlaybackInformation.codec(audio?.codec)} · ${channels(audio?.channels)} · ${PlaybackInformation.bitrate(audio?.bitRate)}",
            tr("Subtitles") to PlaybackInformation.subtitle(source, p.subtitleIndex)
        ), note = if (p.decision.method == PlayMethod.DirectPlay) null else
            tr("Server metadata may describe the converted stream. Received formats below come from mpv.")))
        add(PlaybackInfoSection(tr("Received by this computer"), fields = listOf(
            tr("Video") to "${PlaybackInformation.codec(f.videoCodec)} · ${PlaybackInformation.resolution(f.width, f.height)}",
            // For translators: dynamic range of the video, such as SDR or HDR.
            tr("Range") to PlaybackFormatInformation.transfer(f.transfer),
            // For translators: color primaries of the video, such as BT.709 or BT.2020.
            tr("Primaries") to PlaybackInformation.codec(f.primaries),
            tr("Frame format") to (mpvInfoToken(f.pixelFormat) ?: tr("Not reported")),
            tr("Audio") to if (p.audioIndex < 0) tr("Off") else "${PlaybackInformation.codec(f.audioCodec)} · ${channels(f.audioChannels)} · ${sampleRate(f.audioSampleRate)}",
            tr("Video decoder") to PlaybackFormatInformation.decoder(f.hwdec),
            tr("Audio decoder") to if (p.audioIndex < 0) tr("Off") else mpvInfoToken(f.audioDecoder)?.let { "mpv · $it" } ?: tr("Not reported")
        )))
    }
}

internal fun waylandHdrOutput(hdr: Boolean, liveReceipt: String): HdrOutput =
    if (hdr && liveReceipt.lineSequence().any { it.startsWith("image_description=ready;") } && !liveReceipt.contains("image_description=FAILED")) HdrOutput.WaylandPq else HdrOutput.Unknown
