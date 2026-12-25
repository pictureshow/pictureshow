// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// JOIN-02: this device wants in. While its first page is open, signed-in Pictureshows at home see it and show up here.
@MainActor final class Joining: ObservableObject {
    struct Helper: Identifiable, Hashable {
        let id = UUID()
        let device: JoinDevice
        let session: JoinSession
        let place: String?
        /// The same one again, on a new connection.
        func isAgain(_ other: Helper) -> Bool { self != other && device == other.device && place == other.place }
        static func == (a: Helper, b: Helper) -> Bool { a.id == b.id }
        func hash(into hasher: inout Hasher) { hasher.combine(id) }
    }
    /// Connected right now.
    @Published private(set) var helpers: [Helper] = []
    /// What the page shows. The connection breaks off and comes back whenever somebody returns to the page or to the app; the card
    /// keeps its place meanwhile, or the one below would slide under the finger.
    struct Card: Identifiable {
        let id = UUID()
        var helper: Helper
        var goneSince: ContinuousClock.Instant?
    }
    @Published private(set) var cards: [Card] = []
    private static let patience = Duration.seconds(5)
    private var began = ContinuousClock.now, ended = ContinuousClock.now
    private var task: Task<Void, Never>?

    static var me: JoinDevice {
        #if os(tvOS)
        return .init(kind: .tv, name: DeviceIdentity.called)
        #else
        return .init(kind: UIDevice.current.userInterfaceIdiom == .pad ? .tablet : .phone, name: DeviceIdentity.called)
        #endif
    }

    /// Only once the page has asked whether it may look around (AUTH-02): announcing brings up the system's question too.
    func start() {
        guard task == nil else { return }
        began = .now
        // Away for longer, it may be another place by now.
        if ended.duration(to: began) > .seconds(120) { cards = [] } else { tidySoon() }
        let kind = Self.me.kind
        task = Task { [weak self] in
            // Refused, or the question is still up: the system says neither, so it is tried again.
            while !Task.isCancelled {
                if let beacon = try? JoinBeacon(kind: kind) {
                    await withTaskCancellationHandler {
                        guard (try? await beacon.start()) != nil else { return }
                        for await connection in beacon.connections { self?.arrived(connection) }
                    } onCancel: { beacon.stop() }
                    beacon.stop()
                }
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }
    func stop() {
        if task != nil { ended = .now }
        task?.cancel(); task = nil
        let open = helpers
        helpers = []
        open.forEach { $0.session.close(); gone($0) }
    }
    deinit { task?.cancel() }

    /// Whether another one here goes by the same name, somewhere else.
    func hasTwin(_ one: Helper) -> Bool { helpers.contains { $0.device == one.device && $0.place != one.place } }

    private func arrived(_ connection: JoinConnection) {
        let session = JoinSession(role: .joiner, me: Self.me, app: "pictureshow", channel: connection)
        Task { [weak self] in
            // A phone types; it never shows a code to somebody who comes along.
            guard let (peer, way) = try? await session.greet(), way == .init(shows: .helper, by: .code) else { session.close(); return }
            let helper = Helper(device: peer, session: session, place: connection.place)
            self?.show(helper)
            connection.whenClosed { [weak self] in Task { @MainActor in self?.helpers.removeAll { $0 == helper }; self?.gone(helper) } }
        }
    }
    private func show(_ helper: Helper) {
        helpers.append(helper)
        if let place = cards.firstIndex(where: { $0.goneSince != nil && $0.helper.isAgain(helper) }) {
            cards[place].helper = helper; cards[place].goneSince = nil
        } else { withAnimation { cards.append(Card(helper: helper)) } }
    }
    private func gone(_ helper: Helper) {
        guard let place = cards.firstIndex(where: { $0.helper == helper && $0.goneSince == nil }) else { return }
        cards[place].goneSince = .now
        tidySoon()
    }
    private func tidySoon() {
        Task { [weak self] in
            try? await Task.sleep(for: Self.patience)
            guard let self, task != nil, began.duration(to: .now) >= Self.patience else { return }
            withAnimation { self.cards.removeAll { $0.goneSince.map { $0.duration(to: .now) >= Self.patience } ?? false } }
        }
    }
}

extension JoinDevice {
    var symbol: String {
        switch kind {
        case .phone: "iphone"
        case .tablet: "ipad"
        case .tv: "tv"
        case .computer: "laptopcomputer"
        }
    }
    /// Never empty, whatever the other side calls itself.
    var title: String {
        if !name.isEmpty { return name }
        switch kind { case .phone: return "Phone"; case .tablet: return "Tablet"; case .tv: return "TV"; case .computer: return "Computer" }
    }
    /// In a sentence on this device: "the other iPhone", when both are one.
    @MainActor var there: String { title == Joining.me.title ? "the other \(title)" : title }
}
