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
import app.pictureshow.core.livetv.*
import kotlinx.serialization.json.*

private val Weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
private val Numbers = setOf("PrePaddingSeconds", "PostPaddingSeconds", "Priority", "KeepUpTo")
private fun days(value: Set<String>) = when (value) {
    Weekdays.toSet() -> "Every day"
    Weekdays.take(5).toSet() -> "Weekdays"
    Weekdays.takeLast(2).toSet() -> "Weekends"
    else -> Weekdays.filter { it in value }.joinToString().ifEmpty { "No days selected" }
}
private class LiveOption(val key: String, val label: String, val choices: List<Pair<JsonPrimitive, String>>, val other: (JsonPrimitive?) -> String = { "Provider setting" })
private fun flag(key: String, label: String, on: String, off: String, onFirst: Boolean) =
    LiveOption(key, label, listOf(JsonPrimitive(true) to on, JsonPrimitive(false) to off).let { if (onFirst) it else it.reversed() })
private val Padding = listOf(0, 1, 2, 5, 10, 15).map { JsonPrimitive(it * 60) to if (it == 0) "Off" else "$it min" }
private fun paddingWords(value: JsonPrimitive?) = (value?.intOrNull ?: 0).let { if (it % 60 == 0) "${it / 60} min" else "$it seconds" }
private val OnceOptions = listOf(LiveOption("PrePaddingSeconds", "Start early", Padding, ::paddingWords), LiveOption("PostPaddingSeconds", "End late", Padding, ::paddingWords))
private val SeriesOptions = listOf(
    flag("RecordNewOnly", "Record", "New episodes", "All episodes", true), flag("RecordAnyChannel", "Channel", "Any channel", "This channel", false),
    flag("RecordAnyTime", "Time", "Any time", "This time", false), flag("SkipEpisodesInLibrary", "Episodes in library", "Skip", "Record", true),
    LiveOption("KeepUpTo", "Keep", listOf(0, 1, 3, 5, 10).map { JsonPrimitive(it) to if (it == 0) "All" else "Latest $it" }) { "Latest ${it?.content}" },
    LiveOption("KeepUntil", "Delete", listOf(JsonPrimitive("UntilDeleted") to "Never", JsonPrimitive("UntilSpaceNeeded") to "When space is needed")) {
        when (it?.contentOrNull) { "UntilWatched" -> "After watching"; "UntilDate" -> "On the scheduled date"; else -> "Provider setting" }
    })
private val Priority = LiveOption("Priority", "Priority", listOf("Lowest", "Low", "Normal", "High", "Highest").mapIndexed { i, name -> JsonPrimitive(i - 2) to name })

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
        title = { Text(if (review) if (existing) "Review changes" else "Review recording" else if (series) "Record series" else "Record once") },
        text = { Column(Modifier.widthIn(min = 380.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(if (review) 12.dp else 4.dp)) {
            Text(original.name, style = MaterialTheme.typography.titleMedium)
            Text("${original.channelName ?: "Selected channel"} · ${liveRange(original.startDate, original.endDate)}", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (review) Text(when {
                existing && series -> "Updates this series rule. Completed recordings are kept."
                existing -> "Updates this scheduled airing. Completed recordings are kept."
                series -> "Creates a series rule using the options below. The server decides which airings can be recorded."
                else -> "Records this airing once."
            })
            OnceOptions.forEach { option(it) }
            if (series) {
                SeriesOptions.forEach { option(it) }
                if ("Days" in original.fields) {
                    val selected = (values["Days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()
                    if (review) ReviewOption("Days", days(selected), edited("Days"))
                    else {
                        Text("Days", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Weekdays.forEach { day ->
                                FilterChip(day in selected, { val next = if (day in selected) selected - day else selected + day; edits = edits + ("Days" to JsonArray(next.map(::JsonPrimitive))) },
                                    label = { Text(day.take(3)) }, enabled = !busy, modifier = Modifier.controlFocus().semantics { contentDescription = day })
                            }
                        }
                    }
                }
            }
            if ("Priority" in original.fields) {
                if (more || review) option(Priority)
                else TextButton({ more = true }, Modifier.controlFocus().probe("live:editor:more")) { Text("More options") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (!fresh && !busy) {
                Text("Refresh Live TV before saving. Your options remain here for review.")
                TextButton(onRefresh, enabled = !refreshing, modifier = Modifier.controlFocus().probe("live:editor:refresh")) {
                    Text(if (refreshing) "Refreshing…" else "Refresh Live TV")
                }
            }
            Text("Some options depend on your server.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onDismiss, enabled = !busy, modifier = Modifier.controlFocus().probe("live:editor:cancel")) { Text("Cancel") }
            if (review) TextButton({ review = false }, enabled = !busy, modifier = Modifier.controlFocus()) { Text("Edit options") }
        } },
        confirmButton = {
            Button({
                runCatching { editSchedule(original, JsonObject(edits), series) }
                    .onSuccess { draft -> error = null; if (review) onSave(draft) else review = true }
                    .onFailure { error = "Select at least one day." }
            }, enabled = !busy && (!review || fresh && (!existing || changed)), modifier = Modifier.controlFocus().probe(if (review) "live:editor:confirm" else "live:editor:review")) {
                Text(if (busy) "Saving…" else if (!review) if (existing && !changed) "Review schedule" else "Review recording" else if (existing) "Save changes" else "Confirm recording")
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
