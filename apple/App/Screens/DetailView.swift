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
    /// For an episode: its show, then the episodes after it.
    var children: [MediaItem] = []
    var similar: [MediaItem] = []
    /// CAT-30 and CAT-31: trailers (local first, then online) and extras worth watching.
    var trailers: [TrailerChoice] = []
    var extras: [MediaItem] = []
    /// The catalog revision this was read at: a read from before a stop report landed still shows that stop.
    var readRevision = 0
}

struct DetailView: View {
    let seed: MediaItem
    var body: some View {
        // A playlist and a collection are lists of titles, not a title.
        if ["Playlist", "BoxSet"].contains(seed.type) { TitleListPage(item: seed) } else { TitlePage(seed: seed) }
    }
}

private struct TitlePage: View {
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
                async let next = try? client.nextUp(account: account, seriesID: item.seriesId ?? item.id)
                result.episodes = try await client.episodes(account: account, seriesID: item.seriesId ?? item.id, seasonID: item.id)
                result.nextUp = await next?.first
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
    @StateObject private var strip = SeasonEpisodes()
    /// The episode the viewer rested on or marked in a season (CAT-06b).
    @State private var rested: String?
    /// What was opened: a film, a show, a season or an episode.
    private var page: MediaItem { content.item }
    /// The season whose episodes are on the page.
    private var seasonShown: MediaItem? {
        content.seasons.first { $0.id == strip.season } ?? SeasonEpisodes.shown(season, first: firstSeason, of: content.seasons)
    }
    /// A season's page is about one of its episodes: the one its Play starts, or the one the viewer rests on.
    private var about: MediaItem? {
        guard page.type == "Season" else { return nil }
        let list = strip.season == nil ? content.episodes : strip.episodes(app)
        return Catalog.seasonPageEpisode(season: seasonShown ?? page, episodes: list, shownID: rested, nextUp: content.nextUp.map { [$0] } ?? [])
    }
    /// What the page names, plays and marks.
    private var item: MediaItem { choice.applied(subject) }
    /// A season with nothing to play is still that season, never the one the page was opened on.
    private var subject: MediaItem { about ?? (isSeason ? seasonShown ?? page : page) }
    private var isSeason: Bool { page.type == "Season" }
    #if os(tvOS)
    @FocusState private var playFocused: Bool
    #else
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    #endif
    @State private var showingMore = false
    @State private var watchingTogether = false
    @State private var downloadingSeason = false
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
                if page.type == "Season" || page.type == "Series" {
                    #if os(tvOS)
                    SeasonBrowser(page: page, seasons: content.seasons, strip: strip, tabs: page.type == "Series", nextUp: content.nextUp, rested: $rested, selected: chosenSeason)
                    #else
                    SeasonBrowser(page: page, seasons: content.seasons, strip: strip, mainPlay: playTarget?.id, nextUp: content.nextUp, rested: $rested, selected: chosenSeason)
                    #endif
                }
                if page.type == "Episode", let show = content.children.first {
                    Shelf(title: seasonHeading, items: Array(content.children.dropFirst()) + [show], wide: true, compactTitle: true, captions: [show.id: "All episodes"])
                }
                if playable && !item.isMissing && about == nil { ChapterShelf(item: item) }
                if !content.trailers.isEmpty { TrailersShelf(item: item, trailers: content.trailers) }
                if !content.extras.isEmpty { ExtrasShelf(extras: content.extras) }
                if !page.people.isEmpty { CastShelf(people: page.people) }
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
        .navigationTitle(pastHeader ? (about == nil ? item.displayEpisodeTitle : seasonShown?.name ?? page.name) : "")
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
        .task(id: ChoiceKey(item: item.id, revision: content.readRevision)) {
            // Going along a season's episodes asks only about the one the viewer stops at.
            if about != nil, rested != nil { try? await Task.sleep(for: .milliseconds(300)) }
            if !Task.isCancelled { await choice.load(app: app, item: subject) }
        }
        .task(id: SeasonKey(season: chosenSeason.wrappedValue ?? firstSeason, revision: app.catalogRevision)) {
            guard ["Series", "Season"].contains(page.type) else { return }
            await strip.load(app: app, page: page, season: SeasonEpisodes.shown(season, first: firstSeason, of: content.seasons))
        }
        // Back from the player, the line has the track picked there at once; the server's answer follows. A season whose later
        // episode was reached names that one.
        .onChange(of: app.player == nil) { _, closed in
            guard closed else { return }
            choice.showSaved()
            if page.type == "Season", let last = app.lastPlayed, strip.read.contains(where: { $0.id == last }) { rested = last }
        }
        .modifier(ThemeMusic(item: page))
        #if os(tvOS)
        .fullScreenCover(isPresented: $showingMore) { more }
        #else
        .sheet(isPresented: $showingMore) { more }
        #endif
        .sheet(isPresented: $watchingTogether) { WatchTogetherSheet(sync: app.syncPlay, item: playTarget).environmentObject(app) }
        #if os(iOS)
        .sheet(isPresented: $downloadingSeason) {
            if let account = app.account, let shown = seasonShown {
                QualitySheet(title: shown.name, account: account) { [app, showID] in try await app.downloads.options(account: account, series: showID, season: shown.id) }.environmentObject(app)
            }
        }
        #endif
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
        TitleMore(item: item, target: playTarget, season: page.type == "Season" ? seasonShown : nil, playAll: startedShow, downloadSeason: { after { downloadingSeason = true } }, findSubtitles: { after { findingSubtitles = true } }, watchTogether: { after { watchingTogether = true } })
            .environmentObject(app)
    }
    private func after(_ open: @escaping () -> Void) { Task { try? await Task.sleep(for: .milliseconds(450)); open() } }

    private struct ChoiceKey: Equatable { let item: String; let revision: Int }
    private struct SeasonKey: Equatable { let season: String?; let revision: Int }
    private var chosenSeason: Binding<String?> { Binding(get: { season }, set: { season = $0; rested = nil }) }
    /// A show already begun can be started over from its first episode.
    private var startedShow: Bool { page.type == "Series" && (content.nextUp.map { $0.isResumable || ($0.parentIndexNumber, $0.indexNumber) != (1, 1) } ?? false) }

    private var playable: Bool { CatalogPresentation.offersPlayback(item) }

    /// Where a show opens: the season a viewer is in.
    private var firstSeason: String? { page.type == "Season" ? page.id : content.nextUp?.seasonId }

    /// What the main button plays: the item itself, or for a series the next episode.
    private var playTarget: MediaItem? {
        // LIVE-09: a DVR recording plays itself (the core's rule covers library types only).
        if isSeason { return about }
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
                if isSeason {
                    TitleLogo(item: item, fallback: item.seriesName ?? page.name)
                    seasonName
                } else if let show = content.children.first, page.type == "Episode" {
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
                if let overview = item.overview?.nilIfBlank { LongText(text: overview, title: item.displayEpisodeTitle, lines: 6) }
                if let genres { Text(genres).font(.subheadline).foregroundStyle(Theme.muted) }
                if let credits = CatalogRules.detailCreditsChoices(item.people).first {
                    Text(credits).font(.subheadline).foregroundStyle(Theme.muted)
                }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.top, backdrops ? -76 : 12)
        }
        #else
        if isSeason { televisionSeason } else { televisionHeader }
        #endif
    }

    /// The season, then the episode the page is about.
    @ViewBuilder private var seasonName: some View {
        Text(seasonShown?.name ?? page.name).font(platformValue(tv: Font.title3, touch: Font.title2).weight(.semibold)).accessibilityAddTraits(.isHeader)
        if about != nil { Text([item.episodeMarker, item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ")).font(.headline) }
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
    /// CAT-06b: a season's tabs, the episode it is about, its buttons and the whole strip on the first screen.
    private var televisionSeason: some View {
        VStack(alignment: .leading, spacing: 14) {
            Group {
                if content.seasons.count > 1 { SeasonTabs(seasons: content.seasons, open: chosenSeason.wrappedValue ?? firstSeason ?? "", choose: { chosenSeason.wrappedValue = $0 }) }
                else { Color.clear.frame(height: 40) }
            }
            .padding(.top, 36)
            Group {
                TitleLogo(item: item, fallback: item.seriesName ?? page.name, televisionHeight: 104)
                seasonName
                metadataLine
                mediaFacts
                if let overview = item.overview?.nilIfBlank { LongText(text: overview, title: item.displayEpisodeTitle, lines: 2).frame(maxWidth: 1000, alignment: .leading).focusSection() }
                if let missing = CatalogPresentation.missingLabel(item) { Text(missing).font(.headline).foregroundStyle(Theme.muted) }
                finishedText
                actions.padding(.top, 8)
            }
            .padding(.horizontal, Theme.gutter)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .top) { TitleBackdrop(url: backdrop).frame(height: 760) }
    }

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
                    LongText(text: overview, title: item.displayEpisodeTitle).frame(maxWidth: 1100, alignment: .leading).focusSection()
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
                about == nil ? facts.episodeCode : nil,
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
            // Its place is kept while a season's episodes go by, so nothing below it moves.
            PlayChoiceLine(choice: choice).frame(minHeight: about == nil ? nil : 58, alignment: .leading).focusSection()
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
        if hasSubject { favoriteButton }
        if ["Movie", "Series"].contains(item.type), let trailer = content.trailers.first {
            TrailerButton(trailer: trailer).secondaryAction(captioned: true)
        }
        if hasSubject { watchedButton }
        if offersMore {
            Button { showingMore = true } label: { Label("More", systemImage: "ellipsis") }.secondaryAction(captioned: true)
        }
        #else
        if hasSubject { watchedButton; favoriteButton }
        if let target = playTarget { PlayOnButton(remote: app.remote, item: target) }
        if playable { DownloadControl(item: item) }
        else if ["Series", "Season"].contains(page.type), let shown = seasonShown {
            SeasonDownload(season: shown, series: showID)
        }
        if offersMore {
            Button { showingMore = true } label: { Label("More", systemImage: "ellipsis") }.titleIcon()
        }
        #endif
    }

    /// On a season's page these act on its episode, so without one there is nothing to mark.
    private var hasSubject: Bool { !isSeason || about != nil }
    private var showID: String { page.type == "Series" ? page.id : (page.seriesId ?? page.id) }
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
        // The one just marked stays on a season's page, so a second press takes it back.
        if about != nil { rested = item.id }
        _ = try? await client.played(account: account, itemID: item.id, value: !item.isWatched)
        app.viewerChanged(itemID: item.id)
    }

    private func toggleFavorite() async {
        guard let account = app.account, let client = app.client else { return }
        _ = try? await client.favorite(account: account, itemID: item.id, value: !item.userData.isFavorite)
        app.viewerChanged(itemID: item.id)
    }
}

/// A season's episodes as the page last read them. They stay on screen until another season's have arrived.
@MainActor final class SeasonEpisodes: ObservableObject {
    @Published private(set) var read: [MediaItem] = []
    /// The season `read` came from, and the catalog revision: a stop report that lands after it doesn't apply its answer.
    @Published private(set) var season: String?
    @Published private(set) var loading = false
    @Published private(set) var error: String?
    private var readRevision = 0
    private var asked: String?

    /// The rows as read, with the stop the player just reported while its report is on its way.
    func episodes(_ app: AppModel) -> [MediaItem] { app.returnStops.shown(read, readRevision: readRevision) }

    static func shown(_ selected: String?, first: String?, of seasons: [MediaItem]) -> MediaItem? {
        seasons.first { $0.id == selected } ?? seasons.first { $0.id == first } ?? seasons.first
    }

    func load(app: AppModel, page: MediaItem, season wanted: MediaItem?) async {
        guard let wanted, let account = app.account, let client = app.client else { return }
        let show = page.type == "Series" ? page.id : (page.seriesId ?? page.id), revision = app.catalogRevision
        asked = wanted.id
        loading = true; error = nil
        do {
            let list = try await client.episodes(account: account, seriesID: show, seasonID: wanted.id)
            guard !Task.isCancelled, asked == wanted.id else { return }
            read = list; season = wanted.id; readRevision = revision; loading = false
        } catch is CancellationError {
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch {
            guard !Task.isCancelled, asked == wanted.id else { return }
            if season != wanted.id { read = []; season = wanted.id; self.error = error.localizedDescription }
            loading = false
        }
    }
}

#if os(tvOS)
/// Going past a season doesn't open it (each one is read from the server); OK does.
struct SeasonTabs: View {
    let seasons: [MediaItem]
    let open: String
    let choose: (String) -> Void
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            TVTabs(tabs: seasons.map { ($0.id, $0.name) }, open: open, menu: { id in
                AnyView(Group { if let season = seasons.first(where: { $0.id == id }) { ItemActions(item: season) } })
            }, follows: false, choose: choose)
            .padding(.horizontal, Theme.gutter).padding(.vertical, 12)
        }
        .scrollClipDisabled()
        .focusSection()
    }
}
#endif

