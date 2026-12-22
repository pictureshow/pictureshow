/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * SET-25: the nine groups of Settings, in order, under the same names on every screen. [inside] is what the group list
 * says is in each one, for the screens that have room for it.
 */
enum class SettingsGroup(val title: String, val inside: String) {
    Account("Account", "Switch user, PIN, sign out"),
    Home("Home", "Rows, Next up, Latest"),
    Appearance("Appearance", "Logos, ticks, motion"),
    Playback("Playback", "Quality, mobile data, skipping, what plays next"),
    Subtitles("Subtitles & languages", "Size and look, spoken language"),
    Sound("Sound & picture", "Surround sound, volume, HDR"),
    Downloads("Downloads", "Wi-Fi only, space, where they're kept"),
    Devices("Devices & services", "Who can control this device, casting, requests"),
    Help("Help & about", "Fix playback problems, support, version")
}

/** Downloads shows on the screens that can keep them: phones and tablets, when the server allows it. */
fun settingsGroups(downloads: Boolean): List<SettingsGroup> = SettingsGroup.entries.filter { it != SettingsGroup.Downloads || downloads }
