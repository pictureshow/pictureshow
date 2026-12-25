// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct CustomHeader: Codable, Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let name, value: String
    // Not shown: for logs.
    public var description: String { "CustomHeader(name=\(name), value=<redacted>)" }
    public var debugDescription: String { description }

    public enum ValidationError: String, LocalizedError {
        case emptyName = "EMPTY_NAME", invalidName = "INVALID_NAME", reserved = "RESERVED_NAME"
        case emptyValue = "EMPTY_VALUE", invalidValue = "INVALID_VALUE", tooMany = "TOO_MANY"

        public var errorDescription: String? {
            switch self {
            case .emptyName: return tr("Enter a header name.")
            case .invalidName: return tr("Header names can only use letters, numbers and standard symbols (no spaces).")
            case .reserved: return tr("That header is managed by Pictureshow.")
            case .emptyValue: return tr("Enter a header value.")
            case .invalidValue:
                return tr("Header values can only use plain letters, numbers and symbols (no accents, smart quotes, non-breaking spaces or line breaks).")
            case .tooMany:
                return trn(16, "You can save up to {n} custom headers per server.", "You can save up to {n} custom headers per server.")
            }
        }
    }

    private static let reserved: Set<String> = [
        "authorization", "x-emby-authorization", "x-emby-token", "x-mediabrowser-token", "host",
        "content-length", "transfer-encoding", "connection", "upgrade", "sec-websocket-key",
        "sec-websocket-version", "sec-websocket-extensions", "sec-websocket-accept", "range", "if-range"
    ]

    private var token: Bool {
        !name.isEmpty && name.utf8.allSatisfy {
            (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0)
                || "!#$%&'*+-.^_`|~".utf8.contains($0)
        }
    }
    private var plain: Bool { value.utf8.allSatisfy { $0 == 9 || (32...126).contains($0) } }
    public var sendable: Bool { token && !Self.reserved.contains(name.lowercased()) && plain }

    public static func validate(name: String, value: String, existingCount: Int = 0,
                                replacingExisting: Bool = false) -> Result<Self, ValidationError> {
        let h = Self(name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                     value: value.trimmingCharacters(in: .whitespacesAndNewlines))
        guard !h.name.isEmpty else { return .failure(.emptyName) }
        guard h.name.utf16.count <= 128, h.token else { return .failure(.invalidName) }
        guard !reserved.contains(h.name.lowercased()) else { return .failure(.reserved) }
        guard !h.value.isEmpty else { return .failure(.emptyValue) }
        guard h.value.utf16.count <= 4096, h.plain else { return .failure(.invalidValue) }
        guard replacingExisting || existingCount < 16 else { return .failure(.tooMany) }
        return .success(h)
    }

    public func merged(into existing: [Self]) -> [Self] {
        guard let index = existing.firstIndex(where: { $0.name.lowercased() == name.lowercased() }) else { return existing + [self] }
        var result = existing
        result[index] = self
        return result
    }
}

public enum ServerHeaders {
    private static func canonicalIPv6(_ literal: String) -> String? {
        // Darwin accepts zero-padded IPv4 octets in IPv6 tails. Such literals are
        // ambiguous across clients and must never identify a credential origin.
        if literal.contains(".") {
            guard let tail = literal.split(separator: ":").last else { return nil }
            let octets = tail.split(separator: ".", omittingEmptySubsequences: false)
            guard octets.count == 4, octets.allSatisfy({ UInt8($0) != nil && ($0.count == 1 || $0.first != "0") }) else { return nil }
        }
        var addr = in6_addr()
        guard literal.contains(":"), literal.utf8.count <= 45,
              literal.allSatisfy({ $0.isHexDigit || $0 == ":" || $0 == "." }),
              inet_pton(AF_INET6, literal, &addr) == 1 else { return nil }
        let bytes = withUnsafeBytes(of: addr) { Array($0) }
        if bytes.prefix(10).allSatisfy({ $0 == 0 }), bytes[10] == 255, bytes[11] == 255 {
            return bytes.suffix(4).map(String.init).joined(separator: ".")
        }
        let words = stride(from: 0, to: 16, by: 2).map { Int(bytes[$0]) * 256 + Int(bytes[$0 + 1]) }
        var best = 0..<0, i = 0
        while i < words.count {
            guard words[i] == 0 else { i += 1; continue }
            let start = i
            while i < words.count && words[i] == 0 { i += 1 }
            if i - start > best.count { best = start..<i }
        }
        let hex = words.map { String($0, radix: 16) }
        guard best.count >= 2 else { return "[" + hex.joined(separator: ":") + "]" }
        return "[" + hex[..<best.lowerBound].joined(separator: ":") + "::" + hex[best.upperBound...].joined(separator: ":") + "]"
    }

