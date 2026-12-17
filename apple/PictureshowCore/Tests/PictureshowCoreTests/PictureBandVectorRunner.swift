// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

enum PictureBandVectorRunner {
    private enum Failure: Error {
        case malformedVector
        case mismatch(expected: String, actual: String)
    }

    static func check(_ vector: [String: Any]) throws {
        guard let input = vector["input"] as? [String: Any], let expected = vector["expected"],
              let operation = vector["operation"] as? String else { throw Failure.malformedVector }
        switch operation {
        case "find", "watch":
            guard let aspect = input["frameAspect"] as? NSNumber,
                  let rows = input["frames"] as? [[String]] else { throw Failure.malformedVector }
            let frames = try rows.map(frame)
            if operation == "find" {
                try checkBand(expected, PictureBandRules.find(frames: frames, frameAspect: aspect.floatValue))
            } else {
                let watch = PictureBandWatch(frameAspect: aspect.floatValue)
                let decisions = frames.map { watch.offer(frame: $0) }
                guard let wanted = expected as? [Any], wanted.count == decisions.count else { throw Failure.malformedVector }
                for index in decisions.indices {
                    try checkBand(wanted[index], decisions[index], index: index)
                }
            }
        case "zoom-frame":
            guard let container = input["container"] as? [NSNumber], container.count == 2,
                  let frame = input["frame"] as? [NSNumber], frame.count == 2,
                  let value = input["band"], let progress = input["progress"] as? NSNumber,
                  let wanted = expected as? [NSNumber], wanted.count == 4 else { throw Failure.malformedVector }
            let actual = try pictureZoomFrame(
                containerWidth: container[0].floatValue, containerHeight: container[1].floatValue,
                frameWidth: frame[0].floatValue, frameHeight: frame[1].floatValue,
                band: band(value), progress: progress.floatValue
            )
            guard actual.count == wanted.count, zip(wanted, actual).allSatisfy({ abs($0.floatValue - $1) <= 0.1 }) else {
                throw Failure.mismatch(expected: String(describing: wanted), actual: String(describing: actual))
            }
        case "display-aspect":
            guard let width = input["width"] as? NSNumber, let height = input["height"] as? NSNumber,
                  let ratio = input["pixelRatio"] as? NSNumber, input["rotation"] != nil else { throw Failure.malformedVector }
            let actual = frameDisplayAspect(width: width.intValue, height: height.intValue, pixelRatio: ratio.floatValue,
                                            rotationDegrees: (input["rotation"] as? NSNumber)?.intValue)
            let wanted = (expected as? NSNumber)?.floatValue
            let same = wanted == nil || actual == nil ? (wanted == nil) == (actual == nil) : abs(wanted! - actual!) <= 0.001
            guard same else { throw Failure.mismatch(expected: String(describing: wanted), actual: String(describing: actual)) }
        case "orientation":
            guard let bandValue = input["band"], let zoomed = input["zoomed"] as? Bool else { throw Failure.malformedVector }
            let aspect = (input["frameAspect"] as? NSNumber)?.floatValue
            let actual = PlayerOrientation.forPicture(frameAspect: aspect, band: try band(bandValue), zoomed: zoomed)?.rawValue
            let wanted = expected as? String
            guard actual == wanted else {
                throw Failure.mismatch(expected: String(describing: wanted), actual: String(describing: actual))
            }
        default:
            throw Failure.malformedVector
        }
    }

    private static func frame(_ rows: [String]) throws -> LumaFrame {
        guard let first = rows.first, !first.isEmpty, first.count.isMultiple(of: 2) else { throw Failure.malformedVector }
        let width = first.count / 2
        var luma: [Int] = []
        luma.reserveCapacity(width * rows.count)
        for row in rows {
            guard row.count == width * 2 else { throw Failure.malformedVector }
            var rest = row[...]
            while !rest.isEmpty {
                guard let value = UInt8(rest.prefix(2), radix: 16) else { throw Failure.malformedVector }
                luma.append(Int(value))
                rest = rest.dropFirst(2)
            }
        }
        return LumaFrame(width: width, height: rows.count, luma: luma)
    }

    private static func band(_ value: Any) throws -> PictureBand? {
        if value is NSNull { return nil }
        guard let edges = value as? [String: NSNumber], let top = edges["top"], let bottom = edges["bottom"]
        else { throw Failure.malformedVector }
        return PictureBand(top: top.floatValue, bottom: bottom.floatValue)
    }

    private static func checkBand(_ value: Any, _ actual: PictureBand?, index: Int? = nil) throws {
        let wanted = try band(value)
        if wanted == nil && actual == nil { return }
        if let wanted, let actual, abs(wanted.top - actual.top) <= 0.0001,
           abs(wanted.bottom - actual.bottom) <= 0.0001 { return }
        let prefix = index.map { "frame \($0): " } ?? ""
        throw Failure.mismatch(expected: prefix + String(describing: wanted), actual: String(describing: actual))
    }
}
