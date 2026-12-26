// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import Network
import XCTest
@testable import PictureshowCore

/// JOIN-03..06 between two sessions over real connections: a code, a QR, wrong tries, a quiet screen, a crowd, a liar.
final class JoinSessionTests: XCTestCase {
    private final class Clock: @unchecked Sendable { var now: Int64 = 0, n = 0 }
    private actor Quiet { var on: Bool; init(_ on: Bool) { self.on = on }; func off() { on = false } }
    private let server = JoinServer(urls: ["http://172.16.0.5:8096", "https://films.example.com"], id: "s", name: "Home", user: "Sam", userId: "u", home: false, password: false)
    private let nothing = JoinSecret(typed: "000000")!

    private func screen(_ clock: Clock) -> JoinScreen {
        JoinScreen(.code, now: { clock.now }, fresh: { clock.n += 1; return JoinSecret(typed: String(format: "%06d", clock.n))! })
    }
    private func connect(_ beacon: JoinBeacon, _ port: UInt16) async throws -> (joiner: JoinSession, helper: JoinSession) {
        let out = try await JoinConnection.open(.hostPort(host: "127.0.0.1", port: .init(rawValue: port)!), allowLoopback: true)
        var arrivals = beacon.connections.makeAsyncIterator()
        let arrived = await arrivals.next()
        return (JoinSession(role: .joiner, me: .init(kind: .phone, name: "iPhone"), app: "pictureshow", channel: try XCTUnwrap(arrived)),
                JoinSession(role: .helper, me: .init(kind: .tv, name: "Living room TV"), app: "pictureshow", channel: out))
    }
    private func door() async throws -> (JoinBeacon, UInt16) {
        let beacon = try JoinBeacon(kind: .phone, announce: false)
        return (beacon, try await beacon.start(allowLoopback: true))
    }

