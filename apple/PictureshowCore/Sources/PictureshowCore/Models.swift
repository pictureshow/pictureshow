// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct Server: Codable, Equatable, Sendable {
    public var url: URL
    public var id: String
    public var name: String
    public var version: String
    public init(url: URL, id: String = "", name: String = "Jellyfin", version: String = "") {
        self.url = url; self.id = id; self.name = name; self.version = version
    }
    /// The server's own id. The app's `Identifiable` conformance shadows `id` with the URL, so app code reads this.
    public var serverId: String { id }
}

public struct Account: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public var server: Server
    public var userId: String
    public var username: String
    public var accessToken: String
    public var deviceID: String
    public var signedOut: Bool = false
    public init(server: Server, userId: String, username: String, accessToken: String, deviceID: String) {
        self.server = server; self.userId = userId; self.username = username
        self.accessToken = accessToken; self.deviceID = deviceID
    }
    enum CodingKeys: String, CodingKey { case server, userId, username, accessToken, deviceID, signedOut }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        server = try c.decode(Server.self, forKey: .server)
        userId = try c.decode(String.self, forKey: .userId)
        username = try c.decode(String.self, forKey: .username)
        accessToken = try c.decode(String.self, forKey: .accessToken)
        deviceID = try c.decode(String.self, forKey: .deviceID)
        signedOut = try c.decodeIfPresent(Bool.self, forKey: .signedOut) ?? false
    }
    public var description: String { "Account(userId=\(userId), accessToken=REDACTED)" }
    public var debugDescription: String { description }
}

public struct QuickConnectState: Decodable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let secret: String
    public let code: String
    public let authenticated: Bool
    enum CodingKeys: String, CodingKey { case secret = "Secret", code = "Code", authenticated = "Authenticated" }
    public var description: String { "QuickConnectState(REDACTED)" }
    public var debugDescription: String { description }
}

public struct ItemUserData: Codable, Equatable, Sendable {
    public var playbackPositionTicks: Int64
    public var lastPlayedDate: String?
    public var played: Bool
    public var isFavorite: Bool
    public var playedPercentage: Double?
    public var unplayedItemCount: Int?
    public var playCount: Int?
    public init(playbackPositionTicks: Int64 = 0, played: Bool = false, isFavorite: Bool = false, playedPercentage: Double? = nil, unplayedItemCount: Int? = nil, playCount: Int? = nil) {
        self.playbackPositionTicks = playbackPositionTicks; self.played = played; self.isFavorite = isFavorite
        self.playedPercentage = playedPercentage; self.unplayedItemCount = unplayedItemCount; self.playCount = playCount
    }
    enum CodingKeys: String, CodingKey { case lastPlayedDate = "LastPlayedDate", playbackPositionTicks = "PlaybackPositionTicks", played = "Played", isFavorite = "IsFavorite", playedPercentage = "PlayedPercentage", unplayedItemCount = "UnplayedItemCount", playCount = "PlayCount" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        lastPlayedDate = try c.decodeIfPresent(String.self, forKey: .lastPlayedDate)
        playbackPositionTicks = try c.decodeIfPresent(Int64.self, forKey: .playbackPositionTicks) ?? 0
        played = try c.decodeIfPresent(Bool.self, forKey: .played) ?? false
        isFavorite = try c.decodeIfPresent(Bool.self, forKey: .isFavorite) ?? false
        playedPercentage = try c.decodeIfPresent(Double.self, forKey: .playedPercentage)
        unplayedItemCount = try c.decodeIfPresent(Int.self, forKey: .unplayedItemCount)
        playCount = try c.decodeIfPresent(Int.self, forKey: .playCount)
    }
}

