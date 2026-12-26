// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// SET-25: the groups of Settings, in the order every platform shows them.
extension SettingsGroup {
    /// Apple TV gives no app storage that lasts, so there is nothing to set about downloads there.
    static var shown: [SettingsGroup] { shown(downloads: Downloads.supported) }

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
                    Text(tr("Settings")).look(.pageName).padding(.horizontal, 16).padding(.bottom, 12)
                        .accessibilityAddTraits(.isHeader)
                    ForEach(SettingsGroup.shown) { group in groupTab(group) }
                }
                .padding(.leading, 20).padding(.top, 20)
            }
            .frame(width: 310)
            RoutedStack(bars: false) {
                SettingsGroupPage(group: open, choices: choices)
            }
            .environment(\.settingsPane, true)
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
                Image(systemName: group.symbol).look(.rowHeading, .medium).frame(width: 28)
                    .foregroundStyle(group == open ? Theme.amber : Theme.muted).accessibilityHidden(true)
                Text(group.title).look(.body, group == open ? .semibold : .regular)
                Spacer(minLength: 0)
            }
            .foregroundStyle(Theme.text)
            .padding(.horizontal, 16)
            .frame(minHeight: 50)
            .background(Capsule().fill(group == open ? Theme.surface : .clear))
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
    /// The pictures grow with the words beside them.
    @ScaledMetric(relativeTo: .title3) private var pictureWidth = 28.0
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        List {
            ForEach(SettingsGroup.shown) { group in
                NavigationLink(value: group) {
                    HStack(spacing: 16) {
                        // The largest letters need the whole line.
                        if !textSize.isAccessibilitySize {
                            Image(systemName: group.symbol).look(.rowHeading, .medium).foregroundStyle(Theme.muted).frame(width: pictureWidth)
                                .accessibilityHidden(true)
                        }
                        Text(group.title).look(.body, .medium)
                    }
                    // A name over two lines reads as one row, not as two.
                    .padding(.vertical, textSize.isAccessibilitySize ? 14 : 0)
                    .frame(minHeight: DesignTokens.settingsRow)
                }
            }
            .listRowBackground(Color.clear).listRowSeparator(.hidden).listRowInsets(EdgeInsets(top: 0, leading: Theme.gutter, bottom: 0, trailing: Theme.gutter))
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .pageBackground()
        .navigationTitle(tr("Settings"))
        .navigationDestination(for: SettingsGroup.self) { SettingsGroupPage(group: $0, choices: choices).modifier(MiniPlayerClearance()) }
        .navigationDestination(item: $shown) { SettingsGroupPage(group: $0, choices: choices).modifier(MiniPlayerClearance()) }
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
                Text(tr("Settings")).look(.pageName).padding(.horizontal, TVRow.inset).padding(.bottom, 20)
                    .accessibilityAddTraits(.isHeader)
                ForEach(SettingsGroup.shown) { group in
                    Button { resetFocus(in: page) } label: {
                        Label {
                            Text(group.title).look(.body).lineLimit(1)
                        } icon: { Image(systemName: group.symbol).look(.body).frame(width: 48).accessibilityHidden(true) }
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
        // Hung from the top: a list taller than its room must not push the page over both edges.
        .frame(minHeight: 0, maxHeight: .infinity, alignment: .top)
        .padding(.top, 10)
        .padding(.horizontal, Theme.gutter - TVRow.inset)
        .ignoresSafeArea(edges: .horizontal)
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
    var title: String?
    var file = "MPL-2.0"
    var words: String?
    private var parts: [String] {
        let text = Bundle.main.url(forResource: file, withExtension: "txt").flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
        return text.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n\n").map { $0.trimmingCharacters(in: .newlines) }.filter { !$0.isEmpty }
    }
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: platformValue(tv: 0, touch: 14)) {
                Text(words ?? tr("Pictureshow is licensed under the Mozilla Public License 2.0. Copyright Legitimate LLC.")).look(.button).padding(.bottom, 12)
                ForEach(Array(parts.enumerated()), id: \.offset) { _, part in
                    Text(part).look(.small).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, alignment: .leading)
                        #if os(tvOS)
                        .padding(.vertical, 10).padding(.horizontal, TVRow.inset).modifier(TVReadable()).padding(.horizontal, -TVRow.inset)
                        #endif
                }
            }
            .frame(maxWidth: 1100, alignment: .leading)
            .padding(Theme.gutter)
        }
        // For translators: heading of the screen that shows an open-source software license.
        .navigationTitle(title ?? tr("License"))
        .pageBackground()
    }
}
