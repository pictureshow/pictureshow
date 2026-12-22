// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import XCTest
@testable import PictureshowCore

/// PLAY-65: the version, audio and subtitles picked before playing, against `spec/vectors/play-choice.json`.
final class PlayChoiceVectorTests: XCTestCase {
    func testEveryChoiceFollowsItsRule() throws {
        let here = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        let shared = here.appendingPathComponent("../../../../spec/vectors/play-choice.json").standardized
        let copy = here.appendingPathComponent("Fixtures/play-choice.json")
        guard let data = (try? Data(contentsOf: shared)) ?? (try? Data(contentsOf: copy)) else {
            throw XCTSkip("spec/vectors/play-choice.json isn't on this branch yet")
        }
        let cases = try XCTUnwrap((JSONSerialization.jsonObject(with: data) as? [String: Any])?["cases"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for vector in cases {
            let actual = try Self.execute(vector["operation"] as! String, vector["input"] as! [String: Any])
            XCTAssertEqual(actual as? NSObject, vector["expected"] as? NSObject, vector["id"] as! String)
        }
    }

    static func execute(_ operation: String, _ input: [String: Any]) throws -> Any {
        func decode<T: Decodable>(_ type: T.Type, _ value: Any) throws -> T { try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: value)) }
        let sources = try input["sources"].map { try decode([MediaSource].self, $0) } ?? []
        func picked(_ from: [MediaSource]) throws -> PlayChoice {
            let pick = input["pick"] as! [String: Any]
            return PlayChoices.of(try XCTUnwrap(from.first { $0.id == pick["source"] as? String }), audio: pick["audio"] as? Int, subtitle: pick["subtitle"] as? Int)
        }
        func shown(_ choice: PlayChoice?) -> Any {
            guard let choice else { return NSNull() }
            return ["source": choice.source, "audio": choice.audio as Any? ?? NSNull(), "subtitle": choice.subtitle as Any? ?? NSNull()] as [String: Any]
        }
        switch operation {
        case "offered": return PlayChoices.offered(sources)
        case "line": return try PlayChoices.line(picked(sources), sources) { $0 }
        case "resolve": return try shown(PlayChoices.resolve(picked([decode(MediaSource.self, input["was"]!)]), decode([MediaSource].self, input["now"]!)))
        case "on-version":
            let from = try picked(sources)
            return try shown(PlayChoices.onVersion(from, from: XCTUnwrap(sources.first { $0.id == from.source }),
                                                   to: XCTUnwrap(sources.first { $0.id == input["to"] as? String }), preferredLanguage: "eng"))
        case "position": return try PlayChoices.position(title: decode(ItemUserData.self, input["title"]!), version: decode(ItemUserData.self, input["version"]!))
        default: throw NSError(domain: "play-choice", code: 1, userInfo: [NSLocalizedDescriptionKey: "Unhandled operation \(operation)"])
        }
    }

    /// The server's record is written back whole, so a switch must leave every other field as it was.
    func testAnAccountSwitchChangesOnlyItself() {
        let before = UserConfiguration(fields: ["SubtitleMode": .string("Smart"), "RememberAudioSelections": .bool(true), "OrderedViews": .array([.string("a")])])
        let after = before.with(.rememberAudio, false)
        XCTAssertFalse(after[.rememberAudio])
        XCTAssertEqual(after.fields.filter { $0.key != "RememberAudioSelections" }, before.fields.filter { $0.key != "RememberAudioSelections" })
        XCTAssertFalse(UserConfiguration()[.missingEpisodes])
        XCTAssertTrue(UserConfiguration()[.hidePlayedInLatest])
    }
}