public struct MediaItem: Codable, Equatable, Sendable, Identifiable {
    public var id: String
    public var name: String
    public var type: String
    public var locationType: String?
    public var premiereDate: String?
    public var isMissing: Bool { locationType?.lowercased() == "virtual" }
    public var isResumable: Bool { userData.playbackPositionTicks > 0 }
    public var sortName, albumId, albumPrimaryImageTag: String?
    public var collectionType: String?
    public var isFolder: Bool
    public var childCount: Int?
    public var recursiveItemCount: Int?
    public var overview: String?
    public var productionYear: Int?
    public var officialRating: String?
    public var communityRating: Double?
    public var runTimeTicks: Int64?
    public var taglines: [String] = []
    public var productionLocations: [String] = []
    public var studios: [MusicItem.Credit] = []
    public var genres: [String]
    public var providerIds: [String: String]?
    public var indexNumberEnd: Int?
    public var seriesName: String?
    /// The season an episode belongs to, as the server names it.
    public var seasonName: String?
    public var seriesId: String?
    public var seasonId: String?
    public var indexNumber: Int?
    public var parentIndexNumber: Int?
    public var imageTags: [String: String]
    public var backdropImageTags: [String]
    public var parentBackdropItemId: String?
    public var parentBackdropImageTags: [String]
    public var seriesPrimaryImageTag: String?
    public var parentLogoItemId: String?
    public var parentLogoImageTag: String?
    public var lockData: Bool?
    public var imageBlurHashes: [String: [String: String]]?
    public var parentThumbItemId: String?
    public var parentThumbImageTag: String?
    public var userData: ItemUserData
    public var people: [PersonCredit]
    public var chapters: [Chapter]
    public var trickplay: [String:[String:TrickplayInfo]]
    public var mediaSources: [MediaSource]
    /// A special feature's kind (CAT-31): BehindTheScenes, Featurette, DeletedScene, …
    public var extraType: String?
    /// Trailers the server knows by address only (CAT-30).
    public var remoteTrailers: [RemoteTrailer] = []
    /// The folder or album the item sits in; a photo's album (PHOTO-01).
    public var parentId: String?
    // Live TV recordings (spec/features/live-tv.md). Decoded only; not part of the encoded item.
    public var episodeTitle: String? = nil
    public var recordingStartDate: String? = nil
    public var recordingEndDate: String? = nil
    public var recordingCompletionPercentage: Double? = nil
    public var isInProgress: Bool = false
    public var recordingStatus: String? = nil
    public var canDelete: Bool? = nil
    public var channelId: String? = nil
    /// A recording names the timer that makes it, not its channel.
    public var timerId: String? = nil
    /// "Audio" on a music playlist, so it opens in the music screens rather than the video grid (MUS-01). Decoded only.
    public var mediaType: String? = nil
    /// The server's Live TV view; it is reached through Live TV, never as an ordinary library.
    public var isLiveTvLibrary: Bool {
        (type == "UserView" || type == "CollectionFolder") && collectionType?.lowercased() == "livetv"
    }
    private enum LiveKeys: String, CodingKey {
        case episodeTitle = "EpisodeTitle", startDate = "StartDate", endDate = "EndDate", completion = "CompletionPercentage"
        case isInProgress = "IsInProgress", status = "Status", canDelete = "CanDelete", channelId = "ChannelId", timerId = "TimerId"
    }
    public init(id: String, name: String = tr("Untitled"), type: String = "", userData: ItemUserData = ItemUserData(), runTimeTicks: Int64? = nil) {
        self.id = id; self.name = name; self.type = type; self.userData = userData; self.runTimeTicks = runTimeTicks
        isFolder = false; genres = []; imageTags = [:]; backdropImageTags = []; parentBackdropImageTags = []; mediaSources = []; people = []; chapters = []; trickplay = [:]
    }
    enum CodingKeys: String, CodingKey {
        case taglines = "Taglines", productionLocations = "ProductionLocations", studios = "Studios"
        case sortName = "SortName", albumId = "AlbumId", albumPrimaryImageTag = "AlbumPrimaryImageTag"
        case parentLogoItemId = "ParentLogoItemId", parentLogoImageTag = "ParentLogoImageTag", lockData = "LockData", imageBlurHashes = "ImageBlurHashes"
        case providerIds = "ProviderIds", indexNumberEnd = "IndexNumberEnd"
        case locationType = "LocationType", premiereDate = "PremiereDate"
        case id = "Id", name = "Name", type = "Type", collectionType = "CollectionType", isFolder = "IsFolder", childCount = "ChildCount", recursiveItemCount = "RecursiveItemCount", overview = "Overview", productionYear = "ProductionYear", officialRating = "OfficialRating", communityRating = "CommunityRating", runTimeTicks = "RunTimeTicks", genres = "Genres", seriesName = "SeriesName", seasonName = "SeasonName", seriesId = "SeriesId", seasonId = "SeasonId", indexNumber = "IndexNumber", parentIndexNumber = "ParentIndexNumber", imageTags = "ImageTags", backdropImageTags = "BackdropImageTags", parentBackdropItemId = "ParentBackdropItemId", parentBackdropImageTags = "ParentBackdropImageTags", seriesPrimaryImageTag = "SeriesPrimaryImageTag", parentThumbItemId = "ParentThumbItemId", parentThumbImageTag = "ParentThumbImageTag", userData = "UserData", mediaSources = "MediaSources", people = "People", chapters = "Chapters", trickplay = "Trickplay", extraType = "ExtraType", remoteTrailers = "RemoteTrailers", parentId = "ParentId"
    }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name).map(ServerText.clean) ?? tr("Untitled")
        type = try c.decodeIfPresent(String.self, forKey: .type) ?? ""
        locationType = try c.decodeIfPresent(String.self, forKey: .locationType)
        premiereDate = try c.decodeIfPresent(String.self, forKey: .premiereDate)
        sortName = try c.decodeIfPresent(String.self, forKey: .sortName)
        albumId = try c.decodeIfPresent(String.self, forKey: .albumId)
        albumPrimaryImageTag = try c.decodeIfPresent(String.self, forKey: .albumPrimaryImageTag)
        collectionType = try c.decodeIfPresent(String.self, forKey: .collectionType)
        isFolder = try c.decodeIfPresent(Bool.self, forKey: .isFolder) ?? false
        childCount = try c.decodeIfPresent(Int.self, forKey: .childCount)
        recursiveItemCount = try c.decodeIfPresent(Int.self, forKey: .recursiveItemCount)
        overview = try c.decodeIfPresent(String.self, forKey: .overview).map(ServerText.clean)
        productionYear = try c.decodeIfPresent(Int.self, forKey: .productionYear)
        officialRating = try c.decodeIfPresent(String.self, forKey: .officialRating)
        communityRating = try c.decodeIfPresent(Double.self, forKey: .communityRating)
        runTimeTicks = try c.decodeIfPresent(Int64.self, forKey: .runTimeTicks)
        taglines = try c.decodeIfPresent([String].self, forKey: .taglines)?.map(ServerText.clean) ?? []
        productionLocations = try c.decodeIfPresent([String].self, forKey: .productionLocations) ?? []
        studios = try c.decodeIfPresent([MusicItem.Credit].self, forKey: .studios) ?? []
        genres = try c.decodeIfPresent([String].self, forKey: .genres) ?? []
        providerIds = try c.decodeIfPresent([String:String].self, forKey: .providerIds)
        indexNumberEnd = try c.decodeIfPresent(Int.self, forKey: .indexNumberEnd)
        seriesName = try c.decodeIfPresent(String.self, forKey: .seriesName).map(ServerText.clean)
        seasonName = try c.decodeIfPresent(String.self, forKey: .seasonName).map(ServerText.clean)
        seriesId = try c.decodeIfPresent(String.self, forKey: .seriesId)
        seasonId = try c.decodeIfPresent(String.self, forKey: .seasonId)
        indexNumber = try c.decodeIfPresent(Int.self, forKey: .indexNumber)
        parentIndexNumber = try c.decodeIfPresent(Int.self, forKey: .parentIndexNumber)
        imageTags = try c.decodeIfPresent([String:String].self, forKey: .imageTags) ?? [:]
        backdropImageTags = try c.decodeIfPresent([String].self, forKey: .backdropImageTags) ?? []
        parentBackdropItemId = try c.decodeIfPresent(String.self, forKey: .parentBackdropItemId)
        parentBackdropImageTags = try c.decodeIfPresent([String].self, forKey: .parentBackdropImageTags) ?? []
        seriesPrimaryImageTag = try c.decodeIfPresent(String.self, forKey: .seriesPrimaryImageTag)
        parentLogoItemId = try c.decodeIfPresent(String.self, forKey: .parentLogoItemId)
        parentLogoImageTag = try c.decodeIfPresent(String.self, forKey: .parentLogoImageTag)
        lockData = try c.decodeIfPresent(Bool.self, forKey: .lockData)
        imageBlurHashes = try c.decodeIfPresent([String:[String:String]].self, forKey: .imageBlurHashes)
        parentThumbItemId = try c.decodeIfPresent(String.self, forKey: .parentThumbItemId)
        parentThumbImageTag = try c.decodeIfPresent(String.self, forKey: .parentThumbImageTag)
        userData = try c.decodeIfPresent(ItemUserData.self, forKey: .userData) ?? ItemUserData()
        mediaSources = try c.decodeIfPresent([MediaSource].self, forKey: .mediaSources) ?? []
        people = try c.decodeIfPresent([PersonCredit].self, forKey: .people) ?? []
        chapters = try c.decodeIfPresent([Chapter].self, forKey: .chapters) ?? []
        trickplay = try c.decodeIfPresent([String:[String:TrickplayInfo]].self, forKey: .trickplay) ?? [:]
        extraType = try c.decodeIfPresent(String.self, forKey: .extraType)
        remoteTrailers = try c.decodeIfPresent([RemoteTrailer].self, forKey: .remoteTrailers) ?? []
        parentId = try c.decodeIfPresent(String.self, forKey: .parentId)
        let live = try decoder.container(keyedBy: LiveKeys.self)
        episodeTitle = try? live.decodeIfPresent(String.self, forKey: .episodeTitle)
        recordingStartDate = try? live.decodeIfPresent(String.self, forKey: .startDate)
        recordingEndDate = try? live.decodeIfPresent(String.self, forKey: .endDate)
        recordingCompletionPercentage = try? live.decodeIfPresent(Double.self, forKey: .completion)
        isInProgress = ((try? live.decodeIfPresent(Bool.self, forKey: .isInProgress)) ?? nil) ?? false
        recordingStatus = try? live.decodeIfPresent(String.self, forKey: .status)
        canDelete = try? live.decodeIfPresent(Bool.self, forKey: .canDelete)
        channelId = try? live.decodeIfPresent(String.self, forKey: .channelId)
        timerId = try? live.decodeIfPresent(String.self, forKey: .timerId)
        mediaType = try? decoder.container(keyedBy: MusicKeys.self).decodeIfPresent(String.self, forKey: .mediaType)
    }
    private enum MusicKeys: String, CodingKey { case mediaType = "MediaType" }
    public var isEmptyContainer: Bool {
        let container = isFolder || ["BoxSet", "Playlist", "Folder", "CollectionFolder", "Series", "Season"].contains(type)
        return container && !(childCount.map { $0 > 0 } ?? false) && !(recursiveItemCount.map { $0 > 0 } ?? false) && (childCount == 0 || recursiveItemCount == 0)
    }
    public var isWatched: Bool { userData.played && !isEmptyContainer }
    public var progress: Double {
        if let p = userData.playedPercentage, p.isFinite { return min(1, max(0, p / 100)) }
        guard let ticks = runTimeTicks, ticks > 0 else { return 0 }
        return min(1, max(0, Double(userData.playbackPositionTicks) / Double(ticks)))
    }
    /// A title the server sent no name for.
    internal static func isUntitled(_ name: String) -> Bool {
        name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name == "Untitled" || name == tr("Untitled")
    }
    // For translators: stands for an episode with no number.
    public var episodeLabel: String { episodeCode ?? tr("Episode") }

}

