// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Combine
import Foundation
import os
import PictureshowCore

/// This device as a target of the viewer's other apps (REM-02, REM-09; Apple TV first, CAST-PD03).
///
/// Socket messages go through the shared `remote-receive` reducer, which owns the rules: the same viewer only, no
/// duplicates, commands that arrive while a title is opening wait for it (up to 5 s), and only advertised commands are
/// obeyed. This type only turns the reducer's effects into player actions and keeps it told about the viewing.
@MainActor
final class RemoteTarget {
    private weak var appModel: AppModel?
    private var state: [String: Any] = [:]
    private var subscription: ServerSocket.Subscription?
    private var ticker: Task<Void, Never>?
    private var socketWatch: Any?
    /// Bumped by every open and stop, so a title fetched after a later Stop or Play is dropped, not opened.
    private var openRequest = 0
    /// What this device was asked to play, in order (REM-03). It lives with the viewing; a title started here ends it.
    private var queue: [String: Any] = [:]
    /// The queue's title while its player is still on the way; until then the one being replaced is what reports.
    private var arriving: String?
    /// The title that follows this one, if a remote put one there.
    var upcoming: String? { (queue["upNext"] as? [String])?.first }
    private let log = Logger(subsystem: "app.pictureshow", category: "remote")

    /// What this device obeys. Apple TV's volume belongs to the TV or receiver, so it isn't offered there.
    static var commands: [String] {
        #if os(tvOS)
        return ["SetAudioStreamIndex", "SetSubtitleStreamIndex"]
        #else
        return ["SetAudioStreamIndex", "SetSubtitleStreamIndex", "SetVolume", "VolumeUp", "VolumeDown", "Mute", "Unmute", "ToggleMute"]
        #endif
    }

