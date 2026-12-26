/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
// Generated from spec/design/tokens.json; run spec/design/generate-kotlin.py.
@file:Suppress("ktlint")

package app.pictureshow.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours of one theme. White means "here" or "go"; amber means "yours". */
class LookColors(
    val page: Color,
    val panel: Color,
    val raised: Color,
    val text: Color,
    val second: Color,
    val quiet: Color,
    val amber: Color,
    val onAmber: Color,
    val error: Color,
    val main: Color,
    val onMain: Color,
    val quietButton: Color,
    val overPicture: Color,
    val fieldEdge: Color,
    val focus: Color,
    val onFocus: Color,
    val keyboardRing: Color,
    val track: Color,
    val switchOffKnob: Color,
    val badge: Color,
    val mouseDim: Color,
    val mouseMore: Color,
    val sheetDim: Color,
    val shadow: Color,
)

/** A logo is scaled to [area] square units, then held inside the largest size and above the smallest height. */
class LogoFit(val area: Float, val maxWidth: Dp, val maxHeight: Dp, val minHeight: Dp)

val DarkLook = LookColors(
    page = Color(0xFF10131C),
    panel = Color(0xFF1B2030),
    raised = Color(0xFF272D40),
    text = Color(0xFFF3F4F8),
    second = Color(0xFFBFC5D4),
    quiet = Color(0xFF8E95A8),
    amber = Color(0xFFFFB547),
    onAmber = Color(0xFF10131C),
    error = Color(0xFFFFB4A8),
    main = Color(0xFFFFFFFF),
    onMain = Color(0xFF10131C),
    quietButton = Color(0x29FFFFFF),
    overPicture = Color(0xB810131C),
    fieldEdge = Color(0xFF8E95A8),
    focus = Color(0xFFFFFFFF),
    onFocus = Color(0xFF10131C),
    keyboardRing = Color(0xFFFFFFFF),
    track = Color(0x40FFFFFF),
    switchOffKnob = Color(0xFFBFC5D4),
    badge = Color(0xD910131C),
    mouseDim = Color(0x4C000000),
    mouseMore = Color(0xCC10131C),
    sheetDim = Color(0x80000000),
    shadow = Color(0x80000000),
)

val LightLook = LookColors(
    page = Color(0xFFF7F6FB),
    panel = Color(0xFFFFFFFF),
    raised = Color(0xFFE4E5EE),
    text = Color(0xFF10131C),
    second = Color(0xFF434A5C),
    quiet = Color(0xFF5E6578),
    amber = Color(0xFF8A5300),
    onAmber = Color(0xFFFFFFFF),
    error = Color(0xFFA3291C),
    main = Color(0xFF10131C),
    onMain = Color(0xFFFFFFFF),
    quietButton = Color(0x1A10131C),
    overPicture = Color(0xCCF7F6FB),
    fieldEdge = Color(0xFF5E6578),
    focus = Color(0xFF10131C),
    onFocus = Color(0xFFFFFFFF),
    keyboardRing = Color(0xFF10131C),
    track = Color(0x3810131C),
    switchOffKnob = Color(0xFFFFFFFF),
    badge = Color(0xE0F7F6FB),
    mouseDim = Color(0x4C000000),
    mouseMore = Color(0xD9F7F6FB),
    sheetDim = Color(0x66000000),
    shadow = Color(0x40000000),
)

/** Over video, in both themes. */
object PlayerLook {
    /** The player's shades are black, so a film's black bars stay black */
    val shade = Color(0xFF000000)
    val text = Color(0xFFF3F4F8)
    val played = Color(0xFFFFB547)
    val loaded = Color(0x73FFFFFF)
    val rest = Color(0x40FFFFFF)
    val knob = Color(0xFFFFFFFF)
}

