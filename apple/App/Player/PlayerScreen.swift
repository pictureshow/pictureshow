// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVKit
import SwiftUI
import PictureshowCore

/// Full-screen player. Owns the playback controller for the length of the viewing.
struct PlayerScreen: View {
    @EnvironmentObject private var app: AppModel
    let request: PlayerRequest
    @StateObject private var holder = ControllerHolder()

    var body: some View {
        Group {
            if let controller = holder.controller {
                PlayerStage(controller: controller).overlay { SleepCurtain(controller: controller) }
            } else {
                Color.black
            }
        }
        .ignoresSafeArea()
        .background(Color.black)
        .preferredColorScheme(.dark)
        .onAppear {
            if holder.controller == nil {
                let controller = PlaybackController(app: app, request: request)
                holder.controller = controller
                Task { await controller.start() }
            }
        }
        .onDisappear { holder.controller?.close() }
        #if os(iOS)
        .persistentSystemOverlays(.hidden)
        .statusBarHidden()
        #endif
    }
}

/// The film, or what the server shows before it (PLAY-36).
private struct PlayerStage: View {
    @ObservedObject var controller: PlaybackController
    var body: some View {
        #if os(tvOS)
        // The system's player would keep the focus from behind.
        if let prelude = controller.prelude { PreludeView(prelude: prelude) { controller.close() } }
        else { PlayerContent(controller: controller, zoom: controller.pictureZoom) }
        #else
        PlayerContent(controller: controller, zoom: controller.pictureZoom)
            .accessibilityHidden(controller.prelude != nil)
            .overlay { if let prelude = controller.prelude { PreludeView(prelude: prelude) { controller.close() } } }
        #endif
    }
}

@MainActor final class ControllerHolder: ObservableObject {
    @Published var controller: PlaybackController?
}

/// The room the system's controls take at the bottom of an Apple TV: the title, the time and the two tabs under it.
let tvControlsHeight: CGFloat = 290

/// Drawn on every platform over the video: what it waits for, a subtitle that did not arrive, an error; and off Apple TV the subtitles.
struct PlayerOverlays: View {
    @ObservedObject var controller: PlaybackController
    @ObservedObject var zoom: PictureZoomModel
    var controlsVisible: Bool
    /// The room the controls take at the bottom while they are up.
    var controlsHeight: CGFloat = platformValue(tv: tvControlsHeight, touch: 176)
    /// False while the picture is in the picture-in-picture window, which always shows the whole frame.
    var zoomShown = true
    /// Where the caption on screen is, in global coordinates (so the controls can keep the notice off it).
    var captionFrame: ((CGRect) -> Void)? = nil

    var body: some View {
        ZStack {
            #if os(iOS)
            PlayerCaptions(controller: controller, zoom: zoom, controlsVisible: controlsVisible, controlsHeight: controlsHeight,
                           zoomShown: zoomShown, captionFrame: captionFrame)
            #endif
            if controller.coversOpening {
                PlayerOpening(item: controller.item, waitsFor: controller.coversOpening ? controller.waitMessage : nil, retry: controller.retry, close: { controller.close() })
                    .transition(.opacity)
            } else if controller.isBuffering, controller.error == nil {
                VStack(spacing: platformValue(tv: 18, touch: 32)) {
                    // The system's player on Apple TV has a spinner of its own, in the middle. A message goes under it.
                    if !isTelevision || controller.waitMessage == nil { ProgressView().controlSize(.large).tint(.white) }
                    if let line = controller.waitMessage {
                        Text(line).look(.body).foregroundStyle(.white).multilineTextAlignment(.center)
                            .padding(.horizontal, 18).padding(.vertical, 10)
                            .background(.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 14, style: .continuous)) // on a bright picture
                            .frame(maxWidth: platformValue(tv: 800, touch: 300)) // clear of the notice, sideways
                            .padding(.top, platformValue(tv: 220, touch: 0))
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .allowsHitTesting(false)
                .onChange(of: controller.waitMessage, initial: true) { _, line in if let line { AccessibilityNotification.Announcement(line).post() } }
            }
            if let line = controller.listLine ?? (controller.loweredShows ? controller.lowered : nil), controller.error == nil {
                Text(line).look(.body).multilineTextAlignment(.center).foregroundStyle(.white)
                    .padding(.horizontal, 18).padding(.vertical, 10)
                    .background(.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .frame(maxWidth: platformValue(tv: 1000, touch: 340))
                    .frame(maxHeight: .infinity, alignment: .top).padding(.top, platformValue(tv: 60, touch: 72))
                    .allowsHitTesting(false).transition(.opacity)
                    .onAppear { AccessibilityNotification.Announcement(line).post() }
            }
            if let line = controller.subtitleLine, controller.error == nil {
                Text(line).look(.body).multilineTextAlignment(.center).foregroundStyle(.white)
                    .padding(.horizontal, 18).padding(.vertical, 10)
                    .background(.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .frame(maxWidth: platformValue(tv: 900, touch: 340))
                    // Where the subtitles would have been.
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .padding(.bottom, controlsVisible ? controlsHeight : platformValue(tv: 80, touch: 36))
                    .allowsHitTesting(false)
                    .transition(.opacity)
                    .onAppear { AccessibilityNotification.Announcement(line).post() }
            }
            if let error = controller.errorText {
                PlayerError(title: controller.viewingBegan ? nil : controller.isLive ? tr("This channel didn't play") : tr("This video didn't play"), message: error, retry: controller.retry, close: { controller.close(reason: .ERROR_BACK) })
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    #if os(tvOS)
                    // The system's controls stay up under it, and hiding them takes the remote from these buttons.
                    .background(.black)
                    #endif
            }
        }
    }
}

/// The subtitles. On Apple TV they lie between the picture and the system's controls, whose panels then cover them.
struct PlayerCaptions: View {
    @ObservedObject var controller: PlaybackController
    @ObservedObject var zoom: PictureZoomModel
    var controlsVisible: Bool
    var controlsHeight: CGFloat
    var zoomShown = true
    var captionFrame: ((CGRect) -> Void)? = nil

    var body: some View {
        ZStack {
            if let cue = controller.cue, controller.error == nil, !controller.reconnecting {
                GeometryReader { geometry in
                    let rect = subtitleRect(geometry)
                    let bottom: CGFloat = controlsVisible ? controlsHeight : platformValue(tv: 80, touch: 36)
                    VStack {
                        if controller.subtitleStyle.position != "Top" { Spacer() }
                        SubtitleText(style: controller.subtitleStyle, text: cue, scale: controller.subtitleScale, background: controller.subtitleBackground)
                            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { captionFrame?($0) }
                            // PLAY-63: zoomed, the same distance from the bottom of the screen when the band reaches it,
                            // otherwise just inside the band's lower edge.
                            .padding(.top, controller.subtitleStyle.position == "Top" ? 32 : 0)
                            // Not shown: stored subtitle position keys.
                            .padding(.bottom, ["Middle", "Top"].contains(controller.subtitleStyle.position) ? 0 : max(bottom - (geometry.size.height - rect.maxY), 12))
                            .padding(.horizontal, rect.width < geometry.size.width ? 16 : 40)
                        // Not shown: stored subtitle position keys.
                        if ["Middle", "Top"].contains(controller.subtitleStyle.position) { Spacer() }
                    }
                    .frame(width: rect.width, height: rect.height)
                    .position(x: rect.midX, y: rect.midY)
                }
                .allowsHitTesting(false)
                .animation(LookSettings.motion(.easeOut(duration: 0.2)), value: controlsVisible)
                .animation(LookSettings.motion(.easeInOut(duration: pictureZoomSeconds)), value: zoom.zoomed && zoomShown)
            }
        }
    }

    /// Where subtitles may sit, in this view's space: the whole view, or (PLAY-63, zoomed) the part of it the band
    /// covers. The video fills the screen edge to edge, so the band is found in screen space and then brought into this
    /// view's safe area.
    private func subtitleRect(_ geometry: GeometryProxy) -> CGRect {
        let local = CGRect(origin: .zero, size: geometry.size)
        guard zoomShown, zoom.zoomed else { return local }
        let insets = geometry.safeAreaInsets
        let screen = CGSize(width: geometry.size.width + insets.leading + insets.trailing, height: geometry.size.height + insets.top + insets.bottom)
        guard let area = pictureZoomSubtitleArea(container: screen, videoSize: controller.videoSize, band: zoom.band) else { return local }
        let inside = area.offsetBy(dx: -insets.leading, dy: -insets.top).intersection(local)
        return inside.isNull || inside.height < 40 ? local : inside
    }
}

/// PLAY-11 on Apple TV: the current timing while Earlier/Reset/Later are on screen.
struct SubtitleTimingStatus: View {
    let delayMs: Int
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(SubtitleTiming.label(delayMs)).look(.button, digits: true)
            Text(SubtitleTiming.help).look(.body).foregroundStyle(.white.opacity(0.8))
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 28).padding(.vertical, 18)
        .background(RoundedRectangle(cornerRadius: 18).fill(.black.opacity(0.7)))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("player:subtitle-timing")
    }
}

struct SubtitleText: View {
    var style = PlaybackSubtitleStyle()
    private var ink: Color {
        guard let c = style.argb else { return .white }
        return Color(red: c[1], green: c[2], blue: c[3])
    }
    private var outline: Color { style.edge == "Outline" ? .black : .clear }
    let text: String
    let scale: Double
    let background: SubtitleBackground
    var body: some View {
        Text(text)
            .font(.system(size: platformValue(tv: 46, touch: 20) * scale, weight: .semibold))
            .multilineTextAlignment(.center)
            .foregroundStyle(ink)
            .shadow(color: outline, radius: 0, x: 1, y: 0)
            .shadow(color: outline, radius: 0, x: -1, y: 0)
            .shadow(color: outline, radius: 0, x: 0, y: 1)
            .shadow(color: outline, radius: 0, x: 0, y: -1)
            .shadow(color: .black.opacity(style.edge == "None" || (style.edge == "System" && background == .none) ? 0 : 0.9), radius: 3, x: 0, y: 1)
            .padding(.horizontal, background == .box ? 12 : 0).padding(.vertical, background == .box ? 4 : 0)
            .background(RoundedRectangle(cornerRadius: 6).fill(.black.opacity(background == .box ? 0.75 : 0)))
            .accessibilityLabel(tr("Subtitle: {text}", ["text": text]))
    }
}

/// The wait for a title's first picture: its art, dimmed, its name and a thin amber line that keeps moving.
struct PlayerOpening: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    /// Said once the wait is longer than usual, with the ways out.
    var waitsFor: String?
    private var slow: Bool { waitsFor != nil }
    let retry: () -> Void
    let close: () -> Void
    @State private var moving = false
    @FocusState private var ready: Bool

