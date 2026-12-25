// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct RemoteDeviceIdentity: Sendable {
    public let label: String
    public let signedInText: String?

    public init(deviceID: String, name: String, duplicateName: Bool, viewerName: String?, sameViewer: Bool) {
        label = duplicateName ? "\(name) (\(deviceID.suffix(4)))" : name
        signedInText = viewerName.flatMap {
            sameViewer || $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : tr("Signed in as {user}", ["user": $0])
        }
    }
}

public struct RemoteTextEntry {
    public var keyboardAction: String { tr("Send") }
    public var helper: String { tr("Works when the TV has its search screen open. Passwords can't be typed from here.") }
    public private(set) var validationText: String?
    public var liveRegion: String? { validationText == nil ? nil : "polite" }
    public var text = "" { didSet { validationText = nil } }

    public init() {}

    /// Both the keyboard action and the submit button use this path. A rejected
    /// command leaves the text intact for correction. Clear only on acceptance.
    public mutating func submit(ready: Bool, target: [String: Any], send: ([String: Any]) -> Bool) throws {
        guard ready, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        let result = try RemoteReducers.request(target: target, command: ["op": "text", "text": text])
        if let request = result["request"] as? [String: Any], send(request) {
            text = ""
        } else {
            validationText = trn(256, "That can't be sent. Use up to {n} character on one line.", "That can't be sent. Use up to {n} characters on one line.")
        }
    }
}
