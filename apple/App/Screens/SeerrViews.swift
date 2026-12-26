// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit
import PictureshowCore

// Seerr requests (SEERR-01..07), translated from the Android reference (SeerrViewModel, SeerrScreens, TouchSeerrScreens).
// Nothing here appears until the viewer's account has connected Seerr in Settings.

/// A Seerr title page to open; its ids are TMDB's and never reach Jellyfin.
struct SeerrTitleRoute: Hashable {
    let type: String
    let id: Int
}

struct SeerrRequestRow: Identifiable {
    let request: SeerrRequest
    let title: SeerrTitle?
    var id: Int { request.id }
}

/// One screen's view of the account's Seerr connection: hub, title, connect, or search's "Not in your library".
@MainActor final class SeerrModel: ObservableObject {
    @Published var trending: [SeerrTitle] = []
    @Published var trendingLoading = false
    @Published var trendingError: SeerrError?
    @Published var results: [SeerrTitle] = []
    @Published var searching = false
    @Published var searched: String?
    @Published var searchError: SeerrError?
    @Published var requests: [SeerrRequestRow] = []
    @Published var requestsLoading = false
    @Published var requestsLoaded = false
    @Published var requestsError: SeerrError?
    @Published var title: SeerrTitle?
    @Published var titleLoading = false
    @Published var titleError: SeerrError?
    @Published var chosen: Set<Int> = []
    @Published var sending = false
    @Published var sendError: SeerrError?
    @Published var sent = false
    @Published var connecting = false
    @Published var connectError: SeerrError?

    private func client(_ app: AppModel) throws -> SeerrClient {
        guard let key = app.account?.key, let client = app.seerr.client(key) else { throw SeerrError.expired }
        return client
    }

    private func attempt<T>(_ app: AppModel, _ work: (SeerrClient) async throws -> T) async -> Result<T, SeerrError> {
        do { return .success(try await work(try client(app))) }
        catch let error as SeerrError { return .failure(error) }
        catch { return .failure(.server) }
    }

    func loadTrending(_ app: AppModel, force: Bool = false) async {
        if trendingLoading || (!force && !trending.isEmpty) { return }
        trendingLoading = true
        trendingError = nil
        // Two pages: about 40 titles, enough for a movies row and a series row.
        let result = await attempt(app) { seerr in
            var titles: [SeerrTitle] = []
            for page in 1...2 { titles += try await seerr.trending(page: page).results }
            return titles
        }
        trendingLoading = false
        switch result {
        case .success(let titles):
            var seen = Set<String>()
            trending = titles.filter { ["movie", "tv"].contains($0.mediaType) && seen.insert("\($0.mediaType)-\($0.id)").inserted }
        case .failure(let error): trendingError = error
        }
    }

    /// Debounced like the library search; under 2 characters clears the results. Call from `.task(id:)`.
    func search(_ app: AppModel, query: String) async {
        let term = seerrNormalizeSearch(query)
        guard term.count >= 2, app.seerr.config(app.account?.key) != nil else {
            results = []; searching = false; searched = nil; searchError = nil
            return
        }
        try? await Task.sleep(for: .milliseconds(350))
        guard !Task.isCancelled else { return }
        searching = true
        searchError = nil
        let result = await attempt(app) { try await $0.search(term).results.filter { ["movie", "tv"].contains($0.mediaType) } }
        guard !Task.isCancelled else { return }
        searching = false
        searched = term
        switch result {
        case .success(let titles): results = titles
        case .failure(let error): results = []; searchError = error
        }
    }

    func loadRequests(_ app: AppModel) async {
        if requestsLoading { return }
        requestsLoading = true
        requestsError = nil
        let result = await attempt(app) { seerr -> [SeerrRequestRow] in
            let requests = try await seerr.requests(take: 30).results
            // A request carries only TMDB ids; each row's title and poster come from the title's own page.
            return await withTaskGroup(of: (Int, SeerrTitle?).self) { group in
                for (index, request) in requests.enumerated() {
                    group.addTask { (index, try? await seerr.detail(type: request.type == "tv" ? "tv" : "movie", id: request.media.tmdbId)) }
                }
                var titles: [Int: SeerrTitle] = [:]
                for await (index, title) in group { titles[index] = title }
                return requests.enumerated().map { SeerrRequestRow(request: $0.element, title: titles[$0.offset]) }
            }
        }
        requestsLoading = false
        requestsLoaded = true
        switch result {
        case .success(let rows): requests = rows
        case .failure(let error): requestsError = error
        }
    }

