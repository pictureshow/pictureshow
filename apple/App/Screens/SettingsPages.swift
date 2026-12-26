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

/// The sentence for this kind of device. Three whole ones, because other languages bend the device name to fit its place.
@MainActor private func onThisDevice(tv: String, phone: String, tablet: String) -> String {
    #if os(tvOS)
    return tv
    #else
    return UIDevice.current.userInterfaceIdiom == .pad ? tablet : phone
    #endif
}

// MARK: - Account

private struct AccountRows: View {
    @EnvironmentObject private var app: AppModel
    @State private var signOutAccount: Account?
    @State private var headers = 0
    @AppStorage(LookSettings.asksWho) private var asksWho = false
    #if os(iOS)
    @ObservedObject private var kept = KeptSignIns.shared
    @State private var keepProblem: String?
    @State private var own: OwnAccount?
    #endif

    var body: some View {
        if let account = app.account {
            let server = account.server.displayName(among: app.servers)
            SettingsBlock {
                SettingsNote(server.map { tr("Signed in as {user} on {server}", ["user": account.username, "server": $0]) }
                    ?? tr("Signed in as {user}", ["user": account.username]))
                    #if os(iOS)
                    .task(id: account.key) {
                        own = nil
                        guard account.isSignedIn, let now = try? await app.client(for: account).ownAccount(account) else { return }
                        own = now; OwnAccountRows.known[account.key] = now
                    }
                    #endif
                SettingsLink(tr("Switch user")) { AccountsPage() }
                #if os(iOS)
                if account.isSignedIn, let client = app.client {
                    // JOIN-02: let another device in, so nobody types an address or a password there.
                    SettingsLink(tr("Add a device")) {
                        AddDevicePage(account: account, client: client)
                    }
                    SettingsLink(tr("Devices")) { DevicesPage(account: account, client: client) }
                    // JOIN-07: a viewer with a PIN isn't let in without it, so theirs is never kept.
                    if !app.hasPin(account) || kept.has(account) {
                        SettingsToggle(tr("Your other iPhones and iPads"),
                                       note: keepProblem ?? tr("They sign in as you with Face ID or your passcode, through your iCloud Keychain."),
                                       isOn: Binding(get: { kept.has(account) }, set: { on in
                            keepProblem = nil
                            if on { Task { keepProblem = await app.keep(account, in: kept) } } else { kept.forget(account.key, app: app) }
                        }))
                    }
                }
                if account.isSignedIn, let own = own ?? OwnAccountRows.known[account.key], own.mayChange { OwnAccountRows(account: account, own: own) }
                #else
                if account.isSignedIn, let client = app.client {
                    SettingsLink(tr("Devices")) { DevicesPage(account: account, client: client) }
                }
                #endif
                if app.accounts.count > 1 { SettingsToggle(tr("Ask who's watching when the app opens"), isOn: $asksWho) }
            }
            ProfilePinSettingsSection()
            SettingsBlock {
                SettingsFact(tr("Your server"), [server, Self.address(account.server), account.server.version.nilIfBlank.map { ["Jellyfin", $0].joined(separator: " ") }]
                    .compactMap { $0 }.joined(separator: " · "))
                if ServerHeaders.secureOrigin(account.server.url.absoluteString) != nil {
                    // For translators: no custom headers saved for this server.
                    let none = tr("None")
                    SettingsLink(tr("Custom headers"), value: headers == 0 ? none : counted(headers)) { ServerHeadersPage(server: account.server) }
                        .onAppear { headers = ServerHeaders.forRequest(account.server.url.absoluteString, byOrigin: HeaderStore.read()).count }
                }
                SettingsButton(tr("Sign out"), role: .destructive) { signOutAccount = account }
            }
            .confirmSignOut(account: $signOutAccount)
        }
    }

    private static func address(_ server: Server) -> String {
        let text = server.url.absoluteString
        return text.hasSuffix("/") ? String(text.dropLast()) : text
    }
}

