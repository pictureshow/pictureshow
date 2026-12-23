// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension SeekSteps {
    /// `baseMs`, the viewer's own skip, is the first step and the floor of the others: holding never skips less than a press.
    public static func heldStepMs(heldMs: Int64, durationMs: Int64, baseMs: Int64 = 10_000) -> Int64 {
        let step: Int64
        switch heldMs {
        case ..<1500: step = baseMs
        case ..<3000: step = max(baseMs, 30_000)
        case ..<5000: step = max(baseMs, 60_000)
        default: step = 120_000
        }
        return durationMs > 0 ? min(step, max(baseMs, durationMs / 20)) : step
    }

    public static func allowRepeat(repeatCount: Int, lastStepAtMs: Int64?, eventTimeMs: Int64,
                                   minIntervalMs: Int64 = 100) -> Bool {
        guard repeatCount > 0, let lastStepAtMs else { return true }
        return eventTimeMs < lastStepAtMs || eventTimeMs &- lastStepAtMs >= minIntervalMs
    }
}

public enum TVPlayerBackAction: String, Sendable {
    case hideControls = "HideControls", exit = "Exit"
    public init(controlsVisible: Bool) { self = controlsVisible ? .hideControls : .exit }
}

/// A remote press can arrive through both the key handler and the system back action.
/// Consume at most one complementary event. Repeated presses on one path always count.
public struct BackPressGate: Sendable {
    public enum Path: String, Decodable, Sendable { case key = "Key", system = "System" }
    private var previous: Path?
    private var last: Int64 = 0
    private let windowMs: Int64
    public init(windowMs: Int64 = 250) { self.windowMs = windowMs }

    public mutating func admit(path: Path, nowMs: Int64) -> Bool {
        let elapsed = nowMs &- last
        if let previous, previous != path, elapsed >= 0, elapsed <= windowMs {
            self.previous = nil
            return false
        }
        previous = path
        last = nowMs
        return true
    }
}

extension PlaybackExtras {
    public static func nextEpisodeWillAutoAdvance(countdownSeconds: Int, syncParticipating: Bool,
        accessible: Bool, foreground: Bool, pauseLatched: Bool, deferred: Bool) -> Bool {
        countdownSeconds > 0 && !syncParticipating && !accessible && foreground && !pauseLatched && !deferred
    }

    public static func nextEpisodeCountdownProgress(remainingMs: Int64, totalMs: Int64) -> Float {
        totalMs > 0 ? min(1, Float(max(0, remainingMs)) / Float(totalMs)) : 0
    }
}

extension SyncPresentation {
    public enum GroupListState: String, Sendable {
        case hidden = "HIDDEN", loading = "LOADING", failed = "FAILED", empty = "EMPTY", groups = "GROUPS"
    }

    public static func groupList(accessAllowed: Bool, policy: String, busy: Bool, failed: Bool,
                                 count: Int) -> (state: GroupListState, canCreate: Bool) {
        let state: GroupListState
        if !accessAllowed { state = .hidden }
        else if busy { state = .loading }
        else if failed { state = .failed }
        else { state = count == 0 ? .empty : .groups }
        return (state, policy == "CreateAndJoinGroups" && state != .failed && state != .hidden)
    }
}
