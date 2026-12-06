/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.MediaItem

/**
 * PLAY-31: an episode continues the viewer's latest audio and subtitle choice in its series.
 *
 * Jellyfin 12 remembers tracks per user and item only; it never carries a choice to the next episode. The sources are
 * the series' played episodes newer than the target, newest first, read user-scoped so their per-user default indices
 * include what the server remembered there. A choice carries as intent, never as an index: the language, plus forced
 * and hearing-impaired for subtitles, or subtitles Off. For each type the newest source that made a choice against
 * what the target would play decides; a source that offered no such alternative (a Japanese-only episode against an
 * English default) says nothing, and the walk goes on to the one before it. Subtitles Off always counts as a choice. A
 * subtitle track belongs to the audio it was read with, so it carries only onto audio of the same language. Same-language
 * differences (codec, channels, commentary) stay with the target's own default. No device store.
 */
object TrackCarry {
    /** What to request instead of the target's own default; null keeps that type. A subtitle of -1 is Off. */
    data class Choice(val audioIndex: Int? = null, val subtitleIndex: Int? = null) {
        val changes: Boolean get() = audioIndex != null || subtitleIndex != null
    }

    /**
     * [recent] is the series' episodes in the server's DatePlayed-descending order. The played ones newer than the
     * target speak for the viewer, newest first. The target ends the list: its own server memory is newer than
     * anything played before it. Entries without media sources are skipped.
     */
    fun sources(recent: List<MediaItem>, targetId: String): List<MediaItem> = recent
        .filter { !it.userData.lastPlayedDate.isNullOrBlank() }
        .takeWhile { it.id != targetId }
        .filter { it.mediaSources.isNotEmpty() }

    /**
     * [sources] newest first. [targetAudio]/[targetSubtitle] are the indices the target would open with. The user's
     * RememberAudioSelections/RememberSubtitleSelections gate each type, as they gate the server's own memory.
     */
    fun choose(
        sources: List<MediaSourceInfo>,
        target: MediaSourceInfo,
        targetAudio: Int,
        targetSubtitle: Int,
        rememberAudio: Boolean,
        rememberSubtitles: Boolean
    ): Choice {
        val audio = if (rememberAudio) walk(sources) { audioVerdict(it, target, targetAudio) } else null
        val audioLanguage = stream(target, MediaStreamType.Audio, audio ?: targetAudio)?.let { StreamDefaults.language(it.language) }
        val subtitle = if (rememberSubtitles) {
            walk(sources) { subtitleVerdict(it, target, targetSubtitle, audioLanguage, audioCarried = audio != null) }
        } else {
            null
        }
        return Choice(audio, subtitle)
    }

    /** Silent: this source made no choice that bears on the target; ask the one before it. */
    private sealed interface Verdict
    private data object Silent : Verdict
    private data class Decided(val index: Int?) : Verdict

    private fun walk(sources: List<MediaSourceInfo>, verdict: (MediaSourceInfo) -> Verdict): Int? {
        for (source in sources) {
            val found = verdict(source)
            if (found is Decided) return found.index
        }
        return null
    }

    private sealed interface Intent
    private data object Off : Intent
    private data class Track(val language: String?, val forced: Boolean, val hearingImpaired: Boolean) : Intent

    private fun intent(stream: MediaStream): Track = Track(
        StreamDefaults.language(stream.language),
        stream.type == MediaStreamType.Subtitle && stream.isForced,
        stream.type == MediaStreamType.Subtitle && stream.isHearingImpaired
    )

    private fun stream(media: MediaSourceInfo, type: MediaStreamType, index: Int): MediaStream? =
        media.mediaStreams.firstOrNull { it.type == type && it.index == index }

    private fun offered(source: MediaSourceInfo, type: MediaStreamType, wanted: Track): Boolean =
        source.mediaStreams.any { it.type == type && intent(it) == wanted }

    private fun audioVerdict(source: MediaSourceInfo, target: MediaSourceInfo, targetAudio: Int): Verdict {
        val picked = source.defaultAudioStreamIndex?.let { stream(source, MediaStreamType.Audio, it) } ?: return Silent
        val wanted = intent(picked)
        val current = stream(target, MediaStreamType.Audio, targetAudio)?.let(::intent)
        if (current == wanted) return Decided(null)
        // A source that never offered what the target would play made no choice against it.
        if (current != null && !offered(source, MediaStreamType.Audio, current)) return Silent
        // Without a language nothing says which track the viewer meant.
        if (wanted.language == null) return Decided(null)
        return Decided(match(source, picked, target, MediaStreamType.Audio, wanted))
    }

    private fun subtitleVerdict(
        source: MediaSourceInfo,
        target: MediaSourceInfo,
        targetSubtitle: Int,
        audioLanguage: String?,
        audioCarried: Boolean
    ): Verdict {
        // Only -1 is a remembered Off. A null default is the server's computed "none": the viewer chose nothing there,
        // and a client may still have shown a track of its own (system captions).
        val index = source.defaultSubtitleStreamIndex ?: return Silent
        val current: Intent? = if (targetSubtitle < 0) Off else stream(target, MediaStreamType.Subtitle, targetSubtitle)?.let(::intent)
        if (index < 0) return Decided(if (current == Off) null else -1)
        val picked = stream(source, MediaStreamType.Subtitle, index) ?: return Silent
        // A subtitle pick was made for the audio beside it; English subtitles chosen for Japanese audio say nothing
        // about an English dub.
        val sourceAudio = source.defaultAudioStreamIndex?.let { stream(source, MediaStreamType.Audio, it) }
        if (sourceAudio?.let { StreamDefaults.language(it.language) } != audioLanguage) return Silent
        val wanted = intent(picked)
        if (current == wanted) return Decided(null)
        // The target's own subtitle default was computed for its own audio; once the audio carried it says nothing.
        if (!audioCarried && current is Track && !offered(source, MediaStreamType.Subtitle, current)) return Silent
        if (wanted.language == null) return Decided(null)
        return Decided(match(source, picked, target, MediaStreamType.Subtitle, wanted))
    }

    private fun match(source: MediaSourceInfo, picked: MediaStream, target: MediaSourceInfo, type: MediaStreamType, wanted: Track): Int? {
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
