// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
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

    func testBurnedInSubtitlesTurnTheZoomAndControlOff() {
        let model = PictureZoomModel()
        model.setZoomable(false)
        XCTAssertFalse(model.offered)
        XCTAssertNil(model.band)
        XCTAssertFalse(model.zoomed)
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
