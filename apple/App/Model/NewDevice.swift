// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import PictureshowCore
import SwiftUI

/// JOIN-02 to JOIN-06, an Apple TV nobody is signed in on: a code and a QR for whoever is signed in nearby. Several may try; the
/// first right one is let through, and nobody else meanwhile.
@MainActor final class NewDevice: ObservableObject {
    enum Step: Equatable { case waiting, signingIn, ended(String) }
    enum Arrival { case signedIn(Account, SignInHeaders?), password(Server, user: String, SignInHeaders?) }
    /// Six digits; nil after too many wrong tries.
    @Published private(set) var digits: String?
    /// What the QR says; nil until somebody could come in with it, so also away from home.
    @Published private(set) var ticket: String?
    @Published private(set) var step: Step = .waiting
    /// Who is in goes on from here, once.
    var arrived: (Arrival) -> Void = { _ in }

    private let code = JoinScreen(.code), qr = JoinScreen(.qr)
    private var task: Task<Void, Never>?
    private var port: UInt16?
    /// One is in: from the right code until its sign-in is over, and for good once that worked.
    private var taken = false

    /// The page came up.
    func start() {
        guard task == nil else { return }
        code.openedByPerson(); code.discard(); qr.discard(); taken = false; step = .waiting
        task = Task { [weak self] in
            while !Task.isCancelled {
                if let beacon = try? JoinBeacon(kind: .tv) {
                    await withTaskCancellationHandler {
                        guard let port = try? await beacon.start() else { return }
                        let fresh = Task { [weak self] in while !Task.isCancelled { self?.refresh(port); try? await Task.sleep(for: .seconds(5)) } }
                        for await connection in beacon.connections { Task { [weak self] in await self?.meet(connection, port) } }
                        fresh.cancel()
                    } onCancel: { beacon.stop() }
                    beacon.stop()
                }
                self?.digits = nil; self?.ticket = nil
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }
    func stop() { task?.cancel(); task = nil; digits = nil; ticket = nil }
    deinit { task?.cancel() }

    /// Somebody at this screen asked for one, after too many wrong tries.
    func newCode() {
        code.openedByPerson()
        if let port { refresh(port) }
    }

    /// The same digits and the same QR until one is used up or too old.
    private func refresh(_ port: UInt16) {
        guard task?.isCancelled == false else { return }
        self.port = port
        let at = JoinHome.addresses()
        ticket = at.isEmpty || taken ? nil : qr.show().map { JoinTicket(kind: .tv, port: port, addresses: at, secret: $0).text }
        digits = ticket == nil ? nil : code.show()?.digits
    }

    private func meet(_ connection: JoinConnection, _ port: UInt16) async {
        let session = JoinSession(role: .joiner, me: Joining.me, app: "pictureshow", channel: connection)
        defer { session.close(); refresh(port) }
        // A television never types.
        guard let (_, way) = try? await session.greet(), way.shows == .joiner else { return }
        let screen = way.by == .qr ? qr : code
        guard (try? await session.show(screen, wanted: { await MainActor.run { [weak self] in
            guard let self, !taken else { return nil }
            let secret = screen.show(); refresh(port); return secret
        } })) != nil else { return }
        // Whoever read or photographed the other one doesn't come in after this device was let in.
        guard !taken else { return }
        taken = true
        code.discard(); qr.discard()
        step = .signingIn
        let own = DeviceIdentity.make()
        do {
            switch try await session.signIn(as: DeviceIdentity.called, client: { await AppModel.makeClient(deviceID: own, pending: $0) }) {
            case .signedIn(let account, let headers): arrived(.signedIn(account, headers))
            case .password(let server, let user, let headers): step = .waiting; arrived(.password(server, user: user, headers))
            }
        } catch { taken = false; step = .ended(Self.words(error)) }
    }
    private static func words(_ error: Error) -> String {
        switch error {
        case JoinSession.Failure.refused: tr("Your phone didn't let this Apple TV in.")
        case JoinSession.ServerFailure.notReached: tr("This Apple TV can't reach your server. Check that both are on the same network.")
        case JoinSession.ServerFailure.approvedSomethingElse, JoinSession.ServerFailure.wrongPerson: tr("Something else was let in, not this Apple TV. Look at the devices on your server.")
        case is ClientError: error.localizedDescription
        default: tr("The connection to your phone broke off. Try again.")
        }
    }
}

/// The right half of the Apple TV's first page. Nothing until a phone could come in with it, and nothing the remote stops on but a new code after too many
/// wrong tries.
struct NewDeviceCode: View {
    @ObservedObject var device: NewDevice

    var body: some View {
        if device.step == .signingIn {
            VStack(alignment: .leading, spacing: 24) {
                SectionHeader(title: tr("Continue on your other device"))
                Text(tr("It asks whether to let this Apple TV in.")).look(.body).foregroundStyle(Theme.muted)
                ProgressView()
            }
        } else if let ticket = device.ticket {
            VStack(alignment: .leading, spacing: 24) {
                VStack(alignment: .leading, spacing: 8) {
                    SectionHeader(title: tr("Already have Pictureshow on another device?")).fixedSize(horizontal: false, vertical: true)
                    if case .ended(let words) = device.step {
                        Text(words).look(.body)
                    } else {
                        Text(tr("Open Settings → Account → Add a device there. Scan this, or type the number.")).look(.body).foregroundStyle(Theme.muted)
                    }
                }
                if let picture = QRPicture.make(ticket) {
                    Image(uiImage: picture).interpolation(.none).resizable().frame(width: 320, height: 320).padding(20)
                        .background(.white, in: RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous))
                        .accessibilityLabel(tr("QR code for Pictureshow on your other device"))
                }
                if let digits = device.digits {
                    Text("\(digits.prefix(3)) \(digits.suffix(3))").font(.system(size: 96, weight: .semibold)).monospacedDigit().foregroundStyle(Theme.text)
                        .accessibilityLabel(tr("Code {code}", ["code": digits.map(String.init).joined(separator: " ")]))
                } else {
                    Button(tr("Show a code")) { device.newCode() }
                }
            }
        }
    }
}
#endif
