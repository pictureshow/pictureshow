/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.FilterChip
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Words
import app.pictureshow.core.commas
import app.pictureshow.core.livetv.*
import app.pictureshow.core.locale
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.json.*

// Not shown: the server's names for the days.
private val Weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
// Not shown: server field names.
private val Numbers = setOf("PrePaddingSeconds", "PostPaddingSeconds", "Priority", "KeepUpTo")
private fun liveDayName(day: String): String =
    Words.given(DayOfWeek.valueOf(day.uppercase(Locale.ROOT)).getDisplayName(TextStyle.FULL, Words.locale))
private fun liveDayShortName(day: String): String =
    Words.given(DayOfWeek.valueOf(day.uppercase(Locale.ROOT)).getDisplayName(TextStyle.SHORT, Words.locale))
private fun days(value: Set<String>) = when (value) {
    Weekdays.toSet() -> tr("Every day")
    Weekdays.take(5).toSet() -> tr("Weekdays")
    Weekdays.takeLast(2).toSet() -> tr("Weekends")
    else -> commas(Weekdays.filter { it in value }.map(::liveDayName)).ifEmpty { tr("No days selected") }
}
private class LiveOption(val key: String, val label: String, val choices: List<Pair<JsonPrimitive, String>>, val other: (JsonPrimitive?) -> String = { tr("Provider setting") })
private fun flag(key: String, label: String, on: String, off: String, onFirst: Boolean) =
    LiveOption(key, label, listOf(JsonPrimitive(true) to on, JsonPrimitive(false) to off).let { if (onFirst) it else it.reversed() })
private fun paddingChoices() = listOf(0, 1, 2, 5, 10, 15).map { JsonPrimitive(it * 60) to if (it == 0) trIn("start early or end late", "Off") else tr("{n} min", "n" to it) }
private fun paddingWords(value: JsonPrimitive?) = (value?.intOrNull ?: 0).let { if (it % 60 == 0) tr("{n} min", "n" to it / 60) else trn(it, "{n} second", "{n} seconds") }
private fun onceOptions() = listOf(LiveOption("PrePaddingSeconds", tr("Start early"), paddingChoices(), ::paddingWords), LiveOption("PostPaddingSeconds", tr("End late"), paddingChoices(), ::paddingWords))
private fun seriesOptions() = listOf(
    flag(
        "RecordNewOnly",
        // For translators: names the choice below it, which episodes to record: "New episodes" or "All episodes".
        trIn("which episodes", "Record"),
        tr("New episodes"),
        tr("All episodes"),
        true
    ),
    flag(
        "RecordAnyChannel",
        // For translators: names the choice beside it: "This channel" or "Any channel".
        tr("Channel"),
        tr("Any channel"),
        tr("This channel"),
        false
    ),
    flag(
        "RecordAnyTime",
        // For translators: names the choice beside it: "This time" or "Any time".
        tr("Time"),
        tr("Any time"),
        tr("This time"),
        false
    ),
    flag("SkipEpisodesInLibrary", tr("Episodes in library"), trIn("episodes in library", "Skip"), trIn("episodes in library", "Record"), true),
    LiveOption(
        "KeepUpTo",
        // For translators: names the choice beside it, how many recordings to keep: "All" or "Latest 5".
        tr("Keep"),
        listOf(0, 1, 3, 5, 10).map {
            JsonPrimitive(it) to if (it == 0) {
                trIn("recordings to keep", "All")
            } else {
                // For translators: how many recordings of a series to keep: the newest five.
                tr("Latest {n}", "n" to it)
            }
        }
    ) {
        // For translators: how many recordings of a series to keep: the newest five.
        tr("Latest {n}", "n" to it?.content)
    },
    LiveOption(
        "KeepUntil",
        // For translators: names the choice beside it, when a recording is deleted: "Never", "After watching".
        trIn("when a recording is deleted", "Delete"),
        listOf(JsonPrimitive("UntilDeleted") to tr("Never"), JsonPrimitive("UntilSpaceNeeded") to tr("When space is needed"))
    ) {
        when (it?.contentOrNull) { "UntilWatched" -> tr("After watching"); "UntilDate" -> tr("On the scheduled date"); else -> tr("Provider setting") }
    }
)
private fun priorityOption() = LiveOption(
    "Priority",
    tr("Priority"),
    listOf(
        -2 to trIn("recording priority", "Lowest"),
        -1 to trIn("recording priority", "Low"),
        0 to trIn("recording priority", "Normal"),
        1 to trIn("recording priority", "High"),
        2 to trIn("recording priority", "Highest")
    ).map { (value, name) -> JsonPrimitive(value) to name }
)

