/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.FilmographyRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.filmographyRows
import app.pictureshow.core.personFacts
import app.pictureshow.core.summaryWithoutLinks
import app.pictureshow.tv.Button
import app.pictureshow.tv.toScreenEdges
import app.pictureshow.ui.TvLook

/**
 * CAT-17a: a person's page on TV. A large headshot beside the name, born/died and birthplace, and the biography clamped to a
 * few lines; then what the library has of theirs in rows by kind (Movies, Shows, Episodes, More), newest first. Back leaves
 * by the remote's own key; there is no Back button on the screen, as on every other TV page.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun PersonScreen(state: PersonState, onOpen: (MediaItem) -> Unit, onNearEnd: (Int) -> Unit, onRetry: () -> Unit) {
    val items = state.grid.items
    // The rows are by kind, so the whole filmography is read, a page at a time, rather than on reaching an end.
    LaunchedEffect(items.size, state.grid.loading, state.grid.error) {
        if (!state.grid.loading && state.grid.error == null && items.isNotEmpty()) onNearEnd(items.lastIndex)
    }
    val rows = remember(items) { filmographyRows(items) }
    val requests = remember { mutableMapOf<String, FocusRequester>() }
    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    val retry = remember { FocusRequester() }
    val failure = state.grid.error ?: state.grid.refreshError
    // Arrival lands on the first title (or the one left from, coming back); a failure with nothing shown lands on Retry.
    LaunchedEffect(rows.isNotEmpty(), failure != null) {
        if (rows.isEmpty() && failure != null) {
            withFrameNanos { }
            retry.requestFocus()
        } else if (rows.isNotEmpty()) {
            val target = focusedId?.takeIf { id -> rows.any { row -> row.items.any { it.id == id } } }
                ?: rows.first().items.first().id
            repeat(8) {
                withFrameNanos { }
                if (requests[target]?.requestFocus() == true) return@LaunchedEffect
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberHeadKeepingSpec()) {
        PersonList(state, rows, failure, retry, requests, onOpen, onRetry) { focusedId = it }
    }
}

/**
 * A card already whole on screen moves nothing, and one that isn't moves just enough, so the head stays above the first
 * row, and keeps [below] clear under it; tv's default pivot would push the name and facts off the top to put the focused row at a third of the screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberHeadKeepingSpec(below: Dp = 0.dp): BringIntoViewSpec {
    val room = with(LocalDensity.current) { below.toPx() }
    val platformSpec = LocalBringIntoViewSpec.current
    return remember(platformSpec, room) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                size > containerSize -> platformSpec.calculateScrollDistance(offset, size, containerSize)
                offset < 0f -> offset
                offset + size + room > containerSize -> minOf(offset, offset + size + room - containerSize)
                else -> 0f
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PersonList(
    state: PersonState,
    rows: List<FilmographyRow>,
    failure: String?,
    retry: FocusRequester,
    requests: MutableMap<String, FocusRequester>,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onFocused: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(CatalogBackground).testTag("person"),
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item(key = "head") { PersonHead(state) }
        if (failure != null) {
            item(key = "failure") {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(failure, color = CatalogMuted, modifier = Modifier.testTag("person:error"))
                    Button(onClick = onRetry, modifier = Modifier.focusRequester(retry).testTag("person:retry")) { Text("Retry") }
                }
            }
        }
        if (rows.isEmpty() && failure == null) {
            item(key = "status") {
                Text(
                    if (state.grid.loading) "Loading…" else "Nothing in your library features ${state.person.name}.",
                    color = CatalogMuted,
                    modifier = Modifier.testTag("person:empty")
                )
            }
        }
        rows.forEach { row ->
            val title = row.title
            val titles = row.items
            item(key = "row:$title") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() }.testTag("person:row:$title")
                    )
                    LazyRow(
                        modifier = Modifier.toScreenEdges().fillMaxWidth().focusRestorer(),
                        horizontalArrangement = Arrangement.spacedBy(TvLook.cardGap),
                        contentPadding = PaddingValues(start = TvLook.margin, end = TvLook.margin, top = 4.dp, bottom = 12.dp)
                    ) {
                        itemsIndexed(titles, key = { _, it -> it.id }) { index, title ->
                            val requester = remember(title.id) { FocusRequester() }
                            DisposableEffect(title.id) {
                                requests[title.id] = requester
                                onDispose { if (requests[title.id] === requester) requests.remove(title.id) }
                            }
                            CatalogCard(
                                title,
                                state.grid.account,
                                wide = false,
                                onClick = { onOpen(title) },
                                width = 120.dp,
                                // CAT-17a: a guest star's episodes gather under their show, "3 episodes".
                                subtitle = row.captions[title.id],
                                modifier = Modifier.focusRequester(requester).testTag("person:${title.id}")
                                    .staysInRow(index == 0, index == titles.lastIndex)
                                    .onFocusChanged { if (it.isFocused) onFocused(title.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHead(state: PersonState) {
    val person = state.person
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(PersonHeadshotWidth).height(PersonHeadshotWidth * 1.5f).clip(RoundedCornerShape(TvLook.panelRadius))) {
            CatalogArtwork(person, state.grid.account, false, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
        }
        Column(Modifier.fillMaxWidth(.7f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                person.name,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.semantics { heading() }.testTag("person:name")
            )
            personFacts(person, localToday())?.let { facts ->
                // The birthplace wraps as one piece ("Mexico City, Mexico" on the next line), never split after a comma.
                val unbroken = facts.substringBeforeLast(" · ", "").let { life ->
                    if (life.isEmpty()) facts else life + " · " + facts.substringAfterLast(" · ").replace(' ', '\u00A0')
                }
                Text(
                    unbroken,
                    color = DetailCreditText,
                    modifier = Modifier.testTag("person:facts").semantics { contentDescription = facts }
                )
            }
            person.overview?.let(::summaryWithoutLinks)?.let {
                TvLongText(it, person.name, maxLines = 4, color = CatalogMuted, modifier = Modifier.testTag("person:bio"))
            }
        }
    }
}

private val PersonHeadshotWidth = 128.dp
