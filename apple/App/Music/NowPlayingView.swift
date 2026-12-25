// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// The mini player under every tab (MUS-03): what's playing, Play/Pause and Next, and a way into Now playing.
struct MiniPlayer: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var music: MusicHost

    /// On tvOS a card's caption sits under its focused frame (8 pt gap, then title and subtitle lines, about 67 pt),
    /// and focus scrolls only the frame into view. Pages keep this much more room above the bar so a focused bottom
    /// row's caption shows instead of sliding under it.
    static let captionClearance: CGFloat = platformValue(tv: 90, touch: 0)

    var body: some View {
        if let card = music.currentCard {
            HStack(spacing: platformValue(tv: 24, touch: 12)) {
                Button { music.showingNowPlaying = true } label: {
                    HStack(spacing: platformValue(tv: 24, touch: 12)) {
                        MusicArtwork(url: card.art, seed: card.albumID ?? card.id).frame(width: platformValue(tv: 72, touch: 44))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(card.title).look(.cardTitle).lineLimit(1)
                            if let artist = card.artist ?? card.albumArtist { Text(artist).look(.small).foregroundStyle(.secondary).lineLimit(1) }
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(MusicRowStyle())
                .accessibilityLabel(tr("Now playing: {title}", ["title": card.title]))
                .accessibilityHint(tr("Opens Now playing"))
                .accessibilityIdentifier("music:mini")
                Button { music.toggle() } label: {
                    MusicToggleLabel(music: music).labelStyle(.iconOnly).font(.system(size: platformValue(tv: 34, touch: 20), weight: .semibold)).frame(width: platformValue(tv: 60, touch: 44), height: platformValue(tv: 60, touch: 44)).contentShape(Rectangle())
                }
                .buttonStyle(MusicRowStyle())
                .accessibilityIdentifier("music:mini-toggle")
                Button { music.next() } label: { Image(systemName: "forward.end.fill").font(.system(size: platformValue(tv: 34, touch: 20), weight: .semibold)).frame(width: platformValue(tv: 60, touch: 44), height: platformValue(tv: 60, touch: 44)).contentShape(Rectangle()) }
                    .buttonStyle(MusicRowStyle())
                    .disabled(!music.hasNext)
                    .accessibilityLabel(tr("Next"))
            }
            .padding(.horizontal, platformValue(tv: Theme.gutter, touch: 12))
            .padding(.vertical, platformValue(tv: 12, touch: 6))
            #if os(tvOS)
            .background(.regularMaterial)
            .focusSection()
            #else
            .background(.bar)
            #endif
        }
    }
}

#if os(tvOS)
/// The strip under Apple TV's other pages while music sounds. Home has the song's card, the music pages their own button,
/// and Libraries and photos need the room (`WithoutBar`). Down from a page's last row reaches it.
struct MusicBar: View {
    @ObservedObject var music: MusicHost

    var body: some View {
        if music.sounding, let card = music.currentCard {
            HStack(spacing: 12) {
                Button { music.showingNowPlaying = true } label: {
                    HStack(spacing: 20) {
                        MusicArtwork(url: card.art, seed: card.albumID ?? card.id).frame(width: 60)
                        Image(systemName: "waveform").look(.small)
                        Text(card.title).look(.cardTitle).lineLimit(1).layoutPriority(1)
                        if let artist = card.artist ?? card.albumArtist { Text(artist).look(.small).foregroundStyle(.secondary).lineLimit(1) }
                        Spacer(minLength: 0)
                    }
                    .frame(height: 76).contentShape(Rectangle())
                }
                .buttonStyle(MusicRowStyle())
                .accessibilityLabel(tr("Now playing: {title}", ["title": card.title])).accessibilityHint(tr("Opens Now playing")).accessibilityIdentifier("music:mini")
                button(tr("Pause"), "pause.fill") { music.toggle() }.accessibilityIdentifier("music:mini-toggle")
                button(tr("Next"), "forward.end.fill") { music.next() }.disabled(!music.hasNext)
            }
            .padding(.horizontal, Theme.gutter - 20).padding(.top, 10).padding(.bottom, 26)
            .background(Theme.surface)
            .focusSection()
            // It stands on the screen's edge, within the margin the pages keep free.
            .padding(.bottom, -60)
        }
    }

    private func button(_ name: String, _ symbol: String, _ does: @escaping () -> Void) -> some View {
        Button(action: does) { Image(systemName: symbol).font(.system(size: 30, weight: .semibold)).frame(width: 44, height: 76) }
            .buttonStyle(MusicRowStyle()).accessibilityLabel(name)
    }
}
#endif

/// The music sheets and notices over the whole app: Now playing, Replace queue, a failed save and short messages.
struct MusicChrome: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var music: MusicHost

    func body(content: Content) -> some View {
        content
            #if os(tvOS)
            .fullScreenCover(isPresented: $music.showingNowPlaying) { NowPlayingView(music: music).environmentObject(app) }
            #else
            .fullScreenCover(isPresented: $music.showingNowPlaying) { NowPlayingView(music: music).environmentObject(app) }
            #endif
            .confirmationDialog(tr("Replace the queue?"), isPresented: Binding(get: { music.prompt != nil }, set: { if !$0 { music.dismissPrompt() } }), titleVisibility: .visible) {
                Button(tr("Replace queue")) { music.confirm() }
                Button(tr("Keep queue"), role: .cancel) { music.dismissPrompt() }
            } message: {
                if let name = music.prompt?.play.contextName {
                    // For translators: {name} is what is about to play: an album, a playlist, "Shuffle all".
                    Text(tr("Playing {name} clears your current queue.", ["name": name]))
                } else {
                    Text(tr("Playing this clears your current queue."))
                }
            }
            .alert(tr("Queue not saved"), isPresented: Binding(get: { music.canRetrySave && music.message != nil }, set: { if !$0 { music.message = nil } })) {
                Button(tr("Try again")) { music.message = nil; music.retrySave() }
                Button(tr("Not now"), role: .cancel) { music.message = nil }
            } message: { Text(music.message ?? tr("Couldn't save the queue on this device.")) }
            .overlay(alignment: .top) {
                if let message = music.message, !music.canRetrySave {
                    Text(message)
                        .look(.body, .semibold)
                        .padding(.horizontal, 18).padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(Theme.raised).shadow(radius: 8))
                        .padding(.horizontal, Theme.gutter).padding(.top, platformValue(tv: 40, touch: 8))
                        .transition(.move(edge: .top).combined(with: .opacity))
                        .accessibilityIdentifier("music:message")
                        .task(id: message) {
                            // Long enough to read two lines.
                            try? await Task.sleep(for: .seconds(max(4, Double(message.count) / 9)))
                            if music.message == message { withAnimation(LookSettings.motion(.default)) { music.message = nil } }
                        }
                        .onAppear { UIAccessibility.post(notification: .announcement, argument: message) }
                }
            }
            .animation(LookSettings.motion(.easeOut(duration: 0.2)), value: music.message)
    }
}
