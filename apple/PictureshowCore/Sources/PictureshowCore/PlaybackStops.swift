// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-20: leaving a player that never got going leaves the viewer's place alone. `PlayedClock` says what counts as started.
public enum PlaybackStops {
    /// A resume that lands this near the end can honestly finish without playing first.
    private static let endTicks: Int64 = 100_000_000
    /// A conversion can list one piece more than the server makes, so the last seconds of a title may go missing. In a short
    /// clip they would be most of it, so there it is a twentieth.
    private static let lastPieceTicks: Int64 = 300_000_000
    private static let lastPart: Int64 = 20

    /// Whether a viewing that is over tells the server where it stopped. One that never played has no place to tell: it
    /// was asked to start before the saved place or at zero, and a title the server knows no length for counts as watched
    /// on any stop. A failed stop changes nothing there, and a live one lets go of its tuner.
    public static func reports(started: Bool, failed: Bool, live: Bool) -> Bool { started || failed || live }

    /// Whether that stop says playback failed. The server keeps no place from such a stop, so a title that did play stops like
    /// any other. One the server knows no length for stays failed: any other stop would mark it watched.
    public static func failed(started: Bool, failed: Bool, live: Bool, runtimeTicks: Int64?) -> Bool {
        failed && (!started || live || (runtimeTicks ?? 0) <= 0)
    }

    /// The stream ended before anything of it played, short of the title's end: a cut-off file, not a finished viewing.
    public static func endedEarly(played: Bool, requestedTicks: Int64, runtimeTicks: Int64?) -> Bool {
        guard !played, requestedTicks > 0 else { return false }
        guard let runtimeTicks, runtimeTicks > 0 else { return true }
        return requestedTicks < runtimeTicks - endTicks
    }

    /// The connection was lost and the player, which can't tell, says the title ended: a failure at the place it played to,
    /// never a finished viewing.
    public static func brokeOff(cut: Bool, playedToTicks: Int64, runtimeTicks: Int64?) -> Bool {
        guard cut else { return false }
        guard let runtimeTicks, runtimeTicks > 0 else { return true }
        return playedToTicks < runtimeTicks - min(lastPieceTicks, runtimeTicks / lastPart)
    }
}

/// PLAY-20: a viewing has played once its picture or sound has really moved. Being ready isn't that: a title opened paused,
/// or sent away while it loaded, is ready too. Fed with the clock four times a second; only steps between two looks at a
/// playing clock count, and one longer than playback can make in that time is a seek.
public struct PlayedClock: Equatable, Sendable {
    private var atMs: Int64?
    private var movedMs: Int64 = 0
    public init() {}
    public var played: Bool { movedMs >= 250 }

    public func next(positionMs: Int64, playing: Bool) -> PlayedClock {
        var clock = self
        guard playing else { clock.atMs = nil; return clock }
        let step = atMs.map { positionMs - $0 } ?? 0
        if (1...2_000).contains(step) { clock.movedMs += step }
        clock.atMs = positionMs
        return clock
    }
}
