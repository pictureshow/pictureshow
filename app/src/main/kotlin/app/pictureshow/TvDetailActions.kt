/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.MediaItem

internal val DETAIL_PILL_HEIGHT = 52.dp

internal val DETAIL_ICON_CIRCLE_SIZE = 48.dp

/** An icon action's width at 1x type; it grows with larger system type ([forDetailFontScale]) so no caption word is cut. */
internal val DETAIL_ICON_SLOT_WIDTH = 76.dp
internal val DETAIL_ICON_TOP_OFFSET = 2.dp

/** How wide an icon action may grow to keep its caption on one line. */
private val DETAIL_ICON_CAPTION_MAX_WIDTH = 90.dp

/** The primary pill's fixed width on a playback return at 1x type, scaled with larger type ([forDetailFontScale]). */
internal val DETAIL_PRIMARY_STABLE_WIDTH = 216.dp

/** The wide primary pill's (Series "Resume S1 E1 · 7m left") playback-return width at 1x type, scaled like the others. */
internal val DETAIL_PRIMARY_WIDE_STABLE_WIDTH = 300.dp

/**
 * Play from start's playback-return width at 1x type: wide enough for the label with its icon, where 180 dp cut it to
 * "Play from st…" (F1, series-detail-resume.jpg). Scaled with larger type ([forDetailFontScale]).
 */
internal val DETAIL_FROM_START_STABLE_WIDTH = 200.dp

// Stable (playback-return) rows keep their reserves and icon slots, so the gaps between them carry the difference.
// At 960 dp wide with 48 dp margins the room is 864 dp: at 1x type 216 + 200 + 5 * 76 + 6 * 10 = 856 keeps seven
// actions on one row, where 12 dp gaps (868) wrapped Mark watched. Only the stable layout narrows; first open keeps
// 12 dp. Larger type scales the reserves and slots, so at 1.3x the row wraps (CAT-05 allows it there).
internal val DETAIL_STABLE_ROW_GAP = 10.dp

/**
 * A width sized for a label at 1x type, grown by the system font scale (never shrunk below 1x). Text grows at most
 * linearly with the scale, so a label that fits at 1x still fits, and the width stays fixed while the label changes
 * (CAT-08).
 */
@Composable
internal fun Dp.forDetailFontScale(): Dp = this * LocalDensity.current.fontScale.coerceAtLeast(1f)

/**
 * CAT-05/06: prominent filled primary pill (Play / Resume / Play S1 E1) or secondary translucent glass pill
 * (Play from start) that sits beside it when there is progress.
 */
