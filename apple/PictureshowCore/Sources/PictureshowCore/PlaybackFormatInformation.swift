// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum PlaybackFormatInformation {
    public static func range(_ type: String?, profile: Int? = nil) -> String {
        let suffix = profile.flatMap { (1...10).contains($0) ? " profile \($0)" : nil } ?? ""
        let dv = "Dolby Vision" + suffix
        switch type {
        case "SDR": return "SDR"
        case "HDR10": return "HDR10"
        case "HDR10Plus": return "HDR10+"
        case "HLG": return "HLG"
        case "DOVI": return dv
        case "DOVIWithHDR10": return dv + " · HDR10 base layer"
        case "DOVIWithHLG": return dv + " · HLG base layer"
        case "DOVIWithSDR": return dv + " · SDR base layer"
        case "DOVIWithEL": return dv + " · enhancement layer"
        case "DOVIWithHDR10Plus": return dv + " · HDR10+ base layer"
        case "DOVIWithELHDR10Plus": return dv + " · HDR10+ enhancement layer"
        case "DOVIInvalid": return "Dolby Vision (invalid metadata)"
        default: return "Not reported"
        }
    }
    public static func profile(_ value: String?) -> String {
        guard let value, value.range(of: #"\A[A-Za-z0-9_. ()-]{1,48}\z"#, options: .regularExpression) != nil else { return "Not reported" }
        return value
    }
    public static func decoder(_ hwdec: String?) -> String {
        if hwdec == "no" { return "Software (mpv)" }
        guard let hwdec, hwdec.range(of: #"\A[A-Za-z0-9_-]{1,40}\z"#, options: .regularExpression) != nil else { return "Not reported" }
        return "Hardware (mpv · \(hwdec))"
    }
    public static func transfer(_ value: String?) -> String {
        switch value?.lowercased() {
        case "pq", "smpte2084": return "HDR (PQ)"
        case "hlg", "arib-std-b67": return "HDR (HLG)"
        case "bt.1886", "bt.709", "srgb", "gamma2.2", "gamma2.4": return "SDR"
        case "linear": return "Linear light"
        default: return "Not reported"
        }
    }
    public static func display(receivedTransfer: String?, output: String) -> String {
        let video = transfer(receivedTransfer)
        if video == "SDR" { return "SDR video" }
        guard video.hasPrefix("HDR") else { return "Not reported" }
        switch output {
        case "HdrEdR": return "HDR active (EDR)"
        case "HdrScRgb": return "HDR active (scRGB)"
        case "Sdr": return "SDR display · mapped to SDR"
        case "HdrInactive": return "HDR display, HDR not active right now · mapped to SDR"
        case "WaylandPq": return "HDR sent to compositor (PQ / BT.2020) · display HDR not reported"
        default: return "Not reported"
        }
    }
}
