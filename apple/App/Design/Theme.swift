// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit

/// Pictureshow's look, from `spec/design/tokens.json`: a dark room, a lit picture, a few amber bulbs.
/// White means "here" or "go". Amber means "yours": progress, watched, chosen, on. Nothing else has colour.
enum Theme {
    static let background = DesignTokens.page
    static let surface = DesignTokens.panel
    static let raised = DesignTokens.raised
    /// None on a television: there it would also colour the chosen button of a question, white on white.
    static let tint: Color? = platformValue(tv: nil, touch: text)
    static let text = DesignTokens.text
    static let muted = DesignTokens.second
    static let quiet = DesignTokens.quiet
    static let amber = DesignTokens.amber
    static let onAmber = DesignTokens.onAmber
    static let warning = DesignTokens.error
    static let main = DesignTokens.main
    static let onMain = DesignTokens.onMain
    static let quietButton = DesignTokens.quietButton
    static let track = DesignTokens.track
    #if os(iOS)
    /// The open place in the iPad's side bar and top bar, where the system writes in white.
    static let sideBar = Color(UIColor { UIColor($0.userInterfaceStyle == .light ? DesignTokens.main : DesignTokens.raised).resolvedColor(with: $0) })
    #endif
    /// What the remote is on, everywhere on Apple TV.
    static let focused = DesignTokens.focus
    static let onFocused = DesignTokens.onFocus

    static let posterWidth = DesignTokens.posterWidth
    static let wideWidth = DesignTokens.wideCardWidth
    static let shelfSpacing = DesignTokens.rowToRow
    static let cardSpacing = DesignTokens.cardGap
    static let headingSpacing = DesignTokens.headingToCards
    static let captionSpacing = DesignTokens.captionGap
    static let corner = DesignTokens.pictureRadius
    static let panelCorner = DesignTokens.panelRadius
    #if os(tvOS)
    static let gutter = DesignTokens.margin
    #else
    static let gutter = UIDevice.current.userInterfaceIdiom == .pad ? DesignTokens.tabletMargin : DesignTokens.margin
    #endif

    static func curve(_ seconds: Double) -> Animation? {
        let c = DesignTokens.curve
        return LookSettings.motion(.timingCurve(c[0], c[1], c[2], c[3], duration: seconds))
    }
    /// The remote arrives a little faster than it leaves.
    static func focusMotion(_ focused: Bool) -> Animation? { curve(focused ? DesignTokens.focusInTime : DesignTokens.focusOutTime) }
}

/// The name, as it stands on the sign-in and About pages.
struct Wordmark: View {
    var role = TypeRole.pageName
    var body: some View { Text("Pictureshow").look(role).foregroundStyle(Theme.text).lineLimit(1).minimumScaleFactor(0.5) }
}

#if os(iOS)
/// The one main button of a page (Play, Resume, Sign in) or, quiet, one beside it.
struct LookButtonStyle: ButtonStyle {
    var main = true
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .look(.button).lineLimit(4).multilineTextAlignment(.center)
            .padding(.horizontal, DesignTokens.buttonPadding).padding(.vertical, 6)
            .frame(minHeight: DesignTokens.buttonHeight)
            .foregroundStyle(main ? Theme.onMain : Theme.text)
            .background(Capsule().fill(main ? Theme.main : Theme.quietButton))
            .opacity(enabled ? (configuration.isPressed ? 0.8 : 1) : 0.4)
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
            .animation(Theme.curve(DesignTokens.pressTime), value: configuration.isPressed)
            .contentShape(Capsule())
    }
}
#endif

extension View {
    /// A page's main button. On Apple TV it rests as quiet as its neighbours and turns white under the remote.
    @ViewBuilder func primaryAction() -> some View {
        #if os(tvOS)
        self.buttonStyle(TVActionStyle())
        #else
        self.buttonStyle(LookButtonStyle())
        #endif
    }

