// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-27: metadata-only short explanation and remedy for device-forced video conversion.
public struct ConversionNotice: Equatable, Sendable {
    public let title: String
    public let reason: String
    public let fix: String
    public static var subtitleFix: String { tr("Choose text subtitles, such as SRT, or turn them off to avoid it.") }
    // Not shown: English device key, translated by deviceOn and its neighbours.
    public static let defaultDevice = "this device"

    private struct Limit {
        let codes: Set<String>
        let reason: (String) -> String
        let fix: () -> String
        /// Whether the file already is the copy that `fix` names: then the file itself is at fault, and there is nothing to advise.
        var has: (MediaStream) -> Bool = { _ in false }
    }

    /// H.264 at 1080p or less; unknown counts as no.
    private static func plain(_ video: MediaStream) -> Bool {
        guard video.codec?.lowercased() == "h264", let width = video.width, let height = video.height else { return false }
        return width <= 1920 && height <= 1080
    }

    private static let limits: [Limit] = [
        Limit(
            codes: ["videocodecnotsupported"],
            // For translators: "Its" is the video's, in all of these.
            reason: { tr("Its video format won't play on {device}, so the server converts it.", ["device": deviceOn($0)]) },
            // For translators: a copy of the video on the server that this device could play without converting.
            fix: { tr("A 1080p H.264 copy would play as it is.") },
            has: plain
        ),
        Limit(
            codes: ["videorangetypenotsupported"],
            reason: { tr("Its HDR format won't play on {device}, so the server converts it.", ["device": deviceOn($0)]) },
            fix: { tr("An SDR copy would play as it is.") }
        ),
        Limit(
            codes: ["videoprofilenotsupported", "videolevelnotsupported", "videobitdepthnotsupported", "refframesnotsupported"],
            reason: { tr("Its encoding is too demanding for {device}, so the server converts it.", ["device": deviceFor($0)]) },
            fix: { tr("An 8-bit 1080p H.264 copy would play as it is.") },
            has: { plain($0) && $0.bitDepth == 8 }
        ),
        Limit(
            codes: ["videoresolutionnotsupported"],
            reason: { tr("Its resolution is too high for {device}, so the server converts it.", ["device": deviceFor($0)]) },
            fix: { tr("A 1080p copy would play as it is.") }
        ),
        Limit(
            codes: ["videoframeratenotsupported"],
            reason: { tr("Its frame rate is too high for {device}, so the server converts it.", ["device": deviceFor($0)]) },
            fix: { tr("A 30 fps copy would play as it is.") }
        ),
        Limit(
            codes: ["interlacedvideonotsupported"],
            reason: { tr("Its interlaced video won't play on {device}, so the server converts it.", ["device": deviceOn($0)]) },
            fix: { tr("A deinterlaced copy would play as it is.") }
        ),
        Limit(
            codes: ["anamorphicvideonotsupported"],
            reason: { tr("Its non-square pixels won't display on {device}, so the server converts it.", ["device": deviceOn($0)]) },
            fix: { tr("A square-pixel copy would play as it is.") }
        ),
        Limit(
            codes: ["videorotationnotsupported"],
            reason: { tr("Its rotation won't display on {device}, so the server converts it.", ["device": deviceOn($0)]) },
            fix: { tr("An upright copy would play as it is.") }
        )
    ]

