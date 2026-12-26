/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr

/** The places in Live TV by their own names, which are kept, compared and tagged; [title] is what a viewer reads. */
internal object LiveTab {
    // Not shown: a name for the code.
    const val CHANNELS = "Channels"

    // Not shown: a name for the code.
    const val GUIDE = "Guide"

    // Not shown: a name for the code.
    const val RECORDINGS = "Recordings"

    // Not shown: a name for the code.
    const val SCHEDULES = "Schedules"

    val ALL = listOf(CHANNELS, GUIDE, RECORDINGS, SCHEDULES)

    /** The two that list channels, and so can be searched and filtered. */
    val CHANNEL_TABS = listOf(CHANNELS, GUIDE)

    fun title(tab: String): String = when (tab) {
        // For translators: the TV guide, what is on and when.
        GUIDE -> tr("Guide")
        RECORDINGS -> tr("Recordings")
        SCHEDULES -> tr("Schedules")
        else -> tr("Channels")
    }
}

/** The same native destinations occupy the toolbar on short screens and a full row otherwise. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTouchNavigation(tab: String, compact: Boolean = false, onTab: (String) -> Unit) {
    val tabs = LiveTab.ALL
    val content: @Composable () -> Unit = {
        tabs.forEach { next ->
            androidx.compose.material3.Tab(
                selected = tab == next,
                unselectedContentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { onTab(next) },
                modifier = Modifier.height(48.dp).testTag("live:tab:$next")
            ) {
                androidx.compose.material3.Text(
                    LiveTab.title(next),
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = androidx.compose.material3.MaterialTheme.typography.labelLarge
                )
            }
        }
    }
    if (compact || LocalDensity.current.fontScale > 1.1f) {
        app.pictureshow.ui.look.PrimaryScrollableTabRow(tabs.indexOf(tab), edgePadding = if (compact) 0.dp else 16.dp) { content() }
    } else {
        app.pictureshow.ui.look.PrimaryTabRow(tabs.indexOf(tab)) { content() }
    }
}
