// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

struct SettingsView: View {
    @EnvironmentObject private var app: AppModel
    @AppStorage("remoteBitrateMbps") private var away = 20
    @AppStorage("meteredBitrateMbps") private var metered = 4
    @AppStorage("autoAdjustQuality") private var automaticQuality = true
    @AppStorage("rewindSeconds") private var rewind = 0
    @AppStorage("maxAudioChannels") private var channels = 0
    @AppStorage("foreground") private var color = "System"
    @AppStorage("edge") private var edge = "System"
    @AppStorage("position") private var position = "Authored"
    @AppStorage("overrideEmbedded") private var overrideEmbedded = false
    @State private var signOutAccount: Account?
    @ObservedObject private var viewing = ViewingSettings.shared

    #if os(tvOS)
    @ObservedObject private var seerrRowFocus = SeerrRowFocus.shared
    #endif

    var body: some View {
        #if os(tvOS)
        ScrollViewReader { proxy in
            form.task(id: seerrRowFocus.wanted) {
                guard seerrRowFocus.wanted else { return }
                try? await Task.sleep(for: .milliseconds(250))
                proxy.scrollTo(SeerrRowFocus.rowID, anchor: .center)
            }
        }
        #else
        form
        #endif
    }

    private var form: some View {
        Form {
            accounts
            ProfilePinSettingsSection()
            Section {
                NavigationLink("Customize Home") { HomeEditor() }
                Toggle("Separate Next up row", isOn: Binding(
                    get: { !app.homeLayout.mergeWatching },
                    set: { separate in Task { await app.setSeparateNextUp(separate) } }
                ))
                .disabled(app.homeLayoutSaving)
                if let error = app.homeLayoutError {
                    Text("Couldn't save or load Home settings: \(error)").font(.footnote).foregroundStyle(Theme.warning)
                    Button("Retry") { Task { await app.retryHomeLayout() } }
                }
            } header: { Text("Home") } footer: {
                Text(app.homeLayout.mergeWatching ? "Next up appears in Continue watching, captioned Next." : "Continue watching and Next up appear in separate rows.")
            }
            .task(id: app.account?.key) {
                await app.retryHomeLayout()
            }
            #if os(iOS)
            Section("Appearance") {
                SettingsChoice("Theme", selection: $app.preferences.appearance, options: Appearance.allCases.map { ($0, $0.title) })
            }
            #else
            screensaver
            #endif
            playback
            Section("Subtitles & languages") {
                SettingsChoice("Size", selection: $app.preferences.playback.subtitleSize, options: SubtitleSize.allCases.map { ($0, sizeTitle($0)) })
                SettingsChoice("Background", selection: $app.preferences.playback.subtitleBackground,
                               options: SubtitleBackground.allCases.map { ($0, backgroundTitle($0)) })
                SettingsChoice("Color", selection: $color, options: ["System", "White", "Yellow", "Green", "Cyan", "Black"].map { ($0, $0) })
                SettingsChoice("Edge", selection: $edge, options: ["System", "None", "Outline", "Shadow"].map { ($0, $0) })
                SettingsChoice("Position", selection: $position, options: ["Authored", "Bottom", "Middle", "Top"].map { ($0, $0) })
                Toggle("Override embedded styles", isOn: $overrideEmbedded)
            }
            LanguageSection()
            Section("Sound & picture") {
                SettingsChoice("Audio channels", selection: $channels, options: [(0, "Automatic"), (2, "Stereo"), (6, "5.1")])
                LabeledContent("Audio passthrough", value: "Set by \(DeviceIdentity.systemName)")
                Text(Self.passthroughCaption).font(.footnote).foregroundStyle(Theme.muted)
                MusicQualitySection()
            }
            Section("Downloads") {
                #if os(iOS)
                NavigationLink("Manage downloads") { DownloadsView() }
                #else
                NavigationLink("Downloads on other devices") { DownloadsUnsupportedView() }
                #endif
            }
            Section("Devices & services") {
                NavigationLink(DeviceIdentity.thisDevice) { DeviceInfoView() }
            }
            SeerrSettingsSection()
            Section("Help & about") {
                NavigationLink("About Pictureshow") { AboutView() }
                NavigationLink("Support Pictureshow") { SupportView() }
            }
        }
        .confirmSignOut(account: $signOutAccount)
        #if os(iOS)
        .navigationTitle("Settings")
        .scrollContentBackground(.hidden)
        .pageBackground()
        #endif
    }

