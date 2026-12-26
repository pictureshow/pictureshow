// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import CryptoKit
import PictureshowCore
import SwiftUI

/// Settings → Account → Devices. The server's owner gets every device with Remove; everybody else their own signed-in ones and who can
/// remove one.
struct DevicesPage: View {
    let account: Account, client: JellyfinClient
    @State private var list: SignedInDevices?
    /// The rest of the list is still on its way.
    @State private var more = false
    @State private var failed = false
    @State private var problem: String?
    @State private var chosen: SignedInDevice?
    /// Gone at once, though a list that was asked for before still names them.
    @State private var removed: Set<String> = []

    var body: some View {
        SettingsPage(title: tr("Devices")) {
            if let problem { SettingsBlock { SettingsNote(problem, warning: true) } }
            if failed, list == nil {
                SettingsBlock {
                    SettingsNote(tr("The server didn't answer. Try again."), warning: true)
                    SettingsButton(tr("Try again")) { Task { await read() } }
                }
            }
            if let list {
                // This one first.
                SettingsBlock {
                    ForEach(list.devices.filter(isThis) + list.devices.filter { !isThis($0) && !removed.contains($0.id) }) { row($0, owner: list.owner) }
                    if more { ProgressView().frame(maxWidth: .infinity) }
                    // A server with many devices takes longer over the whole list than anybody waits.
                    if failed { SettingsNote(tr("Only recent devices are shown.")) }
                }
                SettingsBlock {
                    SettingsNote(tr("Not one of yours? Change your password. That signs your other devices out."))
                    if !list.owner { SettingsNote(tr("Whoever runs the server can remove a device.")) }
                }
            } else if !failed {
                SettingsBlock { ProgressView().frame(maxWidth: .infinity) }
            }
        }
        .task { await read() }
        .alert(tr("Remove {device}?", ["device": chosen?.called ?? ""]), isPresented: Binding(get: { chosen != nil }, set: { if !$0 { chosen = nil } }), presenting: chosen) { device in
            Button(tr("Remove"), role: .destructive) { Task { await remove(device) } }
            Button(tr("Cancel"), role: .cancel) {}
        } message: { _ in Text(tr("It's signed out right away. To get back in it needs a code or the password.")) }
    }

    private func isThis(_ device: SignedInDevice) -> Bool { device.id == account.deviceID }

    @ViewBuilder private func row(_ device: SignedInDevice, owner: Bool) -> some View {
        let note = [owner ? device.user : "", device.onlyDownloads ? tr("Downloads") : "", isThis(device) ? tr("This device") : device.day].filter { !$0.isEmpty }.joined(separator: " · ")
        #if os(tvOS)
        // A row that can't be removed still takes the focus, or the list wouldn't scroll.
        SettingsButton(device.called, note: note) { if owner, !isThis(device) { chosen = device } }
        #else
        HStack(spacing: 16) {
            Image(systemName: device.symbol).font(.title3).frame(width: 28).foregroundStyle(Theme.muted).accessibilityHidden(true)
            SettingsRowText(title: device.called, note: note).frame(maxWidth: .infinity, alignment: .leading)
            if owner, !isThis(device) {
                Button(tr("Remove"), role: .destructive) { chosen = device }
                    .buttonStyle(.borderless).accessibilityLabel(tr("Remove {device}", ["device": device.called]))
            }
        }
        #endif
    }

    private func read() async {
        failed = false
        // Shows less, not more, when the server won't say.
        let owner = await client.ownsServer(account: account) == true
        if owner {
            if list == nil { list = try? await client.signedInDevices(account: account, owner: true, lately: true) }
            more = list != nil
        }
        do { list = try await client.signedInDevices(account: account, owner: owner) } catch { failed = !Task.isCancelled }
        more = false
    }

    private func remove(_ device: SignedInDevice) async {
        do {
            try await client.removeDevice(account: account, device)
            problem = nil
            removed.insert(device.id)
        } catch { problem = tr("The server didn't remove it. Try again.") }
    }
}

