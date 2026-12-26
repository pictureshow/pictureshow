// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import Combine
import VideoToolbox
import PictureshowCore

/// App-wide state: who is signed in, the clients that talk to their servers, and local preferences.
@MainActor final class AppModel: ObservableObject {
    @Published private(set) var snapshot: AccountSnapshot { didSet { Self.known(snapshot) } }
    /// AUTH-25: whose each sign-in is, for what is fetched without the viewer's client.
    private static func known(_ snapshot: AccountSnapshot) {
        SignInGate.saved(snapshot.accounts + (snapshot.owed ?? []).map(\.account), servers: snapshot.servers)
    }
    /// Bumped whenever something the viewer did may change what the catalog shows
    /// (a stopped playback, a watched or favourite toggle), so visible screens refetch.
    @Published private(set) var catalogRevision = 0
    @Published var preferences: Preferences { didSet { preferences.save() } }
    /// Set while the viewer is adding another account, so the sign-in flow shows over the app.
    @Published var addingAccount = false
    /// The address sign-in opens with, when it is known already.
    var addressToAdd: String?
    func addServer(at url: URL) { addressToAdd = url.absoluteString; addingAccount = true }
    #if os(iOS)
    /// JOIN-04: the code of a new screen, read with the phone's own camera, which opens the app with it.
    struct ScannedCode: Identifiable {
        let id = UUID()
        let ticket: JoinTicket
        /// The app was locked when it came, so whoever sees it past the lock has just typed the PIN.
        let locked: Bool
        /// It runs out on the other screen after five minutes too.
        let until = ContinuousClock.now + .seconds(300)
    }
    @Published var scanned: ScannedCode?
    @Published var scannedUnreadable = false
    func scanned(_ link: String) {
        guard let ticket = JoinTicket(link) else { return scannedUnreadable = true }
        scanned = ScannedCode(ticket: ticket, locked: account.map(pinGateNeeded) ?? false)
    }
    #endif
    /// CAT-20: each viewer's library pictures, read once per launch. Not published: a tile keeps its own copy.
    var libraryPictures: [String: [String: [HeroImage]]] = [:]
    /// When each playlist's pictures were read, and how often one was changed here.
    var playlistsRead: [String: Date] = [:]
    @Published private(set) var playlistEdits = 0
    @Published var player: PlayerRequest? {
        // Every teardown (closing, a relock, signing out, "Switch user") clears the viewing, and the window with it.
        didSet {
            if player == nil { pictureInPictureMoved(active: false, playing: false) }
            // MUS-11: music stops once before any video opens, whichever route opened it, and keeps its queue.
            else { music?.beforeVideo(); finishedViewings.clear() }
        }
    }
    /// PLAY-17: a new viewing (above) ends an earlier finished line; the player records its own natural end.
    @Published private(set) var finishedViewings = FinishedViewings()
    func playbackFinished(_ item: MediaItem) { finishedViewings.finished(item) }
    func leftDetail(_ id: String) { finishedViewings.clear(detailID: id) }
    /// AUTH-18 with TOUCH-15: whether a picture-in-picture window is up and whether its viewing plays, and the scene's
    /// last phase. Together they decide whether the time away runs (`ProfileLocks.swift`).
    var pictureInPictureActive = false
    var pictureInPicturePlaying = false
    var sceneInBackground = false
    /// The viewing on screen, which remote commands (REM-02) act on.
    weak var activeController: PlaybackController? { didSet { remoteTarget.viewingChanged() } }
    @Published var homeLayouts: [String: HomePreferences] = HomeLayoutCache.load()
    @Published var liveTVOffered = true
    /// The viewer whose server has said so in this run: what the kept Home knew no longer counts.
    var liveTVAnswered: String?
    var homeLayoutGenerations: [String: Int] = [:]
    var homeLayoutBase = HomeLayoutCache.load(key: "home-layouts.base.v1")
    @Published var homeLayoutPending: Set<String> = HomeLayoutCache.pending()
    @Published var savingLayouts: Set<String> = []
    @Published var layoutErrors: [String: String] = [:]
    @Published var editingHome = false
    /// The app's own screensaver is on (Apple TV): nobody reads the page under it.
    @Published var showsScreensaver = false
    let keptHomes: KeptHomes
    var keptOwners: Task<Void, Never>?
    /// The title last on screen in the player, for the page the viewer comes back to.
    var lastPlayed: String?
    /// HOME-32: what left Continue watching here and can be put back, and the note that says so.
    @Published var takenOut = TakenOut()
    @Published var watchingNote: WatchingNote?
    var homeLayoutSaving: Bool { account.map { savingLayouts.contains($0.key) } ?? false }
    var homeLayoutError: String? { account.flatMap { layoutErrors[$0.key] } }

