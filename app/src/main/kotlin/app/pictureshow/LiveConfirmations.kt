/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.TvLook

internal fun liveCompactHeight(heightDp: Int, tv: Boolean): Boolean = !tv && heightDp < 480

internal fun liveDisclosureRotation(expanded: Boolean): Float = if (expanded) -90f else 90f

internal fun liveRecordingDeleteMessage(name: String): String =
    tr("“{name}” will be permanently deleted. Recording schedules stay in place.", "name" to name)

@Composable
internal fun LiveRecordingDeleteDialog(
    name: String,
    tv: Boolean,
    writing: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val dismiss = { if (!writing) onDismiss() }
    val body = liveRecordingDeleteMessage(name)
    if (!tv) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = dismiss,
            title = { androidx.compose.material3.Text(tr("Delete this recording?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Text(body)
                    error?.let {
                        androidx.compose.material3.Text(
                            liveVisibleError(it),
                            color = androidx.compose.material3.MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(dismiss, enabled = !writing, modifier = Modifier.testTag("live:delete:cancel")) {
                    androidx.compose.material3.Text(tr("Cancel"))
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onDelete, enabled = !writing, modifier = Modifier.testTag("live:delete:confirm")) {
                    androidx.compose.material3.Text(tr("Delete"), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                }
            },
            modifier = Modifier.testTag("live:delete-dialog")
        )
    } else {
        val cancel = remember { FocusRequester() }
        androidx.compose.ui.window.Dialog(onDismissRequest = dismiss) {
            Column(
                Modifier.width(480.dp).background(LiveBackground, RoundedCornerShape(TvLook.panelRadius))
                    .verticalScroll(rememberScrollState()).padding(24.dp).testTag("live:delete-dialog")
            ) {
                androidx.tv.material3.Text(
                    tr("Delete this recording?"),
                    style = androidx.tv.material3.MaterialTheme.typography.headlineSmall
                )
                Spacer(Modifier.height(16.dp))
                androidx.tv.material3.Text(body)
                error?.let {
                    androidx.tv.material3.Text(liveVisibleError(it), color = androidx.tv.material3.MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    app.pictureshow.tv.Button(
                        dismiss,
                        enabled = !writing,
                        modifier = Modifier.focusRequester(cancel).testTag("live:delete:cancel")
                    ) {
                        androidx.tv.material3.Text(tr("Cancel"))
                    }
                    app.pictureshow.tv.Button(
                        onDelete,
                        enabled = !writing,
                        modifier = Modifier.testTag("live:delete:confirm")
                    ) { androidx.tv.material3.Text(tr("Delete")) }
                }
            }
            LaunchedEffect(Unit) { cancel.requestFocus() }
        }
    }
}

@Composable
internal fun LiveGuideWarning(
    message: String,
    tv: Boolean,
    refreshEnabled: Boolean,
    /** The guide couldn't be read, so the button tries again; otherwise it is only old. */
    retry: Boolean = false,
    onRefresh: () -> Unit
) {
    val actionLabel = if (retry) tr("Retry") else tr("Refresh")
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    val foreground = if (tv) LiveWarning else colors.onTertiaryContainer
    val container = if (tv) LiveWarningContainer else colors.tertiaryContainer
    Row(
        Modifier.fillMaxWidth().padding(horizontal = if (tv) 0.dp else 16.dp, vertical = 4.dp)
            .background(container, RoundedCornerShape(TvLook.pictureRadius)).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .testTag("live:guide-warning"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.material3.Icon(liveGuideWarningIcon(), null, tint = foreground)
        androidx.compose.material3.Text(
            message,
            Modifier.weight(1f),
            color = foreground,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall
        )
        if (tv && retry) {
            LiveAction(
                actionLabel,
                true,
                Modifier.semantics {
                    contentDescription = actionLabel
                },
                enabled = refreshEnabled,
                primary = false,
                onClick = onRefresh
            )
        } else if (!tv) {
            androidx.compose.material3.TextButton(
                onRefresh,
                enabled = refreshEnabled,
                modifier = Modifier.semantics { contentDescription = actionLabel }
            ) {
                androidx.compose.material3.Text(actionLabel, color = foreground)
            }
        }
    }
}

internal fun liveGuideWarningIcon(): androidx.compose.ui.graphics.vector.ImageVector = liveIcon("warning")
