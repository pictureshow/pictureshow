// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct MediaStream: Codable, Equatable, Sendable, Identifiable {
    public var index: Int
    public var type: String?
    public var profile, videoRangeType, colorTransfer, audioSpatialFormat: String?
    public var bitRate: Int?
    public var codec: String?
    /// The name the file gives its picture, as hvc1 or hev1.
    public var codecTag: String?
    public var language: String?
    public var displayTitle: String?
    public var title: String?
    public var width: Int?
    public var height: Int?
    public var bitDepth: Int?
    public var dvProfile: Int?
    public var dvBlSignalCompatibilityId: Int?
    /// Degrees the picture is turned for display (a phone video's tag); width and height are the stored frame's.
    public var rotation: Int?
    public var channels: Int?
    public var channelLayout: String?
    public var isExternal: Bool
    public var isDefault: Bool
    public var isHearingImpaired: Bool
    public var deliveryMethod: String?
    public var deliveryURL: String?
    public var isExternalURL: Bool
    public var realFrameRate: Double?
    public var averageFrameRate: Double?
    public var isForced: Bool
    public var isTextSubtitleStream: Bool
    public var id: Int { index }
    public var label: String { displayTitle ?? title ?? [language, codec].compactMap { $0 }.joined(separator: " · ").nilIfEmpty ?? "Track \(index)" }
    public init(index: Int = 0, type: String? = nil, codec: String? = nil, videoRangeType: String? = nil, colorTransfer: String? = nil,
                width: Int? = nil, height: Int? = nil, bitDepth: Int? = nil, dvProfile: Int? = nil, dvBlSignalCompatibilityId: Int? = nil) {
        self.index = index; self.type = type; self.codec = codec; self.videoRangeType = videoRangeType; self.colorTransfer = colorTransfer
        self.width = width; self.height = height; self.bitDepth = bitDepth; self.dvProfile = dvProfile
        self.dvBlSignalCompatibilityId = dvBlSignalCompatibilityId
        isExternal = false; isDefault = false; isHearingImpaired = false; isExternalURL = false; isForced = false; isTextSubtitleStream = false
    }
    enum CodingKeys: String, CodingKey { case bitRate = "BitRate", profile = "Profile", videoRangeType = "VideoRangeType", colorTransfer = "ColorTransfer", audioSpatialFormat = "AudioSpatialFormat", index = "Index", type = "Type", codec = "Codec", codecTag = "CodecTag", language = "Language", displayTitle = "DisplayTitle", title = "Title", width = "Width", height = "Height", bitDepth = "BitDepth", dvProfile = "DvProfile", dvBlSignalCompatibilityId = "DvBlSignalCompatibilityId", rotation = "Rotation", channels = "Channels", channelLayout = "ChannelLayout", isExternal = "IsExternal", isDefault = "IsDefault", isForced = "IsForced", isHearingImpaired = "IsHearingImpaired", deliveryMethod = "DeliveryMethod", realFrameRate = "RealFrameRate", averageFrameRate = "AverageFrameRate", deliveryURL = "DeliveryUrl", isExternalURL = "IsExternalUrl", isTextSubtitleStream = "IsTextSubtitleStream" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        index = try c.decodeIfPresent(Int.self, forKey: .index) ?? 0
        type = try c.decodeIfPresent(String.self, forKey: .type)
        profile = try c.decodeIfPresent(String.self, forKey: .profile)
        bitRate = try c.decodeIfPresent(Int.self, forKey: .bitRate)
        videoRangeType = try c.decodeIfPresent(String.self, forKey: .videoRangeType)
        codecTag = try c.decodeIfPresent(String.self, forKey: .codecTag)
        colorTransfer = try c.decodeIfPresent(String.self, forKey: .colorTransfer)
        audioSpatialFormat = try c.decodeIfPresent(String.self, forKey: .audioSpatialFormat)
        codec = try c.decodeIfPresent(String.self, forKey: .codec)
        language = try c.decodeIfPresent(String.self, forKey: .language)
        displayTitle = try c.decodeIfPresent(String.self, forKey: .displayTitle)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        width = try c.decodeIfPresent(Int.self, forKey: .width)
        height = try c.decodeIfPresent(Int.self, forKey: .height)
        bitDepth = try c.decodeIfPresent(Int.self, forKey: .bitDepth)
        dvProfile = try c.decodeIfPresent(Int.self, forKey: .dvProfile)
        dvBlSignalCompatibilityId = try c.decodeIfPresent(Int.self, forKey: .dvBlSignalCompatibilityId)
        rotation = try c.decodeIfPresent(Int.self, forKey: .rotation)
        channels = try c.decodeIfPresent(Int.self, forKey: .channels)
        channelLayout = try c.decodeIfPresent(String.self, forKey: .channelLayout)
        isExternal = try c.decodeIfPresent(Bool.self, forKey: .isExternal) ?? false
        isDefault = try c.decodeIfPresent(Bool.self, forKey: .isDefault) ?? false
        isForced = try c.decodeIfPresent(Bool.self, forKey: .isForced) ?? false
        isTextSubtitleStream = try c.decodeIfPresent(Bool.self, forKey: .isTextSubtitleStream) ?? false
        isHearingImpaired = try c.decodeIfPresent(Bool.self, forKey: .isHearingImpaired) ?? false
        deliveryMethod = try c.decodeIfPresent(String.self, forKey: .deliveryMethod)
        deliveryURL = try c.decodeIfPresent(String.self, forKey: .deliveryURL)
        isExternalURL = try c.decodeIfPresent(Bool.self, forKey: .isExternalURL) ?? false
        realFrameRate = try c.decodeIfPresent(Double.self, forKey: .realFrameRate)
        averageFrameRate = try c.decodeIfPresent(Double.self, forKey: .averageFrameRate)
    }
}

