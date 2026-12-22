// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import XCTest
@testable import PictureshowCore

enum ServicePorts {
    typealias Object = [String: Any]

    static func run(_ suite: String, _ op: String, _ vector: Object, _ document: Object) async throws -> Any {
        let i = try XCTUnwrap(vector["input"] as? Object)
        func text(_ key: String) throws -> String { try XCTUnwrap(i[key] as? String) }
        func decode<T: Decodable>(_ type: T.Type, _ key: String) throws -> T {
            try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: try XCTUnwrap(i[key])))
        }
        func encode(_ headers: [CustomHeader]) -> [[String: String]] {
            headers.map { ["name": $0.name, "value": $0.value] }
        }
        switch op {
        case "quick-connect-approval-url":
            return try QuickConnectApproval.approvalURL(serverURL: text("serverUrl"), code: text("code")) as Any? ?? NSNull()
        case "validate":
            switch try CustomHeader.validate(name: text("name"), value: text("value"), existingCount: i["existingCount"] as? Int ?? 0,
                                             replacingExisting: i["replacingExisting"] as? Bool ?? false) {
            case .success(let h): return ["valid": true, "name": h.name, "value": h.value] as Object
            case .failure(let e): return ["valid": false, "error": e.rawValue] as Object
            }
        case "origin": return try ServerHeaders.origin(text("url")) as Any? ?? NSNull()
        case "sign-in-origin": return try ServerHeaders.signInMatches(origin: text("origin"), serverURL: text("serverUrl"))
        case "pending-origins": return try ServerHeaders.pendingOrigins(text("address"), fromDiscovery: i["fromDiscovery"] as? Bool ?? false)
        case "retain-origins":
            let servers = try XCTUnwrap(i["rememberedServers"] as? [Object])
            return try ServerHeaders.retainedOrigins(decode([String].self, "savedOrigins"),
                                                     serverURLs: servers.map { try XCTUnwrap($0["url"] as? String) })
        case "sanitize-saved":
            let sanitized = try ServerHeaders.sanitized(decode([CustomHeader].self, "stored"))
            return ["sendable": encode(sanitized.sendable), "droppedAny": sanitized.droppedAny] as Object
        case "for-request":
            return try encode(ServerHeaders.forRequest(text("requestUrl"), byOrigin: decode([String: [CustomHeader]].self, "headersByOrigin")))
        default: throw NSError(domain: "Unknown service operation \(suite)/\(op)", code: 1)
        }
    }
}
