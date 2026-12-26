// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import Network
import Combine
import AVFoundation
import Security
import os
import PictureshowCore

private let log = Logger(subsystem: "app.pictureshow", category: "downloads")

/// What the viewer sees of one download in flight. Percent only with a known total (OFF-03b).
struct DownloadProgress: Equatable {
    var received: Int64 = 0
    var total: Int64?
    /// An HLS download knows how much of the running time it has, not how many bytes are left.
    var fraction: Double?
    var percent: Int? {
        if let fraction { return Int((fraction * 100).rounded(.down)) }
        guard let total, total > 0 else { return nil }
        return Int((Double(received) / Double(total) * 100).rounded(.down))
    }
}

/// A file this device can play without the server.
struct LocalMedia: Equatable {
    let accountKey: String
    let entry: OfflineEntry
    let url: URL
    let subtitles: [LocalSubtitle]
}

struct LocalSubtitle: Equatable {
    let serverIndex: Int
    let label: String
    let language: String?
    let url: URL
}

/// A server place kept over this device's during a sync (OFF-08). The viewer is told, once.
struct KeptServerPlace: Identifiable, Equatable {
    var id: String { accountKey + "|" + itemID }
    let accountKey: String
    let itemID: String
    let title: String?
}

/// The quality sheet: what the server allows, what each choice costs, and what fits.
struct DownloadOptions {
    /// One title, or each episode of a season.
    struct Title {
        var item: MediaItem
        var choices: [OfflinePresetChoice]
        var originalPlaysHere: Bool
        /// Already on this device, or on its way.
        var here = false

        init(_ item: MediaItem, _ candidate: OfflineCandidate, policy: OfflinePolicy, here: Bool = false) {
            self.item = item
            self.here = here
            originalPlaysHere = OriginalSupport.playsHere(item.mediaSources.first)
            choices = offlinePresets(policy: policy, candidate: candidate, qualified: [.video720, .video1080])
                .filter { [.original, .video720, .video1080].contains($0.preset) }
        }
    }

    /// A quality for the chosen titles together.
    struct Choice {
        var preset: OfflinePreset
        /// Why they can't be had this way: the server's reason, or "original" when this device can't play their files.
        var refused: String?
        /// What is known of their size, whether that is all of them, and whether it is the files' own size.
        var bytes: Int64?
        var counted = true
        var exact = true
    }

    var titles: [Title]
    var freeBytes: Int64?
    var capBytes: Int64?
    var usedBytes: Int64

    /// Each quality for the titles in `chosen`. One that any of them can't have isn't offered, so nothing is left out unsaid.
    func choices(for chosen: Set<String>) -> [Choice] {
        let picked = titles.filter { chosen.contains($0.item.id) }
        let titles = picked.isEmpty ? titles : picked
        return (titles.first?.choices ?? []).map(\.preset).map { preset in
            let each = titles.compactMap { title in title.choices.first { $0.preset == preset } }
            var choice = Choice(preset: preset)
            if let refused = each.first(where: { !$0.available }) { choice.refused = refused.reason ?? "" }
            else if preset == .original, titles.contains(where: { !$0.originalPlaysHere }) { choice.refused = "original" }
            let known = each.compactMap(\.estimateBytes)
            choice.bytes = known.isEmpty ? nil : known.reduce(0, +)
            choice.counted = known.count == each.count
            choice.exact = each.allSatisfy(\.exactSize)
            return choice
        }
    }
}

/// The download engine (OFF-01..12 on iOS/iPadOS, OFF-PD02). The pure rules — job states, budget, manifest commit,
/// outbox, resume and next-episode choice — live in PictureshowCore and are frozen by `spec/vectors/offline-*`;
/// this class owns what depends on the OS: files, background transfers, the network and the clock.
///
/// Originals go through a background `URLSession`; a Compatible conversion is the server's finite HLS saved
/// by `AVAssetDownloadURLSession`. Both belong to the OS while unfinished, so a transfer continues after the
/// app is gone and the next launch re-attaches to it instead of starting again.
@MainActor final class Downloads: NSObject, ObservableObject {
    #if os(iOS)
    static let supported = true
    #else
    static let supported = false
    #endif
    /// OFF-PD03: what a TV says where Downloads would be.
    static var unsupportedText: String { tr("Offline downloads aren't supported on this device") }

    struct Viewer {
        var account: Account
        let files: OfflineFiles
        var manifest: OfflineManifest
        var outbox: [String: OfflineOutboxEntry]
        var lastKnown: [String: OfflineUserData]
        var sequence: Int64
    }

    @Published private(set) var viewers: [String: Viewer] = [:]
    @Published private(set) var progress: [String: DownloadProgress] = [:]
    @Published private(set) var kept: [KeptServerPlace] = []
    @Published private(set) var networkUp = true
    @Published private(set) var networkExpensive = false
    /// Viewers whose server can't issue a download token without their password (Quick Connect off).
    @Published var passwordNeeded: Set<String> = []

    private var api: OfflineAPI
    var deviceName: String {
        get { api.deviceName }
        set { api.deviceName = newValue }
    }
    private var fileSession: URLSession!
    /// Subtitles and artwork: cross-origin redirects are refused, so the viewer's token stays on their server.
    private let sidecarSession = Downloads.sidecarSession(.default)
    nonisolated static func sidecarSession(_ configuration: URLSessionConfiguration) -> URLSession {
        URLSession(configuration: configuration, delegate: OriginRedirects(), delegateQueue: nil)
    }
    #if os(iOS)
    private var hlsSession: AVAssetDownloadURLSession!
    #endif
    private let monitor = NWPathMonitor()
    let networkChanges = PassthroughSubject<Void, Never>()
    private var previousNetwork: Set<String>?
    private var rests: [String: Task<Void, Never>] = [:]
    private var restDelay: [String: TimeInterval] = [:]
    private struct JobKey: Hashable { let viewer: String; let entry: String }
    private var storageDenied: [JobKey: Int64] = [:]
    private var storageTimer: Task<Void, Never>?
    private var revocationTimer: Task<Void, Never>?
    /// Tasks we stopped on purpose (pause, delete, a lost permitted network): their cancellation isn't a failure.
    private var stopping: Set<Int> = []
    private var syncing: Set<String> = []
    /// Where an HLS download was put by the system before it finished, keyed by task.
    private var hlsLocations: [Int: URL] = [:]
    /// Tasks whose file was moved into place, and tasks the server answered with an error (-1: an HTML page).
    private var finished: Set<Int> = []
    private var failedStatus: [Int: Int] = [:]
    private var started = false

    init(deviceName: String, version: String) {
        api = OfflineAPI(deviceName: deviceName, version: version)
        super.init()
    }

    // MARK: Start-up

    /// Loads every viewer's ledger, re-attaches transfers the OS kept running, and resumes the rest.
    func start(accounts: [Account]) {
        guard Self.supported, !started else { return }
        started = true
        // A viewer who signed out owns nothing here; one whose session expired keeps its downloads (OFF-09).
        for account in accounts where !account.signedOut { _ = viewer(for: account) }
        loadStoredViewers()
        #if os(iOS)
        let files = URLSessionConfiguration.background(withIdentifier: "app.pictureshow.downloads.files")
        files.sessionSendsLaunchEvents = true
        files.isDiscretionary = false
        fileSession = URLSession(configuration: files, delegate: self, delegateQueue: .main)
        let hls = URLSessionConfiguration.background(withIdentifier: "app.pictureshow.downloads.hls")
        hls.sessionSendsLaunchEvents = true
        hlsSession = AVAssetDownloadURLSession(configuration: hls, assetDownloadDelegate: self, delegateQueue: .main)
        #endif
        monitor.pathUpdateHandler = { [weak self] path in
            let active = Set(path.availableInterfaces.filter { path.usesInterfaceType($0.type) }.map(\.name))
            let network = path.status == .satisfied ? active : []
            Task { @MainActor in
                guard let self else { return }
                if let previous = self.previousNetwork, previous != network { self.networkChanges.send() }
                self.previousNetwork = network
                self.pathChanged(up: path.status == .satisfied, expensive: path.isExpensive)
            }
        }
        monitor.start(queue: .main)
        Task { await reattach() }
        revocationTimer = Task { [weak self] in
            while !Task.isCancelled {
                await self?.retryRevocations()
                try? await Task.sleep(for: .seconds(60))
            }
        }
    }

    /// A viewer signed in again: later syncs use the newest credentials.
    func signedIn(_ account: Account) {
        guard Self.supported else { return }
        _ = viewer(for: account)
        viewers[account.key]?.account = account
        if started { pump(account.key); Task { await sync(account.key) } }
    }

    /// OFF-09 at start-up: downloads and download tokens that belong to no viewer on this device (a removal cut short,
    /// an older build) are cleared. A token still owed a revocation stays until that retry reaches its server.
    private func loadStoredViewers() {
        let present = (try? FileManager.default.contentsOfDirectory(atPath: OfflineFiles.base.path)) ?? []
        let knownDirs = Set(viewers.values.map { OfflineFiles.viewerDirectory(accountKey: $0.account.key) })
        for dir in OfflineOrphans.folders(present: present, known: knownDirs) {
            // Not shown: log.
            log.notice("Clearing downloads that belong to no viewer: \(dir, privacy: .public)")
            try? FileManager.default.removeItem(at: OfflineFiles.base.appendingPathComponent(dir))
        }
        let knownDevices = Set(viewers.values.map { downloadDevice($0.account) })
        let owed = Set(PendingRevocations.all().map(\.deviceID))
        for device in OfflineOrphans.tokens(present: DownloadTokens.allDevices(), known: knownDevices, owed: owed) {
            DownloadTokens.delete(device)
        }
    }

