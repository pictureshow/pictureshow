// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// A Jellyfin BlurHash. The DC colour is available even if a later AC coefficient is corrupt.
public struct ArtworkBlurHash {
    private static let alphabet = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~".utf8)
    private let digits: [Int?]
    public let columns: Int
    public let rows: Int

    public init?(_ hash: String) {
        guard (6...166).contains(hash.utf8.count) else { return nil }
        let digits = hash.utf8.map { Self.alphabet.firstIndex(of: $0) }
        guard let size = digits[0] else { return nil }
        columns = size % 9 + 1
        rows = size / 9 + 1
        guard digits.count == 4 + 2 * columns * rows else { return nil }
        self.digits = digits
    }

    private func value(_ range: Range<Int>) -> Int? {
        var result = 0
        for index in range {
            guard let digit = digits[index] else { return nil }
            result = result * 83 + digit
        }
        return result
    }

    public var averageColor: Int? { value(2..<6) }

    public func pixels(width: Int, height: Int) -> [Int]? {
        guard (1...64).contains(width), (1...64).contains(height), let dc = averageColor, let peak = digits[1] else { return nil }
        func linear(_ channel: Int) -> Double {
            let s = Double(channel & 255) / 255
            return s <= 0.04045 ? s / 12.92 : pow((s + 0.055) / 1.055, 2.4)
        }
        func srgb(_ value: Double) -> Int {
            let v = max(0, min(1, value))
            return Int(((v <= 0.0031308 ? 12.92 * v : 1.055 * pow(v, 1 / 2.4) - 0.055) * 255).rounded())
        }
        func ac(_ digit: Int) -> Double {
            let unit = Double(digit - 9) / 9
            return unit * abs(unit) * Double(peak + 1) / 166
        }
        var colors = [SIMD3(linear(dc >> 16), linear(dc >> 8), linear(dc))]
        for index in 1..<(rows * columns) {
            guard let encoded = value((4 + index * 2)..<(6 + index * 2)) else { return nil }
            colors.append(SIMD3(ac(encoded / 361), ac(encoded / 19 % 19), ac(encoded % 19)))
        }
        let horizontal = (0..<width).map { x in (0..<columns).map { cos(.pi * Double($0 * x) / Double(width)) } }
        let vertical = (0..<height).map { y in (0..<rows).map { cos(.pi * Double($0 * y) / Double(height)) } }
        var result: [Int] = []
        for y in 0..<height {
            for x in 0..<width {
                var rgb = SIMD3<Double>.zero
                for j in 0..<rows {
                    for i in 0..<columns { rgb += colors[j * columns + i] * (horizontal[x][i] * vertical[y][j]) }
                }
                result.append(srgb(rgb.x) << 16 | srgb(rgb.y) << 8 | srgb(rgb.z))
            }
        }
        return result
    }
}
