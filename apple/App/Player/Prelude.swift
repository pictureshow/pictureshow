// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import PictureshowCore
import SwiftUI

/// PLAY-36: what the server has to show before a film. It plays beside the film, which is open and waits behind it, and the
/// server hears nothing of it: a trailer is never watched and never the place to resume. One that fails is passed over; one
/// that hasn't begun in time, or stands still, gives way to the film.
@MainActor final class Prelude: ObservableObject {
    typealias Opened = (stream: PlayDecision, item: AVPlayerItem)
    let player = AVPlayer()
    let titles: [MediaItem]
    @Published private(set) var shown = 0
    @Published private(set) var paused = false
    @Published private(set) var moving = false
    private let toBegin: Double
    private let open: (MediaItem) async throws -> Opened
    private let ended: (PlayDecision) -> Void
    private let over: () -> Void
    /// What the server answered for each; an empty one can't be played.
    private var answers: [Int: Opened?] = [:]
    private var asked = Set<Int>()
    private var work: Task<Void, Never>?
    private var done = false

    init(_ titles: [MediaItem], toBegin: Double = 4, open: @escaping (MediaItem) async throws -> Opened,
         ended: @escaping (PlayDecision) -> Void, over: @escaping () -> Void) {
        self.titles = titles; self.toBegin = toBegin; self.open = open; self.ended = ended; self.over = over
        player.allowsExternalPlayback = false
    }

    /// The first is made ready while the film still opens.
    func prepare() { ask(0) }

    private func ask(_ place: Int) {
        guard !done, titles.indices.contains(place), asked.insert(place).inserted else { return }
        Task {
            let answer = try? await open(titles[place])
            // Too late: the server needn't go on with it.
            if done { if let answer { ended(answer.stream) }; return }
            answers[place] = .some(answer)
            if work == nil, let answer { player.replaceCurrentItem(with: answer.item) }
        }
    }

    func start() {
        guard work == nil, !done else { return }
        work = Task { [weak self] in
            for place in self?.titles.indices ?? 0..<0 {
                guard let self, !Task.isCancelled else { return }
                self.shown = place
                let goesOn = await self.show(place)
                if case let answer?? = self.answers.removeValue(forKey: place) { self.ended(answer.stream) }
                if !goesOn { break }
            }
            if !Task.isCancelled { self?.skip() }
        }
    }

    /// False when the film shouldn't wait any longer.
    private func show(_ place: Int) async -> Bool {
        moving = false
        ask(place)
        var last = 0.0, moved = Date(), plays = false
        while !Task.isCancelled, !done {
            if let answer = answers[place] {
                guard let item = answer?.item, item.status != .failed, item.error == nil else { return true }
                if !plays {
                    plays = true
                    if player.currentItem !== item { player.replaceCurrentItem(with: item) }
                    if !paused { player.play() }
                }
                let now = item.currentTime().seconds, length = item.duration.seconds
                if length.isFinite, length > 0, now >= length - 0.3 { return true }
                if now > last + 0.01 { last = now; moved = Date(); if !moving { moving = true } }
            }
            if paused { moved = Date() }
            if Date().timeIntervalSince(moved) > (moving ? 8 : toBegin) { return false }
            try? await Task.sleep(for: .milliseconds(200))
        }
        return false
    }

    func toggle() { paused ? play() : pause() }
    func play() { paused = false; player.play() }
    func pause() { paused = true; player.pause() }

    /// To the film.
    func skip() { if stop() { over() } }

    @discardableResult func stop() -> Bool {
        guard !done else { return false }
        done = true
        work?.cancel()
        player.pause(); player.replaceCurrentItem(with: nil)
        for case let answer? in answers.values { ended(answer.stream) }
        answers = [:]
        return true
    }
}

struct PreludeView: View {
    @ObservedObject var prelude: Prelude
    let close: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        ZStack {
            Color.black
            VideoSurface(player: prelude.player).accessibilityHidden(true)
            if !prelude.moving, !prelude.paused { ProgressView().controlSize(.large).tint(.white) }
            VStack {
                #if os(iOS)
                HStack {
                    Button(action: close) { Image(systemName: "xmark").font(.system(size: 18, weight: .semibold)).frame(width: 48, height: 48).background(.black.opacity(0.5), in: Circle()) }
                        .accessibilityLabel(tr("Close player"))
                    Spacer()
                    Button(action: prelude.toggle) { Image(systemName: prelude.paused ? "play.fill" : "pause.fill").font(.system(size: 18, weight: .semibold)).frame(width: 48, height: 48).background(.black.opacity(0.5), in: Circle()) }
                        .accessibilityLabel(prelude.paused ? tr("Play") : tr("Pause"))
                }
                .foregroundStyle(.white)
                #endif
                Spacer()
                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(prelude.titles[prelude.shown].name).look(.button).lineLimit(2)
                        if prelude.titles.count > 1 {
                            // For translators: which of the trailers before a film is playing.
                            Text(tr("Trailer {n} of {total}", ["n": counted(prelude.shown + 1), "total": counted(prelude.titles.count)])).look(.facts).monospacedDigit()
                        }
                    }
                    .foregroundStyle(.white).shadow(color: .black.opacity(0.7), radius: 6)
                    Spacer(minLength: 24)
                    // For translators: leaves the trailers before a film.
                    Button { prelude.skip() } label: { Label(tr("Skip to the film"), systemImage: "forward.end.fill") }
                        .primaryAction().focused($focused)
                }
            }
            .padding(.horizontal, platformValue(tv: 80, touch: 24)).padding(.vertical, platformValue(tv: 60, touch: 24))
            .safeAreaPadding(platformValue(tv: EdgeInsets(), touch: Self.edges))
        }
        .ignoresSafeArea()
        .onAppear { prelude.start(); focused = true }
        #if os(tvOS)
        .onExitCommand(perform: close)
        .onPlayPauseCommand(perform: prelude.toggle)
        #else
        .accessibilityAction(.escape, close)
        #endif
    }

    /// The whole view goes under the notch; what is pressed doesn't.
    private static var edges: EdgeInsets {
        let room = (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.keyWindow?.safeAreaInsets ?? .zero
        return EdgeInsets(top: room.top, leading: room.left, bottom: room.bottom, trailing: room.right)
    }
}
