// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Everything the detail page shows, loaded together so the page appears whole.
struct DetailContent {
    var item: MediaItem
    /// For a series (or a season/episode opened on its series): its seasons.
    var seasons: [MediaItem] = []
    /// For a series: the next episode to watch.
    var nextUp: MediaItem?
    var episodes: [MediaItem] = []
    /// Children of a collection.
    var children: [MediaItem] = []
    var similar: [MediaItem] = []
    /// CAT-30 and CAT-31: trailers (local first, then online) and extras worth watching.
    var trailers: [TrailerChoice] = []
    var extras: [MediaItem] = []
    /// The catalog revision this was read at: a read from before a stop report landed still shows that stop.
    var readRevision = 0
}

struct DetailView: View {
    @EnvironmentObject private var app: AppModel
    let seed: MediaItem
    @StateObject private var content = Loader<DetailContent>()
    /// PLAY-17: the finished-viewing serial when this page opened; only a later finish is a return to this page.
    @State private var arrival: Int?

    var body: some View {
        Group {
            if let value = content.value {
                // A return from the player shows the stop it just reported until a read after the report replaces it.
                DetailPage(content: app.returnStops.shown(value), finishedLine: arrival.flatMap { app.finishedViewings.line(detailID: seed.id, arrival: $0) })
            } else if case .failed(let message) = content.phase {
                MessageView(symbol: "exclamationmark.triangle", title: "Couldn't open \(seed.name)", message: message, actionTitle: "Try again") { Task { await reload() } }
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .pageBackground()
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .task(id: app.catalogRevision) { await reload() }
        .onAppear { if arrival == nil { arrival = app.finishedViewings.serial } }
        // PLAY-17: the line is for the return from that viewing, not a later visit to this page.
        .onDisappear { app.leftDetail(seed.id) }
    }

    private func reload() async {
        let seed = seed, revision = app.catalogRevision
        await content.load(app: app) { account, client in
            let item = try await client.item(account: account, id: seed.id)
            var result = DetailContent(item: item, readRevision: revision)
            switch item.type {
            case "Series":
                async let seasons = client.seasons(account: account, seriesID: item.id)
                async let next = try? client.nextUp(account: account, seriesID: item.id)
                result.seasons = try await seasons
                result.nextUp = await next?.first
                if result.nextUp?.isMissing != false {
                    result.episodes = try await client.seriesEpisodes(account: account, seriesID: item.id)
                }
            case "Season":
                if let series = item.seriesId { result.seasons = (try? await client.seasons(account: account, seriesID: series)) ?? [item] }
                else { result.seasons = [item] }
                result.episodes = try await client.episodes(account: account, seriesID: item.seriesId ?? item.id, seasonID: item.id)
            case "Episode":
                if let series = item.seriesId {
                    let show = (try? await client.item(account: account, id: series)) ??
                        MediaItem(id: series, name: item.seriesName ?? "All episodes", type: "Series")
                    result.children = [show]
                    if let season = item.seasonId,
                       let list = try? await client.episodes(account: account, seriesID: series, seasonID: season),
                       let index = list.firstIndex(where: { $0.id == item.id }) {
                        result.children += list.dropFirst(index + 1).prefix(20)
                    }
                }
            case "BoxSet":
                result.children = try await client.browsePage(account: account, parentID: item.id, limit: 200, sortBy: "PremiereDate,SortName").items
            default: break
            }
            // CAT-30..32: each row is optional; a failed read leaves its row out rather than failing the page.
            if ["Movie", "Episode", "Video"].contains(item.type),
               let extras = try? await client.playbackExtras(account: account, itemID: item.id) {
                if !extras.chapters.isEmpty { result.item.chapters = extras.chapters }
                result.item.trickplay = extras.trickplay
            }
            let reads = Discovery.detailReads(type: item.type)
            async let local = reads.trailers ? ((try? await client.localTrailers(account: account, itemID: item.id)) ?? []) : []
            async let features = reads.extras ? ((try? await client.specialFeatures(account: account, itemID: item.id)) ?? []) : []
            async let similar = reads.similar ? ((try? await client.similar(account: account, itemID: item.id)) ?? []) : []
            result.trailers = reads.trailers ? Discovery.trailerChoices(local: await local, remote: item.remoteTrailers) : []
            result.extras = Discovery.specialFeatureExtras(await features)
            result.similar = Discovery.moreLikeThis(of: item, similar: await similar)
            return result
        }
    }
}

struct DetailPage: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @EnvironmentObject private var app: AppModel
    let content: DetailContent
    /// PLAY-17: "Finished. You watched {title} to the end." when a viewing that played to its end returned here.
    var finishedLine: String? = nil
    private var item: MediaItem { content.item }
    #if os(tvOS)
    @FocusState private var playFocused: Bool
    #endif
    /// True once the header has scrolled under the navigation bar: the bar then gets its material and the title,
    /// so scrolled text never runs under the status bar unprotected.
    @State private var pastHeader = false
    @State private var findingSubtitles = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                header
                SyncStayBanner(sync: app.syncPlay)
                if item.type == "Season" || item.type == "Series" {
                    SeasonBrowser(series: item, seasons: content.seasons, initialSeasonID: item.type == "Season" ? item.id : (content.nextUp?.seasonId))
                }
                if item.type == "Episode", let show = content.children.first {
                    Shelf(title: seasonHeading, items: content.children, wide: true, captions: [show.id: "All episodes"])
                } else if !content.children.isEmpty {
                    if item.type == "BoxSet" {
                        LibraryPlayActions(library: item, query: LibraryGridModel(library: item).query)
                            .padding(.horizontal, Theme.gutter)
                    }
                    Shelf(title: "In this collection", items: content.children)
                }
                if playable && !item.isMissing { ChapterShelf(item: item) }
                if !content.trailers.isEmpty { TrailersShelf(item: item, trailers: content.trailers) }
                if !content.extras.isEmpty { ExtrasShelf(extras: content.extras) }
                if !item.people.isEmpty { CastShelf(people: item.people) }
                if !content.similar.isEmpty { Shelf(title: "More like this", items: content.similar) }
                if !item.mediaSources.isEmpty { MediaInfoSection(item: item) }
            }
            .padding(.bottom, 60)
        }
        #if os(tvOS)
        .ignoresSafeArea(edges: .top)
        #else
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 300 } action: { _, past in
            withAnimation(.easeInOut(duration: 0.2)) { pastHeader = past }
        }
        .navigationTitle(pastHeader ? item.name : "")
        .toolbarBackgroundVisibility(pastHeader ? .visible : .hidden, for: .navigationBar)
        #endif
        // PLAY-17: the return lands on Play; a screen reader hears the line (Android marks it a polite live region).
        .task(id: finishedLine) {
            guard let finishedLine else { return }
            #if os(tvOS)
            // After the player's cover closes, the system restores focus first; this lands after it.
            try? await Task.sleep(for: .milliseconds(350))
            playFocused = true
            #else
            AccessibilityNotification.Announcement(finishedLine).post()
            #endif
        }
        .sheet(isPresented: $findingSubtitles) {
            if let account = app.account, let client = app.client {
                // SUB-DL-01: from a title page the panel only adds the file; the player picks it up next time.
                SubtitleDownloadView(client: client, account: account, target: RemoteSubtitleTarget(
                    itemID: item.id, itemType: item.type, playable: true, mediaSourceID: item.mediaSources.first?.id,
                    streams: item.mediaSources.first?.mediaStreams ?? []))
            }
        }
    }

    private var playable: Bool { CatalogPresentation.offersPlayback(item) }

    /// What the main button plays: the item itself, or for a series the next episode.
    private var playTarget: MediaItem? {
        // LIVE-09: a DVR recording plays itself (the core's rule covers library types only).
        if item.type == "Recording" { return CatalogPresentation.offersPlayback(item) ? item : nil }
        return Catalog.detailPlayItem(item: item, nextUp: content.nextUp.map { [$0] } ?? [], episodes: content.episodes)
    }

    private var seasonHeading: String {
        guard let n = item.parentIndexNumber else { return "More episodes" }
        if n == 0 { return "More specials" }
        return n >= 1900 ? "More from \(n)" : "More from Season \(n)"
    }

    @ViewBuilder private var header: some View {
        #if os(iOS)
        VStack(alignment: .leading, spacing: 12) {
            // Cap the height without constraining the artwork to a narrower 16:9 box on iPad.
            Color.clear
                .aspectRatio(16 / 9, contentMode: .fit)
                .frame(maxWidth: .infinity, maxHeight: 520)
                .overlay { ArtworkImage(url: backdrop, placeholderSymbol: item.symbol) }
                .clipped()
                .overlay(LinearGradient(colors: [.clear, Theme.background], startPoint: .center, endPoint: .bottom))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 12) {
                if let show = content.children.first, item.type == "Episode" {
                    NavigationLink(value: show.route) { Label(show.name, systemImage: "tv") }
                }
                TitleLogo(item: item.type == "Episode" ? nil : item, fallback: item.displayEpisodeTitle)
                metadataLine
                if let missing = CatalogPresentation.missingLabel(item) { Text(missing).foregroundStyle(Theme.muted) }
                actions
                finishedText
                mediaFacts
                if let tagline = CatalogRules.detailTagline(item.taglines) { Text(tagline).font(.headline) }
                if let overview = item.overview?.nilIfBlank { Text(overview).font(.body) }
                if let credits = CatalogRules.detailCreditsChoices(item.people).first {
                    Text(credits).font(.subheadline).foregroundStyle(Theme.muted)
                }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.top, -24)
        }
        #else
        televisionHeader
        #endif
    }

    @ViewBuilder private var mediaFacts: some View {
        let facts = DetailMediaFacts(source: item.mediaSources.first,
                                     preferredLanguage: Locale.current.language.languageCode?.identifier ?? "")
        let parts = facts.badges + [facts.audio?.text, facts.subtitle?.text].compactMap { $0 }
        if !parts.isEmpty {
            Text(parts.joined(separator: "  ·  ")).font(.subheadline).foregroundStyle(Theme.muted)
                .accessibilityLabel(facts.spoken)
        }
    }

    #if os(tvOS)
    private var televisionHeader: some View {
        ZStack(alignment: .bottomLeading) {
            ArtworkImage(url: backdrop, placeholderSymbol: item.symbol)
                .frame(maxWidth: .infinity)
                .frame(height: platformValue(tv: 820, touch: 360))
                .overlay(LinearGradient(stops: [.init(color: .clear, location: 0.2), .init(color: Theme.background.opacity(0.75), location: 0.62), .init(color: Theme.background, location: 1)], startPoint: .top, endPoint: .bottom))
                .overlay(LinearGradient(colors: [Theme.background.opacity(0.9), .clear], startPoint: .leading, endPoint: .center))
                .accessibilityHidden(true)
                #if os(tvOS)
                .ignoresSafeArea(edges: .horizontal) // full-bleed art past the TV safe area
                #endif
            VStack(alignment: .leading, spacing: platformValue(tv: 18, touch: 12)) {
                if item.type == "Episode", let series = item.seriesName {
                    Text(series).font(.headline).foregroundStyle(Theme.accent)
                }
                TitleLogo(item: item.type == "Episode" ? nil : item, fallback: item.name)
                metadataLine
                mediaFacts
                if let credits = CatalogRules.detailCreditsChoices(item.people).last { Text(credits).font(.caption) }
                if let overview = item.overview?.nilIfBlank {
                    Text(overview)
                        .font(platformValue(tv: .callout, touch: .subheadline))
                        .foregroundStyle(Theme.muted)
                        .lineLimit(platformValue(tv: 4, touch: 6))
                        .frame(maxWidth: platformValue(tv: 1100, touch: 640), alignment: .leading)
                }
                if let missing = CatalogPresentation.missingLabel(item) {
                    Text(missing).font(.headline).foregroundStyle(Theme.muted)
                }
                #if os(tvOS)
                finishedText
                #endif
                actions.padding(.top, 6)
                #if !os(tvOS)
                finishedText
                #endif
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.bottom, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .heroScrim()
        }
    }

    #endif

    @ViewBuilder private var finishedText: some View {
        if let finishedLine {
            Text(finishedLine)
                .font(platformValue(tv: .headline, touch: .subheadline.weight(.semibold)))
                .foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("detail:finished")
        }
    }

    private var backdrop: URL? {
        guard let account = app.account, let client = app.client else { return nil }
        return client.artworkURL(account: account, item: item, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280))
            ?? client.artworkURL(account: account, item: item, kind: .wide, width: 1280)
    }

    private var metadataLine: some View {
        let parts: [String] = [
            item.type == "Episode" ? Format.episode(item).nilIfBlank : nil,
            item.type == "Series" ? item.seriesYears : item.productionYear.map(String.init),
            item.type == "Series" ? item.seriesNetwork : item.airDateLabel,
            item.officialRating,
            Format.runtime(item.runTimeTicks),
            item.communityRating.map { String(format: "★ %.1f", $0) },
            item.genres.prefix(3).joined(separator: ", ").nilIfBlank,
        ].compactMap { $0 }
        return HStack(spacing: 10) {
            Text(parts.joined(separator: "  ·  ")).font(.subheadline).foregroundStyle(Theme.muted)
            if item.isWatched { Label("Watched", systemImage: "checkmark.circle.fill").font(.subheadline).foregroundStyle(Theme.accent) }
        }
    }

    @ViewBuilder private var actions: some View {
        #if os(tvOS)
        // Labels are never cut short: when the labelled row is wider than the screen, the secondary actions become
        // round icon buttons with their name under them, as on Android TV.
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 14) { playButtons; secondaryButtons() }
                .fixedSize(horizontal: true, vertical: false)
            HStack(alignment: .top, spacing: 14) {
                playButtons
                HStack(alignment: .top, spacing: 18) { secondaryButtons(captioned: true) }
                    .padding(.leading, 10)
            }
            .fixedSize(horizontal: true, vertical: false)
        }
        .focusSection()
        #else
        if textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 14) {
                if let target = playTarget {
                    Button { play(target) } label: {
                        Text(playLabel(target)).font(.headline).multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity, minHeight: 48)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.roundedRectangle(radius: 16))
                    if offersRestart {
                        Button("From the beginning") { app.play(item, fromStart: true) }
                            .buttonStyle(.bordered).buttonBorderShape(.roundedRectangle(radius: 16))
                    }
                }
                WrappingRow(spacing: 8, lineSpacing: 10) { secondaryButtons() }
                    .labelStyle(.iconOnly)
            }
        } else {
            // One row when it fits; on a phone the play button takes its own full-width row (From the beginning beside it as
            // an icon), and the secondary buttons drop their words, then wrap, rather than push the page wider than the
            // screen (a fixed-width row there shifted the whole page left and cut its edge off).
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 14) { playButtons; secondaryButtons() }
                    .fixedSize(horizontal: true, vertical: false)
                stackedActions(iconsOnly: false)
                stackedActions(iconsOnly: true)
            }
        }
        #endif
    }

    #if !os(tvOS)
    private func stackedActions(iconsOnly: Bool) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let target = playTarget {
                HStack(spacing: 10) {
                    Button { play(target) } label: {
                        Label(playLabel(target), systemImage: "play.fill").labelStyle(.titleAndIcon).frame(maxWidth: .infinity)
                    }
                    .primaryAction()
                    if offersRestart { restartButton.labelStyle(.iconOnly) }
                }
            }
            if iconsOnly {
                // The last choice always fits: the icons wrap to a second line where one is too narrow.
                WrappingRow(spacing: 8, lineSpacing: 10) { secondaryButtons() }
                    .labelStyle(.iconOnly)
            } else {
                HStack(spacing: 12) { secondaryButtons() }
                    .labelStyle(.titleAndIcon)
                    .fixedSize(horizontal: true, vertical: false)
            }
        }
    }
    #endif

    @ViewBuilder private var playButtons: some View {
        if let target = playTarget {
            Button { play(target) } label: {
                Label(playLabel(target), systemImage: "play.fill")
            }
            .primaryAction()
            #if os(tvOS)
            .focused($playFocused)
            #endif
            if offersRestart { restartButton }
        }
    }

    /// PLAY-17: after a viewing played to its end, Play is "Play again" and From the beginning isn't offered.
    private var playsAgain: Bool { finishedLine != nil && !["Series", "Season"].contains(item.type) }
    private var offersRestart: Bool { CatalogPresentation.offersRestart(item) && !playsAgain }

    private func play(_ target: MediaItem) {
        if playsAgain { app.play(target, fromStart: true) } else { app.play(target) }
    }

    private var restartButton: some View {
        Button { app.play(item, fromStart: true) } label: { Label("From the beginning", systemImage: "backward.end.fill") }
            .secondaryAction()
    }

    /// `captioned` (Apple TV, when the labelled row doesn't fit): round icon buttons with their name under them.
    @ViewBuilder private func secondaryButtons(captioned: Bool = false) -> some View {
        #if os(iOS)
        if playable { DownloadControl(item: item) }
        if let target = playTarget { PlayOnButton(remote: app.remote, item: target) }
        #endif
        // SYN-11: live and infinite sources have no shared timeline to watch together.
        if let target = playTarget, !["TvChannel", "Program"].contains(target.type) {
            WatchTogetherButton(item: target, captioned: captioned)
        }
        Button { Task { await toggleWatched() } } label: {
            Label(item.isWatched ? "Watched" : "Mark watched", systemImage: item.isWatched ? "checkmark.circle.fill" : "checkmark.circle")
        }
        .secondaryAction(captioned: captioned)
        .accessibilityLabel(item.isWatched ? "Mark as unwatched" : "Mark as watched")
        Button { Task { await toggleFavorite() } } label: {
            if captioned {
                Label(item.userData.isFavorite ? "Favorite" : "Add favorite", systemImage: item.userData.isFavorite ? "heart.fill" : "heart")
            } else {
                Image(systemName: item.userData.isFavorite ? "heart.fill" : "heart")
            }
        }
        .secondaryAction(captioned: captioned)
        .accessibilityLabel(item.userData.isFavorite ? "Remove from favorites" : "Add to favorites")
        if SubtitleDownloadOffer.offered(item) {
            Button { findingSubtitles = true } label: { Label("Find subtitles", systemImage: "captions.bubble") }
                .secondaryAction(captioned: captioned)
        }
    }

    private func playLabel(_ target: MediaItem) -> String {
        CatalogPresentation.playLabel(container: item, target: target, finished: finishedLine != nil)
    }

    private func toggleWatched() async {
        guard let account = app.account, let client = app.client else { return }
        _ = try? await client.played(account: account, itemID: item.id, value: !item.isWatched)
        app.viewerChanged(itemID: item.id)
    }

    private func toggleFavorite() async {
        guard let account = app.account, let client = app.client else { return }
        _ = try? await client.favorite(account: account, itemID: item.id, value: !item.userData.isFavorite)
        app.viewerChanged(itemID: item.id)
    }
}