    @discardableResult
    private func viewer(for account: Account) -> Viewer? {
        if let v = viewers[account.key] { return v }
        let files = OfflineFiles(accountKey: account.key)
        guard FileManager.default.fileExists(atPath: files.manifestURL.path) else {
            viewers[account.key] = Viewer(account: account, files: files, manifest: OfflineManifest(), outbox: [:], lastKnown: [:], sequence: 0)
            return viewers[account.key]
        }
        let manifest = (try? String(contentsOf: files.manifestURL, encoding: .utf8)).flatMap { offlineDecodeManifest(text: $0) } ?? OfflineManifest()
        let outbox = (try? JSONDecoder().decode([String: OfflineOutboxEntry].self, from: Data(contentsOf: files.outboxURL))) ?? [:]
        let lastKnown = (try? JSONDecoder().decode([String: OfflineUserData].self, from: Data(contentsOf: files.lastKnownURL))) ?? [:]
        let sequence = outbox.values.map(\.sequence).max() ?? 0
        viewers[account.key] = Viewer(account: account, files: files, manifest: manifest, outbox: outbox, lastKnown: lastKnown, sequence: sequence)
        reconcileFiles(account.key)
        // What was waiting for room when the app last ran gets one fresh try: the wait's own recheck lived in memory, and
        // room (or a limit that couldn't be read then) may be there now. Still no room puts it back to waiting.
        let key = account.key
        let waiting = manifest.entries.filter { $0.job.phase == .waitingStorage }.map(\.id)
        if !waiting.isEmpty {
            Task { @MainActor [weak self] in
                guard let self else { return }
                for id in waiting { self.apply(key, id, OfflineJobEvent(op: "storage-available")) }
                self.pump(key)
            }
        }
        return viewers[account.key]
    }

    /// OFF-12: a ready download whose files are gone (or were evicted) says so instead of failing in the player.
    private func reconcileFiles(_ key: String) {
        guard var v = viewers[key] else { return }
        var inventory: [String: Int64] = [:]
        for entry in v.manifest.entries {
            for resource in entry.resources {
                let url = v.files.resourceURL(entry.id, resource)
                if FileManager.default.fileExists(atPath: url.path) { inventory[offlineEntryDir(entryId: entry.id) + "/" + resource.path] = OfflineFiles.size(of: url) }
            }
        }
        let result = v.manifest.reconcile(inventory: inventory)
        v.manifest = result.manifest
        viewers[key] = v
        if !result.changedEntries.isEmpty { saveManifest(key) }
    }

    #if os(iOS)
    private func reattach() async {
        let fileTasks = await fileSession.allTasks
        let hlsTasks = await hlsSession.allTasks
        var live: Set<String> = []
        for task in fileTasks + hlsTasks {
            guard let tag = TaskTag(task.taskDescription) else { task.cancel(); continue }
            guard let entry = entry(tag.viewer, tag.entryID), entry.job.attempt == tag.attempt, Self.running(entry.job.phase) else {
                stopping.insert(task.taskIdentifier); task.cancel(); continue
            }
            live.insert(tag.viewer + "|" + tag.entryID)
        }
        for (key, v) in viewers {
            for entry in v.manifest.entries where !live.contains(key + "|" + entry.id) {
                if Self.running(entry.job.phase) || entry.job.phase == .deleting {
                    apply(key, entry.id, OfflineJobEvent(op: "process-restart"))
                }
            }
            pump(key)
        }
        for key in viewers.keys { await sync(key) }
    }
    #else
    private func reattach() async {}
    #endif

    static func running(_ phase: OfflinePhase) -> Bool { [.preparing, .transferring, .verifying].contains(phase) }

    // MARK: Reading

    func entries(_ account: Account?) -> [OfflineEntry] {
        guard let account else { return [] }
        return viewers[account.key]?.manifest.entries.sorted { $0.createdSequence < $1.createdSequence } ?? []
    }

    /// The download for this title on this device, the ready one first.
    func entry(for account: Account?, itemID: String) -> OfflineEntry? {
        let matches = entries(account).filter { $0.itemId == itemID }
        return matches.first { $0.job.phase == .ready } ?? matches.first
    }

    private func entry(_ key: String, _ entryID: String) -> OfflineEntry? {
        viewers[key]?.manifest.entries.first { $0.id == entryID }
    }

    func progress(_ account: Account, _ entryID: String) -> DownloadProgress? { progress[account.key + "|" + entryID] }

    func hasReady(_ account: Account?) -> Bool { entries(account).contains { $0.job.phase == .ready } }

    func usage(_ account: Account?) -> (used: Int64, cap: Int64?) {
        guard let account, let v = viewers[account.key] else { return (0, nil) }
        return (v.manifest.budget.usedBytes, v.manifest.budget.capBytes)
    }

    func wifiOnly(_ account: Account?) -> Bool { account.flatMap { viewers[$0.key]?.manifest.wifiOnly } ?? true }

    func outbox(_ account: Account, _ itemID: String) -> OfflineOutboxEntry? { viewers[account.key]?.outbox[itemID] }
    func lastKnown(_ account: Account, _ itemID: String) -> OfflineUserData? { viewers[account.key]?.lastKnown[itemID] }

    func local(_ account: Account, itemID: String) -> LocalMedia? {
        guard let v = viewers[account.key], let entry = v.manifest.entries.first(where: { $0.itemId == itemID && $0.job.phase == .ready }) else { return nil }
        return local(account.key, entry)
    }

    func local(_ key: String, _ entry: OfflineEntry) -> LocalMedia? {
        guard let v = viewers[key], let media = entry.resources.first(where: { $0.role == .media }) else { return nil }
        let url = v.files.resourceURL(entry.id, media)
        guard FileManager.default.fileExists(atPath: url.path) else {
            apply(key, entry.id, OfflineJobEvent(op: "missing"))
            return nil
        }
        let subtitles = entry.tracks.filter { $0.type == "subtitle" }.compactMap { track -> LocalSubtitle? in
            guard let rid = track.resourceId, let resource = entry.resources.first(where: { $0.id == rid && $0.complete }) else { return nil }
            return LocalSubtitle(serverIndex: track.serverIndex, label: track.shownLabel, language: track.language, url: v.files.resourceURL(entry.id, resource))
        }
        return LocalMedia(accountKey: key, entry: entry, url: url, subtitles: subtitles)
    }

    /// What follows a local viewing (OFF-11): only a ready download of the next episode.
    func next(after media: LocalMedia, serverAnswered: Bool = false, serverNext: String? = nil) -> LocalMedia? {
        let ready = entries(viewers[media.accountKey]?.account).filter { $0.job.phase == .ready }
        guard let next = offlineNextEpisode(entries: ready, current: media.entry, serverAnswered: serverAnswered, serverNext: serverNext) else { return nil }
        return local(media.accountKey, next)
    }

    // MARK: Choosing a quality

    func options(account: Account, item: MediaItem) async throws -> DownloadOptions {
        let policy = try await rights(account)
        let facts = try await api.itemFacts(account, itemID: item.id)
        let candidate = OfflineCandidate(itemId: item.id, type: item.type, isInfinite: facts.isInfinite, sizeBytes: facts.size, bitrate: facts.bitrate,
                                         runtimeTicks: item.runTimeTicks, canDownload: facts.canDownload)
        return options(account, [DownloadOptions.Title(item, candidate, policy: policy)])
    }

    /// OFF-01: a season's episodes, each with its own size and rights. One that is here already is said to be.
    func options(account: Account, series: String, season: String) async throws -> DownloadOptions {
        let policy = try await rights(account)
        let episodes = try await api.episodes(account, series: series, season: season)
        return options(account, episodes.map { DownloadOptions.Title($0.item, $0.video, policy: policy, here: entry(for: account, itemID: $0.item.id) != nil) })
    }

    private func rights(_ account: Account) async throws -> OfflinePolicy {
        let policy = try await api.policy(account)
        return OfflinePolicy(enableDownloads: policy.downloads, enablePlayback: policy.playback, videoTranscoding: policy.video, audioTranscoding: policy.audio)
    }

    private func options(_ account: Account, _ titles: [DownloadOptions.Title]) -> DownloadOptions {
        let v = viewer(for: account)
        return DownloadOptions(titles: titles, freeBytes: OfflineFiles.freeBytes(), capBytes: v?.manifest.budget.capBytes ?? offlineStartingCap(storageBytes: OfflineFiles.totalBytes()),
                               usedBytes: v?.manifest.budget.usedBytes ?? 0)
    }

    // MARK: Viewer actions

    func download(account: Account, item: MediaItem, preset: OfflinePreset, cellular: Bool, subtitleLanguage: String? = nil) {
        guard Self.supported, var v = viewer(for: account) else { return }
        let id = offlineEntryId(itemId: item.id, preset: preset)
        if let existing = v.manifest.entries.first(where: { $0.id == id }) {
            if existing.job.phase == .failed || existing.job.phase == .missing { redownload(account, existing.id) }
            return
        }
        if v.manifest.budget.capBytes == nil {
            v.manifest.budget.capBytes = offlineStartingCap(storageBytes: OfflineFiles.totalBytes())
        }
        let source = item.mediaSources.first
        let isVideo = preset != .original
        var resources: [OfflineResource] = []
        let ext = isVideo ? "movpkg" : OriginalSupport.fileExtension(source?.container)
        resources.append(OfflineResource(id: "media", role: .media, path: "media.\(ext)", required: true, mimeType: nil))
        var tracks: [OfflineTrack] = []
        let streams = source?.mediaStreams ?? []
        for audio in streams where audio.type == "Audio" {
            let kept = !isVideo || audio.index == (source?.defaultAudioStreamIndex ?? streams.first { $0.type == "Audio" }?.index)
            // Not shown: saved on disk; translated in OfflineTrack.shownLabel when shown.
            tracks.append(OfflineTrack(serverIndex: audio.index, type: "audio", label: audio.displayTitle ?? audio.language ?? "Audio",
                                       language: audio.language, isDefault: audio.isDefault, isForced: false, codec: audio.codec, resourceId: nil, available: kept))
        }
        // Text subtitles are saved beside the media so they work offline in both qualities, and stay selectable.
        let preferred = subtitleLanguage
        let texts = streams.filter { $0.type == "Subtitle" && $0.isTextSubtitleStream }
        let chosen = texts.filter { $0.isDefault || $0.isForced || ($0.language != nil && $0.language == preferred) }
        let saved = Array((chosen.isEmpty ? Array(texts.prefix(2)) : chosen).prefix(4))
        for sub in streams where sub.type == "Subtitle" {
            let save = saved.contains { $0.index == sub.index }
            let rid = save ? "sub-\(sub.index)" : nil
            if save { resources.append(OfflineResource(id: rid!, role: .subtitle, path: "sub-\(sub.index).vtt", required: false, serverStreamIndex: sub.index, mimeType: "text/vtt")) }
            // Not shown: saved on disk; translated in OfflineTrack.shownLabel when shown.
            tracks.append(OfflineTrack(serverIndex: sub.index, type: "subtitle", label: sub.displayTitle ?? sub.language ?? "Subtitles", language: sub.language,
                                       isDefault: sub.isDefault, isForced: sub.isForced, codec: sub.codec, resourceId: rid,
                                       available: save || (!isVideo && !sub.isExternal)))
        }
        resources.append(OfflineResource(id: "art", role: .artwork, path: "art.jpg", required: false, mimeType: "image/jpeg"))
        let kind: OfflineMediaKind = item.type == "Episode" ? .episode : .movie
        let labels = OfflineLabels(title: item.displayEpisodeTitle, seriesName: item.seriesName, seriesId: item.seriesId, seasonId: item.seasonId,
                                   seasonNumber: item.parentIndexNumber, episodeNumber: item.indexNumber, year: item.productionYear, overview: item.overview)
        let entry = OfflineEntry(id: id, itemId: item.id, kind: kind, sourceId: source?.id, sourceETag: source?.eTag, container: source?.container,
                                 preset: preset, runtimeTicks: item.runTimeTicks ?? source?.runTimeTicks, labels: labels, resources: resources, tracks: tracks,
                                 job: OfflineJob(cellularAllowed: cellular), createdSequence: v.manifest.nextSequence)
        v.manifest.entries.append(entry)
        v.manifest.nextSequence += 1
        if v.lastKnown[item.id] == nil {
            v.lastKnown[item.id] = OfflineUserData(positionTicks: item.userData.playbackPositionTicks, played: item.isWatched)
        }
        viewers[account.key] = v
        saveManifest(account.key); saveLastKnown(account.key)
        estimates[account.key + "|" + id] = estimate(item: item, preset: preset)
        pump(account.key)
    }

