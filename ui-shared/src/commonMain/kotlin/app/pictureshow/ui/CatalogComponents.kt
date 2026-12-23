/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cardCaption
import app.pictureshow.core.episodeTitle
import app.pictureshow.core.imageUrl
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isWatched
import app.pictureshow.core.progress
import coil3.compose.AsyncImage

/** Episodes and photos are landscape pictures: a 2:3 poster crop cut most of a landscape photo away (pilot 172). */
fun catalogCardIsPoster(item: MediaItem, wide: Boolean): Boolean = !wide && item.type != "Episode" && item.type != "Photo"

@Composable
fun CatalogCard(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artHeight: Dp? = null,
    reserveLines: Boolean = true,
    announcement: String,
    tag: String = "touch:card:${item.id}",
    caption: (@Composable () -> Unit)? = null,
    artworkProgress: Float? = null,
    showProgress: Boolean = true,
    /** Replaces the default line under the title, e.g. Home's "Show · Library · Next · S1 E2" (HOME-12, HOME-13). */
    subtitle: String? = null,
    /** Art from outside the server (a Seerr title's TMDB poster), loaded without any server credentials. */
    artworkUrl: String? = null,
    artwork: (@Composable (Modifier) -> Unit)? = null,
    /** CAT-40: a long press opens the title's menu. */
    onHold: (() -> Unit)? = null
) {
    val body: @Composable ColumnScope.() -> Unit = {
        val poster = catalogCardIsPoster(item, wide)
        val artModifier = if (artHeight != null && (poster || wide)) {
            Modifier.fillMaxWidth().height(artHeight)
        } else {
            Modifier.fillMaxWidth().aspectRatio(if (poster) 2f / 3f else 16f / 9f)
        }
        if (artwork == null) {
            CatalogArtwork(item, account, wide, artModifier, artworkUrl = artworkUrl)
        } else {
            artwork(artModifier)
        }
        // Always 4 dp tall, so progress on one card doesn't step it out of its row.
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (showProgress) CatalogResumeBar(item, artworkProgress)
        }
        if (caption != null) {
            caption()
        } else {
            val bodyHeight =
                with(LocalDensity.current) {
                    MaterialTheme.typography.titleSmall.lineHeight.toDp() * 2 + MaterialTheme.typography.bodySmall.lineHeight.toDp()
                } + 4.dp
            Column(
                Modifier.padding(12.dp).heightIn(min = if (reserveLines) bodyHeight else 0.dp).clearAndSetSemantics {
                },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Reserve the whole body height, leaving spare space below metadata.
                // A short title stays next to its subtitle while row heights match.
                Text(
                    episodeTitle(item),
                    style = MaterialTheme.typography.titleSmall,
                    minLines = 1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val line = subtitle ?: if (item.type == "Episode") {
                    cardCaption(item).orEmpty()
                } else {
                    listOfNotNull(item.productionYear?.toString(), if (item.isWatched) "Watched" else null).joinToString(" · ")
                }
                if (reserveLines || line.isNotBlank()) {
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
    val shape = modifier.heightIn(min = 48.dp).testTag(tag)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    if (onHold == null) {
        Card(onClick, shape.semantics(mergeDescendants = true) { contentDescription = announcement }, colors = colors, content = body)
        return
    }
    Card(
        shape.clip(CardDefaults.shape).combinedClickable(
            role = Role.Button,
            onLongClickLabel = "More",
            onLongClick = onHold,
            onClick = onClick
        ).semantics(mergeDescendants = true) { contentDescription = announcement },
        colors = colors,
        content = body
    )
}

@Composable
fun CatalogArtwork(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    artworkUrl: String? = null
) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        // Outside art never falls back to the server: an empty override means none (a Seerr title without a poster).
        val url = if (artworkUrl != null) artworkUrl.takeIf(String::isNotBlank) else imageUrl(account.server, item, 720, wide = wide)
        var failed by remember(url) { mutableStateOf(false) }
        val ready = rememberPictureInMemory(url)
        if (ready != null) {
            Image(ready, contentDescription = null, contentScale = contentScale, modifier = Modifier.fillMaxSize())
        } else if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { failed = false },
                onError = { failed = true }
            )
        }
        if (url == null || failed) {
            val type = catalogPlaceholderType(item)
            if (type != null) {
                // A library or folder without art shows what it holds, not an initial (CAT-20).
                Icon(
                    catalogTypeGlyph(type),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp).testTag("catalog:type-icon:$type").clearAndSetSemantics {}
                )
            } else {
                Text(
                    item.name.take(1).uppercase(),
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clearAndSetSemantics {
                    }
                )
            }
        }
    }
}

/**
 * The resume bar a card shows under its art: the viewer's progress, hidden once watched unless the caller
 * supplies its own fraction. Decorative; the card's announcement carries the state (CAT-02).
 */
@Composable
fun CatalogResumeBar(item: MediaItem, artworkProgress: Float? = null, modifier: Modifier = Modifier) {
    val fraction = (artworkProgress ?: progress(item)).coerceIn(0f, 1f)
    if (fraction > 0 && (artworkProgress != null || !item.isWatched) && !item.isEmptyContainer) {
        LinearProgressIndicator(progress = {
            fraction
        }, modifier = modifier.fillMaxWidth().testTag("catalog:resume").clearAndSetSemantics {})
    }
}

/** A watched mark for art, shown only for a really watched item (an empty container's vacuous flag never counts). */
@Composable
fun CatalogWatchedBadge(item: MediaItem, modifier: Modifier = Modifier) {
    if (!item.isWatched || item.isEmptyContainer) return
    Row(
        modifier.background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp).testTag("catalog:watched").clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            CatalogGlyphs.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.size(14.dp)
        )
        Text("Watched", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.inverseOnSurface)
    }
}

@Composable
fun CatalogHeading(title: String, modifier: Modifier = Modifier, section: Boolean = false) {
    Text(
        title,
        modifier.semantics {
            heading()
        },
        style = if (section) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium
    )
}