    @Published private(set) var recentSearches: [String: [String]]
    private static let recentSearchesKey = "recent-searches.v1"
    private let store: AccountStore
    private var clients: [String: JellyfinClient] = [:]
    /// The round that asks for sign-outs the server hasn't heard of.
    var owing: Task<Void, Never>?
    /// Downloads for offline viewing (iOS and iPadOS; a TV says it can't).
    let downloads: Downloads
    /// The selected viewer's push socket, shared by remote control and SyncPlay.
    let socket: ServerSocket
    /// This device as a remote-control target for the viewer's other apps (REM-02).
    private(set) var remoteTarget: RemoteTarget!
    /// This phone or tablet as a remote for one of the viewer's TVs (REM-01).
    private(set) var remote: RemoteControl!
    /// Watch together for the selected viewer (SYN-01..11).
    private(set) var syncPlay: SyncPlaySession!
    /// Music for the selected viewer (MUS-01..11): its queue, output and lock-screen controls.
    private(set) var music: MusicHost!
    /// An album or artist asked for from the player; the tab on screen opens it.
    @Published var musicPage: MusicRoute?
    /// iPhone and iPad: pages on screen that keep the bars of what is playing off themselves (`WithoutBar`).
    @Published var pagesWithoutBar = 0
    /// Each account's Seerr connection (SEERR-01..07); its changes redraw whatever reads it through the app.
    let seerr = SeerrConnections()
    private var seerrChanges: AnyCancellable?
    private var downloadChanges: AnyCancellable?
    private var userDataChanges: ServerSocket.Subscription?
    /// Profile PINs on this device (AUTH-16..19); which viewer is unlocked lives only here, in memory.
    let pins: ProfileLockStore
    /// A viewer chosen while its PIN is asked for; it becomes current only once the PIN is right (AUTH-16).
    @Published var pinSwitch: Account?

    deinit {
        let socket = socket
        Task { @MainActor in socket.stop() }
    }

    init(store: AccountStore = AccountStore(), pinKeychain: KeychainBackend = SystemKeychain(), keptHomes: KeptHomes = .shared) {
        self.store = store
        self.keptHomes = keptHomes
        stops = StopKeeper(defaults: store.defaults)
        var saved = store.load()
        // AUTH-31: nobody is watching until somebody says so.
        if store.defaults.bool(forKey: LookSettings.asksWho), saved.accounts.count > 1, saved.selected != nil { saved.selected = nil; asksWho = true }
        snapshot = saved
        Self.known(saved)
        recentSearches = store.defaults.dictionary(forKey: Self.recentSearchesKey) as? [String: [String]] ?? [:]
        pins = ProfileLockStore(persistence: ProfileLockKeychain(keychain: pinKeychain))
        preferences = Preferences.load()
        downloads = Downloads(deviceName: DeviceIdentity.called, version: AppInfo.version)
        socket = ServerSocket(requestFor: { Self.makeClient(deviceID: $0.deviceID).socketRequest(account: $0) })
        downloads.start(accounts: snapshot.accounts)
        remoteTarget = RemoteTarget(app: self)
        remote = RemoteControl(app: self)
        syncPlay = SyncPlaySession(app: self)
        music = MusicHost(gateway: JellyfinMusicGateway(client: { [unowned self] in self.client(for: $0) }), store: FileMusicQueueStore())
        music.admitted = { [unowned self] in self.pastPinGate($0) }
        music.expire = { [unowned self] in self.expire($0) }
        music.client = { [unowned self] in self.client(for: $0) }
        music.metered = { MusicNetwork.shared.metered }
        _ = MusicNetwork.shared // it takes a moment to know, and the first film asks at once
        // MUS-10: downloaded tracks play from this device, and a download that finishes is used the next time its track starts.
        if Downloads.supported { music.local = DownloadsMusicLocal(downloads: downloads) }
        downloadChanges = downloads.$viewers.receive(on: RunLoop.main).sink { [weak self] _ in self?.music.downloadsChanged() }
        userDataChanges = socket.subscribe(["UserDataChanged"]) { [weak self] _, _, object in self?.serverUserDataChanged(object) }
        pins.load(keys: snapshot.accounts.map(\.key))
        seerr.load(keys: snapshot.accounts.filter { !$0.signedOut }.map(\.key))
        seerrChanges = seerr.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
        socket.follow(account)
        followKeptHomes()
        music.bind(account, known: musicOwners)
        keepAsking(atOnce: true)
        Task.detached(priority: .utility) { await AppleHEVCQualification.shared.warmUp() }
    }

