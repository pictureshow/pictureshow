// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// A wide tile that does something other than open a page: plays a trailer or an extra, or opens a trailer elsewhere.
private struct ActionCard: View {
    @EnvironmentObject private var app: AppModel
    var art: MediaItem? = nil
    var picture: URL? = nil
    /// Whose color the card has when it has no picture.
    var film: MediaItem? = nil
    let title: String
    let subtitle: String?
    let symbol: String
    let action: () -> Void

    private var width: CGFloat { Theme.wideWidth }

    @ViewBuilder private var artwork: some View {
        Group {
            if let picture {
                ArtworkImage(url: picture, placeholderSymbol: symbol)
            } else if let art {
                ArtworkImage(url: app.account.flatMap { a in app.client?.artworkURL(account: a, item: art, kind: .wide, width: Int(width * 2)) }, placeholderSymbol: symbol)
            } else if let film {
                NamedTint(seed: film.id)
            } else {
                ZStack { Theme.surface; Image(systemName: symbol).font(.system(size: 34, weight: .light)).foregroundStyle(Theme.muted) }
            }
        }
        .frame(width: width, height: width * 9 / 16)
        .overlay(alignment: .bottomLeading) {
            Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(.white).shadow(radius: 4).padding(10)
        }
        #if os(iOS)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        #endif
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).look(.small, .semibold).lineLimit(1)
            if let subtitle { Text(subtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
        }
        .frame(width: width, alignment: .leading)
    }

    var body: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 14) {
            Button(action: action) { artwork }.buttonStyle(.lookCard)
            caption
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(commas([title, subtitle].compactMap { $0 }))
        #else
        Button(action: action) { VStack(alignment: .leading, spacing: 8) { artwork; caption } }
            .buttonStyle(.plain)
            .accessibilityLabel(commas([title, subtitle].compactMap { $0 }))
        #endif
    }
}

private struct ActionRow<Content: View>: View {
    let title: String
    @ViewBuilder var content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: title).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: Theme.cardSpacing) { content() }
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

/// The first trailer, as a button among a title's actions.
struct TrailerButton: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.openURL) private var openURL
    let trailer: TrailerChoice
    /// In a title's More menu.
    var row = false
    @Environment(\.dismiss) private var dismiss
    @State private var failed = false

    var body: some View {
        Group {
            if row { SettingsButton(tr("Trailer"), action: open) } else { Button(action: open) { Label(tr("Trailer"), systemImage: "film") } }
        }
            .alert(tr("Can't open this trailer"), isPresented: $failed) { Button(tr("OK"), role: .cancel) {} } message: { Text(TrailersShelf.unavailableMessage) }
    }

    private func open() {
        guard let local = trailer.item else { tryOpen(TrailersShelf.openTargets(trailer)[...]); return }
        guard row else { app.play(local, fromStart: true); return }
        dismiss()
        Task { try? await Task.sleep(for: .milliseconds(450)); app.play(local, fromStart: true) }
    }

    private func tryOpen(_ targets: ArraySlice<URL>) {
        guard let first = targets.first else { failed = true; return }
        openURL(first) { accepted in if !accepted { tryOpen(targets.dropFirst()) } }
    }
}

/// CAT-30: local trailers play in the app's player; online ones open in YouTube or the browser.
struct TrailersShelf: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.openURL) private var openURL
    let item: MediaItem
    let trailers: [TrailerChoice]
    @State private var failed = false

    var body: some View {
        ActionRow(title: trailers.count == 1 ? tr("Trailer") : tr("Trailers")) {
            ForEach(trailers) { trailer in
                // For translators: where a trailer is: on the internet, not on the server.
                let source = trailer.youTubeID != nil ? "YouTube" : tr("Online")
                ActionCard(art: trailer.item, picture: trailer.item == nil ? backdrop : nil, film: item, title: trailer.title, subtitle: trailer.item.flatMap { Format.runtime($0.runTimeTicks) } ?? source,
                           symbol: "film") { open(trailer) }
            }
        }
        .alert(tr("Can't open this trailer"), isPresented: $failed) { Button(tr("OK"), role: .cancel) {} } message: {
            Text(Self.unavailableMessage)
        }
    }

    /// Nothing is asked of YouTube until somebody opens the trailer (CAT-30a).
    private var backdrop: URL? {
        guard let account = app.account, let picture = Catalog.trailerBackdrop(item) else { return nil }
        return app.client?.image(account: account, id: picture.itemId, type: picture.type, tag: picture.tag, width: Int(Theme.wideWidth * 2))
    }

    static var unavailableMessage: String { tr("This trailer is online. Install YouTube (or a web browser) on this device to watch it.") }

    private func open(_ trailer: TrailerChoice) {
        if let local = trailer.item { app.play(local, fromStart: true); return }
        let targets = Self.openTargets(trailer)
        guard !targets.isEmpty else { failed = true; return }
        tryOpen(targets[...])
    }

    private func tryOpen(_ targets: ArraySlice<URL>) {
        guard let first = targets.first else { failed = true; return }
        openURL(first) { accepted in if !accepted { tryOpen(targets.dropFirst()) } }
    }

    /// Where an online trailer can open, best first. Apple TV has no browser, so a YouTube video goes to the YouTube
    /// app's own scheme there; iPhone and iPad hand the web address to the system, which opens the YouTube app when
    /// it is installed and the browser otherwise.
    static func openTargets(_ trailer: TrailerChoice) -> [URL] {
        var targets: [URL] = []
        #if os(tvOS)
        if let id = trailer.youTubeID, let url = URL(string: "youtube://watch/\(id)") { targets.append(url) }
        if let id = trailer.youTubeID, let url = URL(string: "youtube://www.youtube.com/watch?v=\(id)") { targets.append(url) }
        #else
        if let id = trailer.youTubeID, let url = URL(string: "https://www.youtube.com/watch?v=\(id)") { targets.append(url) }
        else if let text = trailer.url, let url = URL(string: text) { targets.append(url) }
        #endif
        return targets
    }
}

/// CAT-31: behind-the-scenes, featurettes, interviews, deleted scenes and other extras.
struct ExtrasShelf: View {
    @EnvironmentObject private var app: AppModel
    let extras: [MediaItem]

    var body: some View {
        // For translators: a heading: deleted scenes, interviews and other videos that come with a film.
        ActionRow(title: tr("Extras")) {
            ForEach(extras) { extra in
                ActionCard(art: extra, title: extra.name, subtitle: Self.subtitle(extra), symbol: "film.stack") { app.play(extra) }
            }
        }
    }

    static func subtitle(_ extra: MediaItem) -> String {
        [Discovery.extraLabel(extra.extraType), Format.runtime(extra.runTimeTicks)].compactMap { $0 }.joined(separator: " · ")
    }
}
