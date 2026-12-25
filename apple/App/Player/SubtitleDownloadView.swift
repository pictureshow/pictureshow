// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// SUB-DL-01..04: search the server's subtitle providers for this title and download one. From the player, the new
/// track is switched on at the current position (`onAdopted`); from a title page the panel just confirms.
struct SubtitleDownloadView: View {
    let client: JellyfinClient
    let account: Account
    let target: RemoteSubtitleTarget
    var onAdopted: ((AdoptedSubtitle, [MediaStream]) -> Void)?
    @Environment(\.dismiss) private var dismiss
    @State private var search: RemoteSubtitleSearch?

    var body: some View {
        LookSheet(tr("Download subtitles"), close: tr("Close")) {
            if let search { content(search) }
        }
        .task {
            // The panel can leave and come back at once as the one before it closes, which ends what was being asked.
            let started = search ?? RemoteSubtitleSearch(client: client, account: account, deviceLanguage: Locale.current.language.languageCode?.identifier)
            search = started
            if started.phase == .checking { started.open(target) }
        }
        .onDisappear { search?.close() }
    }

    @ViewBuilder private func content(_ search: RemoteSubtitleSearch) -> some View {
        switch search.phase {
        case .checking: SettingsBlock { waiting(tr("Checking what your server can do…")) }
        case .blocked: message(blockedText(search.access), retry: search.access == .unavailable ? nil : { search.retry() })
        case .added: message(onAdopted == nil ? tr("Added. Choose it from Subtitles when you play this title.") : tr("Added. Subtitles switched to {language}.", ["language": search.languageName]), retry: nil)
        case .notListed: message(tr("The server downloaded the file but hasn't listed it yet. It will appear under Subtitles once the server finishes scanning the title."), retry: nil)
        case .searching, .results, .downloading: list(search)
        }
    }

    @ViewBuilder private func list(_ search: RemoteSubtitleSearch) -> some View {
        SettingsBlock {
            SettingsChoice(tr("Language"), selection: Binding(get: { search.languages.first { $0.displayName == search.languageName }?.threeLetter ?? "" },
                                                          set: { search.choose(language: $0) }),
                           options: search.languages.map { ($0.threeLetter ?? "", $0.displayName) })
                .disabled(search.phase == .downloading || search.languages.isEmpty)
        }
        SettingsBlock {
            switch search.phase {
            case .searching: waiting(tr("Searching for {language} subtitles…", ["language": search.languageName]))
            case .downloading: waiting(tr("Downloading {title}…", ["title": search.chosen.map(RemoteSubtitlePolicy.title) ?? ""]))
            default:
                if search.empty != .none {
                    SettingsNote(emptyText(search.empty, language: search.languageName))
                    if search.empty != .noMatches { SettingsButton(tr("Try again")) { search.retry() } }
                }
            }
            ForEach(search.results) { result in
                let details = RemoteSubtitlePolicy.details(result).map(detailText).joined(separator: " · ")
                SettingsButton(RemoteSubtitlePolicy.title(result), note: details.isEmpty ? nil : details) {
                    search.download(result) { adopted, streams in onAdopted?(adopted, streams) }
                }
                .disabled(search.phase == .downloading)
            }
        }
    }

    private func waiting(_ text: String) -> some View {
        HStack(spacing: 12) { ProgressView(); SettingsNote(text) }
            #if os(tvOS)
            .padding(.leading, TVRow.inset)
            #endif
    }

    private func detailText(_ token: String) -> String {
        switch token {
        case "hash-match": return tr("Made for this video")
        case "hearing-impaired": return tr("Hearing impaired")
        // For translators: subtitles only for speech in a foreign language, shown even with subtitles off.
        case "forced": return tr("Forced")
        case "machine-translated": return tr("Machine translated")
        default:
            let parts = token.split(separator: ":", maxSplits: 1).map(String.init)
            guard parts.count == 2 else { return token }
            if parts[0] == "downloads", let n = Int(parts[1]) { return trn(n, "{n} download", "{n} downloads", ["n": counted(n)]) }
            return parts[1]
        }
    }

    private func message(_ text: String, retry: (() -> Void)?) -> some View {
        SettingsBlock {
            SettingsNote(text)
            if let retry { SettingsButton(tr("Try again"), action: retry) }
            SettingsButton(tr("Close")) { dismiss() }
        }
    }

    private func blockedText(_ access: RemoteSubtitleAccess) -> String {
        switch access {
        case .notAllowed: return emptyText(.notAllowed, language: "")
        case .noProvider: return emptyText(.noProvider, language: "")
        case .unavailable, .allowed: return tr("Subtitles can only be downloaded for titles played from your server.")
        }
    }

    private func emptyText(_ empty: RemoteSubtitleEmpty, language: String) -> String {
        switch empty {
        case .none: return ""
        case .noMatches: return tr("No {language} subtitles were found for this title. Try another language.", ["language": language])
        case .notAllowed: return tr("Your account isn't allowed to download subtitles. A server admin can turn on \u{201C}Allow subtitle management\u{201D} for you in Jellyfin's Dashboard, Users.")
        case .noProvider: return tr("Your server has no subtitle provider, so it can't search for subtitles. A server admin can install one, such as the OpenSubtitles plugin, from Dashboard, Plugins, Catalog in Jellyfin.")
        case .failed: return tr("The server couldn't finish that. Try again, or pick another result.")
        case .unreachable: return tr("Couldn't reach your server. Check your connection and try again.")
        }
    }
}

/// Item types whose title page offers "Find subtitles" (SUB-DL-01).
enum SubtitleDownloadOffer {
    static func offered(_ item: MediaItem) -> Bool {
        // Not shown: Jellyfin item types.
        ["Movie", "Episode", "Video", "MusicVideo"].contains(item.type) && !item.isMissing && !item.mediaSources.isEmpty
    }
}
