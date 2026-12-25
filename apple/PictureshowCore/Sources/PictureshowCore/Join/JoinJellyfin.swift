// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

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
    public func signIn(as name: String, client: @Sendable (SignInHeaders?) -> JellyfinClient) async throws -> JoinArrival {
        defer { close() }
        let offer = try await receiveServer(as: name)
        guard let (server, client, headers) = await reach(offer, client: client) else {
            try? await finish(signedIn: false)
            throw ServerFailure.notReached
        }
        if offer.password {
            try await finish(signedIn: true)
            return .password(server, user: offer.user, headers)
        }
        let asked: QuickConnectState
        do { asked = try await client.initiateQuickConnect(server: server) } catch { try? await finish(signedIn: false); throw error }
        guard try await approve(code: asked.code) else { throw Failure.refused }
        do {
            // Only our own secret says whether it was our request that got approved, not somebody else's under the same digits.
            guard try await client.quickConnectStatus(server: server, secret: asked.secret).authenticated else { throw ServerFailure.approvedSomethingElse }
            let account = try await client.authenticateQuickConnect(server: server, secret: asked.secret)
            guard account.userId == offer.userId else {
                try? await client.logout(account: account)
                throw ServerFailure.wrongPerson
            }
            try? await finish(signedIn: true)
            return .signedIn(account, headers)
        } catch {
            try? await finish(signedIn: false)
            throw error
        }
    }

    /// The first address that answers as the server the helper means.
    private func reach(_ offer: JoinServer, client: @Sendable (SignInHeaders?) -> JellyfinClient) async -> (Server, JellyfinClient, SignInHeaders?)? {
        for address in offer.urls where address.lowercased().hasPrefix("http") {
            let origin = ServerHeaders.secureOrigin(address)
            let valid = (offer.headers ?? []).filter { $0.origin == origin }.compactMap { try? CustomHeader.validate(name: $0.name, value: $0.value).get() }
            let headers = valid.isEmpty ? nil : origin.flatMap { SignInHeaders(origin: $0, headers: valid) }
            let client = client(headers)
            if let server = try? await client.discover(address: address), server.id == offer.id { return (server, client, headers) }
        }
        return nil
    }

    /// The helper, once proven and once its person agreed: hands over the address and approves the new device's request.
    /// `guarded` says that a PIN, a password or this person's own tap stands behind it. Without that a server's owner is not let
    /// in by a code anybody in the room can read: a key can take the whole server over.
    public func letIn(_ account: Account, client: JellyfinClient, guarded: Bool, headers: [CustomHeader] = []) async throws -> Outcome {
        let server = account.server
        // Not knowing counts as an owner and as no Quick Connect: then a password is asked for.
        let owner = await (try? client.isOwner(account)) ?? true
        let codes = await (try? client.quickConnectOn(server: server)) ?? false
        let address = server.url.absoluteString, origin = ServerHeaders.secureOrigin(address)
        return try await hand(over: JoinServer(
            urls: [address], id: server.id ?? "", name: server.name ?? "", user: account.username, userId: account.userId,
            home: await JoinHome.only(server.url), password: !codes || (owner && !guarded),
            headers: origin.flatMap { o in headers.isEmpty ? nil : headers.map { .init(origin: o, name: $0.name, value: $0.value) } }
        )) { code in (try? await client.authorizeQuickConnect(account: account, code: code)) != nil }
    }
}

extension JellyfinClient {
    func quickConnectOn(server: Server) async throws -> Bool {
        try JSONDecoder().decode(Bool.self, from: await request(server: server, path: "QuickConnect/Enabled"))
    }
    func isOwner(_ account: Account) async throws -> Bool {
        struct Me: Decodable { struct Policy: Decodable { let IsAdministrator: Bool }; let Policy: Policy }
        return try JSONDecoder().decode(Me.self, from: await request(account: account, path: "Users/Me", includeUserID: false)).Policy.IsAdministrator
    }
}

/// Whether an address only works at home: a private one, or a name that leads to one from here.
public enum JoinHome {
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
