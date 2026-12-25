// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Under Play, one quiet line with what will play. It opens What to play.
struct PlayChoiceLine: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var choice: TitleChoice
    @State private var open = false

    var body: some View {
        if let line = choice.line {
            Button { open = true } label: {
                HStack(spacing: platformValue(tv: 32, touch: 14)) {
                    ForEach(Array(choice.parts.enumerated()), id: \.offset) { Text($1).lineLimit(1) }
                    Image(systemName: platformValue(tv: "chevron.forward", touch: "chevron.down")).look(.small, .bold).accessibilityHidden(true)
                }
                .accessibilityElement(children: .ignore).accessibilityLabel(line)
                #if os(iOS)
                .look(.facts).foregroundStyle(Theme.muted)
                .frame(minHeight: 44).contentShape(Rectangle())
                #endif
            }
            #if os(tvOS)
            .buttonStyle(TVQuietStyle())
            .fullScreenCover(isPresented: $open) {
                TVPanel(tr("What to play")) {
                    ForEach(choice.groups) { group in
                        SettingsBlock(group.title) {
                            TVOptionList(selection: binding(group), options: group.rows, opens: group.id == choice.groups.first?.id) {}
                        }
                    }
                }
            }
            #else
            .buttonStyle(.plain)
            .sheet(isPresented: $open) {
                NavigationStack {
                    SettingsPage(title: tr("What to play")) {
                        ForEach(choice.groups) { group in
                            SettingsBlock(group.title) { SettingsOptionRows(selection: binding(group), options: group.rows, closes: false) }
                        }
                    }
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { open = false } } }
                }
                .environment(\.playingBarsHeight, 0)
                .presentationDetents([.medium, .large])
            }
            #endif
            .accessibilityLabel(tr("Plays {choice}. Change", ["choice": line]))
        }
    }

    private func binding(_ group: TitleChoice.Group) -> Binding<String> {
        Binding(get: { group.selected }, set: { choice.choose(group.id, $0, app: app) })
    }
}

