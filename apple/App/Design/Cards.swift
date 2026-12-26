// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Where a card leads when chosen.
enum Route: Hashable {
    case item(MediaItem)
    case library(MediaItem)
    /// One genre of a library, on a page of its own.
    case genre(MediaItem, String)
    /// All of one kind in a collection (BROWSE-12).
    case kind(MediaItem, TitleKind)
    case person(id: String, name: String)
    /// PHOTO-01: a photo opens full screen among its folder's photos, in the grid's order.
    case photo(MediaItem, sortBy: String, descending: Bool)
    /// LIVE-01: the Live TV destination (Channels, Guide, Recordings, Schedules), never an item grid.
    case liveTV
    /// MUS-01, MUS-02: a music library or an album, artist, genre, playlist or song page.
    case music(MusicRoute)
}

struct TitleKind: Hashable { let id, title: String; let types: [String] }

extension MediaItem: @retroactive Hashable {
    public func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

extension MediaItem {
    var route: Route {
        if isLiveTvLibrary { return .liveTV }
        if let music = musicRoute { return .music(music) }
        if type == "CollectionFolder" || type == "UserView" || (collectionType != nil && type != "BoxSet") { return .library(self) }
        if type == "Person" { return .person(id: id, name: name) }
        if type == "Photo" { return .photo(self, sortBy: "SortName", descending: false) }
        if type == "Folder" || type == "PhotoAlbum" { return .library(self) }
        return .item(self)
    }

    /// The route from a library grid: a photo keeps the grid's sort (a random grid falls back to name order).
    func route(in query: LibraryQuery) -> Route {
        guard type == "Photo", query.sort != .random else { return route }
        return .photo(self, sortBy: query.sort == .name ? "SortName" : "\(query.sort.rawValue),SortName", descending: query.descending)
    }

    /// Second line under a card title.
    var cardSubtitle: String? { type == "Season" ? seriesName : cardCaption }

    var symbol: String {
        switch type {
        // Not shown: Jellyfin item types.
        case "Series", "Season", "Episode": return "tv"
        case "BoxSet": return "square.stack"
        // Not shown: Jellyfin item type.
        case "Person": return "person"
        case "MusicAlbum": return "square.stack"
        case "MusicArtist": return "music.mic"
        case "MusicGenre": return "guitars"
        // Not shown: Jellyfin item type.
        case "Audio": return "music.note"
        // Not shown: Jellyfin item type.
        case "Playlist" where mediaType == "Audio": return "music.note.list"
        default: break
        }
        // CAT-20: a library, playlist or folder shows the kind of media it holds.
        switch CatalogRules.placeholderKind(self) {
        case "shows": return "tv"
        case "music": return "music.note"
        case "videos": return "video"
        case "photos": return "photo"
        case "books": return "book"
        case "livetv": return "tv.and.mediabox"
        case "playlists": return "play.square.stack"
        case "collections": return "square.stack"
        case "folder": return "folder"
        default: return "film"
        }
    }
}

/// Small overlay showing watched state or how many episodes are left.
struct WatchBadge: View {
    let item: MediaItem
    @AppStorage(LookSettings.ticks) private var ticks = true
    var body: some View {
        if !ticks {
            EmptyView()
        } else if case .unplayed(let unplayed) = item.cardBadge, item.musicRoute == nil {
            if let n = Int(unplayed) {
                count(counted(n)).accessibilityLabel(trn(n, "{n} unwatched", "{n} unwatched", ["n": counted(n)]))
            } else {
                count(unplayed).accessibilityLabel(tr("{count} unwatched", ["count": unplayed]))
            }
        } else if case .titles(let titles) = item.cardBadge {
            if let n = Int(titles) {
                // For translators: counts films and shows.
                count(counted(n)).accessibilityLabel(trn(n, "{n} title", "{n} titles", ["n": counted(n)]))
            } else {
                count(titles).accessibilityLabel(trn(999, "{n}+ titles", "{n}+ titles", ["n": 999]))
            }
        } else if item.cardBadge == .watched, item.musicRoute == nil {
            // A played song or album isn't "watched"; music cards carry no watched mark.
            Image(systemName: "checkmark")
                .font(.system(size: DesignTokens.badgeTick * 0.8, weight: .bold))
                .foregroundStyle(Theme.onAmber)
                .frame(width: DesignTokens.badgeSize, height: DesignTokens.badgeSize)
                .background(Circle().fill(Theme.amber))
                .padding(DesignTokens.badgeRing)
                .background(Circle().fill(Theme.background))
                .padding(-DesignTokens.badgeRing)
                // For translators: the name of the button that marks a title watched.
                .accessibilityLabel(tr("Watched"))
        }
    }

