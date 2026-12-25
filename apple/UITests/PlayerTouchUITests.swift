// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest

/// A finger on the film player: the time bar jumps, Pause pauses, the ten seconds skip. A build went out in which none of them did.
final class PlayerTouchUITests: XCTestCase {
    private let app = XCUIApplication()

    private var seconds: Int {
        let shown = (app.sliders["Position"].value as? String ?? "").components(separatedBy: " ").first ?? ""
        return shown.split(separator: ":").reduce(0) { $0 * 60 + (Int($1) ?? 0) }
    }

    @MainActor func testTheBarAndTheButtonsInTheMiddle() {
        continueAfterFailure = false
        app.launchEnvironment["PICTURESHOW_STAGE"] = "film"
        XCUIDevice.shared.orientation = .landscapeLeft
        app.launch()
        let bar = app.sliders["Position"]
        XCTAssertTrue(bar.waitForExistence(timeout: 90), "the player's controls")
        XCTAssertTrue(wait { self.app.frame.width > self.app.frame.height && self.seconds > 2 }, "the film plays, sideways")

        // It lands beside the knob, as most fingers do.
        bar.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.5)).press(forDuration: 0.1, thenDragTo: bar.coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.5)))
        let landed = seconds
        XCTAssertGreaterThan(landed, 45, "the bar follows the finger")
        XCTAssertTrue(wait { self.seconds > landed }, "the film goes on from there; a bar that never let go stands still")

        // Beside the drawn strokes: a real phone takes a touch only where the button says it does.
        app.buttons["Pause"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap()
        XCTAssertTrue(app.buttons["Play"].waitForExistence(timeout: 5), "a tap on Pause pauses")
        let paused = seconds
        app.buttons["Forward 10 seconds"].coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.1)).tap()
        XCTAssertTrue(wait { self.seconds >= paused + 9 }, "ten seconds on")
    }

    private func wait(_ until: @escaping () -> Bool) -> Bool {
        let end = Date().addingTimeInterval(20)
        while Date() < end { if until() { return true }; Thread.sleep(forTimeInterval: 0.3) }
        return false
    }
}
