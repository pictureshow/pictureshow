// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Jellyfin scales a picture the first time a size is asked for, and whoever asks for it meanwhile gets the file as far as it is
/// written: empty, cut short, or with nothing but zeros at its end or in a block of its middle. Kept, it would leave a title without its poster.
public enum PictureData {
    /// Whether the picture is all there, as far as its kind tells.
    public static func whole(_ data: Data) -> Bool {
        let bytes = [UInt8](data.prefix(12)), end = [UInt8](data.suffix(16))
        guard end.contains(where: { $0 != 0 }) else { return false }
        if hasUnwrittenBlock(data) { return false }
        if bytes.starts(with: [0xff, 0xd8]) { return end.suffix(2) == [0xff, 0xd9] }
        if bytes.starts(with: [0x89, 0x50, 0x4e, 0x47]) { return end.suffix(8) == [0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82] }
        if bytes.count == 12, bytes.starts(with: Array("RIFF".utf8)) {
            return data.count >= 8 + bytes[4..<8].reversed().reduce(0) { $0 << 8 | Int($1) }
        }
        return true
    }

    /// A file is written in blocks of 4096 bytes, and one that isn't there yet reads as zeros though the size and the end are right.
    /// A JPEG's color profile may hold such a block; its picture, which starts with the scan, can't.
    private static func hasUnwrittenBlock(_ data: Data) -> Bool {
        let block = 4096
        guard data.count > block else { return false }
        let picture = data.starts(with: [0xff, 0xd8]) ? data.range(of: Data([0xff, 0xda])).map { $0.lowerBound - data.startIndex } ?? 0 : 0
        return data.withUnsafeBytes { bytes in
            stride(from: 0, through: bytes.count - block, by: block).contains { at in
                at + block > picture && bytes[at] == 0 && bytes[at + block / 2] == 0 && bytes[at..<at + block].allSatisfy { $0 == 0 }
            }
        }
    }

    /// Asks once more, a moment later, when what came isn't whole. The same answer twice is how that file is: some have something
    /// behind their end.
    public static func ask(isolation: isolated (any Actor)? = #isolation, again after: Duration = .milliseconds(700), _ fetch: () async throws -> Data) async throws -> Data {
        let first: Data?, begin = ContinuousClock.now
        do { first = try await fetch() } catch ClientError.network where ContinuousClock.now - begin < .seconds(5) { first = nil }
        if let first, whole(first) { return first }
        try await Task.sleep(for: after)
        let second = try await fetch()
        guard whole(second) || (second == first && !second.isEmpty) else { throw ClientError.invalidResponse }
        return second
    }
}
