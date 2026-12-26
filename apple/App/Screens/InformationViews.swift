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
        SettingsPage(title: tr("What this {device} can play", ["device": DeviceIdentity.name])) {
            if let report {
                // INFO "plain first": one sentence a viewer can act on before any table.
                SettingsBlock { SettingsFact(tr("In short"), report.verdict, reads: true) }
                SettingsBlock(tr("Video and sound")) {
                    SettingsFact(tr("Plays as they are"), tr("MP4, M4V and MOV files"), reads: true)
                    SettingsFact("H.264", report.largeH264 ? tr("Up to 4K, 8-bit") : tr("Up to 1080p, 8-bit"), reads: true)
                    SettingsFact("HEVC (H.265)", report.hevcDecode ? tr("Up to 4K and 10-bit, decoded by this {device}", ["device": DeviceIdentity.name]) : tr("Not here. Your server converts it."), reads: true)
                    SettingsFact("AV1", report.av1Decode ? tr("Up to 4K and 10-bit, decoded by this {device}", ["device": DeviceIdentity.name]) : tr("Not here. Your server converts it."), reads: true)
                    if let ranges = report.ranges { SettingsFact("HDR", ranges, reads: true) }
                    SettingsFact(tr("When your server converts"), report.hevcTranscode, reads: true)
                    SettingsFact(tr("Sound"), tr("AAC, MP3, ALAC, Dolby Digital and Dolby Digital Plus, up to 5.1"), reads: true)
                    SettingsFact(tr("Quality at home"), app.preferences.playback.bitrateMbps.map { tr("Up to {n} Mbps", ["n": $0]) } ?? tr("Auto"), reads: true)
                    SettingsNote(tr("Your server repackages other files, such as MKV, and leaves their picture as it is. It converts what this {device} can't play, such as DTS or TrueHD sound.", ["device": DeviceIdentity.name]))
                }
                SettingsBlock(tr("This {device}", ["device": DeviceIdentity.name])) {
                    SettingsFact(tr("Screen"), report.screen + " · " + (report.hdr ? "HDR" : tr("No HDR")), reads: true)
                    SettingsFact(tr("Model and system"), "\(report.model) · \(report.system)", reads: true)
                    SettingsFact("Pictureshow", "\(AppInfo.version) (\(AppInfo.build))", reads: true)
                }
                SettingsBlock {
                    SettingsButton(showProfile ? tr("Hide technical details") : tr("Technical details")) { showProfile.toggle() }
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
    var av1Decode: Bool
    var largeH264: Bool
    var ranges: String?
    var hevcTranscode: String
    var profileLines: [String]
    var device: String
    var verdict: String {
        hevcDecode
            ? tr("This {device} plays most videos directly, including HEVC. When a file is in a format it can't play, your server converts it, so it still plays.", ["device": device])
            : tr("This {device} plays most videos directly. When a file is in a format it can't play, such as HEVC here, your server converts it, so it still plays.", ["device": device])
    }
    var profileChunks: [String] { stride(from: 0, to: profileLines.count, by: 12).map { profileLines[$0..<min($0 + 12, profileLines.count)].joined(separator: "\n") } }

    @MainActor static func current(preferences: PlaybackPreferences, hevcCapabilities: DeviceCapabilities?) -> DeviceReport {
        let device = UIDevice.current
        let screen = UIScreen.main
        let size = screen.nativeBounds.size
        let (w, h) = (Int(max(size.width, size.height)), Int(min(size.width, size.height)))
        let video = AppleVideo.device
        let profile = AppleProfile.json(video: video, maxStreamingBitrate: preferences.maxStreamingBitrate)
        let json = (try? JSONSerialization.data(withJSONObject: profile, options: [.prettyPrinted, .sortedKeys]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return DeviceReport(
            model: device.model,
            system: "\(device.systemName) \(device.systemVersion)",
            screen: tr("{width} × {height}, up to {hz} Hz", ["width": w, "height": h, "hz": screen.maximumFramesPerSecond]),
            hdr: video.hdr,
            hevcDecode: video.hevcLevel > 0,
            av1Decode: video.av1Level > 0,
            largeH264: video.h264Level >= 51,
            ranges: video.dolbyVision ? tr("HDR10, HLG and Dolby Vision") : video.hdr ? tr("HDR10 and HLG") : nil,
            hevcTranscode: hevcCapabilities == nil ? tr("Asks for H.264, up to 1080p") : tr("Asks for HEVC, up to 1080p"),
            profileLines: json.components(separatedBy: "\n"),
            device: DeviceIdentity.name)
    }
}

struct AboutView: View {
    var body: some View {
        SettingsPage(title: platformValue(tv: tr("About Pictureshow"), touch: "")) {
            SettingsBlock {
                VStack(alignment: .leading, spacing: 10) {
                    Wordmark()
                    Text(tr("A free, open-source app for watching your own library.")).foregroundStyle(Theme.muted)
                }
                #if os(tvOS)
                .padding(.horizontal, TVRow.inset).padding(.bottom, 12)
                #else
                .padding(.vertical, 6)
                #endif
                SettingsFact(tr("Version"), "\(AppInfo.version) (\(AppInfo.build))")
                SettingsFact(tr("Made by"), "Legitimate LLC")
            }
            SettingsBlock {
                SettingsLink(tr("Open-source license")) { LicenseView() }
                SettingsLink(tr("Font license")) { LicenseView(title: tr("Font license"), file: "OFL", words: tr("Fraunces, the lettering of names, is used under the SIL Open Font License.")) }
                #if os(iOS)
                Link(destination: URL(string: "https://github.com/pictureshow/pictureshow")!) { SettingsRowText(title: tr("Source code")) }
                Link(destination: URL(string: "https://pictureshow.app/privacy/")!) { SettingsRowText(title: tr("Privacy policy")) }
                #else
                // Apple TV has no browser, so show the addresses to open on another device.
                SettingsFact(tr("Source code"), "github.com/pictureshow/pictureshow")
                SettingsFact(tr("Privacy policy"), "pictureshow.app/privacy")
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
