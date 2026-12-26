// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Foundation
import PictureshowCore
import SwiftUI

/// One queue entry ready to play: the entry id the queue knows it by, and the stream the server gave for it.
struct MusicEngineItem: Equatable {
    var entry: String
    var url: URL
    /// How long the server says the song is; nil when it doesn't.
    var seconds: Double? = nil
    /// The file itself, a FLAC: it is read through `FLACAsset`.
    var flac = false
    /// Read whole before it plays, so that every place in it is known.
    var precise = false
}

/// Why the output stopped on a track.
enum MusicEngineFailure: Equatable { case revoked, network, media }

/// What the output tells the host. All on the main actor, in the order they happened.
@MainActor protocol MusicEngineEvents: AnyObject {
    /// A new entry became current. `natural` is true when the one before played to its end (or repeated).
    func engineAdvanced(to entry: String, natural: Bool)
    /// The last held entry played to its end and nothing follows it in the output.
    func engineEnded()
    func engineFailed(entry: String?, _ failure: MusicEngineFailure)
    /// Playing, buffering or duration changed.
    func engineChanged()
}

/// The audio output the host drives. It holds a short window of entries (MusicQueue.window) and nothing else: the
/// queue, its order and what comes next stay in the shared reducer.
@MainActor protocol MusicEngine: AnyObject {
    var events: MusicEngineEvents? { get set }
    /// The entries held, in play order, starting with the current one.
    var held: [String] { get }
    var playing: String? { get }
    var isPlaying: Bool { get }
    var buffering: Bool { get }
    var seconds: Double { get }
    var duration: Double? { get }
    /// Repeat this track (repeat one, or repeat all of a one-track queue): the output restarts it itself.
    var repeatsOne: Bool { get set }
    func replace(_ items: [MusicEngineItem], at seconds: Double)
    func removeFirst(_ count: Int)
    func removeLast(_ count: Int)
    func append(_ items: [MusicEngineItem])
    func setPlaying(_ on: Bool)
    func seek(to seconds: Double)
    func stop()
}

/// AVQueuePlayer holding the queue window. The next entries are already in the player, so AVFoundation opens them ahead
/// and moves on without the host in the loop; how seamless that is depends on the format (MUS-07, see PARITY.md).
@MainActor final class QueuePlayerEngine: NSObject, MusicEngine {
    weak var events: MusicEngineEvents?
    private(set) var player = AVQueuePlayer()
    private var entries: [ObjectIdentifier: String] = [:]
    private var songs: [ObjectIdentifier: (item: MusicEngineItem, flac: FLACAsset?)] = [:]
    private var observers: [NSKeyValueObservation] = []
    private var itemObservers: [ObjectIdentifier: [NSKeyValueObservation]] = [:]
    /// The longest each song has said it is, and where the first one was asked to start.
    private var lengths: [ObjectIdentifier: Double] = [:]
    private weak var asked: AVPlayerItem?
    private var askedSeconds = 0.0
    private var notifications: [NSObjectProtocol] = []
    private var lastCurrent: AVPlayerItem?
    /// The item that just played to its end, so the next current item counts as a natural move.
    private weak var finished: AVPlayerItem?
    private var wantsPlay = false
    /// The songs that were opened a second time, until they have played.
    private var reopened: Set<String> = []
    /// The song whose failure the host has heard of.
    private weak var told: AVPlayerItem?
    /// What was held when the connection was lost, and where: Play opens it again there. Nothing is asked of the server before.
    private var lost: (items: [MusicEngineItem], seconds: Double)?
    /// The first of `lost` doesn't open at all: Play leaves it, only another file for it or another song goes on.
    private var broken = false
    private var standing: Task<Void, Never>?
    private var opening: Task<Void, Never>?
    /// Seconds without anything arriving before a song that stands still says that the connection was lost.
    static let patience = 30
    var repeatsOne = false { didSet { player.actionAtItemEnd = repeatsOne ? .none : .advance } }

