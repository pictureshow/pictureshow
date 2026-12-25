/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.normalizeSearch
import app.pictureshow.core.seerr.SeerrStatus
import app.pictureshow.core.seerr.SeerrTitle
import app.pictureshow.core.seerr.seerrCanRequest
import app.pictureshow.core.seerr.seerrMovieRequestable
import app.pictureshow.core.seerr.seerrRequestDisplay
import app.pictureshow.core.seerr.seerrSelectableSeasons
import app.pictureshow.core.seerr.seerrTakenSeasons
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.PrimaryTabRow
import app.pictureshow.ui.look.SegmentedButton
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Requests (Seerr) on phone and tablet: the Requests tab, a title with its Request action, and the connect page. */
internal fun NavGraphBuilder.seerrTouchScreens(nav: NavHostController, account: () -> Account?) {
    composable(SEERR_ROUTE) {
        account()?.let { current ->
            val vm: SeerrViewModel = koinViewModel(key = "seerr:${current.key}", parameters = { parametersOf(current) })
            TouchSeerrHub(vm, current) { type, id -> nav.navigate(seerrTitleRoute(type, id)) }
        }
    }
    composable(
        SEERR_TITLE_ROUTE,
        arguments = listOf(navArgument("type") { type = NavType.StringType }, navArgument("id") { type = NavType.IntType })
    ) { entry ->
        account()?.let { current ->
            val vm: SeerrViewModel = koinViewModel(key = "seerr:${current.key}", parameters = { parametersOf(current) })
            val type = entry.arguments?.getString("type").orEmpty()
            val id = entry.arguments?.getInt("id") ?: 0
            LaunchedEffect(type, id) { vm.openTitle(type, id) }
            TouchSeerrTitle(vm, current) { nav.popBackStack() }
        }
    }
    composable(SEERR_CONNECT_ROUTE) {
        account()?.let { current ->
            val vm: SeerrViewModel = koinViewModel(key = "seerr:${current.key}", parameters = { parametersOf(current) })
            TouchSeerrConnect(vm, current, onRequests = {
                nav.navigate(SEERR_ROUTE) { popUpTo(SEERR_CONNECT_ROUTE) { inclusive = true } }
            }) { nav.popBackStack() }
        }
    }
}

private val SeerrTouchTabs = listOf("discover", "search", "mine")