/// What a server's proxy asks for with every request (AUTH-21). The values are never shown again.
private struct ServerHeadersPage: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    @State private var headers: [CustomHeader] = []
    @State private var name = ""
    @State private var value = ""
    @State private var problem: String?

    var body: some View {
        SettingsPage(title: tr("Custom headers")) {
            if !headers.isEmpty {
                SettingsBlock {
                    ForEach(headers, id: \.name) { header in
                        SettingsButton(tr("Remove {name}", ["name": header.name]), role: .destructive) { save(headers.filter { $0 != header }) }
                    }
                }
            }
            SettingsBlock(tr("Add header")) {
                TextField(tr("Header name"), text: $name).autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                SecureField(tr("Header value"), text: $value)
                SettingsButton(tr("Add header")) { add() }.disabled(name.nilIfBlank == nil || value.nilIfBlank == nil)
                if let problem { SettingsNote(problem, warning: true) }
            }
        }
        .onAppear { headers = ServerHeaders.forRequest(server.url.absoluteString, byOrigin: HeaderStore.read()) }
    }

    private func add() {
        do {
            let replacing = headers.contains { $0.name.lowercased() == name.lowercased() }
            let added = try CustomHeader.validate(name: name, value: value, existingCount: headers.count, replacingExisting: replacing).get()
            if save(added.merged(into: headers)) { name = ""; value = "" }
        } catch { problem = error.localizedDescription }
    }

    @discardableResult private func save(_ next: [CustomHeader]) -> Bool {
        do { try app.setHeaders(next, for: server); headers = next; problem = nil; return true }
        catch { problem = error.localizedDescription; return false }
    }
}

/// Everyone who watches on this device: choose one or add one.
struct AccountsPage: View {
    @EnvironmentObject private var app: AppModel
    /// Set where this page is a place of its own (Apple TV's side bar) rather than part of Settings.
    var home: (() -> Void)?
    @Environment(\.dismiss) private var dismiss
    private func stays() { if let home { home() } else { dismiss() } }

    var body: some View {
        #if os(tvOS)
        VStack(spacing: 24) {
            Text(tr("Who's watching?")).look(.pageName).accessibilityAddTraits(.isHeader)
            FacePicker(stays: stays)
            NavigationLink(tr("Manage profiles")) { ManageProfilesPage().modifier(MiniPlayerClearance()) }.secondaryAction().focusSection()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        #else
        ScrollView {
            VStack(spacing: 36) {
                FacePicker(stays: stays)
                NavigationLink(tr("Manage profiles")) { ManageProfilesPage().modifier(MiniPlayerClearance()) }.secondaryAction()
            }
            .frame(maxWidth: 640).padding(.horizontal, Theme.gutter).padding(.vertical, 28)
            .frame(maxWidth: .infinity)
        }
        .settingsTitle(tr("Who's watching?"))
        .pageBackground()
        #endif
    }
}

/// Signing someone out, or taking them or a server off this device.
struct ManageProfilesPage: View {
    @EnvironmentObject private var app: AppModel
    @State private var signOutAccount: Account?
    @State private var removing: Removal?
    private enum Removal { case viewer(Account), server(Server) }