public struct MediaSource: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public var id: String?
    public var bitrate: Int64?
    public var container: String?
    public var name: String?
    public var eTag: String?
    public var liveStreamId: String?
    public var isInfiniteStream: Bool = false
    public var transcodingSubProtocol: String?
    public var transcodingContainer: String?
    public var runTimeTicks: Int64?
    public var supportsDirectPlay: Bool
    public var supportsDirectStream: Bool
    public var supportsTranscoding: Bool
    public var transcodingUrl: String?
    public var mediaStreams: [MediaStream]
    public var requiredHttpHeaders: [String:String]
    public var defaultAudioStreamIndex: Int?
    public var defaultSubtitleStreamIndex: Int?
    /// Live TV: the source must be opened with LiveStreams/Open before it can play. Decoded only (never re-encoded,
    /// so the open token never leaves the client in a cast or handoff payload).
    public var requiresOpening: Bool = false
    public var openToken: String? = nil
    /// Live TV: the opened stream holds a tuner until LiveStreams/Close.
    public var requiresClosing: Bool = false
    private enum LiveKeys: String, CodingKey { case requiresOpening = "RequiresOpening", openToken = "OpenToken", requiresClosing = "RequiresClosing" }
    public init(id: String? = nil, container: String? = nil, supportsDirectPlay: Bool = false, supportsDirectStream: Bool = false, transcodingUrl: String? = nil) {
        self.id = id; self.container = container; self.supportsDirectPlay = supportsDirectPlay
        self.supportsDirectStream = supportsDirectStream; self.transcodingUrl = transcodingUrl
        supportsTranscoding = false; mediaStreams = []; requiredHttpHeaders = [:]
    }
    enum CodingKeys: String, CodingKey { case id = "Id", bitrate = "Bitrate", container = "Container", name = "Name", eTag = "ETag", runTimeTicks = "RunTimeTicks", liveStreamId = "LiveStreamId", isInfiniteStream = "IsInfiniteStream", transcodingSubProtocol = "TranscodingSubProtocol", transcodingContainer = "TranscodingContainer", supportsDirectPlay = "SupportsDirectPlay", supportsDirectStream = "SupportsDirectStream", supportsTranscoding = "SupportsTranscoding", transcodingUrl = "TranscodingUrl", mediaStreams = "MediaStreams", requiredHttpHeaders = "RequiredHttpHeaders", defaultAudioStreamIndex = "DefaultAudioStreamIndex", defaultSubtitleStreamIndex = "DefaultSubtitleStreamIndex" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id)
        bitrate = try c.decodeIfPresent(Int64.self, forKey: .bitrate)
        container = try c.decodeIfPresent(String.self, forKey: .container)
        name = try c.decodeIfPresent(String.self, forKey: .name)
        eTag = try c.decodeIfPresent(String.self, forKey: .eTag)
        liveStreamId = try c.decodeIfPresent(String.self, forKey: .liveStreamId)
        isInfiniteStream = try c.decodeIfPresent(Bool.self, forKey: .isInfiniteStream) ?? false
        transcodingSubProtocol = try c.decodeIfPresent(String.self, forKey: .transcodingSubProtocol)
        transcodingContainer = try c.decodeIfPresent(String.self, forKey: .transcodingContainer)
        runTimeTicks = try c.decodeIfPresent(Int64.self, forKey: .runTimeTicks)
        supportsDirectPlay = try c.decodeIfPresent(Bool.self, forKey: .supportsDirectPlay) ?? false
        supportsDirectStream = try c.decodeIfPresent(Bool.self, forKey: .supportsDirectStream) ?? false
        supportsTranscoding = try c.decodeIfPresent(Bool.self, forKey: .supportsTranscoding) ?? false
        transcodingUrl = try c.decodeIfPresent(String.self, forKey: .transcodingUrl)
        mediaStreams = try c.decodeIfPresent([MediaStream].self, forKey: .mediaStreams) ?? []
        let raw = try c.decodeIfPresent([String:String?].self, forKey: .requiredHttpHeaders) ?? [:]
        requiredHttpHeaders = raw.compactMapValues { $0 }
        defaultAudioStreamIndex = try c.decodeIfPresent(Int.self, forKey: .defaultAudioStreamIndex)
        defaultSubtitleStreamIndex = try c.decodeIfPresent(Int.self, forKey: .defaultSubtitleStreamIndex)
        let live = try decoder.container(keyedBy: LiveKeys.self)
        requiresOpening = try live.decodeIfPresent(Bool.self, forKey: .requiresOpening) ?? false
        openToken = try live.decodeIfPresent(String.self, forKey: .openToken)
        requiresClosing = try live.decodeIfPresent(Bool.self, forKey: .requiresClosing) ?? false
    }
    public var description: String { "MediaSource(id=\(id ?? ""), container=\(container ?? ""), credentials=REDACTED)" }
    public var debugDescription: String { description }
}