    func openTitle(_ app: AppModel, type: String, id: Int) async {
        guard ["movie", "tv"].contains(type), id > 0 else { titleError = .server; return }
        // "Requested" belongs to the title it was sent for; reopening that title after the request keeps it.
        let same = title.map { $0.mediaType == type && $0.id == id } ?? false
        titleLoading = true
        titleError = nil
        sendError = nil
        sent = sent && same
        let result = await attempt(app) { try await $0.detail(type: type, id: id) }
        titleLoading = false
        switch result {
        case .success(let loaded):
            title = loaded
            // A series starts with every season that can still be requested chosen, so one press asks for all.
            if !sent { chosen = Set(seerrSelectableSeasons(loaded)) }
        case .failure(let error): titleError = error
        }
    }

    func toggleSeason(_ season: Int) {
        guard let title, seerrSelectableSeasons(title).contains(season) else { return }
        if chosen.contains(season) { chosen.remove(season) } else { chosen.insert(season) }
        sendError = nil
    }

    func toggleAll() {
        guard let title else { return }
        let all = Set(seerrSelectableSeasons(title))
        chosen = chosen.isSuperset(of: all) ? [] : all
        sendError = nil
    }

    /// Sends nothing until something can be requested: a series needs a chosen season, a movie must be requestable.
    func request(_ app: AppModel) async {
        guard let title, !sending else { return }
        let seasons = title.mediaType == "tv" ? seerrSelectableSeasons(title).filter(chosen.contains) : []
        if title.mediaType == "tv" && seasons.isEmpty { return }
        if title.mediaType == "movie" && !seerrMovieRequestable(title) { return }
        sending = true
        sendError = nil
        let result = await attempt(app) { try await $0.request(title, seasons: seasons) }
        sending = false
        switch result {
        case .success: sent = true
        case .failure(let error): sent = false; sendError = error
        }
        // The page then shows the new state: requested seasons stop being selectable.
        if sent || sendError == .alreadyRequested {
            let error = sendError
            await openTitle(app, type: title.mediaType, id: title.id)
            // Reloading clears messages; "already requested" still explains why nothing new was sent.
            sendError = sendError ?? error
        }
    }

    func connect(_ app: AppModel, url: String, apiKey: String?, username: String, password: String) async {
        guard !connecting, let account = app.account else { return }
        connecting = true
        connectError = nil
        do {
            _ = try await app.seerr.connect(account: account, url: url, apiKey: apiKey, username: username, password: password) {
                app.accounts.contains { $0.key == account.key && !$0.signedOut }
            }
        } catch let error as SeerrError {
            connectError = error
        } catch {
            connectError = .server
        }
        connecting = false
    }
}

enum SeerrText {
    static func error(_ error: SeerrError) -> String {
        switch error {
        case .unreachable: return tr("Can't reach Seerr. Check the address and that this device is on the same network, then try again.")
        case .password: return tr("Seerr didn't accept that Jellyfin username and password.")
        case .apiKey: return tr("Seerr didn't accept that API key.")
        case .expired: return tr("Your Seerr sign-in has ended. Connect again in Settings.")
        case .permission: return tr("Your Seerr account doesn't have permission to request. Ask whoever runs Seerr.")
        case .quota: return tr("You've reached your request limit on Seerr. Try again later.")
        case .alreadyRequested: return tr("This was already requested.")
        case .blocked: return tr("Seerr has blocked requests for this title.")
        case .notLinked: return tr("Your Jellyfin account isn't linked in Seerr, so requests can't be made as you. Ask whoever runs Seerr to import your Jellyfin user, or sign in with Jellyfin instead.")
        case .server: return tr("Seerr answered with an error. Try again later.")
        case .address: return tr("That doesn't look like a Seerr address. Use the address you open Seerr with in a browser, including http:// if it doesn't use https.")
        case .storage: return tr("The Seerr sign-in couldn't be saved securely on this device. Try again.")
        case .another: return tr("Another server is using Seerr's address on this network. If you reinstalled Seerr, disconnect it in Settings and connect again.")
        case .connectAgain: return tr("Connect to Seerr again in Settings so Pictureshow can recognize it: its address isn't encrypted.")
        case .needsHTTPS: return tr("This Seerr doesn't say which server it is, so signing in without encryption isn't safe. Use an https:// address.")
        }
    }

    /// Nil when there's nothing worth saying (Seerr knows nothing of the title).
    static func status(_ status: SeerrStatus) -> String? {
        switch status {
        case .unknown, .deleted: return nil
        case .pending: return tr("Pending approval")
        case .approved: return tr("Approved")
        case .processing: return tr("Downloading")
        case .partial: return tr("Partly available")
        case .available, .completed: return tr("Available")
        case .declined: return tr("Declined")
        case .failed: return tr("Failed")
        case .blocked: return tr("Blocked")
        }
    }

