// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// What a download's row and its title page say about it, in plain words (OFF-03b: no invented totals).
enum DownloadWords {
    static func bytes(_ value: Int64) -> String {
        let kib = 1024.0
        let amount = max(0, value)
        // The limit's steps are round in these units: 20 GB, not 21.47.
        if Double(amount) >= kib * kib * kib {
            return tr("{size} GB", ["size": decimal(Double(amount) / (kib * kib * kib), places: 1)])
        }
        if Double(amount) >= kib * kib {
            return tr("{size} MB", ["size": decimal(Double(amount) / (kib * kib), places: 1)])
        }
        if Double(amount) >= kib {
            return tr("{size} KB", ["size": counted(Int((Double(amount) / kib).rounded()))])
        }
        return tr("{size} bytes", ["size": counted(amount)])
    }

    static func state(_ entry: OfflineEntry, _ progress: DownloadProgress?, wifiOnly: Bool) -> String {
        switch entry.job.phase {
        case .queued: return tr("Waiting to download")
        case .waitingNetwork: return wifiOnly && !entry.job.cellularAllowed ? tr("Waiting for Wi-Fi") : tr("Waiting for a connection")
        case .waitingStorage: return tr("Waiting for storage space")
        case .preparing: return tr("Preparing")
        case .transferring:
            guard let progress else { return tr("Downloading") }
            if let percent = progress.percent {
                if let total = progress.total {
                    return tr("Downloading") + " · " + tr("{percent}% of {size}", ["percent": percent, "size": bytes(total)])
                }
                return tr("Downloading") + " · " + tr("{percent}%", ["percent": percent])
            }
            return progress.received > 0 ? tr("Downloading") + " · " + bytes(progress.received) : tr("Downloading")
        case .verifying: return tr("Checking the download")
        case .ready: return tr("Downloaded") + " · " + bytes(entry.committedBytes())
        case .paused: return entry.job.pausedByCap ? tr("Paused: over the storage limit") : tr("Paused")
        case .failed: return failure(entry.job.failure)
        case .missing: return tr("The downloaded file is gone from this device")
        case .deleting: return tr("Deleting")
        }
    }

    /// Never a raw reason code.
    static func failure(_ reason: String?) -> String {
        switch reason {
        case "needs-password": return tr("Enter your password to download from this server")
        case "denied", "http-403": return tr("The server doesn't allow this download")
        case "http-404": return tr("The server no longer has this title")
        case "storage": return tr("Not enough storage space to finish")
        case "short": return tr("The server's conversion ended early")
        case "length", "verify", "unreadable", "empty": return tr("The download didn't arrive whole")
        default: return tr("The download stopped")
        }
    }

    static func subtitle(_ entry: OfflineEntry) -> String {
        var parts: [String] = []
        if entry.kind == .audio {
            if let artist = entry.labels.artist { parts.append(artist) }
            if let album = entry.labels.album { parts.append(album) }
        } else if entry.kind == .episode {
            if let series = entry.labels.seriesName { parts.append(series) }
            if let s = entry.labels.seasonNumber, let e = entry.labels.episodeNumber {
                // For translators: season and episode on a card, as short as it can be.
                parts.append(tr("S{season} E{episode}", ["season": s, "episode": e]))
            }
        } else if let year = entry.labels.year { parts.append(String(year)) }
        parts.append(entry.qualityLabel)
        return parts.joined(separator: " · ")
    }
}

#if os(iOS)
/// OFF-04: opens with no server, groups what's ready, in flight and stopped, and holds the storage settings.
struct DownloadsView: View {
    @EnvironmentObject private var app: AppModel
    var body: some View { DownloadsList(downloads: app.downloads) }
}

