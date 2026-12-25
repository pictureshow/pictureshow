/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.SearchType
import app.pictureshow.core.narrowedSearch
import app.pictureshow.core.normalizeSearch
import app.pictureshow.core.searchTypes
import app.pictureshow.core.tr
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.look.OutlinedTextField

@Composable
internal fun TouchSearchScreen(
    state: SearchState,
    account: Account,
    onQuery: (String) -> Unit,
    onSubmit: () -> Unit,
    onRecent: (String) -> Unit,
    onClear: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    /** Rows after the library's own, such as Seerr's "Not in your library", with art from outside the server. */
    extraRows: List<HomeRow> = emptyList(),
    artwork: (MediaItem) -> String? = { null }
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val shortInput = isShortTouchWindow() && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun finishInput() {
        keyboard?.hide()
        focus.clearFocus()
    }
    var type by rememberSaveable { mutableStateOf(SearchType.All) }
    val types = remember(state.rows) { searchTypes(state.rows) }
    val narrowed = type.takeIf { it in types } ?: SearchType.All
    val voice = rememberVoiceSearchController(tr("Search movies, shows, episodes and people"))
    var voiceMissing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding().testTag("touch:search")) {
        Column(
            Modifier.padding(horizontal = touchMargin(), vertical = if (shortInput) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // A recent search sets the text from outside the keyboard. The caret goes after it, as on TV.
            val spokenField = tr("Search your library")
            var field by remember { mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length))) }
            var seenQuery by remember { mutableStateOf(state.query) }
            if (state.query != seenQuery) {
                seenQuery = state.query
                if (state.query != field.text) field = TextFieldValue(state.query, TextRange(state.query.length))
            }
            OutlinedTextField(
                value = field,
                onValueChange = {
                    val changed = it.text != field.text
                    field = it
                    if (changed) onQuery(it.text)
                },
                placeholder = { Text(tr("Films, shows, people, music"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(tvIcon("search"), contentDescription = null, Modifier.size(24.dp)) },
                filled = true,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    onSubmit()
                    finishInput()
                }),
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        TextButton(onClick = { onQuery("") }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Clear")) }
                    } else if (voice.available) {
                        IconButton(
                            onClick = {
                                voiceMissing = false
                                voice.start(
                                    onResult = { spoken ->
                                        // As if picked from the recent ones: searched at once, with the keyboard away.
                                        onRecent(spoken)
                                        finishInput()
                                    },
                                    onUnavailable = { voiceMissing = true }
                                )
                            },
                            modifier = Modifier.testTag("touch:search:voice")
                        ) { Icon(tvIcon("mic"), tr("Search by voice"), Modifier.size(24.dp)) }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("touch:search:query").semantics { contentDescription = spokenField }
            )
            if (voiceMissing) {
                Text(tr("Voice search isn't available on this device."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (types.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = touchMargin()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = if (shortInput) 4.dp else 12.dp).testTag("touch:search:types")
            ) {
                items(types, key = SearchType::name) { entry ->
                    FilterChip(
                        selected = entry == narrowed,
                        onClick = {
                            type = entry
                            finishInput()
                        },
                        label = { Text(entry.label) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("touch:search:type:${entry.name}")
                    )
                }
            }
        }
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            item(key = "status") {
                Column(Modifier.padding(horizontal = touchMargin()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.loading) TouchCatalogLoading(tr("Searching…"), Arriving.Posters.takeIf { state.rows.isEmpty() })
                    val failure = when {
                        state.allFailed -> tr("Could not search the server. Check your connection and try again.")
                        state.someFailed -> tr("Some results could not be loaded.")
                        else -> state.refreshError
                    }
                    TouchCatalogError(failure, onRetry)
                    state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val term = normalizeSearch(state.query)
                    if (!state.loading && !state.allFailed && state.completed && state.rows.isEmpty()) {
                        EmptyPage(tvIcon("search"), tr("No results for “{term}”", "term" to term), tv = false, more = SEARCH_NOTHING_HINT)
                    }
                    state.showingFor?.let { Text(searchCorrectionLine(term, it)) }
                    if (term.length < 2) {
                        // The empty box already says what it is for.
                        if (term.isNotEmpty()) Text(tr("Enter at least 2 characters."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.recent.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TouchCatalogHeading(tr("Recent searches"), Modifier.weight(1f), section = true)
                                TextButton(
                                    onClick = onClear,
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = tr("Clear recent searches") }
                                ) { Text(tr("Clear")) }
                            }
                            // The latest few as plain rows; the pictures under them still begin on the first screen.
                            Column {
                                state.recent.take(TOUCH_RECENT_SEARCHES).forEach { recent ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                                            .clickable(role = Role.Button) {
                                                onRecent(recent)
                                                finishInput()
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        Icon(
                                            tvIcon("history"),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(recent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val emptyQuery = normalizeSearch(state.query).isEmpty() && state.rows.isEmpty()
            if (emptyQuery) {
                items(state.suggestions, key = HomeRow::key) { row ->
                    TouchCatalogShelf(
                        row.title,
                        row.items,
                        account,
                        row.wide,
                        subtitle = { homeRowSubtitle(row, it) }
                    ) {
                        finishInput()
                        onOpen(it)
                    }
                }
            }
            items(narrowedSearch(state.rows, narrowed), key = HomeRow::key) { row ->
                // CAT-14a (phone review P-9): results that would show identical cards name their library, spoken too.
                TouchCatalogShelf(
                    row.title,
                    row.items,
                    account,
                    row.wide,
                    subtitle = { homeRowSubtitle(row, it) },
                    announceSubtitle = row.libraryNames.isNotEmpty()
                ) {
                    finishInput()
                    onOpen(it)
                }
            }
            items(extraRows.takeIf { narrowed == SearchType.All }.orEmpty(), key = HomeRow::key) { row ->
                SeerrTouchShelf(row.title, row.items, account, artwork, { row.captions[it.id] }) {
                    finishInput()
                    onOpen(it)
                }
            }
        }
    }
}

private const val TOUCH_RECENT_SEARCHES = 4