/// Season picker and that season's episodes.
struct SeasonBrowser: View {
    @EnvironmentObject private var app: AppModel
    let series: MediaItem
    let seasons: [MediaItem]
    let initialSeasonID: String?
    @State private var selected: String?
    @State private var read: [MediaItem] = []
    /// The season and catalog revision `read` came from: a stop report that lands after it doesn't apply its answer.
    @State private var readSeason: String?
    @State private var readRevision = 0
    @State private var loading = false
    @State private var loadError: String?
    @FocusState private var focusedSeason: String?

    var body: some View {
        if seasons.isEmpty { EmptyView() } else {
            VStack(alignment: .leading, spacing: 16) {
                if seasons.count > 1 || series.type == "Series" {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
                            ForEach(seasons) { season in
                                #if os(tvOS)
                                NavigationLink(value: Route.item(season)) { Text(season.name).font(.callout.weight(.semibold)) }
                                    .buttonStyle(.bordered)
                                    .focused($focusedSeason, equals: season.id)
                                    .tint(season.id == current ? Theme.accent : nil)
                                    .onChange(of: focusedSeason) { _, id in if let id { selected = id } }
                                #else
                                Button { selected = season.id } label: {
                                    Text(season.name).font(.callout.weight(.semibold))
                                        #if !os(tvOS)
                                        .padding(.horizontal, 16).padding(.vertical, 8)
                                        .background(Capsule().fill(season.id == current ? Theme.accent : Theme.surface))
                                        .foregroundStyle(season.id == current ? Theme.onAccent : .primary)
                                        #endif
                                }
                                #if os(tvOS)
                                .buttonStyle(.bordered)
                                .tint(season.id == current ? Theme.accent : nil)
                                #else
                                .buttonStyle(.plain)
                                #endif
                                .accessibilityAddTraits(season.id == current ? .isSelected : [])
                                #endif
                            }
                        }
                        .padding(.horizontal, Theme.gutter)
                        #if os(tvOS)
                        .padding(.vertical, 12)
                        #endif
                    }
                    .scrollClipDisabled()
                    #if os(tvOS)
                    .focusSection()
                    #endif
                } else if let only = seasons.first {
                    SectionHeader(title: only.name).padding(.horizontal, Theme.gutter)
                }
                if let overview = seasons.first(where: { $0.id == current })?.overview?.nilIfBlank,
                   overview != series.overview {
                    Text(overview).font(.callout).foregroundStyle(Theme.muted).padding(.horizontal, Theme.gutter)
                }
                #if os(iOS)
                if !loading, loadError == nil, let season = seasons.first(where: { $0.id == current }),
                   let target = Catalog.detailPlayItem(item: season, nextUp: [], episodes: episodes) {
                    Button { app.play(target) } label: {
                        Label(CatalogPresentation.playLabel(container: season, target: target), systemImage: "play.fill")
                    }
                    .primaryAction()
                    .padding(.horizontal, Theme.gutter)
                }
                #endif
                if let loadError {
                    MessageView(symbol: "exclamationmark.triangle", title: "Couldn't load episodes", message: loadError, actionTitle: "Try again") { Task { await load() } }
                } else if loading && episodes.isEmpty {
                    ProgressView().padding(.horizontal, Theme.gutter)
                } else {
                    episodeList
                }
            }
            // A return from the player reads the season again; its rows stay on screen until the fresh list replaces them.
            .task(id: LoadKey(season: current, revision: app.catalogRevision)) { await load() }
        }
    }

    private struct LoadKey: Equatable { let season: String?; let revision: Int }

    /// The rows as read, with the stop the player just reported while its report is on its way.
    private var episodes: [MediaItem] { app.returnStops.shown(read, readRevision: readRevision) }

    private var current: String? { selected ?? initialSeasonID.flatMap { id in seasons.first { $0.id == id }?.id } ?? seasons.first?.id }

    @ViewBuilder private var episodeList: some View {
        #if os(tvOS)
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: Theme.cardSpacing) {
                ForEach(episodes) { episode in
                    VStack(alignment: .leading, spacing: 14) {
                        Group {
                            if CatalogPresentation.offersPlayback(episode) {
                                Button { app.play(episode) } label: { WideArtworkOnly(item: episode, width: Theme.wideWidth) }
                            } else {
                                NavigationLink(value: Route.item(episode)) { WideArtworkOnly(item: episode, width: Theme.wideWidth) }
                            }
                        }
                            .buttonStyle(.card)
                            .contextMenu { ItemActions(item: episode) ; NavigationLink(value: Route.item(episode)) { Label("Details", systemImage: "info.circle") } }
                        CardCaption(item: episode, wide: true, width: Theme.wideWidth, compactTitle: true)
                        if let missing = CatalogPresentation.missingLabel(episode) {
                            Text(missing).font(.caption).foregroundStyle(Theme.muted).frame(width: Theme.wideWidth, alignment: .leading)
                        }
                        if let overview = episode.overview?.nilIfBlank {
                            Text(overview).font(.caption2).foregroundStyle(Theme.muted).lineLimit(3).frame(width: Theme.wideWidth, alignment: .leading)
                        }
                    }
                }
            }
            .padding(.horizontal, Theme.gutter).padding(.vertical, 24)
        }
        .scrollClipDisabled()
        .focusSection()
        #else
        LazyVStack(alignment: .leading, spacing: 14) {
            ForEach(episodes) { episode in EpisodeRow(episode: episode) }
        }
        .padding(.horizontal, Theme.gutter)
        #endif
    }

    private func load() async {
        guard let season = current, let account = app.account, let client = app.client else { return }
        let seriesID = series.type == "Series" ? series.id : (series.seriesId ?? series.id)
        let revision = app.catalogRevision
        loading = true
        loadError = nil
        if readSeason != season { read = []; readSeason = nil }
        do {
            let list = try await client.episodes(account: account, seriesID: seriesID, seasonID: season)
            guard !Task.isCancelled, current == season else { return }
            read = list
            readSeason = season
            readRevision = revision
            loading = false
        } catch is CancellationError {
        } catch ClientError.invalidCredentials {
            app.expire(account)
        } catch {
            guard !Task.isCancelled, current == season else { return }
            loadError = error.localizedDescription
            loading = false
        }
    }
}

