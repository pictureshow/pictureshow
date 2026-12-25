/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageUrl
import app.pictureshow.core.livetv.LiveChannel
import app.pictureshow.core.livetv.LiveProgram
import app.pictureshow.core.livetv.LiveSchedule
import app.pictureshow.core.livetv.RecordingTone
import app.pictureshow.core.livetv.canTune
import app.pictureshow.core.livetv.recordingStatus
import app.pictureshow.core.livetv.recordingTone
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage
import java.time.Instant
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal fun LiveChannel.mediaItem() = MediaItem(id, name, type = "TvChannel", imageTags = imageTags, userData = userData)
internal fun LiveProgram.hasRecordingTimer(): Boolean = !timerId.isNullOrBlank()

internal fun liveInstant(value: String?): Long = runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(Long.MIN_VALUE)

internal fun liveChannelMonogramVisible(imageLoaded: Boolean): Boolean = !imageLoaded

@Composable
internal fun LiveChannelMark(channel: LiveChannel, account: Account, tv: Boolean, compact: Boolean = false, showNumber: Boolean = true) {
    val art = imageUrl(account.server, channel.mediaItem(), 96)
    var artLoaded by remember(art) { mutableStateOf(false) }
    Column(
        Modifier.testTag("live:channel-mark:${channel.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            Modifier.size(
                if (compact) {
                    if (tv) 32.dp else 28.dp
                } else {
                    44.dp
                }
            ).clip(RoundedCornerShape(TvLook.pictureRadius)).background(LiveAccent.copy(alpha = .12f)),
            Alignment.Center
        ) {
            if (liveChannelMonogramVisible(artLoaded)) LiveText(channel.name.take(1).uppercase(), tv)
            if (art != null) {
                AsyncImage(
                    art,
                    null,
                    Modifier.size(
                        if (compact) {
                            if (tv) 32.dp else 28.dp
                        } else {
                            44.dp
                        }
                    ),
                    onLoading = { artLoaded = false },
                    onSuccess = { artLoaded = true },
                    onError = { artLoaded = false }
                )
            }
        }
        if (showNumber) LiveText(channel.number.orEmpty(), tv, small = true, maxLines = 1)
    }
}

@Composable
internal fun LiveChannelRow(
    channel: LiveChannel,
    programs: List<LiveProgram>,
    account: Account,
    tv: Boolean,
    now: Long,
    modifier: Modifier,
    canFavorite: Boolean,
    favoriteEnabled: Boolean = true,
    tuneEnabled: Boolean,
    guideUnavailable: Boolean = false,
    onFavorite: () -> Unit,
    onTune: () -> Unit
) {
    val time = liveTime()
    var menu by remember { mutableStateOf(false) }
    val current = programs.firstOrNull { canTune(it, now) } ?: channel.currentProgram?.takeIf { canTune(it, now) }
    val next = programs.firstOrNull { liveInstant(it.startDate) > now }
    val support: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            LiveText(current?.name ?: liveChannelIdleLabel(programs.isNotEmpty(), guideUnavailable), tv, maxLines = 1)
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                current?.let {
                    val duration = liveInstant(it.endDate) - liveInstant(it.startDate)
                    if (duration > 0) {
                        val fraction = ((now - liveInstant(it.startDate)).toFloat() / duration).coerceIn(0f, 1f)
                        val progressColor = if (tv) {
                            androidx.tv.material3.LocalContentColor.current
                        } else {
                            androidx.compose.material3.LocalContentColor.current
                        }
                        Box(Modifier.fillMaxWidth().height(2.dp).background(progressColor.copy(alpha = .24f))) {
                            Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(progressColor))
                        }
                    }
                }
            }
            next?.let { LiveText(tr("Next {time}", "time" to time.clock(it.startDate)) + " · ${it.name}", tv, small = true, maxLines = 1) }
        }
    }
    if (tv) {
        app.pictureshow.tv.ListItem(
            selected = false, onClick = onTune, headlineContent = { LiveText(channel.name, true, maxLines = 1) },
            modifier = modifier.fillMaxWidth(),
            enabled = tuneEnabled,
            leadingContent = { Box(Modifier.padding(end = 4.dp)) { LiveChannelMark(channel, account, true) } }, supportingContent = support,
            trailingContent = { if (channel.userData.isFavorite) LiveText("★", true) },
            onLongClick = if (canFavorite && favoriteEnabled) {
                { menu = true }
            } else {
                null
            }
        )
    } else {
        androidx.compose.material3.ListItem(
            headlineContent = { LiveText(channel.name, false, maxLines = 1) },
            modifier = modifier.fillMaxWidth().alpha(if (tuneEnabled) 1f else .38f).clickable(enabled = tuneEnabled, onClick = onTune),
            leadingContent = { LiveChannelMark(channel, account, false) },
            supportingContent = support,
            trailingContent = if (canFavorite) {
                {
                    Box(Modifier.alpha(if (tuneEnabled && !favoriteEnabled) .38f else 1f)) {
                        LiveFavorite(channel.userData.isFavorite, onFavorite, favoriteEnabled)
                    }
                }
            } else {
                null
            },
            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
        )
    }
    if (menu) {
        LiveMenu(
            channel.name,
            tv,
            { menu = false },
            listOf(
                (if (channel.userData.isFavorite) tr("Remove favorite") else tr("Add favorite")) to {
                    menu = false
                    onFavorite()
                }
            )
        )
    }
}

