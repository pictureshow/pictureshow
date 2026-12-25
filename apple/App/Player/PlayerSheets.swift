// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import SwiftUI
import PictureshowCore

/// The player's two sheets on iPhone and iPad, with the same names and rows as everywhere else: what you hear and read,
/// and everything else.
enum PlayerSheet: String, Identifiable {
    case tracks, options
    var id: String { rawValue }
}

/// Speed, quality, sleep timer, chapters, zoom, picture in picture and how the video plays. Each row shows its value.
struct PlayerOptionsSheet: View {
    @ObservedObject var controller: PlaybackController
    @ObservedObject var zoom: PictureZoomModel
    /// Nil while the window can't open.
    let pictureInPicture: (() -> Void)?
    let watchTogether: (() -> Void)?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            SettingsPage(title: "Options") {
                SettingsBlock {
                    if !controller.grouped, !controller.isLive {
                        SettingsChoice("Speed", selection: Binding(get: { controller.speed }, set: controller.setSpeed),
                                       options: PlaybackSpeeds.choices.map { ($0, $0 == 1 ? "Normal" : PlaybackSpeeds.label($0)) })
                    }
                    if !controller.isLive, controller.local == nil {
                        SettingsChoice("Quality", note: controller.lowered, selection: Binding(get: { controller.quality.overrideMbps }, set: controller.setQuality),
                                       options: PlaybackQuality.choices.map { ($0, PlaybackQuality.choiceLabel($0)) })
                    }
                    if !controller.grouped {
                        SettingsChoice("Sleep timer", note: controller.timerCaption, selection: Binding(get: { controller.sleepTimer.choice }, set: controller.setTimer),
                                       options: controller.timerChoices.map { ($0, $0.label(movie: controller.item.type == "Movie")) })
                    }
                    if let strip = controller.strip, strip != .chapters {
                        SettingsLink(strip.rawValue, value: controller.stripTitles.name) { PlayerTitles(controller: controller) { dismiss() } }
                    }
                    if !controller.chapters.isEmpty {
                        SettingsLink("Chapters", value: controller.chapter(at: controller.position)?.name) {
                            PlayerChapters(controller: controller) { dismiss() }
                        }
                    }
                    if zoom.offered {
                        // PLAY-63: Android's Zoom row, which says how it stands now.
                        SettingsButton("Zoom", value: zoom.zoomed ? "Zoomed to picture" : "Whole frame", note: zoom.zoomed ? "Show the whole frame." : "Fill the screen with the picture.") { zoom.toggle() }
                            .accessibilityIdentifier("player-picture-zoom")
                    }
                    if let pictureInPicture {
                        SettingsButton("Picture in picture") { dismiss(); pictureInPicture() }.accessibilityIdentifier("player-pip")
                    }
                    SettingsLink("Playback info", note: reason ?? controller.methodDescription.nilIfBlank) { PlayerInfo(controller: controller, reason: reason) }
                    if let watchTogether { SettingsButton("Watch together", value: controller.app.syncPlay.groupName) { dismiss(); watchTogether() } }
                }
            }
            .playerSheet { dismiss() }
        }
        .environment(\.playingBarsHeight, 0)
        .environmentObject(controller.app)
        .preferredColorScheme(.dark)
        .modifier(PlayerSheetHeight())
    }

    /// Why the server is converting, in a line, whatever the reason.
    private var reason: String? {
        guard let decision = controller.decision, decision.method == .transcode else { return nil }
        return ConversionNotice.of(decision, subtitleIndex: decision.subtitleIndex ?? -1, device: DeviceIdentity.name)?.reason
            ?? "Your server is converting this video."
    }
}

/// PLAY-67: the season's episodes, or the list's titles, opened on the one playing.
private struct PlayerTitles: View {
    @ObservedObject var controller: PlaybackController
    let done: () -> Void

    var body: some View {
        let shown = controller.stripTitles
        ScrollViewReader { scroll in
            SettingsPage(title: shown.name) {
                SettingsBlock {
                    ForEach(Array(shown.titles.enumerated()), id: \.offset) { place, item in
                        Button { controller.pick(place); done() } label: {
                            HStack(spacing: 14) {
                                StripPicture(item: item, width: 112).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                SettingsRowText(title: StripPicture.title(item), note: StripPicture.detail(item))
                                Spacer(minLength: 0)
                                if place == shown.now { Image(systemName: "speaker.wave.2.fill").look(.note).foregroundStyle(Theme.amber).accessibilityLabel("Playing now") }
                            }
                            .contentShape(Rectangle())
                        }
                        .foregroundStyle(.primary).id(place)
                    }
                }
            }
            .onChange(of: shown.titles.count, initial: true) { if let now = shown.now { scroll.scrollTo(now, anchor: .center) } }
        }
        .navigationBarTitleDisplayMode(.inline)
        .task { await controller.readStrip() }
    }
}

private struct PlayerChapters: View {
    @ObservedObject var controller: PlaybackController
    let done: () -> Void