    /// Apple TV: `captioned` draws a round icon button with its name under it (a Detail row that would not fit labelled).
    /// `on` is the viewer's own mark (amber): a favorite's heart, or with `disc` the watched disc.
    @ViewBuilder func secondaryAction(captioned: Bool = false, on: Bool = false, disc: Bool = false) -> some View {
        #if os(tvOS)
        if captioned { self.buttonStyle(TVCaptionedIconStyle(on: on, disc: disc)) } else { self.buttonStyle(TVActionStyle()) }
        #else
        self.buttonStyle(LookButtonStyle(main: false))
        #endif
    }

    #if os(tvOS)
    /// One of a title's round buttons, each as wide as the next so their names never touch.
    func roundAction(on: Bool = false, disc: Bool = false) -> some View {
        buttonStyle(TVCaptionedIconStyle(on: on, disc: disc)).frame(minWidth: 136)
    }
    #endif

    /// Standard page background, edge to edge.
    func pageBackground() -> some View {
        background(Theme.background.ignoresSafeArea())
    }
}

/// Section heading for shelves and detail sections.
struct SectionHeader: View {
    let title: String
    var body: some View {
        Text(title).look(.rowHeading).foregroundStyle(Theme.text)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A row's heading that opens the whole of it: the heading as any other, with a small arrow, white under the remote.
struct HeadingLinkStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { HeadingLinkBody(configuration: configuration) }
}

private struct HeadingLinkBody: View {
    let configuration: ButtonStyleConfiguration
    #if os(tvOS)
    @Environment(\.isFocused) private var focused
    #else
    private let focused = false
    #endif
    @Environment(\.dynamicTypeSize) private var textSize
    var body: some View {
        HStack(spacing: platformValue(tv: 14, touch: 6)) {
            configuration.label.look(.rowHeading).lineLimit(textSize.isAccessibilitySize ? 3 : 1).multilineTextAlignment(.leading)
            Image(systemName: "chevron.forward").font(.system(size: platformValue(tv: 24, touch: 14), weight: .bold))
                .foregroundStyle(focused ? DesignTokens.onFocus : Theme.quiet)
        }
        .foregroundStyle(focused ? DesignTokens.onFocus : Theme.text)
        #if os(tvOS)
        .padding(.horizontal, 24).padding(.vertical, 8)
        .background(Capsule().fill(focused ? Theme.focused : .clear))
        .padding(.horizontal, -24).padding(.vertical, -8)
        .animation(Theme.focusMotion(focused), value: focused)
        #else
        .frame(minHeight: 44).contentShape(Rectangle()).padding(.vertical, -9)
        .opacity(configuration.isPressed ? 0.6 : 1)
        #endif
    }
}

/// A full-screen message for empty and failed states, with an optional retry.
struct MessageView: View {
    let symbol: String
    let title: String
    var message: String?
    var actionTitle: String?
    var action: (() -> Void)?
    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: symbol).font(.system(size: DesignTokens.emptyIcon * 0.8, weight: .light)).foregroundStyle(Theme.quiet)
            Text(title).look(.rowHeading).multilineTextAlignment(.center)
            if let message { Text(message).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center).frame(maxWidth: 520) }
            if let actionTitle, let action {
                Button(actionTitle, action: action).primaryAction().padding(.top, 6)
            }
        }
        .padding(40)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// A thin progress bar for partly watched items.
struct ProgressStrip: View {
    let value: Double
    /// Over a picture the colours don't follow the page's.
    var onPicture = true
    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(onPicture ? DesignTokens.playerRest : Theme.track)
                Capsule().fill(onPicture ? DesignTokens.playerPlayed : Theme.amber).frame(width: max(DesignTokens.progressHeight, geo.size.width * value))
            }
        }
        .frame(height: DesignTokens.progressHeight)
        .accessibilityHidden(true)
    }
}

enum Format {
    /// "2014 · 1h 54m left · ★ 7.3": the line may break between two facts, never inside one.
    static func facts(_ parts: [String]) -> String {
        parts.map { $0.replacingOccurrences(of: " ", with: "\u{00a0}") }.joined(separator: "\u{00a0}· ")
    }

