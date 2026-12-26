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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.tv.Rest
import app.pictureshow.tv.RowShape
import app.pictureshow.ui.TvLook

/** The phone's More menu as a TV side sheet: the same pages, one step of Back at a time. */
@Composable
internal fun TvTitleMenu(menu: TitleMenuHost, first: List<TitleMenuRow> = emptyList()) {
    if (!menu.isOpen) return
    // For translators: a menu with what else can be done with this title.
    PlayerPanel(tr("More"), menu::close, scrollable = false, overPage = true) {
        BackHandler(enabled = menu.inside, onBack = menu::back)
        val page = menu.page
        // The row that led to a page inside: Back from it returns there.
        var led by rememberSaveable { mutableStateOf<String?>(null) }
        // A page of its own, so its first row takes the remote each time.
        key(page.key) {
            Column(
                Modifier.tvSheetSurface(
                    TV_SHEET_WIDTH
                ).padding(horizontal = TV_SHEET_EDGE, vertical = TvLook.marginTop).testTag("detail:menu"),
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
                TvTitleMenuBody(
                    page,
                    if (menu.inside) emptyList() else first.map { row -> row.closing(menu) },
                    led.takeUnless { menu.inside }
                ) { key -> if (!menu.inside) led = key }
            }
        }
    }
}

@Composable
private fun TvTitleMenuBody(page: TitleMenuPage, before: List<TitleMenuRow>, from: String?, onLeave: (String) -> Unit) {
    val rows = before + page.rows
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        first.requestIfAttached()
    }
    page.naming?.let { (label, save) ->
        var name by rememberSaveable { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 12.dp).focusRequester(first)) { TvTextEntry(name, label, { name = it }, "detail:menu:name") }
        // For translators: a button: make the new playlist or collection.
        TvSheetLinkRow(tr("Create"), { save(name) }, Modifier.testTag("detail:menu:create"), enabled = name.isNotBlank(), chevron = false)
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
    val start = remember { rows.indexOfFirst { if (from != null) it.key == from else it.selected == true }.coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (start - 3).coerceAtLeast(0))
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            val modifier = (if (index == start) Modifier.focusRequester(first) else Modifier).testTag("detail:menu:${row.key}")
            if (row.selected == null) {
                val press = {
                    if (row.opens) onLeave(row.key)
                    row.onClick()
                }
                TvSheetLinkRow(row.label, press, modifier, value = row.value, chevron = row.opens)
            } else {
                Button(
                    onClick = row.onClick,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = modifier.fillMaxWidth().heightIn(min = TV_SHEET_ROW_HEIGHT).semantics { selected = row.selected },
                    rest = Rest.Clear,
                    shape = RowShape
                ) { TvSheetRowContent(row.label, selected = row.selected) }
            }
        }
    }
}

/** The page's own actions leave the menu as they open. */
internal fun TitleMenuRow.closing(menu: TitleMenuHost) = TitleMenuRow(key, label, value, selected, opens) {
    menu.close()
    onClick()
}
