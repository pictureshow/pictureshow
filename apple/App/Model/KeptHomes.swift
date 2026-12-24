// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import CryptoKit
import Foundation
import PictureshowCore

/// HOME-31: the Home each signed-in viewer saw last, in one file a viewer, outside backups. Read and written off the main
/// thread. Whoever signs out, is removed or loses their server loses theirs.
actor KeptHomes {
    static let shared = KeptHomes(directory: standardDirectory)
    private let directory: URL
    private var written: [String: Data] = [:]
    private var owners: Set<String>?

    init(directory: URL) { self.directory = directory }

    /// Apple TV keeps nothing outside its caches; the system may clear those, and Home then opens as on a first launch.
    private static var standardDirectory: URL {
        #if os(tvOS)
        URL.cachesDirectory.appending(path: "home", directoryHint: .isDirectory)
        #else
        URL.applicationSupportDirectory.appending(path: "home", directoryHint: .isDirectory)
        #endif
    }

    func read(_ account: Account) -> KeptHome? {
        guard owners?.contains(account.key) != false, let data = try? Data(contentsOf: file(account.key)), data.count < 2_000_000 else { return nil }
        guard let home = KeptHome(data, for: account) else { return nil }
        written[account.key] = data
        return home
    }

    /// Nil: there is nothing to open on any more. A read that outlived its viewer's sign-in keeps nothing.
    func keep(_ home: KeptHome?, for account: Account) {
        guard owners?.contains(account.key) == true else { return }
        guard let data = home?.encoded(for: account) else { forget(account.key); return }
        guard written[account.key] != data else { return }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var folder = directory, values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? folder.setResourceValues(values)
        do {
            #if os(iOS)
            try data.write(to: file(account.key), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            #else
            try data.write(to: file(account.key), options: .atomic)
            #endif
            written[account.key] = data
        } catch { forget(account.key) }
    }

    /// Only these viewers may have one.
    func retain(_ keys: Set<String>) {
        guard keys != owners else { return }
        owners = keys
        written = written.filter { keys.contains($0.key) }
        let names = Set(keys.map { file($0).lastPathComponent })
        for old in (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? [] where !names.contains(old.lastPathComponent) {
            try? FileManager.default.removeItem(at: old)
        }
    }

    private func forget(_ key: String) {
        written[key] = nil
        try? FileManager.default.removeItem(at: file(key))
    }

    /// The key names a server and a user; the file name says neither.
    private func file(_ key: String) -> URL {
        directory.appending(path: SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined())
    }
}

extension AppModel {
    /// Follows every change of who is signed in.
    func followKeptHomes() {
        let owners = Set(snapshot.accounts.filter { !$0.signedOut }.map(\.key))
        // In order: a sign-out right after a sign-in must be the last word.
        let before = keptOwners
        keptOwners = Task { await before?.value; await keptHomes.retain(owners) }
    }

    func readKeptHome(_ account: Account) async -> KeptHome? {
        await keptOwners?.value
        return await keptHomes.read(account)
    }

    /// Keeps what Home shows now, in the order it shows it. Only a Home whose main reads all answered is one to open on.
    func keepHome(_ content: HomeContent, layout: HomePreferences, for account: Account) {
        guard player == nil, content.unavailable.isEmpty, content.pending.isEmpty else { return }
        let order = content.visibleRows(preferences: layout).flatMap { $0.id == "watching" ? ["resume", "nextup"] : [$0.id] }
        let shown = order.compactMap { id in content.rows.first { $0.id == id } }
        let libraries = content.rows.filter { row in row.library && !shown.contains { $0.id == row.id } }
        let kept = KeptHome(rows: shown + libraries, evidence: content.evidence, liveTV: liveTVOffered)
        Task { await keptOwners?.value; await keptHomes.keep(kept, for: account) }
    }
}
