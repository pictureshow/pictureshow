/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.TrackCarry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class SeriesTrackCarryTest {
    private val streams = listOf(
        MediaStream(type = MediaStreamType.Audio, index = 1, language = "eng"),
        MediaStream(type = MediaStreamType.Audio, index = 2, language = "spa"),
        MediaStream(type = MediaStreamType.Subtitle, index = 3, language = "eng")
    )
    private val target =
        MediaSourceInfo(id = "e2-source", mediaStreams = streams, defaultAudioStreamIndex = 1, defaultSubtitleStreamIndex = 3)
    private val e1 = MediaItem(
        "e1",
        type = "Episode",
        userData = ItemUserData(lastPlayedDate = "2026-12-06T10:00:00.0000000Z"),
        mediaSources = listOf(
            MediaSourceInfo(id = "e1-source", mediaStreams = streams, defaultAudioStreamIndex = 2, defaultSubtitleStreamIndex = -1)
        )
    )

    private fun remember(audio: Boolean, subtitles: Boolean) = CompletableDeferred<UserConfiguration?>(
        UserConfiguration(
            JsonObject(mapOf("RememberAudioSelections" to JsonPrimitive(audio), "RememberSubtitleSelections" to JsonPrimitive(subtitles)))
        )
    )

    private fun subtitleRules(mode: String, language: String) = CompletableDeferred<UserConfiguration?>(
        UserConfiguration(JsonObject(mapOf("SubtitleMode" to JsonPrimitive(mode), "SubtitleLanguagePreference" to JsonPrimitive(language))))
    )

    @Test
    fun carriedAudioTakesTheSubtitleTheUsersRuleGivesIt() = runTest {
        // e1 chose Spanish audio and left subtitles to the server; the target's English subtitles were picked for English.
        val silent = e1.copy(mediaSources = listOf(e1.mediaSources.single().copy(defaultSubtitleStreamIndex = null)))
        val recent = CompletableDeferred<ClientResult<List<MediaItem>>>(ClientResult.Success(listOf(silent)))
        val log = mutableListOf<String>()
        assertEquals(
            TrackCarry.Choice(audioIndex = 2, subtitleIndex = -1, subtitleComputed = true),
            seriesTrackCarry("e2", recent, subtitleRules("Default", ""), target, 1, 3, log = { log += it })
        )
        assertTrue(log.single().endsWith("subtitle=-1 subtitle-by=server-rule"), log.single())
        // "Always English" keeps English subtitles under Spanish audio: the target's own default already is that.
        assertEquals(
            TrackCarry.Choice(audioIndex = 2),
            seriesTrackCarry("e2", recent, subtitleRules("Always", "eng"), target, 1, 3, log = {})
        )
    }

    @Test
    fun carriesTheLatestEpisodesChoiceGatedByTheUsersRememberSettings() = runTest {
        val log = mutableListOf<String>()
        val recent = CompletableDeferred<ClientResult<List<MediaItem>>>(ClientResult.Success(listOf(e1)))
        assertEquals(
            TrackCarry.Choice(audioIndex = 2, subtitleIndex = -1),
            seriesTrackCarry("e2", recent, remember(audio = true, subtitles = true), target, 1, 3, log = { log += it })
        )
        assertTrue(log.single().contains("source=e1"))
        // Subtitle memory off: e1's Off stays behind, but the target's subtitle default was worked out for English audio,
        // so the server's rule (here Jellyfin's default mode: no flagged track, none) decides for the carried Spanish.
        assertEquals(
            TrackCarry.Choice(audioIndex = 2, subtitleIndex = -1, subtitleComputed = true),
            seriesTrackCarry("e2", recent, remember(audio = true, subtitles = false), target, 1, 3, log = {})
        )
        // An unanswered configuration read falls back to Jellyfin's defaults (both on).
        assertEquals(
            TrackCarry.Choice(audioIndex = 2, subtitleIndex = -1),
            seriesTrackCarry("e2", recent, CompletableDeferred(), target, 1, 3, waitMs = 40, log = {})
        )
    }

    @Test
    fun aNewerEpisodeWithoutAChoiceLetsTheEarlierOneSpeak() = runTest {
        // e3 had Spanish audio only and no subtitle default: against an English default it chose nothing.
        val e3 = MediaItem(
            "e3",
            type = "Episode",
            userData = ItemUserData(lastPlayedDate = "2026-12-06T11:00:00.0000000Z"),
            mediaSources = listOf(
                MediaSourceInfo(
                    id = "e3-source",
                    mediaStreams = listOf(MediaStream(type = MediaStreamType.Audio, index = 1, language = "spa")),
                    defaultAudioStreamIndex = 1
                )
            )
        )
        val log = mutableListOf<String>()
        val recent = CompletableDeferred<ClientResult<List<MediaItem>>>(ClientResult.Success(listOf(e3, e1)))
        assertEquals(
            TrackCarry.Choice(audioIndex = 2, subtitleIndex = -1),
            seriesTrackCarry("e2", recent, remember(audio = true, subtitles = true), target, 1, 3, log = { log += it })
        )
        assertTrue(log.single().contains("source=e3:1/null,e1:2/-1"), log.single())
    }

    @Test
    fun slowFailedOrSelfSourcedReadsCarryNothing() = runTest {
        val log = mutableListOf<String>()
        val settings = remember(audio = true, subtitles = true)
        assertNull(seriesTrackCarry("e2", CompletableDeferred(), settings, target, 1, 3, waitMs = 40, log = { log += it }))
        val failed = CompletableDeferred<ClientResult<List<MediaItem>>>(ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline")))
        assertNull(seriesTrackCarry("e2", failed, settings, target, 1, 3, log = { log += it }))
        // A read that throws instead of answering must not reach the player's command queue.
        val threw = CompletableDeferred<ClientResult<List<MediaItem>>>().apply { completeExceptionally(IllegalStateException("decode")) }
        assertNull(seriesTrackCarry("e2", threw, settings, target, 1, 3, log = { log += it }))
        val self = CompletableDeferred<ClientResult<List<MediaItem>>>(ClientResult.Success(listOf(e1.copy(id = "e2"), e1)))
        assertNull(seriesTrackCarry("e2", self, settings, target, 1, 3, log = { log += it }))
        assertEquals(listOf("source=timeout", "source=failed", "source=failed", "source=none"), log.map { it.split(' ')[2] })
    }
}
