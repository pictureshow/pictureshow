/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.get
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.ChapterCard
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.chapterFallbackBackdrop
import app.pictureshow.core.chooseTrickplay
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.trickplayTile
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Credits over the backdrop: near-white with a soft shadow, so they hold over bright art (rc44 judgement, view 09). */
internal val DetailCreditText = Color(0xFFE4E8F2)
internal val DetailTextShadow = Shadow(Color(0xCC000000), Offset(0f, 1f), 6f)

/** A chapter's card id on the Chapters row (CAT-33). */
internal fun ChapterCard.chapterItemId() = "chapter:$index"

/** A chapter as a wide card; its still comes from [chapterArtworkUrl]. */
internal fun ChapterCard.chapterItem(title: MediaItem): MediaItem =
    MediaItem(id = chapterItemId(), name = name, type = "Chapter", parentId = title.id)

/** The still for a chapter card, or "" (its named tint) when the server has none. */
internal fun chapterArtworkUrl(account: Account, title: MediaItem, chapter: ChapterCard): String {
    val tag = title.chapters.getOrNull(chapter.index)?.imageTag?.takeIf(String::isNotBlank) ?: return ""
    return "${account.server.url.trimEnd('/')}/Items/${title.id}/Images/Chapter/${chapter.index}?tag=$tag&maxWidth=480&quality=85"
}

/**
 * CAT-06b: the Season page's tabs, one per season of the series, the shown one marked: the shared [TvTabBar] that Library,
 * Music and Live TV use (system fix 3), on a dark band so the names hold over a bright backdrop. OK switches the page to
 * that season in place (focus alone doesn't: each switch reads a season); Back still leaves the page.
 */
@Composable
internal fun DetailSeasonTabs(
    seasons: List<MediaItem>,
    selectedId: String?,
    onSelect: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: (Boolean) -> Unit = {}
) {
    val entry = seasons.firstOrNull { it.id == selectedId } ?: seasons.firstOrNull()
    val tabs = remember(seasons) { seasons.map { TvTabItem(it.id, it.name, "detail:season-tab:${it.id}") } }
    val focus = remember(tabs, entry?.id, focusRequester) {
        tabs.associate { tab -> tab.value to (focusRequester?.takeIf { tab.value == entry?.id } ?: FocusRequester()) }
    }
    Box(modifier.onFocusChanged { onFocused(it.hasFocus) }, contentAlignment = Alignment.CenterStart) {
        // The chosen season names the page, so a reader finds it by heading as on any Detail page.
        entry?.let { chosen ->
            Box(
                Modifier.matchParentSize().semantics {
                    heading()
                    contentDescription = chosen.name
                }
            )
        }
        TvTabBar(
            modifier = Modifier.background(SeasonTabsScrim, RoundedCornerShape(50)),
            tabs = tabs,
            selected = entry?.id.orEmpty(),
            onSelect = { id -> seasons.firstOrNull { it.id == id }?.let(onSelect) },
            focus = focus,
            selectOnFocus = false,
            rowTag = "detail:season-tabs",
            inactiveContentColor = DetailCreditText,
            verticalPadding = 2.dp,
            // The capsule wraps the tabs up to the room it has; past that the end fades instead of cutting "Seas".
            horizontalPadding = 16.dp,
            fadeEdges = true
        )
    }
}

private val SeasonTabsScrim = Color(0x99101420)

/**
 * CAT-06b: a Season page's top line when the series has other seasons: the series' logo (its name until the logo loads, or
 * when it has none), then the season tabs. One line instead of a hero over a tab row, so the strip fits on the first screen.
 */
