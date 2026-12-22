// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import AVFoundation
import CoreImage
import Network
import PictureshowCore
import UIKit
import os

/// Pictures in the system player's own scrubber. Apple TV draws them from one place only, a track of single frames named
/// in the stream's master playlist, and the server's preview pictures are sheets of JPEGs. So this hands the player the
/// server's own master playlist with such a track added, and makes each frame of it from those sheets when the scrubber
/// asks. The film itself still comes straight from the server.
final class ScrubPreviews: @unchecked Sendable {
    struct Pictures: Sendable {
        let item: MediaItem
        let source: String
        let info: TrickplayInfo
        let seconds: Double
        let account: Account
        let client: JellyfinClient
    }

    private static let log = Logger(subsystem: "app.pictureshow", category: "ScrubPreviews")
    private let queue = DispatchQueue(label: "app.pictureshow.scrub-previews")
    private let master: URL
    private let pictures: Pictures
    private let size: CGSize
    /// Other apps on this device could reach a local port; without this they get nothing.
    private let secret = UUID().uuidString
    private var listener: NWListener?
    /// What to play instead of the server's own address, once `start` has said yes.
    private(set) var address: URL?
    private static let session = URLSession(configuration: .ephemeral, delegate: OriginRedirects(), delegateQueue: nil)
    private var playlist = Data(), header = Data()
    private var frames: [Int: Data] = [:]
    private var latest: UIImage?

    init(master: URL, pictures: Pictures) {
        self.master = master
        self.pictures = pictures
        // The encoder takes even sizes only; a wide film's sheets can have an odd height.
        size = CGSize(width: pictures.info.width & ~1, height: pictures.info.height & ~1)
    }

    deinit { listener?.cancel() }
    func stop() { queue.async { [self] in listener?.cancel(); listener = nil; frames = [:] } }

    /// False when the stream should open as it is.
    func start() async -> Bool {
        guard let blank = await encode(nil, at: 0), let codec = Self.codec(blank.header) else { return false }
        var request = MediaRequests.adding(URLRequest(url: master, timeoutInterval: 2))
        request.setValue("application/vnd.apple.mpegurl", forHTTPHeaderField: "Accept")
        guard let (data, response) = try? await Self.session.data(for: request), (response as? HTTPURLResponse)?.statusCode == 200,
              let text = String(data: data, encoding: .utf8), let named = Self.adding(to: text, base: response.url ?? master, codec: codec, size: size) else { return false }
        playlist = Data(named.utf8)
        header = blank.header
        guard let port = await listen() else { return false }
        Self.log.notice("Scrubber pictures ready codec=\(codec, privacy: .public) frames=\(self.pictures.info.thumbnailCount)")
        address = URL(string: "http://127.0.0.1:\(port)/\(secret)/master.m3u8")
        return address != nil
    }

    /// The server's master with every address made whole, since it is read from here, and the frame track named.
    static func adding(to master: String, base: URL, codec: String, size: CGSize) -> String? {
        guard master.hasPrefix("#EXTM3U"), master.contains("#EXT-X-STREAM-INF") else { return nil }
        let lines = master.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline).compactMap { line -> String? in
            let line = String(line).trimmingCharacters(in: .newlines)
            if line.hasPrefix("#EXT-X-IMAGE-STREAM-INF") { return nil }
            if line.isEmpty { return line }
            if !line.hasPrefix("#") { return URL(string: line, relativeTo: base)?.absoluteString ?? line }
            guard let range = line.range(of: #"URI="[^"]*""#, options: .regularExpression) else { return line }
            let address = String(line[range].dropFirst(5).dropLast())
            return line.replacingCharacters(in: range, with: "URI=\"\(URL(string: address, relativeTo: base)?.absoluteString ?? address)\"")
        }
        return lines.joined(separator: "\n").trimmingCharacters(in: .newlines)
            + "\n#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=200000,CODECS=\"\(codec)\",RESOLUTION=\(Int(size.width))x\(Int(size.height)),URI=\"frames.m3u8\"\n"
    }