    private var accounts: some View {
        Section {
            ForEach(app.accounts, id: \.key) { account in
                Button { app.select(account) } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(account.username).font(.body.weight(.semibold))
                            Text(account.isSignedIn ? account.server.name : "\(account.server.name) · Signed out · Sign in again")
                                .font(.caption).foregroundStyle(account.isSignedIn ? Theme.muted : Theme.accent)
                        }
                        Spacer()
                        if account.key == app.account?.key { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                        else if !account.isSignedIn { Image(systemName: "chevron.right").foregroundStyle(Theme.muted) }
                    }
                    .contentShape(Rectangle())
                }
                .accessibilityAddTraits(account.key == app.account?.key ? .isSelected : [])
                .accessibilityHint(account.isSignedIn ? "" : "Signed out. Opens sign-in.")
                #if os(iOS)
                .buttonStyle(.plain)
                .swipeActions {
                    Button("Remove", role: .destructive) { app.remove(account) }
                    if account.isSignedIn { Button("Sign out") { signOutAccount = account }.tint(.orange) }
                }
                #endif
                .contextMenu {
                    if account.isSignedIn { Button("Sign out", role: .destructive) { signOutAccount = account } }
                    Button("Remove from this device", role: .destructive) { app.remove(account) }
                }
            }
            Button { app.addingAccount = true } label: { Label("Add account", systemImage: "person.badge.plus") }
            #if os(iOS)
            if let account = app.account, account.isSignedIn {
                // AUTH-15: approve the code a TV shows, so nobody types a password with a remote.
                NavigationLink { QuickConnectApproveView(account: account) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Label("Approve a TV sign-in", systemImage: "tv.badge.wifi")
                        Text("Enter the code a TV shows to sign it in as you").font(.caption).foregroundStyle(Theme.muted)
                    }
                }
            }
            #endif
            if let account = app.account {
                Button(role: .destructive) { signOutAccount = account } label: { DestructiveLabel("Sign out of \(account.username)", systemImage: "rectangle.portrait.and.arrow.right") }
            }
        } header: {
            #if os(tvOS)
            // tvOS pins a navigation title in place while a Form scrolls under it, so it drew over the rows. Like Home
            // and Libraries, the TV page title is part of the content and scrolls away with it.
            VStack(alignment: .leading, spacing: 28) {
                Text("Settings").font(.title2.weight(.bold)).foregroundStyle(.primary).textCase(nil)
                    .accessibilityAddTraits(.isHeader)
                Text("Account")
            }
            #else
            Text("Account")
            #endif
        } footer: {
            Text("Each account keeps its own watch history. Switching doesn't sign anyone out, and a signed-out account stays here until you remove it.")
        }
    }

    private var qualityChoices: [(Int, String)] {
        PlaybackQuality.choices.map { ($0 ?? 0, $0.map { "Up to \($0) Mbps" } ?? "Best available") }
    }

    private var playback: some View {
        Section {
            SettingsChoice("Home quality", selection: $app.preferences.playback.bitrateMbps,
                           options: PlaybackPreferences.bitrates.map { value in (value, value.map { "Up to \($0) Mbps" } ?? "Best available") })
            SettingsChoice("Away quality", selection: $away, options: qualityChoices)
            SettingsChoice("Metered quality", selection: $metered, options: qualityChoices)
            Toggle("Lower quality on slow connections", isOn: $automaticQuality)
            SettingsChoice("Rewind on resume", selection: $rewind,
                           options: [0, 5, 10, 15, 30].map { ($0, $0 == 0 ? "Off" : "\($0) seconds") })
            NavigationLink("Skip segments") {
                Form {
                    ForEach([SegmentType.intro, .outro, .recap, .preview, .commercial], id: \.self) { type in
                        SettingsChoice(segmentTitle(type), selection: segmentBinding(type), options: [
                            (SegmentMode.ask, "Show a Skip button"), (SegmentMode.automatic, "Skip automatically"), (SegmentMode.off, "Don't skip")
                        ])
                    }
                }.navigationTitle("Skip segments")
            }
            // PLAY-30: Off is the old "don't play the next episode automatically".
            VStack(alignment: .leading, spacing: 4) {
                SettingsChoice("Next episode countdown", selection: Binding(
                    get: { app.preferences.autoplayNextEpisode ? viewing.countdownSeconds : 0 },
                    set: { seconds in
                        app.preferences.autoplayNextEpisode = seconds > 0
                        if seconds > 0 { viewing.countdownSeconds = seconds }
                    }), options: ViewingSettings.countdownChoices.map { ($0, ViewingSettings.countdownTitle($0)) })
                Text(ViewingSettings.countdownDetail(app.preferences.autoplayNextEpisode ? viewing.countdownSeconds : 0)).font(.footnote).foregroundStyle(Theme.muted)
            }
            VStack(alignment: .leading, spacing: 4) {
                SettingsChoice("Ask if I'm still watching", selection: $viewing.stillWatching,
                               options: StillWatching.allCases.map { ($0, ViewingSettings.stillWatchingTitle($0)) })
                Text(ViewingSettings.stillWatchingDetail(viewing.stillWatching)).font(.footnote).foregroundStyle(Theme.muted)
            }
            VStack(alignment: .leading, spacing: 4) {
                Toggle("Conversion notice", isOn: $app.preferences.playback.showConversionNotice)
                Text("Shows a short note when the server has to convert a video for this \(DeviceIdentity.name).")
                    .font(.footnote).foregroundStyle(Theme.muted)
            }
        } header: {
            Text("Playback")
        } footer: {
            Text("Metered quality applies on cellular and low data connections. A quality choice made in the player takes priority.")
        }
    }

    #if os(tvOS)
    /// SAVER-01: Apple TV lets no app replace the system screensaver, so this one runs inside Pictureshow.
    private var screensaver: some View {
        Section {
            SettingsChoice("Screensaver", selection: $viewing.screensaverMinutes,
                           options: Discovery.screensaverMinutes.map { ($0, ViewingSettings.screensaverTitle($0)) })
            SettingsChoice("Screensaver ratings", selection: $viewing.screensaverMaxAge,
                           options: ([nil] + Discovery.screensaverAges.map(Optional.some)).map { ($0, ViewingSettings.ageTitle($0)) })
            .disabled(viewing.screensaverMinutes == 0)
        } header: {
            Text("Appearance")
        } footer: {
            Text("Shows backdrops from your libraries and the time when nothing has been pressed for a while in Pictureshow. With a rating limit, only titles rated for those ages appear. Apple TV's own screensaver still follows Settings > General > Screen Saver.")
        }
    }
    #endif

    @MainActor private static var passthroughCaption: String {
        #if os(tvOS)
        "Apple TV sends Dolby Digital and Dolby Atmos to your receiver when it can. Change it in Settings > Video and Audio."
        #else
        "\(DeviceIdentity.systemName) decides how sound reaches your speakers, headphones or AirPlay receiver."
        #endif
    }

    private func segmentBinding(_ type: SegmentType) -> Binding<SegmentMode> {
        Binding(get: { app.preferences.playback.segmentModes[type] ?? .ask },
                set: { app.preferences.playback.segmentModes[type] = $0 })
    }

    private func segmentTitle(_ type: SegmentType) -> String {
        switch type {
        case .intro: return "Intros"
        case .outro: return "Credits"
        case .recap: return "Recaps"
        case .preview: return "Previews"
        case .commercial: return "Commercials"
        case .unknown: return "Other"
        }
    }

    private func sizeTitle(_ size: SubtitleSize) -> String {
        switch size { case .system: return "System"; case .small: return "Small"; case .normal: return "Normal"; case .large: return "Large"; case .extraLarge: return "Extra large" }
    }

    private func backgroundTitle(_ background: SubtitleBackground) -> String {
        switch background { case .system: return "System"; case .none: return "None"; case .shadow: return "Shadow"; case .box: return "Box" }
    }
}

