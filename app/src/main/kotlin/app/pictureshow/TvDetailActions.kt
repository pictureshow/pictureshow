/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import app.pictureshow.core.MediaItem
import app.pictureshow.tv.Button
import app.pictureshow.tv.RoundButton
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.look.CircularProgressIndicator

/** The primary pill's fixed width on a playback return at 1x type, scaled with larger type ([forDetailFontScale]). */
internal val DETAIL_PRIMARY_STABLE_WIDTH = 216.dp

/** The same for a title with nothing to resume. */
internal val DETAIL_PLAY_STABLE_WIDTH = 132.dp

/** The wide primary pill's (Series "Resume S1 E1 · 7m left") playback-return width at 1x type, scaled like the others. */
internal val DETAIL_PRIMARY_WIDE_STABLE_WIDTH = 300.dp

/**
 * A width sized for a label at 1x type, grown by the system font scale (never shrunk below 1x). Text grows at most
 * linearly with the scale, so a label that fits at 1x still fits, and the width stays fixed while the label changes
 * (CAT-08).
 */
@Composable
internal fun Dp.forDetailFontScale(): Dp = this * LocalDensity.current.fontScale.coerceAtLeast(1f)

/**
 * CAT-05: a title page's worded button (Resume, Play, Play S1 E1). It rests like the buttons beside it and is white under
 * the remote, where a page opens. Its label says what is left of a started title, so nothing is drawn in it.
 */
@Composable
internal fun DetailPillButton(
    label: String,
    icon: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
    /** A floor held over a playback return, so "Play" turning into "Resume" doesn't move the row; a longer label grows it. */
    stableWidth: Dp? = null,
    maxWidth: Dp = 360.dp,
    /** A press is queued behind a read: a small spinner stands in for the icon, the label stays as it is. */
    working: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.widthIn(min = stableWidth?.forDetailFontScale() ?: 0.dp, max = maxWidth.forDetailFontScale())
    ) {
        if (working) {
            CircularProgressIndicator(Modifier.size(TvLook.buttonIcon).padding(1.dp), LocalContentColor.current, 2.dp)
        } else {
            Icon(tvIcon(icon), contentDescription = null, modifier = Modifier.size(TvLook.buttonIcon))
        }
        Spacer(Modifier.width(TvLook.buttonIconGap))
        Text(label, modifier = labelModifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What a round button's mark says about the title: nothing yet, a favorite, or seen. */
internal enum class DetailMark { None, Yours, Watched, NotWatched }

/**
 * CAT-05/06: a round button with its label under it (From start, Watched, Favorite, More). Its cell is the same width in
 * every state, so a changed label doesn't move its neighbours.
 */
@Composable
internal fun DetailIconActionButton(
    label: String,
    icon: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
    mark: DetailMark = DetailMark.None,
    /** A press is queued behind a read: a small spinner stands in for the icon. */
    working: Boolean = false
) {
    RoundButton(label, onClick, modifier, labelModifier, enabled) { focused ->
        if (working) {
            CircularProgressIndicator(Modifier.size(18.dp).padding(1.dp), LocalContentColor.current, 2.dp)
            return@RoundButton
        }
        when (mark) {
            DetailMark.Watched -> Box(
                Modifier.size(TvLook.badge).background(if (focused) DarkLook.onFocus else DarkLook.amber, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(tvIcon("check"), null, Modifier.size(TvLook.badgeTick), tint = if (focused) DarkLook.focus else DarkLook.onAmber)
            }
            DetailMark.NotWatched -> Box(Modifier.size(18.dp).border(2.dp, LocalContentColor.current, CircleShape))
            else -> Icon(
                tvIcon(icon),
                contentDescription = null,
                tint = if (mark == DetailMark.Yours && !focused) DarkLook.amber else LocalContentColor.current,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * HOME-21 on Detail after a playback return: the header keeps the item it published (its lines never move above Play),
 * but "Ends at" counts from where the viewer is now. The fresh read (or the session's acknowledged progress) of the same
 * item lends its watch state; the published header lends the rest. 2046 said "Ends at 1:12 AM" from 28:45 after
 * being watched to 32:41 (play-through tv18).
 */
internal fun detailEndsAtItem(published: MediaItem, fresh: MediaItem?): MediaItem =
    if (fresh != null && fresh.id == published.id && fresh.userData != published.userData) {
        published.copy(userData = fresh.userData)
    } else {
        published
    }
