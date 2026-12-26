// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.

/// PLAY-02: what follows when an attempt to start a title has come to nothing, one for each time the viewer asks for it.
///
/// An original that sends nothing is asked for once more, on a new connection. One whose line is cut a second time is converted:
/// the server had just said how the title plays, so it is awake, and a proxy may cut only the original. A conversion that sends nothing, after an original
/// that did and was only too slow, gives way to that original, once and with more patience. An automatic try keeps the version,
/// the tracks and the place; the viewer's own choice, and a film that plays, begin with a new one of these.
public struct StartTries: Sendable {
    /// A film the server passes on as it is counts as the original, whatever it is packed in.
    public enum Stream: String, Sendable { case original = "Original", conversion = "Conversion" }
    public enum End: String, Sendable {
        /// No answer for as long as `StartPatience` waits, nobody who takes the connection, or a proxy saying that the server gave none.
        case silent = "Silent"
        /// The line stood and was cut before any of the film.
        case cut = "Cut"
        /// It sent, and no picture came in time.
        case slow = "Slow"
        /// It had enough, and the player was seen to stand still over it.
        case hung = "Hung"
        /// The player can't play it, or the server refused it.
        case broke = "Broke"
    }
    public enum Next: String, Sendable { case again = "Again", convert = "Convert", original = "Original", stop = "Stop" }

    private var again = false, slow = false, back = false
    public init() {}

    /// `sent`: some of the film came; a playlist isn't film.
    public mutating func next(_ stream: Stream, _ end: End, sent: Bool) -> Next {
        if stream == .conversion {
            if sent || !slow || back { return .stop }
            back = true
            return .original
        }
        if back { return .stop }
        if end != .silent && end != .cut { slow = end == .slow; return .convert }
        if sent { return .stop }
        if again { return end == .cut ? .convert : .stop }
        again = true
        return .again
    }

    /// How long the original now gets with data enough and no picture.
    public var stuckSeconds: Int { back ? 30 : StartPatience.stuckSeconds }
    /// The viewer has waited before: what is said stays.
    public var waited: Bool { again || back }
}