/// A show's seasons and the chosen one's episodes; on a season's page the same strip under the episode it is about.
struct SeasonBrowser: View {
    @EnvironmentObject private var app: AppModel
    let page: MediaItem
    let seasons: [MediaItem]
    @ObservedObject var strip: SeasonEpisodes
    var tabs = true
    /// What the page's own Play starts, so the same button isn't there twice.
    var mainPlay: String?
    /// The show's next episode: where the row opens, as the words above it.
    var nextUp: MediaItem?
    @Binding var rested: String?
    @Binding var selected: String?
    #if os(tvOS)
    @FocusState private var focused: String?
    #endif

    private var current: String? { selected ?? (page.type == "Season" ? page.id : strip.season) ?? seasons.first?.id }
    private var episodes: [MediaItem] { strip.episodes(app) }
    private var shownSeason: MediaItem? { seasons.first { $0.id == strip.season } }

    var body: some View {
        if seasons.isEmpty { EmptyView() } else {
            VStack(alignment: .leading, spacing: 16) {
                if tabs, seasons.count > 1 || page.type == "Series" {
                    #if os(tvOS)
                    SeasonTabs(seasons: seasons, open: current ?? "") { selected = $0 }
                    #else
                    chips
                    #endif
                }
                if page.type == "Series", let overview = shownSeason?.overview?.nilIfBlank, overview != page.overview {
                    LongText(text: overview, title: shownSeason?.name ?? "", lines: 3, font: .callout, color: Theme.muted).padding(.horizontal, Theme.gutter)
                }
                #if os(iOS)
                if page.type == "Series", let season = shownSeason, let target = Catalog.detailPlayItem(item: season, nextUp: nextUp.map { [$0] } ?? [], episodes: episodes), target.id != mainPlay {
                    Button { app.play(target) } label: { Label(CatalogPresentation.playLabel(container: season, target: target), systemImage: "play.fill") }
                        .secondaryAction().padding(.horizontal, Theme.gutter)
                }
                #endif
                if let error = strip.error {
                    MessageView(symbol: "exclamationmark.triangle", title: "Couldn't load episodes", message: error, actionTitle: "Try again") {
                        Task { await strip.load(app: app, page: page, season: seasons.first { $0.id == current }) }
                    }
                } else if episodes.isEmpty {
                    if strip.loading || strip.season == nil { ProgressView().padding(.horizontal, Theme.gutter) }
                    else { Text("No episodes are available.").foregroundStyle(Theme.muted).padding(.horizontal, Theme.gutter) }
                } else {
                    // While another season is on its way its rows wait, dimmed, and the page doesn't jump.
                    episodeList.opacity(strip.loading && strip.season != current ? 0.45 : 1)
                }
            }
        }
    }

