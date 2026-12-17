// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.

/// PLAY-63. The full-width picture's edges as fractions of the decoded frame height.
public struct PictureBand: Equatable, Sendable {
    public let top: Float
    public let bottom: Float

    public init(top: Float, bottom: Float) {
        self.top = top
        self.bottom = bottom
    }

    public var height: Float { bottom - top }
    public func aspect(frameAspect: Float) -> Float { frameAspect / height }
}

/// Luma values from 0 to 255, row by row from the top.
public struct LumaFrame: Sendable {
    public let width: Int
    public let height: Int
    public let luma: [Int]

    public init(width: Int, height: Int, luma: [Int]) {
        precondition(width > 0 && height > 0 && luma.count == width * height)
        self.width = width
        self.height = height
        self.luma = luma
    }

    public subscript(x: Int, y: Int) -> Int { luma[y * width + x] }
}

public enum PictureBandRules {
    public static let sampleWidth = 72
    public static let flatSpread = 6.0
    public static let edgeStep = 16
    public static let edgeShare = 0.8
    public static let fillerMax = 48.0
    public static let minAspect: Float = 1.25
    public static let maxAspect: Float = 2.5
    public static let maxPlainInside = 0.15
    public static let minMotion = 2.0
    public static let maxMovingOutside = 0.1
    public static let minMovingGone = 0.5
    public static let maxFrameAspect: Float = 0.9
    public static let snapTolerance: Float = 0.05
    private static let standardAspects: [Float] = [16 / 9, 4 / 3]

    public static func appliesTo(frameAspect: Float) -> Bool {
        frameAspect.isFinite && frameAspect > 0.2 && frameAspect < maxFrameAspect
    }

    public static func sampleHeight(frameAspect: Float) -> Int {
        let rows = (Float(sampleWidth) / frameAspect).rounded()
        return Int(min(max(rows, Float(sampleWidth)), Float(sampleWidth * 4)))
    }

    /// Frames must have the same dimensions and run from oldest to newest.
    public static func find(frames: [LumaFrame], frameAspect: Float) -> PictureBand? {
        guard frames.count >= 2, appliesTo(frameAspect: frameAspect) else { return nil }
        let width = frames[0].width
        let height = frames[0].height
        guard frames.allSatisfy({ $0.width == width && $0.height == height }),
              height >= 16, width >= 8 else { return nil }

        let plain = (0..<height).map { y in frames.allSatisfy { spread($0, y) < flatSpread } }
        let dark = (0..<height).map { y in plain[y] && frames.allSatisfy { rowMean($0, y) <= fillerMax } }
        var shares = [Double](repeating: 0, count: height)
        for y in 1..<height {
            var count = 0
            for x in 0..<width {
                if frames.contains(where: { abs($0[x, y] - $0[x, y - 1]) >= edgeStep }) { count += 1 }
            }
            shares[y] = Double(count) / Double(width)
        }

        // Allow a blurred row at each edge before testing the bar.
        let moving = rowMotion(frames)
        let edges = 2..<(height - 1)
        let tops = edges.filter { shares[$0] >= edgeShare && dark[$0 - 2] && !plain[$0 + 1] }
        let bottoms = edges.filter { shares[$0] >= edgeShare && dark[$0 + 1] && !plain[$0 - 2] }
        var best: (top: Int, bottom: Int)?
        for top in tops {
            for bottom in bottoms {
                let rows = bottom - top
                if rows < max(4, height / 10) { continue }
                if let best, rows <= best.bottom - best.top { continue }
                let aspect = frameAspect * Float(height) / Float(rows)
                if aspect < minAspect || aspect > maxAspect { continue }
                let inside = (top + 1)..<(bottom - 1)
                if Double(inside.filter { plain[$0] }.count) / Double(inside.count) > maxPlainInside { continue }
                if motion(frames, from: top + 1, until: bottom - 1) < minMotion { continue }
                let outside = outsideRows(top: top, bottom: bottom, height: height)
                let changed = outside.filter { moving[$0] >= minMotion }.count
                if Double(changed) / Double(max(1, outside.count)) > maxMovingOutside { continue }
                best = (top, bottom)
            }
        }
        guard let best else { return nil }
        let band = PictureBand(top: Float(best.top) / Float(height), bottom: Float(best.bottom) / Float(height))
        return snap(band, frameAspect: frameAspect)
    }

