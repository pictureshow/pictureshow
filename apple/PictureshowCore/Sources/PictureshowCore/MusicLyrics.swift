// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct LyricsResponse: Decodable, Sendable {
    struct ServerLine: Decodable, Sendable {
        let text: String?
        let start: Int64?
        enum CodingKeys: String, CodingKey { case text = "Text", start = "Start" }
    }
    let lyrics: [ServerLine]?
    enum CodingKeys: String, CodingKey { case lyrics = "Lyrics" }
}

public struct MusicLyrics: Sendable {
    public struct Line: Sendable {
        public let startMs: Int64?
        public let text: String
    }

    public let synced: Bool
    public let lines: [Line]

    public init?(_ response: LyricsResponse) {
        let trim = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}"))
        let fileTag = #"^\[(ti|ar|al|au|lr|by|offset|re|ve|tool|length|la|id|lrclib)\s*:.*\]$"#
        let raw = (response.lyrics ?? []).compactMap { line -> Line? in
            let text = (line.text ?? "").trimmingCharacters(in: trim)
            if text.range(of: fileTag, options: [.regularExpression, .caseInsensitive]) != nil { return nil }
            return Line(startMs: line.start.map { $0 / 10_000 }, text: text)
        }
        guard raw.contains(where: { !$0.text.isEmpty }) else { return nil }
        synced = raw.allSatisfy { $0.text.isEmpty || $0.startMs != nil }
        if synced {
            lines = raw.filter { $0.startMs != nil }.sorted { $0.startMs! < $1.startMs! }
        } else {
            var plain: [Line] = []
            for line in raw where !line.text.isEmpty || plain.last?.text.isEmpty == false {
                plain.append(Line(startMs: nil, text: line.text))
            }
            if plain.last?.text.isEmpty == true { plain.removeLast() }
            lines = plain
        }
    }

    public func line(at positionMs: Int64) -> Int {
        Self.line(at: positionMs, starts: lines.map(\.startMs))
    }

    public static func line(at positionMs: Int64, starts: [Int64?]) -> Int {
        guard !starts.contains(nil) else { return -1 }
        var best = -1, last = Int64.min
        for (index, start) in starts.enumerated() {
            guard let start, start <= positionMs else { break }
            if best < 0 || start > last {
                best = index
                last = start
            }
        }
        return best
    }
}

extension JellyfinClient {
    public func lyrics(account: Account, song: String) async throws -> MusicLyrics? {
        let data = try await request(account: account, path: "Audio/\(ServerURLs.encode(song))/Lyrics")
        return MusicLyrics(try JSONDecoder().decode(LyricsResponse.self, from: data))
    }
}
