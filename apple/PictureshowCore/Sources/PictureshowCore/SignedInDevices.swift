// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// A device signed in to the server. `user` who used it last.
public struct SignedInDevice: Identifiable, Equatable, Sendable {
    public let id, name, app, user: String
    public internal(set) var lastHere: Date?
    var userID = ""
    public init(id: String, name: String, app: String, user: String, lastHere: Date?) {
        (self.id, self.name, self.app, self.user, self.lastHere) = (id, name, app, user, lastHere)
    }

    /// The sign-in of some device's downloads alone.
    public var onlyDownloads: Bool { id.hasPrefix(offlineDownloadSetPrefix) }
}

/// The sign-in an installation's downloads have of their own (OFF-10), which the server lists as a device: how it is named when it is
/// made, and found when it is taken away.
public func downloadsDevice(of installation: String, user: String, on server: Server) -> String {
    let serverID = server.serverId.isEmpty ? server.url.absoluteString : server.serverId
    return offlineDownloadSetDevice(installationDeviceId: installation, serverId: serverID, userId: SignedInDeviceRules.plain(user))
}

/// The devices on a server: all of them for its owner, everybody else's own signed-in ones.
public struct SignedInDevices: Equatable, Sendable {
    public let owner: Bool
    /// Newest first.
    public let devices: [SignedInDevice]
    public init(owner: Bool, devices: [SignedInDevice]) { (self.owner, self.devices) = (owner, devices) }
}

extension JellyfinClient {
    /// Whether the viewer runs the server. Nil when it won't say.
    public func ownsServer(account: Account) async -> Bool? {
        struct Viewer: Decodable {
            struct Policy: Decodable { let IsAdministrator: Bool? }
            let Policy: Policy?
        }
        guard let data = try? await request(account: account, path: "Users/Me", includeUserID: false) else { return nil }
        return try? JSONDecoder().decode(Viewer.self, from: data).Policy?.IsAdministrator == true
    }

    /// `lately`: only those that were here lately. The whole list costs a server about 17 ms a device, a thousand of them 17 seconds.
    public func signedInDevices(account: Account, owner: Bool, lately: Bool = false) async throws -> SignedInDevices {
        let whole = owner && !lately
        let data = try await request(account: account, path: whole ? "Devices" : "Sessions", includeUserID: false)
        let devices = try whole ? SignedInDeviceRules.all(data) : SignedInDeviceRules.lately(data, of: owner ? nil : account.userId)
        return SignedInDevices(owner: owner, devices: SignedInDeviceRules.withDownloads(devices, on: account.server))
    }

    /// Signs the device out on the server, whoever is on it, and its downloads with it. For the server's owner alone.
    public func removeDevice(account: Account, _ device: SignedInDevice) async throws {
        // Its downloads first, whether or not the list named them.
        let downloads = device.onlyDownloads ? [] : [downloadsDevice(of: device.id, user: device.userID, on: account.server)]
        for id in downloads + [device.id] {
            let query = [URLQueryItem(name: "id", value: id)]
            // One that has gone by now, or never was there, is what was asked for.
            do { _ = try await request(account: account, path: "Devices", method: "DELETE", query: query, includeUserID: false) } catch ClientError.server(404) {
                // From Jellyfin 10.
            } catch ClientError.server(400) {
                // Jellyfin 12 says so, and something in front of it may say it too.
                do { _ = try await request(account: account, path: "Devices/Info", query: query, includeUserID: false) } catch ClientError.server(404) { continue }
                throw ClientError.server(400)
            }
        }
    }
}

enum SignedInDeviceRules {
    static func all(_ data: Data) throws -> [SignedInDevice] {
        struct Row: Decodable { let Id, Name, CustomName, AppName, LastUserName, LastUserId, DateLastActivity: String? }
        struct Rows: Decodable { let Items: [Row]? }
        return sorted(try JSONDecoder().decode(Rows.self, from: data).Items?.compactMap {
            device($0.Id, [$0.CustomName, $0.Name], $0.AppName, $0.LastUserName, $0.LastUserId, $0.DateLastActivity)
        } ?? [])
    }

    /// Everybody's, or one viewer's. The server may show a viewer more than their own, such as devices they may control: those are left out.
    static func lately(_ data: Data, of viewer: String?) throws -> [SignedInDevice] {
        struct Row: Decodable { let DeviceId, DeviceName, Client, UserId, UserName, LastActivityDate: String? }
        var seen = Set<String>()
        return sorted(try JSONDecoder().decode([Row].self, from: data).filter { row in viewer.map { row.UserId.map(plain) == plain($0) } ?? (row.UserName?.isEmpty == false) }.compactMap {
            device($0.DeviceId, [$0.DeviceName], $0.Client, $0.UserName, $0.UserId, $0.LastActivityDate)
        }).filter { seen.insert($0.id).inserted }
    }