    var body: some View {
        SettingsPage(title: tr("Manage profiles")) {
            ForEach(app.servers, id: \.url) { server in
                SettingsBlock(name(server)) {
                    ForEach(app.accounts.filter { $0.server.url == server.url }, id: \.key) { viewer in
                        Menu {
                            if viewer.isSignedIn { Button(tr("Sign out")) { signOutAccount = viewer } } else { Button(tr("Sign in again")) { app.select(viewer) } }
                            Button(tr("Remove from this device"), role: .destructive) { removing = .viewer(viewer) }
                        } label: { row(viewer) }
                        .rowMenu()
                    }
                    SettingsButton(tr("Remove this server"), role: .destructive) { removing = .server(server) }
                }
            }
            SettingsBlock { SettingsButton(tr("Add user")) { app.addingAccount = true } }
        }
        #if os(tvOS)
        .frame(maxWidth: 1120)
        .padding(.top, 40)
        #endif
        .confirmSignOut(account: $signOutAccount)
        .alert(title, isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } })) {
            Button(tr("Remove"), role: .destructive) {
                switch removing {
                case .viewer(let viewer): app.remove(viewer)
                case .server(let server): app.forget(server)
                case nil: break
                }
            }
            Button(tr("Cancel"), role: .cancel) {}
        } message: {
            #if os(iOS)
            Text(UIDevice.current.userInterfaceIdiom == .pad
                 ? tr("Their downloads on this iPad are deleted too.")
                 : tr("Their downloads on this iPhone are deleted too."))
            #endif
        }
    }

    /// Its address only tells two unnamed servers apart.
    private func name(_ server: Server) -> String {
        server.displayName(among: app.servers) ?? (app.servers.count > 1 ? ServerLabels.spoken(server, all: app.servers) : tr("Your server"))
    }

    private var title: String {
        switch removing {
        case .viewer(let viewer): tr("Remove {user} from this device?", ["user": viewer.username])
        case .server(let server):
            app.servers.count > 1
                ? tr("Remove {server} and everyone signed in to it?", ["server": name(server)])
                : tr("Remove this server and everyone signed in to it?")
        case nil: ""
        }
    }

    private func row(_ viewer: Account) -> some View {
        HStack(spacing: platformValue(tv: 24, touch: 12)) {
            Face(viewer: viewer, size: platformValue(tv: 64, touch: 36))
            #if os(tvOS)
            TVRowLabel(title: viewer.username, note: viewer.isSignedIn ? nil : tr("Signed out"))
            #else
            SettingsRowText(title: viewer.username, note: viewer.isSignedIn ? nil : tr("Signed out")).foregroundStyle(Theme.text)
            Spacer()
            Image(systemName: "ellipsis").foregroundStyle(Theme.muted)
            #endif
        }
        .contentShape(Rectangle())
    }
}

private extension View {
    @ViewBuilder func rowMenu() -> some View {
        #if os(tvOS)
        menuStyle(.button).buttonStyle(TVRowStyle())
        #else
        self
        #endif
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
            if choices.configuration == nil { SettingsButton(tr("Try again")) { Task { await choices.load(app, again: true) } } }
        }
    }
}

