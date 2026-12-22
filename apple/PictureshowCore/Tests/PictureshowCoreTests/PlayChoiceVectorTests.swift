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
        func marked(_ choice: PlayChoice) -> PlayChoice {
            let marks = input["picked"] as! [String: Bool]
            return PlayChoice(source: choice.source, audio: choice.audio, subtitle: choice.subtitle, audioTrack: choice.audioTrack, subtitleTrack: choice.subtitleTrack,
                              versionPicked: marks["version"]!, audioPicked: marks["audio"]!, subtitlePicked: marks["subtitle"]!)
        }
        func marks(_ choice: PlayChoice) -> [String: Any] { ["version": choice.versionPicked, "audio": choice.audioPicked, "subtitle": choice.subtitlePicked] }
        func handed(_ choice: PlayChoice) -> [String: Any] {
            let rows = PlayChoices.picked(choice)
            return ["source": rows.source as Any? ?? NSNull(), "audio": rows.audio as Any? ?? NSNull(), "subtitle": rows.subtitle as Any? ?? NSNull()]
        }
        func user(_ key: String) throws -> ItemUserData? { try input[key].flatMap { $0 is NSNull ? nil : $0 }.map { try decode(ItemUserData.self, $0) } }
        switch operation {
        case "choosable": return PlayChoices.choosable(sources).map { $0.id ?? "" }
        case "pick":
            let from = try marked(picked(sources)), key = input["key"] as! String
            let file = try XCTUnwrap(sources.first { $0.id == from.source })
            let next = switch input["row"] as! String {
            case "version": PlayChoices.onVersion(from, from: file, to: try XCTUnwrap(sources.first { $0.id == key }), preferredLanguage: "eng")
            case "audio": PlayChoices.onAudio(from, file, Int(key)!)
            default: PlayChoices.onSubtitle(from, file, Int(key)!)
            }
            return (shown(next) as! [String: Any]).merging(["picked": marks(next), "handed": handed(next)]) { $1 }
        case "handed": return try handed(marked(picked(sources)))
        case "saved": return try marks(decode(PlayChoice.self, input["saved"]!))
        case "start": return try PlayChoices.start(page: (input["page"] as! NSNumber).int64Value, title: user("title"), version: user("version"))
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

    /// The rules the shared cases don't hold on this branch yet: which row counts as picked, also in a choice saved before
    /// that was written down, which versions can be offered, and whose place counts when one can't be read.
    func testOnlyTheChangedRowIsTheViewers() throws {
        func source(_ id: String?) throws -> MediaSource {
            let streams = #"[{"Index":1,"Type":"Audio","Language":"eng"},{"Index":2,"Type":"Audio","Language":"fre"},{"Index":3,"Type":"Subtitle","Language":"eng"}]"#
            return try JSONDecoder().decode(MediaSource.self, from: Data(#"{\#(id.map { #""Id":"\#($0)","# } ?? "")"MediaStreams":\#(streams)}"#.utf8))
        }
        let one = try source("one"), two = try source("two")
        let shown = PlayChoices.of(one, audio: 1, subtitle: 3)
        XCTAssertEqual(PlayChoices.picked(shown), PickedRows(source: nil, audio: nil, subtitle: nil))
        XCTAssertEqual(PlayChoices.picked(PlayChoices.onAudio(shown, one, 2)), PickedRows(source: "one", audio: 2, subtitle: nil))
        let moved = PlayChoices.onVersion(PlayChoices.onSubtitle(shown, one, -1), from: one, to: two, preferredLanguage: "eng")
        XCTAssertEqual(PlayChoices.picked(moved), PickedRows(source: "two", audio: nil, subtitle: -1))
        XCTAssertEqual(PlayChoices.resolve(moved, [two]), moved)

        let old = try JSONDecoder().decode(PlayChoice.self, from: Data(#"{"source":"one","audio":2,"subtitle":3}"#.utf8))
        XCTAssertEqual(PlayChoices.picked(old), PickedRows(source: nil, audio: nil, subtitle: nil))
        XCTAssertEqual(try JSONDecoder().decode(PlayChoice.self, from: JSONEncoder().encode(moved)), moved)

        XCTAssertEqual(PlayChoices.choosable([try source(nil), one, try source(" "), one, two]).map(\.id), ["one", "two"])

        let title = try JSONDecoder().decode(ItemUserData.self, from: Data(#"{"PlaybackPositionTicks":40,"LastPlayedDate":"2026-01-01"}"#.utf8))
        let version = try JSONDecoder().decode(ItemUserData.self, from: Data(#"{"PlaybackPositionTicks":12,"LastPlayedDate":"2026-01-02"}"#.utf8))
        XCTAssertEqual(PlayChoices.start(page: 7, title: title, version: version), 12)
        XCTAssertEqual(PlayChoices.start(page: 7, title: title, version: nil), 7)
        XCTAssertEqual(PlayChoices.start(page: 7, title: nil, version: version), 7)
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
