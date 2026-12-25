package app.pictureshow

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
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
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.LogoFit
import app.pictureshow.ui.Shade
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.look.sizeOf
import app.pictureshow.ui.titleStyle
import coil3.compose.AsyncImage
import coil3.compose.rememberAsyncImagePainter

/*
 * A title page on an upright phone and on a tablet (operator's pick, 2026-12-17): the picture fills the top behind the
 * title's own logo, as on the TV, then Play, one row of small labelled icons, and the description, all on the first screen.
 */

/** How far across a sideways tablet's picture the words may run: past this its shade is too thin to read them on. */
internal const val TOUCH_HERO_WORDS = 0.45f

/** The same on a sideways title page, whose picture is darkened as a TV's is ([HeroShade.SIDEWAYS]). */
internal const val TOUCH_SIDEWAYS_END = 0.5f

/** A title page's picture on a phone and an upright tablet, from the top of the window. */
private val TOUCH_HERO_HEIGHT = 340.dp

/** A sideways tablet's logo stands on this line, over a picture that fills the page. */
private val TOUCH_HERO_SIDEWAYS_LOGO = 330.dp

/** The logo's foot, above the end of the picture. */
private val TOUCH_HERO_LOGO_GAP = 12.dp

private fun heroArt(item: MediaItem): ImageRef? = heroBackdrop(item)
    ?: item.imageTags["Primary"]?.takeIf { it.isNotBlank() && !artworkWithheld(item) }?.let { ImageRef(item.id, "Primary", it) }

/**
 * How tall a title page's picture is on a [width] x [height] page: never more than half of a short one, and on an upright
 * tablet as tall as a whole still needs.
 */
internal fun touchHeroHeight(width: Dp, height: Dp): Dp = maxOf(TOUCH_HERO_HEIGHT, width * (9f / 16f)).coerceAtMost(height * 0.5f)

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

/**
 * The picture at the top of Home and of a title page: from the window's very top, behind the clock, into the page's own
 * colour at its foot, and leaving with the page as it scrolls. [whole] instead fills a sideways tablet's page, stays, and
 * darkens once rows are over it.
 */
@Composable
internal fun TouchHeroArt(
    item: MediaItem?,
    account: Account,
    list: LazyListState,
    height: Dp,
    loading: Boolean,
    modifier: Modifier = Modifier,
    whole: Boolean = false
) {
    val art = item?.let(::heroArt)
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    val ground = MaterialTheme.colorScheme.background
    val poster = art?.type == "Primary"
    val url = art?.let { imageRefUrl(account.server, it, 1920, quality = 85) }
    var arrived by remember(url) { mutableStateOf(false) }
    val rise = with(LocalDensity.current) { statusBar.toDp() }
    Box(
        modifier.fillMaxWidth().wrapContentHeight(
            Alignment.Top,
            unbounded = true
        ).height(height + if (whole) rise else 0.dp).graphicsLayer {
            val gone = list.firstVisibleItemIndex > 0
            translationY = -statusBar - if (whole || gone) 0f else list.firstVisibleItemScrollOffset.toFloat()
            alpha = if (gone && !whole) 0f else 1f
        }
    ) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // A poster's faces and title sit high.
                alignment = if (poster && item?.type != "Episode") Alignment.TopCenter else BackdropAlignment,
                onSuccess = { arrived = true },
                modifier = Modifier.fillMaxSize()
            )
        } else if (!loading && item != null) {
            // The card's own stand-in, once the read has said there is no picture.
            TouchCatalogArtwork(item, account, true, Modifier.fillMaxSize())
        }
        if (whole) {
            val window = LocalWindowInfo.current.containerSize
            PictureShade(
                HeroShade.SIDEWAYS,
                url,
                arrived,
                ground,
                LocalLook.current.text,
                aspect = window.width / window.height.coerceAtLeast(1).toFloat()
            )
            Box(Modifier.fillMaxSize().drawBehind { drawRect(ground, alpha = detailBackdropShade(list, size.height)) })
        } else {
            // Most logos are drawn for a dark page, so in the light theme the name is usually written out.
            val written = LocalLook.current !== DarkLook || item?.let { shownLogo(it) } == null
            val foot = remember(ground, written) {
                val stops = if (written) Shade.bottomName else Shade.bottomTitle
                Brush.verticalGradient(*stops.map { (at, much) -> at to ground.copy(alpha = much) }.toTypedArray())
            }
            Box(Modifier.fillMaxSize().background(foot))
        }
        // The clock and the way back stay readable over a bright picture.
        Box(
            Modifier.fillMaxWidth().height(Shade.touchTopHeight)
                .background(
                    remember(ground) {
                        Brush.verticalGradient(listOf(ground.copy(alpha = Shade.touchTop), ground.copy(alpha = 0f)))
                    }
                )
        )
    }
}