@Composable
internal fun DetailSeasonHero(
    season: MediaItem,
    logoUrl: String?,
    seasons: List<MediaItem>,
    selectedId: String?,
    onSelect: (MediaItem) -> Unit,
    focusRequester: FocusRequester,
    onFocused: (Boolean) -> Unit
) {
    var logoShown by remember(logoUrl) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(SeasonHeroHeight).testTag("detail:hero"),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.widthIn(max = 220.dp), contentAlignment = Alignment.CenterStart) {
            if (logoUrl != null) {
                AsyncImage(
                    model = heroImageRequest(logoUrl),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    onSuccess = { logoShown = true },
                    onError = { logoShown = false },
                    modifier = Modifier.height(SeasonHeroHeight - 4.dp).clearAndSetSemantics {}
                )
            }
            if (!logoShown) {
                Text(
                    season.seriesName.orEmpty(),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        DetailSeasonTabs(seasons, selectedId, onSelect, Modifier.weight(1f), focusRequester, onFocused)
    }
}

/** CAT-05c: a person on Detail: a round headshot (initials while it loads or when there is none), name, then role. */
@Composable
internal fun DetailPersonCard(person: MediaItem, account: Account, role: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = CardTitle,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White
        ),
        scale = CardDefaults.scale(focusedScale = CARD_FOCUS_SCALE),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None),
        modifier = modifier.onFocusChanged { focused = it.isFocused }.width(PersonCardWidth).semantics {
            this.role = Role.Button
            contentDescription = listOfNotNull(person.name, role).joinToString(", ")
        }
    ) {
        Column(
            Modifier.fillMaxWidth().clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape)
                    .background(Color(0xFF242A3A))
                    .then(if (focused) Modifier.border(CardRingWidth, Color.White, CircleShape) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    initials(person.name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White.copy(alpha = .8f)
                )
                CatalogArtwork(
                    person,
                    account,
                    wide = false,
                    modifier = Modifier.matchParentSize(),
                    alignment = Alignment.TopCenter,
                    showPlaceholder = false,
                    placeholderName = false
                )
            }
            Text(
                person.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp)
            )
            if (!role.isNullOrBlank()) {
                Text(
                    role,
                    style = MaterialTheme.typography.labelMedium,
                    color = DetailCreditText.copy(alpha = .78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/** A play mark on a trailer card, so a trailer with no picture of its own still reads as something to play. */
@Composable
internal fun BoxScope.TrailerPlayMark() {
    Box(
        Modifier.align(Alignment.Center).size(44.dp).background(Color(0xB3101420), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(tvIcon("play"), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** A credit's kind as words, for a person with no role: "GuestStar" reads "Guest star". */
internal fun personKindLabel(type: String): String = app.pictureshow.core.personKindWords(type)

internal fun initials(name: String): String {
    val words = name.split(' ').filter(String::isNotBlank).take(2)
    return words.joinToString("") { it.take(1).uppercase() }
}

private val PersonCardWidth = 120.dp
private val SeasonHeroHeight = 44.dp

/** The Season page's episode cards: narrower than a shelf's, so the whole strip sits under the header (CAT-06b). */
internal val SeasonStripCardWidth = 192.dp

/**
 * CAT-33: a chapter the server has no still of shows the title's own trickplay frame a moment into the chapter (its very
 * first frame is often the fade from black), fading in over its quiet tile once it has loaded.
 */
@Composable
internal fun BoxScope.ChapterFrame(title: MediaItem, chapter: ChapterCard, frame: suspend (MediaItem, Long) -> ImageBitmap?) {
    val image by produceState<ImageBitmap?>(null, title.id, chapter.startTicks) {
        // A chapter that opens on black (a fade in) gets a frame further in, while it is still this chapter's; with none
        // but black frames it keeps its quiet tile.
        val startMs = chapter.startTicks / 10_000
        val endMs = title.chapters.getOrNull(chapter.index + 1)?.startMs ?: Long.MAX_VALUE
        value = CHAPTER_FRAME_LEADS_MS.map { startMs + it }.filter { it < endMs }.firstNotNullOfOrNull { position ->
            frame(title, position)?.takeUnless { withContext(Dispatchers.Default) { isNearlyBlack(it.asAndroidBitmap()) } }
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (image != null) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "chapter-frame"
    )
    image?.let {
        Image(
            it,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            modifier = Modifier.matchParentSize().testTag("chapter:frame")
        )
    }
}

/**
 * CAT-33: quiet fallback tile for a chapter with no server still and no trickplay (and underneath while art loads).
 * Made from the title's own backdrop, faint on a solid surface inside a hairline edge, so it never melts into the same
 * backdrop behind the page. The caption under the card gives the chapter's time; the tile doesn't repeat it.
 */
@Composable
internal fun BoxScope.ChapterFallbackTile(account: Account, title: MediaItem) {
    val backdropUrl = remember(
        account.server.url,
        title.id,
        title.backdropImageTags,
        title.parentBackdropItemId,
        title.parentBackdropImageTags
    ) {
        chapterFallbackBackdrop(title)?.let { ref -> imageRefUrl(account.server, ref, 480, quality = 80) }
    }
    Box(
        Modifier
            .matchParentSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF1D2333), Color(0xFF121622))))
            .border(1.dp, Color(0x1FFFFFFF), CardArtShape)
            .testTag("chapter:quiet-tile")
    ) {
        if (backdropUrl != null) {
            AsyncImage(
                model = backdropUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.28f,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * CAT-33: when no chapter of a title has a picture (no still, no trickplay), the Chapters row is one compact line of
 * time pills: four identical backdrop tiles would tell the viewer nothing. A chapter's own name rides with its time.
 */
@Composable
internal fun ChapterTimePill(chapter: ChapterCard, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val named = chapter.name.trim().takeUnless { it.isEmpty() || GenericChapterName.matches(it) }
    DetailPillButton(
        label = listOfNotNull(chapter.start, named).joinToString(" · "),
        icon = "play",
        primary = false,
        enabled = true,
        onClick = onClick,
        modifier = modifier,
        maxWidth = 320.dp
    )
}

private val GenericChapterName = Regex("""(?i)^chapter\s*\d+$""")

/**
 * CAT-33: three-tier chapter card artwork: chapter image, else trickplay frame at chapter start, else quiet tile made
 * from the title's own backdrop with the chapter's time. Never shows a folder or file glyph.
 */
@Composable
internal fun BoxScope.ChapterCardArt(
    account: Account,
    title: MediaItem,
    chapter: ChapterCard,
    chapterFrame: (suspend (MediaItem, Long) -> ImageBitmap?)?
) {
    ChapterFallbackTile(account, title)
    val chapterUrl = remember(account.server.url, title.id, chapter.index, title.chapters) {
        chapterArtworkUrl(account, title, chapter)
    }
    // A still the server took on a black frame (a chapter at 0:00 opens on the fade from black) says nothing: it gives
    // way to the trickplay frame a moment in, else the quiet backdrop tile, as if the server had no still.
    var black by remember(chapterUrl) { mutableStateOf(false) }
    if (chapterUrl.isNotEmpty() && !black) {
        var loaded by remember(chapterUrl) { mutableStateOf(false) }
        val alpha by animateFloatAsState(
            targetValue = if (loaded) 1f else 0f,
            animationSpec = tween(durationMillis = 200),
            label = "chapter-still"
        )
        val context = LocalContext.current
        // Software pixels, so the still can be read; chapter stills are small (480 wide) and few.
        val request = remember(chapterUrl) { ImageRequest.Builder(context).data(chapterUrl).allowHardware(false).build() }
        val scope = rememberCoroutineScope()
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            onSuccess = { success ->
                val bitmap = success.result.image.toBitmap()
                scope.launch {
                    if (withContext(Dispatchers.Default) { isNearlyBlack(bitmap) }) black = true else loaded = true
                }
            },
            onError = { loaded = false },
            modifier = Modifier.matchParentSize().testTag("chapter:still")
        )
    } else if (chapterFrame != null) {
        ChapterFrame(title, chapter, chapterFrame)
    }
}

/**
 * Whether a picture is black to the eye: fewer than 3% of a 16 x 9 grid of samples is brighter than a dim grey. A dark
 * scene still has its lights and faces above that; a frame from a fade to black has none.
 */
internal fun isNearlyBlack(bitmap: android.graphics.Bitmap): Boolean {
    if (bitmap.width <= 0 || bitmap.height <= 0) return false
    var bright = 0
    var samples = 0
    for (row in 0 until 9) {
        for (column in 0 until 16) {
            val x = ((column + .5f) * bitmap.width / 16).toInt().coerceIn(0, bitmap.width - 1)
            val y = ((row + .5f) * bitmap.height / 9).toInt().coerceIn(0, bitmap.height - 1)
            val pixel = bitmap[x, y]
            val luma = (299 * (pixel shr 16 and 0xFF) + 587 * (pixel shr 8 and 0xFF) + 114 * (pixel and 0xFF)) / 1000
            if (luma > 32) bright++
            samples++
        }
    }
    return bright * 100 < samples * 3
}

private val CHAPTER_FRAME_LEADS_MS = listOf(3_000L, 10_000L, 20_000L)

/**
 * The trickplay frames chapter cards show, one sheet cache per title, alive while its Detail page is. Sheets need the
 * viewer's authorization, so they come through [TrickplayCache] rather than the image loader.
 */
internal class ChapterFrames(
    private val http: HttpClient,
    private val account: Account,
    private val identify: suspend () -> ClientIdentity
) {
    private val caches = mutableMapOf<String, TrickplayCache>()
    private var identity: ClientIdentity? = null

    suspend fun frame(title: MediaItem, positionMs: Long): ImageBitmap? {
        val sourceId = title.trickplay.keys.firstOrNull { it == title.id } ?: title.trickplay.keys.singleOrNull() ?: return null
        val info = chooseTrickplay(title, sourceId, CHAPTER_FRAME_WIDTH) ?: return null
        val tile = trickplayTile(info, positionMs) ?: return null
        val viewer = identity ?: identify().also { identity = it }
        val cache = synchronized(caches) { caches.getOrPut(title.id) { TrickplayCache(http, account, viewer, title.id) } }
        return cache.thumbnail(sourceId, tile)?.asImageBitmap()
    }

    fun close() = synchronized(caches) {
        caches.values.forEach(TrickplayCache::close)
        caches.clear()
    }
}

private const val CHAPTER_FRAME_WIDTH = 320
