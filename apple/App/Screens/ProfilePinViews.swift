// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// AUTH-16..19 screens. A number pad rather than a text field: it works the same with the Siri Remote (focus moves
/// over the keys, a click types), touch, and a TV keyboard would show the digits on screen.
struct PinPad<Actions: View>: View {
    let title: String
    var subtitle: String?
    /// Room for the longest sentence of a step, so the keys stay where they were when a shorter one follows.
    var steady: CGFloat? = nil
    var note: String = ""
    /// Keys rest while a check runs or a wait lasts, so nobody types a PIN that would be thrown away.
    var keysOn: Bool = true
    /// Ten wrong tries or an unreadable PIN: the keys go and only the actions (the password route) remain.
    var padHidden: Bool = false
    /// Bumped by the owner to clear what was typed (after each try).
    var clearSignal: Int = 0
    let submit: (String) -> Void
    @ViewBuilder var actions: () -> Actions

    @State private var pin = ""
    @FocusState private var focus: String?

    #if os(iOS)
    @Environment(\.verticalSizeClass) private var height
    /// A phone on its side hasn't the height for the words and four rows of keys: they stand side by side.
    private var low: Bool { height == .compact && !padHidden }
    #else
    private let low = false
    #endif

    var body: some View {
        let layout = low ? AnyLayout(HStackLayout(spacing: 40)) : AnyLayout(VStackLayout(spacing: platformValue(tv: 22, touch: 14)))
        layout {
            VStack(spacing: platformValue(tv: 22, touch: 14)) {
                words
                if low { choices }
            }
            if !padHidden { pad }
            if !low { choices }
        }
        .frame(maxWidth: platformValue(tv: 720, touch: low ? 680 : 380))
        .onChange(of: clearSignal) { _, _ in pin = "" }
        // A disabled key can't hold focus, so after OK (or a wait) the remote would have nothing lit: back to 1.
        .onChange(of: pin.isEmpty) { _, empty in if empty, focus == "ok" || focus == "delete" { focus = "1" } }
        .onChange(of: keysOn) { _, on in if on, focus == nil, !padHidden { focus = "1" } }
        .defaultFocus($focus, padHidden ? nil : "1")
    }

    @ViewBuilder private var words: some View {
        Text(title).look(platformValue(tv: .pageName, touch: .rowHeading)).multilineTextAlignment(.center)
            .accessibilityAddTraits(.isHeader)
        if let subtitle {
            Text(subtitle).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(minHeight: steady, alignment: .top)
        }
        Text(pin.isEmpty ? "–" : String(repeating: "●", count: pin.count))
            .font(.title.monospaced()).tracking(platformValue(tv: 12, touch: 7)).frame(minHeight: platformValue(tv: 56, touch: 40))
            .accessibilityLabel(pin.isEmpty ? tr("No digits entered") : trn(pin.count, "{n} digit entered", "{n} digits entered"))
            .accessibilityIdentifier("pin.dots")
        Text(note).look(.body).foregroundStyle(Theme.warning).multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .frame(minHeight: platformValue(tv: 34, touch: 22))
            .accessibilityIdentifier("pin.note")
    }

    private var pad: some View {
        VStack(spacing: platformValue(tv: 18, touch: 12)) {
            ForEach(["123", "456", "789"], id: \.self) { row in
                HStack(spacing: platformValue(tv: 22, touch: 16)) {
                    ForEach(Array(row), id: \.self) { digit in key(String(digit)) { type(digit) } }
                }
            }
            HStack(spacing: platformValue(tv: 22, touch: 16)) {
                key("⌫", label: tr("Delete last digit"), enabled: keysOn && !pin.isEmpty, id: "delete") { pin = String(pin.dropLast()) }
                key("0") { type("0") }
                key(tr("OK"), enabled: keysOn && !pin.isEmpty, primary: true, id: "ok") { if keysOn, !pin.isEmpty { submit(pin) } }
            }
        }
    }

    private var choices: some View {
        VStack(spacing: platformValue(tv: 14, touch: 6)) { actions() }
            .padding(.top, platformValue(tv: 12, touch: 6))
    }

    private func type(_ digit: Character) {
        if keysOn, !padHidden, pin.count < ProfilePin.maxLength { pin.append(digit) }
    }

