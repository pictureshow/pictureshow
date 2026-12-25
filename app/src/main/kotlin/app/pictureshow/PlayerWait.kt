/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroLogo
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.LogoFit
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage

/** How long a start may take before it is called slow and the viewer is offered a way on. */
internal const val PLAYER_LONG_WAIT_MS = 10_000L

/**
 * PLAY-02: while there is nothing to watch the screen is the title's own picture, darkened, with its logo in the middle and
 * a thin moving bar under it. Mid-film the same words stand over the last picture ([overPicture]). The bar, the words and
 * the buttons each have a fixed place, so words that change or grow move nothing.
 */
@Composable
internal fun PlayerWait(
    item: MediaItem,
    account: Account,
    overPicture: Boolean,
    /** The bar runs: something is still being tried. */
    moving: Boolean,
    words: String?,
    /** What a screen reader hears while there are no words. */
    spoken: String,
    nameStyle: TextStyle,
    wordStyle: TextStyle,
    modifier: Modifier = Modifier,
    /** Top left, from the first moment: the way out where there is no Back button to press. */
    leave: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null
) {
    Box(modifier.fillMaxSize().testTag("player:wait")) {
        val picture = heroBackdrop(item)
        if (!overPicture) {
            Box(Modifier.fillMaxSize().background(DarkLook.page))
            if (picture != null) {
                AsyncImage(
                    model = heroImageRequest(heroArtUrl(account, picture)),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = BackdropAlignment,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Box(Modifier.fillMaxSize().background(DarkLook.page.copy(alpha = if (overPicture || picture != null) WAIT_SHADE else 0f)))
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 10.dp), contentAlignment = Alignment.BottomCenter) {
                // The remote's screen has room for a larger logo; a phone keeps the size it has everywhere else.
                WaitName(item, account, nameStyle, if (leave == null) WaitLogo else TvLook.logo)
            }
            Column(Modifier.weight(1f).padding(top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (moving) WaitBar() else Spacer(Modifier.height(WAIT_BAR_HEIGHT))
                Spacer(Modifier.height(20.dp))
                val twoLines = with(LocalDensity.current) { (wordStyle.lineHeight * 2).toDp() }
                Box(
                    Modifier.widthIn(max = 640.dp).heightIn(min = twoLines).semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (words == null) contentDescription = spoken
                    },
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (words != null) {
                        BasicText(
                            words,
                            style = wordStyle.copy(color = DarkLook.text, textAlign = TextAlign.Center),
                            modifier = Modifier.testTag("player:wait-words")
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (buttons != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), content = buttons)
            }
        }
        leave?.invoke()
    }
}

/** Nothing else is on the screen, so the logo is larger than over a page. */
private val WaitLogo = LogoFit(27_500f, 400.dp, 120.dp, 36.dp)

/** The title's logo, an episode's show's; its name while that loads or when there is none. */
@Composable
private fun WaitName(item: MediaItem, account: Account, style: TextStyle, fit: LogoFit) {
    val logo = heroLogo(item)
    var shown by remember(logo) { mutableStateOf(false) }
    BasicText(
        playerTitleLines(item).first,
        style = style.copy(color = DarkLook.text, textAlign = TextAlign.Center),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 640.dp).alpha(if (shown) 0f else 1f)
    )
    if (logo != null) HeroLogo(logo, account, fit) { shown = it }
}

@Composable
private fun WaitBar() {
    val run = rememberInfiniteTransition(label = "wait")
    val at = run.animateFloat(
        -WAIT_BAR_PART,
        1f,
        infiniteRepeatable(tween(WAIT_BAR_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "wait-bar"
    )
    Box(
        Modifier.size(160.dp, WAIT_BAR_HEIGHT).testTag("player:wait-bar").drawBehind {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(DarkLook.text.copy(alpha = .25f), cornerRadius = round)
            val from = (at.value * size.width).coerceAtLeast(0f)
            val to = ((at.value + WAIT_BAR_PART) * size.width).coerceAtMost(size.width)
            if (to > from) drawRoundRect(DarkLook.amber, Offset(from, 0f), Size(to - from, size.height), round)
        }
    )
}

private const val WAIT_SHADE = .72f
private const val WAIT_BAR_PART = .34f
private const val WAIT_BAR_MILLIS = 1_400
private val WAIT_BAR_HEIGHT = 3.dp

/** The words a wait shows, or null while it is still an ordinary start. [long]: it has taken [PLAYER_LONG_WAIT_MS]. */
internal fun playerWaitWords(host: PlaybackHostState, long: Boolean): String? = when {
    host.error != null -> host.error
    host.state.reconnecting || host.loweringQuality -> host.preparingMessage
    host.state.bufferingSlow || long -> host.slowMessage
    else -> host.reachWait
}

internal fun progressNotSaved(reason: String): String = tr("Could not save progress: {reason}", "reason" to reason)
