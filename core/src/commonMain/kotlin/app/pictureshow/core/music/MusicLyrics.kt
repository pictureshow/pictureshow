/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.music

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One line of a song's words. In timed lyrics [text] is empty for a pause (MUS-16 shows it as ♪); in plain lyrics [startMs] is null. */
@Serializable
data class LyricLine(val startMs: Long?, val text: String)

/** A song's lyrics as a player renders them: either every line is timed and in time order, or none are (MUS-16). */
@Serializable
data class Lyrics(val synced: Boolean, val lines: List<LyricLine>)

/** One line in Jellyfin's `GET /Audio/{id}/Lyrics` answer: `Start` is in 100-nanosecond ticks. */
@Serializable
data class ServerLyricLine(@SerialName("Text") val text: String? = null, @SerialName("Start") val start: Long? = null)

/** Jellyfin's `GET /Audio/{id}/Lyrics` answer. */
@Serializable
data class LyricsResponse(@SerialName("Lyrics") val lyrics: List<ServerLyricLine>? = null)

private const val TICKS_PER_MS = 10_000L

/** Some files begin with one, which would hide the tag it stands before. */
private const val BYTE_ORDER_MARK = '\uFEFF'

/** What a lyrics file says about itself, as in `[ar:Artist]`. `[Chorus: Both]` is part of the words and isn't one of these. */
private val FILE_TAG = Regex("""\[(ti|ar|al|au|lr|by|offset|re|ve|tool|length|la|id|lrclib)\s*:.*]""", RegexOption.IGNORE_CASE)

/**
 * MUS-16: turn the server's lyrics answer into timed or plain lines, or null when there are no words.
 * Every non-blank line needs a start time for the song to be synced; an untimed blank does not spoil timed lyrics
 * and is dropped, while a timed blank is kept as a pause. Plain lyrics trim outer blanks and collapse runs to one.
 * The file's own tags are never words: an instrumental's lyrics are often nothing else.
 */
fun parseLyrics(response: LyricsResponse): Lyrics? {
    val raw = response.lyrics?.map { line ->
        LyricLine(line.start?.let { it / TICKS_PER_MS }, line.text.orEmpty().trim { it.isWhitespace() || it == BYTE_ORDER_MARK })
    }?.filterNot { FILE_TAG.matches(it.text) } ?: return null
    if (raw.none { it.text.isNotEmpty() }) return null
    val synced = raw.all { it.text.isEmpty() || it.startMs != null }
    if (synced) {
        val timed = raw.filter { it.startMs != null }.sortedBy { it.startMs }
        return Lyrics(synced = true, lines = timed)
    }
    val trimmed = raw.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
    val plain = buildList<LyricLine> {
        trimmed.forEach { line ->
            if (line.text.isNotEmpty() || lastOrNull()?.text?.isNotEmpty() == true) {
                add(LyricLine(startMs = null, text = line.text))
            }
        }
    }
    return Lyrics(synced = false, lines = plain)
}

/**
 * MUS-16: index of the line being sung at [positionMs], or -1 before the first line or for plain lyrics.
 * Lines that share a start time lead with the first of them.
 */
fun lyricLineAt(starts: List<Long?>, positionMs: Long): Int {
    if (starts.isEmpty() || starts.any { it == null }) return -1
    var found = -1
    var foundAt = Long.MIN_VALUE
    for (index in starts.indices) {
        val start = starts[index] ?: return -1
        if (start > positionMs) break
        if (found < 0 || start > foundAt) {
            found = index
            foundAt = start
        }
    }
    return found
}
