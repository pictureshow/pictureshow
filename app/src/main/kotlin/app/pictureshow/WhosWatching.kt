/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.Server
import app.pictureshow.core.tr
import app.pictureshow.tv.Rest
import app.pictureshow.tv.Surface
import app.pictureshow.tv.pictureFocus
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage

/** A viewer's own colour behind their initial: steady per user id, dark enough for white type. */
internal fun profileColor(userId: String): Color {
    val hue = ((userId.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    return Color.hsl(hue, 0.42f, 0.36f)
}

/** The Jellyfin user image, public on the server; a viewer without one answers 404 and keeps the initial. */
internal fun userImageUrl(server: Server, userId: String, size: Int): String =
    server.url.trimEnd('/') + "/Users/" + userId + "/Images/Primary?fillHeight=$size&fillWidth=$size&quality=90"

/** The viewer's picture in a circle; their initial on their colour until it loads, and for good when there is none. */
@Composable
internal fun ProfileAvatar(server: Server, userId: String, name: String, size: Dp, modifier: Modifier = Modifier) {
    var loaded by remember(server.url, userId) { mutableStateOf(false) }
    Box(modifier.size(size).clip(CircleShape).background(profileColor(userId)), contentAlignment = Alignment.Center) {
        if (!loaded) {
            Text(
                name.trim().take(1).uppercase().ifEmpty { "?" },
                color = DarkLook.text,
                style = if (size >= 96.dp) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleMedium,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
        AsyncImage(
            model = heroImageRequest(userImageUrl(server, userId, (size.value * 2).toInt())),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            onError = { loaded = false },
            modifier = Modifier.size(size)
        )
    }
}

internal class ProfileTile(
    val key: String,
    val name: String,
    /** The server's display name (SHELL-01), only when several servers are saved; null otherwise. */
    val server: String?,
    /** "Signed out" or "Session ended" when this card needs a password first. */
    val status: String?,
    val account: Account,
    /** What a screen reader says: the name, the server when it has one, and the status. */
    val spoken: String = name
)

/**
 * AUTH-20: who is watching, as a TV profile picker. Round avatars with names in one centred row, an "Add user" tile at
 * its end, and two quiet controls under it: Switch server and Manage profiles. Removing anything lives in Manage, never
 * beside the choice of who is watching.
 */
@Composable
internal fun WhoIsWatchingPage(
    tiles: List<ProfileTile>,
    /** The server line under the title: the only server's display name, or null for none. */
    serverName: String?,
    initialKey: String?,
    enabled: Boolean,
    message: String?,
    onPick: (ProfileTile) -> Unit,
    onManageProfile: (ProfileTile) -> Unit,
    onAddUser: (() -> Unit)?,
    onSwitchServer: () -> Unit,
    onManage: () -> Unit
) {
    val room = tiles.firstOrNull { it.key == initialKey } ?: tiles.firstOrNull()
    TvRoom(room?.account?.server, Modifier.testTag("accounts:picker"), wide = true) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 48.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                tr("Who's watching?"),
                style = MaterialTheme.typography.headlineLarge,
                color = DarkLook.text,
                modifier = Modifier.semantics { heading() }
            )
            if (serverName != null) {
                Text(
                    serverName,
                    style = MaterialTheme.typography.titleMedium,
                    color = DarkLook.second,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Spacer(Modifier.height(40.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).focusGroup().padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
                verticalAlignment = Alignment.Top
            ) {
                tiles.forEach { tile ->
                    ProfileCircle(
                        label = tile.name,
                        lines = listOfNotNull(tile.server, tile.status),
                        description = tile.spoken,
                        initial = tile.key == initialKey,
                        enabled = enabled,
                        tag = "accounts:profile:${tile.key}",
                        onClick = { onPick(tile) },
                        onLongClick = { onManageProfile(tile) }
                    ) {
                        ProfileAvatar(tile.account.server, tile.account.user.id, tile.name, ProfileCircleSize)
                    }
                }
                if (onAddUser != null) {
                    ProfileCircle(
                        label = tr("Add user"),
                        lines = emptyList(),
                        description = tr("Add user"),
                        initial = initialKey == "add-user",
                        enabled = enabled,
                        tag = "accounts:add-user",
                        onClick = onAddUser,
                        onLongClick = null
                    ) {
                        Box(
                            Modifier.size(ProfileCircleSize).background(DarkLook.raised, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(tvIcon("add"), contentDescription = null, tint = DarkLook.second, modifier = Modifier.size(48.dp))
                        }
                    }
                }
            }
            message?.let { StatusLine(it, color = DarkLook.error) }
            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                QuietPill(
                    tr("Switch server"),
                    tvIcon("switch-server"),
                    "accounts:switch-server",
                    enabled,
                    initialKey == "servers",
                    onSwitchServer
                )
                QuietPill(tr("Manage profiles"), tvIcon("settings"), "accounts:manage", enabled, initialKey == "manage", onManage)
            }
        }
    }
}

internal val ProfileCircleSize = 132.dp

@Composable
private fun ProfileCircle(
    label: String,
    lines: List<String>,
    description: String,
    initial: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    avatar: @Composable () -> Unit
) {
    val focus = remember { FocusRequester() }
    val focused = remember { mutableStateOf(false) }
    Column(Modifier.width(ProfileCircleSize + 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            enabled = enabled,
            modifier = Modifier.size(ProfileCircleSize).focusRequester(focus).testTag(tag)
                .onFocusChanged { focused.value = it.isFocused },
            rest = Rest.Bare
        ) {
            // Inside the surface, so the description merges into the focusable node a screen reader lands on; on the
            // surface's own modifier it became a separate, unfocusable node beside it.
            Box(Modifier.pictureFocus(focused, round = true).semantics { contentDescription = description }) { avatar() }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = if (focused.value) DarkLook.text else DarkLook.second,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics {}
        )
        lines.forEach {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = DarkLook.quiet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp).clearAndSetSemantics {}
            )
        }
    }
    // Keyed on enabled too: a picker that opens while busy still takes its first focus once it is ready.
    LaunchedEffect(initial, enabled) { if (initial && enabled) focus.requestFocus() }
}

@Composable
private fun QuietPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    enabled: Boolean,
    initial: Boolean,
    onClick: () -> Unit
) {
    val focus = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.focusRequester(focus).testTag(tag),
        shape = CircleShape
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
    // Keyed on enabled too: a picker that opens while busy still takes its first focus once it is ready.
    LaunchedEffect(initial, enabled) { if (initial && enabled) focus.requestFocus() }
}

