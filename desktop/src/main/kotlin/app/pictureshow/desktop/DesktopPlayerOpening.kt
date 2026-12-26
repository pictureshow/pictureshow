/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.episodeCode
import app.pictureshow.core.tr
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.PlayerLook
import kotlinx.coroutines.delay

private const val SLOW_AFTER_MS = 10_000L

/**
 * Between Play and the first picture: the title's own picture, darkened, its logo in the middle and a thin moving bar.
 * [why] is said only when there is something to say, such as that the server has to convert. After ten seconds it offers
 * to try again or go back. In a [small] window there is room for the picture and the bar alone.
 */
@Composable
internal fun PlayerOpening(account: Account?, item: MediaItem?, why: String?, small: Boolean, c: DesktopController, at: Double? = null, waited: Boolean = false) {
    var tries by remember(item?.id) { mutableStateOf(0) }
    var slow by remember(item?.id, tries, waited) { mutableStateOf(waited) }
    LaunchedEffect(item?.id, tries) { delay(SLOW_AFTER_MS); slow = true }
    Box(Modifier.fillMaxSize().background(Color.Black).semantics { contentDescription = tr("Loading") }, contentAlignment = Alignment.Center) {
        if (account != null && item != null) {
            DesktopHomeBackdrop(account, item, Modifier.fillMaxSize(), PictureAlignment)
            Box(Modifier.fillMaxSize().background(PlayerLook.shade.copy(alpha = .6f)))
            // A picture can have lettering of its own; behind ours it goes dark.
            Box(Modifier.fillMaxSize().drawBehind {
                val round = size.minDimension * .55f
                scale(1.7f, 1f) { drawCircle(Brush.radialGradient(0f to PlayerLook.shade.copy(alpha = .75f), .55f to PlayerLook.shade.copy(alpha = .5f), 1f to Color.Transparent, center = center, radius = round), round) }
            })
        }
        Column(Modifier.widthIn(max = 560.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (account != null && item != null && !small) {
                DesktopTitleArt(account, item, item.seriesName ?: item.name, alignment = Alignment.BottomCenter)
                if (item.type == "Episode") Text(listOfNotNull(episodeCode(item), item.name).joinToString(" · "), Modifier.padding(top = 12.dp), color = PlayerLook.text,
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(32.dp))
            }
            MovingLine()
            // The rest hangs below, so the logo and the line stay where they are when it comes.
            Column(Modifier.height(if (small) 0.dp else 120.dp).padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!small) {
                    val words = why?.takeIf { it != OPENING_VIDEO } ?: tr("This is taking a while").takeIf { slow } ?: at?.let {
                        // For translators: where the video will start playing, e.g. "From 12:34".
                        tr("From {time}", "time" to clock(it))
                    }
                    if (words != null) Text(words, Modifier.evenLines().semantics { liveRegion = LiveRegionMode.Polite }, color = PlayerLook.text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    if (slow) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val first = remember { FocusRequester() }
                        MainButton(tr("Try again"), app.pictureshow.tvIcon("restart"), Modifier.focusRequester(first).probe("opening-retry")) { tries++; c.retryPlayback(stuck = true) }
                        QuietButton({ c.stopPlayback() }, Modifier.height(app.pictureshow.ui.WideLook.buttonHeight).controlFocus().probe("opening-back"), overArt = true) { Text(tr("Go back")) }
                        LaunchedEffect(Unit) { withFrameNanos { }; if (DesktopInputMode.keyboard) runCatching { first.requestFocus() } }
                    }
                }
            }
        }
    }
}

@Composable
private fun MovingLine() {
    val still = LocalLessMotion.current
    // Not shown: animation label.
    val run = rememberInfiniteTransition(label = "Opening")
    // Not shown: animation label.
    val at by run.animateFloat(0f, 1f, infiniteRepeatable(tween(if (still) 1_800 else 1_100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "Opening line")
    Canvas(Modifier.width(180.dp).height(3.dp)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(PlayerLook.rest, cornerRadius = round)
        // With less motion it breathes in its place.
        if (still) drawRoundRect(PlayerLook.played.copy(alpha = .3f + .7f * at), cornerRadius = round)
        else drawRoundRect(PlayerLook.played, Offset(size.width * .66f * at, 0f), Size(size.width * .34f, size.height), round)
    }
}

/** PLAY-36: a trailer before the film. Space or a click pauses it; the button, which has the keyboard, goes on to the film. */
@Composable
internal fun TrailerPage(trailer: DesktopTrailer, state: DesktopState, mini: Boolean, c: DesktopController, overFilm: Boolean) {
    if (!trailer.ready) PlayerOpening(state.account, state.openingItem, null, mini, c)
    val skip = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().then(if (trailer.ready) Modifier.background(if (overFilm) TouchableGlass else Color.Black) else Modifier)
        .pointerInput(Unit) { detectTapGestures { c.toggleTrailer() } }) {
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, PlayerLook.shade.copy(alpha = .75f)))).padding(if (mini) 12.dp else 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (!mini) {
                    // For translators: before a film; which of several trailers is playing.
                    val which = if (trailer.count > 1) tr("Trailer {n} of {total}", "n" to trailer.number, "total" to trailer.count) else tr("Trailer")
                    Text(if (trailer.paused) "$which · ${tr("Paused")}" else which, color = PlayerLook.text, style = MaterialTheme.typography.bodyMedium)
                    Text(trailer.item.name, color = PlayerLook.text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            MainButton(tr("Skip to the film"), null, Modifier.focusRequester(skip).probe("trailer-skip")) { c.skipTrailers() }
        }
    }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { skip.requestFocus() } }
}
