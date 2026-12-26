// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import PhotosUI
import PictureshowCore
import SwiftUI

/// AUTH-30: the two rows in Account, where the server lets this viewer change them.
struct OwnAccountRows: View {
    let account: Account
    let own: OwnAccount

    /// What the server said last, so the rows stand at once the next time.
    @MainActor static var known: [String: OwnAccount] = [:]

    var body: some View {
        SettingsLink(tr("Change password")) { ChangePasswordPage(account: account, asksCurrent: own.hasPassword) }
        SettingsLink(tr("Profile picture")) { ProfilePicturePage(account: account, has: own.hasPicture) }
    }
}

private struct ChangePasswordPage: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let account: Account
    let asksCurrent: Bool
    @State private var current = ""
    @State private var new = ""
    @State private var again = ""
    @State private var problem: String?
    @State private var working = false
    @State private var changed = false
    /// The sign-in in the iCloud Keychain couldn't be renewed, so its switch is off now.
    @State private var keepsNoMore = false
    @FocusState private var field: Field?
    private enum Field { case current, new, again }

    var body: some View {
        SettingsPage(title: tr("Change password")) {
            SettingsBlock {
                // The system offers and saves passwords by the name in front of them.
                TextField(tr("Username"), text: .constant(account.username)).textContentType(.username).disabled(true).foregroundStyle(Theme.muted)
                if asksCurrent {
                    SecureField(tr("Current password"), text: $current).textContentType(.password)
                        .focused($field, equals: .current).submitLabel(.next).onSubmit { field = .new }
                }
                SecureField(tr("New password"), text: $new).textContentType(.newPassword)
                    .focused($field, equals: .new).submitLabel(.next).onSubmit { field = .again }
                SecureField(tr("New password again"), text: $again).textContentType(.newPassword)
                    .focused($field, equals: .again).submitLabel(.done).onSubmit(change)
                if let problem { SettingsNote(problem, warning: true) }
                SettingsNote(tr("Every other device signed in as {user} will be signed out. This one stays signed in.", ["user": account.username]))
                SettingsButton(working ? tr("Saving…") : tr("Change password"), action: change)
                    .disabled(working || new.isEmpty || again.isEmpty || (asksCurrent && current.isEmpty))
            }
        }
        .onAppear { field = asksCurrent ? .current : .new }
        .alert(tr("Password changed"), isPresented: $changed) { Button(tr("OK")) { dismiss() } } message: {
            if keepsNoMore { Text(tr("“Your other iPhones and iPads” is off now. Turn it on again when you like.")) }
        }
    }

    private func change() {
        guard !working, !new.isEmpty else { return }
        guard new == again else { problem = tr("The new passwords aren't the same."); again = ""; field = .again; return }
        problem = nil; working = true
        let client = app.client(for: account)
        Task {
            defer { working = false }
            do { try await client.changePassword(account, current: current, new: new) } catch PasswordProblem.wrong {
                problem = tr("That isn't your current password."); current = ""; field = .current
                return
            } catch { problem = error.localizedDescription; return }
            // The server ended these two as well: the downloads' own sign-in, and the one kept for the viewer's other devices.
            await app.downloads.passwordChanged(account, new)
            if KeptSignIns.shared.has(account), await app.keep(account, in: KeptSignIns.shared) != nil {
                KeptSignIns.shared.forget(account.key, app: app)
                keepsNoMore = true
            }
            current = ""; new = ""; again = ""
            changed = true
        }
    }
}

private struct ProfilePicturePage: View {
    @EnvironmentObject private var app: AppModel
    let account: Account
    @State var has: Bool
    @State private var picked: PhotosPickerItem?
    @State private var version = 0
    @State private var working = false
    @State private var problem: String?

    var body: some View {
        SettingsPage(title: tr("Profile picture")) {
            Face(viewer: account, size: 160).id(version)
                .opacity(working ? 0.4 : 1).overlay { if working { ProgressView() } }
                .frame(maxWidth: .infinity).padding(.vertical, 12)
            SettingsBlock {
                PhotosPicker(selection: $picked, matching: .images) { SettingsRowText(title: tr("Choose a picture")) }.disabled(working)
                if has { SettingsButton(tr("Remove picture"), role: .destructive) { send(nil) }.disabled(working) }
                if let problem { SettingsNote(problem, warning: true) }
            }
        }
        .onChange(of: picked) { _, item in
            guard let item else { return }
            picked = nil; working = true; problem = nil
            Task {
                guard let data = try? await item.loadTransferable(type: Data.self), let jpeg = Self.square(data) else { problem = tr("This picture can't be opened. Choose another."); working = false; return }
                send(jpeg)
            }
        }
    }

    private func send(_ jpeg: Data?) {
        working = true; problem = nil
        let client = app.client(for: account)
        Task {
            defer { working = false }
            do { try await client.setPicture(account, jpeg: jpeg) } catch { problem = error.localizedDescription; return }
            has = jpeg != nil
            await ArtworkLoader.shared.forget(Face.addresses(account), account: account)
            version += 1
        }
    }

    /// The middle of the photo, upright, no larger than a face is ever shown.
    private static func square(_ data: Data) -> Data? {
        guard let photo = UIImage(data: data), photo.size.width > 0, photo.size.height > 0 else { return nil }
        let side: CGFloat = 640, scale = side / min(photo.size.width, photo.size.height)
        let size = CGSize(width: photo.size.width * scale, height: photo.size.height * scale)
        let format = UIGraphicsImageRendererFormat.default(); format.scale = 1; format.opaque = true
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).image { _ in
            photo.draw(in: CGRect(origin: CGPoint(x: (side - size.width) / 2, y: (side - size.height) / 2), size: size))
        }.jpegData(compressionQuality: 0.88)
    }
}
#endif
