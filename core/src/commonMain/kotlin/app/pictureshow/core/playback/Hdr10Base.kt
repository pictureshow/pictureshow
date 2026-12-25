/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * PLAY-68: an HDR10 film that also carries a Dolby Vision layer outside Dolby's own rules. The server calls every such
 * file `DOVIInvalid`, whatever its picture is, so the ordinary profile never allows the type and the file is converted.
 * When the file's own details show that the picture underneath is plain HDR10, and this device shows HDR10, it plays as
 * it is: the player ignores the extra layer and decodes the picture as ordinary HEVC.
 */
object Hdr10Base {
    /** Compatibility ids whose picture is HDR10: 1 by Dolby's rules, 6 as on Blu-ray. */
    private val HDR10_IDS = setOf(1, 6)

    /**
     * Whether [stream]'s picture is complete HDR10 without its Dolby Vision layer. Profile 5 has no such picture, and
     * profile 7 can interleave a second picture, so only single-layer profile 8 counts.
     */
    fun has(stream: MediaStream): Boolean = stream.type == MediaStreamType.Video &&
        stream.videoRangeType == VideoRangeType.DOVIInvalid &&
        stream.codec?.lowercase() in setOf("hevc", "h265") &&
        stream.dvProfile == 8 &&
        stream.dvBlSignalCompatibilityId in HDR10_IDS &&
        stream.colorTransfer?.lowercase() == "smpte2084" &&
        (stream.bitDepth ?: 10) == 10

    /** The same for a whole file: the player must then use a plain HEVC decoder, never a Dolby Vision one. */
    fun has(source: MediaSourceInfo): Boolean = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }?.let(::has) == true

    /** Whether to ask the server once more, for this file only, with the type allowed. */
    fun plays(stream: MediaStream, detected: DeviceCapabilities): Boolean {
        if (!has(stream)) return false
        val capabilities = PlaybackCapabilityPolicy.effective(detected)
        val width = stream.width ?: return false
        val height = stream.height ?: return false
        return HdrFormat.HDR10 in capabilities.display.hdrFormats &&
            capabilities.videoDecoders.any {
                it.codec == VideoCodec.HEVC &&
                    it.hardware &&
                    it.maxBitDepth >= 10 &&
                    HdrFormat.HDR10 in it.hdrFormats &&
                    width <= it.maxWidth &&
                    height <= it.maxHeight
            }
    }

    /**
     * The second answer counts only when the file now plays as it is. A conversion for another reason keeps the first
     * answer, so everything about that conversion, and the way back from it, is what it always was.
     */
    fun keep(source: MediaSourceInfo): Boolean = source.supportsDirectPlay || source.supportsDirectStream
}
