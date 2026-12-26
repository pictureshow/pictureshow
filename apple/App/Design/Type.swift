// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit

/// One of the look's eight sizes. Fraunces is for a page's name, the wordmark and a title without a logo; the rest is SF.
struct TypeRole: Equatable {
    let size, line: CGFloat
    let weight: Int
    let display: Bool

    static let title = DesignTokens.titleType, pageName = DesignTokens.pageNameType, rowHeading = DesignTokens.rowHeadingType
    static let body = DesignTokens.bodyType, button = DesignTokens.buttonType, cardTitle = DesignTokens.cardTitleType
    static let facts = DesignTokens.factsType, small = DesignTokens.smallType
    /// A sentence under a row or a field.
    static let note = platformValue(tv: small, touch: facts)

    static let display = "Fraunces-Bold"
    var face: Font.Weight { weight >= 700 ? .bold : weight >= 600 ? .semibold : weight >= 500 ? .medium : .regular }
}

/// Follows the viewer's text size, with the look's own line height.
struct LookType: ViewModifier {
    let role: TypeRole
    let weight: Font.Weight?
    let digits: Bool
    @ScaledMetric private var size: CGFloat
    @ScaledMetric private var spacing: CGFloat

    init(_ role: TypeRole, weight: Font.Weight?, digits: Bool) {
        self.role = role; self.weight = weight; self.digits = digits
        let style: Font.TextStyle = role.display ? .title : .body
        _size = ScaledMetric(wrappedValue: role.size, relativeTo: style)
        // SF and Fraunces both stand about 1.2 times their size on a line of their own.
        _spacing = ScaledMetric(wrappedValue: max(0, role.line - role.size * 1.2), relativeTo: style)
    }

    func body(content: Content) -> some View {
        let font = role.display ? Font.custom(TypeRole.display, fixedSize: size) : .system(size: size, weight: weight ?? role.face)
        content.font(digits ? font.monospacedDigit() : font).lineSpacing(spacing)
    }
}

extension View {
    func look(_ role: TypeRole, _ weight: Font.Weight? = nil, digits: Bool = false) -> some View {
        modifier(LookType(role, weight: weight, digits: digits))
    }
}

#if os(iOS)
/// Page names in the bars the system draws.
enum LookBars {
    private static func font(_ size: CGFloat, _ style: UIFont.TextStyle) -> UIFont {
        UIFontMetrics(forTextStyle: style).scaledFont(for: UIFont(name: TypeRole.display, size: size) ?? .systemFont(ofSize: size, weight: .bold))
    }
    /// How wide a page name is in one line.
    static func pageNameWidth(_ name: String) -> Double {
        (name as NSString).size(withAttributes: [.font: font(TypeRole.pageName.size, .title1)]).width
    }
    /// The same in small, between the bar's buttons.
    static func barNameWidth(_ name: String) -> Double {
        (name as NSString).size(withAttributes: [.font: font(TypeRole.rowHeading.size, .headline)]).width
    }
    @MainActor static func apply() {
        UINavigationBar.appearance().largeTitleTextAttributes = [.font: font(TypeRole.pageName.size, .title1)]
        UINavigationBar.appearance().titleTextAttributes = [.font: font(TypeRole.rowHeading.size, .headline)]
    }
}
#endif
