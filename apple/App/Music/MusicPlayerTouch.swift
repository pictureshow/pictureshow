#if os(iOS)
// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// The music player (MUS-03, MUS-15): the artist's photo, then the cover, the song and its controls over the photo's foot. Up next
/// waits at the bottom edge, or stands beside it where there is room.
struct NowPlayingView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @ObservedObject var music: MusicHost
    @StateObject private var photo = MusicPhoto()
    @StateObject private var song = MusicSong()
    @State private var lyrics = false
    @State private var queue = false
    @State private var picking = false
    @State private var pulled: CGFloat = 0
    @State private var foot: CGFloat = 340
    @State private var scrubbing: Double?

    var body: some View {
        Group {
            if let card = music.currentCard {
                GeometryReader { bounds in
                    let low = bounds.size.height < 480 && bounds.size.width > bounds.size.height
                    let beside = !low && bounds.size.width >= 840
                    HStack(spacing: 0) {
                        if low { sideways(card) } else { upright(card, height: bounds.size.height, beside: beside) }
                        if beside {
                            MusicQueueList(music: music).frame(width: 380)
                                .background(Theme.surface, in: RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous))
                                .padding([.vertical, .trailing], 16)
                        }
                    }
                    .background { ground(low: low) }
                }
                .task(id: card.id) {
                    await song.load(app: app, id: card.id)
                    await photo.load(app: app, song.item, cover: card.art)
                }
                .sheet(isPresented: $queue) {
                    MusicQueueList(music: music).background(Theme.surface)
                        .presentationDetents([.fraction(0.78), .large]).presentationDragIndicator(.visible)
                        .preferredColorScheme(.dark)
                }
                .lookSheet(isPresented: $picking) { if let item = song.item { PlaylistPicker(tracks: [item]).environmentObject(app) } }
            } else {
                MessageView(symbol: "music.note", title: tr("Nothing is playing."), actionTitle: tr("Close")) { dismiss() }
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .offset(y: pulled)
        .presentationBackground(.clear)
        .preferredColorScheme(.dark)
        .accessibilityAction(.escape) { dismiss() }
        .accessibilityIdentifier("music:now-playing")
    }

    private var big: Bool { textSize.isAccessibilitySize }

    // MARK: Three shapes of the page

    private func upright(_ card: MusicCard, height: CGFloat, beside: Bool) -> some View {
        ScrollView {
            VStack(spacing: 0) {
                top(card, lyricsHere: beside)
                middle(card).frame(height: big && lyrics ? height * 0.6 : nil).frame(minHeight: big ? 200 : 60, maxHeight: .infinity)
                VStack(spacing: 0) {
                    name(card, cover: 92)
                    seek.padding(.top, 14)
                    controls.padding(.vertical, 14)
                }
                .padding(.horizontal, Theme.gutter).frame(maxWidth: 620)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { foot = $0 }
                if beside { Color.clear.frame(height: 24) } else { nextUp }
            }
            // The largest text scrolls; otherwise everything stands on the one screen, whatever the words are.
            .frame(minHeight: height, maxHeight: big ? nil : height)
        }
        .scrollBounceBehavior(.basedOnSize)
        .ignoresSafeArea(edges: .bottom)
    }

    private func sideways(_ card: MusicCard) -> some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                disc(tr("Close the player"), "chevron.down") { dismiss() }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6)
                middle(card)
            }
            .frame(maxWidth: .infinity)
            ScrollView {
                VStack(spacing: 6) {
                    HStack(spacing: 6) { Spacer(); lyricsButton; queueButton; AirPlayDisc(); more(card) }
                    Spacer(minLength: 0)
                    name(card, cover: 72)
                    seek
                    controls
                }
                .containerRelativeFrame(.vertical) { height, _ in height }
            }
            .scrollBounceBehavior(.basedOnSize).frame(maxWidth: .infinity)
        }
    }

    /// The photo and the page it runs into, dark enough wherever words stand.
    private func ground(low: Bool) -> some View {
        GeometryReader { box in
            let wide = box.size.width, tall = box.size.height
            let photoTall = low ? tall : tall * 0.68
            MusicStage(photo: photo)
                .overlay {
                    ZStack {
                        Theme.background.opacity(lyrics ? 0.62 : 0)
                        LinearGradient(stops: [.init(color: .black.opacity(0.4), location: 0), .init(color: .clear, location: 0.22)], startPoint: .top, endPoint: .bottom)
                        if low {
                            LinearGradient(stops: [.init(color: .clear, location: 0.35), .init(color: Theme.background.opacity(0.85), location: 0.8), .init(color: Theme.background, location: 1)],
                                           startPoint: .leading, endPoint: .trailing)
                        } else {
                            // Up past the name however many lines it takes.
                            let words = max(0.15, min(0.7, (tall - foot - 150) / photoTall)), solid = max(words + 0.12, min(1, (tall - foot - 60) / photoTall))
                            LinearGradient(stops: [.init(color: .clear, location: words), .init(color: Theme.background.opacity(0.6), location: (words + solid) / 2),
                                                   .init(color: Theme.background.opacity(solid < 1 ? 0.92 : 1), location: solid), .init(color: Theme.background, location: 1)],
                                           startPoint: .top, endPoint: .bottom)
                        }
                    }
                    .animation(LookSettings.motion(.easeOut(duration: DesignTokens.pageTime)), value: lyrics)
                }
                .frame(width: low ? wide * 0.62 : wide, height: photoTall)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .ignoresSafeArea()
    }

    /// The words, or the bare photo, which a finger pulls down to close and up for the queue.
    @ViewBuilder private func middle(_ card: MusicCard) -> some View {
        if lyrics {
            MusicWords(music: music, song: card.id)
                .mask(LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.08), .init(color: .black, location: 0.9), .init(color: .clear, location: 1)],
                                     startPoint: .top, endPoint: .bottom))
                .padding(.horizontal, Theme.gutter).padding(.vertical, 8).frame(maxWidth: 620).transition(.opacity)
        } else { Color.clear.contentShape(Rectangle()).gesture(pull) }
    }

    private var pull: some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .onChanged { pulled = max(0, $0.translation.height) }
            .onEnded { drag in
                if drag.translation.height < -50 { queue = true }
                if drag.translation.height > 140 || drag.predictedEndTranslation.height > 420 { dismiss(); return }
                withAnimation(LookSettings.motion(.spring(duration: 0.3))) { pulled = 0 }
            }
    }

    // MARK: The parts

    private func disc(_ name: String, _ symbol: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Label(name, systemImage: symbol) }.buttonStyle(MusicIconStyle(on: on, disc: true))
    }
    private var lyricsButton: some View {
        disc(tr("Lyrics"), "quote.bubble", on: lyrics) { withAnimation(LookSettings.motion(.easeOut(duration: DesignTokens.pageTime))) { lyrics.toggle() } }
            .accessibilityValue(lyrics ? tr("On") : tr("Off")).accessibilityIdentifier("music:lyrics")
    }
    private var queueButton: some View {
        disc(tr("Up next"), "list.bullet") { queue = true }.accessibilityIdentifier("music:queue")
    }

    private func top(_ card: MusicCard, lyricsHere: Bool) -> some View {
        HStack(spacing: 6) {
            disc(tr("Close the player"), "chevron.down") { dismiss() }
            Spacer()
            if lyricsHere { lyricsButton }
            AirPlayDisc()
            more(card)
        }
        .padding(.horizontal, 8).padding(.top, 4)
    }

    private func more(_ card: MusicCard) -> some View {
        Menu {
            if let album = card.albumID { Button(tr("Go to album"), systemImage: "square.stack") { go(MusicRoute(id: album, name: card.album ?? tr("Album"), kind: "MusicAlbum")) } }
            if let artist = song.item?.artists.first ?? song.item?.albumArtists.first, !artist.id.isEmpty {
                Button(tr("Go to artist"), systemImage: "music.mic") { go(MusicRoute(id: artist.id, name: artist.name, kind: "MusicArtist")) }
            }
            if song.item != nil { Button(tr("Add to playlist"), systemImage: "music.note.list") { picking = true } }
            Button(tr("Stop"), systemImage: "stop.fill") { music.stop(); dismiss() }
            Button(tr("Stop and clear"), systemImage: "xmark", role: .destructive) { music.clear() }
        } label: { Label(tr("More"), systemImage: "ellipsis") }
            .buttonStyle(MusicIconStyle(disc: true)).accessibilityIdentifier("music:now-more")
    }
    private func go(_ page: MusicRoute) {
        app.musicPage = page
        dismiss()
    }

    private func name(_ card: MusicCard, cover: CGFloat) -> some View {
        HStack(spacing: 14) {
            if !textSize.isAccessibilitySize { MusicArtwork(url: card.art, name: card.album ?? card.title, seed: card.albumID ?? card.id).frame(width: cover).shadow(color: .black.opacity(0.4), radius: 12, y: 6) }
            VStack(alignment: .leading, spacing: 2) {
                Text(card.title).look(.pageName).lineLimit(big ? 4 : 3).minimumScaleFactor(0.7).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                if let artist = card.artist ?? card.albumArtist { Text(artist).look(.button).lineLimit(1) }
                if let album = card.album { Text(album).look(.facts).foregroundStyle(Theme.muted).lineLimit(1) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let item = song.item {
                // For translators: the button with a heart that keeps a title among the favorites.
                Button { Task { await song.toggleFavorite(app: app) } } label: { Label(tr("Favorite"), systemImage: item.isFavorite ? "heart.fill" : "heart") }
                    .buttonStyle(MusicIconStyle(on: item.isFavorite)).accessibilityLabel(item.isFavorite ? tr("Remove from favorites") : tr("Add to favorites"))
            }
        }
        .contentShape(Rectangle()).gesture(pull)
    }

    private var seek: some View {
        VStack(spacing: 2) {
            let at = scrubbing ?? music.positionSeconds
            if let duration = music.durationSeconds, duration > 0 {
                // For translators: how far into the song: "1:12 of 3:40".
                let progress = tr("{position} of {total}", ["position": Format.clock(at), "total": Format.clock(duration)])
                Slider(value: Binding(get: { min(at, duration) }, set: { scrubbing = $0 }), in: 0...duration) { editing in
                    if !editing, let target = scrubbing { music.seek(to: target); scrubbing = nil }
                }
                .tint(Theme.amber).accessibilityLabel(tr("Seek")).accessibilityValue(progress)
            }
            HStack(alignment: .firstTextBaseline) {
                Text(Format.clock(at)).frame(minWidth: 44, alignment: .leading).accessibilityHidden(true)
                Text(format).frame(maxWidth: .infinity).lineLimit(1).accessibilityIdentifier("music:output")
                Text(music.durationSeconds.map(Format.clock) ?? "").frame(minWidth: 44, alignment: .trailing).accessibilityHidden(true)
            }
            .look(.small, digits: true).foregroundStyle(Theme.muted)
            if let reason = music.output?.reason { Text(reason).look(.small).foregroundStyle(Theme.muted).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.top, 4) }
        }
    }

    /// What it plays as, or before it plays, what the file is.
    private var format: String {
        music.output?.name ?? (song.item?.codec ?? song.item?.container)?.uppercased() ?? ""
    }

    private var repeatValue: String {
        switch music.repeatMode {
        // For translators: repeats everything in the queue.
        case "all": trIn("repeat", "All")
        case "one": tr("This song")
        default: trIn("repeat", "Off")
        }
    }

    private var controls: some View {
        HStack {
            Button { music.setShuffle(!music.shuffled) } label: { Label(tr("Shuffle"), systemImage: "shuffle") }
                .buttonStyle(MusicIconStyle(on: music.shuffled)).accessibilityValue(music.shuffled ? tr("On") : tr("Off")).accessibilityIdentifier("music:shuffle")
            Spacer(minLength: 0)
            Button { music.previous() } label: { Label(tr("Previous"), systemImage: "backward.end.fill") }.buttonStyle(MusicIconStyle())
            Spacer(minLength: 0)
            Button { music.toggle() } label: { MusicToggleLabel(music: music) }
                .buttonStyle(MusicIconStyle(main: true)).accessibilityIdentifier("music:toggle")
            Spacer(minLength: 0)
            Button { music.next() } label: { Label(tr("Next"), systemImage: "forward.end.fill") }.buttonStyle(MusicIconStyle()).disabled(!music.hasNext)
            Spacer(minLength: 0)
            Button { music.cycleRepeat() } label: { Label(tr("Repeat"), systemImage: music.repeatMode == "one" ? "repeat.1" : "repeat") }
                .buttonStyle(MusicIconStyle(on: music.repeatMode != "off")).accessibilityIdentifier("music:repeat")
                .accessibilityValue(repeatValue)
        }
        .padding(.horizontal, -12)
    }

    /// The top edge of the queue, with the song that comes next.
    private var nextUp: some View {
        HStack(spacing: 0) {
            Button { queue = true } label: {
                HStack(spacing: 10) {
                    if let next = music.upNext.first.flatMap({ music.card(entry: $0) }) {
                        Text(trIn("the song after this one", "Next")).foregroundStyle(Theme.muted)
                        Text(next.title).lineLimit(1)
                    } else { Text(tr("Nothing after this one")).foregroundStyle(Theme.muted) }
                    Spacer(minLength: 0)
                }
                .look(.facts).frame(minHeight: 48).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Button { withAnimation(LookSettings.motion(.easeOut(duration: DesignTokens.pageTime))) { lyrics.toggle() } } label: { Label(tr("Lyrics"), systemImage: "quote.bubble") }
                .buttonStyle(MusicIconStyle(on: lyrics)).accessibilityValue(lyrics ? tr("On") : tr("Off")).accessibilityIdentifier("music:lyrics")
            Button { queue = true } label: { Label(tr("Up next"), systemImage: "list.bullet") }.buttonStyle(MusicIconStyle()).accessibilityIdentifier("music:queue")
        }
        .padding(.leading, Theme.gutter).padding(.trailing, 4).padding(.top, 12)
        .overlay(alignment: .top) { Capsule().fill(Theme.quiet).frame(width: 36, height: 4).padding(.top, 6).accessibilityHidden(true) }
        .background {
            // Down past the bottom edge of the screen.
            UnevenRoundedRectangle(topLeadingRadius: Theme.panelCorner, topTrailingRadius: Theme.panelCorner, style: .continuous).fill(Theme.surface).padding(.bottom, -80)
        }
        .simultaneousGesture(DragGesture(minimumDistance: 16).onEnded { if $0.translation.height < -30 { queue = true } })
    }
}

/// Where the sound goes: the system's own list.
private struct AirPlayDisc: View {
    var body: some View {
        RoutePicker(video: false).frame(width: 48, height: 48).background(Circle().fill(DesignTokens.overPicture)).accessibilityLabel("AirPlay")
    }
}

/// What comes after this song (MUS-03): dragged by the handle, removed with a swipe, taken back with Undo.
struct MusicQueueList: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var music: MusicHost
    /// The order just dragged into, until the queue itself says so.
    @State private var dragged: [String]?

    var body: some View {
        let rows = dragged ?? music.upNext
        VStack(spacing: 0) {
            HStack {
                SectionHeader(title: tr("Up next"))
                Spacer()
                if !rows.isEmpty { Button(tr("Clear")) { music.clearUpcoming() }.look(.button).frame(minWidth: 48, minHeight: 48).accessibilityLabel(tr("Clear up next")) }
            }
            .padding(.horizontal, Theme.gutter).padding(.top, 20)
            if let removed = music.removed {
                HStack(spacing: 12) {
                    Text(removed.words).look(.facts).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                    Button(tr("Undo")) { music.putBack() }.look(.button).frame(minWidth: 48, minHeight: 44)
                }
                .padding(.horizontal, 14).background(Theme.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .padding(.horizontal, Theme.gutter).padding(.bottom, 6)
                .onAppear { AccessibilityNotification.Announcement(removed.words).post() }
            }
            if rows.isEmpty { Text(tr("Nothing after this one.")).look(.body).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, maxHeight: .infinity) }
            else {
                QueueRows(rows: rows, card: { music.card(entry: $0) }, play: { music.jump($0) }, remove: { music.remove($0) },
                          moved: { entry, to in put(entry, at: to, in: rows) })
            }
        }
        .buttonStyle(.plain)
        .onChange(of: music.upNext) { dragged = nil }
        .onDisappear { music.forgetRemoved() }
    }

    private func put(_ entry: String, at index: Int, in rows: [String]) {
        guard rows.indices.contains(index), rows[index] != entry, let place = music.order.firstIndex(of: rows[index]) else { return }
        var next = rows
        next.removeAll { $0 == entry }
        next.insert(entry, at: index)
        dragged = next
        music.move(entry, to: place)
    }
}

