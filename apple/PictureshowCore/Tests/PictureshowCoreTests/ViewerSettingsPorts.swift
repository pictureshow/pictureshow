// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

extension SharedPorts {
    static let viewerSettingsPorts = SharedPorts(run: ViewerSettingsPorts.run, rows: """
        viewer-settings.controls-timeout.automatic|viewer-settings/controls-timeout
        viewer-settings.controls-timeout.chosen|viewer-settings/controls-timeout
        viewer-settings.convert.4k|viewer-settings/conversion
        viewer-settings.discovered-server.a-blank-name-is-its-address|viewer-settings/discovered-server-label
        viewer-settings.discovered-server.a-container-id-is-its-address|viewer-settings/discovered-server-label
        viewer-settings.discovered-server.a-word-of-hex-letters-stays-a-name|viewer-settings/discovered-server-label
        viewer-settings.discovered-server.an-ip-address-drops-the-port|viewer-settings/discovered-server-label
        viewer-settings.discovered-server.named-keeps-its-address|viewer-settings/discovered-server-label
        viewer-settings.discovered-server.two-unnamed-at-one-host-keep-their-ports|viewer-settings/discovered-server-label
        viewer-settings.convert.4k-and-av1|viewer-settings/conversion
        viewer-settings.convert.as-before|viewer-settings/conversion
        viewer-settings.convert.av1|viewer-settings/conversion
        viewer-settings.convert.every-video|viewer-settings/conversion
        viewer-settings.convert.every-video-leaves-a-sound-repair|viewer-settings/conversion
        viewer-settings.convert.every-video-leaves-music|viewer-settings/conversion
        viewer-settings.convert.h264|viewer-settings/conversion
        viewer-settings.convert.repack-first|viewer-settings/conversion
        viewer-settings.downloads-limit.128-gb-phone|viewer-settings/downloads-starting-limit
        viewer-settings.downloads-limit.64-gb-phone|viewer-settings/downloads-starting-limit
        viewer-settings.downloads-limit.large-tablet-stops-at-50|viewer-settings/downloads-starting-limit
        viewer-settings.downloads-limit.little-storage|viewer-settings/downloads-starting-limit
        viewer-settings.downloads-limit.unknown-storage|viewer-settings/downloads-starting-limit
        viewer-settings.filter.4k-films|viewer-settings/library-filter-query
        viewer-settings.filter.4k-shows|viewer-settings/library-filter-query
        viewer-settings.filter.ended-shows|viewer-settings/library-filter-query
        viewer-settings.filter.hd-shows|viewer-settings/library-filter-query
        viewer-settings.filter.in-progress|viewer-settings/library-filter-query
        viewer-settings.filter.language-under-every-code|viewer-settings/library-filter-query
        viewer-settings.filter.languages-once-each|viewer-settings/filter-languages
        viewer-settings.filter.subtitles-extras-trailer-tag|viewer-settings/library-filter-query
        viewer-settings.filter.watch-states-exclude-each-other|viewer-settings/watch-state
        viewer-settings.filter.watched|viewer-settings/library-filter-query
        viewer-settings.groups.phone-and-tablet|viewer-settings/settings-groups
        viewer-settings.groups.tv-or-no-downloads|viewer-settings/settings-groups
        viewer-settings.held-step.default-unchanged|viewer-settings/held-step
        viewer-settings.held-step.held-5|viewer-settings/held-step
        viewer-settings.held-step.held-60-never-less|viewer-settings/held-step
        viewer-settings.held-step.held-long-45|viewer-settings/held-step
        viewer-settings.held-step.press-5|viewer-settings/held-step
        viewer-settings.held-step.press-60|viewer-settings/held-step
        viewer-settings.held-step.short-clip-30|viewer-settings/held-step
        viewer-settings.next-up.as-before|viewer-settings/next-up-query
        viewer-settings.next-up.bad-days|viewer-settings/next-up-query
        viewer-settings.next-up.one-month|viewer-settings/next-up-query
        viewer-settings.next-up.rewatches|viewer-settings/next-up-query
        viewer-settings.player.bad-values-fall-back-one-by-one|viewer-settings/player-choices
        viewer-settings.player.nothing-saved|viewer-settings/player-choices
        viewer-settings.player.saved|viewer-settings/player-choices
        viewer-settings.search-types.a-type-gone-shows-everything|viewer-settings/search-types
        viewer-settings.search-types.every-kind|viewer-settings/search-types
        viewer-settings.search-types.playlists-are-their-own-type|viewer-settings/search-types
        viewer-settings.search-types.one-kind-needs-no-choice|viewer-settings/search-types
        viewer-settings.server-choices.found-servers-stand-in-the-order-they-answered|viewer-settings/server-choices
        viewer-settings.server-choices.nothing-found-starts-on-type-an-address|viewer-settings/server-choices
        viewer-settings.server-choices.servers-used-before-come-first-and-the-last-one-is-to-hand|viewer-settings/server-choices
        viewer-settings.server-choices.without-a-last-server-the-first-one-used|viewer-settings/server-choices
        viewer-settings.server-choices.a-found-server-with-a-known-id-keeps-the-address-used-before|viewer-settings/server-choices
        viewer-settings.server-choices.one-server-answering-twice-stands-once|viewer-settings/server-choices
        """)
    static let playChoicePorts = SharedPorts(run: { _, operation, vector, _ in
        try PlayChoiceVectorTests.execute(operation, XCTUnwrap(vector["input"] as? [String: Any]))
    }, rows: """
        play-choice.choosable.same-id-twice|play-choice/choosable
        play-choice.choosable.version-without-an-id|play-choice/choosable
        play-choice.handed.nothing-picked|play-choice/handed
        play-choice.line.commentary|play-choice/line
        play-choice.line.no-subtitles-to-turn-off|play-choice/line
        play-choice.line.picked|play-choice/line
        play-choice.line.same-size-uses-names|play-choice/line
        play-choice.line.usual|play-choice/line
        play-choice.offered.one-of-everything|play-choice/offered
        play-choice.offered.subtitles|play-choice/offered
        play-choice.offered.two-versions|play-choice/offered
        play-choice.pick.audio-only|play-choice/pick
        play-choice.pick.off-is-a-pick|play-choice/pick
        play-choice.pick.second-row-adds-to-the-first|play-choice/pick
        play-choice.pick.subtitles-only|play-choice/pick
        play-choice.pick.version-keeps-the-picked-language|play-choice/pick
        play-choice.pick.version-only|play-choice/pick
        play-choice.position.version-has-its-own|play-choice/position
        play-choice.position.version-just-finished|play-choice/position
        play-choice.position.version-never-played|play-choice/position
        play-choice.resolve.never-guesses-between-twins|play-choice/resolve
        play-choice.resolve.renumbered|play-choice/resolve
        play-choice.resolve.track-gone|play-choice/resolve
        play-choice.resolve.unchanged|play-choice/resolve
        play-choice.resolve.version-gone|play-choice/resolve
        play-choice.saved.before-picks-were-marked|play-choice/saved
        play-choice.start.both-read|play-choice/start
        play-choice.start.title-unread-keeps-the-page|play-choice/start
        play-choice.start.version-unread-keeps-the-page|play-choice/start
        play-choice.version.language-follows|play-choice/on-version
        play-choice.version.language-missing|play-choice/on-version
        play-choice.version.off-stays-off|play-choice/on-version
        """)
}