/// iPhone/iPad episode row: thumbnail, number and title, synopsis; tap plays, the info button opens details.
struct EpisodeRow: View {
    @EnvironmentObject private var app: AppModel
    let episode: MediaItem
    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            Group {
                if CatalogPresentation.offersPlayback(episode) {
                    Button { app.play(episode) } label: { thumbnail }
                        .accessibilityLabel("Play \(Format.episode(episode)) \(episode.name)")
                } else {
                    NavigationLink(value: Route.item(episode)) { thumbnail }
                        .accessibilityLabel("Details for \(Format.episode(episode)) \(episode.name)")
                }
            }
            .buttonStyle(.plain)
            NavigationLink(value: Route.item(episode)) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(episode.indexNumber.map { "\($0). " } ?? "").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.muted)
                        + Text(episode.name).font(.subheadline.weight(.semibold))
                        if episode.isWatched { Image(systemName: "checkmark.circle.fill").font(.caption).foregroundStyle(Theme.accent).accessibilityLabel("Watched") }
                    }
                    .lineLimit(2)
                    if let detail = [CatalogPresentation.missingLabel(episode), Format.runtime(episode.runTimeTicks), Format.remaining(episode)].compactMap({ $0 }).first {
                        Text(detail).font(.caption).foregroundStyle(Theme.muted)
                    }
                    if let overview = episode.overview?.nilIfBlank {
                        Text(overview).font(.caption).foregroundStyle(.secondary).lineLimit(3)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .contextMenu { ItemActions(item: episode) }
    }
    private var thumbnail: some View {
        ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: episode, kind: .wide, width: 480) }, placeholderSymbol: "tv")
            .frame(width: 168, height: 94.5)
            .overlay { if CatalogPresentation.offersPlayback(episode) { Image(systemName: "play.fill").font(.title3).foregroundStyle(.white).shadow(radius: 4) } }
            .overlay(alignment: .bottom) { if episode.progress > 0, episode.isResumable { ProgressStrip(value: episode.progress).padding(6) } }
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
    }

}

