package app.pictureshow

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.artworkWithheld
import app.pictureshow.core.episodeCode
import app.pictureshow.core.episodeTitle
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroLogo
import app.pictureshow.core.imageRefUrl
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Size

/*
 * A title page on an upright phone and on a tablet (operator's pick, 2026-12-17): the picture fills the top behind the
 * title's own logo, as on the TV, then Play, one row of small labelled icons, and the description, all on the first screen.
 */

/** How far across a sideways tablet's picture the words may run: past this its shade is too thin to read them on. */
internal const val TOUCH_HERO_WORDS = 0.45f

private val TOUCH_HERO_LOGO = 84.dp

/** How far the picture's faded end runs on under the words. */
private val TOUCH_HERO_OVERLAP = 64.dp

private fun heroArt(item: MediaItem): ImageRef? = heroBackdrop(item)
    ?: item.imageTags["Primary"]?.takeIf { it.isNotBlank() && !artworkWithheld(item) }?.let { ImageRef(item.id, "Primary", it) }

/**
 * As wide as the phone and square, but never more than half of a short one's height. A tablet held sideways gives it more,
 * and the overview still ends on the first screen.
 */
internal fun touchHeroHeight(width: Dp, height: Dp): Dp = width.coerceAtMost(height * if (width > height) 0.62f else 0.5f)

/** A tablet's picture has no hard edge beside the rail, and held [sideways] it runs out under the words. */
internal fun touchHeroSide(ground: Color, sideways: Boolean, direction: LayoutDirection): Brush {
    val clear = ground.copy(alpha = 0f)
    val stops = if (sideways) {
        arrayOf(0f to ground, 0.12f to ground.copy(alpha = 0.86f), TOUCH_HERO_WORDS to ground.copy(alpha = 0.5f), 0.68f to clear)
    } else {
        arrayOf(0f to ground, 0.1f to clear)
    }
    // The rail and the words are at the right in a right-to-left language, and a brush doesn't turn by itself.
    val mirrored = direction == LayoutDirection.Rtl
    return Brush.horizontalGradient(
        *stops,
        startX = if (mirrored) Float.POSITIVE_INFINITY else 0f,
        endX = if (mirrored) 0f else Float.POSITIVE_INFINITY
    )
}

/** A sideways tablet's picture: tall enough for a whole still beside the words, and as wide as that makes it. */
internal fun touchHeroSidewaysWidth(tall: Dp, width: Dp): Dp = (tall * (16f / 9f)).coerceAtMost(width)

/** The widest a line of the title block may be on such a page, whose words start [edge] from its side. */
internal fun touchHeroWordsWidth(across: Dp, width: Dp, edge: Dp): Dp = width - across + across * TOUCH_HERO_WORDS - edge

private const val SIDEWAYS_TALL = 0.8f

/** [touchHeroWordsWidth] for a title page, from what the rail leaves of the window; the clock's strip only adds to it. */
internal fun touchDetailWordsWidth(width: Dp, page: Dp): Dp =
    touchHeroWordsWidth(touchHeroSidewaysWidth(page * SIDEWAYS_TALL, width), width, 20.dp)

