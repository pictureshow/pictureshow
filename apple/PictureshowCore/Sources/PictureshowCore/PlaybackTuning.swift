// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Preserve valid preferences when one field was written by a newer client.
private struct PreferenceFields {
    let fields: [String: Any]
    func number(_ name: String) -> Int? {
        guard let value = fields[name] as? NSNumber, String(cString: value.objCType) != "c",
              let integer = Int32(exactly: value) else { return nil }
        return Int(integer)
    }
    func flag(_ name: String, _ fallback: Bool = false) -> Bool {
        guard let value = fields[name] as? NSNumber, String(cString: value.objCType) == "c" else { return fallback }
        return value.boolValue
    }
    func choice(_ name: String, _ options: [String]) -> String {
        guard let value = fields[name] as? String, options.contains(value) else { return options[0] }
        return value
    }
    func allowed(_ name: String, _ options: [Int]) -> Int? {
        number(name).flatMap { options.contains($0) ? $0 : nil }
    }
    func rate(_ name: String, _ fallback: Int) -> Int? {
        fields[name] is NSNull ? nil : (allowed(name, PlaybackQuality.rates) ?? fallback)
    }
    static func parse(_ raw: String) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any]) ?? [:]
    }
}

public struct PlaybackTuning: Encodable, Sendable {
    public let remoteBitrateMbps, meteredBitrateMbps, maxAudioChannels: Int?
    public let autoAdjustQuality, downmix, preferDolbyVision, matchFrameRate: Bool
    public let subtitleBurnIn, hdr, dolbyVision, postCredits, stillWatching, engine, dialogueBoost: String
    public let rewindSeconds, nextEpisodeCountdownSeconds: Int
    public let disabledPassthrough: [String]

    public init(raw: String) { self.init(PreferenceFields.parse(raw)) }
    public init(_ fields: [String: Any] = [:]) {
        let f = PreferenceFields(fields: fields)
        remoteBitrateMbps = f.rate("remoteBitrateMbps", 20)
        meteredBitrateMbps = f.rate("meteredBitrateMbps", 4)
        autoAdjustQuality = f.flag("autoAdjustQuality", true)
        downmix = f.flag("downmix")
        preferDolbyVision = f.flag("preferDolbyVision")
        matchFrameRate = f.flag("matchFrameRate")
        maxAudioChannels = f.allowed("maxAudioChannels", [2, 6, 8])
        rewindSeconds = f.allowed("rewindSeconds", [0, 5, 10, 15, 30]) ?? 0
        nextEpisodeCountdownSeconds = f.allowed("nextEpisodeCountdownSeconds", [0, 5, 10, 15, 20, 30]) ?? 10
        subtitleBurnIn = f.choice("subtitleBurnIn", ["Automatic", "Always", "ImageOnly"])
        let overrides = ["Detected", "Force", "Disable"]
        hdr = f.choice("hdr", overrides)
        dolbyVision = f.choice("dolbyVision", overrides)
        postCredits = f.choice("postCredits", ["KeepScenes", "NextEpisode"])
        stillWatching = f.choice("stillWatching", ["ThreeEpisodes", "Off", "TwoEpisodes", "FiveEpisodes", "EightEpisodes"])
        engine = f.choice("engine", ["Automatic", "Mpv"])
        dialogueBoost = f.choice("dialogueBoost", ["Off", "Dialogue", "Night"])
        let disabled = fields["disabledPassthrough"] as? [String] ?? []
        var seen = Set<String>()
        disabledPassthrough = disabled.allSatisfy(PlaybackLabels.formats.contains) ? disabled.filter { seen.insert($0).inserted } : []
    }

