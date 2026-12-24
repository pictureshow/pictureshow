/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.sun.jna.Callback
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Rectangle
import java.awt.Window

private interface User32 : StdCallLibrary {
    fun interface WndProc : StdCallLibrary.StdCallCallback { fun callback(window: Pointer, message: Int, w: Pointer?, l: Pointer?): Pointer? }
    fun interface EachWindow : StdCallLibrary.StdCallCallback { fun callback(window: Pointer, l: Pointer?): Boolean }
    fun GetWindowLongPtr(window: Pointer, index: Int): Pointer?
    fun SetWindowLongPtr(window: Pointer, index: Int, value: Pointer?): Pointer?
    fun SetWindowLongPtr(window: Pointer, index: Int, value: Callback): Pointer?
    fun CallWindowProc(before: Pointer, window: Pointer, message: Int, w: Pointer?, l: Pointer?): Pointer?
    fun SetWindowPos(window: Pointer, after: Pointer?, x: Int, y: Int, w: Int, h: Int, flags: Int): Boolean
    fun GetWindowRect(window: Pointer, rect: Memory): Boolean
    fun EnumChildWindows(window: Pointer, each: EachWindow, l: Pointer?): Boolean
    fun MonitorFromWindow(window: Pointer, otherwise: Int): Pointer?
    fun GetMonitorInfo(monitor: Pointer, info: Memory): Boolean
    fun GetWindow(window: Pointer, which: Int): Pointer?
    fun GetDpiForWindow(window: Pointer): Int
    fun ReleaseCapture(): Boolean
    fun PostMessage(window: Pointer, message: Int, w: Pointer?, l: Pointer?): Boolean
    fun TrackMouseEvent(event: Memory): Boolean
}
private interface Dwm : StdCallLibrary { fun DwmSetWindowAttribute(window: Pointer, attribute: Int, value: Memory, size: Int): Int }

/** What a point of the window is to Windows. */
internal enum class FramePart(val code: Long) { Inside(1), Maximize(9), Left(10), Right(11), Top(12), TopLeft(13), TopRight(14), Bottom(15), BottomLeft(16), BottomRight(17) }

/** Where [x], [y] falls in a window [width] by [height]: an edge to pull, the maximize button, or the page. [edge] is 0 while the window can't be pulled. */
internal fun framePart(x: Int, y: Int, width: Int, height: Int, edge: Int, maximize: Rect?): FramePart {
    val left = x < edge; val right = x >= width - edge; val top = y < edge; val bottom = y >= height - edge
    return when {
        top && left -> FramePart.TopLeft
        top && right -> FramePart.TopRight
        bottom && left -> FramePart.BottomLeft
        bottom && right -> FramePart.BottomRight
        left -> FramePart.Left
        right -> FramePart.Right
        top -> FramePart.Top
        bottom -> FramePart.Bottom
        maximize != null && x >= maximize.left && x < maximize.right && y >= maximize.top && y < maximize.bottom -> FramePart.Maximize
        else -> FramePart.Inside
    }
}

/** A maximized window as Windows makes one: over all four edges of the [free] part of the screen by the width of a frame. */
internal fun hangsOver(at: Rectangle, free: Rectangle): Boolean = at.contains(free) && listOf(free.x - at.x, free.y - at.y, at.x + at.width - free.x - free.width, at.y + at.height - free.y - free.height).all { it in 1..32 }

/**
 * Our window draws its own top line, and Windows still treats it as an ordinary one: it snaps to a side or a corner, by the
 * mouse and by Win+arrows, offers the snap layouts over Maximize, and has a shadow and rounded corners.
 */
