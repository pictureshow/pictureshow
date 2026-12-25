/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import java.util.Date
import kotlinx.coroutines.delay

/** PLAY-33: the band the top chrome takes; top-corner notices move below it while the controls are up. */
internal val TV_PLAYER_TOP_CHROME: Dp = 104.dp
private val TV_PLAYER_LOGO_HEIGHT = 56.dp

/**
 * PLAY-33: what the controls show at the top. At the start the show's logo (an episode's series logo, a film's own),
 * or its name in title type while the logo loads or when there is none; at the end the clock in the device's
 * 12/24-hour setting with the sleep timer's time left under it. Inside the 5% overscan margin (48 dp sides, 32 dp top).
 */
@Composable
internal fun TvPlayerTopChrome(
    item: MediaItem,
    account: Account,
    showTitle: Boolean,
    sleepCaption: String?,
    hiddenFromReader: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier.fillMaxWidth().height(TV_PLAYER_TOP_CHROME + 24.dp)
            .background(
                Brush.verticalGradient(listOf(PlayerLook.shade.copy(alpha = .70f), PlayerLook.shade.copy(alpha = .35f), Color.Transparent))
            )
            .then(if (hiddenFromReader) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
            .testTag("player:top-chrome")
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 32.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            if (showTitle) {
                HeroLogoOrTitle(
                    item,
                    account,
                    TV_PLAYER_LOGO_HEIGHT,
                    Modifier.weight(1f, fill = false).widthIn(max = 420.dp).padding(end = 24.dp).testTag("player:logo"),
                    compact = true
                )
            } else {
                Box(Modifier)
            }
            Column(horizontalAlignment = Alignment.End) {
                PlayerClock()
                sleepCaption?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkLook.second,
                        maxLines = 1,
                        modifier = Modifier.testTag("player:sleep-caption")
                    )
                }
            }
        }
    }
}

/** The local time, ticking on the minute; glanceable chrome, so screen readers skip it (as HOME-28's clock). */
@Composable
private fun PlayerClock() {
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000L - value % 60_000L)
        }
    }
    Text(
        DateFormat.getTimeFormat(context).format(Date(now)),
        style = MaterialTheme.typography.titleLarge,
        color = DarkLook.text,
        modifier = Modifier.testTag("player:clock").clearAndSetSemantics {}
    )
}
