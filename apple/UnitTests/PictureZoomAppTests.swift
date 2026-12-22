// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Combine
import XCTest
import PictureshowCore
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// PLAY-63 in the app: the state that decides the zoom and the control, and the grey copy the watch reads.
@MainActor
final class PictureZoomAppTests: XCTestCase {
    private let tall: Float = 720.0 / 1280.0
    private let band = PictureBand(top: 0.34, bottom: 0.66)

    func testNoControlUntilABandIsFound() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        XCTAssertFalse(state.offered)
        XCTAssertFalse(state.zoomed)
        state.decide(nil)
        XCTAssertFalse(state.offered)
        state.toggle()
        XCTAssertFalse(state.zoomed, "a choice without a band zooms nothing")
        state.decide(band)
        XCTAssertTrue(state.offered)
    }

    func testTheViewersChoiceHoldsAgainstTheWatch() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        state.decide(band)
        XCTAssertTrue(state.zoomed)
        state.toggle()
        XCTAssertEqual(state.chosen, false)
        XCTAssertFalse(state.zoomed)
        state.decide(band)
        XCTAssertFalse(state.zoomed, "the watch can't undo Whole frame")
        state.toggle()
        state.decide(nil)
        XCTAssertTrue(state.zoomed, "nor Zoom to picture")
        XCTAssertTrue(state.offered, "the band stays after the watch lets go, so the control can zoom back in")
    }

    func testAQualityChangeKeepsTheBandAndChoiceButANewShapeStartsOver() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        state.decide(band)
        state.toggle()
        // A lower rendition rounds to even sizes: 404x720 instead of 720x1280.
        state.restart(frameAspect: 404.0 / 720.0)
        XCTAssertEqual(state.band, band)
        XCTAssertEqual(state.chosen, false)
        state.restart(frameAspect: 1080.0 / 1350.0)
        XCTAssertNil(state.band)
        XCTAssertFalse(state.offered)
    }

    /// A model watching a playing item of a tall shape: ready, upright, its subtitle tracks known to be off.
    private func watching(_ size: CGSize = CGSize(width: 720, height: 1280), playing: Bool = true) -> (PictureZoomModel, AVPlayerItem) {
        let model = PictureZoomModel()
        model.waitForTests = 3_600_000
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.legibleKnownForTests(showing: false)
        model.orientationKnownForTests()
        model.readyForTests()
        model.sizeChanged(size, of: item)
        model.playing = playing
        return (model, item)
    }

    /// Burned-in subtitles pause the zoom; turning them off brings back the band and whichever choice the viewer made.
    func testBurnedInSubtitlesPauseTheZoomAndKeepTheChoice() {
        for choice in [false, true] {
            let (model, _) = watching()
            model.state.decide(band)
            if choice { model.toggle(); model.toggle() } else { model.toggle() }
            XCTAssertEqual(model.state.chosen, choice)
            model.setZoomable(false)
            XCTAssertFalse(model.offered)
            XCTAssertFalse(model.zoomed)
            XCTAssertNil(model.band)
            XCTAssertFalse(model.hasOutput, "nothing to watch while the server burns subtitles in")
            model.setZoomable(true)
            XCTAssertTrue(model.offered, "the control comes back with the subtitles off (chose \(choice))")
            XCTAssertEqual(model.zoomed, choice)
            XCTAssertEqual(model.band, band)
            model.stop()
        }
    }

    /// A different shape after a choice drops the old band (it would crop the wrong rows) and watches again; the choice
    /// stays for the new band. A quality change's rounding keeps everything.
    func testShapeChangeAfterAChoiceDropsTheBandAndWatchesAgain() {
        let (model, item) = watching()
        model.state.decide(band)
        model.toggle(); model.toggle()
        XCTAssertTrue(model.zoomed)
        XCTAssertFalse(model.hasOutput, "a band and a choice: nothing left to learn")
        model.sizeChanged(CGSize(width: 404, height: 720), of: item)
        XCTAssertEqual(model.band, band)
        XCTAssertTrue(model.zoomed)
        model.sizeChanged(CGSize(width: 1080, height: 1350), of: item)
        XCTAssertNil(model.band)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.offered)
        XCTAssertEqual(model.state.chosen, true)
        XCTAssertTrue(model.hasOutput, "the new shape is watched for its own band")
        XCTAssertTrue(model.sampling)
        model.state.decide(PictureBand(top: 0.2, bottom: 0.8))
        XCTAssertTrue(model.zoomed, "the viewer's Zoom to picture applies to the new band")
        model.stop()
        XCTAssertFalse(model.sampling)
        XCTAssertFalse(model.hasOutput)
    }

    /// A wide video never gets an output; a tall one only while a copy can be used.
    func testOutputOnlyWhileFramesCanMatter() {
        let (wide, _) = watching(CGSize(width: 1920, height: 1080))
        XCTAssertFalse(wide.hasOutput)
        XCTAssertFalse(wide.sampling)
        wide.stop()
        let (tall, _) = watching(playing: false)
        XCTAssertFalse(tall.hasOutput, "no output on a paused item")
        tall.playing = true
        XCTAssertTrue(tall.hasOutput)
        XCTAssertTrue(tall.sampling)
        tall.pictureInPicture = true
        XCTAssertFalse(tall.hasOutput)
        XCTAssertFalse(tall.sampling)
        tall.pictureInPicture = false
        tall.externalPlayback = true
        XCTAssertFalse(tall.hasOutput)
        tall.externalPlayback = false
        XCTAssertTrue(tall.sampling)
        tall.stop()
    }

    /// Until the item is ready and its size, rotation and subtitle tracks are known, no output goes on it.
    func testNoOutputUntilTheItemIsKnown() {
        let model = PictureZoomModel()
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.playing = true
        XCTAssertFalse(model.hasOutput)
        model.sizeChanged(CGSize(width: 720, height: 1280), of: item)
        XCTAssertFalse(model.hasOutput, "subtitles, rotation and readiness unknown")
        model.legibleKnownForTests(showing: false)
        XCTAssertFalse(model.hasOutput, "rotation and readiness unknown")
        model.orientationKnownForTests()
        XCTAssertFalse(model.hasOutput, "not ready")
        model.readyForTests()
        XCTAssertTrue(model.hasOutput)
        model.stop()
    }

    /// While the item's subtitle tracks are unknown AVFoundation may be drawing one, so the picture stays whole.
    func testUnknownSystemSubtitlesKeepThePictureWhole() {
        let model = PictureZoomModel()
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.sizeChanged(CGSize(width: 720, height: 1280), of: item)
        model.state.decide(band)
        XCTAssertTrue(model.state.zoomed)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.offered)
        model.legibleKnownForTests(showing: false)
        XCTAssertTrue(model.zoomed)
        model.legibleKnownForTests(showing: true)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.hasOutput)
        model.stop()
    }

    /// A selected subtitle track always keeps the picture whole. A selected closed-caption option does from its first
    /// caption on (AVFoundation selects an empty one on every converted stream by itself), and for the rest of the viewing.
    func testClosedCaptionsThatArriveKeepThePictureWhole() {
        XCTAssertFalse(SystemSubtitles.showing(selected: nil, captionsSeen: true))
        XCTAssertTrue(SystemSubtitles.showing(selected: .subtitle, captionsSeen: false))
        XCTAssertFalse(SystemSubtitles.showing(selected: .closedCaption, captionsSeen: false))
        XCTAssertTrue(SystemSubtitles.showing(selected: .closedCaption, captionsSeen: true))

        let (model, item) = watching()
        model.state.decide(band)
        model.legibleSelectedForTests(.closedCaption)
        XCTAssertTrue(model.zoomed, "a caption option with nothing in it")
        model.captionArrivedForTests()
        XCTAssertFalse(model.zoomed, "real captions sit in the bars")
        XCTAssertFalse(model.offered)
        XCTAssertFalse(model.hasOutput)
        // A retry reopens the item in the same viewing: the captions are still there.
        let retry = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(retry, viewing: "v1")
        model.orientationKnownForTests()
        model.readyForTests()
        model.sizeChanged(CGSize(width: 720, height: 1280), of: retry)
        model.legibleSelectedForTests(.closedCaption)
        XCTAssertFalse(model.zoomed, "selected again after the retry")
        model.legibleSelectedForTests(.subtitle)
        XCTAssertFalse(model.zoomed)
        model.legibleSelectedForTests(nil)
        XCTAssertTrue(model.zoomed, "captions off: the band and the zoom come back")
        _ = item
        model.stop()
    }

    /// A replacement item of the same viewing keeps the band and the choice, but shows neither until its own size is in.
    func testAReplacementShowsTheOldBandOnlyOnceItsSizeIsKnown() {
        let (model, item) = watching()
        model.state.decide(band)
        XCTAssertTrue(model.zoomed)
        let next = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(next, viewing: "v1")
        model.legibleKnownForTests(showing: false)
        XCTAssertNil(model.band)
        XCTAssertFalse(model.offered)
        model.sizeChanged(CGSize(width: 1920, height: 1080), of: item)
        XCTAssertNil(model.band, "the retired item's size says nothing")
        model.sizeChanged(CGSize(width: 1920, height: 1080), of: next)
        XCTAssertNil(model.band, "another shape: the band goes")
        XCTAssertFalse(model.offered)
        model.stop()

        let (again, first) = watching()
        again.state.decide(band)
        let quality = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        again.attach(quality, viewing: "v1")
        again.legibleKnownForTests(showing: false)
        XCTAssertFalse(again.zoomed)
        again.sizeChanged(CGSize(width: 404, height: 720), of: quality)
        XCTAssertTrue(again.zoomed, "the same picture at another quality")
        _ = first
        again.stop()
    }

    /// Frames read before the track's rotation is known could be on their side: none reach the watch.
    func testNoSamplesBeforeTheRotationIsKnown() async {
        let model = PictureZoomModel()
        let fetched = Counter()
        model.fetch = { _, width, height, _ in fetched.add(); return .frame(LumaFrame(width: width, height: height, luma: [Int](repeating: 128, count: width * height))) }
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.legibleKnownForTests(showing: false)
        model.readyForTests()
        model.sizeChanged(CGSize(width: 720, height: 1280), of: item)
        model.playing = true
        XCTAssertFalse(model.hasOutput)
        XCTAssertFalse(model.sampling)
        _ = await model.sample()
        XCTAssertEqual(fetched.value, 0)
        XCTAssertEqual(model.state.watch?.samples, 0)
        model.orientationKnownForTests()
        XCTAssertTrue(model.sampling)
        _ = await model.sample()
        XCTAssertEqual(model.state.watch?.samples, 1)
        model.stop()
    }

    /// A copy that was under way when the picture turned, resized, paused or was replaced is dropped.
    func testACopyOverTakenByAChangeIsDropped() async throws {
        let changes: [(String, (PictureZoomModel, AVPlayerItem) -> Void)] = [
            ("turned", { model, _ in model.orientationKnownForTests(CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 0, ty: 0)) }),
            ("resized", { model, item in model.sizeChanged(CGSize(width: 722, height: 1280), of: item) }),
            ("paused", { model, _ in model.playing = false }),
            ("replaced", { model, _ in model.attach(AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4")), viewing: "v1") }),
        ]
        for (name, change) in changes {
            let (model, item) = watching()
            let gate = Gate()
            model.fetch = { _, width, height, _ in
                gate.wait()
                return .frame(LumaFrame(width: width, height: height, luma: [Int](repeating: 128, count: width * height)))
            }
            let watch = try XCTUnwrap(model.state.watch)
            let copying = Task { await model.sample() }
            // A busy CI runner can take over a second to start the copy.
            for _ in 0..<2000 where !gate.entered { try await Task.sleep(for: .milliseconds(5)) }
            XCTAssertTrue(gate.entered)
            change(model, item)
            gate.open()
            _ = await copying.value
            XCTAssertEqual(watch.samples, 0, "the frame read before it was \(name)")
            model.stop()
        }
    }

    /// The item became ready while the first rotation and subtitle-track requests were under way, and both then failed:
    /// readiness won't ask again, so each is tried once more rather than leave the watch off for the viewing.
    func testMetadataThatFailsAfterTheItemIsReadyIsTriedAgain() async throws {
        let model = PictureZoomModel()
        let gate = Gate(), transforms = Counter(), groups = Counter()
        model.loadTransform = { _ in
            transforms.add()
            if transforms.value == 1 { while !gate.isOpen { try await Task.sleep(for: .milliseconds(5)) }; throw URLError(.timedOut) }
            return .identity
        }
        model.loadLegible = { _ in
            groups.add()
            if groups.value == 1 { while !gate.isOpen { try await Task.sleep(for: .milliseconds(5)) }; throw URLError(.timedOut) }
            return nil
        }
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.readyForTests()
        model.sizeChanged(CGSize(width: 720, height: 1280), of: item)
        model.playing = true
        XCTAssertFalse(model.hasOutput)
        gate.open()
        for _ in 0..<200 where !model.hasOutput { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(transforms.value, 2)
        XCTAssertEqual(groups.value, 2)
        XCTAssertEqual(model.legibleShowing, false)
        XCTAssertTrue(model.hasOutput, "the watch stayed off after one failed request")
        model.stop()
    }

    /// Five copies it can't read stop the watch for this item (a gap with no frame doesn't count); a new size tries again.
    func testFiveUnusableCopiesStopTheWatchUntilANewSize() async {
        let (model, item) = watching()
        model.fetch = { _, _, _, _ in .noFrame }
        for _ in 0..<12 { _ = await model.sample() }
        XCTAssertTrue(model.sampling, "no frame yet says nothing about the stream")
        model.fetch = { _, _, _, _ in .unusable }
        for _ in 0..<4 { _ = await model.sample() }
        XCTAssertTrue(model.hasOutput)
        _ = await model.sample()
        XCTAssertFalse(model.hasOutput)
        XCTAssertFalse(model.sampling)
        model.fetch = { _, width, height, _ in .frame(LumaFrame(width: width, height: height, luma: [Int](repeating: 128, count: width * height))) }
        model.sizeChanged(CGSize(width: 404, height: 720), of: item)
        XCTAssertTrue(model.hasOutput, "a new size is a new chance")
        _ = await model.sample()
        XCTAssertEqual(model.state.watch?.samples, 1)
        model.stop()
    }

    /// The copy averages the luma plane down to the watch's size; a wrong plane, stride or row mapping would leave the
    /// watch blind without any error.
    func testGreyCopyKeepsTheBarsAndThePicture() throws {
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:]] as CFDictionary
        XCTAssertEqual(CVPixelBufferCreate(nil, 720, 1280, kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, attributes, &made), kCVReturnSuccess)
        let buffer = try XCTUnwrap(made)
        CVPixelBufferLockBaseAddress(buffer, [])
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let luma = try XCTUnwrap(CVPixelBufferGetBaseAddressOfPlane(buffer, 0)).assumingMemoryBound(to: UInt8.self)
        for y in 0..<1280 {
            for x in 0..<720 { luma[y * stride + x] = (437..<842).contains(y) ? (x < 360 ? 200 : 100) : 0 }
        }
        CVPixelBufferUnlockBaseAddress(buffer, [])

        let rows = PictureBandRules.sampleHeight(frameAspect: tall)
        let frame = try XCTUnwrap(PictureZoomModel.luma(buffer, width: PictureBandRules.sampleWidth, height: rows))
        XCTAssertEqual(frame.width, 72)
        XCTAssertEqual(frame.height, 128)
        XCTAssertEqual(frame[10, 10], 0)
        XCTAssertEqual(frame[10, 64], 200)
        XCTAssertEqual(frame[60, 64], 100)
        XCTAssertEqual(frame[10, 120], 0)
        // 437/1280 and 842/1280 of 128 rows: the edges land on rows 43 and 84.
        XCTAssertEqual(frame[0, 42], 0)
        XCTAssertEqual(frame[0, 45], 200)
        XCTAssertEqual(frame[0, 83], 200)
        XCTAssertEqual(frame[0, 85], 0)
    }

    private func buffer(width: Int, height: Int, format: OSType, fill: (Int, Int) -> UInt8) throws -> CVPixelBuffer {
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:]] as CFDictionary
        XCTAssertEqual(CVPixelBufferCreate(nil, width, height, format, attributes, &made), kCVReturnSuccess)
        let buffer = try XCTUnwrap(made)
        CVPixelBufferLockBaseAddress(buffer, [])
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let luma = try XCTUnwrap(CVPixelBufferGetBaseAddressOfPlane(buffer, 0)).assumingMemoryBound(to: UInt8.self)
        for y in 0..<height { for x in 0..<width { luma[y * stride + x] = fill(x, y) } }
        CVPixelBufferUnlockBaseAddress(buffer, [])
        return buffer
    }

    /// A portrait recording stored on its side and turned by the track's transform reads the same as one stored upright:
    /// read raw, its bars would be columns and the watch would never see them.
    func testGreyCopyFollowsTheTracksRotation() throws {
        let upright: (Int, Int) -> UInt8 = { x, y in (437..<842).contains(y) ? (x < 360 ? 200 : 100) : 0 }
        let straight = try buffer(width: 720, height: 1280, format: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, fill: upright)
        // Stored 1280 wide: stored (x, y) shows at (719 - y, x) after a quarter turn clockwise.
        let sideways = try buffer(width: 1280, height: 720, format: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange) { x, y in upright(719 - y, x) }
        let turn = CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 720, ty: 0)
        let rows = PictureBandRules.sampleHeight(frameAspect: tall)
        let a = try XCTUnwrap(PictureZoomModel.luma(straight, width: PictureBandRules.sampleWidth, height: rows))
        let b = try XCTUnwrap(PictureZoomModel.luma(sideways, width: PictureBandRules.sampleWidth, height: rows, transform: turn))
        XCTAssertEqual(a.luma, b.luma)
        let raw = try XCTUnwrap(PictureZoomModel.luma(sideways, width: PictureBandRules.sampleWidth, height: rows))
        XCTAssertNotEqual(a.luma, raw.luma)
    }

    /// Video-range luma (16 black, 235 white) reads as full range; formats it can't read are refused, not misread.
    func testGreyCopyNormalisesVideoRangeAndRefusesOtherFormats() throws {
        let video = try buffer(width: 720, height: 1280, format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange) { _, y in y < 640 ? 16 : 235 }
        let frame = try XCTUnwrap(PictureZoomModel.luma(video, width: 72, height: 128))
        XCTAssertEqual(frame[5, 5], 0)
        XCTAssertEqual(frame[5, 120], 255)
        var bgra: CVPixelBuffer?
        CVPixelBufferCreate(nil, 720, 1280, kCVPixelFormatType_32BGRA, nil, &bgra)
        XCTAssertNil(PictureZoomModel.luma(try XCTUnwrap(bgra), width: 72, height: 128))
    }

    func testSubtitleAreaIsTheBandOnScreen() throws {
        // A 16:9 picture centred in a 9:16 frame on a 16:9 screen: the band fills it (2.5% past each edge).
        let wide = try XCTUnwrap(pictureZoomSubtitleArea(container: CGSize(width: 1920, height: 1080), videoSize: CGSize(width: 720, height: 1280),
                                                         band: PictureBand(top: 0.341796875, bottom: 0.658203125)))
        XCTAssertEqual(wide, CGRect(x: 0, y: 0, width: 1920, height: 1080))
        // On a phone held upright the band is a strip across the middle, and subtitles keep to it.
        let strip = try XCTUnwrap(pictureZoomSubtitleArea(container: CGSize(width: 390, height: 844), videoSize: CGSize(width: 720, height: 1280),
                                                          band: PictureBand(top: 0.341796875, bottom: 0.658203125)))
        XCTAssertEqual(strip.minX, 0)
        XCTAssertEqual(strip.width, 390)
        XCTAssertEqual(strip.midY, 422, accuracy: 1)
        XCTAssertLessThan(strip.height, 240)
        XCTAssertNil(pictureZoomSubtitleArea(container: CGSize(width: 390, height: 844), videoSize: CGSize(width: 720, height: 1280), band: nil))
    }
}