    var body: some View {
        let now = controller.chapter(at: controller.position)?.index
        SettingsPage(title: "Chapters") {
            SettingsBlock {
                ForEach(controller.chapters, id: \.index) { chapter in
                    Button { controller.seek(to: Ticks.seconds(chapter.startTicks)); done() } label: {
                        HStack(spacing: 14) {
                            if !controller.item.chapterRowTimesOnly {
                                ChapterPicture(item: controller.item, chapter: chapter, source: controller.source?.id, seconds: Ticks.seconds(chapter.startTicks))
                                    .frame(width: 112, height: 63).background(Theme.surface).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                            }
                            SettingsRowText(title: chapter.name, note: chapter.start)
                            Spacer(minLength: 0)
                            if chapter.index == now { Image(systemName: "speaker.wave.2.fill").look(.note).foregroundStyle(Theme.amber).accessibilityLabel("Playing now") }
                        }
                        .contentShape(Rectangle())
                    }
                    .foregroundStyle(.primary)
                }
            }
        }
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct PlayerInfo: View {
    @ObservedObject var controller: PlaybackController
    let reason: String?

    var body: some View {
        SettingsPage(title: "Playback info") {
            SettingsBlock {
                SettingsFact("How it plays", controller.methodDescription.nilIfBlank ?? "From this device")
                if let reason { SettingsFact("Why", reason) }
                if let fix = controller.decision.flatMap({ ConversionNotice.of($0, subtitleIndex: $0.subtitleIndex ?? -1, device: DeviceIdentity.name) })?.fix { SettingsFact("How to avoid it", fix) }
            }
            if let source = controller.source {
                FileFacts(item: Self.showing(source, controller.item))
            }
        }
        .navigationBarTitleDisplayMode(.inline)
    }

    /// The facts of the version that is playing.
    private static func showing(_ source: MediaSource, _ item: MediaItem) -> MediaItem {
        var copy = item
        copy.mediaSources = [source]
        return copy
    }
}

/// Audio and subtitle tracks, subtitle delay and look, and finding more subtitles. Side by side where there is width.
struct PlayerTracksSheet: View {
    @ObservedObject var controller: PlaybackController
    let findSubtitles: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            GeometryReader { box in
                if box.size.width >= 620 {
                    HStack(spacing: 0) {
                        SettingsPage(title: "Audio & subtitles") { audio }
                        SettingsPage(title: "Audio & subtitles") { subtitles }
                    }
                } else {
                    SettingsPage(title: "Audio & subtitles") { audio; subtitles }
                }
            }
            .background(Theme.background)
            .playerSheet { dismiss() }
        }
        .environment(\.playingBarsHeight, 0)
        .environmentObject(controller.app)
        .preferredColorScheme(.dark)
        .modifier(PlayerSheetHeight())
        .presentationSizing(.page)
    }

    private var audio: some View {
        SettingsBlock("Audio") {
            let tracks = controller.audioStreams
            if tracks.count > 1 {
                SettingsOptionRows(selection: Binding(get: { controller.selectedAudio ?? -1 }, set: { controller.selectAudio($0) }),
                                   options: controller.rows("Audio").map { ($0.index, $0.label) }, closes: false)
            } else if let only = controller.rows("Audio").first {
                HStack { Text(only.label); Spacer(); Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.amber) }
            } else {
                // PLAY-08: say there is nothing to pick rather than leave the viewer looking for it.
                SettingsNote(TrackMenuNotice.empty(type: "Audio", tracks: tracks.count) ?? "No audio tracks.")
            }
        }
    }

    @ViewBuilder private var subtitles: some View {
        SettingsBlock("Subtitles") {
            if let notice = TrackMenuNotice.empty(type: "Subtitle", tracks: controller.subtitleStreams.count) {
                SettingsNote(notice)
            } else {
                SettingsOptionRows(selection: Binding(get: { controller.selectedSubtitle }, set: { controller.selectSubtitle($0) }),
                                   options: controller.rows("Subtitle").map { ($0.index, $0.label) }, closes: false)
            }
        }
        SettingsBlock {
            switch controller.subtitleTimingOffer {
            case .none: EmptyView()
            case .burnedIn: SettingsNote(SubtitleTiming.burnedIn)
            case .adjustable: delay
            }
            SettingsLink("Subtitle size and look") { SubtitleLook().onDisappear { controller.subtitleLookChanged() } }
            if controller.subtitleDownloadTarget.playable { SettingsButton("Find subtitles") { dismiss(); findSubtitles() } }
        }
    }

    /// PLAY-11: one line under the list; Reset only when there is something to undo.
    private var delay: some View {
        let ms = controller.subtitleDelayMs
        return HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 3) {
                Text("Subtitle delay")
                Text(ms == 0 ? SubtitleTiming.help : "\(Self.words(ms)). \(SubtitleTiming.help)").look(.note).foregroundStyle(Theme.muted)
            }
            Spacer(minLength: 8)
            if ms != 0 { Button("Reset") { controller.adjustSubtitleTiming(0) }.look(.facts).padding(.trailing, 4) }
            step("minus", "Earlier", -1, ms)
            Text(ms == 0 ? "In sync" : Self.words(ms)).look(.facts, digits: true).frame(minWidth: 62)
            step("plus", "Later", 1, ms)
        }
        .buttonStyle(.borderless)
        .accessibilityElement(children: .contain)
    }

    private static func words(_ ms: Int) -> String { String(format: "%+.1f s", Double(ms) / 1000) }

    private func step(_ symbol: String, _ name: String, _ by: Int, _ ms: Int) -> some View {
        Button { controller.adjustSubtitleTiming(by) } label: {
            Image(systemName: symbol).look(.button).frame(width: 40, height: 40).background(Circle().fill(Theme.surface))
        }
        .disabled(!SubtitleTiming.canStep(ms, by: by))
        .accessibilityLabel(name)
    }
}

private extension View {
    func playerSheet(_ close: @escaping () -> Void) -> some View {
        navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", action: close) } }
    }
}
/// Half the screen, or all of it on a phone held sideways, where half would show three rows and hide the rest.
private struct PlayerSheetHeight: ViewModifier {
    @Environment(\.verticalSizeClass) private var height
    func body(content: Content) -> some View { content.presentationDetents(height == .compact ? [.large] : [.medium, .large]) }
}
#endif
