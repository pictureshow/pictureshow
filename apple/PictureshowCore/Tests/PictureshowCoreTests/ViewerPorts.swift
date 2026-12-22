// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

enum ViewerPorts {
    static func run(_ suite: String, _ op: String, _ vector: [String: Any], _ document: [String: Any]) throws -> Any {
        let input = try XCTUnwrap(vector["input"] as? [String: Any])
        func read<T: Decodable>(_ key: String) throws -> T {
            let value = try XCTUnwrap(input[key])
            return try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: value, options: .fragmentsAllowed))
        }
        switch op {
        case "track-carry":
            let choice = try TrackCarry.choose(sources: read("sources"), target: read("target"),
                targetAudio: read("targetAudio"), targetSubtitle: read("targetSubtitle"),
                rememberAudio: read("rememberAudio"), rememberSubtitles: read("rememberSubtitles"),
                subtitleRules: input["subtitleRules"] == nil ? nil : read("subtitleRules"))
            return ["audio": choice.audioIndex as Any? ?? NSNull(), "subtitle": choice.subtitleIndex as Any? ?? NSNull(),
                    "subtitleComputed": choice.subtitleComputed] as [String: Any]
        case "track-carry-source":
            return try TrackCarry.sources(recent: read("recent"), targetID: read("targetId")).map(\.id)
        case "audio-track-index":
            return try TrackSelection.audioIndex(streams: read("streams"), selected: read("selected"), serverDefault: read("serverDefault"))
        case "default-stream":
            return try PlaybackSelection.defaultStream(streams: read("streams"), type: read("type"),
                serverIndex: read("serverIndex"), preferredLanguage: read("preferredLanguage"))
        case "track-menu-rows":
            return try PlaybackTrackLabels.menuRows(type: read("type"), streams: read("streams"),
                preferredLanguages: input["preferredLanguages"] as? [String] ?? []).map { ["index": $0.index, "label": $0.label] as [String: Any] }
        case "language-preference-option":
            return try PlaybackSelection.languagePreferenceOption(saved: read("saved"), options: read("options"))
        default: throw NSError(domain: "Unknown viewer operation \(op)", code: 1)
        }
    }
}