/// Cast and crew with headshots.
struct CastShelf: View {
    @EnvironmentObject private var app: AppModel
    let people: [PersonCredit]

    /// One card per person: a director who also wrote appears once as "Director, Writer".
    /// (Duplicate ids in a ForEach left a blank gap in the row.)
    private var merged: [PersonCredit] {
        var order: [String] = []
        var byID: [String: PersonCredit] = [:]
        for person in people {
            let role = person.role?.nilIfBlank ?? person.type ?? ""
            if var existing = byID[person.id] {
                let current = existing.role?.nilIfBlank ?? existing.type ?? ""
                if !role.isEmpty, !current.split(separator: ",").map({ $0.trimmingCharacters(in: .whitespaces) }).contains(role) {
                    existing.role = current.isEmpty ? role : current + ", " + role
                }
                byID[person.id] = existing
            } else {
                order.append(person.id)
                byID[person.id] = person
            }
        }
        return order.prefix(30).compactMap { byID[$0] }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: "Cast & crew").padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: platformValue(tv: 40, touch: 16)) {
                    ForEach(merged) { person in
                        NavigationLink(value: Route.person(id: person.id, name: person.name)) {
                            VStack(spacing: 8) {
                                ArtworkImage(url: app.account.flatMap { app.client?.image(account: $0, id: person.id, type: "Primary", tag: nil, width: 300) }, placeholderSymbol: "person")
                                    .frame(width: platformValue(tv: 180, touch: 84), height: platformValue(tv: 180, touch: 84))
                                    .clipShape(Circle())
                                    #if os(tvOS)
                                    .hoverEffect(.highlight)
                                    #endif
                                Text(person.name).font(.caption.weight(.semibold)).lineLimit(1)
                                Text(person.role?.nilIfBlank ?? person.type ?? "").font(.caption2).foregroundStyle(Theme.muted).lineLimit(1)
                            }
                            .frame(width: platformValue(tv: 200, touch: 96))
                        }
                        #if os(tvOS)
                        .buttonStyle(.borderless)
                        #else
                        .buttonStyle(.plain)
                        #endif
                    }
                }
                .padding(.horizontal, Theme.gutter)
                #if os(tvOS)
                .padding(.vertical, 20)
                #endif
            }
            .scrollClipDisabled()
            #if os(tvOS)
            .focusSection()
            #endif
        }
    }
}

