// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import LocalAuthentication
import PictureshowCore
import SwiftUI

/// JOIN-07: the viewer's own next iPhone or iPad goes in with "Continue as Sam". A second key, made only for this and used only to
/// approve a new device's own request, lies in their iCloud Keychain, which Apple encrypts end to end. This device's key never goes there.
@MainActor final class KeptSignIns: ObservableObject {
    struct Kept: Codable, Identifiable, Equatable {
        /// Its key is the second one, with a device id of its own.
        var account: Account
        var headers: [CustomHeader]
        var id: String { account.key }
    }
    enum Failure: LocalizedError {
        case off, ended, noPasscode
        var errorDescription: String? {
            switch self {
            case .off: tr("This server has sign-in codes (Quick Connect) turned off, so other devices can't be let in this way.")
            // For translators: {device} is a product name such as iPhone or iPad.
            case .noPasscode: tr("This {device} needs a passcode for that. Sign in another way.", ["device": UIDevice.current.model])
            case .ended: tr("This sign-in has ended. Sign in another way.")
            }
        }
    }
    /// One for every page: what one forgets, the others no longer show.
    static let shared = KeptSignIns()
    @Published private(set) var all: [Kept] = KeptSignIns.read()
    private static let service = "app.pictureshow.join", asked = "join.keep-asked.v1|"

    func refresh() { all = Self.read() }
    func has(_ account: Account) -> Bool { all.contains { $0.id == account.key } }

    /// Asked once for each viewer, after a sign-in; Settings has the switch.
    static func wasAsked(_ account: Account) -> Bool { UserDefaults.standard.bool(forKey: asked + account.key) }
    static func markAsked(_ account: Account) { UserDefaults.standard.set(true, forKey: asked + account.key) }

    func keep(_ account: Account, client: JellyfinClient, headers: [CustomHeader]) async throws {
        guard try await client.quickConnectEnabled(server: account.server) else { throw Failure.off }
        // Not shown: Apple feature name sent to the server as the device name.
        let second = JellyfinClient(deviceID: DeviceIdentity.make(), supportsHEVC: false, deviceName: "iCloud Keychain", version: AppInfo.version, headers: HeaderStore.read())
        let kept = Kept(account: try await Self.approved(by: account, client, for: second), headers: headers)
        let item: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: Self.service, kSecAttrAccount as String: kept.id,
                                   kSecAttrSynchronizable as String: true, kSecAttrLabel as String: "Pictureshow", kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlocked,
                                   kSecValueData as String: try JSONEncoder().encode(kept)]
        Self.delete(kept.id)
        let status = SecItemAdd(item as CFDictionary, nil)
        guard status == errSecSuccess else { try? await second.logout(account: kept.account); throw AccountStoreError.keychain(status) }
        refresh()
    }
    /// Ends the key on the server and takes it out of the keychain, on every device.
    func forget(_ id: String) async {
        guard let kept = all.first(where: { $0.id == id }) else { return }
        Self.delete(id); refresh()
        try? await Self.client(kept).logout(account: kept.account)
    }

    /// After Face ID or the passcode: this device's own key. Nil when the viewer changed their mind.
    func open(_ kept: Kept) async throws -> (Account, SignInHeaders?)? {
        let lock = LAContext()
        guard lock.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { throw Failure.noPasscode }
        guard (try? await lock.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: tr("Sign in as {user}.", ["user": kept.account.username]))) == true else { return nil }
        let headers = Self.headers(kept), own = AppModel.makeClient(deviceID: DeviceIdentity.make(), pending: headers)
        do { return (try await Self.approved(by: kept.account, Self.client(kept), for: own), headers) } catch ClientError.invalidCredentials {
            Self.delete(kept.id); refresh()
            throw Failure.ended
        }
    }

    /// `account` approves the request `own` makes, and `own` gets a key for itself.
    private static func approved(by account: Account, _ client: JellyfinClient, for own: JellyfinClient) async throws -> Account {
        let asked = try await own.initiateQuickConnect(server: account.server)
        try await client.authorizeQuickConnect(account: account, code: asked.code)
        let new = try await own.authenticateQuickConnect(server: account.server, secret: asked.secret)
        guard new.userId == account.userId else { try? await own.logout(account: new); throw Failure.ended }
        return new
    }
    private static func headers(_ kept: Kept) -> SignInHeaders? {
        ServerHeaders.secureOrigin(kept.account.server.url.absoluteString).flatMap { SignInHeaders(origin: $0, headers: kept.headers) }
    }
    private static func client(_ kept: Kept) -> JellyfinClient { AppModel.makeClient(deviceID: kept.account.deviceID, pending: headers(kept)) }

    private static func read() -> [Kept] {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrSynchronizable as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitAll, kSecReturnAttributes as String: true, kSecReturnData as String: true]
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let items = found as? [[String: Any]] else { return [] }
        return items.compactMap { ($0[kSecValueData as String] as? Data).flatMap { try? JSONDecoder().decode(Kept.self, from: $0) } }.sorted { $0.account.username < $1.account.username }
    }
    private static func delete(_ id: String) {
        SecItemDelete([kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: id, kSecAttrSynchronizable as String: true] as CFDictionary)
    }
}

/// Once after a sign-in: whether this viewer's other iPhones and iPads may go on as them.
struct KeepSignInQuestion: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var kept: KeptSignIns
    @State private var asking: Account?
    @State private var problem: String?

    func body(content: Content) -> some View {
        content
            .task(id: app.account?.key) {
                kept.refresh()
                guard let account = app.account, account.isSignedIn, !kept.has(account), !KeptSignIns.wasAsked(account), !app.hasPin(account) else { return }
                // Not in the first moment, and not over a film.
                try? await Task.sleep(for: .seconds(2))
                guard !Task.isCancelled, app.shownPlayer == nil, app.account?.key == account.key, (try? await app.client?.quickConnectEnabled(server: account.server)) == true else { return }
                asking = account
            }
            .alert(tr("Sign in as {user} on your other iPhones and iPads too?", ["user": asking?.username ?? ""]), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), presenting: asking) { account in
                Button(tr("Yes")) { KeptSignIns.markAsked(account); Task { problem = await app.keep(account, in: kept) } }
                Button(tr("Not now"), role: .cancel) { KeptSignIns.markAsked(account) }
            } message: { _ in Text(tr("No password needed: your iCloud Keychain keeps this sign-in, and Face ID or your passcode opens it. You can turn it off in Settings.")) }
            .alert(tr("That didn't work"), isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) { Button(tr("OK")) {} } message: { Text(problem ?? "") }
    }
}

extension AppModel {
    func hasPin(_ account: Account) -> Bool { pins.hasPin(account.key) }
    /// Nil when it's kept, else what went wrong.
    func keep(_ account: Account, in kept: KeptSignIns) async -> String? {
        do {
            try await kept.keep(account, client: client(for: account), headers: ServerHeaders.forRequest(account.server.url.absoluteString, byOrigin: HeaderStore.read()))
            return nil
        } catch { return error.localizedDescription }
    }
}
#endif
