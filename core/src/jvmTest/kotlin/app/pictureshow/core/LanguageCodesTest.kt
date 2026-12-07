/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.StreamDefaults
import app.pictureshow.core.playback.TrackCarry
import app.pictureshow.core.playback.orderTrackStreams
import app.pictureshow.core.playback.trackLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class LanguageCodesTest {
    private val pairs = listOf(
        "alb" to "sqi",
        "arm" to "hye",
        "baq" to "eus",
        "bur" to "mya",
        "chi" to "zho",
        "cze" to "ces",
        "dut" to "nld",
        "fre" to "fra",
        "geo" to "kat",
        "ger" to "deu",
        "gre" to "ell",
        "ice" to "isl",
        "mac" to "mkd",
        "mao" to "mri",
        "may" to "msa",
        "per" to "fas",
        "rum" to "ron",
        "slo" to "slk",
        "tib" to "bod",
        "wel" to "cym"
    )

    @Test
    fun allTwentyIso6392BtPairsCanonicaliseToOneLanguage() {
        for ((bibliographic, terminology) in pairs) {
            assertEquals(terminology, StreamDefaults.language(bibliographic), "StreamDefaults($bibliographic)")
            assertEquals(terminology, StreamDefaults.language(terminology), "StreamDefaults($terminology)")
            assertEquals(terminology, StreamDefaults.language(bibliographic.uppercase()), "StreamDefaults(${bibliographic.uppercase()})")
            val bName = trackLanguage(bibliographic)
            val tName = trackLanguage(terminology)
            assertNotNull(bName, "trackLanguage($bibliographic)")
            assertEquals(tName, bName, "trackLanguage($bibliographic) == trackLanguage($terminology)")
            assertNotEquals(bibliographic, bName.lowercase(), "trackLanguage($bibliographic) must not echo raw code")
            assertNotEquals(terminology, tName?.lowercase(), "trackLanguage($terminology) must not echo raw code")
        }
    }

    @Test
    fun preferredOrderAndTrackCarryMatchAcrossEveryBtPair() {
        for ((bibliographic, terminology) in pairs) {
            val streams = listOf(
                MediaStream(type = MediaStreamType.Audio, index = 1, language = "eng", codec = "aac", channels = 2),
                MediaStream(type = MediaStreamType.Audio, index = 2, language = terminology, codec = "aac", channels = 2)
            )
            val ordered = orderTrackStreams(MediaStreamType.Audio, streams, listOf(bibliographic))
            assertEquals(2, ordered.first().index, "orderTrackStreams preferred=$bibliographic stream=$terminology")

            val source = MediaSourceInfo(
                id = "s",
                mediaStreams = listOf(
                    MediaStream(type = MediaStreamType.Audio, index = 1, language = "eng", codec = "aac", channels = 2),
                    MediaStream(type = MediaStreamType.Audio, index = 2, language = bibliographic, codec = "aac", channels = 2)
                ),
                defaultAudioStreamIndex = 2
            )
            val target = MediaSourceInfo(
                id = "t",
                mediaStreams = streams,
                defaultAudioStreamIndex = 1
            )
            val carried = TrackCarry.choose(
                sources = listOf(source),
                target = target,
                targetAudio = 1,
                targetSubtitle = -1,
                rememberAudio = true,
                rememberSubtitles = true
            )
            assertEquals(2, carried.audioIndex, "TrackCarry $bibliographic -> $terminology")
        }
    }
}
