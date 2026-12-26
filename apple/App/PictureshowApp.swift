// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import AVFoundation
import PictureshowCore

@main struct PictureshowApp: App {
    #if DEBUG && os(iOS)
    @StateObject private var app = AppModel(store: DebugStage.store)
    #else
    @StateObject private var app = AppModel()
    #endif
    @StateObject private var supporter = SupporterModel(store: StoreKitSupporter())
    @ObservedObject private var language = AppLanguage.shared
    #if os(iOS)
    @UIApplicationDelegateAdaptor(PictureshowAppDelegate.self) private var appDelegate
    #endif

    init() {
        AppLanguage.shared.start()
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        // Four library tabs don't fit a phone in equal parts: "Recommended" needs more than "All".
        UISegmentedControl.appearance().apportionsSegmentWidthsByContent = true
        LookBars.apply()
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .id(language.language)
                .modifier(ViewerMotion())
                #if os(iOS)
                .toggleStyle(SwitchToggleStyle(tint: Theme.amber))
                #endif
                .environment(\.layoutDirection, language.rightToLeft ? .rightToLeft : .leftToRight)
                .environment(\.locale, Words.locale)
                .environmentObject(language)
                .environmentObject(app)
                .environmentObject(supporter)
                .task {
                    #if DEBUG
                    // Hosted tests set up their own StoreKit session before starting a listener.
                    guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else { return }
                    #endif
                    supporter.startObserving()
                }
                .tint(Theme.tint)
                .preferredColorScheme(app.preferences.appearance.scheme)
                #if DEBUG && os(iOS)
                .task { await DebugOrientation.applyFromEnvironment() }
                .task { await DebugStage.play(app) }
                #endif
                #if DEBUG
                .task(id: app.account?.key) { await DebugLaunch.playFromEnvironment(app) }
                #endif
        }
        #if os(iOS)
        // A transfer that finished while the app was gone wakes it; the engine's sessions take the events.
        .backgroundTask(.urlSession("app.pictureshow.downloads.files")) {}
        .backgroundTask(.urlSession("app.pictureshow.downloads.hls")) {}
        #endif
    }
}

