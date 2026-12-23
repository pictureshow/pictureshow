/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.io.File
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the window was left, in the screen's own units; [maximized] keeps the size it goes back to. */
@Serializable
internal data class DesktopWindowPlace(val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean = false)

internal const val WINDOW_MIN_WIDTH = 800
internal const val WINDOW_MIN_HEIGHT = 600

/**
 * Where the window opens. As it was left, if enough of its top line is still on a screen to take hold of (a screen may have been
 * unplugged since); otherwise in the middle of the first screen, four fifths of it and never more than a comfortable size.
 */
internal fun openingPlace(kept: DesktopWindowPlace?, screens: List<Rectangle>): DesktopWindowPlace {
    val main = screens.firstOrNull() ?: Rectangle(0, 0, 1280, 800)
    if (kept != null) {
        val top = Rectangle(kept.x, kept.y, kept.width, 40)
        val screen = screens.maxByOrNull { it.intersection(top).let { on -> if (on.isEmpty) 0 else on.width * on.height } }
        val on = screen?.intersection(top)
        if (on != null && !on.isEmpty && on.width >= 160 && on.height >= 24) return kept.copy(
            width = kept.width.coerceIn(WINDOW_MIN_WIDTH, maxOf(screen.width, WINDOW_MIN_WIDTH)), height = kept.height.coerceIn(WINDOW_MIN_HEIGHT, maxOf(screen.height, WINDOW_MIN_HEIGHT)))
    }
    val width = (main.width * .8).roundToInt().coerceIn(WINDOW_MIN_WIDTH, 1600)
    val height = (main.height * .85).roundToInt().coerceIn(WINDOW_MIN_HEIGHT, 1000)
    return DesktopWindowPlace(main.x + (main.width - width) / 2, main.y + (main.height - height) / 2, width, height, kept?.maximized == true)
}

/** Every screen without its taskbar or dock, the main one first. */
internal fun desktopScreens(): List<Rectangle> = runCatching {
    val all = GraphicsEnvironment.getLocalGraphicsEnvironment()
    (listOf(all.defaultScreenDevice) + all.screenDevices.filter { it != all.defaultScreenDevice }).map { screen ->
        val edge = Toolkit.getDefaultToolkit().getScreenInsets(screen.defaultConfiguration)
        screen.defaultConfiguration.bounds.let { Rectangle(it.x + edge.left, it.y + edge.top, it.width - edge.left - edge.right, it.height - edge.top - edge.bottom) }
    }
}.getOrDefault(emptyList())

internal class DesktopWindowPlaces(directory: File = desktopDataDirectory()) {
    private val file = File(directory, "window.json")
    fun read(): DesktopWindowPlace? = runCatching { Json.decodeFromString<DesktopWindowPlace>(file.readText()) }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }
    /** A place that can't be kept is no reason to stop anything. */
    fun keep(place: DesktopWindowPlace) { runCatching { atomicPrivateWrite(file, Json.encodeToString(place).toByteArray()) } }
}
