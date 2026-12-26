// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
// The frame reader (FLACIndex, PaddedFLAC) is adapted from Dulcet, Copyright (c) Legitimate LLC, Apache License 2.0.
import AVFoundation
import Foundation
import os
import PictureshowCore

/// The system's player only estimates where a second lies in a FLAC: after a jump the sound was up to half a minute away from
/// the clock, and the song ran on past its end instead of making way for the next (OBSERVED on iOS and tvOS 27). Its option
/// for exact times reads the whole file up to the place first. So the player reads the song through this instead.
final class FLACAsset: NSObject, AVAssetResourceLoaderDelegate, @unchecked Sendable {
    let asset: AVURLAsset
    private let bytes: SongBytes
    private let reader: PaddedFLAC
    private let queue = DispatchQueue(label: "app.pictureshow.flac")
    private struct State { var tasks: [ObjectIdentifier: Task<Void, Never>] = [:]; var failure: MusicEngineFailure? }
    private let state = OSAllocatedUnfairLock(initialState: State())
    var arrived: Int64 { bytes.arrived }
    /// Why the bytes stopped coming; the player only says that they did.
    var failure: MusicEngineFailure? { state.withLock { $0.failure } }

    init(_ url: URL) {
        bytes = SongBytes(url)
        reader = PaddedFLAC(bytes)
        // An address the system can't open itself, so it asks here.
        asset = AVURLAsset(url: URL(string: "pictureshow-song://song/\(UUID().uuidString).flac")!)
        super.init()
        asset.resourceLoader.setDelegate(self, queue: queue)
    }

    deinit { close() }
    func close() { state.withLock { for task in $0.tasks.values { task.cancel() }; $0.tasks = [:] } }

    private struct Asked: @unchecked Sendable { let request: AVAssetResourceLoadingRequest }

    func resourceLoader(_ loader: AVAssetResourceLoader, shouldWaitForLoadingOfRequestedResource request: AVAssetResourceLoadingRequest) -> Bool {
        let asked = Asked(request: request), id = ObjectIdentifier(request)
        let task = Task { [weak self, reader] in
            do {
                if let info = asked.request.contentInformationRequest {
                    info.contentType = "org.xiph.flac"
                    info.contentLength = Int64(try await reader.read(0, 2).length)
                    info.isByteRangeAccessSupported = true
                }
                if let wanted = asked.request.dataRequest {
                    var at = Int(wanted.requestedOffset)
                    var end = wanted.requestsAllDataToEndOfResource ? Int.max : at + wanted.requestedLength
                    while at < end, !Task.isCancelled {
                        let (data, length) = try await reader.read(at, end - at)
                        try Task.checkCancellation()
                        end = min(end, length)
                        wanted.respond(with: data)
                        at += data.count
                    }
                }
                try Task.checkCancellation()
                asked.request.finishLoading()
            } catch {
                guard !Task.isCancelled else { return }
                let why = (error as? SongBytes.Failure)?.why ?? .media
                self?.state.withLock { $0.failure = why }
                asked.request.finishLoading(with: error)
            }
            _ = self?.state.withLock { $0.tasks.removeValue(forKey: id) }
        }
        state.withLock { $0.tasks[id] = task }
        return true
    }

    func resourceLoader(_ loader: AVAssetResourceLoader, didCancel request: AVAssetResourceLoadingRequest) {
        state.withLock { $0.tasks.removeValue(forKey: ObjectIdentifier(request)) }?.cancel()
    }
}

