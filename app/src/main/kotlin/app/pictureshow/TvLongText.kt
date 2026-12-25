/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import kotlinx.coroutines.launch

/**
 * CAT-41: a page's text, at most [maxLines] of it. Only one that is cut takes the remote: it lights up like the other things
 * OK works on, and OK opens it whole in a side sheet under [title]. One that fits is plain text the remote passes over.
 */
@Composable
internal fun TvLongText(
    text: String,
    title: String,
    maxLines: Int,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    focus: FocusRequester = remember { FocusRequester() },
    onCut: (Boolean) -> Unit = {},
    onFocused: (Boolean) -> Unit = {}
) {
    var cut by remember(text, maxLines) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var open by rememberSaveable(text) { mutableStateOf(false) }
    Box(
        modifier.focusRequester(focus).onFocusChanged {
            if (focused != it.isFocused) {
                focused = it.isFocused
                onFocused(it.isFocused)
            }
        }.drawBehind {
            if (!focused) return@drawBehind
            // Drawn around the text, which stays exactly where it was.
            val out = Offset(LongTextOutset.toPx(), LongTextOutset.toPx() * .6f)
            val size = Size(size.width + out.x * 2, size.height + out.y * 2)
            val corner = CornerRadius(10.dp.toPx())
            drawRoundRect(DarkLook.quietButton, -out, size, corner)
            drawRoundRect(Color.White, -out, size, corner, Stroke(2.dp.toPx()))
        }.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = cut,
            onClickLabel = tr("Read all of it"),
            role = Role.Button
        ) { open = true }.testTag("long-text")
    ) {
        Text(
            text,
            color = if (focused) DarkLook.focus else color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { cut = it.hasVisualOverflow }
        )
    }
    SideEffect { onCut(cut) }
    if (open) TvLongTextSheet(text, title) { open = false }
}

private val LongTextOutset = 12.dp

/** The whole text. Up and Down move through it a part at a time; Back (or OK, which opened it) closes it. */
@Composable
private fun TvLongTextSheet(text: String, title: String, onClose: () -> Unit) {
    PlayerPanel(title, onClose, scrollable = false, overPage = true) {
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            focus.requestIfAttached()
        }
        Column(
            Modifier.tvSheetSurface(TV_INFO_SHEET_WIDTH).padding(start = 32.dp, end = 32.dp, top = 36.dp).testTag("long-text:sheet"),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            Box(
                Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                    val step = when (it.key) {
                        Key.DirectionDown -> 1
                        Key.DirectionUp -> -1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (it.type == KeyEventType.KeyDown) {
                        scope.launch { scroll.animateScrollBy(step * scroll.viewportSize * LONG_TEXT_STEP) }
                    }
                    true
                }.clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = tr("Close")) { close(onClose) }
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // The text fades out where more of it follows.
                        val fade = LongTextFade.toPx()
                        if (scroll.canScrollBackward) {
                            drawRect(
                                Brush.verticalGradient(0f to Color.Transparent, fade / size.height to Color.Black),
                                blendMode = BlendMode.DstIn
                            )
                        }
                        if (scroll.canScrollForward) {
                            drawRect(
                                Brush.verticalGradient(1f - fade / size.height to Color.Black, 1f to Color.Transparent),
                                blendMode = BlendMode.DstIn
                            )
                        }
                    }
                    .verticalScroll(scroll)
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkLook.second,
                    modifier = Modifier.padding(bottom = 36.dp).testTag("long-text:whole")
                )
            }
        }
    }
}

private val LongTextFade = 48.dp
private const val LONG_TEXT_STEP = .6f