public struct PlaybackInfo: Decodable, Sendable {
    public var mediaSources: [MediaSource]
    public var playSessionId: String?
    public var errorCode: String?
    public init(mediaSources: [MediaSource], playSessionId: String? = nil, errorCode: String? = nil) {
        self.mediaSources = mediaSources; self.playSessionId = playSessionId; self.errorCode = errorCode
    }
    enum CodingKeys: String, CodingKey { case mediaSources = "MediaSources", playSessionId = "PlaySessionId", errorCode = "ErrorCode" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        mediaSources = try c.decodeIfPresent([MediaSource].self, forKey: .mediaSources) ?? []
        playSessionId = try c.decodeIfPresent(String.self, forKey: .playSessionId)
        errorCode = try c.decodeIfPresent(String.self, forKey: .errorCode)
    }
}

public enum PlayMethod: String, Codable, Sendable { case directPlay = "DirectPlay", directStream = "DirectStream", transcode = "Transcode" }

public struct PlayDecision: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public var itemID: String
    public var url: URL
    public var headers: [String:String]
    public var method: PlayMethod
    public var source: MediaSource
    public var playSessionId: String?
    public var startTicks: Int64
    public var audioIndex: Int?
    public var subtitleIndex: Int?
    public var transcodeReasons: [String]
    /// The live stream this client opened and must close (LiveStreams/Close) when playback ends; nil when it owns none.
    public var ownedLiveStreamId: String? = nil
    /// The server's live stream identity, sent back in every progress and stopped report.
    public var liveStreamId: String? { source.liveStreamId }
    public var isLive: Bool { source.isInfiniteStream || source.liveStreamId != nil }
    /// The server repackages the film and leaves its picture as it is.
    public var copiesPicture = false
    /// The server only converts because this device's player turned the film down as it is.
    public var refusedAsIs = false
    /// The film's own picture, so there is something else to try when it doesn't play: the server can still convert it.
    public var isOriginal: Bool { method != .transcode || copiesPicture }
    /// Jellyfin VOD HLS advertises the full source timeline, just like a static file.
    /// A server-side progressive seek would need a separate explicit timeline model.
    public var timelineOffsetTicks: Int64 { 0 }
    public func serverPositionTicks(playerSeconds: Double) -> Int64 {
        Ticks.adding(Ticks.from(seconds: playerSeconds), timelineOffsetTicks)
    }
    public var initialSeekSeconds: Double { Ticks.seconds(startTicks) }
    public var description: String { "PlayDecision(item=\(itemID), method=\(method.rawValue), credentials=REDACTED)" }
    public var debugDescription: String { description }
    public init(itemID: String, url: URL, headers: [String: String] = [:], method: PlayMethod, source: MediaSource, playSessionId: String? = nil,
                startTicks: Int64 = 0, audioIndex: Int? = nil, subtitleIndex: Int? = nil, transcodeReasons: [String] = []) {
        self.itemID = itemID; self.url = url; self.headers = headers; self.method = method; self.source = source
        self.playSessionId = playSessionId; self.startTicks = startTicks; self.audioIndex = audioIndex
        self.subtitleIndex = subtitleIndex; self.transcodeReasons = transcodeReasons
    }
}

