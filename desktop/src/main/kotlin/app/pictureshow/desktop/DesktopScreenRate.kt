/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.pictureshow.core.playback.FrameRateDisplayMode
import app.pictureshow.core.playback.FrameRateMatch
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import java.awt.Window
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** SET-20: whether this computer lets an app change how often the screen draws. On Linux the desktop keeps that to itself. */
internal val desktopChangesScreenRate = Platform.isWindows() || Platform.isMac()

/** Windows counts in whole numbers: its 23 is 23.976, its 59 is 59.94. */
internal fun windowsScreenRate(said: Int): Float =
    if (said in setOf(23, 29, 47, 59, 71, 95, 119, 143, 239)) (said + 1) * 1000f / 1001f else said.toFloat()

/** The mode for a film of [film] frames a second, or null when the screen already fits it or has none that does. */
internal fun screenRateFor(film: Float, current: FrameRateDisplayMode, offered: List<FrameRateDisplayMode>): FrameRateDisplayMode? =
    if (FrameRateMatch.select(film, current, listOf(current)) != null) null else FrameRateMatch.select(film, current, offered)

/**
 * How many pictures a second a film really has. [file] is what the file says, [shown] what the last pictures measured: interlaced video shows
 * each half as a picture of its own, and some files say 30 for a film of 24. Null when neither fits a rate that films are made in.
 */
internal fun filmRate(file: Float?, shown: Float?): Float? {
    if (shown == null || !shown.isFinite() || shown <= 0f) return null
    fun near(rate: Float) = abs(shown / rate - 1f) < 0.01f
    if (file != null && file > 0f) { if (near(file)) return file; if (near(file * 2)) return file * 2 }
    return FILM_RATES.filter(::near).minByOrNull { abs(it - shown) }
}
private val FILM_RATES = listOf(24000f / 1001f, 25f, 30000f / 1001f, 50f, 60000f / 1001f)

/** One screen of this computer. */
internal interface DesktopScreen {
    val id: String
    fun now(): FrameRateDisplayMode?
    /** Changes to what suits [film]. Null when nothing does, or the computer refused. */
    fun change(film: Float): Changed?
    class Changed(val to: FrameRateDisplayMode, val back: () -> Unit)
}

/**
 * The one place that changes a screen, and puts it back. It holds at most one screen, and gives back only what still is as it was set here:
 * whoever changed it meanwhile, a person or the system after a sleep, has the last word for the rest of the title.
 */
internal class DesktopScreenKeeper(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Held(val screen: DesktopScreen, val changed: DesktopScreen.Changed)
    private var held: Held? = null
    private var title: Any? = null
    private var since = 0L
    private var measured: Float? = null
    private var settled = false

    /** What to do now, or null. [screen] is null while nothing shall be matched; [film] is null while the title doesn't run or can't be measured. */
    @Synchronized fun look(screen: DesktopScreen?, title: Any?, film: Float?): (() -> Unit)? {
        held?.let { if (it.screen.id != screen?.id) { settled = false; return ::release } }
        if (screen == null) { this.title = null; return null }
        if (title != this.title) { this.title = title; since = clock(); measured = null; settled = false }
        if (settled) return null
        val last = measured
        measured = film
        // Only what was measured twice in a row counts.
        if (film != null && film == last) {
            settled = true
            val now = screen.now() ?: return null
            held?.let { if (it.changed.to != now) { held = null; return null } }
            if (FrameRateMatch.select(film, now, listOf(now)) != null) return null
            return { change(screen, film) }
        }
        if (clock() - since < UNKNOWN_MS || held == null) return null
        settled = true
        return ::release
    }

    @Synchronized private fun change(screen: DesktopScreen, film: Float) {
        val before = held
        val changed = screen.change(film)
        // The first change knows how the screen was found, and that is where it goes back to.
        if (changed != null) held = Held(screen, DesktopScreen.Changed(changed.to, before?.changed?.back ?: changed.back))
        else release()
    }

    @Synchronized fun release() {
        val mine = held ?: return
        held = null
        if (mine.screen.now() == mine.changed.to) mine.changed.back()
    }

    private companion object { const val UNKNOWN_MS = 6_000L }
}

private val keeper by lazy { DesktopScreenKeeper().also { Runtime.getRuntime().addShutdownHook(Thread { runCatching { it.release() } }) } }