    /// AUTH-31: the app has just opened and asks who is watching.
    @Published private(set) var asksWho = false
    var account: Account? { AccountBook.selected(in: snapshot) }
    var accounts: [Account] { snapshot.accounts }
    var servers: [Server] { snapshot.servers }

    func recordSearch(_ words: String, for key: String) {
        let term = CatalogRules.normalizedSearch(words)
        guard term.count >= 2, account?.key == key else { return }
        let previous = recentSearches[key, default: []].filter { $0.caseInsensitiveCompare(term) != .orderedSame }
        recentSearches[key] = [term] + previous.prefix(7)
        store.defaults.set(recentSearches, forKey: Self.recentSearchesKey)
    }

    func clearRecentSearches(for key: String) {
        recentSearches[key] = nil
        store.defaults.set(recentSearches, forKey: Self.recentSearchesKey)
    }

    /// One client per viewer, carrying that viewer's device id.
    func client(for account: Account) -> JellyfinClient {
        if let client = clients[account.key] { return client }
        let client = Self.makeClient(deviceID: account.deviceID)
        clients[account.key] = client
        return client
    }

    var client: JellyfinClient? { account.map { client(for: $0) } }

    /// Every request from here on carries the new name.
    func rename(device typed: String) {
        DeviceIdentity.given = typed
        clients = [:]
        downloads.deviceName = DeviceIdentity.called
    }

    /// What the server's proxy asks for has changed; an empty list takes it away.
    func setHeaders(_ headers: [CustomHeader], for server: Server) throws {
        try HeaderStore.replace(headers, server: server)
        for account in accounts where account.server.url == server.url { clients[account.key] = nil }
        catalogChanged()
    }

    /// Tests: the client a viewer's requests go through (a stubbed session, say).
    func useClient(_ client: JellyfinClient, for account: Account) { clients[account.key] = client }

    static func makeClient(deviceID: String, pending: SignInHeaders? = nil) -> JellyfinClient {
        var headers = HeaderStore.read()
        if let pending { headers[pending.origin] = pending.headers }
        return JellyfinClient(deviceID: deviceID, video: { .device },
                       deviceName: DeviceIdentity.called, version: AppInfo.version, headers: headers,
                       hevcTranscodeCapabilities: { await AppleHEVCQualification.shared.capabilities() })
    }

    func signedIn(_ account: Account) {
        clients[account.key] = nil
        update(AccountBook.signIn(account, into: snapshot))
        downloads.signedIn(account)
        addingAccount = false
        signingInAgain = nil
        // A password or Quick Connect sign-in opens the viewer and allows a new PIN without the old one (Forgot PIN).
        pins.provenByPassword(account.key)
    }

    /// A signed-out card the viewer chose: sign-in opens for its server with the username filled.
    @Published var signingInAgain: Account?

    func remember(_ server: Server) { update(AccountBook.remember(server, in: snapshot)) }

    func select(_ account: Account) {
        guard account.isSignedIn else { signingInAgain = account; return }
        // AUTH-16: switching to a viewer with a PIN asks first; the open viewer stays until it is right.
        if pins.switchNeedsPin(to: account.key, current: self.account?.key) { pinSwitch = account; return }
        choose(account)
    }

