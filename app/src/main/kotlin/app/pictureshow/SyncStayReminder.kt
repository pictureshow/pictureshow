/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.sync.SyncStayReminder
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import org.koin.compose.koinInject

/** SYN-08 reminder routes: Home, Libraries and title pages. */
internal fun syncStayRoute(route: String?): Boolean = route == "home" || route == "libraries" || route?.startsWith("item?") == true

/** One-line hook for the phone shell: shows nothing outside a group or off its routes. */
@Composable
internal fun TouchSyncStayReminder(route: String?) {
    if (!syncStayRoute(route)) return
    val sync: SyncPlayHost = koinInject()
    val reminder = sync.stayReminder ?: return
    TouchSyncStayBar(reminder, onWatch = sync::rejoinPlayback, onLeave = sync::leave)
}

/** One-line hook for the TV shell, placed with the bottom bars so it never covers a focused row. */
@Composable
internal fun TvSyncStayReminder(route: String?) {
    if (!syncStayRoute(route)) return
    val sync: SyncPlayHost = koinInject()
    val reminder = sync.stayReminder ?: return
    TvSyncStayBar(reminder, onWatch = sync::rejoinPlayback, onLeave = sync::leave)
}

/** True when the TV bottom area should reserve room for the reminder. */
@Composable
internal fun tvShowsSyncStay(route: String?): Boolean {
    if (!syncStayRoute(route)) return false
    val sync: SyncPlayHost = koinInject()
    return sync.stayReminder != null
}

private fun syncStayLine(reminder: SyncStayReminder): String = when {
    reminder.leaveUnconfirmed -> reminder.groupName?.let { tr("Leaving {group} wasn’t confirmed", "group" to it) }
        ?: tr("Leaving the group wasn’t confirmed")
    else -> reminder.groupName?.let { tr("Still in {group}", "group" to it) }
        ?: tr("Still in your Watch together group")
}

private fun syncStayWatch(reminder: SyncStayReminder): String =
    reminder.groupName?.let { tr("Watch with {group}", "group" to it) } ?: tr("Watch with the group")

private fun syncStayLeave(reminder: SyncStayReminder): String =
    reminder.groupName?.let { tr("Leave {group}", "group" to it) } ?: tr("Leave the group")

@Composable
internal fun TouchSyncStayBar(reminder: SyncStayReminder, onWatch: () -> Unit, onLeave: () -> Unit) {
    val watchDescription = syncStayWatch(reminder)
    val leaveDescription = syncStayLeave(reminder)
    Row(
        Modifier.fillMaxWidth()
            .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
            .testTag("sync:stay"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        androidx.compose.material3.Icon(
            syncIcon("group"),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
        )
        androidx.compose.material3.Text(
            syncStayLine(reminder),
            modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("sync:stay:line"),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
        )
        if (reminder.rejoin) {
            androidx.compose.material3.TextButton(
                onClick = onWatch,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = watchDescription }.testTag("sync:stay:watch")
            ) {
                // For translators: a button: go back to watching with the group.
                androidx.compose.material3.Text(tr("Watch"))
            }
        }
        androidx.compose.material3.TextButton(
            onClick = onLeave,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = leaveDescription }.testTag("sync:stay:leave"),
            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                contentColor = androidx.compose.material3.MaterialTheme.colorScheme.error
            )
        ) { androidx.compose.material3.Text(tr("Leave")) }
    }
}

@Composable
internal fun TvSyncStayBar(reminder: SyncStayReminder, onWatch: () -> Unit, onLeave: () -> Unit) {
    val watchDescription = syncStayWatch(reminder)
    val leaveDescription = syncStayLeave(reminder)
    Row(
        Modifier.fillMaxWidth().background(DarkLook.panel).padding(horizontal = 48.dp, vertical = 8.dp).testTag("sync:stay"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        androidx.tv.material3.Icon(syncIcon("group"), contentDescription = null, modifier = Modifier.size(24.dp))
        androidx.tv.material3.Text(
            syncStayLine(reminder),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }.testTag("sync:stay:line"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (reminder.rejoin) {
            app.pictureshow.tv.Button(
                onClick = onWatch,
                modifier = Modifier.semantics { contentDescription = watchDescription }.testTag("sync:stay:watch")
            ) {
                // For translators: a button: go back to watching with the group.
                androidx.tv.material3.Text(tr("Watch"))
            }
        }
        app.pictureshow.tv.Button(
            onClick = onLeave,
            modifier = Modifier.semantics { contentDescription = leaveDescription }.testTag("sync:stay:leave")
        ) { androidx.tv.material3.Text(tr("Leave")) }
    }
}
