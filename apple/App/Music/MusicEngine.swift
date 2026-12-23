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
            player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in Task { @MainActor in self?.events?.engineChanged() } },
        ]
        let center = NotificationCenter.default
        notifications = [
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

    var held: [String] { player.items().compactMap { entries[ObjectIdentifier($0)] } }
    var playing: String? { player.currentItem.flatMap { entries[ObjectIdentifier($0)] } }
    var isPlaying: Bool { player.timeControlStatus == .playing }
    var buffering: Bool { player.timeControlStatus == .waitingToPlayAtSpecifiedRate && player.reasonForWaitingToPlay != AVPlayer.WaitingReason.noItemToPlay }
    var seconds: Double {
        // Until a song is open the player says 0, which would be saved as its place.
        if let asked, asked === player.currentItem, asked.status == .unknown { return askedSeconds }
        let s = player.currentTime().seconds
        return s.isFinite ? max(0, s) : 0
    }
    var duration: Double? {
        guard let d = player.currentItem?.duration.seconds, d.isFinite, d > 0 else { return nil }
        return d
    }

    private func make(_ item: MusicEngineItem) -> AVPlayerItem {
        let asset = item.url.isFileURL ? AVURLAsset(url: item.url) : MediaRequests.asset(item.url)
        let playerItem = AVPlayerItem(asset: asset)
        // Music needs no look-ahead beyond what the window already holds; a few seconds keep Next quick.
        playerItem.preferredForwardBufferDuration = 30
        let key = ObjectIdentifier(playerItem)
        entries[key] = item.entry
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

    func replace(_ items: [MusicEngineItem], at seconds: Double) {
        if player.status == .failed { rebuild() }
        finished = nil
        lastCurrent = nil
        player.removeAllItems()
        forgetUnheld()
        for item in items { player.insert(make(item), after: nil) }
        asked = player.currentItem; askedSeconds = seconds
        if seconds > 0 { player.seek(to: CMTime(seconds: seconds, preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero) }
        if wantsPlay { player.play() }
        currentChanged()
    }

    func removeFirst(_ count: Int) {
        for item in player.items().prefix(count) where item !== player.currentItem { player.remove(item) }
        forgetUnheld()
    }

    func removeLast(_ count: Int) {
        let items = player.items()
        for item in items.suffix(count) where item !== player.currentItem { player.remove(item) }
        forgetUnheld()
    }

    func append(_ items: [MusicEngineItem]) {
        for item in items { player.insert(make(item), after: nil) }
    }

    func setPlaying(_ on: Bool) {
        wantsPlay = on
        if on { player.play() } else { player.pause() }
    }

    func seek(to seconds: Double) {
        player.seek(to: CMTime(seconds: max(0, seconds), preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func stop() {
        wantsPlay = false
        player.pause()
        player.removeAllItems()
        observers.forEach { $0.invalidate() }
        observers = []
        itemObservers.values.joined().forEach { $0.invalidate() }
        itemObservers = [:]; lengths = [:]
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
        let held = ([item] + player.items().filter { $0 !== item }).compactMap { one in
            entries[ObjectIdentifier(one)].flatMap { entry in (one.asset as? AVURLAsset).map { MusicEngineItem(entry: entry, url: $0.url, seconds: lengths[ObjectIdentifier(one)]) } }
        }
        wantsPlay = false
        player.pause()
        replace(held, at: seconds)
        events?.engineFailed(entry: held.first?.entry, .network)
    }

    private func currentChanged() {
        let current = player.currentItem
        guard current !== lastCurrent else { return }
        let natural = finished != nil && finished === lastCurrent
        lastCurrent = current
        finished = nil
        forgetUnheld()
        guard let current, let entry = entries[ObjectIdentifier(current)] else { return }
        events?.engineAdvanced(to: entry, natural: natural)
    }

    private func failed(_ item: AVPlayerItem?, _ error: Error?) {
        guard let item, ours(item) else { return }
        let entry = entries[ObjectIdentifier(item)]
        events?.engineFailed(entry: entry, Self.classify(item: item, error: error))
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
              let decision = try? await JellyfinMusicGateway(client: { _ in client }).prepare(account, media: song.id, ceiling: 320_000),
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
