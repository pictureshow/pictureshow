/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.cast

import app.pictureshow.core.control.CastCapability

/** Same-named devices stay tellable apart by a fragment of their opaque id, never by an address. */
fun castRouteLabel(route: CastRoute, all: List<CastRoute>): String =
    if (all.count { it.name == route.name } > 1) "${route.name} (${route.id.takeLast(4)})" else route.name

/** Why the Cast section can't list devices, and what fixes it. Null when it can. */
fun castCapabilityMessage(state: String): String? = when (state) {
    "os-too-old" -> "Google Cast needs a newer version of Android on this device."
    "browser-unsupported" -> "Google Cast doesn't work in this browser."
    "services-missing" -> "Google Cast needs Google Play services, which this device doesn't have. TVs signed in to this server still work."
    "services-update-required" -> "Google Cast needs a newer version of Google Play services."
    "viewer-disabled" -> "Google Cast is turned off."
    "permission-denied" -> "Pictureshow needs permission to find devices on your local network."
    "searching" -> "Looking for Cast devices…"
    "no-targets" -> "No Cast devices found. Check that this device and the TV are on the same Wi-Fi."
    else -> null
}

/** Why the receiver can't reach this server. It fetches the video itself, from its own place on the network. */
fun castReachMessage(category: String): String = when (category) {
    "loopback" -> "This server's address only works on this device, so the TV can't reach it. Use an address the TV can reach."
    "link-local" -> "This server's address only works directly between two devices, so the TV can't reach it. Use its network address."
    "sender-vpn" -> "This server is reached through this device's VPN, and the TV isn't on that VPN. Use an address the TV can reach."
    else -> "The TV can't reach this server's address. Use an address the TV can reach."
}

/**
 * The likely reason a receiver never got going, and what to try. It's a guess and reads as one: this app can't see the
 * receiver's side of the network, and a working address on this device says nothing about that device.
 */
private fun castUnreachableHint(device: String) =
    "It may not be able to reach your server at the address this device uses. Try adding your server by an address $device can reach."

/** What happened to a handoff, in the viewer's terms. */
fun castRecoveryMessage(recovery: String?, device: String): String = when (recovery) {
    "unsupported-media" -> "$device can't play this."
    "receiver-load-failed" -> "$device couldn't load this. ${castUnreachableHint(device)}"
    "receiver-timeout" -> "$device didn't start in time. ${castUnreachableHint(device)}"
    "receiver-interrupted" -> "Something else started on $device."
    "server-unreachable" -> "Couldn't reach your server."
    "quick-connect-off" -> "Casting needs Quick Connect, and it's off on this server. Its admin can turn it on in the server's settings."
    "link-lost" -> "Lost the connection to $device."
    "connect-failed" -> "Couldn't connect to $device. Make sure it's on and on this Wi-Fi."
    "route-gone" -> "$device isn't available any more. Make sure it's on and on this Wi-Fi."
    "cancelled" -> "Cancelled."
    else -> "Couldn't play on $device."
}

fun castNoticeMessage(notice: String?, device: String): String? = when (notice) {
    "receiver-finished" -> "Finished playing on $device."
    "receiver-stopped" -> "Playback stopped on $device."
    "receiver-error" -> "$device stopped because of a playback error."
    "receiver-taken" -> "Something else is now playing on $device."
    "receiver-continues" -> "Still playing on $device. This device isn't connected to it."
    "link-lost" -> "Lost the connection to $device. It may still be playing."
    "connect-failed" -> "Couldn't connect to $device. Make sure it's on and on this Wi-Fi."
    else -> null
}

/** Why picking a device started nothing, and what to do first. */
fun castPickRefusalMessage(reason: String, device: String): String = when (reason) {
    "detached-elsewhere" -> "Still playing on $device. Open it from the Cast bar and reconnect or forget it before casting somewhere else."
    "link-not-ready" -> "Reconnecting to $device. Try again in a moment."
    "handoff-busy" -> "$device is still starting or stopping. Try again in a moment."
    else -> "Couldn't start casting. Try again in a moment."
}

/** One line for the bar, read only from what the receiver last said. */
fun castStatusLine(ui: CastUi): String? {
    val cast = ui.cast ?: return null
    val device = ui.deviceName ?: "Cast device"
    val observed = cast.observed
    return when {
        cast.owner.candidate != null -> "Starting on $device…"

        cast.owner.owner.kind != "cast" -> null

        cast.owner.phase == "returning" -> "Stopping on $device…"

        cast.owner.phase == "disconnected" -> "$device: not connected"

        cast.link == "suspended" -> "$device: reconnecting…"

        observed == null -> "$device: checking…"

        else -> buildString {
            append(device).append(": ")
            append(ui.title ?: "Playing")
            when (observed.playerState) {
                "paused" -> append(", paused")
                "buffering", "loading" -> append(", loading")
            }
        }
    }
}

/** The mark fills only for this: a viewing on the Cast device, connected and answering, with nothing starting or stopping it. */
fun castIsCasting(ui: CastUi): Boolean {
    val cast = ui.cast ?: return false
    return cast.owner.candidate == null &&
        cast.owner.owner.kind == "cast" &&
        cast.owner.phase == "active" &&
        cast.observed != null &&
        cast.link != "suspended" &&
        cast.link != "lost"
}

/** Some routes describe themselves with their own name, which says nothing twice. */
fun castRouteDetail(route: CastRoute): String? = route.detail?.takeIf { it.isNotBlank() && it != route.name }

/** What the Settings switch shows: the stored choice, or null where Cast can't be used here, so there is nothing to switch. */
fun castSwitchState(capability: CastCapability, stored: Boolean): Boolean? = when {
    !capability.visible -> null
    capability.state in listOf("os-too-old", "browser-unsupported", "services-missing") -> null
    else -> stored
}