private struct HomeRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choices: AccountChoices
    @AppStorage(LookSettings.libraryOpens) private var opens = LookSettings.LibraryOpens.recommended

    var body: some View {
        SettingsBlock {
            SettingsLink(tr("Edit Home")) { HomeEditor() }
            SettingsToggle(tr("Separate Next up row"),
                           isOn: Binding(get: { !app.homeLayout.mergeWatching }, set: { on in Task { await app.setSeparateNextUp(on) } }))
                .disabled(app.homeLayoutSaving)
            if let error = app.homeLayoutError {
                SettingsNote(sentences([tr("Couldn't save or load your Home."), error]), warning: true)
                SettingsButton(tr("Try again")) { Task { await app.retryHomeLayout() } }
            }
            SettingsChoice(tr("Open libraries on"), selection: $opens, options: LookSettings.LibraryOpens.allCases.map { ($0, Self.libraryOpens($0)) })
        }
        SettingsBlock {
            SettingsToggle(tr("Hide watched from Latest"), isOn: choices.flag(app, .hidePlayedInLatest, redraws: true)).disabled(!choices.ready)
            SettingsChoice(tr("Drop shows from Next up"), selection: rule(\.days) { .init(days: $1, rewatches: $0.rewatches) }, options: NextUpRule.dayChoices.map { ($0, Self.days($0)) })
                .disabled(app.homeLayoutSaving)
            SettingsToggle(tr("Next up for shows you watch again"), isOn: rule(\.rewatches) { .init(days: $0.days, rewatches: $1) }).disabled(app.homeLayoutSaving)
            SettingsToggle(tr("Show missing episodes"), isOn: choices.flag(app, .missingEpisodes, redraws: true)).disabled(!choices.ready)
            ServerProblem(choices: choices)
        }
    }

    private static func libraryOpens(_ value: LookSettings.LibraryOpens) -> String {
        switch value {
        case .recommended: return tr("Recommended")
        case .all: return tr("All titles")
        case .lastUsed: return tr("Where I left it")
        }
    }

    private static func days(_ days: Int?) -> String {
        switch days {
        case nil: return tr("Never")
        case 365: return tr("After a year without watching")
        case let days?: return trn(days / 30, "After a month without watching", "After {n} months without watching")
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
    @ObservedObject private var language = AppLanguage.shared
    @ObservedObject private var viewing = ViewingSettings.shared
    @AppStorage(LookSettings.logos) private var logos = true
    @AppStorage(LookSettings.ticks) private var ticks = true
    @AppStorage(LookSettings.themeMusic) private var themeMusic = false
    @AppStorage(LookSettings.backdrops) private var backdrops = true
    @AppStorage(LookSettings.lessMotion) private var lessMotion = false
    @AppStorage(LookSettings.clock) private var clock = true

    var body: some View {
        SettingsBlock {
            #if os(iOS)
            SettingsChoice(tr("Theme"), selection: $app.preferences.appearance, options: [
                (Appearance.system, UIDevice.current.userInterfaceIdiom == .pad ? tr("Same as iPad") : tr("Same as iPhone")),
                (.light, tr("Light")),
                (.dark, tr("Dark"))
            ])
            #endif
            // Not shown while English is the only language there is.
            let languages = language.spoken
            if languages.count >= 2 {
                let sameAsDevice = onThisDevice(
                    tv: tr("Same as the rest of this TV"),
                    phone: tr("Same as iPhone"),
                    tablet: tr("Same as iPad")
                )
                SettingsChoice(
                    tr("Language"),
                    selection: Binding(get: { language.chosen }, set: { language.choose($0) }),
                    options: [(nil as String?, sameAsDevice)] + languages.map { (Optional.some($0), AppLanguage.name($0)) }
                )
            }
            SettingsToggle(tr("Artwork behind titles"), isOn: $backdrops)
            SettingsToggle(tr("Show title logos"), isOn: $logos)
            SettingsToggle(tr("Ticks and counts on posters"), isOn: $ticks)
            SettingsToggle(tr("Theme music"), isOn: $themeMusic)
            SettingsToggle(tr("Less motion"), isOn: $lessMotion)
            #if os(tvOS)
            SettingsToggle(tr("Clock"), isOn: $clock)
            #endif
        }
        #if os(tvOS)
        // SAVER-01: Apple TV lets no app replace the system screensaver, so this one runs inside Pictureshow.
        SettingsBlock(tr("Screensaver")) {
            // For translators: when the screensaver begins after being idle.
            SettingsChoice(tr("Start"), selection: $viewing.screensaverMinutes,
                           options: Discovery.screensaverMinutes.map { ($0, Self.screensaver($0)) })
            SettingsChoice(tr("Show titles rated"), selection: $viewing.screensaverMaxAge,
                           options: ([nil] + Discovery.screensaverAges.map(Optional.some)).map { ($0, Self.age($0)) })
                .disabled(viewing.screensaverMinutes == 0)
        }
        #endif
    }

    #if os(tvOS)
    private static func screensaver(_ minutes: Int) -> String {
        minutes == 0 ? tr("Off") : trn(minutes, "After {n} minute", "After {n} minutes")
    }
    private static func age(_ age: Int?) -> String {
        age.map { tr("Ages {n} and under", ["n": $0]) } ?? tr("Any rating")
    }
    #endif
}

// MARK: - Playback

private struct PlaybackRows: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var viewing = ViewingSettings.shared
    @AppStorage("remoteBitrateMbps") private var away = 20
    @AppStorage("meteredBitrateMbps") private var metered = 4
    @AppStorage("autoAdjustQuality") private var automaticQuality = true
    @AppStorage("rewindSeconds") private var rewind = 0
    // Not shown: stored preference value.
    @AppStorage("postCredits") private var credits = "KeepScenes"
    @AppStorage(LookSettings.speed) private var speed = 1.0
    @AppStorage(LookSettings.controls) private var controls = 0
    @AppStorage(LookSettings.swipes) private var swipes = true
    @AppStorage(LookSettings.preludes) private var preludes = true
    @State private var music = MusicSettings.quality

    private static func rate(_ mbps: Int?) -> String { mbps.map { tr("{n} Mbps", ["n": $0]) } ?? tr("Auto") }
    private static func seconds(_ value: Int) -> String { trn(value, "{n} second", "{n} seconds") }
    private static func speedLabel(_ value: Double) -> String {
        if value == 1 { return trIn("speed", "Normal") }
        return tr("{speed}×", ["speed": decimal(value, places: 2)])
    }
    private static func musicQuality(_ choice: String) -> String {
        switch choice {
        case "auto": return tr("Auto")
        case "original": return tr("Original")
        case "256": return tr("{n} kbps", ["n": 256])
        case "128": return tr("{n} kbps", ["n": 128])
        default: return MusicSettings.label(choice)
        }
    }
    private static func stillWatching(_ policy: StillWatching) -> String {
        policy == .off ? tr("Never") : trn(policy.episodes, "After {n} episode", "After {n} episodes")
    }
    private static func segmentTitle(_ type: SegmentType) -> String {
        switch type {
        case .intro: return tr("Intros")
        case .recap: return tr("Recaps")
        case .commercial: return tr("Ads")
        case .preview: return tr("Previews")
        default: return tr("Credits")
        }
    }
    private var rates: [(Int, String)] { PlaybackQuality.choices.map { ($0 ?? 0, Self.rate($0)) } }

    var body: some View {
        SettingsBlock(trIn("video or sound", "Quality")) {
            SettingsChoice(tr("At home"), selection: $app.preferences.playback.bitrateMbps,
                           options: PlaybackPreferences.bitrates.map { ($0, Self.rate($0)) })
            SettingsChoice(tr("Away from home"), selection: $away, options: rates)
            #if os(iOS)
            SettingsChoice(tr("On mobile data"), selection: $metered, options: rates)
            #endif
            SettingsToggle(tr("Lower quality when it's slow"), isOn: $automaticQuality)
            SettingsChoice(tr("Music quality"), selection: $music, options: MusicQuality.choices.map { ($0, Self.musicQuality($0)) })
                .onChange(of: music) { _, value in MusicSettings.quality = value }
        }
        SettingsBlock(tr("Controls")) {
            #if os(iOS)
            SettingsChoice(tr("Skip back"), selection: $app.preferences.skipBackSeconds, options: PlayerChoices.skips.map { ($0, Self.seconds($0)) })
            SettingsChoice(tr("Skip forward"), selection: $app.preferences.skipForwardSeconds, options: PlayerChoices.skips.map { ($0, Self.seconds($0)) })
            SettingsChoice(tr("Hide controls after"), selection: $controls, options: ([0] + PlayerChoices.controls).map { ($0, $0 == 0 ? tr("Automatic") : Self.seconds($0)) })
            // For translators: a finger moving up or down on a film makes the screen brighter or darker.
            SettingsToggle(tr("Swipe for brightness"), isOn: $swipes)
            #endif
            SettingsChoice(tr("Usual speed"), selection: $speed,
                           options: PlaybackSpeeds.choices.map { ($0, Self.speedLabel($0)) })
        }
        SettingsBlock(tr("Starting and ending")) {
            // For translators: whether trailers the server offers play before a film.
            SettingsToggle(tr("Trailers before films"), note: tr("If your server offers trailers, they play before a film starts. You can always skip them."), isOn: $preludes)
            SettingsChoice(tr("Go back a little when resuming"), selection: $rewind, options: [0, 5, 10, 15, 30].map { ($0, $0 == 0 ? tr("Off") : Self.seconds($0)) })
            // Not shown: stored preference values.
            SettingsChoice(tr("When the credits start"), selection: $credits, options: [("KeepScenes", tr("Play to the end")), ("NextEpisode", tr("Next episode"))])
            // PLAY-30: Off is the old "don't play the next episode automatically".
            SettingsChoice(tr("Countdown to the next episode"), selection: Binding(get: { countdown }, set: { seconds in
                               app.preferences.autoplayNextEpisode = seconds > 0
                               if seconds > 0 { viewing.countdownSeconds = seconds }
                           }), options: ViewingSettings.countdownChoices.map { ($0, $0 == 0 ? tr("Off") : Self.seconds($0)) })
            SettingsChoice(tr("Ask if I'm still watching"), selection: $viewing.stillWatching,
                           options: StillWatching.allCases.map { ($0, Self.stillWatching($0)) })
        }
        SettingsBlock(tr("Skip intros and ads")) {
            ForEach([SegmentType.intro, .recap, .commercial, .preview, .outro], id: \.self) { type in
                SettingsChoice(Self.segmentTitle(type), selection: Binding(get: { app.preferences.playback.segmentModes[type] ?? .ask },
                                                                          set: { app.preferences.playback.segmentModes[type] = $0 }),
                               options: [(SegmentMode.ask, tr("Show a Skip button")), (.automatic, tr("Skip")), (.off, tr("Play"))])
            }
        }
    }

    private var countdown: Int { app.preferences.autoplayNextEpisode ? viewing.countdownSeconds : 0 }
}

