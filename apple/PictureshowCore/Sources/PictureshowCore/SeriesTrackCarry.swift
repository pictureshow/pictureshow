// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension UserConfiguration {
    private func remembers(_ key: String) -> Bool {
        switch fields[key] {
        case .bool(false), .string("false"): return false
        default: return true
        }
    }
    public var rememberAudioSelections: Bool { remembers("RememberAudioSelections") }
    public var rememberSubtitleSelections: Bool { remembers("RememberSubtitleSelections") }
}

extension JellyfinClient {
    /// Fetch the same user-scoped MediaSources used for per-episode defaults.
    public func recentlyPlayedEpisodes(account: Account, seriesID: String) async throws -> [MediaItem] {
        let data = try await request(account: account, path: "Items", query: [
            URLQueryItem(name: "parentId", value: seriesID),
            URLQueryItem(name: "recursive", value: "true"),
            URLQueryItem(name: "includeItemTypes", value: "Episode"),
            URLQueryItem(name: "sortBy", value: "DatePlayed"),
            URLQueryItem(name: "sortOrder", value: "Descending"),
            URLQueryItem(name: "limit", value: "10"),
            URLQueryItem(name: "fields", value: "MediaSources"),
            URLQueryItem(name: "enableUserData", value: "true"),
            URLQueryItem(name: "enableImages", value: "false")
        ])
        return try JSONDecoder().decode(ItemPage.self, from: data).items
    }

    /// Start beside PlaybackInfo. Handoffs already have explicit selections.
    public func seriesTrackCarry(account: Account, item: MediaItem, handoff: Bool) -> SeriesTrackCarry? {
        guard !handoff, item.type == "Episode", let seriesID = item.seriesId,
              !seriesID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return SeriesTrackCarry(targetID: item.id,
            recent: { try await self.recentlyPlayedEpisodes(account: account, seriesID: seriesID) },
            configuration: { try await self.configuration(account: account) })
    }
}

/// One lookup per opening. The wait budgets start when the player has a target,
/// so time spent fetching PlaybackInfo does not consume either allowance.
public final class SeriesTrackCarry: Sendable {
    private let targetID: String
    private let recent: Read<[MediaItem]>
    private let configuration: Read<UserConfiguration>

    public init(targetID: String, recent: @escaping @Sendable () async throws -> [MediaItem],
                configuration: @escaping @Sendable () async throws -> UserConfiguration) {
        self.targetID = targetID
        self.recent = Read(recent)
        self.configuration = Read(configuration)
    }

    /// Consume once after negotiation. Skip this step if either track was explicitly requested.
    public func resolve(target: MediaSource, audio: Int, subtitle: Int, previous: MediaSource? = nil, waitMs: Int64 = 1_000) async throws -> TrackCarry.Choice? {
        defer { recent.cancel(); configuration.cancel() }
        // The stop report races the next opening. The just-finished source already has the
        // viewer's choices even if the server hasn't added the episode to recent history yet.
        let history = (try? await recent.take(waitMs)) ?? []
        try Task.checkCancellation()
        var sources = TrackCarry.sources(recent: history, targetID: targetID).compactMap { $0.mediaSources.first }
        if let previous {
            if let id = previous.id { sources.removeAll { $0.id == id } }
            sources.insert(previous, at: 0)
        }
        guard !sources.isEmpty else { return nil }
        let settings = try await configuration.take(waitMs / 4)
        return TrackCarry.choose(sources: sources, target: target, targetAudio: audio, targetSubtitle: subtitle,
            rememberAudio: settings?.rememberAudioSelections ?? true,
            rememberSubtitles: settings?.rememberSubtitleSelections ?? true,
            subtitleRules: settings.map { .init(mode: $0.subtitleMode, language: $0.subtitleLanguage) })
    }

    /// A single buffered answer. Finishing the stream releases a caller even
    /// when a slow transport does not immediately acknowledge cancellation.
    private final class Read<Value: Sendable>: Sendable {
        let stream: AsyncStream<Value>
        let task: Task<Void, Never>
        let continuation: AsyncStream<Value>.Continuation

        init(_ operation: @escaping @Sendable () async throws -> Value) {
            let (stream, sink) = AsyncStream<Value>.makeStream()
            self.stream = stream
            continuation = sink
            task = Task {
                defer { sink.finish() }
                if let value = try? await operation() { sink.yield(value) }
            }
        }

        func cancel() { task.cancel(); continuation.finish() }
        deinit { cancel() }

        func take(_ waitMs: Int64) async throws -> Value? {
            try Task.checkCancellation()
            guard waitMs > 0 else { return nil }
            let timeout = Task { [continuation] in
                try await Task.sleep(for: .milliseconds(waitMs))
                continuation.finish()
            }
            defer { timeout.cancel() }
            var reader = stream.makeAsyncIterator()
            let value = await reader.next()
            try Task.checkCancellation()
            return value
        }
    }
}
