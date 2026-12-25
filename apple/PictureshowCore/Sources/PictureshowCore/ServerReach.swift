// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Why nothing comes from the server: it is there and slow, it can't be reached, or this device has no network.
public enum ServerReach: String, Equatable, Sendable {
    case answers = "Answers"
    case unreachable = "Unreachable"
    case noNetwork = "NoNetwork"

    public var lost: Bool { self != .answers }

    /// What one small question to the server showed. `connected`: it answered, or held the connection open until the time was up;
    /// one that takes the connection and drops it did neither. A connection counts for more than what the system says about its
    /// networks; a proxy without its server is none.
    public static func classify(connected: Bool, status: Int?, network: Bool) -> ServerReach {
        if connected && !PlaybackReconnect.unanswered(network: false, status: status) { return .answers }
        if connected || network { return .unreachable }
        return .noNetwork
    }

    /// A server's name inside a sentence. One nobody chose (a container id) says nothing to a viewer, so it reads "your server".
    public static func spokenServerName(_ name: String?) -> String {
        let trimmed = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let id = trimmed.filter { $0 != "-" }
        let machine = id.count >= 12 && id.allSatisfy(\.isHexDigit) && id.contains(where: \.isNumber)
        return trimmed.isEmpty ? "the server" : (machine ? "your server" : trimmed)
    }

    /// Lead sentence shared by Home, Libraries and the player.
    public func lead(device: String = "this device", serverName: String?) -> String {
        switch self {
        case .answers: return "The server is slow to answer."
        case .unreachable: return "Can't reach \(Self.spokenServerName(serverName))."
        case .noNetwork:
            let subject = device.isEmpty ? "" : device.prefix(1).uppercased() + device.dropFirst()
            return "\(subject) has no network connection."
        }
    }

    /// PLAY-66: what the player says while it waits for the server, or has failed for want of it.
    /// Nil leaves the player's own words, as for a failure the server had its say in.
    public func playbackText(failed: Bool, played: Bool, watching: Bool, device: String, serverName: String?) -> String? {
        if !lost { return failed ? nil : "\(lead(device: device, serverName: serverName)) Still trying…" }
        if !watching { return lead(device: device, serverName: serverName) }
        return "\(lead(device: device, serverName: serverName)) Playback \(played ? "continues" : "starts") when it's back."
    }
}
