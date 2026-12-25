// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-68: an HDR10 film that also carries a Dolby Vision layer outside Dolby's own rules.
/// When the file's own details show a plain 10-bit HEVC HDR10 base picture and this device shows HDR10,
/// it can be asked for once more with `DOVIInvalid` allowed and decoded as ordinary HEVC.
public enum Hdr10Base {
    /// Compatibility ids whose base picture is HDR10: 1 by Dolby's rules, 6 as on Blu-ray.
    private static let hdr10Ids: Set<Int> = [1, 6]

    /// Whether `stream`'s picture is complete HDR10 without its Dolby Vision layer.
    /// Profile 5 has no such picture, and profile 7 can interleave a second picture, so only single-layer profile 8 counts.
    public static func has(_ stream: MediaStream) -> Bool {
        stream.type == "Video"
            && stream.videoRangeType == "DOVIInvalid"
            && stream.codec.map { ["hevc", "h265"].contains($0.lowercased()) } == true
            && stream.dvProfile == 8
            && stream.dvBlSignalCompatibilityId.map(hdr10Ids.contains) == true
            && stream.colorTransfer?.lowercased() == "smpte2084"
            && (stream.bitDepth ?? 10) == 10
    }

    /// The same for a whole file: the player must then use a plain HEVC decoder, never a Dolby Vision one.
    public static func has(_ source: MediaSource) -> Bool {
        source.mediaStreams.first { $0.type == "Video" }.map(has) ?? false
    }

    /// Whether to ask the server once more, for this file only, with `DOVIInvalid` allowed.
    public static func plays(_ stream: MediaStream, on capabilities: DeviceCapabilities, tuning: PlaybackTuning = .init()) -> Bool {
        guard has(stream), let width = stream.width, let height = stream.height else { return false }
        let displayHDR = tuning.hdrFormats(detected: Set(capabilities.display.hdrFormats ?? []))
        guard displayHDR.contains("HDR10") else { return false }
        let force = tuning.hdr == "Force" || tuning.dolbyVision == "Force"
        return capabilities.videoDecoders.contains { decoder in
            guard decoder.codec == "HEVC", decoder.isHardware else { return false }
            let depth = force ? max(10, decoder.depth) : decoder.depth
            let hdr = tuning.hdrFormats(detected: Set(decoder.hdrFormats ?? []))
            return depth >= 10 && hdr.contains("HDR10") && width <= decoder.maxWidth && height <= decoder.maxHeight
        }
    }

    /// The second answer counts only when the file now plays as it is.
    public static func keep(_ source: MediaSource) -> Bool {
        source.supportsDirectPlay || source.supportsDirectStream
    }
}