    private static func outsideRows(top: Int, bottom: Int, height: Int) -> [Int] {
        Array(0..<max(0, top - 1)) + (min(height, bottom + 1)..<height)
    }

    public static func barsGone(frames: [LumaFrame], band: PictureBand) -> Bool {
        guard frames.count >= 2 else { return false }
        let pair = Array(frames.suffix(2))
        let newest = pair[1]
        let height = newest.height
        guard pair[0].height == height, pair[0].width == newest.width else { return false }
        let top = Int(band.top * Float(height))
        let bottom = Int((band.bottom * Float(height)).rounded(.up))
        let moving = rowMotion(pair)
        let outside = outsideRows(top: top, bottom: bottom, height: height)
        guard !outside.isEmpty else { return false }
        let picture = outside.filter { y in
            moving[y] >= minMotion && !(spread(newest, y) < flatSpread && rowMean(newest, y) <= fillerMax)
        }
        return Double(picture.count) / Double(outside.count) >= minMovingGone
    }

    private static func snap(_ band: PictureBand, frameAspect: Float) -> PictureBand {
        let aspect = band.aspect(frameAspect: frameAspect)
        guard let standard = standardAspects.first(where: { abs(aspect - $0) / $0 <= snapTolerance }) else { return band }
        let height = frameAspect / standard
        let centre = (band.top + band.bottom) / 2
        let top = min(max(centre - height / 2, 0), 1 - height)
        return PictureBand(top: top, bottom: top + height)
    }

    private static func spread(_ frame: LumaFrame, _ y: Int) -> Double {
        var sum = 0.0
        var squares = 0.0
        for x in 0..<frame.width {
            let value = Double(frame[x, y])
            sum += value
            squares += value * value
        }
        let mean = sum / Double(frame.width)
        return max(0, squares / Double(frame.width) - mean * mean).squareRoot()
    }

    private static func rowMean(_ frame: LumaFrame, _ y: Int) -> Double {
        var sum = 0
        for x in 0..<frame.width { sum += frame[x, y] }
        return Double(sum) / Double(frame.width)
    }

    private static func rowMotion(_ frames: [LumaFrame]) -> [Double] {
        let width = frames[0].width
        var result = [Double](repeating: 0, count: frames[0].height)
        for index in 1..<frames.count {
            let before = frames[index - 1]
            let after = frames[index]
            for y in result.indices {
                var sum = 0
                for x in 0..<width { sum += abs(after[x, y] - before[x, y]) }
                result[y] = max(result[y], Double(sum) / Double(width))
            }
        }
        return result
    }

    private static func motion(_ frames: [LumaFrame], from: Int, until: Int) -> Double {
        guard until > from else { return 0 }
        var most = 0.0
        for index in 1..<frames.count {
            let before = frames[index - 1]
            let after = frames[index]
            var sum = 0
            for y in from..<until {
                for x in 0..<after.width { sum += abs(after[x, y] - before[x, y]) }
            }
            most = max(most, Double(sum) / Double((until - from) * after.width))
        }
        return most
    }
}

/// Retain one watch per video. Two agreeing findings change the zoom in either direction.
public final class PictureBandWatch {
    public static let windowSize = 5
    public static let minFrames = 3
    public static let agree = 2
    public static let nearTolerance: Float = 0.02
    public static let sampleEveryMs: Int64 = 500
    public static let sampleSettledMs: Int64 = 2_000
    public static let quickSamples = 16

    public let frameAspect: Float
    public private(set) var samples = 0
    public private(set) var band: PictureBand?
    public var applies: Bool { PictureBandRules.appliesTo(frameAspect: frameAspect) }

    private var window: [LumaFrame] = []
    private var candidate: PictureBand?
    private var candidateSeen = 0
    private var goneSeen = 0

    public init(frameAspect: Float) {
        self.frameAspect = frameAspect
    }

