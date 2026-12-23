// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// One group's page. The rows and their words follow Android's, so a viewer finds the same thing in the same place.
struct SettingsGroupPage: View {
    @EnvironmentObject private var app: AppModel
    let group: SettingsGroup
    @ObservedObject var choices: AccountChoices

    var body: some View {
        SettingsPage(title: platformValue(tv: nil, touch: group.title)) {
            switch group {
            case .account: AccountRows()
            case .home: HomeRows(choices: choices)
            case .appearance: AppearanceRows()
            case .playback: PlaybackRows()
            case .subtitles: SubtitleRows(choices: choices)
            case .sound: SoundRows()
            case .downloads: DownloadRows()
            case .devices: DeviceRows()
            case .help: HelpRows()
            }
        }
        .task(id: app.account?.key) {
            if group == .home { await app.retryHomeLayout() }
            if group == .home || group == .subtitles { await choices.load(app) }
        }
    }
}

// MARK: - Account

private struct AccountRows: View {
    @EnvironmentObject private var app: AppModel
    @State private var signOutAccount: Account?

    var body: some View {
        if let account = app.account {
            let server = account.server.displayName(among: app.servers)
            SettingsBlock {
                SettingsNote(server.map { "Signed in as \(account.username) on \($0)" } ?? "Signed in as \(account.username)")
                SettingsLink("Switch user", note: app.accounts.count > 1 ? "\(app.accounts.count) users on this device." : "Add someone else who watches here.") { AccountsPage() }
                #if os(iOS)
                if account.isSignedIn {
                    // AUTH-15: approve the code a TV shows, so nobody types a password with a remote.
                    SettingsLink("Approve a TV sign-in", note: "Enter the code a TV shows to sign it in as you.") {
                        QuickConnectApproveView(account: account)
                    }
                }
                #endif
            }
            ProfilePinSettingsSection()
            SettingsBlock {
                SettingsFact("Your server", [server, Self.address(account.server), account.server.version.nilIfBlank.map { "Jellyfin " + $0 }]
                    .compactMap { $0 }.joined(separator: " · "))
                SettingsButton("Sign out", role: .destructive) { signOutAccount = account }
            }
            .confirmSignOut(account: $signOutAccount)
        }
    }

    private static func address(_ server: Server) -> String {
        let text = server.url.absoluteString
        return text.hasSuffix("/") ? String(text.dropLast()) : text
    }
}

/// Everyone who watches on this device: choose one, add one, or take one off it.
struct AccountsPage: View {
    @EnvironmentObject private var app: AppModel
    /// Set where this page is a place of its own (Apple TV's side bar) rather than part of Settings.
    var settings: (() -> Void)?
    @State private var signOutAccount: Account?

    var body: some View {
        SettingsPage(title: "Who's watching?") {
            SettingsBlock {
                ForEach(app.accounts, id: \.key) { row($0) }
                SettingsButton("Add account") { app.addingAccount = true }
            }
            SettingsBlock {
                if let settings { SettingsButton("Settings", action: settings) }
                if settings != nil, let account = app.account {
                    SettingsButton("Sign out of \(account.username)", role: .destructive) { signOutAccount = account }
                }
                SettingsNote("Each user keeps their own watch history. Switching doesn't sign anyone out.")
            }
        }
        #if os(tvOS)
        .frame(maxWidth: 1120)
        .padding(.top, 40)
        #endif
        .confirmSignOut(account: $signOutAccount)
    }

    private func row(_ viewer: Account) -> some View {
        let current = viewer.key == app.account?.key
        let words = [viewer.server.displayName(among: app.servers), viewer.isSignedIn ? nil : "Signed out. Choose to sign in again."]
            .compactMap { $0 }.joined(separator: " · ").nilIfBlank
        return Button { app.select(viewer) } label: {
            #if os(tvOS)
            TVRowLabel(title: viewer.username, note: words, trailing: .radio(current))
            #else
            HStack {
                SettingsRowText(title: viewer.username, note: words)
                Spacer()
                if current { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.accent) }
            }
            .contentShape(Rectangle())
            #endif
        }
        #if os(tvOS)
        .buttonStyle(TVRowStyle())
        #else
        .foregroundStyle(.primary)
        .swipeActions {
            Button("Remove", role: .destructive) { app.remove(viewer) }
            if viewer.isSignedIn { Button("Sign out") { signOutAccount = viewer }.tint(.orange) }
        }
        #endif
        .accessibilityAddTraits(current ? .isSelected : [])
        .contextMenu {
            if viewer.isSignedIn { Button("Sign out", role: .destructive) { signOutAccount = viewer } }
            Button("Remove from this device", role: .destructive) { app.remove(viewer) }
        }
    }
}

