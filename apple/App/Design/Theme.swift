// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit

/// Pictureshow's palette, from `spec/design/tokens.json` (dark), with a light counterpart for iPhone and iPad
/// when the viewer picks Light or System in a light environment. Apple TV is always dark.
enum Theme {
    static let background = dynamic(dark: DesignTokens.background, light: Color(red: 0.969, green: 0.965, blue: 0.984))
    static let surface = dynamic(dark: DesignTokens.surface, light: Color(red: 0.925, green: 0.918, blue: 0.953))
    static let elevated = dynamic(dark: Color(red: 0.165, green: 0.180, blue: 0.239), light: .white)
    static let placeholder = dynamic(dark: DesignTokens.placeholder, light: Color(red: 0.875, green: 0.863, blue: 0.914))
    static let muted = dynamic(dark: DesignTokens.muted, light: Color(red: 0.365, green: 0.345, blue: 0.447))
    static let accent = dynamic(dark: DesignTokens.accent, light: Color(red: 0.357, green: 0.271, blue: 0.627))
    /// Text and glyphs drawn on the accent colour.
    static let onAccent = dynamic(dark: DesignTokens.onAccent, light: .white)
    /// The open place in the iPad's side bar, where the system writes in white: deep enough to read it on.
    static let sideBar = dynamic(dark: Color(red: 0.486, green: 0.388, blue: 0.839), light: Color(red: 0.357, green: 0.271, blue: 0.627))
    static let warning = dynamic(dark: DesignTokens.warning, light: Color(red: 0.62, green: 0.24, blue: 0.10))
    static let outline = DesignTokens.outline
    /// The chosen one of several places (a settings group, a tab): quieter than the accent, never mistaken for a button.
    static let selected = dynamic(dark: DesignTokens.selected, light: Color(red: 0.882, green: 0.847, blue: 0.965))
    static let onSelected = dynamic(dark: DesignTokens.onSelected, light: Color(red: 0.200, green: 0.137, blue: 0.408))
    #if os(tvOS)
    /// What the remote is on, everywhere on Apple TV.
    static let focused = DesignTokens.focused
    static let onFocused = DesignTokens.onFocused
    #endif

    #if os(tvOS)
    static let gutter: CGFloat = 80
    static let posterWidth: CGFloat = 248
    static let wideWidth: CGFloat = 420
    static let shelfSpacing: CGFloat = 48
    static let cardSpacing: CGFloat = 40
    static let corner: CGFloat = 12
    #else
    static let gutter: CGFloat = 20
    static let posterWidth: CGFloat = 124
    static let wideWidth: CGFloat = 248
    static let shelfSpacing: CGFloat = 28
    static let cardSpacing: CGFloat = 12
    static let corner: CGFloat = 10
    #endif

    private static func dynamic(dark: Color, light: Color) -> Color {
        Color(UIColor { traits in traits.userInterfaceStyle == .light ? UIColor(light) : UIColor(dark) })
    }
}

/// The Pictureshow wordmark: lowercase name with the accent full stop, as on Android and web.
struct Wordmark: View {
    var size: CGFloat = 28
    var body: some View {
        (Text("pictureshow").foregroundStyle(.primary) + Text(".").foregroundStyle(Theme.accent))
            .font(.system(size: size, weight: .heavy, design: .rounded))
            .accessibilityLabel("Pictureshow")
    }
}

/// The main call to action (Play, Resume, Sign in). On tvOS the system button style supplies
/// focus growth and motion; on touch devices it is a filled capsule in the accent colour.
struct PrimaryActionStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .padding(.horizontal, 22).padding(.vertical, 13)
            .frame(minHeight: 48)
            .foregroundStyle(Theme.onAccent)
            .background(Capsule().fill(Theme.accent.opacity(enabled ? 1 : 0.4)))
            .opacity(configuration.isPressed ? 0.75 : 1)
            .contentShape(Capsule())
    }
}

/// Play on a title's page, with the part already watched along its foot.
struct PlayStyle: ButtonStyle {
    var progress: Double?
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline).lineLimit(2).multilineTextAlignment(.center)
            .padding(.horizontal, 16).padding(.vertical, 6).frame(minHeight: 50)
            .foregroundStyle(Theme.onAccent)
            .background(Theme.accent)
            .overlay(alignment: .bottomLeading) {
                if let progress {
                    GeometryReader { box in
                        Theme.onAccent.opacity(0.2)
                        Theme.onAccent.opacity(0.75).frame(width: box.size.width * progress)
                    }.frame(height: 4).accessibilityHidden(true)
                }
            }
            .clipShape(Capsule())
            .opacity(configuration.isPressed ? 0.75 : 1)
            .contentShape(Capsule())
    }
}