    static func kind(_ mediaType: String) -> String {
        // For translators: what one title is: a single show, not a list of them.
        mediaType == "tv" ? trIn("one title", "Series") : tr("Movie")
    }
    static func kind(_ title: SeerrTitle) -> String { kind(title.mediaType) }
    static func line(_ title: SeerrTitle) -> String { [title.year, kind(title)].filter { !$0.isEmpty }.joined(separator: " · ") }
}

// MARK: - Posters

/// TMDB posters, fetched with a session that carries no credentials, cookies or Jellyfin headers.
actor SeerrImages {
    static let shared = SeerrImages()
    private let memory = NSCache<NSURL, UIImage>()
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCredentialStorage = nil
        return URLSession(configuration: configuration)
    }()

    func image(_ url: URL) async -> UIImage? {
        // Only TMDB's image host, which `seerrPosterURL` alone produces.
        guard url.host == "image.tmdb.org", url.scheme == "https" else { return nil }
        if let image = memory.object(forKey: url as NSURL) { return image }
        guard let (data, response) = try? await session.data(from: url), (response as? HTTPURLResponse)?.statusCode == 200,
              let image = UIImage(data: data)?.preparingForDisplay() else { return nil }
        memory.setObject(image, forKey: url as NSURL)
        return image
    }
}

struct SeerrPoster: View {
    let title: SeerrTitle?
    let width: CGFloat
    @State private var image: UIImage?

    var body: some View {
        Color.clear
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().aspectRatio(contentMode: .fill).transition(.opacity)
                } else {
                    ZStack {
                        Theme.surface
                        Image(systemName: title?.mediaType == "tv" ? "tv" : "film").font(.system(size: 28, weight: .light)).foregroundStyle(Theme.muted.opacity(0.6))
                    }
                }
            }
            .frame(width: width, height: width * 1.5)
            .clipped()
            .accessibilityHidden(true)
            .task(id: title?.posterPath) {
                guard let url = title?.poster else { image = nil; return }
                let loaded = await SeerrImages.shared.image(url)
                guard !Task.isCancelled else { return }
                withAnimation(LookSettings.motion(.easeOut(duration: 0.2))) { image = loaded }
            }
    }
}

/// A Seerr title as one of the app's poster cards: title, year · Movie/Series, then what Seerr says about it.
struct SeerrCard: View {
    let title: SeerrTitle
    var width: CGFloat = Theme.posterWidth

    var body: some View {
        #if os(tvOS)
        FocusedCard(spacing: 14) {
            NavigationLink(value: SeerrTitleRoute(type: title.mediaType, id: title.id)) { SeerrPoster(title: title, width: width) }
                .buttonStyle(.lookCard)
                .accessibilityLabel(accessibility)
        } below: { caption }
        #else
        NavigationLink(value: SeerrTitleRoute(type: title.mediaType, id: title.id)) {
            VStack(alignment: .leading, spacing: 8) {
                SeerrPoster(title: title, width: width)
                    .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).strokeBorder(.white.opacity(0.06)))
                caption
            }
        }
        .buttonStyle(.plain)
        .contextMenu {
            Section(title.label) { NavigationLink(value: SeerrTitleRoute(type: title.mediaType, id: title.id)) { Label(tr("Open"), systemImage: "info.circle") } }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibility)
        .accessibilityAddTraits(.isButton)
        #endif
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 2) {
            CardLine(title.label, .cardTitle)
            CardLine(SeerrText.line(title), .small).foregroundStyle(Theme.muted)
            // Always two lines tall, so a row of cards lines up whether or not Seerr knows a title.
            Text(SeerrText.status(title.status) ?? " ").look(.small, .semibold)
                .foregroundStyle(Theme.muted).lineLimit(1)
        }
        .frame(width: width, alignment: .leading)
    }

    private var accessibility: String {
        commas([title.label, SeerrText.line(title), SeerrText.status(title.status)].compactMap { $0 }.filter { !$0.isEmpty })
    }
}