    static func clock(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "0:00" }
        let s = Int(seconds.rounded(.down))
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }

    /// "1h 52m", "14m".
    static func runtime(_ ticks: Int64?) -> String? { Catalog.runtimeLabel(ticks).nilIfBlank }

    /// "38m left" for a partly watched item.
    static func remaining(_ item: MediaItem) -> String? {
        CatalogRules.timeLeft(item)
    }

    /// "S1 · E3" style label for episodes, localized words left to the system where possible.
    /// "S1 E3", or the day it aired where the numbers are only a date (CAT-35).
    static func episode(_ item: MediaItem) -> String { item.episodeMarker ?? "" }

    static func endsAt(remainingSeconds: Double) -> String {
        let end = Date().addingTimeInterval(max(0, remainingSeconds))
        let formatter = DateFormatter()
        formatter.locale = Words.locale
        formatter.dateStyle = .none
        formatter.timeStyle = .short
        return tr("Ends at {time}", ["time": Words.given(formatter.string(from: end))])
    }
}

import PictureshowCore

extension String {
    var nilIfBlank: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}

#if os(tvOS)
/// Everything the remote can press turns white with dark ink and keeps its size; only pictures grow.
struct TVActionStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { TVActionBody(configuration: configuration) }
}

private struct TVActionBody: View {
    let configuration: ButtonStyleConfiguration
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        configuration.label
            .look(.button).lineLimit(1)
            .padding(.horizontal, DesignTokens.buttonPadding).frame(minHeight: DesignTokens.buttonHeight)
            .foregroundStyle(focused ? Theme.onFocused : Theme.text)
            .background(Capsule().fill(focused ? Theme.focused : Theme.quietButton))
            .opacity(enabled ? 1 : 0.45)
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// A round button with its name under it.
struct TVCaptionedIconStyle: ButtonStyle {
    var on = false
    var disc = false
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.labelStyle(TVCaptionedIconLabel(pressed: configuration.isPressed, on: on, disc: disc))
    }
}

private struct TVCaptionedIconLabel: LabelStyle {
    let pressed, on, disc: Bool
    func makeBody(configuration: Configuration) -> some View { TVCaptionedIconBody(configuration: configuration, pressed: pressed, on: on, disc: disc) }
}

private struct TVCaptionedIconBody: View {
    let configuration: LabelStyleConfiguration
    let pressed, on, disc: Bool
    @Environment(\.isFocused) private var focused

