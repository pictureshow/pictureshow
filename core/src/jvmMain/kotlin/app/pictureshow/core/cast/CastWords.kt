/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.cast

import app.pictureshow.core.control.CastCapability
import app.pictureshow.core.sentences
import app.pictureshow.core.tr

/** Same-named devices stay tellable apart by a fragment of their opaque id, never by an address. */
fun castRouteLabel(route: CastRoute, all: List<CastRoute>): String =
    if (all.count { it.name == route.name } > 1) "${route.name} (${route.id.takeLast(4)})" else route.name

/** Why the Cast section can't list devices, and what fixes it. Null when it can. */
fun castCapabilityMessage(state: String): String? = when (state) {
    "os-too-old" -> tr("Google Cast needs a newer version of Android on this device.")
    "browser-unsupported" -> tr("Google Cast doesn't work in this browser.")
    "services-missing" ->
        tr("Google Cast needs Google Play services, which this device doesn't have. TVs signed in to this server still work.")
    "services-update-required" -> tr("Google Cast needs a newer version of Google Play services.")
    "viewer-disabled" -> tr("Google Cast is turned off.")
    "permission-denied" -> tr("Pictureshow needs permission to find devices on your local network.")
    "searching" -> tr("Looking for Cast devices…")
    "no-targets" -> tr("No Cast devices found. Check that this device and the TV are on the same Wi-Fi.")
    else -> null
}

/** Why the receiver can't reach this server. It fetches the video itself, from its own place on the network. */
fun castReachMessage(category: String): String = when (category) {
    "loopback" -> tr("This server's address only works on this device, so the TV can't reach it. Use an address the TV can reach.")
    "link-local" -> tr("This server's address only works directly between two devices, so the TV can't reach it. Use its network address.")
    "sender-vpn" -> tr("This server is reached through this device's VPN, and the TV isn't on that VPN. Use an address the TV can reach.")
    else -> tr("The TV can't reach this server's address. Use an address the TV can reach.")
}

/**
 * The likely reason a receiver never got going, and what to try. It's a guess and reads as one: this app can't see the
 * receiver's side of the network, and a working address on this device says nothing about that device.
 */
private fun castUnreachableHint(device: String) = tr(
    "It may not be able to reach your server at the address this device uses. Try adding your server by an address {device} can reach.",
    "device" to device
)

/** What happened to a handoff, in the viewer's terms. */
fun castRecoveryMessage(recovery: String?, device: String): String = when (recovery) {
    "unsupported-media" -> tr("{device} can't play this.", "device" to device)
    "receiver-load-failed" -> sentences(listOf(tr("{device} couldn't load this.", "device" to device), castUnreachableHint(device)))
    "receiver-timeout" -> sentences(listOf(tr("{device} didn't start in time.", "device" to device), castUnreachableHint(device)))
    "receiver-interrupted" -> tr("Something else started on {device}.", "device" to device)
    "server-unreachable" -> tr("Couldn't reach your server.")
    "quick-connect-off" ->
        tr("Casting needs Quick Connect, and it's off on this server. Its admin can turn it on in the server's settings.")
    "link-lost" -> tr("Lost the connection to {device}.", "device" to device)
    "connect-failed" -> tr("Couldn't connect to {device}. Make sure it's on and on this Wi-Fi.", "device" to device)
    "route-gone" -> tr("{device} isn't available any more. Make sure it's on and on this Wi-Fi.", "device" to device)
    "cancelled" -> tr("Cancelled.")
    else -> tr("Couldn't play on {device}.", "device" to device)
}

fun castNoticeMessage(notice: String?, device: String): String? = when (notice) {
    "receiver-finished" -> tr("Finished playing on {device}.", "device" to device)
    "receiver-stopped" -> tr("Playback stopped on {device}.", "device" to device)
    "receiver-error" -> tr("{device} stopped because of a playback error.", "device" to device)
    "receiver-taken" -> tr("Something else is now playing on {device}.", "device" to device)
    "receiver-continues" -> tr("Still playing on {device}. This device isn't connected to it.", "device" to device)
    "link-lost" -> tr("Lost the connection to {device}. It may still be playing.", "device" to device)
    "connect-failed" -> tr("Couldn't connect to {device}. Make sure it's on and on this Wi-Fi.", "device" to device)
    else -> null
}

/** Why picking a device started nothing, and what to do first. */
fun castPickRefusalMessage(reason: String, device: String): String = when (reason) {
    "detached-elsewhere" -> tr(
        "Still playing on {device}. Open it from the Cast bar and reconnect or forget it before casting somewhere else.",
        "device" to device
    )
    "link-not-ready" -> tr("Reconnecting to {device}. Try again in a moment.", "device" to device)
    "handoff-busy" -> tr("{device} is still starting or stopping. Try again in a moment.", "device" to device)
    else -> tr("Couldn't start casting. Try again in a moment.")
}

/** One line for the bar, read only from what the receiver last said. */
fun castStatusLine(ui: CastUi): String? {
    val cast = ui.cast ?: return null
    val device = ui.deviceName ?: tr("Cast device")
    val observed = cast.observed
    return when {
        cast.owner.candidate != null -> tr("Starting on {device}…", "device" to device)

        cast.owner.owner.kind != "cast" -> null

        cast.owner.phase == "returning" -> tr("Stopping on {device}…", "device" to device)

        cast.owner.phase == "disconnected" -> tr("{device}: not connected", "device" to device)

        cast.link == "suspended" -> tr("{device}: reconnecting…", "device" to device)

        observed == null -> tr("{device}: checking…", "device" to device)

        else -> {
            // For translators: what the Cast device is playing, where it doesn't say what.
            val title = ui.title ?: tr("Playing")
            when (observed.playerState) {
                "paused" -> tr("{device}: {title}, paused", "device" to device, "title" to title)
                "buffering", "loading" -> tr("{device}: {title}, loading", "device" to device, "title" to title)
                else -> tr("{device}: {title}", "device" to device, "title" to title)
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

/** [CastUi.notAddedOn] in words. */
fun castNotAddedMessage(device: String): String =
    tr("Playback on {device} ended before everything was added.", "device" to device.ifEmpty { tr("the Cast device") })

/** Some routes describe themselves with their own name, which says nothing twice. */
fun castRouteDetail(route: CastRoute): String? = route.detail?.takeIf { it.isNotBlank() && it != route.name }

/** What the Settings switch shows: the stored choice, or null where Cast can't be used here, so there is nothing to switch. */
fun castSwitchState(capability: CastCapability, stored: Boolean): Boolean? = when {
    !capability.visible -> null
    capability.state in listOf("os-too-old", "browser-unsupported", "services-missing") -> null
    else -> stored
}