// MARK: - Home

/// A choice kept on the server that couldn't be read or saved.
private struct ServerProblem: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choices: AccountChoices
    var body: some View {
        if let problem = choices.problem {
            SettingsNote(problem, warning: true)
            if choices.configuration == nil { SettingsButton("Try again") { Task { await choices.load(app, again: true) } } }
        }
    }
}

private struct HomeRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choices: AccountChoices
    @AppStorage(LookSettings.libraryOpens) private var opens = LookSettings.LibraryOpens.recommended

    var body: some View {
        SettingsBlock {
            SettingsLink("Edit Home", note: "Choose the rows on Home and their order.") { HomeEditor() }
            SettingsToggle("Separate Next up row",
                           note: app.homeLayout.mergeWatching ? "Next episodes follow what you're watching in one Continue watching row on Home."
                               : "Next episodes have a row of their own on Home.",
                           isOn: Binding(get: { !app.homeLayout.mergeWatching }, set: { on in Task { await app.setSeparateNextUp(on) } }))
                .disabled(app.homeLayoutSaving)
            if let error = app.homeLayoutError {
                SettingsNote("Couldn't save or load your Home. \(error)", warning: true)
                SettingsButton("Try again") { Task { await app.retryHomeLayout() } }
            }
            SettingsChoice("Open libraries on", selection: $opens, options: LookSettings.LibraryOpens.allCases.map { ($0, $0.title) })
        }
        SettingsBlock {
            SettingsToggle("Hide watched from Latest", note: "In every Jellyfin app you use.",
                           isOn: choices.flag(app, .hidePlayedInLatest, redraws: true)).disabled(!choices.ready)
            SettingsChoice("Drop shows from Next up", note: "Clears out shows you gave up on. Watch one again and it comes back.",
                           selection: rule(\.days) { .init(days: $1, rewatches: $0.rewatches) }, options: NextUpRule.dayChoices.map { ($0, Self.days($0)) })
                .disabled(app.homeLayoutSaving)
            SettingsToggle("Next up for shows you watch again", note: "Offers the next episode of a show you've finished and started over.",
                           isOn: rule(\.rewatches) { .init(days: $0.days, rewatches: $1) }).disabled(app.homeLayoutSaving)
            SettingsToggle("Show missing episodes", note: "Lists the episodes your server doesn't have yet.",
                           isOn: choices.flag(app, .missingEpisodes, redraws: true)).disabled(!choices.ready)
            ServerProblem(choices: choices)
        }
    }

    private static func days(_ days: Int?) -> String {
        switch days {
        case nil: return "Never"
        case 30: return "After a month without watching"
        case 365: return "After a year without watching"
        case let days?: return "After \(days / 30) months without watching"
        }
    }
    private func rule<Value>(_ part: KeyPath<NextUpRule, Value>, _ change: @escaping (NextUpRule, Value) -> NextUpRule) -> Binding<Value> {
        Binding(get: { app.homeLayout.nextUp[keyPath: part] },
                set: { value in Task { await app.editHomeLayout { $0.nextUp = change($0.nextUp, value) } } })
    }
}

// MARK: - Appearance

