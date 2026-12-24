// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI
#if os(tvOS)
import AVKit

/// PLAY-67: the season's episodes, or the titles of the list being played, as a tab under the system player's controls.
struct TVPlayerStrip: View {
    @ObservedObject var controller: PlaybackController
    /// Puts the controls away.
    let close: () -> Void
    @FocusState private var focused: Int?
    static let height: CGFloat = 330

    var body: some View {
        let shown = controller.stripTitles
        ScrollViewReader { scroll in
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 40) {
                    ForEach(Array(shown.titles.enumerated()), id: \.offset) { place, item in
                        VStack(alignment: .leading, spacing: 14) {
                            Button { controller.pick(place); close() } label: { StripPicture(item: item, width: 320) }
                                .buttonStyle(.card)
                                .focused($focused, equals: place)
                                .accessibilityLabel([StripPicture.title(item), place == shown.now ? "Playing now" : nil].compactMap { $0 }.joined(separator: ", "))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(StripPicture.title(item)).font(.caption.weight(.semibold)).lineLimit(1)
                                Text(place == shown.now ? "Playing now" : StripPicture.detail(item)).font(.caption2)
                                    .foregroundStyle(place == shown.now ? Theme.accent : Theme.muted).lineLimit(1)
                            }
                            .frame(width: 320, alignment: .leading).accessibilityHidden(true)
                        }
                        .id(place)
                    }
                }
                .padding(.horizontal, 80).padding(.vertical, 24)
            }
            .defaultFocus($focused, shown.now)
            .task(id: "\(shown.now ?? -1) \(shown.titles.count)") {
                // Once the row has its cards laid out.
                try? await Task.sleep(for: .milliseconds(80))
                if !Task.isCancelled, let now = shown.now { scroll.scrollTo(now, anchor: .center) }
            }
        }
        .frame(height: Self.height)
        .environmentObject(controller.app)
        .preferredColorScheme(.dark)
        .task(id: "\(controller.item.id) \(controller.transportVisible)") { await controller.readStrip() }
    }
}
#endif

/// One title to pick: its picture with the watched mark and the place.
struct StripPicture: View {
    let item: MediaItem
    let width: CGFloat
    static func title(_ item: MediaItem) -> String { item.displayEpisodeTitle }
    static func detail(_ item: MediaItem) -> String {
        [Format.episode(item).nilIfBlank, Format.remaining(item) ?? Format.runtime(item.runTimeTicks)].compactMap { $0 }.joined(separator: " · ")
    }
    var body: some View {
        ResumeCardImage(item: item, width: width)
            .frame(width: width, height: width * 9 / 16)
            .overlay(alignment: .topTrailing) { WatchBadge(item: item).padding(width > 200 ? 8 : 4) }
            .overlay(alignment: .bottom) { if let progress = item.cardProgress() { ProgressStrip(value: progress).padding(width > 200 ? 10 : 5) } }
    }
}
