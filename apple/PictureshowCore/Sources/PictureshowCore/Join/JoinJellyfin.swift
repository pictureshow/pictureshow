// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import Network

/// How a new device ended up (JOIN-06).
public enum JoinArrival: Sendable {
    case signedIn(Account, SignInHeaders?)
    /// Address and name came over; the password is asked for, after "Is this your server?".
    case password(Server, user: String, SignInHeaders?)
}

extension JoinSession {
    public enum ServerFailure: Error, Equatable { case notReached, approvedSomethingElse, wrongPerson }

    /// The joiner, once proven: takes the address, asks the server for its own key and has the helper approve that.
    /// The helper's key never travels. `client` makes one with this device's new id.
    public func signIn(as name: String, client: @Sendable (SignInHeaders?) async -> JellyfinClient) async throws -> JoinArrival {
        defer { close() }
        let offer = try await receiveServer(as: name)
        guard let (server, client, headers) = await reach(offer, client: client) else {
            try? await finish(signedIn: false)
            throw ServerFailure.notReached
        }
        if offer.password {
            // The helper may have hung up already; what came over stays.
            try? await finish(signedIn: true)
            return .password(server, user: offer.user, headers)
        }
        let asked: QuickConnectState
        do { asked = try await client.initiateQuickConnect(server: server) } catch { try? await finish(signedIn: false); throw error }
        let approved: Bool?
        // It may have been approved before the line broke.
        do { approved = try await approve(code: asked.code) } catch Failure.gone { approved = nil }
        guard approved != false else { throw Failure.refused }
        do {
            // Only our own secret says whether it was our request that got approved, not somebody else's under the same digits.
            let until = ContinuousClock.now + .seconds(20)
            guard try await isOurs(asked.secret, server: server, client: client, until: until) else {
                throw approved == nil ? Failure.gone as Error : ServerFailure.approvedSomethingElse
            }
            let account = try await key(asked.secret, server: server, client: client, until: until)
            guard account.userId == offer.userId else {
                try? await client.logout(account: account)
                throw ServerFailure.wrongPerson
            }
            try? await finish(signedIn: true, device: account.deviceID)
            return .signedIn(account, headers)
        } catch {
            try? await finish(signedIn: false)
            throw error
        }
    }

    /// The server answered, and not with a yes.
    private static func clearNo(_ error: Error) -> Bool {
        switch error as? ClientError {
        case .server(let status): status < 500
        case .invalidCredentials, .invalidResponse: true
        default: false
        }
    }

    /// Whether the server approved this device's own request. One that doesn't answer is asked again for a while.
    private func isOurs(_ secret: String, server: Server, client: JellyfinClient, until: ContinuousClock.Instant) async throws -> Bool {
        while true {
            do {
                if try await client.quickConnectStatus(server: server, secret: secret).authenticated { return true }
            } catch where Self.clearNo(error) { return false } catch where ContinuousClock.now >= until { throw error }
            if ContinuousClock.now >= until { return false }
            try await Task.sleep(for: .seconds(2))
        }
    }

    /// This device's key. The same secret gives the same one again when the answer got lost.
    private func key(_ secret: String, server: Server, client: JellyfinClient, until: ContinuousClock.Instant) async throws -> Account {
        while true {
            do { return try await client.authenticateQuickConnect(server: server, secret: secret) } catch {
                if Self.clearNo(error) || ContinuousClock.now >= until { throw error }
            }
            try await Task.sleep(for: .seconds(2))
        }
    }

    /// The first address that answers as the server the helper means.
    private func reach(_ offer: JoinServer, client: @Sendable (SignInHeaders?) async -> JellyfinClient) async -> (Server, JellyfinClient, SignInHeaders?)? {
        for address in offer.urls where address.lowercased().hasPrefix("http") {
            let origin = ServerHeaders.secureOrigin(address)
            let valid = (offer.headers ?? []).filter { $0.origin == origin }.compactMap { try? CustomHeader.validate(name: $0.name, value: $0.value).get() }
            let headers = valid.isEmpty ? nil : origin.flatMap { SignInHeaders(origin: $0, headers: valid) }
            let client = await client(headers)
            if let server = try? await client.discover(address: address), server.id == offer.id { return (server, client, headers) }
        }
        return nil
    }

    /// The helper, once proven: asks its person about the new device by name, and only after their yes hands over the address and
    /// approves its request. Nil: they said no. That yes stands for the password, also a server owner's: whoever holds the open
    /// phone can approve any device with a Quick Connect code anyway.
    public func letIn(_ account: Account, client: JellyfinClient, headers: [CustomHeader] = [], ask: @Sendable (String) async -> Bool) async throws -> Outcome? {
        guard await ask(try await joinerName()) else { try? await refuse(); return nil }
        let server = account.server
        // Not knowing counts as no Quick Connect: then a password is asked for.
        let codes = await (try? client.quickConnectOn(server: server)) ?? false
        let address = server.url.absoluteString, origin = ServerHeaders.secureOrigin(address)
        return try await hand(over: JoinServer(
            urls: [address], id: server.id ?? "", name: server.name ?? "", user: account.username, userId: account.userId,
            home: await JoinHome.only(server.url), password: !codes,
            headers: origin.flatMap { o in headers.isEmpty ? nil : headers.map { .init(origin: o, name: $0.name, value: $0.value) } }
        )) { code in
            // Without a clear no from the server it may have been a yes.
            do { try await client.authorizeQuickConnect(account: account, code: code); return true } catch { return Self.clearNo(error) ? false : nil }
        }
    }
}

extension JellyfinClient {
    func quickConnectOn(server: Server) async throws -> Bool {
        try JSONDecoder().decode(Bool.self, from: await request(server: server, path: "QuickConnect/Enabled"))
    }
}

/// Whether an address only works at home: a private one, or a name that leads to one from here.
public enum JoinHome {
    /// This device's own private addresses on Wi-Fi and cable: what a QR says (JOIN-04).
    public static func addresses() -> [String] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let list else { return [] }
        defer { freeifaddrs(list) }
        return sequence(first: list, next: { $0.pointee.ifa_next }).compactMap { entry -> String? in
            let entry = entry.pointee
            guard let address = entry.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
                  entry.ifa_flags & UInt32(IFF_UP) != 0, String(cString: entry.ifa_name).hasPrefix("en") else { return nil }
            let own = address.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { withUnsafeBytes(of: $0.pointee.sin_addr) { IPv4Address(Data($0)) } }
            // 169.254 says nothing without its interface; an iPhone on a computer's cable has one too.
            return own.flatMap { JoinConnection.atHome(.ipv4($0)) && !$0.isLinkLocal ? "\($0)" : nil }
        }
    }
    public static func only(_ url: URL) async -> Bool {
        guard let host = url.host(percentEncoded: false), !host.isEmpty else { return false }
        return await Task.detached {
            var hints = addrinfo(), first: UnsafeMutablePointer<addrinfo>?
            hints.ai_socktype = SOCK_STREAM
            guard getaddrinfo(host, nil, &hints, &first) == 0 else { return false }
            defer { freeaddrinfo(first) }
            var any = false, next = first
            while let info = next {
                next = info.pointee.ai_next
                var name = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                guard getnameinfo(info.pointee.ai_addr, info.pointee.ai_addrlen, &name, socklen_t(name.count), nil, 0, NI_NUMERICHOST) == 0 else { continue }
                any = true
                if !JoinConnection.atHome(.init(String(cString: name)), allowLoopback: true) { return false }
            }
            return any
        }.value
    }
}