/**
 * SET-20: while a film fills the screen, the screen draws as often as the film has pictures, or a whole multiple of it. The screen may go
 * black while it changes, so the film waits. What suits the next episode, too, stays; it goes back with full screen or the player.
 */
@Composable
internal fun DesktopScreenRate(c: DesktopController, window: Window, on: Boolean) {
    if (!desktopChangesScreenRate) return
    val matching by rememberUpdatedState(on)
    LaunchedEffect(window) {
        withContext(Dispatchers.IO) {
            var idle = true
            try {
                while (true) {
                    if (matching || !idle) runCatching {
                        val screen = if (matching) desktopScreen(window) else null
                        val change = keeper.look(screen, if (matching) c.filmOnScreen() else null, if (matching) c.filmFrameRate() else null)
                        idle = !matching && change == null
                        if (change != null) c.whileScreenChanges(change)
                    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; recordDesktopPlayerFailure("screen-rate", it); idle = !matching }
                    delay(250)
                }
            } finally { withContext(NonCancellable) { runCatching { keeper.release() } } }
        }
    }
}

private fun desktopScreen(window: Window): DesktopScreen? = when {
    Platform.isWindows() -> WindowsScreen.of(window)
    // Not shown: Java's name for a Mac's screen, "Display 1".
    Platform.isMac() -> window.graphicsConfiguration.device.iDstring.substringAfterLast(' ').toIntOrNull()?.let(::MacScreen)
    else -> null
}

private interface User32Screen : Library {
    fun MonitorFromWindow(window: Pointer, otherwise: Int): Pointer?
    fun GetMonitorInfoW(monitor: Pointer, info: Pointer): Boolean
    fun EnumDisplaySettingsExW(device: WString, number: Int, mode: Pointer, flags: Int): Boolean
    fun ChangeDisplaySettingsExW(device: WString, mode: Pointer?, window: Pointer?, flags: Int, more: Pointer?): Int
}

/** DEVMODEW and MONITORINFOEXW by their byte offsets, as wingdi.h and winuser.h lay them out. */
private class WindowsScreen(override val id: String) : DesktopScreen {
    private val name = WString(id)
    private fun mode(number: Int): Memory? = Memory(SIZE).apply { clear(); setShort(68, SIZE.toShort()) }.takeIf { user.EnumDisplaySettingsExW(name, number, it, 0) }
    private fun Memory.shown(at: Int) = FrameRateDisplayMode(at, getInt(172), getInt(176), windowsScreenRate(getInt(184)))
    private fun set(mode: Memory, flags: Int): Boolean {
        mode.setInt(72, WIDTH or HEIGHT or FREQUENCY)
        return user.ChangeDisplaySettingsExW(name, mode, null, flags, null) == 0
    }
    override fun now() = mode(CURRENT)?.shown(1)
    override fun change(film: Float): DesktopScreen.Changed? {
        val found = mode(CURRENT) ?: return null
        val modes = generateSequence(0) { it + 1 }.map(::mode).takeWhile { it != null }.filterNotNull()
            // Same picture, turned the same way, and drawn line after line.
            .filter { m -> listOf(84L, 168L, 172L, 176L).all { m.getInt(it) == found.getInt(it) } && m.getInt(180) and INTERLACED == 0 }.toList()
        val chosen = screenRateFor(film, found.shown(modes.size + 1), modes.mapIndexed { i, m -> m.shown(i + 1) })?.let { modes[it.id - 1] } ?: return null
        if (!set(chosen, TEST) || !set(chosen, TEMPORARY)) return null
        // As it was found, which needn't be what Windows has saved for this screen; that is the second choice.
        return DesktopScreen.Changed(now() ?: chosen.shown(1)) { if (!set(found, 0)) user.ChangeDisplaySettingsExW(name, null, null, 0, null) }
    }
    companion object {
        private const val SIZE = 220L; private const val CURRENT = -1; private const val INTERLACED = 2
        private const val WIDTH = 0x80000; private const val HEIGHT = 0x100000; private const val FREQUENCY = 0x400000
        private const val TEST = 2; private const val TEMPORARY = 4
        private const val INFO = 104L; private const val NEAREST = 2
        private val user by lazy { Native.load("user32", User32Screen::class.java) }
        fun of(window: Window): WindowsScreen? {
            val monitor = user.MonitorFromWindow(Native.getWindowPointer(window), NEAREST) ?: return null
            val info = Memory(INFO).apply { clear(); setInt(0, INFO.toInt()) }
            return if (user.GetMonitorInfoW(monitor, info)) WindowsScreen(info.getWideString(40)) else null
        }
    }
}