/// The system's list, for its handles and its swipe in one row: SwiftUI's own shows handles only while editing, which ends the swipe.
private struct QueueRows: UIViewRepresentable {
    let rows: [String]
    let card: (String) -> MusicCard?
    let play, remove: (String) -> Void
    let moved: (String, Int) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UICollectionView {
        let coordinator = context.coordinator
        var look = UICollectionLayoutListConfiguration(appearance: .plain)
        look.showsSeparators = false
        look.backgroundColor = .clear
        look.trailingSwipeActionsConfigurationProvider = { [weak coordinator] path in
            guard let entry = coordinator?.source?.itemIdentifier(for: path) else { return nil }
            let action = UIContextualAction(style: .destructive, title: tr("Remove")) { _, _, done in coordinator?.view.remove(entry); done(true) }
            action.image = UIImage(systemName: "trash")
            return UISwipeActionsConfiguration(actions: [action])
        }
        let list = UICollectionView(frame: .zero, collectionViewLayout: UICollectionViewCompositionalLayout.list(using: look))
        list.backgroundColor = .clear
        list.delegate = coordinator
        let cell = UICollectionView.CellRegistration<UICollectionViewListCell, String> { [weak coordinator] cell, _, entry in
            guard let coordinator else { return }
            let view = coordinator.view, card = view.card(entry), title = card?.title ?? tr("Unknown track"), rows = view.rows
            cell.contentConfiguration = UIHostingConfiguration { QueueRow(title: title, card: card) }
                .margins(.leading, Theme.gutter).margins(.trailing, 8).margins(.vertical, 4)
            cell.accessories = [.reorder(displayed: .always, options: .init(tintColor: UIColor(Theme.muted)))]
            var ground = UIBackgroundConfiguration.clear()
            ground.backgroundColorTransformer = UIConfigurationColorTransformer { [weak cell] _ in
                cell?.configurationState.isHighlighted == true ? UIColor(Theme.raised) : .clear
            }
            cell.backgroundConfiguration = ground
            cell.isAccessibilityElement = true
            cell.accessibilityLabel = commas([title, card?.artist].compactMap { $0 })
            cell.accessibilityHint = tr("Plays this now")
            cell.accessibilityTraits = .button
            cell.accessibilityIdentifier = "music:queue:\(entry)"
            let index = rows.firstIndex(of: entry) ?? 0
            func action(_ name: String, _ does: @escaping () -> Void) -> UIAccessibilityCustomAction { UIAccessibilityCustomAction(name: name) { _ in does(); return true } }
            cell.accessibilityCustomActions = [index > 0 ? action(tr("Move up")) { view.moved(entry, index - 1) } : nil,
                                               index < rows.count - 1 ? action(tr("Move down")) { view.moved(entry, index + 1) } : nil,
                                               action(tr("Remove")) { view.remove(entry) }].compactMap { $0 }
        }
        let source = UICollectionViewDiffableDataSource<Int, String>(collectionView: list) { list, path, entry in
            list.dequeueConfiguredReusableCell(using: cell, for: path, item: entry)
        }
        source.reorderingHandlers.canReorderItem = { _ in true }
        source.reorderingHandlers.didReorder = { [weak coordinator] change in
            let now = change.finalSnapshot.itemIdentifiers
            for step in change.difference { if case .insert(let to, let entry, _) = step { coordinator?.view.moved(entry, to); break } }
            coordinator?.shown = now
        }
        coordinator.source = source
        return list
    }