struct RootView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.scenePhase) private var scenePhase
    #if os(iOS)
    @ObservedObject private var kept = KeptSignIns.shared
    #endif

    var body: some View {
        Group {
            if let account = app.account {
                // AUTH-16: the lock stands in for the whole app, so nothing behind it is built.
                if app.pinGateNeeded(account) {
                    ProfileLockScreen(account: account).id(account.key)
                } else {
                    MainShell().id(account.key)
                        .modifier(ScreensaverHost())
                        #if os(iOS)
                        .modifier(KeepSignInQuestion(kept: kept))
                        .modifier(ScannedCodeSheet())
                        .modifier(NewDeviceQuestion())
                        #endif
                        // Past the gate this viewer is the open one, so leaving it locks it again behind its PIN.
                        .task(id: account.key) { if app.pins.unlocked != account.key { app.pins.markUnlocked(account.key) } }
                }
            } else if app.asksWho, !app.accounts.isEmpty {
                NavigationStack { AccountsPage(home: {}) }
                    #if os(iOS)
                    .modifier(ScannedTooEarly())
                    #endif
            } else {
                NavigationStack { SignInFlowView() }
                    #if os(iOS)
                    .modifier(ScannedTooEarly())
                    #endif
            }
        }
        #if os(iOS)
        .onOpenURL { app.scanned($0.absoluteString) }
        .alert(tr("That didn't work"), isPresented: $app.scannedUnreadable) { Button(tr("OK")) {} } message: {
            Text(tr("Pictureshow can't read this code. Scan it again, or update Pictureshow."))
        }
        #if DEBUG
        .task {
            guard let link = ProcessInfo.processInfo.environment["PICTURESHOW_LINK"], (try? await Task.sleep(for: .seconds(3))) != nil else { return }
            app.scanned(link)
        }
        #endif
        #endif
        .pageBackground()
        // PLAY-30 and SAVER-01 count time from the viewer's last touch or press anywhere in the app.
        .background(InputWatcherInstaller())
        // SYN-08: video rendering in the background leaves the group once; with no player open the device stays.
        // AUTH-18: five minutes away locks again.
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { NetworkNow.shared.returned(); app.stops.sendAgain(app: app) }
            if phase == .background { app.activeController?.holdPlace() }
        }
        .onChange(of: scenePhase) { _, phase in app.sceneMoved(to: phase) }
        .sheet(item: $app.pinSwitch) { account in ProfilePinSwitchSheet(account: account).environmentObject(app) }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .background, let controller = app.activeController, let box = controller.syncRenderer,
                  controller.grouped, controller.isUnpaused else { return }
            controller.player.pause()
            app.syncPlay.engine.closeViewing(box, reason: .BACKGROUND_RENDERING)
            app.syncPlay.changed()
        }
        .modifier(StillRecordingQuestion(app: app))
        .alert(app.markingShow?.isWatched == true ? tr("Mark the whole show as unwatched?") : tr("Mark the whole show as watched?"),
               isPresented: Binding(get: { app.markingShow != nil }, set: { if !$0 { app.markingShow = nil } }), presenting: app.markingShow) { show in
            Button(show.isWatched ? tr("Mark unwatched") : tr("Mark watched")) { Task { await app.mark(show, watched: !show.isWatched) } }
            Button(tr("Cancel"), role: .cancel) {}
        } message: { show in
            Text([show.name, show.recursiveItemCount.map { trn($0, "{n} episode", "{n} episodes", ["n": counted($0)]) }].compactMap { $0 }.joined(separator: " · ") + "\n" + tr("Where you stopped in its episodes is forgotten."))
        }
        .alert(tr("That change didn't save. Try again."), isPresented: $app.changeFailed) { Button(tr("OK"), role: .cancel) {} }
        .alert(tr("Add a device"), isPresented: Binding(get: { app.letInNotice != nil }, set: { if !$0 { app.letInNotice = nil } }), presenting: app.letInNotice) { _ in
            Button(tr("OK"), role: .cancel) {}
        } message: { Text($0) }
        .alert(tr("Sign-in not saved"), isPresented: Binding(get: { app.storageError != nil }, set: { if !$0 { app.storageError = nil } })) {
            Button(tr("Try again")) { app.persist() }
            Button(tr("OK"), role: .cancel) { app.storageError = nil }
        } message: {
            Text(app.storageError ?? "")
        }
        .sheet(item: $app.signingInAgain) { account in
            NavigationStack {
                UserPickerView(server: account.server, name: account.username, userID: account.userId, deviceID: account.deviceID)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tr("Cancel")) { app.signingInAgain = nil } } }
            }
            .environmentObject(app)
        }
        #if os(tvOS)
        // The compact TV sheet clips the code and instructions when adding a second viewer.
        .fullScreenCover(isPresented: $app.addingAccount) { accountSignIn }
        .onOpenURL { url in Task { await WatchingShelf.open(url, app: app) } }
        #else
        // The iPad's small sheet cut off "Type an address" at its lower edge.
        .sheet(isPresented: $app.addingAccount) { accountSignIn.presentationSizing(.page) }
        #endif
        .fullScreenCover(item: lockedPlayer) { request in
            PlayerScreen(request: request).modifier(ViewerMotion()).environmentObject(app)
        }
    }

    private var accountSignIn: some View {
        NavigationStack { SignInFlowView(isAddingAccount: true) }
            .environmentObject(app)
    }

    /// AUTH-16: the player is shown only for the viewer past the PIN gate, whatever route set the request.
    private var lockedPlayer: Binding<PlayerRequest?> {
        Binding(get: { app.shownPlayer }, set: { app.player = $0 })
    }
}

enum MainTab: Hashable { case home, libraries, requests, search, settings, accounts, customize, live, library(String) }

/// A tab's name and picture. The iPad's sidebar paints its pictures in the color of the plate under the chosen one, which
/// left the others all but invisible (OBSERVED on iPadOS 27), so there they bring their own.
private struct TabLabel: View {
    let title, symbol: String
    init(_ title: String, _ symbol: String) { self.title = title; self.symbol = symbol }
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    #endif

    var body: some View {
        #if os(iOS)
        if width == .regular, let picture = UIImage(systemName: symbol)?.withTintColor(UIColor(Theme.text), renderingMode: .alwaysOriginal) {
            Label { Text(title) } icon: { Image(uiImage: picture) }
        } else { Label(title, systemImage: symbol) }
        #else
        Label(title, systemImage: symbol)
        #endif
    }
}

