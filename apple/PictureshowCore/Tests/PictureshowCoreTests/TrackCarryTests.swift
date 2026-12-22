// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class TrackCarryTests: XCTestCase {
    private func source(_ json: String) throws -> MediaSource {
        try JSONDecoder().decode(MediaSource.self, from: Data(json.utf8))
    }

    func testCarryChoosesByTitleBeforeCodecAndIgnoresUnrelatedRecentSubtitles() throws {
        let dub = try source(#"""
        {"DefaultAudioStreamIndex":72,"DefaultSubtitleStreamIndex":-1,"MediaStreams":[
          {"Type":"Audio","Index":72,"Language":"de-AT","Codec":"aac","Title":"Dub"},
          {"Type":"Audio","Index":32,"Language":"ja"},
          {"Type":"Subtitle","Index":10,"Language":"ja"}]}
        """#)
        let current = try source(#"""
        {"DefaultAudioStreamIndex":4,"DefaultSubtitleStreamIndex":9,"MediaStreams":[
          {"Type":"Audio","Index":4,"Language":"ja"},
          {"Type":"Subtitle","Index":9,"Language":"ja"}]}
        """#)
        var target = try source(#"""
        {"MediaStreams":[
          {"Type":"Audio","Index":21,"Language":"ger","Codec":"aac"},
          {"Type":"Audio","Index":3,"Language":"jpn"},
          {"Type":"Audio","Index":13,"Language":"deu","Codec":"flac","Title":"DUB"},
          {"Type":"Subtitle","Index":17,"Language":"ja"}]}
        """#)
        for _ in 0..<target.mediaStreams.count {
            let result = TrackCarry.choose(sources: [current, dub], target: target, targetAudio: 3, targetSubtitle: 17,
                rememberAudio: true, rememberSubtitles: true, subtitleRules: .init(mode: "Always", language: "ja"))
            XCTAssertEqual(result.audioIndex, 13)
            XCTAssertEqual(result.subtitleIndex, -1)
            XCTAssertFalse(result.subtitleComputed)
            let first = target.mediaStreams.removeFirst()
            target.mediaStreams.append(first)
        }
    }

    func testUnknownServerModeUsesDefaultWithoutReportingComputedSubtitles() throws {
        let recent = try source(#"""
        {"DefaultAudioStreamIndex":2,"MediaStreams":[{"Type":"Audio","Index":1,"Language":"es"},
        {"Type":"Audio","Index":2,"Language":"it"}]}
        """#)
        let target = try source(#"""
        {"MediaStreams":[{"Type":"Audio","Index":6,"Language":"spa"},{"Type":"Audio","Index":99,"Language":"ita"},
        {"Type":"Subtitle","Index":42,"Language":"it","IsForced":true},
        {"Type":"Subtitle","Index":43,"Language":"es","IsExternal":true}]}
        """#)
        let result = TrackCarry.choose(sources: [recent], target: target, targetAudio: 6, targetSubtitle: -1,
            rememberAudio: true, rememberSubtitles: false, subtitleRules: .init(mode: "FutureMode", language: "it"))
        XCTAssertEqual(result.audioIndex, 99)
        XCTAssertTrue(result.subtitleComputed)
        XCTAssertEqual(result.subtitleIndex, 43)
        XCTAssertNil(TrackSelectionReporting.index(selectedIndex: result.subtitleIndex, chosenByViewer: !result.subtitleComputed))
    }
}

extension TrackCarryTests {
    func testEpisodeLookupAppliesRememberSettingsAndUnconfiguredFallback() async throws {
        let history = Data(#"""
        [{"Id":"one","Type":"Episode","UserData":{"LastPlayedDate":"2026-12-01"},
        "MediaSources":[{"DefaultAudioStreamIndex":9,"DefaultSubtitleStreamIndex":-1,
        "MediaStreams":[{"Type":"Audio","Index":1,"Language":"spa"},{"Type":"Audio","Index":9,"Language":"it"},
        {"Type":"Subtitle","Index":5,"Language":"en"}]}]}]
        """#.utf8)
        let recent = try JSONDecoder().decode([MediaItem].self, from: history)
        let target = try source(#"""
        {"MediaStreams":[{"Type":"Audio","Index":77,"Language":"es"},{"Type":"Audio","Index":10,"Language":"ita"},
        {"Type":"Subtitle","Index":42,"Language":"eng"}]}
        """#)
        let configured = SeriesTrackCarry(targetID: "two", recent: { recent }, configuration: {
            UserConfiguration(fields: ["RememberAudioSelections": .bool(true), "RememberSubtitleSelections": .string("false"),
                                       "SubtitleMode": .string("Always"), "SubtitleLanguagePreference": .string("en")])
        })
        let selection = try await configured.resolve(target: target, audio: 77, subtitle: 42)
        XCTAssertEqual(selection?.audioIndex, 10)
        XCTAssertNil(selection?.subtitleIndex)
        let unavailable = SeriesTrackCarry(targetID: "two", recent: { recent }, configuration: { throw ClientError.invalidResponse })
        let fallback = try await unavailable.resolve(target: target, audio: 77, subtitle: 42)
        XCTAssertEqual(fallback?.audioIndex, 10)
        XCTAssertEqual(fallback?.subtitleIndex, -1)
        let racing = SeriesTrackCarry(targetID: "two", recent: { [] }, configuration: { UserConfiguration() })
        let handoff = try await racing.resolve(target: target, audio: 77, subtitle: 42, previous: recent.first?.mediaSources.first)
        XCTAssertEqual(handoff?.audioIndex, 10)
        XCTAssertEqual(handoff?.subtitleIndex, -1)
        let timeout = SeriesTrackCarry(targetID: "two", recent: {
            try await Task.sleep(for: .seconds(30))
            return recent
        }, configuration: { UserConfiguration() })
        let noChange = try await timeout.resolve(target: target, audio: 77, subtitle: 42, waitMs: 10)
        XCTAssertNil(noChange)
    }
}