public enum Ticks {
    public static let perSecond: Int64 = 10_000_000
    public static func seconds(_ ticks: Int64) -> Double { Double(ticks) / Double(perSecond) }
    public static func from(nanoseconds: Int64) -> Int64 { nanoseconds / 100 }
    public static func from(seconds: Double) -> Int64 {
        guard seconds.isFinite else { return 0 }
        let value = seconds * Double(perSecond)
        if value >= Double(Int64.max) { return Int64.max }
        if value <= Double(Int64.min) { return Int64.min }
        return Int64(value)
    }
    public static func adding(_ a: Int64, _ b: Int64) -> Int64 {
        let (value, overflow) = a.addingReportingOverflow(b)
        return overflow ? (a > 0 ? Int64.max : Int64.min) : value
    }
}

public enum PlayDecisions {
    public static func decide(account: Account, itemID: String, response: PlaybackInfo, startTicks: Int64 = 0, audioIndex: Int? = nil, subtitleIndex: Int? = nil, mediaSourceID: String? = nil, deviceName: String = "Apple", version: String = "0.1.0") throws -> PlayDecision {
        if response.errorCode != nil { throw ClientError.serverRefused }
        if let mediaSourceID, !response.mediaSources.contains(where: { $0.id == mediaSourceID }) { throw ClientError.sourceNotFound }
        let sources = response.mediaSources.filter { mediaSourceID == nil || $0.id == mediaSourceID }
        guard let source = sources.first(where: { $0.supportsDirectPlay || $0.supportsDirectStream || !($0.transcodingUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) else { throw ClientError.noCompatibleSource }
        let method: PlayMethod
        let url: URL
        if source.supportsDirectPlay || source.supportsDirectStream {
            method = source.supportsDirectPlay ? .directPlay : .directStream
            url = try ServerURLs.endpoint(account.server, path: "Videos/\(ServerURLs.encode(itemID))/stream", query: [URLQueryItem(name: "static", value: "true"), URLQueryItem(name: "mediaSourceId", value: source.id), URLQueryItem(name: "playSessionId", value: response.playSessionId), URLQueryItem(name: "tag", value: source.eTag), URLQueryItem(name: "liveStreamId", value: source.liveStreamId)].filter { $0.value != nil })
        } else {
            method = .transcode
            url = try ServerURLs.resolve(server: account.server, reference: source.transcodingUrl ?? "")
        }
        guard ServerURLs.isSameOrigin(account.server.url, url) else { throw ClientError.unsafeStreamURL }
        let cleanURL = ServerURLs.strippingCredentials(url)
        var headers = source.requiredHttpHeaders.filter { !ServerURLs.credentialNames.contains($0.key.lowercased()) && $0.key.lowercased() != "authorization" }
        headers["Authorization"] = AuthorizationHeader.build(deviceID: account.deviceID, deviceName: deviceName, version: version, token: account.accessToken)
        let reasons = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name.lowercased() == "transcodereasons" })?.value?.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) } ?? []
        return PlayDecision(itemID: itemID, url: cleanURL, headers: headers, method: method, source: source, playSessionId: response.playSessionId, startTicks: max(0, startTicks), audioIndex: audioIndex ?? PlaybackSelection.defaultStream(streams: source.mediaStreams, type: "Audio", serverIndex: source.defaultAudioStreamIndex), subtitleIndex: subtitleIndex ?? PlaybackSelection.defaultStream(streams: source.mediaStreams, type: "Subtitle", serverIndex: source.defaultSubtitleStreamIndex), transcodeReasons: reasons)
    }
}

