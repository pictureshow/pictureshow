// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-20: leaving a player that never got going leaves the viewer's place alone.
public enum PlaybackStops {
    /// A resume that lands this near the end can honestly finish without playing first.
    private static let endTicks: Int64 = 100_000_000

    /// Whether a viewing that is over tells the server where it stopped. One that never played has no place to tell: it
    /// was asked to start before the saved place or at zero, and a title the server knows no length for counts as watched
    /// on any stop. A failed stop changes nothing there, and a live one lets go of its tuner.
    public static func reports(started: Bool, failed: Bool, live: Bool) -> Bool { started || failed || live }

    /// The stream ended before anything of it played, short of the title's end: a cut-off file, not a finished viewing.
    public static func endedEarly(played: Bool, requestedTicks: Int64, runtimeTicks: Int64?) -> Bool {
        guard !played, requestedTicks > 0 else { return false }
        guard let runtimeTicks, runtimeTicks > 0 else { return true }
        return requestedTicks < runtimeTicks - endTicks
    }
}