private struct AppearanceRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var viewing = ViewingSettings.shared
    @AppStorage(LookSettings.logos) private var logos = true
    @AppStorage(LookSettings.ticks) private var ticks = true
    @AppStorage(LookSettings.themeMusic) private var themeMusic = false
    @AppStorage(LookSettings.backdrops) private var backdrops = true
    @AppStorage(LookSettings.lessMotion) private var lessMotion = false

    var body: some View {
        SettingsBlock {
            #if os(iOS)
            SettingsChoice("Theme", note: "Videos always play on black.", selection: $app.preferences.appearance, options: [
                (Appearance.system, "Same as \(DeviceIdentity.name)"), (.light, "Light"), (.dark, "Dark")
            ])
            #endif
            SettingsToggle("Artwork behind titles", note: "The large picture behind a film or show.", isOn: $backdrops)
            SettingsToggle("Title logos", note: "Shows a title's own lettering when it has any. Off writes the name out.", isOn: $logos)
            SettingsToggle("Ticks and counts on posters", note: "Marks what you've watched and how many episodes are left.", isOn: $ticks)
            SettingsToggle("Theme music", note: "Plays a show's or film's theme quietly on its page, if your server has it.", isOn: $themeMusic)
            SettingsToggle("Less motion", note: "Pages and pictures change at once instead of sliding and fading.", isOn: $lessMotion)
        }
        #if os(tvOS)
        // SAVER-01: Apple TV lets no app replace the system screensaver, so this one runs inside Pictureshow.
        SettingsBlock("Screensaver") {
            SettingsChoice("Start", note: "Pictures from your libraries and the time, while Pictureshow is open.", selection: $viewing.screensaverMinutes,
                           options: Discovery.screensaverMinutes.map { ($0, ViewingSettings.screensaverTitle($0)) })
            SettingsChoice("Show titles rated", selection: $viewing.screensaverMaxAge,
                           options: ([nil] + Discovery.screensaverAges.map(Optional.some)).map { ($0, ViewingSettings.ageTitle($0)) })
                .disabled(viewing.screensaverMinutes == 0)
        }
        #endif
    }
}

// MARK: - Playback

private struct PlaybackRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var viewing = ViewingSettings.shared
    @AppStorage("remoteBitrateMbps") private var away = 20
    @AppStorage("meteredBitrateMbps") private var metered = 4
    @AppStorage("autoAdjustQuality") private var automaticQuality = true
    @AppStorage("rewindSeconds") private var rewind = 0
    @AppStorage(LookSettings.speed) private var speed = 1.0
    @AppStorage(LookSettings.controls) private var controls = 0
    @State private var music = MusicSettings.quality

    private static func rate(_ mbps: Int?) -> String { mbps.map { "\($0) Mbps" } ?? "Auto" }
    private static func seconds(_ value: Int) -> String { "\(value) seconds" }
    private var rates: [(Int, String)] { PlaybackQuality.choices.map { ($0 ?? 0, Self.rate($0)) } }

    var body: some View {
        SettingsBlock("Quality") {
            SettingsChoice("At home", note: "On the same network as your server.", selection: $app.preferences.playback.bitrateMbps,
                           options: PlaybackPreferences.bitrates.map { ($0, Self.rate($0)) })
            SettingsChoice("Away from home", selection: $away, options: rates)
            #if os(iOS)
            SettingsChoice("On mobile data", note: "Choose a lower number to use less data. Also for a hotspot.", selection: $metered, options: rates)
            #endif
            SettingsToggle("Lower quality when it's slow", note: "Keeps playing instead of stopping to load.", isOn: $automaticQuality)
            SettingsChoice("Music quality", selection: $music, options: MusicQuality.choices.map { ($0, $0 == "auto" ? "Auto" : MusicSettings.label($0)) })
                .onChange(of: music) { _, value in MusicSettings.quality = value }
        }
        SettingsBlock("Controls") {
            #if os(iOS)
            SettingsChoice("Skip back", selection: $app.preferences.skipBackSeconds, options: PlayerChoices.skips.map { ($0, Self.seconds($0)) })
            SettingsChoice("Skip forward", selection: $app.preferences.skipForwardSeconds, options: PlayerChoices.skips.map { ($0, Self.seconds($0)) })
            SettingsChoice("Hide controls after", selection: $controls, options: ([0] + PlayerChoices.controls).map { ($0, $0 == 0 ? "Automatic" : Self.seconds($0)) })
            #endif
            SettingsChoice("Usual speed", note: "Every film and episode starts at this speed.", selection: $speed,
                           options: PlaybackSpeeds.choices.map { ($0, $0 == 1 ? "Normal" : PlaybackSpeeds.label($0)) })
        }
        SettingsBlock("Starting and ending") {
            SettingsChoice("Go back a little when resuming", selection: $rewind, options: [0, 5, 10, 15, 30].map { ($0, $0 == 0 ? "Off" : Self.seconds($0)) })
            // PLAY-30: Off is the old "don't play the next episode automatically".
            SettingsChoice("Countdown to the next episode", note: countdown == 0 ? "Waits for you to choose Play next." : nil,
                           selection: Binding(get: { countdown }, set: { seconds in
                               app.preferences.autoplayNextEpisode = seconds > 0
                               if seconds > 0 { viewing.countdownSeconds = seconds }
                           }), options: ViewingSettings.countdownChoices.map { ($0, ViewingSettings.countdownTitle($0)) })
            SettingsChoice("Ask if I'm still watching", note: ViewingSettings.stillWatchingDetail(viewing.stillWatching), selection: $viewing.stillWatching,
                           options: StillWatching.allCases.map { ($0, ViewingSettings.stillWatchingTitle($0)) })
        }
        SettingsBlock("Skip intros and ads") {
            ForEach([(SegmentType.intro, "Intros"), (.recap, "Recaps"), (.commercial, "Ads"), (.preview, "Previews"), (.outro, "Credits")], id: \.0) { type, title in
                SettingsChoice(title, selection: Binding(get: { app.preferences.playback.segmentModes[type] ?? .ask },
                                                         set: { app.preferences.playback.segmentModes[type] = $0 }),
                               options: [(SegmentMode.ask, "Show a Skip button"), (.automatic, "Skip"), (.off, "Play")])
            }
        }
    }

    private var countdown: Int { app.preferences.autoplayNextEpisode ? viewing.countdownSeconds : 0 }
}