/// A song's bytes, from the server or from this device.
actor SongBytes {
    struct Failure: Error { let why: MusicEngineFailure }
    private let url: URL
    private let session: URLSession
    private var file: FileHandle?
    /// Between tries while the server can't be reached; what is already buffered plays on meanwhile. After `patience` the song is
    /// given up, and `QueuePlayerEngine` opens it again when it is to play.
    private static let waits: [Double] = [0.5, 1, 2, 4, 5]
    private static let patience: Duration = .seconds(60)
    private let arriving = Arriving()
    /// How many bytes have come so far, also of a part that is still on its way.
    nonisolated var arrived: Int64 { arriving.bytes }

    private final class Arriving: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        private let state = OSAllocatedUnfairLock(uncheckedState: (done: Int64(0), task: URLSessionTask?.none))
        var bytes: Int64 { state.withLockUnchecked { $0.done + ($0.task?.countOfBytesReceived ?? 0) } }
        func urlSession(_ session: URLSession, didCreateTask task: URLSessionTask) {
            state.withLockUnchecked { $0.done += $0.task?.countOfBytesReceived ?? 0; $0.task = task }
        }
        /// Access keys stay with their server: the session's own rule decides, whatever this one is asked first.
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            guard let rule = session.delegate as? OriginRedirects else { return completionHandler(request) }
            rule.urlSession(session, task: task, willPerformHTTPRedirection: response, newRequest: request, completionHandler: completionHandler)
        }
    }

    init(_ url: URL) {
        self.url = url
        session = HeaderStore.fields(for: url).isEmpty ? Self.plain : MediaRequests.staying
    }
    private static let plain = URLSession(configuration: .ephemeral)

    func read(_ start: Int, _ count: Int) async throws -> (Data, Int) {
        if url.isFileURL || file != nil { return try local(start, count) }
        var request = MediaRequests.adding(URLRequest(url: url, timeoutInterval: 20))
        request.setValue("bytes=\(start)-\(start + count - 1)", forHTTPHeaderField: "Range")
        request.cachePolicy = .reloadIgnoringLocalCacheData
        var failures = 0, since: SuspendingClock.Instant?
        while true {
            do {
                do { try await SignInGate.pass(url) } catch ClientError.network { throw URLError(.cannotConnectToHost) }
                let (part, response) = try await session.download(for: request, delegate: arriving)
                defer { try? FileManager.default.removeItem(at: part) }
                guard let answer = response as? HTTPURLResponse else { throw Failure(why: .media) }
                switch answer.statusCode {
                case 206:
                    guard let total = answer.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last.flatMap({ Int($0) }) else { throw Failure(why: .media) }
                    guard let data = try? Data(contentsOf: part) else { throw Failure(why: .media) }
                    return (data, total)
                case 200:
                    // A server that answers a part with the whole song is asked once. The file has no name left, so it ends with this.
                    guard let whole = try? FileHandle(forReadingFrom: part) else { throw Failure(why: .media) }
                    file = whole
                    return try local(start, count)
                case 401: throw Failure(why: .revoked)
                case 500...: throw URLError(.badServerResponse)
                default: throw Failure(why: .media)
                }
            } catch let error as URLError {
                try Task.checkCancellation()
                let first = since ?? .now
                since = first
                guard first.duration(to: .now) < Self.patience else { throw Failure(why: .network) }
                try await Task.sleep(for: .seconds(Self.waits[min(failures, Self.waits.count - 1)]))
                failures += 1
            }
        }
    }

    private func local(_ start: Int, _ count: Int) throws -> (Data, Int) {
        do {
            let open = try file ?? FileHandle(forReadingFrom: url)
            file = open
            let length = Int(try open.seekToEnd())
            try open.seek(toOffset: UInt64(start))
            return (try open.read(upToCount: count) ?? Data(), length)
        } catch { throw Failure(why: .media) }
    }
}

/// Source offsets always refer to the original FLAC. A seek table is only a hint.
struct FLACIndex: Sendable {
    struct Point: Sendable {
        let frame: Int
        let offset: Int
    }
    let stream: [UInt8]
    let block, rate, channels, bits, samples, audio, length: Int
    let points: [Point]
    static let blocks = [0,192,576,1152,2304,4608,0,0,256,512,1024,2048,4096,8192,16384,32768]
    static let rates = [0,88200,176400,192000,8000,16000,22050,24000,32000,44100,48000,96000]
    static let depths = [0,8,0,12,16,20,24,32]