    var body: some View {
        ZStack {
            Color.black
            ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280)) }, placeholderSymbol: "")
            Theme.background.opacity(0.72)
            VStack(spacing: platformValue(tv: 72, touch: 32)) {
                VStack(spacing: platformValue(tv: 24, touch: 14)) {
                    TitleLogo(item: item, fallback: item.seriesName ?? item.name ?? "", fit: DesignTokens.logo).multilineTextAlignment(.center)
                    // The logo is the show's, so this says which episode is coming.
                    if item.type == "Episode", let episode = [Format.episode(item).nilIfBlank, item.displayEpisodeTitle].compactMap({ $0 }).joined(separator: " · ").nilIfBlank {
                        Text(episode).look(.body, .semibold).foregroundStyle(Theme.text).lineLimit(2).multilineTextAlignment(.center)
                            .frame(maxWidth: platformValue(tv: 1100, touch: 420))
                    }
                }
                VStack(spacing: platformValue(tv: 24, touch: 16)) {
                    line.opacity(moving ? 1 : 0)
                    if let waitsFor {
                        // The place of two lines, so the buttons don't move when the sentence changes.
                        Text(waitsFor).look(.body).foregroundStyle(Theme.text).multilineTextAlignment(.center)
                            .lineLimit(2, reservesSpace: true).minimumScaleFactor(0.7).frame(maxWidth: platformValue(tv: 1100, touch: 420))
                        HStack(spacing: platformValue(tv: 24, touch: 12)) {
                            Button(action: retry) { Label(tr("Try again"), systemImage: "arrow.clockwise") }.primaryAction().focused($ready)
                            Button(tr("Go back"), action: close).secondaryAction()
                        }
                        .padding(.top, platformValue(tv: 16, touch: 8))
                        .onChange(of: waitsFor, initial: true) { _, words in AccessibilityNotification.Announcement(words).post() }
                    }
                }
            }
            .padding(.horizontal, Theme.gutter)
            #if os(tvOS)
            .focusSection()
            .task(id: slow) {
                guard slow else { return }
                ready = true
                // The player gives the remote up a moment after the buttons appear.
                try? await Task.sleep(for: .milliseconds(400))
                if !Task.isCancelled { ready = true }
            }
            #endif
        }
        .ignoresSafeArea()
        .environment(\.colorScheme, .dark)
        .allowsHitTesting(slow)
        .task(id: item.id) {
            moving = false
            // A title that starts at once shows no line.
            try? await Task.sleep(for: .milliseconds(400))
            if !Task.isCancelled { withAnimation(.easeOut(duration: DesignTokens.loadingFade)) { moving = true } }
        }
        .accessibilityElement(children: .contain)
    }

    private var line: some View {
        let width = platformValue(tv: 320.0, touch: 160.0), part = width * 0.35
        return TimelineView(.animation) { time in
            let turn = time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: DesignTokens.loadingSweep) / DesignTokens.loadingSweep
            Capsule().fill(DesignTokens.playerRest)
                .overlay(alignment: .leading) { Capsule().fill(DesignTokens.playerPlayed).frame(width: part).offset(x: -part + (width + part) * turn) }
                .clipShape(Capsule())
        }
        .frame(width: width, height: DesignTokens.progressHeight)
        .accessibilityLabel(tr("Loading"))
    }
}

struct PlayerError: View {
    /// None for a film that was playing: the message says what happened.
    var title: String?
    let message: String
    let retry: () -> Void
    let close: () -> Void
    @FocusState private var ready: Bool
    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: "exclamationmark.triangle").font(.system(size: 44)).foregroundStyle(.white)
            if let title { Text(title).look(.pageName).foregroundStyle(.white) }
            Text(message).look(title == nil ? .button : .body).foregroundStyle(.white.opacity(title == nil ? 1 : 0.8))
                .multilineTextAlignment(.center).frame(maxWidth: 640)
            HStack(spacing: 16) {
                Button(tr("Try again"), action: retry).primaryAction().focused($ready)
                Button(tr("Close"), action: close).secondaryAction()
            }
            .fixedSize()
        }
        #if os(tvOS)
        .focusSection()
        .defaultFocus($ready, true)
        .task {
            ready = true
            // The player gives the remote up a moment after the message appears.
            try? await Task.sleep(for: .milliseconds(400))
            if !Task.isCancelled { ready = true }
        }
        #endif
        .padding(40)
        .background(RoundedRectangle(cornerRadius: 24).fill(.black.opacity(0.75)))
    }
}

/// Explains why the server is converting this video and what would let it play directly.
struct ConversionNoticeCard: View {
    let notice: ConversionNotice
    let dismiss: () -> Void
    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: "arrow.triangle.2.circlepath").look(.rowHeading).foregroundStyle(Theme.amber)
            VStack(alignment: .leading, spacing: 4) {
                Text(notice.title).look(.cardTitle)
                Text(notice.reason).look(.small)
                if !notice.fix.isEmpty { Text(notice.fix).look(.small).foregroundStyle(.white.opacity(0.75)) }
            }
            .foregroundStyle(.white)
            Spacer(minLength: 0)
            Button(action: dismiss) {
                Image(systemName: "xmark").look(.small, .bold)
                    #if !os(tvOS)
                    .frame(width: 44, height: 44).contentShape(Rectangle())
                    #endif
            }
                #if os(tvOS)
                .buttonStyle(.bordered)
                #else
                .buttonStyle(.plain).foregroundStyle(.white.opacity(0.8)).padding(-10)
                #endif
                .accessibilityLabel(tr("Dismiss"))
        }
        .padding(16)
        .frame(maxWidth: platformValue(tv: 760, touch: 440), alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(.ultraThinMaterial).environment(\.colorScheme, .dark))
        .accessibilityElement(children: .contain)
    }
}

/// "Up next" card with the countdown.
extension SegmentType {
    /// What the button over a marked part says.
    var skip: String {
        switch self {
        case .intro: tr("Skip intro")
        case .outro: tr("Skip credits")
        case .recap: tr("Skip recap")
        case .preview: tr("Skip preview")
        case .commercial: tr("Skip commercial")
        case .unknown: tr("Skip segment")
        }
    }
}