// MARK: - Subtitles and languages

private struct SubtitleRows: View {
    // Not shown: stored preference value.
    @AppStorage("subtitleBurnIn") private var burnIn = "Automatic"
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choices: AccountChoices

    private static let languageCodes = [
        "eng", "spa", "fre", "ger", "ita", "por", "jpn", "kor", "chi", "rus", "ara", "hin", "dut", "swe",
        "nor", "dan", "fin", "pol", "tur", "heb", "tha", "vie", "ind", "ukr", "ces", "gre", "hun", "ron"
    ]

    private static func languageName(_ code: String) -> String {
        if let name = Words.locale.localizedString(forLanguageCode: code), !name.isEmpty {
            return Words.given(name)
        }
        return code
    }

    /// The server may hold a code this list doesn't, so the current one is always among the choices.
    private func languages(_ current: String) -> [(String, String)] {
        if choices.configuration == nil { return [(current, tr("Loading…"))] }
        let base = [("", tr("Any language"))] + Self.languageCodes.map { ($0, Self.languageName($0)) }.sorted { $0.1 < $1.1 }
        if base.contains(where: { $0.0 == current }) { return base }
        return base + [(current, Self.languageName(current))]
    }

    var body: some View {
        SettingsBlock {
            SettingsLink(tr("Subtitle size and look"), note: SubtitleLook.summary(app.preferences.playback)) { SubtitleLook() }
            // For translators: burn subtitles into the video only when this device cannot draw them.
            let whenNeeded = tr("Only when needed")
            // Not shown: stored preference values.
            SettingsChoice(tr("Draw subtitles into the video"), selection: $burnIn, options: [("Automatic", whenNeeded), ("Always", tr("Always"))],
                           optionNote: { $0 == "Always" ? tr("Keeps the subtitles' own lettering. The server converts the video.") : nil })
        }
        SettingsBlock(tr("Languages")) {
            SettingsChoice(tr("Spoken language"), selection: choices.text(app, "AudioLanguagePreference", \.audioLanguage),
                           options: languages(choices.configuration?.audioLanguage ?? "")).disabled(!choices.ready)
            SettingsChoice(tr("Subtitle language"), selection: choices.text(app, "SubtitleLanguagePreference", \.subtitleLanguage),
                           options: languages(choices.configuration?.subtitleLanguage ?? "")).disabled(!choices.ready)
            SettingsChoice(tr("Show subtitles"), selection: choices.text(app, "SubtitleMode", \.subtitleMode),
                           options: choices.configuration == nil ? [("", tr("Loading…"))] : [
                               // Not shown: Jellyfin SubtitleMode values.
                               ("Default", tr("As the file says")), ("Always", tr("Always")), ("OnlyForced", tr("Only foreign parts")),
                               // Not shown: Jellyfin SubtitleMode values.
                               ("Smart", tr("When I don't speak it")), ("None", tr("Never"))
                           ], optionNote: { mode in
                               switch mode {
                               // Not shown: Jellyfin SubtitleMode value.
                               case "Default": return tr("Subtitles the file marks to show by themselves.")
                               // Not shown: Jellyfin SubtitleMode value.
                               case "OnlyForced": return tr("Only the lines the film expects you to need.")
                               // Not shown: Jellyfin SubtitleMode value.
                               case "Smart": return tr("When the sound isn't in your spoken language.")
                               default: return nil
                               }
                           }).disabled(!choices.ready)
            SettingsToggle(tr("Use the file's main audio"), isOn: choices.flag(app, .fileAudio)).disabled(!choices.ready)
            SettingsToggle(tr("Remember the audio I pick"), isOn: choices.flag(app, .rememberAudio)).disabled(!choices.ready)
            SettingsToggle(tr("Remember the subtitles I pick"), isOn: choices.flag(app, .rememberSubtitles)).disabled(!choices.ready)
            ServerProblem(choices: choices)
        }
    }
}

