/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/** Choosing a server and signing in on the television. */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.tr
import app.pictureshow.tv.Surface
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType

/** The words' column, and where the second one starts: the QR code's left edge. */
private val ColumnWidth = 440.dp
private val SecondColumn = 600.dp

@Composable
private fun RoomTitle(title: String) = Text(
    title,
    style = MaterialTheme.typography.headlineLarge,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.semantics { heading() }
)

/** AUTH-01: the servers to choose from, large, under a heading that stays; what is asked for less often follows them. */
@Composable
internal fun TvServerPage(server: Server?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    TvRoom(server, modifier) {
        Column(
            Modifier.padding(start = TvLook.marginBesideMenu, top = 104.dp).width(ColumnWidth),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            RoomTitle(tr("Choose your server"))
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = TvLook.marginTop),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }

@Composable
internal fun FoundHere() =
    Text(tr("Found at home"), style = TvType.rowHeading, modifier = Modifier.padding(top = 4.dp).semantics { heading() })

/** The search, quietly: the place of a server's card while there is none, one line once some have answered. */
@Composable
internal fun LookingForServers(any: Boolean) {
    if (any) {
        Text(tr("Looking for more"), style = TvType.small, color = DarkLook.second)
    } else {
        Box(contentAlignment = Alignment.CenterStart) {
            LoadingShape(Modifier.fillMaxWidth().height(64.dp), TvLook.panelRadius)
            Text(
                tr("Looking for servers"),
                Modifier.padding(horizontal = 20.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = TvType.body,
                color = DarkLook.second
            )
        }
    }
}

/** For a server that wasn't found: its address, with the keyboard already open the first time. */
@Composable
internal fun TvAddressPage(server: Server?, content: @Composable ColumnScope.() -> Unit) = TvRoom(server) {
    Column(
        Modifier.padding(start = TvLook.marginBesideMenu, top = 104.dp).width(ColumnWidth).verticalScroll(rememberScrollState())
            .padding(bottom = TvLook.marginTop),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RoomTitle(tr("Type an address"))
        content()
    }
}

/** AUTH-02: anyone on the network can answer the search, so a found server is only used once the viewer knows its address. */
@Composable
internal fun TvAskPage(address: String, content: @Composable ColumnScope.() -> Unit) = TvRoom(null) {
    Column(
        Modifier.align(Alignment.CenterStart).padding(start = TvLook.marginBesideMenu, top = 48.dp).width(ColumnWidth),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RoomTitle(tr("Is this yours?"))
        Text(address, style = TvType.rowHeading)
        Text(
            tr("Any device on this network can say it is a server. Go on if you know this address."),
            style = MaterialTheme.typography.bodyLarge,
            color = DarkLook.second
        )
        content()
    }
}

/** A line the remote can stop on, its words level with the page's others. */
@Composable
internal fun RoomLine(text: String, error: Boolean = false) = Box(Modifier.offset(x = (-16).dp)) {
    StatusLine(text, color = if (error) DarkLook.error else DarkLook.second)
}

/** Buttons under a field or a list: Down comes to the first one, not to the one nearest the middle of what is above. */
@Composable
internal fun RoomButtons(content: @Composable RowScope.(first: Modifier) -> Unit) {
    val first = remember { FocusRequester() }
    Row(
        Modifier.focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) first.requestFocus() } }.focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) { content(Modifier.focusRequester(first)) }
}

/** A server as a large card: its name, and its address under it. */
@Composable
internal fun TvServerCard(
    name: String,
    address: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector = ServerGlyph,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(TvLook.panelRadius)
    // The panel colour under it, so no poster shows through the words.
    Surface(onClick, modifier.fillMaxWidth().background(DarkLook.panel, shape), enabled = enabled, shape = shape) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = TvType.button, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (address != null) {
                    Text(
                        address,
                        style = TvType.small,
                        color = LocalContentColor.current.copy(alpha = .8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * AUTH-05: the code left, the QR code right, and one button. Until the server has answered both stand as empty shapes, so
 * nothing moves when they come.
 */
@Composable
internal fun TvCodePage(
    title: String,
    server: Server,
    sessionEnded: Boolean,
    code: String?,
    waiting: Boolean,
    qrUrl: String? = null,
    note: @Composable ColumnScope.() -> Unit = {},
    buttons: @Composable () -> Unit
) = TvRoom(server) {
    Column(
        Modifier.align(Alignment.CenterStart).padding(start = TvLook.marginBesideMenu, top = 48.dp).width(ColumnWidth),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RoomTitle(title)
        if (sessionEnded) RoomLine(tr("Your session ended. Sign in again."))
        if (code != null || waiting) {
            Text(
                tr("Scan with your phone, or enter this code in Jellyfin under Quick Connect"),
                style = MaterialTheme.typography.bodyLarge,
                color = DarkLook.second,
                modifier = Modifier.width(360.dp)
            )
        }
        if (code != null) {
            QuickConnectCode(code)
        } else if (waiting) {
            LoadingShape(Modifier.size(300.dp, 72.dp), TvLook.panelRadius, tr("Getting a code"))
        }
        note()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
    }
    Box(Modifier.align(Alignment.CenterStart).padding(start = SecondColumn)) {
        if (qrUrl != null) {
            QuickConnectQrCard(qrUrl)
        } else if (waiting) {
            LoadingShape(Modifier.size(240.dp), TvLook.panelRadius)
        }
    }
}

/** AUTH-04: name and password left; whom the server names itself stand on the right, to pick instead of typing. */
@Composable
internal fun TvPasswordPage(
    title: String,
    server: Server,
    users: List<User>,
    enabled: Boolean,
    onUser: (User) -> Unit,
    form: @Composable ColumnScope.() -> Unit
) = TvRoom(server, wide = users.isNotEmpty()) {
    Column(
        Modifier.align(Alignment.CenterStart).padding(start = TvLook.marginBesideMenu, top = 72.dp).width(ColumnWidth)
            .verticalScroll(rememberScrollState()).padding(bottom = TvLook.marginTop),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RoomTitle(title)
        form()
    }
    if (users.isNotEmpty()) PublicUsers(server, users, enabled, onUser)
}

@Composable
private fun BoxScope.PublicUsers(server: Server, users: List<User>, enabled: Boolean, onUser: (User) -> Unit) {
    Column(
        Modifier.align(Alignment.CenterStart).padding(start = SecondColumn, end = TvLook.margin, top = 72.dp)
            .verticalScroll(rememberScrollState()).padding(bottom = TvLook.marginTop),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(tr("Who's signing in?"), style = TvType.rowHeading, modifier = Modifier.semantics { heading() })
        users.forEach { user ->
            Surface({ onUser(user) }, Modifier.fillMaxWidth().testTag("login:user:${user.name}"), enabled = enabled) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProfileAvatar(server, user.id, user.name, 36.dp)
                    Text(user.name, style = TvType.button, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