/// SET-25 and after: the settings every platform shares.
enum ViewerSettingsPorts {
    static func run(_ suite: String, _ op: String, _ vector: [String: Any], _ document: [String: Any]) throws -> Any {
        let input = try XCTUnwrap(vector["input"] as? [String: Any])
        func read<T: Decodable>(_ key: String) throws -> T {
            try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(input[key]), options: .fragmentsAllowed))
        }
        func filters(_ value: LibraryFilters) throws -> Any { try JSONSerialization.jsonObject(with: JSONEncoder().encode(value)) }
        switch op {
        case "player-choices":
            let choices = try PlayerChoices(raw: read("raw"))
            return ["skipBackSeconds": choices.skipBackSeconds, "skipForwardSeconds": choices.skipForwardSeconds,
                    "controlsSeconds": choices.controlsSeconds as Any? ?? NSNull(), "arrows": choices.arrows, "defaultSpeed": choices.defaultSpeed] as [String: Any]
        case "held-step": return try SeekSteps.heldStepMs(heldMs: read("heldMs"), durationMs: read("durationMs"), baseMs: read("baseMs"))
        case "controls-timeout": return try PlayerChoices.controlsTimeoutMs(seconds: read("controlsSeconds"), automaticMs: read("automaticMs"))
        case "settings-groups": return try SettingsGroup.shown(downloads: read("downloads")).map(\.title)
        case "next-up-query":
            let now = try XCTUnwrap(ISO8601DateFormatter().date(from: read("now")))
            return try NextUpRule(days: read("days"), rewatches: read("rewatches")).parameters(now: now)
        case "library-filter-query":
            let asked: LibraryFilters = try read("filters")
            return try Dictionary(uniqueKeysWithValues: asked.query(shows: read("shows")).map { ($0.name, $0.value ?? "") })
        case "watch-state":
            let before: LibraryFilters = try read("filters"), on: Bool = try read("on")
            return try filters(before.with(on ? XCTUnwrap(LibraryFilters.WatchState(rawValue: read("key"))) : nil))
        case "filter-languages":
            return try LanguageFacet.languages(read("facets")) { _ in nil }.map { ["name": $0.name, "codes": $0.codes] as [String: Any] }
        case "search-types":
            let titles: [String] = try read("titles")
            let kinds = try titles.map { title in try XCTUnwrap(SearchKind.allCases.first { $0.title == title || (["Shows", "TV Shows"].contains(title) && $0 == .shows) }) }
            let chosen = try XCTUnwrap(SearchType(rawValue: read("chosen")))
            let left = chosen.narrowed(kinds)
            return ["types": SearchType.among(kinds).map(\.rawValue), "rows": zip(titles, kinds).filter { left.contains($1) }.map(\.0)] as [String: Any]
        case "downloads-starting-limit": return try offlineStartingCap(storageBytes: read("storageBytes")) as Any? ?? NSNull()
        case "conversion": return try conversion(input)
        case "discovered-server-label":
            let server: FoundServer = try read("server"), all: [FoundServer] = try read("all")
            return server.label(among: all)
        case "server-choices":
            let remembered: [Server] = try read("remembered")
            let lastIndex: Int? = try read("last")
            let last = lastIndex.flatMap { remembered.indices.contains($0) ? remembered[$0] : nil }
            let choices = try ServerFinder.choices(remembered: remembered, last: last, discovered: read("discovered"))
            return ["order": choices.used.map(\.url.absoluteString) + choices.found.map(\.address), "start": choices.start] as [String: Any]
        default: throw NSError(domain: "Unknown viewer setting \(op)", code: 1)
        }
    }

    /// A 4K screen that decodes H.264, HEVC and AV1 itself, asked for a video the way the choices say.
    private static func conversion(_ input: [String: Any]) throws -> Any {
        let choices = try ConversionChoices(videos: XCTUnwrap(ConversionChoices.Videos(rawValue: input["convert"] as! String)), playOriginals: input["playOriginals"] as! Bool,
                                            format: XCTUnwrap(ConversionChoices.Format(rawValue: input["convertedFormat"] as! String)))
        let decoders = [("H264", "High"), ("HEVC", "Main"), ("AV1", "Main")].map { codec, profile -> [String: Any] in
            ["codec": codec, "profiles": [profile], "maxLevel": ["major": 5, "minor": 1], "maxWidth": 3840, "maxHeight": 2160, "maxFrameRate": 60]
        }
        let device = try JSONDecoder().decode(DeviceCapabilities.self, from: JSONSerialization.data(withJSONObject: [
            "name": "TV", "videoDecoders": decoders, "display": ["maxWidth": 3840, "maxHeight": 2160, "maxRefreshRate": 60],
            "audioDecoders": [["codec": "AAC", "maxChannels": 2]], "audioOutput": ["pcmChannels": 2]] as [String: Any]))
        let profile = ReferenceDeviceProfile.build(device, conversion: choices)
        func width(_ entry: [String: Any]) -> Int? {
            (entry["Conditions"] as? [[String: Any]])?.first { $0["Property"] as? String == "Width" }.flatMap { ($0["Value"] as? String).flatMap(Int.init) }
        }
        let codecs = try XCTUnwrap(profile["CodecProfiles"] as? [[String: Any]])
        let widest = codecs.filter { $0["Type"] as? String == "Video" && $0["Codec"] == nil }.compactMap(width).min() ?? 3840
        let converted = try XCTUnwrap((profile["TranscodingProfiles"] as? [[String: Any]])?.first)
        XCTAssertEqual(width(converted), widest)
        let direct = try XCTUnwrap(profile["DirectPlayProfiles"] as? [[String: Any]])
        let switches = choices.allows(audio: input["audio"] as! Bool, requireVideoStreamCopy: input["requireVideoStreamCopy"] as! Bool)
        return ["directPlay": switches.directPlay, "directStream": switches.directStream, "copyVideo": switches.copyVideo,
                "playsAv1": direct.contains { ($0["VideoCodec"] as? String ?? "").split(separator: ",").contains("av1") },
                "widest": widest, "firstConverted": (converted["VideoCodec"] as! String).split(separator: ",").first.map(String.init) ?? ""] as [String: Any]
    }
}
