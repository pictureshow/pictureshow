/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab as TvTab
import androidx.tv.material3.TabDefaults
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import app.pictureshow.core.Account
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
import app.pictureshow.ui.TvLook
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Requests (Seerr) on TV: the hub, a title with its Request action, and the Settings connect page. */
internal fun NavGraphBuilder.seerrTvScreens(nav: NavHostController, account: () -> Account?) {
    composable(SEERR_ROUTE) {
        account()?.let { current ->
            val vm: SeerrViewModel = koinViewModel(key = "seerr:${current.key}", parameters = { parametersOf(current) })
            SeerrTvHub(vm, current, onOpen = { type, id -> nav.navigate(seerrTitleRoute(type, id)) }) { nav.popBackStack() }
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
            SeerrTvTitle(vm, current) { nav.popBackStack() }
        }
    }
    composable(SEERR_CONNECT_ROUTE) {
        account()?.let { current ->
            val vm: SeerrViewModel = koinViewModel(key = "seerr:${current.key}", parameters = { parametersOf(current) })
            SeerrTvConnect(vm, current, onRequests = {
                nav.navigate(SEERR_ROUTE) { popUpTo(SEERR_CONNECT_ROUTE) { inclusive = true } }
            }) { nav.popBackStack() }
        }
    }
}

private val SeerrTvTabs = listOf("discover", "search", "mine")