private interface CoreGraphicsScreen : Library {
    fun CGDisplayCopyDisplayMode(display: Int): Pointer?
    fun CGDisplayCopyAllDisplayModes(display: Int, options: Pointer?): Pointer?
    fun CGDisplaySetDisplayMode(display: Int, mode: Pointer, options: Pointer?): Int
    fun CGDisplayModeGetWidth(mode: Pointer): Long
    fun CGDisplayModeGetHeight(mode: Pointer): Long
    fun CGDisplayModeGetPixelWidth(mode: Pointer): Long
    fun CGDisplayModeGetPixelHeight(mode: Pointer): Long
    fun CGDisplayModeGetRefreshRate(mode: Pointer): Double
    fun CGDisplayModeIsUsableForDesktopGUI(mode: Pointer): Byte
}
private interface CoreFoundationList : Library {
    fun CFArrayGetCount(list: Pointer): Long
    fun CFArrayGetValueAtIndex(list: Pointer, at: Long): Pointer
    fun CFDictionaryCreate(allocator: Pointer?, keys: PointerByReference, values: PointerByReference, count: Long, keyCalls: Pointer, valueCalls: Pointer): Pointer?
    fun CFRelease(value: Pointer)
}

/** macOS also puts the screen back by itself when the app ends. */
private class MacScreen(private val display: Int) : DesktopScreen {
    override val id = display.toString()
    private fun Pointer.size() = listOf(graphics.CGDisplayModeGetWidth(this), graphics.CGDisplayModeGetHeight(this), graphics.CGDisplayModeGetPixelWidth(this), graphics.CGDisplayModeGetPixelHeight(this))
    private fun Pointer.shown(at: Int) = FrameRateDisplayMode(at, size()[2].toInt(), size()[3].toInt(), graphics.CGDisplayModeGetRefreshRate(this).toFloat())
    override fun now(): FrameRateDisplayMode? = graphics.CGDisplayCopyDisplayMode(display)?.let { mode -> try { mode.shown(1) } finally { foundation.CFRelease(mode) } }
    override fun change(film: Float): DesktopScreen.Changed? {
        val found = graphics.CGDisplayCopyDisplayMode(display) ?: return null
        val all = everyMode()
        var changed: DesktopScreen.Changed? = null
        try {
            val modes = if (all == null) emptyList() else (0 until foundation.CFArrayGetCount(all)).map { foundation.CFArrayGetValueAtIndex(all, it) }
                .filter { it.size() == found.size() && graphics.CGDisplayModeIsUsableForDesktopGUI(it) != 0.toByte() }
            val chosen = screenRateFor(film, found.shown(modes.size + 1), modes.mapIndexed { i, m -> m.shown(i + 1) })?.let { modes[it.id - 1] }
            if (chosen != null && graphics.CGDisplaySetDisplayMode(display, chosen, null) == 0) changed =
                DesktopScreen.Changed(now() ?: chosen.shown(1)) { graphics.CGDisplaySetDisplayMode(display, found, null); foundation.CFRelease(found) }
        } finally {
            all?.let(foundation::CFRelease)
            // While the screen is changed, the way back needs it.
            if (changed == null) foundation.CFRelease(found)
        }
        return changed
    }
    /** Without being asked, macOS leaves out the modes in which everything is drawn at double size, which is what most screens are set to. */
    private fun everyMode(): Pointer? {
        val base = NativeLibrary.getInstance("CoreFoundation")
        val asked = foundation.CFDictionaryCreate(null,
            PointerByReference(NativeLibrary.getInstance("CoreGraphics").getGlobalVariableAddress("kCGDisplayShowDuplicateLowResolutionModes").getPointer(0)),
            PointerByReference(base.getGlobalVariableAddress("kCFBooleanTrue").getPointer(0)), 1,
            base.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks"), base.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks"))
        return try { graphics.CGDisplayCopyAllDisplayModes(display, asked) } finally { asked?.let(foundation::CFRelease) }
    }
    private companion object {
        val graphics by lazy { Native.load("CoreGraphics", CoreGraphicsScreen::class.java) }
        val foundation by lazy { Native.load("CoreFoundation", CoreFoundationList::class.java) }
    }
}
