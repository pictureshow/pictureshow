// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Portable wording for the negotiated stream. It deliberately accepts metadata only and never returns a URL.
public enum PlaybackInformation {
    public static func reason(_ value: String, qualityMbps: Int? = nil) -> String {
        let key = value.lowercased()
        if key == "containerbitrateexceedslimit" || key == "videobitratenotsupported", let qualityMbps, qualityMbps > 0 {
            return tr("Quality is capped at {n} Mbps in Settings. The server lowers the bitrate.", ["n": qualityMbps])
        }
        if key == "containerbitrateexceedslimit" || key == "videobitratenotsupported" {
            return tr("This stream exceeds a device or server bitrate limit. The server lowers its bitrate.")
        }
        switch key {
        case "containernotsupported":
            return tr("This device cannot open the file's container. The server repackages the stream into a compatible container.")
        case "videocodecnotsupported":
            return tr("This device cannot decode this video format. The server converts the video.")
        case "audiocodecnotsupported":
            return tr("This device cannot decode this audio format. The server converts the audio.")
        case "subtitlecodecnotsupported":
            return tr("This device cannot display this subtitle format. The server converts the subtitles or burns them into the video.")
        case "audioisexternal":
            return tr("The audio is in a separate file. The server combines it with the video.")
        case "secondaryaudionotsupported":
            return tr("This device cannot play the selected secondary audio directly. The server converts the audio.")
        case "streamcountexceedslimit":
            return tr("The file contains more streams than this device supports. The server selects compatible streams.")
        case "videoprofilenotsupported":
            return tr("This device does not support the video's codec profile. The server converts the video.")
        case "videorangetypenotsupported":
            return tr("This device does not support this video's HDR or color range. The server converts the video.")
        case "videocodectagnotsupported":
            return tr("This device does not recognize the video's codec tag. The server makes a compatible stream.")
        case "videolevelnotsupported":
            return tr("This video exceeds the decoder's supported codec level. The server converts the video.")
        case "videoresolutionnotsupported":
            return tr("This video's resolution exceeds this device's limit. The server reduces the resolution.")
        case "videobitdepthnotsupported":
            return tr("This device cannot decode the video's bit depth. The server converts the video.")
        case "videoframeratenotsupported":
            return tr("This video's frame rate exceeds this device's limit. The server reduces the frame rate.")
        case "videorotationnotsupported":
            return tr("This device cannot apply the video's rotation. The server rotates the video.")
        case "refframesnotsupported":
            return tr("This video needs more reference frames than the decoder supports. The server converts the video.")
        case "anamorphicvideonotsupported":
            return tr("This device cannot display the video's non-square pixels correctly. The server converts the video.")
        case "interlacedvideonotsupported":
            return tr("This device cannot display this interlaced video directly. The server deinterlaces it.")
        case "audiochannelsnotsupported":
            return tr("The selected audio has more channels than the current output supports. The server converts the audio.")
        case "audioprofilenotsupported":
            return tr("This device does not support the audio's codec profile. The server converts the audio.")
        case "audiosampleratenotsupported":
            return tr("This device does not support the audio's sample rate. The server converts the audio.")
        case "audiobitdepthnotsupported":
            return tr("This device does not support the audio's bit depth. The server converts the audio.")
        case "audiobitratenotsupported":
            return tr("The audio exceeds a supported bitrate limit. The server lowers its bitrate.")
        case "unknownvideostreaminfo":
            return tr("The server could not identify the video's properties.")
        case "unknownaudiostreaminfo":
            return tr("The server could not identify the audio's properties.")
        case "directplayerror":
            return tr("This device can't play the file as it is, so the server provides a stream it can play.")
        default:
            return tr("The server reported an additional conversion requirement that this client does not recognize.")
        }
    }

    public static func reason(_ code: String, tuning: PlaybackTuning, activeBitrate: Int? = nil) -> String {
        switch code.lowercased() {
        case "subtitlecodecnotsupported" where tuning.subtitleBurnIn == "Always":
            return tr("Your subtitle burn-in setting requires conversion of the video.")
        case "videorangetypenotsupported" where tuning.hdr == "Disable" || tuning.dolbyVision == "Disable":
            return tr("HDR or Dolby Vision is disabled in Playback settings. The server converts the video.")
        case "containerbitrateexceedslimit", "videobitratenotsupported":
            if let activeBitrate, activeBitrate > 0 {
                return tr("Quality is capped at {rate} for this viewing. The server lowers the bitrate.", ["rate": bitrate(Int64(activeBitrate))])
            }
        default: break
        }
        return reason(code)
    }

    /// Preserve server order while removing duplicate wording for multiple equivalent reasons.
    public static func reasons(_ values: [String], qualityMbps: Int? = nil) -> [String] {
        var seen = Set<String>()
        return values.map { reason($0, qualityMbps: qualityMbps) }.filter { seen.insert($0).inserted }
    }

    public static func reasons(_ values: [String], method: String, qualityMbps: Int? = nil) -> [String] {
        guard method == "Transcode" else { return [] }
        let mapped = reasons(values, qualityMbps: qualityMbps)
        return mapped.isEmpty ? [tr("The server did not report why it is converting this stream.")] : mapped
    }

    internal static func converts(method: String, url: String) -> Bool {
        method == "Transcode" && !(parameter("VideoCodec", url: url) == "copy" && parameter("AudioCodec", url: url) == "copy")
    }