/// Downloads' place: the last card of Libraries, always there, saying what is saved or on its way.
struct DownloadsTile: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var downloads: Downloads

    var body: some View {
        Button { app.showingDownloads = true } label: {
            Color.clear.aspectRatio(16 / 9, contentMode: .fit).frame(maxWidth: .infinity)
                .background(Theme.surface)
                .overlay(alignment: .topTrailing) { Image(systemName: "arrow.down.to.line").font(.system(size: 24, weight: .regular)).foregroundStyle(Theme.muted).padding(14) }
                .overlay(alignment: .bottomLeading) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(tr("Downloads")).look(.button)
                        Text(state).look(.small).foregroundStyle(Theme.muted).lineLimit(2)
                    }.padding(12)
                }
                .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore).accessibilityLabel(commas([tr("Downloads"), state])).accessibilityAddTraits(.isButton)
    }

    private var state: String {
        guard let account = app.account else { return tr("Nothing saved yet") }
        let groups = downloads.manifest(account).map(DownloadGroup.groups) ?? []
        let moving = groups.filter { $0.section == .active }.count
        if moving > 0 {
            // For translators: {n} downloads are currently downloading or queued.
            return trn(moving, "{n} on its way", "{n} on their way")
        }
        let ready = groups.filter { $0.section == .ready }.count
        if ready == 0 { return tr("Nothing saved yet") }
        // For translators: {n} titles are on this device.
        return trn(ready, "{n} saved", "{n} saved") + " · " + DownloadWords.bytes(downloads.usage(account).used)
    }
}