internal fun liveScheduleChannel(schedule: LiveSchedule): String =
    schedule.channelName ?: tr("Channel {number}", "number" to schedule.channelId)

@Composable
internal fun LiveScheduleRow(schedule: LiveSchedule, tv: Boolean, modifier: Modifier, seriesRule: Boolean = false, onClick: () -> Unit) {
    val time = liveTime()
    val supporting: @Composable () -> Unit = {
        LiveText(
            liveScheduleChannel(schedule) + " · " + time.range(schedule.startDate, schedule.endDate),
            tv,
            small = true
        )
    }
    val badge: @Composable () -> Unit = {
        if (!seriesRule ||
            !schedule.string("Status").isNullOrBlank()
        ) {
            LiveStatus(liveScheduleStatus(schedule, seriesRule), tv, schedule.fields["Status"]?.jsonPrimitive?.contentOrNull)
        }
    }
    if (tv) {
        app.pictureshow.tv.ListItem(
            selected = false,
            onClick = onClick,
            headlineContent = { LiveText(schedule.name, tv, maxLines = 1) },
            modifier = modifier.fillMaxWidth(),
            supportingContent = supporting,
            trailingContent = badge
        )
    } else {
        androidx.compose.material3.ListItem(
            headlineContent = { LiveText(schedule.name, tv, maxLines = 1) },
            modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        LiveText(
                            liveScheduleChannel(schedule),
                            false,
                            Modifier.weight(1f, fill = false),
                            small = true,
                            maxLines = 1
                        )
                        LiveText(
                            " · " + time.range(schedule.startDate, schedule.endDate).replace(' ', '\u00a0'),
                            false,
                            Modifier.testTag("live:schedule:range:${schedule.id}"),
                            small = true,
                            maxLines = 1
                        )
                    }
                    badge()
                }
            }
        )
    }
}

/** Series rules have no per-airing Status on Jellyfin; a missing field is not an unknown server enum. */
internal fun liveScheduleStatus(schedule: LiveSchedule, seriesRule: Boolean): String =
    schedule.fields["Status"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::recordingStatus)
        ?: if (seriesRule) tr("Series rule") else tr("Status unavailable")

