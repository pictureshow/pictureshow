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
                HStack(spacing: platformValue(tv: 12, touch: 5)) {
                    Text(line)
                    Image(systemName: platformValue(tv: "chevron.forward", touch: "chevron.down")).font(.caption2.weight(.bold)).accessibilityHidden(true)
                }
                #if os(iOS)
                .font(.subheadline).foregroundStyle(Theme.muted)
                .frame(minHeight: 44).contentShape(Rectangle())
                #endif
            }
            #if os(tvOS)
            .buttonStyle(TVQuietStyle())
            .fullScreenCover(isPresented: $open) {
                TVPanel("What to play") {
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
                    SettingsPage(title: "What to play") {
                        ForEach(choice.groups) { group in
                            SettingsBlock(group.title) { SettingsOptionRows(selection: binding(group), options: group.rows, closes: false) }
                        }
                    }
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { open = false } } }
                }
                .presentationDetents([.medium, .large])
            }
            #endif
            .accessibilityLabel("Plays \(line). Change")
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
    let findSubtitles: () -> Void
    let watchTogether: () -> Void
    @State private var note: String?
    @State private var rating: String?
    #if os(tvOS)
    private enum Place { case menu, playlists, naming, rating, file }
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
            case .rating: ratings
            case .file: FileFacts(item: item)
            }
        }
        .id(place)
        .onExitCommand { if place == .menu { dismiss() } else { place = place == .naming ? .playlists : .menu } }
        #else
        NavigationStack {
            SettingsPage(title: "More") { SettingsBlock { menu } }
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
        #endif
    }

    #if os(tvOS)
    private var title: String {
        switch place { case .menu: "More"; case .playlists: "Add to playlist"; case .naming: "New playlist"; case .rating: "Rate"; case .file: "File details" }
    }
    #endif

    @ViewBuilder private var menu: some View {
        #if os(tvOS)
        SettingsButton("Add to playlist", opens: true) { place = .playlists }
        SettingsButton("Rate", value: rating, opens: true) { place = .rating }
        #else
        SettingsLink("Add to playlist") { SettingsPage(title: "Add to playlist") { PlaylistRows(item: item, added: added) }.navigationBarTitleDisplayMode(.inline) }
        SettingsLink("Rate", value: rating) { SettingsPage(title: "Rate") { ratings }.navigationBarTitleDisplayMode(.inline) }
        #endif
        if SubtitleDownloadOffer.offered(item) { SettingsButton("Find subtitles") { dismiss(); findSubtitles() } }
        // SYN-11: live and infinite sources have no shared timeline to watch together.
        if let target, !["TvChannel", "Program"].contains(target.type) { SettingsButton("Watch together") { dismiss(); watchTogether() } }
        #if os(iOS)
        if let link { ShareLink(item: link, subject: Text(name), message: Text(name)) { SettingsRowText(title: "Share") }.foregroundStyle(.primary) }
        #endif
        if playable, !item.mediaSources.isEmpty {
            #if os(tvOS)
            SettingsButton("File details", opens: true) { place = .file }
            #else
            SettingsLink("File details") { SettingsPage(title: "File details") { FileFacts(item: item) }.navigationBarTitleDisplayMode(.inline) }
            #endif
        }
        if let note { SettingsNote(note) }
    }

    @ViewBuilder private var ratings: some View {
        SettingsBlock {
            SettingsButton("I like it") { rate(true, "Liked") }
            SettingsButton("Not for me") { rate(false, "Not for me") }
            SettingsButton("No rating") { rate(nil, nil) }
            if let note { SettingsNote(note) } else { SettingsNote("Your server uses it for what it suggests to you.") }
        }
    }

    private func rate(_ likes: Bool?, _ word: String?) {
        guard let account = app.account, let client = app.client else { return }
        Task {
            do {
                try await client.rate(account: account, itemID: item.id, likes: likes)
                rating = word; note = nil
                added(word.map { $0 == "Liked" ? "You like this." : "Marked not for you." } ?? "Rating removed.")
            } catch { note = "Couldn't save your rating. \(error.localizedDescription)" }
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

private struct PlaylistRows: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    let added: (String) -> Void
    /// Apple TV: opens the naming step in the same panel.
    var name: (() -> Void)?
    @State private var lists: [MediaItem]?
    @State private var note: String?

    var body: some View {
        SettingsBlock {
            #if os(tvOS)
            SettingsButton("New playlist", opens: true) { name?() }
            #else
            SettingsLink("New playlist") { SettingsPage(title: "New playlist") { NewPlaylistRows(item: item, added: added) }.navigationBarTitleDisplayMode(.inline) }
            #endif
            ForEach(lists ?? []) { list in SettingsButton(list.name) { add(to: list) } }
            if let note { SettingsNote(note) } else if lists == nil { SettingsNote("Loading…") }
        }
        .task {
            guard lists == nil, let account = app.account, let client = app.client else { return }
            do { lists = try await client.videoPlaylists(account: account) } catch { lists = []; note = "Couldn't read your playlists. \(error.localizedDescription)" }
        }
    }

    private func add(to list: MediaItem) {
        guard let account = app.account, let client = app.client else { return }
        Task {
            let answer = await client.addToPlaylist(account: account, playlist: list.id, items: [item.id])
            switch answer.outcome {
            case "ok": added("Added to \(list.name).")
                #if os(iOS)
                dismiss()
                #endif
            case "denied": note = "Your account can't change this on the server."
            default: note = "Couldn't add it to \(list.name). Try again."
            }
        }
    }
}

private struct NewPlaylistRows: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    let added: (String) -> Void
    @State private var name = ""
    @State private var note: String?
    @State private var saving = false

    var body: some View {
        SettingsBlock {
            TextField("Name", text: $name)
                .onSubmit(create)
                #if os(tvOS)
                .padding(.horizontal, TVRow.inset)
                #endif
            SettingsButton("Create", action: create).disabled(saving || name.nilIfBlank == nil)
            SettingsNote(note ?? "Only you can see a new playlist.")
        }
    }

    private func create() {
        guard !saving, let words = name.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank, let account = app.account, let client = app.client else { return }
        saving = true
        Task {
            defer { saving = false }
            do {
                try await client.createVideoPlaylist(account: account, name: words, item: item.id)
                added("Added to \(words).")
                #if os(iOS)
                dismiss()
                #endif
            } catch { note = "Couldn't make the playlist. \(error.localizedDescription)" }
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
            if let name = source?.name?.nilIfBlank { SettingsFact("Name", name, reads: true) }
            if let container = source?.container?.uppercased().nilIfBlank { SettingsFact("Container", container, reads: true) }
            if let video = streams.first(where: { $0.type == "Video" }) { SettingsFact("Video", video.label, reads: true) }
            if let bitrate = source?.bitrate, bitrate > 0 { SettingsFact("Bitrate", String(format: "%.1f Mbps", Double(bitrate) / 1_000_000), reads: true) }
            if !audio.isEmpty { SettingsFact("Audio", PlaybackTrackLabels.labels(audio).joined(separator: "\n"), reads: true) }
            // A file can carry dozens of subtitle tracks; each long list is read down in steps.
            let words = PlaybackTrackLabels.labels(subtitles)
            ForEach(Array(stride(from: 0, to: words.count, by: 10)), id: \.self) { start in
                SettingsFact(start == 0 ? "Subtitles" : "More subtitles", words[start..<min(start + 10, words.count)].joined(separator: "\n"), reads: true)
            }
        }
    }
}