    private func key(_ text: String, label: String? = nil, enabled: Bool? = nil, primary: Bool = false, id: String? = nil, action: @escaping () -> Void) -> some View {
        // A key that can't be pressed yet looks like the others: dark words on a dimmed bright key can't be read.
        let primary = primary && (enabled ?? keysOn)
        return Button(action: action) {
            Text(text)
                .look(.rowHeading, primary ? .bold : .medium)
                .frame(width: platformValue(tv: 150, touch: 84), height: platformValue(tv: 76, touch: 58))
                #if !os(tvOS)
                .foregroundStyle(primary ? Theme.onMain : Theme.text)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(primary ? Theme.main : Theme.quietButton))
                .contentShape(Rectangle())
                #endif
        }
        #if os(tvOS)
        .buttonStyle(PinKeyStyle(primary: primary))
        .opacity((enabled ?? keysOn) ? 1 : 0.5)
        #else
        .buttonStyle(.plain) // dims a key that is off by itself
        #endif
        .disabled(!(enabled ?? keysOn))
        .focused($focus, equals: id ?? text)
        .accessibilityLabel(label ?? text)
        .accessibilityIdentifier("pin.key.\(id ?? text)")
    }
}

#if os(tvOS)
/// A pad key on Apple TV. The bordered system style takes the app tint for both fill and digit, so unfocused digits
/// vanished; here the digit stays white on the surface, the focused key goes white with a dark digit .
private struct PinKeyStyle: ButtonStyle {
    let primary: Bool
    func makeBody(configuration: Configuration) -> some View { PinKeyBody(configuration: configuration, primary: primary) }
}

private struct PinKeyBody: View {
    let configuration: ButtonStyleConfiguration
    let primary: Bool
    @Environment(\.isFocused) private var focused
    var body: some View {
        configuration.label
            .foregroundStyle(focused ? Theme.onFocused : Theme.text)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(focused ? Theme.focused : Theme.quietButton))
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
    }
}
#endif

/// Runs PIN tries (the hash runs off the main actor), keeps the pad's note, and counts a wait down on the monotonic clock.
struct PinEntry<Actions: View>: View {
    @EnvironmentObject private var app: AppModel
    let key: String
    let title: String
    var subtitle: String?
    /// Unlocking by default; Settings passes `confirmForChange`, which counts the same way (AUTH-19).
    var confirmingChange = false
    let onUnlocked: () -> Void
    @ViewBuilder var actions: () -> Actions

    @State private var busy = false
    @State private var note = ""
    @State private var waitSeconds = 0
    @State private var tries = 0
    @State private var waitRevision = 0

    private var passwordOnly: Bool { app.pins.passwordOnly(key) }

    var body: some View {
        PinPad(title: title, subtitle: subtitle, note: shownNote, keysOn: !busy && waitSeconds == 0, padHidden: passwordOnly,
               clearSignal: tries, submit: submit, actions: actions)
            // A wait carried over (from another screen, or a restart) shows straight away and counts down.
            .task(id: waitRevision) { await countDown() }
    }

    private var shownNote: String {
        if app.pins.unreadable.contains(key) {
            return tr("This PIN couldn't be read on this device, so the viewer stays locked. Sign in with the password, then set a new PIN in Settings.")
        }
        if passwordOnly { return tr("Too many wrong PINs, so the PIN is off. Sign in with the password, then set a new PIN in Settings.") }
        if waitSeconds >= 60 { return tr("Too many tries. Try again in {n} min.", ["n": counted((waitSeconds + 59) / 60)]) }
        if waitSeconds > 0 { return tr("Too many tries. Try again in {n} s.", ["n": counted(waitSeconds)]) }
        return note
    }

    private func submit(_ pin: String) {
        guard !busy else { return }
        busy = true
        Task {
            let now = ProfilePin.monotonicNow()
            let result = confirmingChange ? await app.pins.confirmForChange(key, pin: pin, now: now) : await app.pins.verify(key, pin: pin, now: now)
            busy = false
            tries += 1
            switch result {
            case .unlocked: note = ""; onUnlocked()
            case .wrong: note = tr("That PIN didn't match. Try again.")
            case .wait: note = ""; waitRevision += 1
            case .lockedOut: note = ""
            case .unavailable: note = tr("The PIN couldn't be checked on this device, so the viewer stays locked. Sign in with the password.")
            }
        }
    }