// MARK: - Subtitles and languages

private struct SubtitleRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choices: AccountChoices

    private static let languages: [(String, String)] = {
        let codes = ["eng", "spa", "fre", "ger", "ita", "por", "jpn", "kor", "chi", "rus", "ara", "hin", "dut", "swe", "nor", "dan", "fin", "pol", "tur", "heb", "tha", "vie", "ind", "ukr", "ces", "gre", "hun", "ron"]
        return [("", "Any language")] + codes.map { code in (code, Locale.current.localizedString(forLanguageCode: code) ?? code) }.sorted { $0.1 < $1.1 }
    }()

    /// The server may hold a code this list doesn't, so the current one is always among the choices.
    private func languages(_ current: String) -> [(String, String)] {
        if choices.configuration == nil { return [(current, "Loading…")] }
        if Self.languages.contains(where: { $0.0 == current }) { return Self.languages }
        return Self.languages + [(current, Locale.current.localizedString(forLanguageCode: current) ?? current)]
    }

    var body: some View {
        SettingsBlock {
            SettingsLink("Subtitle size and look", note: SubtitleLook.summary(app.preferences.playback)) { SubtitleLook() }
        }
        SettingsBlock("Languages") {
            SettingsNote("These follow your account to every Jellyfin app.")
            SettingsChoice("Spoken language", selection: choices.text(app, "AudioLanguagePreference", \.audioLanguage),
                           options: languages(choices.configuration?.audioLanguage ?? "")).disabled(!choices.ready)
            SettingsChoice("Subtitle language", selection: choices.text(app, "SubtitleLanguagePreference", \.subtitleLanguage),
                           options: languages(choices.configuration?.subtitleLanguage ?? "")).disabled(!choices.ready)
            SettingsChoice("Show subtitles", selection: choices.text(app, "SubtitleMode", \.subtitleMode),
                           options: choices.configuration == nil ? [("", "Loading…")] : [
                               ("Default", "As the file says"), ("Always", "Always"), ("OnlyForced", "Only foreign parts"),
                               ("Smart", "When I don't speak it"), ("None", "Never")
                           ], optionNote: { mode in
                               switch mode {
                               case "Default": return "Subtitles the file marks to show by themselves."
                               case "OnlyForced": return "Only the lines the film expects you to need."
                               case "Smart": return "When the sound isn't in your spoken language."
                               default: return nil
                               }
                           }).disabled(!choices.ready)
            SettingsToggle("Use the file's main audio", note: "Off looks for your spoken language first.", isOn: choices.flag(app, .fileAudio)).disabled(!choices.ready)
            SettingsToggle("Remember the audio I pick", note: "For the title, and for a show's next episodes.", isOn: choices.flag(app, .rememberAudio)).disabled(!choices.ready)
            SettingsToggle("Remember the subtitles I pick", note: "For the title, and for a show's next episodes.", isOn: choices.flag(app, .rememberSubtitles)).disabled(!choices.ready)
            ServerProblem(choices: choices)
        }
    }
}

