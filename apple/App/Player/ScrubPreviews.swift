// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import AVFoundation
import Network
import PictureshowCore
import UIKit
import VideoToolbox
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
    private let encoder: FrameEncoder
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
        encoder = FrameEncoder(width: pictures.info.width & ~1, height: pictures.info.height & ~1)
    }

    deinit { listener?.cancel() }
    func stop() { queue.async { [self] in listener?.cancel(); listener = nil; frames = [:] } }

    /// False when the stream should open as it is. The film waits for this, so it never waits longer than the limit,
    /// whatever the encoder, the server or the port does; a late yes is put away.
    func start(within seconds: Double = 2.5) async -> Bool {
        await withCheckedContinuation { continuation in
            let answered = OSAllocatedUnfairLock(initialState: false)
            @Sendable func answer(_ ready: Bool) -> Bool {
                guard answered.withLock({ was in defer { was = true }; return !was }) else { return false }
                continuation.resume(returning: ready)
                return true
            }
            Task { let ready = await prepare(); if !answer(ready) { stop() } }
            DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + seconds) { _ = answer(false) }
        }
    }

    private func prepare() async -> Bool {
        guard (2...4096).contains(size.width), (2...4096).contains(size.height), let blank = await encode(nil, at: 0), let codec = Self.codec(blank.header) else { return false }
        guard (try? await SignInGate.pass(master)) != nil else { return false }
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
        guard let made = await encoder.encode(image?.cgImage) else { return nil }
        return (FrameFile.header(configuration: made.configuration, width: Int(size.width), height: Int(size.height)),
                FrameFile.frame(made.data, at: ms, lasting: Int64(pictures.info.interval)))
    }

    /// "avc1.4d401e", read from the frame's own header so the playlist never names a level the encoder didn't use.
    static func codec(_ header: Data) -> String? {
        guard let at = header.range(of: Data("avcC".utf8)), header.count > at.upperBound + 3 else { return nil }
        return "avc1." + header[(at.upperBound + 1)...(at.upperBound + 3)].map { String(format: "%02x", $0) }.joined()
    }
}

/// One H.264 encoder kept for the whole film, since the scrubber asks for many pictures a second. VideoToolbox answers
/// with an error where AVAssetWriter would raise an exception and take the film down with it.
final class FrameEncoder: @unchecked Sendable {
    private let width: Int, height: Int
    private let queue = DispatchQueue(label: "app.pictureshow.scrub-encoder", qos: .userInitiated)
    private var session: VTCompressionSession?
    private var count: Int64 = 0

    init(width: Int, height: Int) { self.width = width; self.height = height }
    deinit { if let session { VTCompressionSessionInvalidate(session) } }

    func encode(_ image: CGImage?) async -> (configuration: Data, data: Data)? {
        await withCheckedContinuation { answer in
            queue.async { [self] in
                // The system ends a session when the app leaves the screen; the second try opens a new one.
                if let made = once(image) { answer.resume(returning: made); return }
                if let session { VTCompressionSessionInvalidate(session) }
                session = nil
                answer.resume(returning: once(image))
            }
        }
    }

    private func once(_ image: CGImage?) -> (configuration: Data, data: Data)? {
        guard let session = session ?? open(), let buffer = buffer(image) else { return nil }
        // Encoding order only: each frame's place in the film is written by FrameFile.
        count += 1
        var made: (Data, Data)?
        let options = [kVTEncodeFrameOptionKey_ForceKeyFrame: true] as CFDictionary
        let status = VTCompressionSessionEncodeFrame(session, imageBuffer: buffer, presentationTimeStamp: CMTime(value: count, timescale: 10),
                                                     duration: CMTime(value: 1, timescale: 10), frameProperties: options, infoFlagsOut: nil) { status, _, sample in
            guard status == noErr, let sample else { return }
            made = Self.parts(sample)
        }
        guard status == noErr, VTCompressionSessionCompleteFrames(session, untilPresentationTimeStamp: .invalid) == noErr else { return nil }
        return made
    }

    private func open() -> VTCompressionSession? {
        guard width > 0, height > 0 else { return nil }
        var made: VTCompressionSession?
        guard VTCompressionSessionCreate(allocator: nil, width: Int32(width), height: Int32(height), codecType: kCMVideoCodecType_H264,
                                         encoderSpecification: nil, imageBufferAttributes: nil, compressedDataAllocator: nil,
                                         outputCallback: nil, refcon: nil, compressionSessionOut: &made) == noErr, let made else { return nil }
        let settings: [CFString: Any] = [
            kVTCompressionPropertyKey_ProfileLevel: kVTProfileLevel_H264_Main_AutoLevel, kVTCompressionPropertyKey_AllowFrameReordering: false,
            kVTCompressionPropertyKey_MaxKeyFrameInterval: 1, kVTCompressionPropertyKey_ExpectedFrameRate: 10,
            kVTCompressionPropertyKey_AverageBitRate: max(1_000_000, width * height * 60)
        ]
        // A device that doesn't know one of these still makes a usable frame.
        for (key, value) in settings { VTSessionSetProperty(made, key: key, value: value as CFTypeRef) }
        session = made
        return made
    }

