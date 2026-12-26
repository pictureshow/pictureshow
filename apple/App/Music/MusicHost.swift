// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// What a screen asks to play: its tracks in order, which one first, and the list it came from.
struct MusicPlay {
    var owner: String
    var tracks: [MusicCard]
    var start: Int?
    var context: String
    var contextName: String?
    var shuffle = false
}

/// Downloaded tracks, as the queue sees them (MUS-10): a file to play instead of a stream, the saved cover, and the outbox
/// a listen is written to until the server can hear about it.
@MainActor protocol MusicLocal: AnyObject {
    /// A ready, whole download of this track, as something to play; nil when it isn't on this device.
    func decision(_ account: Account, media: String) -> PlayDecision?
    /// Tracks this viewer has ready here.
    func downloaded(_ account: Account) -> Set<String>
    func art(_ account: Account, media: String) -> URL?
    /// A local listen's report ("start", "progress" or "stopped"), into the same outbox video downloads use.
    func report(_ account: Account, media: String, serial: String, report: String, ticks: Int64, runtimeTicks: Int64?)
}

/// A queue entry's source: a server stream, or (local) a downloaded file that asks the server nothing.
struct PreparedTrack {
    var decision: PlayDecision
    var media: String
    var local = false
}

/// A song taken out of Up next, and the edit that puts it back.
/// What the listener just took off the list, for its Undo: one song, or all that was to come.
struct RemovedTracks {
    enum Kind { case song(String?), upcoming(Int) }
    /// The song the list goes back to.
    let entry: String
    let kind: Kind
    /// Where it stood in Up next.
    let row: Int
    let back: [String: Any]

    var words: String {
        switch kind {
        case .song(let title): tr("Removed {title}", ["title": title ?? tr("Unknown track")])
        case .upcoming(let count): trn(count, "Cleared {n} song", "Cleared {n} songs")
        }
    }
}

struct MusicPrompt: Identifiable {
    let id = UUID()
    var play: MusicPlay
}

/// The music queue and its output for the selected viewer (MUS-03..08, QUE-01..08).
///
/// Every edit takes one road: it is reduced by the shared queue reducer, saved for this viewer, published, and only then
/// applied to the output, which holds the reducer's window of the queue (MusicQueue.window/plan). Reports go on their own
/// ordered line through the shared report reducer, so one track is one viewing however the output got there.
@MainActor final class MusicHost: ObservableObject {
    static let progressSeconds = 10
    static let positionSeconds = 5

    // What the screens read.
    @Published private(set) var account: Account?
    @Published private(set) var committed: [String: Any] = [:]
    @Published private(set) var cards: [String: MusicCard] = [:]
    @Published private(set) var contextName: String?
    /// The entries the listener put in the queue one by one.
    /// The song last taken out of Up next, until the list is closed (QUE-03).
    @Published private(set) var removed: RemovedTracks?
    @Published private(set) var isPlaying = false
    @Published private(set) var buffering = false { didSet { if buffering != oldValue { showWaiting() } } }
    /// Standing still for long enough to say so.
    @Published private(set) var waiting = false
    private var soon: Task<Void, Never>?
    @Published private(set) var outputActive = false
    /// A call or another app has the sound.
    @Published private(set) var interrupted = false
    @Published private(set) var seconds: Double = 0
    @Published private(set) var output: MusicOutput?
    @Published var message: String?
    @Published private(set) var canRetrySave = false
    @Published var prompt: MusicPrompt?
    @Published var showingNowPlaying = false
    /// The viewer took this queue off Home (MUS-14). It stays under Music, and the next play brings it back.
    @Published private(set) var putAway = false
    /// Tracks downloaded for this viewer, as last read; their art is the saved file.
    @Published private(set) var downloadedNow: Set<String> = []

    // Collaborators.
    private let gateway: MusicGateway
    private let store: MusicQueueStore
    private let makeEngine: @MainActor () -> MusicEngine
    /// AUTH-18: whether this viewer may start sound now (the current viewer, past the PIN gate).
    var admitted: (Account) -> Bool = { _ in true }
    /// A 401 on a stream marks the viewer expired, as for video.
    var expire: (Account) -> Void = { _ in }
    var quality: () -> String = { MusicSettings.quality }
    var metered: () -> Bool = { false }
    var route: () -> String = { MusicAudioSession.route() }
    /// For artwork on the lock screen.
    var client: ((Account) -> JellyfinClient)?
    let nowPlaying: MusicNowPlaying
    /// Downloads, where the device has them (not Apple TV).
    var local: MusicLocal?

    // The queue.
    private var queueStore: [String: Any] = [:]
    private var sequence: Int64 = 0
    /// Which album, playlist or mix the queue came from.
    private(set) var playContext: String?
    private(set) lazy var mark = MusicMark(self)
    private var session: [String: Any] = [:]
    private var binding = 0
    private var tail: Task<Void, Never>?
    private var restoring: Task<Void, Never>?

    // The output.
    private(set) var engine: MusicEngine?
    private var prepared: [String: PreparedTrack] = [:]
    /// Songs whose file didn't open here, by id: the server converts them (`convertInstead`).
    private var converted: Set<String> = []
    /// The next window starts the player anew: the song it held didn't open.
    private var reopening = false
    private var preparing: Task<Void, Never>?
    private var ceiling = 0
    private var ticker: Task<Void, Never>?
    private var lastTicks: Int64 = 0

    // Reports.
    private var reports: [String: Any] = [:]
    private var viewings: [String: PreparedTrack] = [:]
    private var reportTail: Task<Void, Never>?