private struct MainTabStyle: ViewModifier {
    @Environment(\.dynamicTypeSize) private var textSize
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    #endif

    func body(content: Content) -> some View {
        #if os(iOS)
        // At accessibility sizes the iPad sidebar can break each label across individual
        // letters. Keep the standard tab bar and give the page its full reading width.
        if width == .regular && textSize.isAccessibilitySize {
            content.tabViewStyle(.tabBarOnly)
        } else {
            content.tabViewStyle(.sidebarAdaptable).tint(width == .regular ? Theme.sideBar : Theme.text)
        }
        #else
        content.tabViewStyle(.sidebarAdaptable)
        #endif
    }
}

/// Tab bar on iPhone and Apple TV; on iPad the same tabs adapt into a sidebar.
struct MainShell: View {
    @EnvironmentObject private var app: AppModel
    @State private var tab: MainTab = DebugLaunch.tab
    @State private var libraries: [MediaItem] = []
    @State private var consumedLanding = false
    @State private var landingItem: MediaItem?

    var body: some View {
        TabView(selection: Binding(get: { tab }, set: { chosen in
            consumedLanding = true
            tab = chosen
            app.wentElsewhere()
        })) {
            #if os(tvOS)
            Tab(app.account?.username ?? tr("Account"), systemImage: "person.crop.circle", value: MainTab.accounts) {
                RoutedStack { AccountsPage(home: { tab = .home; app.catalogChanged() }) }
            }
            // For translators: a tab at the foot of the phone's screen. As short as you can.
            Tab(tr("Search"), systemImage: "magnifyingglass", value: MainTab.search) { SearchView() }
            #endif
            Tab(value: MainTab.home) {
                RoutedStack {
                    HomeView(layoutReady: receiveLayout, openLibraries: { tab = .libraries })
                        #if os(tvOS)
                        .modifier(WithoutBar())
                        #endif
                        .navigationDestination(item: $landingItem) { library in LibraryDestination(library: library).modifier(MiniPlayerClearance()) }
                }
            // For translators: the app's start page, as a tab at the foot of the phone's screen. As short as you can.
            } label: { TabLabel(tr("Home"), "house") }
            Tab(value: MainTab.libraries) {
                RoutedStack {
                    LibrariesView()
                        #if os(tvOS)
                        .modifier(WithoutBar())
                        #endif
                }
            // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
            } label: { TabLabel(tr("Libraries"), "rectangle.stack") }
            #if os(tvOS)
            ForEach(libraries.filter { !$0.isLiveTvLibrary }) { library in
                Tab(library.name, systemImage: library.symbol, value: MainTab.library(library.id)) {
                    RoutedStack {
                        LibraryDestination(library: library, atRoot: true)
                    }
                }
            }
            if app.liveTVOffered {
                Tab(tr("Live TV"), systemImage: "antenna.radiowaves.left.and.right", value: MainTab.live) { RoutedStack { LiveTVRoute() } }
            }
            #endif
            // SEERR-05: only while this account has connected Seerr. On iOS it's hidden rather than left out, so
            // connecting doesn't rebuild the other tabs; tvOS has no hidden tabs.
            #if os(iOS)
            Tab(value: MainTab.requests) {
                RoutedStack { SeerrHubView() }.id(app.account?.key)
            // For translators: a tab at the foot of the phone's screen: films and shows asked for on Seerr. As short as you can.
            } label: { TabLabel(tr("Requests"), "plus.rectangle.on.rectangle") }
            .hidden(app.seerr.config(app.account?.key) == nil)
            #else
            if app.seerr.config(app.account?.key) != nil {
                // For translators: a tab at the foot of the phone's screen: films and shows asked for on Seerr. As short as you can.
                Tab(tr("Requests"), systemImage: "plus.rectangle.on.rectangle", value: MainTab.requests) {
                    RoutedStack { SeerrHubView() }.id(app.account?.key)
                }
            }
            #endif
            #if os(iOS)
            Tab(value: MainTab.search, role: .search) {
                SearchView()
            // For translators: a tab at the foot of the phone's screen. As short as you can.
            } label: { TabLabel(tr("Search"), "magnifyingglass") }
            #else
            // For translators: a button: choose which rows the Home page has, and their order.
            Tab(tr("Edit Home"), systemImage: "slider.horizontal.3", value: MainTab.customize) { RoutedStack { HomeEditor() } }
            #endif
            Tab(value: MainTab.settings) {
                SettingsTab()
            // For translators: a tab at the foot of the phone's screen. As short as you can.
            } label: { TabLabel(tr("Settings"), "gearshape") }
        }
        .modifier(MainTabStyle())
        #if os(iOS)
        .modifier(RemoteSheets(remote: app.remote))
        // With no network at all, a cold start goes straight to what still plays (OFF-04).
        .task {
            try? await Task.sleep(for: .milliseconds(400))
            if !app.downloads.networkUp, app.downloads.hasReady(app.account) { app.showingDownloads = true }
        }
        .onChange(of: app.showingDownloads) { _, show in if show { tab = .libraries } }
        #endif
        .onChange(of: app.seerr.config(app.account?.key) == nil) { _, gone in if gone && tab == .requests { tab = .home } }
        .task {
            guard let account = app.account, let client = app.client else { return }
            let info = try? await LiveTVClient(client: client).info(account: account)
            guard !Task.isCancelled, app.account?.key == account.key else { return }
            // No answer leaves what the kept Home knew.
            guard let info else { return }
            app.liveTVAnswered = account.key
            app.liveTVOffered = LiveInfo.offered(info, to: account.userId)
        }
        .modifier(MusicChrome(music: app.music))
        .modifier(WatchingNoteOverlay())
    }