/** Edit only provider-supplied fields; review is a separate deliberate step before the core submits anything. */
@Composable
internal fun DesktopLiveScheduleEditor(original: LiveSchedule, series: Boolean, existing: Boolean, busy: Boolean,
                                      fresh: Boolean, onDismiss: () -> Unit, onSave: (LiveSchedule) -> Unit,
                                      onRefresh: () -> Unit = {}, refreshing: Boolean = false) {
    var edits by remember(original) { mutableStateOf<Map<String, JsonElement>>(emptyMap()) }
    var review by remember(original) { mutableStateOf(false) }
    var more by remember(original) { mutableStateOf(false) }
    var error by remember(original) { mutableStateOf<String?>(null) }
    val values = original.fields + edits
    fun edited(key: String): Boolean {
        val before = original.fields[key]; val after = values[key]
        return when (key) {
            "Days" -> (before as? JsonArray)?.toSet() != (after as? JsonArray)?.toSet()
            in Numbers -> (before as? JsonPrimitive)?.content?.toIntOrNull() != (after as? JsonPrimitive)?.content?.toIntOrNull()
            else -> before != after
        }
    }
    val changed = edits.keys.any(::edited)
    val option: @Composable (LiveOption) -> Unit = { o ->
        if (o.key in original.fields) {
            val now = values[o.key] as? JsonPrimitive
            val label = o.choices.firstOrNull { it.first.content == now?.contentOrNull }?.second ?: o.other(now)
            if (review) ReviewOption(o.label, label, edited(o.key))
            else EditorOption(o, label, now, !busy) { edits = edits + (o.key to it) }
        }
    }
    DesktopDialog(onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (review) if (existing) tr("Review changes") else tr("Review recording") else if (series) tr("Record series") else tr("Record once")) },
        text = { Column(Modifier.widthIn(min = 380.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(if (review) 12.dp else 4.dp)) {
            Text(original.name, style = MaterialTheme.typography.titleMedium)
            val channel = original.channelName ?: tr("Selected channel")
            Text("$channel · ${liveRange(original.startDate, original.endDate)}", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (review) Text(when {
                existing && series -> tr("Updates this series rule. Completed recordings are kept.")
                existing -> tr("Updates this scheduled airing. Completed recordings are kept.")
                series -> tr("Creates a series rule using the options below. The server decides which airings can be recorded.")
                else -> tr("Records this airing once.")
            })
            onceOptions().forEach { option(it) }
            if (series) {
                seriesOptions().forEach { option(it) }
                if ("Days" in original.fields) {
                    val selected = (values["Days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()
                    if (review) ReviewOption(tr("Days"), days(selected), edited("Days"))
                    else {
                        Text(tr("Days"), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Weekdays.forEach { day ->
                                FilterChip(day in selected, { val next = if (day in selected) selected - day else selected + day; edits = edits + ("Days" to JsonArray(next.map(::JsonPrimitive))) },
                                    label = { Text(liveDayShortName(day)) }, enabled = !busy, modifier = Modifier.controlFocus().semantics { contentDescription = liveDayName(day) })
                            }
                        }
                    }
                }
            }
            if ("Priority" in original.fields) {
                if (more || review) option(priorityOption())
                else TextButton({ more = true }, Modifier.controlFocus().probe("live:editor:more")) { Text(tr("More options")) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (!fresh && !busy) {
                Text(tr("Refresh Live TV before saving. Your options remain here for review."))
                TextButton(onRefresh, enabled = !refreshing, modifier = Modifier.controlFocus().probe("live:editor:refresh")) {
                    Text(if (refreshing) tr("Refreshing…") else tr("Refresh Live TV"))
                }
            }
            Text(tr("Some options depend on your server."), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onDismiss, enabled = !busy, modifier = Modifier.controlFocus().probe("live:editor:cancel")) { Text(tr("Cancel")) }
            if (review) TextButton({ review = false }, enabled = !busy, modifier = Modifier.controlFocus()) { Text(tr("Edit options")) }
        } },
        confirmButton = {
            Button({
                runCatching { editSchedule(original, JsonObject(edits), series) }
                    .onSuccess { draft -> error = null; if (review) onSave(draft) else review = true }
                    .onFailure { error = tr("Select at least one day.") }
            }, enabled = !busy && (!review || fresh && (!existing || changed)), modifier = Modifier.controlFocus().probe(if (review) "live:editor:confirm" else "live:editor:review")) {
                Text(if (busy) tr("Saving…") else if (!review) if (existing && !changed) tr("Review schedule") else tr("Review recording") else if (existing) tr("Save changes") else tr("Confirm recording"))
            }
        })
}

/** A choice with its value on a button: the words Android uses for it, opened as a short list. */
@Composable private fun EditorOption(option: LiveOption, value: String, now: JsonPrimitive?, enabled: Boolean, change: (JsonPrimitive) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val tag = "live:option:${option.key}"
    // What the server set stays on the list when it is none of ours.
    val choices = if (now == null || option.choices.any { it.first.content == now.content }) option.choices else listOf(now to value) + option.choices
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box {
            QuietButton({ open = true }, enabled = enabled, contentPadding = PaddingValues(start = 16.dp, end = 10.dp),
                modifier = Modifier.focusRequester(opener).controlFocus(allowInModal = true, enabled = !open).probe(tag).semantics { contentDescription = "${option.label}: $value" }) {
                Text(value); Icon(app.pictureshow.touchActionIcon("chevron-down"), null, Modifier.padding(start = 6.dp).size(18.dp))
            }
            DesktopDropdownMenu(open, { open = false }, opener, first) {
                choices.forEachIndexed { i, (choice, words) ->
                    val chosen = choice.content == now?.content
                    DropdownMenuItem(text = { Text(words) }, leadingIcon = { if (chosen) Icon(app.pictureshow.touchActionIcon("check"), null, Modifier.size(20.dp)) },
                        modifier = Modifier.then(if (chosen || now == null && i == 0) Modifier.focusRequester(first) else Modifier).menuItemFocus().probe("$tag:${choice.content}")
                            .semantics { selected = chosen }, onClick = { change(choice); open = false })
                }
            }
        }
    }
}
@Composable private fun ReviewOption(label: String, value: String, changed: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
