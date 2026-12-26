// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
import PictureshowCore
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

final class OfflineAppTests: XCTestCase {
    private func entry(phase: OfflinePhase = .ready, failure: String? = nil, tracks: [OfflineTrack] = []) -> OfflineEntry {
        OfflineEntry(id: "i1:original", itemId: "i1", kind: .episode, preset: .original, runtimeTicks: 600_000_000,
                     labels: OfflineLabels(title: "A Spring Crossing", seriesName: "Open Frames", seasonNumber: 2, episodeNumber: 3),
                     resources: [OfflineResource(id: "media", role: .media, path: "media.mp4", bytes: 2_000_000, sha256: "x", complete: true)],
                     tracks: tracks, job: OfflineJob(phase: phase, failure: failure))
    }

    func testTaskTagRoundTripsAndRejectsForeignDescriptions() {
        let tag = TaskTag(viewerDir: "v-abc", viewer: "https://s.example.test|u1", entryID: "i1:video720", resourceID: "media", attempt: 7)
        let back = TaskTag(tag.description)
        XCTAssertEqual(back?.viewer, "https://s.example.test|u1")
        XCTAssertEqual(back?.entryID, "i1:video720")
        XCTAssertEqual(back?.attempt, 7)
        XCTAssertNil(TaskTag("not a tag"))
        XCTAssertNil(TaskTag(nil))
    }

    func testViewerDirectoryHasNothingPersonalInIt() {
        let dir = OfflineFiles.viewerDirectory(accountKey: "https://media.example.test|someone")
        XCTAssertTrue(dir.hasPrefix("v-"))
        XCTAssertFalse(dir.contains("example"))
        XCTAssertFalse(dir.contains("someone"))
        XCTAssertEqual(dir, OfflineFiles.viewerDirectory(accountKey: "https://media.example.test|someone"))
    }

    /// OFF-03b: percent only with a known total; unknown length shows received bytes.
    func testProgressNeverInventsATotal() {
        let running = entry(phase: .transferring)
        XCTAssertEqual(DownloadWords.state(running, DownloadProgress(received: 500, total: 1000), wifiOnly: true).hasPrefix("Downloading · 50%"), true)
        let unknown = DownloadWords.state(running, DownloadProgress(received: 5_000_000, total: nil), wifiOnly: true)
        XCTAssertFalse(unknown.contains("%"))
        XCTAssertTrue(unknown.contains("MB"))
        XCTAssertEqual(DownloadWords.state(running, nil, wifiOnly: true), "Downloading")
    }

