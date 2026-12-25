// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// This phone or tablet as a remote for one of the viewer's TVs (REM-01, REM-03, REM-04, REM-06).
///
/// The phone stays a controller: nothing plays here. What the screen shows comes from what the server says the TV is
/// doing (polled while attached), never from what was sent, so a command only shows as done when the TV reports it.
/// A TV whose session leaves the list, or comes back under a new session, is `lost`: it must be chosen again on
/// purpose, and nothing is queued for it meanwhile. Disconnect leaves the TV playing; Stop stops it.
@MainActor
final class RemoteControl: ObservableObject {
    enum Link: Equatable { case none, attached, lost }

    @Published private(set) var link: Link = .none
    /// The attached TV as last observed; its `now` is what the remote shows.
    @Published private(set) var target: RemotePlaybackTarget?
    /// One line about the last command ("Sending…", "Couldn't reach …"); nil when there is nothing to say.
    @Published private(set) var status: String?
    @Published var choosing = false
    @Published var showingRemote = false
    @Published var watchingTogether = false
    /// The title the list was opened for, until it is opened again.
    @Published private(set) var pendingPlay: MediaItem?

    private weak var appModel: AppModel?
    private var accountKey: String?
    private var session: String?
    private var device: String?
    private var poller: Task<Void, Never>?
    private var awaiting: (item: String, since: Date)?

    init(app: AppModel) { self.appModel = app; accountKey = app.account?.key }

    var now: [String: Any]? { target?.reducerValue["now"] as? [String: Any] }
    var commands: [String] { target?.reducerValue["commands"] as? [String] ?? [] }
    var targetName: String { target?.name ?? tr("TV") }

    /// The TV's account, shown as supporting context only when it isn't this viewer.
    var otherViewerName: String? { target?.sameViewer == false ? target?.viewerName : nil }

    // MARK: Choosing a TV

    /// The list of everywhere this can play; `item` is a title waiting for the answer.
    func choose(playing item: MediaItem? = nil) {
        pendingPlay = item
        change(\.showingRemote, to: \.choosing)
    }

    func open() { change(\.choosing, to: \.showingRemote) }
    func watchTogether() { change(\.choosing, to: \.watchingTogether) }

    /// The next sheet opens once this one is away; both at once and the system drops the second.
    private func change(_ sheet: ReferenceWritableKeyPath<RemoteControl, Bool>, to next: ReferenceWritableKeyPath<RemoteControl, Bool>) {
        guard self[keyPath: sheet] else { self[keyPath: next] = true; return }
        self[keyPath: sheet] = false
        Task { try? await Task.sleep(nanoseconds: 450_000_000); self[keyPath: next] = true }
    }

    func targets() async throws -> [RemotePlaybackTarget] {
        guard let app = appModel, let account = app.account else { return [] }
        return try await app.client(for: account).remotePlaybackTargets(account: account)
    }

    /// `fromStart` is about the title waiting to play; without it the TV opens the title at the viewer's place.
    func attach(_ chosen: RemotePlaybackTarget, fromStart: Bool = false) {
        guard choosing, control(chosen) else { return }
        if let item = pendingPlay { play(item, ticks: fromStart ? 0 : nil) }
        open()
    }

    /// Puts a title behind what a TV is already playing: right after it, or at the end.
    func queue(_ item: MediaItem, on chosen: RemotePlaybackTarget, next: Bool) {
        guard choosing, control(chosen) else { return }
        send(next ? "play-next" : "add-to-queue", itemID: item.id, sending: next ? tr("Playing {title} next…", ["title": item.displayEpisodeTitle]) : tr("Adding {title} to the queue…", ["title": item.displayEpisodeTitle]))
        open()
    }

    private func control(_ chosen: RemotePlaybackTarget) -> Bool {
        guard let app = appModel, let account = app.account else { return false }
        accountKey = account.key
        session = chosen.id
        device = chosen.reducerValue["device"] as? String
        target = chosen
        link = .attached
        status = nil
        awaiting = nil
        startPolling()
        return true
    }

    /// Leaves the TV playing and stops controlling it (REM-06).
    func disconnect() {
        poller?.cancel(); poller = nil
        link = .none; target = nil; session = nil; device = nil; status = nil; awaiting = nil
        showingRemote = false
    }

    /// Account switch or sign-out detaches at once (REM-07).
    func accountChanged() {
        guard appModel?.account?.key != accountKey || appModel?.account?.isSignedIn != true else { return }
        // A chooser opened under the old account must not attach that account's TV under the new one.
        choosing = false; pendingPlay = nil
        if link != .none { disconnect() }
        accountKey = appModel?.account?.key
    }