    // MARK: Albums and playlists (MUS-02, MUS-10)

    func manifest(_ account: Account?) -> OfflineManifest? { account.flatMap { viewers[$0.key]?.manifest } }

    /// The viewer's rights and every track's size, from the server, before an album or playlist download asks anything.
    func trackFacts(account: Account, ids: [String]) async throws -> (allowed: Bool, tracks: [OfflineAPI.TrackFacts]) {
        let policy = try await api.policy(account)
        return (policy.downloads && policy.playback, try await api.tracks(account, ids: ids))
    }

    /// Queues every track of an album or playlist not already here, in Original quality, and keeps the collection's order as it
    /// was (MUS-10). A track another collection already brought is shared, not fetched twice. False when nothing could start.
    @discardableResult
    func downloadCollection(account: Account, collection: OfflineCollection, tracks: [OfflineAPI.TrackFacts], cellular: Bool = false) -> Bool {
        guard Self.supported, var v = viewer(for: account) else { return false }
        if v.manifest.budget.capBytes == nil {
            v.manifest.budget.capBytes = offlineStartingCap(storageBytes: OfflineFiles.totalBytes())
        }
        var seen = Set<String>(), again: [String] = []
        for track in tracks where seen.insert(track.item.id).inserted {
            let id = offlineEntryId(itemId: track.item.id, preset: collection.preset)
            if let existing = v.manifest.entries.first(where: { $0.id == id }) {
                if existing.job.phase == .failed || existing.job.phase == .missing { again.append(existing.id) }
                continue
            }
            let entry = Self.trackEntry(track, preset: collection.preset, cellular: cellular, sequence: v.manifest.nextSequence)
            v.manifest.entries.append(entry)
            v.manifest.nextSequence += 1
            if v.lastKnown[track.item.id] == nil {
                v.lastKnown[track.item.id] = OfflineUserData(positionTicks: track.item.userData.playbackPositionTicks, played: track.item.isWatched)
            }
            estimates[account.key + "|" + id] = track.size ?? estimate(item: track.item, preset: collection.preset)
        }
        var snapshot = collection
        snapshot.createdSequence = v.manifest.nextSequence
        v.manifest = v.manifest.withCollection(snapshot)
        v.manifest.nextSequence += 1
        viewers[account.key] = v
        saveManifest(account.key); saveLastKnown(account.key)
        for id in again { redownload(account, id) }
        pump(account.key)
        return true
    }

    /// One track of a collection as a download entry: the original file and the album's cover beside it.
    nonisolated static func trackEntry(_ track: OfflineAPI.TrackFacts, preset: OfflinePreset, cellular: Bool, sequence: Int64) -> OfflineEntry {
        let item = track.item, source = item.mediaSources.first
        let resources = [
            OfflineResource(id: "media", role: .media, path: "media.\(OriginalSupport.audioExtension(source?.container) ?? "m4a")", required: true, mimeType: nil),
            OfflineResource(id: "art", role: .artwork, path: "art.jpg", required: false, mimeType: "image/jpeg"),
        ]
        let tracks = (source?.mediaStreams ?? []).filter { $0.type == "Audio" }.map {
            // Not shown: saved on disk; translated in OfflineTrack.shownLabel when shown.
            OfflineTrack(serverIndex: $0.index, type: "audio", label: $0.displayTitle ?? $0.language ?? "Audio", language: $0.language,
                         isDefault: $0.isDefault, isForced: false, codec: $0.codec, resourceId: nil, available: true)
        }
        // A track's index numbers are its disc and track, not a season and episode.
        let labels = OfflineLabels(title: item.name, album: track.album, albumId: track.albumId, artist: track.artist,
                                   trackNumber: item.indexNumber, discNumber: item.parentIndexNumber, year: item.productionYear)
        return OfflineEntry(id: offlineEntryId(itemId: item.id, preset: preset), itemId: item.id, kind: .audio, sourceId: source?.id, sourceETag: source?.eTag,
                            container: source?.container, preset: preset, runtimeTicks: item.runTimeTicks ?? source?.runTimeTicks, labels: labels,
                            resources: resources, tracks: tracks, job: OfflineJob(cellularAllowed: cellular), createdSequence: sequence)
    }

    /// Removes an album or playlist: its tracks go, except those another downloaded album or playlist still holds.
    func deleteCollection(_ account: Account, _ collectionID: String) {
        guard var v = viewers[account.key] else { return }
        let doomed = v.manifest.collectionRemoval(collectionID)
        v.manifest.collections.removeAll { $0.id == collectionID }
        viewers[account.key] = v
        saveManifest(account.key)
        for id in doomed { delete(account, id) }
    }

    /// The ready download of a track, Original first.
    func readyTrack(_ account: Account, media: String) -> OfflineEntry? {
        viewers[account.key]?.manifest.entries
            .filter { $0.itemId == media && $0.kind == .audio && $0.job.phase == .ready }
            .min { ($0.preset == .original ? 0 : 1) < ($1.preset == .original ? 0 : 1) }
    }

    /// Tracks this viewer has ready on this device.
    func downloadedTracks(_ account: Account) -> Set<String> {
        Set(viewers[account.key]?.manifest.entries.filter { $0.kind == .audio && $0.job.phase == .ready }.map(\.itemId) ?? [])
    }

