// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import CoreGraphics

public enum PlayerTransport {
    /// Returns an x offset from viewport center and the y coordinate of the top of the control row.
    public static func placement(viewport size: CGSize, panelHeight: CGFloat, video: CGRect, blockers: [CGRect],
                                 transport: CGSize, safeArea: CGRect? = nil, clearance: CGFloat = 0) -> (x: Int, y: Int) {
        func clamp(_ value: CGFloat, _ low: CGFloat, _ high: CGFloat) -> CGFloat { min(high, max(low, value)) }
        let safe = safeArea ?? CGRect(origin: .zero, size: size)
        let bottom = max(0, size.height - panelHeight)
        let left = clamp(safe.minX, 0, size.width), top = clamp(safe.minY, 0, bottom)
        let viewport = CGRect(x: left, y: top, width: clamp(safe.maxX, left, size.width) - left,
                              height: clamp(safe.maxY, top, bottom) - top)
        let overlap = viewport.intersection(video)
        let frame = overlap.isEmpty ? viewport : overlap
        let preferred = CGPoint(x: frame.midX, y: frame.midY)
        let halfWidth = transport.width / 2, halfHeight = transport.height / 2
        func fits(_ room: CGRect) -> Bool { room.width >= transport.width && room.height >= transport.height }
        func distance(_ point: CGPoint) -> CGFloat {
            let dx = point.x - preferred.x, dy = point.y - preferred.y
            return dx * dx + dy * dy
        }
        func place(_ area: CGRect) -> CGPoint? {
            var free = [area]
            let inset = -max(0, clearance)
            for blocker in blockers {
                let rect = blocker.insetBy(dx: inset, dy: inset)
                free = free.flatMap { room -> [CGRect] in
                    let hit = room.intersection(rect)
                    if hit.isEmpty { return [room] }
                    return [
                        CGRect(x: room.minX, y: room.minY, width: hit.minX - room.minX, height: room.height),
                        CGRect(x: hit.maxX, y: room.minY, width: room.maxX - hit.maxX, height: room.height),
                        CGRect(x: room.minX, y: room.minY, width: room.width, height: hit.minY - room.minY),
                        CGRect(x: room.minX, y: hit.maxY, width: room.width, height: room.maxY - hit.maxY)
                    ]
                }.filter(fits)
            }
            return free.filter(fits).map { room -> CGPoint in
                let x = clamp(preferred.x, room.minX + halfWidth, room.maxX - halfWidth)
                let y = clamp(preferred.y, room.minY + halfHeight, room.maxY - halfHeight)
                return CGPoint(x: x, y: clearance > 0 && y != preferred.y ? room.midY : y)
            }.min { distance($0) < distance($1) }
        }
        let center = place(frame) ?? place(viewport) ?? preferred
        return (Int(floor(center.x - size.width / 2 + 0.5)), max(0, Int(floor(center.y - halfHeight + 0.5))))
    }
}

public struct PlaybackDisplayMode: Codable, Sendable {
    public let id, width, height: Int
    public let refreshRate: Float
    public let hdrFormats: Set<String>?
    public init(id: Int, width: Int, height: Int, refreshRate: Float, hdrFormats: Set<String> = []) {
        self.id = id
        self.width = width
        self.height = height
        self.refreshRate = refreshRate
        self.hdrFormats = hdrFormats
    }
    public func matching(frameRate: Float, supported: [Self]) -> Self? {
        guard frameRate.isFinite, frameRate > 0 else { return nil }
        var best: (mode: Self, rank: (Double, Double, Int))?
        for mode in supported where mode.id > 0 && mode.width == width && mode.height == height &&
            mode.refreshRate.isFinite && mode.refreshRate > 0 && (mode.hdrFormats ?? []).isSuperset(of: hdrFormats ?? []) {
            let ratio = Double(mode.refreshRate) / Double(frameRate)
            let multiple = ratio.rounded(.toNearestOrEven)
            guard multiple >= 1, abs(ratio - multiple) <= multiple * 0.005 else { continue }
            let rank = (multiple, abs(Double(mode.refreshRate) - Double(frameRate) * multiple), mode.id)
            if let best, best.rank <= rank { continue }
            best = (mode, rank)
        }
        return best?.mode
    }
}
