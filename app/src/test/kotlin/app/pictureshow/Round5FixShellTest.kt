/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.MaterialTheme
import app.pictureshow.core.Account
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class Round5FixShellTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = Server("srv", "Home", "https://example.test", "12.0.0")
    private val account = Account(server, User("u1", "claude"), "tok")

    @Test fun liveTvRailIconIsBroadcastMastNotTvRectangle() {
        assertEquals(app.pictureshow.ui.CatalogGlyphs.LiveTv, tvIcon("live-tv"))
        assertNotEquals(tvIcon("shows"), tvIcon("live-tv"))
    }

    @Test fun trackMenusUseUniformAudioLabelsAndPreferredSubtitleOrder() {
        val streams = listOf(
            MediaStream(
                type = MediaStreamType.Audio,
                index = 1,
                codec = "ac3",
                channels = 6,
                language = "eng",
                title = "English AC3 5.1",
                isDefault = true
            ),
            MediaStream(type = MediaStreamType.Audio, index = 2, codec = "dts", channels = 6, language = "eng"),
            MediaStream(
                type = MediaStreamType.Audio,
                index = 3,
                codec = "ac3",
                channels = 2,
                language = "eng",
                title = "English DD stereo"
            ),
            MediaStream(type = MediaStreamType.Subtitle, index = 10, codec = "subrip", language = "hrv"),
            MediaStream(type = MediaStreamType.Subtitle, index = 11, codec = "subrip", language = "ces"),
            MediaStream(type = MediaStreamType.Subtitle, index = 12, codec = "subrip", language = "srp"),
            MediaStream(
                type = MediaStreamType.Subtitle,
                index = 13,
                codec = "subrip",
                language = "eng",
                isDefault = true,
                isForced = true
            )
        )
        val menus = preparePlayerTrackMenus(streams, preferredLanguages = listOf("eng"))
        assertEquals(
            listOf(
                1 to "English · AC-3 5.1 · Default",
                2 to "English · DTS 5.1",
                3 to "English · AC-3 stereo"
            ),
            menus.audio.choices
        )
        assertEquals(
            listOf(
                -1 to "Off",
                13 to "English · SRT · Default · Forced",
                10 to "Croatian · SRT",
                11 to "Czech · SRT",
                12 to "Serbian · SRT"
            ),
            menus.subtitles.choices
        )
    }

    @Test fun manageProfilesFocusesFirstProfileNotRemove() {
        compose.setContent {
            MaterialTheme {
                ManageProfilesPage(
                    profiles = listOf(
                        ManageProfileEntry(
                            key = account.key,
                            account = account,
                            name = "claude",
                            subtitle = null,
                            removeLabel = "Remove claude",
                            initialProfile = true,
                            initialRemove = false,
                            onSelect = {},
                            onRemove = {}
                        )
                    ),
                    servers = listOf(
                        ManageServerEntry(
                            identity = "server:srv:https://example.test",
                            displayName = "Home",
                            signInLabel = "Sign in another user",
                            removeLabel = "Remove server Home",
                            initialSignIn = false,
                            initialRemove = false,
                            onSignIn = {},
                            onRemove = {}
                        )
                    ),
                    enabled = true,
                    error = null,
                    initialAddServer = false,
                    initialDone = false,
                    onAddServer = {},
                    onDone = {}
                )
            }
        }
        compose.onNodeWithTag("manage:profile:${account.key}").assertIsFocused()
        compose.onNodeWithTag("manage:remove:${account.key}").assertIsNotFocused()
    }

    @Test fun timelineUsesCompactElapsedClockWithoutHint() {
        compose.setContent {
            MaterialTheme {
                PlayerTimeline(
                    positionMs = 4_000L,
                    announcedPositionMs = 4_000L,
                    durationMs = 2_974_000L,
                    paused = true,
                    arrowsSeek = true
                )
            }
        }
        val posNode = compose.onNodeWithTag("player:position")
        posNode.assertExists()
        assertEquals(
            "0:04 of 49:34",
            posNode.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        )
        // Compact elapsed "0:04" (no "Paused · 0:04 / 49:34" and no seek key hint beside it).
        val bounds = posNode.getUnclippedBoundsInRoot()
        assertTrue(bounds.right.value - bounds.left.value < 80f, "Expected compact elapsed clock, got $bounds")
    }

    @Test fun speedMenuOmitsPitchFooterCaption() {
        compose.setContent {
            MaterialTheme {
                SpeedChoices(PlaybackSpeedState(speed = 1f, encodedAudio = false, message = null), transcode = false) {}
            }
        }
        compose.onNodeWithText(PLAYBACK_SPEED_NOTE).assertDoesNotExist()
    }
}
