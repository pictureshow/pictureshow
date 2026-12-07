/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.ui.PictureshowTheme
import kotlin.test.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class DesktopSubtitleMenuTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun burnedInSubtitlesShowNeitherTheCaptionNorTimingControls() = runComposeUiTest {
        val streams = listOf(
            MediaStream(type = MediaStreamType.Subtitle, index = 2, codec = "pgs", deliveryMethod = SubtitleDeliveryMethod.Encode),
            MediaStream(type = MediaStreamType.Subtitle, index = 3, codec = "srt", deliveryMethod = SubtitleDeliveryMethod.External)
        )
        val item = MediaItem("movie", "Movie", type = "Movie")
        val decision = PlayDecision(item.id, MediaSourceInfo(id = "source", mediaStreams = streams), PlayMethod.Transcode, "", emptyMap(), "session")
        val selected = mutableIntStateOf(2)
        DesktopController(folder.newFolder()).use { controller ->
            setContent {
                PictureshowTheme {
                    Column {
                        SubtitleMenuFooter(DesktopPlaybackState(item, decision, subtitleIndex = selected.intValue), controller) {}
                    }
                }
            }
            onNodeWithText("These subtitles are encoded into the video.", substring = true).assertDoesNotExist()
            onNodeWithTag("subtitle-timing").assertDoesNotExist()
            onNodeWithTag("subtitle-download").assertIsDisplayed()
            runOnIdle { selected.intValue = 3 }
            onNodeWithTag("subtitle-timing").assertIsDisplayed()
        }
    }
}