/// What AVFoundation plays, for the server to choose by (PLAY-01). A film in a container it can't open is handed over as HLS
/// with its picture copied wherever the device shows that picture. No Android decoder, passthrough or software claims.
public enum AppleProfile {
    public static func json(video: AppleVideo = .init(), maxStreamingBitrate: Int = 200_000_000, hevcTranscodeCapabilities: DeviceCapabilities? = nil, forceAVCTranscode: Bool = false, maxAudioChannels: Int? = nil, conversion: ConversionChoices = .init()) -> [String:Any] {
        let channels = String(min(6, maxAudioChannels ?? 6))
        func condition(_ name: String, _ property: String, _ value: String) -> [String:Any] {
            ["Condition": name, "Property": property, "Value": value, "IsRequired": false]
        }
        let h264: [String:Any] = ["Type": "Video", "Codec": "h264", "Conditions": [
            condition("LessThanEqual", "VideoBitDepth", "8"),
            condition("EqualsAny", "VideoProfile", "high|main|baseline|constrained baseline"),
            condition("EqualsAny", "VideoRangeType", "SDR")
        ]]
        // The server applies each size rule only to frames of its orientation (by width), so a phone video saved upright
        // counts as the same picture turned. Above 1080p the level says whether the device keeps up; below it, files often
        // name a higher level than they need, and play.
        func sizes(_ codec: String, largest: Int, level: Int) -> [[String:Any]] {
            guard largest > 1920 else {
                return [["Type": "Video", "Codec": codec,
                         "Conditions": [condition("LessThanEqual", "Width", "1920"), condition("LessThanEqual", "Height", "1080")],
                         "ApplyConditions": [condition("GreaterThanEqual", "Width", "1081")]],
                        ["Type": "Video", "Codec": codec,
                         "Conditions": [condition("LessThanEqual", "Height", "1920")],
                         "ApplyConditions": [condition("LessThanEqual", "Width", "1080")]]]
            }
            let side = String(largest)
            return [["Type": "Video", "Codec": codec, "Conditions": [condition("LessThanEqual", "Width", side), condition("LessThanEqual", "Height", side)]]]
                + ["Width", "Height"].map { ["Type": "Video", "Codec": codec, "Conditions": [condition("LessThanEqual", "VideoLevel", String(level))],
                                             "ApplyConditions": [condition("GreaterThanEqual", $0, "1921")]] }
        }
        let hevc: [String:Any] = ["Type": "Video", "Codec": "hevc", "Conditions": [
            condition("LessThanEqual", "VideoBitDepth", video.tenBit ? "10" : "8"),
            condition("EqualsAny", "VideoProfile", (video.tenBit ? "main|main 10" : "main") + (video.cameraColor ? "|rext" : "")),
            condition("EqualsAny", "VideoRangeType", video.ranges.joined(separator: "|"))
        ]]
        // Apple's player opens HEVC in an MP4 only under these names; the server gives any other file one of them.
        let hevcName: [String:Any] = ["Type": "Video", "Codec": "hevc", "Container": "mp4,m4v,mov", "Conditions": [condition("EqualsAny", "VideoCodecTag", "hvc1|dvh1")]]
        let audio: [String:Any] = ["Type": "VideoAudio", "Codec": "aac,mp3,alac,ac3,eac3", "Conditions": [condition("LessThanEqual", "AudioChannels", channels)]]
        let av1 = video.av1Level > 0 && !conversion.videos.skipsAv1
        let kinds = (["h264"] + (video.hevcLevel > 0 ? ["hevc"] : []) + (av1 ? ["av1"] : [])).joined(separator: ",")
        let direct: [String:Any] = ["Container": "mp4,m4v,mov", "Type": "Video", "VideoCodec": kinds, "AudioCodec": "aac,mp3,alac,ac3,eac3"]
        // AVFoundation plays AAC, AC-3 and E-AC-3 up to 5.1 inside HLS, so the server can copy a
        // film's surround track instead of folding it to stereo AAC.
        let transcode: [String:Any] = ["Container": "ts", "Type": "Video", "VideoCodec": "h264", "AudioCodec": "aac,ac3,eac3", "Protocol": "hls", "Context": "Streaming", "MaxAudioChannels": channels, "MinSegments": 2, "SegmentLength": 6, "EnableSubtitlesInManifest": false, "BreakOnNonKeyFrames": false]
        // AVFoundation can demux embedded MP4 timed text even when subtitles are Off.
        // Advertising it avoids Jellyfin rejecting the entire direct-play container.
        // Positive subtitle selections still explicitly negotiate server burn-in.
        let embedded = [["Format": "mov_text", "Method": "Embed", "Container": "mp4,m4v,mov"]]
        let subtitles = embedded + ["srt", "ass", "ssa", "sub", "pgssub", "dvdsub", "vtt", "webvtt"].map { ["Format": $0, "Method": "Encode"] }
        var profiles = [transcode]
        var codecs = [h264, hevc, audio]
        if !forceAVCTranscode, let capabilities = hevcTranscodeCapabilities, conversion.format == .hevc || ReferenceDeviceProfile.prefersHevcTranscode(capabilities) {
            var preferred = transcode
            preferred["Container"] = "mp4"; preferred["VideoCodec"] = "hevc"
            profiles.insert(preferred, at: 0)
            // Used only after baseline negotiation has ruled out Direct and copying. These
            // constraints never narrow what is claimed there.
            codecs[1] = ["Type": "Video", "Codec": "hevc", "Conditions": [
                condition("LessThanEqual", "VideoBitDepth", "8"), condition("EqualsAny", "VideoProfile", "main"),
                condition("LessThanEqual", "VideoLevel", "120"), condition("LessThanEqual", "Width", "1920"),
                condition("LessThanEqual", "Height", "1080"), condition("LessThanEqual", "VideoFramerate", "30"),
                condition("EqualsAny", "VideoRangeType", "SDR")
            ]]
        } else if video.hevcLevel > 0 {
            // HEVC travels only in fMP4 on Apple's player. H.264 leads there too, so what must be converted still becomes that.
            if !forceAVCTranscode {
                var copied = transcode
                copied["Container"] = "mp4"; copied["VideoCodec"] = kinds; copied["AudioCodec"] = "aac,ac3,eac3,alac,flac"
                profiles.append(copied)
            }
            codecs += [hevcName] + sizes("hevc", largest: video.hevcLevel >= 180 ? 8192 : video.hevcLevel >= 150 ? 4096 : 1920, level: video.hevcLevel)
        }
        if av1 {
            codecs.append(["Type": "Video", "Codec": "av1", "Conditions": [
                condition("LessThanEqual", "VideoBitDepth", "10"), condition("EqualsAny", "VideoProfile", "main"),
                condition("LessThanEqual", "VideoLevel", String(video.av1Level)), condition("EqualsAny", "VideoRangeType", video.av1Ranges.joined(separator: "|"))
            ]])
        }
        codecs += sizes("h264", largest: video.h264Level >= 51 ? 4096 : 1920, level: video.h264Level)
        if conversion.videos.skipsFourK { codecs.append(ReferenceDeviceProfile.belowFourK()) }
        return ["Name": "Pictureshow Apple", "MaxStreamingBitrate": maxStreamingBitrate, "MaxStaticBitrate": maxStreamingBitrate,
                "DirectPlayProfiles": [direct], "TranscodingProfiles": profiles, "CodecProfiles": codecs, "SubtitleProfiles": subtitles]
    }
}