    override init() {
        super.init()
        configure()
    }

    private func configure() {
        player.automaticallyWaitsToMinimizeStalling = true
        player.actionAtItemEnd = repeatsOne ? .none : .advance
        #if os(iOS)
        player.allowsExternalPlayback = true
        #endif
        observers = [
            player.observe(\.currentItem, options: [.new]) { [weak self] _, _ in Task { @MainActor in self?.currentChanged() } },
            player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in Task { @MainActor in self?.watch(); self?.events?.engineChanged() } },
        ]
        let center = NotificationCenter.default
        notifications = [
            center.addObserver(forName: NetworkNow.changed, object: nil, queue: .main) { [weak self] _ in MainActor.assumeIsolated { self?.networkChanged() } },
            center.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
                let item = note.object as? AVPlayerItem
                MainActor.assumeIsolated { self?.playedToEnd(item) }
            },
            center.addObserver(forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
                let item = note.object as? AVPlayerItem, error = note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error
                MainActor.assumeIsolated { self?.failed(item, error) }
            },
        ]
    }

    var held: [String] { lost?.items.map(\.entry) ?? player.items().compactMap { entries[ObjectIdentifier($0)] } }
    var playing: String? { lost?.items.first?.entry ?? player.currentItem.flatMap { entries[ObjectIdentifier($0)] } }
    var isPlaying: Bool { player.timeControlStatus == .playing }
    var buffering: Bool { player.timeControlStatus == .waitingToPlayAtSpecifiedRate && player.reasonForWaitingToPlay != AVPlayer.WaitingReason.noItemToPlay }
    var seconds: Double {
        if let lost { return lost.seconds }
        // Until a song is open the player says 0, which would be saved as its place.
        if let asked, asked === player.currentItem, asked.status == .unknown { return askedSeconds }
        let s = player.currentTime().seconds
        return s.isFinite ? max(0, s) : 0
    }
    var duration: Double? {
        if let lost { return lost.items.first?.seconds }
        guard let current = player.currentItem, current.duration.seconds.isFinite, current.duration.seconds > 0 else { return nil }
        return misjudged(current) ?? current.duration.seconds
    }

    /// An MP3 of changing bitrate that doesn't say its length is taken for one of the bitrate it starts with: two minutes read
    /// as four, and a jump lands anywhere (OBSERVED on iOS 27). The server's length, when the player's is far from it.
    private func misjudged(_ item: AVPlayerItem) -> Double? {
        guard let song = songs[ObjectIdentifier(item)], song.flac == nil, !song.item.precise, song.item.url.pathExtension != "m3u8",
              let real = song.item.seconds, real > 0, item.duration.seconds.isFinite, abs(item.duration.seconds - real) > max(5, real * 0.05) else { return nil }
        return real
    }

    private func make(_ item: MusicEngineItem) -> AVPlayerItem {
        let flac = item.flac ? FLACAsset(item.url) : nil
        let playerItem = AVPlayerItem(asset: flac?.asset ?? (item.url.isFileURL ? AVURLAsset(url: item.url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: item.precise]) : MediaRequests.asset(item.url, precise: item.precise)))
        // Music needs no look-ahead beyond what the window already holds; a few seconds keep Next quick.
        playerItem.preferredForwardBufferDuration = 30
        let key = ObjectIdentifier(playerItem)
        entries[key] = item.entry
        songs[key] = (item, flac)
        if let seconds = item.seconds { isLong(playerItem, seconds) }
        itemObservers[key] = [
            playerItem.observe(\.status, options: [.new]) { [weak self] observed, _ in
                guard observed.status == .failed else { return }
                let error = observed.error
                Task { @MainActor in self?.failed(observed, error) }
            },
            playerItem.observe(\.duration, options: [.new]) { [weak self] observed, _ in
                let seconds = observed.duration.seconds
                Task { @MainActor in self?.isLong(observed, seconds) }
            },
        ]
        return playerItem
    }

    func isLong(_ item: AVPlayerItem, _ seconds: Double) {
        // Only a stream in pieces can lose some of them, and the length of a plain MP3 can be a guess.
        guard ours(item), seconds.isFinite, seconds > 0, (item.asset as? AVURLAsset)?.url.pathExtension == "m3u8" else { return }
        lengths[ObjectIdentifier(item)] = max(lengths[ObjectIdentifier(item)] ?? 0, seconds)
    }

    /// What was held is opened again, perhaps on another network than before (AUTH-25): not before its server has said who it is.
    private func reopen(_ items: [MusicEngineItem], at seconds: Double) {
        guard !items.allSatisfy({ SignInGate.isOpen($0.url) }) else { return replace(items, at: seconds) }
        lastCurrent = nil; finished = nil
        player.removeAllItems()
        forgetUnheld()
        lost = (items, seconds)
        opening?.cancel()
        opening = Task { [weak self] in
            var may = true
            for item in items where may { may = (try? await SignInGate.pass(item.url)) != nil }
            guard !Task.isCancelled, let self, let held = self.lost else { return }
            if may { if self.wantsPlay { self.replace(held.items, at: held.seconds) } } else {
                self.wantsPlay = false
                self.events?.engineFailed(entry: self.playing, .network)
            }
        }
    }

    /// Play and a jump beyond what is loaded open new lines, perhaps on another network than the song was opened on.
    private func whenOurs(_ go: @escaping () -> Void) {
        guard let item = player.currentItem, let url = songs[ObjectIdentifier(item)]?.item.url, !SignInGate.isOpen(url) else { return go() }
        Task { [weak self] in
            let taken = await SignInGate.taken(url)
            guard let self, item === self.player.currentItem else { return }
            if taken { self.cutShort(item, at: self.place(of: item)) } else { go() }
        }
    }

    /// The system's player goes on asking wherever the address leads, with the sign-in in it.
    private func networkChanged() {
        guard let item = player.currentItem, let url = songs[ObjectIdentifier(item)]?.item.url, !url.isFileURL else { return }
        Task { [weak self] in
            let taken = await SignInGate.taken(url)
            guard let self else { return }
            // Another song by now: it may come from this device, or from another server.
            guard item === self.player.currentItem else { return self.networkChanged() }
            if taken { self.cutShort(item, at: self.place(of: item)) }
        }
    }

    func replace(_ items: [MusicEngineItem], at seconds: Double) {
        opening?.cancel()
        if player.status == .failed { rebuild() }
        finished = nil
        lastCurrent = nil
        lost = nil
        broken = false
        player.removeAllItems()
        forgetUnheld()
        for item in items { player.insert(make(item), after: nil) }
        asked = player.currentItem; askedSeconds = seconds
        if seconds > 0 { player.seek(to: CMTime(seconds: seconds, preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero) }
        if wantsPlay { player.play() }
        currentChanged()
    }

    func removeFirst(_ count: Int) {
        if let was = lost, count > 0 { lost = (Array(was.items.dropFirst(min(count, was.items.count - 1))), 0); return }
        for item in player.items().prefix(count) where item !== player.currentItem { player.remove(item) }
        forgetUnheld()
    }

    func removeLast(_ count: Int) {
        if let was = lost { lost = (Array(was.items.dropLast(min(count, max(0, was.items.count - 1)))), was.seconds); return }
        let items = player.items()
        for item in items.suffix(count) where item !== player.currentItem { player.remove(item) }
        forgetUnheld()
    }

    func append(_ items: [MusicEngineItem]) {
        if lost != nil { lost?.items += items; return }
        for item in items { player.insert(make(item), after: nil) }
    }

    func setPlaying(_ on: Bool) {
        wantsPlay = on
        if let lost { if on, !broken { reopen(lost.items, at: lost.seconds) }; return }
        guard on else { player.pause(); return }
        whenOurs { [weak self] in if self?.wantsPlay == true, self?.lost == nil { self?.player.play() } }
    }

    func seek(to seconds: Double) {
        if lost != nil { lost?.seconds = max(0, seconds); return }
        // Reading all of it takes seconds, so only a song that is jumped in is opened that way.
        if seconds >= 1, let current = player.currentItem, misjudged(current) != nil {
            var items = heldItems(from: current)
            items[0].precise = true
            return reopen(items, at: seconds)
        }
        let song = player.currentItem
        asked = song; askedSeconds = max(0, seconds)
        whenOurs { [weak self] in
            guard let self, song === self.player.currentItem, self.askedSeconds == max(0, seconds) else { return }
            self.player.seek(to: CMTime(seconds: max(0, seconds), preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
        }
    }

    func stop() {
        wantsPlay = false
        lost = nil
        standing?.cancel(); opening?.cancel()
        player.pause()
        player.removeAllItems()
        observers.forEach { $0.invalidate() }
        observers = []
        itemObservers.values.joined().forEach { $0.invalidate() }
        itemObservers = [:]; lengths = [:]
        songs.values.forEach { $0.flac?.close() }; songs = [:]
        notifications.forEach(NotificationCenter.default.removeObserver)
        notifications = []
        entries = [:]
        events = nil
    }

    /// A player that failed can't be used again, so the next window gets a new one.
    private func rebuild() {
        observers.forEach { $0.invalidate() }
        notifications.forEach(NotificationCenter.default.removeObserver)
        player = AVQueuePlayer()
        configure()
    }

    private func forgetUnheld() {
        let live = Set(player.items().map(ObjectIdentifier.init))
        for key in entries.keys where !live.contains(key) {
            entries[key] = nil
            itemObservers[key]?.forEach { $0.invalidate() }
            itemObservers[key] = nil; lengths[key] = nil
            songs[key]?.flac?.close(); songs[key] = nil
        }
    }

    private func ours(_ item: AVPlayerItem?) -> Bool { item.map { entries[ObjectIdentifier($0)] != nil } ?? false }

    private func playedToEnd(_ item: AVPlayerItem?) {
        guard let item, ours(item) else { return }
        let at = item.currentTime().seconds
        if let length = lengths[ObjectIdentifier(item)], at.isFinite, length - at > 2,
           PlaybackStops.brokeOff(cut: true, playedToTicks: Ticks.from(seconds: at), runtimeTicks: Ticks.from(seconds: length)) { return cutShort(item, at: at) }
        if repeatsOne, item === player.currentItem {
            // The output holds just this entry: start it again and count a natural move, as the reducer expects.
            player.seek(to: .zero, toleranceBefore: .zero, toleranceAfter: .zero)
            if wantsPlay { player.play() }
            if let entry = entries[ObjectIdentifier(item)] { events?.engineAdvanced(to: entry, natural: true) }
            return
        }
        finished = item
        if let entry = entries[ObjectIdentifier(item)] { reopened.remove(entry) }
        // The last held item: AVQueuePlayer has nothing to move to, so the end is reported here.
        if player.items().last === item || player.items().isEmpty {
            Task { @MainActor in
                if self.player.currentItem == nil || self.player.currentItem === item { self.finished = nil; self.events?.engineEnded() }
            }
        }
    }

    /// Pieces of a converted song that can't be had are left out, and the player calls the last one it got the end. The song
    /// isn't over: it waits at its place, with the queue behind it, and says the connection was lost.
    private func cutShort(_ item: AVPlayerItem, at seconds: Double) {
        let entry = entries[ObjectIdentifier(item)]
        lose(item, at: seconds)
        events?.engineFailed(entry: entry, .network)
    }

    /// The player waits for ever for bytes that don't come, also when it was told that they won't (OBSERVED on iOS 27: a FLAC
    /// stood still under a Pause button for minutes).
    private func watch() {
        standing?.cancel()
        guard buffering, let item = player.currentItem else { return }
        standing = Task { [weak self, weak item] in
            var arrived: Double?, quiet = 0
            while quiet < Self.patience {
                try? await Task.sleep(for: .seconds(1))
                guard !Task.isCancelled, let self, let item, item === self.player.currentItem, self.buffering else { return }
                if self.songs[ObjectIdentifier(item)]?.flac?.failure != nil { self.failed(item, nil); return }
                // A slow line is no lost one.
                let now = self.arrived(item)
                quiet = now == nil || now != arrived ? 0 : quiet + 1
                arrived = now
            }
            if let self, let item { self.cutShort(item, at: self.place(of: item)) }
        }
    }

    /// How much of a song has come. Nil while the system opens one by itself: it fails such a one on its own.
    private func arrived(_ item: AVPlayerItem) -> Double? {
        if let flac = songs[ObjectIdentifier(item)]?.flac { return Double(flac.arrived) }
        guard item.status == .readyToPlay else { return nil }
        return item.loadedTimeRanges.reduce(0) { $0 + $1.timeRangeValue.duration.seconds }
    }

    private func lose(_ item: AVPlayerItem, at seconds: Double) {
        let kept = (items: heldItems(from: item), seconds: seconds)
        wantsPlay = false
        lastCurrent = nil
        finished = nil
        player.removeAllItems()
        forgetUnheld()
        lost = kept
    }

    /// What the output holds from this item on, to be opened again.
    private func heldItems(from item: AVPlayerItem) -> [MusicEngineItem] {
        ([item] + player.items().filter { $0 !== item }).compactMap { one in
            songs[ObjectIdentifier(one)].map { song in
                var item = song.item
                item.seconds = lengths[ObjectIdentifier(one)] ?? item.seconds
                return item
            }
        }
    }

    private func currentChanged() {
        let current = player.currentItem
        guard current !== lastCurrent else { return }
        // The player leaves a song that failed by itself: that is a failure, not the next song's turn.
        if let gone = lastCurrent, gone.status == .failed, ours(gone), gone !== told, failed(gone, gone.error) { return }
        let natural = finished != nil && finished === lastCurrent
        lastCurrent = current
        finished = nil
        forgetUnheld()
        guard let current, let entry = entries[ObjectIdentifier(current)] else { return }
        watch()
        events?.engineAdvanced(to: entry, natural: natural)
        // It couldn't be opened while it waited; now it is its turn to say so.
        if current.status == .failed { failed(current, current.error) }
    }

    /// True when the output was filled anew, so nothing else is to be made of the change.
    @discardableResult func failed(_ item: AVPlayerItem?, _ error: Error?) -> Bool {
        guard let item, ours(item), item !== told else { return false }
        let key = ObjectIdentifier(item), turn = item === player.currentItem || item === lastCurrent
        // A song in high resolution whose turn came before the player had read enough of it fails, though nothing is wrong with
        // it (OBSERVED on iOS 27 after a jump into the last second of the one before). Opened again, once, it plays.
        if let song = songs[key], let flac = song.flac, flac.failure == nil, reopened.insert(song.item.entry).inserted {
            if turn { reopen(heldItems(from: item), at: place(of: item)) } else if player.items().contains(item) {
                player.insert(make(song.item), after: item)
                player.remove(item)
                forgetUnheld()
            }
            return true
        }
        // One that only waits leaves the song that plays alone.
        guard turn else { return false }
        // Its reader gave up while something else was heard, or nothing. Now it is wanted, and `watch` sees whether anything comes.
        if wantsPlay, songs[key]?.flac?.failure == .network { reopen(heldItems(from: item), at: place(of: item)); return true }
        told = item
        let entry = entries[key], why = songs[key]?.flac?.failure ?? Self.classify(item: item, error: error)
        // Left alone, the player goes on to the next song by itself, and that one's time would be taken for this one's.
        if why != .revoked { lose(item, at: place(of: item)); broken = why == .media }
        events?.engineFailed(entry: entry, why)
        return why != .revoked
    }

    /// Where a song that failed had got to; one that never opened says 0 instead of where it was asked to start.
    private func place(of item: AVPlayerItem) -> Double {
        let at = item.currentTime().seconds
        return at.isFinite && at > 0 ? at : item === asked ? askedSeconds : 0
    }

    /// 401 is a revoked token; a transport failure keeps the place for Play to try again; anything else skips the track.
    static func classify(item: AVPlayerItem?, error: Error?) -> MusicEngineFailure {
        let status = item?.errorLog()?.events.last?.errorStatusCode ?? 0
        if status == 401 { return .revoked }
        if let error = error as NSError? {
            if error.domain == NSURLErrorDomain, error.code != NSURLErrorFileDoesNotExist { return .network }
            if let underlying = error.userInfo[NSUnderlyingErrorKey] as? NSError, underlying.domain == NSURLErrorDomain { return .network }
            if error.domain == AVFoundationErrorDomain, [AVError.Code.contentIsUnavailable.rawValue].contains(error.code), status == 0 { return .network }
        }
        return .media
    }
}

/// SET-28: a film's or show's own theme, once and quietly, while its page is open. It ends when the page is left or covered by
/// the player, and never plays over music that is already on. Nothing about it is reported to the server.
struct ThemeMusic: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @Environment(\.scenePhase) private var phase
    @AppStorage(LookSettings.themeMusic) private var on = false
    let item: MediaItem
    @State private var visible = false
    @State private var played: String?

    private struct Moment: Equatable { let item: String; let quiet: Bool }
    private static let volume: Float = 0.35

    func body(content: Content) -> some View {
        content
            .onAppear { visible = true }
            .onDisappear { visible = false }
            .task(id: Moment(item: item.id, quiet: !on || !visible || phase != .active || app.player != nil)) { await play() }
    }

    private func play() async {
        guard on, visible, phase == .active, app.player == nil, played != item.id, ["Movie", "Series", "Season"].contains(item.type),
              let account = app.account, let client = app.client else { return }
        // Passing through a page on the way elsewhere stays silent.
        try? await Task.sleep(for: .milliseconds(1_200))
        let session = AVAudioSession.sharedInstance()
        func free() -> Bool { !Task.isCancelled && !app.music.isPlaying && !app.music.buffering && !session.isOtherAudioPlaying }
        guard free(), let song = (try? await client.themeSongs(account: account, itemID: item.id))?.randomElement(),
              let decision = try? await JellyfinMusicGateway(client: { _ in client }).prepare(account, media: song.id, ceiling: 320_000, converting: false),
              let place = try? await MediaRequests.settled(decision.url), free() else { return }
        #if os(iOS)
        // As a background sound it keeps to the silent switch. The session then goes back to what it was, unless music has
        // taken it over since.
        let category = session.category, mode = session.mode, options = session.categoryOptions
        try? session.setCategory(.ambient)
        defer { if session.category == .ambient { try? session.setCategory(category, mode: mode, options: options) } }
        #endif
        let player = AVPlayer(playerItem: AVPlayerItem(asset: MediaRequests.asset(place)))
        player.volume = 0
        player.play()
        while !Task.isCancelled, !app.music.isPlaying, player.currentItem?.status != .failed {
            if player.timeControlStatus == .playing { if played != item.id { played = item.id }; player.volume = min(Self.volume, player.volume + 0.02) }
            if let length = player.currentItem?.duration.seconds, length.isFinite, length > 0, player.currentTime().seconds >= length - 0.1 { break }
            try? await Task.sleep(for: .milliseconds(100))
        }
        player.replaceCurrentItem(with: nil)
        if decision.method == .transcode { Task { try? await client.stopEncoding(account: account, decision: decision) } }
    }
}