/// The rest of what a viewer can do with a title, one step away: a sheet on touch, a panel on Apple TV.
struct TitleMore: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    /// What Watch together starts with; nil where there is nothing to play.
    let target: MediaItem?
    /// CAT-06b: on a show's page, the season whose episodes are on it.
    var season: MediaItem?
    var playAll = false
    /// On touch the page has one button that plays, and starting over is here.
    var fromStart = false
    var trailer: TrailerChoice?
    var downloadSeason: () -> Void = {}
    let findSubtitles: () -> Void
    let watchTogether: () -> Void
    @State private var note: String?
    @State private var rating: Bool?
    @State private var busy = false
    /// What was last done here with Continue watching: the row stays under the remote while the page reads the title again.
    @State private var movedOut: Bool?
    /// The server lets this viewer change its collections.
    @State private var managesCollections = false
    /// The season's marks as last changed here.
    @State private var seasonData: ItemUserData?
    #if os(tvOS)
    private enum Place { case menu, playlists, naming, collections, namingCollection, rating, file }
    @State private var place = Place.menu
    #endif

    private var playable: Bool { CatalogPresentation.offersPlayback(item) }

    var body: some View {
        #if os(tvOS)
        TVPanel(title) {
            switch place {
            case .menu: menu
            case .playlists: PlaylistRows(item: item, added: added) { place = .naming }
            case .naming: NewPlaylistRows(item: item, added: added)
            case .collections: PlaylistRows(item: item, collections: true, added: added) { place = .namingCollection }
            case .namingCollection: NewPlaylistRows(item: item, collections: true, added: added)
            case .rating: ratings
            case .file: FileFacts(item: item)
            }
        }
        .id(place)
        .onExitCommand { if place == .menu { dismiss() } else { place = place == .naming ? .playlists : place == .namingCollection ? .collections : .menu } }
        .task { await askCollections() }
        #else
        NavigationStack {
            // For translators: a menu with what else can be done with this title.
            SettingsPage(title: tr("More")) { menu }
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { dismiss() } } }
        }
        .environment(\.playingBarsHeight, 0)
        .presentationDetents([.medium, .large])
        .task { await askCollections() }
        #endif
    }

    private func askCollections() async {
        // Not shown: Jellyfin item types.
        guard ["Movie", "Series", "Video"].contains(item.type), let account = app.account, let client = app.client else { return }
        managesCollections = await client.managesCollections(account: account)
    }

    #if os(tvOS)
    private var title: String {
        switch place {
        // For translators: a menu with what else can be done with this title.
        case .menu: return tr("More")
        case .playlists: return tr("Add to playlist")
        case .naming: return tr("New playlist")
        case .collections: return tr("Add to collection")
        case .namingCollection: return tr("New collection")
        // For translators: a button and the heading of its page: say whether you liked this title.
        case .rating: return tr("Rate")
        case .file: return tr("File details")
        }
    }
    #endif

    @ViewBuilder private var menu: some View {
        #if os(tvOS)
        titleMenu
        if let season { SettingsBlock(season.name) { seasonMenu(season) } }
        #else
        SettingsBlock { titleMenu }
        if let season { SettingsBlock(season.name) { seasonMenu(season) } }
        #endif
    }

    @ViewBuilder private func seasonMenu(_ season: MediaItem) -> some View {
        let watched = seasonData?.played ?? season.isWatched, favorite = seasonData?.isFavorite ?? season.userData.isFavorite
        SettingsButton(watched ? tr("Mark season unwatched") : tr("Mark season watched")) {
            change(season, watched: true) { client, account in try await client.played(account: account, itemID: season.id, value: !watched, at: Date()) }
        }
        SettingsButton(favorite ? tr("Remove season from favorites") : tr("Add season to favorites")) {
            change(season, watched: false) { client, account in try await client.favorite(account: account, itemID: season.id, value: !favorite) }
        }
        #if os(iOS)
        SettingsButton(tr("Download season")) { dismiss(); downloadSeason() }
        #endif
        if let note { SettingsNote(note) }
    }

    private func change(_ season: MediaItem, watched: Bool, _ send: @escaping (JellyfinClient, Account) async throws -> ItemUserData) {
        guard !busy, let account = app.account, let client = app.client else { return }
        busy = true
        Task {
            defer { busy = false }
            do { seasonData = try await send(client, account); note = nil; app.viewerChanged(itemID: season.id, account: account, watched: watched) }
            catch { note = error.localizedDescription }
        }
    }

    private func playFromTheStart() {
        guard !busy, let account = app.account, let client = app.client else { return }
        busy = true
        Task {
            defer { busy = false }
            do {
                let episodes = try await client.seriesEpisodes(account: account, seriesID: item.id).filter { !$0.isMissing }
                guard let first = episodes.first(where: { ($0.parentIndexNumber ?? 0) > 0 }) ?? episodes.first else { note = tr("There are no episodes to play."); return }
                dismiss()
                try? await Task.sleep(for: .milliseconds(450))
                app.play(first, fromStart: true)
            } catch { note = error.localizedDescription }
        }
    }

    /// Out of Continue watching, and back, in the same row (HOME-32).
    @ViewBuilder private var watchingRow: some View {
        let out = movedOut ?? app.isTakenOut(item)
        // Not shown: Jellyfin item types.
        if out || movedOut != nil || item.isResumable, ["Movie", "Episode", "Video", "MusicVideo"].contains(item.type) {
            SettingsButton(out ? tr("Put back in Continue watching") : tr("Remove from Continue watching")) {
                guard !busy else { return }
                busy = true
                Task {
                    let done = out ? await app.putBackInWatching(item) : await app.takeOutOfWatching(item)
                    if done { movedOut = !out }
                    note = done && out ? nil : app.watchingNote?.text
                    app.watchingNote = nil
                    busy = false
                }
            }
        }
    }

    private var ratingLabel: String? {
        switch rating {
        // For translators: what the viewer said about this title, beside "Rate".
        case true?: return tr("Liked")
        case false?: return tr("Not for me")
        case nil: return nil
        }
    }

    @ViewBuilder private var titleMenu: some View {
        #if os(iOS)
        if fromStart { SettingsButton(tr("Play from start")) { dismiss(); Task { try? await Task.sleep(for: .milliseconds(450)); app.play(item, fromStart: true) } } }
        #endif
        if let trailer { TrailerButton(trailer: trailer, row: true) }
        if playAll { SettingsButton(tr("Play all from episode 1"), action: playFromTheStart) }
        #if os(tvOS)
        SettingsButton(tr("Add to playlist"), opens: true) { place = .playlists }
        if managesCollections { SettingsButton(tr("Add to collection"), opens: true) { place = .collections } }
        // For translators: a button and the heading of its page: say whether you liked this title.
        SettingsButton(tr("Rate"), value: ratingLabel, opens: true) { place = .rating }
        #else
        SettingsLink(tr("Add to playlist")) { SettingsPage(title: tr("Add to playlist")) { PlaylistRows(item: item, added: added) }.navigationBarTitleDisplayMode(.inline) }
        if managesCollections {
            SettingsLink(tr("Add to collection")) { SettingsPage(title: tr("Add to collection")) { PlaylistRows(item: item, collections: true, added: added) }.navigationBarTitleDisplayMode(.inline) }
        }
        // For translators: a button and the heading of its page: say whether you liked this title.
        SettingsLink(tr("Rate"), value: ratingLabel) { SettingsPage(title: tr("Rate")) { ratings }.navigationBarTitleDisplayMode(.inline) }
        #endif
        watchingRow
        if SubtitleDownloadOffer.offered(item) { SettingsButton(tr("Find subtitles")) { dismiss(); findSubtitles() } }
        // SYN-11: live and infinite sources have no shared timeline to watch together.
        // Not shown: Jellyfin item types.
        if let target, !["TvChannel", "Program"].contains(target.type) { SettingsButton(tr("Watch together")) { dismiss(); watchTogether() } }
        #if os(iOS)
        // For translators: a button: send a link to this title to somebody.
        if let link { ShareLink(item: link, subject: Text(name), message: Text(name)) { SettingsRowText(title: tr("Share")) }.foregroundStyle(.primary) }
        #endif
        if playable, !item.mediaSources.isEmpty {
            #if os(tvOS)
            SettingsButton(tr("File details"), opens: true) { place = .file }
            #else
            SettingsLink(tr("File details")) { SettingsPage(title: tr("File details")) { FileFacts(item: item) }.navigationBarTitleDisplayMode(.inline) }
            #endif
        }
        if let note { SettingsNote(note) }
    }

    @ViewBuilder private var ratings: some View {
        SettingsBlock {
            SettingsButton(tr("I like it")) { rate(true) }
            SettingsButton(tr("Not for me")) { rate(false) }
            SettingsButton(tr("No rating")) { rate(nil) }
            if let note { SettingsNote(note) } else { SettingsNote(tr("Your server uses it for what it suggests to you.")) }
        }
    }

    private func rate(_ likes: Bool?) {
        guard let account = app.account, let client = app.client else { return }
        Task {
            do {
                try await client.rate(account: account, itemID: item.id, likes: likes)
                rating = likes; note = nil
                switch likes {
                case true?: added(tr("You like this."))
                case false?: added(tr("Marked not for you."))
                case nil: added(tr("Rating removed."))
                }
            } catch { note = sentences([tr("Couldn't save your rating."), error.localizedDescription]) }
        }
    }

    private func added(_ words: String) {
        note = words
        #if os(tvOS)
        place = .menu
        #else
        AccessibilityNotification.Announcement(words).post()
        #endif
    }

    #if os(iOS)
    private var name: String { item.type == "Episode" ? [item.seriesName, item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ") : item.displayEpisodeTitle }
    private var link: URL? {
        guard let account = app.account else { return nil }
        let base = account.server.url.absoluteString
        return URL(string: "\(base.hasSuffix("/") ? String(base.dropLast()) : base)/web/#/details?id=\(item.id)&serverId=\(account.server.id)")
    }
    #endif
}

/// The viewer's playlists, or the server's collections.
private struct PlaylistRows: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    var collections = false
    let added: (String) -> Void
    /// Apple TV: opens the naming step in the same panel.
    var name: (() -> Void)?
    @State private var lists: [MediaItem]?
    @State private var note: String?

    var body: some View {
        SettingsBlock {
            #if os(tvOS)
            SettingsButton(collections ? tr("New collection") : tr("New playlist"), opens: true) { name?() }
            #else
            SettingsLink(collections ? tr("New collection") : tr("New playlist")) { SettingsPage(title: collections ? tr("New collection") : tr("New playlist")) { NewPlaylistRows(item: item, collections: collections, added: added) }.navigationBarTitleDisplayMode(.inline) }
            #endif
            ForEach(lists ?? []) { list in SettingsButton(list.name) { add(to: list) } }
            if let note { SettingsNote(note) } else if lists == nil { SettingsNote(tr("Loading…")) }
        }
        .task {
            guard lists == nil, let account = app.account, let client = app.client else { return }
            do { lists = collections ? try await client.collections(account: account) : try await client.videoPlaylists(account: account) }
            catch { lists = []; note = sentences([collections ? tr("Couldn't read the collections.") : tr("Couldn't read your playlists."), error.localizedDescription]) }
        }
    }

    private func add(to list: MediaItem) {
        guard let account = app.account, let client = app.client else { return }
        Task {
            var outcome = "ok"
            if collections {
                do { try await client.addToCollection(account: account, collection: list.id, item: item.id) }
                catch ClientError.server(403) { outcome = "denied" } catch { outcome = "failed" }
            } else { outcome = await client.addToPlaylist(account: account, playlist: list.id, items: [item.id]).outcome; app.playlistChanged(list.id, account: account) }
            switch outcome {
            case "ok": added(tr("Added to {list}.", ["list": list.name]))
                #if os(iOS)
                dismiss()
                #endif
            case "denied": note = tr("Your account can't change this on the server.")
            default: note = tr("Couldn't add it to {list}. Try again.", ["list": list.name])
            }
        }
    }
}

