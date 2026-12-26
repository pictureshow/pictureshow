// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Rejects cross-origin redirects before a request's Authorization reaches another server. A same-origin redirect
/// keeps the Authorization header, which Foundation drops on every redirect (measured on macOS 27.2).
public final class OriginRedirects: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    public override init() { super.init() }
    public func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        guard let origin = task.originalRequest?.url, let target = request.url, ServerURLs.isSameOrigin(origin, target) else { completionHandler(nil); return }
        var redirect = request
        redirect.setValue(task.originalRequest?.value(forHTTPHeaderField: "Authorization"), forHTTPHeaderField: "Authorization")
        completionHandler(redirect)
    }
}

/// An authorized session after the shared target filter and privacy policy have run.
public struct RemotePlaybackTarget: Identifiable, @unchecked Sendable {
    public let reducerValue: [String: Any]
    public var id: String { reducerValue["session"] as? String ?? "" }
    public var name: String { reducerValue["name"] as? String ?? tr("Unnamed device") }
    public var client: String { reducerValue["client"] as? String ?? "" }
    public var sameViewer: Bool { reducerValue["sameViewer"] as? Bool ?? false }
    public var duplicateName: Bool { reducerValue["duplicateName"] as? Bool ?? false }
    public var viewerName: String? { reducerValue["viewerName"] as? String }
    public var playingTitle: String? { (reducerValue["now"] as? [String: Any])?["title"] as? String }
    public var playing: Bool { reducerValue["now"] is [String: Any] }
}

extension JellyfinClient {
    /// No activity-age filter: a quiet persistent socket is still a usable target.
    public func remotePlaybackTargets(account: Account) async throws -> [RemotePlaybackTarget] {
        let data = try await request(server: account.server, path: "Sessions", query: [URLQueryItem(name: "controllableByUserId", value: account.userId)], token: account.accessToken, identity: account.deviceID, timeout: 3)
        guard let sessions = try JSONSerialization.jsonObject(with: data) as? [Any] else { throw ClientError.invalidResponse }
        return try RemoteReducers.targets(sessions, viewer: account.userId, selfDevice: account.deviceID).map { RemotePlaybackTarget(reducerValue: $0) }
    }

    /// A receipt is transport evidence only. The controller reducer confirms playback from observation.
    public func sendRemotePlayback(account: Account, target: RemotePlaybackTarget, operation: String, itemID: String? = nil, ticks: Int64? = nil, index: Int? = nil, level: Int? = nil) async throws -> PlaybackHTTPOutcome {
        var command: [String: Any] = ["op": operation, "items": itemID.map { [$0] } ?? []]
        if let ticks { command["ticks"] = String(ticks) }
        if let index { command["index"] = index }
        if let level { command["level"] = level }
        let wire = try RemoteReducers.request(target: target.reducerValue, command: command)
        if let reason = wire["rejection"] as? String { throw RemoteCommandRefused(reason: reason) }
        guard let requestValue = wire["request"] as? [String: Any], let path = requestValue["path"] as? String, let method = requestValue["method"] as? String, let query = requestValue["query"] as? [String: String] else { throw ClientError.invalidResponse }
        var outcome: PlaybackHTTPOutcome?
        do {
            _ = try await request(account: account, path: path, method: method, query: query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }, body: requestValue["body"] as? [String: Any], includeUserID: false, receipt: { outcome = $0 })
        } catch {
            if let outcome { return outcome }
            throw error
        }
        guard let outcome else { throw ClientError.invalidResponse }
        return outcome
    }
}

/// The shared remote reducer refused a command before anything was sent (e.g. `unsupported`, an invalid index).
public struct RemoteCommandRefused: Error, Equatable {
    public let reason: String
}

extension JellyfinClient {
    /// The server's push socket for this sign-in (REM-02, SyncPlay): ws(s)://<server>/socket. The token goes in the
    /// Authorization header, never the URL: Jellyfin 12 refuses `api_key` there (403, measured), and URLs end up in logs.
    public func socketRequest(account: Account) -> URLRequest? {
        guard let reply = try? RemoteReducers.reduce(suite: "remote-wire", operation: "socket-url", state: [:], event: ["server": account.server.url.absoluteString]),
              let base = reply["url"] as? String, let url = URL(string: base) else { return nil }
        var request = URLRequest(url: url)
        request.setValue(AuthorizationHeader.build(deviceID: account.deviceID, deviceName: deviceName, version: version, token: account.accessToken), forHTTPHeaderField: "Authorization")
        return addingHeaders(to: request)
    }

    /// Tells the server what this device obeys when another viewer's app sends it commands (REM-02/09). Only commands
    /// the app really carries out are listed (REM-PD03): no D-pad or text relay on Apple yet.
    public func postCapabilities(account: Account, remoteEnabled: Bool, commands: [String]) async throws {
        let body = try RemoteReducers.reduce(suite: "remote-wire", operation: "capabilities", state: [:], event: ["enabled": remoteEnabled, "commands": commands])
        _ = try await request(account: account, path: "Sessions/Capabilities/Full", method: "POST", body: body, includeUserID: false)
    }
}

public final class JellyfinClient: @unchecked Sendable {
    public let deviceID: String
    let searchTitleCache = SearchTitleCache()
    let homeShowDates = HomeShowDateCache()
    /// Also for what the player is about to ask of the same server.
    public let session: URLSession
    private var decoder: JSONDecoder { JSONDecoder() }
    private let headers: [String: [CustomHeader]]

    func addingHeaders(to request: URLRequest) -> URLRequest {
        guard let url = request.url else { return request }
        var result = request
        for header in ServerHeaders.forRequest(url.absoluteString, byOrigin: headers) {
            result.setValue(header.value, forHTTPHeaderField: header.name)
        }
        return result
    }

    private let video: @Sendable () -> AppleVideo
    private let hevcTranscodeCapabilities: (@Sendable () async -> DeviceCapabilities?)?
    private let deviceName: String
    private let version: String
    /// Nil with a session of a test's own.
    let who: WhoAnswers?
    private let fields = "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount"
    /// Injected sessions are intended for tests. Production defaults pin redirects to each request's origin.
    // Not shown: default device name sent in the Authorization header.
    public init(deviceID: String, session: URLSession? = nil, video: @escaping @Sendable () -> AppleVideo = { .init() }, deviceName: String = "Apple", version: String = "0.1.0", headers: [String: [CustomHeader]] = [:], who: WhoAnswers? = nil, hevcTranscodeCapabilities: (@Sendable () async -> DeviceCapabilities?)? = nil) {
        self.who = who ?? (session == nil ? SignInGate.who : nil)
        self.deviceID = deviceID; self.video = video; self.deviceName = deviceName; self.version = version
        self.headers = headers
        self.hevcTranscodeCapabilities = hevcTranscodeCapabilities
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 60; configuration.timeoutIntervalForResource = 90
        self.session = session ?? URLSession(configuration: configuration, delegate: OriginRedirects(), delegateQueue: nil)
    }

