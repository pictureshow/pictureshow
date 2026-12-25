// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if DEBUG && os(iOS)
import AVFoundation
import PictureshowCore

/// Test seam: PICTURESHOW_STAGE=film opens the app for a made-up viewer with a two-minute film of its own in the player,
/// as a finished download, so a UI test touches the real player without a server. Debug builds only.
enum DebugStage {
    private static let on = ProcessInfo.processInfo.environment["PICTURESHOW_STAGE"] == "film"
    private static let viewer = Account(server: Server(url: URL(string: "https://stage.invalid")!, id: "stage"), userId: "0123456789abcdef0123456789abcdef",
                                        username: "Viewer", accessToken: "stage", deviceID: "stage")
    private final class Kept: KeychainBackend {
        private var data: [String: Data] = [:]
        func read(service: String) -> (Data?, OSStatus) { (data[service], data[service] == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ new: Data, service: String) -> OSStatus { data[service] = new; return errSecSuccess }
        func delete(service: String) { data[service] = nil }
    }

    static var store: AccountStore {
        guard on else { return AccountStore() }
        let store = AccountStore(fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("stage.json"), keychain: Kept())
        try? store.save(AccountSnapshot(servers: [viewer.server], accounts: [viewer], selected: viewer.key))
        return store
    }

    private static var played = false
    @MainActor static func play(_ app: AppModel) async {
        guard on, !played else { return }
        played = true
        guard let film = try? await film() else { return }
        let entry = OfflineEntry(id: "stage:original", itemId: "stage", kind: .movie, preset: .original, runtimeTicks: 1_200_000_000,
                                 labels: OfflineLabels(title: "A Spring Crossing"),
                                 resources: [OfflineResource(id: "media", role: .media, path: "media.mp4", bytes: 1, sha256: "x", complete: true)],
                                 tracks: [], job: OfflineJob(phase: .ready, failure: nil))
        app.player = PlayerRequest(account: viewer, item: MediaItem(id: "stage", name: "A Spring Crossing", runTimeTicks: 1_200_000_000), fromStart: true,
                                   local: LocalMedia(accountKey: viewer.key, entry: entry, url: film, subtitles: []))
    }

    /// Two minutes of grey that gets lighter.
    private static func film() async throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("stage-film.mp4")
        try? FileManager.default.removeItem(at: url)
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 640, AVVideoHeightKey: 360])
        let frames = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: 640, kCVPixelBufferHeightKey as String: 360])
        writer.add(input)
        writer.startWriting(); writer.startSession(atSourceTime: .zero)
        for n in 0..<480 {
            while !input.isReadyForMoreMediaData { try await Task.sleep(for: .milliseconds(5)) }
            var made: CVPixelBuffer?
            CVPixelBufferCreate(nil, 640, 360, kCVPixelFormatType_32BGRA, nil, &made)
            guard let frame = made else { continue }
            CVPixelBufferLockBaseAddress(frame, [])
            memset(CVPixelBufferGetBaseAddress(frame), Int32(40 + n / 4), CVPixelBufferGetDataSize(frame))
            CVPixelBufferUnlockBaseAddress(frame, [])
            frames.append(frame, withPresentationTime: CMTime(value: CMTimeValue(n), timescale: 4))
        }
        input.markAsFinished(); writer.endSession(atSourceTime: CMTime(value: 120, timescale: 1))
        await writer.finishWriting()
        return url
    }
}
#endif