    /// OFF-08: after our own write is read back, the server's answer becomes the base. Otherwise the next local change
    /// sees the position we wrote as someone else's and keeps it as a conflict (observed: completion left the old position).
    func testAcknowledgedWriteBecomesTheNextBase() throws {
        let base = OfflineUserData()
        var entry = try XCTUnwrap(reduceOfflineOutbox(nil, OfflineOutboxEvent(op: "viewing", server: "s", viewer: "v", itemId: "i",
                                                                              positionTicks: 217_670_000, sequence: 1, base: base)).entry)
        var result = try reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "reconnect", server: "s", viewer: "v"))
        let empty = OfflineUserData()
        result = try reduceOfflineOutbox(result.entry, OfflineOutboxEvent(op: "server-state", current: empty))
        XCTAssertEqual(result.effect, "write")
        entry = try XCTUnwrap(result.entry)
        result = try reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "write-result", status: 200))
        var written = OfflineUserData(); written.positionTicks = 217_670_000
        let readback = OfflineOutboxEvent(op: "readback", current: written)
        result = try reduceOfflineOutbox(result.entry, readback)
        XCTAssertNil(result.entry)
        let next = try XCTUnwrap(Downloads.serverStateAfter(result, readback))
        XCTAssertEqual(next.positionTicks, 217_670_000)
        // The completion that follows, judged against that base, writes rather than conflicting.
        let done = try XCTUnwrap(reduceOfflineOutbox(nil, OfflineOutboxEvent(op: "completed", server: "s", viewer: "v", itemId: "i", sequence: 2, base: next)).entry)
        let judged = try reduceOfflineOutbox(done, OfflineOutboxEvent(op: "server-state", current: written))
        XCTAssertEqual(judged.effect, "write")
        XCTAssertNil(judged.entry?.conflict)
    }

    /// Sizes read as numbers: an empty budget says "0 bytes", never "Zero KB".
    func testSizesAreAlwaysNumeric() {
        XCTAssertTrue(DownloadWords.bytes(0).hasPrefix("0 "), DownloadWords.bytes(0))
        XCTAssertTrue(DownloadWords.bytes(3_700_000).hasSuffix("MB"))
    }

    func testFailedRowsUsePlainWordsNeverCodes() {
        for reason in ["needs-password", "http-404", "short", "verify", "transfer", nil, "something-new"] {
            let words = DownloadWords.state(entry(phase: .failed, failure: reason), nil, wifiOnly: true)
            XCTAssertFalse(words.contains("-"), "raw code in \(words)")
            XCTAssertFalse(words.isEmpty)
        }
    }

    func testWaitingSaysWhichNetwork() {
        let waiting = entry(phase: .waitingNetwork)
        XCTAssertEqual(DownloadWords.state(waiting, nil, wifiOnly: true), "Waiting for Wi-Fi")
        XCTAssertEqual(DownloadWords.state(waiting, nil, wifiOnly: false), "Waiting for a connection")
    }

    func testNotDownloadedTracksAreSummarisedOncePerLanguage() {
        let tracks = [
            OfflineTrack(serverIndex: 1, type: "audio", label: "English", language: "eng"),
            OfflineTrack(serverIndex: 2, type: "audio", label: "Spanish", language: "spa", available: false),
            OfflineTrack(serverIndex: 3, type: "subtitle", label: "Spanish", language: "spa", available: false),
            OfflineTrack(serverIndex: 4, type: "subtitle", label: "Spanish SDH", language: "spa", available: false),
            OfflineTrack(serverIndex: 5, type: "subtitle", label: "Track 5", available: false),
        ]
        let summary = entry(tracks: tracks).notDownloadedSummary ?? ""
        XCTAssertTrue(summary.hasPrefix("Not downloaded: "))
        XCTAssertEqual(summary.components(separatedBy: "Spanish").count - 1, 2, summary) // once for audio, once for subtitles
        XCTAssertTrue(summary.contains("1 other"), summary)
        XCTAssertNil(entry(tracks: [tracks[0]]).notDownloadedSummary)
    }

    func testOriginalIsOfferedOnlyWhenThisDeviceCanPlayIt() throws {
        func source(_ container: String, video: String, audio: String) throws -> MediaSource {
            let json: [String: Any] = ["Id": "s", "Container": container, "MediaStreams": [
                ["Index": 0, "Type": "Video", "Codec": video], ["Index": 1, "Type": "Audio", "Codec": audio]]]
            return try JSONDecoder().decode(MediaSource.self, from: JSONSerialization.data(withJSONObject: json))
        }
        XCTAssertTrue(OriginalSupport.playsHere(try source("mp4", video: "h264", audio: "aac")))
        let decodes = AppleVideo(hevcLevel: 153, av1Level: 13), not = AppleVideo()
        for codec in ["hevc", "av1"] {
            XCTAssertTrue(OriginalSupport.playsHere(try source("mov,mp4,m4a", video: codec, audio: "eac3"), on: decodes))
            XCTAssertFalse(OriginalSupport.playsHere(try source("mov,mp4,m4a", video: codec, audio: "eac3"), on: not))
        }
        XCTAssertFalse(OriginalSupport.playsHere(try source("mkv", video: "h264", audio: "aac")))
        XCTAssertFalse(OriginalSupport.playsHere(try source("mp4", video: "h264", audio: "dts")))
        XCTAssertFalse(OriginalSupport.playsHere(nil))
    }

    /// OFF-01: a season's sizes are the chosen episodes' together, and a quality one of them can't have isn't offered for all.
    func testASeasonsDownloadCountsTheChosenEpisodesAndLeavesOutTheMissingOnes() {
        func episode(_ id: String, container: String, size: Int64?, missing: Bool = false) -> [String: Any] {
            var source: [String: Any] = ["Id": id, "Container": container, "MediaStreams": [["Index": 0, "Type": "Video", "Codec": "h264"], ["Index": 1, "Type": "Audio", "Codec": "aac"]]]
            source["Size"] = size
            return ["Id": id, "Name": id, "Type": "Episode", "LocationType": missing ? "Virtual" : "FileSystem", "CanDownload": true,
                    "RunTimeTicks": 12_000_000_000, "MediaSources": missing ? [[String: Any]]() : [source]]
        }
        let facts = OfflineAPI.facts(["Items": [episode("e1", container: "mp4", size: 1_000), episode("e2", container: "mp4", size: 2_000),
                                                 episode("e3", container: "mkv", size: 4_000), episode("e4", container: "mp4", size: nil)]])
        XCTAssertEqual(facts.map(\.item.id), ["e1", "e2", "e3", "e4"])
        XCTAssertTrue(OfflineAPI.facts(["Items": [episode("gone", container: "mp4", size: nil, missing: true)]])[0].item.isMissing)
        let policy = OfflinePolicy(enableDownloads: true, enablePlayback: true, videoTranscoding: true, audioTranscoding: true)
        let options = DownloadOptions(titles: facts.map { DownloadOptions.Title($0.item, $0.video, policy: policy) }, freeBytes: nil, capBytes: nil, usedBytes: 0)
        func original(_ chosen: Set<String>) -> DownloadOptions.Choice? { options.choices(for: chosen).first { $0.preset == .original } }
        XCTAssertNil(original(["e1", "e2"])?.refused)
        XCTAssertEqual(original(["e1", "e2"])?.bytes, 3_000)
        XCTAssertEqual(original(["e1", "e2"])?.counted, true)
        XCTAssertEqual(original(["e1", "e4"])?.counted, false, "one size isn't known")
        XCTAssertEqual(original(["e1", "e3"])?.refused, "original", "this device doesn't play the third one's file")
        let small = options.choices(for: ["e1", "e3"]).first { $0.preset == .video720 }
        XCTAssertNotNil(small)
        XCTAssertNil(small?.refused, "its conversion plays")
    }

    func testOfflineItemCarriesWhatTheNextEpisodeCardShows() {
        let item = entry().offlineItem
        XCTAssertEqual(item.type, "Episode")
        XCTAssertEqual(item.seriesName, "Open Frames")
        XCTAssertEqual(item.parentIndexNumber, 2)
        XCTAssertEqual(item.indexNumber, 3)
        XCTAssertEqual(item.runTimeTicks, 600_000_000)
    }

    func testLocalTrackRowsListOnlyWhatIsOnThisDevice() {
        let tracks = [
            OfflineTrack(serverIndex: 1, type: "audio", label: "English", language: "eng", isDefault: true),
            OfflineTrack(serverIndex: 2, type: "audio", label: "Spanish", language: "spa", available: false),
            OfflineTrack(serverIndex: 3, type: "subtitle", label: "English", language: "eng", resourceId: "sub-3"),
            OfflineTrack(serverIndex: 4, type: "subtitle", label: "French", language: "fre", available: false),
        ]
        let media = LocalMedia(accountKey: "k", entry: entry(tracks: tracks), url: URL(fileURLWithPath: "/tmp/x.mp4"),
                               subtitles: [LocalSubtitle(serverIndex: 3, label: "English", language: "eng", url: URL(fileURLWithPath: "/tmp/x.vtt"))])
        XCTAssertEqual(LocalTracks.streams(media, type: "audio").map(\.index), [1])
        XCTAssertEqual(LocalTracks.streams(media, type: "subtitle").map(\.index), [3])
        XCTAssertEqual(LocalTracks.streams(media, type: "audio").first?.type, "Audio")
    }
}