@Composable
internal fun LiveStatus(label: String, tv: Boolean, status: String? = null) {
    val tone = recordingTone(status)
    val container: androidx.compose.ui.graphics.Color
    val content: androidx.compose.ui.graphics.Color
    if (tv) {
        val colors = androidx.tv.material3.MaterialTheme.colorScheme
        container = when (tone) {
            RecordingTone.Error -> colors.errorContainer
            RecordingTone.Live -> colors.surfaceVariant
            RecordingTone.Muted -> colors.surfaceVariant
            else -> colors.surfaceVariant
        }
        content = when (tone) {
            RecordingTone.Error -> colors.onErrorContainer
            RecordingTone.Live -> colors.onSurface
            else -> colors.onSurfaceVariant
        }
    } else {
        val colors = androidx.compose.material3.MaterialTheme.colorScheme
        container = when (tone) {
            RecordingTone.Error -> colors.errorContainer
            RecordingTone.Live -> colors.surfaceVariant
            RecordingTone.Muted -> colors.surfaceContainerHigh
            else -> colors.surfaceVariant
        }
        content = when (tone) {
            RecordingTone.Error -> colors.onErrorContainer
            RecordingTone.Live -> colors.onSurface
            else -> colors.onSurfaceVariant
        }
    }
    Row(
        Modifier.clip(RoundedCornerShape(TvLook.pictureRadius)).background(container).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (tone == RecordingTone.Error) {
            if (tv) {
                androidx.tv.material3.Icon(liveIcon("warning"), null, Modifier.size(16.dp), tint = content)
            } else {
                androidx.compose.material3.Icon(liveIcon("warning"), null, Modifier.size(16.dp), tint = content)
            }
        } else if (tone == RecordingTone.Live) {
            Box(
                Modifier.size(
                    6.dp
                ).clip(androidx.compose.foundation.shape.CircleShape).background(DarkLook.error)
            )
        }
        if (tv) {
            androidx.tv.material3.Text(
                label,
                color = content,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = androidx.tv.material3.MaterialTheme.typography.bodySmall
            )
        } else {
            androidx.compose.material3.Text(label, color = content, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun LiveMenu(
    title: String,
    tv: Boolean,
    onDismiss: () -> Unit,
    actions: List<Pair<String, () -> Unit>>,
    destructiveIndex: Int? = null,
    selectedIndex: Int? = null,
    uniformRows: Boolean = false
) {
    if (!tv) {
        LiveTouchChoiceMenu(title, onDismiss, actions, destructiveIndex, selectedIndex)
        return
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.heightIn(max = if (tv) 460.dp else 640.dp).clip(RoundedCornerShape(TvLook.panelRadius)).background(LiveBackground)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LiveText(title, tv, heading = true)
            val rows = if (uniformRows) actions + (tr("Close") to onDismiss) else actions
            rows.forEachIndexed { index, action ->
                val destructive = index == destructiveIndex
                app.pictureshow.tv.ListItem(
                    selected = false,
                    onClick = action.second,
                    headlineContent = {
                        androidx.tv.material3.Text(
                            action.first,
                            color = if (destructive) {
                                androidx.tv.material3.MaterialTheme.colorScheme.error
                            } else {
                                androidx.tv.material3.LocalContentColor.current
                            },
                            style = if (uniformRows) {
                                androidx.tv.material3.MaterialTheme.typography.bodyLarge
                            } else {
                                androidx.tv.material3.LocalTextStyle.current
                            }
                        )
                    },
                    leadingContent = if (uniformRows || destructive) {
                        {
                            androidx.tv.material3.Icon(
                                when {
                                    destructive -> liveIcon("trash")
                                    index == rows.lastIndex -> liveIcon("back")
                                    else -> touchActionIcon("play")
                                },
                                null,
                                if (uniformRows) Modifier.size(24.dp) else Modifier,
                                tint = if (destructive) {
                                    androidx.tv.material3.MaterialTheme.colorScheme.error
                                } else {
                                    androidx.tv.material3.LocalContentColor.current
                                }
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth().then(if (uniformRows) Modifier.height(48.dp) else Modifier)
                        .liveFocus("menu:$index", index == 0)
                )
            }
            if (!uniformRows) LiveQuietAction(tr("Close"), tv, onClick = onDismiss)
        }
    }
}

/** Missing current coverage is not the same as an absent guide. */
internal fun liveChannelIdleLabel(hasPrograms: Boolean, unavailable: Boolean = false): String = when {
    unavailable -> liveGuideEmptyMessage(true)
    hasPrograms -> tr("Nothing on now")
    else -> liveGuideEmptyMessage(false)
}

/** Only a successful empty guide establishes missing guide data; a failed read cannot diagnose server configuration. */
internal fun liveGuideEmptyMessage(unavailable: Boolean): String = if (unavailable) tr("Guide unavailable") else noLiveGuideText