    #if os(iOS)
    private var chips: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(seasons) { season in
                        Button { selected = season.id } label: {
                            Text(season.name).font(.callout.weight(.semibold))
                                .padding(.horizontal, 16).padding(.vertical, 8)
                                .background(Capsule().fill(season.id == current ? Theme.accent : Theme.surface))
                                .foregroundStyle(season.id == current ? Theme.onAccent : .primary)
                        }
                        .buttonStyle(.plain).id(season.id)
                        .contextMenu { ItemActions(item: season) }
                        .accessibilityAddTraits(season.id == current ? .isSelected : [])
                    }
                }
                .padding(.horizontal, Theme.gutter)
            }
            .scrollClipDisabled()
            .onChange(of: current, initial: true) { _, id in if let id { proxy.scrollTo(id) } }
        }
    }
    #endif

    @ViewBuilder private var episodeList: some View {
        #if os(tvOS)
        let shown = Catalog.seasonPageEpisode(season: page.type == "Season" ? page : shownSeason, episodes: episodes, shownID: rested, nextUp: nextUp.map { [$0] } ?? [])?.id
        let small = page.type == "Season"
        let width: CGFloat = small ? 340 : Theme.wideWidth
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: Theme.cardSpacing) {
                    ForEach(episodes) { episode in
                        VStack(alignment: .leading, spacing: 14) {
                            Group {
                                if CatalogPresentation.offersPlayback(episode) {
                                    Button { app.play(episode) } label: { WideArtworkOnly(item: episode, width: width) }
                                } else {
                                    NavigationLink(value: Route.item(episode)) { WideArtworkOnly(item: episode, width: width) }
                                }
                            }
                            .buttonStyle(.card).focused($focused, equals: episode.id)
                            .contextMenu { ItemActions(item: episode) }
                            CardCaption(item: episode, wide: true, width: width, compactTitle: true)
                            if let missing = CatalogPresentation.missingLabel(episode) {
                                Text(missing).font(.caption).foregroundStyle(Theme.muted).frame(width: width, alignment: .leading)
                            }
                            // A season's page says it above, for the episode under the remote.
                            if !small, let overview = episode.overview?.nilIfBlank {
                                Text(overview).font(.caption2).foregroundStyle(Theme.muted).lineLimit(3).frame(width: width, alignment: .leading)
                            }
                        }
                        .id(episode.id)
                    }
                }
                .padding(.vertical, 24)
            }
            .contentMargins(.horizontal, Theme.gutter, for: .scrollContent)
            .scrollClipDisabled()
            .focusSection()
            .defaultFocus($focused, shown, priority: .userInitiated)
            .onChange(of: focused) { _, id in if small, let id { rested = id } }
            // The strip opens on the episode the page is about.
            .task(id: strip.season) {
                // Once the row has its cards laid out; before that there is nowhere to scroll to.
                try? await Task.sleep(for: .milliseconds(80))
                if !Task.isCancelled, focused == nil, let shown { proxy.scrollTo(shown, anchor: .leading) }
            }
        }
        #else
        LazyVStack(alignment: .leading, spacing: 14) {
            ForEach(episodes) { episode in EpisodeRow(episode: episode, shown: page.type == "Season" && episode.id == mainPlay) }
        }
        .padding(.horizontal, Theme.gutter)
        #endif
    }
}

/// iPhone/iPad episode row: thumbnail, number and title, synopsis; tap plays, the info button opens details.
struct EpisodeRow: View {
    @EnvironmentObject private var app: AppModel
    let episode: MediaItem
    /// The one the page is about.
    var shown = false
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
        .padding(8).background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(shown ? Theme.surface : .clear)).padding(-8)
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
                            LongText(text: bio, title: name).frame(maxWidth: platformValue(tv: 1200, touch: 720), alignment: .leading)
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