extension SignedInDevice {
    var called: String { name.isEmpty ? tr("Unnamed device") : name }

    /// "Today", "Yesterday", or the day; with the year once it isn't this one. Nothing when the server gave no time.
    var day: String {
        guard let lastHere else { return "" }
        let calendar = Calendar.current
        // A server's clock may run ahead.
        if calendar.isDateInToday(lastHere) || lastHere > .now { return tr("Today") }
        if calendar.isDateInYesterday(lastHere) { return tr("Yesterday") }
        let day = Date.FormatStyle.dateTime.month(.wide).day()
        return lastHere.formatted((calendar.isDate(lastHere, equalTo: .now, toGranularity: .year) ? day : day.year()).locale(Words.locale))
    }

    /// Jellyfin keeps no kind, only names, so this is a guess that picks an icon and nothing else. The narrower first.
    var symbol: String {
        let both = "\(name) \(app)".lowercased()
        let kinds = [
            (#"browser|firefox|chrome\b|safari|\bedge\b|opera|jellyfin\sweb"#, "globe"),
            (#"ipad|tablet|galaxy\stab"#, "ipad"),
            ("iphone", "iphone"),
            (#"\btv\b|bravia|projector|roku|webos|tizen|shield|chromecast|fire\s?stick|androidtv|appletv"#, "tv"),
            (#"\bmac|windows|linux|desktop|server|(?<![a-z])pc(?![a-z])|media\splayer|kodi"#, "laptopcomputer")
        ]
        return kinds.first { both.range(of: $0.0, options: .regularExpression) != nil }?.1 ?? "iphone"
    }
}

#if os(iOS)
/// Which devices each viewer is known to be signed in on. Whose list it is says nothing to whoever reads these settings.
@MainActor final class KnownDevicesStore {
    static let shared = KnownDevicesStore()
    private let defaults = UserDefaults.standard
    private var looked: [String: Date] = [:]

    /// Once an hour is enough.
    func due(_ account: Account) -> Bool { looked[account.key].map { Date.now.timeIntervalSince($0) >= 3600 } ?? true }

    func wantsWhole(_ account: Account) -> Bool { read(account)?.wantsWhole(now: .now) ?? true }

    func news(_ list: SignedInDevices, of account: Account, whole: Bool) -> [SignedInDevice] {
        looked[account.key] = .now
        var (new, known) = KnownDevices.news(list, known: read(account), here: account.deviceID, user: account.username, now: .now, whole: whole)
        // The key this viewer's iPhones and iPads share (JOIN-07) is theirs. By its id: anybody can call a device "iCloud Keychain".
        KeptSignIns.shared.refresh()
        let shared = Set(KeptSignIns.shared.all.map(\.account.deviceID))
        new.filter { shared.contains($0.id) }.forEach { known.add($0.id) }
        new.removeAll { shared.contains($0.id) }
        write(known, account)
        return new
    }

    /// Which of `devices` still are to be asked about: one of them may have been let in here since they were looked up.
    func stillNew(_ devices: [SignedInDevice], _ account: Account) -> [SignedInDevice] {
        let ids = Set(read(account)?.ids ?? [])
        return devices.filter { !ids.contains($0.id) }
    }

    /// Somebody said yes to it here, or has seen it, so nobody is asked about it any more. By its id: two can have one name.
    func know(_ device: String, _ account: Account) {
        guard var known = read(account) else { return }
        known.add(device)
        write(known, account)
    }

    private func place(_ account: Account) -> String {
        "known-devices-" + SHA256.hash(data: Data("\(account.server.id)\n\(account.userId)".utf8)).prefix(8).map { String(format: "%02x", $0) }.joined()
    }
    private func read(_ account: Account) -> KnownDevices? { defaults.data(forKey: place(account)).flatMap { try? JSONDecoder().decode(KnownDevices.self, from: $0) } }
    private func write(_ known: KnownDevices, _ account: Account) { defaults.set(try? JSONEncoder().encode(known), forKey: place(account)) }
}

/// JOIN-10: says once that a new device is signed in as this viewer. Not on Apple TV: whoever sits there may be the guest.
struct NewDeviceQuestion: ViewModifier {
    @EnvironmentObject private var app: AppModel
    private let store = KnownDevicesStore.shared
    @Environment(\.scenePhase) private var phase
    @State private var waiting: [SignedInDevice] = []
    @State private var asking: Question?
    @State private var owner = false
    @State private var failed: Question?
    private struct Turn: Equatable { let account: String?, active: Bool }
    private struct Question { let device: SignedInDevice, account: Account }

    func body(content: Content) -> some View {
        content
            .task(id: Turn(account: app.account?.key, active: phase == .active)) { await watch() }
            .alert(tr("New device: {device}", ["device": asking?.device.called ?? ""]), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), presenting: asking) { asked in
                Button(owner ? tr("It's mine") : tr("OK"), role: .cancel) { answer(asked, remove: false) }
                if owner { Button(tr("Remove"), role: .destructive) { answer(asked, remove: true) } }
            } message: { asked in
                Text(owner ? tr("It signed in as {person}. If you don't know this device, remove it.", ["person": asked.account.username])
                    : tr("It signed in as {person}. If you don't know this device, tell whoever runs the server: they can remove it.", ["person": asked.account.username]))
            }
            .alert(tr("That didn't work"), isPresented: Binding(get: { failed != nil }, set: { if !$0 { askAgain() } })) { Button(tr("OK")) {} } message: { Text(tr("The server didn't remove it. Try again.")) }
    }

    /// It is still in, so the question comes back once the one saying so is gone.
    private func askAgain() {
        guard let back = failed else { return }
        failed = nil
        Task {
            try? await Task.sleep(for: .milliseconds(700))
            await noFilm()
            if asking == nil, back.account.key == app.account?.key { asking = back }
        }
    }

    private func noFilm() async {
        while app.shownPlayer != nil, !Task.isCancelled { try? await Task.sleep(for: .seconds(2)) }
    }

    private func watch() async {
        // It is about whoever was signed in when it came up.
        if let asking, asking.account.key != app.account?.key { self.asking = nil }
        guard phase == .active, let account = app.account, account.isSignedIn, let client = app.client else { return }
        waiting = []
        // Not in the first moment.
        try? await Task.sleep(for: .seconds(4))
        while !Task.isCancelled {
            if asking == nil, waiting.isEmpty, store.due(account) {
                if let owner = await client.ownsServer(account: account) {
                    let everybody = owner && store.wantsWhole(account) ? try? await client.signedInDevices(account: account, owner: true) : nil
                    // A server with many devices, or a slow one, may not get the whole list done in time.
                    var list = everybody
                    if list == nil { list = try? await client.signedInDevices(account: account, owner: owner, lately: true) }
                    if let list, !Task.isCancelled {
                        self.owner = owner
                        waiting = store.news(list, of: account, whole: everybody != nil)
                    }
                }
            }
            waiting = store.stillNew(waiting, account)
            if asking == nil, !waiting.isEmpty, app.shownPlayer == nil, Self.nothingInFront { asking = Question(device: waiting.removeFirst(), account: account) }
            try? await Task.sleep(for: .seconds(waiting.isEmpty ? 600 : 5))
        }
    }

    /// A question that comes up behind a sheet or another question is lost.
    private static var nothingInFront: Bool {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.allSatisfy { $0.rootViewController?.presentedViewController == nil }
    }

    private func answer(_ asked: Question, remove: Bool) {
        guard remove else { return store.know(asked.device.id, asked.account) }
        guard let client = app.client, app.account?.key == asked.account.key else { return }
        Task {
            do {
                try await client.removeDevice(account: asked.account, asked.device)
                store.know(asked.device.id, asked.account)
            } catch {
                await noFilm()
                if app.account?.key == asked.account.key { failed = asked }
            }
        }
    }
}
#endif