    private func countDown() async {
        while !Task.isCancelled {
            let left = app.pins.lock(key).map { ProfilePin.lockedOut($0) ? 0 : ProfilePin.cooldown($0, now: ProfilePin.monotonicNow()) } ?? 0
            waitSeconds = Int((left + 999) / 1000)
            if left <= 0 { return }
            try? await Task.sleep(for: .milliseconds(250))
        }
    }
}

/// A plain text action under the pad (the password route, Switch user, Cancel).
struct PinAction: View {
    let title: String
    let id: String
    let action: () -> Void
    var body: some View {
        Button(title, action: action)
            #if os(tvOS)
            .buttonStyle(TVActionStyle())
            #else
            .look(.body, .semibold)
            .frame(minHeight: 44)
            #endif
            .accessibilityIdentifier("pin.\(id)")
    }
}

/// The whole-app lock when Pictureshow opens on a viewer with a PIN, comes back after five minutes away, or lands on
/// one by any route other than the chooser. Nothing behind it is built, so no row, deep link or playback entry runs.
struct ProfileLockScreen: View {
    @EnvironmentObject private var app: AppModel
    let account: Account

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                PinEntry(key: account.key, title: tr("Enter the PIN for {user}", ["user": account.username]),
                         subtitle: tr("This viewer has a PIN on this device."), onUnlocked: {}) {
                    PinAction(title: tr("Switch user"), id: "switch") { leave() }
                    PinAction(title: tr("Forgot the PIN? Sign in with the password"), id: "password") { app.signingInAgain = account }
                }
                .padding(.vertical, platformValue(tv: 40, touch: 32))
                .padding(.horizontal, Theme.gutter)
                // Centred on screen when it fits; scrolls on a short landscape phone.
                .frame(maxWidth: .infinity, minHeight: geometry.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .pageBackground()
        #if os(tvOS)
        .onExitCommand { leave() }
        #endif
        .accessibilityIdentifier("pin.lock")
    }

    private func leave() {
        #if os(iOS)
        // The code that opened the app was scanned for this viewer.
        app.scanned = nil
        #endif
        app.leaveLockedViewer()
    }
}

/// Asked before switching to a viewer with a PIN (AUTH-16); the open viewer stays until the PIN is right.
struct ProfilePinSwitchSheet: View {
    @EnvironmentObject private var app: AppModel
    let account: Account

    var body: some View {
        PinEntry(key: account.key, title: tr("Enter the PIN for {user}", ["user": account.username]), onUnlocked: { app.choose(account) }) {
            PinAction(title: tr("Forgot the PIN? Sign in with the password"), id: "password") {
                app.pinSwitch = nil
                app.signingInAgain = account
            }
            PinAction(title: tr("Cancel"), id: "cancel") { app.pinSwitch = nil }
        }
        .padding(platformValue(tv: 40, touch: 24))
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pageBackground()
        .accessibilityIdentifier("pin.switch-sheet")
    }
}

/// Set or change: type the new PIN twice. The caller already has permission for this viewer.
struct ProfilePinSetup: View {
    let name: String
    let onDone: (String) -> Void
    let onCancel: () -> Void
    @State private var first: String?
    @State private var note = ""
    @State private var tries = 0

    var body: some View {
        PinPad(title: first == nil ? tr("Choose a PIN") : tr("Type the PIN again"),
               subtitle: first == nil
                   ? tr("{least} to {most} digits. Pictureshow asks for it before anyone opens {user} on this device.",
                        ["least": counted(ProfilePin.minLength), "most": counted(ProfilePin.maxLength), "user": name])
                   : tr("Type the same PIN again to turn it on for {user}.", ["user": name]),
               steady: platformValue(tv: nil, touch: 44),
               note: note, clearSignal: tries, submit: submit) {
            PinAction(title: tr("Cancel"), id: "cancel", action: onCancel)
        }
    }

    private func submit(_ pin: String) {
        tries += 1
        guard let chosen = first else {
            if ProfilePin.valid(pin) { first = pin; note = "" }
            else { note = tr("A PIN is {least} to {most} digits.", ["least": counted(ProfilePin.minLength), "most": counted(ProfilePin.maxLength)]) }
            return
        }
        if chosen == pin { onDone(pin) } else { first = nil; note = tr("Those PINs didn't match. Type the new PIN again.") }
    }
}