/// Observes the engine directly, so a progress tick redraws only download views.
private struct DownloadsList: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var downloads: Downloads
    @State private var asking: OfflineEntry?
    @State private var askingCollection: DownloadGroup?
    /// Albums and playlists whose tracks show below their row.
    @State private var open: Set<String> = []

    private var account: Account? { app.account }
    private var entries: [OfflineEntry] { downloads.entries(account) }
    /// MUS-10: one line per album or playlist, a track two of them hold under each; every other download on its own line.
    private var groups: [DownloadGroup] { downloads.manifest(account).map(DownloadGroup.groups) ?? [] }

    var body: some View {
        LookForm {
            if !downloads.networkUp {
                Section { Label(tr("You're offline. Your downloads still play."), systemImage: "wifi.slash").foregroundStyle(Theme.muted) }
            }
            ForEach(downloads.kept.filter { $0.accountKey == account?.key }) { notice in
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(tr("Server progress kept")).look(.button)
                        Text(notice.title.map { tr("{title} was watched somewhere else too, so the server's place was kept instead of this device's.", ["title": $0]) }
                            ?? tr("A download was watched somewhere else too, so the server's place was kept instead of this device's."))
                            .look(.facts).foregroundStyle(Theme.muted)
                        Button(tr("OK")) { downloads.dismissKept(notice) }.padding(.top, 4)
                    }
                }
            }
            if let account, downloads.passwordNeeded.contains(account.key) { PasswordRow(account: account) }
            if entries.isEmpty {
                Section {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(tr("No downloads yet")).look(.button)
                        // For translators: Download is the button of that name.
                        Text(tr("Open a movie, a show, an album or a playlist and choose Download to play it without a connection."))
                            .look(.facts).foregroundStyle(Theme.muted)
                    }
                    .padding(.vertical, 6)
                }
            }
            let all = groups
            ForEach([DownloadGroup.Section.active, .ready, .stopped], id: \.self) { section in
                let lines = all.filter { $0.section == section }
                if !lines.isEmpty { Section(sectionTitle(section)) { ForEach(lines) { group($0) } } }
            }
            if let account { StorageSection(account: account, downloads: downloads) }
        }
        .settingsTitle(tr("Downloads"), inline: false)
        .confirmationDialog(asking.map { tr("Delete {title}?", ["title": $0.labels.title]) } ?? "", isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), titleVisibility: .visible) {
            Button(tr("Delete download"), role: .destructive) { if let account, let e = asking { downloads.delete(account, e.id) }; asking = nil }
            Button(tr("Cancel"), role: .cancel) { asking = nil }
        } message: {
            Text(tr("It's removed from this device. You can download it again later."))
        }
        .confirmationDialog(askingCollection.map(collectionQuestion) ?? "", isPresented: Binding(get: { askingCollection != nil }, set: { if !$0 { askingCollection = nil } }), titleVisibility: .visible) {
            Button(tr("Delete"), role: .destructive) {
                if let account, let id = askingCollection?.collection?.id { downloads.deleteCollection(account, id) }
                askingCollection = nil
            }
            Button(tr("Cancel"), role: .cancel) { askingCollection = nil }
        }
    }

    private func sectionTitle(_ section: DownloadGroup.Section) -> String {
        switch section {
        case .active: return tr("Downloading")
        case .ready: return tr("Ready to play")
        // For translators: section heading for paused or failed downloads.
        case .stopped: return tr("Stopped")
        }
    }

    private func savedTracks(_ ready: Int, _ total: Int) -> String {
        // For translators: {n} is all the tracks, {ready} those that are downloaded.
        trn(total, "{ready} of {n} track", "{ready} of {n} tracks", ["ready": ready])
    }

    /// An album or playlist row's Delete removes its tracks, except any another album or playlist still holds.
    private func collectionQuestion(_ group: DownloadGroup) -> String {
        let title = group.collection?.title ?? ""
        return group.section == .ready
            ? tr("Delete {title} from this device? You can still stream it from your server.", ["title": title])
            : tr("Stop downloading {title} and delete what's saved so far?", ["title": title])
    }

    @ViewBuilder private func group(_ group: DownloadGroup) -> some View {
        if let collection = group.collection, let progress = group.progress {
            collectionRow(group, collection, progress)
            if open.contains(collection.id) {
                ForEach(group.tracks, id: \.id) { row($0, parent: collection.id).padding(.leading, 24) }
            }
        } else {
            row(group.entry)
        }
    }

    @ViewBuilder private func collectionRow(_ group: DownloadGroup, _ collection: OfflineCollection, _ progress: OfflineCollectionProgress) -> some View {
        let status = account.flatMap { a in MusicDownloadWords.status(downloads.manifest(a), collectionID: collection.id, progress: { downloads.progress(a, $0) }, networkUp: downloads.networkUp) }
        let isOpen = open.contains(collection.id)
        VStack(alignment: .leading, spacing: 8) {
        HStack(alignment: .top, spacing: 12) {
            LocalArtwork(url: account.flatMap { downloads.savedArt($0.key, group.entry) }, symbol: "square.stack")
                .frame(width: 72, height: 72).clipShape(RoundedRectangle(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 4) {
                Text(collection.title).look(.button).lineLimit(2)
                Text([collection.artist, collection.kind == .album ? tr("Album") : tr("Playlist")].compactMap { $0 }.joined(separator: " · "))
                    .look(.small).foregroundStyle(Theme.muted)
                Group {
                    if group.section == .ready {
                        let count = progress.absent > 0
                            ? savedTracks(progress.ready, progress.tracks)
                            : trn(progress.ready, "{n} track", "{n} tracks")
                        Text(count + " · " + DownloadWords.bytes(progress.readyBytes))
                    } else {
                        Text(status?.text ?? savedTracks(progress.ready, progress.tracks))
                    }
                }
                .look(.small).foregroundStyle(progress.phase == "failed" ? Color.red : Theme.muted)
                if let fraction = status?.fraction, group.section != .ready { ProgressView(value: fraction) }
            }
        }
        // The row's actions get the row's whole width, each on one line (beside the art they broke mid-word on a phone).
        if let account {
            ViewThatFits(in: .horizontal) {
                collectionActions(group, collection, progress, account: account, isOpen: isOpen, style: .titleAndIcon)
                collectionActions(group, collection, progress, account: account, isOpen: isOpen, style: .iconOnly)
            }
        }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
        .onTapGesture { if progress.ready > 0, let account { play(group.entry, account: account, collection: collection.id) } }
        .swipeActions { Button(tr("Delete"), role: .destructive) { askingCollection = group } }
    }

    private enum ActionStyle { case titleAndIcon, iconOnly }

    @ViewBuilder private func collectionActions(_ group: DownloadGroup, _ collection: OfflineCollection, _ progress: OfflineCollectionProgress,
                                                account: Account, isOpen: Bool, style: ActionStyle) -> some View {
        let content = HStack(spacing: 10) {
            if progress.ready > 0 {
                Button { play(group.entry, account: account, collection: collection.id) } label: { Label(tr("Play"), systemImage: "play.fill") }
                    .accessibilityIdentifier("downloads:play:\(collection.id)")
            }
            Button { if isOpen { open.remove(collection.id) } else { open.insert(collection.id) } } label: {
                Label(isOpen ? tr("Hide tracks") : tr("Show tracks"), systemImage: isOpen ? "chevron.up" : "chevron.down")
            }
            Button(role: .destructive) { askingCollection = group } label: { Label(tr("Delete"), systemImage: "trash") }
        }
        .buttonStyle(.bordered).controlSize(.small).look(.small).lineLimit(1).fixedSize()
        switch style {
        case .titleAndIcon: content.labelStyle(.titleAndIcon)
        case .iconOnly: content.labelStyle(.iconOnly)
        }
    }

    /// Music goes to the music player, in the album or playlist it was downloaded with; a film or episode to the video player.
    private func play(_ entry: OfflineEntry, account: Account, collection: String? = nil) {
        if entry.kind == .audio {
            guard let play = MusicDownloadWords.play(owner: account.key, manifest: downloads.manifest(account), entry: entry, collectionID: collection,
                                                     art: { downloads.savedArt(account.key, $0) }) else { return }
            app.music.request(play)
            // Now playing opens once the queue took it; a "Replace the queue?" question comes first when there is one.
            Task { await app.music.settle(); if app.music.prompt == nil, app.music.hasQueue { app.music.showingNowPlaying = true } }
            return
        }
        if let media = downloads.local(account.key, entry) { app.playLocal(media) }
    }

    @ViewBuilder private func row(_ entry: OfflineEntry, parent: String? = nil) -> some View {
        let progress = account.flatMap { downloads.progress($0, entry.id) }
        HStack(alignment: .top, spacing: 12) {
            LocalArtwork(url: account.flatMap { localArt($0, entry) }, symbol: entry.kind == .audio ? "music.note" : "film")
                .frame(width: entry.kind == .audio ? 54 : 96, height: 54).clipShape(RoundedRectangle(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 4) {
                Text(entry.labels.title).look(.button).lineLimit(2)
                Text(DownloadWords.subtitle(entry)).look(.small).foregroundStyle(Theme.muted)
                Text(DownloadWords.state(entry, progress, wifiOnly: downloads.wifiOnly(account)))
                    .look(.small).foregroundStyle(entry.job.phase == .failed || entry.job.phase == .missing ? Color.red : Theme.muted)
                if entry.job.phase == .transferring {
                    if let p = progress?.percent { ProgressView(value: Double(p), total: 100) } else { ProgressView().progressViewStyle(.linear) }
                }
                if entry.job.phase == .ready, let summary = entry.notDownloadedSummary {
                    Text(summary).look(.small).foregroundStyle(Theme.muted)
                }
                actions(entry, parent: parent).padding(.top, 2)
            }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
        .onTapGesture { if entry.job.phase == .ready, let account { play(entry, account: account, collection: parent) } }
        .swipeActions { Button(tr("Delete"), role: .destructive) { asking = entry } }
    }

    @ViewBuilder private func actions(_ entry: OfflineEntry, parent: String? = nil) -> some View {
        if let account {
            HStack(spacing: 10) {
                switch entry.job.phase {
                case .ready:
                    Button { play(entry, account: account, collection: parent) } label: { Label(tr("Play"), systemImage: "play.fill") }
                case .paused:
                    Button { downloads.resume(account, entry.id) } label: { Label(tr("Resume"), systemImage: "arrow.down.circle") }
                case .failed where entry.job.failure == "needs-password":
                    EmptyView()
                case .failed:
                    Button { downloads.retry(account, entry.id) } label: { Label(tr("Retry"), systemImage: "arrow.clockwise") }
                case .missing:
                    Button { downloads.redownload(account, entry.id) } label: { Label(tr("Download again"), systemImage: "arrow.down.circle") }
                case .deleting:
                    EmptyView()
                default:
                    Button { downloads.pause(account, entry.id) } label: { Label(tr("Pause"), systemImage: "pause.fill") }
                    // OFF-06a: offered only on a metered network, and only for this download.
                    if entry.job.phase == .waitingNetwork, downloads.networkUp, downloads.networkExpensive, !entry.job.cellularAllowed {
                        Button { downloads.setCellular(account, entry.id, true) } label: { Label(tr("Use mobile data"), systemImage: "antenna.radiowaves.left.and.right") }
                    }
                }
                if entry.job.phase != .deleting {
                    Button(role: .destructive) { asking = entry } label: { Label(tr("Delete"), systemImage: "trash") }
                }
            }
            .buttonStyle(.bordered).controlSize(.small).look(.small)
        }
    }

    private func localArt(_ account: Account, _ entry: OfflineEntry) -> URL? {
        guard let art = entry.resources.first(where: { $0.role == .artwork && $0.complete }) else { return nil }
        return OfflineFiles(accountKey: account.key).resourceURL(entry.id, art)
    }
}

private struct PasswordRow: View {
    @EnvironmentObject private var app: AppModel
    let account: Account
    @State private var password = ""
    @State private var working = false
    @State private var wrong = false

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 8) {
                Text(tr("Password needed")).look(.button)
                Text(tr("This server has Quick Connect turned off, so downloads need your password once to get their own sign-in. It isn't stored."))
                    .look(.facts).foregroundStyle(Theme.muted)
                SecureField(tr("Password for {user}", ["user": account.username]), text: $password).textContentType(.password)
                if wrong { Text(tr("That password didn't work.")).look(.small).foregroundStyle(.red) }
                Button(working ? tr("Checking…") : tr("Continue")) {
                    working = true
                    Task { wrong = !(await app.downloads.providePassword(account, password)); working = false; if !wrong { password = "" } }
                }
                .disabled(password.isEmpty || working)
            }
        }
    }
}

