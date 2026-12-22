// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// Which tracks of this viewing the viewer chose (PLAY-20), and when a choice made while watching has proved to play
/// (PLAY-65). The server hears only of tracks somebody chose; one that came from a default plays the same and stays out
/// of its memory. A title with a choice of its own follows what is changed in the player, but only once that has played,
/// so a track that can't open never becomes what the next viewing opens with.
struct ViewerPicks {
    enum Kind { case audio, subtitle }
    /// How far playback moves on before a picked track counts as playing.
    static let played = 1.0

    private(set) var audio = false
    private(set) var subtitle = false
    /// The choice this title opened with; nil when nothing was picked on its page.
    private(set) var saved: PlayChoice?
    /// What was marked before a pick whose stream hasn't opened yet; it holds again if that one can't open.
    private var before: (audio: Bool, subtitle: Bool)?
    private var from: Double?

    init(_ saved: PlayChoice? = nil) {
        self.saved = saved
        audio = saved?.audioPicked ?? false
        subtitle = saved?.subtitlePicked ?? false
    }

    /// PLAY-31: a choice carried from the series' last episode is the viewer's too.
    mutating func carried(audio: Bool, subtitle: Bool) {
        if audio { self.audio = true }
        if subtitle { self.subtitle = true }
    }

    /// `reopens`: the track needs a new stream, and counts from where that one starts.
    mutating func pick(_ kind: Kind, at seconds: Double, reopens: Bool) {
        before = reopens ? before ?? (audio, subtitle) : nil
        if kind == .audio { audio = true } else { subtitle = true }
        from = reopens ? nil : seconds
    }

    mutating func opened(at seconds: Double) {
        guard before != nil else { return }
        before = nil; from = seconds
    }

    mutating func failed() {
        if let before { audio = before.audio; subtitle = before.subtitle }
        before = nil; from = nil
    }

    /// What to save now, once: the picked tracks have played, or the viewer left while they were playing.
    mutating func settled(at seconds: Double, leaving: Bool = false, source: MediaSource, audio index: Int?, subtitle subtitleIndex: Int) -> PlayChoice? {
        guard let from, leaving || abs(seconds - from) >= Self.played else { return nil }
        self.from = nil
        guard let before = saved else { return nil }
        let now = PlayChoices.of(source, audio: index, subtitle: subtitleIndex, versionPicked: before.versionPicked, audioPicked: audio, subtitlePicked: subtitle)
        saved = now
        return now
    }

    func reported(_ decision: PlayDecision) -> PlayDecision {
        var report = decision
        report.audioIndex = TrackSelectionReporting.index(selectedIndex: decision.audioIndex, chosenByViewer: audio)
        report.subtitleIndex = TrackSelectionReporting.index(selectedIndex: decision.subtitleIndex, chosenByViewer: subtitle)
        return report
    }
}
