/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
import app.pictureshow.core.tr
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
    onHold: (() -> Unit)? = null,
    /** SET-28: the viewer can turn the watched ticks off. */
    ticks: Boolean = true
) {
    val press = if (onHold == null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.combinedClickable(role = Role.Button, onLongClickLabel = tr("More"), onLongClick = onHold, onClick = onClick)
    }
    // No box: the picture, then its words on the page, all starting on the picture's left edge.
    Column(
        modifier.heightIn(min = TouchLook.minimumTargetHeight).testTag(tag).clip(MaterialTheme.shapes.medium).then(press)
            .semantics(mergeDescendants = true) { contentDescription = announcement }
    ) {
        val poster = catalogCardIsPoster(item, wide)
        val artModifier = if (artHeight != null && (poster || wide)) {
            Modifier.fillMaxWidth().height(artHeight)
        } else {
            Modifier.fillMaxWidth().aspectRatio(if (poster) 2f / 3f else 16f / 9f)
        }
        Box(artModifier.clip(MaterialTheme.shapes.medium)) {
            if (artwork == null) {
                CatalogArtwork(item, account, wide, Modifier.fillMaxSize(), artworkUrl = artworkUrl)
            } else {
                artwork(Modifier.fillMaxSize())
            }
            if (ticks) CatalogWatchedBadge(item, Modifier.align(Alignment.TopEnd))
            if (showProgress) CatalogResumeBar(item, artworkProgress, Modifier.align(Alignment.BottomStart))
        }
        if (caption != null) {
            caption()
        } else {
            Column(
                Modifier.padding(top = TouchLook.captionGap).clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    episodeTitle(item),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // Not shown: the server's names for them.
                val captioned = item.type in listOf("Episode", "Movie")
                val line = subtitle ?: if (captioned) cardCaption(item).orEmpty() else item.productionYear?.toString().orEmpty()
                // Held even when empty, so the cards of a row are one height.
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
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {
                    }
                )
            }
        }
    }
}

/**
 * How far the viewer is, inside the foot of the picture over a shade that shows it on any art; hidden once watched unless
 * the caller supplies its own fraction. Decorative; the card's announcement carries the state (CAT-02).
 */
@Composable
fun CatalogResumeBar(item: MediaItem, artworkProgress: Float? = null, modifier: Modifier = Modifier) {
    val fraction = (artworkProgress ?: progress(item)).coerceIn(0f, 1f)
    if (fraction > 0 && (artworkProgress != null || !item.isWatched) && !item.isEmptyContainer) {
        Box(
            modifier.fillMaxWidth().height(TouchLook.progressShadeHeight)
                .background(Brush.verticalGradient(listOf(Color.Transparent, DarkLook.page.copy(alpha = .8f))))
                .testTag("catalog:resume").clearAndSetSemantics {},
            contentAlignment = Alignment.BottomStart
        ) {
            // On a picture in both themes, so the dark theme's colours.
            Box(
                Modifier.padding(TouchLook.progressInset).fillMaxWidth().height(TouchLook.progressHeight)
                    .background(DarkLook.track, CircleShape)
            ) { Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(DarkLook.amber, CircleShape)) }
        }
    }
}

/** Seen: an amber disc with a tick, ringed in page colour. Only for a really watched title (an empty container's flag never counts). */
@Composable
fun CatalogWatchedBadge(item: MediaItem, modifier: Modifier = Modifier) {
    if (!item.isWatched || item.isEmptyContainer) return
    Box(
        modifier.padding(TouchLook.badgeInset - TouchLook.badgeRing).size(TouchLook.badge + TouchLook.badgeRing * 2)
            .background(DarkLook.badge, CircleShape).padding(TouchLook.badgeRing).background(DarkLook.amber, CircleShape)
            .testTag("catalog:watched").clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        Icon(CatalogGlyphs.Check, contentDescription = null, tint = DarkLook.onAmber, modifier = Modifier.size(TouchLook.badgeTick))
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
