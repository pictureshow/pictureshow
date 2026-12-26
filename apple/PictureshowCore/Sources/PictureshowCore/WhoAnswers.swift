// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Who answers at a saved address without encryption? In another network another machine can have that address, and it would get
/// the viewer's sign-in with the first request. So before one goes there, the address says which server it is: once per network, for
/// everyone who waits. Over https the certificate has said it already.
///
/// An id is public: this protects from a stranger's machine that happens to stand there, not from one that copies the id.
public actor WhoAnswers {
    public enum Verdict: Sendable { case go, another, unreachable }

    private struct Question { let network: String, answer: Task<String?, Never> }
    private struct Seen { let id: String, network: String }

    private let network: @Sendable () -> String
    private let ask: @Sendable (String) async -> String?
    private var open: [String: Question] = [:]
    private var seen: [String: Seen] = [:]
    /// Who answered last at each address.
    private var answered: [String: String] = [:]
    /// A network that changes again and again under the question is none to send a sign-in over.
    private static let mostChanges = 5

    /// `network`: which network this device is on, read at each request; the same text while it is the same one. `ask`: the id of the
    /// server at an address, nil when none answers or it says no id. The question carries no sign-in, no name and no device id, and
    /// follows no redirect.
    public init(network: @escaping @Sendable () -> String, ask: @escaping @Sendable (String) async -> String?) {
        self.network = network; self.ask = ask
    }

    /// Connecting has just shown who answers at `address`. `on`: the network as it was before the server was asked.
    public func saw(_ address: String, id: String, on: String) {
        guard let place = Self.plain(address) else { return }
        seen[place] = Seen(id: Self.id(id), network: on)
        answered[place] = Self.id(id)
    }

    /// Whether a sign-in may go to the server at `address`. `ids` is the id of the server it belongs to, not all that are saved for
    /// the address: a friend's server can have the same one as the viewer's own. Several only for a sign-in too new to be saved.
    /// Without any the server never told its id, so there is nothing to compare and it isn't asked.
    public func check(_ address: String, ids: Set<String>) async -> Verdict {
        guard let place = Self.plain(address) else { return .go }
        let wanted = Set(ids.map(Self.id).filter { !$0.isEmpty })
        guard !wanted.isEmpty else { return .go }
        for _ in 0..<Self.mostChanges {
            let now = network()
            if let known = seen[place], known.network == now, wanted.contains(known.id) { answered[place] = known.id; return .go }
            let question: Question
            if let asked = open[place], asked.network == now {
                question = asked
            } else {
                // A task of its own: whoever gives up waiting doesn't end the question for the others.
                question = Question(network: now, answer: Task { await self.answer(place, now) })
                open[place] = question
            }
            let said = await question.answer.value
            // What was asked on the network before says nothing about this one.
            guard network() == question.network else { continue }
            answered[place] = said
            guard let said else { return .unreachable }
            return wanted.contains(said) ? .go : .another
        }
        return .unreachable
    }

    private func answer(_ place: String, _ now: String) async -> String? {
        let said = await ask(place).map(Self.id).flatMap { $0.isEmpty ? nil : $0 }
        // Only a good answer is kept; after a bad one the next request asks again.
        if open[place]?.network == now { open[place] = nil }
        if let said, network() == now { seen[place] = Seen(id: said, network: now) }
        return said
    }

    /// Whether another server than `id` had `address` when it was last asked: the words for a request that wasn't sent.
    public func another(_ address: String, than id: String) -> Bool {
        Self.plain(address).flatMap { answered[$0] }.map { $0 != Self.id(id) } ?? false
    }

    private static func id(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().replacingOccurrences(of: "-", with: "")
    }

    /// `url` without its query, comparable; nil when it isn't a plain http one.
    public static func plain(_ url: String) -> String? {
        guard let origin = ServerHeaders.origin(url), origin.hasPrefix("http://") else { return nil }
        let text = url.trimmingCharacters(in: .whitespacesAndNewlines)
        let rest = text[(text.range(of: "://")?.upperBound ?? text.startIndex)...].prefix { !"?#".contains($0) }
        var path = rest.drop { $0 != "/" }
        while path.last == "/" { path.removeLast() }
        return origin + path
    }
}
