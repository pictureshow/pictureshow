// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Foundation
import PictureshowCore
import os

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

    /// Where a stream of such a server really is. The system's player follows a redirect wherever it leads and takes the
    /// headers along (OBSERVED on iOS 27), so the app follows it first: an address that leaves the server is opened as
    /// what it is, another host's, which `asset` gives nothing.
    static func settled(_ url: URL, fields: [String: String]? = nil) async -> URL {
        let fields = fields ?? HeaderStore.fields(for: url)
        guard !fields.isEmpty else { return url }
        var request = adding(URLRequest(url: url, timeoutInterval: 10), fields: fields)
        request.setValue("bytes=0-0", forHTTPHeaderField: "Range")
        guard let (bytes, response) = try? await staying.bytes(for: request) else { return url }
        bytes.task.cancel()
        guard let answer = response as? HTTPURLResponse, let place = answer.url else { return url }
        guard (300..<400).contains(answer.statusCode), let next = answer.value(forHTTPHeaderField: "Location") else { return place }
        return URL(string: next, relativeTo: place)?.absoluteURL ?? url
    }
    private static let staying = URLSession(configuration: .ephemeral, delegate: OriginRedirects(), delegateQueue: nil)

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
        // The lookup blocks and can't be cancelled, so the first answer counts and a late one is dropped.
        return await withCheckedContinuation { continuation in
            let answered = OSAllocatedUnfairLock(initialState: false)
            @Sendable func answer(_ home: Bool) {
                if answered.withLock({ was in defer { was = true }; return !was }) { continuation.resume(returning: home) }
            }
            DispatchQueue.global(qos: .userInitiated).async { answer(resolvesHere(host)) }
            DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + 1) { answer(false) }
        }
    }

    private static func resolvesHere(_ host: String) -> Bool {
        var hints = addrinfo()
        hints.ai_socktype = SOCK_STREAM
        var list: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, nil, &hints, &list) == 0, let first = list else { return false }
        defer { freeaddrinfo(first) }
        var found = false, local = true
        for entry in sequence(first: first, next: { $0.pointee.ai_next }) {
            guard let bytes = address(entry.pointee) else { continue }
            found = true
            if !PlaybackNetwork.localAddress(bytes) { local = false }
        }
        return found && local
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
