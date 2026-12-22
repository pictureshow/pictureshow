// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Guide, recording shelf and player metrics in logical points. Keep the guide's time scale
/// independent of focus enlargement and the viewing device's text size.
public enum LiveLayout {
    public static let guideWidth = 1080.0
    public static let recordingActionSize = 48
    public static let recordingLabelMinimumHeight = 28
    public static let qualityDividerWidth = 1
    public static let seekGlyphSize = 32
    public static let disabledSeekOpacity = 0.38
    public static let seekScrimOpacity = 0.4
    public static let reviewMinimumHeight = 48
    public static let disabledFocusBorder = 2

    public static func tickX(_ tick: Int) -> Double { Double(tick) * (guideWidth / 6) }
    public static func laneHeight(tv: Bool, fontScale: Double) -> Double { (tv ? 56 : 60) * max(1, fontScale) }
    public static func rulerHeight(tv: Bool, fontScale: Double, compact: Bool = false) -> Double {
        tv ? 48 * max(1, fontScale) : compact ? 24 : 36
    }
    public static func channelWidth(tv: Bool, fontScale: Double, window: Double) -> Double {
        tv || window >= 840 ? 200 * max(1, fontScale) : 80
    }
    public static func focusShift(x: Double, width: Double, viewportLeft: Double, viewportWidth: Double) -> Double {
        let growth = max(0, width) * 0.05
        let minimum = viewportLeft + 8 - (x - growth)
        let maximum = viewportLeft + viewportWidth - 8 - (x + width + growth)
        let requested = max(minimum, min(0, maximum))
        return min(growth + 8, max(-growth - 8, requested))
    }

    public static func guideScroll(offset: Double, size: Double, container: Double) -> Double {
        let end = offset + size
        if (offset >= 0 && end <= container) || (offset < 0 && end > container) { return 0 }
        return abs(offset) < abs(end - container) ? offset : end - container
    }

    public static func recordingCaptionHeight(fontScale: Double, titleLine: Double, metadataLine: Double) -> Double {
        (titleLine * 2 + metadataLine * 2) * fontScale + 24
    }

    /// Keep the whole heading when it fits with a focused card, otherwise scroll past it completely.
    public static func shelfScroll(offset: Double, size: Double, container: Double, margin: Double,
                                   above: Double, heading: Double, topInset: Double, bottomInset: Double) -> Double {
        let available = max(0, container - topInset - bottomInset)
        let safeOffset = offset - topInset
        let growth = size * 0.05
        let overhang = growth + margin
        let wanted = safeOffset - above
        let distance: Double
        if size + 2 * overhang >= available || safeOffset - wanted < overhang {
            distance = safeOffset - overhang
        } else if safeOffset - wanted + size + overhang > available {
            distance = safeOffset + size + overhang - available
        } else {
            distance = wanted
        }
        let top = safeOffset - distance, gap = max(0, above - heading)
        if top >= above || top <= gap { return distance }
        if above + size + overhang <= available { return safeOffset - above }
        return safeOffset - (growth <= gap ? gap : max(above, growth))
    }

    public static func shelfTail(viewport: Double, shelf: Double, topInset: Double, padding: Double) -> Double {
        max(padding, viewport - shelf - topInset)
    }
    public static func compact(height: Double, tv: Bool) -> Bool { !tv && height < 480 }
    public static func disclosureDegrees(expanded: Bool) -> Double { expanded ? -90 : 90 }
    public static func programInset(tv: Bool) -> Int { tv ? 16 : 0 }
    public static func qualityScrollCues(offset: Double, remaining: Double) -> (above: Bool, below: Bool) {
        (offset > 8, remaining > 8)
    }
}

public enum TouchNavigation {
    public static func tab(for route: String?) -> String? {
        guard let route else { return nil }
        switch route {
        case "home", "seerr": return route
        case "libraries", "live-tv": return "libraries"
        case "settings", "accounts", "about", "licenses", "supporter", "seerr-connect": return "settings"
        default:
            if route.hasPrefix("search?") { return "search" }
            if route.hasPrefix("license/") { return "settings" }
            return nil
        }
    }
}
