/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/*
 * One set of rows for every settings page: each says what it is and what it's set to, and the remote and the finger get
 * their own controls. Explanations show on phones and tablets only; the TV's rows stay one height.
 */

/** The row that opened another page on the TV, so coming back lands on it. */
internal class SettingsReturn(private val opened: MutableState<String>) {
    var due by mutableStateOf(opened.value.isNotEmpty())
    val tag get() = opened.value

    fun leaving(tag: String) {
        opened.value = tag
    }

    fun back() {
        due = true
    }

    /** While a page is opening or closing the system focuses whatever is left on screen; that isn't the viewer moving. */
    val travelling get() = opened.value.isNotEmpty()

    /** A press means the viewer is here, not on the page that was opened. */
    fun pressed() {
        if (!due) opened.value = ""
    }

    fun landed() {
        due = false
        opened.value = ""
    }
}

@Composable
internal fun rememberSettingsReturn(): SettingsReturn {
    val opened = rememberSaveable { mutableStateOf("") }
    return remember { SettingsReturn(opened) }
}

internal val LocalSettingsReturn = staticCompositionLocalOf<SettingsReturn?> { null }

@Composable
internal fun SettingsHeading(title: String, touch: Boolean) {
    if (touch) {
        androidx.compose.material3.Text(
            title,
            modifier = Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
            style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
            color = androidx.compose.material3.MaterialTheme.colorScheme.primary
        )
    } else {
        TvSettingsSectionHeader(title)
    }
}

@Composable
internal fun SettingsNote(text: String, touch: Boolean) {
    if (touch) {
        androidx.compose.material3.Text(
            text,
            modifier = Modifier.padding(vertical = 8.dp),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        androidx.tv.material3.Text(
            text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun <T> SettingsChoice(
    title: String,
    value: T,
    values: List<T>,
    touch: Boolean,
    label: (T) -> String,
    tag: String = "settings:$title",
    modifier: Modifier = Modifier,
    supporting: String? = null,
    optionSupporting: ((T) -> String?)? = null,
    enabled: Boolean = true,
    change: (T) -> Unit
) {
    if (touch) {
        Box(Modifier.testTag("touch:$tag")) {
            TouchChoice(title, value, values, label, enabled, supporting, optionSupporting, change)
        }
    } else {
        TvSettingsChoiceRow(
            title,
            value,
            values,
            label,
            modifier.testTag(tag),
            supportingText = supporting,
            enabled = enabled,
            optionSupportingText = optionSupporting,
            onSelect = change
        )
    }
}

@Composable
internal fun SettingsToggle(
    title: String,
    value: Boolean,
    touch: Boolean,
    tag: String = "settings:$title",
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    change: (Boolean) -> Unit
) {
    if (touch) {
        TouchSwitchRow(title, supporting, value, "touch:$tag", enabled, change)
    } else {
        TvSettingsToggleRow(title, value, modifier.testTag(tag), supportingText = supporting, enabled = enabled, onToggle = change)
    }
}

/** Opens something: [value] is what it's set to now, [supporting] what it's for. [leaves] is off where nothing opens over it. */
@Composable
internal fun SettingsNav(
    title: String,
    touch: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    supporting: String? = null,
    enabled: Boolean = true,
    leaves: Boolean = true,
    onClick: () -> Unit
) {
    if (touch) {
        Box(Modifier.testTag("touch:$tag")) {
            TouchNavRow(title, listOfNotNull(value, supporting).joinToString(" · ").ifBlank { null }, onClick)
        }
        return
    }
    val returning = LocalSettingsReturn.current
    val focus = remember { FocusRequester() }
    TvSettingsActionRow(
        title,
        modifier.focusRequester(focus).testTag(tag),
        supportingText = listOfNotNull(value, supporting).joinToString(" · ").ifBlank { null },
        enabled = enabled,
        navigation = leaves
    ) {
        if (leaves) returning?.leaving(tag)
        onClick()
    }
    if (returning != null && returning.due && returning.tag == tag) {
        LaunchedEffect(returning) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
            returning.landed()
        }
    }
}
