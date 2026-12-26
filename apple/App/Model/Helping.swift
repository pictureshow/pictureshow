// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// JOIN-02: this device is signed in and lets others in while its page is open: it scans or takes the code a new television or
/// computer shows, and shows one itself to a new phone or tablet.
@MainActor final class Helping: ObservableObject {
    struct NewDevice: Identifiable, Equatable {
        let id: String, device: JoinDevice, session: JoinSession
        static func == (a: NewDevice, b: NewDevice) -> Bool { a.id == b.id && a.session === b.session }
    }
    enum Step: Equatable {
        case looking
        /// A new phone wants the code on this screen.
        case showing(JoinDevice, code: String)
        /// The code on the new screen is typed here.
        case typing(NewDevice, again: Bool)
        case asking(String, JoinKind)
        case working
        case done(String)
        case failed(String)
    }
    @Published private(set) var found: [NewDevice] = []
    @Published private(set) var step: Step = .looking
    /// The viewer said no to the local network.
    @Published private(set) var refused = false
    /// After the yes: nothing on this device stops it any more, and how it ended is always said.
    @Published private(set) var handingOver = false
    /// How it ended, when the page is gone by then.
    var tell: (String) -> Void = { _ in }

    private let account: Account, client: JellyfinClient, headers: [CustomHeader]
    private let screen = JoinScreen(.code)
    private var search: Task<Void, Never>?, meetings: [String: Task<Void, Never>] = [:], work: Task<Void, Never>?
    /// The one being let in; nobody else gets a turn until that is over.
    private var current: JoinSession?, answer: CheckedContinuation<Bool, Never>?
    /// Whose code is on this screen; the next one waits until it's gone, also when both call themselves iPhone.
    private var shown: JoinSession?
    private var name = "", background = UIBackgroundTaskIdentifier.invalid
    /// Phones that were sent away, by their address, until the page is opened again.
    private var sentAway: Set<String> = [], shownPlace: String?
    /// Headers go only to an https address.
    var givesHeaders: Bool { !headers.isEmpty && ServerHeaders.secureOrigin(account.server.url.absoluteString) != nil }

    init(account: Account, client: JellyfinClient, headers: [CustomHeader]) { self.account = account; self.client = client; self.headers = headers }

    // MARK: Looking

