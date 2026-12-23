// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import Combine
import VideoToolbox
import PictureshowCore

/// App-wide state: who is signed in, the clients that talk to their servers, and local preferences.
@MainActor final class AppModel: ObservableObject {
    @Published private(set) var snapshot: AccountSnapshot
    /// Bumped whenever something the viewer did may change what the catalog shows
    /// (a stopped playback, a watched or favourite toggle), so visible screens refetch.
    @Published private(set) var catalogRevision = 0
    @Published var preferences: Preferences { didSet { preferences.save() } }
    /// Set while the viewer is adding another account, so the sign-in flow shows over the app.
    @Published var addingAccount = false
    /// CAT-20: each viewer's library pictures, read once per launch. Not published: a tile keeps its own copy.
    var libraryPictures: [String: [String: [HeroImage]]] = [:]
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
    var homeLayoutGenerations: [String: Int] = [:]
    var homeLayoutBase = HomeLayoutCache.load(key: "home-layouts.base.v1")
    @Published var homeLayoutPending: Set<String> = HomeLayoutCache.pending()
    @Published var savingLayouts: Set<String> = []
    @Published var layoutErrors: [String: String] = [:]
    @Published var editingHome = false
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
        snapshot = store.load()
        recentSearches = store.defaults.dictionary(forKey: Self.recentSearchesKey) as? [String: [String]] ?? [:]
        pins = ProfileLockStore(persistence: ProfileLockKeychain(keychain: pinKeychain))
        preferences = Preferences.load()
        downloads = Downloads(deviceName: DeviceIdentity.name, version: AppInfo.version)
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
        Task.detached(priority: .utility) { await AppleHEVCQualification.shared.warmUp() }
    }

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

    /// Tests: the client a viewer's requests go through (a stubbed session, say).
    func useClient(_ client: JellyfinClient, for account: Account) { clients[account.key] = client }

    static func makeClient(deviceID: String, pending: SignInHeaders? = nil) -> JellyfinClient {
        var headers = HeaderStore.read()
        if let pending { headers[pending.origin] = pending.headers }
        return JellyfinClient(deviceID: deviceID, supportsHEVC: VTIsHardwareDecodeSupported(kCMVideoCodecType_HEVC),
                       deviceName: DeviceIdentity.name, version: AppInfo.version, headers: headers,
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

    /// Ends the session on the server when it can, but never waits on it: a server that is
    /// unreachable must not keep a viewer signed in on this device.
    /// A viewer whose session already expired is signed out too: its downloads and download token still go (OFF-09).
    func signOut(_ account: Account) {
        // SYN-08: the group is left before the session ends, so the server doesn't keep a member that can't answer.
        let leaving = syncPlay.signingOut(account)
        if account.isSignedIn {
            let client = client(for: account)
            Task { await leaving?.value; try? await client.logout(account: account) }
        }
        // OFF-09: the viewer's downloads, their place and the download set's token go with the sign-in.
        if player?.account.key == account.key { player = nil }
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
    }

    /// Forgets the viewer's card entirely, ending its session first if it still has one.
    func remove(_ account: Account) {
        signOut(account)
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
        for account in snapshot.accounts where account.server.url == server.url { signOut(account); pins.forget(account.key) }
        for account in snapshot.accounts where account.server.url == server.url {
            homeLayouts.removeValue(forKey: account.key)
            homeLayoutPending.remove(account.key)
        }
        HomeLayoutCache.savePending(homeLayoutPending)
        HomeLayoutCache.save(homeLayouts)
        update(AccountBook.forget(server: server.url, from: snapshot))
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

    /// The viewer changed an item's watch state or favorite here: its server answer replaces any unconfirmed stop.
    func viewerChanged(itemID: String) {
        returnStops.viewerChanged(itemID)
        catalogChanged()
    }

    private func serverUserDataChanged(_ object: [String: Any]) {
        let list = ((object["Data"] as? [String: Any])?["UserDataList"] as? [[String: Any]]) ?? []
        let ids = list.compactMap { $0["ItemId"] as? String }
        guard !ids.isEmpty, returnStops.entries.values.contains(where: \.unconfirmed) else { return }
        returnStops.superseded(ids)
        catalogChanged()
    }

    /// A title's own Play uses its ready download, online or not, unless the viewer chose to stream (OFF-04a).
    func play(_ item: MediaItem, fromStart: Bool = false, stream: Bool = false, startTicks: Int64? = nil) {
        guard let account, !item.isMissing else { return }
        if ["Season", "Series"].contains(item.type) {
            Task { await playContainer(item, account: account, fromStart: fromStart, stream: stream) }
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
    @discardableResult func play(list titles: [MediaItem], shuffled: Bool = false, name: String? = nil) -> PlayingList? {
        guard let account, let first = titles.first else { return nil }
        if syncPlay.participating { play(first); return nil }
        let list = PlayingList(titles, name: name)
        player = PlayerRequest(account: account, item: first, fromStart: shuffled, list: list)
        return list
    }

    /// Plays a download from this device, whether or not the server is reachable (OFF-04a, OFF-11).
    func playLocal(_ media: LocalMedia, item: MediaItem? = nil, fromStart: Bool = false, startTicks: Int64? = nil) {
        guard let account = accounts.first(where: { $0.key == media.accountKey }) ?? account else { return }
        player = PlayerRequest(account: account, item: item ?? media.entry.offlineItem, fromStart: fromStart, local: media, startTicks: startTicks)
    }

    /// Opened from Home and Settings, and at a cold start with no network when there are downloads to watch.
    @Published var showingDownloads = false

    /// Set when the sign-in couldn't be stored securely; the app shows it with a Retry.
    @Published var storageError: String?

    private func update(_ next: AccountSnapshot) {
        if next.selected != snapshot.selected { liveTVOffered = true }
        #if os(tvOS)
        if AccountBook.selected(in: next) != account { WatchingShelf.clear() }
        #endif
        snapshot = next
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

    static func retain(_ servers: [Server]) {
        let saved = read()
        let keep = ServerHeaders.retainedOrigins(Array(saved.keys), serverURLs: servers.map { $0.url.absoluteString })
        if keep.isEmpty { keychain.delete(service: service) }
        else if let data = try? JSONEncoder().encode(saved.filter { keep.contains($0.key) }) {
            _ = keychain.write(data, service: service)
        }
    }
}
