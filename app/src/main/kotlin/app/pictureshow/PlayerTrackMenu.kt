/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** needsConnection: rows this download can't play, listed so the viewer can be offered the server (OFF-05). */
internal data class PlayerTrackMenu(
    val streams: List<MediaStream>,
    val choices: List<Pair<Int, String>>,
    val needsConnection: Set<Int> = emptySet(),
    /** Set when the type has no tracks at all: the panel shows this line and nothing to pick. */
    val emptyNotice: String? = null
)

internal data class PlayerTrackMenus(val audio: PlayerTrackMenu, val subtitles: PlayerTrackMenu) {
    operator fun get(type: MediaStreamType): PlayerTrackMenu = if (type == MediaStreamType.Audio) audio else subtitles
}

/** Each metadata generation owns its result, so an obsolete worker cannot publish into a newer source. */
internal class PlayerTrackMenuPreparation(val sourceId: String?, val mediaStreams: List<MediaStream>) {
    var menus by mutableStateOf<PlayerTrackMenus?>(null)
        internal set
}

internal val NEEDS_CONNECTION: String
    // For translators: after a track's name, when a download doesn't hold it: "English · needs a connection".
    get() = tr("needs a connection")

/**
 * PLAY-32: the language order each chooser leads with. Subtitles: the preferred subtitle language, then the preferred
 * audio language, then the device language. Audio: the preferred audio language, then the device language.
 */
internal data class PlayerTrackLanguages(val subtitles: List<String> = emptyList(), val audio: List<String> = emptyList()) {
    companion object {
        fun of(subtitlePreference: String?, audioPreference: String?, device: String = java.util.Locale.getDefault().language) =
            PlayerTrackLanguages(
                subtitles = listOfNotNull(subtitlePreference, audioPreference, device).filter(String::isNotBlank).distinct(),
                audio = listOfNotNull(audioPreference, device).filter(String::isNotBlank).distinct()
            )
    }
}

internal fun preparePlayerTrackMenus(
    mediaStreams: List<MediaStream>,
    undownloaded: List<MediaStream> = emptyList(),
    preferredLanguages: List<String> = emptyList(),
    audioLanguages: List<String> = preferredLanguages
): PlayerTrackMenus {
    fun menu(type: MediaStreamType): PlayerTrackMenu {
        val streams = mediaStreams.filter { it.type == type }
        val missing = undownloaded.filter { it.type == type }
        val needed = missing.map { it.index }.toSet()
        // A caption whose file never finished is listed once, as what it is.
        val local = streams.filter { it.index !in needed }
        // The title's own language comes right after the viewer's. The server doesn't say which that is, so the file's
        // default track stands in for it.
        val languages = if (type == MediaStreamType.Audio) {
            audioLanguages + listOfNotNull(streams.firstOrNull { it.isDefault }?.language)
        } else {
            preferredLanguages
        }
        val ordered = app.pictureshow.core.playback.orderTrackStreams(type, local + missing, languages)
        val labels = trackLabels(ordered)
        val rows = ordered.mapIndexed { i, stream ->
            stream.index to if (stream.index in needed) "${labels[i]} · $NEEDS_CONNECTION" else labels[i]
        }
        // PLAY-08: with no tracks at all there is nothing to turn off; the panel says so instead (T-10).
        val off = if (type == MediaStreamType.Subtitle && rows.isNotEmpty()) listOf(-1 to trIn("subtitles", "Off")) else emptyList()
        return PlayerTrackMenu(streams, off + rows, needed, app.pictureshow.core.playback.trackMenuEmptyNotice(type, rows.size))
    }
    return PlayerTrackMenus(menu(MediaStreamType.Audio), menu(MediaStreamType.Subtitle))
}

/** Prepare both menus when metadata arrives, independently of chooser, position, focus or selection. */
@Composable
internal fun rememberPlayerTrackMenus(
    sourceId: String?,
    mediaStreams: List<MediaStream>,
    undownloaded: List<MediaStream> = emptyList(),
    languages: PlayerTrackLanguages = PlayerTrackLanguages()
): PlayerTrackMenuPreparation {
    val preparation = remember(sourceId, mediaStreams, languages) { PlayerTrackMenuPreparation(sourceId, mediaStreams) }
    LaunchedEffect(preparation) {
        preparation.menus = withContext(Dispatchers.Default) {
            preparePlayerTrackMenus(mediaStreams, undownloaded, languages.subtitles, languages.audio)
        }
    }
    return preparation
}