    init?(_ bytes: [UInt8], length: Int, extra: [Int:[UInt8]] = [:]) {
        guard bytes.count >= 42, bytes.starts(with: Array("fLaC".utf8)),
              bytes[4] & 127 == 0, bytes[5...7].elementsEqual([0,0,34]) else { return nil }
        func read(_ p: Int, _ count: Int) -> UInt64 {
            bytes[p..<(p+count)].reduce(0) { $0 << 8 | UInt64($1) }
        }
        stream = Array(bytes[8..<42])
        block = Int(read(8,2))
        let packed = read(18,8)
        rate = Int(packed >> 44)
        channels = Int(packed >> 41 & 7) + 1
        bits = Int(packed >> 36 & 31) + 1
        samples = Int(packed & 0xfffffffff)
        guard block > 0, block == read(10,2), Self.blocks.contains(block),
              rate > 0, Self.rates.contains(rate), [16,24].contains(bits),
              samples > 0, length > 42, length < Int.max / 2 else { return nil }
        self.length = length
        var p = 4
        var hints: [Point] = []
        while true {
            let tag: UInt8, size: Int
            if p + 4 <= bytes.count {
                tag = bytes[p]
                size = Int(read(p+1,3))
            } else if let next = extra[p], next.count >= 4 {
                tag = next[0]
                size = Int(next[1])*65536 + Int(next[2])*256 + Int(next[3])
            } else { return nil }
            p += 4
            guard p + size < length, tag & 127 != 127 else { return nil }
            if tag & 127 == 3, size % 18 == 0, p + size <= bytes.count {
                for i in stride(from: p, to: p+size, by: 18) {
                    let sample = read(i,8), offset = read(i+8,8)
                    if sample < samples, sample % UInt64(block) == 0, offset < length {
                        hints.append(Point(frame: Int(sample)/block, offset: Int(offset)))
                    }
                }
            }
            p += size
            if tag & 128 != 0 { break }
        }
        audio = p
        var valid = [Point(frame: 0, offset: p)]
        for hint in hints where hint.offset < length-p {
            if hint.frame > valid.last!.frame && p+hint.offset > valid.last!.offset {
                valid.append(Point(frame: hint.frame, offset: p+hint.offset))
            }
        }
        points = valid
    }

    static func crc<S: Sequence>(_ bytes: S, width: Int, polynomial: Int) -> Int where S.Element == UInt8 {
        if width == 16 {
            var v = 0
            for byte in bytes { v = ((v << 8) & 65535) ^ table[(v >> 8) ^ Int(byte)] }
            return v
        }
        var value = 0
        for byte in bytes {
            value ^= Int(byte) << (width-8)
            for _ in 0..<8 {
                value = (value << 1) ^ (value & (1 << (width-1)) == 0 ? 0 : polynomial)
            }
        }
        return value & ((1 << width)-1)
    }

    func header(_ b: [UInt8], at i: Int) -> Int? {
        guard i >= 0, i <= b.count-6, b[i] == 255, b[i+1] == 248, b[i+3] & 1 == 0 else { return nil }
        let assignment = Int(b[i+3] >> 4), depth = Int(b[i+3] >> 1 & 7)
        let r = Int(b[i+2] & 15), size = Int(b[i+2] >> 4)
        guard assignment <= 10, (assignment >= 8 ? 2 : assignment+1) == channels,
              depth == 0 || Self.depths[depth] == bits,
              r < Self.rates.count, r == 0 || Self.rates[r] == rate,
              Self.blocks[size] == block || size == 6 || size == 7 else { return nil }
        let first = b[i+4], n = (~first).leadingZeroBitCount
        guard n != 1, n <= 6, i+4+max(n,1) < b.count else { return nil }
        var frame = Int(first & (127 >> n))
        var j = i+5
        while j < i+4+n {
            guard b[j] & 192 == 128 else { return nil }
            frame = frame << 6 | Int(b[j] & 63)
            j += 1
        }
        var frameSamples = Self.blocks[size]
        if size == 6 || size == 7 {
            guard j+2 < b.count else { return nil }
            frameSamples = size == 6 ? Int(b[j])+1 : Int(b[j])*256+Int(b[j+1])+1
            j += size == 6 ? 1 : 2
        }
        guard frameSamples == block || frame * block + frameSamples == samples else { return nil }
        guard frame >= [0,0,128,2048,65536,2097152,67108864][n], frame*block < samples,
              Self.crc(b[i..<j], width: 8, polynomial: 7) == b[j] else { return nil }
        return frame
    }

    // A strong heuristic, not a subframe parse. Encoded samples can deliberately
    // reproduce a valid frame CRC followed by the expected CRC-8 header.
    func find(_ b: [UInt8], offset: Int) -> Point? {
        var prior: (Int,Int)?
        for i in b.indices where b[i] == 255 {
            guard let frame = header(b, at: i) else { continue }
            if let (j,k) = prior, frame == k+1, i-j >= 10,
               Self.crc(b[j..<i], width: 16, polynomial: 0x8005) == 0 {
                return Point(frame: k, offset: offset+j)
            }
            prior = (i,frame)
        }
        return nil
    }