    private func count(_ label: String) -> some View {
        Text(label)
            .look(.small, .semibold, digits: true).foregroundStyle(Theme.text)
            .padding(.horizontal, DesignTokens.badgeCountPadding)
            .frame(minWidth: DesignTokens.badgeSize, minHeight: DesignTokens.badgeSize)
            .background(Capsule().fill(DesignTokens.badge))
    }
}

/// What a card's picture carries: one badge at its corner, and how far it was watched along its foot.
struct CardMarks: ViewModifier {
    let item: MediaItem
    var progress: Double?
    /// A picture too small for the full marks.
    var small = false
    func body(content: Content) -> some View {
        content
            .overlay(alignment: .bottom) {
                if let progress {
                    let inset = small ? 4 : DesignTokens.progressInset
                    LinearGradient(colors: [.black.opacity(0), .black.opacity(0.7)], startPoint: .top, endPoint: .bottom)
                        .frame(height: small ? 20 : DesignTokens.progressShadeHeight)
                        .overlay(alignment: .bottom) { ProgressStrip(value: progress).padding(inset) }
                }
            }
            .overlay(alignment: .topTrailing) {
                WatchBadge(item: item).scaleEffect(small ? 0.75 : 1, anchor: .topTrailing).padding(small ? 4 : DesignTokens.badgeInset)
            }
    }
}

extension View {
    func cardMarks(_ item: MediaItem, small: Bool = false) -> some View { modifier(CardMarks(item: item, progress: item.cardProgress(), small: small)) }
}

/// A poster card: 2:3 artwork with title and year beneath.
struct PosterCard: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    var width: CGFloat = Theme.posterWidth
    var showsText = true
    var homeSubtitle: String?
    var isHome = false
    /// Height over width: 1.5 for posters, 1 for music's square covers.
    var aspect: CGFloat = 1.5

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
            artwork
            if showsText {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.displayEpisodeTitle).look(.cardTitle).foregroundStyle(Theme.text).lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                    if let subtitle = isHome ? (homeSubtitle ?? item.cardCaption) : item.cardSubtitle { Text(subtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
                }
                .frame(width: width, alignment: .leading)
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var artwork: some View {
        let image = ItemArtwork(item: item, width: Int(width * 3))
            .frame(width: width, height: width * aspect)
            .cardMarks(item)
        #if os(tvOS)
        image
        #else
        image.clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
        #endif
    }
}

/// A 16:9 card for Continue watching, Next up and episodes.
struct WideCard: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    var width: CGFloat = Theme.wideWidth
    /// Episodes inside their own season don't need the series name repeated.
    var compactTitle = false
    var homeSubtitle: String?
    var isHome = false

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
            artwork
            VStack(alignment: .leading, spacing: 2) {
                Text(title).look(.cardTitle).foregroundStyle(Theme.text).lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                if let subtitle { Text(subtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
            }
            .frame(width: width, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }

    private var title: String {
        if !isHome, item.type == "Episode", !compactTitle, let series = item.seriesName { return series }
        return item.displayEpisodeTitle
    }

    private var subtitle: String? {
        if item.isMissing, let missing = CatalogPresentation.missingLabel(item) { return missing }
        if isHome { return homeSubtitle ?? item.cardCaption }
        if item.type == "Episode" {
            let label = Format.episode(item)
            let detail = compactTitle ? [label.nilIfBlank, Format.runtime(item.runTimeTicks)] : [label.nilIfBlank, item.displayEpisodeTitle]
            return detail.compactMap { $0 }.joined(separator: " · ").nilIfBlank
        }
        return homeSubtitle ?? Format.remaining(item) ?? item.productionYear.map(String.init)
    }

    @ViewBuilder private var artwork: some View {
        let image = ResumeCardImage(item: item, width: width)
            .frame(width: width, height: width * 9 / 16)
            .cardMarks(item)
        #if os(tvOS)
        image
        #else
        image.clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
        #endif
    }

    private var url: URL? {
        guard let account = app.account, let client = app.client else { return nil }
        return client.artworkURL(account: account, item: item, kind: .wide, width: Int(width * 3))
    }
}

/// A card that opens a route. On Apple TV the caption stands outside the button, so only the picture grows.
struct CardLink<Label: View, Below: View>: View {
    let route: Route
    let spokenTitle: String
    var round = false
    @ViewBuilder var label: () -> Label
    @ViewBuilder var below: () -> Below
    @FocusState private var focused: Bool

    var body: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
            Group {
                if round { link.buttonStyle(.lookFace) } else { link.buttonStyle(.lookCard) }
            }
            .focused($focused)
            .accessibilityLabel(spokenTitle)
            below().environment(\.cardFocused, focused).accessibilityHidden(true)
        }
        #else
        NavigationLink(value: route) {
            VStack(alignment: .leading, spacing: Theme.captionSpacing) { label(); below() }
        }
        .buttonStyle(.plain)
        #endif
    }

