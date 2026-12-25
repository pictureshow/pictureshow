// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import SwiftUI
import VideoToolbox
import PictureshowCore

/// Troubleshooting: what this device tells the server it can play, read from the same sources the
/// player uses, so a viewer (or someone helping them) can see why a file was converted.
struct DeviceInfoView: View {
    @EnvironmentObject private var app: AppModel
    @State private var report: DeviceReport?
    @State private var showProfile = false

    var body: some View {
        SettingsPage(title: "What this \(DeviceIdentity.name) can play") {
            if let report {
                // INFO "plain first": one sentence a viewer can act on before any table.
                SettingsBlock { SettingsFact("In short", report.verdict, reads: true) }
                SettingsBlock("Video and sound") {
                    SettingsFact("Plays as they are", "MP4, M4V and MOV files", reads: true)
                    SettingsFact("H.264", "Up to 1080p, 8-bit", reads: true)
                    SettingsFact("HEVC (H.265)", report.hevcDecode ? "Up to 10-bit, decoded by this \(DeviceIdentity.name)" : "Not here. Your server converts it.", reads: true)
                    SettingsFact("When your server converts", report.hevcTranscode, reads: true)
                    SettingsFact("Sound", "AAC, MP3, ALAC, Dolby Digital and Dolby Digital Plus, up to 5.1", reads: true)
                    SettingsFact("Quality at home", app.preferences.playback.bitrateMbps.map { "Up to \($0) Mbps" } ?? "Auto", reads: true)
                    SettingsNote("Your server converts anything else, such as MKV files and DTS or TrueHD sound. Pictureshow says so when it happens.")
                }
                SettingsBlock("This \(DeviceIdentity.name)") {
                    SettingsFact("Screen", "\(report.screen) · \(report.hdr ? "HDR" : "No HDR")", reads: true)
                    SettingsFact("Model and system", "\(report.model) · \(report.system)", reads: true)
                    SettingsFact("Pictureshow", "\(AppInfo.version) (\(AppInfo.build))", reads: true)
                }
                SettingsBlock {
                    SettingsButton(showProfile ? "Hide technical details" : "Technical details") { showProfile.toggle() }
                    if showProfile {
                        // Chunks of lines keep a long report light to draw; on Apple TV each chunk takes focus
                        // so the remote can scroll through all of it.
                        ForEach(Array(report.profileChunks.enumerated()), id: \.offset) { _, chunk in
                            Text(chunk).font(.system(.caption, design: .monospaced))
                                #if os(tvOS)
                                .padding(.horizontal, TVRow.inset)
                                .focusable()
                                #else
                                .textSelection(.enabled)
                                #endif
                        }
                    }
                }
            } else {
                ProgressView()
            }
        }
        #if os(tvOS)
        .frame(maxWidth: 1240)
        .padding(.top, 40)
        #else
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .task { await load() }
    }

    private func load() async {
        let hevcCapabilities = await AppleHEVCQualification.shared.capabilities()
        report = DeviceReport.current(preferences: app.preferences.playback, hevcCapabilities: hevcCapabilities)
    }
}

struct DeviceReport {
    var model: String
    var system: String
    var screen: String
    var hdr: Bool
    var hevcDecode: Bool
    var hevcTranscode: String
    var profileLines: [String]
    var device: String
    var verdict: String {
        hevcDecode
            ? "\(device) plays most videos directly, including HEVC. When a file is in a format it can't play, your server converts it, so it still plays."
            : "\(device) plays most videos directly. When a file is in a format it can't play, such as HEVC here, your server converts it, so it still plays."
    }
    var profileChunks: [String] { stride(from: 0, to: profileLines.count, by: 12).map { profileLines[$0..<min($0 + 12, profileLines.count)].joined(separator: "\n") } }

    @MainActor static func current(preferences: PlaybackPreferences, hevcCapabilities: DeviceCapabilities?) -> DeviceReport {
        let device = UIDevice.current
        let screen = UIScreen.main
        let size = screen.nativeBounds.size
        let (w, h) = (Int(max(size.width, size.height)), Int(min(size.width, size.height)))
        let hevc = VTIsHardwareDecodeSupported(kCMVideoCodecType_HEVC)
        let profile = AppleProfile.json(supportsHEVC: hevc, maxStreamingBitrate: preferences.maxStreamingBitrate, hevcTranscodeCapabilities: hevcCapabilities)
        let json = (try? JSONSerialization.data(withJSONObject: profile, options: [.prettyPrinted, .sortedKeys]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return DeviceReport(
            model: device.model,
            system: "\(device.systemName) \(device.systemVersion)",
            screen: "\(w) × \(h), up to \(screen.maximumFramesPerSecond) Hz",
            hdr: AVPlayer.eligibleForHDRPlayback,
            hevcDecode: hevc,
            hevcTranscode: hevcCapabilities == nil ? "Asks for H.264, up to 1080p" : "Asks for HEVC, up to 1080p",
            profileLines: json.components(separatedBy: "\n"),
            device: DeviceIdentity.thisDevice)
    }
}

struct AboutView: View {
    var body: some View {
        SettingsPage(title: platformValue(tv: "About Pictureshow", touch: "")) {
            SettingsBlock {
                VStack(alignment: .leading, spacing: 10) {
                    Wordmark()
                    Text("A free, open-source app for watching your own library.").foregroundStyle(Theme.muted)
                }
                #if os(tvOS)
                .padding(.horizontal, TVRow.inset).padding(.bottom, 12)
                #else
                .padding(.vertical, 6)
                #endif
                SettingsFact("Version", "\(AppInfo.version) (\(AppInfo.build))")
                SettingsFact("Made by", "Legitimate LLC")
            }
            SettingsBlock {
                SettingsLink("Open-source license") { LicenseView() }
                SettingsLink("Font license") { LicenseView(title: "Font license", file: "OFL", words: "Fraunces, the lettering of names, is used under the SIL Open Font License.") }
                #if os(iOS)
                Link(destination: URL(string: "https://github.com/pictureshow/pictureshow")!) { SettingsRowText(title: "Source code") }
                Link(destination: URL(string: "https://pictureshow.app/privacy/")!) { SettingsRowText(title: "Privacy policy") }
                #else
                // Apple TV has no browser, so show the addresses to open on another device.
                SettingsFact("Source code", "github.com/pictureshow/pictureshow")
                SettingsFact("Privacy policy", "pictureshow.app/privacy")
                #endif
            }
            #if os(iOS)
            .foregroundStyle(.primary)
            #endif
        }
        #if os(tvOS)
        .frame(maxWidth: 1240)
        .padding(.top, 40)
        #else
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }
}