    /// The saved cover of a downloaded track, when it has one.
    func savedArt(_ key: String, _ entry: OfflineEntry) -> URL? {
        guard let files = viewers[key]?.files, let art = entry.resources.first(where: { $0.role == .artwork && $0.complete }) else { return nil }
        let url = files.resourceURL(entry.id, art)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    /// The file a downloaded track plays from, when it's whole and still there.
    func trackFile(_ account: Account, media: String) -> (entry: OfflineEntry, url: URL)? {
        guard let entry = readyTrack(account, media: media), let files = viewers[account.key]?.files,
              let resource = entry.resources.first(where: { $0.role == .media && $0.complete }) else { return nil }
        let url = files.resourceURL(entry.id, resource)
        return FileManager.default.fileExists(atPath: url.path) ? (entry, url) : nil
    }

    /// Something to sync after a local listen ends; quietly nothing when the server is still away.
    func syncSoon(_ key: String) { Task { await sync(key) } }

    private var estimates: [String: Int64] = [:]

    private func estimate(item: MediaItem, preset: OfflinePreset) -> Int64 {
        let seconds = Double(item.runTimeTicks ?? 0) / 10_000_000
        switch preset {
        case .video720: return Int64(seconds * (4_000_000 + 128_000) / 8)
        case .video1080: return Int64(seconds * (8_000_000 + 128_000) / 8)
        default: return Int64(seconds * Double(item.mediaSources.first?.bitrate ?? 8_000_000) / 8)
        }
    }

    func pause(_ account: Account, _ entryID: String) { apply(account.key, entryID, OfflineJobEvent(op: "pause")) }
    func resume(_ account: Account, _ entryID: String) { apply(account.key, entryID, OfflineJobEvent(op: "resume")); pump(account.key) }
    func retry(_ account: Account, _ entryID: String) { apply(account.key, entryID, OfflineJobEvent(op: "retry")); pump(account.key) }
    func redownload(_ account: Account, _ entryID: String) { apply(account.key, entryID, OfflineJobEvent(op: "redownload")); pump(account.key) }
    func delete(_ account: Account, _ entryID: String) { apply(account.key, entryID, OfflineJobEvent(op: "delete")); pump(account.key) }

    /// OFF-06a: a per-download, explicit choice to use mobile data.
    func setCellular(_ account: Account, _ entryID: String, _ allowed: Bool) {
        apply(account.key, entryID, OfflineJobEvent(op: "set-cellular", cellularAllowed: allowed))
        if allowed, let e = entry(account.key, entryID), e.job.phase == .waitingNetwork { apply(account.key, entryID, OfflineJobEvent(op: "network-back")) }
        pump(account.key)
    }

    func setWifiOnly(_ account: Account, _ value: Bool) {
        guard viewers[account.key] != nil else { return }
        viewers[account.key]?.manifest.wifiOnly = value
        saveManifest(account.key)
        pathChanged(up: networkUp, expensive: networkExpensive)
    }

    /// OFF-06c: lowering the cap pauses the newest reservations that no longer fit; bytes are never evicted.
    func setCap(_ account: Account, _ bytes: Int64) {
        guard var v = viewers[account.key] else { return }
        let newest = v.manifest.entries.sorted { $0.createdSequence > $1.createdSequence }.map(\.id)
        let result = v.manifest.budget.setCap(capBytes: bytes, jobNewestFirst: newest)
        v.manifest.budget = result.budget
        viewers[account.key] = v
        saveManifest(account.key)
        for id in result.pauseJobs { apply(account.key, id, OfflineJobEvent(op: "pause", reason: "cap")) }
    }

    /// OFF-06e: what this viewer has watched to the end, here or as the server last said, and what removing it would free.
    func watched(_ account: Account) -> OfflineCleanPreview? {
        guard let manifest = manifest(account) else { return nil }
        let seen = manifest.entries.map(\.itemId).filter { outbox(account, $0)?.played ?? lastKnown(account, $0)?.played ?? false }
        let preview = manifest.watchedPreview(played: Set(seen))
        return preview.entryIds.isEmpty ? nil : preview
    }

    func deleteAll(_ account: Account) {
        for entry in entries(account) { delete(account, entry.id) }
    }

    func dismissKept(_ notice: KeptServerPlace) {
        kept.removeAll { $0 == notice }
        guard let v = viewers[notice.accountKey], let entry = v.outbox[notice.itemID],
              let result = try? reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "dismiss-conflict")) else { return }
        setOutbox(notice.accountKey, notice.itemID, result.entry)
    }

    /// OFF-09: signing out or removing a viewer stops their downloads, deletes their files and metadata,
    /// and revokes the download set's token (retried later if the server is out of reach).
    func removeViewer(_ account: Account) {
        guard Self.supported else { return }
        let key = account.key
        let files = viewers[key]?.files ?? OfflineFiles(accountKey: key)
        #if os(iOS)
        let prefix = OfflineFiles.viewerDirectory(accountKey: key)
        Task {
            for task in (await fileSession?.allTasks ?? []) + (await hlsSession?.allTasks ?? []) where TaskTag(task.taskDescription)?.viewerDir == prefix {
                stopping.insert(task.taskIdentifier); task.cancel()
            }
        }
        #endif
        for k in progress.keys where k.hasPrefix(key + "|") { progress[k] = nil }
        kept.removeAll { $0.accountKey == key }
        viewers[key] = nil
        try? FileManager.default.removeItem(at: files.root)
        let device = downloadDevice(account)
        if let token = DownloadTokens.read(device) {
            PendingRevocations.add(.init(server: account.server.url.absoluteString, deviceID: device, serverID: account.server.serverId))
            Task { await revoke(server: account.server, deviceID: device, token: token) }
        }
    }

    // MARK: Watching a download

    /// Saves the place of a local viewing in the outbox (OFF-07), to be brought to the server later.
    func recordViewing(_ key: String, itemID: String, positionTicks: Int64) { outboxEvent(key, itemID, op: "viewing", positionTicks: positionTicks) }
    func recordCompleted(_ key: String, itemID: String) { outboxEvent(key, itemID, op: "completed") }

    private func outboxEvent(_ key: String, _ itemID: String, op: String, positionTicks: Int64? = nil) {
        guard var v = viewers[key] else { return }
        v.sequence += 1
        viewers[key] = v
        let event = OfflineOutboxEvent(op: op, server: v.account.server.url.absoluteString, viewer: v.account.userId, itemId: itemID,
                                       positionTicks: positionTicks, sequence: v.sequence, base: v.lastKnown[itemID] ?? OfflineUserData(),
                                       watchedAt: Date().formatted(Date.ISO8601FormatStyle(includingFractionalSeconds: true)))
        guard let result = try? reduceOfflineOutbox(v.outbox[itemID], event) else { log.error("outbox \(op, privacy: .public) threw"); return }
        // Not shown: log.
        log.info("outbox local \(op, privacy: .public) phase \(result.entry?.phase ?? "gone", privacy: .public) ignored \(result.ignored ?? "-", privacy: .public)")
        setOutbox(key, itemID, result.entry)
    }

    /// An online viewing of a title that's also downloaded teaches the download where the server now is,
    /// without making the viewer wait, so the next local viewing starts there.
    func onlineViewingStopped(account: Account, itemID: String) {
        guard Self.supported, viewers[account.key]?.manifest.entries.contains(where: { $0.itemId == itemID }) == true else { return }
        Task {
            guard (try? await api.sameViewer(account)) == true, let data = try? await api.userData(account, itemID: itemID) else { return }
            let current = OfflineUserData(positionTicks: data.positionTicks, played: data.played, playCount: data.playCount, lastPlayedDate: data.lastPlayedDate)
            viewers[account.key]?.lastKnown[itemID] = current
            saveLastKnown(account.key)
            if let entry = viewers[account.key]?.outbox[itemID],
               let result = try? reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "online-viewing", current: current)) {
                setOutbox(account.key, itemID, result.entry)
                if result.entry == nil { kept.removeAll { $0.accountKey == account.key && $0.itemID == itemID } }
            }
        }
    }

    /// A stream of a downloaded title began here and the server took it. The date that start set is this device's own (OFF-08).
    func onlineViewingStarted(_ account: Account, itemID: String, data: ItemUserData) {
        guard let v = viewers[account.key] else { return }
        let current = OfflineUserData(positionTicks: data.playbackPositionTicks, played: data.played, playCount: data.playCount ?? 0, lastPlayedDate: data.lastPlayedDate)
        if let known = v.lastKnown[itemID], known.played || !current.played {
            viewers[account.key]?.lastKnown[itemID]?.lastPlayedDate = current.lastPlayedDate
            saveLastKnown(account.key)
        }
        if let entry = v.outbox[itemID], let result = try? reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "started", current: current)), result.entry != entry {
            setOutbox(account.key, itemID, result.entry)
        }
    }

    /// The viewer marked a title, its season or its show while online: its downloads learn it like a viewing.
    func markedOnline(_ account: Account, _ itemID: String) {
        for entry in entries(account) where [entry.itemId, entry.labels.seasonId, entry.labels.seriesId].contains(itemID) {
            onlineViewingStopped(account: account, itemID: entry.itemId)
        }
    }

    /// OFF-07/08: brings each unsent place to the server, server-wins: a field the server changed since its base stays the server's.
    func sync(_ key: String) async {
        guard Self.supported, !syncing.contains(key), let v = viewers[key], v.account.isSignedIn, !v.outbox.isEmpty, networkUp else { return }
        syncing.insert(key); defer { syncing.remove(key) }
        let account = v.account
        guard (try? await api.sameViewer(account)) == true else { return }
        // Each await can outlast the sign-in: a viewer who signed out (or in again as someone new) sends nothing more.
        func stillOwned() -> Bool { viewers[key]?.account.accessToken == account.accessToken }
        for itemID in v.outbox.keys.sorted() {
            guard stillOwned() else { return }
            guard var entry = viewers[key]?.outbox[itemID] else { continue }
            var event = OfflineOutboxEvent(op: entry.phase == "writing" ? "process-restart" : "reconnect", server: account.server.url.absoluteString, viewer: account.userId)
            var steps = 0
            while steps < 8 {
                steps += 1
                guard let result = try? reduceOfflineOutbox(entry, event) else { log.error("outbox \(event.op, privacy: .public) threw"); break }
                // Not shown: log.
                log.info("outbox \(event.op, privacy: .public) -> \(result.effect, privacy: .public) phase \(result.entry?.phase ?? "gone", privacy: .public)")
                setOutbox(key, itemID, result.entry)
                guard let next = result.entry else {
                    // Acknowledged: the server now holds what it last answered, which is the base for the next change.
                    // Without this, the next sync reads our own write as someone else's and holds it as a conflict.
                    if let current = Self.serverStateAfter(result, event) { viewers[key]?.lastKnown[itemID] = current; saveLastKnown(key) }
                    break
                }
                entry = next
                switch result.effect {
                case "read":
                    guard let d = try? await api.userData(account, itemID: itemID) else { return }
                    event = OfflineOutboxEvent(op: entry.phase == "writing" ? "readback" : "server-state", current: Self.core(d))
                case "write":
                    guard stillOwned() else { return }
                    let write = result.write ?? OfflineUserDataWrite()
                    guard let status = try? await api.writeUserData(account, itemID: itemID, positionTicks: write.positionTicks, played: write.played, date: write.lastPlayedDate) else { return }
                    // Not shown: log.
                    log.info("outbox write status \(status, privacy: .public)")
                    event = OfflineOutboxEvent(op: "write-result", status: status)
                case "readback":
                    guard let d = try? await api.userData(account, itemID: itemID) else { return }
                    event = OfflineOutboxEvent(op: "readback", current: Self.core(d))
                case "conflict":
                    let title = viewers[key]?.manifest.entries.first { $0.itemId == itemID }?.labels.title
                    let notice = KeptServerPlace(accountKey: key, itemID: itemID, title: title)
                    if !kept.contains(notice) { kept.append(notice) }
                    steps = 99
                default:
                    if let d = try? await api.userData(account, itemID: itemID) { viewers[key]?.lastKnown[itemID] = Self.core(d); saveLastKnown(key) }
                    steps = 99
                }
            }
        }
    }

    /// When an outbox step finishes an entry, the server state it was judged against is the new last-known state.
    nonisolated static func serverStateAfter(_ result: OfflineOutboxResult, _ event: OfflineOutboxEvent) -> OfflineUserData? {
        result.entry == nil ? event.current : nil
    }

    private static func core(_ d: OfflineAPI.UserData) -> OfflineUserData {
        OfflineUserData(positionTicks: d.positionTicks, played: d.played, playCount: d.playCount, lastPlayedDate: d.lastPlayedDate)
    }

    private func setOutbox(_ key: String, _ itemID: String, _ entry: OfflineOutboxEntry?) {
        guard viewers[key] != nil else { return }
        viewers[key]?.outbox[itemID] = entry
        if let entry, entry.phase == "synced" {
            viewers[key]?.lastKnown[itemID] = entry.base
            viewers[key]?.outbox[itemID] = nil
            saveLastKnown(key)
        }
        saveOutbox(key)
    }

    // MARK: The job machine

    /// Every state change goes through the shared reducer; this only carries out the effects it names.
    private func apply(_ key: String, _ entryID: String, _ event: OfflineJobEvent) {
        guard var v = viewers[key], let index = v.manifest.entries.firstIndex(where: { $0.id == entryID }) else { return }
        let before = v.manifest.entries[index]
        guard let result = try? reduceOfflineJob(before.job, event) else { return }
        if let ignored = result.ignored {
            // Not shown: log.
            if event.op != "network-back" { log.debug("job \(event.op, privacy: .public) ignored: \(ignored, privacy: .public)") }
            return
        }
        if let job = result.job { v.manifest.entries[index].job = job } else { v.manifest.entries.remove(at: index); v.manifest = v.manifest.prunedCollections() }
        viewers[key] = v
        saveManifest(key)
        let entry = v.manifest.entries.first { $0.id == entryID } ?? before
        for effect in result.effects {
            switch effect {
            case "start-attempt": startAttempt(key, entryID, attempt: entry.job.attempt)
            case "stop-transfer": stopTransfers(key, entryID, keepResume: event.op != "delete")
            case "verify": verify(key, entryID, attempt: entry.job.attempt)
            case "commit-ready": commit(key, entryID, attempt: entry.job.attempt)
            case "discard-partial": discardPartial(key, entryID)
            case "delete-owned": deleteOwned(key, entryID)
            default: break
            }
        }
        if result.job == nil || [.ready, .failed, .paused, .deleting].contains(result.job?.phase ?? .ready) { progress[key + "|" + entryID] = nil }
        if !Self.running(entry.job.phase) { pump(key) }
    }

    private func pump(_ key: String) {
        guard let v = viewers[key], v.account.isSignedIn else { return }
        let active = v.manifest.entries.filter { Self.running($0.job.phase) }.count
        let queued = v.manifest.entries.filter { $0.job.phase == .queued }.sorted { $0.createdSequence < $1.createdSequence }.map(\.id)
        for id in offlineAdmit(activeCount: active, queuedInOrder: queued) {
            guard let entry = entry(key, id) else { continue }
            if !networkAllows(v.manifest, entry.job) { apply(key, id, OfflineJobEvent(op: "network-lost")); continue }
            apply(key, id, OfflineJobEvent(op: "admit"))
        }
    }

    private func networkAllows(_ manifest: OfflineManifest, _ job: OfflineJob) -> Bool {
        networkUp && (!networkExpensive || !manifest.wifiOnly || job.cellularAllowed)
    }

    private func startAttempt(_ key: String, _ entryID: String, attempt: Int64) {
        Task {
            guard let v = viewers[key], let entry = entry(key, entryID), entry.job.attempt == attempt else { return }
            let account = v.account
            let device = downloadDevice(account)
            let token: String
            do { token = try await downloadToken(account, device: device) }
            catch OfflineAPI.Failure.unreachable { apply(key, entryID, OfflineJobEvent(op: "network-lost")); rest(key, entryID); return }
            catch TokenError.needsPassword {
                passwordNeeded.insert(key)
                apply(key, entryID, OfflineJobEvent(op: "fail", attempt: attempt, reason: "needs-password")); return
            }
            catch { apply(key, entryID, OfflineJobEvent(op: "fail", attempt: attempt, reason: "token")); return }
            guard reserve(key, entryID) else { return }
            apply(key, entryID, OfflineJobEvent(op: "prepared", attempt: attempt))
            await fetchSidecars(key, entryID, account: account, device: device, token: token)
            // The system goes on with a download by itself, in another network too; what it has been given can't be held back (AUTH-25).
            let there = (try? await SignInGate.pass(account.server, token: token)) != nil
            guard let fresh = self.entry(key, entryID), fresh.job.attempt == attempt, fresh.job.phase == .transferring else { return }
            guard there else { apply(key, entryID, OfflineJobEvent(op: "network-lost")); rest(key, entryID); return }
            launchMedia(key, fresh, account: account, device: device, token: token)
        }
    }

    private func reserve(_ key: String, _ entryID: String) -> Bool {
        guard var v = viewers[key], let entry = entry(key, entryID) else { return false }
        let want = max(estimates[key + "|" + entryID] ?? Int64(Double(entry.runtimeTicks ?? 0) / 10_000_000 * 8_128_000 / 8), 64 << 20)
        let have = v.manifest.budget.reservations[entryID] ?? 0
        guard want > have else { return true }
        // A limit that couldn't be read when the download was queued is filled in now (OFF-06's default).
        if v.manifest.budget.capBytes == nil { v.manifest.budget.capBytes = offlineStartingCap(storageBytes: OfflineFiles.totalBytes()) }
        do {
            let result = try v.manifest.budget.reserve(job: entryID, bytes: want - have, freeBytes: OfflineFiles.freeBytes())
            guard result.granted else {
                storageDenied[JobKey(viewer: key, entry: entryID)] = OfflineFiles.freeBytes() ?? 0
                apply(key, entryID, OfflineJobEvent(op: "storage-denied"))
                watchStorage()
                return false
            }
            v.manifest.budget = result.budget
            viewers[key] = v
            saveManifest(key)
            return true
        } catch { return false }
    }

    /// Waiting for storage rechecks itself every 30 s, and retries only when free space grew by 16 MiB since the denial.
    private func watchStorage() {
        guard storageTimer == nil else { return }
        storageTimer = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                guard let self else { return }
                let free = OfflineFiles.freeBytes() ?? 0
                for (job, before) in self.storageDenied where free > before + (16 << 20) {
                    self.storageDenied[job] = nil
                    self.apply(job.viewer, job.entry, OfflineJobEvent(op: "storage-available"))
                    self.pump(job.viewer)
                }
                if self.storageDenied.isEmpty { self.storageTimer = nil; return }
            }
        }
    }

    /// Subtitles and artwork are small; they come first, in-process, with the download set's token.
    private func fetchSidecars(_ key: String, _ entryID: String, account: Account, device: String, token: String) async {
        guard let entry = entry(key, entryID), let files = viewers[key]?.files else { return }
        try? FileManager.default.createDirectory(at: files.entryDirectory(entryID), withIntermediateDirectories: true)
        for resource in entry.resources where resource.role != .media && !resource.complete {
            let url: URL?
            switch resource.role {
            case .subtitle:
                guard let index = resource.serverStreamIndex, let source = entry.sourceId else { continue }
                url = try? requestURL(account.server, offlineSubtitleRequest(itemId: entry.itemId, sourceId: source, streamIndex: index))
            case .artwork:
                // A track's cover is its album's: tracks rarely carry an image of their own.
                let owner = entry.kind == .audio ? (entry.labels.albumId ?? entry.itemId) : entry.itemId
                url = try? ServerURLs.endpoint(account.server, path: "Items/\(owner)/Images/Primary", query: [URLQueryItem(name: "maxWidth", value: "600")])
            default: url = nil
            }
            guard let url else { continue }
            var request = URLRequest(url: url, timeoutInterval: 60)
            // Not shown: HTTP header.
            request.setValue(api.authorization(deviceID: device, token: token), forHTTPHeaderField: "Authorization")
            let asked = MediaRequests.adding(request)
            func fetch() async throws -> Data {
                try await SignInGate.pass(account.server, token: token)
                guard let (data, response) = try? await sidecarSession.data(for: asked), let http = response as? HTTPURLResponse else { throw ClientError.network }
                guard Self.servedBy(account.server.url, http), (200..<300).contains(http.statusCode), !(http.value(forHTTPHeaderField: "Content-Type") ?? "").contains("text/html") else { throw ClientError.invalidResponse }
                return data
            }
            guard let data = try? await (resource.role == .artwork ? PictureData.ask(fetch) : fetch()), resource.role != .artwork || PictureData.whole(data) else { continue }
            let target = files.resourceURL(entryID, resource)
            guard (try? files.write(data, to: target)) != nil else { continue }
            let sha = try? OfflineFiles.sha256(of: target)
            updateResource(key, entryID, resource.id) { $0.complete = true; $0.bytes = Int64(data.count); $0.sha256 = sha }
            commitBytes(key, entryID, Int64(data.count))
        }
    }

    private func updateResource(_ key: String, _ entryID: String, _ resourceID: String, _ change: (inout OfflineResource) -> Void) {
        guard var v = viewers[key], let e = v.manifest.entries.firstIndex(where: { $0.id == entryID }),
              let r = v.manifest.entries[e].resources.firstIndex(where: { $0.id == resourceID }) else { return }
        change(&v.manifest.entries[e].resources[r])
        viewers[key] = v
        saveManifest(key)
    }

    /// Committed bytes move out of the reservation; anything beyond it is reserved first (OFF-06d).
    @discardableResult
    private func commitBytes(_ key: String, _ entryID: String, _ bytes: Int64) -> Bool {
        guard var v = viewers[key] else { return false }
        let remaining = v.manifest.budget.reservations[entryID] ?? 0
        if bytes > remaining {
            guard let extra = try? v.manifest.budget.reserve(job: entryID, bytes: bytes - remaining, freeBytes: nil), extra.granted else { return false }
            v.manifest.budget = extra.budget
        }
        guard let result = try? v.manifest.budget.commit(job: entryID, bytes: bytes), result.granted else { return false }
        v.manifest.budget = result.budget
        viewers[key] = v
        saveManifest(key)
        return true
    }

    private func requestURL(_ server: Server, _ request: OfflineRequest, extra: [URLQueryItem] = []) throws -> URL {
        try ServerURLs.endpoint(server, path: String(request.path.drop { $0 == "/" }),
                                query: request.query.map { URLQueryItem(name: $0.name, value: $0.value) } + extra)
    }

    private func launchMedia(_ key: String, _ entry: OfflineEntry, account: Account, device: String, token: String) {
        #if os(iOS)
        guard let v = viewers[key], let media = entry.resources.first(where: { $0.role == .media }) else { return }
        let tag = TaskTag(viewerDir: OfflineFiles.viewerDirectory(accountKey: key), viewer: key, entryID: entry.id, resourceID: media.id, attempt: entry.job.attempt)
        let expensive = !v.manifest.wifiOnly || entry.job.cellularAllowed
        if entry.preset == .original {
            let resumeURL = v.files.resumeDataURL(entry.id, media.id)
            let task: URLSessionDownloadTask
            if let data = try? Data(contentsOf: resumeURL) {
                task = fileSession.downloadTask(withResumeData: data)
                try? FileManager.default.removeItem(at: resumeURL)
            } else {
                guard let url = try? requestURL(account.server, offlineOriginalRequest(itemId: entry.itemId)) else { return }
                var request = URLRequest(url: url)
                // Not shown: HTTP header.
                request.setValue(api.authorization(deviceID: device, token: token), forHTTPHeaderField: "Authorization")
                request.allowsExpensiveNetworkAccess = expensive
                request.allowsConstrainedNetworkAccess = expensive
                task = fileSession.downloadTask(with: MediaRequests.adding(request))
            }
            task.taskDescription = tag.description
            begin(task, asking: task.originalRequest)
        } else {
            let session = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
            guard let source = entry.sourceId,
                  let request = try? offlineVideoRequest(itemId: entry.itemId, sourceId: source, preset: entry.preset,
                                                         audioStreamIndex: entry.tracks.first { $0.type == "audio" && $0.available }?.serverIndex,
                                                         deviceId: device, playSessionId: session) else { return }
            // The same finite conversion as Android's, asked for as the server's HLS so the system can save it whole.
            let hls = OfflineRequest(path: "/Videos/\(entry.itemId)/master.m3u8",
                                     query: request.query.filter { !["static", "container"].contains($0.name) })
            guard let url = try? requestURL(account.server, hls, extra: [URLQueryItem(name: "ApiKey", value: token)]) else { return }
            var options: [String: Any] = [AVAssetDownloadTaskMinimumRequiredMediaBitrateKey: 0]
            if !expensive { options[AVAssetDownloadTaskPrefersHDRKey] = false }
            func launch(_ fields: [String: String]) {
                let asset = MediaRequests.asset(url, fields: fields)
                guard let task = hlsSession.makeAssetDownloadTask(asset: asset, assetTitle: entry.labels.title, assetArtworkData: nil, options: options) else { return }
                task.taskDescription = tag.description
                begin(task, asking: URLRequest(url: url))
            }
            let fields = HeaderStore.fields(for: url)
            guard !fields.isEmpty else { launch([:]); return }
            // A server that keeps the pieces elsewhere is asked without its headers, and its refusal ends the download.
            Task {
                let stays = await MediaRequests.keepsItsPieces(url, at: 0, fields: fields)
                guard viewers[key]?.manifest.entries.first(where: { $0.id == entry.id })?.job.attempt == entry.job.attempt else { return }
                launch(stays ? fields : [:])
            }
        }
        #endif
    }

    #if os(iOS)
    /// The system's background sessions follow a redirect wherever it leads and take the viewer's own headers along
    /// (AUTH-21). So a server with such headers is asked first by a session that stays on it, and a download that would
    /// leave for another host doesn't start. Any other answer is the download's own to report.
    private func begin(_ task: URLSessionTask, asking request: URLRequest?) {
        guard let request, let url = request.url, !HeaderStore.fields(for: url).isEmpty else { task.resume(); return }
        var question = MediaRequests.adding(request)
        // Not shown: HTTP header.
        question.setValue("bytes=0-0", forHTTPHeaderField: "Range")
        Task {
            if let (bytes, response) = try? await sidecarSession.bytes(for: question) {
                bytes.task.cancel()
                if let status = (response as? HTTPURLResponse)?.statusCode, (300..<400).contains(status) { task.cancel(); return }
            }
            task.resume()
        }
    }
    #endif

    private func stopTransfers(_ key: String, _ entryID: String, keepResume: Bool) {
        #if os(iOS)
        guard let v = viewers[key] else { return }
        Task {
            for task in await fileSession.allTasks + hlsSession.allTasks {
                guard let tag = TaskTag(task.taskDescription), tag.viewer == key, tag.entryID == entryID else { continue }
                stopping.insert(task.taskIdentifier)
                if keepResume, let download = task as? URLSessionDownloadTask, !(task is AVAssetDownloadTask) {
                    let data = await download.cancelByProducingResumeData()
                    if let data { try? v.files.write(data, to: v.files.resumeDataURL(entryID, tag.resourceID)) }
                } else {
                    task.cancel()
                }
            }
        }
        #endif
        if var v = viewers[key] {
            v.manifest.budget = v.manifest.budget.release(job: entryID).budget
            viewers[key] = v
            saveManifest(key)
        }
    }

    private func discardPartial(_ key: String, _ entryID: String) {
        guard var v = viewers[key], let e = v.manifest.entries.firstIndex(where: { $0.id == entryID }) else { return }
        let committed = v.manifest.entries[e].committedBytes()
        try? FileManager.default.removeItem(at: v.files.entryDirectory(entryID))
        for r in v.manifest.entries[e].resources.indices {
            v.manifest.entries[e].resources[r].complete = false
            v.manifest.entries[e].resources[r].bytes = nil
            v.manifest.entries[e].resources[r].sha256 = nil
        }
        if let result = try? v.manifest.budget.discard(job: entryID, committedBytes: committed) { v.manifest.budget = result.budget }
        viewers[key] = v
        saveManifest(key)
    }

    private func deleteOwned(_ key: String, _ entryID: String) {
        stopTransfers(key, entryID, keepResume: false)
        discardPartial(key, entryID)
        apply(key, entryID, OfflineJobEvent(op: "deleted"))
    }

    // MARK: Finishing

    private func verify(_ key: String, _ entryID: String, attempt: Int64) {
        guard let v = viewers[key], let entry = entry(key, entryID), let media = entry.resources.first(where: { $0.role == .media }) else { return }
        let url = v.files.resourceURL(entryID, media)
        let expected = entry.preset == .original ? expectedLength[key + "|" + entryID] : nil
        let runtime = entry.runtimeTicks
        let conversion = entry.preset != .original
        Task {
            let outcome: (ok: Bool, bytes: Int64, sha: String?, reason: String?) = await Task.detached(priority: .utility) {
                let bytes = OfflineFiles.size(of: url)
                guard bytes > 0 else { return (false, 0, nil, "empty") }
                if let expected, expected > 0, expected != bytes { return (false, bytes, nil, "length") }
                if conversion {
                    let duration = try? await AVURLAsset(url: url).load(.duration)
                    let ticks = duration.flatMap { $0.isNumeric ? Int64($0.seconds * 10_000_000) : nil }
                    if offlineConversionShort(expectedTicks: runtime, measuredTicks: ticks) { return (false, bytes, nil, "short") }
                }
                guard let sha = try? OfflineFiles.sha256(of: url) else { return (false, bytes, nil, "unreadable") }
                return (true, bytes, sha, nil)
            }.value
            guard let current = self.entry(key, entryID), current.job.attempt == attempt else { return }
            if outcome.ok {
                updateResource(key, entryID, media.id) { $0.complete = true; $0.bytes = outcome.bytes; $0.sha256 = outcome.sha }
                guard commitBytes(key, entryID, outcome.bytes) else {
                    apply(key, entryID, OfflineJobEvent(op: "fail", attempt: attempt, reason: "storage")); return
                }
                apply(key, entryID, OfflineJobEvent(op: "verified", attempt: attempt))
            } else {
                let again = verifyRetries[key + "|" + entryID, default: 0] < 1
                verifyRetries[key + "|" + entryID, default: 0] += 1
                apply(key, entryID, again ? OfflineJobEvent(op: "verify-failed", attempt: attempt, reason: outcome.reason)
                                          : OfflineJobEvent(op: "fail", attempt: attempt, reason: outcome.reason ?? "verify"))
                pump(key)
            }
        }
    }

    private var verifyRetries: [String: Int] = [:]
    private var expectedLength: [String: Int64] = [:]

    private func commit(_ key: String, _ entryID: String, attempt: Int64) {
        guard var v = viewers[key] else { return }
        let result = v.manifest.commitReady(entryId: entryID, attempt: attempt)
        guard result.ok else {
            log.error("commit refused: \(result.reason ?? "?", privacy: .public)")
            apply(key, entryID, OfflineJobEvent(op: "fail", attempt: attempt, reason: "commit"))
            return
        }
        v.manifest = result.manifest
        v.manifest.budget = v.manifest.budget.release(job: entryID).budget
        viewers[key] = v
        saveManifest(key)
        progress[key + "|" + entryID] = nil
        verifyRetries[key + "|" + entryID] = nil
        pump(key)
    }

    /// One attempt's transfer ended without the file. Failed means the server said so; otherwise wait for network.
    /// `asked` is what the transfer had asked with; its refusal ends that sign-in, never a newer one (AUTH-30).
    private func transferEnded(_ tag: TaskTag, error: Error?, status: Int?, asked: String? = nil) {
        guard let entry = entry(tag.viewer, tag.entryID), entry.job.attempt == tag.attempt, entry.job.phase == .transferring,
              let account = viewers[tag.viewer]?.account else { return }
        if let status, status != 401, !(200..<300).contains(status) {
            apply(tag.viewer, tag.entryID, OfflineJobEvent(op: "fail", attempt: tag.attempt, reason: status == 403 ? "denied" : "http-\(status)"))
            return
        }
        Task {
            let answered: Bool
            do { _ = try await api.itemFacts(account, itemID: entry.itemId); answered = true }
            catch OfflineAPI.Failure.server { answered = true }
            catch { answered = status == 401 }
            // A converted download only says that it broke, never that it was refused.
            let ended = answered ? await signInEnded(account, itemID: entry.itemId) : false
            guard let now = self.entry(tag.viewer, tag.entryID), now.job.attempt == tag.attempt else { return }
            if answered && networkUp {
                // The server is there and the transfer still broke: one restart, then a failed row.
                apply(tag.viewer, tag.entryID, OfflineJobEvent(op: "fail", attempt: tag.attempt, reason: ended || status == 401 ? "http-401" : "transfer"))
                if signInRenewed(account, asked: asked) { retry(account, tag.entryID) }
            } else {
                apply(tag.viewer, tag.entryID, OfflineJobEvent(op: "network-lost"))
                rest(tag.viewer, tag.entryID)
            }
        }
    }

    /// Whether the server has ended the downloads' own sign-in, by the owner's "Remove" or a new password: then it goes, and the next
    /// try fetches its own.
    private func signInEnded(_ account: Account, itemID: String) async -> Bool {
        let device = downloadDevice(account)
        guard let token = DownloadTokens.read(device) else { return true }
        var own = account
        own.accessToken = token; own.deviceID = device
        do { _ = try await api.itemFacts(own, itemID: itemID) } catch OfflineAPI.Failure.signedOut {
            // One made meanwhile stays.
            if DownloadTokens.read(device) == token { DownloadTokens.delete(device) }
            return true
        } catch {}
        return false
    }

    /// Rests between attempts: 5 s doubling to 5 minutes, each download on its own timer. A real network change ends every rest.
    private func rest(_ key: String, _ entryID: String) {
        let tag = key + "|" + entryID
        let delay = min(restDelay[tag].map { $0 * 2 } ?? 5, 300)
        restDelay[tag] = delay
        rests[tag]?.cancel()
        rests[tag] = Task { [weak self] in
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled, let self else { return }
            self.rests[tag] = nil
            self.apply(key, entryID, OfflineJobEvent(op: "network-back"))
            self.pump(key)
        }
    }

    private func pathChanged(up: Bool, expensive: Bool) {
        let changed = up != networkUp || expensive != networkExpensive
        networkUp = up; networkExpensive = expensive
        guard changed, started else { return }
        for tag in rests.keys { rests[tag]?.cancel() }
        rests = [:]; restDelay = [:]
        for (key, v) in viewers {
            for entry in v.manifest.entries {
                let allowed = networkAllows(v.manifest, entry.job)
                if Self.running(entry.job.phase), !allowed { apply(key, entry.id, OfflineJobEvent(op: "network-lost")) }
                if entry.job.phase == .waitingNetwork, allowed { apply(key, entry.id, OfflineJobEvent(op: "network-back")) }
            }
            pump(key)
            if up { Task { await sync(key) } }
        }
        if up { Task { await retryRevocations() } }
    }

    // MARK: The download set's own token (OFF-10)

    enum TokenError: Error { case needsPassword }

    func downloadDevice(_ account: Account) -> String {
        downloadsDevice(of: account.deviceID, user: account.userId, on: account.server)
    }

    private func downloadToken(_ account: Account, device: String) async throws -> String {
        if let token = DownloadTokens.read(device) { return token }
        guard try await api.quickConnectEnabled(account.server, deviceID: device) else { throw TokenError.needsPassword }
        let token = try await api.issueByQuickConnect(account, deviceID: device)
        guard settleIssuedToken(token, account: account, device: device) else { throw CancellationError() }
        return token
    }

    /// A token can arrive after its viewer signed out (the request was in flight): it isn't kept, and the server is
    /// asked to end it, so a removed viewer leaves no download sign-in behind (OFF-09/10).
    @discardableResult
    func settleIssuedToken(_ token: String, account: Account, device: String) -> Bool {
        if viewers[account.key] != nil { DownloadTokens.write(token, device); return true }
        // Not shown: log.
        log.notice("A download token arrived after its viewer signed out; ending it")
        PendingRevocations.add(.init(server: account.server.url.absoluteString, deviceID: device, serverID: account.server.serverId))
        Task { await revoke(server: account.server, deviceID: device, token: token) }
        return false
    }

    /// The viewer typed their password because Quick Connect is off; it's used once, for the token, and not kept.
    func providePassword(_ account: Account, _ password: String) async -> Bool {
        let device = downloadDevice(account)
        guard let token = try? await api.issueByPassword(account, deviceID: device, password: password),
              settleIssuedToken(token, account: account, device: device) else { return false }
        passwordNeeded.remove(account.key)
        for entry in entries(account) where signInMissing(entry) { retry(account, entry.id) }
        return true
    }

    /// AUTH-30: the server has just signed the downloads out with every other device; the new password signs them in again. One that
    /// was running may have been refused already, and its sign-in ended with that.
    func passwordChanged(_ account: Account, _ password: String) async {
        guard viewers[account.key] != nil, DownloadTokens.read(downloadDevice(account)) != nil || entries(account).contains(where: signInMissing) else { return }
        // What the system keeps to go on with a paused one still asks with the old sign-in.
        if let files = viewers[account.key]?.files {
            for entry in entries(account) { for resource in entry.resources { try? FileManager.default.removeItem(at: files.resumeDataURL(entry.id, resource.id)) } }
        }
        if !(await providePassword(account, password)) { passwordNeeded.insert(account.key) }
    }

    /// The downloads have been given another sign-in since `asked` was sent.
    func signInRenewed(_ account: Account, asked: String?) -> Bool {
        guard let asked, let now = DownloadTokens.read(downloadDevice(account)) else { return false }
        return !asked.contains(now)
    }

    private func signInMissing(_ entry: OfflineEntry) -> Bool {
        entry.job.phase == .failed && ["needs-password", "http-401", "token"].contains(entry.job.failure ?? "")
    }

    private func revoke(server: Server, deviceID: String, token: String) async {
        do {
            try await api.revoke(server, deviceID: deviceID, token: token)
            DownloadTokens.delete(deviceID)
            PendingRevocations.remove(deviceID)
        } catch OfflineAPI.Failure.signedOut {
            DownloadTokens.delete(deviceID); PendingRevocations.remove(deviceID)
        } catch {}
    }

    /// A revocation owed keeps being asked: every minute while the app runs, on any network change, and on every start.
    private func retryRevocations() async {
        for pending in PendingRevocations.all() {
            guard let url = URL(string: pending.server) else { continue }
            guard let token = DownloadTokens.read(pending.deviceID) else { PendingRevocations.remove(pending.deviceID); continue }
            let id = pending.serverID ?? ""
            // One saved before the id was: over plain http nobody can say whether its server answers there, so it waits.
            guard !id.isEmpty || WhoAnswers.plain(pending.server) == nil else { continue }
            await revoke(server: SignInGate.now(Server(url: url, id: id)), deviceID: pending.deviceID, token: token)
        }
    }

    // MARK: Persistence

    /// Storage full can't take the buttons away: a refused write keeps the state in memory and is tried again later.
    private func saveManifest(_ key: String) {
        guard let v = viewers[key] else { return }
        do { try v.files.prepare(); try v.files.write(Data(offlineEncodeManifest(v.manifest).utf8), to: v.files.manifestURL) }
        catch { log.error("manifest write failed: \(error.localizedDescription, privacy: .public)") }
    }

    private func saveOutbox(_ key: String) {
        guard let v = viewers[key], let data = try? JSONEncoder().encode(v.outbox) else { return }
        try? v.files.prepare(); try? v.files.write(data, to: v.files.outboxURL)
    }

    private func saveLastKnown(_ key: String) {
        guard let v = viewers[key], let data = try? JSONEncoder().encode(v.lastKnown) else { return }
        try? v.files.prepare(); try? v.files.write(data, to: v.files.lastKnownURL)
    }
}