/// AUTH-16 and AUTH-19 Settings rows for the open viewer: set, change, ask when Pictureshow opens, and turn off.
/// Every change but the first PIN asks for the current PIN, since a viewer can be open without anyone having typed it.
struct ProfilePinSettingsSection: View {
    @EnvironmentObject private var app: AppModel
    @State private var flow: PinFlow?
    @State private var error: String?

    enum Change: Equatable { case newPin, remove, askOnStart(Bool) }
    struct PinFlow: Identifiable, Equatable {
        var change: Change
        var confirmed: Bool
        var id: String { "\(change)" }
    }

    var body: some View {
        if let account = app.account, app.pins.unlocked == account.key {
            let lock = app.pins.lock(account.key)
            let hasPin = app.pins.hasPin(account.key)
            SettingsBlock {
                SettingsButton(hasPin ? tr("Change PIN") : tr("Set a PIN")) {
                    start(.newPin, account)
                }
                .accessibilityIdentifier("settings.pin")
                // On this one row: a list hands a section's sheet to each of its rows, and then they close one another.
                // Closing the sheet ends a permission the new-PIN screen never used (AUTH-19); the viewer changing ends
                // it in the store.
                .sheet(item: $flow, onDismiss: { app.pins.dropChangeGrant() }) { current in
                    sheet(current, account: account, askOnStart: lock?.askOnStart ?? true).environmentObject(app)
                }
                // Leaving the PIN settings ends a password proof too (AUTH-19). A sheet over the section (tvOS presents
                // it full screen) is not leaving.
                .onDisappear { if flow == nil { app.pins.leftPinSettings() } }
                if let lock {
                    SettingsToggle(tr("Ask when Pictureshow opens"), isOn: Binding(get: { lock.askOnStart }, set: { start(.askOnStart($0), account) }))
                        .accessibilityIdentifier("settings.pin-ask-on-open")
                }
                if hasPin {
                    SettingsButton(tr("Turn off PIN"), role: .destructive) { start(.remove, account) }
                        .accessibilityIdentifier("settings.pin-remove")
                }
                if let error { SettingsNote(error, warning: true) }
            }
        }
    }

    private func start(_ change: Change, _ account: Account) {
        error = nil
        if app.pins.changeNeedsPin(account.key) { flow = PinFlow(change: change, confirmed: false); return }
        if change == .newPin { flow = PinFlow(change: .newPin, confirmed: true) } else { apply(change, account) }
    }

    @ViewBuilder private func sheet(_ current: PinFlow, account: Account, askOnStart: Bool) -> some View {
        Group {
            if !current.confirmed {
                PinEntry(key: account.key, title: tr("Enter the current PIN for {user}", ["user": account.username]), confirmingChange: true, onUnlocked: {
                    if current.change == .newPin { flow = PinFlow(change: .newPin, confirmed: true) } else { flow = nil; apply(current.change, account) }
                }) {
                    PinAction(title: tr("Cancel"), id: "cancel") { flow = nil }
                }
            } else {
                ProfilePinSetup(name: account.username, onDone: { pin in
                    // Saved before the sheet closes, while the one-change permission still holds.
                    Task {
                        do {
                            try await app.pins.set(account.key, pin: pin, askOnStart: askOnStart)
                            flow = nil
                            #if os(tvOS)
                            WatchingShelf.clear()
                            #else
                            // JOIN-07: "Continue as" would let anyone with the device's passcode past the PIN.
                            KeptSignIns.shared.forget(account.key, app: app)
                            #endif
                        }
                        catch { self.error = tr("The PIN couldn't be saved on this device. Nothing changed; try again."); flow = nil }
                    }
                }, onCancel: { flow = nil })
            }
        }
        .padding(platformValue(tv: 40, touch: 24))
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pageBackground()
    }

    private func apply(_ change: Change, _ account: Account) {
        do {
            switch change {
            case .newPin: return
            case .remove: try app.pins.remove(account.key)
            case .askOnStart(let value): try app.pins.setAskOnStart(account.key, value)
            }
        } catch {
            self.error = tr("That change couldn't be saved on this device. Nothing changed; try again.")
        }
    }
}
