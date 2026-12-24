// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI

/// CAT-41: a text that may not fit its page. Where it is cut, OK opens it whole beside the page on Apple TV, and a tap opens it
/// in place on touch. A text that fits is only text, and the remote passes it by.
struct LongText: View {
    let text: String
    let title: String
    var lines = 4
    var font: Font = platformValue(tv: .callout, touch: .body)
    var color: Color = platformValue(tv: Theme.muted, touch: .primary)
    @State private var shown: CGFloat = 0
    @State private var whole: CGFloat = 0
    @State private var open = false
    private var cut: Bool { whole > shown + 2 }

    var body: some View {
        #if os(tvOS)
        Group {
            if cut { Button { open = true } label: { words }.buttonStyle(TVTextStyle()) } else { words }
        }
        .fullScreenCover(isPresented: $open) {
            TVPanel(title) {
                ForEach(Array(Self.parts(text).enumerated()), id: \.offset) { _, part in
                    Text(part).font(.callout).frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, TVRow.inset).padding(.vertical, 14).modifier(TVReadable())
                }
            }
            .onExitCommand { open = false }
        }
        #else
        words
            .contentShape(Rectangle())
            .onTapGesture { if cut || open { withAnimation(LookSettings.motion(.easeInOut(duration: 0.2))) { open.toggle() } } }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(text)
        #endif
    }

    private var words: some View {
        Text(text).font(font).foregroundStyle(color).lineLimit(expanded ? nil : lines).multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { if !expanded { shown = $0 } }
            .background(alignment: .top) {
                Text(text).font(font).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).hidden()
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { whole = $0 }
                    .accessibilityHidden(true)
            }
    }

    private var expanded: Bool {
        #if os(iOS)
        return open
        #else
        return false
        #endif
    }

    /// Steps the remote can move through: a paragraph each, and a very long one by its sentences.
    static func parts(_ text: String, most: Int = 420) -> [String] {
        text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.flatMap { paragraph -> [String] in
            guard paragraph.count > most else { return [paragraph] }
            var parts: [String] = [], current = ""
            paragraph.enumerateSubstrings(in: paragraph.startIndex..., options: .bySentences) { sentence, _, _, _ in
                guard let sentence else { return }
                if !current.isEmpty, current.count + sentence.count > most { parts.append(current); current = "" }
                current += sentence
            }
            return parts + (current.isEmpty ? [] : [current])
        }
    }
}

#if os(tvOS)
/// A cut text under the remote: a quiet plate and an outline, so it doesn't read as one of the page's buttons.
private struct TVTextStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { Plate(configuration: configuration) }
    private struct Plate: View {
        let configuration: ButtonStyleConfiguration
        @Environment(\.isFocused) private var focused
        var body: some View {
            configuration.label.background {
                RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(Color.white.opacity(focused ? 0.14 : 0))
                    .overlay(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).strokeBorder(Color.white.opacity(focused ? 0.85 : 0), lineWidth: 3))
                    .padding(.horizontal, -18).padding(.vertical, -12)
            }
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
        }
    }
}
#endif
