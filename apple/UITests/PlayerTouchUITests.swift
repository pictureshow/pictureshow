// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest

/// A finger on the film player: the time bar jumps, Pause pauses, the ten seconds skip. A build went out in which none of them did.
final class PlayerTouchUITests: XCTestCase {
    private let app = XCUIApplication()

    @MainActor private var seconds: Int {
        // The controls go by themselves, perhaps just now: a picture of the bar fails quietly then, where its value would end the test.
        var bar: XCUIElementSnapshot?
        for _ in 0..<5 where bar == nil && shown() { bar = try? app.sliders["Position"].snapshot() }
        let shown = (bar?.value as? String ?? "").components(separatedBy: " ").first ?? ""
        return shown.split(separator: ":").reduce(0) { $0 * 60 + (Int($1) ?? 0) }
    }

    @MainActor func testTheBarAndTheButtonsInTheMiddle() {
        continueAfterFailure = false
        app.launchEnvironment["PICTURESHOW_STAGE"] = "film"
        XCUIDevice.shared.orientation = .landscapeLeft
        app.launch()
        XCTAssertTrue(app.sliders["Position"].waitForExistence(timeout: 90), "the player's controls")
        touch(sideways: true)
        // Held upright, in bed for instance, the same film has its controls closer together.
        XCUIDevice.shared.orientation = .portrait
        touch(sideways: false)
    }

    /// On the picture itself a tap, a hold and a swipe share the finger, and the lock takes all of them.
    @MainActor func testTheHoldTheSwipeAndTheLock() {
        continueAfterFailure = false
        app.launchEnvironment["PICTURESHOW_STAGE"] = "film"
        XCUIDevice.shared.orientation = .landscapeLeft
        app.launch()
        XCTAssertTrue(app.sliders["Position"].waitForExistence(timeout: 90), "the player's controls")
        XCTAssertTrue(wait { self.shown() && self.seconds > 2 }, "the film plays")
        let picture = { (x: Double, y: Double) in self.app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y)) }

        let from = seconds, began = Date()
        picture(0.7, 0.3).press(forDuration: 5)
        let gained = Double(seconds - from) - Date().timeIntervalSince(began)
        XCTAssertGreaterThan(gained, 2.5, "twice as fast under a resting finger")
        let after = seconds, then = Date()
        Thread.sleep(forTimeInterval: 4)
        XCTAssertLessThan(abs(Double(seconds - after) - Date().timeIntervalSince(then)), 2, "as before once it is lifted")

        picture(0.25, 0.7).press(forDuration: 0.05, thenDragTo: picture(0.25, 0.4))
        XCTAssertTrue(shown() && app.buttons["Pause"].exists, "a swipe is no tap on anything")

        app.buttons["Options"].firstMatch.tap()
        let lock = app.buttons["player-lock"]
        for _ in 0..<4 where !lock.isHittable { app.swipeUp() }
        lock.tap()
        let pill = app.buttons["player-unlock"]
        XCTAssertTrue(pill.waitForExistence(timeout: 5), "how to unlock")
        for _ in 0..<3 { picture(0.5, 0.3).tap() }
        XCTAssertFalse(app.sliders["Position"].exists, "touches do nothing while it is locked")
        pill.press(forDuration: 0.4)
        XCTAssertFalse(app.sliders["Position"].exists, "a short touch doesn't unlock")
        XCTAssertTrue(pill.waitForExistence(timeout: 5))
        pill.press(forDuration: 1.6)
        XCTAssertTrue(app.sliders["Position"].waitForExistence(timeout: 5), "a second's hold does")
    }

    @MainActor private func touch(sideways: Bool) {
        let way = sideways ? "sideways" : "upright", bar = app.sliders["Position"]
        XCTAssertTrue(wait { (self.app.frame.width > self.app.frame.height) == sideways && self.shown() && self.seconds > 2 }, "the film plays, \(way)")

        // It lands beside the knob, as most fingers do.
        let from = sideways ? 0.3 : 0.7, to = sideways ? 0.6 : 0.2, before = seconds
        bar.coordinate(withNormalizedOffset: CGVector(dx: from, dy: 0.5)).press(forDuration: 0.1, thenDragTo: bar.coordinate(withNormalizedOffset: CGVector(dx: to, dy: 0.5)))
        let landed = seconds
        XCTAssertGreaterThan(abs(landed - before), 15, "the bar follows the finger, \(way)")
        XCTAssertTrue(wait { self.seconds > landed }, "the film goes on from there, \(way); a bar that never let go stands still")

        // Beside the drawn strokes: a real phone takes a touch only where the button says it does.
        app.buttons["Pause"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap()
        XCTAssertTrue(app.buttons["Play"].waitForExistence(timeout: 5), "a tap on Pause pauses, \(way)")
        let paused = seconds
        app.buttons["Forward 10 seconds"].coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.1)).tap()
        XCTAssertTrue(wait { self.seconds >= paused + 9 }, "ten seconds on, \(way)")
        app.buttons["Play"].tap()
        XCTAssertTrue(app.buttons["Pause"].waitForExistence(timeout: 5), "and on it plays, \(way)")
    }

    /// The controls go by themselves; a tap beside the buttons brings them back.
    @MainActor private func shown() -> Bool {
        if app.sliders["Position"].exists { return true }
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)).tap()
        return app.sliders["Position"].waitForExistence(timeout: 2)
    }

    @MainActor private func wait(_ until: () -> Bool) -> Bool {
        let end = Date().addingTimeInterval(20)
        while Date() < end { if until() { return true }; Thread.sleep(forTimeInterval: 0.3) }
        return false
    }
}
