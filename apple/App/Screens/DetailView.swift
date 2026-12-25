// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Everything the detail page shows, loaded together so the page appears whole.
struct DetailContent {
    var item: MediaItem
    /// For a series: its seasons, and the one the page opens on.
    var seasons: [MediaItem] = []
    var openSeason: String?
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
        // Not shown: Jellyfin item types.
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
                DetailPage(content: app.returnStops.shown(value), asSeason: seed.type == "Season", finishedLine: arrival.flatMap { app.finishedViewings.line(detailID: seed.id, arrival: $0) })
            } else if case .failed(let message) = content.phase {
                MessageView(symbol: "exclamationmark.triangle", title: tr("Couldn't open {title}", ["title": seed.displayEpisodeTitle]), message: message, actionTitle: tr("Try again")) { Task { await reload() } }
            } else {
                LoadingShapes(page: .title)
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
            // Not shown: Jellyfin item types.
            case "Series", "Season":
                // A season is its show with that season chosen.
                let show = item.type == "Season" ? item.seriesId : item.id
                if item.type == "Season", let show { result.item = (try? await client.item(account: account, id: show)) ?? item }
                async let seasons = show == nil ? [item] : client.seasons(account: account, seriesID: show!)
                async let next = try? client.nextUp(account: account, seriesID: show ?? item.id)
                // A show that can't be read leaves the season on its own.
                result.seasons = result.item.type == "Season" ? (try? await seasons) ?? [item] : try await seasons
                result.nextUp = await next?.first
                var start = result.nextUp?.isMissing == false ? result.nextUp : nil
                if start == nil, item.type == "Series" {
                    start = Catalog.detailPlayItem(item: item, nextUp: [], episodes: try await client.seriesEpisodes(account: account, seriesID: item.id))
                }
                result.openSeason = item.type == "Season" ? item.id : result.seasons.first { $0.id == start?.seasonId }?.id ?? result.seasons.first?.id
                if let season = result.openSeason { result.episodes = try await client.episodes(account: account, seriesID: show ?? item.id, seasonID: season) }
                else if let start { result.episodes = [start] }
            // Not shown: Jellyfin item type.
            case "Episode":
                if let series = item.seriesId {
                    let show = (try? await client.item(account: account, id: series)) ??
                        // Not shown: Jellyfin item type.
                        MediaItem(id: series, name: item.seriesName ?? tr("All episodes"), type: "Series")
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
            // Not shown: Jellyfin item types.
            if ["Movie", "Episode", "Video"].contains(item.type),
               let extras = try? await client.playbackExtras(account: account, itemID: item.id) {
                if !extras.chapters.isEmpty { result.item.chapters = extras.chapters }
                result.item.trickplay = extras.trickplay
            }
            // A season's are its show's, as that is the page.
            let shown = result.item
            let reads = Discovery.detailReads(type: shown.type)
            async let local = reads.trailers ? ((try? await client.localTrailers(account: account, itemID: shown.id)) ?? []) : []
            async let features = reads.extras ? ((try? await client.specialFeatures(account: account, itemID: shown.id)) ?? []) : []
            async let similar = reads.similar ? ((try? await client.similar(account: account, itemID: shown.id)) ?? []) : []
            result.trailers = reads.trailers ? Discovery.trailerChoices(local: await local, remote: shown.remoteTrailers) : []
            result.extras = Discovery.specialFeatureExtras(await features)
            result.similar = Discovery.moreLikeThis(of: shown, similar: await similar)
            return result
        }
    }
}

