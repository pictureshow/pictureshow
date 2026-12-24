// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import AVFoundation
import PictureshowCore

@main struct PictureshowApp: App {
    @StateObject private var app = AppModel()
    @StateObject private var supporter = SupporterModel(store: StoreKitSupporter())
    #if os(iOS)
    @UIApplicationDelegateAdaptor(PictureshowAppDelegate.self) private var appDelegate
    #endif

    init() {
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        // Four library tabs don't fit a phone in equal parts: "Recommended" needs more than "All".
        UISegmentedControl.appearance().apportionsSegmentWidthsByContent = true
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .modifier(ViewerMotion())
                .environmentObject(app)
                .environmentObject(supporter)
                .task {
                    #if DEBUG
                    // Hosted tests set up their own StoreKit session before starting a listener.
                    guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else { return }
                    #endif
                    supporter.startObserving()
                }
                .tint(Theme.accent)
                .preferredColorScheme(app.preferences.appearance.scheme)
                #if DEBUG && os(iOS)
                .task { await DebugOrientation.applyFromEnvironment() }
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

    var body: some View {
        Group {
            if let account = app.account {
                // AUTH-16: the lock stands in for the whole app, so nothing behind it is built.
                if app.pinGateNeeded(account) {
                    ProfileLockScreen(account: account).id(account.key)
                } else {
                    MainShell().id(account.key)
                        .modifier(ScreensaverHost())
                        // Past the gate this viewer is the open one, so leaving it locks it again behind its PIN.
                        .task(id: account.key) { if app.pins.unlocked != account.key { app.pins.markUnlocked(account.key) } }
                }
            } else {
                NavigationStack { SignInFlowView() }
            }
        }
        .pageBackground()
        // PLAY-30 and SAVER-01 count time from the viewer's last touch or press anywhere in the app.
        .background(InputWatcherInstaller())
        // SYN-08: video rendering in the background leaves the group once; with no player open the device stays.
        // AUTH-18: five minutes away locks again.
        .onChange(of: scenePhase) { _, phase in app.sceneMoved(to: phase) }
        .sheet(item: $app.pinSwitch) { account in ProfilePinSwitchSheet(account: account).environmentObject(app) }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .background, let controller = app.activeController, let box = controller.syncRenderer,
                  controller.grouped, controller.isUnpaused else { return }
            controller.player.pause()
            app.syncPlay.engine.closeViewing(box, reason: .BACKGROUND_RENDERING)
            app.syncPlay.changed()
        }
        .alert("Sign-in not saved", isPresented: Binding(get: { app.storageError != nil }, set: { if !$0 { app.storageError = nil } })) {
            Button("Try again") { app.persist() }
            Button("OK", role: .cancel) { app.storageError = nil }
        } message: {
            Text(app.storageError ?? "")
        }
        .sheet(item: $app.signingInAgain) { account in
            NavigationStack {
                Group {
                    #if os(tvOS)
                    UserPickerView(server: account.server, name: account.username, userID: account.userId, deviceID: account.deviceID)
                    #else
                    PasswordView(server: account.server, username: account.username, deviceID: account.deviceID)
                    #endif
                }
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { app.signingInAgain = nil } } }
            }
            .environmentObject(app)
        }
        #if os(tvOS)
        // The compact TV sheet clips the code and instructions when adding a second viewer.
        .fullScreenCover(isPresented: $app.addingAccount) { accountSignIn }
        .onOpenURL { url in Task { await WatchingShelf.open(url, app: app) } }
        #else
        .sheet(isPresented: $app.addingAccount) { accountSignIn }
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
            content.tabViewStyle(.sidebarAdaptable).tint(width == .regular ? Theme.sideBar : Theme.accent)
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
        })) {
            #if os(tvOS)
            Tab(app.account?.username ?? "Account", systemImage: "person.crop.circle", value: MainTab.accounts) {
                RoutedStack { AccountsPage(settings: { tab = .settings }) }
            }
            Tab("Search", systemImage: "magnifyingglass", value: MainTab.search) { SearchView() }
            #endif
            Tab("Home", systemImage: "house", value: MainTab.home) {
                RoutedStack {
                    HomeView(layoutReady: receiveLayout, openLibraries: { tab = .libraries })
                        .navigationDestination(item: $landingItem) { library in LibraryDestination(library: library) }
                }
            }
            Tab("Libraries", systemImage: "rectangle.stack", value: MainTab.libraries) {
                RoutedStack { LibrariesView() }
            }
            #if os(tvOS)
            ForEach(libraries.filter { !$0.isLiveTvLibrary }) { library in
                Tab(library.name, systemImage: library.symbol, value: MainTab.library(library.id)) {
                    RoutedStack {
                        LibraryDestination(library: library, atRoot: true)
                    }
                }
            }
            if app.liveTVOffered {
                Tab("Live TV", systemImage: "antenna.radiowaves.left.and.right", value: MainTab.live) { RoutedStack { LiveTVRoute() } }
            }
            #endif
            // SEERR-05: only while this account has connected Seerr. On iOS it's hidden rather than left out, so
            // connecting doesn't rebuild the other tabs; tvOS has no hidden tabs.
            #if os(iOS)
            Tab("Requests", systemImage: "plus.rectangle.on.rectangle", value: MainTab.requests) {
                RoutedStack { SeerrHubView() }.id(app.account?.key)
            }
            .hidden(app.seerr.config(app.account?.key) == nil)
            #else
            if app.seerr.config(app.account?.key) != nil {
                Tab("Requests", systemImage: "plus.rectangle.on.rectangle", value: MainTab.requests) {
                    RoutedStack { SeerrHubView() }.id(app.account?.key)
                }
            }
            #endif
            #if os(iOS)
            Tab(value: MainTab.search, role: .search) {
                SearchView()
            }
            #else
            Tab("Edit Home", systemImage: "slider.horizontal.3", value: MainTab.customize) { RoutedStack { HomeEditor() } }
            #endif
            Tab("Settings", systemImage: "gearshape", value: MainTab.settings) {
                SettingsTab()
            }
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
            guard !Task.isCancelled, app.account == account else { return }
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
    /// The mini player's height (0 while nothing plays), for the pages' bottom inset on tvOS.
    @State private var miniPlayerHeight: CGFloat = 0

    @ViewBuilder var body: some View {
        Group { if bars { stack.modifier(PlayingBars(height: $miniPlayerHeight)) } else { stack } }
            .tint(Theme.accent)
    }

    private var stack: some View {
        NavigationStack(path: $path) {
            root()
                .modifier(MiniPlayerClearance(height: miniPlayerHeight))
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
                        case .photo(let photo, let sortBy, let descending): PhotoViewer(photo: photo, sortBy: sortBy, descending: descending)
                        case .liveTV: LiveTVRoute()
                        case .music(let music): MusicRouteView(route: music)
                        }
                    }
                    .modifier(MiniPlayerClearance(height: miniPlayerHeight))
                }
                .navigationDestination(for: SeerrTitleRoute.self) {
                    SeerrTitleView(route: $0).modifier(MiniPlayerClearance(height: miniPlayerHeight))
                }
        }
        .onChange(of: path.count) { previous, count in
            if previous == 0 && count > 0 { onOpenRootResult?() }
        }
    }
}

