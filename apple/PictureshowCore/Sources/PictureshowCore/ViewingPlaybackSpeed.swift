// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// One viewing, including replacement decoders. A SyncPlay correction changes
/// the rate sent to the output while preserving the viewer's selection.
public struct ViewingPlaybackSpeed: Sendable {
    public private(set) var viewerSpeed: Double = 1
    public private(set) var nativeRate: Double = 1
    public private(set) var message: String?
    public private(set) var encodedAudio: Bool?
    private var temporaryRate: Double?
    public init() {}

    public var pcmObserved: Bool { encodedAudio == false }

    /// A grouped transport may intercept a speed request. Output maintenance
    /// must bypass that transport even when it reapplies the same rate.
    public mutating func select(_ speed: Double, requestGroupChange: () -> Bool = { false }) {
        guard PlaybackSpeeds.canApply(speed, encodedOutput: encodedAudio == true) else { return }
        viewerSpeed = speed
        message = encodedAudio == true ? PlaybackSpeeds.unsupportedOutputNotice : nil
        if !requestGroupChange() { apply() }
    }

    public mutating func audioOutput(encoded: Bool) {
        encodedAudio = encoded
        if encoded { viewerSpeed = 1 }
        message = encoded ? PlaybackSpeeds.unsupportedOutputNotice : nil
        apply()
    }

    public mutating func syncRate(_ speed: Double) {
        temporaryRate = speed
        apply()
    }

    public mutating func endSyncRate() {
        guard temporaryRate != nil else { return }
        temporaryRate = nil
        apply()
    }

    public mutating func apply(canChangeSpeed: Bool = true) {
        guard canChangeSpeed else {
            viewerSpeed = 1
            message = tr("This player cannot change playback speed.")
            return
        }
        nativeRate = encodedAudio == true ? 1 : temporaryRate ?? viewerSpeed
    }

    public mutating func observed(_ speed: Double, current: Double? = nil) {
        guard speed == (current ?? speed), temporaryRate == nil else { return }
        nativeRate = speed
        if speed != viewerSpeed {
            viewerSpeed = speed
            message = tr("The current audio output adjusted playback speed to {speed}.", ["speed": PlaybackSpeeds.label(speed)])
        }
    }
}
