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

    static func asset(_ url: URL, fields: [String: String]? = nil, precise: Bool = false) -> AVURLAsset {
        let fields = fields ?? HeaderStore.fields(for: url)
        var options: [String: Any] = fields.isEmpty ? [:] : [fieldsKey: fields]
        if !fields.keys.contains(where: { $0.caseInsensitiveCompare("User-Agent") == .orderedSame }) { options[AVURLAssetHTTPUserAgentKey] = agent }
        if precise { options[AVURLAssetPreferPreciseDurationAndTimingKey] = true }
        return AVURLAsset(url: url, options: options)
    }
    /// The server keeps a conversion for each name that asks: what the app asks for and what its player asks for must be one.
    private static let agent = "Pictureshow"

    /// Where a stream of such a server really is. The system's player follows a redirect wherever it leads and takes the
    /// headers along (OBSERVED on iOS 27), so the app follows it first: an address that leaves the server is opened as
    /// what it is, another host's, which `asset` gives nothing. A playlist of this server whose pieces are elsewhere can't
    /// be opened that way, as one set of headers goes with all of it: that throws. `seconds` is where playback starts.
    static func settled(_ url: URL, at seconds: Double = 0, fields: [String: String]? = nil) async throws -> URL {
        try await SignInGate.pass(url)
        let fields = fields ?? HeaderStore.fields(for: url)
        guard !fields.isEmpty else { return url }
        let place = await followed(url, fields: fields)
        if ServerURLs.isSameOrigin(url, place), !(await keepsItsPieces(place, at: seconds, fields: fields)) { throw ClientError.unsafeStreamURL }
        return place
    }

    /// Asks for the piece a converted film starts with before the player does. A player reads the stream's header first, for
    /// which the server starts converting at 0, and then, for the place itself, again. A server that takes long over it is
    /// left to the player, which tells the viewer.
    @discardableResult static func begin(_ url: URL, at seconds: Double, session: URLSession) async -> Task<Void, Never>? {
        guard seconds > 1, HeaderStore.fields(for: url).isEmpty else { return nil }
        let asked = Task { _ = await keepsItsPieces(url, at: seconds, fields: [:], session: session) }
        await withTaskGroup(of: Void.self) { first in
            let done = AsyncStream<Void> { line in
                Task { await asked.value; line.finish() }
            }
            first.addTask { for await _ in done {} }
            first.addTask { try? await Task.sleep(for: .seconds(8)) }
            await first.next()
            first.cancelAll()
        }
        return asked
    }

    private static func followed(_ url: URL, fields: [String: String]) async -> URL {
        var request = adding(URLRequest(url: url, timeoutInterval: 10), fields: fields)
        request.setValue("bytes=0-0", forHTTPHeaderField: "Range")
        guard let (bytes, response) = try? await staying.bytes(for: request) else { return url }
        bytes.task.cancel()
        guard let answer = response as? HTTPURLResponse, let place = answer.url else { return url }
        guard (300..<400).contains(answer.statusCode), let next = answer.value(forHTTPHeaderField: "Location") else { return place }
        return URL(string: next, relativeTo: place)?.absoluteURL ?? url
    }

    /// Whether a playlist and the piece playback starts with come from the server itself. An answer that can't be had is
    /// left to the player, which says what is wrong.
    static func keepsItsPieces(_ playlist: URL, at seconds: Double, fields: [String: String], session: URLSession = staying) async -> Bool {
        guard playlist.pathExtension.lowercased() == "m3u8" else { return true }
        var next: URL? = playlist
        while let list = next {
            next = nil
            guard let (data, response) = try? await session.data(for: adding(URLRequest(url: list, timeoutInterval: 30), fields: fields)),
                  let answer = response as? HTTPURLResponse else { return true }
            if (300..<400).contains(answer.statusCode) { return false }
            guard answer.statusCode == 200, let place = answer.url else { return true }
            let pieces = PlaylistPieces(String(decoding: data, as: UTF8.self), at: seconds)
            func address(_ piece: String) -> URL? { URL(string: piece, relativeTo: place)?.absoluteURL }
            guard pieces.all.compactMap(address).allSatisfy({ $0.scheme == "data" || ServerURLs.isSameOrigin(playlist, $0) }) else { return false }
            if let variant = pieces.variant { if list == playlist { next = address(variant) }; continue }
            guard let first = pieces.first.flatMap(address) else { return true }
            var request = adding(URLRequest(url: first, timeoutInterval: 30), fields: fields)
            request.setValue("bytes=0-0", forHTTPHeaderField: "Range")
            guard let (bytes, reply) = try? await session.bytes(for: request) else { return true }
            bytes.task.cancel()
            return !(300..<400).contains((reply as? HTTPURLResponse)?.statusCode ?? 200)
        }
        return true
    }
    static let staying = URLSession(configuration: .ephemeral, delegate: OriginRedirects(), delegateQueue: nil)

    static func adding(_ request: URLRequest, fields: [String: String]? = nil) -> URLRequest {
        guard let url = request.url else { return request }
        var result = request
        result.setValue(agent, forHTTPHeaderField: "User-Agent")
        for (name, value) in fields ?? HeaderStore.fields(for: url) { result.setValue(value, forHTTPHeaderField: name) }
        return result
    }

    /// Whether the server is on this network (PLAY-26): every address its name has is a private one, whatever the name.
    /// Nil for a name that doesn't resolve in time: that says nothing about the way there.
    static func onThisNetwork(_ server: URL) async -> Bool? {
        guard let host = server.host(percentEncoded: false)?.trimmingCharacters(in: CharacterSet(charactersIn: "[]")) else { return nil }
        // The lookup blocks and can't be cancelled, so the first answer counts and a late one is dropped.
        return await withCheckedContinuation { continuation in
            let answered = OSAllocatedUnfairLock(initialState: false)
            @Sendable func answer(_ home: Bool?) {
                if answered.withLock({ was in defer { was = true }; return !was }) { continuation.resume(returning: home) }
            }
            DispatchQueue.global(qos: .userInitiated).async { answer(resolvesHere(host)) }
            DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + 1) { answer(nil) }
        }
    }

    /// The kind of network the server is reached over, or nil when that can't be told: no network just now, or no address for
    /// its name. A title that plays has nothing to change to then (PLAY-66).
    static func reachedNetwork(_ server: URL) async -> PlaybackNetwork? {
        guard MusicNetwork.shared.connected else { return nil }
        if MusicNetwork.shared.metered { return .metered }
        return await onThisNetwork(server).map { .classify(metered: false, localEndpoint: $0) }
    }

    private static func resolvesHere(_ host: String) -> Bool? {
        var hints = addrinfo()
        hints.ai_socktype = SOCK_STREAM
        var list: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, nil, &hints, &list) == 0, let first = list else { return nil }
        defer { freeaddrinfo(first) }
        var found = false, local = true
        for entry in sequence(first: first, next: { $0.pointee.ai_next }) {
            guard let bytes = address(entry.pointee) else { continue }
            found = true
            if !PlaybackNetwork.localAddress(bytes) { local = false }
        }
        return found ? local : nil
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

/// The addresses in an HLS playlist: all of them, the first variant, and the piece that covers a given second.
struct PlaylistPieces {
    private(set) var all: [String] = []
    private(set) var variant: String?
    private(set) var first: String?

    init(_ text: String, at seconds: Double) {
        var end = 0.0, variantNext = false
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("#") {
                if line.hasPrefix("#EXT-X-STREAM-INF") { variantNext = true }
                if line.hasPrefix("#EXTINF:") { end += Double(line.dropFirst(8).prefix { $0 != "," }) ?? 0 }
                if let start = line.range(of: "URI=\""), let close = line[start.upperBound...].firstIndex(of: "\"") { all.append(String(line[start.upperBound..<close])) }
            } else if !line.isEmpty {
                all.append(line)
                if variantNext { variant = variant ?? line; variantNext = false }
                else if first == nil, end > seconds { first = line }
            }
        }
        if variant == nil, first == nil { first = all.last }
    }
}
