// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// The four Live TV destinations (LIVE-01).
enum LiveTab: String, CaseIterable, Identifiable, Hashable {
    // Not shown: internal tab names, stored in SceneStorage and passed to LivePresentation.
    case channels = "Channels", guide = "Guide", recordings = "Recordings", schedules = "Schedules"
    var id: String { rawValue }
    /// The first tab is what is on, whichever channel it comes from.
    var label: String {
        switch self {
        case .channels: return tr("On now")
        // For translators: the TV guide, what is on and when.
        case .guide: return tr("Guide")
        case .recordings: return tr("Recordings")
        case .schedules: return tr("Schedules")
        }
    }
}

/// Screens pushed inside Live TV.
enum LiveRoute: Hashable {
    case program(LiveProgram)
}

extension AppModel {
    /// The viewer's Live TV client: same session, device and token as their Jellyfin client.
    func liveService(for account: Account) -> LiveTVService { LiveTVClient(client: client(for: account)) }

    /// Tunes a channel through the normal player (LIVE-04): PlaybackInfo with the live-open fields, never a guessed URL.
    func tune(_ channel: LiveChannel) {
        guard let account else { return }
        var item = MediaItem(id: channel.id, name: channel.name, type: "TvChannel")
        item.imageTags = channel.imageTags
        player = PlayerRequest(account: account, item: item, fromStart: true)
    }
}

/// LIVE-13: a recording that still runs is watched from its beginning, or as it is on now.
struct StillRecordingQuestion: ViewModifier {
    @ObservedObject var app: AppModel
    func body(content: Content) -> some View {
        content.alert(app.stillRecording.map { LivePresentation.recordingTitle($0.item) } ?? "", isPresented: Binding(get: { app.stillRecording != nil }, set: { if !$0 { app.stillRecording = nil } }),
                      presenting: app.stillRecording) { asked in
            Button(tr("From the start")) { app.play(asked.item, fromStart: true) }
            Button(tr("Watch live")) { app.tune(asked.channel) }
            Button(tr("Cancel"), role: .cancel) {}
        } message: { _ in Text(tr("This is still being recorded.")) }
    }
}

extension LiveChannel {
    /// The channel's number and name for readers, e.g. "Channel 2, Test A".
    var accessibleName: String { number.map { tr("Channel {number}, {name}", ["number": $0, "name": name]) } ?? name }
}

enum LiveFormat {
    /// The device's 12/24-hour preference, app locale and device zone, as all Live TV timestamps use.
    static func time(nowMs: Int64) -> LiveTime {
        let pattern = DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current) ?? "h"
        return LiveTime(twentyFour: !pattern.contains("a"), locale: Words.locale, zone: .current, nowMs: nowMs)
    }

    static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    /// "12:35 – 1:35 AM": the hours alone, where the day is plain from the place it stands in.
    static func hours(_ start: String?, _ end: String?, _ time: LiveTime) -> String {
        guard let from = LiveRules.instant(start), let to = LiveRules.instant(end) else { return tr("Time unavailable") }
        let first = time.clock(ms: from), last = time.clock(ms: to)
        guard let a = first.rangeOfCharacter(from: .whitespaces, options: .backwards), let b = last.rangeOfCharacter(from: .whitespaces, options: .backwards),
              first[a.upperBound...] == last[b.upperBound...] else { return "\(first) – \(last)" }
        return "\(first[..<a.lowerBound]) – \(last)"
    }

    /// The hours, led by the day when it isn't today.
    static func span(_ start: String?, _ end: String?, _ time: LiveTime) -> String {
        guard let from = LiveRules.instant(start) else { return tr("Time unavailable") }
        return (Calendar.current.isDateInToday(Date(timeIntervalSince1970: Double(from) / 1000)) ? "" : day(from) + " · ") + hours(start, end, time)
    }

    /// "Today", "Tomorrow" or a short weekday and date for the guide's day picker.
    static func day(_ ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000)
        let calendar = Calendar.current
        if calendar.isDateInToday(date) { return tr("Today") }
        if calendar.isDateInTomorrow(date) { return tr("Tomorrow") }
        return Words.given(date.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day().locale(Words.locale)))
    }
}

/// Channel logo with the name's initial underneath until a logo really loads (round 3: monogram fallback).
struct LiveChannelMark: View {
    @EnvironmentObject private var app: AppModel
    let channel: LiveChannel
    var size: CGFloat = platformValue(tv: 72, touch: 40)
    var showNumber = true
    @State private var loaded = false