internal class ManageProfileEntry(
    val key: String,
    val account: Account,
    val name: String,
    val subtitle: String?,
    val removeLabel: String,
    val initialProfile: Boolean,
    val initialRemove: Boolean,
    val onSelect: () -> Unit,
    val onRemove: () -> Unit
)

internal class ManageServerEntry(
    val identity: String,
    val displayName: String,
    val signInLabel: String,
    val removeLabel: String,
    val initialSignIn: Boolean,
    val initialRemove: Boolean,
    val onSignIn: () -> Unit,
    val onRemove: () -> Unit,
    val headersLabel: String? = null,
    val onHeaders: (() -> Unit)? = null
)

/**
 * View 25b: Manage profiles as a structured TV layout — avatar rows with quiet Remove buttons, a separate Servers
 * group, and Done. Initial focus always lands on the first non-destructive action (the first profile row), never Remove.
 */
@Composable
internal fun ManageProfilesPage(
    profiles: List<ManageProfileEntry>,
    servers: List<ManageServerEntry>,
    enabled: Boolean,
    error: String?,
    initialAddServer: Boolean,
    initialDone: Boolean,
    onAddServer: () -> Unit,
    onDone: () -> Unit
) {
    val restoring = LocalRestoringConfirmationFocus.current
    TvRoom(profiles.firstOrNull()?.account?.server, Modifier.testTag("accounts:manage-page"), wide = true, named = false) {
        Column(
            Modifier.align(Alignment.TopCenter)
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                tr("Manage profiles"),
                style = MaterialTheme.typography.headlineLarge,
                color = DarkLook.text,
                modifier = Modifier.padding(bottom = 4.dp).semantics {
                    if (!restoring) heading() else hideFromAccessibility()
                }
            )
            error?.let { Message(it) }
            if (profiles.isNotEmpty()) {
                ManageSectionLabel(tr("Profiles"), restoring)
                profiles.forEach { profile ->
                    Row(
                        Modifier.fillMaxWidth().focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ManageSurfaceRow(
                            initial = profile.initialProfile,
                            enabled = enabled,
                            restoring = restoring,
                            tag = "manage:profile:${profile.key}",
                            modifier = Modifier.weight(1f),
                            onClick = profile.onSelect
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ProfileAvatar(profile.account.server, profile.account.user.id, profile.name, 44.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        profile.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    profile.subtitle?.takeIf(String::isNotBlank)?.let { sub ->
                                        Text(
                                            sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        ManageActionButton(
                            visibleLabel = tr("Remove"),
                            spokenLabel = profile.removeLabel,
                            initial = profile.initialRemove,
                            enabled = enabled,
                            restoring = restoring,
                            quiet = true,
                            tag = "manage:remove:${profile.key}",
                            onClick = profile.onRemove
                        )
                    }
                }
            }
            ManageSectionLabel(tr("Servers"), restoring)
            servers.forEach { server ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        server.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = DarkLook.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { if (restoring) hideFromAccessibility() }
                    )
                    Row(
                        Modifier.fillMaxWidth().focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ManageActionButton(
                            visibleLabel = tr("Sign in another user"),
                            spokenLabel = server.signInLabel,
                            initial = server.initialSignIn,
                            enabled = enabled,
                            restoring = restoring,
                            quiet = false,
                            tag = "manage:signin:${server.identity}",
                            onClick = server.onSignIn
                        )
                        if (server.onHeaders != null && server.headersLabel != null) {
                            ManageActionButton(
                                visibleLabel = server.headersLabel,
                                spokenLabel = tr(
                                    "{setting} for {server}",
                                    "setting" to server.headersLabel,
                                    "server" to server.displayName
                                ),
                                initial = false,
                                enabled = enabled,
                                restoring = restoring,
                                quiet = true,
                                tag = "manage:headers:${server.identity}",
                                onClick = server.onHeaders
                            )
                        }
                        ManageActionButton(
                            visibleLabel = tr("Remove"),
                            spokenLabel = server.removeLabel,
                            initial = server.initialRemove,
                            enabled = enabled,
                            restoring = restoring,
                            quiet = true,
                            tag = "manage:remove:${server.identity}",
                            onClick = server.onRemove
                        )
                    }
                }
            }
            Row(
                Modifier.padding(top = 8.dp).focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ManageActionButton(
                    visibleLabel = tr("Add a server"),
                    spokenLabel = tr("Add a server"),
                    initial = initialAddServer,
                    enabled = enabled,
                    restoring = restoring,
                    quiet = false,
                    tag = "manage:add-server",
                    onClick = onAddServer
                )
                ManageActionButton(
                    visibleLabel = tr("Done"),
                    spokenLabel = tr("Done"),
                    initial = initialDone,
                    enabled = enabled,
                    restoring = restoring,
                    quiet = true,
                    tag = "manage:done",
                    onClick = onDone
                )
            }
        }
    }
}

@Composable
private fun ManageSectionLabel(title: String, restoring: Boolean) {
    Text(
        title,
        color = DarkLook.amber,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp).semantics {
            if (!restoring) heading() else hideFromAccessibility()
        }
    )
}

@Composable
private fun ManageSurfaceRow(
    initial: Boolean,
    enabled: Boolean,
    restoring: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val focus = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .focusRequester(focus)
            .focusProperties { canFocus = !restoring || initial }
            .testTag(tag)
            .semantics { if (restoring && !initial) hideFromAccessibility() }
    ) { content() }
    LaunchedEffect(initial, enabled) { if (initial && enabled) focus.requestFocus() }
}

@Composable
private fun ManageActionButton(
    visibleLabel: String,
    spokenLabel: String,
    initial: Boolean,
    enabled: Boolean,
    restoring: Boolean,
    quiet: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    val focus = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .focusRequester(focus)
            .focusProperties { canFocus = !restoring || initial }
            .testTag(tag)
            .semantics {
                text = AnnotatedString(spokenLabel)
                if (restoring && !initial) hideFromAccessibility()
            },
        shape = CircleShape
    ) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(visibleLabel, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clearAndSetSemantics {})
        }
    }
    LaunchedEffect(initial, enabled) { if (initial && enabled) focus.requestFocus() }
}
