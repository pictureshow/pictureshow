/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr

/** PLAY-65: under Play, what it will open; a tap changes it. */
@Composable
internal fun TouchPlayChoiceLine(choice: PlayChoiceState, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    // The words stand on the page's edge and close to what is above and below; the 48 dp a finger gets reaches past them.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        TextButton(
            onClick = { open = true },
            modifier = modifier.offset(x = (-12).dp).heightIn(min = 36.dp).testTag("touch:detail:choice")
                .semantics(mergeDescendants = true) { contentDescription = playChoiceSpoken(choice) },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                choice.parts.forEachIndexed { index, part ->
                    // The arrow belongs to the last words, on whichever line they are.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            part,
                            Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (index == choice.parts.lastIndex) {
                            Icon(
                                touchActionIcon("chevron-down"),
                                contentDescription = null,
                                modifier = Modifier.padding(start = 4.dp).size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    if (open) rememberReadyChoice(choice)?.let { ready -> TouchPlayChoiceSheet(ready) { open = false } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchPlayChoiceSheet(choice: PlayChoiceState, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("touch:detail:choice-sheet")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    PLAY_CHOICE_TITLE,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
            }
            LazyColumn(state = rememberLazyListState(choice.opensAt)) {
                choice.groups.forEach { group ->
                    item(key = group.tag) {
                        Text(
                            group.title,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() }
                        )
                    }
                    items(group.rows, key = { "${group.tag}:${it.first}" }) { (key, label) ->
                        TouchRadioRow(
                            selected = key == group.selected,
                            modifier = Modifier.testTag("touch:choice:${group.tag}:$key"),
                            onClick = { choice.choose(group, key) }
                        ) { Text(label, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

internal val PLAY_CHOICE_TITLE get() = tr("What to play")

internal fun playChoiceSpoken(choice: PlayChoiceState): String =
    // For translators: read out for the button under Play. {choice} is what Play opens, "4K · English"; pressing it changes that.
    tr("Plays {choice}. Change", "choice" to choice.line)