struct DetailPage: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @EnvironmentObject private var app: AppModel
    let content: DetailContent
    /// Opened from a season's card or link: the page is its show's, with that season chosen.
    var asSeason = false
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
    /// Of the season shown, the episode Play starts: on Apple TV the one under the remote, once there is one.
    private var episode: MediaItem? {
        guard isShow else { return nil }
        let list = strip.season == nil ? content.episodes : strip.episodes(app)
        return Catalog.showPageEpisode(title: page, season: seasonShown, episodes: list, shownID: rested, nextUp: content.nextUp.map { [$0] } ?? [])
    }
    /// Apple TV describes, plays and marks that episode; a phone's page is about the show, with its episodes below.
    private var about: MediaItem? { isTelevision ? episode : nil }
    /// What the page names, plays and marks.
    private var item: MediaItem { choice.applied(subject) }
    /// A season with nothing to play is still that season, never the whole show.
    private var subject: MediaItem { about ?? (isTelevision && isShow ? seasonShown ?? page : page) }
    /// PLAY-17 is about what was just watched, and a show's page goes on to its other episodes.
    private var finished: String? { isTelevision && isShow && item.id != app.lastPlayed ? nil : finishedLine }
    /// What is marked here can move the show's Next up to another season; the page stays on this one.
    private func staysHere() { if isShow { season = seasonShown?.id } }
    // Not shown: Jellyfin item types.
    private var isShow: Bool { ["Series", "Season"].contains(page.type) }
    #if os(tvOS)
    @FocusState private var playFocused: Bool
    @State private var opened = false
    #else
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    @State private var nameWritten = false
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
    @State private var covered = 0.0
    @AppStorage(LookSettings.backdrops) private var backdrops = true

    /// Apple TV and iPad: the picture fills the page behind everything. A phone has it at the top.
    private var standing: Bool {
        #if os(tvOS)
        return true
        #else
        return width == .regular && height == .regular
        #endif
    }

    private var standingPicture: some View {
        GeometryReader { screen in
            let whole = screen.size.height + screen.safeAreaInsets.top + screen.safeAreaInsets.bottom
            PageBackdrop(url: backdrops ? backdrop : nil, shade: pageShade(screen.size.width), covered: covered)
                .frame(height: isTelevision ? min(whole, screen.size.width * 0.85) : min(whole, Self.pictureHeight)).ignoresSafeArea()
        }
    }

    private func pageShade(_ across: CGFloat) -> PageShade {
        #if os(iOS)
        var shade = PageShade.title
        shade.text = CGRect(x: 0.02, y: 0.38, width: min(0.7, (Theme.gutter + Self.words) / max(1, across)) - 0.02, height: 0.5)
        return shade
        #else
        return isShow ? .show : .title
        #endif
    }

    /// On an iPad the picture is gone where the first row starts, so no words but the title's stand on it.
    private static let pictureHeight: CGFloat = 640
    /// How far across the words run.
    private static let words: CGFloat = platformValue(tv: 800, touch: 560)

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                VStack(alignment: .leading, spacing: platformValue(tv: 0, touch: 24)) {
                    header
                    if isShow { SeasonBrowser(page: page, seasons: content.seasons, strip: strip, first: firstSeason, shown: episode?.id, rested: $rested, selected: chosenSeason) }
                }
                SyncStayBanner(sync: app.syncPlay)
                if page.type == "Episode", let show = content.children.first {
                    Shelf(title: seasonHeading, items: Array(content.children.dropFirst()) + [show], wide: true, compactTitle: true, captions: [show.id: tr("All episodes")])
                }
                if !page.people.isEmpty { CastShelf(people: page.people) }
                if playable && !item.isMissing && about == nil { ChapterShelf(item: item) }
                if !content.trailers.isEmpty { TrailersShelf(item: isShow ? page : item, trailers: content.trailers) }
                if !content.extras.isEmpty { ExtrasShelf(extras: content.extras) }
                if !content.similar.isEmpty { Shelf(title: tr("More like this"), items: content.similar) }
                AboutTitle(item: isShow ? page : item, source: choice.line == nil ? nil : item.mediaSources.first)
            }
            .padding(.bottom, 60)
        }
        // The picture runs to the top edge, under the clock and the back button.
        .ignoresSafeArea(edges: backdrops || isTelevision ? .top : [])
        // On a large screen it stays while the rows come up over it.
        .onScrollGeometryChange(for: Double.self) { geometry in
            let up = Double(geometry.contentOffset.y + geometry.contentInsets.top) / 480
            return (min(1, max(0, up)) * 20).rounded() / 20
        } action: { _, up in covered = up }
        .background(alignment: .top) { if standing { standingPicture } }
        #if os(iOS)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 300 } action: { _, past in
            withAnimation(LookSettings.motion(.easeInOut(duration: 0.2))) { pastHeader = past }
        }
        .navigationTitle(pastHeader ? item.displayEpisodeTitle : "")
        .toolbarBackgroundVisibility(pastHeader ? .visible : .hidden, for: .navigationBar)
        .toolbar { if let target = playTarget { ToolbarItem(placement: .topBarTrailing) { PlayOnButton(remote: app.remote, item: target) } } }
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
            // A show's episodes play with what was last picked for the show; one episode's own page has the choice.
            if !isShow { await choice.load(app: app, item: subject) }
        }
        .task(id: SeasonKey(season: chosenSeason.wrappedValue ?? firstSeason, revision: app.catalogRevision)) {
            guard isShow else { return }
            await strip.load(app: app, page: page, season: SeasonEpisodes.shown(season, first: firstSeason, of: content.seasons))
        }
        // Back from the player, the line has the track picked there at once; the server's answer follows. A season whose later
        // episode was reached names that one.
        .onChange(of: app.player == nil) { _, closed in
            guard closed else { return }
            choice.showSaved()
            if isTelevision, isShow, let last = app.lastPlayed, strip.read.contains(where: { $0.id == last }) { rested = last }
        }
        .modifier(ThemeMusic(item: page))
        #if os(tvOS)
        .fullScreenCover(isPresented: $showingMore) { more }
        #else
        .sheet(isPresented: $showingMore) { more }
        #endif
        .lookSheet(isPresented: $watchingTogether) { WatchTogetherSheet(sync: app.syncPlay, item: playTarget).environmentObject(app) }
        #if os(iOS)
        .sheet(isPresented: $downloadingSeason) {
            if let account = app.account, let shown = seasonShown {
                QualitySheet(title: shown.name, account: account) { [app, showID] in try await app.downloads.options(account: account, series: showID, season: shown.id) }.environmentObject(app)
            }
        }
        #endif
        .lookSheet(isPresented: $findingSubtitles) {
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
        TitleMore(item: isShow ? page : item, target: playTarget, season: isShow ? seasonShown : nil, playAll: startedShow, fromStart: playTarget != nil && offersRestart, trailer: content.trailers.first, downloadSeason: { after { downloadingSeason = true } }, findSubtitles: { after { findingSubtitles = true } }, watchTogether: { after { watchingTogether = true } })
            .environmentObject(app)
    }
    private func after(_ open: @escaping () -> Void) { Task { try? await Task.sleep(for: .milliseconds(450)); open() } }

    private struct ChoiceKey: Equatable { let item: String; let revision: Int }
    private struct SeasonKey: Equatable { let season: String?; let revision: Int }
    private var chosenSeason: Binding<String?> { Binding(get: { season }, set: { season = $0; rested = nil }) }
    /// A show already begun can be started over from its first episode.
    private var startedShow: Bool { page.type == "Series" && (content.nextUp.map { $0.isResumable || ($0.parentIndexNumber, $0.indexNumber) != (1, 1) } ?? false) }

    private var playable: Bool { CatalogPresentation.offersPlayback(item) }

    /// Where a show opens: the season that was asked for, else the one a viewer is in.
    private var firstSeason: String? { content.openSeason }

    /// What the main button plays: the item itself, or for a series the next episode.
    private var playTarget: MediaItem? {
        // LIVE-09: a DVR recording plays itself (the core's rule covers library types only).
        if isShow { return episode }
        if item.type == "Recording" { return CatalogPresentation.offersPlayback(item) ? item : nil }
        return Catalog.detailPlayItem(item: item, nextUp: [], episodes: [])
    }

    private var seasonHeading: String {
        guard let n = item.parentIndexNumber else { return tr("More episodes") }
        // For translators: a heading over more special episodes of a show, those outside its seasons.
        if n == 0 { return tr("More specials") }
        // For translators: {season} is a year, for a show whose seasons are years.
        if n >= 1900 { return tr("More from {season}", ["season": String(n)]) }
        return tr("More from Season {n}", ["n": n])
    }

    @ViewBuilder private var header: some View {
        #if os(iOS)
        let top: CGFloat = standing ? 330 : height == .compact ? 200 : backdrops ? 328 : 150
        VStack(alignment: .leading, spacing: 0) {
            // The title's lettering stands on this line, however tall it is.
            VStack(alignment: .leading, spacing: 8) {
                if let show = content.children.first, page.type == "Episode" {
                    NavigationLink(value: show.route) { TitleLogo(item: item, fallback: show.name, fit: logoFit) }.buttonStyle(.plain)
                        .accessibilityLabel(show.name).accessibilityHint(tr("Opens the show"))
                    Text(item.displayEpisodeTitle).look(.rowHeading).accessibilityAddTraits(.isHeader)
                } else {
                    TitleLogo(item: item, fallback: item.displayEpisodeTitle, fit: logoFit)
                }
            }
            // A name of many lines starts below the clock and the back button.
            .padding(.top, 110).frame(maxWidth: .infinity, minHeight: top, alignment: .bottomLeading)
            VStack(alignment: .leading, spacing: 12) {
                metadataLine
                if standing { overviewText(lines: 3) }
                if let missing = CatalogPresentation.missingLabel(item) { Text(missing).look(.body).foregroundStyle(Theme.muted) }
                actions.padding(.top, standing ? 8 : 6)
                finishedText
                if !standing { overviewText(lines: 4) }
            }
            .padding(.top, 12)
        }
        .padding(.horizontal, Theme.gutter)
        .onPreferenceChange(WrittenName.self) { nameWritten = $0 }
        .background(alignment: .top) {
            if !standing, backdrops {
                ArtworkImage(url: backdrop, placeholderSymbol: "")
                    // The largest text covers the picture, which may hold words of its own.
                    .opacity(textSize.isAccessibilitySize ? 0.4 : 1)
                    .frame(maxWidth: .infinity).frame(height: top + 12)
                    .overlay(LinearGradient(stops: nameWritten ? WrittenName.shade : [.init(color: .clear, location: 0.45), .init(color: Theme.background, location: 1)], startPoint: .top, endPoint: .bottom))
                    .overlay(alignment: .top) {
                        LinearGradient(colors: [Theme.background.opacity(DesignTokens.touchTopShade), .clear], startPoint: .top, endPoint: .bottom).frame(height: DesignTokens.touchTopShadeHeight)
                    }
                    .accessibilityHidden(true)
                    .ignoresSafeArea(edges: .horizontal) // to both edges beside the camera, too
            }
        }
        #else
        if isShow { televisionShow } else { televisionHeader }
        #endif
    }

    #if os(iOS)
    private var logoFit: LogoFit { standing ? DesignTokens.wideLogo : DesignTokens.logo }

    @ViewBuilder private func overviewText(lines: Int) -> some View {
        if let overview = item.overview?.nilIfBlank {
            LongText(text: overview, title: item.displayEpisodeTitle, lines: lines).frame(maxWidth: Self.words, alignment: .leading)
        }
    }
    #endif

    #if os(tvOS)
    /// CAT-06: the show's lettering, then the episode under the remote. Every line has its place, so nothing below moves
    /// while the remote goes along the episodes.
    private var televisionShow: some View {
        VStack(alignment: .leading, spacing: 0) {
            TitleLogo(item: page, fallback: page.name, fit: DesignTokens.logo.within(150)).frame(height: 250, alignment: .bottomLeading)
            Text(item.numberedEpisodeTitle).look(.button).foregroundStyle(Theme.text).lineLimit(1).padding(.top, 16).frame(height: 64, alignment: .top)
            metadataLine.lineLimit(1).frame(height: 48, alignment: .top)
            Group {
                if finished != nil { finishedText }
                else if let overview = item.overview?.nilIfBlank { LongText(text: overview.oneParagraph, title: item.displayEpisodeTitle, lines: 2) }
            }
            .frame(maxWidth: Self.words, alignment: .leading).frame(height: 112, alignment: .top).focusSection()
            actions.frame(height: 142, alignment: .top)
        }
        .padding(.horizontal, Theme.gutter)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(OpensOnPlay(focus: $playFocused, opened: $opened))
    }

    /// Everything stands up from the buttons, so a short text leaves no hole and the first row is always in the same place.
    private var televisionHeader: some View {
        VStack(alignment: .leading, spacing: 0) {
            TitleLogo(item: item, fallback: item.type == "Episode" ? (item.seriesName ?? item.displayEpisodeTitle) : item.name)
            if item.type == "Episode", item.seriesName != nil {
                Text([item.episodeMarker, item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ")).look(.rowHeading)
                    .lineLimit(1).padding(.top, 20).accessibilityAddTraits(.isHeader)
            }
            metadataLine.padding(.top, item.type == "Episode" ? 12 : 32)
            if let overview = item.overview?.nilIfBlank {
                LongText(text: overview, title: item.displayEpisodeTitle, lines: 3).frame(maxWidth: Self.words, alignment: .leading).padding(.top, 16).focusSection()
            }
            if let missing = CatalogPresentation.missingLabel(item) { Text(missing).look(.button).foregroundStyle(Theme.muted).padding(.top, 16) }
            finishedText.padding(.top, finished == nil ? 0 : 16)
            actions.padding(.top, 40)
        }
        .padding(.horizontal, Theme.gutter)
        .frame(maxWidth: .infinity, minHeight: 906, alignment: .bottomLeading)
        .modifier(OpensOnPlay(focus: $playFocused, opened: $opened))
    }

    #endif

    @ViewBuilder private var finishedText: some View {
        if let finished {
            Text(finished)
                .look(platformValue(tv: .button, touch: .cardTitle))
                .foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("detail:finished")
        }
    }

    private var backdrop: URL? {
        guard let account = app.account, let client = app.client else { return nil }
        let item = isShow ? page : item
        return client.artworkURL(account: account, item: item, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280))
            ?? client.artworkURL(account: account, item: item, kind: .wide, width: 1280)
    }

    /// "4K · Dolby Vision"; the rest of the file is in About.
    private var pictureFacts: String? {
        DetailMediaFacts(source: item.mediaSources.first, preferredLanguage: "").picture.joined(separator: " · ").nilIfBlank
    }

    /// The same facts in the same order as Home's hero and Android's page (HOME-21).
    @ViewBuilder private var metadataLine: some View {
            let facts = item.heroFacts(nowMillis: Int64(Date().timeIntervalSince1970 * 1000))
            let seasons = content.seasons.filter { $0.indexNumber != 0 }.count
            let parts: [String] = [
                about == nil ? facts.episodeCode : nil,
                item.type == "Series" ? item.seriesYears : item.isMissing ? item.airDateLabel : facts.year.map(String.init),
                item.type == "Series" && seasons > 0 ? trn(seasons, "{n} season", "{n} seasons", ["n": counted(seasons)]) : nil,
                item.type == "Series" ? nil : facts.runtime, facts.officialRating,
                facts.communityRating.map { "★ " + decimal($0, places: 1, fixed: true) },
                pictureFacts,
            ].compactMap { $0 }
            if !parts.isEmpty { Text(Format.facts(parts)).look(.facts).foregroundStyle(Theme.muted) }
    }

    @ViewBuilder private var actions: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 16) {
                if let target = playTarget {
                    Button { play(target) } label: { Label(playLabel(target), systemImage: "play.fill") }
                        .primaryAction().focused($playFocused)
                }
                HStack(alignment: .top, spacing: 0) { iconActions }
            }
            .focusSection()
            if !isShow { PlayChoiceLine(choice: choice).frame(minHeight: 52, alignment: .leading).focusSection() }
        }
        #else
        if standing, !textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .top, spacing: 8) {
                    mainButton.frame(minWidth: 200).fixedSize(horizontal: true, vertical: false)
                    HStack(alignment: .top, spacing: 0) { iconActions }.fixedSize(horizontal: true, vertical: false).padding(.top, -8)
                }
                PlayChoiceLine(choice: choice)
            }
        } else {
            VStack(alignment: .leading, spacing: 12) {
                mainButton
                if textSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 0) { iconActions }
                } else {
                    HStack(alignment: .top, spacing: 0) { iconActions }
                }
                PlayChoiceLine(choice: choice)
            }
            .frame(maxWidth: 560, alignment: .leading)
        }
        #endif
    }

    /// PLAY-17: after a viewing played to its end, Play is "Play again" and Play from start isn't offered.
    // Not shown: Jellyfin item types.
    private var playsAgain: Bool { finished != nil && !["Series", "Season"].contains(item.type) }
    private var offersRestart: Bool { CatalogPresentation.offersRestart(item) && !playsAgain }

    private func play(_ target: MediaItem) {
        if playsAgain { app.play(target, fromStart: true) } else { app.play(target) }
    }

    #if os(iOS)
    @ViewBuilder private var mainButton: some View {
        if let target = playTarget {
            Button { play(target) } label: { Label(playLabel(target), systemImage: "play.fill").frame(maxWidth: .infinity) }.primaryAction()
        }
    }
    #endif

    /// At most four round buttons beside or under Play, the last one More.
    @ViewBuilder private var iconActions: some View {
        #if os(tvOS)
        if playTarget != nil, offersRestart {
            // For translators: under a round button beside Resume: play this from its beginning.
            Button { app.play(item, fromStart: true) } label: { Label(tr("From start"), systemImage: "arrow.counterclockwise") }.roundAction()
        }
        // An empty season, or one that couldn't be read, names no episode: the button would mark all of it unasked.
        if !(isShow && about == nil && item.type == "Season") { watchedButton }
        favoriteButton
        // For translators: a menu with what else can be done with this title.
        if offersMore { Button { staysHere(); showingMore = true } label: { Label(tr("More"), systemImage: "ellipsis") }.roundAction() }
        #else
        watchedButton; favoriteButton
        if playable { DownloadControl(item: item) }
        else if isShow, let shown = seasonShown { SeasonDownload(season: shown, series: showID) }
        // For translators: a menu with what else can be done with this title.
        if offersMore { Button { staysHere(); showingMore = true } label: { Label(tr("More"), systemImage: "ellipsis") }.titleIcon() }
        #endif
    }

    private var showID: String { page.type == "Series" ? page.id : (page.seriesId ?? page.id) }
    // Not shown: Jellyfin item types.
    private var offersMore: Bool { !item.isMissing && ["Movie", "Episode", "Video", "Series"].contains(item.type) }

    /// What Watched marks: a page opened as a season marks the season it shows, never the show around it.
    private var marked: MediaItem { asSeason && item.type == "Series" ? seasonShown ?? item : item }

    private var watchedButton: some View {
        Button { Task { await toggleWatched() } } label: {
            // For translators: the name of the button that marks a title watched.
            Label(tr("Watched"), systemImage: "checkmark")
        }
        #if os(tvOS)
        .roundAction(on: marked.isWatched, disc: true)
        #else
        .titleIcon(on: marked.isWatched, disc: true)
        #endif
        .accessibilityLabel(marked.type == "Season"
                            ? (marked.isWatched ? tr("Mark {season} as unwatched", ["season": marked.name]) : tr("Mark {season} as watched", ["season": marked.name]))
                            : marked.isWatched ? tr("Mark as unwatched") : tr("Mark as watched"))
    }

    private var favoriteButton: some View {
        Button { Task { await toggleFavorite() } } label: {
            // For translators: the button with a heart that keeps a title among the favorites.
            Label(tr("Favorite"), systemImage: item.userData.isFavorite ? "heart.fill" : "heart")
        }
        #if os(tvOS)
        .roundAction(on: item.userData.isFavorite)
        #else
        .titleIcon(on: item.userData.isFavorite)
        #endif
        .accessibilityLabel(item.userData.isFavorite ? tr("Remove from favorites") : tr("Add to favorites"))
    }

    private func playLabel(_ target: MediaItem) -> String {
        CatalogPresentation.playLabel(container: item, target: target, finished: finished != nil)
    }

    private func toggleWatched() async {
        // The one just marked stays on a season's page, so a second press takes it back.
        if about != nil { rested = item.id }
        staysHere()
        await app.toggleWatched(marked)
    }

    private func toggleFavorite() async {
        await app.toggleFavorite(item)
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

private extension String {
    /// Where there is room for two lines, a line break in the text would waste one.
    var oneParagraph: String { split(whereSeparator: \.isWhitespace).joined(separator: " ") }
}

extension MediaItem {
    /// Its card in words: number, title, length and whether it was watched.
    var spokenTitle: String { commas([type == "Episode" ? numberedEpisodeTitle : displayEpisodeTitle, episodeLength, isWatched ? tr("Watched") : nil].compactMap { $0 }) }
    /// "46m", or what is left of one that was started, or why it can't be played yet.
    var episodeLength: String? { CatalogPresentation.missingLabel(self) ?? Format.remaining(self) ?? Format.runtime(runTimeTicks) }
}

/// A show's seasons and the chosen one's episodes.
struct SeasonBrowser: View {
    @EnvironmentObject private var app: AppModel
    let page: MediaItem
    let seasons: [MediaItem]
    @ObservedObject var strip: SeasonEpisodes
    /// Where the page opened.
    var first: String?
    /// The episode Play starts: where Apple TV's row opens.
    var shown: String?
    @Binding var rested: String?
    @Binding var selected: String?
    #if os(tvOS)
    @FocusState private var focused: String?
    #else
    @Environment(\.horizontalSizeClass) private var width
    #endif

    private var current: String? { selected ?? first ?? strip.season ?? seasons.first?.id }
    private var episodes: [MediaItem] { strip.episodes(app) }

    var body: some View {
        if seasons.isEmpty { EmptyView() } else {
            VStack(alignment: .leading, spacing: platformValue(tv: 0, touch: 14)) {
                #if os(tvOS)
                SeasonTabs(seasons: seasons, open: current ?? "") { selected = $0 }.frame(height: DesignTokens.tabHeight)
                #else
                picker.padding(.horizontal, Theme.gutter)
                #endif
                if let error = strip.error {
                    MessageView(symbol: "exclamationmark.triangle", title: tr("Couldn't load episodes"), message: error, actionTitle: tr("Try again")) {
                        Task { await strip.load(app: app, page: page, season: seasons.first { $0.id == current }) }
                    }
                } else if episodes.isEmpty {
                    if strip.loading || strip.season == nil { LoadingShapes(page: .episodes).frame(height: platformValue(tv: Theme.wideWidth * 0.5625 + 40, touch: 400)) }
                    else { Text(tr("No episodes are available.")).look(.body).foregroundStyle(Theme.muted).padding(.horizontal, Theme.gutter).padding(.top, platformValue(tv: 20, touch: 0)) }
                } else {
                    // While another season is on its way its rows wait, dimmed, and the page doesn't jump.
                    episodeList.opacity(strip.loading && strip.season != current ? 0.45 : 1)
                }
            }
        }
    }

    #if os(iOS)
    @ViewBuilder private var picker: some View {
        let name = seasons.first { $0.id == current }?.name ?? tr("Episodes")
        if seasons.count > 1 {
            Menu {
                Picker(tr("Season"), selection: Binding(get: { current }, set: { selected = $0 })) { ForEach(seasons) { Text($0.name).tag(Optional($0.id)) } }
            } label: {
                HStack(spacing: 8) {
                    Text(name).look(.rowHeading)
                    Image(systemName: "chevron.down").look(.small, .bold)
                }
                .foregroundStyle(Theme.text).frame(minHeight: 44).contentShape(Rectangle())
            }
            .accessibilityLabel(tr("Season: {name}", ["name": name]))
        } else { Text(name).look(.rowHeading).accessibilityAddTraits(.isHeader) }
    }

    private var episodeList: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: width == .regular ? 420 : 280), spacing: 32, alignment: .top)], alignment: .leading, spacing: 20) {
            ForEach(episodes) { EpisodeRow(episode: $0) }
        }
        .padding(.horizontal, Theme.gutter)
    }
    #else
    private var episodeList: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: Theme.cardSpacing) {
                    ForEach(episodes) { episode in
                        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
                            Group {
                                if CatalogPresentation.offersPlayback(episode) {
                                    Button { app.play(episode) } label: { WideArtworkOnly(item: episode, width: Theme.wideWidth) }
                                        .accessibilityLabel(episode.spokenTitle)
                                } else {
                                    NavigationLink(value: Route.item(episode)) { WideArtworkOnly(item: episode, width: Theme.wideWidth) }
                                        .accessibilityLabel(episode.spokenTitle)
                                }
                            }
                            .buttonStyle(.lookCard).focused($focused, equals: episode.id)
                            .contextMenu { ItemActions(item: episode) }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(episode.numberedEpisodeTitle).look(.cardTitle).foregroundStyle(focused == episode.id ? Theme.text : Theme.muted)
                                if let length = episode.episodeLength { Text(length).look(.small).foregroundStyle(Theme.muted) }
                            }
                            .lineLimit(1).frame(width: Theme.wideWidth, alignment: .leading).accessibilityHidden(true)
                        }
                        .id(episode.id)
                    }
                }
                .padding(.vertical, 20)
            }
            .contentMargins(.horizontal, Theme.gutter, for: .scrollContent)
            .scrollClipDisabled()
            .focusSection()
            .defaultFocus($focused, shown, priority: .userInitiated)
            .onChange(of: focused) { _, id in if let id { rested = id } }
            // The strip opens on the episode the page is about.
            .task(id: strip.season) {
                // Once the row has its cards laid out; before that there is nowhere to scroll to.
                try? await Task.sleep(for: .milliseconds(80))
                if !Task.isCancelled, focused == nil, let shown { proxy.scrollTo(shown, anchor: .leading) }
            }
        }
    }
    #endif
}

