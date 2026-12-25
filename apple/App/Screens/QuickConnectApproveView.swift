// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import PictureshowCore
import SwiftUI

/// AUTH-15: Settings → Account → Add a device → Enter a Quick Connect code. The viewer types the code a TV shows and approves it with this device's
/// own sign-in; the TV then signs in as them.
struct QuickConnectApproveView: View {
    @EnvironmentObject private var app: AppModel
    let account: Account
    /// A new device was on the page before: its code has six places too.
    var nearby = false
    @State private var code = ""
    @State private var busy = false
    @State private var outcome: QuickConnectApproval.Result?
    @FocusState private var focused: Bool
    @Environment(\.scenePhase) private var phase
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        page.onChange(of: phase) { _, now in if now == .background, app.hasPin(account) { dismiss() } }
            .untouched { if $0, app.hasPin(account) { dismiss() } }
    }

    private var page: some View {
        ScrollView {
            VStack(spacing: 20) {
                Text("What code does it show?").look(.pageName).accessibilityAddTraits(.isHeader)
                Text("Six letters and numbers. It signs in as \(account.username) and can do everything you can.").look(.body).foregroundStyle(Theme.muted)
                TextField("Code", text: $code)
                    .font(.system(size: 30, weight: .bold, design: .monospaced)).multilineTextAlignment(.center)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .textContentType(.oneTimeCode)
                    .lookField(focused: focused)
                    .focused($focused)
                    .submitLabel(.go)
                    .onSubmit(approve)
                    .onChange(of: code) { outcome = nil; ViewerInput.shared.record() }
                    .accessibilityLabel("Code")
                if let outcome {
                    Label(message(outcome), systemImage: outcome == .approved ? "checkmark.circle.fill" : "exclamationmark.triangle").look(.body)
                        .foregroundStyle(outcome == .approved ? Theme.text : Theme.warning)
                }
                Button(action: approve) { if busy { ProgressView().tint(Theme.onMain).frame(maxWidth: .infinity) } else { Text("Let it in").frame(maxWidth: .infinity) } }
                    .primaryAction()
                    .disabled(busy || code.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: 480).padding(.horizontal, Theme.gutter).padding(.vertical, 28).frame(maxWidth: .infinity)
        }
        .navigationTitle("Quick Connect")
        .navigationBarTitleDisplayMode(.inline)
        .pageBackground()
        .onAppear { focused = true }
    }

    private func approve() {
        guard !busy else { return }
        guard QuickConnectApproval.valid(code) else { outcome = .invalidInput; return }
        guard let client = app.client else { outcome = .offline; return }
        busy = true; outcome = nil
        Task {
            let result = await client.approveQuickConnect(account: account, input: code)
            busy = false
            outcome = result
            if result == .signInRequired { app.expire(account) }
            UIAccessibility.post(notification: .announcement, argument: message(result))
        }
    }

    private func message(_ result: QuickConnectApproval.Result) -> String {
        switch result {
        case .approved: return "Done. The other device signs in as \(account.username) in a moment."
        case .invalidInput: return "Codes are 6 letters and numbers. Check it on the other device."
        case .wrongOrExpired: return nearby ? "Is this the code from a new TV? Pick it on the page before." : "That code didn't work. It may have run out: the other device shows a new one by itself, so enter the one it shows now."
        case .disabled: return "Signing in with a code is turned off on this server. Whoever runs it can turn on Quick Connect in its Dashboard."
        case .offline: return "Pictureshow can't reach your server right now. Check your connection and try again."
        case .signInRequired: return "Your sign-in on this device has ended. Sign in again, then enter the code."
        case .failed: return "The server couldn't take the code. Try again in a moment."
        }
    }
}
#endif