    public func discover(address: String, timeout: TimeInterval? = nil) async throws -> Server {
        let candidates = try ServerURLs.candidates(address)
        var lastError: Error = ClientError.network
        for url in candidates {
            do {
                let network = NetworkNow.shared.name
                let seconds = timeout ?? (candidates.count == 1 ? 60 : 3)
                let found: Server
                do { found = try await publicInfo(url, timeout: seconds) }
                catch ClientError.moved(let location) {
                    guard let own = ServerURLs.movedToHTTPS(url, path: Self.publicInfoPath, location: location) else { throw ClientError.server(301) }
                    found = try await publicInfo(own, timeout: seconds)
                }
                if ServerURLs.asksFirst(address, url: found.url) { throw ClientError.unencrypted(found.url) }
                await who?.saw(found.url.absoluteString, id: found.id, on: network)
                return found
            } catch is CancellationError { throw CancellationError() }
            catch ClientError.unencrypted(let url) { throw ClientError.unencrypted(url) }
            catch { if case ClientError.network = error { if lastError is ClientError, (lastError as? ClientError) != .network { continue } }; lastError = error }
        }
        throw lastError
    }
    private static let publicInfoPath = "System/Info/Public"
    private func publicInfo(_ url: URL, timeout: TimeInterval) async throws -> Server {
        let data = try await request(server: Server(url: url), path: Self.publicInfoPath, timeout: timeout, tellsWhereTo: true)
        struct Info: Decodable { let ProductName: String; let Version: String; let Id: String; let ServerName: String }
        let info = try decoder.decode(Info.self, from: data)
        guard info.ProductName == "Jellyfin Server" else { throw ClientError.notJellyfin }
        guard Self.supportedVersion(info.Version) else { throw ClientError.unsupportedVersion }
        return Server(url: url, id: info.Id, name: info.ServerName, version: info.Version)
    }
    public static func supportedVersion(_ version: String) -> Bool {
        let parts = version.split(separator: ".").prefix(3).map { $0.prefix(while: { $0.isNumber }) }.map { Int($0) ?? -1 }
        guard parts.count == 3, parts.allSatisfy({ $0 >= 0 }) else { return false }
        return parts.lexicographicallyPrecedes([10, 10, 0]) == false
    }
    public func signIn(server: Server, username: String, password: String) async throws -> Account {
        let data: Data
        do { data = try await request(server: server, path: "Users/AuthenticateByName", method: "POST", body: ["Username": username, "Pw": password]) }
        catch ClientError.server(403) { throw ClientError.accessRefusedAtSignIn }
        return try account(from: data, server: server)
    }
    public func initiateQuickConnect(server: Server) async throws -> QuickConnectState {
        let enabled = try decoder.decode(Bool.self, from: await request(server: server, path: "QuickConnect/Enabled"))
        guard enabled else { throw ClientError.quickConnectDisabled }
        let state = try decoder.decode(QuickConnectState.self, from: await request(server: server, path: "QuickConnect/Initiate", method: "POST"))
        guard state.code.count == 6, state.code.allSatisfy({ $0.isNumber }), !state.secret.isEmpty else { throw ClientError.invalidResponse }
        return state
    }
    public func quickConnectStatus(server: Server, secret: String) async throws -> QuickConnectState {
        try decoder.decode(QuickConnectState.self, from: await request(server: server, path: "QuickConnect/Connect", query: [URLQueryItem(name: "secret", value: secret)]))
    }
    public func authorizeQuickConnect(account: Account, code: String) async throws {
        guard code.count == 6, code.allSatisfy({ $0.isNumber }) else { throw ClientError.invalidResponse }
        let approved = try decoder.decode(Bool.self, from: await request(account: account, path: "QuickConnect/Authorize", method: "POST", query: [URLQueryItem(name: "code", value: code)], includeUserID: false))
        guard approved else { throw ClientError.invalidResponse }
    }
    public func authenticateQuickConnect(server: Server, secret: String) async throws -> Account {
        let data = try await request(server: server, path: "Users/AuthenticateWithQuickConnect", method: "POST", body: ["Secret": secret])
        return try account(from: data, server: server)
    }
    private func account(from data: Data, server: Server) throws -> Account {
        struct AuthUser: Decodable { let Id: String; let Name: String }
        struct Auth: Decodable { let AccessToken: String; let User: AuthUser; let ServerId: String? }
        let auth = try decoder.decode(Auth.self, from: data)
        guard !auth.AccessToken.isEmpty, !auth.User.Id.isEmpty else { throw ClientError.invalidResponse }
        // One set up again has a new id, and the entry it was chosen from still says the old one.
        var server = server
        if let id = auth.ServerId, !id.isEmpty { server.id = id }
        return Account(server: server, userId: auth.User.Id, username: auth.User.Name, accessToken: auth.AccessToken, deviceID: deviceID)
    }
    public func validate(account: Account) async throws {
        _ = try await request(account: account, path: "Users/Me")
    }
    public func logout(account: Account) async throws {
        _ = try await request(account: account, path: "Sessions/Logout", method: "POST")
    }
    public func seriesEpisodes(account: Account, seriesID: String) async throws -> [MediaItem] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Shows/\(ServerURLs.encode(seriesID))/Episodes", query: [URLQueryItem(name: "fields", value: fields)])).items
    }
    public func ancestors(account: Account, itemID: String) async throws -> [MediaItem] {
        try decoder.decode([MediaItem].self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))/Ancestors"))
    }
    public func homePreferencesDocument(account: Account) async throws -> [String: JSONValue] {
        try decoder.decode([String: JSONValue].self, from: await request(account: account, path: "DisplayPreferences/usersettings", query: [URLQueryItem(name: "client", value: "pictureshow")]))
    }
    public func saveHomePreferencesDocument(account: Account, document: [String: JSONValue]) async throws {
        let body = try JSONSerialization.jsonObject(with: JSONEncoder().encode(document)) as! [String: Any]
        _ = try await request(account: account, path: "DisplayPreferences/usersettings", method: "POST", query: [URLQueryItem(name: "client", value: "pictureshow")], body: body)
    }
    /// Metadata endpoints require a parent authorization check before enumerating its facets.
    public func catalogMetadata(account: Account, kind: String, parentID: String) async throws -> Data {
        _ = try await request(account: account, path: "Items/\(ServerURLs.encode(parentID))")
        return try await request(account: account, path: kind == "facets" ? "Items/Filters" : kind.capitalized, query: [URLQueryItem(name: "parentId", value: parentID)])
    }
    public func views(account: Account) async throws -> [MediaItem] { try await page(account: account, path: "UserViews", query: [URLQueryItem(name: "includeHidden", value: "true")]).items }
    public func resume(account: Account) async throws -> [MediaItem] {
        try await page(account: account, path: "UserItems/Resume", query: [URLQueryItem(name: "mediaTypes", value: "Video"), URLQueryItem(name: "limit", value: "24")], fieldList: fields + ",Trickplay").items
    }
    /// `rule` is the viewer's own for Home's row (SET-29); a show's page asks without one.
    public func nextUp(account: Account, seriesID: String? = nil, rule: NextUpRule = .init()) async throws -> [MediaItem] {
        try await page(account: account, path: "Shows/NextUp", query: [URLQueryItem(name: "limit", value: "24"), URLQueryItem(name: "seriesId", value: seriesID)].filter { $0.value != nil }
                       + rule.parameters(now: Date()).sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }, fieldList: fields + ",Trickplay").items
    }
    public func latest(account: Account, parentID: String) async throws -> [MediaItem] {
        // Match the merged server-authoritative browse contract: Items/Latest
        // can include children from an inaccessible parent on Jellyfin 12.
        try await browsePage(account: account, parentID: parentID, limit: 24, sortBy: "DateCreated", descending: true,
                             recursive: true, includeItemTypes: "Movie,Series").items
    }
    public func home(account: Account) async throws -> [HomeRow] {
        try await homeContent(account: account).rows
    }
    /// One failed shelf never hides healthy shelves. Expired sign-in and cancellation still abort the load.
    public func item(account: Account, id: String) async throws -> MediaItem {
        var detail = try decoder.decode(MediaItem.self, from: await request(account: account, path: "Items/\(ServerURLs.encode(id))"))
        guard ["Movie", "Episode", "Video", "Series", "Season", "BoxSet", "Playlist", "Folder", "CollectionFolder"].contains(detail.type) else { return detail }
        // The batch projection is required even for playable titles: Jellyfin 12 can return
        // ambiguous primary UserData. A failed projection must keep freshness-sensitive actions
        // behind Retry rather than publish stale resume/watched state as a successful detail.
        let projected = try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: [URLQueryItem(name: "ids", value: id)]))
        guard let item = projected.items.first(where: { $0.id == id }) else { throw ClientError.invalidResponse }
        detail.userData = item.userData
        return detail
    }
    public func browse(account: Account, parentID: String, startIndex: Int = 0, limit: Int = 60) async throws -> [MediaItem] {
        try await browsePage(account: account, parentID: parentID, startIndex: startIndex, limit: limit).items
    }
    private static func includesBoxSet(_ includeItemTypes: String?) -> Bool {
        includeItemTypes?.split(separator: ",").contains { $0.trimmingCharacters(in: .whitespaces).caseInsensitiveCompare("BoxSet") == .orderedSame } == true
    }
    /// A blank `sortBy` asks for the parent's own order: a playlist's, or a collection's.
    public func browsePage(account: Account, parentID: String, startIndex: Int = 0, limit: Int = 60, sortBy: String = "SortName", descending: Bool = false, recursive: Bool = false, includeItemTypes: String? = nil, ids: [String] = []) async throws -> ItemPage {
        let query: [URLQueryItem]
        if !ids.isEmpty {
            query = [URLQueryItem(name: "ids", value: ids.joined(separator: ",")), URLQueryItem(name: "limit", value: String(min(200,max(1,limit)))), URLQueryItem(name: "enableUserData", value: "true"), URLQueryItem(name: "fields", value: "ChildCount,RecursiveItemCount")]
        } else {
            let itemFields = Self.includesBoxSet(includeItemTypes) ? fields + ",Settings" : fields
            query = [URLQueryItem(name: "parentId", value: parentID), URLQueryItem(name: "recursive", value: String(recursive)), URLQueryItem(name: "includeItemTypes", value: includeItemTypes), URLQueryItem(name: "sortBy", value: sortBy.isEmpty ? nil : sortBy), URLQueryItem(name: "sortOrder", value: sortBy.isEmpty ? nil : descending ? "Descending" : "Ascending"), URLQueryItem(name: "startIndex", value: String(max(0,startIndex))), URLQueryItem(name: "limit", value: String(min(200,max(1,limit)))), URLQueryItem(name: "enableTotalRecordCount", value: "true"), URLQueryItem(name: "fields", value: itemFields)].filter { $0.value != nil }
        }
        return try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: query))
    }
    /// One page of a library grid with the viewer's sort and filters.
    public func libraryPage(account: Account, query: LibraryQuery, startIndex: Int = 0, limit: Int = 100) async throws -> ItemPage {
        let itemFields = query.collectionType == "boxsets" ? fields + ",Settings" : fields
        return try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: query.queryItems(startIndex: startIndex, limit: limit, fields: itemFields)))
    }
    /// Genre names present under a library, for the filter menu.
    public func genres(account: Account, parentID: String) async throws -> [String] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Genres", query: [URLQueryItem(name: "parentId", value: parentID), URLQueryItem(name: "sortBy", value: "SortName")])).items.map(\.name)
    }
    /// Titles like this one, for the detail page.
    public func similar(account: Account, itemID: String, limit: Int = 16) async throws -> [MediaItem] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))/Similar", query: [URLQueryItem(name: "limit", value: String(limit)), URLQueryItem(name: "fields", value: fields)])).items
    }
    /// SET-28: a film's or show's own theme; a season has its show's.
    public func themeSongs(account: Account, itemID: String) async throws -> [MediaItem] {
        try await page(account: account, path: "Items/\(ServerURLs.encode(itemID))/ThemeSongs", query: [URLQueryItem(name: "inheritFromParent", value: "true")]).items
    }
    /// CAT-30: the library's own trailers for a title.
    public func localTrailers(account: Account, itemID: String) async throws -> [MediaItem] {
        try decoder.decode([MediaItem].self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))/LocalTrailers"))
    }
    /// CAT-31: a title's special features (extras).
    public func specialFeatures(account: Account, itemID: String) async throws -> [MediaItem] {
        try decoder.decode([MediaItem].self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))/SpecialFeatures"))
    }
    /// SAVER-01: random movies and series that have a backdrop, with their rating.
    public func screensaverItems(account: Account) async throws -> [MediaItem] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: [URLQueryItem(name: "includeItemTypes", value: "Movie,Series"), URLQueryItem(name: "recursive", value: "true"), URLQueryItem(name: "imageTypes", value: "Backdrop"), URLQueryItem(name: "sortBy", value: "Random"), URLQueryItem(name: "limit", value: "40"), URLQueryItem(name: "fields", value: "OfficialRating")])).items
    }
    /// SAVER-01: the server's rating names and the age each stands for.
    public func parentalRatings(account: Account) async throws -> [ParentalRating] {
        try decoder.decode([ParentalRating].self, from: await request(account: account, path: "Localization/ParentalRatings"))
    }
    /// PHOTO-01: the photos in one folder, in the folder's browse order.
    public func photos(account: Account, parentID: String, sortBy: String, descending: Bool) async throws -> [MediaItem] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: [URLQueryItem(name: "parentId", value: parentID), URLQueryItem(name: "includeItemTypes", value: "Photo"), URLQueryItem(name: "sortBy", value: sortBy), URLQueryItem(name: "sortOrder", value: descending ? "Descending" : "Ascending"), URLQueryItem(name: "limit", value: "1000")])).items
    }
    public func search(account: Account, query: String, kind: SearchKind) async throws -> ItemPage {
        let term = String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(200)).trimmingCharacters(in: .whitespacesAndNewlines)
        guard term.count >= 2 else { return try decoder.decode(ItemPage.self, from: Data("{}".utf8)) }
        var parameters = [URLQueryItem(name: "searchTerm", value: term), URLQueryItem(name: "limit", value: "24")]
        let cardFields = "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount"
        switch kind {
        case .people: break
        // Artists aren't library items: /Items searches them badly, and /Artists is where the music tabs read them.
        case .artists: parameters += [URLQueryItem(name: "enableTotalRecordCount", value: "true"), URLQueryItem(name: "fields", value: cardFields)]
        default:
            let searchFields = kind == .songs ? cardFields + ",SortName,ParentId" : kind == .collections ? cardFields + ",Settings" : cardFields
            parameters += [URLQueryItem(name: "recursive", value: "true"), URLQueryItem(name: "includeItemTypes", value: kind.rawValue), URLQueryItem(name: "enableTotalRecordCount", value: "true"), URLQueryItem(name: "fields", value: searchFields)]
        }
        let path = switch kind { case .people: "Persons"; case .artists: "Artists"; default: "Items" }
        return try decoder.decode(ItemPage.self, from: await request(account: account, path: path, query: parameters))
    }
    public func personItems(account: Account, personID: String, startIndex: Int = 0, limit: Int = 60) async throws -> ItemPage {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items", query: [URLQueryItem(name: "personIds", value: personID), URLQueryItem(name: "recursive", value: "true"), URLQueryItem(name: "includeItemTypes", value: "Movie,Series,Episode"), URLQueryItem(name: "sortBy", value: "ProductionYear,SortName"), URLQueryItem(name: "sortOrder", value: "Descending"), URLQueryItem(name: "startIndex", value: String(max(0,startIndex))), URLQueryItem(name: "limit", value: String(min(200,max(1,limit)))), URLQueryItem(name: "enableTotalRecordCount", value: "true"), URLQueryItem(name: "fields", value: "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount")]))
    }
    /// A mark by hand carries its time: without one the server keeps the date of an older viewing, and a place kept on another
    /// device wins over it. The end of a viewing doesn't: the server would count it twice.
    public func played(account: Account, itemID: String, value: Bool, at: Date? = nil) async throws -> ItemUserData {
        let now = value ? at.map { [URLQueryItem(name: "datePlayed", value: $0.formatted(.iso8601))] } ?? [] : []
        return try decoder.decode(ItemUserData.self, from: await request(account: account, path: "UserPlayedItems/\(ServerURLs.encode(itemID))", method: value ? "POST" : "DELETE", query: now))
    }
    public func favorite(account: Account, itemID: String, value: Bool) async throws -> ItemUserData { try decoder.decode(ItemUserData.self, from: await request(account: account, path: "UserFavoriteItems/\(ServerURLs.encode(itemID))", method: value ? "POST" : "DELETE")) }
    /// HOME-32: moves the resume point and nothing else: played, the play count and the dates stay as they are.
    public func resumePoint(account: Account, itemID: String, positionTicks: Int64) async throws {
        _ = try await request(account: account, path: "UserItems/\(ServerURLs.encode(itemID))/UserData", method: "POST",
                              body: ["PlaybackPositionTicks": positionTicks])
    }
    public func publicUsers(server: Server) async throws -> [PublicUser] { try decoder.decode([PublicUser].self, from: await request(server: server, path: "Users/Public")) }
    public func quickConnectEnabled(server: Server) async throws -> Bool { try decoder.decode(Bool.self, from: await request(server: server, path: "QuickConnect/Enabled")) }
    public func configuration(account: Account) async throws -> UserConfiguration {
        struct Response: Decodable { let Configuration: [String:JSONValue] }
        let data = try await request(account: account, path: "Users/\(ServerURLs.encode(account.userId))", includeUserID: false)
        return UserConfiguration(fields: try decoder.decode(Response.self, from: data).Configuration)
    }
    public func saveConfiguration(account: Account, configuration: UserConfiguration) async throws {
        let data = try JSONEncoder().encode(configuration.fields)
        let fields = try JSONSerialization.jsonObject(with: data) as! [String:Any]
        _ = try await request(account: account, path: "Users/Configuration", method: "POST", body: fields)
    }
    public func playbackExtras(account: Account, itemID: String) async throws -> MediaItem { try decoder.decode(MediaItem.self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))", query: [URLQueryItem(name: "fields", value: "Chapters,Trickplay")])) }
    /// PLAY-36: what the server wants shown before a film. Nothing on most servers; a plugin adds them.
    public func intros(account: Account, itemID: String) async throws -> [MediaItem] {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: "Items/\(ServerURLs.encode(itemID))/Intros")).items
    }
    public func segments(account: Account, itemID: String) async throws -> [MediaSegment] {
        struct Page: Decodable { let Items: [MediaSegment] }
        return try decoder.decode(Page.self, from: await request(account: account, path: "MediaSegments/\(ServerURLs.encode(itemID))")).Items
    }
    public func nextEpisode(account: Account, item: MediaItem) async throws -> MediaItem? {
        guard item.type == "Episode", let series = item.seriesId, !series.isEmpty else { return nil }
        let page = try decoder.decode(ItemPage.self, from: await request(account: account, path: "Shows/\(ServerURLs.encode(series))/Episodes", query: [URLQueryItem(name: "adjacentTo", value: item.id), URLQueryItem(name: "isMissing", value: "false"), URLQueryItem(name: "enableUserData", value: "true"), URLQueryItem(name: "fields", value: "Overview")]))
        return PlaybackExtras.adjacentEpisode(current: item, items: page.items)
    }
    public func chapterImageURL(account: Account, itemID: String, index: Int, tag: String) -> URL? { try? ServerURLs.endpoint(account.server, path: "Items/\(ServerURLs.encode(itemID))/Images/Chapter/\(index)", query: [URLQueryItem(name: "tag", value: tag), URLQueryItem(name: "maxWidth", value: "320")]) }
    public func trickplaySheetURL(account: Account, itemID: String, mediaSourceID: String, width: Int, sheet: Int) -> URL? { try? ServerURLs.endpoint(account.server, path: "Videos/\(ServerURLs.encode(itemID))/Trickplay/\(width)/\(sheet).jpg", query: [URLQueryItem(name: "mediaSourceId", value: mediaSourceID)]) }
    public func seasons(account: Account, seriesID: String) async throws -> [MediaItem] {
        try await page(account: account, path: "Shows/\(ServerURLs.encode(seriesID))/Seasons").items
    }
    public func episodes(account: Account, seriesID: String, seasonID: String) async throws -> [MediaItem] {
        try await page(account: account, path: "Shows/\(ServerURLs.encode(seriesID))/Episodes", query: [URLQueryItem(name: "seasonId", value: seasonID)], fieldList: fields + ",Trickplay").items
    }
    func page(account: Account, path: String, query: [URLQueryItem] = [], fieldList: String? = nil) async throws -> ItemPage {
        try decoder.decode(ItemPage.self, from: await request(account: account, path: path, query: query + [URLQueryItem(name: "fields", value: fieldList ?? fields)]))
    }
    public func imageURL(account: Account, item: MediaItem, maxWidth: Int = 600, maxHeight: Int? = nil, wide: Bool = false) -> URL? {
        guard !item.withholdsContainerArt else { return nil }
        guard let ref = item.cardImage(wide: wide) else { return nil }
        let imageID = ref.itemId, type = ref.type, tag = ref.tag
        let image = try? ServerURLs.endpoint(account.server, path: "Items/\(ServerURLs.encode(imageID))/Images/\(type)", query: [URLQueryItem(name: "tag", value: tag), URLQueryItem(name: "maxWidth", value: String(max(1, maxWidth)))] + (maxHeight.map { [URLQueryItem(name: "maxHeight", value: String(max(1, $0)))] } ?? []) + [URLQueryItem(name: "quality", value: "85")])
        guard let image, var parts = URLComponents(url: image, resolvingAgainstBaseURL: false) else { return nil }
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "%20", with: "+")
        return parts.url
    }
    /// A sheet can be much larger than its visible tile. Stop before an unbounded response enters memory.
    public func trickplayData(account: Account, url: URL, limit: Int = 8 * 1024 * 1024) async throws -> Data {
        guard ServerURLs.isSameOrigin(account.server.url, url) else { throw ClientError.unsafeStreamURL }
        var request = URLRequest(url: url)
        request.setValue(AuthorizationHeader.build(deviceID: account.deviceID, deviceName: deviceName, version: version, token: account.accessToken), forHTTPHeaderField: "Authorization")
        if let who { try await SignInGate.pass(account.server, token: account.accessToken, who) }
        let (bytes, response) = try await session.bytes(for: addingHeaders(to: request))
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              http.expectedContentLength <= limit else { throw ClientError.invalidResponse }
        var data = Data()
        if http.expectedContentLength > 0 { data.reserveCapacity(Int(http.expectedContentLength)) }
        for try await byte in bytes {
            if data.count >= limit { throw ClientError.invalidResponse }
            data.append(byte)
        }
        return data
    }

    /// Authenticates artwork only within this account's server origin, including redirects.
    public func imageData(account: Account, url: URL) async throws -> Data {
        guard ServerURLs.isSameOrigin(account.server.url, url) else { throw ClientError.unsafeStreamURL }
        var request = URLRequest(url: ServerURLs.strippingCredentials(url), cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        request.setValue(AuthorizationHeader.build(deviceID: account.deviceID, deviceName: deviceName, version: version, token: account.accessToken), forHTTPHeaderField: "Authorization")
        request.setValue("image/*", forHTTPHeaderField: "Accept")
        let asked = request
        return try await PictureData.ask { try await responseData(for: asked, server: account.server, token: account.accessToken) }
    }
    public func prepare(account: Account, itemID: String, startTicks: Int64 = 0, audioIndex: Int? = nil, subtitleIndex: Int? = nil, forceTranscode: Bool = false, mediaSourceID: String? = nil, preferences: PlaybackPreferences = PlaybackPreferences(), conversion: ConversionChoices = .init(), maxAudioChannels: Int? = nil, forceHLS: Bool = false, externalTextSubtitle: Bool = false, forceAVCTranscode: Bool = false) async throws -> PlayDecision {
        let videoSubtitle = externalTextSubtitle ? -1 : subtitleIndex
        // SET-34: what the viewer has the server convert although this device could play it.
        let asIs = conversion.allows(audio: false, requireVideoStreamCopy: false)
        let forceAVC = forceTranscode || forceAVCTranscode
        let video = video()
        // Preserve the original Direct negotiation, including every codec profile.
        // Narrow HEVC output constraints belong only to the later transcode request.
        var body = PlaybackRequests.body(userID: account.userId, profile: AppleProfile.json(video: video, maxStreamingBitrate: preferences.maxStreamingBitrate, forceAVCTranscode: forceAVC, maxAudioChannels: maxAudioChannels, conversion: conversion), maxStreamingBitrate: preferences.maxStreamingBitrate, startTicks: max(0,startTicks), mediaSourceID: mediaSourceID, audioIndex: audioIndex, subtitleIndex: videoSubtitle, enableDirectPlay: !forceAVC && !forceHLS && asIs.directPlay && (videoSubtitle ?? -1) < 0, enableDirectStream: false, allowVideoStreamCopy: !forceAVC && asIs.copyVideo && (videoSubtitle ?? -1) < 0, allowAudioStreamCopy: !forceAVC, alwaysBurnIn: true)
        if let maxAudioChannels { body["MaxAudioChannels"] = min(6, maxAudioChannels) }
        var baseline = try await negotiate(account: account, itemID: itemID, body: body, startTicks: startTicks, mediaSourceID: mediaSourceID, audioIndex: audioIndex, subtitleIndex: subtitleIndex)
        baseline.transcodeReasons = video.settled(baseline.transcodeReasons, source: baseline.source)
        // What the server copies is the film itself: nothing it could encode comes near that.
        let copied = !forceAVC && asIs.copyVideo && AppleVideo.copiesPicture(baseline.transcodeReasons)
        baseline.copiesPicture = baseline.method == .transcode && copied && !baseline.isLive
        // A channel without a reason may be a copy, which a smaller size would turn into an encode.
        if baseline.method == .transcode, !copied, !baseline.isLive || !baseline.transcodeReasons.isEmpty { baseline.url = Self.fullHD(baseline.url) }
        // The server drops the copy flags from the address it answers with, so "every video" is put back there.
        if !asIs.copyVideo, let converted = Self.disableStreamCopy(baseline) { baseline = converted }
        if forceAVC {
            guard baseline.method == .transcode, let fallback = Self.disableStreamCopy(baseline) else { throw ClientError.noCompatibleSource }
            // An opaque URL remains the original H264-only negotiation contract.
            // Reject explicit contradictory codec output without requiring new URL fields.
            if let codec = Self.videoCodec(fallback), codec != "h264" { throw ClientError.noCompatibleSource }
            return fallback
        }
        // A live source is already open (and holds a tuner); a second negotiation could open another.
        guard conversion.format != .h264, baseline.method == .transcode, !copied, !baseline.isLive, let provider = hevcTranscodeCapabilities,
              let capabilities = await provider(), conversion.format == .hevc || ReferenceDeviceProfile.prefersHevcTranscode(capabilities),
              let sourceID = baseline.source.id, !sourceID.isEmpty else { return baseline }
        do {
            var preferredBody = PlaybackRequests.body(userID: account.userId,
                profile: AppleProfile.json(video: video, maxStreamingBitrate: preferences.maxStreamingBitrate, hevcTranscodeCapabilities: capabilities, maxAudioChannels: maxAudioChannels, conversion: conversion),
                maxStreamingBitrate: preferences.maxStreamingBitrate, startTicks: max(0,startTicks), mediaSourceID: sourceID,
                audioIndex: audioIndex, subtitleIndex: videoSubtitle, enableDirectPlay: false, enableDirectStream: false,
                allowVideoStreamCopy: false, allowAudioStreamCopy: false, alwaysBurnIn: true)
            if let maxAudioChannels { preferredBody["MaxAudioChannels"] = min(6, maxAudioChannels) }
            let selected = try await negotiate(account: account, itemID: itemID, body: preferredBody, startTicks: startTicks,
                                               mediaSourceID: sourceID, audioIndex: audioIndex, subtitleIndex: subtitleIndex)
            // PlaybackInfo does not serialize all copy flags. Set them on the actual
            // HLS request too, then require every advertised output bound to survive.
            guard let preferred = Self.disableStreamCopy(selected), AppleHEVCTranscoding.isBounded(preferred) else { return baseline }
            return preferred
        } catch is CancellationError { throw CancellationError() }
        catch ClientError.invalidCredentials { throw ClientError.invalidCredentials }
        catch { return baseline }
    }
    /// A picture the server encodes is no larger than 1080p, upright or not: 4K is shown only as it is.
    private static func fullHD(_ url: URL) -> URL {
        guard var parts = URLComponents(url: url, resolvingAgainstBaseURL: false), var items = parts.queryItems else { return url }
        for name in ["MaxWidth", "MaxHeight"] {
            guard let place = items.firstIndex(where: { $0.name.caseInsensitiveCompare(name) == .orderedSame }),
                  let value = items[place].value.flatMap(Int.init), value > 1920 else { continue }
            items[place].value = "1920"
        }
        parts.queryItems = items
        return parts.url ?? url
    }
    private static func videoCodec(_ decision: PlayDecision) -> String? {
        let items = URLComponents(url: decision.url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        let codecs = items.filter { $0.name.caseInsensitiveCompare("VideoCodec") == .orderedSame }
        return codecs.count == 1 ? codecs.first?.value?.lowercased() : nil
    }
    private static func disableStreamCopy(_ decision: PlayDecision) -> PlayDecision? {
        guard decision.method == .transcode, var components = URLComponents(url: decision.url, resolvingAgainstBaseURL: false) else { return nil }
        let items = components.queryItems ?? []
        var names = Set<String>()
        guard items.allSatisfy({ $0.value != nil && names.insert($0.name.lowercased()).inserted }) else { return nil }
        let flags = ["allowvideostreamcopy", "allowaudiostreamcopy", "enableautostreamcopy"]
        components.queryItems = items.filter { !flags.contains($0.name.lowercased()) } + [
            URLQueryItem(name: "AllowVideoStreamCopy", value: "false"), URLQueryItem(name: "AllowAudioStreamCopy", value: "false"),
            URLQueryItem(name: "EnableAutoStreamCopy", value: "false")]
        guard let url = components.url else { return nil }
        var result = decision; result.url = url
        return result
    }
    /// The portable reference profile uses the same wire negotiation as the Apple runtime. Only profile
    /// construction and deliberate platform request flags differ; source binding and decisions are shared.
    public func prepareReference(account: Account, itemID: String, capabilities: DeviceCapabilities, startMs: Int64 = 0, mediaSourceID: String? = nil, audioIndex: Int? = nil, subtitleIndex: Int? = nil, enableDirectPlay: Bool = true, enableDirectStream: Bool = true, allowVideoStreamCopy: Bool = true, allowAudioStreamCopy: Bool = true, requireVideoStreamCopy: Bool = false) async throws -> PlayDecision {
        let body = PlaybackRequests.body(userID: account.userId, profile: ReferenceDeviceProfile.build(capabilities), maxStreamingBitrate: capabilities.settings?.maxStreamingBitrate ?? 200_000_000, startTicks: startMs * 10_000, mediaSourceID: mediaSourceID, audioIndex: audioIndex, subtitleIndex: subtitleIndex, enableDirectPlay: enableDirectPlay, enableDirectStream: enableDirectStream, allowVideoStreamCopy: allowVideoStreamCopy, allowAudioStreamCopy: allowAudioStreamCopy)
        let decision = try await negotiate(account: account, itemID: itemID, body: body, startTicks: startMs * 10_000, mediaSourceID: mediaSourceID, audioIndex: audioIndex, subtitleIndex: subtitleIndex)
        if requireVideoStreamCopy { guard let recovered = PlaybackRecovery.preserveVideo(decision, subtitleIndex: subtitleIndex) else { throw ClientError.noCompatibleSource }; return recovered }
        return decision
    }
    private func negotiate(account: Account, itemID: String, body originalBody: [String:Any], startTicks: Int64, mediaSourceID: String?, audioIndex: Int?, subtitleIndex: Int?) async throws -> PlayDecision {
        var body = originalBody
        let path = "Items/\(ServerURLs.encode(itemID))/PlaybackInfo"
        var info = try decoder.decode(PlaybackInfo.self, from: await request(account: account, path: path, method: "POST", body: body, includeUserID: false))
        var boundSourceID = mediaSourceID
        // No URL from the discovery response is opened, so this step cannot start an encoder.
        // Retain the bound response's session for reports and account-scoped encoder cleanup.
        if mediaSourceID == nil, audioIndex != nil || subtitleIndex != nil, info.errorCode == nil {
            let preferred = info.mediaSources.first { $0.supportsDirectPlay || $0.supportsDirectStream || !($0.transcodingUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? info.mediaSources.first
            if let id = preferred?.id, !id.isEmpty {
                boundSourceID = id; body["MediaSourceId"] = id
                info = try decoder.decode(PlaybackInfo.self, from: await request(account: account, path: path, method: "POST", body: body, includeUserID: false))
            }
        }
        let owned = try await openLiveSourceIfNeeded(account: account, itemID: itemID, path: path, body: &body, info: &info, boundSourceID: &boundSourceID)
        do {
            var decision = try PlayDecisions.decide(account: account, itemID: itemID, response: info, startTicks: startTicks, audioIndex: audioIndex, subtitleIndex: subtitleIndex, mediaSourceID: boundSourceID, deviceName: deviceName, version: version)
            decision.ownedLiveStreamId = owned
            return decision
        } catch {
            // An unplayable opened source must not keep holding a tuner.
            if let owned { try? await closeLiveStream(account: account, liveStreamID: owned) }
            throw error
        }
    }
    private struct OpenedLiveStream: Decodable {
        let mediaSource: MediaSource
        enum CodingKeys: String, CodingKey { case mediaSource = "MediaSource" }
    }
    /// Live TV (LIVE-04): PlaybackInfo is asked with AutoOpenLiveStream=false, so a source that RequiresOpening is opened
    /// here exactly once with its OpenToken. The opened source is authoritative and replaces the listed ones. Returns the
    /// live stream id this client owns (RequiresClosing), which the caller closes when playback ends.
    private func openLiveSourceIfNeeded(account: Account, itemID: String, path: String, body: inout [String:Any], info: inout PlaybackInfo, boundSourceID: inout String?) async throws -> String? {
        guard info.errorCode == nil else { return nil }
        func blank(_ value: String?) -> Bool { (value ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        let bound = boundSourceID
        let source = info.mediaSources.first { (bound == nil || $0.id == bound) && ($0.requiresOpening || $0.supportsDirectPlay || $0.supportsDirectStream || !blank($0.transcodingUrl)) }
        var owned: String?
        if let source, source.requiresOpening, blank(source.liveStreamId) {
            guard let token = source.openToken, !blank(token) else { throw ClientError.invalidResponse }
            var open: [String:Any] = ["OpenToken": token, "DirectPlayProtocols": ["Http"], "ItemId": itemID, "UserId": account.userId,
                                      "EnableDirectPlay": body["EnableDirectPlay"] as? Bool ?? true, "EnableDirectStream": body["EnableDirectStream"] as? Bool ?? true,
                                      "AlwaysBurnInSubtitleWhenTranscoding": body["AlwaysBurnInSubtitleWhenTranscoding"] as? Bool ?? false]
            for key in ["DeviceProfile", "MaxStreamingBitrate", "StartTimeTicks", "AudioStreamIndex", "SubtitleStreamIndex", "MaxAudioChannels"] {
                if let value = body[key] { open[key] = value }
            }
            if let session = info.playSessionId { open["PlaySessionId"] = session }
            let live = try decoder.decode(OpenedLiveStream.self, from: await request(account: account, path: "LiveStreams/Open", method: "POST", body: open, includeUserID: false)).mediaSource
            guard let liveID = live.liveStreamId, !blank(liveID) else { throw ClientError.invalidResponse }
            owned = live.requiresClosing ? liveID : nil
            info.mediaSources = [live]
            boundSourceID = live.id
        } else if let source, (body["AutoOpenLiveStream"] as? Bool) == true, source.requiresClosing {
            owned = source.liveStreamId
        }
        // A live source may only publish its audio list after Open. Ask again for the same open stream (never a second
        // tuner) with a real audio track, so a "no default audio" answer does not become a silent transcode.
        let current = boundSourceID
        if let live = info.mediaSources.first(where: { current == nil || $0.id == current }), !blank(live.liveStreamId),
           (live.defaultAudioStreamIndex ?? 0) < 0, body["AudioStreamIndex"] == nil {
            let audio = PlaybackSelection.defaultStream(streams: live.mediaStreams, type: "Audio", serverIndex: nil)
            if audio >= 0 {
                if let id = live.id { body["MediaSourceId"] = id }
                body["LiveStreamId"] = live.liveStreamId
                body["AudioStreamIndex"] = audio
                do {
                    info = try decoder.decode(PlaybackInfo.self, from: await request(account: account, path: path, method: "POST", body: body, includeUserID: false))
                } catch {
                    if let owned { try? await closeLiveStream(account: account, liveStreamID: owned) }
                    throw error
                }
                info.mediaSources = info.mediaSources.map { item in
                    var item = item
                    if item.id == current, (item.defaultAudioStreamIndex ?? 0) < 0 { item.defaultAudioStreamIndex = audio }
                    return item
                }
            }
        }
        return owned
    }
    /// Releases a live stream this client opened. A stopped report may already have closed it, so 404 counts as closed.
    public func closeLiveStream(account: Account, liveStreamID: String) async throws {
        do {
            _ = try await request(account: account, path: "LiveStreams/Close", method: "POST", query: [URLQueryItem(name: "liveStreamId", value: liveStreamID)], includeUserID: false)
        } catch ClientError.server(404) { }
    }
    public func sendReport(account: Account, kind: String, body: [String:Any]) async throws {
        let paths = ["start":"Sessions/Playing", "progress":"Sessions/Playing/Progress", "stopped":"Sessions/Playing/Stopped"]
        guard let path = paths[kind] else { throw ClientError.invalidResponse }
        _ = try await request(account: account, path: path, method: "POST", body: body, includeUserID: false)
    }
    /// One attempt, including failures, returns fixed transport metadata without logging private request data.
    public func sendReportAttempt(account: Account, kind: String, body: [String:Any]) async -> PlaybackHTTPOutcome {
        let begin = DispatchTime.now().uptimeNanoseconds
        let paths = ["start":"Sessions/Playing", "progress":"Sessions/Playing/Progress", "stop":"Sessions/Playing/Stopped"]
        guard let path = paths[kind] else { return .init(status: nil, failure: "invalidresponse", elapsedMs: 0) }
        var outcome: PlaybackHTTPOutcome?
        do {
            _ = try await request(account: account, path: path, method: "POST", body: body, includeUserID: false,
                                  receipt: { outcome = $0 })
        } catch { }
        return outcome ?? .init(status: nil, failure: Task.isCancelled ? "cancelled" : "invalidresponse",
                                 elapsedMs: Int64((DispatchTime.now().uptimeNanoseconds - begin) / 1_000_000))
    }
    public func reportStart(account: Account, decision: PlayDecision, positionTicks: Int64, paused: Bool = false, isMuted: Bool? = nil) async throws { try await sendReport(account: account, kind: "start", body: PlaybackReports.progress(decision: decision, positionTicks: max(0,positionTicks), paused: paused, audioIndex: decision.audioIndex, subtitleIndex: decision.subtitleIndex, isMuted: isMuted ?? (decision.audioIndex == -1))) }
    public func reportProgress(account: Account, decision: PlayDecision, positionTicks: Int64, paused: Bool = false, isMuted: Bool? = nil) async throws { try await sendReport(account: account, kind: "progress", body: PlaybackReports.progress(decision: decision, positionTicks: max(0,positionTicks), paused: paused, audioIndex: decision.audioIndex, subtitleIndex: decision.subtitleIndex, isMuted: isMuted ?? (decision.audioIndex == -1))) }
    /// The last word on a viewing, so one that is lost is said once more (PLAY-20).
    public func reportStopped(account: Account, decision: PlayDecision, positionTicks: Int64, failed: Bool = false) async throws {
        let body = PlaybackReports.stopped(decision: decision, positionTicks: max(0,positionTicks), failed: failed)
        do { try await sendReport(account: account, kind: "stopped", body: body) }
        catch where !(error is CancellationError) { try await sendReport(account: account, kind: "stopped", body: body) }
    }
    /// Says that a conversion is still wanted, and nothing about the viewer: the server ends one it hasn't heard about for a
    /// minute, and a viewing that hasn't played yet sends no progress.
    public func keepEncoding(account: Account, decision: PlayDecision) async throws {
        guard decision.method == .transcode, let id = decision.playSessionId else { return }
        _ = try await request(account: account, path: "Sessions/Playing/Ping", method: "POST", query: [URLQueryItem(name: "playSessionId", value: id)], includeUserID: false)
    }
    public func stopEncoding(account: Account, decision: PlayDecision, timeout: TimeInterval = 60) async throws { guard decision.method == .transcode, let id = decision.playSessionId else { return }; try await stopEncoding(account: account, playSessionID: id, timeout: timeout) }
    public func stopEncoding(account: Account, playSessionID: String, timeout: TimeInterval = 60) async throws {
        _ = try await request(account: account, path: "Videos/ActiveEncodings", method: "DELETE", query: [URLQueryItem(name: "deviceId", value: account.deviceID), URLQueryItem(name: "playSessionId", value: playSessionID)], includeUserID: false, timeout: timeout)
    }
    func request(account: Account, path: String, method: String = "GET", query: [URLQueryItem] = [], body: [String:Any]? = nil, includeUserID: Bool = true, data: Data? = nil, type: String? = nil, timeout: TimeInterval = 60, receipt: ((PlaybackHTTPOutcome) -> Void)? = nil) async throws -> Data {
        try await request(server: account.server, path: path, method: method, query: query + (includeUserID ? [URLQueryItem(name: "userId", value: account.userId)] : []), body: body, data: data, type: type, token: account.accessToken, identity: account.deviceID, timeout: timeout, receipt: receipt)
    }
    func request(server: Server, path: String, method: String = "GET", query: [URLQueryItem] = [], body: [String:Any]? = nil, data: Data? = nil, type: String? = nil, token: String? = nil, identity: String? = nil, timeout: TimeInterval = 60, tellsWhereTo: Bool = false, receipt: ((PlaybackHTTPOutcome) -> Void)? = nil) async throws -> Data {
        let url = try ServerURLs.endpoint(server, path: path, query: query)
        var request = URLRequest(url: url, timeoutInterval: timeout)
        request.httpMethod = method
        request.setValue(AuthorizationHeader.build(deviceID: identity ?? deviceID, deviceName: deviceName, version: version, token: token), forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body { request.httpBody = try JSONSerialization.data(withJSONObject: body); request.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        if let data { request.httpBody = data; request.setValue(type, forHTTPHeaderField: "Content-Type") }
        return try await responseData(for: request, server: server, token: token, tellsWhereTo: tellsWhereTo, receipt: receipt)
    }
    private func responseData(for request: URLRequest, server: Server, token: String?, tellsWhereTo: Bool = false, receipt: ((PlaybackHTTPOutcome) -> Void)? = nil) async throws -> Data {
        let begin = DispatchTime.now().uptimeNanoseconds
        var status: Int?, failure = "none"
        defer { receipt?(.init(status: status, failure: failure,
                              elapsedMs: Int64((DispatchTime.now().uptimeNanoseconds - begin) / 1_000_000))) }
        if let who {
            do {
                if let token, !token.isEmpty { try await SignInGate.pass(server, token: token, who) }
                // From a saved card, with a password or a code on its way: that server's id too. One just typed has none yet.
                else if !server.id.isEmpty { try await SignInGate.meet(server, who) }
            } catch { failure = error is CancellationError ? "cancelled" : "network"; throw error }
        }
        let data: Data; let response: URLResponse
        do { (data, response) = try await session.data(for: addingHeaders(to: request)) }
        catch {
            let code = (error as? URLError)?.code
            failure = Task.isCancelled || code == .cancelled ? "cancelled" : code == .timedOut ? "timeout" : "network"
            if Task.isCancelled { throw CancellationError() }; throw ClientError.network
        }
        guard let http = response as? HTTPURLResponse else { failure = "invalidresponse"; throw ClientError.invalidResponse }
        status = http.statusCode
        guard let responseURL = http.url, ServerURLs.isSameOrigin(server.url, responseURL) else { failure = "invalidresponse"; throw ClientError.unsafeStreamURL }
        if http.statusCode == 401 { failure = "http"; throw ClientError.invalidCredentials }
        if tellsWhereTo, [301, 302, 303, 307, 308].contains(http.statusCode), let place = http.value(forHTTPHeaderField: "Location") { throw ClientError.moved(place) }
        guard (200..<300).contains(http.statusCode) else { failure = "http"; throw ClientError.server(http.statusCode) }
        return data
    }
}

// SyncPlay HTTP (spec/features/syncplay.md). Bodies are sent exactly as SyncRequest renders them, so 64-bit ticks keep
// their lexemes.
extension JellyfinClient {
    /// One viewer-scoped SyncPlay POST. Only a 2xx is `.ok`; a status is reported as `.http`, anything else `.failed`.
    public func syncPlay(account: Account, _ sync: SyncRequest) async -> SyncPostOutcome {
        do {
            var request = URLRequest(url: try ServerURLs.endpoint(account.server, path: sync.path, query: []), timeoutInterval: 15)
            request.httpMethod = "POST"
            request.setValue(AuthorizationHeader.build(deviceID: account.deviceID, deviceName: deviceName, version: version, token: account.accessToken), forHTTPHeaderField: "Authorization")
            if let body = sync.body {
                request.httpBody = Data(body.rendered.utf8)
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }
            _ = try await responseData(for: request, server: account.server, token: account.accessToken)
            return .ok
        } catch ClientError.server(let code) {
            return .http(code)
        } catch ClientError.invalidCredentials {
            return .http(401)
        } catch {
            return .failed
        }
    }

    /// The groups this viewer may see. Malformed rows are dropped rather than shown half-parsed.
    public func syncPlayGroups(account: Account) async throws -> [SyncGroup] {
        let data = try await request(account: account, path: "SyncPlay/List", includeUserID: false)
        guard let rows = try SyncJSON.parse(data).items else { throw ClientError.invalidResponse }
        return rows.compactMap { try? SyncPlay.parseGroup($0) }
    }

    /// One GetUtcTime exchange as UTC milliseconds (reception, transmission).
    public func serverUtcTime(account: Account) async throws -> (receivedMillis: Int64, transmittedMillis: Int64) {
        let data = try await request(server: account.server, path: "GetUtcTime", token: account.accessToken, identity: account.deviceID, timeout: 5)
        let value = try SyncJSON.parse(data)
        guard let received = value["RequestReceptionTime"]?.content.flatMap(SyncPlay.timestampMillis),
              let sent = value["ResponseTransmissionTime"]?.content.flatMap(SyncPlay.timestampMillis) else { throw ClientError.invalidResponse }
        return (received, sent)
    }

    /// The current viewer's `Policy.SyncPlayAccess` (CreateAndJoinGroups, JoinGroups or None).
    public func syncPlayAccess(account: Account) async throws -> String {
        let data = try await request(account: account, path: "Users/Me", includeUserID: false)
        guard let policy = (try JSONSerialization.jsonObject(with: data) as? [String: Any])?["Policy"] as? [String: Any],
              let access = policy["SyncPlayAccess"] as? String else { throw ClientError.invalidResponse }
        return access
    }
}
