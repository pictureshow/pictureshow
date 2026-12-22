/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** The phone's More menu as a TV side sheet: the same pages, one step of Back at a time. */
@Composable
internal fun TvTitleMenu(menu: TitleMenuState) {
    if (!menu.isOpen) return
    PlayerPanel("More", menu::close, scrollable = false) {
        BackHandler(enabled = menu.inside, onBack = menu::back)
        val page = menu.page
        // A page of its own, so its first row takes the remote each time.
        key(page.title) {
            Column(
                Modifier.tvSheetSurface(TV_SHEET_WIDTH).padding(horizontal = 20.dp, vertical = 28.dp).testTag("detail:menu"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    page.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)
                )
                page.note?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f),
                        modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                TvTitleMenuBody(page)
            }
        }
    }
}

@Composable
private fun TvTitleMenuBody(page: TitleMenuPage) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        first.requestIfAttached()
    }
    page.naming?.let { (label, save) ->
        var name by rememberSaveable { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 12.dp).focusRequester(first)) { TvTextEntry(name, label, { name = it }, "detail:menu:name") }
        TvSheetLinkRow("Create", { save(name) }, Modifier.testTag("detail:menu:create"), enabled = name.isNotBlank(), chevron = false)
    }
    if (page.facts.isNotEmpty()) {
        Column(
            Modifier.focusRequester(first).verticalScroll(rememberScrollState()).focusable().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            page.facts.forEach { (name, value) ->
                Column {
                    Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    val start = page.rows.indexOfFirst { it.selected == true }.coerceAtLeast(0)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(page.rows, key = { _, row -> row.key }) { index, row ->
            val modifier = (if (index == start) Modifier.focusRequester(first) else Modifier).testTag("detail:menu:${row.key}")
            if (row.selected == null) {
                TvSheetLinkRow(row.label, row.onClick, modifier, value = row.value, chevron = row.opens)
            } else {
                Button(
                    onClick = row.onClick,
                    scale = ButtonDefaults.scale(focusedScale = 1f),
                    shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = tvSheetRowColors(),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = modifier.fillMaxWidth().height(TV_SHEET_ROW_HEIGHT).semantics { selected = row.selected }
                ) { TvSheetRowContent(row.label, selected = row.selected) }
            }
        }
    }
}
