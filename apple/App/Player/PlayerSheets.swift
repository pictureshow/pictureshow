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
    let lock: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            SettingsPage(title: tr("Options")) {
                SettingsBlock {
                    if !controller.grouped, !controller.isLive {
                        // For translators: how fast the video plays.
                        SettingsChoice(tr("Speed"), selection: Binding(get: { controller.speed }, set: controller.setSpeed),
                                       options: PlaybackSpeeds.choices.map { ($0, $0 == 1 ? trIn("speed", "Normal") : PlaybackSpeeds.label($0)) })
                    }
                    if !controller.isLive, controller.local == nil {
                        SettingsChoice(tr("Quality"), note: controller.lowered, selection: Binding(get: { controller.quality.overrideMbps }, set: controller.setQuality),
                                       options: PlaybackQuality.choices.map { ($0, PlaybackQuality.choiceLabel($0)) })
                    }
                    if !controller.grouped {
                        SettingsChoice(tr("Sleep timer"), note: controller.timerCaption, selection: Binding(get: { controller.sleepTimer.choice }, set: controller.setTimer),
                                       options: controller.timerChoices.map { ($0, $0.label(movie: controller.item.type == "Movie")) })
                    }
                    if let strip = controller.strip, strip != .chapters {
                        let stripTitle = strip == .titles
                            // For translators: the movies or episodes in the list being played.
                            ? tr("Titles")
                            : tr("Episodes")
                        SettingsLink(stripTitle, value: controller.stripTitles.name) { PlayerTitles(controller: controller) { dismiss() } }
                    }
                    if !controller.chapters.isEmpty {
                        // For translators: the parts a film is divided into.
                        SettingsLink(tr("Chapters"), value: controller.chapter(at: controller.position)?.name) {
                            PlayerChapters(controller: controller) { dismiss() }
                        }
                    }
                    if zoom.offered {
                        // PLAY-63: Android's Zoom row, which says how it stands now.
                        SettingsButton(
                            // For translators: enlarges the picture to cut off black bars that are part of the video.
                            tr("Zoom"),
                            // For translators: enlarges the picture to cut off black bars that are part of the video.
                            value: zoom.zoomed ? tr("Zoomed to picture") : tr("Whole frame"),
                            note: zoom.zoomed ? tr("Show the whole frame.") : tr("Fill the screen with the picture.")
                        ) { zoom.toggle() }
                            .accessibilityIdentifier("player-picture-zoom")
                    }
                    if let pictureInPicture {
                        SettingsButton(tr("Picture in picture")) { dismiss(); pictureInPicture() }.accessibilityIdentifier("player-pip")
                    }
                    // For translators: keeps touches on the picture from doing anything.
                    SettingsButton(tr("Lock controls")) { dismiss(); lock() }.accessibilityIdentifier("player-lock")
                    SettingsLink(tr("Playback info"), note: reason ?? controller.methodDescription.nilIfBlank) { PlayerInfo(controller: controller, reason: reason) }
                    if let watchTogether { SettingsButton(tr("Watch together"), value: controller.app.syncPlay.groupName) { dismiss(); watchTogether() } }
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
        return ConversionNotice.of(decision, subtitleIndex: decision.subtitleIndex ?? -1, device: DeviceIdentity.name, plays: .device)?.reason
            ?? (decision.copiesPicture ? nil : tr("Your server is converting this video."))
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
                                if place == shown.now { Image(systemName: "speaker.wave.2.fill").look(.note).foregroundStyle(Theme.amber).accessibilityLabel(tr("Playing now")) }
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
        // For translators: the parts a film is divided into.
        SettingsPage(title: tr("Chapters")) {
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
                            if chapter.index == now { Image(systemName: "speaker.wave.2.fill").look(.note).foregroundStyle(Theme.amber).accessibilityLabel(tr("Playing now")) }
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
        SettingsPage(title: tr("Playback info")) {
            SettingsBlock {
                SettingsFact(tr("How it plays"), controller.methodDescription.nilIfBlank ?? tr("From this device"))
                // For translators: heading beside the reason the server is converting the video.
                if let reason { SettingsFact(tr("Why"), reason) }
                if let fix = controller.decision.flatMap({ ConversionNotice.of($0, subtitleIndex: $0.subtitleIndex ?? -1, device: DeviceIdentity.name, plays: .device) })?.fix.nilIfBlank { SettingsFact(tr("How to avoid it"), fix) }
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
                        SettingsPage(title: tr("Audio & subtitles")) { audio }
                        SettingsPage(title: tr("Audio & subtitles")) { subtitles }
                    }
                    .environment(\.nameInBar, true)
                } else {
                    SettingsPage(title: tr("Audio & subtitles")) { audio; subtitles }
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
        SettingsBlock(tr("Audio")) {
            let tracks = controller.audioStreams
            // Not shown: Jellyfin stream type.
            let audioRows = controller.rows("Audio")
            if tracks.count > 1 {
                SettingsOptionRows(selection: Binding(get: { controller.selectedAudio ?? -1 }, set: { controller.selectAudio($0) }),
                                   options: audioRows.map { ($0.index, $0.label) }, closes: false)
            } else if let only = audioRows.first {
                HStack { Text(only.label); Spacer(); Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.amber) }
            } else {
                // PLAY-08: say there is nothing to pick rather than leave the viewer looking for it.
                // Not shown: Jellyfin stream type.
                let emptyAudio = TrackMenuNotice.empty(type: "Audio", tracks: tracks.count)
                SettingsNote(emptyAudio ?? tr("No audio tracks."))
            }
        }
    }

    @ViewBuilder private var subtitles: some View {
        SettingsBlock(tr("Subtitles")) {
            // Not shown: Jellyfin stream type.
            if let notice = TrackMenuNotice.empty(type: "Subtitle", tracks: controller.subtitleStreams.count) {
                SettingsNote(notice)
            } else {
                // Not shown: Jellyfin stream type.
                let subtitleRows = controller.rows("Subtitle")
                SettingsOptionRows(selection: Binding(get: { controller.selectedSubtitle }, set: { controller.selectSubtitle($0) }),
                                   options: subtitleRows.map { ($0.index, $0.label) }, closes: false)
            }
        }
        SettingsBlock {
            switch controller.subtitleTimingOffer {
            case .none: EmptyView()
            case .burnedIn: SettingsNote(SubtitleTiming.burnedIn)
            case .adjustable: delay
            }
            SettingsLink(tr("Subtitle size and look")) { SubtitleLook().onDisappear { controller.subtitleLookChanged() } }
            if controller.subtitleDownloadTarget.playable { SettingsButton(tr("Find subtitles")) { dismiss(); findSubtitles() } }
        }
    }

    /// PLAY-11: one line under the list; Reset only when there is something to undo.
    private var delay: some View {
        let ms = controller.subtitleDelayMs
        return HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 3) {
                Text(tr("Subtitle delay"))
                Text(ms == 0 ? SubtitleTiming.help : sentences(["\(Self.words(ms)).", SubtitleTiming.help])).look(.note).foregroundStyle(Theme.muted)
            }
            Spacer(minLength: 8)
            if ms != 0 { Button(tr("Reset")) { controller.adjustSubtitleTiming(0) }.look(.facts).padding(.trailing, 4) }
            step("minus", trIn("subtitle timing", "Earlier"), -1, ms)
            // For translators: the subtitles are shown exactly when the file says.
            Text(ms == 0 ? tr("In sync") : Self.words(ms)).look(.facts, digits: true).frame(minWidth: 62)
            step("plus", trIn("subtitle timing", "Later"), 1, ms)
        }
        .buttonStyle(.borderless)
        .accessibilityElement(children: .contain)
    }

    private static func words(_ ms: Int) -> String {
        let value = (ms < 0 ? "-" : "+") + decimal(abs(Double(ms)) / 1000, places: 1, fixed: true)
        // For translators: a delay in seconds, with its sign: "+0.5 s".
        return tr("{n} s", ["n": value])
    }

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
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tr("Done"), action: close) } }
    }
}
/// Half the screen, or all of it on a phone held sideways, where half would show three rows and hide the rest.
private struct PlayerSheetHeight: ViewModifier {
    @Environment(\.verticalSizeClass) private var height
    func body(content: Content) -> some View { content.presentationDetents(height == .compact ? [.large] : [.medium, .large]) }
}
#endif
