// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI

/// One line under a card. On Apple TV a name too long for it runs through while the remote is on the card, so all of it can be
/// read without opening the title; on iPhone and iPad the menu on a long press has the whole name.
struct CardLine: View {
    let text: String
    let role: TypeRole
    var weight: Font.Weight?
    init(_ text: String, _ role: TypeRole, _ weight: Font.Weight? = nil) { self.text = text; self.role = role; self.weight = weight }

    var body: some View {
        #if os(tvOS)
        line.lineLimit(1).opacity(runs ? 0 : 1)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { room = $0 }
            .overlay(alignment: .leading) {
                if focused {
                    line.lineLimit(1).fixedSize()
                        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { length = $0 }
                        .offset(x: direction == .rightToLeft ? along : -along)
                        .opacity(runs ? 1 : 0)
                }
            }
            // Where more of it follows, it fades out instead of being cut through a letter.
            .mask {
                HStack(spacing: 0) {
                    LinearGradient(colors: [.black.opacity(along > 0 ? 0 : 1), .black], startPoint: .leading, endPoint: .trailing).frame(width: 20)
                    Color.black
                    LinearGradient(colors: [.black, .black.opacity(runs && along == 0 ? 0 : 1)], startPoint: .leading, endPoint: .trailing).frame(width: 20)
                }
            }
            .task(id: "\(focused) \(room) \(length) \(text)") { await run() }
        #else
        line.lineLimit(1)
        #endif
    }

    private var line: some View { Text(text).look(role, weight) }

    #if os(tvOS)
    @Environment(\.cardFocused) private var focused
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.layoutDirection) private var direction
    @State private var room: CGFloat = 0
    @State private var length: CGFloat = 0
    @State private var along: CGFloat = 0
    private var runs: Bool { focused && length > room + 1 }

    private func run() async {
        along = 0
        guard runs else { return }
        let rest = length - room, time = Double(rest) / 60
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(1.2))
            guard !Task.isCancelled else { return }
            // With Reduce Motion the end stands there at once instead of running in.
            withAnimation(still ? nil : .linear(duration: time)) { along = rest }
            try? await Task.sleep(for: .seconds((still ? 0 : time) + 2))
            guard !Task.isCancelled else { return }
            withAnimation(still ? nil : .easeInOut(duration: 0.4)) { along = 0 }
            try? await Task.sleep(for: .seconds(2))
        }
    }
    #endif
}

#if os(tvOS)
/// A card's picture with its lines below, which know when the remote is on the picture.
struct FocusedCard<Picture: View, Below: View>: View {
    var spacing: CGFloat = Theme.captionSpacing
    @ViewBuilder let picture: () -> Picture
    @ViewBuilder let below: () -> Below
    @FocusState private var focused: Bool
    var body: some View {
        VStack(alignment: .leading, spacing: spacing) {
            picture().focused($focused)
            below().environment(\.cardFocused, focused)
        }
    }
}
#endif