    private func receiveLayout(_ layout: HomePreferences, _ views: [MediaItem]) {
        if libraries != views { libraries = views }
        guard !consumedLanding else { return }
        consumedLanding = true
        #if DEBUG
        if DebugLaunch.tab != .home { return }
        #endif
        if layout.landing == "libraries" { tab = .libraries; return }
        if let library = views.first(where: { "library:" + $0.id == layout.landing }) {
            #if os(tvOS)
            tab = library.isLiveTvLibrary ? .live : .library(library.id)
            #else
            landingItem = library
            #endif
        }
    }
}

private struct LibraryDestination: View {
    let library: MediaItem
    var atRoot = false
    var body: some View {
        if library.isLiveTvLibrary { LiveTVRoute() }
        else if let music = library.musicRoute { MusicRouteView(route: music) }
        else { LibraryView(library: library, atRoot: atRoot) }
    }
}

/// A navigation stack that knows how to open every route the catalog produces.
struct RoutedStack<Root: View>: View {
    @EnvironmentObject private var app: AppModel
    /// False where the page around the stack carries the bars itself (Settings' two columns).
    var bars = true
    var onOpenRootResult: (() -> Void)?
    @ViewBuilder var root: () -> Root
    @State private var path = NavigationPath()
    @State private var onScreen = false

    @ViewBuilder var body: some View {
        Group { if bars { stack.modifier(PlayingBars()) } else { stack } }
            .tint(Theme.tint)
            .onChange(of: path.count) { app.wentElsewhere() }
    }

    /// Asked for in the full-screen player, which may have taken this tab off the screen: then it opens on the way back.
    private func openMusicPage() {
        guard onScreen, let page = app.musicPage else { return }
        app.musicPage = nil
        path.append(Route.music(page))
    }

    private var stack: some View {
        NavigationStack(path: $path) {
            root()
                .modifier(MiniPlayerClearance())
                #if DEBUG
                .task { if let route = await DebugLaunch.routeFromEnvironment(app) { path.append(route) } }
                #endif
                .navigationDestination(for: Route.self) { route in
                    Group {
                        switch route {
                        case .item(let item): DetailView(seed: item)
                        case .library(let library):
                            LibraryDestination(library: library)
                        case .genre(let library, let genre): LibraryView(library: library, genre: genre)
                        case .kind(let collection, let kind): LibraryView(library: collection, kind: kind)
                        case .person(let id, let name): PersonView(personID: id, name: name)
                        case .photo(let photo, let sortBy, let descending):
                            PhotoViewer(photo: photo, sortBy: sortBy, descending: descending)
                                #if os(tvOS)
                                .modifier(WithoutBar())
                                #endif
                        case .liveTV: LiveTVRoute()
                        case .music(let music): MusicRouteView(route: music)
                        }
                    }
                    .modifier(MiniPlayerClearance())
                }
                .navigationDestination(for: SeerrTitleRoute.self) {
                    SeerrTitleView(route: $0).modifier(MiniPlayerClearance())
                }
        }
        .onChange(of: path.count) { previous, count in
            if previous == 0 && count > 0 { onOpenRootResult?() }
        }
        .onAppear { onScreen = true; openMusicPage() }.onDisappear { onScreen = false }
        .onChange(of: app.musicPage) { openMusicPage() }
    }
}