/// File, video, audio and subtitle facts: what a viewer checks when something won't play well.
struct MediaInfoSection: View {
    let item: MediaItem
    @State private var showAllSubtitles = false
    static let subtitlePreview = 4
    var body: some View {
        let source = item.mediaSources[0]
        let video = source.mediaStreams.first { $0.type == "Video" }
        let audio = source.mediaStreams.filter { $0.type == "Audio" }
        let subtitles = source.mediaStreams.filter { $0.type == "Subtitle" }
        VStack(alignment: .leading, spacing: 10) {
            SectionHeader(title: "Media info")
            Grid(alignment: .leading, horizontalSpacing: 20, verticalSpacing: 6) {
                row("File", [source.container?.uppercased(), source.bitrate.map { String(format: "%.1f Mbps", Double($0) / 1_000_000) }].compactMap { $0 }.joined(separator: " · "))
                if let video { row("Video", video.label) }
                if !audio.isEmpty { row("Audio", audio.map(\.label).joined(separator: "\n")) }
                if !subtitles.isEmpty {
                    // A file can carry dozens of subtitle tracks; list a few and offer the rest.
                    let shown = showAllSubtitles ? subtitles : Array(subtitles.prefix(Self.subtitlePreview))
                    row("Subtitles", shown.map(\.label).joined(separator: "\n"))
                    if subtitles.count > Self.subtitlePreview {
                        GridRow {
                            Color.clear.gridCellUnsizedAxes([.horizontal, .vertical])
                            #if os(tvOS)
                            // The section takes focus as one block on TV, so name the rest instead of a button.
                            Text("and \(subtitles.count - Self.subtitlePreview) more").foregroundStyle(Theme.muted)
                            #else
                            Button(showAllSubtitles ? "Show fewer" : "Show all \(subtitles.count) subtitle tracks") { showAllSubtitles.toggle() }
                                .font(.caption.weight(.semibold)).foregroundStyle(Theme.accent)
                                .buttonStyle(.plain).frame(minHeight: 44)
                            #endif
                        }
                    }
                }
            }
            .font(.caption)
        }
        .padding(.horizontal, Theme.gutter)
        #if os(tvOS)
        .focusable()
        #endif
    }