/// A titled horizontal row of Seerr cards, laid out like the library's shelves.
struct SeerrShelf: View {
    let title: String
    let titles: [SeerrTitle]

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: title).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: Theme.cardSpacing) {
                    ForEach(titles, id: \.cardID) { SeerrCard(title: $0) }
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

extension SeerrTitle {
    var cardID: String { "\(mediaType)-\(id)" }
}

// MARK: - Requests hub (SEERR-05)

enum SeerrHubTab: String, CaseIterable, Identifiable {
    case trending, search, mine
    var id: String { rawValue }

    var label: String {
        switch self {
        case .trending: return tr("Trending")
        case .search: return tr("Search")
        case .mine: return tr("My requests")
        }
    }
}

/// Trending, Search and My requests: the Requests tab while the account is connected.
struct SeerrHubView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var model = SeerrModel()
    @State private var tab: SeerrHubTab = .trending
    @State private var query = ""

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                #if os(tvOS)
                // tvOS pins a navigation title while the page scrolls under it, so the TV title is content.
                Text(tr("Requests")).look(.pageName).accessibilityAddTraits(.isHeader).padding(.horizontal, Theme.gutter)
                #endif
                // For translators: verb, picks which section to show: Trending, Search or My requests.
                Picker(tr("Show"), selection: $tab) {
                    ForEach(SeerrHubTab.allCases) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: platformValue(tv: 900, touch: 520))
                .padding(.horizontal, Theme.gutter)
                #if os(tvOS)
                .focusSection()
                #endif
                switch tab {
                case .trending: trending
                case .search: search
                case .mine: mine
                }
            }
            .padding(.vertical, 20)
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(tr("Requests"))
        #endif
        .task { await model.loadTrending(app) }
        .task(id: tab) { if tab == .mine { await model.loadRequests(app) } }
        .task(id: query) { await model.search(app, query: query) }
        .refreshable {
            switch tab {
            case .trending: await model.loadTrending(app, force: true)
            case .mine: await model.loadRequests(app)
            case .search: await model.search(app, query: query)
            }
        }
    }

    @ViewBuilder private var trending: some View {
        if let error = model.trendingError, model.trending.isEmpty {
            MessageView(symbol: "wifi.exclamationmark", title: tr("Couldn't load Trending"), message: SeerrText.error(error), actionTitle: tr("Retry")) {
                Task { await model.loadTrending(app, force: true) }
            }
        } else if model.trending.isEmpty {
            ProgressView(tr("Loading…")).frame(maxWidth: .infinity).padding(.top, 60)
        } else {
            let movies = model.trending.filter { $0.mediaType == "movie" }, series = model.trending.filter { $0.mediaType == "tv" }
            if !movies.isEmpty { SeerrShelf(title: tr("Trending movies"), titles: movies) }
            if !series.isEmpty { SeerrShelf(title: tr("Trending series"), titles: series) }
        }
    }

    @ViewBuilder private var search: some View {
        TextField(tr("Search Seerr"), text: $query, prompt: Text(tr("Movies and series, in your library or not")))
            #if os(iOS)
            .textFieldStyle(.roundedBorder)
            .textInputAutocapitalization(.never)
            #endif
            .autocorrectionDisabled()
            .submitLabel(.search)
            .frame(maxWidth: platformValue(tv: 900, touch: 520))
            .padding(.horizontal, Theme.gutter)
        let term = seerrNormalizeSearch(query)
        if term.count < 2 {
            Text(term.isEmpty ? "" : tr("Enter at least 2 characters.")).look(.body).foregroundStyle(Theme.muted).padding(.horizontal, Theme.gutter)
        } else if let error = model.searchError {
            MessageView(symbol: "wifi.exclamationmark", title: tr("Search didn't work"), message: SeerrText.error(error))
        } else if model.searched == term && model.results.isEmpty && !model.searching {
            MessageView(symbol: "magnifyingglass", title: tr("No results"), message: tr("Seerr found nothing for “{words}”.", ["words": term]))
        } else if model.results.isEmpty {
            LoadingShapes(page: .posters).frame(height: Theme.posterWidth * 3.4)
        } else {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: Theme.posterWidth, maximum: Theme.posterWidth), spacing: Theme.cardSpacing, alignment: .top)],
                      alignment: .leading, spacing: platformValue(tv: 40, touch: 20)) {
                ForEach(model.results, id: \.cardID) { SeerrCard(title: $0) }
            }
            .padding(.horizontal, Theme.gutter)
            #if os(tvOS)
            .focusSection()
            #endif
        }
    }

    @ViewBuilder private var mine: some View {
        if let error = model.requestsError, model.requests.isEmpty {
            MessageView(symbol: "wifi.exclamationmark", title: tr("Couldn't load your requests"), message: SeerrText.error(error), actionTitle: tr("Retry")) {
                Task { await model.loadRequests(app) }
            }
        } else if !model.requestsLoaded {
            ProgressView(tr("Loading…")).frame(maxWidth: .infinity).padding(.top, 60)
        } else if model.requests.isEmpty {
            MessageView(symbol: "tray", title: tr("No requests yet"), message: tr("You haven't requested anything yet."))
        } else {
            LazyVStack(alignment: .leading, spacing: platformValue(tv: 24, touch: 12)) {
                ForEach(model.requests) { SeerrRequestRowView(row: $0) }
            }
            .padding(.horizontal, Theme.gutter)
            #if os(tvOS)
            .focusSection()
            #endif
        }
    }
}

