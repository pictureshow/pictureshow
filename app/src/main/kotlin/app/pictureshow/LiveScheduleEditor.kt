/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Words
import app.pictureshow.core.livetv.LiveSchedule
import app.pictureshow.core.livetv.editSchedule
import app.pictureshow.core.locale
import app.pictureshow.core.sentences
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.ui.TvLook
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@Composable
internal fun LiveScheduleEditor(
    original: LiveSchedule,
    series: Boolean,
    tv: Boolean,
    busy: Boolean,
    existing: Boolean,
    canSubmit: Boolean = true,
    onSave: (LiveSchedule) -> Unit
) {
    val time = liveTime()
    var edits by remember(original) { mutableStateOf<Map<String, JsonElement>>(emptyMap()) }
    var confirmed by remember(original) { mutableStateOf(false) }
    var more by remember(original) { mutableStateOf(false) }
    var validationError by remember(original) { mutableStateOf<String?>(null) }
    val merged = JsonObject(original.fields + edits)
    val enabled = !confirmed && !busy
    val hasChanges = liveScheduleHasChanges(original, edits)
    val firstPadding = listOf("PrePaddingSeconds", "PostPaddingSeconds").firstOrNull { it in original.fields }
    val textInset = if (tv) Modifier.padding(start = 16.dp) else Modifier
    val headerRequester = remember(original) { BringIntoViewRequester() }
    var confirmFocused by remember(original, confirmed) { mutableStateOf(false) }
    var editFocused by remember(original, confirmed) { mutableStateOf(false) }
    var reviewFocused by remember(original, confirmed) { mutableStateOf(false) }
    val firstActionRowFocused = if (confirmed) confirmFocused || editFocused else reviewFocused
    LaunchedEffect(tv, confirmed, confirmFocused, editFocused, reviewFocused) {
        if (liveEditorShouldRevealHeader(tv, firstActionRowFocused)) {
            withFrameNanos { }
            headerRequester.bringIntoView()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.then(if (tv) Modifier.bringIntoViewRequester(headerRequester) else Modifier).testTag("live:editor:header-group"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LiveText(original.name, tv, textInset, heading = true)
            LiveText(
                liveScheduleChannel(original) + " · " + time.range(original.startDate, original.endDate),
                tv,
                textInset,
                small = true
            )
            if (confirmed) {
                LiveText(
                    liveScheduleReviewSummary(LiveSchedule(merged), series, existing, time, touch = !tv),
                    tv,
                    textInset
                )
                validationError?.let { LiveText(it, tv, textInset, warning = true) }
                FlowRow(textInset, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiveAction(
                        if (existing) tr("Save changes") else tr("Confirm recording"),
                        tv,
                        Modifier.testTag("live:editor:confirm").onFocusChanged { confirmFocused = it.isFocused }.liveFocus(
                            "editor:confirm",
                            tv && (!existing || hasChanges),
                            enabled =
                            canSubmit && !busy
                        ),
                        liveScheduleCanConfirm(existing, hasChanges, busy, canSubmit)
                    ) {
                        runCatching { editSchedule(original, JsonObject(edits), series) }
                            .onSuccess {
                                validationError = null
                                onSave(it)
                            }
                            .onFailure { validationError = it.message ?: tr("Review the recording options before saving.") }
                    }
                    LiveAction(
                        tr("Edit options"),
                        tv,
                        Modifier.onFocusChanged { editFocused = it.isFocused },
                        enabled = !busy,
                        primary = false
                    ) { confirmed = false }
                }
            } else {
                LiveAction(
                    liveScheduleReviewLabel(existing, hasChanges),
                    tv,
                    textInset.onFocusChanged { reviewFocused = it.isFocused }
                        .liveFocus("editor:review", tv && firstPadding == null, enabled = !busy),
                    enabled = !busy
                ) { confirmed = true }
            }
        }
        Column(
            Modifier.then(
                if (!tv && confirmed) {
                    Modifier.background(
                        androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
                        androidx.compose.foundation.shape.RoundedCornerShape(TvLook.panelRadius)
                    ).padding(vertical = 8.dp).testTag("live:review-receipt")
                } else {
                    Modifier
                }
            ),
            verticalArrangement = Arrangement.spacedBy(if (!tv && confirmed) 0.dp else 12.dp)
        ) {
            val padding = listOf(0, 1, 2, 5, 10, 15).map { minutes ->
                JsonPrimitive(minutes * 60) to if (minutes == 0) {
                    trIn("start early or end late", "Off")
                } else {
                    tr("{n} min", "n" to minutes)
                }
            }
            listOf("PrePaddingSeconds" to tr("Start early"), "PostPaddingSeconds" to tr("End late")).forEach { (key, label) ->
                if (key in original.fields) {
                    val seconds = merged[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                    LiveOption(
                        key,
                        label,
                        if (seconds == 0) {
                            trIn("start early or end late", "Off")
                        } else if (seconds % 60 == 0) {
                            tr("{n} min", "n" to seconds / 60)
                        } else {
                            trn(seconds, "{n} second", "{n} seconds")
                        },
                        padding,
                        tv,
                        enabled,
                        Modifier.liveFocus("editor:$key", tv && key == firstPadding && !confirmed),
                        readOnly = confirmed,
                        changed = liveScheduleFieldChanged(original, key, merged[key])
                    ) { edits = edits + (key to it) }
                }
            }
            if (series) {
                val boolOptions = listOf(
                    Triple(
                        "RecordNewOnly",
                        // For translators: names the choice below it, which episodes to record: "New episodes" or "All episodes".
                        trIn("which episodes", "Record"),
                        listOf(JsonPrimitive(true) to tr("New episodes"), JsonPrimitive(false) to tr("All episodes"))
                    ),
                    Triple(
                        "RecordAnyChannel",
                        // For translators: names the choice beside it: "This channel" or "Any channel".
                        tr("Channel"),
                        listOf(
                            JsonPrimitive(false) to tr("This channel"),
                            JsonPrimitive(true) to tr("Any channel")
                        )
                    ),
                    Triple(
                        "RecordAnyTime",
                        // For translators: names the choice beside it: "This time" or "Any time".
                        tr("Time"),
                        listOf(JsonPrimitive(false) to tr("This time"), JsonPrimitive(true) to tr("Any time"))
                    ),
                    Triple(
                        "SkipEpisodesInLibrary",
                        tr("Episodes in library"),
                        listOf(
                            JsonPrimitive(true) to trIn("episodes in library", "Skip"),
                            JsonPrimitive(false) to trIn("episodes in library", "Record")
                        )
                    )
                )
                boolOptions.forEach { (key, label, choices) ->
                    if (key in original.fields) {
                        val value = merged[key]?.jsonPrimitive?.booleanOrNull
                        LiveOption(
                            key,
                            label,
                            choices.firstOrNull {
                                it.first.booleanOrNull == value
                            }?.second ?: tr("Provider setting"),
                            choices,
                            tv,
                            enabled,
                            readOnly = confirmed,
                            changed = liveScheduleFieldChanged(original, key, merged[key])
                        ) {
                            edits =
                                edits + (key to it)
                        }
                    }
                }
                if ("KeepUpTo" in original.fields) {
                    val count = merged["KeepUpTo"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                    LiveOption(
                        "KeepUpTo",
                        // For translators: names the choice beside it, how many recordings to keep: "All" or "Latest 5".
                        tr("Keep"),
                        liveKeepLabel(count),
                        listOf(0, 1, 3, 5, 10).map {
                            JsonPrimitive(it) to liveKeepLabel(it)
                        },
                        tv,
                        enabled,
                        readOnly = confirmed,
                        changed = liveScheduleFieldChanged(original, "KeepUpTo", merged["KeepUpTo"])
                    ) { edits = edits + ("KeepUpTo" to it) }
                }
                if ("KeepUntil" in original.fields) {
                    val current = merged["KeepUntil"]?.jsonPrimitive?.contentOrNull
                    val choices = listOf(
                        JsonPrimitive("UntilDeleted") to tr("Never"),
                        JsonPrimitive("UntilSpaceNeeded") to tr("When space is needed")
                    )
                    val label = when (current) {
                        "UntilDeleted" -> tr("Never")
                        "UntilSpaceNeeded" -> tr("When space is needed")
                        "UntilWatched" -> tr("After watching")
                        "UntilDate" -> tr("On the scheduled date")
                        else -> tr("Provider setting")
                    }
                    LiveOption(
                        "KeepUntil",
                        // For translators: names the choice beside it, when a recording is deleted: "Never", "After watching".
                        trIn("when a recording is deleted", "Delete"),
                        label,
                        choices,
                        tv,
                        enabled,
                        readOnly = confirmed,
                        changed =
                        liveScheduleFieldChanged(original, "KeepUntil", merged["KeepUntil"])
                    ) { edits = edits + ("KeepUntil" to it) }
                }
                if ("Days" in original.fields) {
                    val days = (merged["Days"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty()
                    if (confirmed) {
                        LiveOptionSummary(
                            "Days",
                            tr("Days"),
                            liveRecordingDaysLabel(days),
                            tv,
                            liveScheduleFieldChanged(original, "Days", merged["Days"])
                        )
                    } else {
                        LiveText(tr("Days"), tv, textInset, small = true)
                        FlowRow(
                            textInset,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            liveRecordingWeekdays.forEach { day ->
                                LiveChip(liveDayLabel(day, day in days), day in days, tv, enabled = enabled) {
                                    val next = if (day in days) days - day else days + day
                                    edits = edits + ("Days" to JsonArray(next.map(::JsonPrimitive)))
                                }
                            }
                        }
                    }
                }
            }
            if ("Priority" in original.fields) {
                if (!confirmed) LiveOptionsDisclosure(more, tv, enabled) { more = !more }
                if (more || confirmed) {
                    LiveOption(
                        "Priority",
                        tr("Priority"),
                        liveRecordingPriorityLabel(merged["Priority"]?.jsonPrimitive?.contentOrNull),
                        (-2..2).map { JsonPrimitive(it) to liveRecordingPriorityLabel(it.toString()) },
                        tv,
                        enabled,
                        readOnly = confirmed,
                        changed = liveScheduleFieldChanged(original, "Priority", merged["Priority"])
                    ) {
                        edits =
                            edits + ("Priority" to it)
                    }
                }
            }
        }
        if (tv && confirmed) {
            LiveTvReadOnlySummaryRow(tr("Some options depend on your server."), null, Modifier.testTag("live:review:footer"), small = true)
        } else {
            LiveText(tr("Some options depend on your server."), tv, textInset, small = true)
        }
    }
}

@Composable
private fun LiveOption(
    /** The server's name for the option, which its summary row is found by. */
    field: String,
    title: String,
    value: String,
    choices: List<Pair<JsonPrimitive, String>>,
    tv: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    changed: Boolean = false,
    onSelect: (JsonPrimitive) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    if (readOnly) {
        LiveOptionSummary(field, title, value, tv, changed)
    } else if (tv) {
        app.pictureshow.tv.ListItem(
            selected = false,
            onClick = { open = true },
            headlineContent = { LiveText(title, true) },
            modifier = modifier.fillMaxWidth(),
            enabled = enabled,
            trailingContent = { LiveText(value, true) }
        )
    } else {
        BoxOption(modifier) {
            TouchValueRow(title, value, modifier = Modifier, enabled = enabled, trailing = {
                androidx.compose.material3.Icon(
                    touchActionIcon("chevron-right"),
                    null,
                    Modifier.size(20.dp),
                    tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                )
            }) { open = true }
        }
    }
    if (open) {
        LiveMenu(
            title,
            tv,
            { open = false },
            choices.map { (key, label) ->
                label to {
                    open = false
                    onSelect(key)
                }
            },
            selectedIndex = choices.indexOfFirst { it.second == value }
        )
    }
}

@Composable
private fun BoxOption(modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(modifier) { content() }
}

private fun liveKeepLabel(count: Int): String = if (count == 0) {
    trIn("recordings to keep", "All")
} else {
    // For translators: how many recordings of a series to keep: the newest five.
    tr("Latest {n}", "n" to count)
}

// Not shown: the server's names for the days.
internal val liveRecordingWeekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

private fun liveDayName(day: String): String =
    Words.given(DayOfWeek.valueOf(day.uppercase(Locale.ROOT)).getDisplayName(TextStyle.FULL, Words.locale))

private fun liveDayLabel(day: String, on: Boolean): String =
    if (on) tr("{day}: On", "day" to liveDayName(day)) else tr("{day}: Off", "day" to liveDayName(day))

internal fun liveRecordingDaysLabel(days: Set<String>): String = when (days) {
    liveRecordingWeekdays.toSet() -> tr("Every day")
    liveRecordingWeekdays.take(5).toSet() -> tr("Weekdays")
    liveRecordingWeekdays.takeLast(2).toSet() -> tr("Weekends")
    else -> liveRecordingWeekdays.filter { it in days }.joinToString { liveDayName(it) }.ifEmpty { tr("No days selected") }
}

internal fun liveRecordingPriorityLabel(value: String?): String = when (value) {
    "-2" -> trIn("recording priority", "Lowest")
    "-1" -> trIn("recording priority", "Low")
    "0" -> trIn("recording priority", "Normal")
    "1" -> trIn("recording priority", "High")
    "2" -> trIn("recording priority", "Highest")
    else -> tr("Provider setting")
}

@Composable
private fun LiveOptionSummary(field: String, title: String, value: String, tv: Boolean, changed: Boolean = false) {
    val modifier = Modifier.testTag("live:summary:$field").semantics(mergeDescendants = true) {}
    if (tv) {
        LiveTvReadOnlySummaryRow(title, value, modifier)
    } else {
        TouchValueSummary(title, value, modifier, changed)
    }
}

internal const val LIVE_REVIEW_SUMMARY_MIN_HEIGHT_DP = 48

/** Revealing the header follows actual TV action focus and stops when the reader leaves it. */
internal fun liveEditorShouldRevealHeader(tv: Boolean, firstActionRowFocused: Boolean): Boolean = tv && firstActionRowFocused

/** Read-only summaries still need real remote stops; focus never selects, edits or writes. */
internal fun liveReviewSummaryFocusable(tv: Boolean): Boolean = tv

@Composable
internal fun LiveTvReadOnlySummaryRow(title: String, value: String?, modifier: Modifier, small: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val colors = androidx.tv.material3.MaterialTheme.colorScheme
    CompositionLocalProvider(
        androidx.tv.material3.LocalContentColor provides if (focused) colors.inverseOnSurface else colors.onSurface
    ) {
        Box(
            modifier.fillMaxWidth().heightIn(min = LIVE_REVIEW_SUMMARY_MIN_HEIGHT_DP.dp)
                .background(
                    if (focused) colors.inverseSurface else androidx.compose.ui.graphics.Color.Transparent,
                    androidx.compose.foundation.shape.RoundedCornerShape(TvLook.panelRadius)
                ).semantics(mergeDescendants = true) {}
                .onFocusChanged { focused = it.isFocused }
                .focusable(enabled = liveReviewSummaryFocusable(true))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                LiveText(title, true, Modifier.weight(1f), small = small)
                value?.let { LiveText(it, true) }
            }
        }
    }
}

@Composable
private fun LiveOptionsDisclosure(expanded: Boolean, tv: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val modifier = Modifier.testTag("live:editor:more").semantics {
        stateDescription = if (expanded) tr("Expanded") else tr("Collapsed")
        role = Role.Button
    }
    val icon: @Composable () -> Unit = {
        val target = Modifier.size(20.dp).graphicsLayer { rotationZ = liveDisclosureRotation(expanded) }
        if (tv) {
            androidx.tv.material3.Icon(touchActionIcon("chevron-right"), null, target)
        } else {
            androidx.compose.material3.Icon(touchActionIcon("chevron-right"), null, target)
        }
    }
    if (tv) {
        app.pictureshow.tv.ListItem(
            selected = false,
            onClick = onClick,
            headlineContent = { LiveText(tr("More options"), true) },
            trailingContent = icon,
            modifier = modifier.fillMaxWidth(),
            enabled = enabled
        )
    } else {
        Row(
            modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Text(
                tr("More options"),
                Modifier.weight(1f),
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge
            )
            icon()
        }
    }
}

internal fun liveScheduleHasChanges(original: LiveSchedule, edits: Map<String, JsonElement>): Boolean =
    edits.any { (key, value) -> liveScheduleFieldChanged(original, key, value) }

internal fun liveScheduleReviewLabel(existing: Boolean, changed: Boolean): String = if (!existing) {
    tr("Review recording")
} else if (changed) {
    tr("Review changes")
} else {
    tr("Review schedule")
}

internal fun liveScheduleCanConfirm(existing: Boolean, changed: Boolean, busy: Boolean, canSubmit: Boolean = true): Boolean =
    canSubmit && !busy && (!existing || changed)

/** Weekdays are membership, not the insertion order produced while toggling chips. */
internal fun liveScheduleFieldChanged(original: LiveSchedule, key: String, value: JsonElement?): Boolean {
    val before = original.fields[key]
    return if (key == "Days" && before is JsonArray && value is JsonArray) before.toSet() != value.toSet() else before != value
}

/** Review describes the selected options without claiming an omitted server default. */
internal fun liveScheduleReviewSummary(
    schedule: LiveSchedule,
    series: Boolean,
    existing: Boolean,
    time: LiveTime,
    touch: Boolean = false
): String {
    if (existing) {
        return if (series) tr("Applies these options to this series rule.") else tr("Applies these options to this recording schedule.")
    }
    if (!series) {
        if (touch) return tr("Records this airing once.")
        val airing = time.range(schedule.startDate, schedule.endDate)
        return schedule.channelName?.let {
            tr("Records {name} on {channel}, {time}.", "name" to schedule.name, "channel" to it, "time" to airing)
        } ?: tr("Records {name} on this channel, {time}.", "name" to schedule.name, "time" to airing)
    }
    val anyChannel = (schedule.fields["RecordAnyChannel"] as? JsonPrimitive)?.booleanOrNull
    val records = when ((schedule.fields["RecordNewOnly"] as? JsonPrimitive)?.booleanOrNull) {
        true -> when (anyChannel) {
            true -> tr("Records new episodes on any channel.")
            false -> tr("Records new episodes on this channel.")
            null -> tr("Records new episodes using the options below.")
        }
        false -> when (anyChannel) {
            true -> tr("Records all episodes on any channel.")
            false -> tr("Records all episodes on this channel.")
            null -> tr("Records all episodes using the options below.")
        }
        null -> when (anyChannel) {
            true -> tr("Records episodes on any channel.")
            false -> tr("Records episodes on this channel.")
            null -> tr("Records episodes using the options below.")
        }
    }
    return sentences(listOf(records, tr("Recordings you already have stay if you cancel.")))
}