@Composable
private fun SeerrTvHub(vm: SeerrViewModel, account: Account, onOpen: (String, Int) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("discover") }
    val tabFocus = remember { SeerrTvTabs.associateWith { FocusRequester() } }
    LaunchedEffect(tab, state.connected) {
        if (!state.connected) return@LaunchedEffect
        when (tab) {
            "discover" -> vm.loadTrending()
            "mine" -> vm.loadRequests()
        }
    }
    // Back from a title returns to the card that opened it, when that card is still on screen; otherwise the tabs.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val returnFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (opened != null) {
            repeat(10) {
                if (runCatching { returnFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                withFrameNanos { }
            }
        }
        tabFocus.getValue(tab).requestFocus()
    }
    val open: (String, Int) -> Unit = { type, id ->
        opened = "$type-$id"
        onOpen(type, id)
    }
    Box(Modifier.fillMaxSize().background(CatalogBackground).padding(horizontal = 48.dp, vertical = 32.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                tr("Requests"),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.semantics { heading() }
            )
            TabRow(
                SeerrTvTabs.indexOf(tab),
                modifier = Modifier.focusProperties { onEnter = { tabFocus[tab]?.requestFocus() } }.focusGroup()
            ) {
                SeerrTvTabs.forEach { next ->
                    TvTab(
                        tab == next,
                        onFocus = {},
                        onClick = { tab = next },
                        modifier = Modifier.height((36 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
                            .focusRequester(tabFocus.getValue(next)).testTag("seerr:tab:$next"),
                        colors = TabDefaults.pillIndicatorTabColors()
                    ) {
                        Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(seerrTabLabel(next), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalSeerrReturn provides SeerrReturn(opened, returnFocus)) {
                when (tab) {
                    "discover" -> SeerrTvDiscover(state, account, vm, open)
                    "search" -> SeerrTvSearch(state, account, vm, open)
                    else -> SeerrTvMine(state, account, vm, open)
                }
            }
        }
    }
}

private class SeerrReturn(val key: String?, val focus: FocusRequester)

private val LocalSeerrReturn = staticCompositionLocalOf<SeerrReturn?> { null }

private fun seerrTabLabel(tab: String) = when (tab) {
    "discover" -> tr("Trending")
    "search" -> tr("Search")
    else -> tr("My requests")
}

@Composable
private fun SeerrTvDiscover(state: SeerrState, account: Account, vm: SeerrViewModel, onOpen: (String, Int) -> Unit) {
    if (state.trendingLoading && state.trending.isEmpty()) StatusLine(tr("Loading…"))
    state.trendingError?.let { error ->
        Message(seerrErrorText(error))
        Action(tr("Retry")) { vm.loadTrending(force = true) }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(24.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        listOf("movie" to tr("Trending movies"), "tv" to tr("Trending series")).forEach { (type, label) ->
            val titles = state.trending.filter { it.mediaType == type }
            if (titles.isNotEmpty()) {
                item(key = type) {
                    SeerrTvShelf(label, titles, account, "discover:$type", {
                        seerrTitleLine(it)
                    }) { onOpen(it.mediaType, it.id) }
                }
            }
        }
    }
}

@Composable
private fun SeerrTvSearch(state: SeerrState, account: Account, vm: SeerrViewModel, onOpen: (String, Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RemoteField(tr("Search Seerr"), state.query, {
            vm.search(it)
        }, onDone = { vm.search(state.query, immediate = true) })
        val term = app.pictureshow.core.normalizeSearch(state.query)
        when {
            state.searching -> StatusLine(tr("Loading…"))
            state.searchError != null -> Message(seerrErrorText(state.searchError))
            term.length < 2 -> StatusLine(tr("Enter at least 2 characters."), announce = false)
            state.searched == term && state.results.isEmpty() -> StatusLine(tr("Seerr found nothing for “{words}”.", "words" to term))
        }
        if (state.results.isNotEmpty()) {
            SeerrTvShelf(tr("Search Seerr"), state.results, account, "search", { seerrTitleLine(it) }) {
                onOpen(it.mediaType, it.id)
            }
        }
    }
}

@Composable
private fun SeerrTvMine(state: SeerrState, account: Account, vm: SeerrViewModel, onOpen: (String, Int) -> Unit) {
    if (state.requestsLoading && state.requests.isEmpty()) StatusLine(tr("Loading…"))
    state.requestsError?.let { error ->
        Message(seerrErrorText(error))
        Action(tr("Retry"), onClick = vm::loadRequests)
    }
    if (!state.requestsLoading && state.requestsError == null && state.requests.isEmpty()) {
        StatusLine(tr("You haven't requested anything yet."))
    }
    if (state.requests.isNotEmpty()) {
        val titles = state.requests.map { it.title ?: SeerrTitle(it.request.media.tmdbId, it.request.type) }
        val lines = state.requests.associate { row ->
            (row.request.type to row.request.media.tmdbId) to seerrStatusText(seerrRequestDisplay(row.request))
        }
        SeerrTvShelf(tr("My requests"), titles, account, "mine", { title ->
            listOf(title.year, lines[title.mediaType to title.id].orEmpty()).filter(String::isNotBlank).joinToString(" · ")
        }) { onOpen(it.mediaType, it.id) }
    }
}

@Composable
private fun seerrTitleLine(title: SeerrTitle): String {
    // For translators: what one title is: a single show, not a list of them.
    val kind = if (title.mediaType == "tv") trIn("one title", "Series") else tr("Movie")
    val status = when (title.status) {
        SeerrStatus.UNKNOWN, SeerrStatus.DELETED -> null
        else -> seerrStatusText(title.status)
    }
    return listOfNotNull(title.year.takeIf(String::isNotBlank), kind, status).joinToString(" · ")
}

/** A row of Seerr titles as the library's own cards, with TMDB posters. */
@Composable
private fun SeerrTvShelf(
    title: String,
    titles: List<SeerrTitle>,
    account: Account,
    tag: String,
    line: @Composable (SeerrTitle) -> String,
    onOpen: (SeerrTitle) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        LazyRow(contentPadding = PaddingValues(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(TvLook.cardGap)) {
            itemsIndexed(titles, key = { _, it -> "${it.mediaType}-${it.id}" }) { index, item ->
                val back = LocalSeerrReturn.current?.takeIf { it.key == "${item.mediaType}-${item.id}" }
                CatalogCard(
                    seerrCardItem(item),
                    account,
                    wide = false,
                    onClick = { onOpen(item) },
                    modifier = Modifier.testTag("seerr:$tag:${item.mediaType}-${item.id}")
                        .then(if (back != null) Modifier.focusRequester(back.focus) else Modifier)
                        .staysInRow(index == 0, index == titles.lastIndex),
                    subtitle = line(item),
                    announceSubtitle = true,
                    artworkUrl = item.poster.orEmpty()
                )
            }
        }
    }
}

@Composable
private fun SeerrTvTitle(vm: SeerrViewModel, account: Account, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by vm.state.collectAsStateWithLifecycle()
    val title = state.title
    if (title == null) {
        Page(tr("Requests")) {
            if (state.titleLoading) StatusLine(tr("Loading…"))
            state.titleError?.let { Message(seerrErrorText(it)) }
            Action(tr("Back"), initial = !state.titleLoading, onClick = onBack)
        }
        return
    }
    val permissions = state.config?.user?.permissions ?: 0L
    val canRequest = seerrCanRequest(permissions, title.mediaType)
    val selectable = seerrSelectableSeasons(title)
    val taken = seerrTakenSeasons(title)
    Page(title.label) {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            CatalogArtwork(
                seerrCardItem(title),
                account,
                false,
                Modifier.width(200.dp).aspectRatio(2f / 3f),
                artworkUrl = title.poster.orEmpty()
            )
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(seerrTitleLine(title), color = MaterialTheme.colorScheme.onSurfaceVariant)
                title.overview?.takeIf(String::isNotBlank)?.let { Text(it, maxLines = 8) }
            }
        }
        when {
            !canRequest -> StatusLine(tr("Your Seerr account can't request this kind of title."))
            title.mediaType == "movie" -> {
                if (seerrMovieRequestable(title)) {
                    Action(
                        if (state.sending) tr("Requesting…") else tr("Request"),
                        Modifier.testTag("seerr:request"),
                        initial = true,
                        enabled = !state.sending,
                        onClick = vm::request
                    )
                } else if (!state.sent) {
                    StatusLine(tr("This is already requested or available."))
                }
            }
            // Right after our own request the confirmation below says it; "already requested" would repeat it.
            selectable.isEmpty() -> if (!state.sent) StatusLine(tr("Every season is already requested or available."))
            else -> {
                val count = state.chosen.count { it in selectable }
                Action(
                    if (state.sending) {
                        tr("Requesting…")
                    } else {
                        trn(count, "Request {n} season", "Request {n} seasons")
                    },
                    Modifier.testTag("seerr:request"),
                    initial = true,
                    enabled = !state.sending && count > 0,
                    onClick = vm::request
                )
                StatusLine(tr("Choose the seasons to request."), announce = false)
                Column(Modifier.widthIn(max = 640.dp)) {
                    TvSettingsToggleRow(
                        tr("All seasons"),
                        selectable.all { it in state.chosen },
                        Modifier.testTag("seerr:season:all"),
                        enabled = !state.sending
                    ) { vm.toggleAll() }
                    title.seasons.filter { it.seasonNumber > 0 && it.episodeCount > 0 }.sortedBy { it.seasonNumber }.forEach { season ->
                        val reason = taken[season.seasonNumber]
                        TvSettingsToggleRow(
                            tr("Season {number}", "number" to season.seasonNumber),
                            season.seasonNumber in state.chosen && reason == null,
                            Modifier.testTag("seerr:season:${season.seasonNumber}"),
                            supportingText = reason?.let(::seerrStatusText)
                                ?: trn(season.episodeCount, "{n} episode", "{n} episodes"),
                            enabled = reason == null && !state.sending
                        ) { vm.toggleSeason(season.seasonNumber) }
                    }
                }
            }
        }
        if (state.sent) StatusLine(tr("Requested. You'll find it in My requests."))
        state.sendError?.let { Message(seerrErrorText(it)) }
        Action(tr("Back"), initial = !canRequest, onClick = onBack)
    }
}

@Composable
private fun SeerrTvConnect(vm: SeerrViewModel, account: Account, onRequests: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by vm.state.collectAsStateWithLifecycle()
    val config = state.config
    if (!state.ready) {
        Page(tr("Connect to Seerr")) { StatusLine(tr("Loading…")) }
        return
    }
    val scroll = androidx.compose.foundation.rememberScrollState()
    Page(tr("Connect to Seerr"), scroll = scroll) {
        if (config != null) {
            Text(tr("Connected to {address} as {user}.", "address" to config.url.substringAfter("://"), "user" to config.user.name))
            val requester = seerrCanRequest(config.user.permissions, "movie") || seerrCanRequest(config.user.permissions, "tv")
            if (!requester) {
                StatusLine(
                    tr("This Seerr account can't make requests. Ask whoever runs Seerr to give it the Request permission.")
                )
            }
            Action(tr("Open Requests"), Modifier.testTag("seerr:open"), initial = true, onClick = onRequests)
            Action(tr("Disconnect"), Modifier.testTag("seerr:disconnect"), onClick = vm::disconnect)
            StatusLine(
                tr("Removes the Seerr sign-in from this device for {user}. Your requests stay on Seerr.", "user" to account.user.name),
                announce = false
            )
            Action(tr("Back"), onClick = onBack)
            return@Page
        }
        var address by rememberSaveable { mutableStateOf("") }
        var useKey by rememberSaveable { mutableStateOf(false) }
        var username by rememberSaveable { mutableStateOf(account.user.name) }
        // Secrets stay out of saved instance state.
        var password by remember { mutableStateOf("") }
        var key by remember { mutableStateOf("") }
        fun connect() = vm.connect(address, key.takeIf { useKey }, username, password)
        Text(
            tr(
                "Jellyseerr and Overseerr let you ask for movies and series your server doesn't have yet. Enter the address you use to open it in a browser."
            ),
            Modifier.widthIn(max = 720.dp)
        )
        // The address field is the first stop and sits near the top: when it takes focus the text field scrolls itself
        // into view by a few pixels and clipped the heading (rc38 on the projector), so the page goes back to its top.
        var addressFocused by remember { mutableStateOf(false) }
        LaunchedEffect(addressFocused) {
            if (addressFocused) {
                withFrameNanos { }
                scroll.animateScrollTo(0)
            }
        }
        Box(Modifier.onFocusChanged { addressFocused = it.hasFocus }) {
            RemoteField(
                tr("Seerr address"),
                address,
                { address = it },
                initial = true,
                enabled = !state.connecting
            )
        }
        StatusLine(tr("For example, requests.example.com or seerr.home.example:5055"), announce = false)
        Column(Modifier.widthIn(max = 640.dp)) {
            TvSettingsRow(
                tr("Sign in with Jellyfin"),
                null,
                Modifier.testTag("seerr:method:jellyfin"),
                enabled = !state.connecting,
                selected = !useKey,
                onClick = { useKey = false },
                leading = { TvSettingsRadioIndicator(!useKey) }
            )
            TvSettingsRow(
                tr("Use an API key"),
                null,
                Modifier.testTag("seerr:method:key"),
                enabled = !state.connecting,
                selected = useKey,
                onClick = { useKey = true },
                leading = { TvSettingsRadioIndicator(useKey) }
            )
        }
        if (useKey) {
            RemoteField(tr("API key"), key, {
                key = it
            }, password = true, enabled = !state.connecting) { connect() }
            StatusLine(
                tr(
                    "In Seerr: Settings, General, API Key. Requests are still made as you: your Jellyfin account must be imported into Seerr."
                ),
                announce = false
            )
        } else {
            RemoteField(tr("Jellyfin username"), username, { username = it }, enabled = !state.connecting)
            RemoteField(tr("Jellyfin password"), password, {
                password = it
            }, password = true, enabled = !state.connecting) {
                connect()
            }
            StatusLine(tr("Saved encrypted on this device so Pictureshow can renew the Seerr sign-in when it lapses."), announce = false)
        }
        Action(
            if (state.connecting) tr("Connecting…") else tr("Connect"),
            Modifier.testTag("seerr:connect"),
            enabled = !state.connecting && address.isNotBlank() && (if (useKey) key.isNotBlank() else username.isNotBlank()),
            onClick = ::connect
        )
        state.connectError?.let { Message(seerrErrorText(it)) }
        Action(tr("Back"), onClick = onBack)
    }
}