    private static func parts(_ sample: CMSampleBuffer) -> (Data, Data)? {
        guard let format = CMSampleBufferGetFormatDescription(sample),
              let atoms = CMFormatDescriptionGetExtension(format, extensionKey: kCMFormatDescriptionExtension_SampleDescriptionExtensionAtoms) as? [String: Any],
              let configuration = atoms["avcC"] as? Data, let block = CMSampleBufferGetDataBuffer(sample) else { return nil }
        let length = CMBlockBufferGetDataLength(block)
        guard length > 0 else { return nil }
        var data = Data(count: length)
        let copied = data.withUnsafeMutableBytes { CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length, destination: $0.baseAddress!) }
        return copied == noErr ? (configuration, data) : nil
    }

    private func buffer(_ image: CGImage?) -> CVPixelBuffer? {
        var made: CVPixelBuffer?
        CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary, &made)
        guard let buffer = made else { return nil }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let context = CGContext(data: CVPixelBufferGetBaseAddress(buffer), width: width, height: height, bitsPerComponent: 8,
                                      bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else { return nil }
        let whole = CGRect(x: 0, y: 0, width: width, height: height)
        context.setFillColor(CGColor(red: 0.06, green: 0.06, blue: 0.08, alpha: 1))
        context.fill(whole)
        if let image { context.draw(image, in: whole) }
        return buffer
    }
}

/// The two halves of a fragmented MP4 holding single H.264 frames (ISO/IEC 14496-12): what the track is, then one frame.
enum FrameFile {
    static let timescale: UInt32 = 1000

    static func header(configuration: Data, width: Int, height: Int) -> Data {
        let matrix = join([0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x4000_0000].map { u32($0) })
        let entry = join([zeros(6), u16(1), zeros(16), u16(UInt16(width)), u16(UInt16(height)), u32(0x48_0000), u32(0x48_0000),
                          zeros(4), u16(1), zeros(32), u16(24), u16(0xffff), box("avcC", configuration)])
        let table = join([full("stsd", join([u32(1), box("avc1", entry)])), full("stts", u32(0)), full("stsc", u32(0)),
                          full("stsz", zeros(8)), full("stco", u32(0))])
        let reference = full("dref", join([u32(1), full("url ", Data(), flags: 1)]))
        let information = join([full("vmhd", zeros(8), flags: 1), box("dinf", reference), box("stbl", table)])
        let media = join([full("mdhd", join([zeros(8), u32(timescale), u32(0), u16(0x55c4), u16(0)])),
                          full("hdlr", join([zeros(4), Data("vide".utf8), zeros(12), Data("Frames\0".utf8)])), box("minf", information)])
        let track = join([full("tkhd", join([zeros(8), u32(1), zeros(4), u32(0), zeros(16), matrix, u32(UInt32(width) << 16), u32(UInt32(height) << 16)]), flags: 3),
                          box("mdia", media)])
        let movie = full("mvhd", join([zeros(8), u32(timescale), u32(0), u32(0x10000), u16(0x100), zeros(10), matrix, zeros(24), u32(2)]))
        let extends = full("trex", join([u32(1), u32(1), zeros(12)]))
        return join([box("ftyp", join([Data("iso6".utf8), u32(0), Data("iso6mp41".utf8)])),
                     box("moov", join([movie, box("trak", track), box("mvex", extends)]))])
    }

    static func frame(_ data: Data, at milliseconds: Int64, lasting: Int64) -> Data {
        let time = UInt64(max(0, milliseconds))
        // The offset to the picture counts from the start of moof, so it is known only once moof's length is.
        func moof(_ offset: Int) -> Data {
            // One sample, with its own length, size and the mark of a frame that needs no other.
            let sample = join([u32(1), u32(UInt32(offset)), u32(UInt32(max(1, lasting))), u32(UInt32(data.count)), u32(0x0200_0000)])
            let track = join([full("tfhd", u32(1), flags: 0x20000), full("tfdt", join([u32(UInt32(time >> 32)), u32(UInt32(truncatingIfNeeded: time))]), version: 1),
                              full("trun", sample, flags: 0x701)])
            return box("moof", join([full("mfhd", u32(1)), box("traf", track)]))
        }
        return join([moof(moof(0).count + 8), box("mdat", data)])
    }

    private static func join(_ parts: [Data]) -> Data { parts.reduce(into: Data()) { $0.append($1) } }
    private static func box(_ name: String, _ body: Data) -> Data { join([u32(UInt32(body.count + 8)), Data(name.utf8), body]) }
    private static func full(_ name: String, _ body: Data, version: UInt8 = 0, flags: UInt32 = 0) -> Data {
        box(name, join([u32(UInt32(version) << 24 | flags), body]))
    }
    private static func zeros(_ count: Int) -> Data { Data(count: count) }
    private static func u16(_ value: UInt16) -> Data { withUnsafeBytes(of: value.bigEndian) { Data($0) } }
    private static func u32(_ value: UInt32) -> Data { withUnsafeBytes(of: value.bigEndian) { Data($0) } }
}
#endif
