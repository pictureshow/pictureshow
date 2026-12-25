/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * SET-25: the nine groups of Settings, in order, under the same names on every screen. [inside] is what the group list
 * says is in each one, for the screens that have room for it.
 */
enum class SettingsGroup {
    Account,
    Home,
    Appearance,
    Playback,
    Subtitles,
    Sound,
    Downloads,
    Devices,
    Help;

    val title: String
        get() = when (this) {
            Account -> tr("Account")
            Home -> tr("Home")
            Appearance -> tr("Appearance")
            Playback -> tr("Playback")
            Subtitles -> tr("Subtitles & languages")
            Sound -> tr("Sound & picture")
            Downloads -> tr("Downloads")
            Devices -> tr("Devices & services")
            Help -> tr("Help & about")
        }

    val inside: String
        get() = when (this) {
            Account -> tr("Switch user, PIN, sign out")
            Home -> tr("Rows, Next up, Latest")
            Appearance -> tr("Logos, ticks, motion")
            Playback -> tr("Quality, mobile data, skipping, what plays next")
            Subtitles -> tr("Size and look, spoken language")
            Sound -> tr("Surround sound, volume, HDR")
            Downloads -> tr("Wi-Fi only, space, where they're kept")
            Devices -> tr("Who can control this device, casting, requests")
            Help -> tr("Fix playback problems, support, version")
        }
}

/** Downloads shows on the screens that can keep them: phones and tablets, when the server allows it. */
fun settingsGroups(downloads: Boolean): List<SettingsGroup> = SettingsGroup.entries.filter { it != SettingsGroup.Downloads || downloads }
