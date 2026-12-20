/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
 * new first title just off the left edge. A viewer scrolled along the row with Home in front keeps their place.
 */
@Composable
internal fun ShowWatchingFromStart(state: LazyListState, ids: List<String>) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var seenFirst by rememberSaveable { mutableStateOf<String?>(null) }
    // Home left the front since the row was last seen; a viewer coming back is never "along" it.
    var away by rememberSaveable { mutableStateOf(false) }
    val first = ids.firstOrNull()
    LaunchedEffect(lifecycle, first) {
        if (lifecycle != Lifecycle.State.RESUMED) {
            away = true
            return@LaunchedEffect
        }
        if (first == null) return@LaunchedEffect
        // The card the row starts with, not the sliver of the one before it showing in the start padding.
        val shown = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }?.key
        // The row keeps its first card by key: still the old first card means the viewer was at the start.
        val along = !away && (state.isScrollInProgress || state.firstVisibleItemIndex > 0 && shown != seenFirst)
        val place = app.pictureshow.core.watchingPlace(seenFirst, ids, null, 0, along)
        // Asked for unconditionally: this can run before the row's next layout, which would keep the old first card.
        if (place.fromStart) state.requestScrollToItem(0)
        if (!along) seenFirst = first
        away = false
    }
}
