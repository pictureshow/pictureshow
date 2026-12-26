// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// PLAY-02: files the system's player turned down here and the server's conversion played, so their next start doesn't begin
/// with a try that fails. A changed file, an update of the app or of the system, and the viewer's "Try again" ask anew.
enum RefusedFiles {
    private static let key = "player.refused-files.v1"
    private static var stamp: String { AppInfo.build + "|" + ProcessInfo.processInfo.operatingSystemVersionString }

    static func name(_ server: Server, _ source: MediaSource?) -> String? {
        source?.id.map { [server.serverId, $0, source?.eTag ?? ""].joined(separator: "|") }
    }
    static func has(_ name: String?, in defaults: UserDefaults = .standard) -> Bool { name.map(read(defaults).contains) ?? false }
    static func add(_ name: String, in defaults: UserDefaults = .standard) { write(read(defaults).filter { $0 != name } + [name], defaults) }
    static func forget(_ name: String?, in defaults: UserDefaults = .standard) { write(read(defaults).filter { $0 != name }, defaults) }

    private static func read(_ defaults: UserDefaults) -> [String] {
        let kept = defaults.stringArray(forKey: key) ?? []
        return kept.first == stamp ? Array(kept.dropFirst()) : []
    }
    private static func write(_ names: [String], _ defaults: UserDefaults) { defaults.set([stamp] + names.suffix(200), forKey: key) }
}