/** Television: a 960 x 540 screen. */
object TvLook {
    val pictureRadius = 8.dp
    /** Panels, fields, and the top of a phone sheet */
    val panelRadius = 12.dp
    val margin = 48.dp
    val marginBesideMenu = 96.dp
    /** Also the bottom */
    val marginTop = 27.dp
    val cardGap = 16.dp
    val headingToCards = 12.dp
    val rowToRow = 24.dp
    /** Picture to its title; the focus ring needs it on TV */
    val captionGap = 10.dp
    /** Overview */
    val textWidth = 400.dp
    val buttonHeight = 40.dp
    val buttonPadding = 20.dp
    val buttonIcon = 16.dp
    val buttonIconGap = 8.dp
    val roundButton = 40.dp
    /** One round button with its label */
    val roundButtonCell = 68.dp
    val roundButtonLabelGap = 6.dp
    val pillHeight = 32.dp
    val tabHeight = 32.dp
    /** The amber line under a chosen tab */
    val chosenBar = 2.dp
    val wideCardWidth = 192.dp
    val wideCardHeight = 108.dp
    val posterWidth = 124.dp
    val posterHeight = 186.dp
    val libraryPosterWidth = 128.dp
    val squareWidth = 128.dp
    val personWidth = 88.dp
    val badge = 20.dp
    val badgeRing = 2.dp
    val badgeInset = 4.dp
    val badgeTick = 14.dp
    val badgeCountPadding = 6.dp
    val progressHeight = 3.dp
    val progressInset = 6.dp
    val progressShadeHeight = 36.dp
    val fieldHeight = 48.dp
    val sheetWidth = 320.dp
    val sheetPadding = 24.dp
    val sheetRow = 44.dp
    val settingsRow = 44.dp
    val switchWidth = 36.dp
    val switchHeight = 20.dp
    val switchKnob = 14.dp
    val seekBar = 4.dp
    val seekBarActive = 6.dp
    val seekKnob = 14.dp
    val chapterGap = 2.dp
    /** Drop every gap when a chapter would be narrower */
    val chapterMinimum = 12.dp
    val seekPreviewWidth = 192.dp
    val seekPreviewHeight = 108.dp
    val menuOpen = 200.dp
    val menuClosed = 68.dp
    val menuRow = 36.dp
    val menuIcon = 18.dp
    val emptyIcon = 48.dp
    val focusCardScale = 1.05f
    val focusRingWidth = 2.dp
    val focusRingGap = 2.dp
    val focusShadowOffset = 8.dp
    val focusShadowBlur = 20.dp
    /** Trim the empty edge first. The area wins until a maximum is met */
    val logo = LogoFit(16000f, 320.dp, 90.dp, 36.dp)
    val homeLogo = LogoFit(16000f, 320.dp, 75.dp, 36.dp)
}

