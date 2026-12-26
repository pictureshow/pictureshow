// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore
import SwiftUI

/// The language Pictureshow speaks on this device: the viewer's pick, or the first of the device's that we have.
@MainActor final class AppLanguage: ObservableObject {
    static let shared = AppLanguage()

    /// The pick itself is iOS's own setting for this app, the one its Settings app shows and changes, so the two always agree.
    private static let systemKey = "AppleLanguages"
    /// A debug build's language, the made-up ones included, which iOS doesn't know.
    private static let testKey = "look.language"

    @Published private(set) var language: String = Words.english
    @Published private(set) var chosen: String?

    var rightToLeft: Bool { Words.readsRightToLeft(language) }

    private let bundle: Bundle
    private let defaults: UserDefaults
    private let preferredLanguages: () -> [String]
    /// A pick was in force when the app started, so the system's list for this run is that pick and not the device's.
    private var startedWithPick = false

    init(
        bundle: Bundle = .main,
        defaults: UserDefaults = .standard,
        preferredLanguages: @escaping () -> [String] = { Locale.preferredLanguages }
    ) {
        self.bundle = bundle
        self.defaults = defaults
        self.preferredLanguages = preferredLanguages
        startedWithPick = systemPick != nil
        start()
    }

    /// Our languages: English, one for each bundled `.po` file from `spec/words/po`, and in a debug build the two made-up ones.
    var spoken: [String] {
        let tags = Set(bundledFiles().keys)
            .subtracting([Words.english, Words.test, Words.testRightToLeft])
            .sorted()
        #if DEBUG
        return [Words.english] + tags + [Words.test, Words.testRightToLeft]
        #else
        return [Words.english] + tags
        #endif
    }

    /// Reads the words for the language in force. Called before the first view is made, and again when the pick changes.
    func start() {
        let available = spoken
        var saved = systemPick
        #if DEBUG
        saved = defaults.string(forKey: Self.testKey) ?? saved
        #endif
        let pickedChoice: String?
        if let saved {
            if Words.isTest(saved) && !available.contains(saved) {
                pickedChoice = nil
            } else {
                pickedChoice = Words.pick([saved], from: available)
            }
        } else {
            pickedChoice = nil
        }
        chosen = pickedChoice

        let wanted: String
        if let pickedChoice {
            wanted = pickedChoice
        } else {
            let device = deviceLanguages
            let fallback = device.isEmpty ? bundle.preferredLocalizations : device
            let real = available.filter { !Words.isTest($0) }
            wanted = Words.pick(fallback, from: real) ?? Words.english
        }
        apply(wanted)
    }

    /// Keeps the viewer's pick (or clears it when `nil` to follow the device) and reloads the words.
    func choose(_ tag: String?) {
        defaults.removeObject(forKey: Self.testKey)
        if let tag, Words.isTest(tag) {
            defaults.set(tag, forKey: Self.testKey)
        } else if let tag {
            defaults.set([tag], forKey: Self.systemKey)
        } else {
            defaults.removeObject(forKey: Self.systemKey)
        }
        start()
    }

    /// Only this app's own value: read the usual way, the device's list would answer when there is no pick.
    private var systemPick: String? {
        guard let id = bundle.bundleIdentifier else { return nil }
        return (defaults.persistentDomain(forName: id)?[Self.systemKey] as? [String])?.first
    }

    private var deviceLanguages: [String] {
        guard startedWithPick else { return preferredLanguages() }
        return defaults.persistentDomain(forName: UserDefaults.globalDomain)?[Self.systemKey] as? [String] ?? preferredLanguages()
    }

    /// A language in its own words, so whoever needs it can find it.
    static func name(_ language: String) -> String {
        switch language {
        case Words.test:
            return tr("Test language")
        case Words.testRightToLeft:
            return tr("Test language, right to left")
        default:
            let own = Locale(identifier: language)
            guard let shown = own.localizedString(forIdentifier: language), !shown.isEmpty else {
                return language
            }
            return shown.prefix(1).uppercased(with: own) + shown.dropFirst()
        }
    }

    private func apply(_ tag: String) {
        if tag == Words.english || Words.isTest(tag) {
            Words.use(tag)
            language = tag
            return
        }
        guard let url = bundledFiles()[tag],
              let contents = try? String(contentsOf: url, encoding: .utf8) else {
            Words.use(Words.english)
            language = Words.english
            return
        }
        Words.use(tag, file: contents)
        language = tag
    }

    private func bundledFiles() -> [String: URL] {
        let atRoot = bundle.urls(forResourcesWithExtension: "po", subdirectory: nil) ?? []
        let inFolder = bundle.urls(forResourcesWithExtension: "po", subdirectory: "po") ?? []
        var found: [String: URL] = [:]
        for url in atRoot + inFolder {
            let tag = url.deletingPathExtension().lastPathComponent
            if !tag.isEmpty { found[tag] = url }
        }
        return found
    }
}