    private var link: some View { NavigationLink(value: route) { label() } }
}

private struct CardFocused: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// The remote is on the picture this caption belongs to.
    var cardFocused: Bool {
        get { self[CardFocused.self] }
        set { self[CardFocused.self] = newValue }
    }
}

/// Card for any item, choosing poster or wide art.
struct ItemCard: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.inContinueWatching) private var inWatching
    let item: MediaItem
    var wide = false
    var width: CGFloat?
    var compactTitle = false
    var homeSubtitle: String?
    var isHome = false
    var route: Route?
    /// Square covers for music results.
    var square = false

    #if os(tvOS)
    @Environment(\.homeSong) private var homeSong
    #endif

    var body: some View {
        #if os(tvOS)
        if item.id == HomeSong.id {
            if let homeSong { HomeSongCard(song: homeSong, wide: wide, width: width ?? (wide ? Theme.wideWidth : Theme.posterWidth)) }
        } else { card }
        #else
        card
        #endif
    }

    @ViewBuilder private var card: some View {
        #if os(tvOS)
        CardLink(route: route ?? item.route, spokenTitle: commas([item.displayEpisodeTitle, homeSubtitle ?? item.cardSubtitle].compactMap { $0 }), round: item.type == "Person") {
            if item.type == "Person" {
                PosterArtworkOnly(item: item, width: width ?? Theme.posterWidth, aspect: 1)
            } else if wide { WideArtworkOnly(item: item, width: width ?? Theme.wideWidth) } else { PosterArtworkOnly(item: item, width: width ?? Theme.posterWidth, aspect: square ? 1 : 1.5) }
        } below: {
            CardCaption(item: item, wide: wide, width: width ?? (wide ? Theme.wideWidth : Theme.posterWidth), compactTitle: compactTitle, homeSubtitle: homeSubtitle, isHome: isHome)
        }
        .contextMenu { ItemActions(item: item, inWatching: inWatching) }
        #else
        NavigationLink(value: route ?? item.route) {
            if item.type == "Person" {
                VStack(alignment: .leading, spacing: Theme.captionSpacing) {
                    PosterArtworkOnly(item: item, width: width ?? Theme.posterWidth, aspect: 1).clipShape(Circle())
                    Text(item.displayEpisodeTitle).look(.cardTitle).lineLimit(2)
                    if let homeSubtitle { Text(homeSubtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(2) }
                }.frame(width: width ?? Theme.posterWidth)
            } else if wide { WideCard(item: item, width: width ?? Theme.wideWidth, compactTitle: compactTitle, homeSubtitle: homeSubtitle, isHome: isHome) } else { PosterCard(item: item, width: width ?? Theme.posterWidth, homeSubtitle: homeSubtitle, isHome: isHome, aspect: square ? 1 : 1.5) }
        }
        .buttonStyle(.plain)
        .contextMenu { ItemActions(item: item, inWatching: inWatching) }
        #endif
    }
}

/// tvOS: card art without captions, so the caption can live outside the focus platter.
struct PosterArtworkOnly: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    let width: CGFloat
    var aspect: CGFloat = 1.5
    var body: some View {
        ItemArtwork(item: item, width: Int(width * 2))
            .frame(width: width, height: width * aspect)
            .cardMarks(item)
    }
}

struct WideArtworkOnly: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    let width: CGFloat
    var body: some View {
        ResumeCardImage(item: item, width: width)
            .frame(width: width, height: width * 9 / 16)
            .cardMarks(item)
    }
}

