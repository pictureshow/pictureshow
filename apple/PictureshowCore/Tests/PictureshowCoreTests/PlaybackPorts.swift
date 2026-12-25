// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import CoreGraphics
@testable import PictureshowCore

enum PlaybackPorts {
    typealias Object = [String: Any]
    static func json<T: Encodable>(_ value: T) throws -> Any {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(value))
    }
    static func nullable(_ value: Any?) -> Any { value ?? NSNull() }
    static func decode<T: Decodable>(_ type: T.Type, _ value: Any?) throws -> T {
        try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: playRequired(value)))
    }
    static func run(_ suite: String, _ op: String, _ vector: Object, _ document: Object) throws -> Any {
        let input = try playRequired(vector["input"] as? Object)
        func int(_ key: String) -> Int { input[key] as! Int }
        func flag(_ key: String) -> Bool { input[key] as! Bool }
        func text(_ key: String) -> String { input[key] as! String }
        func network() throws -> PlaybackNetwork { try playRequired(PlaybackNetwork(rawValue: text("network"))) }
        let tuning = PlaybackTuning(input["tuning"] as? Object ?? [:])
        let quality = PlaybackQuality(overrideMbps: input["overrideMbps"] as? Int, estimatedBandwidth: input["estimatedBandwidth"] as? Int)
        switch suite {
        case "whole-picture":
            let parts = (input["parts"] as? [[Any]] ?? []).map { String(repeating: $0[0] as! String, count: $0[1] as! Int) }
            let hex = Array((input["hex"] as? String ?? parts.joined()).utf8)
            return ["whole": PictureData.whole(Data(stride(from: 0, to: hex.count, by: 2).compactMap { UInt8(String(decoding: hex[$0..<$0 + 2], as: UTF8.self), radix: 16) }))]
        case "playback-settings", "playback-start":
            switch op {
            case "start-position": return PlaybackTuning(input).startPosition(ms: int("positionMs"), savedResume: text("origin") == "SavedResume")
            case "stop-failed": return PlaybackStops.failed(started: flag("started"), failed: flag("failed"), live: flag("live"), runtimeTicks: (input["runtimeTicks"] as? NSNumber)?.int64Value)
            case "stop-report": return PlaybackStops.reports(started: flag("started"), failed: flag("failed"), live: flag("live"))
            case "played":
                let looks = input["clock"] as? [[String: Any]] ?? []
                return looks.reduce(PlayedClock()) { clock, look in
                    clock.next(positionMs: (look["positionMs"] as? NSNumber)?.int64Value ?? 0, playing: look["playing"] as? Bool ?? false)
                }.played
            case "ended-early":
                return PlaybackStops.endedEarly(played: flag("played"), requestedTicks: (input["requestedTicks"] as! NSNumber).int64Value, runtimeTicks: (input["runtimeTicks"] as? NSNumber)?.int64Value)
            case "broke-off":
                return PlaybackStops.brokeOff(cut: flag("cut"), playedToTicks: (input["playedToTicks"] as! NSNumber).int64Value, runtimeTicks: (input["runtimeTicks"] as? NSNumber)?.int64Value)
            case "reconnect-wait": return nullable(PlaybackReconnect.waitMs(tries: int("tries"), played: flag("played"), live: flag("live")))
            case "look-wait":
                return nullable(PlaybackReconnect.lookMs(looks: int("looks"), forMs: (input["forMs"] as! NSNumber).int64Value, network: flag("network")))
            case "server-reach":
                return ServerReach.classify(connected: flag("connected"), status: input["status"] as? Int, network: flag("network")).rawValue
            case "reach-text":
                let reach = try playRequired(ServerReach(rawValue: text("reach")))
                return nullable(reach.playbackText(failed: flag("failed"), played: flag("played"), watching: flag("watching"),
                                                   device: text("device"), serverName: input["serverName"] as? String))
            case "start-tries":
                var tries = StartTries()
                let next = try playRequired(input["tries"] as? [Object]).map { tries.next(StartTries.Stream(rawValue: $0["stream"] as! String)!, StartTries.End(rawValue: $0["end"] as! String)!, sent: $0["sent"] as! Bool).rawValue }
                return ["next": next, "stuckMs": tries.stuckSeconds * 1000] as Object
            case "start-wait":
                let needed = (input["neededKbps"] as? NSNumber).map { $0.int64Value * 1_000 }
                let stuck = (input["stuckMs"] as? NSNumber).map { $0.intValue / 1_000 }
                var patience = stuck.map { StartPatience(neededBitsPerSecond: needed, stuckSeconds: $0) } ?? StartPatience(neededBitsPerSecond: needed)
                var next = StartPatience.Next.wait
                var after = 0
                for part in try playRequired(input["seconds"] as? [Object]) {
                    let times = part["times"] as! Int
                    let answered = part["answered"] as! Bool
                    let opened = part["opened"] as! Bool
                    let taking = part["taking"] as! Bool
                    let bytes = (part["kbps"] as? NSNumber).map { $0.int64Value * 125 }
                    for _ in 0..<times where next == .wait {
                        after += 1
                        next = patience.second(answered: answered, opened: opened, taking: taking, bytes: bytes)
                    }
                }
                return ["next": next.rawValue, "after": after] as Object
            case "unanswered": return PlaybackReconnect.unanswered(network: flag("network"), status: input["status"] as? Int)
            case "press-start": return PlaybackTuning.pressStart(fromStart: text("action") == "from-start", cardTicks: int("cardTicks"), freshTicks: input["freshTicks"] as? Int)
            case "press-resumes": return PlaybackTuning.pressResumes(playsAgain: flag("playsAgain"), played: flag("played"), cardTicks: int("cardTicks"))
            case "quality-cap": return try tuning.bitrate(homeMbps: input["homeMbps"] as? Int, network: network(), estimate: quality.estimatedBandwidth, overrideMbps: quality.overrideMbps)
            case "network-classification": return PlaybackNetwork.classify(metered: flag("metered"), localEndpoint: flag("localEndpoint")).rawValue
            case "quality-reduction": return PlaybackNetwork.shouldReduce(currentCap: int("currentCap"), proposedCap: int("proposedCap"), sampleCount: int("sampleCount"), sampleBytes: int("sampleBytes"), elapsedMs: int("elapsedSinceAdjustmentMs"))
            case "quality-falling-behind": return PlaybackNetwork.fallingBehind(aheadMs: int("bufferedAheadMs"), gainMs: int("bufferedGainMs"), elapsedMs: int("elapsedMs"), speed: (input["speed"] as! NSNumber).floatValue)
            case "quality-shortage-sustained": return PlaybackNetwork.sustained(shortageMs: int("shortageMs"))
            case "quality-shortage-start": return PlaybackNetwork.shortageStart(previousSample: int("previousSampleMs"), previousAhead: int("previousBufferedAheadMs"), now: int("nowMs"))
            case "resume-position": return tuning.startPosition(ms: int("savedPositionMs"), savedResume: true)
            case "early-next": return tuning.earlyNext(hasPostCreditsScene: flag("hasPostCreditsScene"))
            case "automatic-next": return tuning.automaticNext(ended: flag("ended"))
            case "subtitle-policy": return ["textMethods": tuning.subtitleMethods(image: false, embedded: true, external: true),
                                            "imageMethods": tuning.subtitleMethods(image: true, embedded: true, external: false)]
            case "audio-output":
                return try json(tuning.audioOutput(enabled: true, supported: Set(PlaybackLabels.formats), pcmChannels: 8, decoderChannels: 8))
            case "hdr-profile":
                let detected: Set<String> = text("fixture") == "projector" ? ["HDR10", "HLG"] : ["HDR10", "HLG", "HDR10_PLUS", "DOLBY_VISION"]
                let effective = tuning.hdrFormats(detected: detected)
                return ["hdr10": effective.contains("HDR10"), "dolbyVision": effective.contains("DOLBY_VISION"),
                        "hdr10Plus": effective.contains("HDR10_PLUS"), "detectedDolbyVision": detected.contains("DOLBY_VISION")]
            case "subtitle-style": return try json(PlaybackSubtitleStyle(input["style"] as! Object))
            case "tuning-json": return try json(PlaybackTuning(raw: text("raw")))
            case "style-json": return try json(PlaybackSubtitleStyle(raw: text("raw")))
            case "information-reason": return PlaybackInformation.reason(text("reason"), tuning: tuning, activeBitrate: input["activeBitrate"] as? Int)
            case "unique-local-address": return PlaybackNetwork.uniqueLocalAddress((input["addressBytes"] as! [Int]).map { UInt8(truncatingIfNeeded: $0) })
            case "active-read-bandwidth":
                var meter = ActiveReadBandwidth()
                let samples = (input["reads"] as! [Object]).compactMap { read -> ActiveReadBandwidth.Sample? in
                    if read["reset"] as? Bool == true { meter.reset() }
                    return meter.record(bytes: read["bytes"] as! Int, nanos: (read["endedNanos"] as! Int) - (read["beganNanos"] as! Int),
                                        network: flag("network"), fullSpeed: flag("fullSpeed"))
                }
                return try json(samples)
            default: break
            }
        case "player-quality":
            switch op {
            case "choices": return PlaybackQuality.choices.map(PlaybackQuality.choiceLabel)
            case "label": return PlaybackQuality.choiceLabel(quality.overrideMbps)
            case "context": return try network().automaticContext(configuredBitrate: int("configuredBitrate"))
            case "notice": return nullable(quality.notice(active: int("activeBitrate"), configured: int("configuredBitrate"), stream: input["streamBitrate"] as? Int))
            case "choose":
                var selection = quality
                try selection.choose(input["chooseMbps"] as? Int)
                return ["overrideMbps": nullable(selection.overrideMbps), "estimatedBandwidth": nullable(selection.estimatedBandwidth)]
            default: break
            }
        case "quality-auto-floor":
            if op == "stream-bitrate" {
                let source = try decode(MediaSource.self, input["source"])
                return nullable(PlaybackQuality.streamBitrate(method: text("method"), url: text("url"), source: source))
            }
            if op == "measured-bitrate" { return nullable(PlaybackNetwork.measuredBitrate(bytes: int("bytes"), mediaMs: int("mediaMs"))) }
            if op == "network-keeps-stream" {
                return PlaybackNetwork.keepsStream(original: flag("original"), streamBitrate: input["streamBitrate"] as? Int, cap: int("cap"))
            }
            let decision = PlaybackQuality.adjustment(ceiling: int("ceiling"), estimate: int("estimate"), stream: input["streamBitrate"] as? Int)
            return ["cap": decision.cap, "reroute": decision.reroute, "notice": nullable(decision.notice)] as Object
        case "settings-presentation":
            switch op {
            case "subtitle-label": return PlaybackLabels.subtitle(text("value"))
            case "credits-label": return PlaybackLabels.credits(text("value"))
            case "channel-label": return PlaybackLabels.channels(input["value"] as? Int)
            case "passthrough-label": return PlaybackLabels.passthrough(text("value"))
            case "capability-label": return PlaybackLabels.capability(text("value"))
            case "capability-consequence": return PlaybackLabels.capabilityConsequence(text("value"), hdr: flag("hdr"))
            case "passthrough-configurable": return PlaybackLabels.canConfigure(enabled: flag("passthrough"), downmix: flag("downmix"), supported: flag("supported"))
            case "passthrough-summary": return PlaybackLabels.passthroughSummary(enabled: flag("enabled"), supported: Set(input["supported"] as! [String]), checking: flag("checking"), downmix: flag("downmix"))
            case "burn-consequence": return PlaybackLabels.burnConsequence(text("value"))
            default: break
            }
        case "seek-previews":
            typealias P = SeekPreviewPolicy
            func mode(_ key: String) throws -> P.Mode { try playRequired(P.Mode(rawValue: text(key))) }
            func snapshot(_ key: String) throws -> P.Snapshot? {
                guard let value = input[key] as? Object else { return nil }
                return try decode(P.Snapshot.self, value)
            }
            switch op {
            case "library-kind": return P.isVideoLibrary(input["collectionType"] as? String)
            case "mode":
                let options = try decode(P.Options.self, input["options"])
                return try options.mode(libraries: decode([P.Library].self, input["libraries"])).rawValue
            case "options-for":
                let options = try decode(P.Options.self, input["options"])
                let result = try options.options(for: mode("target"), current: mode("currentMode"))
                return ["keyframeOnly": nullable(result.keyframeOnly), "intervalMs": result.intervalMs, "grid": try json(result.grid)] as Object
            case "eligible": return try decode(P.Item.self, input["item"]).eligible(intervalMs: int("intervalMs"))
            case "progress":
                return try json(P.progress(items: decode([P.Item].self, input["items"]), options: decode(P.Options.self, input["options"]), mode: mode("mode")))
            case "percent": return nullable(P.percent(done: int("done"), total: int("total")))
            case "days-left":
                let now = try decode(P.Snapshot.self, input["now"])
                return try nullable(now.daysLeft(earlier: snapshot("earlier"), remaining: int("remaining")))
            case "kept-snapshot":
                let now = try decode(P.Snapshot.self, input["now"])
                let previous = (input["storedMode"] as? String).flatMap(P.Mode.init(rawValue:))
                return try json(now.kept(stored: snapshot("stored"), storedMode: previous, mode: mode("mode")))
            default: break
            }
        case "player-overlay-layout":
            func rect(_ sides: [Int]) -> CGRect {
                CGRect(x: sides[0], y: sides[1], width: sides[2] - sides[0], height: sides[3] - sides[1])
            }
            let point = PlayerTransport.placement(
                viewport: CGSize(width: int("width"), height: int("height")), panelHeight: CGFloat(int("panelHeight")),
                video: rect(input["video"] as! [Int]), blockers: (input["blockers"] as! [[Int]]).map(rect),
                transport: CGSize(width: int("transportWidth"), height: int("transportHeight")),
                safeArea: (input["safeArea"] as? [Int]).map(rect), clearance: CGFloat(input["clearance"] as? Double ?? 0))
            return ["x": point.x, "y": point.y]
        case "frame-rate-match":
            let current = try decode(PlaybackDisplayMode.self, input["current"])
            let supported = try decode([PlaybackDisplayMode].self, input["supported"])
            return nullable(current.matching(frameRate: (input["receivedFrameRate"] as! NSNumber).floatValue, supported: supported)?.id)
        case "playback-engine":
            if op == "first-frame" {
                let action = PlaybackEnginePolicy.firstFrame(loaded: flag("loaded"), firstFrame: flag("firstFrame"),
                    dataReadyForMs: input["dataReadyForMs"] as? Int, loadedForMs: int("loadedForMs"), passthrough: flag("passthrough"))
                return ["action": action.rawValue]
            }
            let policy = PlaybackEnginePolicy(preferMpv: text("choice") == "Mpv", available: flag("mpvAvailable"),
                live: flag("live"), offline: flag("offline"), syncPlay: flag("syncPlay"), audio: flag("audio"), failed: input["mpvFailed"] as? Bool ?? false)
            let result = policy.choose(method: text("platformMethod"), reasons: input["platformReasons"] as! [String], mpvMethod: input["mpvMethod"] as? String)
            return ["engine": result.engine == .platform ? "Media3" : "Mpv", "askedMpv": result.askedMpv] as Object
        case "player-finish":
            switch op {
            case "sleep-timer":
                var timer = PlayerSleepTimer()
                return try (input["steps"] as! [Object]).map { step -> Object in
                    let now = step["at"] as! Int, item = step["item"] as! String
                    if let choice = step["choose"] as? String {
                        timer.choose(try playRequired(PlayerSleepTimer.Choice(rawValue: choice)), nowMs: now)
                    }
                    if step["wake"] as? Bool == true { timer.wake() }
                    let fired = timer.tick(nowMs: now, item: item, ended: step["ended"] as? Bool == true)
                    return ["fired": fired, "asleep": timer.asleep, "caption": nullable(timer.caption(nowMs: now)),
                            "allowsAutomaticNext": timer.allowsAutomaticNext(item: item)]
                }
            case "dialogue-boost-availability":
                return (input["cases"] as! [Object]).map {
                    DialogueCompressor.availability(encodedAudio: $0["encodedAudio"] as! Bool, engineSupports: $0["engineSupports"] as! Bool)
                }
            case "dialogue-boost-compressor":
                func curve(_ compressor: DialogueCompressor) -> Object {
                    let gains = (input["levelsDb"] as! [NSNumber]).map { (compressor.gainDb($0.doubleValue) * 100).rounded() / 100 }
                    return ["gainDb": gains, "makeupDb": compressor.makeupDb]
                }
                return ["Dialogue": curve(.dialogue), "Night": curve(.night), "ceilingDbtp": DialogueCompressor.ceilingDbtp] as Object
            default: break
            }
        case "playback-info-reasons":
            let source = try decode(MediaSource.self, input["source"])
            let received = input["received"] as! Object
            let codes = input["reasons"] as! [String]
            let reasons = codes.isEmpty ? [] : PlaybackInformation.detailedReasons(source: source, method: text("method"), reasons: codes)
            return reasons + PlaybackInformation.observations(source: source, method: text("method"), reasons: codes,
                receivedWidth: received["width"] as? Int, receivedHeight: received["height"] as? Int,
                receivedCodec: received["codec"] as? String, receiverAudio: flag("receiverAudio"))
        case "playback-information":
            let source = try decode(MediaSource.self, input["source"] ?? Object())
            let result = PlaybackInformation.explanation(method: text("method"), url: text("url"), source: source,
                reasons: input["reasons"] as! [String], subtitleIndex: input["subtitleIndex"] as? Int ?? -1,
                device: text("device"), qualityMbps: input["qualityMbps"] as? Int, videoFormat: input["videoFormat"] as? String)
            let lines = [result.kind, "method: " + result.method, result.heading.map { "heading: " + $0 }, result.summary].compactMap { $0 }
            return (lines + result.remedies).joined(separator: "\n")
        case "playback-formats":
            switch op {
            case "range": return PlaybackFormatInformation.range(input["range"] as? String, profile: input["profile"] as? Int)
            case "profile": return PlaybackFormatInformation.profile(input["profile"] as? String)
            case "display": return PlaybackFormatInformation.display(receivedTransfer: input["transfer"] as? String, output: text("output"))
            case "decoder": return PlaybackFormatInformation.decoder(input["hwdec"] as? String)
            default: break
            }
        case "playback-settings-layout":
            let surface = try playRequired((input["surfaces"] as? [String])?.first)
            let page = PlaybackSettingsPage(television: surface == "tv")
            let caption = PlaybackSettingsPage.segmentCaption
            let rows = page.rows
            var result: Object = ["segmentCaption": caption, "segmentCaptionCount": page.sections.filter { $0.caption == caption }.count]
            if op == "main-settings-contextual-copy" {
                for row in input["rows"] as! [Object] {
                    let actual = try playRequired(rows.first { $0.id == row["tag"] as? String })
                    guard actual.title == row["title"] as? String, actual.panelTitle == row["panelTitle"] as? String,
                          actual.supporting == row["supporting"] as? String else { throw CocoaError(.coderInvalidValue) }
                }
                result["shortcutMetaCopyCount"] = rows.filter { $0.supporting?.contains("Shortcut to") == true }.count
            } else {
                let removed = input["removedTags"] as! [String]
                guard page.sections.map(\.title) == input["groups"] as! [String],
                      rows.allSatisfy({ !removed.contains($0.id) }) else { throw CocoaError(.coderInvalidValue) }
                for summary in input["summaries"] as! [Object] {
                    let actual = try playRequired(rows.first { $0.id == summary["tag"] as? String })
                    guard actual.supporting?.contains(summary["contains"] as! String) == true else { throw CocoaError(.coderInvalidValue) }
                }
                result["alsoInCopyCount"] = rows.filter { $0.supporting?.contains("Also in") == true }.count
                result["thisTvGroup"] = page.section(containing: "settings:this-tv")?.title
            }
            return result
        case "hdr10-base":
            switch op {
            case "ask":
                let s = try playRequired(input["stream"] as? Object)
                let stream = MediaStream(type: "Video", codec: s["codec"] as? String, videoRangeType: s["videoRangeType"] as? String,
                                         colorTransfer: s["colorTransfer"] as? String, width: s["width"] as? Int, height: s["height"] as? Int,
                                         bitDepth: s["bitDepth"] as? Int, dvProfile: s["dvProfile"] as? Int,
                                         dvBlSignalCompatibilityId: s["dvBlSignalCompatibilityId"] as? Int)
                let d = try playRequired(input["decoder"] as? Object)
                let decoder = VideoDecoder(codec: "HEVC", profiles: ["Main", "Main 10"], maxLevel: CodecLevel(major: 5, minor: 1),
                                           maxWidth: d["maxWidth"] as! Int, maxHeight: d["maxHeight"] as! Int, maxFrameRate: 60,
                                           maxBitDepth: d["maxBitDepth"] as? Int, hdrFormats: d["hdrFormats"] as? [String],
                                           hardware: d["hardware"] as? Bool)
                let display = DisplayCapabilities(maxWidth: 3840, maxHeight: 2160, maxRefreshRate: 60, hdrFormats: input["display"] as? [String])
                let capabilities = DeviceCapabilities(name: "Projector", videoDecoders: [decoder], display: display,
                                                      audioDecoders: [], audioOutput: AudioOutput(pcmChannels: 2))
                return ["ask": Hdr10Base.plays(stream, on: capabilities)] as Object
            case "keep":
                let source = MediaSource(supportsDirectPlay: flag("supportsDirectPlay"), supportsDirectStream: flag("supportsDirectStream"))
                return ["keep": Hdr10Base.keep(source)] as Object
            default: break
            }
        case "subtitle-timing":
            switch op {
            case "label": return SubtitleTiming.label(int("ms"))
            case "step": return SubtitleTiming.step(int("ms"), by: int("direction"))
            case "held-step": return SubtitleTiming.heldStep(int("ms"), by: int("direction"), heldMs: int("heldMs"))
            case "can-step": return SubtitleTiming.canStep(int("ms"), by: int("direction"))
            case "normalize": return SubtitleTiming.normalize(int("ms"))
            case "section": return SubtitleTiming.section(subtitleOn: flag("subtitleOn"), burnedIn: flag("burnedIn"))
            case "help": return SubtitleTiming.help
            case "burned-in": return SubtitleTiming.burnedIn
            default: break
            }
        default: break
        }
        throw NSError(domain: "Unknown playback operation \(suite)/\(op)", code: 1)
    }
}

private func playRequired<T>(_ value: T?) throws -> T {
    guard let value else { throw CocoaError(.coderValueNotFound) }
    return value
}
