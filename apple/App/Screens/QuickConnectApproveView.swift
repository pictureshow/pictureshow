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
                Text(tr("What code does it show?")).look(.pageName).accessibilityAddTraits(.isHeader)
                Text(tr("Six letters and numbers. It signs in as {user}.", ["user": account.username])).look(.body).foregroundStyle(Theme.muted)
                Text(tr("Only type a code from a device you know: it can then do everything {user} can.", ["user": account.username])).look(.body).foregroundStyle(Theme.muted)
                TextField(tr("Code"), text: $code)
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
                    .accessibilityLabel(tr("Code"))
                if let outcome {
                    Label(message(outcome), systemImage: outcome == .approved ? "checkmark.circle.fill" : "exclamationmark.triangle").look(.body)
                        .foregroundStyle(outcome == .approved ? Theme.text : Theme.warning)
                }
                Button(action: approve) { if busy { ProgressView().tint(Theme.onMain).frame(maxWidth: .infinity) } else { Text(tr("Let it in")).frame(maxWidth: .infinity) } }
                    .primaryAction()
                    .disabled(busy || code.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: 480).padding(.horizontal, Theme.gutter).padding(.vertical, 28).frame(maxWidth: .infinity)
        }
        .settingsTitle(tr("Quick Connect"))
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
        case .approved: return tr("Done. The other device signs in as {user} in a moment.", ["user": account.username])
        case .invalidInput: return tr("Codes are 6 letters and numbers. Check it on the other device.")
        case .wrongOrExpired: return nearby ? tr("Is this the code from a new TV? Pick it on the page before.") : tr("That code didn't work. It may have run out: the other device shows a new one by itself, so enter the one it shows now.")
        case .disabled: return tr("Signing in with a code is turned off on this server. Whoever runs it can turn on Quick Connect in its Dashboard.")
        case .offline: return tr("Pictureshow can't reach your server right now. Check your connection and try again.")
        case .signInRequired: return tr("Your sign-in on this device has ended. Sign in again, then enter the code.")
        case .failed: return tr("The server couldn't take the code. Try again in a moment.")
        }
    }
}
#endif