/// What's playing on a TV or in the music player, one tap away under every tab (REM-01, MUS-03).
struct PlayingBars: ViewModifier {
    @EnvironmentObject private var app: AppModel
    var height: Binding<CGFloat> = .constant(0)

    func body(content: Content) -> some View {
        content
        #if os(iOS)
            .safeAreaInset(edge: .bottom, spacing: 0) { if !RemoteBar.usesAccessory { RemoteBar(remote: app.remote) } }
        #endif
            .safeAreaInset(edge: .bottom, spacing: 0) {
                MiniPlayer(music: app.music)
                    // The bar's own height: on tvOS its frame here also spans the screen's bottom safe area, which
                    // the pages already keep.
                    .onGeometryChange(for: CGFloat.self) { max(0, $0.size.height - $0.safeAreaInsets.bottom) } action: { height.wrappedValue = $0 }
            }
    }
}

/// The one bottom inset every page in a `RoutedStack` gets from the mini player (MUS-03), so scrolling pages end
/// above it. On tvOS the safe-area inset around the stack doesn't reach its pages: they kept only the screen's safe
/// area, scrolled under the bar and stopped a focused bottom row with its captions behind it. So on tvOS each page
/// takes the bar's height as extra safe area, plus room for a caption under a focused card
/// (`MiniPlayer.captionClearance`). Pages still draw through that area; only where scrolling and focus stop moves.
/// iOS keeps the stack's inset alone, as before.
struct MiniPlayerClearance: ViewModifier {
    let height: CGFloat

    func body(content: Content) -> some View {
        #if os(tvOS)
        content.safeAreaPadding(.bottom, height > 0 ? height + MiniPlayer.captionClearance : 0)
        #else
        content
        #endif
    }
}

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
            .sheet(isPresented: $remote.watchingTogether) { WatchTogetherSheet(sync: app.syncPlay, item: nil).environmentObject(app) }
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
