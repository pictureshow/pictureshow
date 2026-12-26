// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import XCTest
@testable import PictureshowCore

/// Executes spec/vectors/who-answers.json (AUTH-25) against WhoAnswers.
enum WhoAnswersPorts {
    typealias Object = [String: Any]

    /// The network, how often was asked, and what answers next.
    private final class Place: @unchecked Sendable {
        private let lock = NSLock()
        private var on = 1, count = 0, answers: [String] = []
        var network: String { lock.withLock { String(on) } }
        var asked: Int { lock.withLock { count } }
        func change() { lock.withLock { on += 1 } }
        func next(_ said: [String]) { lock.withLock { count = 0; answers = said } }
        func ask() async -> String? {
            let said = lock.withLock { () -> String in count += 1; return answers[min(count, answers.count) - 1] }
            try? await Task.sleep(for: .milliseconds(20))
            if said.contains("after the network has changed") { change() }
            switch said.prefix(while: { $0 != "," }) {
            case "home": return "HOME-1"
            case "other": return "other"
            default: return nil
            }
        }
    }

    static func run(_ suite: String, _ op: String, _ vector: Object, _ document: Object) async throws -> Any {
        let address = try XCTUnwrap(vector["address"] as? String), place = Place()
        let gate = WhoAnswers(network: { place.network }) { _ in await place.ask() }
        for step in try XCTUnwrap(vector["steps"] as? [Object]) {
            if step["network"] as? String == "changes" { place.change() }
            if step["connected"] as? String == "home" { await gate.saw(address, id: "home1", on: place.network) }
            guard let request = (step["request"] ?? step["signIn"]) as? Object else { continue }
            let ids: Set<String>
            switch request["of"] as? String ?? vector["saved"] as? String {
            case "home": ids = ["home1"]
            case "other": ids = ["OTHER"]
            default: ids = [""]
            }
            place.next((request["answers"] as? String ?? "nothing").components(separatedBy: "; then "))
            var verdicts = Set<WhoAnswers.Verdict>()
            await withTaskGroup(of: WhoAnswers.Verdict.self) { all in
                for _ in 0..<(request["atOnce"] as? Int ?? 1) { all.addTask { await gate.check(address, ids: ids) } }
                for await one in all { verdicts.insert(one) }
            }
            let says: WhoAnswers.Verdict
            if step["signInSent"] as? Bool == true { says = .go } else { says = (step["says"] as? String)?.hasPrefix("another server answers") == true ? .another : .unreachable }
            guard place.asked == step["asked"] as? Int, verdicts == [says] else { throw NSError(domain: "\(step): asked \(place.asked), \(verdicts)", code: 1) }
        }
        return NSNull()
    }
}

extension SharedPorts {
    static let whoAnswersPorts = SharedPorts(
        run: WhoAnswersPorts.run,
        rows: """
        who-answers.at-home|who-answers/case
        who-answers.twelve-at-once|who-answers/case
        who-answers.another-network-somebody-elses-server|who-answers/case
        who-answers.another-network-a-machine-with-a-web-page|who-answers/case
        who-answers.nothing-answers|who-answers/case
        who-answers.the-network-changes-while-the-question-is-open|who-answers/case
        who-answers.two-saved-servers-at-one-address|who-answers/case
        who-answers.connecting-counts|who-answers/case
        who-answers.https-is-never-asked|who-answers/case
        who-answers.a-server-that-never-told-its-id|who-answers/case
        who-answers.a-password-typed-just-now-for-a-saved-server|who-answers/case
        who-answers.a-password-at-an-address-typed-just-now|who-answers/case
        who-answers.the-saved-password-that-stands-in-the-form|who-answers/case
        """
    )
}

final class WhoAnswersTests: XCTestCase {
    func testWhoeverGivesUpDoesNotEndTheQuestionForTheOthersAndAPathIsAServerOfItsOwn() async {
        let count = Counter()
        let gate = WhoAnswers(network: { "home" }) { address in
            count.up()
            try? await Task.sleep(for: .milliseconds(80))
            return address.hasSuffix("/tv") ? "b" : "a"
        }
        let first = Task { await gate.check("http://192.0.2.7:8096", ids: ["a"]) }
        let second = Task { await gate.check("http://192.0.2.7:8096/", ids: ["a"]) }
        try? await Task.sleep(for: .milliseconds(20))
        first.cancel()
        let said = await second.value
        XCTAssertEqual(said, .go)
        XCTAssertEqual(count.value, 1)
        let other = await gate.check("http://192.0.2.7:8096/tv/", ids: ["b"])
        XCTAssertEqual(other, .go)
        XCTAssertEqual(count.value, 2)
    }

    private final class Counter: @unchecked Sendable {
        private let lock = NSLock()
        private var n = 0
        var value: Int { lock.withLock { n } }
        func up() { lock.withLock { n += 1 } }
    }
}