    init(gateway: MusicGateway, store: MusicQueueStore, makeEngine: @escaping @MainActor () -> MusicEngine = { @MainActor in QueuePlayerEngine() },
         nowPlayingSystem: NowPlayingSystem? = nil) {
        self.gateway = gateway
        self.store = store
        self.makeEngine = makeEngine
        nowPlaying = MusicNowPlaying(system: nowPlayingSystem ?? SystemNowPlaying())
        nowPlaying.host = self
        MusicAudioSession.host = self
    }

    // MARK: Reading the queue

    var order: [String] { committed["order"] as? [String] ?? [] }
    var current: String? { committed["current"] as? String }
    var paused: Bool { committed["paused"] as? Bool ?? true }
    var repeatMode: String { committed["repeat"] as? String ?? "off" }
    var shuffled: Bool { committed["shuffled"] as? Bool ?? false }
    var positionTicks: Int64 { Int64(committed["positionTicks"] as? String ?? "") ?? 0 }
    private var entryMedia: [String: String] {
        Dictionary((committed["entries"] as? [[String: Any]] ?? []).compactMap { e in (e["id"] as? String).map { ($0, e["media"] as? String ?? "") } }, uniquingKeysWith: { a, _ in a })
    }
    /// A queued track as the screens and the lock screen show it: a downloaded one's art is its saved file, so it shows with no
    /// server wherever it was queued from (MUS-10). What's saved with the queue keeps the server's address.
    func card(entry: String?) -> MusicCard? {
        guard let media = entry.flatMap({ entryMedia[$0] }), var card = cards[media] else { return nil }
        if downloadedNow.contains(media), let account, let art = local?.art(account, media: media) { card.art = art }
        return card
    }
    var currentCard: MusicCard? { card(entry: current) }
    var upNext: [String] { MusicQueue.upcoming(order: order, current: current) }
    var hasQueue: Bool { current != nil }
    var durationSeconds: Double? {
        if let d = engine?.duration { return d }
        return currentCard?.durationTicks.map { Double($0) / 10_000_000 }.flatMap { $0 > 0 ? $0 : nil }
    }
    /// Some of the queue has been heard, so playing goes on rather than starts.
    var underway: Bool { sounding || positionSeconds >= 1 || current != order.first }
    var positionSeconds: Double { engine != nil ? seconds : Double(positionTicks) / 10_000_000 }
    var hasNext: Bool { !upNext.isEmpty || repeatMode != "off" }

    // MARK: The road

    private func enqueue(_ job: @escaping @MainActor () async -> Void) {
        let asked = binding, previous = tail
        tail = Task { @MainActor [weak self] in
            await previous?.value
            guard let self, asked == self.binding else { return }
            await job()
        }
    }

    /// A step asked for one viewer runs for that viewer or not at all (MUS-08 account isolation).
    private func enqueueFor(_ owner: String, _ job: @escaping @MainActor () async -> Void) {
        let previous = tail
        tail = Task { @MainActor [weak self] in
            await previous?.value
            guard let self, owner == self.account?.key else { return }
            await job()
        }
    }

    /// Waits until every queued step, preparation and report has run. For tests and the debug seam.
    func settle() async {
        for _ in 0..<50 {
            let t = tail, p = preparing, r = reportTail, s = restoring
            await t?.value; await p?.value; await r?.value; await s?.value
            if t == tail && p == preparing && r == reportTail && s == restoring { return }
        }
    }

    // MARK: Accounts

    /// The selected viewer changed (or signed out, or got a new token). `known` are every viewer still saved here.
    func bind(_ next: Account?, known: Set<String>) {
        let previous = account
        if previous?.key == next?.key {
            account = next
            if let previous, let next, previous.accessToken != next.accessToken { enqueue { await self.renewed() } }
            return
        }
        if previous != nil {
            if session["intent"] as? String ?? "stopped" != "stopped" { applySession("sign-out") }
            teardown()
            if let previous, !known.contains(previous.key) { store.delete(previous.key) }
        }
        store.retain(known)
        account = next
        binding += 1
        restoring?.cancel()
        reports = [:]; viewings = [:]
        session = [:]
        playContext = nil; contextName = nil; putAway = false
        sequence = 0
        cards = [:]
        message = nil; prompt = nil; removed = nil; canRetrySave = false; showingNowPlaying = false
        downloadedNow = next.flatMap { local?.downloaded($0) } ?? []
        queueStore = ["committed": ["server": next?.server.serverId ?? "", "viewer": next?.userId ?? ""]]
        committed = (try? ControlReducers.reduce(suite: "queue-edit", operation: "store", state: queueStore, event: ["op": "retry-persist"]))?["committed"] as? [String: Any] ?? [:]
        guard let next else { return }
        let bound = binding, empty = committed
        // The server check runs off the road, so Play and Stop never wait on it.
        restoring = Task { [weak self] in await self?.restore(next, bound: bound, empty: empty) }
    }

    private func restore(_ account: Account, bound: Int, empty: [String: Any]) async {
        guard let saved = store.load(account.key), saved.queue["server"] as? String == account.server.serverId,
              saved.queue["viewer"] as? String == account.userId else { return }
        let media = Array(NSOrderedSet(array: (saved.queue["entries"] as? [[String: Any]] ?? []).compactMap { $0["media"] as? String })) as? [String] ?? []
        var accessible = Set(media)
        do { accessible = try await gateway.accessible(account, ids: media) }
        catch { accessible = Set(media) } // One failed request keeps every saved track (QUE-07).
        guard !Task.isCancelled else { return }
        enqueue { [weak self] in
            guard let self, self.binding == bound, self.account?.key == account.key, NSDictionary(dictionary: self.committed).isEqual(to: empty) else { return }
            await self.applyRestore(account, saved: saved, accessible: accessible)
        }
    }