    static func plain(_ id: String) -> String { id.replacingOccurrences(of: "-", with: "").lowercased() }

    /// Each download sign-in joined to its device, which its id tells. Any other stays a row of its own, as those from older Android and
    /// desktop versions do: a name says too little to sign somebody out by it.
    static func withDownloads(_ devices: [SignedInDevice], on server: Server) -> [SignedInDevice] {
        var left = Dictionary(devices.filter(\.onlyDownloads).map { ($0.id, $0) }) { first, _ in first }
        if left.isEmpty { return devices }
        let homes = devices.filter { !$0.onlyDownloads }.map { home in
            guard let own = left.removeValue(forKey: downloadsDevice(of: home.id, user: home.userID, on: server)) else { return home }
            var home = home
            home.lastHere = [home.lastHere, own.lastHere].compactMap { $0 }.max()
            return home
        }
        return sorted(homes + left.values)
    }

    private static func device(_ id: String?, _ names: [String?], _ app: String?, _ user: String?, _ userID: String?, _ lastHere: String?) -> SignedInDevice? {
        guard let id, !id.isEmpty else { return nil }
        // Names come from strangers, and one goes into a question.
        let name = (names + [app]).map(JoinSession.clean).first { !$0.isEmpty } ?? ""
        var device = SignedInDevice(id: id, name: name, app: app ?? "", user: user ?? "", lastHere: lastHere.flatMap(moment))
        device.userID = plain(userID ?? "")
        return device
    }

    private static func sorted(_ devices: [SignedInDevice]) -> [SignedInDevice] {
        devices.sorted { ($0.lastHere ?? .distantPast) > ($1.lastHere ?? .distantPast) }
    }

    /// Jellyfin writes seven digits after the point, more than Foundation reads.
    static func moment(_ written: String) -> Date? {
        let whole = written.replacingOccurrences(of: #"\.\d+"#, with: "", options: .regularExpression)
        return ISO8601DateFormatter().date(from: whole) ?? ISO8601DateFormatter().date(from: whole + "Z")
    }
}

/// The devices a person is known to be signed in on, and since when somebody has been looking. Kept on each device for itself (JOIN-10).
public struct KnownDevices: Codable, Equatable, Sendable {
    public var ids: [String]
    public let since: Date
    public let whole: Date?
    public init(ids: [String], since: Date, whole: Date? = nil) { (self.ids, self.since, self.whole) = (ids, since, whole) }

    /// The owner's whole list costs the server a while, so once a day; in between, those that were here lately will do.
    public func wantsWhole(now: Date) -> Bool { whole.map { now.timeIntervalSince($0) >= 24 * 3600 } ?? true }

    public mutating func add(_ id: String) { ids = ids.filter { $0 != id } + [id] }

    /// Devices `user` was signed in on since the last look, oldest first, and what to keep; a new one is added once the person has
    /// answered. Only Pictureshow's own and not its downloads' sign-ins: a browser is a new device every time. The first look asks about
    /// nobody. The `whole` list only ever comes to the server's owner. Whoever gets no more than the devices that were here lately
    /// learns for the first thirty days what isn't new.
    public static func news(_ list: SignedInDevices, known: KnownDevices?, here: String, user: String, now: Date, whole: Bool = true) -> (new: [SignedInDevice], known: KnownDevices) {
        let theirs = list.devices.filter { $0.app == "Pictureshow" && !$0.onlyDownloads && $0.id != here && $0.user.caseInsensitiveCompare(user) == .orderedSame }
        let since = known?.since ?? now
        let asks = known?.whole != nil || !whole && now.timeIntervalSince(since) >= 30 * 24 * 3600
        let new = known.map { known in asks ? theirs.filter { !known.ids.contains($0.id) }.reversed() : [] } ?? []
        let fresh = Set(new.map(\.id))
        let there = theirs.map(\.id).filter { !fresh.contains($0) }, thereNow = Set(there)
        // Only the whole list tells which are gone from the server; of those the last ones are kept, in case they come back.
        let others = (known?.ids ?? []).filter { !thereNow.contains($0) }
        return (new, KnownDevices(ids: (whole ? others.suffix(500) : others) + there, since: since, whole: whole ? now : known?.whole))
    }
}
