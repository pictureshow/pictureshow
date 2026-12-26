// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// What the server remembers for the viewer (languages, when subtitles show, what Latest hides). Every Jellyfin app the
/// viewer uses reads the same record, so a change is made to what the server has at that moment (`ServerChoices`).
@MainActor final class AccountChoices: ObservableObject {
    @Published private(set) var configuration: UserConfiguration?
    @Published private(set) var problem: String?
    @Published private var changes = 0
    private var owner: String?
    /// As the server last had it, for a change that couldn't be saved.
    private var kept: UserConfiguration?

    var saving: Bool { changes > 0 }
    var ready: Bool { configuration != nil && !saving }

    func load(_ app: AppModel, again: Bool = false) async {
        guard let account = app.account, let client = app.client else { return }
        if owner != account.key { configuration = nil; kept = nil; owner = account.key }
        guard configuration == nil || again else { return }
        problem = nil
        do {
            let fresh = try await ServerChoices.shared.read(client, account: account)
            guard owner == account.key, !saving else { return }
            configuration = fresh; kept = fresh
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch is CancellationError {}
        catch { if owner == account.key { problem = sentences([tr("Couldn't read these from your server."), error.localizedDescription]) } }
    }

    /// `redraws` is set for a choice that changes what the library shows.
    func save(_ app: AppModel, redraws: Bool = false, _ change: @escaping @Sendable (UserConfiguration) -> UserConfiguration?) {
        guard let current = configuration, let account = app.account, owner == account.key, let client = app.client,
              let updated = change(current), updated != current else { return }
        configuration = updated
        problem = nil
        changes += 1
        Task {
            do {
                let saved = try await ServerChoices.shared.change(client, account: account, change)
                settle(saved, account)
                if redraws { app.catalogChanged() }
            } catch {
                settle(nil, account)
                if case ClientError.invalidCredentials = error { app.expire(account) }
                else if owner == account.key { problem = sentences([tr("Couldn't save that. Your earlier choice is kept."), error.localizedDescription]) }
            }
        }
    }

    /// The page shows what the viewer picked until the last change is through, then what the server has.
    private func settle(_ saved: UserConfiguration?, _ account: Account) {
        changes -= 1
        guard owner == account.key else { return }
        if let saved { kept = saved }
        if !saving, let kept { configuration = kept }
    }

    func text(_ app: AppModel, _ field: String, _ value: KeyPath<UserConfiguration, String>) -> Binding<String> {
        Binding(get: { self.configuration?[keyPath: value] ?? "" },
                set: { new in self.save(app) { try? $0.withPreference(field, value: new) } })
    }

    func flag(_ app: AppModel, _ option: UserConfiguration.Switch, redraws: Bool = false) -> Binding<Bool> {
        Binding(get: { self.configuration?[option] ?? UserConfiguration()[option] },
                set: { on in self.save(app, redraws: redraws) { $0.with(option, on) } })
    }
}
