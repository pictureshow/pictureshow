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
    private var title: String {
        account.map { tr("Sign out of {user}?", ["user": $0.username]) } ?? tr("Sign out of this account?")
    }
    private var words: String {
        #if os(iOS)
        if let account, kept.has(account) { return tr("Your name stays on this device. Your downloads are removed.") }
        #endif
        return tr("You'll need a code or your password to sign in again. Your name stays on this device. Your downloads are removed.")
    }
    func body(content: Content) -> some View {
        content.confirmationDialog(title, isPresented: Binding(
            get: { account != nil }, set: { if !$0 { account = nil } }
        ), titleVisibility: .visible) {
            Button(tr("Cancel"), role: .cancel) { account = nil }
            Button(tr("Sign out"), role: .destructive) {
                if let account { app.signOut(account) }
                account = nil
            }
            #if os(iOS)
            if let leaving = account, kept.has(leaving) {
                Button(tr("Sign out and forget it in iCloud Keychain"), role: .destructive) {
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
