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

    private static let videoLimits: [(Set<String>, String)] = [
        (["videocodecnotsupported"], "video format"),
        (["videorangetypenotsupported"], "HDR format"),
        (["videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported"], "video encoding"),
        (["videoresolutionnotsupported"], "resolution"),
        (["videoframeratenotsupported"], "frame rate"),
        (["interlacedvideonotsupported"], "interlaced video"),
        (["anamorphicvideonotsupported"], "non-square pixels"),
        (["videorotationnotsupported"], "rotation")
    ]

    private static func parameter(_ key: String, url: String) -> String? {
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
                            subtitleIndex: Int = -1, device: String = "this device",
                            qualityMbps: Int? = nil, videoFormat: String? = nil) -> Explanation {
        let codes = Set(reasons.map { $0.lowercased() })
        let label = Self.method(method, url: url)
        let kind: String, summary: String
        var remedies = [String]()
        let audioLimits = ["audiocodecnotsupported", "audioprofilenotsupported", "audiosampleratenotsupported",
                           "audiobitdepthnotsupported", "secondaryaudionotsupported"]
        let repackage = ["directplayerror", "containernotsupported", "videocodectagnotsupported"]
        let remux = "The server is repackaging this video for \(device) without converting it, so the quality is unchanged."
        if label == "Direct play" {
            kind = "direct"
            summary = device.prefix(1).uppercased() + device.dropFirst() + " is playing the file directly, with no conversion."
        } else if label != "Transcode" {
            kind = "remux"
            summary = remux
        } else if parameter("VideoCodec", url: url) != "copy",
                  let video = videoLimits.first(where: { !$0.0.isDisjoint(with: codes) })?.1 {
            kind = "video"
            let format = video == "video format" ? (videoFormat.map { " (\($0))" } ?? "") : ""
            summary = "The server is converting this video because \(device) can't play its \(video)\(format)."
        } else if subtitle(source: source, selectedIndex: subtitleIndex) == "Burned in" {
            kind = "burn-in"
            summary = "The server is converting this video to burn the selected subtitles into the picture."
            remedies = ["Turn subtitles off, or choose a text subtitle track, so they don't need to be burned in."]
        } else if !codes.isDisjoint(with: ["containerbitrateexceedslimit", "videobitratenotsupported", "audiobitratenotsupported"]) {
            kind = "bitrate"
            let limit = qualityMbps.flatMap { $0 > 0 ? "your \($0) Mbps quality limit" : nil } ?? "a bitrate limit"
            summary = "The server is converting this video to keep it under \(limit)."
            remedies = ["Raise Max streaming bitrate in Settings to try the original quality."]
        } else if !codes.isDisjoint(with: audioLimits) {
            kind = "audio"
            summary = "The server is converting this video's sound into a format \(device) can play."
            if playableOtherAudioTracks(source: source, url: url) > 0 {
                remedies = ["Choose another audio track in Audio; one that \(device) can play needs no conversion."]
            }
        } else if codes.contains("audiochannelsnotsupported") {
            kind = "audio-channels"
            let count = parameter("TranscodingMaxAudioChannels", url: url) ?? ""
            let target = ["1": "mono", "2": "stereo", "6": "5.1", "8": "7.1"][count] ?? "fewer channels"
            summary = "The server is mixing this video's sound down to \(target) for \(device), and nothing needs fixing."
        } else if !codes.isEmpty && codes.isSubset(of: repackage) {
            kind = "remux"
            summary = remux
        } else {
            kind = "unexplained"
            summary = "The server is converting this video and did not say why."
        }
        let displayed = kind == "direct" ? "Direct play" : kind == "remux" ? "Direct stream (repackaged)" : "Transcode"
        let heading = kind == "direct" ? nil : kind == "remux" ? "Why the server repackages" : "Why the server converts"
        return Explanation(kind: kind, method: displayed, heading: heading, summary: summary, remedies: remedies)
    }

    /// Use only validated, bounded format identifiers in labels that name a codec.
    static func detailedReasons(source: MediaSource, method: String, reasons: [String], audioIndex: Int? = nil,
                                tuning: PlaybackTuning = PlaybackTuning(), activeBitrate: Int? = nil,
                                qualityMbps: Int? = nil) -> [String] {
        guard method == "Transcode" else { return [] }
        let video = source.mediaStreams.first { $0.type == "Video" }
        let audio = source.mediaStreams.first { $0.type == "Audio" && $0.index == (audioIndex ?? source.defaultAudioStreamIndex) }
        var picture = container(video?.codec)
        if picture != "Not reported", let profile = video?.profile,
           profile.range(of: #"\A[A-Za-z0-9 ._-]{1,40}\z"#, options: .regularExpression) != nil {
            picture += " " + profile
        }
        let sound = container(audio?.codec)
        func explain(_ code: String) -> String {
            let key = code.lowercased()
            if picture != "Not reported" {
                switch key {
                case "videocodecnotsupported": return "This device cannot decode \(picture). The server converts the video. Try a version with a supported video codec."
                case "videoprofilenotsupported": return "This device does not support the \(picture) codec profile. The server converts the video."
                case "videolevelnotsupported": return "\(picture) exceeds the decoder's supported codec level. The server converts the video."
                case "videocodectagnotsupported": return "This device does not recognize the \(picture) codec tag. The server makes a compatible stream."
                case "videobitdepthnotsupported": return "This device cannot decode \(picture) at this bit depth. The server converts the video."
                default: break
                }
            }
            if sound != "Not reported" {
                switch key {
                case "audiocodecnotsupported": return "This device cannot decode \(sound). The server converts the audio. Choose a compatible audio track if available."
                case "audioprofilenotsupported": return "This device does not support the \(sound) codec profile. The server converts the audio. Choose another audio track if available."
                default: break
                }
            }
            if (activeBitrate ?? 0) <= 0, let qualityMbps, qualityMbps > 0,
               ["videobitratenotsupported", "containerbitrateexceedslimit"].contains(key) {
                return reason("ContainerBitrateExceedsLimit", qualityMbps: qualityMbps)
            }
            return reason(code, tuning: tuning, activeBitrate: activeBitrate)
        }
        var seen = Set<String>()
        return reasons.isEmpty ? ["The server did not report why it is converting this stream."] :
            reasons.map(explain).filter { seen.insert($0).inserted }
    }

    static func observations(source: MediaSource, method: String, reasons: [String], receivedWidth: Int?, receivedHeight: Int?,
                             receivedCodec: String?, device: String = "this device", receiverAudio: Bool = false) -> [String] {
        let video = source.mediaStreams.first { $0.type == "Video" }
        let codes = Set(reasons.map { $0.lowercased() })
        var lines = [String]()
        if let w = video?.width, let h = video?.height, let rw = receivedWidth, let rh = receivedHeight,
           min(w, h, rw, rh) > 0, (w != rw || h != rh), !codes.contains("videoresolutionnotsupported") {
            lines.append("Scaled from \(w)×\(h) to \(rw)×\(rh) during playback. The server did not report a resolution reason.")
        }
        let aliases = ["AVC": "H264", "AVC1": "H264", "H265": "HEVC", "HVC1": "HEVC", "HEV1": "HEVC"]
        let before = container(video?.codec), after = container(receivedCodec)
        if before != "Not reported", after != "Not reported", (aliases[before] ?? before) != (aliases[after] ?? after),
           codes.isDisjoint(with: ["videocodecnotsupported", "videoprofilenotsupported", "videolevelnotsupported",
                                   "videobitdepthnotsupported", "videocodectagnotsupported"]) {
            lines.append("Video changed from \(before) to \(after) during playback. The server did not report a codec reason.")
        }
        if method == "DirectPlay" {
            lines.append(receiverAudio ? "Video decoded by \(device). Audio sent to your receiver for decoding." : "Decoded by \(device).")
        }
        return lines
    }
}