    var body: some View {
        VStack(spacing: DesignTokens.roundButtonLabelGap) {
            configuration.icon
                .font(.system(size: 32, weight: .medium))
                .frame(width: DesignTokens.roundButton, height: DesignTokens.roundButton)
                .foregroundStyle(on && disc ? Theme.onAmber : focused ? Theme.onFocused : on ? Theme.amber : Theme.text)
                // What is on stays amber inside the remote's white, so a press shows at once.
                .background(Circle().fill(Theme.amber).padding(focused ? 8 : 0).opacity(on && disc ? 1 : 0))
                .background(Circle().fill(focused ? Theme.focused : Theme.quietButton))
                .scaleEffect(pressed ? DesignTokens.pressScale : 1)
            configuration.title.look(.small)
                .foregroundStyle(focused ? Theme.text : Theme.muted)
                .lineLimit(1).fixedSize()
        }
        .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// A picture under the remote: a little larger, with a white ring standing clear of it.
struct TVCardStyle<Outline: InsettableShape>: ButtonStyle {
    let shape: Outline
    func makeBody(configuration: Configuration) -> some View { TVCardBody(configuration: configuration, shape: shape) }
}

private struct TVCardBody<Outline: InsettableShape>: View {
    let configuration: ButtonStyleConfiguration
    let shape: Outline
    @Environment(\.isFocused) private var focused

    var body: some View {
        let reach = DesignTokens.ringGap + DesignTokens.ringWidth
        configuration.label
            .clipShape(shape)
            .overlay { if focused { shape.inset(by: -reach).strokeBorder(Theme.focused, lineWidth: DesignTokens.ringWidth) } }
            .shadow(color: focused ? DesignTokens.shadow : .clear, radius: DesignTokens.shadowBlur / 2, y: DesignTokens.shadowOffset)
            .scaleEffect(focused ? (configuration.isPressed ? 1.02 : DesignTokens.cardScale) : 1)
            .animation(Theme.focusMotion(focused), value: focused)
            .animation(Theme.curve(DesignTokens.pressTime), value: configuration.isPressed)
    }
}

/// A face in a row: the ring goes round the picture, not round the name under it.
struct FaceRing: ViewModifier {
    @Environment(\.isFocused) private var focused
    func body(content: Content) -> some View {
        let reach = DesignTokens.ringGap + DesignTokens.ringWidth
        content
            .overlay { if focused { Circle().inset(by: -reach).strokeBorder(Theme.focused, lineWidth: DesignTokens.ringWidth) } }
            .scaleEffect(focused ? DesignTokens.cardScale : 1)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// Draws nothing of its own: what is inside shows the focus.
struct TVPlainStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.8 : 1) }
}

extension ButtonStyle where Self == TVCardStyle<RoundedRectangle> {
    static var lookCard: Self { TVCardStyle(shape: RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)) }
}
extension ButtonStyle where Self == TVCardStyle<Circle> {
    static var lookFace: Self { TVCardStyle(shape: Circle()) }
}
#endif

/// The label of a destructive list row (Sign out, Disconnect); not for swipe actions or menus, which draw their own. tvOS draws a focused row white, and the system's
/// light destructive red on it is close to unreadable (measured on the Seerr Disconnect row), so a focused row uses a
/// deep red instead.
struct DestructiveLabel: View {
    let title: String
    var systemImage: String? = nil
    @Environment(\.isFocused) private var focused
    init(_ title: String, systemImage: String? = nil) { self.title = title; self.systemImage = systemImage }
    var body: some View {
        Group {
            if let systemImage { Label(title, systemImage: systemImage) } else { Text(title) }
        }
        .foregroundStyle(Self.color(focused: focused))
    }
    static func color(focused: Bool) -> Color {
        #if os(tvOS)
        focused ? Color(red: 0.62, green: 0.07, blue: 0.09) : Theme.warning
        #else
        Theme.warning
        #endif
    }
}

/// Lays its children out left to right and starts a new line when the next one would pass the offered width, so a row
/// of buttons never makes its page wider than the screen.
struct WrappingRow: Layout {
    var spacing: CGFloat = 8
    var lineSpacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let lines = arrange(width: proposal.width ?? .infinity, subviews: subviews)
        let width = lines.map(\.width).max() ?? 0
        let height = lines.map(\.height).reduce(0, +) + lineSpacing * CGFloat(max(0, lines.count - 1))
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for line in arrange(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for index in line.indices {
                let size = subviews[index].sizeThatFits(.unspecified)
                subviews[index].place(at: CGPoint(x: x, y: y + (line.height - size.height) / 2), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += line.height + lineSpacing
        }
    }

    private struct Line { var indices: [Int] = []; var width: CGFloat = 0; var height: CGFloat = 0 }

    private func arrange(width: CGFloat, subviews: Subviews) -> [Line] {
        var lines: [Line] = [Line()]
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(.unspecified)
            let extra = lines[lines.count - 1].indices.isEmpty ? size.width : spacing + size.width
            if !lines[lines.count - 1].indices.isEmpty && lines[lines.count - 1].width + extra > width {
                lines.append(Line())
            }
            let added = lines[lines.count - 1].indices.isEmpty ? size.width : spacing + size.width
            lines[lines.count - 1].indices.append(index)
            lines[lines.count - 1].width += added
            lines[lines.count - 1].height = max(lines[lines.count - 1].height, size.height)
        }
        return lines.filter { !$0.indices.isEmpty }
    }
}
