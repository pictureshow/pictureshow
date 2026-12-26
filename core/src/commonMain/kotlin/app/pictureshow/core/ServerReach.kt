/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.PlaybackReconnect

/** Why nothing comes from the server: it is there and slow, it can't be reached, or this device has no network. */
enum class ServerReach {
    Answers,
    Unreachable,
    NoNetwork;

    val lost: Boolean get() = this != Answers
}

/**
 * What one small question to the server showed. [connected]: it answered, or held the connection open until the time was up;
 * one that takes the connection and drops it did neither. A connection is worth more than what the system says about its networks; a proxy without its server is none.
 */
fun serverReach(connected: Boolean, status: Int?, network: Boolean): ServerReach = when {
    connected && !PlaybackReconnect.unanswered(false, status) -> ServerReach.Answers
    connected || network -> ServerReach.Unreachable
    else -> ServerReach.NoNetwork
}

private fun lead(reach: ServerReach, device: String, serverName: String?): String = when (reach) {
    ServerReach.Answers -> "The server is slow to answer."
    ServerReach.Unreachable -> "Can't reach ${spokenServerName(serverName)}."
    ServerReach.NoNetwork -> "${device.replaceFirstChar(Char::uppercaseChar)} has no network connection."
}

/**
 * PLAY-66: what the player says while it waits for the server, or has [failed] for want of it. [watching]: it goes on by
 * itself once the server is back. Null leaves the player's own words, as for a failure the server had its say in.
 */
fun playbackReachText(
    reach: ServerReach,
    failed: Boolean,
    played: Boolean,
    watching: Boolean,
    device: String,
    serverName: String?
): String? = when {
    !reach.lost -> if (failed) null else "${lead(reach, device, serverName)} Still trying…"
    !watching -> lead(reach, device, serverName)
    else -> "${lead(reach, device, serverName)} Playback ${if (played) "continues" else "starts"} when it's back."
}

/** HOME-09: the same three cases above what Home or Libraries still shows. */
internal fun homeReachLead(reach: ServerReach, device: String, serverName: String?): String = lead(reach, device, serverName)