/// OFF-09: removal clears a viewer's downloads whether or not the session is still alive; start-up clears what no
/// viewer owns. Found by review: an expired viewer's Remove used to leave its downloads and token behind.
@MainActor
final class OfflineOwnershipTests: XCTestCase {
    private final class MemoryKeychain: KeychainBackend {
        var stored: Data?
        func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
        func delete(service: String) { stored = nil }
    }

    private func model(with accounts: [Account]) throws -> AppModel {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("accounts-\(UUID().uuidString).json"),
                                 keychain: MemoryKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: accounts.map(\.server), accounts: accounts, selected: accounts.first?.key))
        return AppModel(store: store)
    }

    private func downloadsFolder(for account: Account) throws -> URL {
        let root = OfflineFiles(accountKey: account.key).root
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try Data("{}".utf8).write(to: root.appendingPathComponent("manifest.json"))
        return root
    }

    private func account(_ user: String, token: String) -> Account {
        Account(server: Server(url: URL(string: "https://media.example.test")!, id: "srv"), userId: user, username: user, accessToken: token, deviceID: "dev-\(user)")
    }

    func testRemovingAnExpiredViewerClearsItsDownloads() throws {
        try XCTSkipUnless(Downloads.supported, "Apple TV has no downloads (OFF-PD03)")
        let expired = account("expired-\(UUID().uuidString.prefix(6))", token: "")
        let folder = try downloadsFolder(for: expired)
        let app = try model(with: [expired])
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.path), "an expired session keeps its downloads")
        app.remove(expired)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
    }

    func testSigningOutAnExpiredViewerClearsItsDownloads() throws {
        try XCTSkipUnless(Downloads.supported, "Apple TV has no downloads (OFF-PD03)")
        let expired = account("expired-\(UUID().uuidString.prefix(6))", token: "")
        let folder = try downloadsFolder(for: expired)
        let app = try model(with: [expired])
        app.signOut(expired)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
    }

    func testASignedOutViewersLeftoverDownloadsAreClearedAtStart() throws {
        try XCTSkipUnless(Downloads.supported, "Apple TV has no downloads (OFF-PD03)")
        var gone = account("gone-\(UUID().uuidString.prefix(6))", token: "")
        gone.signedOut = true
        let folder = try downloadsFolder(for: gone)
        _ = try model(with: [gone])
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path), "a signed-out viewer owns no downloads")
    }

    func testATokenThatArrivesAfterSignOutIsNotKept() throws {
        try XCTSkipUnless(Downloads.supported, "Apple TV has no downloads (OFF-PD03)")
        let gone = account("late-\(UUID().uuidString.prefix(6))", token: "")
        let app = try model(with: [])
        let device = "pictureshow-dl-test-\(UUID().uuidString)"
        defer { DownloadTokens.delete(device); PendingRevocations.remove(device) }
        XCTAssertFalse(app.downloads.settleIssuedToken("issued-late", account: gone, device: device))
        XCTAssertNil(DownloadTokens.read(device))
        XCTAssertTrue(PendingRevocations.all().contains { $0.deviceID == device }, "the server is asked to end it")
    }

    /// AUTH-30: a new password ends the downloads' sign-in and makes another; a transfer still running with the old one is refused after that.
    func testARefusedDownloadGoesOnOnlyWithANewerSignIn() throws {
        try XCTSkipUnless(Downloads.supported, "Apple TV has no downloads (OFF-PD03)")
        let viewer = account("renewed-\(UUID().uuidString.prefix(6))", token: "t")
        let downloads = try model(with: [viewer]).downloads, device = downloads.downloadDevice(viewer)
        defer { DownloadTokens.delete(device) }
        DownloadTokens.write("new", device)
        XCTAssertTrue(downloads.signInRenewed(viewer, asked: "MediaBrowser Token=\"old\""), "the download goes on with the new one")
        XCTAssertFalse(downloads.signInRenewed(viewer, asked: "MediaBrowser Token=\"new\""), "refused with the one there is: no second try by itself")
        XCTAssertFalse(downloads.signInRenewed(viewer, asked: nil))
    }

    func testOrphansAreFoldersAndTokensNoViewerOwns() {
        XCTAssertEqual(OfflineOrphans.folders(present: ["v-aaa", "v-bbb", ".t-x", "notes"], known: ["v-aaa"]), ["v-bbb"])
        XCTAssertEqual(OfflineOrphans.tokens(present: ["d1", "d2", "d3"], known: ["d1"], owed: ["d3"]), ["d2"])
    }
}

/// The download limit's default comes from the volume's size, read through a folder that exists even before the app has
/// written anything (a first download on a fresh install sat at "Waiting for storage space" when it didn't).
final class OfflineVolumeProbeTests: XCTestCase {
    func testAVolumeIsReadThroughTheNearestFolderThatExists() throws {
        let tmp = FileManager.default.temporaryDirectory
        let missing = tmp.appendingPathComponent(UUID().uuidString).appendingPathComponent("Application Support/Offline", isDirectory: true)
        XCTAssertNil(try? missing.deletingLastPathComponent().resourceValues(forKeys: [.volumeTotalCapacityKey]).volumeTotalCapacity,
                     "a path that isn't there has no volume to ask about")
        let probe = OfflineFiles.existingAncestor(of: missing)
        XCTAssertTrue(FileManager.default.fileExists(atPath: probe.path))
        XCTAssertEqual(probe.standardizedFileURL.path, tmp.standardizedFileURL.path)
        let total = try XCTUnwrap(probe.resourceValues(forKeys: [.volumeTotalCapacityKey]).volumeTotalCapacity)
        XCTAssertNotNil(offlineDefaultCap(quotaBytes: Int64(total)))
    }
}
