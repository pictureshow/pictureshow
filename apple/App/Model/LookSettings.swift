// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// How Pictureshow looks and moves on this device. Kept on the device, read with `@AppStorage` under these names.
enum LookSettings {
    static let logos = "look.logos"
    static let ticks = "look.ticks"
    static let libraryOpens = "look.libraryOpens"
    static let speed = "play.usualSpeed"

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
