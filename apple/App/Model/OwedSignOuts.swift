// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// AUTH-10: a sign-out its server hasn't heard of yet. It keeps what cancels the token, and not whose it was.
struct OwedSignOut: Codable, Equatable {
    var account: Account
    /// The server's own access keys (AUTH-21): forgetting the server takes them out of their usual place.
    var headers: [CustomHeader]
    var since: Date

    init(_ account: Account, headers: [CustomHeader], since: Date = Date()) {
        self.account = account
        self.account.username = ""
        self.headers = headers
        self.since = since
    }
    /// After 30 days the server is asked one last time.
    func isLast(_ now: Date) -> Bool { now.timeIntervalSince(since) > 30 * 24 * 60 * 60 }
}

extension AccountBook {
    static func owe(_ owed: OwedSignOut, in snapshot: AccountSnapshot) -> AccountSnapshot {
        var next = settle(owed, in: snapshot)
        next.owed = (next.owed ?? []) + [owed]
        return next
    }
    static func settle(_ owed: OwedSignOut, in snapshot: AccountSnapshot) -> AccountSnapshot {
        var next = snapshot
        let rest = (next.owed ?? []).filter { $0.account.accessToken != owed.account.accessToken }
        next.owed = rest.isEmpty ? nil : rest
        return next
    }
    /// The server cancels a device's sign-in as a whole, so nothing is asked for a device a viewer is signed in on again.
    static func askable(_ snapshot: AccountSnapshot) -> [OwedSignOut] {
        (snapshot.owed ?? []).filter { owed in
            !snapshot.accounts.contains { $0.isSignedIn && $0.server.url == owed.account.server.url && $0.deviceID == owed.account.deviceID }
        }
    }
}

extension AppModel {
    /// Asks the server to cancel a token no viewer here uses any more, now and until it has.
    func cancel(_ account: Account, headers: [CustomHeader]? = nil, client: JellyfinClient? = nil, after leaving: Task<Void, Never>? = nil) {
        guard account.isSignedIn else { return }
        let owed = OwedSignOut(account, headers: headers ?? ServerHeaders.forRequest(account.server.url.absoluteString, byOrigin: HeaderStore.read()))
        update(AccountBook.owe(owed, in: snapshot))
        Task {
            await leaving?.value
            if AccountBook.askable(snapshot).contains(owed) { await ask(owed, client: client) }
            keepAsking()
        }
    }

    func ask(_ owed: OwedSignOut, client: JellyfinClient? = nil, now: Date = Date()) async {
        var account = owed.account
        account.server = SignInGate.now(account.server)
        let moved = account.server.url != owed.account.server.url
        let pending = moved ? nil : ServerHeaders.secureOrigin(account.server.url.absoluteString).flatMap { SignInHeaders(origin: $0, headers: owed.headers) }
        let client = client ?? Self.makeClient(deviceID: owed.account.deviceID, pending: pending)
        do { try await client.logout(account: account) } catch ClientError.invalidCredentials {} catch {
            guard owed.isLast(now) else { return }
        }
        update(AccountBook.settle(owed, in: snapshot))
    }

    /// A server coming back tells nobody, so it is asked while the app runs and at each start.
    func keepAsking(atOnce: Bool = false) {
        guard owing == nil, snapshot.owed != nil else { return }
        owing = Task { [weak self] in
            var wait = atOnce ? 0 : 60
            while self?.snapshot.owed != nil {
                try? await Task.sleep(for: .seconds(wait))
                wait = min(max(wait, 30) * 2, 600)
                guard let self else { return }
                for owed in AccountBook.askable(self.snapshot) { await self.ask(owed) }
                // What waits for another viewer of the same device doesn't wait for ever either.
                for owed in self.snapshot.owed ?? [] where owed.isLast(Date()) { self.update(AccountBook.settle(owed, in: self.snapshot)) }
            }
            self?.owing = nil
        }
    }
}