    var body: some View {
        VStack(spacing: 2) {
            ZStack {
                RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Theme.surface)
                if !loaded {
                    Text(String(channel.name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased())
                        .font(.system(size: size * 0.42, weight: .bold, design: .rounded))
                        .foregroundStyle(Theme.muted)
                }
                if let url = logoURL {
                    ArtworkImage(url: url, placeholderSymbol: "tv", contentMode: .fit, fallbackText: "", loaded: $loaded)
                        .padding(4)
                        .opacity(loaded ? 1 : 0)
                }
            }
            .frame(width: size, height: size)
            if showNumber, let number = channel.number {
                Text(number).look(.small, .semibold, digits: true).foregroundStyle(Theme.muted).lineLimit(1)
            }
        }
        .accessibilityHidden(true)
        .onChange(of: logoURL) { loaded = false }
    }

    private var logoURL: URL? {
        // Not shown: Jellyfin image type.
        guard let account = app.account, let tag = channel.imageTags["Primary"] else { return nil }
        // Not shown: Jellyfin image type.
        return app.client(for: account).image(account: account, id: channel.id, type: "Primary", tag: tag, width: Int(size * 3))
    }
}

/// A programme's own picture; else its channel's logo, else the channel's first letter.
struct LivePicture: View {
    @EnvironmentObject private var app: AppModel
    let program: LiveProgram?
    let channel: LiveChannel?
    @State private var loaded = false

    var body: some View {
        Theme.surface
            .aspectRatio(16 / 9, contentMode: .fit)
            .overlay { if !loaded, let channel { LiveChannelMark(channel: channel, size: platformValue(tv: 120, touch: 48), showNumber: false) } }
            .overlay {
                if let url = program.flatMap({ Self.url($0, app: app) }) {
                    ArtworkImage(url: url, placeholderSymbol: "tv", fallbackText: "", loaded: $loaded).opacity(loaded ? 1 : 0)
                }
            }
            .accessibilityHidden(true)
    }

    static func url(_ program: LiveProgram, app: AppModel) -> URL? {
        guard let account = app.account else { return nil }
        // Not shown: Jellyfin image types.
        let pick = ["Thumb", "Primary"].compactMap { type in program.imageTags[type].map { (type, $0) } }.first ?? program.backdropImageTags.first.map { ("Backdrop", $0) }
        return pick.flatMap { app.client(for: account).image(account: account, id: program.id, type: $0.0, tag: $0.1, width: platformValue(tv: 840, touch: 600)) }
    }
}

/// A schedule or recording status in its tone (LIVE-08). Each badge owns both colours, so a focused TV row can't
/// invert its text onto it.
struct LiveStatusBadge: View {
    let label: String
    let tone: RecordingTone

    var body: some View {
        HStack(spacing: 5) {
            switch tone {
            case .live: Circle().fill(Self.liveRed).frame(width: 7, height: 7)
            case .error: Image(systemName: "exclamationmark.triangle.fill").look(.small)
            default: EmptyView()
            }
            Text(label).lineLimit(1)
        }
        .look(.small, .semibold)
        .padding(.horizontal, 8).padding(.vertical, 3)
        .foregroundStyle(foreground)
        .background(Capsule().fill(background))
        .accessibilityElement(children: .combine)
    }

    static let liveRed = Color(red: 1.0, green: 0.42, blue: 0.42)

    private var foreground: Color {
        switch tone {
        case .error: return Color(red: 1.0, green: 0.85, blue: 0.84)
        case .live: return .white
        case .muted: return Color(white: 0.82)
        case .neutral: return Color(white: 0.95)
        }
    }

    private var background: Color {
        switch tone {
        case .error: return Color(red: 0.55, green: 0.10, blue: 0.10)
        case .live: return Color(red: 0.36, green: 0.10, blue: 0.14)
        case .muted: return Color(white: 0.30)
        case .neutral: return Color(red: 0.20, green: 0.23, blue: 0.33)
        }
    }
}

/// Stale, offline and failed-read notices (LIVE-11, round 3): a warning glyph, readable text and a real Retry.
struct LiveWarning: View {
    let text: String
    var retry: (() -> Void)?

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Theme.warning)
            Text(text).look(platformValue(tv: .body, touch: .facts)).foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            if let retry {
                Button(tr("Retry"), action: retry)
                    #if os(tvOS)
                    .secondaryAction()
                    #else
                    .buttonStyle(.bordered)
                    #endif
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.warning.opacity(0.18)))
        .accessibilityElement(children: .contain)
    }
}