    public static func of(method: String, url: String, source: MediaSource, reasons: [String], subtitleIndex: Int = -1, device: String = defaultDevice) -> ConversionNotice? {
        guard method == "Transcode" else { return nil }
        let codes = Set(reasons.map { $0.lowercased() })
        let burnedIn = codes.contains("subtitlecodecnotsupported") && PlaybackInformation.burnedIn(source: source, selectedIndex: subtitleIndex)
        let query = URLComponents(string: url)?.queryItems ?? []
        let videos = query.filter { $0.name.caseInsensitiveCompare("VideoCodec") == .orderedSame }
        let copied = !PlaybackInformation.converts(method: method, url: url) || (videos.count == 1 && videos[0].value?.lowercased() == "copy")
        let title = tr("Converting this video for {device}", ["device": deviceFor(device)]), video = source.mediaStreams.first { $0.type == "Video" }
        if !copied, let category = limits.first(where: { !$0.codes.isDisjoint(with: codes) }) {
            return Self(title: title, reason: category.reason(device), fix: video.map(category.has) == true ? "" : category.fix())
        }
        return burnedIn ? Self(title: title, reason: tr("The selected subtitles must be burned in for {device}.", ["device": deviceFor(device)]), fix: subtitleFix) : nil
    }
    /// `plays`: what this device decodes. With subtitles to burn in, or a stream asked for converted, the server blames the video's
    /// format too, whatever the device had said about it.
    public static func of(_ decision: PlayDecision, subtitleIndex: Int = -1, device: String = defaultDevice, plays: AppleVideo? = nil) -> ConversionNotice? {
        let video = decision.source.mediaStreams.first { $0.type == "Video" }, blamed = "videocodecnotsupported"
        let wrongly = plays?.decodes(video?.codec) == true && decision.transcodeReasons.contains { $0.lowercased() == blamed }
        let reasons = wrongly ? decision.transcodeReasons.filter { $0.lowercased() != blamed } : decision.transcodeReasons
        let found = decision.refusedAsIs ? nil : of(method: decision.method.rawValue, url: decision.url.absoluteString, source: decision.source, reasons: reasons, subtitleIndex: subtitleIndex, device: device)
        let limited = reasons.contains { $0.lowercased() == "containerbitrateexceedslimit" }
        // Nothing else explains it: the original was tried, and it didn't start.
        if decision.refusedAsIs || (wrongly && found == nil && !limited && !decision.isOriginal) {
            // Only a try showed it: the server and the device had both said that it would play.
            return Self(title: tr("Converting this video for {device}", ["device": deviceFor(device)]),
                        reason: tr("It wouldn't play on {device} as it is, so the server converts it.", ["device": deviceOn(device)]),
                        fix: video.map(plain) == true ? "" : tr("A 1080p H.264 copy would play as it is."))
        }
        return found
    }

    static func deviceOn(_ device: String) -> String {
        if device == "this TV" { return trIn("won't play on …", "this TV") }
        if device == "this phone" { return trIn("won't play on …", "this phone") }
        if device == "this tablet" { return trIn("won't play on …", "this tablet") }
        if device == "this computer" { return trIn("won't play on …", "this computer") }
        if device == "this device" { return trIn("won't play on …", "this device") }
        return device
    }

    static func deviceFor(_ device: String) -> String {
        if device == "this TV" { return trIn("too high for …", "this TV") }
        if device == "this phone" { return trIn("too high for …", "this phone") }
        if device == "this tablet" { return trIn("too high for …", "this tablet") }
        if device == "this computer" { return trIn("too high for …", "this computer") }
        if device == "this device" { return trIn("too high for …", "this device") }
        return device
    }

    static func deviceDoing(_ device: String) -> String {
        if device == "this TV" { return trIn("… can't play it", "this TV") }
        if device == "this phone" { return trIn("… can't play it", "this phone") }
        if device == "this tablet" { return trIn("… can't play it", "this tablet") }
        if device == "this computer" { return trIn("… can't play it", "this computer") }
        if device == "this device" { return trIn("… can't play it", "this device") }
        return device
    }

    static func deviceBy(_ device: String) -> String {
        if device == "this TV" { return trIn("decoded by …", "this TV") }
        if device == "this phone" { return trIn("decoded by …", "this phone") }
        if device == "this tablet" { return trIn("decoded by …", "this tablet") }
        if device == "this computer" { return trIn("decoded by …", "this computer") }
        if device == "this device" { return trIn("decoded by …", "this device") }
        return device
    }
}