/// How subtitles look, with a line of them drawn the way the player will.
struct SubtitleLook: View {
    @EnvironmentObject private var app: AppModel
    @AppStorage("foreground") private var color = "System"
    @AppStorage("edge") private var edge = "System"
    @AppStorage("position") private var position = "Authored"
    @AppStorage("overrideEmbedded") private var overrideEmbedded = false

    static func summary(_ look: PlaybackPreferences) -> String {
        "\(size(look.subtitleSize)) size, \(background(look.subtitleBackground).lowercased()) background"
    }
    private static func size(_ size: SubtitleSize) -> String {
        switch size { case .system: return "Default"; case .small: return "Small"; case .normal: return "Normal"; case .large: return "Large"; case .extraLarge: return "Extra large" }
    }
    private static func background(_ background: SubtitleBackground) -> String {
        switch background { case .system: return "Default"; case .none: return "No"; case .shadow: return "Shadow"; case .box: return "Box" }
    }

    var body: some View {
        SettingsPage(title: "Subtitle size and look") {
            SettingsBlock { preview }
            SettingsBlock {
                SettingsChoice("Size", selection: $app.preferences.playback.subtitleSize, options: SubtitleSize.allCases.map { ($0, Self.size($0)) })
                SettingsChoice("Background", selection: $app.preferences.playback.subtitleBackground, options: SubtitleBackground.allCases.map { ($0, $0 == .none ? "None" : Self.background($0)) })
                SettingsChoice("Color", selection: $color, options: ["System", "White", "Yellow", "Green", "Cyan", "Black"].map { ($0, $0 == "System" ? "Default" : $0) })
                SettingsChoice("Edge", selection: $edge, options: ["System", "None", "Outline", "Shadow"].map { ($0, $0 == "System" ? "Default" : $0) })
                SettingsChoice("Position", selection: $position, options: ["Authored", "Bottom", "Middle", "Top"].map { ($0, $0 == "Authored" ? "As the file says" : $0) })
                SettingsToggle("Use this look for every subtitle", note: "Also for subtitles that bring their own style.", isOn: $overrideEmbedded)
            }
        }
        #if os(tvOS)
        .frame(maxWidth: 1240)
        .padding(.top, 40)
        #else
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }

    private var preview: some View {
        let style = PlaybackSubtitleStyle(["foreground": color, "edge": edge, "position": position])
        let look = app.preferences.playback
        return ZStack(alignment: position == "Top" ? .top : (position == "Middle" ? .center : .bottom)) {
            LinearGradient(colors: [Color(red: 0.20, green: 0.27, blue: 0.40), Color(red: 0.62, green: 0.50, blue: 0.42)], startPoint: .topLeading, endPoint: .bottomTrailing)
            SubtitleText(style: style, text: "This is how subtitles will look.", scale: look.subtitleSize.scale ?? 1, background: look.subtitleBackground)
                .padding(platformValue(tv: 28, touch: 16))
        }
        .frame(maxWidth: .infinity)
        .frame(height: platformValue(tv: 260, touch: 170))
        .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
        #if os(tvOS)
        .padding(.horizontal, TVRow.inset).padding(.bottom, 16)
        #else
        .listRowInsets(EdgeInsets())
        #endif
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Example of a subtitle")
    }
}

// MARK: - Sound and picture

private struct SoundRows: View {
    @AppStorage("maxAudioChannels") private var channels = 0