/** Behind the page, from the window's top edge, and leaving with the page as it scrolls. */
@Composable
internal fun TouchDetailHeroArt(
    item: MediaItem,
    account: Account,
    list: LazyListState,
    width: Dp,
    height: Dp,
    page: Dp,
    /** The page stands beside the navigation rail. */
    rail: Boolean,
    loading: Boolean
) {
    val art = heroArt(item)
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    val ground = MaterialTheme.colorScheme.background
    val poster = art?.type == "Primary"
    val sideways = rail && width > page
    val direction = LocalLayoutDirection.current
    val shown = with(LocalDensity.current) { statusBar.toDp() } + when {
        // Beside the words, so it can be as tall as a whole still needs.
        sideways -> page * SIDEWAYS_TALL
        // The words stand on the page's own ground, so a wide still ends above them and keeps more of its width.
        poster -> height
        else -> height * 0.78f
    }
    // Sideways the whole width would cut a still to a strip, so it stands at the right and runs into the page, as on TV.
    val across = if (sideways) touchHeroSidewaysWidth(shown, width) else width
    Box(
        Modifier.padding(start = width - across).fillMaxWidth().height(shown).testTag("touch:detail:hero").graphicsLayer {
            val gone = list.firstVisibleItemIndex > 0
            translationY = -statusBar - if (gone) 0f else list.firstVisibleItemScrollOffset.toFloat()
            alpha = if (gone) 0f else 1f
        }
    ) {
        if (art != null) {
            AsyncImage(
                model = imageRefUrl(account.server, art, 1920, quality = 85),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // A poster's faces and title sit high.
                alignment = if (poster && item.type != "Episode") Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize()
            )
        } else if (!loading) {
            // The card's own stand-in, once the read has said there is no picture.
            TouchCatalogArtwork(item, account, true, Modifier.fillMaxSize())
        }
        // The clock and the way back stay readable over a bright picture; the foot becomes the page.
        Box(
            Modifier.fillMaxSize().background(
                if (poster) {
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.6f),
                        0.25f to Color.Transparent,
                        0.38f to Color.Transparent,
                        0.62f to ground.copy(alpha = 0.72f),
                        0.8f to ground.copy(alpha = 0.92f),
                        1f to ground
                    )
                } else {
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.6f),
                        0.32f to Color.Transparent,
                        0.48f to ground.copy(alpha = 0f),
                        0.79f to ground.copy(alpha = 0.72f),
                        1f to ground
                    )
                }
            )
        )
        if (rail) {
            Box(Modifier.fillMaxSize().background(remember(ground, sideways, direction) { touchHeroSide(ground, sideways, direction) }))
        }
    }
}

/** Once the words reach the clock, its strip becomes the page, so they slide under it and not across the picture. */
@Composable
internal fun TouchDetailHeroStrip(list: LazyListState, height: Dp) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    val words = with(density) { (height - TOUCH_HERO_OVERLAP - TOUCH_HERO_LOGO - 56.dp).toPx() }.coerceAtLeast(1f)
    val ground = MaterialTheme.colorScheme.background
    Box(
        Modifier.fillMaxWidth().height(with(density) { statusBar.toDp() }).graphicsLayer {
            translationY = -statusBar
            alpha = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / words).coerceIn(0f, 1f)
        }.background(ground)
    )
}

