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

    private static let watchMs: Int64 = 30 * 60_000

    /// How long until the player looks for the server again, after `looks` looks over `forMs`; nil when it stops looking and
    /// leaves going on to the viewer. A device without a network looks more often, for that look costs nothing.
    public static func lookMs(looks: Int, forMs: Int64, network: Bool) -> Int64? {
        guard forMs < watchMs else { return nil }
        if !network { return 2_000 }
        switch looks {
        case ...1: return 3_000
        case 2: return 5_000
        case 3: return 10_000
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
        case .network?, .anotherServer?: return unanswered(network: true, status: nil)
        case .server(let status)?: return unanswered(network: false, status: status)
        default: return false
        }
    }

    /// The same of what the system's player says, which wraps the cause in errors of its own.
    public static func unansweredStream(_ error: Error?) -> Bool {
        // Only the cause underneath tells these from a refusal: a plain file names it in the one domain, a playlist in the other.
        if first(in: error, where: { [NSOSStatusErrorDomain, "CoreMediaErrorDomain"].contains($0.domain) && unansweredCauses.contains($0.code) }) != nil { return true }
        return line(error).map { unanswered(network: silence.contains($0), status: nil) } ?? false
    }
    /// Whether a line that stood was cut; one that nobody took is silence.
    public static func cutStream(_ error: Error?) -> Bool {
        line(error) == .networkConnectionLost
    }
    /// An error and what lies under it, as names and numbers for the log: no address, no words.
    public static func causes(_ error: Error?) -> String {
        var all: [String] = []
        _ = first(in: error) { all.append("\($0.domain) \($0.code)"); return false }
        return all.joined(separator: " > ")
    }
    private static func line(_ error: Error?) -> URLError.Code? {
        first(in: error) { $0.domain == NSURLErrorDomain }.map { URLError.Code(rawValue: $0.code) }
    }
    private static func first(in error: Error?, where fits: (NSError) -> Bool) -> NSError? {
        var next = error as NSError?
        while let problem = next {
            if fits(problem) { return problem }
            next = problem.userInfo[NSUnderlyingErrorKey] as? NSError
        }
        return nil
    }
    /// A proxy's 502, 503 and 504; a playlist that didn't come; a piece that didn't ("No response for media file").
    private static let unansweredCauses: Set<Int> = [-16_848, -16_849, -16_850, -12_884, -12_889]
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

extension JellyfinClient {
    /// One small question over a connection of its own (PLAY-66, HOME-09): one kept from before can look open long after the
    /// server is gone. `network` is what the system says about this device's.
    public func look(_ server: Server, network: Bool) async -> ServerReach {
        let verdict: WhoAnswers.Verdict? = if let who { await SignInGate.check(server, who, within: 5) } else { .go }
        if verdict == .another { return .another }
        guard let url = try? ServerURLs.endpoint(server, path: "System/Ping", query: []) else { return .unreachable }
        let setup = URLSessionConfiguration.ephemeral
        setup.timeoutIntervalForRequest = 5
        setup.timeoutIntervalForResource = 8
        let line = LookedLine()
        let session = URLSession(configuration: setup, delegate: line, delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let (_, response) = try await session.data(for: verdict == .go ? addingHeaders(to: URLRequest(url: url)) : URLRequest(url: url))
            return .classify(connected: true, status: (response as? HTTPURLResponse)?.statusCode, network: network)
        } catch {
            // Still open when the time was up is a slow server; one that takes the connection and drops it is none.
            return .classify(connected: (error as? URLError)?.code == .timedOut && line.asked, status: nil, network: network)
        }
    }
}

/// Whether the question got onto a connection. An answer that leads elsewhere is an answer; it isn't followed.
private final class LookedLine: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var sent = false
    var asked: Bool { lock.withLock { sent } }

    func urlSession(_ session: URLSession, task: URLSessionTask, didFinishCollecting metrics: URLSessionTaskMetrics) {
        lock.withLock { sent = metrics.transactionMetrics.contains { $0.requestStartDate != nil } }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}