    private static let table = (0..<256).map { byte in
        var v = byte << 8
        for _ in 0..<8 { v = (v << 1) ^ (v & 32768 == 0 ? 0 : 0x8005) }
        return v & 65535
    }

    var frames: Int { (samples + block - 1) / block }
    var pitch: Int {
        let maxSize = Int(stream[7]) << 16 | Int(stream[8]) << 8 | Int(stream[9])
        return max(maxSize, verbatim) + 16
    }
    // Stereo side channels can take one extra bit per sample.
    var verbatim: Int {
        (block * (channels * bits + (channels == 2 ? 1 : 0)) + 7) / 8 + channels + 16
    }
    var prefix: Data {
        var info = stream
        // Apple also uses this bound to scan for the next sync. Allow
        // several missing headers without changing the actual frame stride.
        let scan = max(65536, 4 * pitch)
        info[4...8] = [0, 0, 0, UInt8(scan >> 16), UInt8(truncatingIfNeeded: scan >> 8)]
        info[9] = UInt8(truncatingIfNeeded: scan)
        for i in 18..<34 { info[i] = 0 }
        return Data([102,76,97,67,128,0,0,34] + info)
    }
}

/// One reader per song. What the player reads is a FLAC of the same frames, each padded to one size, so a place in the file
/// is a place in time. Only the song's own bytes cross the network.
actor PaddedFLAC {
    enum Failure: Error { case malformed }
    private let source: SongBytes
    private var opening: Task<FLACIndex?, Error>?
    private var head: (data: Data, length: Int)?
    private var offsets = [Int:Int]()
    private var blocks: [(start: Int, bytes: [UInt8])] = []
    /// Room for the block headers behind a cover and the usual 8 KB of padding. More of either costs a
    /// trip of its own.
    private static let metadataBehindCover = 32768
    /// So many reads of that size, whatever kind of block they lie behind. After them, only the next header.
    private static let readsAhead = 4
    private static func opening(_ pitch: Int) -> Int { max(131072, 2 * pitch + 32) }
    /// Where the last read ended: one that goes on from there asks for more at a time.
    private var fetchedEnd = -1
    private static let ahead = 524288

    init(_ source: SongBytes) { self.source = source }

    private func fetch(_ start: Int, _ count: Int) async throws -> (Data, Int) {
        try Task.checkCancellation()
        let (data, length) = try await source.read(start, count)
        guard !data.isEmpty else { throw Failure.malformed }
        return (data, length)
    }

    private func bytes(_ start: Int, _ count: Int, _ idx: FLACIndex) async throws -> [UInt8] {
        try Task.checkCancellation()
        guard start >= 0, start < idx.length else { throw Failure.malformed }
        let end = min(idx.length, start + count)
        var result = [UInt8]()
        var at = start
        while at < end {
            if let hit = blocks.last(where: { $0.start <= at && at < $0.start + $0.bytes.count }) {
                let part = hit.bytes.dropFirst(at - hit.start).prefix(end - at)
                result += part
                at += part.count
            } else {
                let want = min(idx.length-at, at == fetchedEnd ? max(end-at, Self.ahead) : end-at)
                let (data, length) = try await fetch(at, want)
                guard length == idx.length, data.count <= want else { throw Failure.malformed }
                fetchedEnd = at + data.count
                blocks.append((at, Array(data)))
                while blocks.reduce(0, { $0 + $1.bytes.count }) > 8 * 1024 * 1024 { blocks.removeFirst() }
                let part = data.prefix(end-at)
                result += part
                at += part.count
            }
        }
        return result
    }

    private func locate(_ frame: Int, _ idx: FLACIndex) async throws -> FLACIndex.Point {
        if let offset = offsets[frame] { return .init(frame: frame, offset: offset) }
        var low = FLACIndex.Point(frame: 0, offset: idx.audio)
        var high = FLACIndex.Point(frame: idx.frames, offset: idx.length)
        let span = max(32768, 2 * idx.pitch + 32)
        // End probes need the real last frame, including its short block.
        if idx.frames - frame <= 8 {
            let start = max(idx.audio, idx.length - (idx.frames-frame+2)*idx.pitch)
            if let p = idx.find(try await bytes(start, idx.length-start, idx), offset: start),
               p.frame <= frame { return p }
        }
        var hint = idx.points.last { $0.frame > 0 && $0.frame <= frame }
        var visited = Set<Int>()
        for _ in 0..<9 {
            if frame == low.frame { break }
            let fraction = Double(frame-low.frame) / Double(high.frame-low.frame)
            let estimate = low.offset + Int(Double(high.offset-low.offset) * fraction)
            let start = hint?.offset ?? max(low.offset, estimate - span/2)
            hint = nil
            guard visited.insert(start).inserted else { break }
            let block = try await bytes(start, span, idx)
            guard let p = idx.find(block, offset: start),
                  p.frame >= low.frame, p.frame < high.frame,
                  p.offset >= low.offset, p.offset < high.offset else { continue }
            offsets[p.frame] = p.offset
            if p.frame <= frame {
                low = p
                if (frame-p.frame)*idx.pitch <= 65536 { break }
            } else { high = p }
        }
        return low
    }

    private func decide() async throws -> FLACIndex? {
        let (data, total) = try await fetch(0, 8192)
        head = (data, total)
        let raw = Array(data)
        // Reject unsupported STREAMINFO before following any metadata.
        guard raw.count >= 42 else { return nil }
        var stream = Array(raw.prefix(42))
        stream[4] |= 128
        guard let format = FLACIndex(stream, length: total),
              format.pitch <= 262144, format.frames <= 2_000_000 else { return nil }
        var extra = [Int:[UInt8]]()
        // A block that ends behind the first 8 KB is a cover, and what follows it is small: the
        // remaining headers and the first audio come with one read. It takes one read for each such
        // block, and the audio in the last of them isn't asked for again.
        var behind = [(start: Int, bytes: [UInt8])]()
        do {
            var at = 4
            for _ in 0..<64 {
                guard at+4 <= total else { break }
                let h: [UInt8]
                if at+4 <= raw.count { h = Array(raw[at..<at+4]) }
                else {
                    if let last = behind.last, at+4 <= last.start+last.bytes.count {
                        h = Array(last.bytes[(at-last.start)...].prefix(4))
                    } else {
                        let ahead = behind.count < Self.readsAhead ? Self.opening(format.pitch) + Self.metadataBehindCover : 4
                        let count = min(ahead, total-at)
                        let (more, now) = try await fetch(at, count)
                        guard more.count >= 4, more.count <= count else { break }
                        h = Array(more.prefix(4))
                        // The audio read finds out about a file that changed meanwhile.
                        if ahead > 4, now == total { behind.append((at, Array(more))) }
                    }
                    extra[at] = h
                }
                if h[0] >= 128 { break }
                at += 4 + Int(h[1])*65536 + Int(h[2])*256 + Int(h[3])
            }
        }
        guard let idx = FLACIndex(raw, length: total, extra: extra) else { return nil }
        blocks = [(0, raw)] + behind
        if idx.audio + 16 <= raw.count, idx.header(raw, at: idx.audio) != 0 { return nil }
        let first = try await bytes(idx.audio, min(Self.opening(idx.pitch), idx.length-idx.audio), idx)
        guard idx.header(first, at: 0) == 0,
              idx.frames == 1 || idx.find(first, offset: idx.audio)?.frame == 0 else {
            return nil
        }
        offsets[0] = idx.audio
        head = nil
        return idx
    }

    /// The bytes from `start` on, at most `count`, and how long the file the player reads is.
    func read(_ start: Int, _ count: Int) async throws -> (data: Data, length: Int) {
        // Install the shared decision before the first suspension. No later
        // malformed packet can change this asset's byte coordinates.
        if opening == nil {
            // Only the shared task can retire itself. A cancelled waiter
            // must neither cancel another read nor clear a newer attempt.
            opening = Task {
                do { return try await decide() }
                catch {
                    opening = nil
                    throw error
                }
            }
        }
        let decision = try await opening?.value
        try Task.checkCancellation()
        guard let idx = decision else {
            // Not a FLAC this can lay out: the player reads the file as it is.
            if start == 0, let head { return (head.data.prefix(count), head.length) }
            return try await fetch(start, min(count, 262144))
        }
        let pitch = idx.pitch, length = 42 + pitch * idx.frames
        let a = start
        guard a < length else { throw Failure.malformed }
        let end = min(length, a + min(count, 262144))
        // Virtual frame n occupies [42 + n*P, 42 + (n+1)*P).
        // Stop on a complete frame at a read boundary. The next load
        // continues at its known original offset without another lookup.
        var output = Data()
        if a < 42 { output += idx.prefix[a..<min(42,end)] }
        if end > 42 {
            let target = max(0, a-42)/pitch
            var point = try await locate(target, idx)
            while point.frame < idx.frames && point.offset < idx.length {
                let count = max(131072, 2*pitch+32)
                let raw = try await bytes(point.offset, count, idx)
                var i = 0
                while i < raw.count {
                    let n = point.frame
                    let last = n == idx.frames-1
                    let eof = point.offset + raw.count == idx.length
                    var j = i + 1
                    if last {
                        j = idx.length - point.offset
                        if j > raw.count && i > 0 { break }
                        if eof {
                            j = Self.audioEnd(raw, from: i)
                        } else {
                            // APE artwork can exceed a complete read block.
                            let footer = try await bytes(idx.length-160, 160, idx)
                            j = Self.audioEnd(raw, from: i, footer: footer, length: j)
                        }
                    } else {
                        // A convincing header can be verbatim PCM. Search the
                        // entire possible frame before using any recovery hint.
                        var hint: (offset: Int, frame: Int)?
                        while j < raw.count {
                            if raw[j] == 255, let next = idx.header(raw, at: j), next > n {
                                if next == n+1, FLACIndex.crc(raw[i..<j], width: 16, polynomial: 0x8005) == 0 {
                                    hint = nil
                                    break
                                }
                                if hint == nil { hint = (j, next) }
                            }
                            if j-i >= pitch && hint != nil { break }
                            j += 1
                        }
                        var advance = 1
                        if let hint {
                            // A partial block cannot rule out a healthy boundary.
                            if !eof && i + pitch + 16 > raw.count { break }
                            j = hint.offset
                            advance = hint.frame-n
                            if hint.frame != idx.frames-1 {
                                if let verified = idx.find(Array(raw[j...]), offset: j), verified.frame > n {
                                    j = verified.offset
                                    advance = verified.frame-n
                                } else if !eof && i > 0 { break }
                            }
                        }
                        if j >= raw.count-16 && !eof && i > 0 { break }
                        if advance > 1 {
                            // Partition a run of damaged slots deterministically
                            // so arbitrary reads meet the same surviving frame.
                            j = i + max(1, (j-i)/advance)
                        }
                    }
                    let v = 42+n*pitch
                    if n >= target {
                        let lo = max(0,a-v), hi = min(pitch,end-v)
                        let stop = max(lo,min(hi,j-i))
                        if stop > lo { output.append(contentsOf: raw[(i+lo)..<(i+stop)]) }
                        output += Data(count: hi-stop)
                    }
                    offsets[n] = point.offset+i
                    offsets[n+1] = point.offset+j
                    point = .init(frame: n+1, offset: point.offset)
                    i = j
                    if v+pitch >= end { break }
                }
                if !output.isEmpty && point.frame > target { break }
                guard i > 0, point.offset+i < idx.length else { break }
                point = .init(frame: point.frame, offset: point.offset+i)
            }
        }
        // Physical EOF can precede the declared sample count on a truncated
        // file. Complete the requested slot padding without another source
        // read or a synthetic audio frame.
        if output.isEmpty { output = Data(count: end-a) }
        return (output, length)
    }

    static func audioEnd(_ bytes: [UInt8], from start: Int,
                         footer: [UInt8]? = nil, length: Int? = nil) -> Int {
        let tail = footer ?? bytes
        var end = length ?? bytes.count
        var at = tail.count
        if end-start >= 128, tail[(at-128)...].starts(with: "TAG".utf8) {
            at -= 128
            end -= 128
        }
        if end-start >= 32, tail[(at-32)...].starts(with: "APETAGEX".utf8) {
            let size = tail[(at-20)..<(at-16)].reversed().reduce(0) { $0*256 + Int($1) }
            if size >= 32 && size <= end-start {
                end -= size
                if end <= bytes.count, end-start >= 32,
                   bytes[(end-32)...].starts(with: "APETAGEX".utf8) { end -= 32 }
            }
        }
        return min(end, bytes.count)
    }
}
