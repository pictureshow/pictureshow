// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import SwiftUI

/// The time bar of everything that plays. The system's slider only follows a finger that starts on its knob; here the bar goes
/// to wherever a finger lands on it, and a knob that is taken hold of doesn't jump under the finger.
struct SeekBar: View {
    /// Read anew each time: given a fixed value, iOS 27's slider never says that the finger is up once the clock redraws it.
    let position: () -> Double
    let total: Double
    /// Where the finger is, until it's up.
    @Binding var finger: Double?
    /// A finger is on it, or has left it.
    var held: (Bool) -> Void = { _ in }
    let seek: (Double) -> Void

    @Environment(\.isEnabled) private var enabled
    @GestureState private var down = false
    @State private var grip: CGFloat?

    var body: some View {
        // Fingers never reach it, so what sets it is VoiceOver or a keyboard: nobody says "done" there, and it jumps at once.
        Slider(value: Binding(get: { min(finger ?? position(), total) }, set: { seek($0) }), in: 0...total)
        .overlay {
            GeometryReader { space in
                Color.clear.contentShape(Rectangle())
                    .highPriorityGesture(DragGesture(minimumDistance: 0).updating($down) { _, down, _ in down = true }
                        .onChanged { move($0, across: space.size.width) }
                        .onEnded { _ in up() })
            }
            .padding(.vertical, -7)
            .allowsHitTesting(enabled)
            .accessibilityHidden(true)
        }
        // A touch the system takes away, for the way to the Home Screen, leaves the film where it is.
        .onChange(of: down) { if !down { grip = nil; finger = nil; held(false) } }
    }

    private func move(_ drag: DragGesture.Value, across width: CGFloat) {
        let half: CGFloat = if #available(iOS 26, *) { 19 } else { 14 }, length = max(1, width - 2 * half)
        if grip == nil {
            held(true)
            let off = half + length * min(1, max(0, position() / total)) - drag.startLocation.x
            grip = abs(off) < 24 ? off : 0
        }
        // A touch on the knob alone moves nothing.
        guard let grip, finger != nil || grip == 0 || abs(drag.translation.width) > 2 else { return }
        finger = total * min(1, max(0, (drag.location.x + grip - half) / length))
    }

    private func up() {
        grip = nil
        guard let target = finger else { return }
        seek(target)
        finger = nil
    }
}
#endif