    /// Makes the viewer current once its PIN (if any) was typed.
    func choose(_ account: Account) {
        pinSwitch = nil
        var next = snapshot
        next.selected = account.key
        update(next)
    }

    /// Never waits for the server: one that is unreachable must not keep a viewer signed in on this device. It is asked
    /// again until it has cancelled the token (AUTH-10).
    /// A viewer whose session already expired is signed out too: its downloads and download token still go (OFF-09).
    /// AUTH-10: a sign-out that can't be saved doesn't happen: the session, the downloads and the rest stay as they were.
    @discardableResult func signOut(_ account: Account) -> Bool {
        do { try store.save(AccountBook.signOut(account.key, from: snapshot)) } catch { changeFailed = true; return false }
        // SYN-08: the group is left before the session ends, so the server doesn't keep a member that can't answer.
        let leaving = syncPlay.signingOut(account)
        cancel(account, client: account.isSignedIn ? client(for: account) : nil, after: leaving)
        // OFF-09: the viewer's downloads, their place and the download set's token go with the sign-in.
        if player?.account.key == account.key { player = nil }
        stops.forget(account: account.key)
        libraryPictures[account.key] = nil
        Task { await ArtworkLoader.shared.clear(account) }
        downloads.removeViewer(account)
        // SEERR-02: the account's Seerr connection goes with its sign-in.
        seerr.remove(account.key)
        clearRecentSearches(for: account.key)
        homeLayoutGenerations[account.key, default: 0] += 1
        layoutErrors[account.key] = nil
        homeLayouts.removeValue(forKey: account.key)
        homeLayoutBase.removeValue(forKey: account.key)
        HomeLayoutCache.save(homeLayoutBase, key: "home-layouts.base.v1")
        homeLayoutPending.remove(account.key)
        HomeLayoutCache.savePending(homeLayoutPending)
        HomeLayoutCache.save(homeLayouts)
        clients[account.key] = nil
        update(AccountBook.signOut(account.key, from: snapshot))
        return true
    }

    /// Forgets the viewer's card entirely, ending its session first if it still has one.
    func remove(_ account: Account) {
        guard signOut(account) else { return }
        pins.forget(account.key)
        clients[account.key] = nil
        homeLayoutGenerations[account.key, default: 0] += 1
        layoutErrors[account.key] = nil
        homeLayouts.removeValue(forKey: account.key)
        homeLayoutBase.removeValue(forKey: account.key)
        HomeLayoutCache.save(homeLayoutBase, key: "home-layouts.base.v1")
        homeLayoutPending.remove(account.key)
        HomeLayoutCache.savePending(homeLayoutPending)
        HomeLayoutCache.save(homeLayouts)
        update(AccountBook.remove(account.key, from: snapshot))
    }

    func forget(_ server: Server) {
        let leaving = snapshot.accounts.filter { $0.server.isSame(as: server) }
        for account in leaving { guard signOut(account) else { return }; pins.forget(account.key) }
        for account in leaving {
            homeLayouts.removeValue(forKey: account.key)
            homeLayoutPending.remove(account.key)
        }
        HomeLayoutCache.savePending(homeLayoutPending)
        HomeLayoutCache.save(homeLayouts)
        update(AccountBook.forget(server, from: snapshot))
        HeaderStore.retain(servers)
        clients.removeAll()
    }

    /// The server rejected a token: drop it, keeping the card, so the viewer signs in again instead of seeing empty screens.
    func expire(_ account: Account) {
        guard accounts.contains(where: { $0 == account }) else { return }
        clients[account.key] = nil
        update(AccountBook.expire(account.key, from: snapshot))
    }

    /// "Switch user" on the lock screen: back to the chooser without opening the locked viewer.
    func leaveLockedViewer() {
        player = nil
        var next = snapshot
        next.selected = nil
        update(next)
    }

    func catalogChanged() { catalogRevision += 1 }
    /// Its card is drawn from its first entries, so a change to them draws it again.
    func playlistChanged(_ id: String, account: Account) {
        libraryPictures[account.key]?[id] = nil
        playlistEdits += 1
    }

