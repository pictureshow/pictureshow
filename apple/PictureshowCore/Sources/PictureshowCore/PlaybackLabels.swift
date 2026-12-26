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
        let permission = enabled ? tr("On when a compatible receiver is connected.") : tr("Off.")
        let output = (enabled && downmix) ? tr("Downmix is on, so passthrough is not used.") : nil
        let capability: String
        if checking {
            capability = tr("Checking connected receiver support.")
        } else if supported.isEmpty {
            capability = enabled ? tr("None detected now.") : tr("No compatible receiver detected now.")
        } else {
            capability = tr(
                "Detected now: {formats}.",
                ["formats": commas(formats.filter(supported.contains).map(passthrough))]
            )
        }
        return sentences([permission, output, capability].compactMap { $0 })
    }
    public static func subtitle(_ value: String) -> String {
        switch value {
        case "System": return tr("Default")
        case "Small": return tr("Small")
        case "Normal": return trIn("text size", "Normal")
        case "Large": return tr("Large")
        case "ExtraLarge": return tr("Extra large")
        case "None": return trIn("subtitle edge or background", "None")
        case "Outline": return tr("Outline")
        case "Shadow": return tr("Shadow")
        case "Box": return tr("Box")
        case "White": return tr("White")
        case "Yellow": return tr("Yellow")
        case "Black": return tr("Black")
        case "Green": return tr("Green")
        case "Cyan": return tr("Cyan")
        case "Authored": return tr("As in the file")
        case "Bottom": return tr("Bottom")
        case "Middle": return tr("Middle")
        case "Top": return tr("Top")
        default: return value
        }
    }
    public static func credits(_ value: String) -> String {
        value == "KeepScenes" ? tr("Play to the end") : tr("Next episode when credits start")
    }
    public static func channels(_ value: Int?) -> String {
        switch value {
        case 2: return tr("Stereo ({n})", ["n": 2])
        case 6: return "5.1"
        case 8: return "7.1"
        default: return tr("Automatic")
        }
    }
    public static func capability(_ value: String) -> String {
        switch value {
        case "Force": return tr("Always on")
        case "Disable": return tr("Off")
        default: return tr("Automatic")
        }
    }
    public static func capabilityConsequence(_ value: String, hdr: Bool) -> String {
        switch value {
        case "Force": return tr("Only if your device supports it but Automatic gets it wrong. Video may fail to play.")
        case "Disable":
            return hdr
                ? tr("Converts HDR video to SDR. This may require video conversion on your server.")
                : tr("Uses another supported format or converts the video. This may require conversion on your server.")
        default:
            return hdr
                ? tr("Plays HDR when this device and display support it.")
                : tr("Plays Dolby Vision when this device and display support it.")
        }
    }
    public static func burnConsequence(_ value: String) -> String {
        switch value {
        case "Always":
            return tr("The server draws every subtitle into the video. This converts the video, and your subtitle style and timing settings won't apply.")
        case "ImageOnly":
            return tr("Image subtitles are burned into the video, requiring video conversion. Supported text subtitles can still use your style. Unsupported text may also need conversion.")
        default:
            return tr("Plays supported subtitles on this device. Your server converts the video when a selected subtitle cannot play here.")
        }
    }
}