/** Title and page name take the Fraunces family from the theme. */
object TvType {
    /** A title that has no logo; two lines at most */
    val title = TextStyle(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val pageName = TextStyle(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val rowHeading = TextStyle(fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    /** Overviews and settings rows */
    val body = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight(400), letterSpacing = 0.sp)
    val button = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** Also tabs, pills and the TV menu */
    val cardTitle = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** The facts line: year, length, rating */
    val facts = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
    /** Second line of a card, badges, labels under round buttons */
    val small = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
    /** A sign-in code read across a room; nothing else is this size */
    val code = TextStyle(fontSize = 64.sp, lineHeight = 72.sp, fontWeight = FontWeight(600), letterSpacing = 6.sp)
}

/** Phone, and a tablet's type and targets. */
object TouchLook {
    val pictureRadius = 10.dp
    /** Panels, fields, and the top of a phone sheet */
    val panelRadius = 16.dp
    val margin = 16.dp
    val cardGap = 12.dp
    val headingToCards = 12.dp
    val rowToRow = 32.dp
    /** Picture to its title; the focus ring needs it on TV */
    val captionGap = 8.dp
    val buttonHeight = 48.dp
    val buttonPadding = 24.dp
    val buttonIcon = 20.dp
    val buttonIconGap = 8.dp
    val roundButton = 48.dp
    val roundButtonLabelGap = 8.dp
    val circleOverPicture = 40.dp
    val pillHeight = 36.dp
    val tabHeight = 40.dp
    /** The amber line under a chosen tab */
    val chosenBar = 2.dp
    val wideCardWidth = 260.dp
    val wideCardHeight = 146.dp
    val posterWidth = 120.dp
    val posterHeight = 180.dp
    val libraryPosterWidth = 118.dp
    val squareWidth = 148.dp
    val personWidth = 88.dp
    val badge = 24.dp
    val badgeRing = 2.dp
    val badgeInset = 8.dp
    val badgeTick = 16.dp
    val badgeCountPadding = 8.dp
    val progressHeight = 4.dp
    val progressInset = 8.dp
    val progressShadeHeight = 44.dp
    val fieldHeight = 56.dp
    val searchFieldHeight = 52.dp
    val sheetPadding = 16.dp
    val sheetRow = 52.dp
    val settingsRow = 56.dp
    val switchWidth = 48.dp
    val switchHeight = 28.dp
    val switchKnob = 20.dp
    val seekBar = 4.dp
    val seekBarActive = 8.dp
    val seekKnob = 16.dp
    val chapterGap = 2.dp
    /** Drop every gap when a chapter would be narrower */
    val chapterMinimum = 24.dp
    val seekPreviewWidth = 200.dp
    val seekPreviewHeight = 112.dp
    val barHeight = 80.dp
    val barIcon = 24.dp
    val emptyIcon = 56.dp
    val minimumTargetHeight = 48.dp
    val logo = LogoFit(14000f, 280.dp, 96.dp, 0.dp)
    val tabletMargin = 24.dp
}

/** Title and page name take the Fraunces family from the theme. */
object TouchType {
    /** A title that has no logo; two lines at most */
    val title = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val pageName = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val rowHeading = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    /** Overviews and settings rows */
    val body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight(400), letterSpacing = 0.sp)
    val button = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** Also tabs, pills and the TV menu */
    val cardTitle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** The facts line: year, length, rating */
    val facts = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
    /** Second line of a card, badges, labels under round buttons */
    val small = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
}

/** Desktop windows, and a tablet's title page. */
object WideLook {
    val pictureRadius = 10.dp
    /** Panels, fields, and the top of a phone sheet */
    val panelRadius = 16.dp
    val margin = 32.dp
    val marginBesideMenu = 104.dp
    val cardGap = 16.dp
    val headingToCards = 12.dp
    val rowToRow = 32.dp
    /** Picture to its title; the focus ring needs it on TV */
    val captionGap = 8.dp
    /** Overview; tablet too */
    val textWidth = 560.dp
    val buttonHeight = 48.dp
    val buttonPadding = 24.dp
    val buttonIcon = 20.dp
    val buttonIconGap = 8.dp
    /** Tablet too; a phone's is the full width */
    val mainButtonMinimumWidth = 200.dp
    val roundButton = 48.dp
    /** One round button with its label */
    val roundButtonCell = 80.dp
    val roundButtonLabelGap = 8.dp
    val pillHeight = 36.dp
    val tabHeight = 40.dp
    /** The amber line under a chosen tab */
    val chosenBar = 2.dp
    val wideCardWidth = 240.dp
    val wideCardHeight = 135.dp
    val posterWidth = 152.dp
    val posterHeight = 228.dp
    val libraryPosterWidth = 152.dp
    val squareWidth = 152.dp
    val personWidth = 104.dp
    val badge = 24.dp
    val badgeRing = 2.dp
    val badgeInset = 8.dp
    val badgeTick = 16.dp
    val badgeCountPadding = 8.dp
    val progressHeight = 4.dp
    val progressInset = 8.dp
    val progressShadeHeight = 44.dp
    val fieldHeight = 48.dp
    val sheetWidth = 400.dp
    val sheetPadding = 24.dp
    val sheetRow = 48.dp
    val settingsRow = 48.dp
    val switchWidth = 48.dp
    val switchHeight = 28.dp
    val switchKnob = 20.dp
    val seekBar = 4.dp
    val seekBarActive = 8.dp
    val seekKnob = 16.dp
    val chapterGap = 2.dp
    /** Drop every gap when a chapter would be narrower */
    val chapterMinimum = 24.dp
    val seekPreviewWidth = 200.dp
    val seekPreviewHeight = 112.dp
    val emptyIcon = 56.dp
    /** Exact centre of the picture; 40 on a card under 130 wide */
    val mousePlay = 48.dp
    val mousePlaySmall = 40.dp
    /** Box of the play_arrow symbol */
    val mousePlayIcon = 28.dp
    val mouseMore = 32.dp
    val mouseMoreIcon = 18.dp
    /** 16 from the foot when there is a progress line */
    val mouseMoreInset = 8.dp
    /** Tablet too */
    val logo = LogoFit(32000f, 440.dp, 130.dp, 0.dp)
}

/** Title and page name take the Fraunces family from the theme. */
object WideType {
    /** A title that has no logo; two lines at most */
    val title = TextStyle(fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val pageName = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    val rowHeading = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight(700), letterSpacing = 0.sp)
    /** Overviews and settings rows */
    val body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight(400), letterSpacing = 0.sp)
    val button = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** Also tabs, pills and the TV menu */
    val cardTitle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), letterSpacing = 0.sp)
    /** The facts line: year, length, rating */
    val facts = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
    /** Second line of a card, badges, labels under round buttons */
    val small = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(500), letterSpacing = 0.sp)
}

