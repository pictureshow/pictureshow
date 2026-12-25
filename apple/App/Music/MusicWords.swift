// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// The words of the song that plays (MUS-16).
struct MusicWords: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var music: MusicHost
    let song: String
    /// The remote came to the words, or left them.
    var focused: (Bool) -> Void = { _ in }
    @FocusState private var line: Int?
    @State private var lyrics: MusicLyrics?
    @State private var read = false
    @State private var failed = false
    @State private var attempt = 0
    /// A finger on the words stops them following the song until it has rested.
    @State private var following = true
    @State private var touching = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        content.frame(maxWidth: .infinity, maxHeight: .infinity)
            .onChange(of: line) { _, now in focused(now != nil) }
            .onDisappear { focused(false) }
            .task(id: "\(song) \(attempt)") {
                lyrics = nil; read = false; failed = false
                following = true; touching = false
                guard let account = app.account, let client = app.client else { return }
                do {
                    let result = try await client.lyrics(account: account, song: song)
                    if !Task.isCancelled { lyrics = result; read = true }
                } catch {
                    // The server says 404 for a song that has none.
                    if !Task.isCancelled { failed = error as? ClientError != .server(404); read = true }
                }
            }
    }

    @ViewBuilder private var content: some View {
        if let lyrics { lyricLines(lyrics) } else if failed {
            MessageView(symbol: "quote.bubble", title: tr("Couldn't load the lyrics."), actionTitle: tr("Try again")) { attempt += 1 }
        } else if read {
            Text(tr("No lyrics for this song.")).look(.button).foregroundStyle(Theme.muted)
        } else { ProgressView() }
    }

    private func lyricLines(_ lyrics: MusicLyrics) -> some View {
        let current = lyrics.line(at: Int64(music.positionSeconds * 1000))
        return ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    ForEach(lyrics.lines.indices, id: \.self) { index in
                        let line = lyrics.lines[index]
                        let label = Text(line.text.isEmpty && lyrics.synced ? "♪" : line.text).look(.pageName).multilineTextAlignment(.leading)
                        Group {
                            if let time = line.startMs, !line.text.isEmpty {
                                Button { music.seek(to: Double(time) / 1000) } label: { label }
                                    .buttonStyle(MusicRowStyle())
                                    .accessibilityHint(tr("Go to this line"))
                                    .accessibilityAddTraits(index == current ? .isSelected : [])
                            } else {
                                #if os(tvOS)
                                // The remote scrolls by moving from line to line.
                                label.focusable(!lyrics.synced && !line.text.isEmpty)
                                #else
                                label
                                #endif
                            }
                        }
                        .focused($line, equals: index)
                        .opacity(!lyrics.synced || index == current ? 1 : 0.65).id(index)
                    }
                }
            }
            #if os(iOS)
            .onScrollPhaseChange { _, phase in
                if phase == .interacting { following = false; touching = true } else if phase == .idle { touching = false }
            }
            .task(id: touching) {
                guard !touching, !following else { return }
                try? await Task.sleep(for: .seconds(4))
                if !Task.isCancelled { following = true }
            }
            #endif
            .onChange(of: following ? current : -1, initial: true) {
                guard following, current >= 0 else { return }
                withAnimation(reduceMotion ? nil : LookSettings.motion(.easeOut(duration: 0.25))) { reader.scrollTo(current, anchor: .center) }
            }
        }
    }
}
