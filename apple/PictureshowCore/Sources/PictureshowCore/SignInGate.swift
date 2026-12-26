// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import Network

/// AUTH-25: `WhoAnswers` before everything this app sends with a viewer's sign-in. The viewer's client asks by itself; whatever is
/// fetched without it (the system's players, downloads, songs) calls `pass` first. A new way out needs one of the two.
public enum SignInGate {
    public static let who = WhoAnswers(network: { NetworkNow.shared.name }, ask: ask)

    private struct Known { var tokens: [String: Server] = [:], servers: [Server] = [], places: [Server] = [], strangers: Set<String> = [], spoke: Set<String> = [], good: [String: String] = [:] }
    private static let known = Lock(Known())

    /// The saved sign-ins, those still to be cancelled among them.
    public static func saved(_ accounts: [Account], servers: [Server]) {
        known.with { state in
            state.places = servers
            state.servers = servers + accounts.map(\.server)
            for account in accounts where !account.accessToken.isEmpty { state.tokens[account.accessToken] = account.server }
        }
    }

    /// Whether the sign-in for `server` may go there.
    public static func check(_ server: Server, _ who: WhoAnswers = who) async -> WhoAnswers.Verdict {
        guard let place = WhoAnswers.plain(server.url.absoluteString) else { return .go }
        let network = NetworkNow.shared.name, verdict = await who.check(place, ids: [server.id]), key = place + "|" + server.id
        known.with {
            if verdict == .another { $0.strangers.insert(key) } else { $0.strangers.remove(key) }
            $0.good[key] = verdict == .go ? network : nil
        }
        return verdict
    }

    /// The same with an end to the wait: nil when nobody has said who they are by then.
    public static func check(_ server: Server, _ who: WhoAnswers = who, within seconds: Double) async -> WhoAnswers.Verdict? {
        guard WhoAnswers.plain(server.url.absoluteString) != nil else { return .go }
        let (first, line) = AsyncStream.makeStream(of: WhoAnswers.Verdict?.self)
        Task { line.yield(await check(server, who)) }
        Task { try? await Task.sleep(for: .seconds(seconds)); line.yield(nil) }
        for await verdict in first { return verdict }
        return nil
    }

    /// Whether somebody else has this server's address now: another Jellyfin, or any machine that answers there and isn't one. Nobody
    /// at all is no reason to take a film away that has minutes in store.
    public static func taken(_ server: Server) async -> Bool {
        guard let place = WhoAnswers.plain(server.url.absoluteString) else { return false }
        switch await check(server) {
        case .go: return false
        case .another: return true
        case .unreachable: return known.with { $0.spoke.contains(place) }
        }
    }

    public static func taken(_ url: URL) async -> Bool {
        guard let server = owner(of: url) else { return false }
        return await taken(server)
    }

    /// Whether a sign-in may go there without asking first: over https, or its server has been heard on this very network.
    public static func isOpen(_ server: Server) -> Bool {
        guard let place = WhoAnswers.plain(server.url.absoluteString) else { return true }
        let network = NetworkNow.shared.name
        return known.with { $0.good[place + "|" + server.id] == network }
    }

    public static func isOpen(_ url: URL) -> Bool {
        guard let place = WhoAnswers.plain(url.absoluteString), token(in: url) != nil else { return true }
        guard let server = owner(of: url), let its = WhoAnswers.plain(server.url.absoluteString), place.hasPrefix(its) else { return false }
        return isOpen(server)
    }

    /// Where this server is now, as far as the saved ones tell: one that moved doesn't hear what is owed to it at its old address.
    public static func now(_ server: Server) -> Server {
        let places = known.with { $0.places }
        guard !server.id.isEmpty, !places.contains(where: { $0.url == server.url }) else { return server }
        return places.first { $0.id == server.id } ?? server
    }

    private static func token(in url: URL) -> String? {
        URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?
            .first(where: { ServerURLs.credentialNames.contains($0.name.lowercased()) })?.value.flatMap { $0.isEmpty ? nil : $0 }
    }
    private static func owner(of url: URL) -> Server? { token(in: url).flatMap { token in known.with { $0.tokens[token] } } }

    /// Returns once `token` may go to its server. A failure is one of the network: nothing was sent.
    public static func pass(_ server: Server, token: String, _ who: WhoAnswers = who) async throws {
        known.with { $0.tokens[token] = server }
        let verdict = await check(server, who)
        try Task.checkCancellation()
        guard verdict == .go else { throw ClientError.network }
    }

