// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

extension JellyfinClient {
    /// PLAY-18: watched, with a second try. False when the server didn't take it.
    func marked(_ account: Account, _ itemID: String) async -> Bool {
        for _ in 0..<2 where (try? await played(account: account, itemID: itemID, value: true)) != nil { return true }
        return false
    }
}

/// No viewer loses their place: a stop is kept here until the server has it, a title started meanwhile goes on from it, and
/// one the server didn't take is sent again.
@MainActor final class StopKeeper {
    private static let key = "unsent-stops.v1"
    private let defaults: UserDefaults
    private var kept: [String: UnsentStop] {
        didSet { if kept != oldValue { defaults.set(try? JSONEncoder().encode(kept), forKey: Self.key) } }
    }
    /// On their way to the server now.
    private var sending: [String: UnsentStop] = [:]
    private var retry: Task<Void, Never>?

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        kept = defaults.data(forKey: Self.key).flatMap { try? JSONDecoder().decode([String: UnsentStop].self, from: $0) } ?? [:]
        // A title that is gone would be asked for forever.
        kept = kept.filter { $0.value.stoppedAt.timeIntervalSinceNow > -30 * 86_400 }
    }

    private static func name(_ account: String, _ item: String) -> String { account + "|" + item }

    /// Call before the report is sent, so a stop survives the app ending meanwhile.
    func sent(_ stop: UnsentStop) {
        let name = Self.name(stop.accountKey, stop.itemID)
        kept[name] = stop; sending[name] = stop
    }
    /// Where a title is that still plays, for when the app is closed before anything else can be said about it.
    func held(_ stop: UnsentStop) {
        kept[Self.name(stop.accountKey, stop.itemID)] = stop
    }
    /// The server has the place the title that plays had then. One kept since is later.
    func reported(_ account: Account, itemID: String, at said: Date) {
        let name = Self.name(account.key, itemID)
        if let stop = kept[name], stop.stoppedAt <= said { kept[name] = nil }
    }
    func answered(_ stop: UnsentStop, taken: Bool) {
        let name = Self.name(stop.accountKey, stop.itemID)
        if stop.isSame(sending[name]) { sending[name] = nil }
        if taken, stop.isSame(kept[name]) { kept[name] = nil }
    }
    /// What the server says after a start from this device: that date is no other device's news.
    func started(_ account: Account, itemID: String, date: String?) {
        let name = Self.name(account.key, itemID)
        if let stop = kept[name] { kept[name] = stop.knowing(date) }
    }
    /// This viewer marked or removed the title since, or its season or show.
    func forget(itemID: String, account: String) {
        kept = kept.filter { $0.value.accountKey != account || ($0.value.itemID != itemID && !$0.value.parents.contains(itemID)) }
    }
    func forget(account: String) { kept = kept.filter { $0.value.accountKey != account } }

    /// Waits for a stop still on its way: of one title, or of any where the server is asked which episode comes next.
    func settled(_ account: Account, itemID: String? = nil, within seconds: Double = 4) async {
        let end = ContinuousClock.now + .seconds(seconds)
        while ContinuousClock.now < end, !Task.isCancelled,
              sending.keys.contains(where: { name in itemID.map { name == Self.name(account.key, $0) } ?? name.hasPrefix(account.key + "|") }) {
            try? await Task.sleep(for: .milliseconds(50))
        }
    }

    /// Where the title goes on, when this device knows better than the server's answer.
    func place(_ account: Account, _ item: MediaItem) -> Int64? {
        let name = Self.name(account.key, item.id)
        guard let stop = kept[name] else { return nil }
        guard stop.stands(over: item.userData) else { kept[name] = nil; return nil }
        return stop.placeTicks
    }

    /// Sends what is left, at a start, on coming back to the app and some time after a failure; never while something plays.
    func sendAgain(app: AppModel) {
        guard retry == nil, !kept.isEmpty else { return }
        retry = Task { [weak self, weak app] in
            for wait in [2.0, 15, 60, 300, 300, 300] {
                try? await Task.sleep(for: .seconds(wait))
                guard let self, let app, !Task.isCancelled else { return }
                if app.player == nil { await self.send(app) }
                if self.kept.isEmpty { break }
            }
            self?.retry = nil
        }
    }

    private func send(_ app: AppModel) async {
        for (name, stop) in kept where sending[name] == nil {
            guard let account = app.accounts.first(where: { $0.key == stop.accountKey }) else { kept[name] = nil; continue }
            guard account.isSignedIn else { continue }
            let client = app.client(for: account)
            guard let item = try? await client.item(account: account, id: stop.itemID), kept[name] == stop, app.player == nil else { continue }
            guard stop.stands(over: item.userData) else { kept[name] = nil; continue }
            sending[name] = stop
            var taken = (try? await client.sendReport(account: account, kind: "stopped", body: stop.report)) != nil
            if taken, stop.completes == true { taken = await client.marked(account, stop.itemID) }
            answered(stop, taken: taken)
            if taken { app.catalogChanged() }
        }
    }
}