/// The same size as Play and quieter.
struct OutlineActionStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline).lineLimit(2).multilineTextAlignment(.center)
            .padding(.horizontal, 16).padding(.vertical, 6).frame(minHeight: 50)
            .foregroundStyle(Theme.accent)
            .overlay(Capsule().strokeBorder(Theme.outline))
            .opacity(configuration.isPressed ? 0.7 : 1)
            .contentShape(Capsule())
    }
}

/// Secondary actions beside the main one.
struct SecondaryActionStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline.weight(.semibold))
            .padding(.horizontal, 16).padding(.vertical, 12)
            .frame(minHeight: 48)
            .foregroundStyle(.primary)
            .background(Capsule().fill(Theme.surface))
            .opacity(configuration.isPressed ? 0.7 : 1)
            .contentShape(Capsule())
    }
}

extension View {
    /// Main action button: native bordered-prominent focus on tvOS, accent capsule on touch.
    @ViewBuilder func primaryAction() -> some View {
        #if os(tvOS)
        self.buttonStyle(TVActionStyle(prominent: true))
        #else
        self.buttonStyle(PrimaryActionStyle())
        #endif
    }

    /// Apple TV: `captioned` draws a round icon button with its name under it (a Detail row that would not fit labelled).
    @ViewBuilder func secondaryAction(captioned: Bool = false) -> some View {
        #if os(tvOS)
        if captioned { self.buttonStyle(TVCaptionedIconStyle()) } else { self.buttonStyle(TVActionStyle(prominent: false)) }
        #else
        self.buttonStyle(SecondaryActionStyle())
        #endif
    }

    /// Standard page background, edge to edge.
    func pageBackground() -> some View {
        background(Theme.background.ignoresSafeArea())
    }
}

/// Section heading for shelves and detail sections.
struct SectionHeader: View {
    let title: String
    var body: some View {
        Text(title)
            #if os(tvOS)
            .font(.title3.weight(.semibold))
            #else
            .font(.title3.weight(.bold))
            #endif
            .foregroundStyle(.primary)
            .accessibilityAddTraits(.isHeader)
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
            Image(systemName: symbol).font(.system(size: 44, weight: .light)).foregroundStyle(Theme.muted)
            Text(title).font(.title3.weight(.semibold)).multilineTextAlignment(.center)
            if let message { Text(message).font(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center).frame(maxWidth: 520) }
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
    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(.black.opacity(0.45))
                Capsule().fill(Theme.accent).frame(width: max(4, geo.size.width * value))
            }
        }
        .frame(height: 4)
        .accessibilityHidden(true)
    }
}

enum Format {
    static func clock(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "0:00" }
        let s = Int(seconds.rounded(.down))
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }

    /// "1h 52m", "14m".
    static func runtime(_ ticks: Int64?) -> String? { Catalog.runtimeLabel(ticks).nilIfBlank }

    /// "38m left" for a partly watched item.
    static func remaining(_ item: MediaItem) -> String? {
        guard let total = item.runTimeTicks, total > 0, item.userData.playbackPositionTicks > 0 else { return nil }
        let left = max(0, total - item.userData.playbackPositionTicks)
        let minutes = max(1, Int(left / 600_000_000))
        return minutes >= 60 ? "\(minutes / 60)h \(minutes % 60)m left" : "\(minutes)m left"
    }

    /// "S1 · E3" style label for episodes, localized words left to the system where possible.
    /// "S1 E3", or the day it aired where the numbers are only a date (CAT-35).
    static func episode(_ item: MediaItem) -> String { item.episodeMarker ?? "" }

    static func endsAt(remainingSeconds: Double) -> String {
        let end = Date().addingTimeInterval(max(0, remainingSeconds))
        return "Ends at " + end.formatted(date: .omitted, time: .shortened)
    }
}

import PictureshowCore

extension String {
    var nilIfBlank: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}

#if os(tvOS)
/// Apple TV action button. The system bordered styles took the app tint for both fill and label, so a
/// secondary button's words vanished on the dark theme. Focus is white with dark text and a lift, as
/// in the system apps; unfocused, primary is the accent and secondary a translucent pill.
/// A round icon button with its name under it (Apple TV Detail, when the labelled action row would not fit).
struct TVCaptionedIconStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .labelStyle(TVCaptionedIconLabel(pressed: configuration.isPressed))
    }
}