struct NextEpisodeCard: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var controller: PlaybackController
    let next: MediaItem
    /// Apple TV leaves these out: the system player keeps the remote's focus, so the card's own buttons could never be
    /// reached there. The same choices are the player's contextual actions, shown just below the card.
    var showsButtons = true
    var body: some View {
        HStack(spacing: 16) {
            ArtworkImage(url: app.client?.artworkURL(account: controller.account, item: next, kind: .wide, width: 480), placeholderSymbol: "tv")
                .frame(width: platformValue(tv: 280, touch: 112), height: platformValue(tv: 158, touch: 63))
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 6) {
                if controller.askingStillWatching {
                    // PLAY-30: nothing plays until the viewer answers.
                    Text(tr("Are you still watching?")).look(.button).foregroundStyle(.white)
                    Text(tr("Next: {title}", ["title": next.displayEpisodeTitle])).look(.small).foregroundStyle(.white.opacity(0.75)).lineLimit(2)
                } else {
                    HStack(spacing: platformValue(tv: 12, touch: 6)) {
                        if let share = controller.nextShare {
                            Circle().stroke(.white.opacity(0.25), lineWidth: platformValue(tv: 5, touch: 3))
                                .overlay { Circle().trim(from: 0, to: share).stroke(.white, style: StrokeStyle(lineWidth: platformValue(tv: 5, touch: 3), lineCap: .round)).rotationEffect(.degrees(-90)) }
                                .frame(width: platformValue(tv: 28, touch: 15), height: platformValue(tv: 28, touch: 15))
                                .animation(LookSettings.motion(.linear(duration: 1)), value: share)
                                .accessibilityHidden(true)
                        }
                        Text(countdownText).look(.small, .semibold, digits: true).foregroundStyle(Theme.muted)
                    }
                    Text(next.displayEpisodeTitle).look(.button).foregroundStyle(.white).lineLimit(2)
                    Text(Format.episode(next)).look(.small).foregroundStyle(.white.opacity(0.75))
                    // An importer's id in place of a summary (vid:…, a hash) is left out (core nextCardOverview).
                    if !controller.nextQuiet, let overview = PlaybackExtras.nextCardOverview(next.overview) {
                        Text(overview).look(.small).foregroundStyle(.white.opacity(0.75))
                            .lineLimit(platformValue(tv: 3, touch: 2))
                            .frame(maxWidth: platformValue(tv: 560, touch: 320), alignment: .leading)
                            .accessibilityIdentifier("next-synopsis")
                    }
                }
                if showsButtons { HStack(spacing: 12) {
                    if controller.askingStillWatching {
                        Button { controller.keepWatching() } label: { Label(tr("Keep watching"), systemImage: "play.fill") }
                            .primaryAction()
                            .accessibilityIdentifier("still-watching-keep")
                        Button(tr("Stop")) { controller.close() }
                            .secondaryAction()
                    } else {
                        Button { controller.playNext() } label: { Label(tr("Play now"), systemImage: "play.fill") }
                            .primaryAction()
                        Button(controller.nextQuiet ? tr("Not now") : tr("Hide")) { controller.dismissNextCard() }
                            .secondaryAction()
                    }
                }
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.top, 4) }
            }
        }
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(.ultraThinMaterial).environment(\.colorScheme, .dark))
    }

    private var countdownText: String {
        if let left = controller.nextCountdown, left > 0 {
            return controller.nextIsTitle
                ? tr("Next title in {n}", ["n": left])
                : tr("Next episode in {n}", ["n": left])
        }
        return controller.nextHeading
    }
}

#if os(tvOS)
/// Apple TV: the system player, so Siri Remote scrubbing, the info panel and audio routes behave as viewers expect.
/// Audio and subtitle choices are the server's tracks (not the stream's), so they go in custom transport-bar menus.
struct PlayerContent: View {
    @ObservedObject var controller: PlaybackController
    @ObservedObject var zoom: PictureZoomModel
    @State private var seeking = false
    @State private var syncRevision = 0
    @State private var findingSubtitles = false
    @State private var cornerHeight: CGFloat = 0
    @State private var cardRaised = false
    @AppStorage(LookSettings.clock) private var clock = true

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            SystemPlayer(controller: controller, zoom: zoom, syncRevision: syncRevision,
                         showPreview: { seeking = true }, findSubtitles: { findingSubtitles = true })
                // The remote goes to the message's buttons; the empty player would keep it.
                .disabled(controller.error != nil || controller.openingIsSlow)
            PlayerOverlays(controller: controller, zoom: zoom, controlsVisible: controller.transportVisible)
            if controller.transportVisible && !controller.adjustingSubtitleTiming && controller.error == nil && !controller.coversOpening {
                TimelineView(.periodic(from: .now, by: 30)) { time in
                    VStack(alignment: .trailing, spacing: 6) {
                        if clock { Text(time.date, style: .time).look(.facts, .semibold, digits: true).accessibilityHidden(true) }
                        if let end = controller.endsAt { Text(end) }
                        if let timer = controller.timerCaption { Label(timer, systemImage: "moon") }
                    }
                    .look(.body, digits: true).foregroundStyle(.white)
                    // No box: it showed as a cut-off patch where the picture ends and a black bar begins.
                    .shadow(color: .black.opacity(0.7), radius: 3).shadow(color: .black.opacity(0.5), radius: 12)
                    .padding(.horizontal, 24).padding(.vertical, 16)
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { cornerHeight = $0 }
                .padding(.trailing, 84).padding(.top, 60)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                .allowsHitTesting(false)
            }
            if controller.adjustingSubtitleTiming, controller.subtitleTimingOffer == .adjustable {
                SubtitleTimingStatus(delayMs: controller.subtitleDelayMs)
                    .padding(.top, 60).padding(.leading, 80)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .allowsHitTesting(false)
            }
            VStack(alignment: .trailing, spacing: 20) {
                if let notice = controller.notice, !controller.noticeDismissed, controller.error == nil {
                    ConversionNoticeCard(notice: notice) { controller.noticeDismissed = true }
                        .task { try? await Task.sleep(for: .seconds(12)); controller.noticeDismissed = true }
                }
            }
            .padding(.top, controller.transportVisible ? cornerHeight + 20 : 0)
            .padding(60)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            if let next = controller.nextEpisode, let countdown = controller.nextCountdown, countdown != 0 {
                // Above the contextual action buttons (bottom right), which carry Play now and Hide on TV.
                NextEpisodeCard(controller: controller, next: next, showsButtons: false)
                    // Higher once the time bar has been up: it would cover the title, and lie behind the Info panel after a press down.
                    .padding(.trailing, 80).padding(.bottom, cardRaised ? tvControlsHeight + 100 : 170)
                    .animation(.easeOut(duration: 0.2), value: cardRaised)
                    .onAppear { cardRaised = controller.transportVisible }
                    .onChange(of: controller.transportVisible) { _, shown in if shown { cardRaised = true } }
            }
        }
        .ignoresSafeArea()
        .onReceive(controller.app.syncPlay.$revision) { syncRevision = $0 }
        .onChange(of: seeking || findingSubtitles) { _, open in controller.panelOpen = open }
        .sheet(isPresented: $seeking) {
            TelevisionSeek(controller: controller, initial: controller.position)
        }
        .lookSheet(isPresented: $findingSubtitles) {
            SubtitleDownloadView(client: controller.client, account: controller.account, target: controller.subtitleDownloadTarget) { adopted, streams in
                controller.adoptDownloadedSubtitle(adopted, streams: streams)
            }
        }
    }
}

/// The system timeline reports a destination when navigation ends. This remote-controlled
/// preview also works for server image sheets that AVKit cannot decode as a video track.
private struct TelevisionSeek: View {
    @ObservedObject var controller: PlaybackController
    @Environment(\.dismiss) private var dismiss
    @State private var position: Double
    @State private var resume = false

    init(controller: PlaybackController, initial: Double) {
        self.controller = controller
        _position = State(initialValue: initial)
    }

    var body: some View {
        let chapter = controller.chapter(at: position)
        VStack(spacing: 26) {
            ChapterPicture(item: controller.item, chapter: chapter, source: controller.source?.id, seconds: position)
                .frame(width: 640, height: 360).clipShape(.rect(cornerRadius: 18))
                .accessibilityHidden(true)
            if let chapter { Text(chapter.name).look(.button).lineLimit(2) }
            ProgressView(value: position, total: max(1, controller.duration)).frame(width: 720)
            Button {
                controller.seek(to: position)
                dismiss()
            } label: {
                Label(tr("Jump to {time}", ["time": Format.clock(position)]), systemImage: "play.fill").monospacedDigit()
            }
            .onMoveCommand { move in
                if move == .left { adjust(-10) }
                if move == .right { adjust(10) }
            }
            .accessibilityAdjustableAction { adjust($0 == .increment ? 10 : -10) }
            .accessibilityValue(chapter?.name ?? Format.clock(position))
            Text(tr("Press left or right to preview. Select to jump.")).look(.body).foregroundStyle(.secondary)
        }
        .onAppear {
            resume = controller.isUnpaused
            if resume { controller.userPause() }
        }
        .onDisappear { if resume && !controller.sleepTimer.asleep { controller.userPlay() } }
    }

    private func adjust(_ delta: Double) {
        position = max(0, min(controller.duration, position + delta))
    }
}

/// The subtitles inside the system player, under its controls; they move up while the time bar shows.
struct TVCaptions: View {
    @ObservedObject var controller: PlaybackController
    let zoom: PictureZoomModel
    var body: some View {
        PlayerCaptions(controller: controller, zoom: zoom, controlsVisible: controller.transportVisible, controlsHeight: tvControlsHeight)
    }
}