/// How subtitles look, with a line of them drawn the way the player will.
struct SubtitleLook: View {
    @EnvironmentObject private var app: AppModel
    // Not shown: stored subtitle preference values.
    @AppStorage("foreground") private var color = "System"
    // Not shown: stored subtitle preference values.
    @AppStorage("edge") private var edge = "System"
    // Not shown: stored subtitle preference values.
    @AppStorage("position") private var position = "Authored"
    @AppStorage("overrideEmbedded") private var overrideEmbedded = false

    static func summary(_ look: PlaybackPreferences) -> String {
        let size: String
        switch look.subtitleSize {
        case .system: size = tr("Default size")
        case .small: size = tr("Small size")
        case .normal: size = tr("Normal size")
        case .large: size = tr("Large size")
        case .extraLarge: size = tr("Extra large size")
        }
        let background: String
        switch look.subtitleBackground {
        case .system: background = tr("default background")
        case .none: background = tr("no background")
        case .shadow: background = tr("shadow background")
        case .box: background = tr("box background")
        }
        return commas([size, background])
    }
    static func size(_ size: SubtitleSize) -> String {
        switch size {
        case .system: return tr("Default")
        case .small: return tr("Small")
        case .normal: return trIn("text size", "Normal")
        case .large: return tr("Large")
        case .extraLarge: return tr("Extra large")
        }
    }
    static func background(_ background: SubtitleBackground) -> String {
        switch background {
        case .system: return tr("Default")
        case .none: return trIn("subtitle edge or background", "None")
        case .shadow: return tr("Shadow")
        case .box: return tr("Box")
        }
    }