/// One of the viewer's requests: poster, title, what was asked for and where it stands.
struct SeerrRequestRowView: View {
    let row: SeerrRequestRow

    var body: some View {
        let type = row.request.type == "tv" ? "tv" : "movie"
        NavigationLink(value: SeerrTitleRoute(type: type, id: row.request.media.tmdbId)) {
            HStack(alignment: .center, spacing: platformValue(tv: 28, touch: 14)) {
                SeerrPoster(title: row.title ?? SeerrTitle(id: row.request.media.tmdbId, mediaType: type), width: platformValue(tv: 90, touch: 56))
                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                VStack(alignment: .leading, spacing: 4) {
                    Text(row.title?.label ?? SeerrText.kind(type)).look(.button).lineLimit(1)
                    Text(detail).look(.facts).foregroundStyle(Theme.muted).lineLimit(1)
                }
                Spacer(minLength: 12)
                // For translators: fallback status on a request row when Seerr reports no finer state.
                Text(SeerrText.status(seerrRequestDisplay(row.request)) ?? tr("Requested"))
                    .look(.cardTitle).foregroundStyle(Theme.muted)
            }
            .padding(platformValue(tv: 20, touch: 10))
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).fill(Theme.surface.opacity(0.6)))
            .contentShape(Rectangle())
        }
        #if os(tvOS)
        .buttonStyle(.lookCard)
        #else
        .buttonStyle(.plain)
        #endif
    }

    private var detail: String {
        let seasons = row.request.seasons.map(\.seasonNumber).sorted()
        var parts: [String] = []
        if let title = row.title { parts.append(SeerrText.line(title)) } else { parts.append(SeerrText.kind(row.request.type)) }
        if !seasons.isEmpty {
            if seasons.count == 1 {
                parts.append(tr("Season {number}", ["number": seasons[0]]))
            } else {
                // For translators: a list of requested season numbers, e.g. "Seasons 1, 2, 3".
                parts.append(tr("Seasons {seasons}", ["seasons": commas(seasons.map(String.init))]))
            }
        }
        return parts.filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

// MARK: - Title page (SEERR-06)

struct SeerrTitleView: View {
    @EnvironmentObject private var app: AppModel
    let route: SeerrTitleRoute
    @StateObject private var model = SeerrModel()
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    private var sideBySide: Bool { sizeClass == .regular }
    #else
    private let sideBySide = true
    /// Focus starts on Request, as on Android TV, not on the first season row; with nothing to request, on Back.
    @FocusState private var requestFocused: Bool
    @FocusState private var backFocused: Bool
    @Environment(\.dismiss) private var dismiss
    #endif

    var body: some View {
        Group {
            if let title = model.title {
                page(title)
            } else if let error = model.titleError {
                MessageView(symbol: "wifi.exclamationmark", title: tr("Couldn't open this title"), message: SeerrText.error(error), actionTitle: tr("Retry")) {
                    Task { await model.openTitle(app, type: route.type, id: route.id) }
                }
            } else {
                ProgressView(tr("Loading…")).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(model.title?.label ?? "")
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .task { await model.openTitle(app, type: route.type, id: route.id) }
    }

    private func page(_ title: SeerrTitle) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: platformValue(tv: 40, touch: 20)) {
                if sideBySide {
                    HStack(alignment: .top, spacing: platformValue(tv: 60, touch: 24)) { poster(title); heading(title) }
                } else {
                    VStack(alignment: .leading, spacing: 16) { poster(title); heading(title) }
                }
                if title.mediaType == "tv" { seasons(title) }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.vertical, platformValue(tv: 40, touch: 20))
        }
        #if os(tvOS)
        .task(id: "\(title.cardID)|\(offersRequest(title))") {
            // Once the page has laid out, so the focus engine doesn't settle on the first row after us.
            try? await Task.sleep(for: .milliseconds(150))
            if offersRequest(title) { requestFocused = true } else { backFocused = true }
        }
        #endif
    }

    private func poster(_ title: SeerrTitle) -> some View {
        SeerrPoster(title: title, width: platformValue(tv: 300, touch: sideBySide ? 200 : 140))
            .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
    }

    private func heading(_ title: SeerrTitle) -> some View {
        VStack(alignment: .leading, spacing: platformValue(tv: 18, touch: 10)) {
            Text(title.label).look(.pageName).fixedSize(horizontal: false, vertical: true)
            Text([SeerrText.line(title), SeerrText.status(title.status)].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
                .look(.facts).foregroundStyle(Theme.muted)
            if let overview = title.overview, !overview.isEmpty {
                Text(overview).look(.body).foregroundStyle(.secondary)
                    .lineLimit(platformValue(tv: 6, touch: 8)).frame(maxWidth: 900, alignment: .leading)
            }
            action(title)
        }
    }

    @ViewBuilder private func action(_ title: SeerrTitle) -> some View {
        let user = app.seerr.config(app.account?.key)?.user
        VStack(alignment: .leading, spacing: 10) {
            if let user, !user.canRequest(title.mediaType) {
                note(tr("Your Seerr account can't request this kind of title."))
            } else if title.mediaType == "movie" {
                if seerrMovieRequestable(title) {
                    Button { Task { await model.request(app) } } label: {
                        // For translators: verb, asks Seerr to add this movie; "Requesting…" while sending.
                        Label(model.sending ? tr("Requesting…") : tr("Request"), systemImage: "plus")
                    }
                    .primaryAction()
                    .disabled(model.sending)
                    #if os(tvOS)
                    .focused($requestFocused)
                    #endif
                } else if !model.sent {
                    note(tr("This is already requested or available."))
                }
            } else if seerrSelectableSeasons(title).isEmpty {
                // Right after our own request the confirmation below says it; this would repeat it.
                if !model.sent { note(tr("Every season is already requested or available.")) }
            } else {
                let count = seerrSelectableSeasons(title).filter(model.chosen.contains).count
                Button {
                    // On Apple TV the button stays focusable with nothing chosen and does nothing (SEERR-06).
                    if count > 0 { Task { await model.request(app) } }
                } label: {
                    Label(model.sending ? tr("Requesting…") : count == 0 ? tr("Choose the seasons to request.") : trn(count, "Request {n} season", "Request {n} seasons"), systemImage: "plus")
                }
                .primaryAction()
                #if os(iOS)
                .disabled(model.sending || count == 0)
                #else
                .focused($requestFocused)
                #endif
            }
            if model.sent {
                Label(tr("Requested. You'll find it in My requests."), systemImage: "checkmark.circle.fill").foregroundStyle(Theme.amber)
            }
            if let error = model.sendError { note(SeerrText.error(error), warning: true) }
            #if os(tvOS)
            // As on Android TV: with nothing left to request the page would have nothing to focus, and Menu from the
            // tab bar leaves the app instead of going back.
            Button(tr("Back")) { dismiss() }
                .secondaryAction()
                .focused($backFocused)
            #endif
        }
        .padding(.top, 6)
    }

    /// Whether the page shows a Request button (a requestable movie, or a series with a season left to pick).
    private func offersRequest(_ title: SeerrTitle) -> Bool {
        if let user = app.seerr.config(app.account?.key)?.user, !user.canRequest(title.mediaType) { return false }
        return title.mediaType == "movie" ? seerrMovieRequestable(title) : !seerrSelectableSeasons(title).isEmpty
    }

    private func note(_ text: String, warning: Bool = false) -> some View {
        Text(text).look(.body).foregroundStyle(warning ? Theme.warning : Theme.muted).fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private func seasons(_ title: SeerrTitle) -> some View {
        let taken = seerrTakenSeasons(title)
        let selectable = seerrSelectableSeasons(title)
        let shown = title.seasons.filter { $0.seasonNumber > 0 && $0.episodeCount > 0 }.sorted { $0.seasonNumber < $1.seasonNumber }
        if !shown.isEmpty {
            VStack(alignment: .leading, spacing: platformValue(tv: 12, touch: 6)) {
                SectionHeader(title: tr("Seasons"))
                if !selectable.isEmpty {
                    seasonRow(label: tr("All seasons"), detail: nil, on: model.chosen.isSuperset(of: Set(selectable)), enabled: !model.sending) { model.toggleAll() }
                }
                ForEach(shown, id: \.seasonNumber) { season in
                    let reason = taken[season.seasonNumber].flatMap(SeerrText.status)
                    let episodes = trn(season.episodeCount, "{n} episode", "{n} episodes")
                    seasonRow(label: tr("Season {number}", ["number": season.seasonNumber]), detail: [episodes, reason].compactMap { $0 }.joined(separator: " · "),
                              on: model.chosen.contains(season.seasonNumber) && selectable.contains(season.seasonNumber),
                              enabled: selectable.contains(season.seasonNumber) && !model.sending) { model.toggleSeason(season.seasonNumber) }
                }
            }
            #if os(tvOS)
            .focusSection()
            #endif
        }
    }

    private func seasonRow(label: String, detail: String?, on: Bool, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: on ? "checkmark.circle.fill" : "circle")
                    // On Apple TV the mark takes the row's own colour, which flips to dark on the white focused row.
                    .foregroundStyle(platformValue(tv: AnyShapeStyle(.foreground), touch: AnyShapeStyle(on ? Theme.amber : Theme.muted)))
                    .look(.rowHeading)
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).look(.button)
                    if let detail, !detail.isEmpty { Text(detail).look(.small).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, platformValue(tv: 6, touch: 8))
            .frame(maxWidth: platformValue(tv: CGFloat(900), touch: CGFloat.infinity), alignment: .leading)
            .contentShape(Rectangle())
        }
        #if os(iOS)
        .buttonStyle(.plain)
        #else
        .buttonStyle(SeerrSeasonRowStyle())
        #endif
        .disabled(!enabled)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

#if os(tvOS)
/// A season row on Apple TV: the system bordered style fills with the app tint and hides the words, so rows are a
/// translucent panel, white with dark text when focused, like the app's action buttons.
private struct SeerrSeasonRowStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { RowBody(configuration: configuration) }

    private struct RowBody: View {
        let configuration: ButtonStyleConfiguration
        @Environment(\.isFocused) private var focused
        @Environment(\.isEnabled) private var enabled
        var body: some View {
            configuration.label
                .padding(.horizontal, 24).padding(.vertical, 6)
                .foregroundStyle(focused ? Color.black : Color.white.opacity(enabled ? 1 : 0.55))
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(focused ? Color.white : Color.white.opacity(0.08)))
                .scaleEffect(configuration.isPressed ? 0.98 : (focused ? 1.03 : 1))
                .shadow(color: .black.opacity(focused ? 0.4 : 0), radius: 16, y: 8)
                .animation(LookSettings.motion(.easeOut(duration: 0.15)), value: focused)
        }
    }
}
#endif

