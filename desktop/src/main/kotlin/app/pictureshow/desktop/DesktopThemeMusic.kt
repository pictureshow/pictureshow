/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import kotlin.math.cbrt
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val THEME_LOUDNESS = .35

/**
 * SET-28: a film's or show's own theme, once and quietly, while its page is open. It ends when the page is left or
 * covered by the player, and never plays over music the viewer started. Nothing about it is reported to the server.
 */
@Composable
internal fun DesktopThemeMusic(account: Account, item: MediaItem, c: DesktopController) {
    if (!LocalDesktopLook.current.themeMusic || item.type !in setOf("Movie", "Series", "Season")) return
    var played by rememberSaveable(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        // Passing through a page on the way elsewhere stays silent.
        delay(1_200)
        if (played || c.music.state.value.isPlaying) return@LaunchedEffect
        val song = (c.client.themeSongs(account, item.id) as? ClientResult.Success)?.value?.items?.randomOrNull() ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val output = runCatching { c.themeOutput() }.getOrNull() ?: return@withContext
            try {
                val decision = c.themeDecision(account, song.id, output.decoders()) ?: return@withContext
                if (c.music.state.value.isPlaying) return@withContext
                played = true
                output.replace(account, listOf(DesktopMusicSource(song.id, decision)), 0.0, false)
                var loud = 0.0
                var began = false
                while (true) {
                    delay(100)
                    // Music the viewer starts meanwhile has the room to itself.
                    if (c.music.state.value.isPlaying) break
                    val now = output.state()
                    if (now.positionSeconds > 0) began = true
                    if (now.ended || began && now.index < 0) break
                    if (began && loud < THEME_LOUDNESS) {
                        loud = (loud + .02).coerceAtMost(THEME_LOUDNESS)
                        // The player's volume runs by its cube, as an ear does.
                        output.volume((cbrt(loud) * 100).roundToInt())
                    }
                }
            } finally { withContext(NonCancellable) { runCatching { output.close() } } }
        }
    }
}
