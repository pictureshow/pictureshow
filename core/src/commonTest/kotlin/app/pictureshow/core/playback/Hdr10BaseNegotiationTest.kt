/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.Server
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** PLAY-68: the type is offered for one file, once, and only an answer that plays the file as it is replaces the first. */
@OptIn(ExperimentalCoroutinesApi::class)
class Hdr10BaseNegotiationTest {
    private val account = Account(Server("s", "Test", "https://example.test", "12.0.0"), User("u", "Taylor"), "token")
    private val asked = mutableListOf<PlaybackInfoRequest>()

    private fun answer(session: String, direct: Boolean, compatibility: Int = 6) = """
        {"MediaSources":[{"Id":"src-1","Container":"mkv","SupportsDirectPlay":$direct,"SupportsDirectStream":$direct,
        "SupportsTranscoding":true${if (direct) "" else ""","TranscodingUrl":"/videos/i/master.m3u8?TranscodeReasons=VideoRangeTypeNotSupported""""},
        "MediaStreams":[{"Type":"Video","Index":0,"Codec":"hevc","BitDepth":10,"Width":1920,"Height":804,
        "VideoRangeType":"DOVIInvalid","ColorTransfer":"smpte2084","DvProfile":8,"DvBlSignalCompatibilityId":$compatibility}]}],
        "PlaySessionId":"$session"}
    """.trimIndent()

    private suspend fun TestScope.play(
        request: PlaybackRequest,
        capabilities: DeviceCapabilities = CapabilityFixtures.projector,
        vararg answers: Pair<HttpStatusCode, String>
    ): PlayDecision {
        val http = HttpClient(MockEngine) {
            engine {
                // On the test's own clock, or the request's time limit passes while the answer is made.
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { call ->
                    asked += PlaybackJson.decodeFromString(PlaybackInfoRequest.serializer(), call.body.toByteArray().decodeToString())
                    val (status, body) = answers[asked.size - 1]
                    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val result = PlaybackClient(http, ClientIdentity("TV", "d")).prepare(account, "i", capabilities, request)
        http.close()
        return assertIs<PlayOutcome.Play>(assertIs<ClientResult.Success<PlayOutcome>>(result).value).decision
    }

    private fun PlaybackInfoRequest.allows() = deviceProfile!!.codecProfiles.filter { profile ->
        profile.conditions.any { it.property == ProfileConditionValue.VideoRangeType && "DOVIInvalid" in it.value.orEmpty() }
    }.map { it.codec }.toSet()

    private val offered = PlaybackRequest(hdr10Base = true)
    private val converts = HttpStatusCode.OK to answer("first", direct = false)

    @Test
    fun theFilePlaysAsItIsAfterOneMoreQuestionForThatFile() = runTest {
        val decision = play(offered, answers = arrayOf(converts, HttpStatusCode.OK to answer("second", direct = true)))
        assertEquals(PlayMethod.DirectPlay, decision.method)
        assertEquals("second", decision.playSessionId)
        assertEquals(listOf(emptySet(), setOf<String?>("hevc")), asked.map { it.allows() })
        assertEquals(listOf(null, "src-1"), asked.map { it.mediaSourceId })
    }

    @Test
    fun anAnswerThatStillConvertsOrFailsLeavesTheFirstOne() = runTest {
        for (second in listOf(converts.first to answer("second", direct = false), HttpStatusCode.InternalServerError to "{}")) {
            asked.clear()
            val decision = play(offered, answers = arrayOf(converts, second))
            assertEquals(PlayMethod.Transcode, decision.method)
            assertEquals("first", decision.playSessionId)
            assertEquals(2, asked.size)
        }
    }

    @Test
    fun theWayBackNeverOffersTheFileAgain() = runTest {
        val back = offered.copy(enableDirectPlay = false, enableDirectStream = false, allowVideoStreamCopy = false)
        assertEquals(PlayMethod.Transcode, play(back, answers = arrayOf(converts)).method)
        assertEquals(emptySet(), asked.single().allows())
    }

    @Test
    fun everythingElseIsAskedOnce() = runTest {
        val sdr = CapabilityFixtures.projector.copy(display = CapabilityFixtures.projector.display.copy(hdrFormats = emptySet()))
        val hdrOff = CapabilityFixtures.projector.let {
            it.copy(settings = it.settings.copy(tuning = it.settings.tuning.copy(hdr = CapabilityOverride.Disable)))
        }
        play(PlaybackRequest(), answers = arrayOf(converts))
        assertEquals(1, asked.size)
        asked.clear()
        play(offered.copy(engine = PlaybackEngine.Mpv), answers = arrayOf(converts))
        assertEquals(1, asked.size)
        asked.clear()
        play(offered, sdr, converts)
        assertEquals(1, asked.size)
        asked.clear()
        play(offered, hdrOff, converts)
        assertEquals(1, asked.size)
        asked.clear()
        play(offered, answers = arrayOf(HttpStatusCode.OK to answer("first", direct = false, compatibility = 2)))
        assertEquals(emptySet(), asked.single().allows())
    }
}
