/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.MediaItem
import app.pictureshow.core.filmographyRows
import app.pictureshow.core.personFacts
import app.pictureshow.core.summaryWithoutLinks
import app.pictureshow.core.tr
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.look.TopAppBar

/** From this width the biography sits beside the headshot; narrower, it runs the page's full width under it. */
private val PERSON_BESIDE = 600.dp

/**
 * CAT-17a on touch: the person as the TV shows them. Headshot with the name and the born/died line, the biography cut
 * short with More, then what the library has of theirs in rows by kind (Movies, Shows, Episodes, More), newest first. The
 * name moves to the bar once the head has scrolled away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchPersonScreen(
    state: PersonState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    val person = state.person
    val titles = state.grid.items
    // The rows are by kind, so the whole filmography is read, a page at a time, rather than on reaching an end.
    LaunchedEffect(titles.size, state.grid.loading, state.grid.error) {
        if (!state.grid.loading && state.grid.error == null && titles.isNotEmpty()) onNearEnd(titles.lastIndex)
    }
    val rows = remember(titles) { filmographyRows(titles) }
    val failure = state.grid.error ?: state.grid.refreshError
    val list = rememberLazyListState()
    // The name sits at the top of the head beside the biography, halfway down the headshot without; past it the bar has it.
    val wide = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { PERSON_BESIDE.roundToPx() }
    val nameHeight = with(LocalDensity.current) { (if (wide) 44.dp else 120.dp).roundToPx() }
    val headGone by remember(nameHeight) {
        derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > nameHeight }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { if (headGone) TouchCatalogHeading(person.name, section = true) },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("touch:back")) { Icon(touchActionIcon("back"), tr("Back")) }
            }
        )
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().testTag("touch:person-page"),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            item(key = "head") { TouchPersonHead(state) }
            if (failure != null) {
                item(key = "failure") { Column(Modifier.padding(horizontal = touchMargin())) { TouchCatalogError(failure, onRetry) } }
            } else if (rows.isEmpty()) {
                item(key = "status") {
                    Column(Modifier.padding(horizontal = touchMargin())) {
                        if (state.grid.loading) {
                            TouchCatalogLoading(tr("Loading titles…"), Arriving.Posters)
                        } else {
                            EmptyPage(
                                tvIcon("person"),
                                tr("Nothing in your library features {person}.", "person" to person.name),
                                tv = false
                            )
                        }
                    }
                }
            }
            // Each row holds one kind of title; its heading is words, which two kinds could share in another language.
            items(rows, key = { "row:${it.items.first().type}" }) { row ->
                TouchCatalogShelf(
                    row.title,
                    row.items,
                    state.grid.account,
                    wide = false,
                    // A guest star's episodes gather under their show, "3 episodes".
                    subtitle = { row.captions[it.id] },
                    onOpen = onOpen
                )
            }
        }
    }
}

@Composable
private fun TouchPersonHead(state: PersonState) {
    val person = state.person
    val biography = person.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)
    // Held here: turning the phone moves the biography beside the photo, and it stays open there.
    val opened = rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = touchMargin())) {
        val beside = maxWidth >= PERSON_BESIDE
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (beside) 28.dp else 20.dp),
                verticalAlignment = if (beside) Alignment.Top else Alignment.CenterVertically
            ) {
                TouchCatalogArtwork(
                    person,
                    state.grid.account,
                    false,
                    Modifier.width(if (beside) 176.dp else 124.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(TouchLook.panelRadius))
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        person.name,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() }.testTag("touch:person:name")
                    )
                    personFacts(person, localToday())?.let { facts ->
                        Text(
                            // Life on one line, the birthplace on its own.
                            facts.replace(" · ", "\n"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("touch:person:facts")
                        )
                    }
                    if (beside && biography != null) TouchDetailSummary(biography, opened = opened)
                }
            }
            if (!beside && biography != null) TouchDetailSummary(biography, opened = opened)
        }
    }
}