internal object DesktopWindowsFrame {
    private const val WNDPROC = -4
    private const val STYLE = -16
    private val user by lazy { Native.load("user32", User32::class.java, W32APIOptions.UNICODE_OPTIONS) }
    private val dwm by lazy { Native.load("dwmapi", Dwm::class.java) }
    private val held = mutableListOf<Any>()
    private var frame: Pointer? = null
    private var canvas: Pointer? = null
    @Volatile private var fixed = false
    @Volatile var maximizeButton: Rect? = null
    @Volatile var onMaximize: () -> Unit = {}
    /** Windows takes the mouse over Maximize for its layouts, so the button can't tell by itself that it is being pointed at. */
    var overMaximize by mutableStateOf(false)
        private set
    val installed get() = frame != null

    /** On the window's own thread, once it is on screen. False leaves the plain window as it was. */
    fun install(window: Window): Boolean = runCatching {
        val handle = Native.getWindowPointer(window) ?: return false
        val style = Pointer.nativeValue(user.GetWindowLongPtr(handle, STYLE))
        // A caption, an edge to pull, and the buttons, all without anything drawn: WM_NCCALCSIZE gives their room to the page.
        subclass(handle) { before, message, w, l -> frameMessage(handle, before, message, w, l) }
        user.EnumChildWindows(handle, User32.EachWindow { child, _ ->
            canvas = canvas ?: child
            subclass(child) { before, message, w, l -> if (message == NCHITTEST && part(handle, l) != FramePart.Inside) Pointer(-1) else user.CallWindowProc(before, child, message, w, l) }
            true
        }.also { held += it }, null)
        frame = handle
        user.SetWindowLongPtr(handle, STYLE, Pointer(style or 0x00CF0000L))
        user.SetWindowPos(handle, null, 0, 0, 0, 0, 0x0037)
        // Opened as large as the screen it lies over the taskbar, because it had no frame yet that knows better.
        if (zoomed(handle)) workArea(handle)?.let { user.SetWindowPos(handle, null, it.x, it.y, it.width, it.height, 0x0034) }
        attribute(handle, 20, 1)
        round(true)
        true
    }.getOrElse { recordDesktopPlayerFailure("window-frame", it); false }

    /** Fullscreen: square corners, and nothing to pull. */
    fun fullscreen(on: Boolean) { fixed = on; round(!on) }

    /** The film stands in a window of its own behind ours and takes the same corners. */
    fun round(on: Boolean = !fixed) {
        val handle = frame ?: return
        attribute(handle, 33, if (on) 2 else 1)
        user.GetWindow(handle, 4)?.let { attribute(it, 33, if (on) 2 else 1) }
    }

    /** Hands a drag of the top line to Windows, which moves, snaps and restores the window by its own rules. */
    fun move() {
        val handle = frame ?: return
        canvas?.let { user.PostMessage(it, 0x0202, null, null) }
        user.ReleaseCapture()
        user.PostMessage(handle, 0x0112, Pointer(0xF012), null)
    }

    private fun subclass(window: Pointer, handle: (Pointer, Int, Pointer?, Pointer?) -> Pointer?) {
        val before = requireNotNull(user.GetWindowLongPtr(window, WNDPROC))
        val proc = User32.WndProc { _, message, w, l ->
            try { handle(before, message, w, l) } catch (_: Throwable) { user.CallWindowProc(before, window, message, w, l) }
        }
        held += proc
        user.SetWindowLongPtr(window, WNDPROC, proc)
    }

    private fun attribute(window: Pointer, attribute: Int, value: Int) { runCatching { dwm.DwmSetWindowAttribute(window, attribute, Memory(4).apply { setInt(0, value) }, 4) } }

    private fun zoomed(window: Pointer) = Pointer.nativeValue(user.GetWindowLongPtr(window, STYLE)) and 0x01000000L != 0L

    /** A caption belongs to the window while it isn't maximized. True when that has just changed. */
    private fun captionFor(window: Pointer): Boolean {
        val style = Pointer.nativeValue(user.GetWindowLongPtr(window, STYLE))
        if (style and CAPTION_STYLES == 0L) return false
        val right = if (style and 0x01000000L != 0L) style and DIALOG_FRAME.inv() else style or DIALOG_FRAME
        if (right != style) user.SetWindowLongPtr(window, STYLE, Pointer(right))
        return right != style
    }