struct SystemPlayer: UIViewControllerRepresentable {
    @ObservedObject var controller: PlaybackController
    /// PLAY-63: the band and the viewer's choice.
    @ObservedObject var zoom: PictureZoomModel
    /// Redraws the transport bar's Watch together menu when the group changes.
    var syncRevision = 0
    var showPreview: () -> Void = {}
    /// SUB-DL-01: opens the subtitle search panel over the player.
    var findSubtitles: () -> Void = {}

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let vc = AVPlayerViewController()
        vc.player = controller.player
        vc.delegate = context.coordinator
        vc.allowsPictureInPicturePlayback = false
        // SET-20: the TV goes to the film's range and frame rate when Match Content is on; Apple names no default for this.
        vc.appliesPreferredDisplayCriteriaAutomatically = true
        // Keep one speed selector, next to quality, and let AVPlayer own the selected rate.
        vc.speeds = []
        vc.allowedSubtitleOptionLanguages = []
        // PLAY-63: the system player has no way to move its own picture, so once a band is found a second layer of the
        // same player sits between its video and its controls and does the zoom; the controls stay above it.
        if let overlay = vc.contentOverlayView {
            let zoomView = context.coordinator.zoomView
            zoomView.playerLayer.player = controller.player
            zoomView.frame = overlay.bounds
            zoomView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            zoomView.isHidden = true
            overlay.addSubview(zoomView)
            let captions = context.coordinator.captions
            captions.safeAreaRegions = []
            captions.view.backgroundColor = .clear
            captions.view.isUserInteractionEnabled = false
            captions.view.frame = overlay.bounds
            captions.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            vc.addChild(captions)
            overlay.addSubview(captions.view)
            captions.didMove(toParent: vc)
        }
        update(vc, context.coordinator)
        return vc
    }

    func updateUIViewController(_ vc: AVPlayerViewController, context: Context) { update(vc, context.coordinator) }

    func makeCoordinator() -> Coordinator { Coordinator(controller: controller, zoom: zoom) }

    private func update(_ vc: AVPlayerViewController, _ coordinator: Coordinator) {
        coordinator.zoomView.isHidden = zoom.band == nil
        coordinator.zoomView.update(videoSize: controller.videoSize, band: zoom.band, zoomed: zoom.zoomed)
        // The last picture stays while the player reconnects; there is nothing in it to skip through.
        // A channel that can't go back can't be skipped through either (LIVE-05).
        let linear = controller.isLive ? !controller.live.canTimeShift : controller.reconnecting
        if vc.requiresLinearPlayback != linear { vc.requiresLinearPlayback = linear }
        // The loading page and a message have buttons of their own; the system's bar and its Info panel would open over them.
        let controls = !controller.coversOpening && controller.error == nil
        if vc.showsPlaybackControls != controls { vc.showsPlaybackControls = controls }
        vc.transportBarCustomMenuItems = menus()
        // PLAY-67: beside the system's own Info and Chapters tabs.
        let strip = controller.strip.flatMap { $0 == .chapters ? nil : controller.stripTitles }
        if let strip {
            let tab = coordinator.strip ?? {
                let host = UIHostingController(rootView: TVPlayerStrip(controller: controller) {})
                host.view.backgroundColor = .clear
                host.preferredContentSize = CGSize(width: 0, height: TVPlayerStrip.height)
                coordinator.strip = host
                return host
            }()
            if tab.title != strip.name { tab.title = strip.name; vc.customInfoViewControllers = [tab] }
            else if vc.customInfoViewControllers.isEmpty { vc.customInfoViewControllers = [tab] }
        } else if !vc.customInfoViewControllers.isEmpty { vc.customInfoViewControllers = [] }
        var actions: [UIAction] = []
        if let segment = controller.skippable, !controller.reconnecting {
            actions.append(UIAction(title: segment.type.skip, image: UIImage(systemName: "forward.end")) { [weak controller] _ in controller?.skipSegment() })
        }
        let skips = !actions.isEmpty
        if controller.nextEpisode != nil, controller.nextCountdown != nil {
            // PLAY-17/30: the card's choices for the remote. The system focuses the last contextual action (seen with the
            // card waiting at the end), so the one a plain click should do goes last, at the right edge.
            if controller.askingStillWatching {
                actions.append(UIAction(title: tr("Stop")) { [weak controller] _ in controller?.close() })
                actions.append(UIAction(title: tr("Keep watching"), image: UIImage(systemName: "play.fill")) { [weak controller] _ in controller?.keepWatching() })
            } else {
                actions.append(UIAction(title: controller.nextQuiet ? tr("Not now") : tr("Hide")) { [weak controller] _ in controller?.dismissNextCard() })
                actions.append(UIAction(title: tr("Play now"), image: UIImage(systemName: "play.fill")) { [weak controller] _ in controller?.playNext() })
            }
        }
        // PLAY-17: over the credits a click skips them, as before; the card's own choices are beside it.
        if skips, controller.nextQuiet, actions.count > 1 { actions.append(actions.removeFirst()) }
        // LIVE-05: the system bar shows Live itself; Go Live returns from a pause or rewind, and a stream that can't
        // time-shift can't be scrubbed or paused.
        if controller.adjustingSubtitleTiming, controller.subtitleTimingOffer == .adjustable {
            // Titles stay the same as the delay moves, so AVKit keeps the button in focus; the value is shown above. The
            // system focuses the last action, so Later (what the help suggests) goes last and Done first.
            let ms = controller.subtitleDelayMs
            actions.append(UIAction(title: tr("Done"), image: UIImage(systemName: "checkmark")) { [weak controller] _ in controller?.adjustingSubtitleTiming = false })
            actions.append(UIAction(title: trIn("subtitle timing", "Earlier"), image: UIImage(systemName: "minus.circle"), attributes: SubtitleTiming.canStep(ms, by: -1) ? [] : .disabled) { [weak controller] _ in controller?.adjustSubtitleTiming(-1) })
            actions.append(UIAction(title: tr("Reset"), image: UIImage(systemName: "arrow.counterclockwise")) { [weak controller] _ in controller?.adjustSubtitleTiming(0) })
            actions.append(UIAction(title: trIn("subtitle timing", "Later"), image: UIImage(systemName: "plus.circle"), attributes: SubtitleTiming.canStep(ms, by: 1) ? [] : .disabled) { [weak controller] _ in controller?.adjustSubtitleTiming(1) })
        }
        if controller.isLive {
            if controller.live.canGoLive {
                actions.append(UIAction(title: tr("Go live"), image: UIImage(systemName: "dot.radiowaves.forward")) { [weak controller] _ in controller?.goLive() })
            }
        }
        vc.contextualActions = actions
    }

    private func menus() -> [UIMenuElement] {
        var menus: [UIMenuElement] = []
        var options: [UIMenuElement] = []
        if !controller.grouped, !controller.isLive {
            // For translators: how fast the video plays.
            options.append(UIMenu(title: tr("Speed"), options: .singleSelection, children: PlaybackSpeeds.choices.map { rate in
                UIAction(title: rate == 1 ? trIn("speed", "Normal") : PlaybackSpeeds.label(rate), state: controller.speed == rate ? .on : .off) { [weak controller] _ in
                    controller?.setSpeed(rate)
                }
            }))
        }
        if !controller.isLive && controller.local == nil {
            options.append(UIMenu(title: tr("Quality"), subtitle: controller.lowered, options: .singleSelection, children: PlaybackQuality.choices.map { rate in
                UIAction(title: PlaybackQuality.choiceLabel(rate),
                         state: controller.quality.overrideMbps == rate ? .on : .off) { [weak controller] _ in controller?.setQuality(rate) }
            }))
        }
        if !controller.grouped {
            options.append(UIMenu(title: tr("Sleep timer"), options: .singleSelection, children: controller.timerChoices.map { choice in
                UIAction(title: choice.label(movie: controller.item.type == "Movie"),
                         state: controller.sleepTimer.choice == choice ? .on : .off) { [weak controller] _ in controller?.setTimer(choice) }
            }))
        }
        if !controller.grouped, !controller.isLive, !controller.systemPreviews, controller.duration > 0, !controller.chapters.isEmpty || !controller.item.trickplay.isEmpty {
            // Only for a file played as it is: the system's scrubber takes its pictures from a stream's playlist, and a file has none.
            options.append(UIAction(title: tr("Seek with preview"), image: UIImage(systemName: "film")) { _ in showPreview() })
        }
        if zoom.offered {
            // PLAY-63: Android TV's button, with the same words.
            let zoomTitle = zoom.zoomed
                // For translators: enlarges the picture to cut off black bars that are part of the video.
                ? tr("Whole frame")
                : tr("Zoom to picture")
            options.append(UIAction(title: zoomTitle,
                                  image: UIImage(systemName: zoom.zoomed ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")) { [weak zoom] _ in
                zoom?.toggle()
            })
        }
        let audio = controller.audioStreams
        if audio.count > 1 {
            // Not shown: Jellyfin stream type.
            let audioRows = controller.rows("Audio")
            menus.append(UIMenu(title: tr("Audio"), image: UIImage(systemName: "speaker.wave.2"), options: .singleSelection, children: audioRows.map { stream in
                UIAction(title: stream.label, state: stream.index == controller.selectedAudio ? .on : .off) { [weak controller] _ in controller?.selectAudio(stream.index) }
            }))
        } else if controller.decision != nil || controller.local != nil,
                  // Not shown: Jellyfin stream type.
                  let notice = TrackMenuNotice.empty(type: "Audio", tracks: audio.count) {
            // PLAY-08: say there is nothing to pick rather than leave the viewer looking for the menu.
            menus.append(UIMenu(title: tr("Audio"), image: UIImage(systemName: "speaker.wave.2"), children: [UIAction(title: notice) { _ in }]))
        }
        let subtitles = controller.subtitleStreams
        let target = controller.subtitleDownloadTarget
        var subtitleItems: [UIMenuElement] = []
        // Not shown: Jellyfin stream type.
        if let notice = TrackMenuNotice.empty(type: "Subtitle", tracks: subtitles.count) {
            // Enabled so it draws in the label colour: a disabled item is the faint grey that was hard to read.
            subtitleItems.append(UIAction(title: notice) { _ in })
        } else {
            // Not shown: Jellyfin stream type.
            let subtitleRows = controller.rows("Subtitle")
            subtitleItems.append(UIMenu(options: [.displayInline, .singleSelection], children: subtitleRows.map { stream in
                UIAction(title: stream.label, state: stream.index == controller.selectedSubtitle ? .on : .off) { [weak controller] _ in controller?.selectSubtitle(stream.index) }
            }))
        }
        switch controller.subtitleTimingOffer {
        case .none: break
        case .burnedIn:
            // PLAY-11: one line, no controls that would do nothing.
            subtitleItems.append(UIMenu(title: tr("Subtitle timing"), options: .displayInline, children: [UIAction(title: SubtitleTiming.burnedIn) { _ in }]))
        case .adjustable:
            // PLAY-11: the row names the current timing and opens Earlier/Reset/Later as on-screen buttons, so the viewer
            // sees the captions move while adjusting (a menu covers them and closes when its rows change). The help is the
            // section heading: the menu cuts row titles to one line at its fixed width, and the heading type fits it.
            subtitleItems.append(UIMenu(title: SubtitleTiming.help, options: .displayInline, children: [
                // For translators: subtitle under the current subtitle timing; opens the Earlier/Reset/Later controls.
                UIAction(title: SubtitleTiming.label(controller.subtitleDelayMs), subtitle: tr("Adjust"), image: UIImage(systemName: "timer")) { [weak controller] _ in
                    controller?.adjustingSubtitleTiming = true
                },
            ]))
            let look = controller.app.preferences.playback
            func set(_ change: @escaping (inout PlaybackPreferences) -> Void) -> UIActionHandler {
                { [weak controller] _ in
                    guard let controller else { return }
                    change(&controller.app.preferences.playback)
                    controller.subtitleLookChanged()
                }
            }
            subtitleItems.append(UIMenu(title: tr("Size"), image: UIImage(systemName: "textformat.size"), options: .singleSelection, children: SubtitleSize.allCases.map { size in
                UIAction(title: SubtitleLook.size(size), state: size == look.subtitleSize ? .on : .off, handler: set { $0.subtitleSize = size })
            }))
            subtitleItems.append(UIMenu(title: tr("Background"), image: UIImage(systemName: "rectangle.fill"), options: .singleSelection, children: SubtitleBackground.allCases.map { background in
                UIAction(title: background == .none ? trIn("subtitle edge or background", "None") : SubtitleLook.background(background), state: background == look.subtitleBackground ? .on : .off, handler: set { $0.subtitleBackground = background })
            }))
        }
        if target.playable {
            subtitleItems.append(UIMenu(options: .displayInline, children: [UIAction(title: tr("Find subtitles"), image: UIImage(systemName: "arrow.down.circle")) { _ in findSubtitles() }]))
        }
        if !subtitles.isEmpty || target.playable || controller.local != nil {
            menus.append(UIMenu(title: tr("Subtitles"), image: UIImage(systemName: "captions.bubble"), children: subtitleItems))
        }
        options.append(UIAction(title: controller.methodDescription, image: UIImage(systemName: "info.circle"), attributes: .disabled) { _ in })
        // Watch together on Apple TV: the group's state and Leave, reachable from the transport bar with the remote.
        let sync = controller.app.syncPlay!
        if controller.sync != nil, sync.participating {
            let group = sync.groupName ?? tr("Group")
            let status = UIAction(title: "\(group) · \(SyncLabels.phase(sync.phase))", subtitle: SyncLabels.quality(sync.quality), attributes: .disabled) { _ in }
            // For translators: Watch together toggle; when on, the group pauses while this device buffers.
            let wait = UIAction(title: tr("Wait for me"), state: sync.waitForMe ? .on : .off) { _ in sync.setWaitForMe(!sync.waitForMe) }
            let leave = UIAction(title: tr("Leave group"), image: UIImage(systemName: "rectangle.portrait.and.arrow.right"), attributes: .destructive) { _ in sync.leave() }
            options.append(UIMenu(title: tr("Watch together"), image: UIImage(systemName: "person.2"), children: [status, wait, leave]))
        }
        return [UIMenu(title: tr("Audio & subtitles"), image: UIImage(systemName: "captions.bubble"), children: menus),
                UIMenu(title: tr("Options"), image: UIImage(systemName: "ellipsis.circle"), children: options)]
    }

    @MainActor
    final class Coordinator: NSObject, AVPlayerViewControllerDelegate {
        let controller: PlaybackController
        let zoomView = PictureZoomView()
        let captions: UIHostingController<TVCaptions>
        var strip: UIHostingController<TVPlayerStrip>?
        init(controller: PlaybackController, zoom: PictureZoomModel) {
            self.controller = controller
            captions = UIHostingController(rootView: TVCaptions(controller: controller, zoom: zoom))
        }
        nonisolated func playerViewController(_ playerViewController: AVPlayerViewController,
            willTransitionToVisibilityOfTransportBar visible: Bool,
            with coordinator: AVPlayerViewControllerAnimationCoordinator) {
            Task { @MainActor in controller.transportVisible = visible }
        }

        nonisolated func playerViewControllerShouldDismiss(_ playerViewController: AVPlayerViewController) -> Bool {
            // SwiftUI presents the cover. The embedded AVKit controller can request dismissal but cannot dismiss it.
            Task { @MainActor in controller.close() }
            return false
        }
    }
}
#else
/// iPhone and iPad: custom controls over the video so the server's audio and subtitle tracks, the
/// conversion notice and the skip prompts sit where a thumb reaches them.
/// iPad windows (iPadOS 26) put their close/minimise controls in the top-leading corner, over the edge-to-edge player;
/// OBSERVED: the player's Close button sat under them in a resized window. Full screen reports no inset.
enum WindowControls {
    static func leadingClearance(_ geometry: GeometryProxy) -> CGFloat {
        if #available(iOS 26.0, *) { return max(0, geometry.containerCornerInsets.topLeading.width - 20) }
        return 0
    }
}