/// The shared empty-state: icon, heading, a readable explanation and one real action (round 3).
struct LiveEmptyView: View {
    let presentation: LiveEmptyPresentation
    let act: (LiveEmptyAction) -> Void
    /// Held here and not by the page, which opens others: with it there, a question over one of those never appeared and the page
    /// laid itself out for ever.
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Image(systemName: "tv").font(.system(size: platformValue(tv: 52, touch: 36), weight: .light)).foregroundStyle(Theme.muted)
                .accessibilityHidden(true)
            Text(presentation.title).look(platformValue(tv: .rowHeading, touch: .button))
                .accessibilityAddTraits(.isHeader)
            Text(presentation.body).look(platformValue(tv: .body, touch: .facts)).foregroundStyle(Theme.muted)
                .frame(maxWidth: platformValue(tv: 900, touch: 520), alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            Button(presentation.action.label) { if presentation.action == .back { dismiss() } else { act(presentation.action) } }.primaryAction().padding(.top, 4)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Theme.gutter)
        .padding(.vertical, platformValue(tv: 40, touch: 24))
        #if os(tvOS)
        // Down from any tab reaches the button, wherever it stands.
        .focusSection()
        #endif
    }
}

/// A row or a guide cell under the remote: filled white, as every row in the app.
#if os(tvOS)
struct LiveTVRowStyle: ButtonStyle {
    var corner: CGFloat = 14
    /// On now, among what comes later.
    var raised = false
    func makeBody(configuration: Configuration) -> some View { LiveTVRowBody(configuration: configuration, corner: corner, raised: raised) }
}

private struct LiveTVRowBody: View {
    let configuration: ButtonStyleConfiguration
    let corner: CGFloat
    let raised: Bool
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    var body: some View {
        configuration.label
            .foregroundStyle(focused ? Theme.onFocused : Theme.text)
            .environment(\.liveFocused, focused)
            .background(RoundedRectangle(cornerRadius: corner, style: .continuous).fill(focused ? Theme.focused : raised ? Theme.raised : Theme.surface))
            .opacity(enabled ? (configuration.isPressed ? 0.85 : 1) : 0.5)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}
#endif

private struct LiveFocusedKey: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// Set inside a focused tvOS Live TV row, so secondary text can follow the inverted colours.
    var liveFocused: Bool {
        get { self[LiveFocusedKey.self] }
        set { self[LiveFocusedKey.self] = newValue }
    }
}

/// Secondary text that stays readable on a focused (white) tvOS row.
struct LiveSecondary: View {
    let text: String
    var lines = 1
    var small = false
    @Environment(\.liveFocused) private var focused
    var body: some View {
        Text(text).look(small ? .small : platformValue(tv: .body, touch: .facts))
            .foregroundStyle(focused ? Theme.onFocused.opacity(0.7) : Theme.muted)
            .lineLimit(lines)
    }
}

/// The route target: Live TV for whoever is signed in now.
struct LiveTVRoute: View {
    @EnvironmentObject private var app: AppModel
    var body: some View {
        if let account = app.account { LiveTVScreen(account: account) }
    }
}

/// The Live TV card beside the libraries (LIVE-01): the same 16:9 tile, a TV glyph and the name.
struct LiveTVTile: View {
    var width: CGFloat? = platformValue(tv: 420, touch: 220)

    var body: some View {
        #if os(tvOS)
        NavigationLink(value: Route.liveTV) { tile }.buttonStyle(.lookCard)
        #else
        NavigationLink(value: Route.liveTV) { tile.clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)) }.buttonStyle(.plain)
        #endif
    }

    private var tile: some View {
        base
            .background(Theme.surface)
            .overlay(alignment: platformValue(tv: .center, touch: .topTrailing)) {
                Image(systemName: "tv.and.mediabox").font(platformValue(tv: .system(size: 64, weight: .light), touch: .title2)).foregroundStyle(Theme.muted)
                    .padding(platformValue(tv: 0, touch: 14))
            }
            .overlay(alignment: .bottomLeading) {
                Text(tr("Live TV")).look(.button).foregroundStyle(Color.primary).padding(platformValue(tv: 20, touch: 12))
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr("Live TV"))
            .accessibilityAddTraits(.isButton)
    }

    @ViewBuilder private var base: some View {
        if let width {
            Color.clear.frame(width: width, height: width * 9 / 16)
        } else {
            Color.clear.aspectRatio(16 / 9, contentMode: .fit).frame(maxWidth: .infinity)
        }
    }
}