    let stops: StopKeeper
    /// The Play of a show or a season while the server says which episode. Dropped when the viewer goes elsewhere meanwhile.
    private var starting: Task<Void, Never>?
    func wentElsewhere() { starting?.cancel(); starting = nil }

    /// Display only: the stops this device's player reported, shown by the page the viewer returns to (`ReturnStops`).
    @Published private(set) var returnStops = ReturnStops()

    /// The player armed a stop report: from now until it lands, pages show the stop as the server will most likely
    /// record it. Call before the player closes, so the returning page's first frame already shows it.
    /// `type` is the item's Jellyfin type: video types are predicted by the server's video rule, others shown as reported.
    func stopReported(itemID: String, type: String, positionTicks: Int64, runtimeTicks: Int64?, naturalEnd: Bool, next: MediaItem? = nil) -> Int {
        returnStops.reported(itemID: itemID, stop: DetailReturn.reportedStop(positionTicks: positionTicks, runtimeTicks: runtimeTicks, naturalEnd: naturalEnd,
                                                                             video: Self.reportedStopVideoTypes.contains(type)),
                             next: next)
    }

    /// Jellyfin's Video items, whose stop the server records by its video rule (`UserDataManager.UpdatePlayState`).
    static let reportedStopVideoTypes: Set<String> = ["Movie", "Episode", "Video", "MusicVideo", "Trailer", "Recording"]

    /// The stop report finished: pages read again. `acknowledged` false (the report failed, or a download's stop went to
    /// its local outbox): the pages keep showing the stop until the server says something newer.
    func stopReportLanded(itemID: String, token: Int, acknowledged: Bool = true) {
        returnStops.landed(itemID: itemID, token: token, revision: catalogRevision + 1, acknowledged: acknowledged)
        catalogChanged()
    }

    /// The server took a change of this viewer's to an item. One to its watch state replaces any stop from before; a heart
    /// says nothing about the place.
    func viewerChanged(itemID: String, account: Account, watched: Bool) {
        if watched {
            stops.forget(itemID: itemID, account: account.key)
            returnStops.viewerChanged(itemID)
            downloads.markedOnline(account, itemID)
        }
        catalogChanged()
    }

    /// A whole show the viewer is asked about before every episode is marked: their places can't be brought back.
    @Published var markingShow: MediaItem?
    /// How letting a device in ended, when Add a device was no longer open.
    @Published var letInNotice: String?

    /// Watched, or not watched any more, from a card or a page.
    func toggleWatched(_ item: MediaItem) async {
        if item.type == "Series" { markingShow = item } else { await mark(item, watched: !item.isWatched) }
    }
    func mark(_ item: MediaItem, watched: Bool) async {
        await change(item, watched: true) { try await $0.played(account: $1, itemID: item.id, value: watched, at: Date()) }
    }

    /// The heart, from a card or a page.
    @discardableResult func toggleFavorite(_ item: MediaItem) async -> Bool {
        await change(item, watched: false) { try await $0.favorite(account: $1, itemID: item.id, value: !item.userData.isFavorite) }
    }

    /// A change the server didn't take, which the viewer is told about.
    @Published var changeFailed = false
    @discardableResult private func change(_ item: MediaItem, watched: Bool, _ send: (JellyfinClient, Account) async throws -> ItemUserData) async -> Bool {
        guard let account else { return false }
        do {
            _ = try await send(client(for: account), account)
            viewerChanged(itemID: item.id, account: account, watched: watched)
            return true
        } catch is CancellationError {
        } catch ClientError.invalidCredentials { expire(account)
        } catch { if self.account == account { changeFailed = true } }
        catalogChanged()
        return false
    }

    private func serverUserDataChanged(_ object: [String: Any]) {
        let list = ((object["Data"] as? [String: Any])?["UserDataList"] as? [[String: Any]]) ?? []
        let ids = list.compactMap { $0["ItemId"] as? String }
        guard !ids.isEmpty, returnStops.entries.values.contains(where: \.unconfirmed) else { return }
        returnStops.superseded(ids)
        catalogChanged()
    }

