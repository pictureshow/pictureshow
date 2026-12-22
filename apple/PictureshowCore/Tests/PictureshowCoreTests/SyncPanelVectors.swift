// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

enum SyncPanelVectors {
    typealias Object = [String: Any]
    static func run(_ suite: String, profile: String?, input i: Object) throws -> Any {
        func read<T>(_ key: String) throws -> T { try XCTUnwrap(i[key] as? T) }
        switch (suite, profile) {
        case ("sync-phone-quality-cue", _): return try QualityCueVectors.run(i, profile: profile)
        case ("sync-phone-remote-search", "deliberate-keyboard-submit"),
             ("sync-phone-remote-search", "search-feedback-geometry"):
            let target: Object = ["session": try read("session") as String, "device": "", "name": try read("deviceName") as String,
                                  "commands": try read("commands") as [String]]
            var entry = RemoteTextEntry(), requests: [Object] = []
            let status = i["gatewayStatus"] as? Int ?? 204
            let invalid = String(repeating: "a", count: try read("invalidLength"))
            for draft in [try read("validText") as String, invalid] {
                entry.text = draft
                try entry.submit(ready: true, target: target) { requests.append($0); return (200..<300).contains(status) }
            }
            let request = try XCTUnwrap(requests.first), body = try XCTUnwrap(request["body"] as? Object)
            var result: Object = ["requests": requests.count, "requestMethod": try XCTUnwrap(request["method"]),
                                  "requestPath": try XCTUnwrap(request["path"]), "requestName": try XCTUnwrap(body["Name"]),
                                  "validationText": try XCTUnwrap(entry.validationText), "validationLiveRegion": try XCTUnwrap(entry.liveRegion)]
            if profile == "deliberate-keyboard-submit" { result["keyboardAction"] = entry.keyboardAction }
            return result
        case ("sync-phone-remote-chrome", nil):
            let device: String = try read("deviceId")
            let identity = try RemoteDeviceIdentity(deviceID: device, name: read("deviceName"), duplicateName: read("duplicateName"),
                                                    viewerName: read("viewerName") as String, sameViewer: false)
            let picker = RemotePickerPresentation(mediaRequestPresent: false)
            XCTAssertEqual(picker.title, i["pickerTitle"] as? String)
            var picks: [String] = []
            picker.pick(session: device) { picks.append($0) }
            let target: Object = ["session": try XCTUnwrap(picks.first), "device": device, "name": try read("deviceName") as String,
                                  "commands": try read("remoteCommands") as [String]]
            let state = try RemoteReducers.reduce(suite: "remote-reconnect", operation: "controller",
                state: ["server": "s", "viewer": "v"], event: ["op": "attach", "target": target])
            XCTAssertEqual(state["phase"] as? String, "attached")
            let effects = [state["effect"] as? String].compactMap { $0 }.filter { $0 != "none" }
            return ["deviceLabel": identity.label, "signedInText": try XCTUnwrap(identity.signedInText),
                    "picks": picks.count, "remoteRequests": effects.count] as Object
        case ("sync-tv-attention", "chooser-cold-empty-transition"):
            struct State: Decodable {
                let busy, policyKnown: Bool
                let groups: [String]
                let policy: String?
            }
            func state(_ key: String) throws -> State {
                try JSONDecoder().decode(State.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(i[key])))
            }
            let before = try state("before")
            var focus = SyncChooserFocus(policyKnown: before.policyKnown, busy: before.busy, accessAllowed: false,
                                         groupCount: before.groups.count, canCreate: false)
            var actions: [String] = []
            for event in try read("events") as [String] {
                switch event {
                case "DirectionDown": focus.handle(.move) { action, _ in actions.append(action) }
                case "AccessAllowedEmpty":
                    let next = try state("after")
                    let list = SyncPresentation.groupList(accessAllowed: true, policy: next.policy ?? "",
                        busy: next.busy, failed: false, count: next.groups.count)
                    focus.update(policyKnown: next.policyKnown, busy: next.busy, groupCount: next.groups.count, canCreate: list.canCreate)
                default: throw ClientError.invalidResponse
                }
            }
            return ["focusedTarget": focus.target.rawValue, "implicitKeyboardRequested": focus.keyboardRequested,
                    "sharedActions": actions] as Object
        case ("sync-tv-structure-discovery", "settings-secondary-navigation"):
            let page = PlaybackSettingsPage(television: i["platform"] as? String == "tv")
            let section = try XCTUnwrap(page.section(containing: "settings:syncplay"))
            let tags = section.rows.map(\.id)
            let start = try XCTUnwrap(tags.firstIndex(of: "settings:syncplay"))
            return ["sectionHeading": section.title, "rowTag": tags[start], "nextTag": try XCTUnwrap(tags.dropFirst(start + 1).first),
                    "followingTags": Array(tags.dropFirst(start + 2)), "presentation": section.presentation] as Object
        case ("sync-tv-structure-discovery", "joined-setting-scope"):
            let transport = try SyncGroupTransport(usable: true, entries: read("queueEntries"), navigation: nil, phase: read("phase"))
            let settings = try SyncPanelSettings(tv: i["platform"] as? String == "tv", queueEntries: read("queueEntries"))
            return ["personalHeading": settings.personal.heading, "personalScopeContains": settings.personal.explanation,
                    "groupHeading": settings.group.heading, "groupScopeContains": settings.group.explanation,
                    "readingOrder": settings.readingOrder.map(\.rawValue),
                    "firstUsefulFocus": try XCTUnwrap(transport.firstUsefulFocus),
                    "groupContextVisible": settings.playbackContext != nil] as Object
        case ("sync-tv-structure-discovery", "empty-transport-lifecycle"):
            let empty = try SyncGroupTransport(usable: true, entries: read("queueEntries"), navigation: nil, phase: read("phase"))
            let playing = try SyncGroupTransport(usable: true, entries: 1, navigation: nil, phase: read("nonemptyPhase"))
            var result: Object = ["nonemptyActions": playing.actions.map(\.rawValue),
                                  "emptyAbsentActions": SyncGroupTransport.Action.allCases.filter { !empty.actions.contains($0) }.map(\.rawValue),
                                  "nonemptyEnabledActions": playing.enabledActions.map(\.rawValue)]
            if i["platform"] as? String == "tv" { result["emptyUsefulFocus"] = empty.firstUsefulFocus }
            return result
        default: throw ClientError.invalidResponse
        }
    }
}