private struct NewPlaylistRows: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    var collections = false
    let added: (String) -> Void
    @State private var name = ""
    @State private var note: String?
    @State private var saving = false

    var body: some View {
        SettingsBlock {
            // For translators: what a new playlist or collection will be called.
            TextField(tr("Name"), text: $name)
                .onSubmit(create)
                #if os(tvOS)
                .padding(.horizontal, TVRow.inset)
                #endif
            // For translators: a button: make the new playlist or collection.
            SettingsButton(tr("Create"), action: create).disabled(saving || name.nilIfBlank == nil)
            SettingsNote(note ?? (collections ? tr("Everyone who can see this title sees the collection.") : tr("Only you can see a new playlist.")))
        }
    }

    private func create() {
        guard !saving, let words = name.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank, let account = app.account, let client = app.client else { return }
        saving = true
        Task {
            defer { saving = false }
            do {
                if collections { try await client.createCollection(account: account, name: words, item: item.id) }
                else { try await client.createVideoPlaylist(account: account, name: words, item: item.id) }
                added(tr("Added to {list}.", ["list": words]))
                #if os(iOS)
                dismiss()
                #endif
            } catch { note = sentences([collections ? tr("Couldn't make the collection.") : tr("Couldn't make the playlist."), error.localizedDescription]) }
        }
    }
}