/// Audio and subtitle language preferences live on the server, so every Jellyfin app the viewer uses agrees.
struct LanguageSection: View {
    @EnvironmentObject private var app: AppModel
    @State private var configuration: UserConfiguration?
    @State private var loadError: String?
    @State private var saveError: String?
    @State private var saving = false
    @State private var attempt = 0

    private static let languages: [(code: String, name: String)] = {
        let codes = ["eng", "spa", "fre", "ger", "ita", "por", "jpn", "kor", "chi", "rus", "ara", "hin", "dut", "swe", "nor", "dan", "fin", "pol", "tur", "heb", "tha", "vie", "ind", "ukr", "ces", "gre", "hun", "ron"]
        return codes.map { code in (code, Locale.current.localizedString(forLanguageCode: code) ?? code) }.sorted { $0.name < $1.name }
    }()

    var body: some View {
        Section {
            if let configuration {
                SettingsChoice("Audio language", selection: binding("AudioLanguagePreference", configuration.audioLanguage),
                               options: [("", "No preference")] + Self.languages.map { ($0.code, $0.name) })
                SettingsChoice("Subtitle language", selection: binding("SubtitleLanguagePreference", configuration.subtitleLanguage),
                               options: [("", "No preference")] + Self.languages.map { ($0.code, $0.name) })
                SettingsChoice("Subtitles", selection: binding("SubtitleMode", configuration.subtitleMode), options: [
                    ("Default", "Default"), ("Always", "Always on"), ("OnlyForced", "Only forced"),
                    ("Smart", "When audio is another language"), ("None", "Off"),
                ])
                if let saveError {
                    Text("Couldn't save: \(saveError). Your previous choice is kept.").font(.footnote).foregroundStyle(Theme.warning)
                }
            } else if let loadError {
                Text("Couldn't load your language settings: \(loadError)").foregroundStyle(Theme.warning)
                Button("Retry") { self.loadError = nil; attempt += 1 }
            } else {
                LabeledContent("Languages", value: "Loading…")
            }
        } header: {
            EmptyView()
        } footer: {
            Text("Saved to your Jellyfin account, so other Jellyfin apps use them too.")
        }
        .disabled(saving)
        .task(id: "\(app.account?.key ?? "")#\(attempt)") {
            guard let account = app.account, let client = app.client else { return }
            configuration = nil
            do { configuration = try await client.configuration(account: account) }
            catch ClientError.invalidCredentials { app.expire(account) }
            catch is CancellationError {}
            catch { loadError = error.localizedDescription }
        }
    }