    /// A title's own Play uses its ready download, online or not, unless the viewer chose to stream (OFF-04a).
    /// LIVE-13: what is asked about before it plays.
    @Published var stillRecording: StillRecording?
    struct StillRecording { let item: MediaItem, channel: LiveChannel }
    /// A second at most: without the channel there is nothing to choose, and it plays.
    private func askWhereToBegin(_ item: MediaItem, account: Account) {
        wentElsewhere()
        let service = LiveTVClient(client: client(for: account))
        starting = Task {
            // Whichever comes first. A task group would wait for the slower one too.
            let (answers, answer) = AsyncStream<LiveChannel?>.makeStream()
            let asked = Task { answer.yield(try? await service.channel(account: account, recording: item)) }
            let clock = Task { try? await Task.sleep(for: .seconds(1)); answer.yield(nil) }
            var channel: LiveChannel?
            for await first in answers { channel = first; break }
            asked.cancel(); clock.cancel()
            guard !Task.isCancelled, self.account?.key == account.key else { return }
            if let channel { stillRecording = StillRecording(item: item, channel: channel) } else { play(item, fromStart: true) }
        }
    }

    func play(_ item: MediaItem, fromStart: Bool = false, stream: Bool = false, startTicks: Int64? = nil) {
        guard let account, !item.isMissing else { return }
        if !fromStart, startTicks == nil, !syncPlay.participating, LiveRules.asksWhereToBegin(item) { askWhereToBegin(item, account: account); return }
        wentElsewhere()
        if ["Season", "Series"].contains(item.type) {
            starting = Task { await playContainer(item, account: account, fromStart: fromStart, stream: stream) }
            return
        }
        // SYN-03: in a group, a chosen title becomes the group's queue; the server opens it on every device.
        if syncPlay.participating {
            syncPlay.queue(item, fromStart: fromStart)
            return
        }
        let ready = downloads.local(account, itemID: item.id)
        if offlineDetailPlaySource(ready: ready != nil, server: .unknown, explicitStream: stream) == .local, let ready {
            playLocal(ready, item: item, fromStart: fromStart, startTicks: startTicks)
            return
        }
        player = PlayerRequest(account: account, item: item, fromStart: fromStart, startTicks: startTicks)
    }

    /// Plays `titles` in order. The first goes on from where the viewer left it, except in a shuffle. Returns the list, which
    /// knows the title reached; nil where a group took only the first.
    @discardableResult func play(list titles: [MediaItem], shuffled: Bool = false, name: String? = nil, rest: ListReader? = nil) -> PlayingList? {
        guard let account, let first = titles.first else { return nil }
        if syncPlay.participating { play(first); return nil }
        let list = PlayingList(titles, name: name, rest: rest)
        player = PlayerRequest(account: account, item: first, fromStart: shuffled, list: list)
        return list
    }

    /// Plays a download from this device, whether or not the server is reachable (OFF-04a, OFF-11).
    func playLocal(_ media: LocalMedia, item: MediaItem? = nil, fromStart: Bool = false, startTicks: Int64? = nil, locked: Bool = false) {
        guard let account = accounts.first(where: { $0.key == media.accountKey }) ?? account else { return }
        player = PlayerRequest(account: account, item: item ?? media.entry.offlineItem, fromStart: fromStart, local: media, startTicks: startTicks, locked: locked)
    }

    /// Opened from Home and Settings, and at a cold start with no network when there are downloads to watch.
    @Published var showingDownloads = false

    /// Set when the sign-in couldn't be stored securely; the app shows it with a Retry.
    @Published var storageError: String?

    func update(_ next: AccountSnapshot) {
        if next.selected != snapshot.selected { liveTVOffered = true; liveTVAnswered = nil }
        #if os(tvOS)
        if AccountBook.selected(in: next) != account { WatchingShelf.clear() }
        #endif
        snapshot = next
        if next.selected != nil { asksWho = false }
        persist()
        followKeptHomes()
        socket.follow(account)
        remoteTarget.accountChanged()
        remote.accountChanged()
        syncPlay?.accountChanged()
        music?.bind(account, known: musicOwners)
    }

