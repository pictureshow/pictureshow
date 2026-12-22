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
        case "server-label":
            return try ServerLabels.label(read("server"), all: read("all"))
        case "runtime-label":
            return try CatalogRules.runtimeLabel(read("ticks"))
        case "watching-place":
            let place = try Catalog.watchingPlace(seenFirst: read("seenFirst"), ids: read("ids"), savedID: read("savedId"),
                                                  savedIndex: read("savedIndex"), along: read("along"))
            return ["index": place.index, "fromStart": place.fromStart] as [String: Any]
        case "home-notice", "home-hero-summary", "hero-summary":
            return try HomeVectorRunner.execute(operation: op, input: input)
        case "hero-switch":
            struct Step: Decodable {
                struct Art: Decodable { let itemId, type, tag: String }
                let at: Int64
                let focus: String?
                let art: Art?
            }
            let items = try JSONDecoder().decode([String: MediaItem].self,
                from: JSONSerialization.data(withJSONObject: XCTUnwrap(document["items"])))
            let steps: [Step] = try read("steps")
            var hero = HeroSwitch()
            return ["steps": try steps.map { step -> [String: Any] in
                if let focus = step.focus {
                    hero.focus(try XCTUnwrap(items[focus]), nowMillis: step.at)
                } else if let art = step.art {
                    hero.artSettled(try XCTUnwrap(HeroImage(art.itemId, art.type, art.tag)), nowMillis: step.at)
                } else {
                    hero.tick(nowMillis: step.at)
                }
                return ["shown": hero.shown?.id as Any? ?? NSNull(), "pending": hero.pending?.id as Any? ?? NSNull(),
                        "wanted": try HomeVectorRunner.object(hero.wantedArt(nowMillis: step.at)),
                        "wake": hero.nextWakeMillis(nowMillis: step.at) as Any? ?? NSNull()]
            }]
        default: throw NSError(domain: "Unknown viewer operation \(op)", code: 1)
        }
    }
}