/// File, picture, sound and subtitle facts: what a viewer checks when something won't play well.
struct FileFacts: View {
    let item: MediaItem

    var body: some View {
        let source = item.mediaSources.first
        let streams = source?.mediaStreams ?? []
        let audio = streams.filter { $0.type == "Audio" }, subtitles = streams.filter { $0.type == "Subtitle" }
        SettingsBlock {
            if let name = source?.name?.nilIfBlank { SettingsFact(tr("Name"), name, reads: true) }
            // For translators: the file format that holds the picture and sound, such as MKV.
            if let container = source?.container?.uppercased().nilIfBlank { SettingsFact(tr("Container"), container, reads: true) }
            if let video = streams.first(where: { $0.type == "Video" }) { SettingsFact(tr("Video"), video.label, reads: true) }
            if let bitrate = source?.bitrate, bitrate > 0 { SettingsFact(tr("Bitrate"), tr("{n} Mbps", ["n": decimal(Double(bitrate) / 1_000_000, places: 1, fixed: true)]), reads: true) }
            if !audio.isEmpty { SettingsFact(tr("Audio"), PlaybackTrackLabels.labels(audio).joined(separator: "\n"), reads: true) }
            // A file can carry dozens of subtitle tracks; each long list is read down in steps.
            let words = PlaybackTrackLabels.labels(subtitles)
            ForEach(Array(stride(from: 0, to: words.count, by: 10)), id: \.self) { start in
                SettingsFact(start == 0 ? tr("Subtitles") : tr("More subtitles"), words[start..<min(start + 10, words.count)].joined(separator: "\n"), reads: true)
            }
        }
    }
}

#if os(iOS)
/// A small icon with its word under it, in a row under Play.
struct TitleIconLabel: LabelStyle {
    var on = false
    /// The watched mark: the whole circle turns amber.
    var disc = false
    @Environment(\.dynamicTypeSize) private var textSize
    func makeBody(configuration: Configuration) -> some View {
        if textSize.isAccessibilitySize {
            // The largest type has no room for words under icons: each action is a line of its own.
            HStack(spacing: 14) {
                configuration.icon.foregroundStyle(on ? Theme.amber : .primary)
                configuration.title
            }
            .look(.body).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(Rectangle())
        } else {
            VStack(spacing: DesignTokens.roundButtonLabelGap) {
                configuration.icon.symbolRenderingMode(.monochrome).font(.system(size: 20, weight: .medium))
                    .frame(width: DesignTokens.roundButton, height: DesignTokens.roundButton)
                    .foregroundStyle(on ? (disc ? Theme.onAmber : Theme.amber) : Theme.text)
                    .background(Circle().fill(on && disc ? Theme.amber : Theme.quietButton))
                ViewThatFits(in: .horizontal) {
                    configuration.title.lineLimit(1).fixedSize().padding(.horizontal, -6)
                    configuration.title.lineLimit(2).multilineTextAlignment(.center)
                }
                .look(.small).foregroundStyle(Theme.muted)
            }
            .padding(.top, 8).frame(minWidth: 72, maxWidth: .infinity, minHeight: 60, alignment: .top).contentShape(Rectangle())
        }
    }
}

extension View {
    func titleIcon(on: Bool = false, disc: Bool = false) -> some View { labelStyle(TitleIconLabel(on: on, disc: disc)).buttonStyle(.plain) }
}
#endif
