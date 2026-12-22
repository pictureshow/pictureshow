// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// A person's settings on the server are saved as one whole document. A change therefore starts from what the server has now,
/// and only one is made at a time, whichever pages ask: a page that was left can still be saving when the next one opens.
public actor ServerChoices {
    public static let shared = ServerChoices()
    private var last: [String: Task<Void, Never>] = [:]
    public init() {}

    /// Waits for a change under way, so a page never opens with what is about to be replaced.
    public func read(_ client: JellyfinClient, account: Account) async throws -> UserConfiguration {
        try await alone(account) { try await client.configuration(account: account) }
    }

    /// Answers with the settings as saved. Leaving the page doesn't take back what was picked on it.
    public func change(_ client: JellyfinClient, account: Account, _ change: @escaping @Sendable (UserConfiguration) -> UserConfiguration?) async throws -> UserConfiguration {
        try await alone(account) {
            let now = try await client.configuration(account: account)
            guard let next = change(now), next != now else { return now }
            try await client.saveConfiguration(account: account, configuration: next)
            return next
        }
    }

    private func alone<Value: Sendable>(_ account: Account, _ work: @escaping @Sendable () async throws -> Value) async throws -> Value {
        let key = "\(account.server.url.absoluteString)|\(account.userId)", before = last[key]
        let turn = Task { await before?.value; return try await work() }
        last[key] = Task { _ = try? await turn.value }
        return try await turn.value
    }
}