// MARK: - System transfer callbacks

extension Downloads {
    /// Whether the response came from the viewer's server, after any redirects (`OfflineAPI.call` checks the same).
    nonisolated static func servedBy(_ server: URL, _ response: HTTPURLResponse) -> Bool {
        guard let final = response.url else { return false }
        return ServerURLs.isSameOrigin(server, final)
    }
}

#if os(iOS)

extension Downloads: URLSessionDownloadDelegate, AVAssetDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        let description = downloadTask.taskDescription
        MainActor.assumeIsolated {
            guard let tag = TaskTag(description) else { return }
            progress[tag.viewer + "|" + tag.entryID] = DownloadProgress(received: totalBytesWritten, total: totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : nil)
        }
    }

    /// The system's temporary file lasts only until this returns, so it's moved here, before anything else.
    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        let description = downloadTask.taskDescription
        let http = downloadTask.response as? HTTPURLResponse
        MainActor.assumeIsolated {
            guard let tag = TaskTag(description), let v = viewers[tag.viewer], let entry = entry(tag.viewer, tag.entryID),
                  entry.job.attempt == tag.attempt, let media = entry.resources.first(where: { $0.id == tag.resourceID }) else { return }
            // Background sessions follow redirects without asking the delegate, so a file another host answered is
            // refused here rather than saved as the viewer's media.
            guard let http, Self.servedBy(v.account.server.url, http) else { failedStatus[downloadTask.taskIdentifier] = -1; return }
            let status = http.statusCode
            // A sign-in page isn't a file: an HTML answer is a network interruption, before anything touches the partial.
            if (http.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased().contains("text/html") {
                failedStatus[downloadTask.taskIdentifier] = -1; return
            }
            guard (200..<300).contains(status) else { failedStatus[downloadTask.taskIdentifier] = status; return }
            let target = v.files.resourceURL(entry.id, media)
            do {
                try v.files.prepare()
                try FileManager.default.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
                try? FileManager.default.removeItem(at: target)
                // Name the file before hashing it: a kill after this costs a hash, not the download.
                try FileManager.default.moveItem(at: location, to: target)
                if http.expectedContentLength > 0, status == 200 { let length = http.expectedContentLength; expectedLength[tag.viewer + "|" + tag.entryID] = length }
                finished.insert(downloadTask.taskIdentifier)
            } catch {
                log.error("move failed: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didLoad timeRange: CMTimeRange, totalTimeRangesLoaded loadedTimeRanges: [NSValue], timeRangeExpectedToLoad: CMTimeRange) {
        let description = assetDownloadTask.taskDescription
        let loaded = loadedTimeRanges.map { $0.timeRangeValue.duration.seconds }.reduce(0, +)
        let total = timeRangeExpectedToLoad.duration.seconds
        MainActor.assumeIsolated {
            guard let tag = TaskTag(description), total > 0 else { return }
            progress[tag.viewer + "|" + tag.entryID] = DownloadProgress(fraction: min(1, loaded / total))
        }
    }

    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didFinishDownloadingTo location: URL) {
        let id = assetDownloadTask.taskIdentifier
        MainActor.assumeIsolated { hlsLocations[id] = location }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let description = task.taskDescription, id = task.taskIdentifier
        let isAsset = task is AVAssetDownloadTask
        // Not shown: HTTP header.
        let asked = (task as? AVAssetDownloadTask)?.urlAsset.url.query ?? task.originalRequest?.value(forHTTPHeaderField: "Authorization")
        MainActor.assumeIsolated {
            defer { stopping.remove(id); finished.remove(id); failedStatus[id] = nil; hlsLocations[id] = nil }
            guard let tag = TaskTag(description) else { return }
            if stopping.contains(id) {
                if let location = hlsLocations[id] { try? FileManager.default.removeItem(at: location) }
                return
            }
            if isAsset {
                guard error == nil, let location = hlsLocations[id], let v = viewers[tag.viewer], let entry = entry(tag.viewer, tag.entryID),
                      entry.job.attempt == tag.attempt, let media = entry.resources.first(where: { $0.id == tag.resourceID }) else {
                    if let location = hlsLocations[id] { try? FileManager.default.removeItem(at: location) }
                    transferEnded(tag, error: error, status: nil, asked: asked); return
                }
                let target = v.files.resourceURL(entry.id, media)
                do {
                    try FileManager.default.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
                    try? FileManager.default.removeItem(at: target)
                    try FileManager.default.moveItem(at: location, to: target)
                } catch {
                    log.error("package move failed: \(error.localizedDescription, privacy: .public)")
                    transferEnded(tag, error: error, status: nil, asked: asked); return
                }
                apply(tag.viewer, tag.entryID, OfflineJobEvent(op: "transfer-complete", attempt: tag.attempt))
                return
            }
            if let status = failedStatus[id] { transferEnded(tag, error: nil, status: status == -1 ? nil : status, asked: asked); return }
            if error == nil, finished.contains(id) {
                apply(tag.viewer, tag.entryID, OfflineJobEvent(op: "transfer-complete", attempt: tag.attempt))
                return
            }
            // A dropped body keeps what the system can resume from.
            if let data = (error as NSError?)?.userInfo[NSURLSessionDownloadTaskResumeData] as? Data, let v = viewers[tag.viewer] {
                try? v.files.write(data, to: v.files.resumeDataURL(tag.entryID, tag.resourceID))
            }
            transferEnded(tag, error: error, status: nil, asked: asked)
        }
    }
}
#endif

/// Each system task says whose download it is and which attempt started it, so a callback from an
/// attempt that was replaced (or from a viewer who signed out) touches nothing.
struct TaskTag: CustomStringConvertible {
    let viewerDir: String
    let viewer: String
    let entryID: String
    let resourceID: String
    let attempt: Int64

    init(viewerDir: String, viewer: String, entryID: String, resourceID: String, attempt: Int64) {
        self.viewerDir = viewerDir; self.viewer = viewer; self.entryID = entryID; self.resourceID = resourceID; self.attempt = attempt
    }

    init?(_ text: String?) {
        guard let text, let data = Data(base64Encoded: text),
              let parts = try? JSONDecoder().decode([String].self, from: data), parts.count == 6, parts[0] == "v1",
              let attempt = Int64(parts[5]) else { return nil }
        self.init(viewerDir: parts[1], viewer: parts[2], entryID: parts[3], resourceID: parts[4], attempt: attempt)
    }

    var description: String {
        (try? JSONEncoder().encode(["v1", viewerDir, viewer, entryID, resourceID, String(attempt)]))?.base64EncodedString() ?? ""
    }
}

/// Which originals this device can play as they are (OFF-02: Original requires local codec and track support).
enum OriginalSupport {
    static func playsHere(_ source: MediaSource?, on device: AppleVideo = .device) -> Bool {
        guard let source else { return false }
        let containers = Set((source.container ?? "").lowercased().split(separator: ",").map(String.init))
        guard !containers.isDisjoint(with: ["mp4", "m4v", "mov"]) else { return false }
        let picture = source.mediaStreams.first { $0.type == "Video" }, video = picture?.codec?.lowercased()
        let audio = source.mediaStreams.filter { $0.type == "Audio" }.compactMap { $0.codec?.lowercased() }
        let videoOK: Bool
        switch video {
        case nil, "h264", "mpeg4": videoOK = true
        // Under any other name (hev1) the player shows no picture.
        case "hevc", "h265": videoOK = device.hevcLevel > 0 && picture?.codecTag.map { ["hvc1", "dvh1"].contains($0.lowercased()) } ?? true
        case "av1": videoOK = device.av1Level > 0
        default: videoOK = false
        }
        let audioOK = audio.isEmpty || audio.contains { ["aac", "ac3", "eac3", "mp3", "alac", "flac", "opus"].contains($0) }
        return videoOK && audioOK
    }

    /// An original audio file's name ending, so AVFoundation reads it as what it is (a FLAC named .mp4 doesn't play), or nil
    /// when AVFoundation can't play that container as it is (MUS-PD02: Ogg, Matroska, WMA and the like are converted when
    /// streamed, so their originals aren't downloaded on Apple).
    static func audioExtension(_ container: String?) -> String? {
        guard let first = container?.lowercased().split(separator: ",").first.map(String.init),
              AppleMusicProfile.direct.contains(where: { $0.container.split(separator: ",").contains(Substring(first)) }) else { return nil }
        switch first {
        case "mp4", "mov", "m4b": return "m4a"
        case "aif": return "aiff"
        default: return first
        }
    }

    static func fileExtension(_ container: String?) -> String {
        let first = (container ?? "mp4").lowercased().split(separator: ",").first.map(String.init) ?? "mp4"
        return ["mp4", "m4v", "mov"].contains(first) ? first : "mp4"
    }
}

/// The download set's token, in the Keychain on a device; an unsigned simulator build has no Keychain,
/// so there (only) it falls back to a protected file, as the account store does.
/// What start-up may clear: per-viewer folders and download tokens no known viewer owns.
enum OfflineOrphans {
    static func folders(present: [String], known: Set<String>) -> [String] {
        present.filter { $0.hasPrefix("v-") && !known.contains($0) }.sorted()
    }
    static func tokens(present: [String], known: Set<String>, owed: Set<String>) -> [String] {
        present.filter { !known.contains($0) && !owed.contains($0) }.sorted()
    }
}

enum DownloadTokens {
    private static func service(_ device: String) -> String { "app.pictureshow.offline-token." + device }
    private static func fallback(_ device: String) -> URL { OfflineFiles.base.appendingPathComponent(".t-" + device) }
    private static var simulator: Bool {
        #if targetEnvironment(simulator)
        return true
        #else
        return false
        #endif
    }

    static func read(_ device: String) -> String? {
        let (data, status) = SystemKeychain().read(service: service(device))
        if let data { return String(data: data, encoding: .utf8) }
        if simulator || status == errSecMissingEntitlement, let data = try? Data(contentsOf: fallback(device)) { return String(data: data, encoding: .utf8) }
        return nil
    }

    static func write(_ token: String, _ device: String) {
        let status = SystemKeychain().write(Data(token.utf8), service: service(device))
        guard status != errSecSuccess, simulator || status == errSecMissingEntitlement else { return }
        try? OfflineFiles.makeProtectedDirectory(OfflineFiles.base)
        #if os(iOS)
        try? Data(token.utf8).write(to: fallback(device), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #endif
    }

    /// Every download-set device with a stored token, from the Keychain and the simulator fallback files.
    static func allDevices() -> [String] {
        var devices: Set<String> = []
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecReturnAttributes as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitAll]
        var result: CFTypeRef?
        if SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess, let items = result as? [[String: Any]] {
            for item in items {
                if let svc = item[kSecAttrService as String] as? String, svc.hasPrefix("app.pictureshow.offline-token.") {
                    devices.insert(String(svc.dropFirst("app.pictureshow.offline-token.".count)))
                }
            }
        }
        for name in (try? FileManager.default.contentsOfDirectory(atPath: OfflineFiles.base.path)) ?? [] where name.hasPrefix(".t-") {
            devices.insert(String(name.dropFirst(3)))
        }
        return devices.sorted()
    }

    static func delete(_ device: String) {
        SystemKeychain().delete(service: service(device))
        try? FileManager.default.removeItem(at: fallback(device))
    }
}

/// Download-set tokens still owed a revocation after a sign-out with the server out of reach. No token here.
enum PendingRevocations {
    struct Item: Codable, Equatable { let server: String; let deviceID: String; var serverID: String? }
    private static let key = "offline.pendingRevocations.v1"
    static func all() -> [Item] {
        (UserDefaults.standard.data(forKey: key)).flatMap { try? JSONDecoder().decode([Item].self, from: $0) } ?? []
    }
    static func add(_ item: Item) { save(all().filter { $0.deviceID != item.deviceID } + [item]) }
    static func remove(_ device: String) { save(all().filter { $0.deviceID != device }) }
    private static func save(_ items: [Item]) { UserDefaults.standard.set(try? JSONEncoder().encode(items), forKey: key) }
}

extension OfflineEntry {
    /// The title as the manifest remembers it, for screens that draw a `MediaItem` while the server is away.
    var offlineItem: MediaItem {
        // Not shown: Jellyfin item types.
        var item = MediaItem(id: itemId, name: labels.title, type: kind == .episode ? "Episode" : "Movie", runTimeTicks: runtimeTicks)
        item.seriesName = labels.seriesName
        item.seriesId = labels.seriesId
        item.seasonId = labels.seasonId
        item.parentIndexNumber = labels.seasonNumber
        item.indexNumber = labels.episodeNumber
        item.productionYear = labels.year
        item.overview = labels.overview
        return item
    }

    var qualityLabel: String {
        switch preset {
        // For translators: a download's quality: the file as it is on the server.
        case .original: return tr("Original")
        case .video720: return tr("Compatible, up to 720p")
        case .video1080: return tr("Compatible, up to 1080p")
        case .audio128: return tr("Compatible audio, 128 kbps")
        case .audio256: return tr("Compatible audio, 256 kbps")
        }
    }

    /// "Not downloaded: Spanish audio; English and French subtitles", each language once.
    var notDownloadedSummary: String? {
        func names(_ type: String) -> [String] {
            var seen: [String] = [], unnamed = 0
            for track in undownloadedTracks(type: type) {
                guard let code = track.language, !code.isEmpty else { unnamed += 1; continue }
                let name = Words.locale.localizedString(forLanguageCode: code).map(Words.given) ?? code
                if !seen.contains(name) { seen.append(name) }
            }
            if unnamed > 0 { seen.append(trn(unnamed, "{n} other", "{n} others")) }
            return seen
        }
        var parts: [String] = []
        let audio = names("audio"), subs = names("subtitle")
        if !audio.isEmpty {
            // For translators: "Spanish and French audio". {languages} may hold several.
            parts.append(tr("{languages} audio", ["languages": listed(audio)]))
        }
        if !subs.isEmpty {
            // For translators: "Spanish and French subtitles". {languages} may hold several.
            parts.append(tr("{languages} subtitles", ["languages": listed(subs)]))
        }
        guard let first = parts.first else { return nil }
        let joined = parts.dropFirst().reduce(first) { some, next in
            // For translators: two groups after each other: "Spanish audio; French subtitles".
            tr("{some}; {next}", ["some": some, "next": next])
        }
        // For translators: {tracks} is "Spanish audio; French subtitles", or one of the two.
        return tr("Not downloaded: {tracks}", ["tracks": joined])
    }
}

extension OfflineTrack {
    /// Fallback labels saved on disk stay in English and are translated here when shown.
    var shownLabel: String {
        if label == "Audio" { return tr("Audio") }
        if label == "Subtitles" { return tr("Subtitles") }
        return label
    }
}
