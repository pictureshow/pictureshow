// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Explicit identities keep additions to partially covered suites visible.
struct SharedPorts {
    typealias Runner = (String, String, [String: Any], [String: Any]) async throws -> Any
    let run: Runner?
    let contracts: [String: String]

    init(run: Runner?, rows: String) {
        self.run = run
        contracts = Dictionary(uniqueKeysWithValues: rows.split(separator: "\n").map {
            let pair = $0.split(separator: "|", maxSplits: 1)
            return (String(pair[0]), String(pair[1]))
        })
    }

    static let groups = [viewerPorts, catalogPorts, playbackPorts, servicePorts, viewerSettingsPorts, playChoicePorts, joinPorts, whoAnswersPorts]
    static let suites = Set(groups.flatMap { $0.contracts.values.map { String($0.prefix { $0 != "/" }) } })
    static func runner(_ id: String) -> Runner? {
        groups.first { $0.contracts[id] != nil }?.run
    }
}
