// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// SET-25: the groups of Settings, in the order every platform shows them.
enum SettingsGroup: String, CaseIterable, Identifiable, Hashable {
    case account, home, appearance, playback, subtitles, sound, downloads, devices, help
    var id: String { rawValue }

    /// Apple TV gives no app storage that lasts, so there is nothing to set about downloads there.
    static var shown: [SettingsGroup] { allCases.filter { $0 != .downloads || Downloads.supported } }

    var title: String {
        switch self {
        case .account: return "Account"
        case .home: return "Home"
        case .appearance: return "Appearance"
        case .playback: return "Playback"
        case .subtitles: return "Subtitles & languages"
        case .sound: return "Sound & picture"
        case .downloads: return "Downloads"
        case .devices: return "Devices & services"
        case .help: return "Help & about"
        }
    }

    /// What is inside, on the list a phone shows first.
    var inside: String {
        switch self {
        case .account: return "Switch user, PIN, sign out"
        case .home: return "Rows, Next up, Latest"
        case .appearance: return "Theme, logos, ticks"
        case .playback: return "Quality, mobile data, skipping, what plays next"
        case .subtitles: return "Size and look, spoken language"
        case .sound: return "Speakers, receivers, HDR"
        case .downloads: return "Wi-Fi only, space, what's saved"
        case .devices: return "This device, requests"
        case .help: return "What this device can play, support, version"
        }
    }

    var symbol: String {
        switch self {
        case .account: return "person"
        case .home: return "house"
        case .appearance: return "circle.lefthalf.filled"
        case .playback: return "play"
        case .subtitles: return "captions.bubble"
        case .sound: return "speaker.wave.2"
        case .downloads: return "arrow.down.to.line"
        case .devices: return "tv"
        case .help: return "questionmark.circle"
        }
    }
}

#if os(iOS)
/// The Settings tab. A phone lists the groups and opens each on its own page; where there is room the groups stay at the
/// start and the open one sits beside them.
struct SettingsTab: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.dynamicTypeSize) private var textSize
    @StateObject private var choices = AccountChoices()
    @State private var open: SettingsGroup = DebugSettings.group ?? .account

    var body: some View {
        if width == .regular && !textSize.isAccessibilitySize { panes } else {
            RoutedStack { SettingsGroupList(choices: choices) }
        }
    }

    private var panes: some View {
        HStack(alignment: .top, spacing: 0) {
            Spacer(minLength: 0)
            ScrollView {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Settings").font(.largeTitle.weight(.bold)).padding(.horizontal, 16).padding(.bottom, 12)
                        .accessibilityAddTraits(.isHeader)
                    ForEach(SettingsGroup.shown) { group in groupTab(group) }
                }
                .padding(.leading, 20).padding(.top, 20)
            }
            .frame(width: 310)
            RoutedStack(bars: false) {
                SettingsGroupPage(group: open, choices: choices).environment(\.settingsPane, true)
            }
            .id(open)
            .frame(maxWidth: 760)
            Spacer(minLength: 0)
        }
        .pageBackground()
        .modifier(PlayingBars())
    }

    private func groupTab(_ group: SettingsGroup) -> some View {
        Button { open = group } label: {
            HStack(spacing: 14) {
                Image(systemName: group.symbol).font(.title3).frame(width: 28).accessibilityHidden(true)
                Text(group.title).font(.body.weight(group == open ? .semibold : .regular))
                Spacer(minLength: 0)
            }
            .foregroundStyle(group == open ? Theme.onSelected : .primary)
            .padding(.horizontal, 16)
            .frame(minHeight: 50)
            .background(Capsule().fill(group == open ? Theme.selected : .clear))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
        .accessibilityAddTraits(group == open ? .isSelected : [])
    }
}

private struct SettingsGroupList: View {
    @ObservedObject var choices: AccountChoices
    @State private var shown: SettingsGroup? = DebugSettings.group

    var body: some View {
        List {
            ForEach(SettingsGroup.shown) { group in
                NavigationLink(value: group) {
                    HStack(spacing: 16) {
                        Image(systemName: group.symbol).font(.title3).foregroundStyle(Theme.accent).frame(width: 28)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(group.title)
                            Text(group.inside).font(.footnote).foregroundStyle(Theme.muted)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
            .listRowBackground(Theme.surface)
        }
        .scrollContentBackground(.hidden)
        .pageBackground()
        .navigationTitle("Settings")
        .navigationDestination(for: SettingsGroup.self) { SettingsGroupPage(group: $0, choices: choices) }
        .navigationDestination(item: $shown) { SettingsGroupPage(group: $0, choices: choices) }
    }
}
#else
/// Settings on Apple TV: moving through the groups shows each beside the list; Right or a click goes in, and Left or Back
/// comes out to the group it belongs to.
struct SettingsTab: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var choices = AccountChoices()
    @ObservedObject private var seerr = SeerrRowFocus.shared
    @State private var open: SettingsGroup = DebugSettings.group ?? .account
    @FocusState private var focus: SettingsGroup?
    @Namespace private var page
    @Environment(\.resetFocus) private var resetFocus

    var body: some View { RoutedStack { panes } }

    private var panes: some View {
        HStack(alignment: .top, spacing: 56) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Settings").font(.title2.weight(.bold)).padding(.horizontal, TVRow.inset).padding(.bottom, 20)
                    .accessibilityAddTraits(.isHeader)
                ForEach(SettingsGroup.shown) { group in
                    Button { resetFocus(in: page) } label: {
                        HStack(spacing: 22) {
                            Image(systemName: group.symbol).font(.callout).frame(width: 40).accessibilityHidden(true)
                            Text(group.title).font(.callout.weight(.medium)).lineLimit(1)
                        }
                    }
                    .buttonStyle(TVRowStyle(selected: group == open, dims: false))
                    .focused($focus, equals: group)
                    // From a page, only its own group takes the focus, so going back never opens another one.
                    .disabled(focus == nil && group != open)
                    .accessibilityAddTraits(group == open ? .isSelected : [])
                }
            }
            .frame(width: 460)
            .focusSection()
            SettingsGroupPage(group: open, choices: choices)
                .id(open)
                .frame(maxWidth: 1120)
                .focusScope(page)
                .focusSection()
                .onExitCommand { focus = open }
            Spacer(minLength: 0)
        }
        .padding(.top, 40)
        .padding(.horizontal, Theme.gutter - TVRow.inset)
        .ignoresSafeArea(edges: [.horizontal, .bottom])
        .pageBackground()
        .onChange(of: focus) { _, group in if let group { open = group } }
        .onChange(of: seerr.wanted, initial: true) { _, wanted in if wanted { open = .devices } }
    }
}
#endif

/// Debug builds can open Settings on one group (PICTURESHOW_SETTINGS=playback), so each can be looked at headlessly.
enum DebugSettings {
    static var group: SettingsGroup? {
        #if DEBUG
        ProcessInfo.processInfo.environment["PICTURESHOW_SETTINGS"].flatMap(SettingsGroup.init(rawValue:))
        #else
        nil
        #endif
    }
}

struct LicenseView: View {
    private var text: String {
        Bundle.main.url(forResource: "MPL-2.0", withExtension: "txt").flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "Mozilla Public License 2.0"
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Pictureshow is licensed under the Mozilla Public License 2.0. Copyright Legitimate LLC.").font(.headline)
                Text(text).font(.system(.footnote, design: .monospaced))
            }
            .padding(Theme.gutter)
            #if os(tvOS)
            .focusable()
            #endif
        }
        .navigationTitle("License")
        .pageBackground()
    }
}