    public func bitrate(homeMbps: Int?, network: PlaybackNetwork, estimate: Int? = nil, overrideMbps: Int? = nil) -> Int {
        if let overrideMbps, PlaybackQuality.rates.contains(overrideMbps) { return overrideMbps * 1_000_000 }
        let configured: Int?
        switch network {
        case .home: configured = homeMbps
        case .remote: configured = remoteBitrateMbps
        case .metered: configured = meteredBitrateMbps
        }
        let ceiling = (configured ?? 200) * 1_000_000
        return autoAdjustQuality ? PlaybackQuality.cap(ceiling: ceiling, estimate: estimate ?? 0) : ceiling
    }
    public func startPosition(ms: Int, savedResume: Bool) -> Int {
        max(0, max(0, ms) - (savedResume ? rewindSeconds * 1_000 : 0))
    }
    public static func pressStart(fromStart: Bool, cardTicks: Int, freshTicks: Int?) -> Int {
        fromStart ? 0 : max(0, freshTicks ?? cardTicks) / 10_000
    }
    public static func pressResumes(playsAgain: Bool, played: Bool, cardTicks: Int) -> Bool {
        !playsAgain && (!played || cardTicks > 0)
    }
    public func automaticNext(ended: Bool) -> Bool {
        nextEpisodeCountdownSeconds > 0 && (ended || postCredits == "NextEpisode")
    }
    public func earlyNext(hasPostCreditsScene: Bool) -> Bool { postCredits == "NextEpisode" || !hasPostCreditsScene }

    /// Filter the device's supported methods before negotiating with the server.
    public func subtitleMethods(image: Bool, embedded: Bool, external: Bool) -> [String] {
        if subtitleBurnIn == "Always" || (image && subtitleBurnIn == "ImageOnly") { return ["Encode"] }
        var methods = embedded ? ["Embed"] : []
        if external && !image { methods.append("External") }
        if image { methods.append("Encode") }
        return methods
    }
    public struct AudioOutput: Encodable, Sendable {
        public let passthrough: [String]
        public let pcmChannels, maximumInputChannels: Int
    }
    public func audioOutput(enabled: Bool, supported: Set<String>, pcmChannels: Int, decoderChannels: Int) -> AudioOutput {
        let limit = downmix ? 2 : (maxAudioChannels ?? Int.max)
        let formats = supported.filter {
            enabled && !downmix && !disabledPassthrough.contains($0) && (["AC3", "DTS"].contains($0) ? 6 : 8) <= limit
        }
        return AudioOutput(passthrough: formats.sorted(), pcmChannels: min(pcmChannels, limit),
                           maximumInputChannels: min(decoderChannels, limit))
    }
    public func hdrFormats(detected: Set<String>) -> Set<String> {
        var result = detected
        func apply(_ setting: String, to formats: Set<String>) {
            if setting == "Force" { result.formUnion(formats) }
            if setting == "Disable" { result.subtract(formats) }
        }
        apply(hdr, to: ["HDR10", "HDR10_PLUS", "HLG"])
        apply(dolbyVision, to: ["DOLBY_VISION"])
        if preferDolbyVision && result.contains("DOLBY_VISION") { result.remove("HDR10_PLUS") }
        return result
    }
}

public struct PlaybackSubtitleStyle: Encodable, Sendable {
    public let foreground, edge, edgeColor, backgroundColor, position: String
    public let textOpacity, backgroundOpacity, imageOpacity: Int
    public let bold, italic, overrideEmbedded: Bool
    public init(raw: String) { self.init(PreferenceFields.parse(raw)) }
    public init(_ fields: [String: Any] = [:]) {
        let f = PreferenceFields(fields: fields)
        let colors = ["Black", "White", "Yellow", "Green", "Cyan"]
        foreground = f.choice("foreground", ["System"] + colors)
        edge = f.choice("edge", ["System", "None", "Outline", "Shadow"])
        edgeColor = f.choice("edgeColor", colors)
        backgroundColor = f.choice("backgroundColor", colors)
        position = f.choice("position", ["Authored", "Bottom", "Middle", "Top"])
        textOpacity = min(100, max(0, f.number("textOpacity") ?? 100))
        backgroundOpacity = min(100, max(0, f.number("backgroundOpacity") ?? 80))
        imageOpacity = min(100, max(0, f.number("imageOpacity") ?? 100))
        bold = f.flag("bold")
        italic = f.flag("italic")
        overrideEmbedded = f.flag("overrideEmbedded")
    }
}
