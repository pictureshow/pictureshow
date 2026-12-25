// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Start on Refresh while permissions load. Promote an untouched, empty chooser
/// to the name editor exactly once. Focus alone never opens the keyboard.
public struct SyncChooserFocus: Sendable {
    public enum Target: String, Sendable { case refresh, join, name }
    public private(set) var target: Target
    public private(set) var keyboardRequested = false
    public enum Intent: Sendable {
        case move, edit, create(String), join(String)
    }
    public mutating func handle(_ intent: Intent, send: (String, String) -> Void) {
        switch intent {
        case .move: userInput()
        case .edit: userInput(editName: true)
        case .create(let name): if !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { send("create", name) }
        case .join(let id): send("join", id)
        }
    }
    private var settled: Bool
    private var moved = false

    public init(policyKnown: Bool, busy: Bool, accessAllowed: Bool, groupCount: Int, canCreate: Bool,
                departure: Bool = false) {
        settled = policyKnown && !busy
        if departure && canCreate { target = .name }
        else if busy || !accessAllowed { target = .refresh }
        else if groupCount > 0 { target = .join }
        else { target = canCreate ? .name : .refresh }
    }

    public mutating func userInput(editName: Bool = false) {
        moved = true
        keyboardRequested = editName && target == .name
    }

    public mutating func update(policyKnown: Bool, busy: Bool, groupCount: Int, canCreate: Bool) {
        guard !settled, policyKnown, !busy else { return }
        settled = true
        if !moved && groupCount == 0 && canCreate && target == .refresh { target = .name }
    }
}

extension SyncGroupTransport {
    public enum Action: String, CaseIterable, Sendable { case previous, play, pause, next }

    public var actions: [Action] {
        guard visible, let primary, let middle = Action(rawValue: primary) else { return [] }
        return [.previous, middle, .next]
    }

    public var enabledActions: [Action] {
        actions.filter {
            switch $0 {
            case .previous: return previousEnabled
            case .next: return nextEnabled
            case .play, .pause: return playEnabled
            }
        }
    }

    /// Capture the owner before disabling a button can clear TV focus.
    public func focus(after previous: SyncGroupTransport, focused: String, recovery: Bool) -> String {
        guard visible, !recovery, let primary else { return focused }
        if (focused == "next" && previous.nextEnabled && !nextEnabled)
            || (focused == "previous" && previous.previousEnabled && !previousEnabled) { return primary }
        return focused
    }

    public var firstUsefulFocus: String? { primary ?? "wait-setting" }
}

/// Heading and explanation travel with the controls they describe.
public struct SyncPanelSettings: Sendable {
    public struct Section: Sendable {
        public let heading, explanation: String
        public let controls: [String]
    }
    public enum Row: String, Sendable {
        case personalHeading, personalScope, wait, groupHeading, groupScope, repeatMode = "repeat", shuffle
    }
    public let readingOrder: [Row] = [.personalHeading, .personalScope, .wait, .groupHeading, .groupScope, .repeatMode, .shuffle]
    public let personal, group: Section
    public let playbackContext: String?

    public init(tv: Bool, queueEntries: Int) {
        personal = Section(heading: tr("Your settings"),
                           explanation: tv
                               ? tr("Choose whether the group waits for this TV.")
                               : tr("Choose whether the group waits for this device."),
                           controls: ["wait"])
        group = Section(heading: tr("Group playback"), explanation: tr("Changes here apply to everyone."),
                        controls: ["repeat", "shuffle"])
        playbackContext = tv && queueEntries > 0 ? tr("Playback and queue are shared.") : nil
    }
}