@Composable
private fun TouchSeerrHub(vm: SeerrViewModel, account: Account, onOpen: (String, Int) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("discover") }
    LaunchedEffect(tab, state.connected) {
        if (!state.connected) return@LaunchedEffect
        when (tab) {
            "discover" -> vm.loadTrending()
            "mine" -> vm.loadRequests()
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize().testTag("touch:seerr")) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TouchCatalogHeading(tr("Requests"))
        }
        PrimaryTabRow(SeerrTouchTabs.indexOf(tab)) {
            SeerrTouchTabs.forEach { next ->
                Tab(
                    selected = tab == next,
                    onClick = { tab = next },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:seerr:tab:$next")
                ) {
                    Text(
                        when (next) {
                            "discover" -> tr("Trending")
                            "search" -> tr("Search")
                            else -> tr("My requests")
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            when (tab) {
                "discover" -> {
                    item(key = "status") {
                        Column(Modifier.padding(horizontal = touchMargin()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.trendingLoading &&
                                state.trending.isEmpty()
                            ) {
                                TouchCatalogLoading(tr("Loading…"))
                            }
                            TouchCatalogError(
                                state.trendingError?.let {
                                    seerrErrorText(it)
                                }
                            ) { vm.loadTrending(force = true) }
                        }
                    }
                    listOf("movie" to tr("Trending movies"), "tv" to tr("Trending series")).forEach { (type, label) ->
                        val titles = state.trending.filter { it.mediaType == type }
                        if (titles.isNotEmpty()) {
                            item(key = type) {
                                val lines = titles.associate { (it.mediaType to it.id) to seerrTouchLine(it) }
                                SeerrTouchShelf(label, titles.map(::seerrCardItem), account, seerrArtwork(titles), {
                                    lines[seerrKey(it)]
                                }) { item -> seerrKey(item)?.let { (t, id) -> onOpen(t, id) } }
                            }
                        }
                    }
                }
                "search" -> {
                    item(key = "query") {
                        Column(Modifier.padding(horizontal = touchMargin()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.query,
                                onValueChange = { vm.search(it) },
                                label = { Text(tr("Search Seerr")) },
                                placeholder = { Text(tr("Movies and series, in your library or not")) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = {
                                    keyboard?.hide()
                                    vm.search(state.query, immediate = true)
                                }),
                                modifier = Modifier.fillMaxWidth().testTag("touch:seerr:query")
                            )
                            val term = normalizeSearch(state.query)
                            val searchError = state.searchError
                            when {
                                state.searching -> TouchCatalogLoading(tr("Loading…"))
                                searchError != null -> TouchMessage(seerrErrorText(searchError))
                                term.length < 2 -> Text(
                                    tr("Enter at least 2 characters."),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                state.searched == term && state.results.isEmpty() ->
                                    Text(tr("Seerr found nothing for “{words}”.", "words" to term))
                            }
                        }
                    }
                    if (state.results.isNotEmpty()) {
                        item(key = "results") {
                            val lines = state.results.associate { (it.mediaType to it.id) to seerrTouchLine(it) }
                            SeerrTouchShelf(
                                tr("Search Seerr"),
                                state.results.map(::seerrCardItem),
                                account,
                                seerrArtwork(state.results),
                                {
                                    lines[seerrKey(it)]
                                }
                            ) { item ->
                                keyboard?.hide()
                                seerrKey(item)?.let { (t, id) -> onOpen(t, id) }
                            }
                        }
                    }
                }
                else -> {
                    item(key = "status") {
                        Column(Modifier.padding(horizontal = touchMargin()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.requestsLoading &&
                                state.requests.isEmpty()
                            ) {
                                TouchCatalogLoading(tr("Loading…"))
                            }
                            TouchCatalogError(state.requestsError?.let { seerrErrorText(it) }, vm::loadRequests)
                            if (!state.requestsLoading && state.requestsError == null && state.requests.isEmpty()) {
                                Text(tr("You haven't requested anything yet."))
                            }
                        }
                    }
                    if (state.requests.isNotEmpty()) {
                        item(key = "mine") {
                            val titles = state.requests.map { it.title ?: SeerrTitle(it.request.media.tmdbId, it.request.type) }
                            val lines = state.requests.associate { row ->
                                val title = row.title
                                (row.request.type to row.request.media.tmdbId) to listOf(
                                    title?.year.orEmpty(),
                                    seerrStatusText(seerrRequestDisplay(row.request))
                                ).filter(String::isNotBlank).joinToString(" · ")
                            }
                            SeerrTouchShelf(
                                tr("My requests"),
                                titles.map(::seerrCardItem),
                                account,
                                seerrArtwork(titles),
                                {
                                    lines[seerrKey(it)]
                                }
                            ) { item -> seerrKey(item)?.let { (t, id) -> onOpen(t, id) } }
                        }
                    }
                }
            }
        }
    }
}

/** The (type, TMDB id) a [seerrCardItem] stands for. */
private fun seerrKey(item: MediaItem): Pair<String, Int>? {
    val rest = item.id.removePrefix(SEERR_ITEM_PREFIX).takeIf { item.id.startsWith(SEERR_ITEM_PREFIX) } ?: return null
    val id = rest.substringAfter('-').toIntOrNull() ?: return null
    return rest.substringBefore('-') to id
}

private fun seerrArtwork(titles: List<SeerrTitle>): (MediaItem) -> String? {
    val posters = titles.associate { seerrCardItem(it).id to it.poster.orEmpty() }
    return { posters[it.id] }
}

@Composable
private fun seerrTouchLine(title: SeerrTitle): String {
    // For translators: what one title is: a single show, not a list of them.
    val kind = if (title.mediaType == "tv") trIn("one title", "Series") else tr("Movie")
    val status = when (title.status) {
        SeerrStatus.UNKNOWN, SeerrStatus.DELETED -> null
        else -> seerrStatusText(title.status)
    }
    return listOfNotNull(title.year.takeIf(String::isNotBlank), kind, status).joinToString(" · ")
}

/** A shelf of Seerr titles as the library's own cards, posters from TMDB without server credentials. */
@Composable
internal fun SeerrTouchShelf(
    title: String,
    items: List<MediaItem>,
    account: Account,
    artwork: (MediaItem) -> String?,
    subtitle: (MediaItem) -> String?,
    onOpen: (MediaItem) -> Unit
) {
    val shortWindow = isShortTouchWindow()
    Column(verticalArrangement = Arrangement.spacedBy(if (shortWindow) 8.dp else 12.dp)) {
        TouchCatalogHeading(title, Modifier.padding(horizontal = touchMargin()), section = true)
        LazyRow(
            state = rememberLazyListState(),
            contentPadding = PaddingValues(horizontal = touchMargin()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items, key = MediaItem::id) { item ->
                val line = subtitle(item)
                app.pictureshow.ui.CatalogCard(
                    item,
                    account,
                    false,
                    { onOpen(item) },
                    Modifier.width(if (shortWindow) 116.dp else 136.dp),
                    tag = "touch:seerr:card:${item.id}",
                    announcement = if (line.isNullOrBlank()) catalogAnnouncement(item) else "${catalogAnnouncement(item)}, $line",
                    subtitle = line,
                    artworkUrl = artwork(item)
                )
            }
        }
    }
}

@Composable
private fun TouchSeerrTitle(vm: SeerrViewModel, account: Account, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by vm.state.collectAsStateWithLifecycle()
    val title = state.title
    if (title == null) {
        TouchPage(tr("Requests"), onBack) {
            if (state.titleLoading) TouchCatalogLoading(tr("Loading…"))
            TouchMessage(state.titleError?.let { seerrErrorText(it) })
        }
        return
    }
    val canRequest = seerrCanRequest(state.config?.user?.permissions ?: 0L, title.mediaType)
    val selectable = seerrSelectableSeasons(title)
    val taken = seerrTakenSeasons(title)
    TouchPage(title.label, onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            app.pictureshow.ui.CatalogArtwork(
                seerrCardItem(title),
                account,
                false,
                Modifier.width(120.dp).aspectRatio(2f / 3f),
                artworkUrl = title.poster.orEmpty()
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(seerrTouchLine(title), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        title.overview?.takeIf(String::isNotBlank)?.let { Text(it) }
        when {
            !canRequest -> Text(tr("Your Seerr account can't request this kind of title."))
            title.mediaType == "movie" -> if (seerrMovieRequestable(title)) {
                TouchAction(
                    if (state.sending) tr("Requesting…") else tr("Request"),
                    Modifier.testTag("touch:seerr:request"),
                    enabled = !state.sending,
                    onClick = vm::request
                )
            } else if (!state.sent) {
                Text(tr("This is already requested or available."))
            }
            // Right after our own request the confirmation below says it; "already requested" would repeat it.
            selectable.isEmpty() -> if (!state.sent) Text(tr("Every season is already requested or available."))
            else -> {
                val count = state.chosen.count { it in selectable }
                Text(tr("Choose the seasons to request."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TouchSwitchRow(
                    tr("All seasons"),
                    null,
                    selectable.all { it in state.chosen },
                    "touch:seerr:season:all",
                    enabled = !state.sending
                ) { vm.toggleAll() }
                title.seasons.filter { it.seasonNumber > 0 && it.episodeCount > 0 }.sortedBy { it.seasonNumber }.forEach { season ->
                    val reason = taken[season.seasonNumber]
                    TouchSwitchRow(
                        tr("Season {number}", "number" to season.seasonNumber),
                        reason?.let(::seerrStatusText)
                            ?: trn(season.episodeCount, "{n} episode", "{n} episodes"),
                        season.seasonNumber in state.chosen && reason == null,
                        "touch:seerr:season:${season.seasonNumber}",
                        enabled = reason == null && !state.sending
                    ) { vm.toggleSeason(season.seasonNumber) }
                }
                TouchAction(
                    if (state.sending) {
                        tr("Requesting…")
                    } else {
                        trn(count, "Request {n} season", "Request {n} seasons")
                    },
                    Modifier.testTag("touch:seerr:request"),
                    enabled = !state.sending && count > 0,
                    onClick = vm::request
                )
            }
        }
        if (state.sent) Text(tr("Requested. You'll find it in My requests."))
        TouchMessage(state.sendError?.let { seerrErrorText(it) })
    }
}

@Composable
private fun TouchSeerrConnect(vm: SeerrViewModel, account: Account, onRequests: () -> Unit, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val config = state.config
    val keyboard = LocalSoftwareKeyboardController.current
    TouchPage(tr("Connect to Seerr"), onBack) {
        if (!state.ready) {
            TouchCatalogLoading(tr("Loading…"))
            return@TouchPage
        }
        if (config != null) {
            Text(tr("Connected to {address} as {user}.", "address" to config.url.substringAfter("://"), "user" to config.user.name))
            val requester = seerrCanRequest(config.user.permissions, "movie") || seerrCanRequest(config.user.permissions, "tv")
            if (!requester) {
                TouchMessage(
                    tr("This Seerr account can't make requests. Ask whoever runs Seerr to give it the Request permission.")
                )
            }
            TouchAction(tr("Open Requests"), Modifier.testTag("touch:seerr:open"), onClick = onRequests)
            TouchRemoveAction(tr("Disconnect"), onClick = vm::disconnect)
            Text(
                tr("Removes the Seerr sign-in from this device for {user}. Your requests stay on Seerr.", "user" to account.user.name),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@TouchPage
        }
        var address by rememberSaveable { mutableStateOf("") }
        var useKey by rememberSaveable { mutableStateOf(false) }
        var username by rememberSaveable { mutableStateOf(account.user.name) }
        // Secrets stay out of saved instance state.
        var password by remember { mutableStateOf("") }
        var key by remember { mutableStateOf("") }
        var reveal by remember { mutableStateOf(false) }
        val ready = address.isNotBlank() && (if (useKey) key.isNotBlank() else username.isNotBlank())
        fun connect() {
            keyboard?.hide()
            if (ready) vm.connect(address, key.takeIf { useKey }, username, password)
        }
        Text(
            tr(
                "Jellyseerr and Overseerr let you ask for movies and series your server doesn't have yet. Enter the address you use to open it in a browser."
            )
        )
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            label = { Text(tr("Seerr address")) },
            supportingText = { Text(tr("For example, requests.example.com or seerr.home.example:5055")) },
            singleLine = true,
            enabled = !state.connecting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag("touch:seerr:address")
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(false to tr("Sign in with Jellyfin"), true to tr("Use an API key")).forEachIndexed {
                    index,
                    (key, label)
                ->
                SegmentedButton(
                    selected = useKey == key,
                    onClick = { useKey = key },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                    enabled = !state.connecting,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(if (key) "touch:seerr:method:key" else "touch:seerr:method:jellyfin")
                ) { Text(label, maxLines = 2) }
            }
        }
        val secretTransform = if (reveal) VisualTransformation.None else PasswordVisualTransformation()
        val revealButton: @Composable () -> Unit = {
            TextButton(onClick = {
                reveal = !reveal
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (reveal) tr("Hide") else tr("Show")) }
        }
        if (useKey) {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text(tr("API key")) },
                supportingText = {
                    Text(
                        tr(
                            "In Seerr: Settings, General, API Key. Requests are still made as you: your Jellyfin account must be imported into Seerr."
                        )
                    )
                },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretTransform,
                trailingIcon = revealButton,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false
                ),
                keyboardActions = KeyboardActions(onDone = { connect() }),
                modifier = Modifier.fillMaxWidth().testTag("touch:seerr:key")
            )
        } else {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(tr("Jellyfin username")) },
                singleLine = true,
                enabled = !state.connecting,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("touch:seerr:username")
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(tr("Jellyfin password")) },
                supportingText = { Text(tr("Saved encrypted on this device so Pictureshow can renew the Seerr sign-in when it lapses.")) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretTransform,
                trailingIcon = revealButton,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false
                ),
                keyboardActions = KeyboardActions(onDone = { connect() }),
                modifier = Modifier.fillMaxWidth().testTag("touch:seerr:password")
            )
        }
        TouchAction(
            if (state.connecting) tr("Connecting…") else tr("Connect"),
            Modifier.testTag("touch:seerr:connect"),
            enabled = !state.connecting && ready,
            onClick = ::connect
        )
        TouchMessage(state.connectError?.let { seerrErrorText(it) })
    }
}
