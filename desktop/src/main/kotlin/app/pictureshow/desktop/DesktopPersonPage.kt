/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.ui.*
import java.time.LocalDate

/** CAT-17a: who they are, then everything of theirs in the viewer's libraries, in rows by kind, newest first. */
@Composable
internal fun PersonPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val person = state.person ?: return
    val rows = remember(state.items) { filmographyRows(state.items) }
    val list = rememberLazyListState()
    val inset = LocalPageInset.current
    CatalogTabScope(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().catalogPage()) {
            val page = maxWidth
            val photo = (page * .16f).coerceIn(120.dp, 208.dp)
            LazyColumn(Modifier.fillMaxSize().fadeUnderHeader(list).probe("person"), state = list, contentPadding = PaddingValues(top = HEADER_HEIGHT + 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                item(key = "head") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        CatalogArtwork(person, account, false, Modifier.width(photo).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)))
                        Column(Modifier.weight(1f).widthIn(max = 736.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(person.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
                            personFacts(person, LocalDate.now().toString())?.let { Text(it, Modifier.probe("person-facts"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            person.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)?.let { TitleStory(it, person.id) }
                        }
                    }
                }
                items(rows, key = { it.title }) { row ->
                    val wide = row.items.all { it.type == "Episode" }
                    Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                        ShelfHeading(row.title)
                        CatalogLane("person:${row.title}", row.items.first().id) {
                            DesktopLane {
                                items(row.items, key = { it.id }) { item ->
                                    DesktopCard(item, account, wide, { c.open(item) }, Modifier.width(if (wide) WideLook.wideCardWidth else WideLook.posterWidth).catalogLaneItem(item.id).probe("person:${item.id}"),
                                        announcement = listOfNotNull(catalogAnnouncement(item), row.captions[item.id]).joinToString(", "), tag = "person:${item.id}",
                                        subtitle = row.captions[item.id]?.let { listOfNotNull(item.productionYear?.toString(), it).joinToString(" · ") })
                                }
                            }
                        }
                    }
                }
                if (rows.isEmpty() && !state.busy && state.error == null) item(key = "empty") { EmptyPage(app.pictureshow.tvIcon("movies"), "Nothing with ${person.name} yet", "Films and shows with them appear here once they are in your libraries.", Modifier.fillMaxWidth().padding(vertical = 72.dp)) }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp, end = 2.dp))
        }
    }
}
