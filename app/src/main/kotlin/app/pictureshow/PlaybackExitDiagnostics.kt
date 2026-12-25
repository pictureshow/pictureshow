/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import app.pictureshow.core.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * Call at the navigation host, so removing the player cannot cancel its bounded exit observation. The exit takes the
 * item the player shows when it leaves: after Next, Back returns to that episode's page in place of the one it was
 * opened from ([playbackExitReplacesDetail]).
 */
@Composable
internal fun rememberPlaybackExit(nav: NavHostController, handoff: PlaybackExitHandoff? = null): (MediaItem?) -> Unit {
    val scope = rememberCoroutineScope()
    val host = LocalView.current
    DisposableEffect(nav, handoff) {
        val listener = NavController.OnDestinationChangedListener { controller, _, _ ->
            handoff?.destinationChanged(controller.currentBackStackEntry?.id)
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }
    return remember<(MediaItem?) -> Unit>(nav, scope, host, handoff) {
        { current ->
            val below = nav.previousBackStackEntry?.takeIf { it.destination.route?.substringBefore('?') == "item" }
            val started = nav.currentBackStackEntry?.takeIf { it.destination.route?.substringBefore('?') == "player" }
                ?.arguments?.getString("item")?.let { runCatching { Json.decodeFromString<MediaItem>(it) }.getOrNull() }
            val shown = below?.arguments?.getString("item")?.let { runCatching { Json.decodeFromString<MediaItem>(it) }.getOrNull() }
            if (below != null && current != null && playbackExitReplacesDetail(started?.id, shown?.id, current)) {
                // One transaction: the player and the left episode's page go, the playing episode's page opens.
                nav.navigate(itemRoute(current)) { popUpTo(below.destination.id) { inclusive = true } }
            } else {
                // The viewer moved on in the player: the season, playlist or collection page opens where they got to.
                if (current != null && current.id != started?.id) {
                    below?.savedStateHandle?.set(LEFT_ON, current.id)
                    if (current.seasonId != started?.seasonId) below?.savedStateHandle?.set(LEFT_IN, current.seasonId)
                }
                nav.popBackStack()
            }
            nav.currentBackStackEntry?.takeIf { it.destination.route?.substringBefore('?') == "item" }?.let { entry ->
                val page = entry.arguments?.getString("item")
                    ?.let { runCatching { Json.decodeFromString<MediaItem>(it) }.getOrNull() }
                // Only a title's page tells the handoff when it is ready: on any other page the remote would stay held.
                if (page == null || opensDetail(page)) handoff?.begin(entry.id)
            }
            scope.launch { reportPlaybackExitDestination(nav, host) }
        }
    }
}

private const val LEFT_ON = "player:left-on"
private const val LEFT_IN = "player:left-in"

/** The title the viewer was on when they left the player, where it isn't the one this page started. */
internal val LocalLeftOn = staticCompositionLocalOf<String?> { null }

/** Its season, where the player went on into another one than it started in. */
internal val LocalLeftInSeason = staticCompositionLocalOf<String?> { null }

@Composable
internal fun rememberLeftInSeason(entry: NavBackStackEntry): String? = remember(entry) { entry.savedStateHandle.remove<String>(LEFT_IN) }

/** Read once: moving on this page and opening it again keeps the viewer's own place. */
@Composable
internal fun rememberLeftOn(entry: NavBackStackEntry): String? = remember(entry) { entry.savedStateHandle.remove<String>(LEFT_ON) }

/** Whether [item] opens a title's own page (film, show, season, episode), not a list of titles or a person. */
internal fun opensDetail(item: MediaItem): Boolean = when (item.type) {
    "Series", "Season" -> true
    "Person", "CollectionFolder", "BoxSet", "Playlist", "Folder" -> false
    else -> !item.isFolder
}

/**
 * The page under the player was the started episode's own, and the player moved on (Next, the card or autoplay) to
 * another item: Back lands on the page of what was playing, not on the one left behind (play-through 2026-12-17,
 * tv23). A page of something else (the series, a season, a collection) stays, and updates itself.
 */
internal fun playbackExitReplacesDetail(startedId: String?, detailId: String?, current: MediaItem): Boolean =
    startedId != null && detailId == startedId && current.id != startedId && current.type in setOf("Episode", "Movie", "Video")

/** Read Compose input focus without depending on an accessibility service having queried its nodes. */
internal fun playbackContentFocused(host: View): Boolean? = runCatching {
    val owner = (host as? RootForTest)?.semanticsOwner ?: return@runCatching null
    fun focused(node: SemanticsNode): Boolean {
        if (node.config.contains(SemanticsProperties.HideFromAccessibility) || node.boundsInRoot.isEmpty) return false
        return node.config.getOrNull(SemanticsProperties.Focused) == true || node.children.any(::focused)
    }
    focused(owner.rootSemanticsNode)
}.getOrNull()

internal suspend fun reportPlaybackExitDestination(nav: NavHostController, host: View) {
    // One bounded snapshot, not a promise that a slow return has settled. Never delay navigation.
    delay(1_000)
    val entry = nav.currentBackStackEntry
    val destination = when (entry?.destination?.route?.substringBefore('?')) {
        "item" -> "item"
        "home" -> "home"
        "search" -> "search"
        "player" -> "player"
        null -> "none"
        else -> "other"
    }
    // Deliberately no route arguments, item titles, node labels or account data.
    val contentFocused = playbackContentFocused(host) ?: "unknown"
    PlaybackDiagnostics.write(
        "exit-destination sampleMs=1000 destination=$destination lifecycle=${entry?.lifecycle?.currentState ?: "none"} " +
            "windowFocused=${host.hasWindowFocus()} viewFocused=${host.hasFocus()} contentFocused=$contentFocused"
    )
}
