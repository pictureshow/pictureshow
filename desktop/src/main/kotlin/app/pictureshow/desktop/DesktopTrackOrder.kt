/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.*
import app.pictureshow.core.playback.*
import java.util.Locale

/**
 * PLAY-32: a list of tracks starts with the viewer's own languages: the ones chosen on the server, then the computer's.
 * The sound's own language comes next; the server doesn't say which that is, so the file's default track stands for it.
 */
internal data class DesktopTrackOrder(val audioLanguage: String? = null, val subtitleLanguage: String? = null, val computer: String = Locale.getDefault().language) {
    fun audio(tracks: List<MediaStream>) = orderTrackStreams(MediaStreamType.Audio, tracks, listOfNotNull(audioLanguage, computer, tracks.firstOrNull { it.isDefault }?.language).filter(String::isNotBlank))
    fun subtitles(tracks: List<MediaStream>) = orderTrackStreams(MediaStreamType.Subtitle, tracks, listOfNotNull(subtitleLanguage, audioLanguage, computer).filter(String::isNotBlank))
}

@Composable
internal fun rememberTrackOrder(c: DesktopController): DesktopTrackOrder {
    val server by c.serverPreferences.state.collectAsState()
    LaunchedEffect(c) { c.serverPreferences.load() }
    val config = server.configuration
    return remember(config?.audioLanguage, config?.subtitleLanguage) { DesktopTrackOrder(config?.audioLanguage, config?.subtitleLanguage) }
}
