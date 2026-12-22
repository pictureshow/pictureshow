// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
@testable import PictureshowCore

enum PlaybackPorts {
    typealias Object = [String: Any]
    static func json<T: Encodable>(_ value: T) throws -> Any {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(value))
    }
    static func nullable(_ value: Any?) -> Any { value ?? NSNull() }
    static func run(_ suite: String, _ op: String, _ vector: Object, _ document: Object) throws -> Any {
        let input = try playRequired(vector["input"] as? Object)
        func int(_ key: String) -> Int { input[key] as! Int }
        func flag(_ key: String) -> Bool { input[key] as! Bool }
        func text(_ key: String) -> String { input[key] as! String }
        func network() throws -> PlaybackNetwork { try playRequired(PlaybackNetwork(rawValue: text("network"))) }
        let tuning = PlaybackTuning(input["tuning"] as? Object ?? [:])
        let quality = PlaybackQuality(overrideMbps: input["overrideMbps"] as? Int, estimatedBandwidth: input["estimatedBandwidth"] as? Int)
        switch suite {
        case "playback-settings", "playback-start":
            switch op {
            case "start-position": return PlaybackTuning(input).startPosition(ms: int("positionMs"), savedResume: text("origin") == "SavedResume")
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
                let source = input["source"] as! Object
                let video = (source["MediaStreams"] as? [Object])?.first { $0["Type"] as? String == "Video" }
                return nullable(PlaybackQuality.streamBitrate(method: text("method"), url: text("url"), total: source["Bitrate"] as? Int, video: video?["BitRate"] as? Int))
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
