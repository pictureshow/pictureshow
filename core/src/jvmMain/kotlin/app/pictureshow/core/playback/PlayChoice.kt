/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.ItemUserData
import app.pictureshow.core.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * PLAY-65: what a viewer picked for one title before playing it. The tracks are kept with a description of themselves,
 * because a server renumbers streams when a file is replaced or a subtitle is added, and an old number would then quietly
 * play something else.
 */
@Serializable
data class PlayChoice(
    @SerialName("source") val sourceId: String,
    @SerialName("audio") val audioIndex: Int? = null,
    /** -1 is Off, a real choice; null leaves it to the usual rules. */
    @SerialName("subtitle") val subtitleIndex: Int? = null,
    @SerialName("audioTrack") val audioTrack: String? = null,
    @SerialName("subtitleTrack") val subtitleTrack: String? = null,
    /**
     * Which of the three the viewer changed; the others are kept only so that the page and the player agree. A choice saved
     * before this was written down says nothing about it, and then nothing counts as the viewer's.
     */
    @SerialName("versionPicked") val versionPicked: Boolean = false,
    @SerialName("audioPicked") val audioPicked: Boolean = false,
    @SerialName("subtitlePicked") val subtitlePicked: Boolean = false
) {
    /** The same file and tracks, whoever chose them. */
    fun plays(other: PlayChoice?): Boolean = other != null &&
        sourceId == other.sourceId &&
        audioIndex == other.audioIndex &&
        subtitleIndex == other.subtitleIndex
}

/** What the viewer decided, for a player that makes the rest of the choice itself. Null leaves that part to it. */
data class PickedRows(val sourceId: String?, val audioIndex: Int?, val subtitleIndex: Int?)

object PlayChoices {
    /** The versions a list can offer: one without an ID can't be asked for, and two with the same one are the same file. */
    fun choosable(sources: List<MediaSourceInfo>): List<MediaSourceInfo> = sources.filterNot { it.id.isNullOrBlank() }.distinctBy { it.id }

    /** Something to choose: a second version, a second language or commentary, or any subtitles at all. */
    fun offered(sources: List<MediaSourceInfo>): Boolean = sources.size > 1 ||
        sources.any { source ->
            source.tracks(MediaStreamType.Audio).size > 1 || source.tracks(MediaStreamType.Subtitle).isNotEmpty()
        }

    /** What plays when nothing was picked: the player's own rule for a freshly opened source. */
    fun usual(source: MediaSourceInfo, preferredLanguage: String): PlayChoice = of(
        source,
        StreamDefaults.choose(source.mediaStreams, MediaStreamType.Audio, source.defaultAudioStreamIndex, preferredLanguage),
        StreamDefaults.choose(source.mediaStreams, MediaStreamType.Subtitle, source.defaultSubtitleStreamIndex, preferredLanguage)
    )

    fun of(
        source: MediaSourceInfo,
        audioIndex: Int?,
        subtitleIndex: Int?,
        versionPicked: Boolean = false,
        audioPicked: Boolean = false,
        subtitlePicked: Boolean = false
    ): PlayChoice = PlayChoice(
        source.id.orEmpty(),
        audioIndex?.takeIf { it >= 0 },
        subtitleIndex,
        source.tracks(MediaStreamType.Audio).firstOrNull { it.index == audioIndex }?.signature(),
        source.tracks(MediaStreamType.Subtitle).firstOrNull { it.index == subtitleIndex }?.signature(),
        versionPicked,
        audioPicked,
        subtitlePicked
    )

    fun onAudio(current: PlayChoice, source: MediaSourceInfo, index: Int): PlayChoice =
        of(source, index, current.subtitleIndex, current.versionPicked, audioPicked = true, subtitlePicked = current.subtitlePicked)

    fun onSubtitle(current: PlayChoice, source: MediaSourceInfo, index: Int): PlayChoice =
        of(source, current.audioIndex, index, current.versionPicked, audioPicked = current.audioPicked, subtitlePicked = true)

    /** A track means nothing without its file, so a picked track names the version too. */
    fun picked(choice: PlayChoice): PickedRows = PickedRows(
        choice.sourceId.takeIf { choice.versionPicked || choice.audioPicked || choice.subtitlePicked },
        choice.audioIndex.takeIf { choice.audioPicked },
        choice.subtitleIndex.takeIf { choice.subtitlePicked }
    )

    /**
     * [saved] against the files the title has now. Null once its version is gone. A track found under another number keeps
     * the choice; one that is gone goes back to the usual rule for that kind of track only.
     */
    fun resolve(saved: PlayChoice, sources: List<MediaSourceInfo>): PlayChoice? {
        val source = sources.firstOrNull { it.id == saved.sourceId } ?: return null
        val subtitle = if (saved.subtitleIndex == -1) {
            -1
        } else {
            find(source.tracks(MediaStreamType.Subtitle), saved.subtitleIndex, saved.subtitleTrack)
        }
        val audio = find(source.tracks(MediaStreamType.Audio), saved.audioIndex, saved.audioTrack)
        return of(
            source,
            audio,
            subtitle,
            saved.versionPicked,
            audioPicked = saved.audioPicked && audio != null,
            subtitlePicked = saved.subtitlePicked && subtitle != null
        )
    }