#if os(iOS)
/// An episode on a phone or a tablet: its picture plays it, its words open its page.
struct EpisodeRow: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    let episode: MediaItem

    var body: some View {
        let stacked = textSize.isAccessibilitySize
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        layout {
            Group {
                if CatalogPresentation.offersPlayback(episode) {
                    Button { app.play(episode) } label: { picture }.accessibilityLabel(tr("Play {episode}", ["episode": episode.spokenTitle]))
                } else {
                    NavigationLink(value: Route.item(episode)) { picture }.accessibilityLabel(tr("Details for {episode}", ["episode": episode.spokenTitle]))
                }
            }
            .buttonStyle(.plain)
            NavigationLink(value: Route.item(episode)) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(episode.numberedEpisodeTitle).look(.cardTitle).foregroundStyle(Theme.text).lineLimit(stacked ? 4 : 2)
                    if let length = episode.episodeLength { Text(length).look(.small).foregroundStyle(Theme.muted) }
                    if let overview = episode.overview?.nilIfBlank { Text(overview.oneParagraph).look(.small).foregroundStyle(Theme.muted).lineLimit(2) }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .contextMenu { ItemActions(item: episode) }
    }

    private var picture: some View {
        ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: episode, kind: .wide, width: 432) }, placeholderSymbol: "tv")
            .frame(width: 144, height: 81).cardMarks(episode, small: true)
            .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
    }
}
#endif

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
            SectionHeader(title: tr("Cast & crew")).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: platformValue(tv: 32, touch: 16)) {
                    ForEach(merged) { person in
                        NavigationLink(value: Route.person(id: person.id, name: person.name)) {
                            VStack(spacing: Theme.captionSpacing) {
                                // Not shown: Jellyfin image type.
                                ArtworkImage(url: app.account.flatMap { app.client?.image(account: $0, id: person.id, type: "Primary", tag: nil, width: 400) }, placeholderSymbol: "person")
                                    .frame(width: DesignTokens.personWidth, height: DesignTokens.personWidth)
                                    .clipShape(Circle())
                                    #if os(tvOS)
                                    .modifier(FaceRing())
                                    #endif
                                VStack(spacing: 2) {
                                    Text(person.name).look(.cardTitle).lineLimit(1)
                                    Text(person.role?.nilIfBlank ?? person.type ?? "").look(.small).foregroundStyle(Theme.muted).lineLimit(1)
                                }
                            }
                            .frame(width: DesignTokens.personWidth)
                        }
                        #if os(tvOS)
                        .buttonStyle(TVPlainStyle())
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
                // For translators: the parts a film is divided into.
                SectionHeader(title: tr("Chapters")).padding(.horizontal, Theme.gutter)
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
                play(card) { picture(card) }.buttonStyle(.lookCard)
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
            .accessibilityLabel(tr("Play {chapter} at {time}", ["chapter": card.name, "time": card.start]))
    }

    private func picture(_ card: ChapterCard) -> some View {
        ChapterPicture(item: item, chapter: card, source: item.mediaSources.first?.id, seconds: Ticks.seconds(card.startTicks))
            .frame(width: Self.width, height: platformValue(tv: 191, touch: 100)).clipped().background(Theme.surface)
    }

    private func caption(_ card: ChapterCard) -> some View {
        VStack(alignment: .leading, spacing: platformValue(tv: 2, touch: 6)) {
            Text(card.name).look(platformValue(tv: .cardTitle, touch: .button)).lineLimit(2)
            Text(card.start).look(platformValue(tv: .small, touch: .body)).monospacedDigit().foregroundStyle(Theme.muted)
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
                    // Not shown: Jellyfin image type.
                    ArtworkImage(url: app.account.flatMap { app.client?.image(account: $0, id: personID, type: "Primary", tag: nil, width: 400) }, placeholderSymbol: "person")
                        .frame(width: platformValue(tv: 220, touch: 96), height: platformValue(tv: 220, touch: 96))
                        .clipShape(Circle())
                    Text(name).look(.pageName)
                }
                .padding(.horizontal, Theme.gutter)
                if let person {
                    VStack(alignment: .leading, spacing: 12) {
                        if let facts = person.personFacts(today: Date.now.ISO8601Format()) {
                            Text(facts).look(.button).foregroundStyle(Theme.muted)
                        }
                        if let bio = person.overview?.nilIfBlank {
                            LongText(text: bio, title: name).frame(maxWidth: platformValue(tv: 1200, touch: 720), alignment: .leading)
                        }
                    }.padding(.horizontal, Theme.gutter)
                }
                switch items.phase {
                case .loading: LoadingShapes(page: .shelves).frame(height: Theme.posterWidth * 4)
                case .failed(let message): MessageView(symbol: "exclamationmark.triangle", title: tr("Couldn't load"), message: message)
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
        Button { remote.choose(playing: item) } label: { Image(systemName: remote.link == .attached ? "tv.fill" : "tv") }
            .accessibilityLabel(tr("Play on TV")).accessibilityIdentifier("play-on")
    }
}
#endif

/// What the page's first screen leaves out: its line, genres, makers, when it would end, and what is in the file.
#if os(tvOS)
/// The page opens on Play, not on the words above it; coming back from further in keeps the viewer's place.
private struct OpensOnPlay: ViewModifier {
    @FocusState.Binding var focus: Bool
    @Binding var opened: Bool
    func body(content: Content) -> some View {
        content.defaultFocus($focus, true).onAppear { if !opened { opened = true; focus = true } }
    }
}
#endif

private struct AboutTitle: View {
    let item: MediaItem
    /// Set when the page's own line already names the sound and subtitles.
    let source: MediaSource?

    private var lines: [String] {
        let facts = DetailMediaFacts(source: item.mediaSources.first, preferredLanguage: Locale.current.language.languageCode?.identifier ?? "")
        let file = (facts.badges + (source == nil ? [facts.audio?.text, facts.subtitle?.text].compactMap { $0 } : [])).joined(separator: " · ")
        let end = item.heroFacts(nowMillis: Int64(Date().timeIntervalSince1970 * 1000)).endsAtEpochMillis.map {
            let formatter = DateFormatter()
            formatter.locale = Words.locale
            formatter.dateStyle = .none
            formatter.timeStyle = .short
            return tr("Ends at {time}", ["time": Words.given(formatter.string(from: Date(timeIntervalSince1970: Double($0) / 1000)))])
        }
        return [item.genres.joined(separator: " · ").nilIfBlank, item.type == "Series" ? item.seriesNetwork : nil, CatalogRules.detailCreditsChoices(item.people).first, file.nilIfBlank, end].compactMap { $0 }
    }

    var body: some View {
        let tagline = CatalogRules.detailTagline(item.taglines), lines = lines
        if tagline != nil || !lines.isEmpty {
            VStack(alignment: .leading, spacing: Theme.headingSpacing) {
                // For translators: heading over a film's or show's tagline, makers and genres.
                SectionHeader(title: tr("About"))
                VStack(alignment: .leading, spacing: platformValue(tv: 10, touch: 6)) {
                    if let tagline { Text(tagline).look(.body, .semibold).foregroundStyle(Theme.text) }
                    ForEach(lines, id: \.self) { Text($0).look(.body).foregroundStyle(Theme.muted) }
                }
                .frame(maxWidth: platformValue(tv: 1100, touch: 640), alignment: .leading)
                #if os(tvOS)
                .padding(.vertical, 14).padding(.horizontal, TVRow.inset).modifier(TVReadable()).padding(.horizontal, -TVRow.inset)
                #endif
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Theme.gutter)
        }
    }
}
