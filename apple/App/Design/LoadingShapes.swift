// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// What stands on a page while it is being read: for a moment nothing, then the page's own shapes with a slow sweep of light.
/// A page that arrives quickly never shows them.
struct LoadingShapes: View {
    enum Page { case home, shelves, posters, wide, title, rows, episodes }
    let page: Page
    @State private var shown = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        shapes
            // Zero, or shapes taller than their place would grow it and stand over what is above.
            .frame(minWidth: 0, maxWidth: .infinity, minHeight: 0, maxHeight: .infinity, alignment: .topLeading)
            .modifier(Sweep(moves: shown && !reduceMotion))
            .opacity(shown ? 1 : 0)
            .clipped()
            .task {
                try? await Task.sleep(for: .seconds(DesignTokens.loadingDelay))
                withAnimation(.easeOut(duration: DesignTokens.loadingFade)) { shown = true }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr("Loading"))
    }

    @ViewBuilder private var shapes: some View {
        switch page {
        case .home:
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                heading.padding(.top, platformValue(tv: 240, touch: 260))
                shelf(wide: true); shelf(wide: false)
            }
        case .shelves:
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) { shelf(wide: true); shelf(wide: false); shelf(wide: false) }.padding(.top, 12)
        case .posters: grid(width: DesignTokens.libraryPosterWidth, ratio: 1.5)
        case .wide: grid(width: Theme.wideWidth, ratio: 0.5625)
        case .title:
            VStack(alignment: .leading, spacing: 20) {
                Spacer().frame(height: platformValue(tv: 560, touch: 280))
                heading
                bar(platformValue(tv: 640, touch: 240), DesignTokens.factsType.line * 0.6)
                block(platformValue(tv: 360, touch: 300), DesignTokens.buttonHeight, DesignTokens.buttonHeight / 2).padding(.leading, Theme.gutter)
            }
        case .episodes:
            if isTelevision { cards(wide: true).padding(.top, 20) } else {
                VStack(alignment: .leading, spacing: 20) {
                    ForEach(0..<4, id: \.self) { _ in
                        HStack(spacing: 12) {
                            block(136, 77, Theme.corner)
                            VStack(alignment: .leading, spacing: 8) { block(150, 14, 5); block(60, 11, 4) }
                        }
                    }
                }
                .padding(.horizontal, Theme.gutter)
            }
        case .rows:
            VStack(alignment: .leading, spacing: 12) {
                ForEach(0..<8, id: \.self) { _ in
                    block(nil, DesignTokens.settingsRow, Theme.corner)
                }
            }
            .padding(.horizontal, Theme.gutter).padding(.top, 12)
        }
    }

    private var heading: some View { bar(platformValue(tv: 520, touch: 220), DesignTokens.pageNameType.line * 0.8) }

    private func shelf(wide: Bool) -> some View {
        VStack(alignment: .leading, spacing: Theme.headingSpacing) {
            bar(platformValue(tv: 280, touch: 140), DesignTokens.rowHeadingType.line * 0.6)
            cards(wide: wide)
        }
    }

    private func cards(wide: Bool) -> some View {
        HStack(spacing: Theme.cardSpacing) {
            ForEach(0..<8, id: \.self) { _ in
                let width = wide ? Theme.wideWidth : Theme.posterWidth
                block(width, wide ? width * 0.5625 : width * 1.5, Theme.corner)
            }
        }
        .padding(.leading, Theme.gutter)
        .frame(width: 0, alignment: .leading)
    }

    private func grid(width: CGFloat, ratio: CGFloat) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: width * 0.9), spacing: Theme.cardSpacing)], spacing: Theme.cardSpacing) {
            ForEach(0..<18, id: \.self) { _ in
                RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).fill(Theme.surface).aspectRatio(1 / ratio, contentMode: .fit)
            }
        }
        .padding(.horizontal, Theme.gutter).padding(.top, 12)
    }

    /// Where words will stand.
    private func bar(_ width: CGFloat, _ height: CGFloat) -> some View {
        block(width, height, height / 3).padding(.leading, Theme.gutter)
    }

    private func block(_ width: CGFloat?, _ height: CGFloat, _ radius: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: radius, style: .continuous).fill(Theme.surface)
            .frame(maxWidth: width ?? .infinity).frame(width: width, height: height)
    }
}

/// A soft light that crosses the shapes, and only the shapes.
private struct Sweep: ViewModifier {
    let moves: Bool
    func body(content: Content) -> some View {
        content.overlay {
            if moves {
                TimelineView(.animation) { time in
                    let at = time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: DesignTokens.loadingSweep) / DesignTokens.loadingSweep
                    GeometryReader { geo in
                        LinearGradient(colors: [.clear, Theme.raised, .clear], startPoint: .leading, endPoint: .trailing)
                            .frame(width: geo.size.width * 0.5)
                            .offset(x: geo.size.width * (at * 1.5 - 0.5))
                    }
                }
                .mask { content }
                .allowsHitTesting(false)
            }
        }
    }
}
