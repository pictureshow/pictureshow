// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

private struct SignOutConfirmation: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @Binding var account: Account?
    #if os(iOS)
    @ObservedObject private var kept = KeptSignIns.shared
    #endif
    private var words: LocalizedStringKey {
        #if os(iOS)
        if let account, kept.has(account) { return "Your name stays on this device. Your downloads are removed." }
        #endif
        return "You'll need a code or your password to sign in again. Your name stays on this device. Your downloads are removed."
    }
    func body(content: Content) -> some View {
        content.confirmationDialog("Sign out of \(account?.username ?? "this account")?", isPresented: Binding(
            get: { account != nil }, set: { if !$0 { account = nil } }
        ), titleVisibility: .visible) {
            Button("Cancel", role: .cancel) { account = nil }
            Button("Sign out", role: .destructive) {
                if let account { app.signOut(account) }
                account = nil
            }
            #if os(iOS)
            if let leaving = account, kept.has(leaving) {
                Button("Sign out and forget it in iCloud Keychain", role: .destructive) {
                    app.signOut(leaving)
                    Task { await kept.forget(leaving.key) }
                    account = nil
                }
            }
            #endif
        } message: {
            Text(words)
        }
        #if os(iOS)
        .onChange(of: account?.key) { kept.refresh() }
        #endif
    }
}

extension View {
    func confirmSignOut(account: Binding<Account?>) -> some View { modifier(SignOutConfirmation(account: account)) }
}