    /** The screen the window is on, without the taskbar. */
    private fun workArea(window: Pointer): Rectangle? {
        val info = Memory(40).apply { setInt(0, 40) }
        val monitor = user.MonitorFromWindow(window, 2) ?: return null
        if (!user.GetMonitorInfo(monitor, info)) return null
        return Rectangle(info.getInt(20), info.getInt(24), info.getInt(28) - info.getInt(20), info.getInt(32) - info.getInt(24))
    }

    private fun part(window: Pointer, l: Pointer?): FramePart {
        val at = Pointer.nativeValue(l).toInt()
        val rect = Memory(16)
        if (!user.GetWindowRect(window, rect)) return FramePart.Inside
        val left = rect.getInt(0); val top = rect.getInt(4)
        val edge = if (fixed || zoomed(window)) 0 else (user.GetDpiForWindow(window).coerceAtLeast(96) * 6 + 95) / 96
        return framePart(at.toShort() - left, (at shr 16).toShort() - top, rect.getInt(8) - left, rect.getInt(12) - top, edge, maximizeButton)
    }

    private fun frameMessage(window: Pointer, before: Pointer, message: Int, w: Pointer?, l: Pointer?): Pointer? {
        fun pass() = user.CallWindowProc(before, window, message, w, l)
        when (message) {
            // The page has the whole window.
            0x0083 -> if (w != null) return null
            // Maximized fills the screen up to the taskbar, no more: Windows would let the edges hang over.
            0x0024 -> {
                val answer = pass()
                val info = Memory(40).apply { setInt(0, 40) }
                val monitor = user.MonitorFromWindow(window, 2)
                if (l != null && monitor != null && user.GetMonitorInfo(monitor, info)) {
                    l.setInt(8, info.getInt(28) - info.getInt(20)); l.setInt(12, info.getInt(32) - info.getInt(24))
                    l.setInt(16, info.getInt(20) - info.getInt(4)); l.setInt(20, info.getInt(24) - info.getInt(8))
                }
                return answer
            }
            // Windows makes a maximized window with a caption larger than it was told, by the width of a frame on every side.
            0x0046 -> captionFor(window)
            0x0047 -> {
                val answer = pass()
                val rect = Memory(16)
                val changed = captionFor(window)
                if (zoomed(window) && user.GetWindowRect(window, rect)) {
                    val at = Rectangle(rect.getInt(0), rect.getInt(4), rect.getInt(8) - rect.getInt(0), rect.getInt(12) - rect.getInt(4))
                    workArea(window)?.let { free ->
                        if (hangsOver(at, free)) user.SetWindowPos(window, null, free.x, free.y, free.width, free.height, 0x0034)
                    }
                } else if (changed) user.SetWindowPos(window, null, 0, 0, 0, 0, 0x0037)
                return answer
            }
            NCHITTEST -> {
                val part = part(window, l)
                if (part != FramePart.Maximize) overMaximize = false
                return Pointer(part.code)
            }
            0x00A0 -> {
                val over = w == Pointer(FramePart.Maximize.code)
                if (over && !overMaximize) user.TrackMouseEvent(Memory(24).apply { clear(); setInt(0, 24); setInt(4, 0x12); setPointer(8, window) })
                overMaximize = over
            }
            0x02A2 -> overMaximize = false
            // Windows would draw its own old button here.
            0x00A1 -> if (w == Pointer(FramePart.Maximize.code)) return null
            0x00A2 -> if (w == Pointer(FramePart.Maximize.code)) { onMaximize(); return null }
        }
        return pass()
    }
    private const val NCHITTEST = 0x0084
    private const val DIALOG_FRAME = 0x00400000L
    /** The edge to pull and the two buttons, there once the frame is installed. */
    private const val CAPTION_STYLES = 0x00070000L
}