/// Settings' Downloads group: when they may run, how much room they may take, and what is saved.
struct DownloadSettingsRows: View {
    let account: Account
    @ObservedObject var downloads: Downloads
    @State private var askingAll = false
    @State private var asking: OfflineCleanPreview?

    var body: some View {
        let usage = downloads.usage(account)
        let saved = !downloads.entries(account).isEmpty
        // The current limit is always a selected option, even when it isn't one of the steps.
        let cap = usage.cap ?? offlineStartingCap(storageBytes: OfflineFiles.totalBytes()) ?? OFFLINE_CAP_STEPS[2]
        SettingsBlock {
            SettingsToggle(tr("Download over Wi-Fi only"), isOn: Binding(get: { downloads.wifiOnly(account) }, set: { downloads.setWifiOnly(account, $0) }))
            SettingsChoice(tr("Most space downloads may use"),
                           note: sentences([
                               saved ? tr("{size} used now.", ["size": DownloadWords.bytes(usage.used)]) : tr("Nothing saved yet."),
                               OfflineFiles.freeBytes().map { tr("{size} free on this device.", ["size": DownloadWords.bytes($0)]) },
                           ].compactMap { $0 }),
                           selection: Binding(get: { cap }, set: { downloads.setCap(account, $0) }),
                           options: Array(Set(OFFLINE_CAP_STEPS + [cap])).sorted().map { ($0, DownloadWords.bytes($0)) })
        }
        SettingsBlock {
            SettingsLink(tr("Your downloads")) { DownloadsView() }
            // Each question sits on its own row: a list hands a section's question to every row in it.
            if let watched = downloads.watched(account) {
                SettingsButton(tr("Remove what you've watched"), value: DownloadWords.bytes(watched.bytes)) { asking = watched }
                    .confirmationDialog(tr("Remove what you've watched?"), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), titleVisibility: .visible, presenting: asking) { watched in
                        Button(tr("Remove"), role: .destructive) { for id in watched.entryIds { downloads.delete(account, id) } }
                        Button(tr("Cancel"), role: .cancel) {}
                    } message: { watched in
                        Text(tr("This frees {size}: {titles}.", ["size": DownloadWords.bytes(watched.bytes), "titles": listed(watched.titles)]))
                    }
            }
            if saved {
                SettingsButton(tr("Delete all downloads"), role: .destructive) { askingAll = true }
                    .confirmationDialog(tr("Delete all downloads?"), isPresented: $askingAll, titleVisibility: .visible) {
                        Button(tr("Delete all"), role: .destructive) { downloads.deleteAll(account) }
                        Button(tr("Cancel"), role: .cancel) {}
                    } message: {
                        Text(tr("Everything downloaded for {user} is removed from this device.", ["user": account.username]))
                    }
            }
        }
    }
}

