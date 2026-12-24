/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ChapterArtSource
import app.pictureshow.core.ChapterCard
import app.pictureshow.core.MediaItem
import app.pictureshow.core.chapterArtSource
import app.pictureshow.core.chapterImageUrl
import app.pictureshow.core.imageUrl
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.TouchLook
import coil3.compose.AsyncImage

/** The TV's chapters row on a phone (CAT-33): a tap plays from there. */
@Composable
internal fun TouchChapterShelf(
    title: MediaItem,
    chapters: List<ChapterCard>,
    account: Account,
    frame: (suspend (MediaItem, Long) -> ImageBitmap?)?,
    onPlay: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TouchCatalogHeading("Chapters", Modifier.padding(horizontal = TouchLook.margin), section = true)
        LazyRow(
            contentPadding = PaddingValues(horizontal = TouchLook.margin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.testTag("touch:detail:chapters")
        ) {
            items(chapters, key = ChapterCard::index) { chapter ->
                Column(
                    Modifier.width(180.dp).clip(MaterialTheme.shapes.medium)
                        .clickable(onClickLabel = "Play from here", role = Role.Button) { onPlay(chapter.startTicks / 10_000) }
                        .semantics(mergeDescendants = true) {}.testTag("touch:detail:chapter:${chapter.index}"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TouchChapterArt(title, chapter, account, frame)
                    Text(
                        chapter.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

/** The server's still, else a frame of the film, else the title's own backdrop; the time is always on it. */
@Composable
private fun TouchChapterArt(title: MediaItem, chapter: ChapterCard, account: Account, frame: (suspend (MediaItem, Long) -> ImageBitmap?)?) {
    val art = chapterArtSource(title, chapter.index)
    val still by produceState<ImageBitmap?>(null, title.id, chapter.index) {
        if (art == ChapterArtSource.Trickplay) value = frame?.invoke(title, chapter.startTicks / 10_000)
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        val picture = still
        if (picture != null) {
            Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            AsyncImage(
                model = if (art == ChapterArtSource.ChapterImage) {
                    chapterImageUrl(account.server, title.id, chapter.index, title.chapters[chapter.index].imageTag.orEmpty())
                } else {
                    imageUrl(account.server, title, width = 480, wide = true)
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Text(
            chapter.start,
            color = DarkLook.text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                .background(PlayerLook.shade.copy(alpha = .7f), MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