    func updateUIView(_ list: UICollectionView, context: Context) {
        let coordinator = context.coordinator, first = coordinator.shown.isEmpty
        coordinator.view = self
        guard coordinator.shown != rows, let source = coordinator.source else { return }
        coordinator.shown = rows
        var next = NSDiffableDataSourceSnapshot<Int, String>()
        next.appendSections([0])
        next.appendItems(rows)
        // The rows that stay carry their own place in what a screen reader offers.
        let kept = Set(source.snapshot().itemIdentifiers)
        next.reconfigureItems(rows.filter(kept.contains))
        source.apply(next, animatingDifferences: !first && !UIAccessibility.isReduceMotionEnabled)
    }

    @MainActor final class Coordinator: NSObject, UICollectionViewDelegate {
        var view: QueueRows
        var source: UICollectionViewDiffableDataSource<Int, String>?
        var shown: [String] = []
        init(_ view: QueueRows) { self.view = view }
        func collectionView(_ list: UICollectionView, didSelectItemAt path: IndexPath) {
            list.deselectItem(at: path, animated: true)
            if let entry = source?.itemIdentifier(for: path) { view.play(entry) }
        }
    }
}

private struct QueueRow: View {
    let title: String
    let card: MusicCard?
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).look(.body).foregroundStyle(Theme.text).lineLimit(1)
                if let artist = card?.artist { Text(artist).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
            }
            Spacer(minLength: 8)
            if let ticks = card?.durationTicks { Text(Format.clock(Double(ticks) / 10_000_000)).look(.facts, digits: true).foregroundStyle(Theme.muted) }
        }
        .frame(minHeight: 44)
    }
}
#endif
