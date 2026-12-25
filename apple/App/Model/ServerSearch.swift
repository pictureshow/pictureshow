// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// Looks for servers on this network while the sign-in page is open.
@MainActor final class ServerSearch: ObservableObject {
    enum State: Equatable {
        /// The viewer hasn't been asked yet whether the app may look.
        case unasked
        case looking, done, refused, offNetwork
    }
    @Published private(set) var state: State
    @Published private(set) var found: [FoundServer] = []
    private var task: Task<Void, Never>?
    private static let askedKey = "server-search.asked.v1"

    init() {
        // A television has no such question to ask.
        state = isTelevision || Self.asked ? .done : .unasked
    }

    /// Looks by itself once the system's question has been answered. Before that the viewer starts it.
    func appeared() { if state != .unasked { look() } }

    func look() {
        guard state != .looking else { return }
        Self.asked = true
        state = .looking
        task?.cancel()
        task = Task {
            // The system asks its question over the page and never says how it was answered. So a refusal is tried again for
            // a while; after that coming back to the app, as from Settings, or "Search again" looks once more.
            let end = ContinuousClock.now + .seconds(30)
            while await once() == .refused, !Task.isCancelled {
                state = .refused
                if ContinuousClock.now > end { break }
                try? await Task.sleep(for: .milliseconds(700))
            }
        }
    }

    func stop() {
        task?.cancel(); task = nil
        if state == .looking { state = .done }
    }

    /// One look over the network; what it came to is also the page's state, except a refusal.
    private func once() async -> State {
        for await event in ServerFinder.look() {
            guard !Task.isCancelled else { return .done }
            switch event {
            case .asking: if state != .looking { state = .looking }
            case .found(let server): if !found.contains(where: { $0.id == server.id }) { withAnimation { found.append(server) } }
            case .refused: return .refused
            case .offNetwork: state = .offNetwork; return .offNetwork
            }
        }
        if !Task.isCancelled { state = .done }
        return .done
    }

    private static var asked: Bool {
        get { UserDefaults.standard.bool(forKey: askedKey) }
        set { UserDefaults.standard.set(newValue, forKey: askedKey) }
    }

    /// The first address typed on a new device meets the system's question too, and fails behind it. True once it was allowed.
    static func allowedAfterAsking() async -> Bool {
        guard !isTelevision, !asked else { return false }
        asked = true
        for _ in 0..<40 {
            if await ServerFinder.allowed() { return true }
            try? await Task.sleep(for: .milliseconds(500))
            if Task.isCancelled { return false }
        }
        return false
    }
}