    private func applyRestore(_ account: Account, saved: MusicSnapshot, accessible: Set<String>) async {
        let ids = (saved.queue["entries"] as? [[String: Any]] ?? []).filter { accessible.contains($0["media"] as? String ?? "") }.compactMap { $0["id"] as? String }
        guard let restored = try? ControlReducers.reduce(suite: "queue-edit", operation: "store", state: queueStore, event: ["op": "restore", "saved": saved.queue, "accessible": ids]),
              restored["effect"] as? String == "persist" else { return }
        queueStore = restored
        cards = Dictionary(saved.cards.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        playContext = saved.context
        contextName = saved.contextName
        putAway = saved.putAway
        sequence = saved.sequence
        let removed = (restored["removed"] as? [String] ?? []).count
        _ = await commitPending(account)
        if removed > 0 { message = trn(removed, "{n} saved track is no longer available.", "{n} saved tracks are no longer available.") }
    }

    private func renewed() async {
        preparing?.cancel()
        let before = prepared
        prepared = [:]
        guard let engine else { return }
        if let playing = engine.playing, let track = before[playing], track.local {
            // A downloaded file doesn't use the token, so reopening it would only cut into what's heard (MUS-10). It plays on;
            // what's held after it is let go and asked for again with the new token.
            prepared[playing] = track
            let at = engine.held.firstIndex(of: playing) ?? 0
            if engine.held.count > at + 1 { engine.removeLast(engine.held.count - at - 1) }
            if at > 0 { engine.removeFirst(at) }
            sync()
            return
        }
        let at = ticks(engine)
        engine.replace([], at: 0)
        if current != nil { await commit(["op": "position", "ticks": String(at)]) }
        sync()
    }

    // MARK: What screens and the OS call

    func request(_ play: MusicPlay) {
        enqueueFor(play.owner) {
            guard self.admittedNow() else { return }
            switch MusicQueue.playDecision(context: play.context, queueEntries: self.order.count, queueContext: self.playContext,
                                             byHandWaiting: self.waitsByHand) {
            case "play": await self.start(play)
            case "jump": await self.jumpOrStart(play)
            default: self.prompt = MusicPrompt(play: play)
            }
        }
    }
    /// MUS-08: an album that plays gives way to the next one picked. Only what the listener put in the queue and hasn't heard
    /// yet is worth a question.
    private var waitsByHand: Bool {
        MusicQueue.byHandWaiting(committed, paused: paused, ticks: positionTicks)
    }

    /// "Replace queue" in the confirmation.
    func confirm() {
        guard let play = prompt?.play else { return }
        prompt = nil
        enqueueFor(play.owner) { await self.start(play) }
    }

    func dismissPrompt() { prompt = nil }

    private func jumpOrStart(_ play: MusicPlay) async {
        let media = play.start.flatMap { play.tracks.indices.contains($0) ? play.tracks[$0].id : nil }
        let entry = (committed["entries"] as? [[String: Any]] ?? []).first { $0["media"] as? String == media }?["id"] as? String
        guard !play.shuffle, let entry else {
            if waitsByHand { prompt = MusicPrompt(play: play) } else { await start(play) }
            return
        }
        activate()
        applySession("viewer-play")
        await commit(["op": "jump", "entry": entry])
        if paused { await commit(["op": "play"]) }
    }

    private func start(_ play: MusicPlay) async {
        guard play.owner == account?.key, admittedNow() else { return }
        let limited = Array(play.tracks.prefix(MusicCatalog.queueLimit))
        guard !limited.isEmpty, let entries = try? MusicQueue.entries(limited.map(\.id), firstSequence: sequence) else { return }
        sequence += Int64(entries.count)
        for card in limited { cards[card.id] = card }
        playContext = play.context
        contextName = play.contextName
        removed = nil
        let ids = entries.compactMap { $0["id"] }
        let selected = play.start.flatMap { ids.indices.contains($0) ? ids[$0] : nil }
        var event: [String: Any] = ["op": "play-now", "entries": entries]
        if let selected { event["entry"] = selected }
        if play.shuffle {
            let shuffled = MusicQueue.permutation(ids, seed: Self.seed())
            // A chosen first track stays first, so Shuffle from a row plays that row.
            event["permutation"] = selected.map { s in [s] + shuffled.filter { $0 != s } } ?? shuffled
        }
        activate()
        applySession("viewer-play")
        await commit(event)
        if limited.count < play.tracks.count { message = trn(MusicCatalog.queueLimit, "Playing the first {n} track.", "Playing the first {n} tracks.") }
    }

    func playNext(owner: String, _ tracks: [MusicCard]) { add(owner, tracks, op: "play-next") }
    func append(owner: String, _ tracks: [MusicCard]) { add(owner, tracks, op: "append") }

    private func add(_ owner: String, _ tracks: [MusicCard], op: String) {
        enqueueFor(owner) {
            let room = max(0, MusicCatalog.queueLimit - self.order.count)
            let limited = Array(tracks.prefix(room))
            guard !limited.isEmpty else { if !tracks.isEmpty { self.message = tr("The queue is full.") }; return }
            guard let entries = try? MusicQueue.entries(limited.map(\.id), firstSequence: self.sequence) else { return }
            self.sequence += Int64(entries.count)
            for card in limited { self.cards[card.id] = card }
            // The first thing added to an empty queue is ready to play, and adding never starts it by itself.
            let added: Bool
            if self.current == nil {
                added = await self.commit(["op": "play-now", "entries": entries, "byHand": true]) ? await self.commit(["op": "pause"]) : false
            } else {
                added = await self.commit(["op": op, "entries": entries])
            }
            guard added else { return }
            self.message = limited.count == 1
                ? tr("Added {title} to the queue.", ["title": limited[0].title])
                : trn(limited.count, "Added {n} track to the queue.", "Added {n} tracks to the queue.")
        }
    }

    func remove(_ entry: String) {
        enqueue {
            let entries = self.committed["entries"] as? [[String: Any]] ?? [], order = self.order
            let continued = (self.committed["automatic"] as? [String] ?? []).contains(entry)
            let row = self.upNext.firstIndex(of: entry), title = self.card(entry: entry)?.title
            let taken = await self.commit(["op": "remove", "entry": entry])
            if self.current == nil { await self.endOutput("stop-clear") }
            guard taken, let row, let at = entries.firstIndex(where: { $0["id"] as? String == entry }), let place = order.firstIndex(of: entry) else { return }
            var back: [String: Any] = ["op": "put-back", "index": place]
            back[continued ? "automatic" : "entries"] = [entries[at]]
            if at > 0 { back["entry"] = entries[at - 1]["id"] }
            if place > 0 { back["follows"] = order[place - 1] }
            self.removed = RemovedTracks(entry: entry, kind: .song(title), row: row, back: back)
        }
    }

    func putBack() {
        enqueue {
            guard let removed = self.removed else { return }
            self.removed = nil
            await self.commit(removed.back)
        }
    }

    /// The listener has closed the list, so its Undo goes.
    func forgetRemoved() { removed = nil }

    func move(_ entry: String, to index: Int) {
        enqueue {
            await self.commit(["op": "move", "entry": entry, "index": max(0, index)])
        }
    }

    func clearUpcoming() {
        enqueue {
            self.removed = nil
            let entries = self.committed["entries"] as? [[String: Any]] ?? [], order = self.order, coming = self.upNext, playing = self.current
            let automatic = Set(self.committed["automatic"] as? [String] ?? [])
            guard await self.commit(["op": "clear-upcoming"]) else { return }
            // One heard already stays in the queue, wherever it stands.
            let gone = Set(order).subtracting(self.order), taken = coming.filter(gone.contains)
            guard let first = taken.first else { return }
            func id(_ entry: [String: Any]) -> String { entry["id"] as? String ?? "" }
            let back = entries.filter { gone.contains(id($0)) }
            var event: [String: Any] = ["op": "put-back-upcoming", "entries": back.filter { !automatic.contains(id($0)) }, "automatic": back.filter { automatic.contains(id($0)) },
                                        "permutation": order, "list": entries.map(id)]
            if let playing { event["entry"] = playing }
            self.removed = RemovedTracks(entry: first, kind: .upcoming(taken.count), row: 0, back: event)
        }
    }

    func clear() {
        enqueue {
            self.applySession("queue-clear")
            self.removed = nil
            await self.commit(["op": "clear-all"])
            self.teardown()
            self.playContext = nil
            self.contextName = nil
            self.showingNowPlaying = false
        }
    }

    func jump(_ entry: String) {
        enqueue {
            guard self.admittedNow() else { return }
            self.activate()
            await self.commit(["op": "jump", "entry": entry])
        }
    }

    func play() {
        guard admittedNow() else { return }
        enqueue {
            // The lock screen, a headset or Control Center can't start music behind the profile lock (AUTH-18).
            guard self.admittedNow(), self.current != nil else { return }
            self.applySession("viewer-play")
            self.interrupted = false
            self.activate()
            await self.commit(["op": "play"])
            self.engine?.setPlaying(true)
        }
    }

    func pause() {
        enqueue {
            self.applySession("viewer-pause")
            self.savePosition()
            await self.commit(["op": "pause"])
        }
    }

    /// Playing, or about to: what Play and Pause show.
    var sounding: Bool { isPlaying || (outputActive && !paused && !interrupted) }
    func toggle() { if sounding { pause() } else { play() } }

    private func showWaiting() {
        soon?.cancel()
        guard buffering else { waiting = false; return }
        soon = Task { [weak self] in
            try? await Task.sleep(for: .seconds(1.5))
            if !Task.isCancelled { self?.waiting = true }
        }
    }

    func next() {
        enqueue {
            if !self.paused { self.activate() }
            await self.commit(["op": "next", "completion": self.committed["completion"] ?? "0"])
        }
    }

    func previous() {
        enqueue {
            if let engine = self.engine { await self.commit(["op": "position", "ticks": String(self.ticks(engine))]) }
            let before = self.current
            await self.commit(["op": "previous"])
            if self.current == before { self.engine?.seek(to: 0); self.seconds = 0; self.savePlace(0) }
        }
    }

    func seek(to seconds: Double) {
        enqueue {
            let target = max(0, seconds)
            if let engine = self.engine { engine.seek(to: target); self.seconds = target; self.savePlace(target) }
            else { await self.commit(["op": "position", "ticks": String(Int64(target * 10_000_000))]) }
        }
    }

    func skip(by delta: Double) { seek(to: positionSeconds + delta) }

    func cycleRepeat() {
        enqueue {
            let next = ["off": "all", "all": "one"][self.repeatMode] ?? "off"
            await self.commit(["op": "repeat", "repeat": next])
        }
    }

    func setShuffle(_ on: Bool) {
        enqueue {
            guard on != self.shuffled else { return }
            // In another order a removed song has no place to go back to.
            self.removed = nil
            if on {
                let visited = Set(self.committed["visited"] as? [String] ?? [])
                let upcoming = self.upNext.filter { !visited.contains($0) }
                await self.commit(["op": "shuffle", "permutation": MusicQueue.permutation(upcoming, seed: Self.seed())])
            } else {
                await self.commit(["op": "unshuffle"])
            }
        }
    }

    func retrySave() {
        enqueue {
            guard let active = self.account,
                  let retried = try? ControlReducers.reduce(suite: "queue-edit", operation: "store", state: self.queueStore, event: ["op": "retry-persist"]),
                  retried["effect"] as? String == "persist" else { return }
            self.queueStore = retried
            _ = await self.commitPending(active)
        }
    }

    /// Stop ends the sound and the lock-screen controls; the queue stays, ready to play.
    func stop() { enqueue { await self.endOutput("stop") } }

    /// Off Home: the sound ends where it is.
    func putAwayFromHome() {
        enqueue {
            guard let active = self.account, self.current != nil else { return }
            self.putAway = true
            if self.outputActive { await self.endOutput("stop") }
            _ = self.store.save(active.key, self.snapshot(self.committed))
        }
    }

    /// AUTH-18: the profile locked again. The sound and its controls end; the place is saved and the queue kept.
    func lockOut() { enqueue { if self.engine != nil { await self.endOutput("stop") } } }

    /// A video is opening (MUS-11): music stops once, before it, and keeps its queue for a deliberate return.
    func beforeVideo() {
        guard engine != nil else { return }
        let asked = binding
        enqueue { if asked == self.binding { await self.endOutput("video-start") } }
    }

    private func admittedNow() -> Bool { account.map(admitted) ?? false }

    // MARK: Commit

    @discardableResult private func commit(_ partial: [String: Any]) async -> Bool {
        guard let active = account else { return false }
        var edit = partial
        edit["revision"] = committed["revision"] ?? "0"
        edit["generation"] = committed["generation"] ?? "0"
        let outcome = (try? ControlReducers.reduce(suite: "queue-edit", operation: "queue", state: committed, event: edit))?["outcome"] as? String
        guard let next = try? ControlReducers.reduce(suite: "queue-edit", operation: "store", state: queueStore, event: ["op": "edit", "edit": edit]),
              next["effect"] as? String == "persist" else { return false }
        queueStore = next
        guard await commitPending(active) else { return false }
        // Saving the queue writes the place it was opened at; where the song really is goes on top.
        if partial["op"] as? String != "position", let engine, engine.playing == current { savePosition() }
        switch outcome {
        case "stopped":
            await endOutput("stop", ticks: 0)
        case "exhausted":
            await endOutput("stop")
            message = tr("None of the tracks left in this queue could play.")
        case "skipped-unavailable": message = tr("Skipped a track that couldn't play.")
        default: break
        }
        return true
    }

    private func commitPending(_ active: Account) async -> Bool {
        guard let pending = queueStore["pending"] as? [String: Any] else { return false }
        let saved = store.save(active.key, snapshot(pending))
        guard let acknowledged = try? ControlReducers.reduce(suite: "queue-edit", operation: "store", state: queueStore,
                                                             event: ["op": saved ? "persisted" : "persist-failed", "ticket": queueStore["ticket"] ?? "0"]) else { return false }
        queueStore = acknowledged
        guard saved else {
            message = tr("Couldn't save the queue on this device, so that change didn't apply.")
            canRetrySave = true
            return false
        }
        canRetrySave = false
        committed = acknowledged["committed"] as? [String: Any] ?? committed
        sync()
        return true
    }

    private func snapshot(_ queue: [String: Any]) -> MusicSnapshot {
        let media = Set((queue["entries"] as? [[String: Any]] ?? []).compactMap { $0["media"] as? String })
        return MusicSnapshot(queue: queue, context: playContext, contextName: contextName, sequence: sequence,
                             cards: media.compactMap { cards[$0] }.sorted { $0.id < $1.id }, position: nil, putAway: putAway)
    }

    private static func seed() -> Int64 { Int64.random(in: 1..<Int64(Int32.max)) }

    // MARK: Output

    /// The output exists from the first Play until Stop.
    private func activate() {
        interrupted = false
        if putAway { putAway = false }
        guard engine == nil else { return }
        let created = makeEngine()
        created.events = self
        engine = created
        outputActive = true
        MusicAudioSession.activate()
        nowPlaying.attach()
        ticker = Task { [weak self] in await self?.tick() }
        publishOutput()
    }

    private func sync() {
        preparing?.cancel()
        guard let engine else { publishOutput(); return }
        engine.repeatsOne = MusicQueue.outputRepeats(order: order, current: current, repeatMode: repeatMode)
        engine.setPlaying(!paused && !interrupted)
        preparing = Task { [weak self] in await self?.prepareWindow() }
        publishOutput()
    }

    private func prepareWindow() async {
        guard let active = account else { return }
        let failed = Set(committed["failed"] as? [String] ?? [])
        let target = MusicQueue.window(order: order, current: current, repeatMode: repeatMode, failed: failed)
        guard !target.isEmpty else { return }
        let wanted = MusicQuality.ceiling(quality: quality(), metered: metered())
        if wanted != ceiling {
            // A quality change applies from what hasn't been opened yet.
            let playing = engine?.playing
            prepared = prepared.filter { $0.key == playing }
            ceiling = wanted
        }
        let media = entryMedia
        prepared = prepared.filter { target.contains($0.key) }
        adoptDownloads(active)
        for (index, entry) in target.enumerated() {
            // Prepared on another network, perhaps: its server says who it is before a player gets the address (AUTH-25).
            if let ready = prepared[entry], !ready.local, engine?.held.contains(entry) != true, !SignInGate.isOpen(ready.decision.url) {
                do { try await SignInGate.pass(ready.decision.url) } catch {
                    guard !Task.isCancelled else { return }
                    if index > 0 { return applyWindow(target, upTo: index - 1) }
                    return negotiationFailed(error, entry: entry)
                }
                guard !Task.isCancelled else { return }
            }
            if prepared[entry] == nil {
                guard let id = media[entry] else { return }
                // A downloaded track plays from this device and asks the server nothing, connected or not (MUS-10).
                if let offline = local?.decision(active, media: id) {
                    prepared[entry] = PreparedTrack(decision: offline, media: id, local: true)
                } else {
                    do {
                        var decision = try await gateway.prepare(active, media: id, ceiling: ceiling, converting: converted.contains(id))
                        decision.url = try await MediaRequests.settled(decision.url)
                        guard !Task.isCancelled else { return }
                        // A download that finished while the server was answering wins: it's the same track, from here.
                        prepared[entry] = local?.decision(active, media: id).map { PreparedTrack(decision: $0, media: id, local: true) }
                            ?? PreparedTrack(decision: decision, media: id)
                    } catch {
                        guard !Task.isCancelled else { return }
                        if index > 0 { return applyWindow(target, upTo: index - 1) }
                        return negotiationFailed(error, entry: entry)
                    }
                }
            }
            applyWindow(target, upTo: index)
        }
    }

    /// Tracks held as streams that have since finished downloading play from the file instead, the next time they start
    /// (MUS-10). The track being heard is never swapped: it keeps its stream to its end, and only a later start uses the file.
    private func adoptDownloads(_ active: Account) {
        guard let engine, let local else { return }
        let playing = engine.playing
        var heldSwapped = false
        for (entry, held) in prepared where !held.local && entry != playing {
            guard let file = local.decision(active, media: held.media) else { continue }
            prepared[entry] = PreparedTrack(decision: file, media: held.media, local: true)
            if engine.held.contains(entry) { heldSwapped = true }
        }
        guard heldSwapped else { return }
        // What's held after the playing track is let go; the window puts it back from the files.
        let keep = playing.flatMap { engine.held.firstIndex(of: $0) }.map { $0 + 1 } ?? 0
        if engine.held.count > keep { engine.removeLast(engine.held.count - keep) }
    }

    /// The download list changed: tracks that just finished are picked up for their next start, and their art shows.
    func downloadsChanged() {
        guard let active = account else { return }
        let now = local?.downloaded(active) ?? []
        guard now != downloadedNow else { return }
        enqueueFor(active.key) {
            let read = self.local?.downloaded(active) ?? []
            guard read != self.downloadedNow else { return }
            self.downloadedNow = read
            if self.engine != nil { self.sync() } else { self.publishOutput() }
        }
    }

    /// The current track needs the server and the server can't be reached, whether that showed while asking for the track or
    /// while streaming it (MUS-10). With `always` false, a queue with nothing downloaded in it, or a failure of a downloaded
    /// track itself, is left to the caller. `entry` is the queue entry that failed: once the queue has moved on, the failure is
    /// old news and changes nothing. Returns whether this handled it.
    @discardableResult private func unreachable(_ entry: String?, always: Bool) async -> Bool {
        if let entry, entry != current { return true }
        let q = committed
        let media = current.flatMap { entryMedia[$0] }
        let downloaded = account.flatMap { local?.downloaded($0) } ?? []
        let anyDownloaded = (q["entries"] as? [[String: Any]] ?? []).contains { downloaded.contains($0["media"] as? String ?? "") }
        if !always && (media.map(downloaded.contains) == true || !anyDownloaded) { return false }
        let result = musicUnreachable(queue: q, local: downloaded, title: media.flatMap { cards[$0]?.title } ?? "")
        // A paused queue isn't moved by a failure the viewer didn't start: it stays put and says why.
        if result.step == "skip" && !paused {
            // One skip per track per pass: the reducer marks this one failed, so a queue that comes round again stops.
            await commit(["op": "error", "completion": committed["completion"] ?? "0", "music": true])
            message = result.message
        } else {
            engine?.setPlaying(false)
            // Saving a pause asks for the track again. Once paused, a failure asks for nothing, or the two would go round for as
            // long as the server is away.
            if !paused { await commit(["op": "pause"]) }
            message = result.step == "skip" ? MUSIC_UNREACHABLE_TEXT : result.message
        }
        return true
    }

    private func negotiationFailed(_ error: Error, entry: String) {
        switch error as? ClientError {
        case .invalidCredentials: enqueue { await self.revoked() }
        case .server(let status) where status == 403 || status == 404: enqueue { if entry == self.current { await self.failCurrent() } }
        case .noCompatibleSource, .serverRefused, .sourceNotFound, .unsafeStreamURL, .invalidResponse: enqueue { if entry == self.current { await self.failCurrent() } }
        default:
            // With nothing downloaded in the queue this pauses with MUSIC_UNREACHABLE_TEXT, as before.
            enqueue { await self.unreachable(entry, always: true) }
        }
    }

    /// A streamed file that doesn't open gets one more try as the server converts it, from the same place. False when it was
    /// converted already or lies on this device.
    private func convertInstead(_ entry: String) async -> Bool {
        guard let track = prepared[entry], !track.local, track.decision.method != .transcode, converted.insert(track.media).inserted else { return false }
        if let at = engine.map(ticks), at > 0 { await commit(["op": "position", "ticks": String(at)]) }
        // The same song may wait right behind it, asked for before this was known.
        prepared = prepared.filter { $0.key != entry && ($0.value.media != track.media || $0.value.local) }
        reopening = true
        sync()
        return true
    }

    private func failCurrent() async {
        await commit(["op": "error", "completion": committed["completion"] ?? "0", "music": true])
    }

    private func revoked() async {
        let active = account
        await endOutput("revoked")
        if let active { expire(active) }
        message = tr("This account needs to sign in again. Your queue is saved for when it does.")
    }

    /// Songs after `index` go along when their server is known on this network (AUTH-25), or has nothing to do with them.
    private func applyWindow(_ target: [String], upTo index: Int) {
        guard let engine else { return }
        let ready = Array(target.enumerated().prefix { place, entry in
            guard let track = prepared[entry] else { return false }
            return place <= index || track.local || engine.held.contains(entry) || SignInGate.isOpen(track.decision.url)
        }.map(\.element))
        guard !ready.isEmpty else { return }
        let plan = MusicQueue.plan(held: engine.held, playing: engine.playing, target: ready)
        let items = { (ids: [String]) in ids.compactMap { id in self.prepared[id].map { MusicEngineItem(entry: id, url: $0.decision.url, seconds: $0.decision.source.runTimeTicks.map(Ticks.seconds),
                                                                                                          flac: $0.decision.method == .directPlay && $0.decision.source.container?.lowercased() == "flac") } } }
        if plan.replace || reopening {
            // A jump made while the server was asked is only known to the output.
            let at = reopening && engine.playing == ready.first ? engine.seconds : Double(positionTicks) / 10_000_000
            reopening = false
            engine.replace(items(plan.replace ? plan.add : ready), at: at)
            seconds = at
        } else {
            if plan.removeAfter > 0 { engine.removeLast(plan.removeAfter) }
            if plan.removeBefore > 0 { engine.removeFirst(plan.removeBefore) }
            if !plan.add.isEmpty { engine.append(items(plan.add)) }
        }
        engine.setPlaying(!paused && !interrupted)
        updateOutputLabel()
    }

    private func updateOutputLabel() {
        guard let entry = engine?.playing, let track = prepared[entry] else { return }
        let source = track.decision.source
        let codec = source.mediaStreams.first { $0.type == "Audio" }?.codec
        var said = MusicQuality.output(codec: codec, container: source.container, method: track.decision.method.rawValue, route: route(),
                                       ceiling: ceiling, reasons: track.decision.transcodeReasons)
        if converted.contains(track.media), said.converted { said.reason = tr("The original file didn't open, so the server converts it.") }
        output = said
    }

    private func publishOutput() {
        isPlaying = engine?.isPlaying ?? false
        buffering = engine?.buffering ?? false
        outputActive = engine != nil
        nowPlaying.refresh(force: true)
    }

    private func ticks(_ engine: MusicEngine) -> Int64 { Int64((engine.seconds * 10_000_000).rounded()) }

    private func tick() async {
        var sinceReport = 0, sincePosition = 0
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(1))
            guard !Task.isCancelled, let engine else { return }
            seconds = engine.seconds
            guard engine.isPlaying else { continue }
            lastTicks = ticks(engine)
            sinceReport += 1; sincePosition += 1
            if sinceReport >= Self.progressSeconds { sinceReport = 0; report(["op": "progress", "ticks": String(lastTicks)]) }
            if sincePosition >= Self.positionSeconds { sincePosition = 0; savePosition() }
            nowPlaying.refresh()
        }
    }

    private func savePosition() {
        guard let active = account, let engine else { return }
        store.savePosition(active.key, entry: engine.playing, ticks: ticks(engine))
    }

    /// The player is still on its way there.
    private func savePlace(_ seconds: Double) {
        guard let active = account else { return }
        store.savePosition(active.key, entry: current, ticks: Int64(seconds * 10_000_000))
    }

    private func report(_ event: [String: Any]) {
        guard let active = account, let next = try? MusicReducers.report(state: reports, event: event) else { return }
        reports = next
        reports["effects"] = nil
        for effect in next["effects"] as? [[String: Any]] ?? [] { send(active, effect) }
    }

    private func send(_ active: Account, _ effect: [String: Any]) {
        let serial = effect["serial"] as? String ?? ""
        let kind = effect["report"] as? String ?? ""
        let viewing = viewings[serial]
        if kind == "stopped" { viewings[serial] = nil }
        guard let viewing else { return }
        let decision = viewing.decision
        let ticks = Int64(effect["ticks"] as? String ?? "") ?? 0, paused = effect["paused"] as? Bool ?? false, failed = effect["failed"] as? Bool ?? false
        let report = kind == "start" ? "start" : kind == "progress" ? "progress" : "stopped"
        if viewing.local {
            // A downloaded listen is written down here and synced later, never sent live (MUS-10, OFF-08).
            local?.report(active, media: viewing.media, serial: serial, report: report, ticks: ticks,
                          runtimeTicks: decision.source.runTimeTicks ?? cards[viewing.media]?.durationTicks)
            return
        }
        let previous = reportTail, gateway = gateway
        // Reports leave in the order they happened, on a line of their own, so a slow server can't hold the player.
        reportTail = Task { @MainActor in
            await previous?.value
            await gateway.report(active, kind: report, decision: decision, ticks: ticks, paused: paused, failed: failed)
        }
    }

    private func applySession(_ op: String) {
        if let next = try? MusicReducers.session(state: session, event: ["op": op]) { session = next }
    }

    /// The OS paused us (a call, Siri, an alarm) or let us go on.
    func interruption(began: Bool, shouldResume: Bool) {
        interrupted = began
        if began {
            applySession("interrupted")
            if session["effect"] as? String == "pause" { engine?.setPlaying(false) }
        } else {
            applySession("interruption-ended")
            if shouldResume, session["effect"] as? String == "play", !paused { engine?.setPlaying(true) }
            else if engine != nil, !paused { enqueue { if !self.paused, !self.isPlaying { await self.commit(["op": "pause"]) } } }
        }
        publishOutput()
    }

    /// Headphones came out: pause, and stay paused when they come back (MUS-04).
    func outputLost() {
        enqueue {
            guard self.engine != nil, !self.paused else { return }
            self.applySession("noisy")
            self.savePosition()
            await self.commit(["op": "pause"])
        }
    }

    private func endOutput(_ cause: String, ticks: Int64? = nil) async {
        applySession(cause)
        if let engine, let active = account {
            let at = ticks ?? self.ticks(engine)
            store.savePosition(active.key, entry: current, ticks: at)
            await commit(["op": "pause"])
            await commit(["op": "position", "ticks": String(at)])
        }
        teardown()
    }

    private func teardown() {
        preparing?.cancel(); preparing = nil
        ticker?.cancel(); ticker = nil
        guard let running = engine else { publishOutput(); return }
        report(["op": "stop", "ticks": String(ticks(running))])
        engine = nil
        running.stop()
        prepared = [:]
        output = nil
        nowPlaying.detach()
        MusicAudioSession.deactivate()
        isPlaying = false; buffering = false; outputActive = false
    }
}

