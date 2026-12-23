// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.

/// PLAY-02: a picture that isn't coming says so, and ends after a silence nobody should sit through. Whatever arrives, a
/// playlist, a segment or part of a file, starts the silence over, so a slow server that is still sending is waited for.
struct StallWatch {
    static let speaks = 10, stops = 45
    enum Step: Equatable { case quiet, still, silent, stop }
    private var waited = 0
    /// Seconds in a row in which nothing came.
    private(set) var silence = 0
    private var before = 0.0, began = 0.0

    /// Once a second. `arrived` is anything that grows as the server sends.
    mutating func step(waiting: Bool, arrived: Double) -> Step {
        guard waiting else { waited = 0; silence = 0; before = arrived; return .quiet }
        if waited == 0 { began = before }
        waited += 1
        silence = arrived == before ? silence + 1 : 0
        before = arrived
        if silence >= Self.stops { waited = 0; silence = 0; return .stop }
        guard waited >= Self.speaks else { return .quiet }
        return arrived == began ? .silent : .still
    }
}
