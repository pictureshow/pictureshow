// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public extension PlaybackInformation {
    struct Explanation: Equatable, Sendable {
        public let kind, method: String
        public let heading: String?
        public let summary: String
        public let remedies: [String]
    }

    private struct VideoLimit {
        let codes: Set<String>
        let summary: (String, String?) -> String
    }

    private static let videoLimits: [VideoLimit] = [
        VideoLimit(codes: ["videocodecnotsupported"]) { device, format in
            if let format {
                return tr(
                    "The server is converting this video because {device} can't play its video format ({format}).",
                    ["device": device, "format": format]
                )
            }
            return tr("The server is converting this video because {device} can't play its video format.", ["device": device])
        },
        VideoLimit(codes: ["videorangetypenotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its HDR format.", ["device": device])
        },
        VideoLimit(codes: ["videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its video encoding.", ["device": device])
        },
        VideoLimit(codes: ["videoresolutionnotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its resolution.", ["device": device])
        },
        VideoLimit(codes: ["videoframeratenotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its frame rate.", ["device": device])
        },
        VideoLimit(codes: ["interlacedvideonotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its interlaced video.", ["device": device])
        },
        VideoLimit(codes: ["anamorphicvideonotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its non-square pixels.", ["device": device])
        },
        VideoLimit(codes: ["videorotationnotsupported"]) { device, _ in
            tr("The server is converting this video because {device} can't play its rotation.", ["device": device])
        }
    ]

    internal static func parameter(_ key: String, url: String) -> String? {
        let items = URLComponents(string: url)?.queryItems?.filter { $0.name.caseInsensitiveCompare(key) == .orderedSame } ?? []
        return items.count == 1 ? items[0].value?.lowercased() : nil
    }

    static func playableOtherAudioTracks(source: MediaSource, url: String) -> Int {
        func name(_ value: String) -> String {
            let codec = value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return codec == "dca" ? "dts" : codec
        }
        let carried = (parameter("AudioCodec", url: url) ?? "").components(separatedBy: ",")
            .map(name).filter { !$0.isEmpty && $0 != "copy" }
        let selected = parameter("AudioStreamIndex", url: url).flatMap(Int.init)
        return source.mediaStreams.filter {
            $0.type == "Audio" && $0.index != selected && carried.contains(name($0.codec ?? ""))
        }.count
    }

    /// The main conversion is the one that should lead the panel, even with multiple reported limits.
    static func explanation(method: String, url: String, source: MediaSource, reasons: [String],
                            subtitleIndex: Int = -1, device: String = ConversionNotice.defaultDevice,
                            qualityMbps: Int? = nil, videoFormat: String? = nil) -> Explanation {
        let codes = Set(reasons.map { $0.lowercased() })
        let kind: String, summary: String
        var remedies = [String]()
        let audioLimits = ["audiocodecnotsupported", "audioprofilenotsupported", "audiosampleratenotsupported",
                           "audiobitdepthnotsupported", "secondaryaudionotsupported"]
        let repackage = ["directplayerror", "containernotsupported", "videocodectagnotsupported"]
        let doing = ConversionNotice.deviceDoing(device)
        let target = ConversionNotice.deviceFor(device)
        let remux = tr("The server is repackaging this video for {device} without converting it, so the quality is unchanged.", ["device": target])
        if method == "DirectPlay" {
            kind = "direct"
            let text = tr("{device} is playing the file directly, with no conversion.", ["device": doing])
            summary = text.prefix(1).uppercased() + text.dropFirst()
        } else if !converts(method: method, url: url) {
            kind = "remux"
            summary = remux
        } else if parameter("VideoCodec", url: url) != "copy",
                  let video = videoLimits.first(where: { !$0.codes.isDisjoint(with: codes) }) {
            kind = "video"
            summary = video.summary(doing, videoFormat)
        } else if burnedIn(source: source, selectedIndex: subtitleIndex) {
            kind = "burn-in"
            summary = tr("The server is converting this video to burn the selected subtitles into the picture.")
            remedies = [tr("Turn subtitles off, or choose a text subtitle track, so they don't need to be burned in.")]
        } else if !codes.isDisjoint(with: ["containerbitrateexceedslimit", "videobitratenotsupported", "audiobitratenotsupported"]) {
            kind = "bitrate"
            if let qualityMbps, qualityMbps > 0 {
                summary = tr("The server is converting this video to keep it under your {n} Mbps quality limit.", ["n": qualityMbps])
            } else {
                summary = tr("The server is converting this video to keep it under a bitrate limit.")
            }
            remedies = [tr("Raise the limit under Settings › Playback › Quality to play the original.")]
        } else if !codes.isDisjoint(with: audioLimits) {
            kind = "audio"
            summary = tr("The server is converting this video's sound into a format {device} can play.", ["device": doing])
            if playableOtherAudioTracks(source: source, url: url) > 0 {
                // For translators: "Audio" is the button in the player that lists the sound tracks.
                remedies = [tr("Choose another audio track in Audio; one that {device} can play needs no conversion.", ["device": doing])]
            }
        } else if codes.contains("audiochannelsnotsupported") {
            kind = "audio-channels"
            let count = parameter("TranscodingMaxAudioChannels", url: url) ?? ""
            switch count {
            case "1":
                summary = tr("The server is mixing this video's sound down to mono for {device}, and nothing needs fixing.", ["device": target])
            case "2":
                summary = tr("The server is mixing this video's sound down to stereo for {device}, and nothing needs fixing.", ["device": target])
            case "6", "8":
                summary = tr(
                    "The server is mixing this video's sound down to {layout} for {device}, and nothing needs fixing.",
                    ["layout": count == "6" ? "5.1" : "7.1", "device": target]
                )
            default:
                summary = tr("The server is mixing this video's sound down to fewer channels for {device}, and nothing needs fixing.", ["device": target])
            }
        } else if !codes.isEmpty && codes.isSubset(of: repackage) {
            kind = "remux"
            summary = remux
        } else {
            kind = "unexplained"
            summary = tr("The server is converting this video and did not say why.")
        }
        let displayed = kind == "direct" ? tr("Direct play") : kind == "remux" ? tr("Direct stream (repackaged)") : tr("Transcode")
        let heading = kind == "direct" ? nil : kind == "remux" ? tr("Why the server repackages") : tr("Why the server converts")
        return Explanation(kind: kind, method: displayed, heading: heading, summary: summary, remedies: remedies)
    }

    /// Use only validated, bounded format identifiers in labels that name a codec.
    static func detailedReasons(source: MediaSource, method: String, reasons: [String], audioIndex: Int? = nil,
                                tuning: PlaybackTuning = PlaybackTuning(), activeBitrate: Int? = nil,
                                qualityMbps: Int? = nil) -> [String] {
        guard method == "Transcode" else { return [] }
        let video = source.mediaStreams.first { $0.type == "Video" }
        let audio = source.mediaStreams.first { $0.type == "Audio" && $0.index == (audioIndex ?? source.defaultAudioStreamIndex) }
        var picture = codecName(video?.codec)
        if let current = picture, let profile = video?.profile,
           profile.range(of: #"\A[A-Za-z0-9 ._-]{1,40}\z"#, options: .regularExpression) != nil {
            picture = current + " " + profile
        }
        let sound = codecName(audio?.codec)
        func explain(_ code: String) -> String {
            let key = code.lowercased()
            if let picture {
                switch key {
                case "videocodecnotsupported":
                    return tr("This device cannot decode {codec}. The server converts the video. Try a version with a supported video codec.", ["codec": picture])
                case "videoprofilenotsupported":
                    return tr("This device does not support the {codec} codec profile. The server converts the video.", ["codec": picture])
                case "videolevelnotsupported":
                    return tr("{codec} exceeds the decoder's supported codec level. The server converts the video.", ["codec": picture])
                case "videocodectagnotsupported":
                    return tr("This device does not recognize the {codec} codec tag. The server makes a compatible stream.", ["codec": picture])
                case "videobitdepthnotsupported":
                    return tr("This device cannot decode {codec} at this bit depth. The server converts the video.", ["codec": picture])
                default: break
                }
            }
            if let sound {
                switch key {
                case "audiocodecnotsupported":
                    return tr("This device cannot decode {codec}. The server converts the audio. Choose a compatible audio track if available.", ["codec": sound])
                case "audioprofilenotsupported":
                    return tr("This device does not support the {codec} codec profile. The server converts the audio. Choose another audio track if available.", ["codec": sound])
                default: break
                }
            }
            if (activeBitrate ?? 0) <= 0, let qualityMbps, qualityMbps > 0,
               ["videobitratenotsupported", "containerbitrateexceedslimit"].contains(key) {
                return reason(code, qualityMbps: qualityMbps)
            }
            return reason(code, tuning: tuning, activeBitrate: activeBitrate)
        }
        var seen = Set<String>()
        return reasons.isEmpty ? [tr("The server did not report why it is converting this stream.")] :
            reasons.map(explain).filter { seen.insert($0).inserted }
    }

    static func observations(source: MediaSource, method: String, reasons: [String], receivedWidth: Int?, receivedHeight: Int?,
                             receivedCodec: String?, device: String = ConversionNotice.defaultDevice, receiverAudio: Bool = false) -> [String] {
        let video = source.mediaStreams.first { $0.type == "Video" }
        let codes = Set(reasons.map { $0.lowercased() })
        var lines = [String]()
        if let w = video?.width, let h = video?.height, let rw = receivedWidth, let rh = receivedHeight,
           min(w, h, rw, rh) > 0, (w != rw || h != rh), !codes.contains("videoresolutionnotsupported") {
            lines.append(tr(
                "Scaled from {before} to {after} during playback. The server did not report a resolution reason.",
                ["before": "\(w)×\(h)", "after": "\(rw)×\(rh)"]
            ))
        }
        let aliases = ["AVC": "H264", "AVC1": "H264", "H265": "HEVC", "HVC1": "HEVC", "HEV1": "HEVC"]
        let before = codecName(video?.codec), after = codecName(receivedCodec)
        if let before, let after, (aliases[before] ?? before) != (aliases[after] ?? after),
           codes.isDisjoint(with: ["videocodecnotsupported", "videoprofilenotsupported", "videolevelnotsupported",
                                   "videobitdepthnotsupported", "videocodectagnotsupported"]) {
            lines.append(tr(
                "Video changed from {before} to {after} during playback. The server did not report a codec reason.",
                ["before": before, "after": after]
            ))
        }
        if method == "DirectPlay" {
            let by = ConversionNotice.deviceBy(device)
            if receiverAudio {
                // For translators: "receiver" is the amplifier a TV sends its sound to.
                lines.append(tr("Video decoded by {device}. Audio sent to your receiver for decoding.", ["device": by]))
            } else {
                lines.append(tr("Decoded by {device}.", ["device": by]))
            }
        }
        return lines
    }
}
