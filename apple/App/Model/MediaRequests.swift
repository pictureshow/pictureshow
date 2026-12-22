// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Foundation
import PictureshowCore

/// AUTH-21: what the system fetches for the app carries the server's own headers too, so a server behind such a proxy
/// plays and downloads as well as it signs in.
enum MediaRequests {
    /// AVFoundation has public options for cookies and the user agent and none for other fields. This is the key its
    /// players use for them; it's set only for a server the viewer gave headers to.
    private static let fieldsKey = "AVURLAssetHTTPHeaderFieldsKey"

    static func asset(_ url: URL, fields: [String: String]? = nil) -> AVURLAsset {
        let fields = fields ?? HeaderStore.fields(for: url)
        return fields.isEmpty ? AVURLAsset(url: url) : AVURLAsset(url: url, options: [fieldsKey: fields])
    }

    static func adding(_ request: URLRequest, fields: [String: String]? = nil) -> URLRequest {
        guard let url = request.url else { return request }
        var result = request
        for (name, value) in fields ?? HeaderStore.fields(for: url) { result.setValue(value, forHTTPHeaderField: name) }
        return result
    }

    /// Whether the server is on this network (PLAY-26): every address its name has is a private one, whatever the name.
    /// A name that doesn't resolve in time counts as away.
    static func onThisNetwork(_ server: URL) async -> Bool {
        guard let host = server.host(percentEncoded: false)?.trimmingCharacters(in: CharacterSet(charactersIn: "[]")) else { return false }
        return await withTaskGroup(of: Bool.self) { group in
            group.addTask { await resolve(host) }
            group.addTask { try? await Task.sleep(for: .seconds(1)); return false }
            defer { group.cancelAll() }
            return await group.next() ?? false
        }
    }

    private static func resolve(_ host: String) async -> Bool {
        await withCheckedContinuation { answer in
            DispatchQueue.global(qos: .userInitiated).async {
                var hints = addrinfo()
                hints.ai_socktype = SOCK_STREAM
                var list: UnsafeMutablePointer<addrinfo>?
                guard getaddrinfo(host, nil, &hints, &list) == 0, let first = list else { answer.resume(returning: false); return }
                defer { freeaddrinfo(first) }
                var found = false, local = true
                for entry in sequence(first: first, next: { $0.pointee.ai_next }) {
                    guard let bytes = address(entry.pointee) else { continue }
                    found = true
                    if !PlaybackNetwork.localAddress(bytes) { local = false }
                }
                answer.resume(returning: found && local)
            }
        }
    }

    private static func address(_ info: addrinfo) -> [UInt8]? {
        guard let raw = info.ai_addr else { return nil }
        switch info.ai_family {
        case AF_INET: return raw.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { withUnsafeBytes(of: $0.pointee.sin_addr) { Array($0) } }
        case AF_INET6: return raw.withMemoryRebound(to: sockaddr_in6.self, capacity: 1) { withUnsafeBytes(of: $0.pointee.sin6_addr) { Array($0) } }
        default: return nil
        }
    }
}
