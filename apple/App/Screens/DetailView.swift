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
                MessageView(symbol: "exclamationmark.triangle", title: "Couldn't open \(seed.displayEpisodeTitle)", message: message, actionTitle: "Try again") { Task { await reload() } }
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
    @StateObject private var choice = TitleChoice()
    private var item: MediaItem { choice.applied(content.item) }
    #if os(tvOS)
    @FocusState private var playFocused: Bool
    #else
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    #endif
    @State private var showingMore = false
    @State private var watchingTogether = false
    /// The season the viewer picked on a show's page.
    @State private var season: String?
    /// True once the header has scrolled under the navigation bar: the bar then gets its material and the title,
    /// so scrolled text never runs under the status bar unprotected.
    @State private var pastHeader = false
    @State private var findingSubtitles = false
    @AppStorage(LookSettings.backdrops) private var backdrops = true

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                header
                SyncStayBanner(sync: app.syncPlay)
                if item.type == "Season" || item.type == "Series" {
                    SeasonBrowser(series: item, seasons: content.seasons, initialSeasonID: firstSeason, selected: $season)
                }
                if item.type == "Episode", let show = content.children.first {
                    Shelf(title: seasonHeading, items: Array(content.children.dropFirst()) + [show], wide: true, compactTitle: true, captions: [show.id: "All episodes"])
                } else if !content.children.isEmpty {
                    if item.type == "BoxSet" {
                        HStack(spacing: 14) {
                            ShuffleButton(library: item, query: LibraryGridModel.saved(item, in: app.homeLayout), shuffles: false).primaryAction()
                            ShuffleButton(library: item, query: LibraryGridModel.saved(item, in: app.homeLayout)).secondaryAction()
                        }
                        .padding(.horizontal, Theme.gutter)
                    }
                    Shelf(title: "In this collection", items: content.children)
                }
                if playable && !item.isMissing { ChapterShelf(item: item) }
                if !content.trailers.isEmpty { TrailersShelf(item: item, trailers: content.trailers) }
                if !content.extras.isEmpty { ExtrasShelf(extras: content.extras) }
                if !item.people.isEmpty { CastShelf(people: item.people) }
                if !content.similar.isEmpty { Shelf(title: "More like this", items: content.similar) }
            }
            .padding(.bottom, 60)
        }
        // The picture runs to the top edge, under the clock and the back button.
        .ignoresSafeArea(edges: backdrops || isTelevision ? .top : [])
        #if os(iOS)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 300 } action: { _, past in
            withAnimation(LookSettings.motion(.easeInOut(duration: 0.2))) { pastHeader = past }
        }
        .navigationTitle(pastHeader ? item.displayEpisodeTitle : "")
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
        .task(id: content.readRevision) { await choice.load(app: app, item: content.item) }
        // Back from the player, the line has the track picked there at once; the server's answer follows.
        .onChange(of: app.player == nil) { _, closed in if closed { choice.showSaved() } }
        .modifier(ThemeMusic(item: item))
        #if os(tvOS)
        .fullScreenCover(isPresented: $showingMore) { more }
        #else
        .sheet(isPresented: $showingMore) { more }
        #endif
        .sheet(isPresented: $watchingTogether) { WatchTogetherSheet(sync: app.syncPlay, item: playTarget).environmentObject(app) }
        .sheet(isPresented: $findingSubtitles) {
            if let account = app.account, let client = app.client {
                // SUB-DL-01: from a title page the panel only adds the file; the player picks it up next time.
                SubtitleDownloadView(client: client, account: account, target: RemoteSubtitleTarget(
                    itemID: item.id, itemType: item.type, playable: true, mediaSourceID: item.mediaSources.first?.id,
                    streams: item.mediaSources.first?.mediaStreams ?? []))
            }
        }
    }

    private var more: some View {
        // The next sheet opens once this one is away; both at once and the system drops the second.
        TitleMore(item: item, target: playTarget, findSubtitles: { after { findingSubtitles = true } }, watchTogether: { after { watchingTogether = true } })
            .environmentObject(app)
    }
    private func after(_ open: @escaping () -> Void) { Task { try? await Task.sleep(for: .milliseconds(450)); open() } }

    private var playable: Bool { CatalogPresentation.offersPlayback(item) }

    /// Where a show opens: the season a viewer is in.
    private var firstSeason: String? { item.type == "Season" ? item.id : content.nextUp?.seasonId }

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
            if backdrops { Color.clear
                .aspectRatio(width == .regular ? 16 / 9 : 5 / 4, contentMode: .fit)
                .frame(maxWidth: .infinity, maxHeight: height == .compact ? 190 : 560)
                .overlay { ArtworkImage(url: backdrop, placeholderSymbol: item.symbol) }
                .clipped()
                .overlay(LinearGradient(colors: [.clear, Theme.background], startPoint: .center, endPoint: .bottom))
                .overlay(alignment: .top) { LinearGradient(colors: [Theme.background.opacity(0.5), .clear], startPoint: .top, endPoint: .bottom).frame(height: 110) }
                .accessibilityHidden(true)
                .ignoresSafeArea(edges: .horizontal) // to both edges beside the camera, too
            }
            VStack(alignment: .leading, spacing: 12) {
                if let show = content.children.first, item.type == "Episode" {
                    NavigationLink(value: show.route) { TitleLogo(item: item, fallback: show.name) }.buttonStyle(.plain)
                        .accessibilityLabel(show.name).accessibilityHint("Opens the show")
                    Text(item.displayEpisodeTitle).font(.title2.weight(.semibold)).accessibilityAddTraits(.isHeader)
                } else {
                    TitleLogo(item: item, fallback: item.displayEpisodeTitle)
                }
                metadataLine
                if choice.line == nil { mediaFacts }
                if let missing = CatalogPresentation.missingLabel(item) { Text(missing).foregroundStyle(Theme.muted) }
                actions
                finishedText
                if let tagline = CatalogRules.detailTagline(item.taglines) { Text(tagline).font(.headline) }
                if let overview = item.overview?.nilIfBlank { Text(overview).font(.body) }
                if let genres { Text(genres).font(.subheadline).foregroundStyle(Theme.muted) }
                if let credits = CatalogRules.detailCreditsChoices(item.people).first {
                    Text(credits).font(.subheadline).foregroundStyle(Theme.muted)
                }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.top, backdrops ? -76 : 12)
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
            ArtworkImage(url: backdrops ? backdrop : nil, placeholderSymbol: item.symbol)
                .opacity(backdrops ? 1 : 0)
                .frame(maxWidth: .infinity)
                .frame(height: platformValue(tv: 820, touch: 360))
                .overlay(LinearGradient(stops: [.init(color: .clear, location: 0.2), .init(color: Theme.background.opacity(0.75), location: 0.62), .init(color: Theme.background, location: 1)], startPoint: .top, endPoint: .bottom))
                .overlay(LinearGradient(colors: [Theme.background.opacity(0.9), .clear], startPoint: .leading, endPoint: .center))
                .accessibilityHidden(true)
                #if os(tvOS)
                .ignoresSafeArea(edges: .horizontal) // full-bleed art past the TV safe area
                #endif
            VStack(alignment: .leading, spacing: platformValue(tv: 18, touch: 12)) {
                TitleLogo(item: item, fallback: item.type == "Episode" ? (item.seriesName ?? item.displayEpisodeTitle) : item.name,
                          televisionHeight: item.type == "Episode" ? 150 : 200)
                if item.type == "Episode", item.seriesName != nil {
                    Text(item.displayEpisodeTitle).font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
                }
                metadataLine
                if choice.line == nil { mediaFacts }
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

    private var genres: String? { item.genres.prefix(3).joined(separator: " · ").nilIfBlank }

    /// The same facts in the same order as Home's hero and Android's page (HOME-21), ending with when it would finish.
    private var metadataLine: some View {
        TimelineView(.periodic(from: .now, by: 60)) { context in
            let facts = item.heroFacts(nowMillis: Int64(context.date.timeIntervalSince1970 * 1000))
            let end = facts.endsAtEpochMillis.map {
                "Ends at " + Date(timeIntervalSince1970: Double($0) / 1000).formatted(date: .omitted, time: .shortened)
            }
            let parts: [String] = [
                facts.episodeCode,
                item.type == "Series" ? item.seriesYears : item.isMissing ? item.airDateLabel : facts.year.map(String.init),
                item.type == "Series" ? item.seriesNetwork : nil,
                facts.runtime, facts.officialRating,
                facts.communityRating.map { "★ " + $0.formatted(.number.precision(.fractionLength(1))) },
                end, platformValue(tv: genres, touch: nil),
            ].compactMap { $0 }
            // A line may break between two facts, never inside one.
            let line = parts.map { $0.replacingOccurrences(of: " ", with: "\u{00a0}") }.joined(separator: "\u{00a0}· ")
            if !parts.isEmpty { Text(line).font(.subheadline).foregroundStyle(Theme.muted) }
        }
    }

    @ViewBuilder private var actions: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 18) {
                if let target = playTarget {
                    Button { play(target) } label: {
                        Label(playLabel(target), systemImage: "play.fill")
                    }
                    .buttonStyle(TVPlayStyle(progress: resumeProgress(target)))
                    .focused($playFocused)
                    if offersRestart {
                        Button { app.play(item, fromStart: true) } label: { Label("Play from start", systemImage: "backward.end.fill") }.secondaryAction()
                    }
                }
                HStack(alignment: .top, spacing: 20) { iconActions }.padding(.leading, playTarget == nil ? 0 : 12)
            }
            .focusSection()
            PlayChoiceLine(choice: choice).focusSection()
        }
        #else
        VStack(alignment: .leading, spacing: 6) {
            if let target = playTarget {
                // Side by side where both sets of words fit whole, one over the other where they don't.
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { playButtons(target, beside: true) }
                    VStack(spacing: 10) { playButtons(target, beside: false) }
                }
            }
            PlayChoiceLine(choice: choice).frame(maxWidth: .infinity, alignment: width == .regular ? .leading : .center)
            if textSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 0) { iconActions }
            } else {
                HStack(alignment: .top, spacing: 0) { iconActions }
            }
        }
        .frame(maxWidth: width == .regular ? 560 : .infinity, alignment: .leading)
        #endif
    }

    /// PLAY-17: after a viewing played to its end, Play is "Play again" and Play from start isn't offered.
    private var playsAgain: Bool { finishedLine != nil && !["Series", "Season"].contains(item.type) }
    private var offersRestart: Bool { CatalogPresentation.offersRestart(item) && !playsAgain }

    private func play(_ target: MediaItem) {
        if playsAgain { app.play(target, fromStart: true) } else { app.play(target) }
    }

    /// The part watched already, drawn along the button that resumes it.
    private func resumeProgress(_ target: MediaItem) -> Double? {
        guard !playsAgain, target.isResumable, let total = target.runTimeTicks, total > 0 else { return nil }
        return min(1, max(0, Double(target.userData.playbackPositionTicks) / Double(total)))
    }

    #if os(iOS)
    @ViewBuilder private func playButtons(_ target: MediaItem, beside: Bool) -> some View {
        Button { play(target) } label: {
            Label(playLabel(target), systemImage: "play.fill").frame(maxWidth: .infinity)
        }
        .buttonStyle(PlayStyle(progress: resumeProgress(target)))
        if offersRestart {
            Button { app.play(item, fromStart: true) } label: { Text("Play from start").frame(maxWidth: beside ? nil : .infinity) }
                .buttonStyle(OutlineActionStyle()).fixedSize(horizontal: beside, vertical: false)
        }
    }
    #endif

    /// The small icons after Play, in the same order as Android: on touch what a viewer does most, then More.
    @ViewBuilder private var iconActions: some View {
        #if os(tvOS)
        favoriteButton
        if ["Movie", "Series"].contains(item.type), let trailer = content.trailers.first {
            TrailerButton(trailer: trailer).secondaryAction(captioned: true)
        }
        watchedButton
        if offersMore {
            Button { showingMore = true } label: { Label("More", systemImage: "ellipsis") }.secondaryAction(captioned: true)
        }
        #else
        watchedButton
        favoriteButton
        if let target = playTarget { PlayOnButton(remote: app.remote, item: target) }
        if playable { DownloadControl(item: item) }
        else if ["Series", "Season"].contains(item.type), let shown = SeasonBrowser.shown(season, first: firstSeason, of: content.seasons) {
            SeasonDownload(season: shown, series: item.type == "Series" ? item.id : (item.seriesId ?? item.id))
        }
        if offersMore {
            Button { showingMore = true } label: { Label("More", systemImage: "ellipsis") }.titleIcon()
        }
        #endif
    }

    private var offersMore: Bool { !item.isMissing && ["Movie", "Episode", "Video", "Series"].contains(item.type) }

    private var watchedButton: some View {
        Button { Task { await toggleWatched() } } label: {
            Label(item.isWatched ? "Watched" : "Mark watched", systemImage: item.isWatched ? "checkmark.circle.fill" : "checkmark.circle")
        }
        #if os(tvOS)
        .secondaryAction(captioned: true)
        #else
        .titleIcon(on: item.isWatched)
        #endif
        .accessibilityLabel(item.isWatched ? "Mark as unwatched" : "Mark as watched")
    }

    private var favoriteButton: some View {
        Button { Task { await toggleFavorite() } } label: {
            Label("Favorite", systemImage: item.userData.isFavorite ? "heart.fill" : "heart")
        }
        #if os(tvOS)
        .secondaryAction(captioned: true)
        #else
        .titleIcon(on: item.userData.isFavorite)
        #endif
        .accessibilityLabel(item.userData.isFavorite ? "Remove from favorites" : "Add to favorites")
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
    @Binding var selected: String?
    @State private var read: [MediaItem] = []
    /// The season and catalog revision `read` came from: a stop report that lands after it doesn't apply its answer.
    @State private var readSeason: String?
    @State private var readRevision = 0
    @State private var loading = false
    @State private var loadError: String?

    var body: some View {
        if seasons.isEmpty { EmptyView() } else {
            VStack(alignment: .leading, spacing: 16) {
                if seasons.count > 1 || series.type == "Series" {
                    ScrollView(.horizontal, showsIndicators: false) {
                        #if os(tvOS)
                        // Going past a season doesn't open it (each one is read from the server); OK does.
                        TVTabs(tabs: seasons.map { ($0.id, $0.name) }, open: current ?? "", menu: { id in
                            AnyView(Group {
                                if let season = seasons.first(where: { $0.id == id }) {
                                    ItemActions(item: season)
                                    NavigationLink(value: Route.item(season)) { Label("Details", systemImage: "info.circle") }
                                }
                            })
                        }) { selected = $0 }
                        .padding(.horizontal, Theme.gutter).padding(.vertical, 12)
                        #else
                        HStack(spacing: 12) {
                            ForEach(seasons) { season in
                                Button { selected = season.id } label: {
                                    Text(season.name).font(.callout.weight(.semibold))
                                        .padding(.horizontal, 16).padding(.vertical, 8)
                                        .background(Capsule().fill(season.id == current ? Theme.accent : Theme.surface))
                                        .foregroundStyle(season.id == current ? Theme.onAccent : .primary)
                                }
                                .buttonStyle(.plain)
                                .accessibilityAddTraits(season.id == current ? .isSelected : [])
                            }
                        }
                        .padding(.horizontal, Theme.gutter)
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

    private var current: String? { Self.shown(selected, first: initialSeasonID, of: seasons)?.id }

    static func shown(_ selected: String?, first: String?, of seasons: [MediaItem]) -> MediaItem? {
        seasons.first { $0.id == selected } ?? seasons.first { $0.id == first } ?? seasons.first
    }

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
                        .accessibilityLabel("Play \(Format.episode(episode)) \(episode.displayEpisodeTitle)")
                } else {
                    NavigationLink(value: Route.item(episode)) { thumbnail }
                        .accessibilityLabel("Details for \(Format.episode(episode)) \(episode.displayEpisodeTitle)")
                }
            }
            .buttonStyle(.plain)
            NavigationLink(value: Route.item(episode)) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(episode.indexNumber.map { "\($0). " } ?? "").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.muted)
                        + Text(episode.displayEpisodeTitle).font(.subheadline.weight(.semibold))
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

/// A title's chapters, each opening the film there.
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
                        ForEach(cards, id: \.index) { card in chapter(card) }
                    }
                    .padding(.horizontal, Theme.gutter)
                    #if os(tvOS)
                    .padding(.vertical, 24)
                    #endif
                }
                .scrollClipDisabled()
                #if os(tvOS)
                .focusSection()
                #endif
            }
        }
    }

    @ViewBuilder private func chapter(_ card: ChapterCard) -> some View {
        #if os(tvOS)
        // Like every other card: the picture lifts under the focus and its words stay below it.
        if item.chapterRowTimesOnly {
            play(card) { Text("\(card.name) · \(card.start)").monospacedDigit() }.buttonStyle(TVChipStyle())
        } else {
            VStack(alignment: .leading, spacing: 14) {
                play(card) { picture(card) }.buttonStyle(.card)
                caption(card).accessibilityHidden(true)
            }
        }
        #else
        play(card) {
            VStack(alignment: .leading, spacing: 6) {
                if !item.chapterRowTimesOnly { picture(card).clipShape(RoundedRectangle(cornerRadius: 10)) }
                caption(card)
            }
        }
        .buttonStyle(.plain)
        #endif
    }

    private func play(_ card: ChapterCard, @ViewBuilder label: () -> some View) -> some View {
        Button { app.play(item, startTicks: card.startTicks) } label: { label() }
            .disabled(app.syncPlay.participating)
            .accessibilityLabel("Play \(card.name) at \(card.start)")
    }

    private func picture(_ card: ChapterCard) -> some View {
        ChapterPicture(item: item, chapter: card, source: item.mediaSources.first?.id, seconds: Ticks.seconds(card.startTicks))
            .frame(width: Self.width, height: platformValue(tv: 191, touch: 100)).clipped().background(Theme.surface)
    }

    private func caption(_ card: ChapterCard) -> some View {
        VStack(alignment: .leading, spacing: platformValue(tv: 2, touch: 6)) {
            Text(card.name).font(platformValue(tv: .caption.weight(.semibold), touch: .headline)).lineLimit(2)
            Text(card.start).font(platformValue(tv: .caption2, touch: .body)).monospacedDigit().foregroundStyle(Theme.muted)
        }
        .multilineTextAlignment(.leading)
        .frame(width: Self.width, alignment: .leading)
    }

    private static let width: CGFloat = platformValue(tv: 340, touch: 178)
}

/// Everything a person appears in.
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
        Button { remote.choose(playing: item) } label: { Label("Play on TV", systemImage: "tv") }
        .titleIcon()
        .accessibilityIdentifier("play-on")
    }
}
#endif
