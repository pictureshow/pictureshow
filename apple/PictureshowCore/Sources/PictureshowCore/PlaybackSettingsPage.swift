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
        public let presentation: String
        init(_ title: String, caption: String? = nil, rows: [Row] = [], presentation: String = "settings") {
            self.presentation = presentation
            self.title = title
            self.caption = caption
            self.rows = rows
        }
    }
    public static var segmentCaption: String { tr("Changes apply the next time you open the player.") }
    public let sections: [Section]
    public var rows: [Row] { sections.flatMap(\.rows) }
    public func section(containing id: String) -> Section? {
        sections.first { $0.rows.contains { $0.id == id } }
    }

    public init(television: Bool, device: String = ConversionNotice.defaultDevice, homeMbps: Int? = nil, tuning: PlaybackTuning = .init(),
                // Not shown: stored preference values.
                subtitleSize: String = "System", subtitleBackground: String = "System",
                passthrough: Bool = true, supported: Set<String> = [], checking: Bool = false, seerrUser: String? = nil) {
        let audio = PlaybackLabels.passthroughSummary(enabled: passthrough, supported: supported,
                                                       checking: checking, downmix: tuning.downmix)
        func group(_ id: String, _ title: String, _ summary: String? = nil) -> Row {
            Row("advanced:" + id, title, supporting: summary)
        }
        let conversion = Row("conversion-notice", tr("Conversion notice"))
        let music = Row("music-quality", tr("Music quality"))
        var navigation = [Row]()
        if television {
            navigation.append(Row("syncplay", tr("Watch together")))
            if let seerrUser {
                let status = seerrUser.isEmpty ?
                    tr("Ask for movies and series that aren't in your library yet, with Jellyseerr or Overseerr.") :
                    tr("Connected as {user}", ["user": seerrUser])
                navigation.append(Row("seerr", tr("Requests (Seerr)"), supporting: status))
            }
        }
        navigation.append(Row("supporter", tr("Support Pictureshow")))
        navigation.append(Row("about", tr("About Pictureshow")))
        let secondary = Section("Pictureshow", rows: navigation, presentation: "secondary-navigation")
        if television {
            let rate = PlaybackQuality.choiceLabel
            let network = tr("Home {home} · Away {away} · Metered {metered}", [
                "home": rate(homeMbps),
                "away": rate(tuning.remoteBitrateMbps),
                "metered": rate(tuning.meteredBitrateMbps)
            ])
            let appearance = tr("Size {size} · Background {background}", [
                "size": PlaybackLabels.subtitle(subtitleSize),
                "background": PlaybackLabels.subtitle(subtitleBackground)
            ])
            let burn: String
            if tuning.subtitleBurnIn == "ImageOnly" { burn = tr("Only image formats") }
            else if tuning.subtitleBurnIn == "Always" { burn = tr("Always") }
            else if tuning.subtitleBurnIn == "Automatic" { burn = tr("Automatic") }
            else { burn = tuning.subtitleBurnIn }
            sections = [
                Section(tr("Account")),
                Section(tr("Playback & quality"), rows: [
                    // Not shown: internal setting group ID.
                    group("Network quality", tr("Network quality"), network),
                    // Not shown: internal setting group ID.
                    group("Playback", tr("Playback")),
                    conversion, music, Row("phone-remote", tr("Phone remote"))
                ]),
                Section(tr("Subtitles"), rows: [
                    // Not shown: internal setting group ID.
                    group("Subtitle appearance", tr("Subtitle appearance"), appearance),
                    // Not shown: internal setting group ID.
                    group("Subtitle conversion", tr("Subtitle conversion"), burn)
                ]),
                Section(tr("Audio & video output"), rows: [
                    // Not shown: internal setting group ID.
                    group("Audio output", tr("Audio output"), tr("Passthrough: {summary}", ["summary": audio])),
                    // Not shown: internal setting group ID.
                    group("Video output", tr("Video output")),
                    Row("this-tv", tr("This TV"))
                ]),
                Section(tr("Skip segments")),
                Section(tr("Your server preferences")),
                secondary
            ]
        } else {
            let lowered = device.prefix(1).lowercased() + device.dropFirst()
            let title = tr("Playback on {device}", ["device": ConversionNotice.deviceOn(lowered)])
            sections = [
                Section(title, caption: tr("Changes are saved immediately and apply the next time you open the player."), rows: [
                    Row("bitrate", tr("Home quality limit"), panelTitle: tr("Home limit"),
                        supporting: tr("For streaming on your home network. Also in Network quality.")),
                    Row("passthrough", tr("Audio passthrough"), supporting: audio),
                    conversion, music,
                    Row("size", tr("Subtitle size"), panelTitle: tr("Font size"),
                        supporting: tr("Sets subtitle text size. Also in Subtitle appearance, with a live preview.")),
                    Row("background", tr("Subtitle background"), panelTitle: tr("Background"),
                        supporting: tr("Sets the background behind subtitles. Also in Subtitle appearance, with a live preview."))
                ]),
                Section(tr("More playback settings"), rows: [
                    // Not shown: internal setting group ID.
                    group("Network quality", tr("Network quality")),
                    // Not shown: internal setting group ID.
                    group("Subtitle appearance", tr("Subtitle appearance")),
                    // Not shown: internal setting group ID.
                    group("Subtitle conversion", tr("Subtitle conversion")),
                    // Not shown: internal setting group ID.
                    group("Playback", tr("Playback")),
                    // Not shown: internal setting group ID.
                    group("Audio output", tr("Audio output")),
                    // Not shown: internal setting group ID.
                    group("Video output", tr("Video output"))
                ]),
                Section(tr("Skip segments"), caption: Self.segmentCaption),
                Section(tr("Your server preferences"), caption: tr("These follow your account to other Jellyfin apps.")),
                Section(tr("Troubleshooting"), rows: [Row("device", device)]),
                secondary
            ]
        }
    }
}
