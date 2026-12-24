/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import java.util.Date
import kotlinx.coroutines.delay

/** The time, read again as each minute begins. */
@Composable
internal fun rememberMinute(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        value = System.currentTimeMillis()
        delay(60_000L - value % 60_000L)
    }
}

/**
 * HOME-28: the local time, in the device's 12/24-hour setting, ticking on the minute. Screen readers skip it: it is
 * glanceable chrome, and announcing it would interrupt every focus move.
 */
@Composable
internal fun HomeClock(modifier: Modifier = Modifier) {
    if (!appearance().clock) return
    val context = LocalContext.current
    val now by rememberMinute()
    Text(
        DateFormat.getTimeFormat(context).format(Date(now)),
        style = MaterialTheme.typography.labelLarge,
        color = DarkLook.text,
        modifier = modifier.testTag("home:clock").clearAndSetSemantics {}
    )
}

/** The clock of a page whose head scrolls away: it goes with the head, so it never stands on a row's pictures. */
@Composable
internal fun BoxScope.ClockOverHead(list: LazyListState) {
    val atHead by remember(list) { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 24 } }
    if (atHead) BrowseClockOverlay()
}

/**
 * Top-right clock on every browse page. A hero's own shade already darkens that corner ([PictureShade]); a page with another
 * picture behind it asks for a [scrim].
 */
@Composable
internal fun BoxScope.BrowseClockOverlay(topPadding: Dp = TvLook.marginTop, endPadding: Dp = TvLook.margin, scrim: Boolean = false) {
    if (!appearance().clock) return
    if (scrim) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(80.dp)
                .background(Brush.verticalGradient(listOf(CatalogBackground.copy(alpha = 0.74f), Color.Transparent)))
                .zIndex(0.5f)
        )
    }
    HomeClock(Modifier.align(Alignment.TopEnd).padding(top = topPadding, end = endPadding).zIndex(1f))
}
