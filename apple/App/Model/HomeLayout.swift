// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// Account-scoped fallback: a server outage never resets an acknowledged layout.
enum HomeLayoutCache {
    private static let key = "home-layouts.v1"
    static func load(defaults: UserDefaults = .standard, key: String = key) -> [String: HomePreferences] {
        guard let data = defaults.data(forKey: key) else { return [:] }
        return (try? JSONDecoder().decode([String: HomePreferences].self, from: data)) ?? [:]
    }
    static func pending(defaults: UserDefaults = .standard) -> Set<String> {
        Set(defaults.stringArray(forKey: "home-layouts.pending.v1") ?? [])
    }
    static func savePending(_ pending: Set<String>, defaults: UserDefaults = .standard) {
        defaults.set(Array(pending), forKey: "home-layouts.pending.v1")
    }
    static func save(_ layouts: [String: HomePreferences], defaults: UserDefaults = .standard, key: String = key) {
        if let data = try? JSONEncoder().encode(layouts) { defaults.set(data, forKey: key) }
    }
}

extension AppModel {
    var homeLayout: HomePreferences { account.flatMap { homeLayouts[$0.key] } ?? HomePreferences() }

    func loadHomeLayout(account: Account, client: JellyfinClient) async {
        guard !savingLayouts.contains(account.key), !homeLayoutPending.contains(account.key) else { return }
        let generation = homeLayoutGenerations[account.key]
        do {
            let document = try await client.homePreferencesDocument(account: account)
            guard generation == homeLayoutGenerations[account.key], !savingLayouts.contains(account.key), !homeLayoutPending.contains(account.key), accounts.contains(where: { $0 == account }) else { return }
            homeLayouts[account.key] = Catalog.readHomePreferences(document: document) ?? homeLayouts[account.key] ?? HomePreferences()
            HomeLayoutCache.save(homeLayouts)
            layoutErrors[account.key] = nil
        } catch ClientError.invalidCredentials { expire(account) }
        catch is CancellationError {}
        catch { if self.account == account { layoutErrors[account.key] = error.localizedDescription } }
    }

    func setSeparateNextUp(_ separate: Bool) async {
        await editHomeLayout { $0.mergeWatching = !separate }
    }

    func editHomeLayout(_ edit: (inout HomePreferences) -> Void) async {
        guard let account else { return }
        let original = homeLayout
        var updated = original
        edit(&updated)
        guard updated != original else { return }
        homeLayoutGenerations[account.key, default: 0] += 1
        if homeLayoutBase[account.key] == nil {
            homeLayoutBase[account.key] = original
            HomeLayoutCache.save(homeLayoutBase, key: "home-layouts.base.v1")
        }
        homeLayouts[account.key] = updated
        homeLayoutPending.insert(account.key)
        HomeLayoutCache.save(homeLayouts)
        HomeLayoutCache.savePending(homeLayoutPending)
        await retryHomeLayout()
    }

    /// One change at a time. A change made while another is on its way is saved right after it.
    func retryHomeLayout() async {
        guard let account, client != nil, !homeLayoutSaving else { return }
        var saved: Int?
        repeat {
            saved = homeLayoutGenerations[account.key, default: 0] + 1
            await saveHomeLayout()
        } while self.account == account && homeLayoutPending.contains(account.key) && homeLayoutGenerations[account.key] != saved
    }

    private func saveHomeLayout() async {
        guard let account, let client else { return }
        guard homeLayoutPending.contains(account.key) else {
            await loadHomeLayout(account: account, client: client)
            return
        }
        homeLayoutGenerations[account.key, default: 0] += 1
        let generation = homeLayoutGenerations[account.key]
        savingLayouts.insert(account.key)
        layoutErrors[account.key] = nil
        defer { savingLayouts.remove(account.key) }
        let desired = homeLayout
        do {
            // Merge just this switch into the freshest server layout; keep unrelated fields and client data.
            let before = try await client.homePreferencesDocument(account: account)
            guard generation == homeLayoutGenerations[account.key], accounts.contains(where: { $0 == account }) else { return }
            var updated = Catalog.readHomePreferences(document: before) ?? desired
            let base = homeLayoutBase[account.key]
            // Legacy pending entries predate the editor and changed only Combine.
            if base == nil || base?.mergeWatching != desired.mergeWatching { updated.mergeWatching = desired.mergeWatching }
            if let base {
                if base.order != desired.order { updated.order = desired.order }
                if base.hidden != desired.hidden { updated.hidden = desired.hidden }
                if base.pins != desired.pins { updated.pins = desired.pins }
                if base.optionalRows != desired.optionalRows { updated.optionalRows = desired.optionalRows }
                // Show by show: another device may have put a different one away meanwhile.
                for (show, date) in desired.putAway where base.putAway[show] != date { updated.putAway[show] = date }
                for show in base.putAway.keys where desired.putAway[show] == nil { updated.putAway[show] = nil }
                if base.landing != desired.landing { updated.landing = desired.landing }
                if base.hiddenSeries != desired.hiddenSeries { updated.hiddenSeries = desired.hiddenSeries }
                if base.nextUp != desired.nextUp { updated.nextUp = desired.nextUp }
                for (library, display) in desired.libraries where base.libraries[library] != display { updated.libraries[library] = display }
                // A playlist put back in its own order keeps nothing here.
                for library in base.libraries.keys where desired.libraries[library] == nil { updated.libraries[library] = nil }
            }
            let document = try Catalog.homePreferencesDocument(before: before, preferences: updated)
            try await client.saveHomePreferencesDocument(account: account, document: document)
            guard generation == homeLayoutGenerations[account.key], accounts.contains(where: { $0 == account }) else { return }
            homeLayouts[account.key] = updated
            homeLayoutPending.remove(account.key)
            homeLayoutBase.removeValue(forKey: account.key)
            HomeLayoutCache.save(homeLayoutBase, key: "home-layouts.base.v1")
            HomeLayoutCache.save(homeLayouts)
            HomeLayoutCache.savePending(homeLayoutPending)
            // How a library is sorted changes nothing on another page.
            var elsewhere = desired
            elsewhere.libraries = base?.libraries ?? [:]
            if elsewhere != base { catalogChanged() }
        } catch ClientError.invalidCredentials { expire(account) }
        catch { if self.account == account { layoutErrors[account.key] = error.localizedDescription } }
    }

    /// Container playback uses fresh episodes and the same missing/unfinished policy as the page.
    func playContainer(_ item: MediaItem, account: Account, fromStart: Bool, stream: Bool) async {
        let client = client(for: account)
        await stops.settled(account)
        do {
            let next = item.type == "Series" ? try await client.nextUp(account: account, seriesID: item.id) : []
            let episodes: [MediaItem]
            if item.type == "Season" {
                episodes = try await client.episodes(account: account, seriesID: item.seriesId ?? item.id, seasonID: item.id)
            } else if next.contains(where: { !$0.isMissing }) {
                episodes = []
            } else {
                episodes = try await client.seriesEpisodes(account: account, seriesID: item.id)
            }
            guard self.account == account, !Task.isCancelled, let target = Catalog.detailPlayItem(item: item, nextUp: next, episodes: episodes) else { return }
            play(target, fromStart: fromStart, stream: stream)
        } catch ClientError.invalidCredentials { expire(account) }
        catch { /* The caller remains on the catalog; no missing item becomes a player request. */ }
    }
}
