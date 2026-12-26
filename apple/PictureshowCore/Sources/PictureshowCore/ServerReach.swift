// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Why nothing comes from the server: it is there and slow, it can't be reached, or this device has no network.
public enum ServerReach: String, Equatable, Sendable {
    // Not shown: internal reach states for vectors.
    case answers = "Answers"
    // Not shown: internal reach states for vectors.
    case unreachable = "Unreachable"
    case noNetwork = "NoNetwork"
    /// AUTH-25: in this network another server has the address. The sign-in stays saved and wasn't sent.
    // Not shown: internal reach states for vectors.
    case another = "Another"

    public var lost: Bool { self != .answers }

    /// What one small question to the server showed. `connected`: it answered, or held the connection open until the time was up;
    /// one that takes the connection and drops it did neither. A connection counts for more than what the system says about its
    /// networks; a proxy without its server is none.
    public static func classify(connected: Bool, status: Int?, network: Bool) -> ServerReach {
        if connected && !PlaybackReconnect.unanswered(network: false, status: status) { return .answers }
        if connected || network { return .unreachable }
        return .noNetwork
    }

    private static func isServerId(_ trimmed: String) -> Bool {
        let id = trimmed.filter { $0 != "-" }
        return id.count >= 12 && id.allSatisfy(\.isHexDigit) && id.contains(where: \.isNumber)
    }

    /// A server's name inside a sentence. One nobody chose (a container id) says nothing to a viewer, so it reads "your server".
    public static func spokenServerName(_ name: String?) -> String {
        let trimmed = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        // Not shown: English-only helper; sentences use cantReachServer.
        if trimmed.isEmpty { return "the server" }
        // Not shown: English-only helper; sentences use cantReachServer.
        return isServerId(trimmed) ? "your server" : trimmed
    }

    private static func cantReachServer(_ name: String?) -> String {
        let trimmed = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return tr("Can't reach the server.") }
        if isServerId(trimmed) { return tr("Can't reach your server.") }
        return tr("Can't reach {server}.", ["server": trimmed])
    }

    private static func noNetworkText(device: String) -> String {
        if device == "this TV" { return tr("This TV has no network connection.") }
        if device == "this phone" { return tr("This phone has no network connection.") }
        if device == "this tablet" { return tr("This tablet has no network connection.") }
        if device == "this computer" { return tr("This computer has no network connection.") }
        if device == "this browser" { return tr("This browser has no network connection.") }
        if device == "this device" { return tr("This device has no network connection.") }
        if device == "this Apple TV" { return tr("This Apple TV has no network connection.") }
        if device == "this iPhone" { return tr("This iPhone has no network connection.") }
        if device == "this iPad" { return tr("This iPad has no network connection.") }
        let subject = device.isEmpty ? "" : device.prefix(1).uppercased() + device.dropFirst()
        return tr("{device} has no network connection.", ["device": subject])
    }

    /// Lead sentence shared by Home, Libraries and the player.
    public func lead(device: String = ConversionNotice.defaultDevice, serverName: String?) -> String {
        switch self {
        case .answers: return tr("The server is slow to answer.")
        case .unreachable: return Self.cantReachServer(serverName)
        case .noNetwork: return Self.noNetworkText(device: device)
        case .another: return tr("Another server is using your server's address on this network.")
        }
    }

    /// PLAY-66: what the player says while it waits for the server, or has failed for want of it.
    /// Nil leaves the player's own words, as for a failure the server had its say in.
    public func playbackText(failed: Bool, played: Bool, watching: Bool, device: String, serverName: String?) -> String? {
        if !lost { return failed ? nil : sentences([lead(device: device, serverName: serverName), tr("Still trying…")]) }
        if !watching { return lead(device: device, serverName: serverName) }
        if self == .another {
            return sentences([
                lead(device: device, serverName: serverName),
                played ? tr("Playback continues when your server is back.") : tr("Playback starts when your server is back.")
            ])
        }
        return sentences([
            lead(device: device, serverName: serverName),
            played ? tr("Playback continues when it's back.") : tr("Playback starts when it's back.")
        ])
    }
}