// MARK: - Connect (SEERR-01)

struct SeerrConnectView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    /// tvOS: Connect returns to Settings, which puts focus back on its "Requests (Seerr)" row.
    var onConnected: () -> Void = {}
    @StateObject private var model = SeerrModel()
    @State private var address = ""
    @State private var useKey = false
    @State private var username = ""
    @State private var password = ""
    @State private var apiKey = ""

    private var config: SeerrConfig? { app.seerr.config(app.account?.key) }

    var body: some View {
        SettingsPage(title: config?.connectAgain != false ? tr("Connect to Seerr") : tr("Requests (Seerr)")) {
            if let config {
                if config.connectAgain { SettingsBlock { SettingsNote(tr("Connect again so Pictureshow can recognize your Seerr: this address isn't encrypted.")) }; form }
                else { connected(config) }
            } else { form }
        }
        .onAppear {
            if username.isEmpty { username = app.account?.username ?? "" }
            if let config, config.connectAgain, address.isEmpty { address = config.url }
        }
    }

    private var ready: Bool {
        !address.trimmingCharacters(in: .whitespaces).isEmpty && (useKey ? !apiKey.isEmpty : !username.isEmpty && !password.isEmpty)
    }

    @ViewBuilder private var form: some View {
        SettingsBlock {
            SettingsField(tr("Seerr address"), text: $address)
                #if os(iOS)
                .textContentType(.URL)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                #endif
                .autocorrectionDisabled()
            SettingsNote(tr("The address you open Jellyseerr or Overseerr with in a browser."))
        }
        SettingsBlock {
            SettingsChoice(tr("Sign in with"), selection: $useKey, options: [(false, "Jellyfin"), (true, tr("API key"))])
                .disabled(model.connecting)
            if useKey {
                secret(tr("API key"), $apiKey)
                SettingsNote(tr("In Seerr: Settings, General, API Key. Requests are still made as you: your Jellyfin account must be imported into Seerr."))
            } else {
                SettingsField(tr("Jellyfin username"), text: $username)
                    .textContentType(.username)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                secret(tr("Jellyfin password"), $password).textContentType(.password)
            }
        }
        SettingsBlock {
            SettingsButton(model.connecting ? tr("Connecting…") : tr("Connect")) {
                Task {
                    await model.connect(app, url: address, apiKey: useKey ? apiKey : nil, username: username, password: password)
                    #if os(tvOS)
                    // Connecting adds the Requests tab, which rebuilds the TV's top bar; with the Connect button gone,
                    // focus fell to that bar. Back on Settings, the row now says who is connected and holds focus.
                    if let config, !config.connectAgain { onConnected(); dismiss() }
                    #endif
                }
            }
            .disabled(model.connecting || !ready)
            if let error = model.connectError { SettingsNote(SeerrText.error(error), warning: true) }
        }
    }

    private func secret(_ title: String, _ text: Binding<String>) -> some View {
        SecureField(title, text: text)
            #if os(tvOS)
            .padding(.horizontal, TVRow.inset).padding(.vertical, 6)
            #endif
    }

    @ViewBuilder private func connected(_ config: SeerrConfig) -> some View {
        SettingsBlock {
            // For translators: the web address (URL) of the connected Seerr server.
            SettingsFact(tr("Address"), config.url)
            SettingsFact(tr("Seerr user"), config.user.name)
            SettingsFact(tr("Signed in with"), config.mode == .apiKey ? tr("API key") : "Jellyfin")
            if !config.user.canRequest("movie") && !config.user.canRequest("tv") {
                SettingsNote(tr("This Seerr account can't make requests. Ask whoever runs Seerr to give it the Request permission."), warning: true)
            }
        }
        SettingsBlock {
            SettingsButton(tr("Disconnect"), note: tr("Your requests stay on Seerr."), role: .destructive) {
                if let key = app.account?.key { app.seerr.remove(key) }
            }
        }
    }
}

