/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.PlayOutcome
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

private const val THEME_VOLUME = 0.35f
private const val THEME_BITRATE = 320_000

/**
 * SET-28: a film's or show's own theme, once and quietly, while its page is open. It ends when the page is left or
 * covered by the player, and never plays over music the viewer started. Nothing about it is reported to the server.
 */
@Composable
internal fun ThemeMusic(account: Account, item: MediaItem, catalog: CatalogSession) {
    if (!appearance().themeMusic || item.type !in setOf("Movie", "Series", "Season")) return
    val gateway: MusicGateway = koinInject()
    val music: MusicHost = koinInject()
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var played by rememberSaveable(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Passing through a page on the way elsewhere stays silent.
            delay(1_200)
            if (played || music.state.value.sounding) return@repeatOnLifecycle
            val songs = catalog.call(account) { themeSongs(account, item.id) } as? ClientResult.Success ?: return@repeatOnLifecycle
            val song = songs.value.items.randomOrNull() ?: return@repeatOnLifecycle
            val outcome = (gateway.negotiate(account, song.id, THEME_BITRATE) as? ClientResult.Success)?.value
            val decision = (outcome as? PlayOutcome.Play)?.decision ?: return@repeatOnLifecycle
            if (music.state.value.sounding) return@repeatOnLifecycle
            played = true
            val player = createMusicPlayer(context)
            try {
                var over = false
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) over = true
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        over = true
                    }
                })
                player.volume = 0f
                player.setMediaSource(
                    DefaultMediaSourceFactory(PlaybackMedia.dataSourceFactory(account.server, decision))
                        .createMediaSource(PlaybackMedia.item(account.server, decision))
                )
                player.prepare()
                player.play()
                while (!over) {
                    if (player.isPlaying && player.volume < THEME_VOLUME) player.volume = (player.volume + 0.02f).coerceAtMost(THEME_VOLUME)
                    delay(100)
                }
            } finally {
                player.release()
            }
        }
    }
}
