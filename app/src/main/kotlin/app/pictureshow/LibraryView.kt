/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.pictureshow.core.PosterSize
import app.pictureshow.core.tr
import app.pictureshow.ui.look.AssistChip

/** BROWSE-11: the shapes a library can be drawn in. */
private enum class LibraryLook(val tag: String) {
    Posters("posters"),
    Wide("wide"),
    List("list");

    val label: String get() = when (this) {
        // For translators: how a library is drawn: as film posters, as wide pictures or as a list of names.
        Posters -> tr("Posters")
        Wide -> tr("Wide pictures")
        // For translators: how a library is drawn: a list of names rather than pictures.
        List -> tr("List")
    }
}

private val LibraryView.look get() = when {
    list -> LibraryLook.List
    wide -> LibraryLook.Wide
    else -> LibraryLook.Posters
}

internal val LibraryView.spoken: String get() = look.label

private fun LibraryView.drawn(look: LibraryLook) = copy(list = look == LibraryLook.List, wide = look == LibraryLook.Wide)

/** How much wider or narrower than usual the smallest card may be, which decides how many fit across. */
internal val PosterSize.scale: Float get() = when (this) {
    PosterSize.Small -> 0.74f
    PosterSize.Medium -> 1f
    PosterSize.Large -> 1.45f
}

private val PosterSize.label: String get() = when (this) {
    PosterSize.Small -> tr("Small")
    PosterSize.Medium -> tr("Medium")
    PosterSize.Large -> tr("Large")
}

@Composable
internal fun TouchLibraryViewMenu(view: LibraryView, change: (LibraryView) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(tr("View")) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("touch:display").semantics {
                contentDescription = tr("View: {look}", "look" to view.spoken)
            },
            leadingIcon = { Icon(touchActionIcon(if (view.list) "list" else "grid"), null, Modifier.size(18.dp)) }
        )
        DropdownMenu(open, { open = false }) {
            LibraryLook.entries.forEach { look ->
                ViewOption(look.label, look == view.look, "touch:view:${look.tag}") { change(view.drawn(look)) }
            }
            if (!view.list) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    tr("Size"),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                PosterSize.entries.forEach { size ->
                    ViewOption(size.label, size == view.size, "touch:view:${size.name.lowercase()}") { change(view.copy(size = size)) }
                }
            }
        }
    }
}

/** The menu stays open: the library behind it changes at once, so sizes can be compared. */
@Composable
private fun ViewOption(label: String, selected: Boolean, tag: String, pick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = pick,
        trailingIcon = if (selected) ({ Icon(touchActionIcon("check"), null, Modifier.size(18.dp)) }) else null,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag).semantics {
            role = Role.RadioButton
            stateDescription = if (selected) tr("Selected") else ""
        }
    )
}

@Composable
internal fun TvLibraryViewPanel(view: LibraryView, change: (LibraryView) -> Unit, close: () -> Unit) {
    val first = remember { FocusRequester() }
    TvSettingsPanel(tr("View"), close, first) {
        LibraryLook.entries.forEach { look ->
            val chosen = look == view.look
            TvViewOption(look.label, chosen, "view:${look.tag}", if (chosen) Modifier.focusRequester(first) else Modifier) {
                change(view.drawn(look))
            }
        }
        if (!view.list) {
            TvSettingsSectionHeader(tr("Size"))
            PosterSize.entries.forEach { size ->
                TvViewOption(size.label, size == view.size, "view:${size.name.lowercase()}") { change(view.copy(size = size)) }
            }
        }
    }
}

@Composable
private fun TvViewOption(label: String, selected: Boolean, tag: String, modifier: Modifier = Modifier, pick: () -> Unit) {
    TvSettingsRow(
        label,
        null,
        modifier.testTag(tag).semantics { role = Role.RadioButton },
        selected = selected,
        onClick = pick,
        trailing = { TvSettingsRadioIndicator(selected) }
    )
}