    // MARK: Commands

    /// Starts a title on the TV (REM-03). The TV opens it at `ticks`, or at the viewer's place when nil.
    func play(_ item: MediaItem, ticks: Int64?) {
        let ticks = ticks ?? (item.userData.playbackPositionTicks > 0 ? item.userData.playbackPositionTicks : nil)
        awaiting = (RemoteTarget.compact(item.id), Date())
        send("play-now", itemID: item.id, ticks: ticks, sending: tr("Starting {title} on {device}…", ["title": item.displayEpisodeTitle, "device": targetName]))
    }

    func togglePause() { send(paused ? "play" : "pause") }
    func stop() { send("stop") }
    func next() { send("next") }
    func previous() { send("previous") }
    func seek(toSeconds seconds: Double) {
        let bounded = max(0, durationSeconds > 0 ? min(seconds, durationSeconds - 1) : seconds)
        send("seek", ticks: Ticks.from(seconds: bounded))
    }
    func skip(by seconds: Double) { seek(toSeconds: positionSeconds + seconds) }
    func audio(_ index: Int) { send("audio", index: index) }
    func subtitle(_ index: Int) { send("subtitle", index: index) }
    func volume(_ level: Int) { send("volume", level: level) }

    var paused: Bool { now?["paused"] as? Bool ?? true }
    var canSeek: Bool { now?["canSeek"] as? Bool ?? false }
    var positionSeconds: Double { Double(Int64(now?["positionTicks"] as? String ?? "0") ?? 0) / 10_000_000 }
    var durationSeconds: Double { Double(Int64(now?["durationTicks"] as? String ?? "0") ?? 0) / 10_000_000 }
    var tracks: [[String: Any]] { now?["tracks"] as? [[String: Any]] ?? [] }
    var supportsVolume: Bool { commands.contains("SetVolume") && !(now?["volume"] is NSNull) }

    private func send(_ op: String, itemID: String? = nil, ticks: Int64? = nil, index: Int? = nil, level: Int? = nil, sending: String? = nil) {
        guard link == .attached, let target, let app = appModel, let account = app.account else { return }
        if let sending { status = sending }
        let client = app.client(for: account), name = target.name, sentTo = session
        Task {
            let result: String?
            do {
                let outcome = try await client.sendRemotePlayback(account: account, target: target, operation: op, itemID: itemID, ticks: ticks, index: index, level: level)
                if outcome.succeeded {
                    result = nil
                } else if let status = outcome.status {
                    // For translators: {reason} is a status code or short reason from the TV.
                    result = tr("{device} didn't take that ({reason}).", ["device": name, "reason": status])
                } else {
                    result = tr("{device} didn't take that.", ["device": name])
                }
            } catch let refused as RemoteCommandRefused {
                if refused.reason == "unsupported" {
                    result = tr("{device} can't do that.", ["device": name])
                } else {
                    // For translators: {reason} is a status code or short reason from the TV.
                    result = tr("{device} didn't take that ({reason}).", ["device": name, "reason": refused.reason])
                }
            } catch {
                result = tr("Couldn't reach {device}. Check that Pictureshow is open on it.", ["device": name])
            }
            // The viewer may have disconnected or picked another TV meanwhile; this result belongs to the old one.
            guard link == .attached, session == sentTo else { return }
            if let result { status = result; awaiting = nil } else if awaiting == nil { status = nil }
            try? await Task.sleep(nanoseconds: 600_000_000)
            await refresh()
        }
    }

    // MARK: Observing the TV

    private func startPolling() {
        poller?.cancel()
        poller = Task { [weak self] in
            while !Task.isCancelled {
                await self?.refresh()
                try? await Task.sleep(nanoseconds: 2_000_000_000)
            }
        }
    }

    func refresh() async {
        guard link == .attached, let session else { return }
        guard let list = try? await targets(), link == .attached, self.session == session else { return }
        guard let current = list.first(where: { $0.id == session }),
              device == nil || current.reducerValue["device"] as? String == device else {
            // Gone, or back under a new session: choose it again on purpose (REM-06).
            link = .lost; status = nil; awaiting = nil
            poller?.cancel(); poller = nil
            return
        }
        target = current
        if let wait = awaiting {
            if (now?["item"] as? String) == wait.item { awaiting = nil; status = nil }
            else if Date().timeIntervalSince(wait.since) > 20 { awaiting = nil; status = tr("{device} didn't start it. Check the TV.", ["device": current.name]) }
        }
    }
}