    var body: some View {
        SettingsBlock("Sound") {
            SettingsChoice("Speakers", note: "Automatic uses every speaker you have connected.", selection: $channels,
                           options: [(0, "Automatic"), (2, "Stereo"), (6, "5.1")])
            SettingsFact("Dolby on a receiver or soundbar", platformValue(
                tv: "Apple TV decides this for every app, in its own Settings under Video and Audio.",
                touch: "\(DeviceIdentity.systemName) decides how sound reaches your speakers, headphones or AirPlay receiver."))
        }
        SettingsBlock("Picture") {
            SettingsFact("HDR and frame rate", platformValue(
                tv: "Pictureshow asks your TV for the film's own range and frame rate. Turn on Match Content in Apple TV's Settings, under Video and Audio.",
                touch: "\(DeviceIdentity.name) shows HDR films in HDR where its screen can."))
        }
    }
}

// MARK: - Downloads

private struct DownloadRows: View {
    @EnvironmentObject private var app: AppModel
    var body: some View {
        #if os(iOS)
        if let account = app.account { DownloadSettingsRows(account: account, downloads: app.downloads) }
        #endif
    }
}

// MARK: - Devices and services

private struct DeviceRows: View {
    var body: some View {
        SettingsBlock {
            SettingsFact("Name of this \(DeviceIdentity.name)", "\(DeviceIdentity.name) · What other devices and your server see.")
            #if os(tvOS)
            SettingsFact("On Apple TV's home screen", "Continue watching appears above the apps when Pictureshow is in the top row.")
            #endif
            SeerrSettingsRow()
        }
    }
}

// MARK: - Help and about

private struct HelpRows: View {
    @EnvironmentObject private var app: AppModel
    var body: some View {
        SettingsBlock {
            SettingsToggle("Say when a video is converted",
                           note: "A short note when your server has to change a video for this \(DeviceIdentity.name), and how to avoid it.",
                           isOn: $app.preferences.playback.showConversionNotice)
            SettingsLink("Playback troubleshooting", note: "Try these when a video won't play or stutters.") { TroubleshootingPage() }
            SettingsLink("What this \(DeviceIdentity.name) can play", note: "A report to share when you ask for help.") { DeviceInfoView() }
            SettingsLink("Support Pictureshow") { SupportView() }
            SettingsLink("About Pictureshow", note: "Version \(AppInfo.version)") { AboutView() }
        }
    }
}

/// SET-34: everything here is Automatic until something is wrong.
private struct TroubleshootingPage: View {
    @AppStorage(LookSettings.playOriginals) private var originals = true
    @AppStorage(LookSettings.convert) private var videos = ConversionChoices.Videos.whenNeeded
    @AppStorage(LookSettings.convertTo) private var format = ConversionChoices.Format.automatic
    @AppStorage(LookSettings.loadAhead) private var loadAhead = false

    /// The server converts AV1 for every Apple device already, so that isn't a choice here.
    private static let choices: [(ConversionChoices.Videos, String)] = [(.whenNeeded, "Only when needed"), (.fourK, "4K videos"), (.everything, "Every video")]

    var body: some View {
        SettingsPage(title: "Playback troubleshooting") {
            SettingsBlock {
                SettingsNote("Leave these alone while videos play well.")
                SettingsToggle("Play files as they are", note: "Off asks your server to repack every video first.", isOn: $originals)
                SettingsChoice("Convert on the server", note: "For videos that stutter here. It makes your server work harder.", selection: $videos,
                               options: Self.choices, optionNote: { $0 == .fourK ? "4K plays in Full HD." : nil })
                SettingsChoice("Convert to", selection: $format, options: [(.automatic, "Automatic"), (.h264, "H.264"), (.hevc, "HEVC")], optionNote: { format in
                    switch format {
                    case .automatic: return nil
                    case .h264: return "Works almost everywhere."
                    case .hevc: return "Looks better on a slow connection, if your server can make it."
                    }
                })
                SettingsChoice("Loading ahead", note: "Longer keeps three minutes ready, to ride out a connection that drops.", selection: $loadAhead,
                               options: [(false, "Automatic"), (true, "Longer")])
            }
        }
        #if os(tvOS)
        .frame(maxWidth: 1120)
        .padding(.top, 40)
        #else
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }
}