extension MusicHost: MusicEngineEvents {
    func engineAdvanced(to entry: String, natural: Bool) {
        let previous = reports["viewing"] as? [String: Any]
        let leaving = (previous?["media"] as? String).flatMap { cards[$0]?.durationTicks } ?? 0
        // The same song opened again where it was, as the server converts it or after a lost connection, is still one play.
        if !natural, previous?["entry"] as? String == entry, previous?["started"] as? Bool == true, let serial = previous?["serial"] as? String {
            if let track = prepared[entry] { viewings[serial] = track }
            lastTicks = engine.map(ticks) ?? lastTicks
            updateOutputLabel()
            return nowPlaying.refresh(force: true)
        }
        if let track = prepared[entry] {
            report(["op": "load", "entry": entry, "media": track.media, "ticks": String(lastTicks), "natural": natural, "durationTicks": String(leaving)])
            if let serial = (reports["viewing"] as? [String: Any])?["serial"] as? String { viewings[serial] = track }
            if engine?.isPlaying == true { report(["op": "playing", "ticks": "0"]) }
        }
        lastTicks = 0
        seconds = 0
        if natural { enqueue { await self.commit(["op": "end", "completion": self.committed["completion"] ?? "0"]) } }
        updateOutputLabel()
        nowPlaying.refresh(force: true)
    }

