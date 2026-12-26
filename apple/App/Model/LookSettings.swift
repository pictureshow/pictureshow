// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore
import SwiftUI

/// SET-28: "Less motion" ends the app's own animations at once, and the system's inside it: pages sliding in, a card growing.
/// Off leaves it to the device's own Reduce Motion.
struct ViewerMotion: ViewModifier {
    @AppStorage(LookSettings.lessMotion) private var less = false
    func body(content: Content) -> some View {
        content
            .transaction { if less { $0.animation = nil; $0.disablesAnimations = true } }
            .onChange(of: less, initial: true) { _, less in UIView.setAnimationsEnabled(!less) }
    }
}

/// How Pictureshow looks and moves on this device. Kept on the device, read with `@AppStorage` under these names.
enum LookSettings {
    static let logos = "look.logos"
    static let ticks = "look.ticks"
    static let backdrops = "look.backdrops"
    static let lessMotion = "look.lessMotion"
    /// Apple TV: the time of day on Home and over the player's controls.
    static let clock = "look.clock"
    /// An animation of the app's own, or none with "Less motion" on. The one switch at the window (`ViewerMotion`) doesn't
    /// reach pages inside a navigation stack.
    static func motion(_ animation: Animation) -> Animation? { UserDefaults.standard.bool(forKey: lessMotion) ? nil : animation }
    static let themeMusic = "look.themeMusic"
    /// Who may control this device from another: "same-viewer", "server-allowed" or "off".
    static let controlledBy = "remote.controlledBy"
    static let libraryOpens = "look.libraryOpens"
    /// AUTH-31.
    static let asksWho = "account.asksWho"
    static let speed = "play.usualSpeed"
    /// SET-26: seconds the player's controls stay, 0 for its own timing.
    static let controls = "play.controlsSeconds"
    /// PLAY-36.
    static let preludes = "play.preludes"
    static var preludesOn: Bool { UserDefaults.standard.object(forKey: preludes) as? Bool ?? true }
    /// TOUCH-18.
    static let swipes = "play.swipes"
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
            case .recommended: return tr("Recommended")
            case .all: return tr("All titles")
            case .lastUsed: return tr("Where I left it")
            }
        }
    }
}
