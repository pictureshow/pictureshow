// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// What the server remembers for the viewer (languages, when subtitles show, what Latest hides). Every Jellyfin app the
/// viewer uses reads the same record, so each change sends it back whole with one field different.
@MainActor final class AccountChoices: ObservableObject {
    @Published private(set) var configuration: UserConfiguration?
    @Published private(set) var problem: String?
    @Published private(set) var saving = false
    private var owner: String?

    var ready: Bool { configuration != nil && !saving }

    func load(_ app: AppModel, again: Bool = false) async {
        guard let account = app.account, let client = app.client else { return }
        if owner != account.key { configuration = nil; owner = account.key }
        guard configuration == nil || again else { return }
        problem = nil
        do {
            let fresh = try await client.configuration(account: account)
            guard owner == account.key else { return }
            configuration = fresh
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch is CancellationError {}
        catch { if owner == account.key { problem = "Couldn't read these from your server. \(error.localizedDescription)" } }
    }

    /// `redraws` is set for a choice that changes what the library shows.
    func save(_ app: AppModel, redraws: Bool = false, _ change: (UserConfiguration) -> UserConfiguration?) {
        guard let current = configuration, let account = app.account, owner == account.key, let client = app.client,
              let updated = change(current), updated != current else { return }
        configuration = updated
        problem = nil
        saving = true
        Task {
            defer { saving = false }
            do {
                try await client.saveConfiguration(account: account, configuration: updated)
                if redraws { app.catalogChanged() }
            } catch ClientError.invalidCredentials { put(back: current, account); app.expire(account) }
            catch {
                put(back: current, account)
                problem = "Couldn't save that. Your earlier choice is kept. \(error.localizedDescription)"
            }
        }
    }

    private func put(back configuration: UserConfiguration, _ account: Account) {
        if owner == account.key { self.configuration = configuration }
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
