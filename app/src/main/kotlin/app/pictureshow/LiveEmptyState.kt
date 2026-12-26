/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr

internal enum class LiveEmptyAction {
    Back,
    Retry,
    AllChannels,
    Channels,
    Guide,
    ClearFilters;

    val label: String get() = when (this) {
        Back -> tr("Back")
        Retry -> tr("Retry")
        AllChannels -> tr("Show all channels")
        Channels -> tr("Go to channels")
        Guide -> tr("Browse guide")
        ClearFilters -> tr("Clear filters")
    }
}

internal data class LiveEmptyPresentation(
    val icon: String,
    val title: String,
    val body: String,
    val action: LiveEmptyAction,
    val showGuideNavigation: Boolean = false
)

/** Decide from observed permission/read results, never interpreting a failed read as missing server configuration. */
internal fun liveEmptyPresentation(
    state: LiveTvState,
    tab: String,
    filteredChannels: Int,
    favorites: Boolean,
    search: String
): LiveEmptyPresentation? {
    if (state.policy?.access == false) {
        return LiveEmptyPresentation(
            "warning",
            tr("Live TV isn't available on this account"),
            tr("Ask your server administrator to allow Live TV access."),
            LiveEmptyAction.Back
        )
    }
    if (state.loading) return null
    if (tab == LiveTab.SCHEDULES && state.policy?.manage == false) {
        return LiveEmptyPresentation(
            "warning",
            tr("Recording schedules aren't available"),
            tr("Ask your server administrator to allow recording management."),
            LiveEmptyAction.Channels
        )
    }
    val hasContent = when (tab) {
        LiveTab.RECORDINGS -> state.recordings.isNotEmpty()
        LiveTab.SCHEDULES -> state.timers.isNotEmpty() || state.series.isNotEmpty()
        LiveTab.GUIDE -> state.programs.isNotEmpty()
        else -> state.channels.isNotEmpty()
    }
    if (state.offline && !hasContent) {
        return LiveEmptyPresentation(
            "warning",
            tr("Couldn't load Live TV"),
            tr("Couldn't reach the server. Check your connection and try again."),
            LiveEmptyAction.Retry
        )
    }
    if (tab in LiveTab.CHANNEL_TABS) {
        if (state.channels.isEmpty()) {
            return LiveEmptyPresentation(
                "tv",
                if (state.tunerEnabled == false) tr("No tuner configured") else tr("No channels available"),
                tr("Ask your server administrator to add a tuner in Jellyfin's Live TV settings."),
                LiveEmptyAction.Retry
            )
        }
        if (filteredChannels == 0) {
            return if (favorites && search.isBlank()) {
                LiveEmptyPresentation(
                    "star-outline",
                    tr("No favorite channels yet"),
                    tr("Star a channel to pin it here."),
                    LiveEmptyAction.AllChannels
                )
            } else {
                LiveEmptyPresentation(
                    "search",
                    tr("No matching channels"),
                    tr("Try another channel name or clear your search and filters."),
                    LiveEmptyAction.ClearFilters
                )
            }
        }
        if (tab == LiveTab.GUIDE && state.programs.isEmpty()) {
            return LiveEmptyPresentation(
                "tv",
                liveGuideEmptyMessage(false),
                tr("Try another time, or ask your server administrator to set up a TV guide."),
                LiveEmptyAction.Channels,
                showGuideNavigation = true
            )
        }
    }
    if (tab == LiveTab.RECORDINGS && state.recordings.isEmpty() && state.policy?.manage == false) {
        // P-12: "record a program from the guide" is a dead end for an account that can't record.
        return LiveEmptyPresentation(
            "tv",
            tr("No recordings yet"),
            tr("Recording isn't turned on for your account. Ask your server administrator."),
            LiveEmptyAction.Channels
        )
    }
    if (tab == LiveTab.RECORDINGS && state.recordings.isEmpty()) {
        return LiveEmptyPresentation(
            "tv",
            tr("No recordings yet"),
            tr("Record a program from the guide to watch it here later."),
            LiveEmptyAction.Guide
        )
    }
    if (tab == LiveTab.SCHEDULES && state.timers.isEmpty() && state.series.isEmpty()) {
        return LiveEmptyPresentation(
            "tv",
            tr("No scheduled recordings"),
            tr("Choose a program in the guide to record once or as a series."),
            LiveEmptyAction.Guide
        )
    }
    return null
}

/** One content keyline and native type hierarchy for every empty, denied and failed-read surface. */
@Composable
internal fun LiveEmptyState(presentation: LiveEmptyPresentation, tv: Boolean, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(
            rememberScrollState()
        ).padding(horizontal = if (tv) 0.dp else 16.dp, vertical = 24.dp).testTag("live:empty"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        androidx.compose.material3.Icon(liveIcon(presentation.icon), null, Modifier.size(32.dp), tint = LiveMuted)
        val text = Modifier.widthIn(max = 480.dp)
        if (tv) {
            androidx.tv.material3.Text(
                presentation.title,
                text.semantics {
                    heading()
                },
                style = androidx.tv.material3.MaterialTheme.typography.titleMedium
            )
            androidx.tv.material3.Text(
                presentation.body,
                text,
                color = LiveMuted,
                style = androidx.tv.material3.MaterialTheme.typography.bodyMedium
            )
        } else {
            androidx.compose.material3.Text(
                presentation.title,
                text.semantics {
                    heading()
                },
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium
            )
            androidx.compose.material3.Text(
                presentation.body,
                text,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
            )
        }
        LiveAction(presentation.action.label, tv, Modifier.liveFocus("empty-action", tv), onClick = onAction)
    }
}

/** Raw transport status is diagnostic information, not an instruction for viewers. */
internal fun liveVisibleError(message: String): String = if (Regex("(?i)\\bhttp\\b|\\b[45][0-9]{2}\\b").containsMatchIn(message)) {
    tr("Couldn't complete this change. Check your connection and try again.")
} else {
    message
}
