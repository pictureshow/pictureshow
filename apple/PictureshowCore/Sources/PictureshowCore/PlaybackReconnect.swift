// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-66: a title that was playing when the server went quiet isn't over. The same file is asked for again at the place it
/// stopped, for as long as a router takes to restart.
public enum PlaybackReconnect {
    private static let quickTries = 14, allTries = 30

    /// How often in a row a broken stream is asked for again while the server itself answers; the next break is the file's fault.
    public static let streamBreaks = 3

    /// How long to wait before asking again when `tries` have come to nothing since it last played; nil when it is over: at
    /// once for a title that hasn't played and for a live channel, else after about five minutes.
    public static func waitMs(tries: Int, played: Bool, live: Bool) -> Int? {
        guard played, !live, tries < allTries else { return nil }
        switch tries {
        case 0: return 1_000
        case 1: return 2_000
        case 2: return 4_000
        case ..<quickTries: return 5_000
        default: return 15_000
        }
    }

    /// No answer at all, or a proxy saying that the server behind it gave none.
    public static func unanswered(network: Bool, status: Int?) -> Bool {
        guard let status else { return network }
        return (502...504).contains(status)
    }

    /// The same of an answer to the app's own request.
    public static func unanswered(_ error: Error) -> Bool {
        switch error as? ClientError {
        case .network?: return unanswered(network: true, status: nil)
        case .server(let status)?: return unanswered(network: false, status: status)
        default: return false
        }
    }

    /// The same of what the system's player says, which wraps the cause in errors of its own.
    public static func unansweredStream(_ error: Error?) -> Bool {
        var next = error as NSError?
        while let problem = next {
            // The player gave up on a piece the server was too slow with ("No response for media file").
            if problem.domain == "CoreMediaErrorDomain", problem.code == -12889 { return true }
            if problem.domain == NSURLErrorDomain { return unanswered(network: silence.contains(URLError.Code(rawValue: problem.code)), status: nil) }
            next = problem.userInfo[NSUnderlyingErrorKey] as? NSError
        }
        return false
    }
    private static let silence: Set<URLError.Code> = [.timedOut, .cannotFindHost, .cannotConnectToHost, .networkConnectionLost, .dnsLookupFailed,
                                                       .notConnectedToInternet, .internationalRoamingOff, .dataNotAllowed, .secureConnectionFailed]
}

extension JellyfinClient {
    /// Whether the server itself answers, asked with the smallest request it has.
    public func reached(_ server: Server) async -> Bool {
        do {
            _ = try await request(server: server, path: "System/Info/Public", timeout: 5)
            return true
        } catch { return !PlaybackReconnect.unanswered(error) }
    }
}