private final class Counter: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    func add() { lock.lock(); count += 1; lock.unlock() }
    var value: Int { lock.lock(); defer { lock.unlock() }; return count }
}

/// Holds a copy in flight until the test has changed something.
private final class Gate: @unchecked Sendable {
    private let lock = NSLock()
    private let semaphore = DispatchSemaphore(value: 0)
    private var inside = false
    private var opened = false
    var entered: Bool { lock.lock(); defer { lock.unlock() }; return inside }
    var isOpen: Bool { lock.lock(); defer { lock.unlock() }; return opened }
    func wait() {
        lock.lock()
        if opened { lock.unlock(); return }
        inside = true
        lock.unlock()
        semaphore.wait()
        semaphore.signal()
    }
    func open() { lock.lock(); opened = true; lock.unlock(); semaphore.signal() }
}

/// A server that holds the title's metadata until the test lets it go, and records every other request.
private final class HeldItemProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var held: [HeldItemProtocol] = []
    nonisolated(unsafe) static var others: [String] = []
    static let lock = NSLock()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let path = request.url?.path ?? ""
        Self.lock.lock()
        defer { Self.lock.unlock() }
        if path.hasSuffix("/Items/i1") { Self.held.append(self); return }
        Self.others.append(path)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}

    static var heldCount: Int { lock.lock(); defer { lock.unlock() }; return held.count }
    static var otherPaths: [String] { lock.lock(); defer { lock.unlock() }; return others }

    static func release() {
        lock.lock()
        let waiting = held
        held = []
        lock.unlock()
        let body = Data(#"{"Id":"i1","Name":"A Tall Clip","Type":"MusicVideo","MediaSources":[]}"#.utf8)
        for protocolInstance in waiting {
            let response = HTTPURLResponse(url: protocolInstance.request.url!, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!
            protocolInstance.client?.urlProtocol(protocolInstance, didReceive: response, cacheStoragePolicy: .notAllowed)
            protocolInstance.client?.urlProtocol(protocolInstance, didLoad: body)
            protocolInstance.client?.urlProtocolDidFinishLoading(protocolInstance)
        }
    }
}

@MainActor
final class PlaybackDismissedWhileLoadingTests: XCTestCase {
    private final class MemoryKeychain: KeychainBackend {
        var stored: Data?
        func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
        func delete(service: String) { stored = nil }
    }

    /// Dismissed while the server is still answering for the title: when the answer arrives, no stream is negotiated,
    /// no item opens and no frame watch starts.
    func testDismissBeforeTheFirstItemOpensNothing() async throws {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let account = Account(server: Server(url: URL(string: "https://media.example.test")!, id: "srv"), userId: "0123456789abcdef0123456789abcdef",
                              username: "v", accessToken: "t", deviceID: "dev-zoom")
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("accounts-\(UUID().uuidString).json"),
                                 keychain: MemoryKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: [account.server], accounts: [account], selected: account.key))
        let app = AppModel(store: store)
        app.socket.stop()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [HeldItemProtocol.self]
        app.useClient(JellyfinClient(deviceID: "dev-zoom", session: URLSession(configuration: configuration)), for: account)

        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: MediaItem(id: "i1", name: "A Tall Clip", runTimeTicks: 300_000_000), fromStart: true))
        let starting = Task { await controller.start() }
        for _ in 0..<100 where HeldItemProtocol.heldCount == 0 { try await Task.sleep(for: .milliseconds(20)) }
        XCTAssertEqual(HeldItemProtocol.heldCount, 1, "the title's metadata is on its way")
        controller.close()
        HeldItemProtocol.release()
        await starting.value

        XCTAssertFalse(HeldItemProtocol.otherPaths.contains { $0.contains("PlaybackInfo") }, "no stream negotiated after the viewing ended")
        XCTAssertNil(controller.error, "the late answer was decoded and then ignored")
        XCTAssertNil(controller.player.currentItem)
        XCTAssertFalse(controller.pictureZoom.hasOutput)
        XCTAssertFalse(controller.pictureZoom.sampling)
    }
}