    public static func method(_ method: String, url: String) -> String {
        switch method {
        case "DirectPlay":
            // For translators: the server sends the file as it is.
            return tr("Direct play")
        case "DirectStream":
            // For translators: the server repackages the file without converting it. "Remux" is the technical word for that.
            return tr("Direct stream (remux)")
        case "Transcode":
            if !converts(method: method, url: url) {
                // For translators: the server repackages the file without converting it. "Remux" is the technical word for that.
                return tr("Direct stream (remux)")
            }
            // For translators: a noun, the way the server plays this: it converts the file while it plays.
            return tr("Transcode")
        default: return tr("Not reported")
        }
    }

    public static func resolution(width: Int?, height: Int?) -> String {
        guard let width, let height, width > 0, height > 0 else { return tr("Not reported") }
        return "\(width) × \(height)"
    }

    public static func codec(_ value: String?) -> String {
        guard let identifier = codecName(value) else { return tr("Not reported") }
        switch identifier {
        case "H264", "H.264", "AVC", "AVC1", "AVC3": return "H.264"
        case "HEVC", "H265", "H.265", "HVC1", "HEV1": return "HEVC"
        case "AV1", "AV01": return "AV1"
        case "VP8", "VP08": return "VP8"
        case "VP9", "VP09": return "VP9"
        case "MPEG2", "MPEG2VIDEO": return "MPEG-2"
        case "MPEG4": return "MPEG-4"
        case "VC1", "WVC1": return "VC-1"
        case "AC3", "AC-3": return "AC-3"
        case "EAC3", "E-AC-3", "EC-3": return "E-AC-3"
        default: return identifier
        }
    }

    internal static func codecName(_ value: String?) -> String? {
        guard let value, !value.isEmpty, value.utf8.count <= 32,
              value.utf8.allSatisfy({
                  (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) || [45, 46, 95].contains(Int($0))
              }) else { return nil }
        return value.uppercased()
    }

    /// Container identifiers use the same safety check without codec alias interpretation.
    public static func container(_ value: String?) -> String {
        codecName(value) ?? tr("Not reported")
    }

    internal static func burnedIn(source: MediaSource, selectedIndex: Int) -> Bool {
        guard selectedIndex >= 0,
              let stream = source.mediaStreams.first(where: { $0.index == selectedIndex && $0.type?.lowercased() == "subtitle" }) else { return false }
        return stream.deliveryMethod?.lowercased() == "encode"
    }

    public static func subtitle(source: MediaSource, selectedIndex: Int) -> String {
        guard selectedIndex >= 0 else { return trIn("subtitles", "Off") }
        guard let stream = source.mediaStreams.first(where: { $0.index == selectedIndex && $0.type?.lowercased() == "subtitle" }) else { return tr("Not reported") }
        let delivery = stream.deliveryMethod?.lowercased()
        // For translators: subtitles the server draws into the picture.
        if delivery == "encode" { return tr("Burned in") }
        // For translators: a subtitle or sound track in a file of its own beside the video.
        if stream.isExternal || stream.isExternalURL || delivery == "external" { return tr("External") }
        // For translators: subtitles inside the video file.
        return tr("Embedded")
    }

    public static func bitrate(_ bitsPerSecond: Int64?) -> String {
        guard let bitsPerSecond, bitsPerSecond > 0 else { return tr("Not reported") }
        if bitsPerSecond < 1_000 { return "<1 kbps" }
        if bitsPerSecond < 1_000_000 {
            return "\(bitsPerSecond / 1_000) kbps"
        }
        let units = bitsPerSecond / 10_000
        let rounded = units + (bitsPerSecond % 10_000 >= 5_000 ? 1 : 0)
        // ".48" or ",48": only the point follows the language.
        let fraction = decimal(Double(rounded % 100) / 100.0, places: 2, fixed: true).dropFirst()
        return "\(rounded / 100)\(fraction) Mbps"
    }
}

public enum PlaybackSpeeds {
    public static let choices: [Double] = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]

    /// Encoded output is only considered compatible at normal speed.
    public static func canApply(_ speed: Double, encodedOutput: Bool) -> Bool {
        choices.contains(speed) && (!encodedOutput || speed == 1)
    }

    public static func warning(isTranscoding: Bool) -> String? {
        isTranscoding ? transcodeNotice : nil
    }

    public static var unsupportedOutputNotice: String {
        tr("Speed is limited to 1× while audio passthrough or encoded offload is active. Turn off audio passthrough in Settings and reopen playback to use other speeds.")
    }
    public static var transcodeNotice: String {
        tr("Faster speeds may buffer while the server converts.")
    }

    public static func label(_ speed: Double) -> String {
        let value: String
        if let choice = choices.first(where: { $0 == speed }) {
            value = decimal(choice, places: 8)
        } else if speed.isFinite {
            value = decimal(speed, places: 8)
        } else {
            value = String(speed)
        }
        return "\(value)×"
    }
}

/// Rate is scoped to one viewing. Internal decoder replacements keep the instance; a new item resets it.
public struct PlaybackSpeedState: Equatable, Sendable {
    public private(set) var rate: Double = 1

    public init() {}

    @discardableResult public mutating func select(_ requested: Double, encodedOutput: Bool) -> Bool {
        guard PlaybackSpeeds.canApply(requested, encodedOutput: encodedOutput) else {
            rate = 1
            return false
        }
        rate = requested
        return true
    }

    public mutating func beginNextViewing() { rate = 1 }
}