struct PlayerContent: View {
    @Environment(\.horizontalSizeClass) private var room
    @ObservedObject var controller: PlaybackController
    @ObservedObject var zoom: PictureZoomModel
    @State private var controlsVisible = true
    /// The top bar's measured height, kept free in the layout of the centre buttons and scrubber.
    @State private var topBarHeight: CGFloat = 0
    /// What the timeline and the buttons under it take, with a little air: captions and Skip sit right on top of it.
    @State private var controlsHeight: CGFloat = 132
    /// Measured rectangles (global) the conversion notice must stay clear of.
    @State private var noticeFrame: CGRect = .zero
    @State private var centerFrame: CGRect = .zero
    /// The lowest a caption sat with the controls up, and the tallest caption of this viewing; nil until one shows.
    @State private var captionBottom: CGFloat?
    @State private var captionTallest: CGFloat = 0
    @State private var hideTask: Task<Void, Never>?
    /// TOUCH-16, and how often its way out was asked for.
    private var locked: Bool { controller.locked }
    @State private var wayOut = 0
    @State private var overFast = false
    @State private var lockShown = true
    @StateObject private var brightness = PlayerBrightness()
    @AppStorage(LookSettings.swipes) private var swipes = true
    @State private var scrubbing: Double?
    @State private var showingGroup = false
    @State private var findingSubtitles = false
    @State private var sheet: PlayerSheet?
    @StateObject private var pip = PictureInPictureHost()
    @StateObject private var turn = PlayerTurn()
    /// Read so a rotation re-evaluates `topClearance`.
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.scenePhase) private var scenePhase
    @State private var wasAway = false

    /// The video shows on this screen: not in the Picture in Picture window, not on an AirPlay screen.
    private var videoShownHere: Bool { !pip.active && !zoom.externalPlayback }
    private struct TurnInput: Equatable { let picture: PlayerOrientation?; let local: Bool }

    /// The way the picture asks to be held (TOUCH-10), nil until its shape is known.
    /// The shape is the presented size once known (AVFoundation reports it turned for display), else the server's video
    /// stream turned by its Rotation tag, so a phone's upright clip doesn't start sideways.
    private var pictureTurn: PlayerOrientation? {
        let size = controller.videoSize
        let aspect: Float?
        if size.width > 0, size.height > 0 {
            aspect = Float(size.width / size.height)
        } else {
            let video = controller.source?.mediaStreams.first { $0.type == "Video" }
            aspect = frameDisplayAspect(width: video?.width, height: video?.height, rotationDegrees: video?.rotation)
        }
        return PlayerOrientation.forPicture(frameAspect: aspect, band: zoom.band, zoomed: zoom.zoomed)
    }

    /// The player draws edge to edge, so in portrait the top bar would sit under the Dynamic Island or notch, where
    /// taps go to the system (OBSERVED: the group chip under the island didn't respond). Landscape has no top inset.
    private var topClearance: CGFloat {
        _ = verticalSizeClass
        let window = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first
        return max(0, (window?.safeAreaInsets.top ?? 0) - 12)
    }

    var body: some View {
        ZStack {
            VideoSurface(player: controller.player, videoSize: controller.videoSize, band: zoom.band,
                         // PLAY-63: the picture-in-picture window shows the whole frame.
                         zoomed: zoom.zoomed && !pip.active) { pip.attach($0) }
                .ignoresSafeArea()
                .accessibilityHidden(true)
            if !pip.active {
                PictureTouches(tap: toggleControls, hold: controller.holdFast, brightness: swipes && videoShownHere ? brightness : nil)
                    .ignoresSafeArea().accessibilityHidden(true)
            }
            if pip.active {
                // TOUCH-15: still in the app, with the film in its small window.
                Button { pip.comeBack() } label: {
                    VStack(spacing: 10) {
                        Image(systemName: "pip.exit").font(.system(size: 44)).foregroundStyle(.white.opacity(0.8))
                        Text(tr("Playing in the small window")).look(.button).foregroundStyle(.white)
                        Text(tr("Tap here to bring it back.")).look(.note).foregroundStyle(.white.opacity(0.8))
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle())
                }
                .buttonStyle(.plain).ignoresSafeArea()
            }
            if let route = controller.externalRoute {
                // The picture is on the receiver; say where, instead of leaving a black screen (CAST-07).
                VStack(spacing: 10) {
                    Image(systemName: "airplayvideo").font(.system(size: 44)).foregroundStyle(.secondary)
                    Text(tr("Playing on {device}", ["device": route])).look(.button)
                    Text(tr("Use the controls here, or choose this {device} in AirPlay to bring it back.", ["device": UIDevice.current.model]))
                        .look(.note).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                .padding(32)
                .allowsHitTesting(false)
                .accessibilityElement(children: .combine)
            }
            if !pip.active {
                PlayerOverlays(controller: controller, zoom: zoom, controlsVisible: controlsVisible || (locked && (lockShown || !controller.isPlaying)), controlsHeight: locked ? 96 : controlsHeight) { frame in
                    captionTallest = max(captionTallest, frame.height)
                    if controlsVisible { captionBottom = frame.maxY }
                }
            }
            // An error stands alone in the picture: nothing behind it would work.
            if controlsVisible && !pip.active && controller.error == nil { controls.transition(.opacity) }
            if controller.fast || brightness.shown != nil { TouchNotice(fast: controller.fast, brightness: brightness.shown) }
            if !pip.active, controller.error == nil {
            VStack(alignment: .trailing, spacing: 12) {
                Spacer()
                if let segment = controller.skippable, !controller.reconnecting, !locked {
                    Button { controller.skipSegment() } label: {
                        Label(segment.type.skip, systemImage: "forward.end.fill")
                    }
                    .primaryAction()
                }
                if let next = controller.nextEpisode, let countdown = controller.nextCountdown, countdown != 0 {
                    NextEpisodeCard(controller: controller, next: next)
                }
            }
            .padding(.trailing, 24)
            .padding(.bottom, controlsVisible ? controlsHeight + 8 : 40)
            .frame(maxWidth: .infinity, alignment: .trailing)
            }
            if locked { PlayerLock(asked: wayOut, paused: !controller.isPlaying, shown: $lockShown) { controller.locked = false; controlsVisible = true; scheduleHide() } }
        }
        .persistentSystemOverlays(locked ? .hidden : .automatic)
        .defersSystemGestures(on: locked ? .all : [])
        .onChange(of: controller.error != nil || controller.finished || controller.waitsAtTheEnd || controller.askingStillWatching || controller.sleepTimer.asleep || pip.active) { _, over in if over { controller.locked = false } }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { controller.holdFast(false); brightness.away(true) } else if phase == .active { brightness.away(false) }
        }
        .onChange(of: videoShownHere) { _, here in if !here { brightness.leave() } }
        .onDisappear { brightness.leave() }
        .background(Color.black)
        .animation(LookSettings.motion(.easeInOut(duration: 0.2)), value: controlsVisible)
        // TOUCH-11: Escape on a keyboard and the VoiceOver escape gesture leave the player whether or not the controls
        // show; an open sheet or menu takes Escape first, because it is presented above this view.
        .accessibilityAction(.escape, leave)
        .background {
            Button(tr("Close player"), action: leave)
                .keyboardShortcut(.cancelAction)
                .opacity(0)
                .accessibilityHidden(true)
        }
        .lookSheet(isPresented: $findingSubtitles) {
            SubtitleDownloadView(client: controller.client, account: controller.account, target: controller.subtitleDownloadTarget) { adopted, streams in
                controller.adoptDownloadedSubtitle(adopted, streams: streams)
            }
        }
        .sheet(item: $sheet) { sheet in
            switch sheet {
            case .tracks: PlayerTracksSheet(controller: controller) { after { findingSubtitles = true } }
            case .options:
                PlayerOptionsSheet(controller: controller, zoom: zoom, pictureInPicture: pictureInPictureOffered ? { after(startPictureInPicture) } : nil,
                                   watchTogether: controller.sync != nil && controller.app.syncPlay.participating ? { after { showingGroup = true } } : nil) {
                    hideTask?.cancel()
                    controlsVisible = false; controller.locked = true
                }
            }
        }
        // Presented from the whole screen, not the top bar, so hiding the controls can't take the sheet down with them.
        .lookSheet(isPresented: $showingGroup) {
            WatchTogetherSheet(sync: controller.app.syncPlay, item: nil).environmentObject(controller.app)
        }
        // TOUCH-10: a phone turns to the picture's shape once it is known, and again when the zoom or Whole frame
        // changes it; the window in Picture in Picture keeps whatever is on screen.
        .onChange(of: TurnInput(picture: pictureTurn, local: videoShownHere), initial: true) { _, input in
            turn.follow(input.picture, local: input.local)
        }
        .onDisappear { turn.release() }
        .onAppear {
            pip.controller = controller
            // AUTH-18: the window keeps Pictureshow in use only while it plays.
            let app = controller.app
            pip.onUse = { active, playing in app.pictureInPictureMoved(active: active, playing: playing) }
            scheduleHide()
        }
        .onChange(of: controller.isPlaying) { scheduleHide() }
        .onChange(of: controller.fast) { _, fast in
            // The controls give way meanwhile.
            if fast { overFast = controlsVisible; controlsVisible = false } else if overFast { controlsVisible = true; scheduleHide() }
        }
        .onChange(of: showingGroup) { scheduleHide() }
        .onChange(of: sheet) { scheduleHide() }
        .onChange(of: sheet != nil || showingGroup || findingSubtitles) { _, open in controller.panelOpen = open }
        // TOUCH-15: the window follows the gate: no error or loading card, no finished title, nothing on AirPlay.
        .onChange(of: PictureInPictureHost.settings(for: controller), initial: true) { _, settings in pip.update(settings) }
        // Back in the app: the film comes back to the whole screen by itself.
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { wasAway = true }
            if phase == .active, wasAway { wasAway = false; pip.comeBack() }
        }
        .onChange(of: pip.active) { _, active in
            // PLAY-63: the window shows the whole frame, so the band watch rests while it's up.
            zoom.pictureInPicture = active
            if active {
                // Sheets and menus close on entering the window; the controls come back with the full player.
                findingSubtitles = false
                showingGroup = false
                sheet = nil
                scrubbing = nil
                hideTask?.cancel()
                controlsVisible = false
            } else if !controller.finished {
                controlsVisible = true
                scheduleHide()
            }
        }
    }

    /// The next sheet, or the window, opens once this sheet is away.
    private func after(_ open: @escaping () -> Void) { Task { try? await Task.sleep(for: .milliseconds(450)); open() } }

    private func startPictureInPicture() {
        #if DEBUG
        if PictureInPictureHost.preview { pip.willStart(); return }
        #endif
        pip.start()
    }

    /// TOUCH-15: Options offers Picture in picture while the gate and AVKit allow it.
    private var pictureInPictureOffered: Bool {
        #if DEBUG
        // The iOS Simulator reports no picture-in-picture (OBSERVED on iOS 18 and 27 runtimes), so captures of the menu
        // can ask to see it with the gate alone: PICTURESHOW_PIP_PREVIEW=1. Choosing it then only plays the in-app part.
        if PictureInPictureHost.preview { return PictureInPicture.allowed(controller.pictureInPictureState(tvInterface: false, deviceSupports: true)) }
        #endif
        return PictureInPictureHost.settings(for: controller).allowed && pip.possible
    }

    private var controls: some View {
        GeometryReader { geometry in
        ZStack {
            // Until there is a picture there is nothing to control, and the way back is in the top bar.
            if !controller.coversOpening {
            // Over the whole picture, or the buttons in the middle are lost on a bright one.
            LinearGradient(colors: [.black.opacity(0.75), .black.opacity(0.35), .black.opacity(0.35), .black.opacity(0.85)], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
                .allowsHitTesting(false)
            // The centre buttons and scrubber, laid out with the top bar's measured height kept free so they sit exactly
            // as they would without the notice.
            VStack(spacing: 0) {
                Color.clear.frame(height: topBarHeight)
                    .padding(.top, topClearance)
                    .accessibilityHidden(true)
                Spacer()
                centerButtons.opacity(scrubbing == nil ? 1 : 0)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { centerFrame = $0 }
                Spacer()
                VStack(spacing: 0) {
                    if controller.isLive {
                        LiveTimeline(controller: controller, interacted: { scheduleHide() }, held: hold)
                    } else {
                        scrubber
                    }
                    sheetButtons.padding(.top, 2).padding(.horizontal, -12)
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { controlsHeight = $0 + 20 }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .foregroundStyle(.white)
            }
            // The top bar, with the conversion notice under it rather than above the scrubber: the bottom belongs to
            // subtitles, which sit just above the controls. The notice shows only where it clears the centre buttons and
            // the caption area (a short landscape phone with large captions has no room for it; it waits for room).
            VStack(alignment: .leading, spacing: 8) {
                topBar
                    .padding(.leading, WindowControls.leadingClearance(geometry))
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { topBarHeight = $0 }
                    .padding(.top, topClearance)
                if let notice = controller.notice, !controller.noticeDismissed {
                    let fits = noticeFits(in: geometry)
                    ConversionNoticeCard(notice: notice) { controller.noticeDismissed = true }
                        .frame(maxWidth: noticeWidth(in: geometry), alignment: .leading)
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { noticeFrame = $0 }
                        .opacity(fits ? 1 : 0)
                        .allowsHitTesting(fits)
                        .accessibilityHidden(!fits)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .foregroundStyle(.white)
        }
        }
    }

    /// Whether the conversion notice clears the centre buttons and the room captions take above the controls: from the
    /// lowest a caption sat with the controls up (else right above the timeline), the tallest caption so far. A taller
    /// caption later hides the notice again rather than sit under it.
    private func noticeFits(in geometry: GeometryProxy) -> Bool {
        guard noticeFrame.height > 0 else { return false }
        let bottom = captionBottom ?? geometry.frame(in: .global).maxY - controlsHeight
        // Measured once a caption has shown; until then two lines at the viewer's size, if subtitles are on.
        let reserve = captionTallest > 0 ? captionTallest : controller.selectedSubtitle >= 0 ? 2 * 20 * controller.subtitleScale * 1.25 : 0
        let captionTop = bottom - reserve
        return noticeFrame.maxY + 8 <= captionTop && !noticeFrame.insetBy(dx: -8, dy: -8).intersects(centerFrame)
    }

    /// On a wide screen the notice keeps to the left of the centre buttons (a landscape phone has no height for it
    /// above them); upright it takes the width.
    private func noticeWidth(in geometry: GeometryProxy) -> CGFloat {
        let left = centerFrame.minX - geometry.frame(in: .global).minX - 20 - 12
        guard geometry.size.width > geometry.size.height, centerFrame.width > 0, left >= 240 else { return .infinity }
        return left
    }

    private var topBar: some View {
        HStack(alignment: .center, spacing: 16) {
            Button { controller.close() } label: {
                Image(systemName: "xmark").look(.rowHeading).frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .accessibilityLabel(tr("Close player"))
            VStack(alignment: .leading, spacing: 2) {
                Text(controller.title).look(.button).lineLimit(1)
                if let subtitle = controller.subtitle { Text(subtitle).look(.small).opacity(0.8).lineLimit(1) }
            }
            // The title keeps its room; the group chip shortens to fit what's left.
            .layoutPriority(1)
            Spacer()
            if controller.sync != nil, controller.app.syncPlay.participating {
                SyncGroupChip(sync: controller.app.syncPlay) { showingGroup = true }
            }
            // SYN-10: AirPlay can't follow a group's timeline; the viewer is asked to leave the group first.
            if controller.sync != nil && controller.app.syncPlay.participating {
                SyncAirPlayButton(sync: controller.app.syncPlay) { [weak controller] in controller?.airPlayAfterLeaving() }
            } else {
                RoutePicker(open: controller.routePickerPending) { controller.routePickerPending = false }
                    .frame(width: 44, height: 44).accessibilityLabel("AirPlay")
            }
        }
    }

    /// The player's two sheets, named, at the foot of the picture where a thumb is.
    private var sheetButtons: some View {
        HStack(spacing: 8) {
            sheetButton(tr("Audio & subtitles"), "captions.bubble", .tracks)
            sheetButton(tr("Options"), "slider.horizontal.3", .options)
            Spacer(minLength: 0)
        }
    }

    private func sheetButton(_ title: String, _ symbol: String, _ sheet: PlayerSheet) -> some View {
        Button { hideTask?.cancel(); self.sheet = sheet } label: {
            Label(title, systemImage: symbol).font(room == .regular ? .body.weight(.semibold) : .subheadline.weight(.semibold)).lineLimit(1)
                .padding(.horizontal, 12).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private var centerButtons: some View {
        // LIVE-05: without time shift there is nothing to pause or seek; at the live point there is no forward skip.
        if controller.isLive && !controller.live.canTimeShift {
            Color.clear.frame(height: 72)
        } else {
            seekButtons
        }
    }

    private var seekButtons: some View {
        // Each says where it takes a finger: without that only the drawn strokes count, and the middle of "pause" is a gap.
        HStack(spacing: 43) {
            Button { controller.skip(by: -Double(controller.app.preferences.skipBackSeconds)); scheduleHide() } label: {
                SkipSymbol(seconds: controller.app.preferences.skipBackSeconds, back: true)
            }
            // For translators: a player button that jumps back in the video.
            .accessibilityLabel(trn(controller.app.preferences.skipBackSeconds, "Back {n} second", "Back {n} seconds"))
            Button { controller.togglePlay(); scheduleHide() } label: {
                Image(systemName: controller.isPlaying ? "pause.fill" : "play.fill").font(.system(size: 48, weight: .semibold)).frame(width: 72, height: 72).contentShape(Rectangle())
            }
            .accessibilityLabel(controller.isPlaying
                ? tr("Pause")
                // For translators: the button that starts a film or episode.
                : tr("Play"))
            Button { controller.skip(by: Double(controller.app.preferences.skipForwardSeconds)); scheduleHide() } label: {
                SkipSymbol(seconds: controller.app.preferences.skipForwardSeconds, back: false)
            }
            // For translators: a player button that jumps ahead in the video.
            .accessibilityLabel(trn(controller.app.preferences.skipForwardSeconds, "Forward {n} second", "Forward {n} seconds"))
            .disabled(controller.isLive && (controller.live.atEdge || controller.live.expired))
            .opacity(controller.isLive && (controller.live.atEdge || controller.live.expired) ? 0.35 : 1)
        }
        .buttonStyle(.plain)
        .opacity(controller.isBuffering && !controller.isPlaying ? 0 : 1)
    }

    private var scrubber: some View {
        let shown = scrubbing ?? controller.position
        let total = max(controller.duration, 1)
        return VStack(spacing: 6) {
            SeekBar(position: { controller.position }, total: total, finger: $scrubbing, held: hold) { controller.seek(to: $0); scheduleHide() }
            .tint(Theme.text)
            .overlay(alignment: .bottom) {
                if let target = scrubbing {
                    SeekPicture(controller: controller, seconds: target)
                        .alignmentGuide(.bottom) { $0[.bottom] + 40 }
                }
            }
            .accessibilityLabel(tr("Position"))
            // For translators: read out for the place in a video, "1:02:03 of 2:10:00".
            .accessibilityValue(tr("{position} of {total}", ["position": Format.clock(shown), "total": Format.clock(controller.duration)]))
            HStack {
                Text(Format.clock(shown))
                Spacer()
                Group {
                    if let timer = controller.timerCaption { Text(timer) }
                    if let end = controller.endsAt { Text(end) }
                }
                .opacity(0.8)
                Spacer()
                Text("-" + Format.clock(max(0, controller.duration - shown)))
            }
            .font((room == .regular ? Font.callout : .footnote).weight(.medium).monospacedDigit())
        }
    }

    private func leave() { if locked { wayOut += 1 } else { controller.close() } }

    private func toggleControls() {
        controlsVisible.toggle()
        scheduleHide()
    }

    /// The controls stay while a finger is on the bar.
    private func hold(_ held: Bool) { if held { hideTask?.cancel() } else { scheduleHide() } }

    private func scheduleHide() {
        hideTask?.cancel()
        // PLAY-04: 10 s idle or the viewer's own time (SET-26), never while paused or with VoiceOver on.
        guard controlsVisible, controller.isPlaying, !UIAccessibility.isVoiceOverRunning else { return }
        hideTask = Task {
            try? await Task.sleep(for: .milliseconds(PlayerChoices.controlsTimeoutMs(seconds: UserDefaults.standard.integer(forKey: LookSettings.controls), automaticMs: 10_000)))
            // The group sheet and the AirPlay question are anchored in the controls; they stay while either is open.
            if !Task.isCancelled, scrubbing == nil, !showingGroup, sheet == nil, controller.app.syncPlay.airPlayConsent == nil { controlsVisible = false }
        }
    }
}

/// The system draws these arrows with the usual numbers in them; 20 isn't one of those, so it is set inside the plain one.
private struct SkipSymbol: View {
    let seconds: Int
    let back: Bool
    var body: some View {
        let name = back ? "gobackward" : "goforward"
        Group {
            if UIImage(systemName: "\(name).\(seconds)") != nil { Image(systemName: "\(name).\(seconds)") }
            else { Image(systemName: name).overlay { Text("\(seconds)").font(.system(size: 11, weight: .bold)).offset(y: 1.5) } }
        }
        .font(.system(size: 30, weight: .medium)).frame(width: 60, height: 60).contentShape(Rectangle())
    }
}

struct RoutePicker: UIViewRepresentable {
    /// Opens the system route list once (after leaving a group for AirPlay); `opened` clears the request.
    var open = false
    var opened: () -> Void = {}
    var video = true
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = .white
        view.prioritizesVideoDevices = video
        return view
    }
    func updateUIView(_ view: AVRoutePickerView, context: Context) {
        guard open else { return }
        DispatchQueue.main.async {
            // AVRoutePickerView has no API to open its list; its own button does that.
            (view.subviews.first { $0 is UIButton } as? UIButton)?.sendActions(for: .touchUpInside)
            opened()
        }
    }
}
#endif

#if os(iOS)
/// TOUCH-10 on iPhone, without UIKit: what the player holds the window to and when it asks for a turn, like
/// Android's touchPlayerOrientationRequest. Until the shape is known it holds the way the window is turned now, so
/// nothing swings away and back. Once the phone is physically held the picture's way the hold is let go and turning
/// the phone turns the player. A new shape (the zoom, Whole frame) holds again. While the video isn't on this screen
/// (Picture in Picture, AirPlay) there is no hold, and the picture is followed again when it comes back.
struct PlayerTurnState: Equatable {
    /// The way the window is held to; nil: the app's own orientations.
    private(set) var held: PlayerOrientation?
    private(set) var target: PlayerOrientation?
    private(set) var met = false

    /// `wanted` is the picture's way (nil while unknown), `window` the way the window is turned now, `device` the way
    /// the phone is held (nil flat or unknown), `local` whether the video shows on this screen. Returns the way to
    /// request a turn to, if the window must turn.
    mutating func follow(_ wanted: PlayerOrientation?, window: PlayerOrientation, device: PlayerOrientation?, local: Bool) -> PlayerOrientation? {
        guard local else { suspend(); return nil }
        guard let wanted else {
            if target == nil { held = window }
            return nil
        }
        guard wanted != target else { return nil }
        target = wanted
        met = device == wanted
        held = met ? nil : wanted
        return wanted == window ? nil : wanted
    }

    /// The phone turned. Once it meets the picture's way it is the viewer's to turn; only the first meeting matters.
    mutating func deviceTurned(_ device: PlayerOrientation?) {
        guard let target, !met, device == target else { return }
        met = true
        held = nil
    }

    /// No hold and no target: the next `follow` starts over.
    mutating func suspend() {
        held = nil
        target = nil
        met = false
    }
}

/// Applies `PlayerTurnState` to the window: the app delegate reports `held`, and a turn is requested when needed.
/// Closing the player, or the video leaving this screen, leaves no hold and turns the window back to the way the phone
/// is held (iOS would otherwise keep it until the phone moves). iPad does not hold.
@MainActor final class PlayerTurn: ObservableObject {
    /// What the app delegate reports as supported while a phone player holds the window; nil: the app's own set.
    static var held: UIInterfaceOrientationMask?
    private var state = PlayerTurnState()
    private var observer: NSObjectProtocol?
    private var active = false
    /// The way the window was turned when the player opened: where it goes back to when the phone can't say.
    private var openedWay: PlayerOrientation = .portrait

    func follow(_ wanted: PlayerOrientation?, local: Bool) {
        guard UIDevice.current.userInterfaceIdiom == .phone, let scene = Self.scene else { return }
        if !active {
            active = true
            openedWay = scene.interfaceOrientation.isLandscape ? .landscape : .portrait
            UIDevice.current.beginGeneratingDeviceOrientationNotifications()
            observer = NotificationCenter.default.addObserver(forName: UIDevice.orientationDidChangeNotification, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.deviceTurned() }
            }
        }
        let window: PlayerOrientation = scene.interfaceOrientation.isLandscape ? .landscape : .portrait
        let device = Self.way(UIDevice.current.orientation)
        let turn = state.follow(wanted, window: window, device: device, local: local)
        apply(in: scene)
        // Off this screen (Picture in Picture, AirPlay) the window goes back to the way the phone is held.
        if !local { settle(scene, device: device); return }
        guard let turn else { return }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: Self.mask(turn))) { error in
            // Not shown: log.
            NSLog("player turn refused: %@", error.localizedDescription)
        }
    }

    /// The player is going: give the window back as the app set it, with no turn requested.
    func release() {
        guard active else { return }
        active = false
        let device = Self.way(UIDevice.current.orientation)
        if let observer { NotificationCenter.default.removeObserver(observer) }
        observer = nil
        UIDevice.current.endGeneratingDeviceOrientationNotifications()
        state.suspend()
        guard let scene = Self.scene else { return }
        apply(in: scene)
        settle(scene, device: device)
    }

    /// With no hold left, iOS keeps the window as it is until the phone moves: turn it back to the way the phone is
    /// held now (as Android's unspecified request follows the sensor), or when the phone can't say (lying flat, a
    /// simulator), the way it was when the player opened. One request; nothing stays held.
    private func settle(_ scene: UIWindowScene, device: PlayerOrientation?) {
        let way = device ?? openedWay
        guard way != (scene.interfaceOrientation.isLandscape ? .landscape : .portrait) else { return }
        // Not shown: log.
        NSLog("player settle to %@ (device %@)", way.rawValue, device?.rawValue ?? "unknown")
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: Self.mask(way))) { error in
            // Not shown: log.
            NSLog("player settle refused: %@", error.localizedDescription)
        }
    }

    private func deviceTurned() {
        state.deviceTurned(Self.way(UIDevice.current.orientation))
        if let scene = Self.scene { apply(in: scene) }
    }

    private func apply(in scene: UIWindowScene) {
        let mask = state.held.map(Self.mask)
        guard mask != Self.held else { return }
        Self.held = mask
        scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
    }

    private static func mask(_ orientation: PlayerOrientation) -> UIInterfaceOrientationMask {
        orientation == .portrait ? .portrait : .landscape
    }

    private static func way(_ device: UIDeviceOrientation) -> PlayerOrientation? {
        switch device {
        case .portrait, .portraitUpsideDown: return .portrait
        case .landscapeLeft, .landscapeRight: return .landscape
        default: return nil
        }
    }

    private static var scene: UIWindowScene? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
    }
}

