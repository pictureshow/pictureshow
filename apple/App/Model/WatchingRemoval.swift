// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// HOME-32: what was taken out of Continue watching since the app started, as it was, so each can be put back. By viewer and
/// title: another profile on this device is never offered, or given, someone else's place.
struct TakenOut: Equatable {
    private var titles: [String: MediaItem] = [:]
    private static func key(_ account: Account, _ id: String) -> String { account.key + "|" + id }
    subscript(account: Account, id: String) -> MediaItem? {
        get { titles[Self.key(account, id)] }
        set { titles[Self.key(account, id)] = newValue }
    }
}

/// The short note after a removal, with the way back.
struct WatchingNote: Identifiable, Equatable {
    let id = UUID()
    let text: String
    /// The title Undo puts back; nil when the note only says why nothing happened.
    var item: MediaItem?
}

extension AppModel {
    /// True from the moment it is taken out, also for a copy read before that. One started again since is back in the row, and
    /// can be taken out again.
    func isTakenOut(_ item: MediaItem) -> Bool {
        guard let account, let before = takenOut[account, item.id] else { return false }
        return !(item.isResumable && WatchingRemoval.playedSince(before.userData, item.userData))
    }

    /// Forgets where the viewer stopped and nothing else: watched, the play count and the favorite stay. An episode's show stays
    /// out with it, or its next episode would take the card's place at once.
    @discardableResult func takeOutOfWatching(_ item: MediaItem) async -> Bool {
        guard let account else { return false }
        let client = client(for: account)
        do {
            // The card's copy can be old: what is put back must be the place the server had.
            let before = try await client.item(account: account, id: item.id)
            var newest: String?
            if before.type == "Episode", let series = before.seriesId?.nilIfBlank {
                newest = try await client.showLastWatched(account: account, seriesID: series)
            }
            guard self.account == account else { return false }
            let removal = WatchingRemoval(before, showLastWatched: newest)
            let earlier = removal.seriesId.flatMap { homeLayout.putAway[$0] }
            // The show first: with only the place forgotten, its next episode would stand where this one was.
            if let series = removal.seriesId, await !keepPutAway({ $0.putAway[series] = removal.lastWatched ?? "" }) {
                await editHomeLayout { $0.putAway[series] = earlier }
                if self.account == account { watchingNote = WatchingNote(text: tr("Couldn’t remove it. Try again.")) }
                return false
            }
            guard self.account == account else { return false }
            if let place = removal.positionTicks {
                do { try await client.resumePoint(account: account, itemID: item.id, positionTicks: place) }
                catch {
                    if self.account == account, let series = removal.seriesId { await editHomeLayout { $0.putAway[series] = earlier } }
                    throw error
                }
            }
            takenOut[account, item.id] = before
            guard self.account == account else { return true }
            watchingNote = WatchingNote(text: Self.removedNote(before), item: item)
            viewerChanged(itemID: item.id, account: account, watched: true)
            return true
        } catch { watchingFailed(error, account: account); return false }
    }

    /// Restores the place and the show. A title watched since, here or on another device, stays as it is now.
    @discardableResult func putBackInWatching(_ item: MediaItem) async -> Bool {
        guard let account, let before = takenOut[account, item.id] else { return false }
        let client = client(for: account)
        do {
            let now = try await client.item(account: account, id: item.id)
            if let place = WatchingRemoval.placeToPutBack(before: before, now: now) {
                try await client.resumePoint(account: account, itemID: item.id, positionTicks: place)
            }
            takenOut[account, item.id] = nil
            guard self.account == account else { return true }
            if let series = before.seriesId { await editHomeLayout { $0.putAway[series] = nil } }
            watchingNote = nil
            viewerChanged(itemID: item.id, account: account, watched: true)
            return true
        } catch { watchingFailed(error, account: account); return false }
    }

    /// True once the server has the change: a show kept out on this device alone would be back on the next one.
    private func keepPutAway(_ edit: (inout HomePreferences) -> Void) async -> Bool {
        guard let account else { return false }
        await editHomeLayout(edit)
        // Another change may be on its way; this one is saved right after it.
        for _ in 0..<100 where savingLayouts.contains(account.key) { try? await Task.sleep(for: .milliseconds(100)) }
        return self.account == account && !homeLayoutPending.contains(account.key)
    }

    /// A show watched again is an ordinary show from then on.
    func forgetPutAway(_ shows: Set<String>) async {
        guard !shows.isEmpty else { return }
        await editHomeLayout { for show in shows { $0.putAway[show] = nil } }
    }

    private func watchingFailed(_ error: Error, account: Account) {
        guard self.account == account, !(error is CancellationError) else { return }
        if case ClientError.invalidCredentials = error { expire(account); return }
        watchingNote = WatchingNote(text: error.localizedDescription)
    }

    /// An episode takes its show with it, so the note says when the show is back.
    static func removedNote(_ item: MediaItem) -> String {
        if item.type == "Episode", let show = item.seriesName?.nilIfBlank {
            return tr("Removed from Continue watching. {show} comes back when you watch it again.", ["show": show])
        }
        return tr("Removed from Continue watching.")
    }
}

/// The note over the page: on touch with Undo; on Apple TV the title's own page puts it back, so nothing here takes the remote.
struct WatchingNoteOverlay: ViewModifier {
    @EnvironmentObject private var app: AppModel
    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let note = app.watchingNote {
                HStack(spacing: 16) {
                    Text(note.text).look(platformValue(tv: .body, touch: .facts)).fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    #if os(iOS)
                    if let item = note.item {
                        Button(tr("Undo")) { Task { await app.putBackInWatching(item) } }.look(.cardTitle).tint(Theme.text)
                    }
                    #endif
                }
                .padding(.horizontal, platformValue(tv: 32, touch: 16)).padding(.vertical, platformValue(tv: 22, touch: 14))
                .frame(maxWidth: platformValue(tv: 900, touch: 520))
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                .shadow(color: .black.opacity(0.35), radius: 16, y: 6)
                .padding(.horizontal, 16).padding(.bottom, platformValue(tv: 60, touch: 64))
                .transition(.opacity)
                .accessibilityElement(children: .contain)
                .task(id: note.id) {
                    AccessibilityNotification.Announcement(note.text).post()
                    try? await Task.sleep(for: .seconds(6))
                    if !Task.isCancelled, app.watchingNote?.id == note.id { app.watchingNote = nil }
                }
            }
        }
        .animation(LookSettings.motion(.easeInOut(duration: 0.2)), value: app.watchingNote)
    }
}