    func engineEnded() {
        let asked = engine
        enqueue {
            guard self.engine === asked, asked != nil else { return }
            await self.commit(["op": "end", "completion": self.committed["completion"] ?? "0"])
        }
    }

    func engineFailed(entry: String?, _ failure: MusicEngineFailure) {
        switch failure {
        case .revoked: enqueue { await self.revoked() }
        case .network:
            enqueue {
                self.savePosition()
                let at = self.engine.map(self.ticks)
                // A stream that drops in a queue with downloads in it follows the offline rule, not a bare pause.
                let said = await self.unreachable(entry, always: false)
                if !said {
                    self.engine?.setPlaying(false)
                    await self.commit(["op": "pause"])
                }
                if let at, self.paused, entry == self.current { await self.commit(["op": "position", "ticks": String(at)]) }
                if !said { self.message = tr("Lost the connection. Your place is saved: press Play to try again.") }
            }
        case .media:
            enqueue {
                guard let entry, entry == self.current else { return }
                if await self.convertInstead(entry) { return }
                if let engine = self.engine { self.report(["op": "stop", "ticks": String(self.ticks(engine)), "failed": true]) }
                await self.failCurrent()
            }
        }
    }

    func engineChanged() {
        let was = isPlaying
        publishOutput()
        guard reports["viewing"] != nil, let engine, was != engine.isPlaying else { return }
        let at = ticks(engine)
        seconds = engine.seconds
        report(engine.isPlaying ? ["op": "playing", "ticks": String(at)] : ["op": "progress", "ticks": String(at), "paused": true])
        if !engine.isPlaying { savePosition() }
    }
}

