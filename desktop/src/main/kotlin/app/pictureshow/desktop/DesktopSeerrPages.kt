/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.Checkbox
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.WideLook
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.ui.CatalogHeading
import app.pictureshow.core.normalizeSearch
import app.pictureshow.core.remark
import app.pictureshow.core.seerr.*
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import coil3.compose.AsyncImage

fun DesktopController.openRequests() = openPage(DesktopRoute.Requests) { seerr.tab(seerr.state.value.tab) }
fun DesktopController.openSeerrTitle(title: SeerrTitle) = openPage(DesktopRoute.SeerrTitle) { seerr.openTitle(title.mediaType, title.id) }

/** SEERR-01: Settings → Requests (Seerr). */
@Composable
internal fun SeerrSettingsSection(state: DesktopState, c: DesktopController) {
    val account = state.account?.takeIf { it.signedIn } ?: return
    val seerr by c.seerr.state.collectAsState()
    SettingsSection(tr("Requests")) {
        val config = seerr.config
        SettingRow(tr("Requests (Seerr)"), config?.let { if (it.connectAgain) tr("Connect again so Pictureshow can recognize your Seerr: this address isn't encrypted.") else tr("Connected as {user}", "user" to it.user.name) } ?: tr("Ask for movies and shows your library doesn't have yet"), fact = config != null) {
            if (config == null || config.connectAgain) QuietButton(onClick = c.seerr::openConnect, modifier = Modifier.controlFocus().probe("settings:seerr-connect")) { Text(tr("Connect")) }
            if (config != null) QuietButton(onClick = c.seerr::disconnect, modifier = Modifier.controlFocus().probe("settings:seerr-disconnect")) { Text(tr("Disconnect")) }
        }
        if (config != null) Text(tr("The Seerr sign-in is saved on this computer for {user} only, and removed when {user} signs out.", "user" to account.user.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (seerr.connectOpen) SeerrConnectDialog(account.user.name, seerr, c)
}

@Composable
private fun SeerrConnectDialog(name: String, seerr: DesktopSeerrState, c: DesktopController) {
    // Connecting again: the address is known.
    var url by remember { mutableStateOf(seerr.config?.url.orEmpty()) }
    var apiMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf(name) }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val submit = { c.seerr.connect(url, key.takeIf { apiMode }, username, password) { k -> c.state.value.accounts.any { it.key == k && it.signedIn } } }
    DesktopDialog(onDismissRequest = c.seerr::closeConnect, modifier = Modifier.probe("seerr-connect"),
        title = { Text(tr("Connect to Seerr")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(url, { url = it }, label = { Text(tr("Seerr address")) }, singleLine = true, enabled = !seerr.connecting, placeholder = { Text("https://requests.example.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth().focusRequester(first).probe("seerr-url"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!apiMode, { apiMode = false }, { Text(tr("Sign in with Jellyfin")) }, modifier = Modifier.controlFocus(allowInModal = true).probe("seerr-mode-jellyfin"))
                    FilterChip(apiMode, { apiMode = true }, { Text(tr("Use an API key")) }, modifier = Modifier.controlFocus(allowInModal = true).probe("seerr-mode-key"))
                }
                if (!apiMode) {
                    Text(tr("Use the Jellyfin username and password you sign in to Seerr with."), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(username, { username = it }, label = { Text(tr("Jellyfin username")) }, singleLine = true, enabled = !seerr.connecting, modifier = Modifier.fillMaxWidth().probe("seerr-username"))
                    OutlinedTextField(password, { password = it }, label = { Text(tr("Password")) }, singleLine = true, enabled = !seerr.connecting, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth().probe("seerr-password"))
                } else {
                    Text(tr("Seerr's API key, from Seerr's Settings. Requests are made as your own Seerr user, so your Jellyfin user must be imported in Seerr."), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(key, { key = it }, label = { Text(tr("API key")) }, singleLine = true, enabled = !seerr.connecting, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth().probe("seerr-key"))
                }
                seerr.connectError?.let { Text(desktopSeerrErrorText(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("seerr-connect-error")) }
            }
        },
        confirmButton = { Button(onClick = { submit() }, enabled = !seerr.connecting && url.isNotBlank() && (if (apiMode) key.isNotBlank() else username.isNotBlank() && password.isNotEmpty()), modifier = Modifier.controlFocus(allowInModal = true).probe("seerr-connect-submit")) { Text(if (seerr.connecting) tr("Connecting…") else tr("Connect")) } },
        dismissButton = { TextButton(onClick = c.seerr::closeConnect, modifier = Modifier.controlFocus(allowInModal = true).probe("seerr-connect-cancel")) { Text(tr("Cancel")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
}

@Composable
private fun SeerrPoster(title: SeerrTitle, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val poster = title.poster
        if (poster != null) AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(title.label, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** A Seerr title as a card: poster, name, year · kind · status. Opens the Seerr title page. */
@Composable
internal fun SeerrCard(title: SeerrTitle, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier, line: String = desktopSeerrCardLine(title)) {
    DesktopTile(onClick, remark(title.label, line), tag, RoundedCornerShape(8.dp), 2f / 3f, modifier.probe(tag), art = { SeerrPoster(title, Modifier.fillMaxSize()) }) {
        Text(title.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The errors that connecting mends. Not ANOTHER: in a friend's network the button would ask for the password for a stranger's server. */
private val connectMends = setOf(SeerrError.EXPIRED, SeerrError.STORAGE, SeerrError.CONNECT_AGAIN, SeerrError.NEEDS_HTTPS)
private val retryMends = SeerrError.entries - setOf(SeerrError.EXPIRED, SeerrError.STORAGE, SeerrError.CONNECT_AGAIN)

@Composable
private fun SeerrMessage(c: DesktopController, error: SeerrError?, loading: Boolean, empty: Boolean, emptyText: String, words: String = "", retry: () -> Unit) {
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (error in connectMends) QuietButton(onClick = c.seerr::openConnect, modifier = Modifier.controlFocus().probe("requests-connect")) { Text(tr("Connect")) }
            if (error in retryMends) QuietButton(onClick = retry, modifier = Modifier.controlFocus().probe("seerr-retry")) { Text(tr("Retry")) }
        }
    }
    when {
        // The page around it is already inset.
        loading && empty -> CompositionLocalProvider(LocalPageInset provides 0.dp) { LoadingShapes(LoadingPage.Grid, Modifier.fillMaxWidth().height(560.dp)) }
        error != null && empty -> {
            // What happened stands large, what to do about it below.
            val said = desktopSeerrErrorText(error).split(firstSentence, 2)
            EmptyPage(app.pictureshow.tvIcon("requests"), if (said.size == 2) said[0].trimEnd('.', '。') else "", said.last(),
                Modifier.fillMaxWidth().padding(vertical = 72.dp).semantics { liveRegion = LiveRegionMode.Polite }, buttons)
        }
        error != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(desktopSeerrErrorText(error), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            buttons()
        }
        empty && emptyText.isNotBlank() -> EmptyPage(app.pictureshow.tvIcon("search"), emptyText, words, Modifier.fillMaxWidth().padding(vertical = 72.dp))
    }
}

private val firstSentence = Regex("(?<=[.!?]) +(?=\\p{Lu}|¿|¡)|(?<=[。！？])")

/** The dialog that also opens from Settings, over the page that asked for it. */
@Composable
private fun SeerrConnectOver(c: DesktopController, seerr: DesktopSeerrState) {
    val state by c.state.collectAsState()
    state.account?.takeIf { it.signedIn && seerr.connectOpen }?.let { SeerrConnectDialog(it.user.name, seerr, c) }
}

/** SEERR-03/04/05: the Requests destination. */
@Composable
internal fun DesktopRequestsPage(c: DesktopController) {
    val s by c.seerr.state.collectAsState()
    val inset = LocalPageInset.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val poster = WideLook.posterWidth
        Column(Modifier.fillMaxSize()) {
            SeerrConnectOver(c, s)
            PageHeader(tr("Requests")) {
                if (s.connected) listOf(DesktopRequestsTab.Trending to tr("Trending"), DesktopRequestsTab.Search to tr("Search"), DesktopRequestsTab.Mine to tr("My requests")).forEach { (tab, label) ->
                    PageTab(label, s.tab == tab, "requests:tab:${tab.name}") { c.seerr.tab(tab) }
                }
            }
            if (!s.connected) {
                EmptyPage(app.pictureshow.tvIcon("requests"), tr("Requests (Seerr)"), tr("Ask for movies and shows your library doesn't have yet"), Modifier.weight(1f).fillMaxWidth()) {
                    QuietButton(onClick = c.seerr::openConnect, modifier = Modifier.controlFocus().probe("requests-connect")) { Text(tr("Connect")) }
                }
                return@Column
            }
            when (s.tab) {
                DesktopRequestsTab.Trending -> {
                    Box(Modifier.padding(horizontal = inset)) { SeerrMessage(c, s.trendingError, s.trendingLoading, s.trending.isEmpty(), tr("Nothing is trending right now")) { c.seerr.loadTrending(force = true) } }
                    SeerrGrid(poster) { items(s.trending, key = { "${it.mediaType}:${it.id}" }) { t -> SeerrCard(t, "requests:trending:${t.mediaType}:${t.id}", { c.openSeerrTitle(t) }) } }
                }
                DesktopRequestsTab.Search -> {
                    val field = remember { FocusRequester() }
                    OutlinedTextField(s.query, { c.seerr.search(it) }, singleLine = true, placeholder = { Text(tr("Movies and shows to ask for…")) }, shape = RoundedCornerShape(28.dp),
                        leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.padding(start = 6.dp).size(22.dp)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { c.seerr.search(s.query, immediate = true) }),
                        modifier = Modifier.padding(start = inset, end = inset, bottom = 12.dp).widthIn(max = 720.dp).fillMaxWidth().focusRequester(field).probe("requests-search").semantics { contentDescription = tr("Search Seerr") })
                    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { field.requestFocus() } }
                    if (s.searching) LinearProgressIndicator(Modifier.padding(horizontal = inset).fillMaxWidth().height(2.dp), trackColor = Color.Transparent)
                    val term = normalizeSearch(s.query)
                    Box(Modifier.padding(horizontal = inset)) { SeerrMessage(c, s.searchError, false, s.results.isEmpty() && !s.searching, if (s.searched != null && term.isNotBlank()) tr("No results for “{term}”", "term" to term) else tr("Find a movie or show your server doesn’t have yet")) { c.seerr.search(s.query, immediate = true) } }
                    SeerrGrid(poster) { items(s.results, key = { "${it.mediaType}:${it.id}" }) { t -> SeerrCard(t, "requests:search:${t.mediaType}:${t.id}", { c.openSeerrTitle(t) }) } }
                }
                DesktopRequestsTab.Mine -> {
                    Box(Modifier.padding(horizontal = inset)) { SeerrMessage(c, s.requestsError, s.requestsLoading, s.requests.isEmpty(), tr("You haven't requested anything yet"), tr("Choose a movie or show under Trending or Search to ask for it.")) { c.seerr.loadRequests() } }
                    SeerrGrid(poster) {
                        items(s.requests, key = { it.request.id }) { row ->
                            // For translators: fallback name when a requested title's details could not be loaded.
                            val t = row.title ?: SeerrTitle(row.request.media.tmdbId, row.request.type, title = tr("Title {id}", "id" to row.request.media.tmdbId))
                            val line = listOfNotNull(t.year.takeIf { it.isNotBlank() }, desktopSeerrStatusText(seerrRequestDisplay(row.request)),
                                row.request.seasons.takeIf { it.isNotEmpty() }?.let { s -> if (s.size == 1) tr("Season {number}", "number" to s[0].seasonNumber) else trn(s.size, "{n} season", "{n} seasons") }).joinToString(" · ")
                            SeerrCard(t, "requests:mine:${row.request.id}", { c.openSeerrTitle(t) }, line = line)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeerrGrid(poster: Dp, content: LazyGridScope.() -> Unit) {
    val inset = LocalPageInset.current
    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(poster), Modifier.fillMaxSize().probe("requests-grid"), grid, PaddingValues(start = inset, end = inset, top = 6.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** SEERR-06: a title from Seerr, with Request for a movie or chosen seasons. */
@Composable
internal fun DesktopSeerrTitlePage(c: DesktopController) {
    val s by c.seerr.state.collectAsState()
    val scroll = rememberScrollState()
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
        SeerrConnectOver(c, s)
        PageHeader(tr("Requests"))
        Box(Modifier.weight(1f)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = inset, end = inset, top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val title = s.title
            if (title == null) { SeerrMessage(c, s.titleError, s.titleLoading, true, "", retry = c.seerr::retryTitle); return@Column }
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                SeerrPoster(title, Modifier.width(220.dp))
                Column(Modifier.weight(1f).widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title.label, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                    Text(desktopSeerrCardLine(title), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("seerr-title-status"))
                    title.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    val user = s.config?.user
                    val canRequest = user?.canRequest(title.mediaType) != false
                    if (title.mediaType == "tv") {
                        val selectable = seerrSelectableSeasons(title)
                        val taken = seerrTakenSeasons(title)
                        if (selectable.isEmpty()) Text(tr("Every season is already requested or available."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else {
                            Text(tr("Choose the seasons to request."))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.controlFocus(MaterialTheme.shapes.small)
                                .toggleable(s.chosen.containsAll(selectable), role = Role.Checkbox) { c.seerr.toggleAll() }.probe("seerr-season-all")) {
                                Checkbox(s.chosen.containsAll(selectable), null); Text(tr("All seasons"), Modifier.padding(start = 10.dp, end = 12.dp))
                            }
                        }
                        title.seasons.filter { it.seasonNumber > 0 }.sortedBy { it.seasonNumber }.forEach { season ->
                            val n = season.seasonNumber
                            val state = taken[n]
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.controlFocus(MaterialTheme.shapes.small, enabled = state == null)
                                .toggleable(state == null && n in s.chosen, enabled = state == null, role = Role.Checkbox) { c.seerr.toggleSeason(n) }.probe("seerr-season:$n")) {
                                Checkbox(state == null && n in s.chosen, null, enabled = state == null)
                                Text(listOfNotNull(tr("Season {number}", "number" to n), state?.let(::desktopSeerrStatusText)).joinToString(" · "), Modifier.padding(start = 10.dp, end = 12.dp))
                            }
                        }
                    }
                    val enabled = canRequest && !s.sending && !s.sent && when (title.mediaType) {
                        "movie" -> seerrMovieRequestable(title)
                        else -> seerrSelectableSeasons(title).any { it in s.chosen }
                    }
                    if (!canRequest) Text(desktopSeerrErrorText(SeerrError.PERMISSION), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (title.mediaType != "movie" || seerrMovieRequestable(title) || s.sent) Button(onClick = c.seerr::request, enabled = enabled, modifier = Modifier.controlFocus().probe("seerr-request")) {
                        Text(if (s.sending) tr("Requesting…") else tr("Request"))
                    }
                    if (s.sent) Text(tr("Requested. You'll find it in My requests."), color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("seerr-sent"))
                    s.sendError?.let { Text(desktopSeerrErrorText(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("seerr-send-error")) }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

/**
 * SEERR-07: search's "Not in your library" row, below the library results. Titles the library already has (same name
 * and year, core's rule) are left out.
 */
internal fun LazyListScope.seerrOffersRow(c: DesktopController, search: DesktopSearchState) {
    item(key = "seerr-offers") {
        val seerr by c.seerr.state.collectAsState()
        LaunchedEffect(search.query, seerr.connected) { c.seerr.searchOffers(search.query) }
        val term = normalizeSearch(search.query)
        if (!seerr.connected || term.length < 2 || seerr.offersTerm != term) return@item
        // Not shown: server item types.
        val library = search.rows.flatMap { it.items }.filter { it.type in setOf("Movie", "Series") }.map { it.name to it.productionYear }
        val offers = seerrSearchOffers(seerr.offers, library)
        if (offers.isEmpty()) return@item
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.probe("search-seerr")) {
            ShelfHeading(tr("Not in your library"))
            DesktopLane { items(offers, key = { "${it.mediaType}:${it.id}" }) { t -> SeerrCard(t, "search-seerr:${t.mediaType}:${t.id}", { c.openSeerrTitle(t) }, Modifier.width(150.dp)) } }
        }
    }
}