    var body: some View {
        SettingsPage(title: tr("Subtitle size and look")) {
            SettingsBlock { preview }
            SettingsBlock {
                SettingsChoice(tr("Size"), selection: $app.preferences.playback.subtitleSize, options: SubtitleSize.allCases.map { ($0, Self.size($0)) })
                SettingsChoice(tr("Background"), selection: $app.preferences.playback.subtitleBackground, options: SubtitleBackground.allCases.map { ($0, Self.background($0)) })
                // For translators: subtitle text color.
                SettingsChoice(tr("Color"), selection: $color, options: [
                    // Not shown: stored subtitle preference values.
                    ("System", tr("Default")), ("White", tr("White")), ("Yellow", tr("Yellow")),
                    // Not shown: stored subtitle preference values.
                    ("Green", tr("Green")), ("Cyan", tr("Cyan")), ("Black", tr("Black"))
                ])
                SettingsChoice(tr("Edge"), selection: $edge, options: [
                    // Not shown: stored subtitle preference values.
                    ("System", tr("Default")), ("None", trIn("subtitle edge or background", "None")), ("Outline", tr("Outline")), ("Shadow", tr("Shadow"))
                ])
                SettingsChoice(tr("Position"), selection: $position, options: [
                    // Not shown: stored subtitle preference values.
                    ("Authored", tr("As the file says")), ("Bottom", tr("Bottom")), ("Middle", tr("Middle")), ("Top", tr("Top"))
                ])
                SettingsToggle(tr("Use this look for every subtitle"), isOn: $overrideEmbedded)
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
            SubtitleText(style: style, text: tr("This is how subtitles will look."), scale: look.subtitleSize.scale ?? 1, background: look.subtitleBackground)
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
        .accessibilityLabel(tr("Example of a subtitle"))
    }
}

// MARK: - Sound and picture

private struct SoundRows: View {
    @AppStorage("maxAudioChannels") private var channels = 0

    var body: some View {
        SettingsBlock(tr("Sound")) {
            SettingsChoice(tr("Speakers"), selection: $channels,
                           options: [(0, tr("Automatic")), (2, tr("Stereo")), (6, "5.1")])
        }
        #if os(tvOS)
        // The one thing the app can't switch on itself.
        SettingsBlock(tr("Picture")) {
            // For translators: "Match Content" is Apple TV's own setting under Video and Audio.
            let matchContent = tr("Match Content")
            SettingsFact(matchContent, tr("Turn it on in Apple TV's Settings, under Video and Audio."))
        }
        #endif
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
    @EnvironmentObject private var app: AppModel
    @AppStorage(LookSettings.controlledBy) private var controlledBy = "same-viewer"
    @State private var called = DeviceIdentity.called
    @State private var typed = ""
    @State private var naming = false
    var body: some View {
        SettingsBlock {
            let nameTitle = onThisDevice(
                tv: tr("Name of this Apple TV"),
                phone: tr("Name of this iPhone"),
                tablet: tr("Name of this iPad")
            )
            SettingsButton(nameTitle, value: called) { typed = called; naming = true }
                .alert(nameTitle, isPresented: $naming) {
                    TextField(DeviceIdentity.name, text: $typed)
                    Button(tr("Save")) { app.rename(device: typed); called = DeviceIdentity.called }
                    Button(tr("Cancel"), role: .cancel) {}
                }
            SettingsChoice(
                onThisDevice(
                    tv: tr("Who can control this Apple TV"),
                    phone: tr("Who can control this iPhone"),
                    tablet: tr("Who can control this iPad")
                ),
                selection: $controlledBy,
                options: [("same-viewer", tr("Only me")), ("server-allowed", tr("Anyone on the server")), ("off", tr("Nobody"))],
                optionNote: { $0 == "server-allowed" ? tr("People your server lets control other devices.") : nil }
            )
                .onChange(of: controlledBy) { app.remoteTarget.policyChanged() }
            SeerrSettingsRow()
        }
    }
}

// MARK: - Help and about

private struct HelpRows: View {
    @EnvironmentObject private var app: AppModel
    var body: some View {
        SettingsBlock {
            SettingsToggle(tr("Say when a video is converted"),
                           isOn: $app.preferences.playback.showConversionNotice)
            SettingsLink(tr("Playback troubleshooting")) { TroubleshootingPage() }
            SettingsLink(onThisDevice(
                tv: tr("What this Apple TV can play"),
                phone: tr("What this iPhone can play"),
                tablet: tr("What this iPad can play")
            )) { DeviceInfoView() }
            SettingsLink(tr("Support Pictureshow")) { SupportView() }
            SettingsLink(tr("About Pictureshow"), note: tr("Version {version}", ["version": AppInfo.version])) { AboutView() }
        }
    }
}

/// SET-34: everything here is Automatic until something is wrong.
private struct TroubleshootingPage: View {
    @AppStorage(LookSettings.playOriginals) private var originals = true
    @AppStorage(LookSettings.convert) private var videos = ConversionChoices.Videos.whenNeeded
    @AppStorage(LookSettings.convertTo) private var format = ConversionChoices.Format.automatic
    @AppStorage(LookSettings.loadAhead) private var loadAhead = false

    /// Without an AV1 decoder the server converts those anyway, so they aren't a choice there.
    private static var choices: [(ConversionChoices.Videos, String)] {
        let newer: [(ConversionChoices.Videos, String)] = AppleVideo.device.av1Level > 0 ? [(.av1, tr("AV1 videos")), (.fourKAndAv1, tr("4K and AV1 videos"))] : []
        return [(.whenNeeded, tr("Only when needed")), (.fourK, tr("4K videos"))] + newer + [(.everything, tr("Every video"))]
    }

    var body: some View {
        SettingsPage(title: tr("Playback troubleshooting")) {
            SettingsBlock {
                SettingsToggle(tr("Play files as they are"), isOn: $originals)
                SettingsChoice(tr("Convert on the server"), selection: $videos,
                               options: Self.choices, optionNote: { $0 == .fourK ? tr("4K plays in Full HD.") : nil })
                SettingsChoice(tr("Convert to"), selection: $format, options: [(.automatic, tr("Automatic")), (.h264, "H.264"), (.hevc, "HEVC")], optionNote: { format in
                    switch format {
                    case .automatic: return nil
                    case .h264: return tr("Works almost everywhere.")
                    case .hevc: return tr("Looks better on a slow connection, if your server can make it.")
                    }
                })
                SettingsChoice(tr("Loading ahead"), selection: $loadAhead,
                               options: [(false, tr("Automatic")), (true, tr("Longer"))])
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