/** Milliseconds, one curve. */
object Motion {
    val focusIn = 140
    val focusOut = 180
    val press = 90
    val pressScale = 0.97f
    /** Every movement */
    val curve = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val page = 240
    val pageRise = 12.dp
    val hero = 400
    val sheetIn = 240
    val sheetOut = 180
    val controlsIn = 160
    val controlsOut = 280
    /** Phone and web */
    val posterToPage = 320
    val hover = 120
    /** Added to a button under the mouse */
    val hoverFill = 0.06f
    /** Less motion: a fade this long, no movement, growth or sweep */
    val reduced = 120
}

/** Milliseconds. */
object Loading {
    /** Show nothing before this */
    val delay = 150
    val sweep = 1400
    val fade = 200
}

/** Page colour over a picture, 0 to 1. */
object Shade {
    val leftEdge = 0.88f
    val leftMinimum = 0.3f
    val leftMaximum = 0.66f
    /** Share of the width from the end of the text to nothing */
    val leftFade = 0.2f
    /** [position, strength] down the picture; every shade is the page colour */
    val bottomTitle = listOf(0.45f to 0f, 1f to 1f)
    /** Under a name written out over a phone's picture, up to three lines of it: large text holds 3:1 on any picture, in both themes */
    val bottomName = listOf(0.3f to 0f, 0.55f to 0.5f, 0.8f to 0.85f, 1f to 1f)
    val bottomHome = listOf(0.35f to 0f, 0.68f to 0.8f, 0.84f to 1f)
    val bottomShow = listOf(0.35f to 0f, 0.72f to 0.85f, 0.95f to 1f)
    /** Top right corner, a quarter ellipse 40% wide and 30% tall: full to 35% of its radius, then to nothing */
    val clock = 0.6f
    /** At the top edge, to nothing at shade.touch.topHeight */
    val touchTop = 0.85f
    val touchTopHeight = 112.dp
    /** The picture behind a title page once its rows have scrolled over it */
    val titleUnderRows = 0.8f
    /** Against the brightest fiftieth of what is behind the text */
    val minimumTextContrast = 4.5f
}
