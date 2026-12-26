/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.PlaybackReconnect

/** Why nothing comes from the server: it is there and slow, it can't be reached, another one has its address here ([WhoAnswers]), or this device has no network. */
enum class ServerReach {
    Answers,
    Unreachable,
    Another,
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

/** [device] is the device's English name, as "this TV", and picks the sentence. */
private fun noNetworkText(device: String): String = when (device) {
    "this TV" -> tr("This TV has no network connection.")
    "this phone" -> tr("This phone has no network connection.")
    "this tablet" -> tr("This tablet has no network connection.")
    "this computer" -> tr("This computer has no network connection.")
    "this browser" -> tr("This browser has no network connection.")
    else -> tr("This device has no network connection.")
}

/** The sign-in stays saved and wasn't sent. */
val anotherServerText: String get() = tr("Another server is using your server's address on this network.")

/** With a way to add it: a server set up from nothing has a new id at the old address. The old entry stays. */
val serverSetUpAgainText: String get() = tr("Did you reinstall your server? Add it as a new one.")

private fun lead(reach: ServerReach, device: String, serverName: String?): String = when (reach) {
    ServerReach.Answers -> tr("The server is slow to answer.")
    ServerReach.Unreachable -> cantReachServer(serverName)
    ServerReach.Another -> anotherServerText
    ServerReach.NoNetwork -> noNetworkText(device)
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
    !reach.lost -> if (failed) null else sentences(listOf(lead(reach, device, serverName), tr("Still trying…")))
    !watching -> lead(reach, device, serverName)
    reach == ServerReach.Another && played -> sentences(listOf(anotherServerText, tr("Playback continues when your server is back.")))
    reach == ServerReach.Another -> sentences(listOf(anotherServerText, tr("Playback starts when your server is back.")))
    played -> sentences(listOf(lead(reach, device, serverName), tr("Playback continues when it's back.")))
    else -> sentences(listOf(lead(reach, device, serverName), tr("Playback starts when it's back.")))
}

/** HOME-09: the same three cases above what Home or Libraries still shows. */
internal fun homeReachLead(reach: ServerReach, device: String, serverName: String?): String = lead(reach, device, serverName)
