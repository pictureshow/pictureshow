// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import PictureshowCore
import SwiftUI
import UIKit

/// What a finger does on the picture itself: a tap, a hold (TOUCH-17), and up or down on the left half (TOUCH-18).
struct PictureTouches: UIViewRepresentable {
    let tap: () -> Void
    let hold: (Bool) -> Void
    /// Nil while swiping does nothing.
    let brightness: PlayerBrightness?

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView(), coordinator = context.coordinator
        view.backgroundColor = .clear
        view.isAccessibilityElement = false
        view.addGestureRecognizer(UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.tapped)))
        let hold = UILongPressGestureRecognizer(target: coordinator, action: #selector(Coordinator.held(_:)))
        hold.minimumPressDuration = 0.5
        view.addGestureRecognizer(hold)
        let swipe = UIPanGestureRecognizer(target: coordinator, action: #selector(Coordinator.swiped(_:)))
        swipe.maximumNumberOfTouches = 1
        swipe.delegate = coordinator
        view.addGestureRecognizer(swipe)
        return view
    }
    func updateUIView(_ view: UIView, context: Context) { context.coordinator.touches = self }
    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) { coordinator.touches.hold(false) }

    @MainActor final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var touches: PictureTouches
        init(_ touches: PictureTouches) { self.touches = touches }

        @objc func tapped() { touches.tap() }
        @objc func held(_ press: UILongPressGestureRecognizer) {
            switch press.state {
            case .began: touches.hold(true)
            case .ended, .cancelled, .failed: touches.hold(false)
            default: break
            }
        }
        @objc func swiped(_ pan: UIPanGestureRecognizer) {
            guard let view = pan.view, let brightness = touches.brightness else { return }
            switch pan.state {
            case .began: brightness.begin(on: view.window?.windowScene?.screen)
            case .changed: brightness.move(by: -pan.translation(in: view).y / max(1, view.bounds.height * 0.8))
            default: brightness.end()
            }
        }
        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard touches.brightness != nil, let pan = recognizer as? UIPanGestureRecognizer, let view = pan.view else { return false }
            let speed = pan.velocity(in: view), at = pan.location(in: view), moved = pan.translation(in: view)
            // The system's own swipes begin at the edges.
            let from = CGPoint(x: at.x - moved.x, y: at.y - moved.y)
            return abs(speed.y) > abs(speed.x) && from.x > 32 && from.x < view.bounds.midX && from.y > 56 && from.y < view.bounds.maxY - 56
        }
    }
}

/// TOUCH-18: the screen's brightness while a film is on, and the viewer's own again when it isn't.
@MainActor final class PlayerBrightness: ObservableObject {
    /// While a finger moves it, and for a moment after.
    @Published private(set) var shown: Double?
    private weak var screen: UIScreen?
    private var before: CGFloat?
    private var chosen: CGFloat?
    private var from: CGFloat = 0
    private var hiding: Task<Void, Never>?

    func begin(on screen: UIScreen?) {
        guard let screen else { return }
        self.screen = screen
        if before == nil { before = screen.brightness }
        from = screen.brightness
        hiding?.cancel()
        shown = from
    }
    func move(by share: Double) {
        guard let screen, before != nil else { return }
        let level = min(1, max(0, from + share))
        screen.brightness = level
        chosen = level
        shown = level
    }
    func end() {
        hiding?.cancel()
        hiding = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(700))
            if !Task.isCancelled { self?.shown = nil }
        }
    }
    /// Another app, or the lock screen, gets the brightness from before; coming back brings the film's.
    func away(_ away: Bool) {
        guard let screen, let before, let chosen else { return }
        screen.brightness = away ? before : chosen
    }
    func leave() {
        hiding?.cancel(); shown = nil
        if let screen, let before { screen.brightness = before }
        before = nil; chosen = nil
    }
}

/// What a finger is doing to the film, small at the top of the picture.
struct TouchNotice: View {
    let fast: Bool
    let brightness: Double?
    var body: some View {
        Group {
            if let brightness {
                HStack(spacing: 12) {
                    Image(systemName: brightness < 0.4 ? "sun.min.fill" : "sun.max.fill").frame(width: 24)
                    Capsule().fill(.white.opacity(0.3)).frame(width: 140, height: 4)
                        .overlay(alignment: .leading) { Capsule().fill(.white).frame(width: 140 * brightness, height: 4) }
                }
            } else if fast {
                HStack(spacing: 6) {
                    Text(PlaybackSpeeds.label(2)).monospacedDigit()
                    Image(systemName: "forward.fill").imageScale(.small)
                }
            }
        }
        .look(.button).foregroundStyle(.white)
        .padding(.horizontal, 16).frame(minHeight: 36)
        .background(.black.opacity(0.6), in: Capsule())
        .padding(.top, 24)
        .frame(maxHeight: .infinity, alignment: .top)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// TOUCH-16: every touch stops here. A tap shows how to unlock, a second's hold does it.
struct PlayerLock: View {
    /// Goes up when something else asks for the way out, as Escape does.
    let asked: Int
    /// It stays while the film stands.
    let paused: Bool
    @Binding var shown: Bool
    let unlock: () -> Void
    @State private var pressed = false
    @State private var hiding: Task<Void, Never>?
    /// For a screen reader or a switch it is an ordinary button, always there.
    private var assisted: Bool { UIAccessibility.isVoiceOverRunning || UIAccessibility.isSwitchControlRunning }

    var body: some View {
        ZStack(alignment: .bottom) {
            Color.clear.contentShape(Rectangle()).onTapGesture(perform: show).accessibilityHidden(true)
            // For translators: on the picture while the player's buttons are locked against touches.
            Label(tr("Locked · hold to unlock"), systemImage: pressed ? "lock.open.fill" : "lock.fill")
                .look(.button).foregroundStyle(.white)
                .padding(.horizontal, 22).frame(minHeight: 52)
                .background {
                    Capsule().fill(.black.opacity(0.7))
                        .overlay(alignment: .leading) {
                            GeometryReader { space in
                                Rectangle().fill(.white.opacity(0.25)).frame(width: pressed ? space.size.width : 0)
                                    .animation(pressed ? .linear(duration: 1) : .easeOut(duration: 0.15), value: pressed)
                            }
                        }
                        .clipShape(Capsule())
                }
                // Drawn or not, it takes the finger: a hold where it stands brings it and unlocks in one go.
                .opacity(shown || assisted || paused ? 1 : 0)
                .contentShape(Capsule())
                .onLongPressGesture(minimumDuration: 1, maximumDistance: 40, perform: unlock) { down in
                    pressed = down
                    if down { hiding?.cancel(); shown = true } else { show() }
                }
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction(.default, unlock)
                .accessibilityIdentifier("player-unlock")
                .padding(.bottom, 36)
        }
        .animation(LookSettings.motion(.easeInOut(duration: 0.2)), value: shown)
        .onAppear(perform: show)
        .onChange(of: asked) { show() }
        .onDisappear { hiding?.cancel() }
    }

    private func show() {
        shown = true
        hiding?.cancel()
        hiding = Task {
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled { shown = false }
        }
    }
}
#endif
