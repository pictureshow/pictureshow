/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import app.pictureshow.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Speakers, headphones or a receiver, by the player's name for it and the one the viewer knows. */
data class DesktopSoundOutput(val name: String, val label: String)

/**
 * What mpv found, without the rows that mean "whatever the computer uses". It lists every device once per way of
 * reaching it, the preferred way first, so only that one's are kept.
 */
internal fun desktopSoundOutputs(list: String?): List<DesktopSoundOutput> = runCatching {
    val all = Json.parseToJsonElement(list ?: return emptyList()).jsonArray.map { it.jsonObject }
        .map { DesktopSoundOutput(it.getValue("name").jsonPrimitive.content, it.getValue("description").jsonPrimitive.content.trim()) }
        .filter { '/' in it.name && it.label.isNotEmpty() }
    val way = all.firstOrNull()?.name?.substringBefore('/')
    all.filter { it.name.substringBefore('/') == way }
}.getOrDefault(emptyList())

/** The chosen output as it is now. A device plugged in elsewhere comes back under another name, so its label counts too. */
internal fun List<DesktopSoundOutput>.present(chosen: DesktopSoundOutput): DesktopSoundOutput? =
    firstOrNull { it.name == chosen.name } ?: singleOrNull { it.label == chosen.label }

/**
 * Keeps one player on the output the viewer chose. While that one is unplugged the sound goes where the computer sends
 * it, and it moves back when the output returns; mpv by itself would stay silent.
 */
internal class DesktopSoundRoute(private val chosen: () -> DesktopSoundOutput?) {
    private var last: DesktopSoundOutput? = null
    private var looked = 0L

    @Synchronized fun keep(mpv: Mpv) {
        val output = chosen()
        val now = System.nanoTime()
        if (output == last && (output == null || now - looked < 2_000_000_000)) return
        runCatching {
            // An output that fails leaves a silent one in its place, so the title goes on and the next one can take over.
            if (output != last) mpv.set("audio-fallback-to-null", if (output == null) "no" else "yes")
            val to = output?.let { desktopSoundOutputs(mpv.get("audio-device-list")).present(it)?.name } ?: "auto"
            if (mpv.get("audio-device") != to) mpv.set("audio-device", to)
            else if (output != null && mpv.get("current-ao") == "null") mpv.command("ao-reload")
        }
        last = output
        looked = now
    }
}

/** The outputs this computer has now, looked up again whenever the window comes to the front. Null until known. */
@Composable
internal fun rememberSoundOutputs(c: DesktopController): List<DesktopSoundOutput>? {
    val front = LocalWindowInfo.current.isWindowFocused
    var found by remember { mutableStateOf<List<DesktopSoundOutput>?>(null) }
    LaunchedEffect(front) { if (front || found == null) found = withContext(Dispatchers.IO) { c.soundOutputs() } }
    return found
}

/** What can be chosen, the computer's own choice first; a chosen output that isn't there now says so. */
internal fun soundOutputChoices(outputs: List<DesktopSoundOutput>, chosen: DesktopSoundOutput?): List<Pair<DesktopSoundOutput?, String>> {
    val there = chosen?.let(outputs::present)
    return listOf<Pair<DesktopSoundOutput?, String>>(null to tr("Same as this computer")) +
        outputs.map { (if (it == there) chosen else it) to it.label } +
        listOfNotNull(chosen?.takeIf { there == null }?.let { it to tr("{name} (not connected)", "name" to it.label) })
}
