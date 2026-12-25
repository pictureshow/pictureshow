/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import app.pictureshow.core.Account
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isMissing
import app.pictureshow.core.isResumable
import app.pictureshow.core.isWatched
import app.pictureshow.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val REMOVE_FROM_WATCHING get() = tr("Remove from Continue watching")
internal val PUT_BACK_IN_WATCHING get() = tr("Put back in Continue watching")

/** An episode takes its show with it, so the note says when the show is back. */
internal fun removedNote(item: MediaItem): String = item.seriesName?.takeIf { item.type == "Episode" && it.isNotBlank() }
    ?.let { tr("Removed from Continue watching. {show} comes back when you watch it again.", "show" to it) }
    ?: tr("Removed from Continue watching.")

private val CARD_MENU_TYPES = setOf("Movie", "Episode", "Video", "Series", "Season")

/** CAT-40: what holding OK (or the remote's Menu key, or a finger) on a title's card opens. Each change can be undone where it was made. */
internal class CardMenuState(
    title: MediaItem,
    /** The card stands in Continue watching, the one place it can be taken out of. */
    private val inWatching: Boolean,
    private val account: Account,
    private val session: CatalogSession,
    private val scope: CoroutineScope,
    private val onPlay: (MediaItem) -> Unit,
    private val onOpen: (MediaItem) -> Unit,
    private val onClosed: () -> Unit
) : TitleMenuHost {
    private var item by mutableStateOf(session.newest(title))
    private var note by mutableStateOf<String?>(null)
    private var takenOut by mutableStateOf(false)
    private var busy = false
    private var changed = false

    /** One of the changes was the watched mark, which replaces the place. */
    private var marked = false
    private var moved = false
    override var isOpen by mutableStateOf(true)
        private set
    private var asking by mutableStateOf(false)
    override val inside get() = asking
    override val page
        get() = if (asking) {
            wholeShowPage(item, cancel = ::back) {
                asking = false
                markWatched()
            }
        } else {
            TitleMenuPage(app.pictureshow.core.episodeTitle(item), rows(), note, key = "menu")
        }

    override fun back() {
        if (asking) asking = false else close()
    }

    private fun markWatched() {
        session.playedChoice(item.id)
        change(mark = true) { played(account, item.id, !item.userData.played, markedNow()) }
    }

    /** The page behind hears of the changes once the menu is gone, so its card never leaves from under an open menu. */
    override fun close() {
        if (!isOpen) return
        isOpen = false
        if (moved) {
            session.watchingChanged(item, out = takenOut)
        } else if (changed) {
            session.changed(item, placeStands = !marked)
        }
        onClosed()
    }

    private fun rows(): List<TitleMenuRow> = buildList {
        if (item.type != "Season" && !item.isMissing && !item.isEmptyContainer) {
            add(TitleMenuRow("play", if (item.isResumable) tr("Resume") else tr("Play"), onClick = ::play))
        }
        add(
            // For translators: a button: open the page of this title.
            TitleMenuRow("open", tr("Open")) {
                close()
                onOpen(item)
            }
        )
        if (!item.isMissing && !item.isEmptyContainer) {
            add(
                TitleMenuRow("watched", if (item.isWatched) tr("Mark unwatched") else tr("Mark watched")) {
                    if (item.type == "Series") asking = true else markWatched()
                }
            )
        }
        add(
            TitleMenuRow("favorite", if (item.userData.isFavorite) tr("Remove from favorites") else tr("Add to favorites")) {
                change { favorite(account, item.id, !item.userData.isFavorite) }
            }
        )
        if (inWatching) {
            add(
                TitleMenuRow("watching", if (takenOut) PUT_BACK_IN_WATCHING else REMOVE_FROM_WATCHING) {
                    task {
                        val answer = if (takenOut) session.putBackInWatching(account, item) else session.takeOutOfWatching(account, item)
                        when (answer) {
                            is ClientResult.Failure -> note = answer.error.message
                            is ClientResult.Success -> {
                                item = answer.value
                                takenOut = !takenOut
                                moved = true
                                note = if (takenOut) removedNote(item) else null
                            }
                        }
                    }
                }
            )
        }
    }

    private fun play() {
        if (item.type != "Series") {
            close()
            onPlay(item)
            return
        }
        task {
            val next = session.call(account) { nextUp(account, item.id) }
            val first = (next as? ClientResult.Success)?.value?.items?.firstOrNull()
            val answer = if (first != null) ClientResult.Success(first) else firstEpisode()
            // The viewer has closed the menu and gone on.
            if (!isOpen) return@task
            when (answer) {
                is ClientResult.Failure -> note = answer.error.message
                is ClientResult.Success -> answer.value?.let {
                    close()
                    onPlay(it)
                } ?: run { note = tr("There are no episodes to play.") }
            }
        }
    }

    /** A show nobody has begun, or one watched to its end: its first episode, as its page's Play does. */
    private suspend fun firstEpisode(): ClientResult<MediaItem?> {
        val query = BrowseQuery(item.id, "Episode", recursive = true, sortBy = "ParentIndexNumber,IndexNumber", limit = 100)
        return when (val answer = session.call(account) { items(account, query) }) {
            is ClientResult.Failure -> answer
            is ClientResult.Success -> {
                val playable = answer.value.items.filter { !it.isMissing }
                ClientResult.Success(playable.firstOrNull { (it.parentIndexNumber ?: 0) > 0 } ?: playable.firstOrNull())
            }
        }
    }

    private fun change(
        mark: Boolean = false,
        send: suspend app.pictureshow.core.CatalogService.() -> ClientResult<app.pictureshow.core.ItemUserData>
    ) = task {
        when (val answer = session.call(account, send)) {
            is ClientResult.Failure -> note = answer.error.message
            is ClientResult.Success -> {
                if (mark) marked = true
                item = item.copy(userData = answer.value).let { if (marked) it else session.newest(it) }
                changed = true
                note = null
            }
        }
    }

    /** One change at a time: a second press while the server answers would undo the first. */
    private fun task(run: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                run()
            } finally {
                busy = false
            }
        }
    }
}

