// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// What this device's own player shows of a video, as the device itself answers (PLAY-01). Nothing here goes by a model's name.
public struct AppleVideo: Equatable, Sendable {
    /// The highest H.264 level, times ten: 51 is 4K at 30 frames a second.
    public var h264Level: Int
    /// The highest HEVC level the way the format counts it (153 is 5.1), 0 without HEVC.
    public var hevcLevel: Int
    public var tenBit: Bool
    /// What cameras write: ten bits with twice the usual color (HEVC 4:2:2).
    public var cameraColor: Bool
    /// The device and its screen show HDR at the moment.
    public var hdr: Bool
    public var dolbyVision: Bool
    /// The highest AV1 level the way the format counts it (13 is 5.1), 0 without a decoder for it.
    public var av1Level: Int

    public init(h264Level: Int = 42, hevcLevel: Int = 0, tenBit: Bool = false, cameraColor: Bool = false, hdr: Bool = false, dolbyVision: Bool = false, av1Level: Int = 0) {
        self.h264Level = h264Level; self.hevcLevel = hevcLevel; self.tenBit = tenBit; self.cameraColor = cameraColor; self.hdr = hdr; self.dolbyVision = dolbyVision; self.av1Level = av1Level
    }

    /// Whether it plays this kind of video at all, by the server's name for it.
    public func decodes(_ codec: String?) -> Bool {
        switch codec?.lowercased() { case "h264": true; case "hevc": hevcLevel > 0; case "av1": av1Level > 0; default: false }
    }

    /// `plays` answers for one codec string in an MP4, as AVFoundation does.
    public init(hevc: Bool, av1: Bool = false, hdr: Bool, plays: (String) -> Bool) {
        let levels = [183, 180, 156, 153, 150, 123, 120].first { level in hevc && plays("hvc1.1.6.L\(level).B0") } ?? 0
        let ten = levels > 0 && plays("hvc1.2.4.L\(min(levels, 153)).B0")
        self.init(h264Level: [52, 51].first { plays("avc1.6400" + String($0, radix: 16)) } ?? 42, hevcLevel: levels, tenBit: ten,
                  cameraColor: ten && plays("hvc1.4.10.L\(min(levels, 153)).9D.08"), hdr: hdr && ten,
                  dolbyVision: hdr && ten && plays("dvh1.05.06") && plays("dvh1.08.06"),
                  av1Level: [16, 13, 12, 9, 8].first { level in av1 && plays("av01.0.\(level < 10 ? "0" : "")\(level)M.10") } ?? 0)
    }

    /// The kinds of picture the server may hand over as they are. A Dolby Vision film with an HDR10 base is an HDR10 film to
    /// a screen without Dolby Vision; `DOVIInvalid` is one whose extra layer the server takes out while copying. Films with
    /// an enhancement layer stay off the list: the server then copies their HDR10 base.
    var ranges: [String] {
        // Alone on the list: next to any second kind, the server also copies Dolby Vision films to a screen without HDR.
        guard hdr else { return ["SDR"] }
        var result = ["SDR", "DOVIWithSDR", "HDR10", "HDR10Plus", "HLG", "DOVIWithHDR10", "DOVIWithHDR10Plus", "DOVIWithHLG", "DOVIInvalid"]
        if dolbyVision { result.append("DOVI") }
        return result
    }

    /// AV1 has no Dolby Vision here.
    var av1Ranges: [String] { hdr ? ["SDR", "HDR10", "HDR10Plus", "HLG"] : ["SDR"] }

    private static let copying: Set<String> = ["containernotsupported", "videocodectagnotsupported", "directplayerror", "audiocodecnotsupported",
        "audioprofilenotsupported", "audiochannelsnotsupported", "audiosampleratenotsupported", "audiobitdepthnotsupported", "audiobitratenotsupported",
        "audioisexternal", "secondaryaudionotsupported", "unknownaudiostreaminfo"]
    /// Whether the server's reasons leave the picture alone. Without a reason nothing is known.
    static func copiesPicture(_ reasons: [String]) -> Bool {
        !reasons.isEmpty && reasons.allSatisfy { copying.contains($0.lowercased()) }
    }

    /// The server names the range as a reason for a film with an enhancement layer and copies its HDR10 base all the same.
    func settled(_ reasons: [String], source: MediaSource) -> [String] {
        guard hdr, let range = source.mediaStreams.first(where: { $0.type == "Video" })?.videoRangeType, range.hasPrefix("DOVIWithEL") else { return reasons }
        let rest = reasons.filter { $0.lowercased() != "videorangetypenotsupported" }
        return Self.copiesPicture(rest) ? rest : reasons
    }
}
