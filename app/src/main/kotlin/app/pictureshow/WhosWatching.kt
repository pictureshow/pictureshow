/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.Server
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
                color = Color.White,
                style = if (size >= 96.dp) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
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
    Box(Modifier.fillMaxSize().background(AppBackground).testTag("accounts:picker"), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Who’s watching?",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.semantics { heading() }
            )
            if (serverName != null) {
                Text(
                    serverName,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xFFB4BBCB),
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
                        label = "Add user",
                        lines = emptyList(),
                        description = "Add user",
                        initial = initialKey == "add-user",
                        enabled = enabled,
                        tag = "accounts:add-user",
                        onClick = onAddUser,
                        onLongClick = null
                    ) {
                        Box(
                            Modifier.size(ProfileCircleSize).background(Color(0xFF262C3B), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(tvIcon("add"), contentDescription = null, tint = Color(0xFFDDE2EE), modifier = Modifier.size(48.dp))
                        }
                    }
                }
            }
            message?.let { StatusLine(it, color = Color(0xFFFFCCB8)) }
            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                QuietPill(
                    "Switch server",
                    tvIcon("switch-server"),
                    "accounts:switch-server",
                    enabled,
                    initialKey == "servers",
                    onSwitchServer
                )
                QuietPill("Manage profiles", tvIcon("settings"), "accounts:manage", enabled, initialKey == "manage", onManage)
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
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(ProfileCircleSize + 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            enabled = enabled,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                pressedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(4.dp, Color.White), inset = 0.dp, shape = CircleShape)
            ),
            modifier = Modifier.size(ProfileCircleSize).focusRequester(focus).testTag(tag)
                .onFocusChanged { focused = it.isFocused }
        ) {
            // Inside the surface, so the description merges into the focusable node a screen reader lands on; on the
            // surface's own modifier it became a separate, unfocusable node beside it.
            Box(Modifier.semantics { contentDescription = description }) { avatar() }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
            color = if (focused) Color.White else Color(0xFFC3C9D6),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics {}
        )
        lines.forEach {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF97A0B3),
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
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF1E2433),
            contentColor = Color(0xFFC3C9D6),
            focusedContainerColor = Color(0xFFE8EBF3),
            focusedContentColor = AppBackground
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = Modifier.focusRequester(focus).testTag(tag)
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