private struct StorageSection: View {
    let account: Account
    @ObservedObject var downloads: Downloads

    var body: some View {
        let usage = downloads.usage(account)
        Section {
            LabeledContent(tr("Used by downloads"), value: DownloadWords.bytes(usage.used))
            if let free = OfflineFiles.freeBytes() { LabeledContent(tr("Free on this device"), value: DownloadWords.bytes(free)) }
        } header: { Text(tr("Storage")) } footer: {
            Text(tr("Downloads never remove each other to make room. Wi-Fi only and the most space they may use are in Settings, under Downloads."))
        }
        // OFF-10: Apple's converted-download packages keep the address they came from, including the download-only
        // sign-in in it (observed in .movpkg playlists). Say so plainly, and how it ends.
        if downloads.entries(account).contains(where: { $0.preset != .original }) {
            Section {
                Text(tr("Compatible downloads keep a download-only sign-in inside their files, so anyone who copies them off this device could use it to reach your server until it ends. Signing out of this account ends it and deletes your downloads."))
                    .look(.note).foregroundStyle(.secondary)
            } header: { Text(tr("Privacy")) }
        }
    }
}

struct LocalArtwork: View {
    let url: URL?
    var symbol = "film"
    var body: some View {
        if let url, let image = UIImage(contentsOfFile: url.path) {
            Image(uiImage: image).resizable().scaledToFill()
        } else {
            Theme.surface.overlay(Image(systemName: symbol).foregroundStyle(Theme.muted))
        }
    }
}

