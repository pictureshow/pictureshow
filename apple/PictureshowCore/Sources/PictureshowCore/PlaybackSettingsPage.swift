// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Content contributed by playback settings. Account, server and app sections also take rows from their owners.
public struct PlaybackSettingsPage: Sendable {
    public struct Row: Sendable {
        public let id, title: String
        public let panelTitle, supporting: String?
        init(_ id: String, _ title: String, panelTitle: String? = nil, supporting: String? = nil) {
            self.id = "settings:" + id
            self.title = title
            self.panelTitle = panelTitle
            self.supporting = supporting
        }
    }
    public struct Section: Sendable {
        public let title: String
        public let caption: String?
        public let rows: [Row]
        init(_ title: String, caption: String? = nil, rows: [Row] = []) {
            self.title = title
            self.caption = caption
            self.rows = rows
        }
    }
    public static let segmentCaption = "Changes apply the next time you open the player."
    public let sections: [Section]
    public var rows: [Row] { sections.flatMap(\.rows) }
    public func section(containing id: String) -> Section? {
        sections.first { $0.rows.contains { $0.id == id } }
    }

    public init(television: Bool, device: String = "this device", homeMbps: Int? = nil, tuning: PlaybackTuning = .init(),
                subtitleSize: String = "System", subtitleBackground: String = "System",
                passthrough: Bool = true, supported: Set<String> = [], checking: Bool = false) {
        let audio = PlaybackLabels.passthroughSummary(enabled: passthrough, supported: supported,
                                                       checking: checking, downmix: tuning.downmix)
        func group(_ title: String, _ summary: String? = nil) -> Row {
            Row("advanced:" + title, title, supporting: summary)
        }
        let conversion = Row("conversion-notice", "Conversion notice")
        let music = Row("music-quality", "Music quality")
        if television {
            let rate = PlaybackQuality.choiceLabel
            let network = "Home \(rate(homeMbps)) · Away \(rate(tuning.remoteBitrateMbps)) · Metered \(rate(tuning.meteredBitrateMbps))"
            let appearance = "Size \(PlaybackLabels.subtitle(subtitleSize)) · Background \(PlaybackLabels.subtitle(subtitleBackground))"
            let burn = tuning.subtitleBurnIn == "ImageOnly" ? "Only image formats" : tuning.subtitleBurnIn
            sections = [
                Section("Account"),
                Section("Playback & quality", rows: [group("Network quality", network), group("Playback"),
                    conversion, music, Row("phone-remote", "Phone remote")]),
                Section("Subtitles", rows: [group("Subtitle appearance", appearance), group("Subtitle conversion", burn)]),
                Section("Audio & video output", rows: [group("Audio output", "Passthrough: " + audio),
                    group("Video output"), Row("this-tv", "This TV")]),
                Section("Skip segments"),
                Section("Your server preferences"),
                Section("Pictureshow")
            ]
        } else {
            let title = "Playback on " + device.prefix(1).lowercased() + device.dropFirst()
            sections = [
                Section(title, caption: "Changes are saved immediately and apply the next time you open the player.", rows: [
                    Row("bitrate", "Home quality limit", panelTitle: "Home limit",
                        supporting: "For streaming on your home network. Also in Network quality."),
                    Row("passthrough", "Audio passthrough", supporting: audio),
                    conversion, music,
                    Row("size", "Subtitle size", panelTitle: "Font size",
                        supporting: "Sets subtitle text size. Also in Subtitle appearance, with a live preview."),
                    Row("background", "Subtitle background", panelTitle: "Background",
                        supporting: "Sets the background behind subtitles. Also in Subtitle appearance, with a live preview.")
                ]),
                Section("More playback settings", rows: ["Network quality", "Subtitle appearance", "Subtitle conversion",
                    "Playback", "Audio output", "Video output"].map { group($0) }),
                Section("Skip segments", caption: Self.segmentCaption),
                Section("Your server preferences", caption: "These follow your account to other Jellyfin apps."),
                Section("Troubleshooting", rows: [Row("device", device)]),
                Section("Pictureshow")
            ]
        }
    }
}
