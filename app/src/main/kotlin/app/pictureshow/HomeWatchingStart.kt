/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

/** How long Home's window must have been covered before getting it back reads Home again. */
internal const val HOME_REFOCUS_REFRESH_MS = 10_000L

/**
 * HOME-30: Home reads its rows again when its window gets the focus back after being covered a while (a system panel,
 * another app's overlay), as it does when it comes back to the front, so what another device played shows here too.
 */
@Composable
internal fun HomeRefreshOnWindowFocus(refresh: () -> Unit) {
    val focused = LocalWindowInfo.current.isWindowFocused
    val current by rememberUpdatedState(refresh)
    var lostAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(focused) {
        if (!focused) {
            lostAt = SystemClock.elapsedRealtime()
        } else if (lostAt > 0 && SystemClock.elapsedRealtime() - lostAt >= HOME_REFOCUS_REFRESH_MS) {
            lostAt = 0
            current()
        }
    }
}

/**
 * HOME-30 on touch: when Continue watching starts with a different title than it last showed, the row scrolls back to
 * its start so that title is in view. A keyed lazy row otherwise keeps its old first card where it was, which left the
 * new first title just off the left edge. A viewer who has moved the row since Home came to the front keeps their place.
 */
@Composable
internal fun ShowWatchingFromStart(state: LazyListState, ids: List<String>) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var seenFirst by rememberSaveable { mutableStateOf<String?>(null) }
    // The viewer moved the row since Home came to the front. Not saved: Home coming back from a title's page (a new
    // composition) or from the player starts over, and what they had scrolled to before is no reason to hide what they
    // just watched, also when the row's news arrives a moment after Home does (rc67 use pass).
    var moved by remember { mutableStateOf(false) }
    val first = ids.firstOrNull()
    val currentFirst by rememberUpdatedState(first)
    LaunchedEffect(lifecycle, state) {
        if (lifecycle != Lifecycle.State.RESUMED) {
            moved = false
        } else {
            snapshotFlow { state.isScrollInProgress }.collect { scrolling ->
                if (scrolling) {
                    moved = true
                } else if (moved && state.firstVisibleItemIndex == 0) {
                    // Back at the start by their own hand: what the row begins with now is what they have seen.
                    moved = false
                    currentFirst?.let { seenFirst = it }
                }
            }
        }
    }
    LaunchedEffect(lifecycle, first) {
        if (lifecycle != Lifecycle.State.RESUMED || first == null) return@LaunchedEffect
        // The card the row starts with, not the sliver of the one before it showing in the start padding.
        val shown = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }?.key
        // The row keeps its first card by key: still the old first card means the viewer was at the start.
        val along = moved && (state.isScrollInProgress || state.firstVisibleItemIndex > 0 && shown != seenFirst)
        val place = app.pictureshow.core.watchingPlace(seenFirst, ids, null, 0, along)
        // Asked for unconditionally: this can run before the row's next layout, which would keep the old first card.
        if (place.fromStart) state.requestScrollToItem(0)
        if (!along) seenFirst = first
    }
}

/** HOME-31: a row standing at its start shows what comes in there; a keyed lazy row alone leaves it off the left edge. */
@Composable
internal fun StaysAtItsStart(state: LazyListState, first: String?) {
    val seen = remember { arrayOfNulls<String>(1) }
    SideEffect {
        val before = seen[0]
        seen[0] = first
        if (before != null && before != first && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
            state.requestScrollToItem(0)
        }
    }
}
