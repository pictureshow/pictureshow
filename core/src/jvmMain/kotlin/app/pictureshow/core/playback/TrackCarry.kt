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
 * what the target would play decides; a source that offered no such alternative (a Japanese-only episode) says nothing,
 * and the walk goes on to the one before it. A subtitle choice, Off included, belongs to the audio it was made with, so
 * it carries only onto audio of the same language. When the audio carries to another language, the target's own
 * subtitle default (worked out by the server for its other audio) is replaced by Jellyfin's rule for the new audio.
 * In the same language, a stereo or surround pick made where the source offered both carries that layout when the
 * target has it (jellyfin-web's next-item carry keeps the exact track the same way); other same-language differences
 * (codec, commentary) stay with the target's own default. No device store.
 */
object TrackCarry {
    /**
     * What to request instead of the target's own default; null keeps that type. A subtitle of -1 is Off.
     * [subtitleComputed]: no episode spoke for subtitles, so [subtitleIndex] is the server's own rule applied to the
     * carried audio. It plays like the target's default and is not reported as the viewer's choice.
     */
    data class Choice(val audioIndex: Int? = null, val subtitleIndex: Int? = null, val subtitleComputed: Boolean = false) {
        val changes: Boolean get() = audioIndex != null || subtitleIndex != null
    }

    /** The user's SubtitleMode and SubtitleLanguagePreference, as Jellyfin's user configuration names them. */
    data class SubtitleRules(val mode: String, val language: String)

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
     * [subtitleRules] null (the configuration did not arrive) keeps the target's subtitle default when the audio carries.
     */
    fun choose(
        sources: List<MediaSourceInfo>,
        target: MediaSourceInfo,
        targetAudio: Int,
        targetSubtitle: Int,
        rememberAudio: Boolean,
        rememberSubtitles: Boolean,
        subtitleRules: SubtitleRules? = null
    ): Choice {
        val audio = if (rememberAudio) (walk(sources) { audioVerdict(it, target, targetAudio) } as? Decided)?.index else null
        val audioLanguage = stream(target, MediaStreamType.Audio, audio ?: targetAudio)?.let { StreamDefaults.language(it.language) }
        val targetLanguage = stream(target, MediaStreamType.Audio, targetAudio)?.let { StreamDefaults.language(it.language) }
        // A carried layout in the same language leaves the subtitle default the server worked out as it is.
        val languageChanged = audio != null && audioLanguage != targetLanguage
        // Jellyfin works out the subtitle default for the item's own audio and ignores a requested audio index there,
        // so once the audio changes language the client applies the server's rule for the new audio itself.
        val baseline = if (languageChanged &&
            subtitleRules != null
        ) {
            serverSubtitle(target, subtitleRules, audioLanguage)
        } else {
            targetSubtitle
        }
        val verdict = if (rememberSubtitles) {
            walk(sources) { subtitleVerdict(it, target, baseline, audioLanguage, staleTarget = languageChanged && subtitleRules == null) }
        } else {
            Silent
        }
        val baselineChanged = !(baseline < 0 && targetSubtitle < 0) && baseline != targetSubtitle
        return when {
            verdict is Decided && verdict.index != null -> Choice(audio, verdict.index)
            // Only a source that agreed with the baseline makes it the viewer's; a pick with no match here leaves it the rule's.
            baselineChanged -> Choice(audio, baseline, subtitleComputed = !(verdict is Decided && verdict.agreed))
            else -> Choice(audio)
        }
    }

    /**
     * Silent: this source made no choice that bears on the target; ask the one before it. Decided stops the walk: with an
     * index to carry, or null to keep the target's track, [agreed] when the source chose exactly that track.
     */
    private sealed interface Verdict
    private data object Silent : Verdict
    private data class Decided(val index: Int?, val agreed: Boolean = false) : Verdict

    private fun walk(sources: List<MediaSourceInfo>, verdict: (MediaSourceInfo) -> Verdict): Verdict =
        sources.asSequence().map(verdict).firstOrNull { it is Decided } ?: Silent

    private sealed interface Intent
    private data object Off : Intent
    private data class Track(val language: String?, val forced: Boolean, val hearingImpaired: Boolean) : Intent

    private fun intent(stream: MediaStream): Track {
        val roles = stream.takeIf { it.type == MediaStreamType.Subtitle }?.let { subtitleTrackRoles(it, ::trackMetadataNames) }
        return Track(StreamDefaults.language(stream.language), roles?.forced == true, roles?.hearingImpaired == true)
    }

    private fun stream(media: MediaSourceInfo, type: MediaStreamType, index: Int): MediaStream? =
        media.mediaStreams.firstOrNull { it.type == type && it.index == index }

    private fun offered(source: MediaSourceInfo, type: MediaStreamType, wanted: Track): Boolean =
        source.mediaStreams.any { it.type == type && intent(it) == wanted }

    private fun audioVerdict(source: MediaSourceInfo, target: MediaSourceInfo, targetAudio: Int): Verdict {
        val picked = source.defaultAudioStreamIndex?.let { stream(source, MediaStreamType.Audio, it) } ?: return Silent
        // Stereo picked over 5.1 (or the other way) in the same language carries that kind where the target has it.
        layoutVerdict(source, picked, target, targetAudio)?.let { return it }
        // One language on offer is no choice at all: a Japanese-only episode says nothing about a dub watcher.
        if (source.mediaStreams.filter { it.type == MediaStreamType.Audio }.map(::intent).distinct().size < 2) return Silent
        val wanted = intent(picked)
        val current = stream(target, MediaStreamType.Audio, targetAudio)?.let(::intent)
        if (current == wanted) return Decided(null, agreed = true)
        // A source that never offered what the target would play made no choice against it.
        if (current != null && !offered(source, MediaStreamType.Audio, current)) return Silent
        // Without a language nothing says which track the viewer meant.
        if (wanted.language == null) return Decided(null)
        return Decided(match(source, picked, target, MediaStreamType.Audio, wanted))
    }

    /** Surround (more than two channels) or not; null when the stream doesn't say. */
    private fun surround(stream: MediaStream): Boolean? = stream.channels?.let { it > 2 }

    /**
     * The same language with a different channel layout: the source chose stereo over surround (or the reverse) when it
     * offered both in that language, and the target has the chosen layout there. Null when that isn't the case, so the
     * language rules decide.
     */
    private fun layoutVerdict(source: MediaSourceInfo, picked: MediaStream, target: MediaSourceInfo, targetAudio: Int): Verdict? {
        val current = stream(target, MediaStreamType.Audio, targetAudio) ?: return null
        val wanted = intent(picked)
        if (intent(current) != wanted) return null
        val pickedLayout = surround(picked) ?: return null
        val currentLayout = surround(current) ?: return null
        if (pickedLayout == currentLayout) return null
        val offeredCurrent = source.mediaStreams.any {
            it.type == MediaStreamType.Audio && intent(it) == wanted && surround(it) == currentLayout
        }
        if (!offeredCurrent) return null
        return match(source, picked, target, MediaStreamType.Audio, wanted) { surround(it) == pickedLayout }?.let { Decided(it) }
    }

    private fun subtitleVerdict(
        source: MediaSourceInfo,
        target: MediaSourceInfo,
        targetSubtitle: Int,
        audioLanguage: String?,
        staleTarget: Boolean
    ): Verdict {
        // Only -1 is a remembered Off. A null default is the server's computed "none": the viewer chose nothing there,
        // and a client may still have shown a track of its own (system captions).
        val index = source.defaultSubtitleStreamIndex ?: return Silent
        // A subtitle choice, Off included, was made for the audio beside it: English subtitles chosen for Japanese audio,
        // or Off chosen for an English dub, say nothing about the other. An unknown language matches only unknown.
        val sourceAudio = source.defaultAudioStreamIndex?.let { stream(source, MediaStreamType.Audio, it) }
        if (sourceAudio?.let { StreamDefaults.language(it.language) } != audioLanguage) return Silent
        val current: Intent? = if (targetSubtitle < 0) Off else stream(target, MediaStreamType.Subtitle, targetSubtitle)?.let(::intent)
        if (index < 0) {
            // Off on an episode without subtitles was no choice.
            if (source.mediaStreams.none { it.type == MediaStreamType.Subtitle }) return Silent
            return if (current == Off) Decided(null, agreed = true) else Decided(-1)
        }
        // An index the episode no longer has says nothing.
        val picked = stream(source, MediaStreamType.Subtitle, index) ?: return Silent
        val wanted = intent(picked)
        if (current == wanted) return Decided(null, agreed = true)
        // A target default worked out for audio that no longer plays is no evidence either way.
        if (!staleTarget && current is Track && !offered(source, MediaStreamType.Subtitle, current)) return Silent
        if (wanted.language == null) return Decided(null)
        val match = match(source, picked, target, MediaStreamType.Subtitle, wanted)
        // When this episode offers only the same-language role the viewer passed over, keep it off.
        val rejectedRole = current is Track &&
            current.language == wanted.language &&
            (current.forced != wanted.forced || current.hearingImpaired != wanted.hearingImpaired) &&
            offered(source, MediaStreamType.Subtitle, current)
        return Decided(match ?: (-1).takeIf { rejectedRole })
    }

    private fun match(
        source: MediaSourceInfo,
        picked: MediaStream,
        target: MediaSourceInfo,
        type: MediaStreamType,
        wanted: Track,
        also: (MediaStream) -> Boolean = { true }
    ): Int? {
        val sourcePosition = source.mediaStreams.filter { it.type == type }.indexOf(picked)
        val ofType = target.mediaStreams.filter { it.type == type }
        return ofType.filter { intent(it) == wanted && also(it) }.minWithOrNull(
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

    private val undefinedLanguages = setOf("und", "unknown", "undetermined", "mul", "zxx")

    /**
     * Jellyfin 12.0's subtitle default (MediaStreamSelector.GetDefaultSubtitleStreamIndex) for [target] played with
     * audio in [audioLanguage]; -1 when it would show none. An empty preference matches any language. Languages compare
     * after the same normalisation as the rest of the carry.
     */
    private fun serverSubtitle(target: MediaSourceInfo, rules: SubtitleRules, audioLanguage: String?): Int {
        if (rules.mode == "None") return -1
        val preferred = StreamDefaults.language(rules.language)
        val isPreferred = { s: MediaStream -> preferred == null || StreamDefaults.language(s.language) == preferred }
        val isUndefined = { s: MediaStream -> s.language.isNullOrEmpty() || s.language.lowercase() in undefinedLanguages }
        val sorted = target.mediaStreams.filter { it.type == MediaStreamType.Subtitle }.sortedWith(
            compareBy<MediaStream>(
                { !it.isExternal },
                { !it.isDefault },
                { !(!it.isForced && isPreferred(it)) },
                { !(it.isForced && isPreferred(it)) },
                { !(it.isForced && isUndefined(it)) },
                { !it.isForced }
            )
        )
        val onlyForced = {
            sorted.filter { it.isForced && (isPreferred(it) || isUndefined(it)) }
                .sortedWith(compareBy({ !isPreferred(it) }, { !isUndefined(it) }))
                .firstOrNull()
        }
        val picked = when (rules.mode) {
            "Smart" -> if (preferred == null || audioLanguage != preferred) sorted.firstOrNull(isPreferred) else onlyForced()
            "Always" -> sorted.firstOrNull { !it.isForced && isPreferred(it) } ?: onlyForced()
            "OnlyForced" -> onlyForced()
            // "Default", and any mode a newer server might add, behave as Jellyfin's Default.
            else -> sorted.firstOrNull { it.isExternal || it.isDefault || it.isForced }
        }
        return picked?.index ?: -1
    }
}
