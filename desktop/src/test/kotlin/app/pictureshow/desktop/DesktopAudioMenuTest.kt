/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.StreamDefaults
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopAudioMenuTest {
    @Test fun audioMenuKeepsCodecAndLayoutWithoutOff() {
        val streams = listOf(MediaStream(type = MediaStreamType.Audio, index = 2, language = "en", codec = "eac3", channels = 6))
        assertEquals(listOf(2 to "English · E-AC-3 5.1"), desktopAudioChoices(streams))
        assertEquals(emptyList(), desktopAudioChoices(emptyList()))
        assertEquals(2, StreamDefaults.choose(streams, MediaStreamType.Audio, -1, "en"))
        assertEquals(-1, StreamDefaults.choose(streams, MediaStreamType.Subtitle, -1, "en"))
    }
}

class DesktopTrackOrderTest {
    private fun track(index: Int, type: app.pictureshow.core.playback.MediaStreamType, language: String?, default: Boolean = false) =
        MediaStream(index = index, type = type, language = language, isDefault = default)

    @Test fun theViewersLanguagesLeadBothLists() {
        val order = DesktopTrackOrder(audioLanguage = "fra", subtitleLanguage = "spa", computer = "en")
        val sound = app.pictureshow.core.playback.MediaStreamType.Audio; val words = app.pictureshow.core.playback.MediaStreamType.Subtitle
        assertEquals(listOf(3, 2, 1, 4), order.audio(listOf(track(1, sound, "jpn", default = true), track(2, sound, "eng"), track(3, sound, "fre"), track(4, sound, "ger"))).map { it.index })
        assertEquals(listOf(8, 7, 6, 5), order.subtitles(listOf(track(5, words, null), track(6, words, "eng"), track(7, words, "fre"), track(8, words, "spa"))).map { it.index })
    }
}