struct CardCaption: View {
    let item: MediaItem
    let wide: Bool
    let width: CGFloat
    var compactTitle = false
    var homeSubtitle: String?
    var isHome = false
    @Environment(\.cardFocused) private var focused
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            CardLine(title, .cardTitle).foregroundStyle(focused ? Theme.text : Theme.muted)
            if let subtitle { CardLine(subtitle, .small).foregroundStyle(Theme.muted) }
        }
        .frame(width: width, alignment: .leading)
    }
    private var title: String { (wide && item.type == "Episode" && !compactTitle && !isHome) ? (item.seriesName ?? item.displayEpisodeTitle) : item.displayEpisodeTitle }
    private var subtitle: String? {
        if item.isMissing, let missing = CatalogPresentation.missingLabel(item) { return missing }
        if isHome { return homeSubtitle ?? item.cardCaption }
        if wide && item.type == "Episode" {
            let label = Format.episode(item)
            return (compactTitle ? [label.nilIfBlank, Format.runtime(item.runTimeTicks)] : [label.nilIfBlank, item.displayEpisodeTitle]).compactMap { $0 }.joined(separator: " · ").nilIfBlank
        }
        return wide ? (homeSubtitle ?? Format.remaining(item) ?? item.cardSubtitle) : item.cardSubtitle
    }
}

private struct InContinueWatching: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// The card stands in Continue watching, the one place it can be taken out of.
    var inContinueWatching: Bool {
        get { self[InContinueWatching.self] }
        set { self[InContinueWatching.self] = newValue }
    }
}

private extension MediaItem {
    /// Everything a card may have had to cut: an episode with its show and number.
    var wholeName: String {
        guard type == "Episode" else { return displayEpisodeTitle }
        return [seriesName, Format.episode(self).replacingOccurrences(of: " ", with: "\u{a0}").nilIfBlank, displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ")
    }
}

/// CAT-40: what holding a title's card opens, the same few rows in the same order everywhere.
struct ItemActions: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    /// A menu is built outside its card's own surroundings, so the card says where it stands.
    var inWatching = false
    /// False where the row's own press already opens the title.
    var opens = true

    var body: some View {
        Section(item.wholeName) { actions }
    }

    @ViewBuilder private var actions: some View {
        // Music opens its own screens and plays through the music queue, never the video player; it keeps Favorite.
        if item.musicRoute != nil {
            favoriteButton
        // Not shown: Jellyfin item types.
        } else if ["Movie", "Episode", "Video", "MusicVideo", "Series", "Season", "Recording"].contains(item.type) {
            if CatalogPresentation.offersPlayback(item) || (item.type == "Series" && !item.isEmptyContainer) {
                Button { app.play(item) } label: {
                    if item.isResumable {
                        // For translators: a button that goes on with a film or episode where the viewer stopped.
                        Label(tr("Resume"), systemImage: "play.fill")
                    } else {
                        // For translators: the button that starts a film or episode.
                        Label(tr("Play"), systemImage: "play.fill")
                    }
                }
            }
            // For translators: a button: open the page of this title.
            if opens { NavigationLink(value: item.route) { Label(tr("Open"), systemImage: "info.circle") } }
            if !item.isMissing, !item.isEmptyContainer {
                Button { Task { await toggleWatched() } } label: {
                    Label(item.isWatched ? tr("Mark unwatched") : tr("Mark watched"), systemImage: item.isWatched ? "eye.slash" : "checkmark.circle")
                }
            }
            favoriteButton
            if inWatching {
                Button { Task { await app.takeOutOfWatching(item) } } label: { Label(tr("Remove from Continue watching"), systemImage: "minus.circle") }
            } else if app.isTakenOut(item) {
                Button { Task { await app.putBackInWatching(item) } } label: { Label(tr("Put back in Continue watching"), systemImage: "arrow.uturn.backward") }
            }
        // Not shown: Jellyfin item types.
        } else if ["BoxSet", "Playlist"].contains(item.type) {
            favoriteButton
        }
    }

    private var favoriteButton: some View {
        Button { Task { await toggleFavorite() } } label: {
            Label(item.userData.isFavorite ? tr("Remove from favorites") : tr("Add to favorites"), systemImage: item.userData.isFavorite ? "heart.slash" : "heart")
        }
    }

    private func toggleWatched() async {
        await app.toggleWatched(item)
    }

    private func toggleFavorite() async {
        await app.toggleFavorite(item)
    }
}