@Composable
internal fun DetailPillButton(
    label: String,
    icon: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
    stableWidth: Dp? = null,
    maxWidth: Dp = 360.dp,
    /** CAT-05b: the Resume pill's watched fraction, drawn as a thin bar under the label; null draws none. */
    progress: Float? = null,
    /** A press is queued behind a read: a small spinner stands in for the icon, the label stays as it is. */
    working: Boolean = false
) {
    val pillHeight = with(LocalDensity.current) { maxOf(DETAIL_PILL_HEIGHT, 44.sp.toDp()) }
    val reservedWidth = stableWidth?.forDetailFontScale()
    // A playback return reserves its width so "Play" becoming "Resume from 32:41" doesn't move the row, but the reserve
    // is a floor, not a cage: a longer label grows the pill to its natural size (up to [maxWidth]) instead of being cut
    // to "Resume from 32:…" with room to spare (play-through tv18, tv31).
    val sizeModifier = if (reservedWidth != null) {
        Modifier.widthIn(min = reservedWidth, max = maxWidth.forDetailFontScale()).height(pillHeight)
    } else {
        Modifier.widthIn(min = if (primary) 132.dp else 148.dp, max = maxWidth.forDetailFontScale()).heightIn(min = pillHeight)
    }
    val border = if (primary) {
        ButtonDefaults.border()
    } else {
        ButtonDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x47FFFFFF)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(1.dp, Color.White), shape = CircleShape),
            disabledBorder = Border(BorderStroke(1.dp, Color(0x26FFFFFF)), shape = CircleShape)
        )
    }
    // Detail pills don't grow on focus (judgement r6, 50): the white fill marks it, and a ~300 dp pill grown even 6% ran
    // over its neighbour 12 dp away. Like the rail, they keep their resting bounds whatever the label.
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.then(sizeModifier),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = detailPillColors(primary),
        border = border,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
    ) {
        if (reservedWidth != null) {
            // Icon and label sit together, centred, as on first open; the label takes all the width after the icon.
            Box(
                // IntrinsicSize.Max: the progress bar fills the width the label sets rather than stretching the pill.
                Modifier.widthIn(min = reservedWidth - 40.dp).width(IntrinsicSize.Max).height(pillHeight - 20.dp),
                contentAlignment = Alignment.Center
            ) {
                progress?.let { PillProgress(it, 26.dp, Modifier.align(Alignment.BottomCenter).offset(y = 5.dp)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    PillIcon(icon, working)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        label,
                        modifier = labelModifier,
                        textAlign = TextAlign.Center,
                        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Box(Modifier.heightIn(min = pillHeight - 20.dp).width(IntrinsicSize.Max), contentAlignment = Alignment.Center) {
                progress?.let { PillProgress(it, 0.dp, Modifier.align(Alignment.BottomCenter).offset(y = 5.dp)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    PillIcon(icon, working)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        label,
                        modifier = labelModifier,
                        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PillIcon(icon: String, working: Boolean) {
    if (working) {
        androidx.compose.material3.CircularProgressIndicator(
            modifier = Modifier.size(20.dp).padding(2.dp),
            color = androidx.tv.material3.LocalContentColor.current,
            strokeWidth = 2.dp
        )
    } else {
        Icon(tvIcon(icon), contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/**
 * CAT-05/06: compact round icon button with a centered caption below for secondary detail actions
 * (Favorite, Download, Find subtitles, Trailer, Mark watched). A slot width and two-line caption height that are fixed
 * for the current font scale keep sibling positions stable across label and state changes.
 */
@Composable
internal fun DetailIconActionButton(
    label: String,
    icon: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
    active: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val accessible = rememberAssistiveServiceInUse()
    val captionHeight = with(LocalDensity.current) { 36.sp.toDp() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button },
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFD5DAE8),
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = Color.White,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x80E8EBF2)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (accessible) 1f else 1.06f)
    ) {
        Column(
            // A slot widens a little for a caption that would otherwise wrap ("Mark unwatched" went to two lines, out of
            // line with its neighbours); a longer one still wraps at the widest slot.
            modifier = Modifier.widthIn(
                min = DETAIL_ICON_SLOT_WIDTH.forDetailFontScale(),
                max = DETAIL_ICON_CAPTION_MAX_WIDTH.forDetailFontScale()
            ).width(IntrinsicSize.Max).padding(top = DETAIL_ICON_TOP_OFFSET),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val circleBg = when {
                !enabled -> Color(0x59141824)
                focused -> Color.White
                active -> Color(0x40FFFFFF)
                else -> Color(0xB3141824)
            }
            val circleBorder = when {
                !enabled -> Color(0x26FFFFFF)
                focused -> Color.White
                active -> Color(0x88FFFFFF)
                else -> Color(0x47FFFFFF)
            }
            val iconTint = when {
                !enabled -> Color(0x73E8EBF2)
                focused -> Color(0xFF10131C)
                active -> Color.White
                else -> Color(0xFFF0F3FA)
            }
            Box(
                modifier = Modifier
                    .size(DETAIL_ICON_CIRCLE_SIZE)
                    .background(circleBg, CircleShape)
                    .border(1.dp, circleBorder, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(tvIcon(icon), contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
            }
            val captionColor = when {
                !enabled -> Color(0x80E8EBF2)
                focused -> Color.White
                else -> Color(0xFFD5DAE8)
            }
            Box(
                modifier = Modifier.fillMaxWidth().height(captionHeight),
                contentAlignment = Alignment.TopCenter
            ) {
                // The focused caption's weight, unseen, sets the slot's width, so focus doesn't nudge the actions beside it.
                Text(
                    label,
                    modifier = Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.Transparent,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
                Text(
                    label,
                    modifier = labelModifier,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = captionColor,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun detailPillColors(primary: Boolean) = ButtonDefaults.colors(
    containerColor = if (primary) Color(0xFFE6E9F2) else Color(0xB3141824),
    contentColor = if (primary) Color(0xFF10131C) else Color(0xFFF0F3FA),
    focusedContainerColor = Color.White,
    focusedContentColor = Color(0xFF10131C),
    pressedContainerColor = Color(0xFFD5DAE6),
    pressedContentColor = Color(0xFF10131C),
    disabledContainerColor = if (primary) Color(0x33141824) else Color(0x59141824),
    disabledContentColor = Color(0x8CE8EBF2)
)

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