extension EnvironmentValues {
    /// How much the bars of what is playing cover at the bottom of a tab (0 while nothing plays).
    @Entry var playingBarsHeight: CGFloat = 0
}

/// What's playing on a TV or in the music player, one tap away under every tab (REM-01, MUS-03).
struct PlayingBars: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @State private var height: CGFloat = 0
    #if os(iOS)
    @State private var typing = false
    #endif

    func body(content: Content) -> some View {
        #if os(iOS)
        content.environment(\.playingBarsHeight, height).safeAreaInset(edge: .bottom, spacing: 0) {
            VStack(spacing: 0) {
                // Above the keyboard they would take the room of what is being typed; the tabs stay below it too.
                if app.pagesWithoutBar == 0, !typing {
                    MiniPlayer(music: app.music)
                    if !RemoteBar.usesAccessory { RemoteBar(remote: app.remote) }
                }
            }
            // The pages of a stack don't hear of this inset (OBSERVED on iOS 27: the last row stayed under the bar), so they are told.
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillChangeFrameNotification)) { note in
            guard let frame = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect else { return }
            // A keyboard of its own (iPad) only shows its narrow row of suggestions.
            typing = UIScreen.main.bounds.intersection(frame).height > 120
        }
        #else
        // A page opened on another covers the whole tab, so each page carries the strip itself (`MiniPlayerClearance`).
        content
        #endif
    }
}

/// A page that keeps the bars of what is playing off itself. On Apple TV it carries its own way to the player (Home's song
/// card, MUS-14, and the music pages); on a phone it is one task from start to end and the tabs step aside with them, so a
/// PIN pad's last row stays on the screen.
struct WithoutBar: ViewModifier {
    #if os(tvOS)
    func body(content: Content) -> some View { content.preference(key: BarePage.self, value: true) }
    #else
    @EnvironmentObject private var app: AppModel
    @Environment(\.horizontalSizeClass) private var width

    func body(content: Content) -> some View {
        content.onAppear { app.pagesWithoutBar += 1 }.onDisappear { app.pagesWithoutBar -= 1 }
            .toolbar(width == .compact ? .hidden : .automatic, for: .tabBar)
    }
    #endif
}

/// Keeps the end of a page above the bars of what is playing (MUS-03). On iOS the safe-area inset around a stack doesn't
/// reach its pages (OBSERVED on iOS 27): the last row stayed behind the bar, so each page takes the height itself.
/// On Apple TV this puts the strip on the page, laid over it: a page that draws to the screen's edge pushed an inset off the
/// screen (OBSERVED on tvOS 27). There is also room for a caption under a focused card (`MiniPlayer.captionClearance`).
struct MiniPlayerClearance: ViewModifier {
    #if os(tvOS)
    @EnvironmentObject private var app: AppModel
    @State private var height: CGFloat = 0
    @State private var bare = false
    #else
    @Environment(\.playingBarsHeight) private var height
    #endif

    func body(content: Content) -> some View {
        #if os(tvOS)
        content.safeAreaPadding(.bottom, height > 0 ? height + MiniPlayer.captionClearance : 0)
            // As tall as its room, whatever the page wants: without the zero the frame grows with the page.
            .frame(minWidth: 0, maxWidth: .infinity, minHeight: 0, maxHeight: .infinity, alignment: .top)
            .overlay(alignment: .bottom) {
                VStack(spacing: 0) { if !bare { MusicBar(music: app.music) } }
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
            }
            .onPreferenceChange(BarePage.self) { bare = $0 }
        #else
        content.safeAreaPadding(.bottom, height)
        #endif
    }
}