    public func offer(frame: LumaFrame) -> PictureBand? {
        guard applies else { return nil }
        if let first = window.first, first.width != frame.width || first.height != frame.height {
            window.removeAll()
        }
        if Double(frame.luma.max() ?? 0) <= PictureBandRules.fillerMax { return band }
        samples += 1
        window.append(frame)
        while window.count > Self.windowSize { window.removeFirst() }
        guard window.count >= Self.minFrames else { return band }
        if let found = PictureBandRules.find(frames: window, frameAspect: frameAspect) {
            goneSeen = 0
            let same = candidate.map { near($0, found) } == true
            candidateSeen = same ? candidateSeen + 1 : 1
            candidate = found
            if candidateSeen >= Self.agree, band.map({ near($0, found) }) != true { band = found }
        } else {
            candidateSeen = 0
            candidate = nil
            if let current = band, PictureBandRules.barsGone(frames: window, band: current) {
                goneSeen += 1
                if goneSeen >= Self.agree {
                    band = nil
                    goneSeen = 0
                }
            } else {
                goneSeen = 0
            }
        }
        return band
    }

    private func near(_ a: PictureBand, _ b: PictureBand) -> Bool {
        abs(a.top - b.top) <= Self.nearTolerance && abs(a.bottom - b.bottom) <= Self.nearTolerance
    }
}

/// The decoded frame's [left, top, width, height] as the fit moves from the whole frame to the band.
/// How far past the band a zoom goes, so a half-row edge error or a soft edge row never shows as a dark line (PLAY-63).
public let pictureZoomOverscan: Float = 1.025

public func pictureZoomFrame(
    containerWidth: Float, containerHeight: Float, frameWidth: Float, frameHeight: Float,
    band: PictureBand?, progress: Float
) -> [Float] {
    if containerWidth <= 0 || containerHeight <= 0 || frameWidth <= 0 || frameHeight <= 0 {
        return [0, 0, containerWidth, containerHeight]
    }
    let fit = min(containerWidth / frameWidth, containerHeight / frameHeight)
    let p: Float = band == nil ? 0 : min(max(progress, 0), 1)
    let zoom = band.map { min(containerWidth / frameWidth, containerHeight / (frameHeight * $0.height)) * pictureZoomOverscan } ?? fit
    let scale = fit + (zoom - fit) * p
    let width = frameWidth * scale
    let height = frameHeight * scale
    let centre = band.map { ($0.top + $0.bottom) / 2 } ?? 0.5
    let focus = 0.5 + (centre - 0.5) * p
    return [(containerWidth - width) / 2, containerHeight / 2 - focus * height, width, height]
}

/// Which way a phone holds the player for a picture (TOUCH-10).
public enum PlayerOrientation: String, Equatable, Sendable {
    case portrait, landscape

    /// TOUCH-10 with PLAY-63: the shape the viewer sees decides. A frame of `frameAspect` (displayed width / height)
    /// narrower than square plays upright; one zoomed to its wide `band` plays as the band does. Whole frame on a
    /// zoomed clip (`zoomed` false) is the tall frame again. Nil while the shape isn't known.
    public static func forPicture(frameAspect: Float?, band: PictureBand?, zoomed: Bool) -> PlayerOrientation? {
        guard let frameAspect, frameAspect.isFinite, frameAspect > 0 else { return nil }
        let shown: Float
        if zoomed, let band, band.height > 0 { shown = band.aspect(frameAspect: frameAspect) } else { shown = frameAspect }
        return shown < 1 ? .portrait : .landscape
    }
}

/// The shape a frame shows at, width over height: `width` x `height` stored pixels of `pixelRatio` (width / height of
/// one pixel), turned by `rotationDegrees` for display. A quarter turn either way (90, 270, -90) swaps the sides, so a
/// phone's upright clip stored as 1920x1080 with a 90 tag is tall. Nil when the size isn't known.
public func frameDisplayAspect(width: Int?, height: Int?, pixelRatio: Float = 1, rotationDegrees: Int? = 0) -> Float? {
    guard let width, let height, width > 0, height > 0 else { return nil }
    let ratio: Float = pixelRatio.isFinite && pixelRatio > 0 ? pixelRatio : 1
    let stored = Float(width) * ratio / Float(height)
    let turned = ((rotationDegrees ?? 0) % 360 + 360) % 360
    return turned == 90 || turned == 270 ? 1 / stored : stored
}