/// The title page's download control (OFF-04a): Download where it can, then the download's own state in its place.
struct DownloadControl: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    var body: some View { DownloadControlBody(downloads: app.downloads, item: item) }
}

private struct DownloadControlBody: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var downloads: Downloads
    let item: MediaItem
    @State private var choosing = false

    var body: some View {
        // Not shown: Jellyfin item types.
        if let account = app.account, ["Movie", "Episode", "Video"].contains(item.type) {
            if let entry = downloads.entry(for: account, itemID: item.id) {
                let words = DownloadWords.state(entry, downloads.progress(account, entry.id), wifiOnly: downloads.wifiOnly(account))
                Menu {
                    switch entry.job.phase {
                    case .paused: Button(tr("Resume download")) { downloads.resume(account, entry.id) }
                    case .failed: Button(tr("Retry download")) { downloads.retry(account, entry.id) }
                    case .missing: Button(tr("Download again")) { downloads.redownload(account, entry.id) }
                    case .ready, .deleting: EmptyView()
                    default: Button(tr("Pause download")) { downloads.pause(account, entry.id) }
                    }
                    if entry.job.phase == .ready { Button(tr("Stream from the server instead")) { app.play(item, stream: true) } }
                    Button(tr("Show in Downloads")) { app.showingDownloads = true }
                    Button(tr("Delete download"), role: .destructive) { downloads.delete(account, entry.id) }
                } label: {
                    Label(entry.job.phase == .ready ? tr("Downloaded") : words, systemImage: entry.job.phase == .ready ? "checkmark.circle.fill" : "arrow.down.circle")
                }
                .menuStyle(.button).titleIcon(on: entry.job.phase == .ready)
                .accessibilityLabel(words)
            } else {
                Button { choosing = true } label: { Label(tr("Download"), systemImage: "arrow.down.circle") }
                    .titleIcon()
                    .sheet(isPresented: $choosing) {
                        QualitySheet(title: item.displayEpisodeTitle, account: account) { try await app.downloads.options(account: account, item: item) }.environmentObject(app)
                    }
            }
        }
    }
}

