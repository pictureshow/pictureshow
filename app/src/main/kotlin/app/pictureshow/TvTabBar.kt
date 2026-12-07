/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

/** One tab in [TvTabBar]. */
internal data class TvTabItem<T>(val value: T, val label: String, val tag: String)

/**
 * System fix 3: one shared TV tab bar used by the Library header, Music and Live TV.
 *
 * Tabs sit in a horizontally scrollable [Row] so every tab stays composed and focusable (including wide tab sets
 * like Music's Favorites tab), padded so the focus scale never clips at the container edge. Entering the row from
 * below lands on the currently selected tab.
 */
@Composable
internal fun <T> TvTabBar(
    tabs: List<TvTabItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    focus: Map<T, FocusRequester> = remember(tabs) { tabs.associate { it.value to FocusRequester() } },
    selectOnFocus: Boolean = true,
    rowTag: String? = null,
    inactiveContentColor: Color = CatalogMuted,
    verticalPadding: Dp = 4.dp,
    /** Inset of the first and last tab inside the bar (and its scroll). */
    horizontalPadding: Dp = 6.dp,
    /** Fades the edge that has more tabs past it, so a partly shown tab reads as "more", not as a cut. */
    fadeEdges: Boolean = false
) {
    val scroll = rememberScrollState()
    val minHeight = (36 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Row(
        modifier = modifier
            .then(if (rowTag != null) Modifier.testTag(rowTag) else Modifier)
            .focusProperties { onEnter = { focus[selected]?.requestFocus() } }
            .focusGroup()
            .then(if (fadeEdges) Modifier.scrollEdgeFade(scroll) else Modifier)
            .horizontalScroll(scroll)
            // Padding holds the 1.04x focus scale clear of the scroll viewport's edges (View 27).
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            val isSelected = tab.value == selected
            var focused by remember { mutableStateOf(false) }
            val textColor = when {
                focused -> Color(0xFF10131C)
                isSelected -> Color.White
                else -> inactiveContentColor
            }
            Surface(
                onClick = { onSelect(tab.value) },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isSelected) Color(0x29FFFFFF) else Color.Transparent,
                    contentColor = if (isSelected) Color.White else inactiveContentColor,
                    focusedContainerColor = Color(0xFFF1F3F8),
                    focusedContentColor = Color(0xFF10131C),
                    pressedContainerColor = Color(0xFFDADFEA),
                    pressedContentColor = Color(0xFF10131C)
                ),
                modifier = Modifier
                    .heightIn(min = minHeight)
                    .then(focus[tab.value]?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused && selectOnFocus && !isSelected) onSelect(tab.value)
                    }
                    .testTag(tab.tag)
                    .semantics {
                        role = Role.Tab
                        this.selected = isSelected
                        stateDescription = if (isSelected) "Selected" else ""
                    }
            ) {
                Box(
                    Modifier.heightIn(min = minHeight).padding(horizontal = 16.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        tab.label,
                        maxLines = 1,
                        color = textColor,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

private val TabEdgeFade = 32.dp

/** Masks [TabEdgeFade] at whichever end of a horizontal scroll has more content beyond it. */
private fun Modifier.scrollEdgeFade(scroll: ScrollState): Modifier =
    graphicsLayer {
        // Offscreen only while an edge fades; tabs that fit draw without the extra layer.
        compositingStrategy = if (scroll.canScrollForward || scroll.canScrollBackward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        val fade = TabEdgeFade.toPx().coerceAtMost(size.width / 2f)
        if (scroll.canScrollForward) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
                blendMode = BlendMode.DstIn
            )
        }
        if (scroll.canScrollBackward) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
                blendMode = BlendMode.DstIn
            )
        }
    }
