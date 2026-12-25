/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.pictureshow.core.homeReachRetryMillis
import kotlinx.coroutines.delay

/**
 * How often Home is read for a server that answers. One slow shelf also reads as out of reach, and a page that is
 * otherwise there must not be read again and again under the viewer for it.
 */
private const val REACH_READS = 3

/** How long Home must have been fine before a new failure is asked about quickly again. */
private const val REACH_STEADY_MILLIS = 60_000L

/**
 * HOME-09: while Home is in front and says the server is out of reach, it asks one small question every so often and,
 * once there is an answer, does what Retry does. The page stays as it is until then, so nothing moves under a remote.
 */
@Composable
internal fun HomeReachRetry(unreachable: Boolean, serverAnswers: suspend () -> Boolean, onRetry: () -> Unit) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val ask by rememberUpdatedState(serverAnswers)
    val retry by rememberUpdatedState(onRetry)
    var attempt by remember { mutableIntStateOf(0) }
    var reads by remember { mutableIntStateOf(0) }
    val front = lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !TvScreensaver.active
    LaunchedEffect(unreachable, front) {
        if (!front) {
            // Somebody is looking again when this comes back, so it is asked quickly again.
            attempt = 0
            return@LaunchedEffect
        }
        if (!unreachable) {
            delay(REACH_STEADY_MILLIS)
            attempt = 0
            reads = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(homeReachRetryMillis(attempt++))
            if (!ask()) {
                reads = 0
            } else if (reads < REACH_READS) {
                reads++
                retry()
            }
        }
    }
}