    /// The same before there is a token, with words for the viewer who waits at the sign-in page.
    static func meet(_ server: Server, _ who: WhoAnswers) async throws {
        let verdict = await check(server, who)
        try Task.checkCancellation()
        if verdict == .another { throw ClientError.anotherServer }
        guard verdict == .go else { throw ClientError.network }
    }

    /// For an address that carries its sign-in itself. One without any, or over https, passes.
    public static func pass(_ url: URL) async throws {
        guard let place = WhoAnswers.plain(url.absoluteString), let token = token(in: url) else { return }
        let (owner, here) = known.with { state in
            (state.tokens[token], state.servers.filter { server in
                WhoAnswers.plain(server.url.absoluteString).map { place == $0 || place.hasPrefix($0 + "/") } ?? false
            })
        }
        if let owner { return try await pass(owner, token: token) }
        // Too new to be saved: any server known at this address will do.
        guard let longest = here.max(by: { $0.url.absoluteString.count < $1.url.absoluteString.count }) else { return }
        let verdict = await who.check(longest.url.absoluteString, ids: Set(here.filter { $0.url == longest.url }.map(\.id)))
        try Task.checkCancellation()
        guard verdict == .go else { throw ClientError.network }
    }

    /// Whether another server had this one's address when it was last asked.
    public static func strangerAnswers(for server: Server) -> Bool {
        guard let place = WhoAnswers.plain(server.url.absoluteString) else { return false }
        return known.with { $0.strangers.contains(place + "|" + server.id) }
    }

    private static let session: URLSession = {
        let setup = URLSessionConfiguration.ephemeral
        // As long as a request may take: a server that has just woken is slow, not gone.
        setup.timeoutIntervalForRequest = 30; setup.timeoutIntervalForResource = 30
        setup.httpCookieStorage = nil; setup.urlCache = nil
        return URLSession(configuration: setup, delegate: NoRedirect(), delegateQueue: nil)
    }()

    /// Says nothing about the viewer or this device. On a connection of its own: one from before may still lead to the network before.
    @Sendable private static func ask(_ address: String) async -> String? {
        guard let url = URL(string: address + "/System/Info/Public") else { return nil }
        var request = URLRequest(url: url)
        // Not shown: HTTP header.
        request.setValue("close", forHTTPHeaderField: "Connection")
        let answer = try? await session.data(for: request)
        known.with { if answer == nil { $0.spoke.remove(address) } else { $0.spoke.insert(address) } }
        guard let (data, response) = answer, (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 65_536 else { return nil }
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["Id"] as? String
    }
}

private final class NoRedirect: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

private final class Lock<State>: @unchecked Sendable {
    private let lock = NSLock()
    private var state: State
    init(_ state: State) { self.state = state }
    func with<Result>(_ body: (inout State) -> Result) -> Result { lock.withLock { body(&state) } }
}

/// Which network this device is on: its own addresses, and how often it changed. The addresses are read at each request, which is
/// sooner than the system tells of a change.
public final class NetworkNow: @unchecked Sendable {
    public static let shared = NetworkNow()
    /// Told whenever this may be another network than before. What a player of the system's has open goes on asking by itself.
    public static let changed = Notification.Name("app.pictureshow.network-changed")
    private let monitor = NWPathMonitor()
    private let changes = Lock((count: 0, last: ""))

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            // The same network tells of itself more than once; another Wi-Fi with the same address has another way out or a pause between.
            let now = "\(path.status) " + path.availableInterfaces.map { "\($0.name)" }.joined(separator: ",") + path.gateways.map { "\($0)" }.joined(separator: ",")
            let other = self?.changes.with { state in
                guard state.last != now else { return false }
                state = (state.count + 1, now)
                return true
            }
            if other == true { NotificationCenter.default.post(name: Self.changed, object: nil) }
        }
        monitor.start(queue: DispatchQueue(label: "app.pictureshow.network-now"))
    }

    /// While the app was away nothing told it of a change.
    public func returned() {
        changes.with { $0.count += 1 }
        NotificationCenter.default.post(name: Self.changed, object: nil)
    }

    var name: String { "\(changes.with { $0.count }) " + Self.addresses().joined(separator: " ") }

    private static func addresses() -> [String] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return [] }
        defer { freeifaddrs(first) }
        var found: [String] = []
        for entry in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let flags = Int32(entry.pointee.ifa_flags)
            // IPv4 alone: an IPv6 address changes by itself every so often on the same network.
            guard flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0, let address = entry.pointee.ifa_addr, address.pointee.sa_family == UInt8(AF_INET) else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            guard getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 else { continue }
            found.append(String(cString: entry.pointee.ifa_name) + "=" + String(cString: host))
        }
        return found.sorted()
    }
}