/// The local Music quality choice (MUS-06), kept on this device.
enum MusicSettings {
    static let key = "music.quality.v1"
    static var quality: String {
        get { UserDefaults.standard.string(forKey: key).flatMap { MusicQuality.choices.contains($0) ? $0 : nil } ?? "auto" }
        set { UserDefaults.standard.set(newValue, forKey: key) }
    }
    static func label(_ choice: String) -> String {
        switch choice {
        // For translators: a music quality choice: the file as it is on the server.
        case "original": return tr("Original")
        case "256": return tr("{n} kbps", ["n": 256])
        case "128": return tr("{n} kbps", ["n": 128])
        default: return tr("Auto (256 kbps on cellular)")
        }
    }
}

import Network

/// Whether the network is metered (cellular, or a hotspot the system calls expensive), for Auto music quality.
final class MusicNetwork: @unchecked Sendable {
    static let shared = MusicNetwork()
    private let monitor = NWPathMonitor()
    private let lock = NSLock()
    private var expensive = false, there = false
    var metered: Bool { lock.lock(); defer { lock.unlock() }; return expensive }
    /// Whether there is a network at all just now.
    var connected: Bool { lock.lock(); defer { lock.unlock() }; return there }
    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            // Weak Wi-Fi with mobile data ready behind it (Wi-Fi Assist) is called expensive too, and it is still Wi-Fi.
            let assisted = path.usesInterfaceType(.wifi) && path.usesInterfaceType(.cellular)
            self.lock.lock(); self.expensive = path.isConstrained || (path.isExpensive && !assisted); self.there = path.status == .satisfied; self.lock.unlock()
        }
        monitor.start(queue: DispatchQueue(label: "app.pictureshow.music.network"))
    }
}