    private func binding(_ field: String, _ value: String) -> Binding<String> {
        Binding(get: { value }, set: { newValue in
            guard let current = configuration, let updated = try? current.withPreference(field, value: newValue) else { return }
            configuration = updated
            saveError = nil
            saving = true
            Task {
                defer { saving = false }
                guard let account = app.account, let client = app.client else { return }
                do { try await client.saveConfiguration(account: account, configuration: updated) }
                catch ClientError.invalidCredentials { configuration = current; app.expire(account) }
                catch { saveError = error.localizedDescription; configuration = current }
            }
        })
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

/// MUS-06: the local Music quality choice. It applies from the next track opened.
struct MusicQualitySection: View {
    @State private var quality = MusicSettings.quality
    var body: some View {
        Group {
            SettingsChoice("Music quality", selection: $quality, options: MusicQuality.choices.map { ($0, MusicSettings.label($0)) })
            .onChange(of: quality) { _, value in MusicSettings.quality = value }
        }
    }
}

/// A settings choice. iPhone and iPad show the system picker. Apple TV's pushed picker pages opened blank on tvOS 27
/// (the automatic and navigation-link styles alike, and Menu there then left the app), so on Apple TV the row opens our
/// own list, with a checkmark on the current choice; picking one goes back.
struct SettingsChoice<Value: Hashable>: View {
    let title: String
    @Binding var selection: Value
    let options: [(Value, String)]

    init(_ title: String, selection: Binding<Value>, options: [(Value, String)]) {
        self.title = title; _selection = selection; self.options = options
    }

    var body: some View {
        #if os(tvOS)
        NavigationLink {
            SettingsChoiceList(title: title, selection: $selection, options: options)
        } label: {
            LabeledContent(title, value: options.first { $0.0 == selection }?.1 ?? "")
        }
        #else
        Picker(title, selection: $selection) {
            ForEach(options.indices, id: \.self) { index in Text(options[index].1).tag(options[index].0) }
        }
        #endif
    }
}

#if os(tvOS)
private struct SettingsChoiceList<Value: Hashable>: View {
    let title: String
    @Binding var selection: Value
    let options: [(Value, String)]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List {
            Section {
                ForEach(options.indices, id: \.self) { index in
                    let option = options[index]
                    Button {
                        selection = option.0
                        dismiss()
                    } label: {
                        HStack {
                            Text(option.1)
                            Spacer()
                            if option.0 == selection { Image(systemName: "checkmark").accessibilityHidden(true) }
                        }
                    }
                    .accessibilityAddTraits(option.0 == selection ? .isSelected : [])
                }
            } header: {
                // As on the Settings page, the title is content, not a pinned navigation title.
                Text(title).font(.title2.weight(.bold)).foregroundStyle(.primary).textCase(nil).accessibilityAddTraits(.isHeader)
            }
        }
    }
}
#endif
