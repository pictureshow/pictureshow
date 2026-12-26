// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// PLAY-65: the version, audio and subtitles picked before playing, for one title and one viewer, on this device.
enum PlayChoiceStore {
    private struct Entry: Codable { let key: String; let choice: PlayChoice }
    private static let name = "play.choices"
    private static let limit = 200

    private static func key(_ account: Account, _ item: String) -> String { "\(account.key)|\(item)" }
    private static var entries: [Entry] {
        UserDefaults.standard.data(forKey: name).flatMap { try? JSONDecoder().decode([Entry].self, from: $0) } ?? []
    }

    static func read(_ account: Account, _ item: String) -> PlayChoice? { entries.last { $0.key == key(account, item) }?.choice }

    /// Nil goes back to the usual rules. The newest titles are kept.
    static func save(_ account: Account, _ item: String, _ choice: PlayChoice?) {
        var all = entries.filter { $0.key != key(account, item) }
        if let choice { all.append(Entry(key: key(account, item), choice: choice)) }
        UserDefaults.standard.set(try? JSONEncoder().encode(Array(all.suffix(limit))), forKey: name)
    }
}

/// What Play will open on a title's page, and everything it could open instead.
@MainActor final class TitleChoice: ObservableObject {
    struct Group: Identifiable {
        let id: String
        let title: String
        let rows: [(String, String)]
        let selected: String
    }

    @Published private(set) var current: PlayChoice?
    /// The chosen version's own place, where the server keeps one.
    @Published private(set) var version: ItemUserData?
    private var sources: [MediaSource] = []
    private var usual: PlayChoice?
    private var settings: UserConfiguration?
    private var account: Account?
    private var item: MediaItem?

    private static var language: String { Locale.current.language.languageCode?.identifier ?? "" }

    /// Nil while there is nothing to choose, or nothing known yet. The usual pick is worked out as the player will: the
    /// file's first version, the server's tracks, then what this viewer last chose for the series.
    func load(app: AppModel, item: MediaItem) async {
        if item.id != self.item?.id { current = nil; usual = nil; version = nil }
        // Not shown: Jellyfin item types.
        guard let account = app.account, let client = app.client, ["Movie", "Episode", "Video"].contains(item.type), !item.isMissing,
              app.downloads.local(account, itemID: item.id) == nil else { current = nil; usual = nil; return }
        let listed = PlayChoices.choosable(item.mediaSources)
        guard PlayChoices.offered(listed), let first = listed.first else { current = nil; usual = nil; return }
        self.account = account; self.item = item; sources = listed
        settings = try? await client.configuration(account: account)
        let own = PlayChoices.usual(first, preferredLanguage: Self.language)
        let subtitle = Captions.usableDefaultIndex(source: first) ?? -1
        let carried = try? await client.seriesTrackCarry(account: account, item: item, handoff: false)?
            .resolve(target: first, audio: own.audio ?? -1, subtitle: subtitle)
        guard !Task.isCancelled else { return }
        usual = PlayChoices.of(first, audio: carried?.audioIndex ?? own.audio, subtitle: carried?.subtitleIndex ?? subtitle)
        showSaved()
        await readVersion(client)
    }

    /// What this viewer picked for the title, here or in the player, or the usual tracks.
    func showSaved() {
        guard let account, let item, usual != nil else { return }
        if let saved = PlayChoiceStore.read(account, item.id).flatMap({ PlayChoices.resolve($0, sources) }),
           let source = sources.first(where: { $0.id == saved.source }) {
            // A kind of track the file no longer has goes back to that file's own.
            let rest = PlayChoices.usual(source, preferredLanguage: Self.language)
            current = PlayChoices.of(source, audio: saved.audio ?? rest.audio, subtitle: saved.subtitle ?? rest.subtitle,
                                     versionPicked: saved.versionPicked, audioPicked: saved.audioPicked, subtitlePicked: saved.subtitlePicked)
        } else { current = usual }
    }

    private func readVersion(_ client: JellyfinClient) async {
        guard let account, let item, let id = current?.source, id != item.id, sources.count > 1 else { version = nil; return }
        let data = try? await client.item(account: account, id: id).userData
        if current?.source == id { version = data }
    }

    /// The version when there is more than one, then the sound and the subtitles by name: "English · E-AC-3 7.1 · English · SRT" in parts.
    var parts: [String] {
        guard let current, let source = sources.first(where: { $0.id == current.source }) else { return [] }
        let facts = DetailMediaFacts(source: source, audio: current.audio ?? -1, subtitle: current.subtitle ?? -1)
        return [sources.count > 1 ? PlayChoices.versionName(source, sources) : nil, facts.audio?.label,
                facts.subtitle.map { $0.off ? tr("Subtitles off") : $0.label }].compactMap { $0 }
    }
    var line: String? { commas(parts).nilIfBlank }

    var groups: [Group] {
        guard let current, let source = sources.first(where: { $0.id == current.source }) else { return [] }
        var groups: [Group] = []
        if sources.count > 1 {
            groups.append(Group(id: "version", title: tr("Version"), rows: sources.enumerated().map { index, source in
                let name = PlayChoices.versionName(source, sources) ?? tr("Version {n}", ["n": counted(index + 1)])
                let badges = DetailMediaFacts(source: source, preferredLanguage: Self.language).badges.filter { $0 != name }
                return (source.id ?? "", ([name] + badges).joined(separator: " · "))
            }, selected: current.source))
        }
        func rows(_ type: String, _ language: String?) -> [(String, String)] {
            PlaybackTrackLabels.menuRows(type: type, streams: source.mediaStreams.filter { $0.type == type },
                                         preferredLanguages: [language ?? "", Self.language]).map { (String($0.index), $0.label) }
        }
        // Not shown: Jellyfin stream types.
        let audio = rows("Audio", settings?.audioLanguage), subtitles = rows("Subtitle", settings?.subtitleLanguage)
        if audio.count > 1 { groups.append(Group(id: "audio", title: tr("Audio"), rows: audio, selected: current.audio.map(String.init) ?? "")) }
        if !subtitles.isEmpty { groups.append(Group(id: "subtitles", title: tr("Subtitles"), rows: subtitles, selected: String(current.subtitle ?? -1))) }
        return groups
    }

    /// One pick saves all three as the page shows them, so what the line says is what opens, and which one was picked.
    func choose(_ group: String, _ key: String, app: AppModel) {
        guard let current, let account, let item, let source = sources.first(where: { $0.id == current.source }) else { return }
        let next: PlayChoice
        switch group {
        case "version":
            guard let other = sources.first(where: { $0.id == key }) else { return }
            next = PlayChoices.onVersion(current, from: source, to: other, preferredLanguage: Self.language)
        case "audio":
            guard let index = Int(key) else { return }
            next = PlayChoices.onAudio(current, source, index)
        default:
            guard let index = Int(key) else { return }
            next = PlayChoices.onSubtitle(current, source, index)
        }
        guard !next.plays(current) else { return }
        self.current = next
        // Picking the usual again forgets it, so a later change of the usual rules still applies.
        PlayChoiceStore.save(account, item.id, next.plays(usual) ? nil : next)
        if next.source != current.source, let client = app.client { Task { await readVersion(client) } }
    }

    /// The page as the chosen version sees it: its own resume point where the server keeps one.
    func applied(_ item: MediaItem) -> MediaItem {
        guard let version, item.id == self.item?.id else { return item }
        var copy = item
        copy.userData.playbackPositionTicks = PlayChoices.position(title: item.userData, version: version)
        return copy
    }
}
