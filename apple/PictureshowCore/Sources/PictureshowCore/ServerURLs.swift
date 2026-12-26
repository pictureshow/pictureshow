// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum ClientError: Error, LocalizedError, Equatable {
    case invalidAddress, notJellyfin, unsupportedVersion, invalidCredentials, network, invalidResponse, server(Int), serverRefused, noCompatibleSource, sourceNotFound, unencrypted(URL), moved(String), unsafeStreamURL, quickConnectDisabled, accessRefusedAtSignIn
    /// AUTH-25: another server has the saved one's address on this network. Nothing was sent to it.
    case anotherServer
    public var errorDescription: String? {
        switch self {
        case .invalidAddress: return tr("Enter an HTTP or HTTPS server address without credentials, a query or fragment.")
        case .notJellyfin: return tr("This address is not a Jellyfin server.")
        case .unsupportedVersion: return tr("Jellyfin 10.10.0 or newer is required.")
        case .invalidCredentials: return tr("The server did not accept this sign-in. Sign in again.")
        case .network: return tr("Could not reach the server. Check your connection and try again.")
        case .invalidResponse: return tr("The server's answer was incomplete. Try again.")
        case .anotherServer: return ServerReach.another.lead(serverName: nil)
        case .unencrypted(let url): return tr("{address} doesn't offer a secure connection. Others on this network could get into your account.", ["address": url.host ?? url.absoluteString])
        case .moved: return Self.server(301).localizedDescription
        case .server(403): return Self.accessRefusal(signIn: false)
        case .server(let status): return tr("The server could not complete the request ({status}).", ["status": status])
        case .serverRefused: return tr("The server refused playback.")
        case .noCompatibleSource: return tr("This video cannot be played on this device.")
        case .sourceNotFound: return tr("The server did not return the chosen version.")
        case .unsafeStreamURL: return tr("Your server sent the address of another server for this video, so Pictureshow didn't open it.")
        case .quickConnectDisabled: return tr("Quick Connect is disabled on this server. Use your username and password.")
        case .accessRefusedAtSignIn: return Self.accessRefusal(signIn: true)
        }
    }
    /// AUTH-17: a 403 is the server refusing this account, never a wrong password. At sign-in Jellyfin answers a
    /// disabled account and one outside its viewing hours with the same 403, so the copy names both.
    public static func accessRefusal(signIn: Bool) -> String {
        signIn
            ? tr("The server turned this account away. It may be outside its allowed viewing hours, or turned off. Ask your server administrator.")
            : tr("The server didn't allow this for your account. If it has viewing hours, this may be outside them. Ask your server administrator.")
    }
}