/** The way back over the picture, and the title block at its foot. Grows with large text instead of cutting it. */
@Composable
internal fun TouchDetailHeroTitle(
    item: MediaItem,
    account: Account,
    height: Dp,
    onBack: () -> Unit,
    /** The widest its lines may be, where the picture beside them is bare. */
    widest: Dp = Dp.Unspecified,
    /** Opens an episode's show from the name or logo above its title; null on a title that has none. */
    onShow: (() -> Unit)? = null,
    /** The last of the facts: when the title would end if it started now. */
    endsAt: String? = null
) {
    Box(Modifier.fillMaxWidth().heightIn(min = (height - TOUCH_HERO_OVERLAP).coerceAtLeast(56.dp))) {
        TouchBack(onBack, overArt = true)
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(top = 56.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val logo = heroLogo(item)
            val episode = item.type == "Episode"
            // The logo is the show's, so an episode and a season still need their own name under it.
            val part = episode || item.type == "Season"
            val title = episodeTitle(item)
            val line = Modifier.widthIn(max = widest)
            val toShow = if (onShow == null) {
                Modifier
            } else {
                Modifier.testTag("touch:detail:show").clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = "Go to show",
                    role = Role.Button,
                    onClick = onShow
                )
            }
            if (logo != null) {
                Box(toShow) { TouchHeroLogo(logo, account, if (part) item.seriesName.orEmpty() else title, heading = !part) }
            }
            if (logo == null || part) {
                Text(
                    title,
                    style = if (part) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = line.semantics { heading() }
                )
            }
            // The logo already names the series.
            if (part && logo == null) {
                item.seriesName?.takeIf(String::isNotBlank)?.let { Text(it, line.then(toShow).heightIn(min = 48.dp).wrapContentHeight()) }
            }
            val facts = listOfNotNull(episodeCode(item).takeIf { episode }, touchDetailFacts(item).takeIf(String::isNotBlank), endsAt)
                .joinToString(" · ")
            if (facts.isNotEmpty()) Text(facts, line, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The title's clear art; its name stands in until that loads, and stays when it can't. */
@Composable
private fun TouchHeroLogo(logo: ImageRef, account: Account, name: String, heading: Boolean) {
    var shown by remember(logo) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = TOUCH_HERO_LOGO), contentAlignment = Alignment.BottomStart) {
        Text(
            name,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.alpha(if (shown) 0f else 1f).semantics { if (heading) heading() }
        )
        val context = LocalContext.current
        AsyncImage(
            model = remember(logo) {
                // Whole, so the trimmed drawing still has the pixels to fill the box.
                ImageRequest.Builder(context).data(imageRefUrl(account.server, logo, 800)).size(Size.ORIGINAL)
                    .allowHardware(false).transformations(TrimLogo).build()
            },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            onSuccess = { shown = true },
            onError = { shown = false },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(0.72f).height(TOUCH_HERO_LOGO).clearAndSetSemantics {}
        )
    }
}

/** Play across the page, with Play from start beside it while there is something to resume, then the icon row. */
@Composable
internal fun TouchDetailHeroActions(
    actions: List<TouchDetailAction>,
    onDownload: (() -> Unit)?,
    downloadEnabled: Boolean,
    onSubtitles: (() -> Unit)?,
    subtitlesEnabled: Boolean,
    /** What Play will open, when there is something to choose (PLAY-65). */
    choice: PlayChoiceState? = null,
    /** Everything else this title offers; Find subtitles is in it. */
    menu: TitleMenuState? = null
) {
    val primary = actions.first { it.target == "primary" }
    val fromStart = actions.firstOrNull { it.target == "from-start" }?.takeIf(TouchDetailAction::visible)
    val played = actions.first { it.target == "played" }
    val favorite = actions.first { it.target == "favorite" }
    Column(Modifier.fillMaxWidth().testTag("touch:detail:actions"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // One the library doesn't have says so in Play's place, and has nothing to play.
        TouchDetailPlayRow(primary.copy(icon = if (primary.requested) "check" else primary.icon), fromStart)
        choice?.let { TouchPlayChoiceLine(it, Modifier.align(Alignment.CenterHorizontally)) }
        val findSubtitles = androidx.compose.ui.res.stringResource(R.string.subtitle_find_action)
        val offered = listOfNotNull(
            "Download".takeIf { onDownload != null },
            "Subtitles".takeIf { onSubtitles != null && menu == null },
            "More".takeIf { menu != null }
        )
        TouchHeroIconRow(listOf("Mark watched", "Watched", "Favorite", "Play on TV", "Requested") + offered, cells = 3 + offered.size) {
            val cell = Modifier.weight(1f)
            val watched = played.state?.startsWith("Watched") == true
            TouchHeroIcon(
                touchActionIcon(if (watched) "watched" else "watched-outline"),
                // Under the empty ring a bare "Watched" read as a claim that it was; it says what a tap does, as on TV.
                touchHeroCaption(if (watched) "Watched" else "Mark watched", played.label),
                played.label,
                played.enabled,
                cell.testTag("touch:detail:played").semantics { played.state?.let { stateDescription = it } },
                on = watched,
                onClick = played.onClick
            )
            TouchHeroIcon(
                touchActionIcon(favorite.icon ?: "heart-outline"),
                touchHeroCaption("Favorite", favorite.label),
                favorite.label,
                favorite.enabled,
                cell.testTag("touch:detail:favorite").semantics { favorite.state?.let { stateDescription = it } },
                on = favorite.icon == "heart",
                onClick = favorite.onClick
            )
            TouchHeroTv(actions.filter { it.target in TOUCH_TV_ACTIONS }, cell)
            if (onDownload != null) {
                TouchHeroIcon(
                    touchActionIcon("download"),
                    "Download",
                    "Download",
                    downloadEnabled,
                    cell.testTag("touch:detail:download"),
                    onClick = onDownload
                )
            }
            if (onSubtitles != null && menu == null) {
                TouchHeroIcon(
                    playerActionIcon("cc"),
                    "Subtitles",
                    findSubtitles,
                    subtitlesEnabled,
                    cell.testTag("touch:detail:subtitles"),
                    onClick = onSubtitles
                )
            }
            if (menu != null) {
                TouchHeroIcon(touchActionIcon("more"), "More", "More", true, cell.testTag("touch:detail:more"), onClick = menu::open)
                TouchTitleMenu(menu)
            }
        }
    }
}

/** Every caption in the row at the one size that fits them all: a row of labels in several sizes looks broken. */
@Composable
internal fun TouchHeroIconRow(captions: List<String>, cells: Int, content: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.labelSmall
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val room = with(density) { (maxWidth / cells - 8.dp).toPx() }
        val widest = remember(captions, style, density) { captions.maxOf { measurer.measure(it, style, maxLines = 1).size.width } }
        // Never under 0.8 of its size at 1x text. A caption that still doesn't fit (five cells on a 320 dp phone) goes
        // onto two lines at a word break, and then every caption takes two lines so the icons stay level; a single word
        // too long for a cell ends in an ellipsis rather than being cut mid-letter.
        val least = (0.8f / density.fontScale).coerceAtMost(1f)
        val twoLines = room < widest * least
        val widestWord = remember(captions, style, density) {
            captions.flatMap { it.split(' ') }.maxOf { measurer.measure(it, style, maxLines = 1).size.width }
        }
        val scale = (room / if (twoLines) widestWord else widest).coerceIn(least, 1f)
        CompositionLocalProvider(
            LocalTextStyle provides style.copy(fontSize = style.fontSize * scale, letterSpacing = style.letterSpacing * scale),
            LocalHeroCaptionLines provides if (twoLines) 2 else 1
        ) {
            Row(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** How many lines each caption in a [TouchHeroIconRow] takes: one, or two on a row too narrow for them on one. */
internal val LocalHeroCaptionLines = compositionLocalOf { 1 }

/**
 * A short caption, on one line where the row has room; the row's text size is set by the widest of every caption a cell can show, so no
 * state moves the row. The icon, the dimming and the spoken label say the rest.
 */
private fun touchHeroCaption(name: String, label: String) = if (label.endsWith("requested")) "Requested" else name

@Composable
internal fun TouchHeroIcon(
    icon: ImageVector,
    caption: String,
    /** The whole wording, for a reader. */
    spoken: String,
    enabled: Boolean,
    modifier: Modifier,
    on: Boolean = false,
    onClick: () -> Unit
) {
    val strong = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val quiet = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
    ) {
        val dim = if (enabled) 1f else 0.5f
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = strong.copy(alpha = dim))
        Box(Modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }) {
            val lines = LocalHeroCaptionLines.current
            Text(
                caption,
                color = quiet.copy(alpha = dim),
                maxLines = lines,
                minLines = lines,
                softWrap = lines > 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** The TV's actions behind one icon. Its wording follows whichever request was accepted. */
@Composable
private fun TouchHeroTv(actions: List<TouchDetailAction>, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val lead = actions.firstOrNull(TouchDetailAction::requested) ?: actions.first()
    Box(modifier) {
        TouchHeroIcon(
            touchActionIcon("cast"),
            touchHeroCaption("Play on TV", lead.label),
            lead.label,
            actions.any(TouchDetailAction::enabled),
            Modifier.fillMaxWidth().testTag("touch:detail:tv").touchMenuButton(expanded, "Show TV actions") { expanded = true },
            onClick = { expanded = true }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = MaterialTheme.shapes.medium) {
            actions.forEach { action -> TouchTvMenuItem(action) { expanded = false } }
        }
    }
}

/** One row of the TV's menu, the same on a phone's icon and a tablet's button. */
@Composable
internal fun TouchTvMenuItem(action: TouchDetailAction, close: () -> Unit) {
    DropdownMenuItem(
        text = { Text(action.label) },
        enabled = action.enabled,
        onClick = {
            close()
            action.onClick()
        },
        trailingIcon = if (action.requested) {
            { Icon(touchActionIcon("check"), contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("touch:detail:${action.target}").semantics {
            action.state?.let { stateDescription = it }
        }
    )
}

private const val TOUCH_SUMMARY_LINES = 4

/** Four lines, then More: the shelves below stay within reach. A short one has nothing to open. */
@Composable
internal fun TouchDetailSummary(summary: String, opened: MutableState<Boolean> = remember(summary) { mutableStateOf(false) }) {
    var open by opened
    var cut by remember(summary) { mutableStateOf(false) }
    val toggle = if (cut || open) {
        Modifier.clickable(onClickLabel = if (open) "Show less" else "Show more", role = Role.Button) { open = !open }
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
    } else {
        Modifier
    }
    Column(
        Modifier.fillMaxWidth().then(toggle).animateContentSize().testTag("touch:detail:summary"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            summary,
            maxLines = if (open) Int.MAX_VALUE else TOUCH_SUMMARY_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) cut = it.hasVisualOverflow }
        )
        if (cut || open) {
            Text(
                if (open) "Less" else "More",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}