/// Settings' "Requests (Seerr)" row: the connected Seerr user or "Not connected".
#if os(tvOS)
/// SEERR on Apple TV: after Connect, focus goes to Settings' "Requests (Seerr)" row. Connecting adds the Requests tab,
/// which rebuilds the top bar and can rebuild Settings, and the row may be off screen (not yet built), so the request
/// lives here: Settings opens the row's group, and the row takes focus once it exists.
@MainActor final class SeerrRowFocus: ObservableObject {
    static let shared = SeerrRowFocus()
    @Published var wanted = false
}
#endif

struct SeerrSettingsRow: View {
    @EnvironmentObject private var app: AppModel
    #if os(tvOS)
    @FocusState private var rowFocused: Bool
    @ObservedObject private var rowFocus = SeerrRowFocus.shared
    #endif

    var body: some View {
        // For translators: shown on the "Requests (Seerr)" settings row when Seerr isn't connected.
        let value = app.seerr.config(app.account?.key).map { $0.user.name } ?? tr("Off")
        SettingsLink(tr("Requests (Seerr)"), value: value) {
            #if os(tvOS)
            SeerrConnectView { rowFocus.wanted = true }
            #else
            SeerrConnectView()
            #endif
        }
        .accessibilityIdentifier("settings:seerr")
        #if os(tvOS)
        .focused($rowFocused)
        .task(id: rowFocus.wanted) {
            guard rowFocus.wanted else { return }
            // The pop and the side bar's rebuild each run a system focus pass that can take focus back, so ask again
            // until the row holds it. A page torn down mid-way leaves the request to its successor.
            for _ in 0..<8 {
                try? await Task.sleep(for: .milliseconds(400))
                guard !Task.isCancelled else { return }
                if rowFocused { break }
                rowFocused = true
            }
            rowFocus.wanted = false
        }
        #endif
    }
}

// MARK: - Search's "Not in your library" (SEERR-07)

/// Seerr's movies and series for the same words, minus anything the library search found or Seerr says is available.
/// Absent when the account isn't connected, when Seerr fails, or when nothing is left.
struct SeerrOffersShelf: View {
    @EnvironmentObject private var app: AppModel
    let query: String
    let library: [MediaItem]
    @StateObject private var model = SeerrModel()

    var body: some View {
        let term = seerrNormalizeSearch(query)
        let offers = model.searched == term && model.searchError == nil
            ? seerrSearchOffers(model.results, library: library.map { (name: $0.name, year: $0.productionYear) }) : []
        // A real (1 pt) view even with nothing to show: an empty one never appears, so its search would never run.
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(height: 1)
            if app.seerr.config(app.account?.key) != nil && !offers.isEmpty {
                SeerrShelf(title: tr("Not in your library"), titles: offers)
            }
        }
        .task(id: query) { await model.search(app, query: query) }
    }
}