public enum ServerURLs {
    static let credentialNames = Set(["apikey", "api_key", "x-emby-token", "x-mediabrowser-token"])
    public static func encode(_ value: String) -> String {
        let allowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        return value.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }
    public static func candidates(_ input: String) throws -> [URL] {
        let text = input.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "/+$", with: "", options: .regularExpression)
        guard !text.isEmpty, !text.contains(where: { $0.isWhitespace || $0.asciiValue.map { $0 < 32 || $0 == 127 } == true }), !text.contains("\\") else { throw ClientError.invalidAddress }
        let explicit = text.contains("://")
        let raw = explicit ? text : "https://" + text
        guard let c = URLComponents(string: raw), let host = c.host, !host.isEmpty,
              ["http", "https"].contains(c.scheme?.lowercased() ?? ""), c.user == nil, c.password == nil, c.query == nil, c.fragment == nil,
              c.port.map({ (1...65535).contains($0) }) ?? true else { throw ClientError.invalidAddress }
        let authority = raw.components(separatedBy: "://")[1].components(separatedBy: "/")[0]
        guard !authority.contains("%"), !authority.hasSuffix(":"), c.url != nil else { throw ClientError.invalidAddress }
        let schemes = explicit ? [c.scheme!.lowercased()] : ["https", "http"]
        return try schemes.flatMap { scheme -> [URL] in
            let ports = c.port.map { [$0] } ?? (scheme == "https" ? [443, 8920] : [80, 8096])
            return try ports.map { port in
                var candidate = c; candidate.scheme = scheme
                candidate.port = ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) ? nil : port
                guard let url = candidate.url else { throw ClientError.invalidAddress }
                return url
            }
        }
    }
    /// Whether an address can only lead to this device or a machine at home: a private number, a bare name, or a name that no
    /// public directory hands out. 100.64/10 isn't one of them, because mobile networks use it as well.
    static func leadsHome(_ address: String) -> Bool {
        var host = address.trimmingCharacters(in: CharacterSet(charactersIn: "[]")).lowercased()
        host = host.components(separatedBy: "%")[0]
        while host.hasSuffix(".") { host.removeLast() }
        guard let last = host.last else { return false }
        if host.contains(":") { return host == "::1" || ["fc", "fd", "fe8", "fe9", "fea", "feb"].contains(where: host.hasPrefix) }
        if let v4 = ipv4(host) { return v4 >> 24 == 127 || v4 >> 16 == 0xA9FE || v4 >> 24 == 10 || v4 >> 20 == 0xAC1 || v4 >> 16 == 0xC0A8 }
        // "3232235777" and "0x7f.1" are numbers to some systems, and public ones too.
        if host.hasPrefix("0x") || (last.isASCII && last.isNumber && host.components(separatedBy: ".").last!.allSatisfy { $0.isASCII && $0.isNumber }) { return false }
        return !host.contains(".") || [".localhost", ".local", ".lan", ".home", ".home.arpa", ".internal"].contains(where: host.hasSuffix)
    }
    static func ipv4(_ host: String) -> UInt32? {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return nil }
        var result: UInt32 = 0
        for part in parts { guard let n = UInt32(part), n <= 255, String(n) == part else { return nil }; result = result << 8 | n }
        return result
    }
    /// AUTH-29: whether the viewer is asked before `url`, which answered for what they typed. Without encryption anybody on the
    /// way can answer, so away from home it is never a quiet second choice. Who types http:// has said it.
    public static func asksFirst(_ input: String, url: URL) -> Bool {
        !input.contains("://") && url.scheme?.lowercased() == "http" && !leadsHome(url.host ?? "")
    }
    /// An address some machine named, on the network or in a code. Its http:// isn't the viewer's word, so away from home it
    /// is looked up like one typed without it: https first, then the question.
    public static func suggested(_ address: String) -> String {
        let text = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard text.lowercased().hasPrefix("http://"), !leadsHome(URLComponents(string: text)?.host ?? "") else { return text }
        return String(text.dropFirst("http://".count))
    }
    /// Where a server at `url` sends on to its own https address, the address to use from then on. Only on the same host:
    /// without encryption anybody could have written that answer, and another host's certificate proves nothing here.
    public static func movedToHTTPS(_ url: URL, path: String, location: String) -> URL? {
        guard url.scheme?.lowercased() == "http", location.lowercased().hasPrefix("https://") else { return nil }
        let target = location.components(separatedBy: "#")[0].components(separatedBy: "?")[0]
        guard target.lowercased().hasSuffix("/" + path.lowercased()), let base = try? candidates(String(target.dropLast(path.count + 1))).first,
              let host = base.host, host.lowercased() == url.host?.lowercased() else { return nil }
        return base
    }
    public static func endpoint(_ server: Server, path: String, query: [URLQueryItem] = []) throws -> URL {
        let base = server.url.absoluteString.replacingOccurrences(of: "/+$", with: "", options: .regularExpression)
        guard var c = URLComponents(string: base + "/" + path) else { throw ClientError.invalidAddress }
        c.queryItems = query.isEmpty ? nil : query
        guard let url = c.url else { throw ClientError.invalidAddress }
        return url
    }
    public static func resolve(server: Server, reference: String) throws -> URL {
        guard !reference.isEmpty, !reference.contains(where: { $0.isWhitespace || $0.asciiValue.map { $0 < 32 || $0 == 127 } == true }), !reference.contains("\\") else { throw ClientError.unsafeStreamURL }
        let value: String
        if reference.hasPrefix("//") { value = (server.url.scheme ?? "https") + ":" + reference }
        else if reference.range(of: "^[A-Za-z][A-Za-z0-9+.-]*:", options: .regularExpression) != nil { value = reference }
        else { value = server.url.absoluteString.replacingOccurrences(of: "/+$", with: "", options: .regularExpression) + "/" + String(reference.drop(while: { $0 == "/" })) }
        guard let url = URL(string: value) else { throw ClientError.unsafeStreamURL }
        return url
    }
    public static func isSameOrigin(_ origin: URL, _ target: URL) -> Bool {
        func valid(_ url: URL) -> Bool {
            let value = url.absoluteString
            let authority = value.components(separatedBy: "://").dropFirst().first?.components(separatedBy: "/")[0].components(separatedBy: "?")[0].components(separatedBy: "#")[0] ?? ""
            guard !authority.isEmpty, !authority.contains("%"), !authority.hasSuffix(":"), !value.contains("\\"), !value.contains(where: { $0.isWhitespace }), let c = URLComponents(url: url, resolvingAgainstBaseURL: false),
                  let host = c.host, !host.isEmpty, c.user == nil, c.password == nil,
                  ["http", "https"].contains(c.scheme?.lowercased() ?? ""), c.port.map({ (1...65535).contains($0) }) ?? true else { return false }
            return true
        }
        return valid(origin) && valid(target) && origin.scheme?.lowercased() == target.scheme?.lowercased() && origin.host?.lowercased() == target.host?.lowercased() && (origin.port ?? (origin.scheme?.lowercased() == "https" ? 443 : 80)) == (target.port ?? (target.scheme?.lowercased() == "https" ? 443 : 80))
    }
    public static func strippingCredentials(_ url: URL) -> URL {
        guard var c = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return url }
        c.percentEncodedQuery = c.percentEncodedQuery?.components(separatedBy: "&").filter { part in
            let key = part.components(separatedBy: "=")[0].replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? ""
            return !credentialNames.contains(key.lowercased())
        }.joined(separator: "&").nilIfEmpty
        return c.url ?? url
    }
}

extension Array { var nilIfEmpty: Self? { isEmpty ? nil : self } }

public enum AuthorizationHeader {
    // Not shown: Jellyfin Authorization header scheme and parameter names.
    public static func build(deviceID: String, deviceName: String = "Apple", version: String = "0.1.0", token: String? = nil) -> String {
        // Not shown: Jellyfin Authorization header parameter names.
        var values = [("Client", "Pictureshow"), ("Device", deviceName), ("DeviceId", deviceID), ("Version", version)]
        // Not shown: Jellyfin Authorization header parameter name.
        if let token { values.append(("Token", token)) }
        // Not shown: Jellyfin Authorization header scheme.
        return "MediaBrowser " + values.map { "\($0.0)=\"\(ServerURLs.encode($0.1))\"" }.joined(separator: ", ")
    }
}