    func start() {
        guard search == nil else { return }
        screen.openedByPerson(); sentAway = []
        search = Task { [weak self] in
            while !Task.isCancelled {
                let finder = JoinFinder()
                await withTaskCancellationHandler {
                    for await state in finder.states {
                        guard let self else { return }
                        switch state {
                        case .refused: self.refused = true
                        case .found(let all): self.refused = false; self.see(all)
                        }
                    }
                } onCancel: { finder.stop() }
                finder.stop()
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }
    func stop() {
        search?.cancel(); search = nil
        meetings.values.forEach { $0.cancel() }; meetings = [:]
        found = []
        // How it ended stays on the page.
        switch step { case .done, .failed: return; default: back() }
    }
    private func see(_ all: Set<JoinFinder.Found>) {
        for (id, meeting) in meetings where !all.contains(where: { $0.id == id }) { meeting.cancel(); meetings[id] = nil }
        for one in all where meetings[one.id] == nil {
            guard let way = JoinSession.Way.code(helper: Joining.me.kind, joiner: one.kind) else { continue }
            meetings[one.id] = Task { [weak self] in
                // Its first page is still open: a broken connection is made again.
                while !Task.isCancelled { await self?.meet(one, way); try? await Task.sleep(for: .seconds(2)) }
            }
        }
    }
    private func meet(_ one: JoinFinder.Found, _ way: JoinSession.Way) async {
        guard let connection = try? await JoinConnection.open(one.endpoint) else { return }
        let session = JoinSession(role: .helper, me: Joining.me, app: "pictureshow", channel: connection), place = connection.place ?? one.id
        defer { session.close() }
        guard !sentAway.contains(place), let device = try? await session.meet() else { return }
        if way.shows == .helper { return await show(to: device, session, way, at: place) }
        // It shows a code or a QR; the viewer picks it when it's theirs.
        let new = NewDevice(id: one.id, device: device, session: session)
        withAnimation { found.append(new) }
        await withTaskCancellationHandler { await withCheckedContinuation { gone in connection.whenClosed { gone.resume() } } } onCancel: {
            Task { @MainActor [weak self] in if self?.current !== session { session.close() } }
        }
        withAnimation { found.removeAll { $0 == new } }
    }

    // MARK: This screen shows the code

    private func show(to device: JoinDevice, _ session: JoinSession, _ way: JoinSession.Way, at place: String) async {
        defer { if shown === session { shown = nil } }
        do {
            try await session.answer(way)
            try await session.show(screen) { await self.bringUp(for: device, session, at: place) }
        } catch {
            if shown === session, case .showing = step { step = .looking }
            return
        }
        // Its code was still on this screen.
        guard current == nil, shown === session, case .showing = step else { return }
        current = session; step = .working
        // Whoever reads the code off this screen types it. That alone lets nobody in.
        let asked = Task { do { try await proven(session, device.kind) } catch { fail(error, session) } }
        work = asked
        await asked.value
    }
    /// The phone whose code or question is on this screen isn't wanted.
    func sendAway() {
        guard !handingOver else { return }
        if let shownPlace { sentAway.insert(shownPlace) }
        screen.discard()
        shown?.close(); shown = nil; shownPlace = nil
        back()
    }
    private func bringUp(for device: JoinDevice, _ session: JoinSession, at place: String) -> JoinSecret? {
        guard current == nil, search != nil, !sentAway.contains(place), shown == nil || shown === session else { return nil }
        switch step { case .looking, .showing: break; default: return nil }
        guard let secret = screen.show(), let digits = secret.digits else { return nil }
        shown = session; shownPlace = place; step = .showing(device, code: digits)
        return secret
    }

    // MARK: The new screen shows it

    func scan(_ ticket: JoinTicket) {
        guard current == nil, step == .looking else { return }
        step = .working
        work = Task {
            var connection: JoinConnection?
            for address in ticket.addresses + ticket.addresses where connection == nil { connection = try? await JoinConnection.open(address: address, port: ticket.port) }
            guard !Task.isCancelled else { connection?.close(); return }
            guard let connection else { step = .failed(tr("Couldn't reach it. Check that both are on the same Wi-Fi.")); return }
            let session = JoinSession(role: .helper, me: Joining.me, app: "pictureshow", channel: connection)
            current = session
            do {
                let device = try await session.meet()
                try await session.answer(.init(shows: .joiner, by: .qr))
                // A scanned code has one try, so a used one ends as too many.
                do {
                    guard try await session.askForCode(), try await session.enter(ticket.secret) == .proven else { throw JoinSession.Failure.refused }
                } catch JoinSession.Failure.tooManyTries { throw JoinSession.Failure.refused }
                try await proven(session, device.kind)
            } catch { fail(error, session) }
        }
    }
    /// One of ours, but not one this version can read.
    func unreadable() {
        guard current == nil, step == .looking else { return }
        step = .failed(tr("That code can't be read here. Update Pictureshow on both devices, then scan it again."))
    }
    func pick(_ new: NewDevice) {
        guard current == nil, step == .looking else { return }
        current = new.session; step = .working
        work = Task {
            do {
                try await new.session.answer(.init(shows: .joiner, by: .code))
                try await type(new, again: false)
            } catch { fail(error, new.session) }
        }
    }
    private func type(_ new: NewDevice, again: Bool) async throws {
        guard try await new.session.askForCode() else {
            current?.close(); current = nil
            step = .failed(tr("{device} isn't showing a code any more. Close Pictureshow there and open it again.", ["device": new.device.title]))
            return
        }
        step = .typing(new, again: again)
    }
    func enter(_ secret: JoinSecret) {
        guard case .typing(let new, _) = step else { return }
        step = .working
        work = Task {
            do {
                if try await new.session.enter(secret) == .proven { try await proven(new.session, new.device.kind) } else { try await type(new, again: true) }
            } catch { fail(error, new.session) }
        }
    }
    /// The code was right. Now the person here is asked, whichever way it came, and only their yes hands anything over.
    private func proven(_ session: JoinSession, _ kind: JoinKind) async throws {
        let outcome: JoinSession.Outcome?
        do {
            outcome = try await session.letIn(account, client: client, headers: headers) { asked in
                await self.agreed(to: asked, kind, session)
            }
        } catch JoinSession.Failure.refused where handingOver {
            // The code was right; it was the server that said no.
            return end(session, .failed(tr("Your server didn't let it in.")))
        }
        guard let outcome else {
            guard current === session else { return }
            if shown === session { sendAway() } else { back() }
            return
        }
        #if os(iOS)
        if let newcomer = await session.newcomer { KnownDevicesStore.shared.know(newcomer, account) }
        #endif
        end(session, words(outcome))
    }
    private func agreed(to name: String, _ kind: JoinKind, _ session: JoinSession) async -> Bool {
        guard current === session, !Task.isCancelled else { return false }
        self.name = name.isEmpty ? tr("The new device") : name
        step = .asking(self.name, kind)
        guard await withCheckedContinuation({ answer = $0 }), current === session else { return false }
        step = .working; handingOver = true
        // Somebody may leave the app right after the yes.
        background = UIApplication.shared.beginBackgroundTask { [weak self] in self?.rest() }
        return true
    }
    func say(_ yes: Bool) { answer?.resume(returning: yes); answer = nil }

    // MARK: How it ended

    /// Ends whatever is going on and looks again. What has been agreed to goes on.
    func back() {
        guard !handingOver else { return }
        work?.cancel(); work = nil
        current?.close(); current = nil
        say(false)
        step = .looking
    }
    private func end(_ session: JoinSession, _ how: Step) {
        session.close()
        guard current === session else { return }
        current = nil; handingOver = false; rest()
        if search == nil {
            // Nobody sees the page now.
            if case .done(let text) = how { tell(text) } else if case .failed(let text) = how { tell(text) }
            step = .looking
        } else { step = how }
    }
    private func rest() {
        if background != .invalid { UIApplication.shared.endBackgroundTask(background); background = .invalid }
    }
    private func words(_ outcome: JoinSession.Outcome) -> Step {
        switch outcome {
        case .signedIn: .done(tr("{device} is in as {user}.", ["device": name, "user": account.username]))
        case .askedForPassword: .done(tr("{device} has the address. It asks for {user}'s password.", ["device": name, "user": account.username]))
        case .notReached: .failed(tr("{device} couldn't reach your server. Connect it to the same Wi-Fi as your server, then try again.", ["device": name]))
        case .noAnswer: .failed(tr("{device} was approved but didn't answer. Check that it's in.", ["device": name]))
        case .somethingElseMayBeIn: .failed(tr("{device} isn't in, but something was approved. Look at the devices on your server.", ["device": name]))
        }
    }
    private func fail(_ error: Error, _ session: JoinSession) {
        guard current === session else { return }
        let text = switch error as? JoinSession.Failure {
        case .tooManyTries: tr("That wasn't the code. Check that you picked the right screen.")
        case .refused: tr("That code isn't valid any more. Use the one on the screen now.")
        default: tr("The connection broke off. Try again.")
        }
        end(session, .failed(text))
    }
}
