// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct MusicOutput: Equatable, Sendable {
    public var label: String
    public var lossless: Bool
    public var converted: Bool
    public var reason: String?
    /// `label` without the word lossless, for a screen that shows `lossless` its own way.
    public var name: String
    public var json: [String: Any] { ["label": label, "lossless": lossless, "converted": converted, "reason": reason as Any? ?? NSNull()] }
    public init(label: String, lossless: Bool, converted: Bool, reason: String? = nil, name: String? = nil) {
        self.label = label
        self.lossless = lossless
        self.converted = converted
        self.reason = reason
        self.name = name ?? label
    }
}
public enum MusicQuality {
    public static let choices = ["auto", "original", "256", "128"]
    public static func ceiling(quality: String, metered: Bool) -> Int {
        switch quality { case "original": return 320_000_000; case "256": return 256_000; case "128": return 128_000; default: return metered ? 256_000 : 320_000_000 }
    }
    public static func isLossless(codec: String?) -> Bool {
        guard let codec = codec?.lowercased() else { return false }
        return Set(["flac", "alac", "ape", "wavpack", "tak", "truehd", "mlp"]).contains(codec) || codec.hasPrefix("pcm_")
    }
    /// Reference container contract for shared parity; Apple runtime must supply a measured demuxer/decoder contract.
    // Not shown: for the server.
    public static func referenceDeviceProfile(decoders: Set<String>, ceiling: Int, name: String = "Pictureshow music") -> [String: Any] {
        let containers: [(String, Set<String>)] = [
            ("flac", ["FLAC"]), ("mp3", ["MP3"]), ("aac", ["AAC"]),
            ("m4a,m4b,mp4,mov", ["AAC", "ALAC", "FLAC", "MP3", "OPUS"]),
            ("ogg,oga", ["VORBIS", "OPUS", "FLAC"]), ("opus", ["OPUS"]),
            ("webm,webma", ["OPUS", "VORBIS"]), ("wav", ["PCM"]),
            ("mka,mkv", ["AAC", "ALAC", "FLAC", "MP3", "OPUS", "VORBIS", "PCM"])
        ]
        let direct: [[String: Any]] = containers.compactMap { container, supported in
            let codecs = ReferenceDeviceProfile.audioOrder.filter { supported.contains($0) && decoders.contains($0) }
            guard !codecs.isEmpty else { return nil }
            return ["Container": container, "AudioCodec": codecs.map(ReferenceDeviceProfile.audioName).joined(separator: ","), "VideoCodec": "", "Type": "Audio"]
        }
        let conversion: [[String: Any]] = decoders.contains("AAC") ? [["Container": "ts", "Type": "Audio", "VideoCodec": "", "AudioCodec": "aac", "Protocol": "Hls", "MaxAudioChannels": "2", "BreakOnNonKeyFrames": true]] : []
        return ["Name": name, "MaxStreamingBitrate": ceiling, "MaxStaticBitrate": ceiling, "MaxStaticMusicBitrate": ceiling,
                "MusicStreamingTranscodingBitrate": min(256_000, ceiling), "DirectPlayProfiles": direct, "TranscodingProfiles": conversion]
    }
    public static func output(codec rawCodec: String?, container: String?, method: String, route: String, ceiling: Int, reasons: [String] = []) -> MusicOutput {
        let codec = (rawCodec?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? rawCodec : container)?.uppercased() ?? ""
        let converted = method == "Transcode", sourceLossless = isLossless(codec: rawCodec)
        let lossless = !converted && sourceLossless && !["bluetooth", "cast", "remote"].contains(route)
        // For translators: stands where a format's name would (FLAC, AAC) when nobody knows it.
        let format = codec.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? tr("Original file") : codec
        let label: String
        if converted { label = tr("Converted to AAC, up to {n} kbps (lossy)", ["n": min(ceiling, 256_000) / 1000]) }
        else if lossless { label = tr("{format} (lossless)", ["format": format]) }
        else if sourceLossless && route == "bluetooth" { label = tr("{format} sent over Bluetooth (lossy)", ["format": format]) }
        else if sourceLossless { label = tr("{format} sent to another device", ["format": format]) }
        else {
            // For translators: {format} is the file as it is, not converted: "AAC (original)".
            label = tr("{format} (original)", ["format": format])
        }
        var reason: String?
        if converted {
            if reasons.contains(where: { $0.contains("Bitrate") }) {
                reason = tr("It's above the Music quality you picked. Change Music quality in Settings to hear the original.")
            } else {
                // For translators: stands where a format's name would: "This device can't decode this file".
                let name = codec.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? tr("this file") : codec
                if reasons.contains("AudioChannelsNotSupported") {
                    reason = tr(
                        "This device can't play {format} at its channel count, so the server converts it. "
                            + "It still plays, and a stereo copy on the server plays directly.",
                        ["format": name]
                    )
                } else if reasons.contains("AudioSampleRateNotSupported") {
                    reason = tr(
                        "This device can't play {format} at its sample rate, so the server converts it. "
                            + "It still plays, and a 48 kHz copy on the server plays directly.",
                        ["format": name]
                    )
                } else if reasons.contains("AudioBitDepthNotSupported") {
                    reason = tr(
                        "This device can't play {format} at its bit depth, so the server converts it. "
                            + "It still plays, and a 16-bit copy on the server plays directly.",
                        ["format": name]
                    )
                } else if sourceLossless && rawCodec?.lowercased() != "flac" {
                    reason = tr(
                        "This device can't decode {format}, so the server converts it. "
                            + "It still plays, and a FLAC copy on the server plays directly.",
                        ["format": name]
                    )
                } else {
                    reason = tr(
                        "This device can't decode {format}, so the server converts it. "
                            + "It still plays, and an AAC copy on the server plays directly.",
                        ["format": name]
                    )
                }
            }
        }
        return MusicOutput(label: label, lossless: lossless, converted: converted, reason: reason, name: lossless ? format : label)
    }
}