/// A server scripted per test: answers by method and path, holds the requests a test names until it lets them go, and
/// records every request.
private final class ScriptedServer: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var answer: (String, String, String) -> (Int, String) = { _, _, _ in (404, "") }
    nonisolated(unsafe) static var holding: Set<String> = []
    nonisolated(unsafe) static var held: [ScriptedServer] = []
    nonisolated(unsafe) static var seen: [String] = []
    static let lock = NSLock()

    static func reset(_ answer: @escaping (String, String, String) -> (Int, String), holding: Set<String> = []) {
        lock.lock(); defer { lock.unlock() }
        self.answer = answer; self.holding = holding; held = []; seen = []
    }
    static var requests: [String] { lock.lock(); defer { lock.unlock() }; return seen }
    static var heldCount: Int { lock.lock(); defer { lock.unlock() }; return held.count }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let method = request.httpMethod ?? "GET", path = request.url?.path ?? "", query = request.url?.query ?? ""
        Self.lock.lock()
        Self.seen.append("\(method) \(path)")
        let hold = Self.holding.contains("\(method) \(path)")
        if hold { Self.held.append(self) }
        Self.lock.unlock()
        if !hold { respond(Self.answer(method, path, query)) }
    }
    override func stopLoading() {}

    private func respond(_ answer: (Int, String)) {
        let response = HTTPURLResponse(url: request.url!, statusCode: answer.0, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    static func release() {
        lock.lock(); let waiting = held; held = []; holding = []; lock.unlock()
        for request in waiting {
            let r = request.request
            request.respond(answer(r.httpMethod ?? "GET", r.url?.path ?? "", r.url?.query ?? ""))
        }
    }
}

/// Lifecycle races between the viewing and the server's answers.
@MainActor
final class PlaybackOwnershipTests: XCTestCase {
    private final class MemoryKeychain: KeychainBackend {
        var stored: Data?
        func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
        func delete(service: String) { stored = nil }
    }

    private let account = Account(server: Server(url: URL(string: "https://media.example.test")!, id: "srv"), userId: "0123456789abcdef0123456789abcdef",
                                  username: "v", accessToken: "t", deviceID: "dev-own")

    private func app() throws -> AppModel {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("accounts-\(UUID().uuidString).json"),
                                 keychain: MemoryKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: [account.server], accounts: [account], selected: account.key))
        let app = AppModel(store: store)
        app.socket.stop()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ScriptedServer.self]
        app.useClient(JellyfinClient(deviceID: "dev-own", session: URLSession(configuration: configuration)), for: account)
        return app
    }

    private static func episode(_ id: String, _ number: Int) -> String {
        #"{"Id":"\#(id)","Name":"Episode \#(number)","Type":"Episode","SeriesId":"s","IndexNumber":\#(number),"ParentIndexNumber":1,"RunTimeTicks":12000000000,"MediaSources":[{"Id":"\#(id)"}]}"#
    }

    private static func episodes(method: String, path: String, query: String) -> (Int, String) {
        switch (method, path) {
        case ("GET", "/Items/a"): return (200, episode("a", 1))
        case ("GET", "/Items/b"): return (200, episode("b", 2))
        case ("GET", "/Items"):
            return (200, #"{"Items":[\#(query.contains("ids=b") ? episode("b", 2) : episode("a", 1))],"TotalRecordCount":1}"#)
        case ("GET", "/Shows/s/Episodes"): return (200, #"{"Items":[\#(episode("a", 1)),\#(episode("b", 2))],"TotalRecordCount":2}"#)
        case ("GET", let p) where p.hasPrefix("/MediaSegments/"): return (200, #"{"Items":[]}"#)
        case ("POST", let p) where p.hasSuffix("/PlaybackInfo"):
            let id = p.split(separator: "/")[1]
            return (200, #"{"PlaySessionId":"play-\#(id)","MediaSources":[{"Id":"\#(id)","SupportsDirectPlay":false,"SupportsDirectStream":false,"TranscodingUrl":"/videos/\#(id)/master.m3u8?PlaySessionId=play-\#(id)","TranscodingSubProtocol":"hls","TranscodingContainer":"ts","MediaStreams":[]}]}"#)
        default: return (204, "")
        }
    }

    /// The finishing episode's end arrives while the next one's details are still on their way: the viewing goes on and
    /// the next episode starts once.
    func testTheFinishingEpisodeCantCloseTheNextOneWhileItLoads() async throws {
        ScriptedServer.reset(Self.episodes)
        let app = try app()
        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: MediaItem(id: "a", name: "Episode 1", runTimeTicks: 12_000_000_000), fromStart: true))
        await controller.start()
        XCTAssertEqual(controller.nextEpisode?.id, "b")
        let finishing = try XCTUnwrap(controller.player.currentItem)

        ScriptedServer.reset(Self.episodes, holding: ["GET /Items/b"])
        controller.playNext()
        for _ in 0..<200 where ScriptedServer.heldCount == 0 { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(ScriptedServer.heldCount, 1, "the next episode's details are on their way")
        NotificationCenter.default.post(name: AVPlayerItem.didPlayToEndTimeNotification, object: finishing)
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertFalse(controller.finished, "the old episode's end closed the viewing")
        ScriptedServer.release()
        for _ in 0..<200 where !ScriptedServer.requests.contains("POST /Items/b/PlaybackInfo") { try await Task.sleep(for: .milliseconds(10)) }
        for _ in 0..<200 where controller.player.currentItem == nil { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertFalse(controller.finished)
        XCTAssertEqual(controller.item.id, "b")
        XCTAssertNotNil(controller.player.currentItem)
        XCTAssertFalse(controller.player.currentItem === finishing)
        XCTAssertEqual(ScriptedServer.requests.filter { $0 == "POST /Items/b/PlaybackInfo" }.count, 1, "the next episode started once")
        controller.close()
    }

    /// An audio change on the finishing episode is still negotiating when the next one starts; its failure arrives after
    /// and belongs to the old episode, so no error covers the new one.
    func testAStaleNegotiationsFailureLeavesTheNextEpisodeAlone() async throws {
        ScriptedServer.reset(Self.episodes)
        let app = try app()
        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: MediaItem(id: "a", name: "Episode 1", runTimeTicks: 12_000_000_000), fromStart: true))
        await controller.start()
        XCTAssertEqual(controller.nextEpisode?.id, "b")
        var errors: [String] = []
        let watching = controller.$error.sink { if let e = $0 { errors.append(e) } }
        defer { watching.cancel() }
        ScriptedServer.reset({ method, path, query in
            method == "POST" && path == "/Items/a/PlaybackInfo" ? (500, "") : Self.episodes(method: method, path: path, query: query)
        }, holding: ["POST /Items/a/PlaybackInfo"])
        controller.selectAudio(7)
        for _ in 0..<200 where ScriptedServer.heldCount == 0 { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(ScriptedServer.heldCount, 1, "the audio change is negotiating")
        controller.playNext()
        for _ in 0..<200 where !ScriptedServer.requests.contains("POST /Items/b/PlaybackInfo") { try await Task.sleep(for: .milliseconds(10)) }
        for _ in 0..<200 where controller.player.currentItem == nil { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(controller.item.id, "b")
        ScriptedServer.release()
        try await Task.sleep(for: .milliseconds(300))
        let stale = ClientError.server(500).localizedDescription
        XCTAssertFalse(errors.contains(stale), "the old episode's failure covered the new one: \(errors)")
        controller.close()
    }

    /// Dismissed while a live channel's tuner opens: when the server answers, nothing plays and the tuner and the
    /// conversion it started are released.
    func testDismissWhileALiveSourceOpensReleasesTheTuner() async throws {
        let listed = #"{"Id":"tuner-source","RequiresOpening":true,"OpenToken":"open-token-1","SupportsDirectPlay":false,"SupportsDirectStream":true,"IsInfiniteStream":true,"MediaStreams":[]}"#
        let opened = #"{"Id":"opened-source","LiveStreamId":"live-1","RequiresClosing":true,"IsInfiniteStream":true,"SupportsDirectPlay":false,"SupportsDirectStream":false,"TranscodingUrl":"/videos/channel/master.m3u8?LiveStreamId=live-1&PlaySessionId=session-1","TranscodingSubProtocol":"hls","TranscodingContainer":"ts","DefaultAudioStreamIndex":1,"DefaultSubtitleStreamIndex":-1,"MediaStreams":[{"Index":0,"Type":"Video","Codec":"h264"},{"Index":1,"Type":"Audio","Codec":"aac","IsDefault":true}]}"#
        ScriptedServer.reset({ method, path, _ in
            switch (method, path) {
            case ("GET", "/Items/ch"): return (200, #"{"Id":"ch","Name":"Channel","Type":"TvChannel","MediaSources":[]}"#)
            case ("POST", "/Items/ch/PlaybackInfo"): return (200, #"{"PlaySessionId":"session-1","MediaSources":[\#(listed)]}"#)
            case ("POST", "/LiveStreams/Open"): return (200, #"{"MediaSource":\#(opened)}"#)
            default: return (204, "")
            }
        }, holding: ["POST /LiveStreams/Open"])
        let app = try app()
        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: MediaItem(id: "ch", name: "Channel", runTimeTicks: nil), fromStart: true))
        let starting = Task { await controller.start() }
        for _ in 0..<200 where ScriptedServer.heldCount == 0 { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(ScriptedServer.heldCount, 1, "the tuner is opening")
        controller.close()
        ScriptedServer.release()
        await starting.value
        for _ in 0..<200 where !ScriptedServer.requests.contains("POST /LiveStreams/Close") { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertNil(controller.player.currentItem)
        XCTAssertTrue(ScriptedServer.requests.contains("POST /LiveStreams/Close"), "the tuner was left open: \(ScriptedServer.requests)")
        XCTAssertTrue(ScriptedServer.requests.contains("DELETE /Videos/ActiveEncodings"))
        XCTAssertFalse(ScriptedServer.requests.contains("POST /Sessions/Playing"), "no start report for a closed viewing")
        XCTAssertNil(controller.error)
    }
}

#if os(iOS)
/// TOUCH-10 on iPhone: the hold the player puts on the window, without UIKit.
final class PlayerTurnStateTests: XCTestCase {
    func testHoldsTheCurrentWayUntilTheShapeIsKnownThenTurnsToThePicture() {
        var state = PlayerTurnState()
        XCTAssertNil(state.follow(nil, window: .portrait, device: .portrait, local: true))
        XCTAssertEqual(state.held, .portrait)
        XCTAssertEqual(state.follow(.landscape, window: .portrait, device: .portrait, local: true), .landscape)
        XCTAssertEqual(state.held, .landscape)
        // Turning the phone to the picture lets go: the viewer may turn it from here.
        state.deviceTurned(.landscape)
        XCTAssertNil(state.held)
        // Whole frame: a new shape holds again.
        XCTAssertEqual(state.follow(.portrait, window: .landscape, device: .landscape, local: true), .portrait)
        XCTAssertEqual(state.held, .portrait)
    }

    func testPictureInPictureOrAirPlayMidTurnLeavesNoHoldAndFollowsAgainAfter() {
        var state = PlayerTurnState()
        _ = state.follow(.landscape, window: .portrait, device: .portrait, local: true)
        XCTAssertEqual(state.held, .landscape, "mid-turn: the phone hasn't met the picture yet")
        XCTAssertNil(state.follow(.landscape, window: .landscape, device: .portrait, local: false))
        XCTAssertNil(state.held)
        XCTAssertNil(state.target)
        // Back on this screen: the picture is followed again, from scratch.
        XCTAssertEqual(state.follow(.landscape, window: .portrait, device: .portrait, local: true), .landscape)
        XCTAssertEqual(state.held, .landscape)
    }

    func testAPhoneAlreadyHeldThePicturesWayIsNotHeld() {
        var state = PlayerTurnState()
        XCTAssertNil(state.follow(.portrait, window: .portrait, device: .portrait, local: true))
        XCTAssertNil(state.held)
    }
}
#endif
