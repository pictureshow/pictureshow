#if os(tvOS)
// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// The music player on TV (MUS-13): the artist's photo is the screen, Up from a control lands on the seek bar, Down opens the
/// queue. The controls leave while the music plays; the first press only brings them back.
struct NowPlayingView: View {
    fileprivate enum Spot: Hashable { case wake, bar, heart, shuffle, previous, toggle, next, repeating, lyrics, queue, more, below }
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityVoiceOverEnabled) private var spoken
    @ObservedObject var music: MusicHost
    @StateObject private var photo = MusicPhoto()
    @StateObject private var song = MusicSong()
    @FocusState private var spot: Spot?
    @State private var last = Spot.toggle
    @State private var shown = true
    @State private var touched = 0
    @State private var lyrics = false
    @State private var queue = false
    @State private var showingMore = false
    @State private var picking = false
    @State private var after: (() -> Void)?
    /// The remote is on a line of the words.
    @State private var inWords = false
    /// Where the bar has been scrubbed to, until the remote rests.
    @State private var scrubbing: Double?

    private struct Idle: Equatable { let shown, sounding, busy: Bool; let touched: Int }

    var body: some View {
        Group {
            if let card = music.currentCard { player(card) } else {
                MessageView(symbol: "music.note", title: tr("Nothing is playing."), actionTitle: tr("Close")) { dismiss() }.pageBackground()
            }
        }
        .preferredColorScheme(.dark)
        .accessibilityIdentifier("music:now-playing")
    }

    private func player(_ card: MusicCard) -> some View {
        ZStack(alignment: .bottomLeading) {
            // The page this covers would show beside the picture when the picture moves over for the queue.
            Theme.background
            stage
            if lyrics, !queue {
                MusicWords(music: music, song: card.id) { inWords = $0 }.mask(LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.08), .init(color: .black, location: 0.9), .init(color: .clear, location: 1)],
                                         startPoint: .top, endPoint: .bottom))
                    .frame(width: 840).padding(.top, 90).padding(.bottom, shown ? 250 : 90).padding(.trailing, Theme.gutter)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing).transition(.opacity)
            }
            VStack(alignment: .leading, spacing: 28) {
                name(card).offset(y: shown ? 0 : 210)
                VStack(spacing: 22) { timeline; controls }
                    .opacity(shown ? 1 : 0).disabled(!shown || queue)
            }
            .frame(width: queue ? 960 : nil).padding(.horizontal, Theme.gutter).padding(.bottom, 54)
            if !queue { CornerClock().opacity(shown ? 1 : 0.6).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing) }
            if !shown {
                Button { wake() } label: { Color.clear }.buttonStyle(TVPlainStyle()).focused($spot, equals: .wake)
                    .onMoveCommand { _ in wake() }.accessibilityLabel(tr("Show the controls"))
            }
            if queue {
                MusicQueuePanelTV(music: music) { closeQueue() }.transition(.move(edge: .trailing).combined(with: .opacity))
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .ignoresSafeArea()
        .animation(LookSettings.motion(.easeOut(duration: DesignTokens.pageTime)), value: queue)
        .animation(LookSettings.motion(.easeOut(duration: DesignTokens.pageTime)), value: lyrics)
        .animation(LookSettings.motion(.easeOut(duration: shown ? 0.18 : 0.6)), value: shown)
        .defaultFocus($spot, .toggle)
        .onAppear { spot = .toggle }
        .onPlayPauseCommand { music.toggle(); touched += 1 }
        .onExitCommand { if queue { closeQueue() } else { dismiss() } }
        .onChange(of: spot) { _, now in
            touched += 1
            if now == .below { queue = true } else if let now, now != .wake, now != .bar { last = now }
            if now != .bar { land() }
        }
        .task(id: Idle(shown: shown, sounding: music.sounding, busy: queue || showingMore || picking || spoken || inWords, touched: touched)) {
            guard shown, music.sounding, !queue, !showingMore, !picking, !spoken, !inWords else { if !music.sounding, !shown { wake() }; return }
            try? await Task.sleep(for: .seconds(10))
            if !Task.isCancelled { shown = false; spot = .wake }
        }
        .task(id: card.id) {
            scrubbing = nil
            await song.load(app: app, id: card.id)
            await photo.load(app: app, song.item, cover: card.art)
        }
        .fullScreenCover(isPresented: $showingMore, onDismiss: { after?(); after = nil }) {
            TVPanel(card.title) {
                if let album = card.albumID { row(tr("Go to album")) { go(MusicRoute(id: album, name: card.album ?? tr("Album"), kind: "MusicAlbum")) } }
                if let artist = song.item?.artists.first ?? song.item?.albumArtists.first, !artist.id.isEmpty {
                    row(tr("Go to artist")) { go(MusicRoute(id: artist.id, name: artist.name, kind: "MusicArtist")) }
                }
                if song.item != nil { row(tr("Add to playlist")) { picking = true } }
                row(tr("Stop the music")) { music.stop(); dismiss() }
                if let output = music.output {
                    Text([output.label, output.reason].compactMap { $0 }.joined(separator: "\n")).look(.small).foregroundStyle(Theme.muted)
                        .padding(.horizontal, TVRow.inset).padding(.top, 20)
                }
            }
        }
        .lookSheet(isPresented: $picking) { if let item = song.item { PlaylistPicker(tracks: [item]).environmentObject(app) } }
    }

    private func row(_ title: String, _ does: @escaping () -> Void) -> some View {
        Button { after = does; showingMore = false } label: { TVRowLabel(title: title) }.buttonStyle(TVRowStyle())
    }
    private func go(_ page: MusicRoute) {
        app.musicPage = page
        dismiss()
    }
    private func wake() {
        shown = true
        Task { @MainActor in try? await Task.sleep(for: .milliseconds(60)); spot = last }
    }
    private func closeQueue() {
        queue = false
        Task { @MainActor in try? await Task.sleep(for: .milliseconds(60)); spot = last == .below ? .toggle : last }
    }

    private var stage: some View {
        MusicStage(photo: photo).offset(x: queue ? -400 : 0)
            .overlay {
                LinearGradient(stops: [.init(color: .clear, location: shown ? 0.32 : 0.55), .init(color: Theme.background.opacity(0.72), location: shown ? 0.72 : 0.88),
                                       .init(color: Theme.background.opacity(0.95), location: 1)], startPoint: .top, endPoint: .bottom)
                if lyrics {
                    LinearGradient(stops: [.init(color: .clear, location: 0.28), .init(color: Theme.background.opacity(0.88), location: 0.56), .init(color: Theme.background.opacity(0.92), location: 1)],
                                   startPoint: .leading, endPoint: .trailing)
                }
            }
    }

    private func name(_ card: MusicCard) -> some View {
        HStack(alignment: .bottom, spacing: 36) {
            MusicArtwork(url: card.art, name: card.album ?? card.title, seed: card.albumID ?? card.id).frame(width: queue || lyrics ? 216 : 256).shadow(color: .black.opacity(0.4), radius: 24, y: 10)
            VStack(alignment: .leading, spacing: 6) {
                Text(card.title).look(card.title.count > 32 || queue || lyrics ? .pageName : .title).lineLimit(card.title.count > 52 ? 5 : 2).minimumScaleFactor(0.6).fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if let artist = card.artist ?? card.albumArtist { Text(artist).look(.rowHeading, .semibold).lineLimit(1) }
                if let album = card.album { Text(album).look(.body).foregroundStyle(Theme.muted).lineLimit(1) }
            }
            .frame(maxWidth: lyrics && !queue ? 560 : .infinity, alignment: .leading)
            if !queue, !lyrics, let next = music.upNext.first.flatMap({ music.card(entry: $0) }) {
                VStack(alignment: .trailing, spacing: 2) {
                    Text(music.repeatMode == "one" ? tr("Repeating") : trIn("the song after this one", "Next")).look(.facts).foregroundStyle(Theme.muted)
                    Text(music.repeatMode == "one" ? card.title : next.title).look(.button).lineLimit(1)
                }
                .frame(maxWidth: 420, alignment: .trailing).opacity(shown ? 1 : 0)
            }
        }
    }

    // MARK: The seek bar

    private var timeline: some View {
        let length = music.durationSeconds ?? 0, at = min(scrubbing ?? music.positionSeconds, max(length, 0))
        return Button { music.toggle(); touched += 1 } label: {
            MusicBarTV(share: length > 0 ? at / length : 0, at: Format.clock(at), left: length > 0 ? "-" + Format.clock(max(0, length - at)) : "")
        }
        .buttonStyle(TVPlainStyle()).focused($spot, equals: .bar).disabled(length <= 0)
        .onMoveCommand { move in
            touched += 1
            switch move {
            case .left: scrub(-10)
            case .right: scrub(10)
            case .down: spot = last
            default: break
            }
        }
        .task(id: scrubbing) {
            guard scrubbing != nil else { return }
            try? await Task.sleep(for: .milliseconds(700))
            if !Task.isCancelled { land() }
        }
        .accessibilityLabel(tr("Seek")).accessibilityValue(Format.clock(at))
        .accessibilityAdjustableAction { scrub($0 == .increment ? 10 : -10) }
    }
    private func scrub(_ by: Double) {
        guard let length = music.durationSeconds else { return }
        scrubbing = min(max(0, (scrubbing ?? music.positionSeconds) + by), max(0, length - 1))
    }
    private func land() {
        guard let target = scrubbing else { return }
        music.seek(to: target); scrubbing = nil
    }

    // MARK: The controls

    private var repeatValue: String {
        switch music.repeatMode {
        // For translators: repeats everything in the queue.
        case "all": trIn("repeat", "All")
        case "one": tr("This song")
        default: trIn("repeat", "Off")
        }
    }

    private var controls: some View {
        VStack(spacing: 0) {
            HStack(spacing: 14) {
                HStack(spacing: 14) {
                    if !queue, let item = song.item {
                        icon(.heart, item.isFavorite ? tr("Remove from favorites") : tr("Add to favorites"), item.isFavorite ? "heart.fill" : "heart", on: item.isFavorite) { Task { await song.toggleFavorite(app: app) } }
                    }
                    icon(.shuffle, tr("Shuffle"), "shuffle", on: music.shuffled) { music.setShuffle(!music.shuffled) }.accessibilityValue(music.shuffled ? tr("On") : tr("Off"))
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                icon(.previous, tr("Previous"), "backward.end.fill") { music.previous() }
                Button { music.toggle(); touched += 1 } label: { MusicToggleLabel(music: music) }
                    .buttonStyle(MusicIconStyle(main: true)).focused($spot, equals: .toggle).accessibilityIdentifier("music:toggle")
                icon(.next, tr("Next"), "forward.end.fill") { music.next() }.disabled(!music.hasNext)
                HStack(spacing: 14) {
                    icon(.repeating, tr("Repeat"), music.repeatMode == "one" ? "repeat.1" : "repeat", on: music.repeatMode != "off") { music.cycleRepeat() }
                        .accessibilityValue(repeatValue)
                    if !queue {
                        icon(.lyrics, tr("Lyrics"), "quote.bubble", on: lyrics) { lyrics.toggle() }.accessibilityValue(lyrics ? tr("On") : tr("Off"))
                        icon(.queue, tr("Up next"), "list.bullet") { queue = true }
                        icon(.more, tr("More"), "ellipsis") { showingMore = true }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .focusSection()
            // Down from the controls opens the queue.
            Button { queue = true } label: { Color.clear.frame(maxWidth: .infinity).frame(height: 6) }
                .buttonStyle(TVPlainStyle()).focused($spot, equals: .below).accessibilityHidden(true)
        }
    }

    private func icon(_ place: Spot, _ name: String, _ symbol: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button { action(); touched += 1 } label: { Label(name, systemImage: symbol) }.buttonStyle(MusicIconStyle(on: on)).focused($spot, equals: place)
    }
}

/// The line with its two times. Under the remote it is thicker and carries its knob.
private struct MusicBarTV: View {
    let share: Double
    let at, left: String
    @Environment(\.isFocused) private var focused
    var body: some View {
        VStack(spacing: 10) {
            GeometryReader { box in
                ZStack(alignment: .leading) {
                    Capsule().fill(DesignTokens.playerRest)
                    Capsule().fill(DesignTokens.playerPlayed).frame(width: max(0, box.size.width * share))
                    Circle().fill(DesignTokens.playerKnob).frame(width: focused ? 34 : 18, height: focused ? 34 : 18)
                        .offset(x: box.size.width * share - (focused ? 17 : 9))
                }
                .frame(height: focused ? 12 : 6).frame(maxHeight: .infinity)
            }
            .frame(height: 34)
            HStack { Text(at); Spacer(); Text(left) }.look(.facts, digits: true).foregroundStyle(focused ? Theme.text : Theme.muted)
        }
        .animation(Theme.focusMotion(focused), value: focused)
        .contentShape(Rectangle())
    }
}

/// Up next beside the player: only the song under the remote shows Move and Remove.
private struct MusicQueuePanelTV: View {
    private enum Spot: Hashable {
        case song(String), move(String), remove(String), carry, undo, clear, empty
        var entry: String? { switch self { case .song(let id), .move(let id), .remove(let id): id; default: nil } }
    }
    @ObservedObject var music: MusicHost
    let close: () -> Void
    @FocusState private var spot: Spot?
    /// The song being carried: Up and Down take it along until OK puts it down.
    @State private var carried: String?

    var body: some View {
        let rows = music.upNext
        VStack(alignment: .leading, spacing: 24) {
            HStack {
                Text(carried == nil ? tr("Up next") : tr("Move with Up and Down")).look(.rowHeading).accessibilityAddTraits(.isHeader)
                Spacer()
                if !rows.isEmpty, carried == nil { Button(tr("Clear")) { music.clearUpcoming() }.secondaryAction().focused($spot, equals: .clear).accessibilityLabel(tr("Clear up next")) }
            }
            .frame(height: DesignTokens.buttonHeight).padding(.horizontal, 20).focusSection()
            if rows.isEmpty, music.removed == nil {
                Text(tr("Nothing after this one")).look(.body).foregroundStyle(Theme.muted).padding(.horizontal, 20)
                Button(tr("Close"), action: close).secondaryAction().focused($spot, equals: .empty).padding(.horizontal, 20)
            }
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(Array(rows.enumerated()), id: \.element) { index, entry in
                            if let removed = music.removed, removed.row == index { undo(removed) }
                            row(entry, index: index, rows: rows).id(entry)
                        }
                        if let removed = music.removed, removed.row >= rows.count { undo(removed) }
                    }
                    .padding(.bottom, 60)
                }
                .scrollDisabled(carried != nil)
                .onChange(of: rows) { if let carried { withAnimation(LookSettings.motion(.easeOut(duration: 0.15))) { reader.scrollTo(carried, anchor: .center) } } }
            }
            .focusSection()
        }
        .padding(.top, 64).padding(.horizontal, 28)
        .frame(width: 800).frame(maxHeight: .infinity, alignment: .top)
        .background(Theme.background)
        .overlay(alignment: .bottom) {
            // While a song is carried the remote belongs to it: the list's own rows would only scroll.
            if let carried {
                Button(action: putDown) { Color.clear.frame(height: 4) }.buttonStyle(TVPlainStyle()).focused($spot, equals: .carry)
                    .onMoveCommand { carry(carried, $0) }.onExitCommand(perform: putDown)
                    .onAppear { spot = .carry }
                    .accessibilityLabel(music.card(entry: carried).map { tr("Move {name}", ["name": $0.title]) } ?? tr("Move song"))
                    .accessibilityHint(tr("Moving. Up and Down carry it, OK puts it down."))
            }
        }
        .onAppear { spot = rows.first.map(Spot.song) ?? .empty }
        .onDisappear { music.forgetRemoved() }
    }

    private func row(_ entry: String, index: Int, rows: [String]) -> some View {
        let card = music.card(entry: entry), title = card?.title ?? tr("Unknown track")
        let under = spot?.entry == entry || carried == entry
        return HStack(spacing: 14) {
            Button { music.jump(entry) } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).look(.rowHeading, .medium).lineLimit(1)
                    if under, let artist = card?.artist { Text(artist).look(.facts).lineLimit(1).opacity(0.75) }
                }
                .frame(maxWidth: .infinity, minHeight: 88, alignment: .leading).contentShape(Rectangle())
            }
            .buttonStyle(TVPlainStyle()).focused($spot, equals: .song(entry)).disabled(carried != nil).accessibilityHint(tr("Plays this now"))
            if under {
                if carried == nil {
                    small(tr("Move {name}", ["name": title]), "arrow.up.arrow.down", .move(entry)) { carried = entry; spot = .carry }
                    small(tr("Remove {name}", ["name": title]), "xmark", .remove(entry)) { remove(entry) }
                } else {
                    // Only a picture: as a button it would take the remote away from the song that is carried.
                    Image(systemName: "checkmark").font(.system(size: 26, weight: .semibold)).frame(width: 60, height: 60).accessibilityHidden(true)
                }
            } else if let ticks = card?.durationTicks {
                Text(Format.clock(Double(ticks) / 10_000_000)).look(.facts, digits: true).foregroundStyle(Theme.muted)
            }
        }
        .padding(.horizontal, 20)
        .foregroundStyle(under ? Theme.onFocused : Theme.text)
        .background(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).fill(under ? Theme.focused : .clear))
        .scaleEffect(carried == entry ? 1.03 : 1)
    }

    private func small(_ name: String, _ symbol: String, _ place: Spot, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Label(name, systemImage: symbol) }.buttonStyle(QueueIconStyle()).focused($spot, equals: place)
    }

    private func carry(_ entry: String, _ move: MoveCommandDirection) {
        let rows = music.upNext
        guard let index = rows.firstIndex(of: entry) else { return putDown() }
        let to = move == .up ? index - 1 : move == .down ? index + 1 : index
        guard to != index, rows.indices.contains(to), let place = music.order.firstIndex(of: rows[to]) else { return }
        music.move(entry, to: place)
    }

    private func putDown() {
        let entry = carried
        carried = nil
        Task { @MainActor in try? await Task.sleep(for: .milliseconds(60)); spot = entry.map(Spot.song) }
    }

    private func remove(_ entry: String) {
        music.remove(entry)
    }

    private func undo(_ removed: RemovedTracks) -> some View {
        HStack(spacing: 20) {
            Text(removed.words).look(.body).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            Button(tr("Undo")) {
                music.putBack()
                Task { @MainActor in try? await Task.sleep(for: .milliseconds(120)); spot = .song(removed.entry) }
            }.secondaryAction().focused($spot, equals: .undo).disabled(carried != nil)
        }
        .padding(.horizontal, 20).padding(.vertical, 4)
        .onAppear {
            AccessibilityNotification.Announcement(removed.words).post()
            // The removed row's focus first falls on a neighbor; Undo takes it once it stands.
            Task { @MainActor in try? await Task.sleep(for: .milliseconds(80)); spot = .undo }
        }
    }
}

private struct QueueIconStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { QueueIconBody(configuration: configuration) }
}
private struct QueueIconBody: View {
    let configuration: ButtonStyleConfiguration
    @Environment(\.isFocused) private var focused
    var body: some View {
        // It stands on the song's own white row, so the remote turns it dark.
        configuration.label.labelStyle(.iconOnly).font(.system(size: 26, weight: .semibold)).frame(width: 60, height: 60)
            .foregroundStyle(focused ? Theme.focused : Theme.onFocused)
            .background(Circle().fill(Theme.onFocused.opacity(focused ? 1 : 0.12)))
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
    }
}
#endif