    /// The viewers whose saved music queue stays: every one still saved here and not signed out (MUS-08, AUTH-10).
    private var musicOwners: Set<String> { Set(snapshot.accounts.filter { !$0.signedOut }.map(\.key)) }

    func persist() {
        do { try store.save(snapshot); storageError = nil }
        catch { storageError = error.localizedDescription }
    }
}

struct PlayerRequest: Identifiable {
    let id = UUID()
    let account: Account
    let item: MediaItem
    let fromStart: Bool
    var local: LocalMedia? = nil
    /// Where a remote Play command asked to start (REM-03); nil uses the viewer's resume point.
    var startTicks: Int64? = nil
    /// Set when Watch together opened this viewing for the group's current entry.
    var sync: SyncStamp? = nil
    /// Set when a playlist, a collection or a shuffle started this: what Next goes to.
    var list: PlayingList? = nil
    /// The controls were locked in the title before it (TOUCH-16).
    var locked = false
}

enum AppInfo {
    static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.1.0" }
    static var build: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1" }
}

enum Appearance: String, Codable, CaseIterable, Identifiable {
    case system, dark, light
    var id: String { rawValue }
    var title: String { switch self { case .system: "System"; case .dark: "Dark"; case .light: "Light" } }
    var scheme: ColorScheme? {
        #if os(tvOS)
        return .dark
        #else
        switch self { case .system: nil; case .dark: .dark; case .light: .light }
        #endif
    }
}

/// Local settings. Playback ones reuse the shared core type so the server request is built the same way
/// on every platform; the rest are presentation choices that stay on this device.
struct Preferences: Codable, Equatable {
    var playback = PlaybackPreferences()
    var autoplayNextEpisode = true
    var appearance: Appearance = .system
    var skipBackSeconds = 10
    var skipForwardSeconds = 10

    private static let key = "preferences.v1"
    static func load() -> Preferences {
        guard let data = UserDefaults.standard.data(forKey: key),
              let value = try? JSONDecoder().decode(Preferences.self, from: data) else { return Preferences() }
        return value
    }
    func save() {
        if let data = try? JSONEncoder().encode(self) { UserDefaults.standard.set(data, forKey: Self.key) }
    }
}

/// Kept separate from account snapshots, which have a simulator file fallback.
enum HeaderStore {
    private static let service = "app.pictureshow.server-headers"
    private static let keychain = SystemKeychain()
    /// What a request to this address carries, for everything that doesn't go through the viewer's client: the system
    /// player, downloads and subtitles. Empty for any other origin.
    static func fields(for url: URL) -> [String: String] { ServerHeaders.fields(for: url, byOrigin: read()) }

    static func read() -> [String: [CustomHeader]] {
        guard let data = keychain.read(service: service).0 else { return [:] }
        return (try? JSONDecoder().decode([String: [CustomHeader]].self, from: data)) ?? [:]
    }

    static func save(_ pending: SignInHeaders?, server: Server) throws {
        guard let pending, pending.matches(serverURL: server.url.absoluteString) else { return }
        var current = read()
        current[pending.origin] = pending.headers
        guard keychain.write(try JSONEncoder().encode(current), service: service) == 0 else {
            throw CocoaError(.fileWriteNoPermission)
        }
    }

    static func replace(_ headers: [CustomHeader], server: Server) throws {
        guard let origin = ServerHeaders.secureOrigin(server.url.absoluteString) else { return }
        var current = read()
        current[origin] = headers.isEmpty ? nil : headers
        guard keychain.write(try JSONEncoder().encode(current), service: service) == 0 else { throw CocoaError(.fileWriteNoPermission) }
    }

    static func retain(_ servers: [Server]) {
        let saved = read()
        let keep = ServerHeaders.retainedOrigins(Array(saved.keys), serverURLs: servers.map { $0.url.absoluteString })
        if keep.isEmpty { keychain.delete(service: service) }
        else if let data = try? JSONEncoder().encode(saved.filter { keep.contains($0.key) }) {
            _ = keychain.write(data, service: service)
        }
    }
}
