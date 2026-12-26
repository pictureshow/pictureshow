/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.look.OutlinedTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchTitleMenu(menu: TitleMenuHost, first: List<TitleMenuRow> = emptyList()) {
    if (!menu.isOpen) return
    val page = menu.page
    ModalBottomSheet(onDismissRequest = menu::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("touch:title-menu"),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BackHandler(enabled = menu.inside, onBack = menu::back)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (menu.inside) {
                    IconButton(menu::back, Modifier.offset(x = (-12).dp).size(48.dp).testTag("touch:title-menu:back")) {
                        Icon(touchActionIcon("back"), tr("Back"))
                    }
                }
                Text(
                    page.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
            }
            page.note?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            page.naming?.let { (label, save) ->
                var name by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    name,
                    { name = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("touch:title-menu:name")
                )
                Button({ save(name) }, Modifier.padding(top = 8.dp).heightIn(min = 48.dp), enabled = name.isNotBlank()) {
                    Text(tr("Create"))
                }
            }
            LazyColumn {
                if (!menu.inside) items(first, key = TitleMenuRow::key) { TouchTitleMenuRow(it.closing(menu)) }
                items(page.rows, key = TitleMenuRow::key) { TouchTitleMenuRow(it) }
                items(page.facts, key = { it.first }) { (name, value) ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
                        Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TouchTitleMenuRow(row: TitleMenuRow) {
    val tag = Modifier.testTag("touch:title-menu:${row.key}")
    if (row.selected != null) {
        TouchRadioRow(row.selected, tag, onClick = row.onClick) {
            Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    Row(
        tag.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = row.onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        row.value?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge) }
        if (row.opens) {
            Icon(touchActionIcon("chevron-right"), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
