// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension Catalog {
    /// HOME-30. Only move to a new first item when the viewer isn't browsing along the row.
    public static func watchingPlace(seenFirst: String?, ids: [String], savedID: String?,
                                     savedIndex: Int, along: Bool) -> (index: Int, fromStart: Bool) {
        guard let first = ids.first else { return (-1, false) }
        if let seenFirst, seenFirst != first, !along { return (0, true) }
        return (savedID.flatMap { ids.firstIndex(of: $0) } ?? min(max(0, savedIndex), ids.count - 1), false)
    }
}

public func homeReachRetryMillis(attempt: Int) -> Int64 {
    [3_000, 5_000, 10_000, 20_000, 30_000][min(max(0, attempt), 4)]
}

/// HOME-09. Keep one per page. Restart the task on visibility or reachability changes.
/// An HTTP refusal counts as an answer. Retry the page read and let it update the notice.
@MainActor public final class HomeReachRetry {
    private var attempt = 0
    private var reads = 0
    private let wait: (Int64) async throws -> Void
    public init() {
        wait = { try await Task.sleep(for: .milliseconds($0)) }
    }

    init(wait: @escaping (Int64) async throws -> Void) {
        self.wait = wait
    }

    public func run(inFront: Bool, unreachable: Bool,
                    serverAnswers: () async -> Bool, retry: () async -> Void) async throws {
        guard inFront else { return }
        if !unreachable {
            try await wait(60_000)
            try Task.checkCancellation()
            attempt = 0
            reads = 0
            return
        }
        while !Task.isCancelled {
            let delay = homeReachRetryMillis(attempt: attempt)
            attempt = min(4, attempt + 1)
            try await wait(delay)
            try Task.checkCancellation()
            let answered = await serverAnswers()
            try Task.checkCancellation()
            // An answering server with a broken shelf shouldn't trigger full page reads forever.
            // Keep probing so a new outage can start a fresh recovery window.
            if !answered {
                reads = 0
            } else if reads < 3 {
                reads += 1
                await retry()
            }
        }
    }
}

extension JellyfinClient {
    public func homeServerAnswers(_ server: Server) async -> Bool {
        do {
            _ = try await request(server: server, path: "System/Info/Public", timeout: 5)
            return true
        } catch ClientError.network { return false }
        catch { return true }
    }
}

/// HOME-29. Apply focus, art completion and timer events using one monotonic clock.
public struct HeroSwitch: Sendable {
    public private(set) var shown: MediaItem?
    public private(set) var pending: MediaItem?
    private var since: Int64 = 0
    private var settled: [HeroImage] = []
    private let settleMillis: Int64
    private let budgetMillis: Int64

    public init(settleMillis: Int64 = 150, budgetMillis: Int64 = 600) {
        self.settleMillis = settleMillis
        self.budgetMillis = budgetMillis
    }

    private var art: [HeroImage] { [pending?.heroBackdrop, pending?.heroLogo].compactMap { $0 } }

    private mutating func show(_ item: MediaItem) {
        shown = item
        pending = nil
        since = 0
        settled = []
    }

    public mutating func focus(_ item: MediaItem, nowMillis: Int64) {
        if shown == nil || shown?.id == item.id {
            show(item)
            return
        }
        if pending?.id != item.id {
            since = nowMillis
            settled = []
        }
        pending = item
        tick(nowMillis: nowMillis)
    }

    public mutating func artSettled(_ image: HeroImage, nowMillis: Int64) {
        if art.contains(image), !settled.contains(image) { settled.append(image) }
        tick(nowMillis: nowMillis)
    }

    public mutating func tick(nowMillis: Int64) {
        guard let pending else { return }
        let delay = art.allSatisfy(settled.contains) ? settleMillis : budgetMillis
        if nowMillis >= since + delay { show(pending) }
    }

    public func wantedArt(nowMillis: Int64) -> [HeroImage] {
        nowMillis < since + settleMillis ? [] : art.filter { !settled.contains($0) }
    }

    public func nextWakeMillis(nowMillis: Int64) -> Int64? {
        guard pending != nil else { return nil }
        return since + (nowMillis < since + settleMillis ? settleMillis : budgetMillis)
    }
}