public struct ItemPage: Decodable, Sendable {
    public let items: [MediaItem]
    public let totalRecordCount: Int
    enum CodingKeys: String, CodingKey { case items = "Items", totalRecordCount = "TotalRecordCount" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        items = try c.decodeIfPresent([MediaItem].self, forKey: .items) ?? []
        totalRecordCount = try c.decodeIfPresent(Int.self, forKey: .totalRecordCount) ?? items.count
    }
}

public struct HomeRow: Identifiable, Equatable, Sendable {
    public let id: String
    public let title: String
    public let items: [MediaItem]
    public let captions: [String: String]
    public let libraryNames: [String: String]
    public let library: Bool
    public let wide: Bool
    public init(id: String, title: String, items: [MediaItem], library: Bool = false, wide: Bool = false, captions: [String: String] = [:], libraryNames: [String: String] = [:]) {
        self.id = id; self.title = title; self.items = items; self.library = library; self.wide = wide; self.captions = captions; self.libraryNames = libraryNames
    }
}

public struct HomeContent: Equatable, Sendable {
    public let rows: [HomeRow]
    public let warnings: [String]
    public let pending: Set<String>
    public var evidence: HomeWatchingEvidence
    public let unavailable: Set<String>
    public let confirmedLibraries: Bool
    public init(rows: [HomeRow], warnings: [String], pending: Set<String> = [], evidence: HomeWatchingEvidence = .init(),
                unavailable: Set<String> = [], confirmedLibraries: Bool = true) {
        self.rows = rows
        self.warnings = warnings
        self.pending = pending
        self.evidence = evidence
        self.unavailable = unavailable
        self.confirmedLibraries = confirmedLibraries
    }