/// A titled horizontal row of cards.
struct Shelf: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let title: String
    let items: [MediaItem]
    var wide = false
    var compactTitle = false
    var captions: [String: String] = [:]
    var libraryNames: [String: String] = [:]
    var isHome = false
    var square = false

    var headingRoute: Route?
    var initialFocus = false
    var restoredFocus: String?
    var onFocusItem: ((MediaItem) -> Void)?
    private var cardWidth: CGFloat? {
        #if os(iOS)
        if textSize.isAccessibilitySize { return wide ? 290 : 195 }
        #endif
        return isHome && !wide ? Theme.posterWidth : nil
    }

    /// The row goes on elsewhere: a last card that opens all of it.
    var all: (Route, String)?
    var onBrowse: ((Bool) -> Void)?
    @Environment(\.layoutDirection) private var direction
    #if os(tvOS)
    @FocusState private var focusedID: String?
    #endif

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.headingSpacing) {
            if let headingRoute {
                NavigationLink(value: headingRoute) { Text(title) }
                    .buttonStyle(HeadingLinkStyle())
                    .accessibilityLabel(tr("Open {title}", ["title": title])).accessibilityAddTraits(.isHeader)
                    .padding(.horizontal, Theme.gutter)
            } else { SectionHeader(title: title).padding(.horizontal, Theme.gutter) }
            ScrollView(.horizontal, showsIndicators: false) {
                // Plain HStack: inside a lazy vertical stack, a LazyHStack measured 0 tall before it had
                // realised any card, so on Apple TV whole rows (Next up, Libraries) never appeared.
                HStack(alignment: .top, spacing: Theme.cardSpacing) {
                    ForEach(items) { item in
                        ItemCard(item: item, wide: wide, width: cardWidth, compactTitle: compactTitle,
                                 homeSubtitle: Catalog.homeCardSubtitle(item: item, caption: captions[item.id], library: libraryNames[item.id]),
                                 isHome: isHome, square: square)
                            #if os(tvOS)
                            .focused($focusedID, equals: item.id)
                            #endif
                    }
                    if let all { allCard(all.0, all.1) }
                }
                .padding(.horizontal, Theme.gutter)
                #if os(tvOS)
                .padding(.vertical, 4)
                #endif
            }
            .scrollClipDisabled()
            #if os(tvOS)
            .focusSection()
            .task(id: initialFocus) {
                if initialFocus {
                    focusedID = items.first(where: { $0.id == restoredFocus })?.id ?? items.first?.id
                }
            }
            .onChange(of: focusedID) { _, id in
                if let item = items.first(where: { $0.id == id }) { onFocusItem?(item) }
            }
            #else
            .onScrollGeometryChange(for: Bool.self) { geometry in
                let left = geometry.contentOffset.x + geometry.contentInsets.leading
                let right = geometry.contentSize.width + geometry.contentInsets.trailing - geometry.visibleRect.maxX
                return (direction == .rightToLeft ? right : left) > Theme.gutter
            } action: { _, along in onBrowse?(along) }
            .onScrollVisibilityChange(threshold: 0.01) { visible in
                if !visible { onBrowse?(false) }
            }
            #endif
        }
    }

    private func allCard(_ route: Route, _ words: String) -> some View {
        let across = cardWidth ?? (wide ? Theme.wideWidth : Theme.posterWidth)
        return NavigationLink(value: route) {
            VStack(spacing: 10) {
                Image(systemName: "square.grid.2x2").look(.rowHeading)
                Text(words).look(.cardTitle)
            }
            .frame(width: across, height: across * (wide ? 9 / 16 : square ? 1 : 1.5))
            .background(Theme.surface)
            #if os(iOS)
            .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
            #endif
        }
        #if os(tvOS)
        .buttonStyle(.lookCard)
        #else
        .buttonStyle(.plain)
        #endif
        .accessibilityLabel(commas([words, title]))
    }
}

#if os(tvOS)
/// The time in the corner of a page, for whoever wants it (Settings, Clock).
struct CornerClock: View {
    @AppStorage(LookSettings.clock) private var on = true
    var body: some View {
        if on {
            TimelineView(.everyMinute) { tick in
                Text(tick.date, style: .time).look(.facts, .semibold, digits: true).foregroundStyle(Theme.text)
                    .padding(.horizontal, Theme.gutter).padding(.top, 62)
            }
        }
    }
}
#endif