/** Where cards ask for their menu. [opener] is null while nobody is signed in, and a card then has none. */
internal class CardMenus {
    var opener by mutableStateOf<((MediaItem, Boolean) -> Unit)?>(null)

    /** What holding [item]'s card does, or null for what has no menu (a person, a library, a genre). */
    fun hold(item: MediaItem, inWatching: Boolean): (() -> Unit)? {
        val open = opener?.takeIf { item.type in CARD_MENU_TYPES && item.extraType == null } ?: return null
        return { open(item, inWatching) }
    }
}

internal val LocalCardMenus = staticCompositionLocalOf<CardMenus?> { null }

/** Draws the open menu over the whole app and answers for its cards. */
@Composable
internal fun CardMenuHost(account: Account?, session: CatalogSession, nav: NavHostController, touch: Boolean) {
    val menus = LocalCardMenus.current ?: return
    val scope = rememberCoroutineScope()
    var open by remember(account?.key) { mutableStateOf<CardMenuState?>(null) }
    val current by rememberUpdatedState(session)
    DisposableEffect(menus, account) {
        menus.opener = account?.let { viewer ->
            { item, inWatching ->
                if (open == null) {
                    open = CardMenuState(
                        item,
                        inWatching,
                        viewer,
                        current,
                        scope,
                        onPlay = { current.newest(it).let { now -> nav.navigate(playerRoute(now, resumesOnPress(now))) } },
                        onOpen = { nav.navigate(itemRoute(it)) },
                        onClosed = { open = null }
                    )
                }
            }
        }
        onDispose { menus.opener = null }
    }
    open?.let { if (touch) TouchTitleMenu(it) else TvTitleMenu(it) }
}