    public func visibleRows(preferences: HomePreferences) -> [HomeRow] {
        Catalog.homeRowsSoFar(rows: rows, pending: pending, preferences: preferences, evidence: evidence)
    }

    public func restoringUnavailable(from previous: HomeContent?) -> HomeContent {
        guard let previous, !unavailable.isEmpty else { return self }
        let prior = Dictionary(uniqueKeysWithValues: previous.rows.map { ($0.id, $0) })
        let restored = rows.compactMap { row in
            unavailable.contains(row.id) ? prior[row.id] : row
        }
        var evidence = evidence
        if unavailable.contains("nextup") { evidence.showWatched = previous.evidence.showWatched }
        return HomeContent(rows: restored, warnings: warnings, evidence: evidence, confirmedLibraries: confirmedLibraries)
    }
}

public enum Catalog {
    public static func assembleHome(views: [MediaItem], resume: [MediaItem], nextUp: [MediaItem], latest: [String:[MediaItem]]) -> [HomeRow] {
        var rows: [HomeRow] = []
        if !resume.isEmpty { rows.append(HomeRow(id: "resume", title: tr("Continue watching"), items: resume, wide: true)) }
        if !nextUp.isEmpty { rows.append(HomeRow(id: "nextup", title: tr("Next up"), items: nextUp, wide: true)) }
        for view in views where ["movies", "tvshows"].contains(view.collectionType ?? "") {
            if let items = latest[view.id], !items.isEmpty { rows.append(HomeRow(id: "latest:\(view.id)", title: tr("Latest in {library}", ["library": view.name]), items: items)) }
        }
        // HOME-27: Latest rows come before Libraries.
        if !views.isEmpty { rows.append(HomeRow(id: "libraries", title: tr("Libraries"), items: views, library: true)) }
        return rows
    }
    public static func resumeLabel(_ ticks: Int64) -> String {
        let s = max(0, ticks) / Ticks.perSecond
        let time = s >= 3600 ? String(format: "%lld:%02lld:%02lld", s / 3600, (s % 3600) / 60, s % 60) : String(format: "%lld:%02lld", s / 60, s % 60)
        return tr("Resume from {time}", ["time": time])
    }
    public static func runtimeLabel(_ ticks: Int64?) -> String {
        CatalogRules.runtimeLabel(ticks)
    }
}

extension String { var nilIfEmpty: String? { isEmpty ? nil : self } }