    /**
     * The same tracks on another version: the very same one if it's there, else one in the same language, else that
     * version's usual. Off stays off.
     */
    fun onVersion(current: PlayChoice, from: MediaSourceInfo, to: MediaSourceInfo, preferredLanguage: String): PlayChoice {
        val usual = usual(to, preferredLanguage)
        fun carried(type: MediaStreamType, index: Int?, signature: String?): Int? {
            val language = from.tracks(type).firstOrNull { it.index == index }?.language?.takeIf(String::isNotBlank)
            val tracks = to.tracks(type)
            return tracks.firstOrNull { it.signature() == signature }?.index
                ?: language?.let { wanted -> tracks.firstOrNull { it.language.equals(wanted, ignoreCase = true) }?.index }
        }
        val audio = carried(MediaStreamType.Audio, current.audioIndex, current.audioTrack)
        val subtitle = if (current.subtitleIndex == -1) {
            -1
        } else {
            carried(MediaStreamType.Subtitle, current.subtitleIndex, current.subtitleTrack)
        }
        return of(
            to,
            audio ?: usual.audioIndex,
            subtitle ?: usual.subtitleIndex,
            versionPicked = true,
            audioPicked = current.audioPicked && audio != null,
            subtitlePicked = current.subtitlePicked && subtitle != null
        )
    }

    /**
     * Where the chosen version starts. A server that keeps a place for each version has the last word once this one has
     * been watched after the title itself; until then the film carries on from where the title was left.
     */
    fun position(title: ItemUserData, version: ItemUserData): Long {
        val newer = version.lastPlayedDate != null && version.lastPlayedDate >= title.lastPlayedDate.orEmpty()
        return if (newer || version.playbackPositionTicks > 0) version.playbackPositionTicks else title.playbackPositionTicks
    }

    /**
     * Where a version other than the title's own file resumes, in ticks. Without both places read there is nothing to
     * compare, and the one the page showed stands: the title's own could be another version's.
     */
    fun start(pageTicks: Long, title: ItemUserData?, version: ItemUserData?): Long =
        if (title == null || version == null) pageTicks else position(title, version)

    /** "4K · English · Subtitles off". A part that says nothing (no subtitles to turn off, a language nobody named) is left out. */
    fun line(choice: PlayChoice, sources: List<MediaSourceInfo>, languageName: (String?) -> String?): String {
        val source = sources.firstOrNull { it.id == choice.sourceId } ?: return ""
        val audio = source.tracks(MediaStreamType.Audio)
        val spoken = audio.firstOrNull { it.index == choice.audioIndex }
        val subtitles = source.tracks(MediaStreamType.Subtitle)
        val shown = subtitles.firstOrNull { it.index == choice.subtitleIndex }
        return listOfNotNull(
            versionName(source, sources),
            spoken?.let { track ->
                val name = languageName(track.language)
                val commentary = listOfNotNull(track.title, track.displayTitle).any { it.contains("commentary", ignoreCase = true) }
                when {
                    !commentary -> name
                    // For translators: the makers talking over the film.
                    name == null -> tr("Commentary")
                    // For translators: {language} is a language's name with a capital: "English commentary", "Commentary: English".
                    else -> tr("{language} commentary", "language" to name).replaceFirstChar(Char::uppercase)
                }
            },
            when {
                subtitles.isEmpty() -> null
                shown == null -> tr("Subtitles off")
                else -> languageName(shown.language)?.let {
                    // For translators: {language} is a language's name with a capital: "English subtitles", "Subtitles: English".
                    tr("{language} subtitles", "language" to it)
                } ?: tr("Subtitles on")
            }
        ).joinToString(" · ")
    }

    /** "4K", "1080p". Two versions of the same size go by the names the server gives them. */
    fun versionName(source: MediaSourceInfo, sources: List<MediaSourceInfo>): String? {
        val size = size(source)
        val alone = size != null && sources.count { size(it) == size } <= 1
        return if (alone) size else source.name?.takeIf(String::isNotBlank) ?: size
    }

    private fun size(source: MediaSourceInfo): String? {
        val video = source.tracks(MediaStreamType.Video).firstOrNull() ?: return null
        // A cropped or upright picture loses one side and keeps the other, so either names it.
        val long = maxOf(video.width ?: 0, video.height ?: 0)
        val short = minOf(video.width ?: 0, video.height ?: 0)
        return when {
            long == 0 -> null
            long >= 3200 || short >= 2000 -> "4K"
            long >= 2200 || short >= 1300 -> "1440p"
            long >= 1700 || short >= 1000 -> "1080p"
            long >= 1100 || short >= 700 -> "720p"
            else -> "SD"
        }
    }

    private fun find(tracks: List<MediaStream>, index: Int?, signature: String?): Int? {
        if (index == null || signature == null) return null
        val same = tracks.filter { it.signature() == signature }
        return (same.firstOrNull { it.index == index } ?: same.singleOrNull())?.index
    }

    private fun MediaSourceInfo.tracks(type: MediaStreamType) = mediaStreams.filter { it.type == type }

    private fun MediaStream.signature(): String = listOf(
        language.orEmpty().lowercase(),
        title.orEmpty(),
        codec.orEmpty().lowercase(),
        channels ?: 0,
        isForced,
        isHearingImpaired,
        isExternal
    ).joinToString("|")
}
