// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum PlaybackLabels {
    public static let formats = ["AC3", "EAC3", "EAC3_JOC", "TRUEHD", "DTS", "DTS_HD"]
    public static func passthrough(_ format: String) -> String {
        ["AC3": "Dolby Digital", "EAC3": "Dolby Digital Plus", "EAC3_JOC": "Dolby Atmos (Dolby Digital Plus)",
         "TRUEHD": "Dolby TrueHD", "DTS": "DTS", "DTS_HD": "DTS-HD"][format] ?? format
    }
    public static func canConfigure(enabled: Bool, downmix: Bool, supported: Bool) -> Bool {
        enabled && !downmix && supported
    }
    public static func passthroughSummary(enabled: Bool, supported: Set<String>, checking: Bool, downmix: Bool) -> String {
        var permission = enabled ? "On when a compatible receiver is connected." : "Off."
        if enabled && downmix { permission += " Downmix is on, so passthrough is not used." }
        if checking { return permission + " Checking connected receiver support." }
        if supported.isEmpty { return permission + (enabled ? " None detected now." : " No compatible receiver detected now.") }
        return permission + " Detected now: " + formats.filter(supported.contains).map(passthrough).joined(separator: ", ") + "."
    }
    public static func subtitle(_ value: String) -> String {
        ["System": "Default", "ExtraLarge": "Extra large", "Authored": "As in the file"][value] ?? value
    }
    public static func credits(_ value: String) -> String {
        value == "KeepScenes" ? "Play to the end" : "Next episode when credits start"
    }
    public static func channels(_ value: Int?) -> String {
        [2: "Stereo (2)", 6: "5.1", 8: "7.1"][value ?? 0] ?? "Automatic"
    }
    public static func capability(_ value: String) -> String {
        ["Force": "Always on", "Disable": "Off"][value] ?? "Automatic"
    }
    public static func capabilityConsequence(_ value: String, hdr: Bool) -> String {
        switch value {
        case "Force": return "Only if your device supports it but Automatic gets it wrong. Video may fail to play."
        case "Disable": return hdr ? "Converts HDR video to SDR. This may require video conversion on your server."
            : "Uses another supported format or converts the video. This may require conversion on your server."
        default: return "Plays \(hdr ? "HDR" : "Dolby Vision") when this device and display support it."
        }
    }
    public static func burnConsequence(_ value: String) -> String {
        switch value {
        case "Always": return "The server draws every subtitle into the video. This converts the video, and your subtitle style and timing settings won't apply."
        case "ImageOnly": return "Image subtitles are burned into the video, requiring video conversion. Supported text subtitles can still use your style. Unsupported text may also need conversion."
        default: return "Plays supported subtitles on this device. Your server converts the video when a selected subtitle cannot play here."
        }
    }
}
