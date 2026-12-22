// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// How Pictureshow looks and moves on this device. Kept on the device, read with `@AppStorage` under these names.
enum LookSettings {
    static let logos = "look.logos"
    static let ticks = "look.ticks"
    static let themeMusic = "look.themeMusic"
    static let libraryOpens = "look.libraryOpens"
    static let speed = "play.usualSpeed"
    /// SET-26: seconds the player's controls stay, 0 for its own timing.
    static let controls = "play.controlsSeconds"
    // SET-34, the troubleshooting page.
    static let playOriginals = "play.originals"
    static let convert = "play.convert"
    static let convertTo = "play.convertTo"
    static let loadAhead = "play.loadAhead"

    static var conversion: ConversionChoices {
        let saved = UserDefaults.standard
        return ConversionChoices(videos: saved.string(forKey: convert).flatMap(ConversionChoices.Videos.init) ?? .whenNeeded,
                                 playOriginals: saved.object(forKey: playOriginals) as? Bool ?? true,
                                 format: saved.string(forKey: convertTo).flatMap(ConversionChoices.Format.init) ?? .automatic)
    }

    enum LibraryOpens: String, CaseIterable {
        case recommended, all, lastUsed
        var title: String {
            switch self {
            case .recommended: return "Recommended"
            case .all: return "All titles"
            case .lastUsed: return "Where I left it"
            }
        }
    }
}