    init(app: AppModel) {
        self.appModel = app
        subscription = app.socket.subscribe(["Play", "Playstate", "GeneralCommand"]) { [weak self] _, text, _ in self?.message(text) }
        app.socket.onOpen.append { [weak self] account in await self?.opened(account) }
        socketWatch = app.socket.$state.removeDuplicates().sink { [weak self] state in
            MainActor.assumeIsolated { self?.socketChanged(open: state == .open) }
        }
        accountChanged()
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self else { return }
                self.reduce(["op": "tick", "nowMs": Self.nowMs()])
            }
        }
    }

    /// The viewer chose who may control this device.
    func policyChanged() {
        guard !state.isEmpty else { return }
        reduce(["op": "policy", "policy": Self.policy, "advertised": Self.commands])
        if let account = appModel?.account, account.isSignedIn { Task { await opened(account) } }
    }
    private static var policy: String { UserDefaults.standard.string(forKey: LookSettings.controlledBy) ?? "same-viewer" }

    /// Only a server from 12.4 on checks who may control whom, so before that nobody else's commands are taken.
    static func relayEnforcesRights(_ version: String) -> Bool {
        let parts = version.split(separator: ".", omittingEmptySubsequences: false).map { Int($0) }
        guard parts.count > 1, !parts.contains(nil), let major = parts[0], let minor = parts[1] else { return false }
        return major > 12 || (major == 12 && minor >= 4)
    }

    func accountChanged() {
        guard let app = appModel, let account = app.account, account.isSignedIn else { state = [:]; return }
        let server = account.server.url.absoluteString
        if state.isEmpty {
            state = ["server": server, "viewer": account.userId, "connected": app.socket.state == .open,
                     "relayEnforcesRights": Self.relayEnforcesRights(account.server.version)]
            reduce(["op": "policy", "policy": Self.policy, "advertised": Self.commands])
        } else if state["server"] as? String != server || state["viewer"] as? String != account.userId {
            queue = [:]; arriving = nil
            state["relayEnforcesRights"] = Self.relayEnforcesRights(account.server.version)
            reduce(["op": "account", "server": server, "viewer": account.userId])
        }
    }

    /// A reconnect starts a new generation; nothing sent before it is replayed (REM-06).
    func socketChanged(open: Bool) { reduce(["op": open ? "reconnect" : "disconnect"]) }

    /// What the last message or event led to, for tests and the log.
    private(set) var lastRejection: String?
    private(set) var lastEffects: [String] = []
    /// Remote opens refused because the viewer was behind its PIN lock.
    private(set) var refusedWhileLocked = 0

    private func opened(_ account: Account) async {
        guard let app = appModel else { return }
        // With "Nobody" this device leaves the lists of the others.
        let open = Self.policy != "off"
        try? await app.client(for: account).postCapabilities(account: account, remoteEnabled: open, commands: open ? Self.commands : [])
    }

    /// The viewing changed (opened, ready, paused, sought, closed): the reducer may release held commands.
    func viewingChanged() {
        if let c = appModel?.activeController, !c.finished, Self.compact(c.item.id) != observed {
            observed = Self.compact(c.item.id); arriving = nil
            changeQueue(["op": "observed", "item": Self.compact(c.item.id)])
        }
        reduce(["op": "viewing", "viewing": Self.viewing(appModel?.activeController) as Any? ?? NSNull(), "nowMs": Self.nowMs()])
    }

    private var observed: String?

    private func changeQueue(_ event: [String: Any]) {
        guard !queue.isEmpty || event["op"] as? String != "observed", let server = state["server"], let viewer = state["viewer"] else { return }
        if queue.isEmpty { queue = ["queue": ["server": server, "viewer": viewer]] }
        do { queue = try RemoteReducers.reduce(suite: "remote-queue", operation: "queue", state: queue, event: event) }
        catch { log.error("remote queue: \(error.localizedDescription, privacy: .public)") }
    }

    static func viewing(_ c: PlaybackController?) -> [String: Any]? {
        guard let c, !c.finished else { return nil }
        return ["item": Self.compact(c.item.id), "ready": c.duration > 0, "durationTicks": String(Ticks.from(seconds: c.duration)),
                "ticks": String(Ticks.from(seconds: c.currentSeconds)), "paused": !c.isPlaying, "canSeek": c.duration > 0]
    }

    private func message(_ text: String) {
        guard let parsed = try? RemoteReducers.reduce(suite: "remote-wire", operation: "parse", state: [:], event: ["text": text]) else { return }
        // The reducer judges against the latest viewing, so refresh it first.
        if let v = Self.viewing(appModel?.activeController) { state["viewing"] = v }
        reduce(["op": "message", "message": parsed, "nowMs": Self.nowMs()])
    }

    private func reduce(_ event: [String: Any]) {
        guard !state.isEmpty else { return }
        do {
            state = try RemoteReducers.reduce(suite: "remote-receive", operation: "receive", state: state, event: event)
        } catch {
            log.error("remote reducer: \(error.localizedDescription, privacy: .public)"); return
        }
        lastRejection = state["rejection"] as? String
        if let why = lastRejection { log.info("remote command not obeyed: \(why, privacy: .public)") }
        let effects = state["effects"] as? [[String: Any]] ?? []
        lastEffects = effects.compactMap { $0["op"] as? String }
        for effect in state["effects"] as? [[String: Any]] ?? [] { apply(effect) }
    }

    private func apply(_ effect: [String: Any]) {
        let op = effect["op"] as? String ?? ""
        guard let app = appModel else { return }
        let controller = app.activeController
        let generation = effect["generation"] as? String ?? "0"
        switch op {
        case "open":
            let items = effect["items"] as? [String] ?? [], index = effect["index"] as? Int ?? 0
            guard items.indices.contains(index), let account = app.account else { return }
            // AUTH-16: a remote can't start a viewing behind the PIN lock; the open is refused, not held.
            guard app.pastPinGate(account) else {
                refusedWhileLocked += 1
                Task { @MainActor [weak self] in self?.reduce(["op": "resolved", "generation": generation, "ok": false]) }
                return
            }
            changeQueue(["op": "open", "items": Array(items[index...])])
            arriving = items[index]
            open(items[index], ticks: (effect["ticks"] as? String).flatMap(Int64.init), generation: generation, account: account, app: app)
        case "queue-next", "queue-add":
            let items = effect["items"] as? [String] ?? [], next = op == "queue-next"
            if app.syncPlay.participating { app.syncPlay.engine.requestAdd(items: items, next: next); return }
            // One added while a title is still on its way follows that title, not the one it replaces.
            guard let watching = arriving ?? controller.map({ Self.compact($0.item.id) }) ?? queue["current"] as? String else { return }
            changeQueue(["op": next ? "add-next" : "add-last", "items": items, "watching": watching])
            controller?.queueChanged()
        // The controller reports the new state when the player's status changes; reporting here would send the old one.
        // In a group these are group requests (SYN-03, SYN-10); solo they move this player.
        case "pause": controller?.userPause(origin: .remote)
        case "unpause": controller?.userPlay(origin: .remote)
        case "report": controller?.reportNow()
        case "stop": openRequest += 1; queue = [:]; arriving = nil; controller?.close(); app.player = nil
        case "next": controller?.playNext()
        case "previous":
            guard let controller else { return }
            // Past three seconds Previous starts this title again; before that it goes back one.
            if !app.syncPlay.participating, controller.currentSeconds <= 3, let account = app.account {
                changeQueue(["op": "previous"])
                if let prior = queue["current"] as? String, prior != Self.compact(controller.item.id) {
                    arriving = prior
                    open(prior, ticks: nil, generation: generation, account: account, app: app)
                    return
                }
            }
            controller.seek(to: 0, origin: .remote)
        case "seek":
            if let ticks = (effect["ticks"] as? String).flatMap(Int64.init) { controller?.seek(to: Double(ticks) / 10_000_000, origin: .remote) }
        case "audio": if let index = effect["index"] as? Int { controller?.selectAudio(index) }
        case "subtitle": if let index = effect["index"] as? Int { controller?.selectSubtitle(index) }
        case "volume": if let level = effect["level"] as? Int { controller?.player.volume = Float(level) / 100 }
        case "volume-key":
            guard let player = controller?.player else { return }
            switch effect["name"] as? String {
            case "Mute": player.isMuted = true
            case "Unmute": player.isMuted = false
            case "ToggleMute": player.isMuted.toggle()
            case "VolumeUp": player.volume = min(1, player.volume + 0.1)
            case "VolumeDown": player.volume = max(0, player.volume - 0.1)
            default: break
            }
        default:
            // Navigation and text aren't advertised.
            log.info("remote effect not carried out on Apple: \(op, privacy: .public)")
        }
    }

    private func open(_ id: String, ticks: Int64?, generation: String, account: Account, app: AppModel) {
        let client = app.client(for: account)
        openRequest += 1
        let request = openRequest
        Task { [weak self, weak app] in
            do {
                let item = try await client.item(account: account, id: id)
                // A later Stop or Play, a reconnect, or an account switch while fetching makes this open stale.
                guard let self, let app, self.openRequest == request, self.state["generation"] as? String == generation,
                      app.account?.key == account.key else { return }
                // AUTH-16: a remote can't start a viewing behind the PIN lock.
                guard app.pastPinGate(account) else { self.failed(generation); return }
                // SYN-10: a remote controlling a device in a group makes a group request; the server opens it everywhere.
                if app.syncPlay.participating { app.syncPlay.queue(item, fromStart: ticks == 0, startTicks: ticks); return }
                app.activeController?.close()
                app.player = PlayerRequest(account: account, item: item, fromStart: ticks == 0, startTicks: ticks)
            } catch {
                guard let self, self.openRequest == request else { return }
                self.failed(generation)
            }
        }
    }

    private func failed(_ generation: String) {
        queue = [:]; arriving = nil
        reduce(["op": "resolved", "generation": generation, "ok": false])
    }

    /// Item ids as the socket parser gives them (lowercase, no dashes), so an opened title matches the command's.
    static func compact(_ id: String) -> String { id.lowercased().replacingOccurrences(of: "-", with: "") }

    static func nowMs() -> String { String(Int64(Date().timeIntervalSince1970 * 1000)) }
}