    @ViewBuilder private func row(_ title: String, _ value: String) -> some View {
        if !value.isEmpty {
            GridRow(alignment: .top) {
                Text(title).foregroundStyle(Theme.muted)
                Text(value)
            }
        }
    }
}

/// Everything a person appears in.
private struct ChapterShelf: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem

    var body: some View {
        let cards = Catalog.chapterCards(item.chapters)
        if !cards.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "Chapters").padding(.horizontal, Theme.gutter)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: Theme.cardSpacing) {
                        ForEach(cards, id: \.index) { card in
                            Button {
                                app.play(item, startTicks: card.startTicks)
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    if !item.chapterRowTimesOnly {
                                        ChapterPicture(item: item, chapter: card, source: item.mediaSources.first?.id,
                                                       seconds: Ticks.seconds(card.startTicks))
                                            .frame(width: platformValue(tv: 340, touch: 178), height: platformValue(tv: 191, touch: 100)).clipped()
                                            .background(Theme.surface).clipShape(RoundedRectangle(cornerRadius: 10))
                                    }
                                    Text(card.name).font(.headline).lineLimit(2)
                                    Text(card.start).monospacedDigit().foregroundStyle(Theme.muted)
                                }
                                .frame(width: platformValue(tv: 340, touch: 178), alignment: .leading)
                            }
                            .disabled(app.syncPlay.participating)
                            .accessibilityLabel("Play \(card.name) at \(card.start)")
                            #if os(iOS)
                            .buttonStyle(.plain)
                            #endif
                        }
                    }.padding(.horizontal, Theme.gutter)
                }.scrollClipDisabled()
            }
        }
    }
}

