/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** PLAY-65 on TV: the row's last line, as quiet as text until the remote is on it. */
@Composable
internal fun TvPlayChoiceLine(choice: PlayChoiceState, enabled: Boolean, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    Button(
        onClick = { open = true },
        enabled = enabled,
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .8f),
            focusedContainerColor = MaterialTheme.colorScheme.inverseSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = modifier.testTag("detail:choice").semantics { contentDescription = "Plays ${choice.line}. Change" }
    ) {
        Text("${choice.line}  \u203A", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (open) {
        rememberReadyChoice(choice)?.let { ready ->
            PlayerPanel(PLAY_CHOICE_TITLE, { open = false }, scrollable = false) { TvPlayChoiceSheet(ready) }
        }
    }
}

@Composable
private fun TvPlayChoiceSheet(choice: PlayChoiceState) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        first.requestIfAttached()
    }
    Column(
        Modifier.tvSheetSurface(TV_SHEET_WIDTH).padding(horizontal = 20.dp, vertical = 28.dp).testTag("detail:choice-sheet"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(PLAY_CHOICE_TITLE, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp))
        LazyColumn(state = rememberLazyListState(choice.opensAt), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The remote starts on the chosen row of the list the sheet opens at.
            val focused = if (choice.opensAt > 0) choice.leading else choice.groups.first()
            choice.groups.forEach { group ->
                item(key = group.tag) {
                    Text(
                        group.title,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 12.dp, top = 12.dp).semantics { heading() }
                    )
                }
                items(group.rows, key = { "${group.tag}:${it.first}" }) { (key, label) ->
                    val chosen = key == group.selected
                    val opens = group === focused && (chosen || group.selected == null && key == group.rows.first().first)
                    Button(
                        onClick = { choice.choose(group, key) },
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
                        colors = tvSheetRowColors(),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = (if (opens) Modifier.focusRequester(first) else Modifier).fillMaxWidth().height(TV_SHEET_ROW_HEIGHT)
                            .testTag("detail:choice:${group.tag}:$key").semantics { selected = chosen }
                    ) { TvSheetRowContent(label, selected = chosen, track = group.tag != "version") }
                }
            }
        }
    }
}

/**
 * Sets the line's words on the page's left edge, its focus shape reaching past them, and lifts it into the room the
 * icons keep for a caption's second line.
 */
internal fun Modifier.underDetailActions() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val lift = 14.dp.roundToPx()
    layout(placeable.width, (placeable.height - lift).coerceAtLeast(0)) { placeable.placeRelative(-12.dp.roundToPx(), -lift) }
}