    /// Whoever says no hangs up in the same breath.
    func testWhatWasSaidLastIsHeardAfterTheOtherSideHungUp() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let out = try await JoinConnection.open(.hostPort(host: "127.0.0.1", port: .init(rawValue: port)!), allowLoopback: true)
        var arrivals = beacon.connections.makeAsyncIterator()
        let arrived = await arrivals.next(), into = try XCTUnwrap(arrived)
        try await out.send(Data("no".utf8))
        out.close()
        await withCheckedContinuation { gone in into.whenClosed { gone.resume() } }
        let last = try await into.receive()
        XCTAssertEqual(last, Data("no".utf8))
    }

    func testCodeFromTheTVWithWrongTriesFirst() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let (joiner, helper) = try await connect(beacon, port)
        let screen = screen(Clock()), quiet = Quiet(true), server = server
        async let helped: JoinSession.Outcome = {
            let peer = try await helper.meet(); XCTAssertEqual(peer, .init(kind: .phone, name: "iPhone"))
            try await helper.answer(.init(shows: .helper, by: .code))
            try await helper.show(screen) { await quiet.on ? nil : screen.show() }
            let name = try await helper.joinerName(); XCTAssertEqual(name, "Sam's iPhone")
            return try await helper.hand(over: server) { $0 == "123456" }
        }()
        let hello = try await joiner.greet()
        XCTAssertEqual(hello.peer, .init(kind: .tv, name: "Living room TV"))
        let ready = try await joiner.askForCode(); XCTAssertFalse(ready)
        await quiet.off()
        for n in 1...2 {
            let ready = try await joiner.askForCode(); XCTAssertTrue(ready)
            let answer = try await joiner.enter(nothing); XCTAssertEqual(answer, .wrong(newCode: false), "\(n)")
        }
        _ = try await joiner.askForCode()
        let answer = try await joiner.enter(XCTUnwrap(JoinSecret(typed: "000 001"))); XCTAssertEqual(answer, .proven)
        let got = try await joiner.receiveServer(as: "Sam's\n iPhone\u{202E}")
        XCTAssertEqual(got.urls, ["https://films.example.com"], "No plain address beside an https one")
        let approved = try await joiner.approve(code: "123456"); XCTAssertEqual(approved, true)
        try await joiner.finish(signedIn: true, device: "new-phone")
        let outcome = try await helped; XCTAssertEqual(outcome, .signedIn)
        let newcomer = await helper.newcomer; XCTAssertEqual(newcomer, "new-phone")
    }

    func testThreeWrongTriesEndTheTypingSideAndChangeTheCode() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let (joiner, helper) = try await connect(beacon, port), screen = screen(Clock())
        let showing = Task { _ = try await helper.meet(); try await helper.answer(.init(shows: .helper, by: .code)); try await helper.show(screen) { screen.show() } }
        _ = try await joiner.greet()
        for _ in 1...2 { _ = try await joiner.askForCode(); _ = try await joiner.enter(nothing) }
        _ = try await joiner.askForCode()
        do { _ = try await joiner.enter(nothing); XCTFail("A fourth try") } catch { XCTAssertEqual(error as? JoinSession.Failure, .tooManyTries) }
        XCTAssertEqual(screen.show()?.digits, "000002")
        // The connection ended with it, and the screen's side is free again without anybody closing it.
        if case .success = await showing.result { XCTFail("Nobody got in") }
    }

    func testOneCodeLetsOneDeviceIn() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let screen = screen(Clock()), pairs = [try await connect(beacon, port), try await connect(beacon, port)]
        for pair in pairs { _ = Task { _ = try await pair.helper.meet(); try await pair.helper.answer(.init(shows: .helper, by: .code)); try await pair.helper.show(screen) { screen.show() } } }
        for pair in pairs { _ = try await pair.joiner.greet(); let ready = try await pair.joiner.askForCode(); XCTAssertTrue(ready) }
        let code = try XCTUnwrap(screen.show())
        let first = try await pairs[0].joiner.enter(code); XCTAssertEqual(first, .proven)
        // A proven one ends everybody else's connection; were it still open, the code would be used.
        do { let second = try await pairs[1].joiner.enter(code); XCTAssertEqual(second, .wrong(newCode: true)) } catch { XCTAssertEqual(error as? JoinSession.Failure, .gone) }
        // Nor can a crowd push the proven one out.
        for _ in 0..<4 { _ = try? await JoinConnection.open(.hostPort(host: "127.0.0.1", port: .init(rawValue: port)!), allowLoopback: true) }
        let named = Task { try await pairs[0].helper.joinerName() }
        _ = Task { try await pairs[0].joiner.receiveServer(as: "Still here") }
        let name = try await named.value; XCTAssertEqual(name, "Still here")
    }

    func testQRFromTheTVAndARequestThatWasTakenOver() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let (joiner, helper) = try await connect(beacon, port), screen = JoinScreen(.qr), secret = try XCTUnwrap(screen.show())
        let ticket = JoinTicket(kind: .tv, port: 40_123, addresses: ["fe80::1", "172.16.0.40"], secret: secret), server = server
        XCTAssertEqual(ticket.addresses, ["172.16.0.40"])
        XCTAssertEqual(JoinTicket(ticket.text), ticket)
        XCTAssertNil(JoinTicket(ticket.text + "A")); XCTAssertNil(JoinTicket("https://example.com/join#q1.AAAA"))
        let scanned = try XCTUnwrap(JoinTicket(ticket.text)).secret
        async let helped: JoinSession.Outcome = {
            _ = try await helper.meet(); try await helper.answer(.init(shows: .joiner, by: .qr))
            _ = try await helper.askForCode()
            let answer = try await helper.enter(scanned); XCTAssertEqual(answer, .proven)
            _ = try await helper.joinerName()
            return try await helper.hand(over: server) { _ in true }
        }()
        let way = try await joiner.greet().way; XCTAssertEqual(way.by, .qr)
        try await joiner.show(screen) { screen.show() }
        XCTAssertNotEqual(screen.show(), secret, "Works once")
        _ = try await joiner.receiveServer(as: "Bedroom TV")
        _ = try await joiner.approve(code: "000000")
        try await joiner.finish(signedIn: false)
        let outcome = try await helped; XCTAssertEqual(outcome, .somethingElseMayBeIn)
    }

    /// Whoever types the right code still gets nothing until the person here says yes.
    func testARightCodeAloneHandsNothingOver() async throws {
        let (beacon, port) = try await door(); defer { beacon.stop() }
        let (joiner, helper) = try await connect(beacon, port), screen = screen(Clock())
        let account = Account(server: Server(url: URL(string: "https://films.example.com")!), userId: "u", username: "Sam", accessToken: "token", deviceID: "d")
        let answer = AsyncStream.makeStream(of: Bool.self), asked = expectation(description: "asked"), told = expectation(description: "told")
        told.isInverted = true
        let helped = Task {
            _ = try await helper.meet(); try await helper.answer(.init(shows: .helper, by: .code))
            try await helper.show(screen) { screen.show() }
            return try await helper.letIn(account, client: JellyfinClient(deviceID: "d")) { name in
                XCTAssertEqual(name, "Sam's iPhone"); asked.fulfill()
                return await answer.stream.first { _ in true } ?? false
            }
        }
        _ = try await joiner.greet(); _ = try await joiner.askForCode()
        let right = try await joiner.enter(XCTUnwrap(screen.show())); XCTAssertEqual(right, .proven)
        let got = Task { defer { told.fulfill() }; return try await joiner.receiveServer(as: "Sam's iPhone") }
        await fulfillment(of: [asked], timeout: 5)
        await fulfillment(of: [told], timeout: 0.5)
        answer.continuation.yield(false)
        do { _ = try await got.value; XCTFail("It got the server") } catch { XCTAssertEqual(error as? JoinSession.Failure, .refused) }
        let outcome = try await helped.value; XCTAssertNil(outcome)
    }

    /// The server's answer to the approval got lost: neither a yes nor a no, and only the new device can tell.
    func testAnApprovalNobodyKnowsAbout() async throws {
        for signedIn in [true, false] {
            let (beacon, port) = try await door(); defer { beacon.stop() }
            let (joiner, helper) = try await connect(beacon, port), screen = screen(Clock()), server = server
            async let helped: JoinSession.Outcome = {
                _ = try await helper.meet(); try await helper.answer(.init(shows: .helper, by: .code))
                try await helper.show(screen) { screen.show() }
                _ = try await helper.joinerName()
                return try await helper.hand(over: server) { _ in nil }
            }()
            _ = try await joiner.greet(); _ = try await joiner.askForCode()
            let answer = try await joiner.enter(XCTUnwrap(screen.show())); XCTAssertEqual(answer, .proven)
            _ = try await joiner.receiveServer(as: "iPhone")
            let approved = try await joiner.approve(code: "123456"); XCTAssertNil(approved)
            try await joiner.finish(signedIn: signedIn)
            let outcome = try await helped; XCTAssertEqual(outcome, signedIn ? .signedIn : .noAnswer)
        }
    }

    /// The same example stands in JoinNewDeviceTest.kt.
    func testTheNameSaysWhere() {
        XCTAssertEqual(JoinBeacon.name(.tv, port: 40_123, random: Data([1, 2, 3, 4]), address: "172.16.0.40"), "129cbb01020304ac100028")
    }

    func testOnlyHomeAddresses() async throws {
        for (address, home) in ["10.1.2.3": true, "172.16.0.1": true, "172.32.0.1": false, "192.168." + "1.1": true, "169.254.1.1": true, "100.64.0.1": false, "8.8.8.8": false, "127.0.0.1": false] {
            XCTAssertEqual(JoinConnection.atHome(.ipv4(IPv4Address(address)!)), home, address)
        }
        for (address, home) in ["fe80::1": true, "fd00::1": true, "2001:db8::1": false, "::ffff:8.8.8.8": false, "::ffff:172.16.0.1": true, "::1": false] {
            XCTAssertEqual(JoinConnection.atHome(.ipv6(IPv6Address(address)!)), home, address)
        }
    }

    func testTheCodeOnTheScreen() {
        let clock = Clock(), screen = screen(clock)
        func wrong(_ secret: JoinSecret) -> Bool { var checked = false; let got: Int? = screen.attempt(secret) { checked = true; return nil }; XCTAssertNil(got); return checked }
        let first = screen.show()!
        XCTAssertFalse(wrong(nothing), "Not the one on the screen: nothing is checked")
        for _ in 1...3 { XCTAssertTrue(wrong(first)) }
        XCTAssertFalse(wrong(first), "A fourth try, or one more connection at the same time")
        let second = screen.show()!; XCTAssertNotEqual(first, second)
        clock.now = JoinScreen.lifetime
        XCTAssertFalse(wrong(second), "Run out")
        for _ in 1...2 { let next = screen.show()!; for _ in 1...3 { XCTAssertTrue(wrong(next)) } }
        XCTAssertTrue(wrong(screen.show()!), "The tenth")
        XCTAssertNil(screen.show(), "Quiet until somebody opens the page")
        screen.openedByPerson()
        let last = screen.show()!
        XCTAssertEqual(screen.attempt(last) { 1 }, 1)
        XCTAssertNil(screen.attempt(last) { 1 }, "Works once")
        let typed = screen.show()!
        screen.typing(true)
        clock.now += JoinScreen.lifetime
        XCTAssertEqual(screen.show(), typed, "Doesn't change under the fingers")
        XCTAssertTrue(wrong(typed))
        clock.now += JoinScreen.lifetime
        XCTAssertNotEqual(screen.show(), typed, "Ten minutes are the end")
        screen.typing(false)
        XCTAssertEqual(JoinSecret(typed: "٤٨٢ ٩١٣")?.digits, "482913")
        for slip in ["48291", "4829131", "48291a", "½82913", ""] { XCTAssertNil(JoinSecret(typed: slip), slip) }
        XCTAssertFalse("\(last) \(JoinTicket(kind: .tv, port: 1, addresses: [], secret: last)) \(server)".contains("0000"), "Nothing of it in a log")
    }
}