private struct TVCaptionedIconLabel: LabelStyle {
    let pressed: Bool
    func makeBody(configuration: Configuration) -> some View {
        TVCaptionedIconBody(configuration: configuration, pressed: pressed)
    }
}

private struct TVCaptionedIconBody: View {
    let configuration: LabelStyleConfiguration
    let pressed: Bool
    @Environment(\.isFocused) private var focused

    var body: some View {
        VStack(spacing: 12) {
            configuration.icon
                .font(.headline)
                .frame(width: 80, height: 80)
                .foregroundStyle(focused ? Color.black : Color.white)
                .background(Circle().fill(focused ? Color.white : Color.white.opacity(0.16)))
                .scaleEffect(pressed ? 0.97 : (focused ? 1.08 : 1))
                .shadow(color: .black.opacity(focused ? 0.45 : 0), radius: 20, y: 12)
            configuration.title
                .font(.caption)
                .foregroundStyle(focused ? Color.white : Theme.muted)
                .lineLimit(1)
                .fixedSize()
        }
        .animation(.easeOut(duration: 0.15), value: focused)
    }
}

/// Play on a title's page, with the part already watched along its foot.
struct TVPlayStyle: ButtonStyle {
    var progress: Double?
    func makeBody(configuration: Configuration) -> some View { TVPlayBody(configuration: configuration, progress: progress) }
}

private struct TVPlayBody: View {
    let configuration: ButtonStyleConfiguration
    let progress: Double?
    @Environment(\.isFocused) private var focused

    var body: some View {
        let ink = focused ? Color.black : Theme.onAccent
        configuration.label
            .font(.headline).lineLimit(1)
            .padding(.horizontal, 40).frame(minHeight: 80)
            .foregroundStyle(ink)
            .background(focused ? Color.white : Theme.accent)
            .overlay(alignment: .bottomLeading) {
                if let progress {
                    GeometryReader { box in
                        ink.opacity(0.18)
                        ink.opacity(0.7).frame(width: box.size.width * progress)
                    }.frame(height: 6).accessibilityHidden(true)
                }
            }
            .clipShape(Capsule())
            .scaleEffect(configuration.isPressed ? 0.98 : (focused ? 1.05 : 1))
            .shadow(color: .black.opacity(focused ? 0.45 : 0), radius: 20, y: 12)
            .animation(.easeOut(duration: 0.15), value: focused)
    }
}

struct TVActionStyle: ButtonStyle {
    var prominent: Bool
    func makeBody(configuration: Configuration) -> some View {
        TVActionBody(configuration: configuration, prominent: prominent)
    }
}

private struct TVActionBody: View {
    let configuration: ButtonStyleConfiguration
    let prominent: Bool
    @Environment(\.isFocused) private var focused

    var body: some View {
        configuration.label
            .font(.headline)
            .lineLimit(1)
            .padding(.horizontal, 36).padding(.vertical, 18)
            .foregroundStyle(focused ? Color.black : (prominent ? Theme.onAccent : Color.white))
            .background(Capsule().fill(focused ? Color.white : (prominent ? Theme.accent : Color.white.opacity(0.16))))
            .scaleEffect(configuration.isPressed ? 0.97 : (focused ? 1.08 : 1))
            .shadow(color: .black.opacity(focused ? 0.45 : 0), radius: 20, y: 12)
            .animation(.easeOut(duration: 0.15), value: focused)
    }
}
#endif

/// A veil in the page colour behind hero text (title, synopsis, actions) over artwork. It is anchored to the text
/// block, not to a fraction of the art, so it covers the text at any hero height. At 0.9 the muted synopsis keeps
/// at least 4.5:1 over the worst art: pure white under the dark theme (veil needs >= 0.74) or pure black under the
/// light theme (>= 0.82).
struct HeroScrim: ViewModifier {
    var fade: CGFloat = platformValue(tv: 120, touch: 64)
    func body(content: Content) -> some View {
        content.background(alignment: .bottom) {
            VStack(spacing: 0) {
                LinearGradient(colors: [Theme.background.opacity(0), Theme.background.opacity(0.9)], startPoint: .top, endPoint: .bottom)
                    .frame(height: fade)
                Theme.background.opacity(0.9)
            }
            .padding(.top, -fade)
            #if os(tvOS)
            .ignoresSafeArea(edges: .horizontal)
            #endif
            .accessibilityHidden(true)
        }
    }
}

extension View {
    func heroScrim() -> some View { modifier(HeroScrim()) }
}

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
        focused ? Color(red: 0.62, green: 0.07, blue: 0.09) : Color(red: 1.0, green: 0.45, blue: 0.45)
        #else
        .red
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