#if os(iOS)
/// A small icon with its word under it, in a row under Play.
struct TitleIconLabel: LabelStyle {
    var on = false
    @Environment(\.dynamicTypeSize) private var textSize
    func makeBody(configuration: Configuration) -> some View {
        if textSize.isAccessibilitySize {
            // The largest type has no room for words under icons: each action is a line of its own.
            HStack(spacing: 14) {
                configuration.icon.foregroundStyle(on ? Theme.accent : .primary)
                configuration.title
            }
            .font(.body).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(Rectangle())
        } else {
            VStack(spacing: 5) {
                configuration.icon.symbolRenderingMode(.monochrome).font(.system(size: 21, weight: .regular)).frame(height: 28).foregroundStyle(on ? Theme.accent : .primary)
                ViewThatFits(in: .horizontal) {
                    // "Mark watched" is a hair wider than its fifth of a phone; its neighbours leave the room.
                    configuration.title.lineLimit(1).fixedSize().padding(.horizontal, -6)
                    configuration.title.lineLimit(2).multilineTextAlignment(.center)
                }
                .font(.caption2.weight(.medium)).foregroundStyle(Theme.muted)
            }
            .padding(.top, 8).frame(maxWidth: .infinity, minHeight: 60, alignment: .top).contentShape(Rectangle())
        }
    }
}

extension View {
    func titleIcon(on: Bool = false) -> some View { labelStyle(TitleIconLabel(on: on)).buttonStyle(.plain) }
}
#endif