#endif

private struct SleepCurtain: View {
    @ObservedObject var controller: PlaybackController
    var body: some View {
        if controller.sleepTimer.asleep {
            Button { controller.wake() } label: {
                Label(tr("Sleep timer ended"), systemImage: "moon.zzz")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.black.opacity(0.86))
            }
            .buttonStyle(.plain)
            .accessibilityHint(tr("Show controls and stay paused"))
        }
    }
}

struct ChapterPicture: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    let chapter: ChapterCard?
    let source: String?
    let seconds: Double
    @State private var frame: UIImage?
    var body: some View {
        let id = source.flatMap { item.trickplay[$0] == nil ? nil : $0 } ?? (item.trickplay.count == 1 ? item.trickplay.keys.first : nil)
        let tile = PlaybackExtras.chooseTrickplay(item: item, mediaSourceID: id, preferredWidth: 320)
            .flatMap { PlaybackExtras.trickplayTile($0, positionMs: Int64(seconds * 1000)) }
        ZStack {
            if let frame {
                Image(uiImage: frame).resizable().scaledToFit()
            } else if let chapter, item.chapters.indices.contains(chapter.index),
                      let tag = item.chapters[chapter.index].imageTag, let account = app.account {
                ArtworkImage(url: app.client?.chapterImageURL(account: account, itemID: item.id, index: chapter.index, tag: tag))
            } else { Color.clear }
        }
        .task(id: "\(item.id)-\(id ?? "")-\(tile?.sheet ?? -1)-\(tile?.column ?? -1)-\(tile?.row ?? -1)") {
            frame = nil
            guard let tile, let id, let client = app.client, let account = app.account,
                  let url = client.trickplaySheetURL(account: account, itemID: item.id, mediaSourceID: id,
                                                      width: tile.info.width, sheet: tile.sheet) else { return }
            let image = await TrickplayFrames.shared.frame(url: url, tile: tile, account: account, client: client)
            if !Task.isCancelled { frame = image }
        }
        .clipped().accessibilityHidden(true)
    }
}

#if os(iOS)
private struct SeekPicture: View {
    @ObservedObject var controller: PlaybackController
    let seconds: Double
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.verticalSizeClass) private var heightClass
    var body: some View {
        let chapter = controller.chapter(at: seconds)
        VStack(spacing: 4) {
            if heightClass != .compact || !typeSize.isAccessibilitySize,
               !controller.item.trickplay.isEmpty || chapter.map({ controller.item.chapterArtSource(at: $0.index) != .quietTile }) == true {
                ChapterPicture(item: controller.item, chapter: chapter, source: controller.source?.id, seconds: seconds)
                    .frame(width: 160, height: 90).clipShape(.rect(cornerRadius: 8))
            }
            Text(Format.clock(seconds)).monospacedDigit().bold()
            if let chapter { Text(chapter.name).lineLimit(2) }
        }
        .look(.small).padding(8).frame(maxWidth: 230)
        .background(.black.opacity(0.85), in: RoundedRectangle(cornerRadius: 12))
        .allowsHitTesting(false)
    }
}
#endif
