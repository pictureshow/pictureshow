/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import javax.swing.SwingUtilities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What the system's own media panel says about the film: its name, and for an episode the show and its number. */
internal fun DesktopPlaybackState.panelInfo(art: String, volume: Int): MusicPanelInfo? {
    if (!ready || end != null) return null
    val live = liveChannel != null || decision.isLive
    val line = if (item.type == "Episode") listOfNotNull(item.seriesName?.takeIf(String::isNotBlank), episodeCode(item)?.takeIf { it.isNotBlank() }).joinToString(" · ")
        else item.productionYear?.toString().orEmpty()
    return MusicPanelInfo(episodeTitle(item), line, "", art, if (live) 0.0 else durationSeconds, if (live) 0.0 else positionSeconds, !paused,
        canPrevious = !live, canNext = nextEpisode != null, trackKey = item.id, volume = volume)
}

/** The film as the panel's subject: its keys and buttons reach the player as the player's own do. */
internal class DesktopFilmPanel(private val controller: DesktopController, private val owner: Account, private val item: MediaItem) : PanelSource {
    override val key get() = "film:${owner.key}:${item.id}"
    override val account get() = owner
    override val artUrl get() = imageUrl(owner.server, item, 600)
    private val playing get() = controller.state.value.playback?.takeIf { it.item.id == item.id }
    override fun info(art: String) = playing?.panelInfo(art, controller.state.value.settings.volume)
    override fun act(event: MusicPanelEvent) = SwingUtilities.invokeLater {
        val now = playing?.takeIf { it.ready && it.end == null } ?: return@invokeLater
        when (event.code) {
            1 -> if (now.paused) controller.playerToggle()
            2 -> if (!now.paused) controller.playerToggle()
            3 -> controller.playerToggle()
            4 -> controller.seek(0.0)
            5 -> if (now.nextEpisode != null) controller.nextEpisode()
            6 -> if (event.seconds.isFinite()) controller.seek(event.seconds.coerceIn(0.0, now.durationSeconds.coerceAtLeast(0.0)))
            7 -> controller.stopPlayback()
            8 -> if (event.seconds.isFinite()) controller.seekBy(event.seconds)
            9 -> if (event.seconds.isFinite()) controller.changeVolume(event.seconds.toInt().coerceIn(0, 100) - controller.state.value.settings.volume)
        }
    }

    companion object {
        /** The film on screen, from its first picture to its end; null between films, so that music can have the panel. */
        fun of(controller: DesktopController): Flow<PanelSource?> = controller.state.map { s ->
            s.playback?.takeIf { it.ready && it.end == null }?.let { p -> s.account?.let { a -> DesktopFilmPanel(controller, a, p.item) } }
        }.distinctUntilChanged { a, b -> a?.key == b?.key }
    }
}