#if os(tvOS)
private struct BarePage: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
}
#endif

#if DEBUG && os(iOS)
/// Test seam for headless simulators, which have no rotate menu: launching with PICTURESHOW_ORIENTATION=landscape
/// (simctl: SIMCTL_CHILD_PICTURESHOW_ORIENTATION) turns the window. Debug builds only.
enum DebugOrientation {
    @MainActor static func applyFromEnvironment() async {
        guard let wanted = ProcessInfo.processInfo.environment["PICTURESHOW_ORIENTATION"] else { return }
        let mask: UIInterfaceOrientationMask = wanted == "landscape" ? .landscapeRight : .portrait
        // The request is honoured only once the scene is in the foreground.
        for _ in 0..<20 {
            if let scene = UIApplication.shared.connectedScenes.first(where: { $0.activationState == .foregroundActive }) as? UIWindowScene {
                // Not shown: debug log.
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { error in NSLog("PICTURESHOW_ORIENTATION refused: %@", error.localizedDescription) }
                scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
                return
            }
            try? await Task.sleep(for: .milliseconds(250))
        }
    }
}
#endif

#if !DEBUG
enum DebugLaunch { static let tab = MainTab.home }
#endif

#if DEBUG
/// Test seam: launching with PICTURESHOW_PLAY=<item id> (simctl: SIMCTL_CHILD_PICTURESHOW_PLAY) plays that item for
/// the signed-in viewer, so a headless Apple TV can reach a given file without typing a search. Debug builds only.
/// PICTURESHOW_LINK=<link> does what the Camera app does with a new screen's code, 3 seconds after the start: a simulator
/// takes minutes to fetch the site's file.
enum DebugLaunch {
    /// PICTURESHOW_TAB=settings (libraries, search, accounts) opens the app on that tab.
    static var tab: MainTab {
        switch ProcessInfo.processInfo.environment["PICTURESHOW_TAB"] {
        case "settings": return .settings
        case "libraries": return .libraries
        case "search": return .search
        case "accounts": return .accounts
        default: return .home
        }
    }

    private static var done = false
    @MainActor static func playFromEnvironment(_ app: AppModel) async {
        guard !done, let id = ProcessInfo.processInfo.environment["PICTURESHOW_PLAY"],
              let account = app.account, let client = app.client,
              let item = try? await client.item(account: account, id: id) else { return }
        done = true
        app.play(item, fromStart: ProcessInfo.processInfo.environment["PICTURESHOW_FROM_START"] == "1")
    }

    private static var opened = false
    /// PICTURESHOW_OPEN=<item id> opens that item's page (or a photo's viewer) in the first tab that asks.
    @MainActor static func routeFromEnvironment(_ app: AppModel) async -> Route? {
        guard !opened, let id = ProcessInfo.processInfo.environment["PICTURESHOW_OPEN"],
              let account = app.account, let client = app.client,
              let item = try? await client.item(account: account, id: id) else { return nil }
        opened = true
        return item.route
    }
}
#endif

#if os(iOS)
/// The Play on chooser and the remote, presented over every tab.
struct RemoteSheets: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var remote: RemoteControl
    func body(content: Content) -> some View {
        accessory(content)
            .sheet(isPresented: $remote.choosing) { PlayOnSheet(remote: remote, sync: app.syncPlay).environmentObject(app) }
            .sheet(isPresented: $remote.showingRemote) { RemoteScreen(remote: remote).presentationDetents([.large]) }
            .lookSheet(isPresented: $remote.watchingTogether) { WatchTogetherSheet(sync: app.syncPlay, item: nil).environmentObject(app) }
    }

    @ViewBuilder private func accessory(_ content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: remote.link != .none) { RemoteBar(remote: remote, accessory: true) }
        } else {
            content
        }
    }
}
#endif

#if os(iOS)
/// Only here so the phone player can hold the window to the picture's shape (TOUCH-10); everything else is SwiftUI's.
final class PictureshowAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        MainActor.assumeIsolated { PlayerTurn.held } ?? (UIDevice.current.userInterfaceIdiom == .phone ? .allButUpsideDown : .all)
    }
}
#endif