/** Once the words, which start [words] down the page, reach the clock, its strip becomes the page, so they slide under it. */
@Composable
internal fun TouchHeroStrip(list: LazyListState, words: Dp) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    val reach = with(density) { words.toPx() }.coerceAtLeast(1f)
    val ground = MaterialTheme.colorScheme.background
    Box(
        Modifier.fillMaxWidth().height(with(density) { statusBar.toDp() }).graphicsLayer {
            translationY = -statusBar
            val gone = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / reach).coerceIn(0f, 1f)
            // Clear until the words are nearly there, so the picture isn't cut under the clock while it leaves.
            alpha = ((gone - .8f) / .2f).coerceIn(0f, 1f)
        }.background(ground)
    )
}

/** Where the logo stands on, from the top of the page's own content ([top] is what the clock and the page's padding take). */
@Composable
internal fun touchHeroLogoLine(height: Dp, sideways: Boolean, top: Dp): Dp {
    val statusBar = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    return (if (sideways) TOUCH_HERO_SIDEWAYS_LOGO else height - TOUCH_HERO_LOGO_GAP) - statusBar - top
}

/** The way back over the picture, and the title block at its foot. Grows with large text instead of cutting it. */
@Composable
internal fun TouchDetailHeroTitle(
    item: MediaItem,
    account: Account,
    /** Where the logo stands ([touchHeroLogoLine]). */
    logoLine: Dp,
    onBack: () -> Unit,
    fit: LogoFit,
    /** The widest its lines may be, where the picture beside them is bare. */
    widest: Dp = Dp.Unspecified,
    /** Opens an episode's show from the name or logo above its title; null on a title that has none. */
    onShow: (() -> Unit)? = null,
    /** What the file adds to the facts: 4K, Dolby Vision. */
    picture: List<String> = emptyList(),
    onCast: TouchDetailAction? = null
) {
    Column(Modifier.fillMaxWidth()) {
        val logo = shownLogo(item)
        val episode = item.type == "Episode"
        // The logo is the show's, so an episode and a season still need their own name under it.
        val part = episode || item.type == "Season"
        val title = episodeTitle(item)
        val line = Modifier.widthIn(max = widest)
        Box(Modifier.fillMaxWidth().heightIn(min = logoLine.coerceAtLeast(56.dp))) {
            Box(Modifier.offset(x = (-4).dp, y = (-8).dp)) { TouchBack(onBack, overArt = true) }
            onCast?.let { cast ->
                IconButton(
                    onClick = cast.onClick,
                    enabled = cast.enabled,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-8).dp).size(48.dp).testTag("touch:detail:on-tv")
                        .semantics { cast.state?.let { stateDescription = it } }
                ) { TouchOverPicture(touchActionIcon("cast"), cast.label) }
            }
            val toShow = if (onShow == null) {
                Modifier
            } else {
                Modifier.testTag("touch:detail:show").clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = tr("Go to show"),
                    role = Role.Button,
                    onClick = onShow
                )
            }
            Box(Modifier.align(Alignment.BottomStart).padding(top = 56.dp)) {
                when {
                    logo != null ->
                        Box(line.then(toShow)) {
                            TouchHeroLogo(logo, account, if (part) item.seriesName.orEmpty() else title, heading = !part, fit)
                        }
                    part -> item.seriesName?.takeIf(String::isNotBlank)?.let {
                        Text(it, line.then(toShow).heightIn(min = 48.dp).wrapContentHeight(), style = titleStyle(), maxLines = 2)
                    }
                    else -> Text(title, style = titleStyle(), modifier = line.semantics { heading() })
                }
            }
        }
        if (part) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = line.padding(top = 12.dp).semantics { heading() })
        }
        val facts = touchFactsLine(
            listOfNotNull(episodeCode(item).takeIf { episode }, touchDetailFacts(item).takeIf(String::isNotBlank)) + picture
        )
        if (facts.isNotEmpty()) {
            Text(
                facts,
                line.padding(top = if (part) 4.dp else 12.dp).testTag("touch:detail:facts"),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** The facts in one line. In large text, where it wraps, each fact stays whole: the star never leaves its number. */
@Composable
internal fun touchFactsLine(facts: List<String>): String {
    val line = facts.joinToString(FACT_GAP)
    if (LocalDensity.current.fontScale <= 1.3f) return line
    return line.split(FACT_GAP).joinToString(FACT_GAP) { it.replace(' ', '\u00a0') }
}

private const val FACT_GAP = " · "

/** An icon on its own disc of page colour, 40 across inside a 48 target, for Back and Cast over a picture. */
@Composable
internal fun TouchOverPicture(icon: ImageVector, label: String) {
    val look = LocalLook.current
    Box(
        Modifier.size(TouchLook.circleOverPicture).background(look.page.copy(alpha = OVER_PICTURE), CircleShape),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = label, tint = look.text) }
}

private const val OVER_PICTURE = 0.72f

/** The title's clear art; its name stands in until that loads, and stays when it can't. */
@Composable
internal fun TouchHeroLogo(logo: ImageRef, account: Account, name: String, heading: Boolean, fit: LogoFit) {
    var shown by remember(logo) { mutableStateOf(false) }
    val context = LocalContext.current
    val page = MaterialTheme.colorScheme.background
    Box(contentAlignment = Alignment.BottomStart) {
        Text(
            name,
            style = titleStyle(),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(if (shown) 0f else 1f).semantics { if (heading) heading() }
        )
        val painter = rememberAsyncImagePainter(
            // Whole, so the trimmed drawing still has the pixels to fill the box.
            remember(logo, page) { logoRequest(context, imageRefUrl(account.server, logo, 800), page).build() },
            onSuccess = { shown = true },
            onError = { shown = false }
        )
        painter.state.collectAsState().value
        val drawn = painter.intrinsicSize
        if (drawn.isSpecified && !drawn.isEmpty()) {
            Image(
                painter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(fit.sizeOf(drawn.width, drawn.height)).clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Play, white and the width of a phone, then the round buttons: watched, Favorite, Download, More. Play from start is in
 * More. On a tablet ([beside]) they share one line.
 */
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
    menu: TitleMenuState? = null,
    beside: Boolean = false,
    /** Play on TV stands in the page's corner; otherwise it is in More. */
    castInCorner: Boolean = false
) {
    val primary = actions.first { it.target == "primary" }
    val fromStart = actions.firstOrNull { it.target == "from-start" }?.takeIf(TouchDetailAction::visible)
    val played = actions.first { it.target == "played" }
    val favorite = actions.first { it.target == "favorite" }
    val tv = actions.first { it.target == "on-tv" }.takeUnless { castInCorner }
    val findSubtitles = tr("Find subtitles")
    val buttons: @Composable (Modifier) -> Unit = { row ->
        val offered = listOfNotNull(
            tr("From start").takeIf { menu == null && fromStart != null },
            tr("Play on TV").takeIf { menu == null && tv != null },
            tr("Download").takeIf { onDownload != null },
            tr("Subtitles").takeIf { onSubtitles != null && menu == null },
            tr("More").takeIf { menu != null }
        )
        // Beside Play they stand close together; under it they share a phone's width.
        val placed = if (beside) row.widthIn(max = 84.dp * (2 + offered.size)) else row
        // For translators: short names under round buttons; "Requested" means the tap was taken and waits for the server.
        val always = listOf(tr("Mark watched"), tr("Watched"), tr("Favorite"), tr("Requested"))
        TouchHeroIconRow(always + offered, cells = 2 + offered.size, placed) {
            val cell = Modifier.weight(1f)
            TouchHeroIcon(
                touchActionIcon("check"),
                // Under the empty ring a bare "Watched" read as a claim that it was; it says what a tap does, as on TV.
                touchHeroCaption(if (played.on) tr("Watched") else tr("Mark watched"), played),
                played.label,
                played.enabled,
                cell.testTag("touch:detail:played").semantics { played.state?.let { stateDescription = it } },
                on = played.on,
                mark = if (played.on) DetailMark.Watched else DetailMark.NotWatched,
                onClick = played.onClick
            )
            TouchHeroIcon(
                touchActionIcon(favorite.icon ?: "heart-outline"),
                touchHeroCaption(tr("Favorite"), favorite),
                favorite.label,
                favorite.enabled,
                cell.testTag("touch:detail:favorite").semantics { favorite.state?.let { stateDescription = it } },
                on = favorite.on,
                onClick = favorite.onClick
            )
            // Only a page whose menu isn't there yet, or never comes (a saved title), keeps these in the row.
            if (menu == null) {
                listOfNotNull(fromStart?.let { Triple(it, "restart", tr("From start")) }, tv?.let { Triple(it, "cast", tr("Play on TV")) })
                    .forEach { (action, icon, caption) ->
                        TouchHeroIcon(
                            if (icon == "restart") tvIcon(icon) else touchActionIcon(icon),
                            touchHeroCaption(caption, action),
                            action.label,
                            action.enabled,
                            cell.testTag("touch:detail:${action.target}").semantics { action.state?.let { stateDescription = it } },
                            onClick = action.onClick
                        )
                    }
            }
            if (onDownload != null) {
                TouchHeroIcon(
                    touchActionIcon("download"),
                    tr("Download"),
                    tr("Download"),
                    downloadEnabled,
                    cell.testTag("touch:detail:download"),
                    onClick = onDownload
                )
            }
            if (onSubtitles != null && menu == null) {
                TouchHeroIcon(
                    playerActionIcon("cc"),
                    tr("Subtitles"),
                    findSubtitles,
                    subtitlesEnabled,
                    cell.testTag("touch:detail:subtitles"),
                    onClick = onSubtitles
                )
            }
            if (menu != null) {
                TouchHeroIcon(
                    touchActionIcon("more"),
                    tr("More"),
                    tr("More"),
                    true,
                    cell.testTag("touch:detail:more"),
                    onClick = menu::open
                )
                TouchTitleMenu(
                    menu,
                    listOfNotNull(fromStart?.takeIf { it.enabled }, tv?.takeIf { it.enabled })
                        .map { action -> TitleMenuRow(action.target, action.label, onClick = action.onClick) }
                )
            }
        }
    }
    // One the library doesn't have says so in Play's place, and has nothing to play.
    val play = primary.copy(icon = if (primary.requested) "check" else primary.icon)
    Column(Modifier.fillMaxWidth().testTag("touch:detail:actions")) {
        if (beside) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TouchDetailActionButton(play, Modifier.widthIn(min = 230.dp, max = 400.dp), side = 24.dp)
                buttons(Modifier)
            }
        } else {
            TouchDetailPlayRow(play, null)
            Spacer(Modifier.height(20.dp))
            buttons(Modifier.fillMaxWidth())
        }
        choice?.let { TouchPlayChoiceLine(it, Modifier.padding(top = 6.dp)) }
    }
}

/** Every caption in the row at the one size that fits them all: a row of labels in several sizes looks broken. */
@Composable
internal fun TouchHeroIconRow(captions: List<String>, cells: Int, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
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
private fun touchHeroCaption(name: String, action: TouchDetailAction) = if (action.requested) tr("Requested") else name

@Composable
internal fun TouchHeroIcon(
    icon: ImageVector,
    caption: String,
    /** The whole wording, for a reader. */
    spoken: String,
    enabled: Boolean,
    modifier: Modifier,
    on: Boolean = false,
    mark: DetailMark = DetailMark.None,
    onClick: () -> Unit
) {
    val look = LocalLook.current
    val strong = if (on) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TouchLook.roundButtonLabelGap)
    ) {
        val dim = if (enabled) 1f else 0.5f
        Box(
            Modifier.size(TouchLook.roundButton).background(look.quietButton, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            when (mark) {
                DetailMark.Watched -> Box(
                    Modifier.size(24.dp).background(look.amber.copy(alpha = dim), CircleShape),
                    contentAlignment = Alignment.Center
                ) { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = look.onAmber) }
                DetailMark.NotWatched -> Box(Modifier.size(22.dp).border(2.dp, strong.copy(alpha = dim), CircleShape))
                else -> Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = strong.copy(alpha = dim))
            }
        }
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

internal const val TOUCH_SUMMARY_LINES = 4

/** Four lines, then More: the shelves below stay within reach. A short one has nothing to open. */
@Composable
internal fun TouchDetailSummary(
    summary: String,
    lines: Int = TOUCH_SUMMARY_LINES,
    opened: MutableState<Boolean> = remember(summary) { mutableStateOf(false) }
) {
    var open by opened
    var cut by remember(summary) { mutableStateOf(false) }
    val toggle = if (cut || open) {
        Modifier.clickable(onClickLabel = if (open) tr("Show less") else tr("Show more"), role = Role.Button) { open = !open }
            .semantics { stateDescription = if (open) tr("Expanded") else tr("Collapsed") }
    } else {
        Modifier
    }
    Column(
        Modifier.fillMaxWidth().then(toggle).animateContentSize().testTag("touch:detail:summary"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            summary,
            maxLines = if (open) Int.MAX_VALUE else lines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) cut = it.hasVisualOverflow }
        )
        if (cut || open) {
            Text(
                if (open) tr("Less") else tr("More"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}