    public static func origin(_ url: String) -> String? {
        let text = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let sep = text.range(of: "://") else { return nil }
        let scheme: String
        switch text[..<sep.lowerBound].lowercased() {
        case "https", "wss": scheme = "https"
        case "http", "ws": scheme = "http"
        default: return nil
        }
        let authority = text[sep.upperBound...].prefix { !"/?#".contains($0) }
        let raw = authority.suffix(from: authority.lastIndex(of: "@").map { authority.index(after: $0) } ?? authority.startIndex)
        let host: String
        let tail: Substring
        if raw.first == "[" {
            guard let end = raw.firstIndex(of: "]"), let canonical = canonicalIPv6(String(raw[..<end].dropFirst())) else { return nil }
            host = canonical
            tail = raw[raw.index(after: end)...]
        } else {
            let name = raw.prefix { $0 != ":" }
            guard !name.isEmpty, !name.contains(where: { $0.isWhitespace || "%[]\\".contains($0) }),
                  let ascii = URL(string: "https://" + name)?.host?.lowercased(), !ascii.isEmpty,
                  ascii.utf8.allSatisfy({ (33...126).contains($0) && !"#%/:?@[\\]".utf8.contains($0) }),
                  ascii.components(separatedBy: ".").dropLast().allSatisfy({ (1...63).contains($0.count) }),
                  (ascii.components(separatedBy: ".").last?.count ?? 0) <= 63 else { return nil }
            host = ascii
            tail = raw.dropFirst(name.count)
        }
        let base = scheme + "://" + host
        if tail.isEmpty { return base }
        guard tail.first == ":", let port = Int(tail.dropFirst()), (1...65535).contains(port) else { return nil }
        return port == (scheme == "https" ? 443 : 80) ? base : base + ":\(port)"
    }

    public static func secureOrigin(_ url: String) -> String? {
        guard let key = origin(url), key.hasPrefix("https://") else { return nil }
        return key
    }

    public static func pendingOrigins(_ address: String, fromDiscovery: Bool = false) -> [String] {
        guard !fromDiscovery else { return [] }
        let typed = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let secure = typed.contains("://") ? typed : "https://" + typed
        guard secureOrigin(secure) != nil, let candidates = try? ServerURLs.candidates(secure) else { return [] }
        let keys = candidates.compactMap { secureOrigin($0.absoluteString) }
        return keys.count == candidates.count ? keys : []
    }

    public static func signInMatches(origin: String, serverURL: String) -> Bool { origin == secureOrigin(serverURL) }

    public static func sanitized(_ stored: [CustomHeader]) -> (sendable: [CustomHeader], droppedAny: Bool) {
        let filtered = stored.filter(\.sendable)
        return (filtered, filtered.count < stored.count)
    }

    public static func forRequest(_ url: String, byOrigin: [String: [CustomHeader]]) -> [CustomHeader] {
        guard let key = secureOrigin(url) else { return [] }
        return sanitized(byOrigin[key] ?? []).sendable
    }

    /// The same rule for whatever fetches on its own with a set of fields: the system player, a background transfer.
    public static func fields(for url: URL, byOrigin: [String: [CustomHeader]]) -> [String: String] {
        Dictionary(forRequest(url.absoluteString, byOrigin: byOrigin).map { ($0.name, $0.value) }, uniquingKeysWith: { $1 })
    }

    public static func retainedOrigins(_ saved: [String], serverURLs: [String]) -> [String] {
        let active = Set(serverURLs.compactMap(origin))
        var retained = Set<String>()
        return saved.filter { origin($0).map(active.contains) == true && retained.insert($0).inserted }
    }
}

/// Only persist a sign-in draft against the same secure origin that authenticated it.
public struct SignInHeaders: Sendable {
    public let origin: String
    public let headers: [CustomHeader]

    public init?(origin: String, headers: [CustomHeader]) {
        guard ServerHeaders.secureOrigin(origin) == origin, !headers.isEmpty, headers.allSatisfy(\.sendable) else { return nil }
        self.origin = origin
        self.headers = headers
    }

    public func matches(serverURL: String) -> Bool {
        ServerHeaders.signInMatches(origin: origin, serverURL: serverURL)
    }
}

extension QuickConnectApproval {
    public static func approvalURL(serverURL: String, code: String) -> String? {
        guard ServerHeaders.origin(serverURL) != nil, valid(code) else { return nil }
        let base = serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/+$", with: "", options: .regularExpression)
        return base + "/web/#/quickconnect?code=" + normalize(code)
    }
}
