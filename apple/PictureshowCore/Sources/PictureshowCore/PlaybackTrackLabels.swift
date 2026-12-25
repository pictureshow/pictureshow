// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Viewer labels use chooser order, never the server's stream index. Pass each audio/subtitle list separately.
public enum PlaybackTrackLabels {
    public static func language(_ value: String?) -> String? {
        language(value, locale: Words.locale, mark: true)
    }

    private static func englishLanguage(_ value: String?) -> String? {
        language(value, locale: Locale(identifier: "en"), mark: false)
    }

    private static func language(_ value: String?, locale: Locale, mark: Bool) -> String? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty, value.lowercased() != "und" else { return nil }
        let tag = value.replacingOccurrences(of: "_", with: "-")
        let base = tag.components(separatedBy: "-")[0]
        let normalized = PlaybackSelection.language(base) ?? base
        if let display = locale.localizedString(forLanguageCode: normalized), display.caseInsensitiveCompare(normalized) != .orderedSame {
            return mark ? Words.given(display) : display
        }
        return value
    }

    // Use Unicode letters/numbers, literal punctuation and the original string's full boundary context.
    // In particular, Non-Forced is not a Forced badge, but anon-Forced and non-Forced / Forced are.
    private static func names(_ text: String, _ phrase: String) -> Bool {
        let pattern = #"(?<![\p{L}\p{N}])(?<!\bnon\p{Pd})"# + NSRegularExpression.escapedPattern(for: phrase) + #"(?![\p{L}\p{N}])"#
        guard let expression = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return false }
        return expression.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil
    }
    private static func same(_ lhs: String, _ rhs: String) -> Bool { lhs.caseInsensitiveCompare(rhs) == .orderedSame }

    /// Muxer handler names (spec/features/track-labels.md): whole-string, case-insensitive, untrimmed.
    private static let handlerNames: Set<String> = Set([
        // Not shown: muxer handler names only compared with.
        "Core Media Audio", "Core Media Video", "Core Media Text", "Core Media Subtitle", "Core Media Closed Caption",
        // Not shown: muxer handler names only compared with.
        "Core Media Metadata", "DataHandler", "PictureHandler", "VideoHandler", "SoundHandler", "ClosedCaptionHandler",
        // Not shown: muxer handler names only compared with.
        "SubtitleHandler", "HintHandler", "TimeCodeHandler", "GoPro MET", "CAM meta", "CAM dbgi",
        // Not shown: muxer handler names only compared with.
        "GPAC ISO Video Handler", "GPAC ISO Auxiliary Video Handler", "GPAC ISO Picture Sequence Handler",
        // Not shown: muxer handler names only compared with.
        "GPAC ISO Audio Handler", "GPAC ISO Hint Handler", "GPAC Timed MetaData Handler", "GPAC MPEG-4 OD Handler",
        // Not shown: muxer handler names only compared with.
        "GPAC MPEG-4 OCR Handler", "GPAC MPEG-4 Scene Description Handler", "GPAC MPEG-4 MPEG-7 Handler",
        // Not shown: muxer handler names only compared with.
        "GPAC MPEG-4 OCI Handler", "GPAC MPEG-4 IPMP Handler", "GPAC MPEG-4 MPEG-J Handler", "GPAC Streaming Text Handler",
        // Not shown: muxer handler names only compared with.
        "GPAC MPEG Subtitle Handler", "GPAC DIMS Handler", "GPAC TMCD Handler", "GPAC IsoMedia Handler", "Lavf"
    ].map { $0.lowercased() })
    private static let lavfVersion = try! NSRegularExpression(pattern: #"\Alavf[0-9]+\.[0-9]+\.[0-9]+\z"#, options: [.caseInsensitive])

    /// A handler name written by a muxer is not a viewer's title.
    public static func isHandlerName(_ title: String) -> Bool {
        if handlerNames.contains(title.lowercased()) { return true }
        return lavfVersion.firstMatch(in: title, range: NSRange(title.startIndex..., in: title)) != nil
    }

    private static func expression(_ pattern: String) -> NSRegularExpression { try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) }
    private static func blank(_ text: String, _ expression: NSRegularExpression, with template: String = " ") -> String {
        expression.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: template)
    }

    /// What a server title repeats from the file: codecs, layouts, sample and bit rates. Kept the same as Kotlin's and web's.
    private static let redundantTitleNoise = expression(
        #"\b(?:"#
            + #"\d+(?:\.\d+)?\s*(?:k?hz|kbps|kbs|kb/s|kibs|kib/s|mbps|mb/s)|(?:16|24|32)[\s-]?bit|"#
            + #"(?:dts|ddp?|aac)\+?[1257]\.[01]|dts(?:-hd)?\s+master\s+audio|"#
            + #"dolby\s+digital\s+plus|dolby\s+digital|dolby\s+atmos|dolby\s+truehd|dts-hd\s*ma|dts-hd|"#
            + #"e-?ac-?3|ac-?3|ddp|dd\+|dd|dts|truehd|aac|flac|opus|mp3|mp2|pcm|lpcm|vorbis|alac|"#
            + #"subrip|srt|pgssub|pgs|hdmv_pgs_subtitle|vobsub|dvdsub|dvd_subtitle|mov_text|ass|ssa|webvtt|vtt|"#
            + #"mono|stereo|surround|7\.1|5\.1|2\.1|2\.0|1\.0|[1-8]ch|"#
            + #"audio|subtitle|subtitles|track"#
            + #")\b"#)
    private static let titleSeparators = expression(#"[\s\-·•()\[\]{}/,:|+@]+"#)
    private static let negatedSubtitleRoles = expression(#"\b(?:non|not)[\s\p{Pd}]+(?:forced|sdh|external)\b"#)
    private static let numericChannelLayout = expression(#"\A[1-9][0-9]*\.[0-9]+(?:\([^()]+\))?\z"#)
    private static let namedChannelLayouts: Set<String> = ["quad", "quad(side)", "hexagonal", "octagonal", "cube", "hexadecagonal", "binaural"]

    private static func strip(_ text: String, _ token: String, unlessNegated: Bool = false) -> String {
        let before = #"(?<![\p{L}\p{N}])"# + (unlessNegated ? #"(?<!\bnon\p{Pd})"# : "")
        return blank(text, expression(before + NSRegularExpression.escapedPattern(for: token) + #"(?![\p{L}\p{N}])"#))
    }

    /// True when nothing is left of a title once the language, the format and the badges the row already shows are taken out.
    private static func isRedundant(_ title: String, repeating tokens: [String], badges: [String]) -> Bool {
        var rest = title
        for token in tokens where !token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { rest = strip(rest, token) }
        rest = blank(rest, redundantTitleNoise)
        for badge in badges { rest = strip(rest, badge, unlessNegated: true) }
        return blank(rest, titleSeparators, with: "").isEmpty
    }

    private static func channelLabel(_ stream: MediaStream) -> String {
        guard stream.type == "Audio" else { return "" }
        // PlaybackInfo can rewrite the channel count while leaving the source layout intact.
        let layout = stream.channelLayout?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        switch layout {
        case "stereo", "2.0": return " stereo"
        case "mono", "1.0": return " mono"
        // Not shown: see shownChannels.
        case "downmix": return " stereo downmix"
        default: break
        }
        if namedChannelLayouts.contains(layout) { return " " + layout }
        if numericChannelLayout.firstMatch(in: layout, range: NSRange(layout.startIndex..., in: layout)) != nil {
            return " " + layout.prefix { $0 != "(" }
        }
        guard let count = stream.channels else { return "" }
        // Not shown: see shownChannels.
        return [1: " mono", 2: " stereo", 6: " 5.1", 8: " 7.1"][count] ?? " \(count) channels"
    }

    private static func shownChannels(_ stream: MediaStream, english: String) -> String {
        // For translators: sound with two channels, after a format's name: "AAC stereo".
        if english == " stereo" { return " " + tr("stereo") }
        // For translators: sound with one channel, after a format's name: "AAC mono".
        if english == " mono" { return " " + tr("mono") }
        // For translators: sound mixed down to two channels, after a format's name.
        if english == " stereo downmix" { return " " + tr("stereo downmix") }
        if let count = stream.channels, english == " \(count) channels" {
            return " " + trn(count, "{n} channel", "{n} channels")
        }
        return english
    }

    /// PLAY-08, as Kotlin's `trackLabelPolicy`: the language leads every row that has one, then codec and channels, then a
    /// server title only when it says something more (commentary, audio description), then the badges.
    public static func label(_ stream: MediaStream, trackNumber: Int? = nil, showDefault: Bool = true) -> String {
        // Not shown: codec names, the same in every language.
        let codecs = ["eac3":"E-AC-3", "ac3":"AC-3", "truehd":"TrueHD", "dts":"DTS", "subrip":"SRT", "srt":"SRT", "hdmv_pgs_subtitle":"PGS", "pgssub":"PGS", "pgs":"PGS", "dvd_subtitle":"VobSub", "dvdsub":"VobSub", "vobsub":"VobSub", "mov_text":"mov_text", "opus":"Opus"]
        let tag = stream.codec?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let codec = tag.isEmpty ? nil : (codecs[tag] ?? tag.uppercased())
        let channels = channelLabel(stream)
        let displayedChannels = shownChannels(stream, english: channels)
        let format = codec.map { $0 + displayedChannels }
        let formats = Array(Set([format, codec.map { $0 + channels }].compactMap { $0 }))
        let subtitle = stream.type == "Subtitle"
        let lang = language(stream.language)
        let title = stream.title.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isHandlerName($0) ? nil : $0 }
        let (forced, hearingImpaired, external) = roles(stream)
        var descriptive = title
        if let lang, let candidate = title {
            let known = Array(Set([lang, englishLanguage(stream.language)].compactMap { $0 }))
            let badges = [("default", stream.isDefault), ("forced", forced), ("sdh", hearingImpaired), ("external", external)].filter(\.1).map(\.0)
            if (known + formats).contains(where: { same(candidate, $0) })
                || isRedundant(candidate, repeating: known + [stream.language ?? ""] + formats, badges: badges) { descriptive = nil }
        }
        var parts: [String] = []
        if let lang { parts.append(lang) } else if let title { parts.append(title) }
        if let format, lang != nil || title == nil || !formats.contains(where: { names(title ?? "", $0) }) { parts.append(format) }
        if lang != nil, let descriptive { parts.append(descriptive) }
        if !subtitle {
            if format == nil { parts.append(tr("Unknown format") + displayedChannels) }
            if lang == nil, let trackNumber { parts.append(tr("Track {n}", ["n": trackNumber])) }
        }
        func badge(_ english: String, _ shown: String, _ enabled: Bool) {
            if enabled && !(descriptive.map { names($0, english) || names($0, shown) } ?? false) { parts.append(shown) }
        }
        // For translators: the track the file itself picks.
        badge("Default", tr("Default"), showDefault && stream.isDefault)
        // For translators: subtitles only for speech in a foreign language, shown even with subtitles off.
        badge("Forced", tr("Forced"), forced)
        // For translators: subtitles for the deaf and hard of hearing. Keep SDH unless your language has its own short name.
        badge("SDH", tr("SDH"), hearingImpaired)
        // For translators: a subtitle or sound track in a file of its own beside the video.
        badge("External", tr("External"), external)
        if parts.isEmpty { parts.append(trackNumber.map { tr("Track {n}", ["n": $0]) } ?? tr("Unknown format")) }
        return parts.joined(separator: " · ")
    }

    public static func labels(_ streams: [MediaStream]) -> [String] {
        let informativeDefault = streams.count > 1 && streams.filter(\.isDefault).count == 1
        var result = streams.enumerated().map { label($1, trackNumber: $0 + 1, showDefault: informativeDefault) }
        while Set(result).count != result.count {
            let counts = Dictionary(grouping: result, by: { $0 }).mapValues(\.count)
            result = result.enumerated().map { counts[$0.element, default: 0] > 1 ? $0.element + " · " + tr("Track {n}", ["n": $0.offset + 1]) : $0.element }
        }
        return result
    }

    static func roles(_ stream: MediaStream) -> (forced: Bool, hearingImpaired: Bool, external: Bool) {
        // A subtitle's title can carry a role the server's flags miss ("English (Forced)"), but "Non-Forced" is not one.
        let roles = stream.type == "Subtitle" ? stream.title.flatMap { isHandlerName($0) ? nil : $0 }.map { blank($0, negatedSubtitleRoles) } ?? "" : ""
        // Not shown: words in the server's title.
        let forced = stream.isForced || names(roles, "Forced")
        let hearingImpaired = stream.isHearingImpaired || names(roles, "SDH")
        // Not shown: words in the server's title.
        let external = stream.isExternal || stream.isExternalURL || names(roles, "External")
        return (forced, hearingImpaired, external)
    }

    /// Supply the tracks of one type in server order. Number labels after sorting.
    public static func menuRows(type: String, streams: [MediaStream], preferredLanguages: [String]) -> [(index: Int, label: String)] {
        var preferred: [String] = []
        for raw in preferredLanguages {
            if let key = language(raw)?.lowercased(), !preferred.contains(key) { preferred.append(key) }
        }
        func key(_ track: MediaStream) -> (Int, String) {
            guard let name = language(track.language)?.lowercased() else { return (preferred.count + 1, "") }
            return (preferred.firstIndex(of: name) ?? preferred.count, name)
        }
        let ordered = ["Audio", "Subtitle"].contains(type) ? streams.sorted { key($0) < key($1) } : streams
        var rows = Array(zip(ordered.map(\.index), labels(ordered)))
        if type == "Subtitle" && !rows.isEmpty { rows.insert((-1, trIn("subtitles", "Off")), at: 0) }
        return rows
    }
}