    private var frameList: String {
        let step = Double(pictures.info.interval) / 1000
        var text = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:\(Int(step.rounded(.up)))\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-I-FRAMES-ONLY\n#EXT-X-MAP:URI=\"init.mp4\"\n"
        for index in 0..<pictures.info.thumbnailCount {
            let left = pictures.seconds - Double(index) * step
            if index > 0, left <= 0.05 { break }
            text += String(format: "#EXTINF:%.3f,\n%d.m4s\n", min(step, max(left, 0.1)), index)
        }
        return text + "#EXT-X-ENDLIST\n"
    }

    // MARK: Serving

    private func listen() async -> UInt16? {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        guard let listener = try? NWListener(using: parameters) else { return nil }
        self.listener = listener
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { connection.cancel(); return }
            connection.start(queue: self.queue)
            self.receive(connection, Data())
        }
        return await withCheckedContinuation { answer in
            var answered = false
            listener.stateUpdateHandler = { state in
                guard !answered else { return }
                switch state {
                case .ready: answered = true; answer.resume(returning: listener.port?.rawValue)
                case .failed, .cancelled: answered = true; answer.resume(returning: nil)
                default: break
                }
            }
            listener.start(queue: queue)
        }
    }

    private func receive(_ connection: NWConnection, _ held: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, done, error in
            guard let self, error == nil else { connection.cancel(); return }
            let all = held + (data ?? Data())
            guard let text = String(data: all, encoding: .utf8), text.contains("\r\n\r\n") else {
                if done || all.count > 32_768 { connection.cancel() } else { self.receive(connection, all) }
                return
            }
            let parts = text.prefix { $0 != "\r\n" }.split(separator: " ")
            let path = parts.count > 1 ? parts[1].split(separator: "/").map(String.init) : []
            guard path.count == 2, path[0] == self.secret else { self.reply(connection, nil, "text/plain"); return }
            switch path[1] {
            case "master.m3u8": self.reply(connection, self.playlist, "application/vnd.apple.mpegurl")
            case "frames.m3u8": self.reply(connection, Data(self.frameList.utf8), "application/vnd.apple.mpegurl")
            case "init.mp4": self.reply(connection, self.header, "video/mp4")
            case let name:
                guard name.hasSuffix(".m4s"), let index = Int(name.dropLast(4)) else { self.reply(connection, nil, "text/plain"); return }
                Task { [weak self] in
                    guard let self else { return }
                    let frame = await self.frame(index)
                    self.queue.async { self.reply(connection, frame, "video/iso.segment") }
                }
            }
        }
    }

    private func reply(_ connection: NWConnection, _ body: Data?, _ type: String) {
        let head = "HTTP/1.1 \(body == nil ? "404 Not Found" : "200 OK")\r\nContent-Type: \(type)\r\nContent-Length: \(body?.count ?? 0)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        connection.send(content: Data(head.utf8) + (body ?? Data()), completion: .contentProcessed { _ in connection.cancel() })
    }

    // MARK: Frames

    /// The picture for one place in the film. The player waits on each one, so a sheet that can't be had gives the last
    /// picture shown, never a failure.
    private func frame(_ index: Int) async -> Data? {
        if let made = queue.sync(execute: { frames[index] }) { return made }
        let time = Int64(index) * Int64(pictures.info.interval)
        var image: UIImage?
        if let tile = PlaybackExtras.trickplayTile(pictures.info, positionMs: time),
           let url = pictures.client.trickplaySheetURL(account: pictures.account, itemID: pictures.item.id, mediaSourceID: pictures.source, width: tile.info.width, sheet: tile.sheet) {
            image = await TrickplayFrames.shared.frame(url: url, tile: tile, account: pictures.account, client: pictures.client)
        }
        let shown = image ?? queue.sync { latest }
        guard let made = await encode(shown, at: time)?.frame else { return nil }
        queue.sync {
            if let image { latest = image; frames[index] = made }
            if frames.count > 600 { frames = [index: made] }
        }
        return made
    }

    /// One picture as one key frame that starts at its own time in the film. Nil draws a dark one.
    private func encode(_ image: UIImage?, at ms: Int64) async -> (header: Data, frame: Data)? {
        let width = Int(size.width), height = Int(size.height)
        guard width > 0, height > 0, let writer = try? Self.writer(width: width, height: height) else { return nil }
        let parts = SegmentParts()
        let start = CMTime(value: ms, timescale: 1000)
        writer.writer.delegate = parts
        writer.writer.initialSegmentStartTime = start
        guard writer.writer.startWriting() else { return nil }
        writer.writer.startSession(atSourceTime: start)
        guard let buffer = Self.buffer(image?.cgImage, width: width, height: height, pool: writer.adaptor.pixelBufferPool) else { writer.writer.cancelWriting(); return nil }
        for _ in 0..<50 where !writer.input.isReadyForMoreMediaData { try? await Task.sleep(for: .milliseconds(2)) }
        guard writer.input.isReadyForMoreMediaData, writer.adaptor.append(buffer, withPresentationTime: start) else { writer.writer.cancelWriting(); return nil }
        writer.input.markAsFinished()
        writer.writer.endSession(atSourceTime: CMTime(value: ms + Int64(pictures.info.interval), timescale: 1000))
        await writer.writer.finishWriting()
        guard writer.writer.status == .completed, !parts.header.isEmpty, !parts.frame.isEmpty else { return nil }
        return (parts.header, parts.frame)
    }

    private final class SegmentParts: NSObject, AVAssetWriterDelegate, @unchecked Sendable {
        var header = Data(), frame = Data()
        func assetWriter(_ writer: AVAssetWriter, didOutputSegmentData data: Data, segmentType: AVAssetSegmentType, segmentReport: AVAssetSegmentReport?) {
            if segmentType == .initialization { header = data } else { frame += data }
        }
    }

    private static func writer(width: Int, height: Int) throws -> (writer: AVAssetWriter, input: AVAssetWriterInput, adaptor: AVAssetWriterInputPixelBufferAdaptor) {
        let writer = AVAssetWriter(contentType: .mpeg4Movie)
        writer.outputFileTypeProfile = .mpeg4AppleHLS
        writer.preferredOutputSegmentInterval = .indefinite
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: [AVVideoProfileLevelKey: AVVideoProfileLevelH264MainAutoLevel, AVVideoMaxKeyFrameIntervalKey: 1,
                                              AVVideoAllowFrameReorderingKey: false, AVVideoQualityKey: 0.7] as [String: Any]
        ])
        input.expectsMediaDataInRealTime = false
        input.mediaTimeScale = 1000
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height
        ])
        guard writer.canAdd(input) else { throw CocoaError(.featureUnsupported) }
        writer.add(input)
        return (writer, input, adaptor)
    }

    private static func buffer(_ image: CGImage?, width: Int, height: Int, pool: CVPixelBufferPool?) -> CVPixelBuffer? {
        var made: CVPixelBuffer?
        if let pool { CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made) }
        if made == nil { CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, nil, &made) }
        guard let buffer = made else { return nil }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let context = CGContext(data: CVPixelBufferGetBaseAddress(buffer), width: width, height: height, bitsPerComponent: 8,
                                      bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else { return nil }
        context.setFillColor(CGColor(red: 0.06, green: 0.06, blue: 0.08, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        if let image { context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height)) }
        return buffer
    }

    /// "avc1.4d401e", read from the frame's own header so the playlist never names a level the encoder didn't use.
    static func codec(_ header: Data) -> String? {
        guard let at = header.range(of: Data("avcC".utf8)), header.count > at.upperBound + 3 else { return nil }
        return "avc1." + header[(at.upperBound + 1)...(at.upperBound + 3)].map { String(format: "%02x", $0) }.joined()
    }
}
#endif
