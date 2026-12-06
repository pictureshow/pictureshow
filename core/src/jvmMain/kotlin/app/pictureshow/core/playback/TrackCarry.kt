/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.MediaItem

/**
 * PLAY-31: an episode continues the viewer's latest audio and subtitle choice in its series.
 *
 * Jellyfin 12 remembers tracks per user and item only; it never carries a choice to the next episode. The source is
 * the series' most recently played other episode, read user-scoped so its per-user default indices include what the
 * server remembered there. A choice carries as intent, never as an index: the language, plus forced and
 * hearing-impaired for subtitles, or subtitles Off. It applies only where it changes what the target would play by
 * itself, and only when the source offered what the target would play (otherwise its pick says nothing against it).
 * Same-language differences (codec, channels, commentary) stay with the target's own default. No device store.
 */
object TrackCarry {
    /** What to request instead of the target's own default; null keeps that type. A subtitle of -1 is Off. */
    data class Choice(val audioIndex: Int? = null, val subtitleIndex: Int? = null) {
        val changes: Boolean get() = audioIndex != null || subtitleIndex != null
    }

    /**
     * [recent] is the series' episodes in the server's DatePlayed-descending order. The latest played one speaks for
     * the viewer; when that is the target itself, its own server memory is already the newest choice.
     */
    fun source(recent: List<MediaItem>, targetId: String): MediaItem? {
        val latest = recent.firstOrNull { !it.userData.lastPlayedDate.isNullOrBlank() } ?: return null
        return latest.takeIf { it.id != targetId && it.mediaSources.isNotEmpty() }
    }

    /**
     * [targetAudio]/[targetSubtitle] are the indices the target would open with. The user's
     * RememberAudioSelections/RememberSubtitleSelections gate each type, as they gate the server's own memory.
     */
    fun choose(
        source: MediaSourceInfo,
        target: MediaSourceInfo,
        targetAudio: Int,
        targetSubtitle: Int,
        rememberAudio: Boolean,
        rememberSubtitles: Boolean
    ): Choice = Choice(
        audioIndex = if (rememberAudio) {
            carry(source, target, MediaStreamType.Audio, source.defaultAudioStreamIndex, targetAudio)
        } else {
            null
        },
        // Only -1 is a remembered Off. A null subtitle default is the server's computed "none": the viewer chose
        // nothing there, and a client may still have shown a track of its own (system captions), so it carries nothing.
        subtitleIndex = if (rememberSubtitles) {
            carry(source, target, MediaStreamType.Subtitle, source.defaultSubtitleStreamIndex, targetSubtitle)
        } else {
            null
        }
    )

    private sealed interface Intent
    private data object Off : Intent
    private data class Track(val language: String?, val forced: Boolean, val hearingImpaired: Boolean) : Intent

    private fun intent(stream: MediaStream): Track = Track(
        StreamDefaults.language(stream.language),
        stream.type == MediaStreamType.Subtitle && stream.isForced,
        stream.type == MediaStreamType.Subtitle && stream.isHearingImpaired
    )

    private fun intent(media: MediaSourceInfo, type: MediaStreamType, index: Int): Intent? {
        if (type == MediaStreamType.Subtitle && index < 0) return Off
        return media.mediaStreams.firstOrNull { it.type == type && it.index == index }?.let(::intent)
    }

    private fun carry(source: MediaSourceInfo, target: MediaSourceInfo, type: MediaStreamType, sourceIndex: Int?, targetIndex: Int): Int? {
        val wanted = intent(source, type, sourceIndex ?: return null) ?: return null
        // Without a language nothing says which track the viewer meant.
        if (wanted is Track && wanted.language == null) return null
        val current = intent(target, type, targetIndex)
        if (current == wanted) return null
        if (current is Track && source.mediaStreams.none { it.type == type && intent(it) == current }) return null
        if (wanted == Off) return -1
        val picked = source.mediaStreams.first { it.type == type && it.index == sourceIndex }
        val sourcePosition = source.mediaStreams.filter { it.type == type }.indexOf(picked)
        val ofType = target.mediaStreams.filter { it.type == type }
        return ofType.filter { intent(it) == wanted }.minWithOrNull(
            compareBy<MediaStream>(
                { !same(it.title, picked.title) },
                { !same(it.codec, picked.codec) },
                { if (type == MediaStreamType.Audio) it.channels != picked.channels else it.isExternal != picked.isExternal },
                { ofType.indexOf(it) != sourcePosition },
                { it.index }
            )
        )?.index
    }

    private fun same(a: String?, b: String?): Boolean = !a.isNullOrBlank() && a.equals(b, ignoreCase = true)
}