struct PersonView: View {
    @EnvironmentObject private var app: AppModel
    let personID: String
    let name: String
    @State private var person: MediaItem?
    @StateObject private var items = Loader<[MediaItem]>()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack(spacing: 20) {
                    ArtworkImage(url: app.account.flatMap { app.client?.image(account: $0, id: personID, type: "Primary", tag: nil, width: 400) }, placeholderSymbol: "person")
                        .frame(width: platformValue(tv: 220, touch: 96), height: platformValue(tv: 220, touch: 96))
                        .clipShape(Circle())
                    Text(name).font(.largeTitle.weight(.bold))
                }
                .padding(.horizontal, Theme.gutter)
                if let person {
                    VStack(alignment: .leading, spacing: 12) {
                        if let facts = person.personFacts(today: Date.now.ISO8601Format()) {
                            Text(facts).font(.headline).foregroundStyle(Theme.muted)
                        }
                        if let bio = person.overview?.nilIfBlank {
                            Text(bio).font(.body).fixedSize(horizontal: false, vertical: true)
                        }
                    }.padding(.horizontal, Theme.gutter)
                }
                switch items.phase {
                case .loading: ProgressView().padding(.horizontal, Theme.gutter)
                case .failed(let message): MessageView(symbol: "exclamationmark.triangle", title: "Couldn't load", message: message)
                case .loaded(let list):
                    ForEach(Catalog.filmographyRows(list)) { row in
                        Shelf(title: row.title, items: row.items, captions: row.captions)
                    }
                }
            }
            .padding(.vertical, 24)
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(name).navigationBarTitleDisplayMode(.inline)
        #endif
        .task(id: personID) {
            await items.load(app: app) { account, client in
                person = try? await client.item(account: account, id: personID)
                var films: [MediaItem] = []
                repeat {
                    try Task.checkCancellation()
                    let page = try await client.personItems(account: account, personID: personID, startIndex: films.count, limit: 100)
                    films += page.items
                    if page.items.isEmpty || films.count >= page.totalRecordCount { break }
                } while true
                return films
            }
        }
    }
}

#if os(iOS)
/// Starts this title on a TV (REM-03): the attached one, or one the viewer picks.
private struct PlayOnButton: View {
    @ObservedObject var remote: RemoteControl
    let item: MediaItem
    var body: some View {
        Button { remote.playOn(item) } label: {
            Label(remote.link == .attached ? "Play on \(remote.targetName)" : "Play on TV", systemImage: "tv")
        }
        .secondaryAction()
        .accessibilityIdentifier("play-on")
    }
}
#endif
