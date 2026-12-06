/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.TrackCarry
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * PLAY-31: the carry for [target] from the series' latest played episode. The reads started beside PlaybackInfo; a
 * read that is slow or failed carries nothing and the episode opens with the server's own defaults. Without the
 * user's configuration, Jellyfin's defaults apply (both Remember settings on).
 */
internal suspend fun seriesTrackCarry(
    itemId: String,
    recent: Deferred<ClientResult<List<MediaItem>>>,
    configuration: Deferred<UserConfiguration?>,
    target: MediaSourceInfo,
    audio: Int,
    subtitle: Int,
    waitMs: Long = 1_000,
    log: (String) -> Unit = PlaybackDiagnostics::write
): TrackCarry.Choice? {
    val items = when (val found = withTimeoutOrNull(waitMs) { recent.await() }) {
        null -> {
            log("track-carry item=$itemId source=timeout")
            return null
        }
        is ClientResult.Failure -> {
            log("track-carry item=$itemId source=failed kind=${found.error.kind}")
            return null
        }
        is ClientResult.Success -> found.value
    }
    val source = TrackCarry.source(items, itemId)
    if (source == null) {
        log("track-carry item=$itemId source=none")
        return null
    }
    val settings = withTimeoutOrNull(waitMs / 4) { configuration.await() }
    val choice = TrackCarry.choose(
        source.mediaSources.first(),
        target,
        audio,
        subtitle,
        settings?.rememberAudioSelections ?: true,
        settings?.rememberSubtitleSelections ?: true
    )
    log(
        "track-carry item=$itemId source=${source.id} sourceDefaults=${source.mediaSources.first().defaultAudioStreamIndex}/" +
            "${source.mediaSources.first().defaultSubtitleStreamIndex} target=$audio/$subtitle " +
            "remember=${settings?.rememberAudioSelections ?: "default"}/${settings?.rememberSubtitleSelections ?: "default"} " +
            "audio=${choice.audioIndex ?: "keep"} subtitle=${choice.subtitleIndex ?: "keep"}"
    )
    return choice
}