/// A show's Download: the season on screen, episode by episode (OFF-01).
struct SeasonDownload: View {
    @EnvironmentObject private var app: AppModel
    let season: MediaItem
    let series: String
    @State private var choosing = false

    var body: some View {
        if let account = app.account {
            Button { choosing = true } label: { Label(tr("Download"), systemImage: "arrow.down.circle") }
                .titleIcon()
                .accessibilityLabel(tr("Download {title}", ["title": season.name]))
                .sheet(isPresented: $choosing) {
                    QualitySheet(title: season.name, account: account) { try await app.downloads.options(account: account, series: series, season: season.id) }.environmentObject(app)
                }
        }
    }
}

/// OFF-01/02: scope, quality and storage, before anything is fetched.
struct QualitySheet: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let title: String
    let account: Account
    let load: () async throws -> DownloadOptions
    @State private var options: DownloadOptions?
    @State private var failed = false
    @State private var picked: OfflinePreset?
    /// The titles to fetch: of a season, the episodes that aren't here yet until the viewer picks.
    @State private var chosen: Set<String> = []

    var body: some View {
        NavigationStack {
            LookForm {
                if let options, options.titles.isEmpty {
                    Text(tr("Nothing here to download.")).foregroundStyle(Theme.muted)
                } else if let options {
                    Section {
                        ForEach(options.choices(for: chosen), id: \.preset) { choiceRow($0) }
                    } footer: { footer(options) }
                    if options.titles.count > 1 || options.titles[0].here { episodes(options.titles) }
                } else if failed {
                    Text(tr("Couldn't reach the server to check what can be downloaded.")).foregroundStyle(Theme.muted)
                } else {
                    ProgressView()
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(tr("Cancel")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(tr("Download")) {
                        if let picked, let options {
                            for title in options.titles where chosen.contains(title.item.id) {
                                app.downloads.download(account: account, item: title.item, preset: picked, cellular: false)
                            }
                        }
                        dismiss()
                    }
                    .disabled(!ready)
                }
            }
            .task {
                do {
                    let loaded = try await load()
                    chosen = Set(loaded.titles.filter { !$0.here }.map(\.item.id))
                    picked = loaded.choices(for: chosen).first { $0.refused == nil }?.preset
                    options = loaded
                } catch { failed = true }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private var ready: Bool {
        guard let options, let picked, !chosen.isEmpty else { return false }
        return options.choices(for: chosen).contains { $0.preset == picked && $0.refused == nil }
    }

    private func episodes(_ titles: [DownloadOptions.Title]) -> some View {
        let open = Set(titles.filter { !$0.here }.map(\.item.id))
        return Section {
            ForEach(titles, id: \.item.id) { title in
                let id = title.item.id, on = chosen.contains(id)
                Button { if on { chosen.remove(id) } else { chosen.insert(id) } } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text((title.item.indexNumber.map { "\($0). " } ?? "") + title.item.displayEpisodeTitle).foregroundStyle(title.here ? Theme.muted : Color.primary)
                            if title.here { Text(tr("Already in Downloads")).look(.small).foregroundStyle(Theme.muted) }
                        }
                        Spacer()
                        if !title.here { Image(systemName: on ? "checkmark.circle.fill" : "circle").foregroundStyle(on ? Theme.amber : Theme.muted).accessibilityHidden(true) }
                    }
                }
                .disabled(title.here)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        } header: {
            HStack {
                Text(tr("Episodes"))
                Spacer()
                if open.count > 1 { Button(chosen.isEmpty ? tr("Choose all") : tr("Choose none")) { chosen = chosen.isEmpty ? open : [] }.look(.note).textCase(nil) }
            }
        }
    }

    @ViewBuilder private func choiceRow(_ choice: DownloadOptions.Choice) -> some View {
        let ok = choice.refused == nil
        Button { if ok { picked = choice.preset } } label: {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(name(choice.preset)).foregroundStyle(ok ? Color.primary : Theme.muted)
                    Text(detail(choice)).look(.small).foregroundStyle(Theme.muted)
                }
                Spacer()
                if picked == choice.preset { Image(systemName: "checkmark").foregroundStyle(Theme.amber) }
            }
        }
        .disabled(!ok)
    }

    private func name(_ preset: OfflinePreset) -> String {
        switch preset {
        // For translators: a download's quality: the file as it is on the server.
        case .original: return tr("Original")
        case .video720: return tr("Compatible · up to 720p")
        case .video1080: return tr("Compatible · up to 1080p")
        default: return preset.rawValue
        }
    }

    private func detail(_ choice: DownloadOptions.Choice) -> String {
        if let refused = choice.refused {
            switch refused {
            case "original":
                return chosen.count > 1
                    ? tr("This device can't play all of the original files. Choose Compatible.")
                    : tr("This device can't play the original file. Choose Compatible.")
            case "denied": return tr("Your server account doesn't allow downloads.")
            case "no-conversion-right": return tr("Your server account doesn't allow converting video.")
            case "live": return tr("Live TV can't be downloaded.")
            case "recording-incomplete": return tr("This recording hasn't finished yet.")
            default: return tr("Not available for this title.")
            }
        }
        if chosen.isEmpty { return tr("No episodes chosen") }
        let size: String
        if let bytes = choice.bytes {
            let formatted = DownloadWords.bytes(bytes)
            if !choice.counted {
                size = tr("At least {size}", ["size": formatted])
            } else if choice.exact {
                size = formatted
            } else {
                size = tr("About {size}", ["size": formatted])
            }
        } else {
            size = tr("Size unknown")
        }
        switch choice.preset {
        case .original:
            let note = chosen.count > 1
                ? tr("the files as the server has them")
                : tr("the file as the server has it")
            return size + " · " + note
        default:
            return size + " · " + tr("converted by the server, plays anywhere")
        }
    }

    private func footer(_ options: DownloadOptions) -> some View {
        var lines: [String] = []
        if let free = options.freeBytes {
            lines.append(tr("{size} free on this device.", ["size": DownloadWords.bytes(free)]))
        }
        if let cap = options.capBytes {
            lines.append(tr("Downloads use {used} of their {limit} limit.", [
                "used": DownloadWords.bytes(options.usedBytes),
                "limit": DownloadWords.bytes(cap),
            ]))
        }
        lines.append(app.downloads.wifiOnly(account) ? tr("Downloads wait for Wi-Fi.") : tr("Downloads can use mobile data."))
        return Text(sentences(lines))
    }
}
#else
/// OFF-PD03: Apple TV has no durable download storage.
struct DownloadsUnsupportedView: View {
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "arrow.down.circle").font(.system(size: 64)).foregroundStyle(Theme.muted)
            Text(Downloads.unsupportedText).look(.rowHeading)
            Text(tr("Downloads work on iPhone and iPad.")).foregroundStyle(Theme.muted)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .focusable()
    }
}
#endif
