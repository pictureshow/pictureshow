// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum PlaybackFormatInformation {
    public static func range(_ type: String?, profile: Int? = nil) -> String {
        let numbered = profile.flatMap { (1...10).contains($0) ? $0 : nil }
        let dv = numbered.map { tr("Dolby Vision profile {n}", ["n": $0]) } ?? "Dolby Vision"
        // For translators: a Dolby Vision picture is stored as an ordinary HDR or SDR picture plus more: "HDR10 base layer".
        func base(_ format: String) -> String { dv + " · " + tr("{format} base layer", ["format": format]) }
        switch type {
        case "SDR": return "SDR"
        case "HDR10": return "HDR10"
        case "HDR10Plus": return "HDR10+"
        case "HLG": return "HLG"
        case "DOVI": return dv
        case "DOVIWithHDR10": return base("HDR10")
        case "DOVIWithHLG": return base("HLG")
        case "DOVIWithSDR": return base("SDR")
        case "DOVIWithEL": return dv + " · " + tr("enhancement layer")
        case "DOVIWithHDR10Plus": return base("HDR10+")
        case "DOVIWithELHDR10Plus": return dv + " · " + tr("{format} enhancement layer", ["format": "HDR10+"])
        case "DOVIInvalid": return tr("Dolby Vision (invalid metadata)")
        default: return tr("Not reported")
        }
    }
    public static func profile(_ value: String?) -> String {
        guard let value, value.range(of: #"\A[A-Za-z0-9_. ()-]{1,48}\z"#, options: .regularExpression) != nil else { return tr("Not reported") }
        return value
    }
    public static func decoder(_ hwdec: String?) -> String {
        if hwdec == "no" { return tr("Software ({name})", ["name": "mpv"]) }
        guard let hwdec, hwdec.range(of: #"\A[A-Za-z0-9_-]{1,40}\z"#, options: .regularExpression) != nil else { return tr("Not reported") }
        return tr("Hardware ({name})", ["name": "mpv · \(hwdec)"])
    }
    public static func transfer(_ value: String?) -> String {
        switch value?.lowercased() {
        case "pq", "smpte2084": return "HDR (PQ)"
        case "hlg", "arib-std-b67": return "HDR (HLG)"
        case "bt.1886", "bt.709", "srgb", "gamma2.2", "gamma2.4": return "SDR"
        case "linear": return tr("Linear light")
        default: return tr("Not reported")
        }
    }
    public static func display(receivedTransfer: String?, output: String) -> String {
        let video = transfer(receivedTransfer)
        if video == "SDR" { return tr("SDR video") }
        guard video.hasPrefix("HDR") else { return tr("Not reported") }
        switch output {
        case "HdrEdR": return tr("HDR active ({format})", ["format": "EDR"])
        case "HdrScRgb": return tr("HDR active ({format})", ["format": "scRGB"])
        // Not shown: internal HDR output state.
        case "Sdr": return tr("SDR display · mapped to SDR")
        case "HdrInactive": return tr("HDR display, HDR not active right now · mapped to SDR")
        case "WaylandPq": return tr("HDR sent to compositor (PQ / BT.2020) · display HDR not reported")
        default: return tr("Not reported")
        }
    }
}
