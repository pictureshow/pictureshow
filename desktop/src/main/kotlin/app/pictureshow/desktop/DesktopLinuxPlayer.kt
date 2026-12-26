/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.pictureshow.desktop

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.*
import app.pictureshow.core.playback.*
import app.pictureshow.core.tr
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skiko.MainUIDispatcher

private interface DesktopWaylandApi : Library {
    fun ps_wayland_preflight(hdr: Int): Int
    fun ps_wayland_open(mpv: Pointer, receipt: String, hdr: Int, width: Int, height: Int): Pointer
    fun ps_wayland_pump(ctx: Pointer): Int
    fun ps_wayland_width(ctx: Pointer): Int
    fun ps_wayland_height(ctx: Pointer): Int
    fun ps_wayland_scale(ctx: Pointer): Int
    fun ps_wayland_fullscreen(ctx: Pointer): Int
    fun ps_wayland_fullscreen_set(ctx: Pointer, value: Int)
    fun ps_wayland_maximized(ctx: Pointer): Int
    fun ps_wayland_maximize(ctx: Pointer, value: Int)
    fun ps_wayland_minimize(ctx: Pointer)
    fun ps_wayland_drag(ctx: Pointer)
    fun ps_wayland_cursor(ctx: Pointer, shown: Int)
    fun ps_wayland_title(ctx: Pointer, title: String)
    fun ps_wayland_ui(ctx: Pointer, data: Pointer, width: Int, height: Int)
    fun ps_wayland_input(ctx: Pointer, event: IntArray): Int
    fun ps_wayland_capture(ctx: Pointer, path: String): Int
    fun ps_wayland_close(ctx: Pointer)
}

/**
 * HDR reaches a Linux screen only through a Wayland surface of our own, so the film has its window there and the app's
 * own window steps aside while it plays. What lies over the film is the same player page as everywhere else.
 */
internal object LinuxPlayer {
    val showing = MutableStateFlow(false)
    @Volatile var content: (@Composable (LinuxPlayerWindow) -> Unit)? = null
    /** Kept from one episode to the next. */
    @Volatile var fullscreen = false
    @Volatile var maximized = false
    @Volatile var size: Dimension? = null
    @Volatile internal var current: LinuxPlayerWindow? = null

    /** The smoke run's picture of what the compositor shows; false where the compositor doesn't hand one out. */
    fun capture(target: File): Boolean = current?.capture(target) == true
}

private typealias Dimension = java.awt.Dimension

/** The film's Wayland window: mpv draws the video on its own thread, the page over it is drawn here on the app's one. */
internal class LinuxPlayerWindow(
    private val mpv: Mpv, private val out: File, private val hdr: Boolean, private val standsFor: java.awt.Window?,
    private val releasePlayer: () -> Unit,
    /** PLAY-63: the window's size in pixels. */
    private val layout: (Int, Int) -> Unit
) : AutoCloseable {
    var full by mutableStateOf(false)
        private set
    var maximized by mutableStateOf(false)
        private set
    /** Keys go through these around the page, as they do in the app's own window. */
    var preview: (KeyEvent) -> Boolean = { false }
    var fallback: (KeyEvent) -> Boolean = { false }
    @Volatile var exitRequested = false
        private set

    private val native by lazy { Native.load(System.getenv("SPIKE_WAYLAND_BRIDGE") ?: "pictureshow_wayland", DesktopWaylandApi::class.java) }
    private val owner = Executors.newSingleThreadExecutor { r -> Thread(r, "pictureshow-wayland").apply { isDaemon = true } }
    private val closed = AtomicBoolean(false)
    private val failure = AtomicReference<String?>(null)
    private var context: Pointer? = null
    private var page: Page? = null
    private val clock = javax.swing.Timer(8) { step() }

    fun hdrOutput(): HdrOutput = waylandHdrOutput(hdr, runCatching { File(out, "native-wayland.txt").readText() }.getOrDefault(""))
    fun error(): String? = failure.get()

    fun start() {
        // Not shown: logged startup error.
        require(!System.getenv("WAYLAND_DISPLAY").isNullOrBlank()) { "This player requires a Wayland desktop" }
        val size = LinuxPlayer.size ?: standsFor?.takeIf { it.width > 0 && it.height > 0 }?.size ?: Dimension(1280, 800)
        val made = owner.submit(Callable {
            // Not shown: logged startup error.
            check(native.ps_wayland_preflight(if (hdr) 1 else 0) == 0) { "The compositor does not support this video output" }
            native.ps_wayland_open(mpv.handle, File(out, "native-wayland.txt").absolutePath, if (hdr) 1 else 0, size.width, size.height)
        }).get(40, TimeUnit.SECONDS)
        onEdt {
            context = made
            native.ps_wayland_title(made, "Pictureshow")
            if (LinuxPlayer.fullscreen) native.ps_wayland_fullscreen_set(made, 1) else if (LinuxPlayer.maximized) native.ps_wayland_maximize(made, 1)
            page = Page(made)
            LinuxPlayer.current = this
            clock.start()
            LinuxPlayer.showing.value = true
        }
    }

    fun fullscreen(enabled: Boolean) = SwingUtilities.invokeLater { context?.let { native.ps_wayland_fullscreen_set(it, if (enabled) 1 else 0) } }
    fun toggleFullscreen() = fullscreen(!full)
    fun toggleMaximized() { context?.let { native.ps_wayland_maximize(it, if (maximized) 0 else 1) } }
    fun minimize() { context?.let(native::ps_wayland_minimize) }
    /** The compositor takes the pointer from here on, so the page never hears the button go up. */
    fun drag() { context?.let(native::ps_wayland_drag); page?.releaseSoon = true }
    fun leave() { exitRequested = true }

    private fun step() {
        val ctx = context ?: return
        try {
            val pumped = native.ps_wayland_pump(ctx)
            if (pumped == -3) { exitRequested = true; clock.stop(); return }
            // Not shown: logged error.
            check(pumped >= 0) { "Wayland loop $pumped" }
            full = native.ps_wayland_fullscreen(ctx) == 1
            maximized = native.ps_wayland_maximized(ctx) == 1
            val scale = native.ps_wayland_scale(ctx).coerceAtLeast(1)
            val width = native.ps_wayland_width(ctx); val height = native.ps_wayland_height(ctx)
            LinuxPlayer.fullscreen = full; LinuxPlayer.maximized = maximized
            if (!full && !maximized) LinuxPlayer.size = Dimension(width, height)
            page?.run { place(width * scale, height * scale, scale); read(); draw() }
        } catch (e: Exception) {
            clock.stop()
            recordDesktopPlayerFailure("wayland", e)
            failure.set(tr("The player window stopped. Try again, or go back."))
        }
    }

    internal fun capture(target: File): Boolean {
        var done = false
        onEdt { context?.let { done = native.ps_wayland_capture(it, target.absolutePath) == 0 } }
        return done
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        var ctx: Pointer? = null
        onEdt {
            clock.stop()
            if (LinuxPlayer.current === this) LinuxPlayer.current = null
            LinuxPlayer.showing.value = false
            page?.close(); page = null
            ctx = context; context = null
        }
        // A caller that gave up waiting must not free mpv while this native context is live; its own thread does it after.
        val job = owner.submit { try { ctx?.let(native::ps_wayland_close) } finally { releasePlayer() } }
        owner.shutdown()
        job.get(40, TimeUnit.SECONDS)
    }

    private fun onEdt(block: () -> Unit) { if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block) }

    private class LinuxWindowInfo : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
        override var keyboardModifiers by mutableStateOf(PointerKeyboardModifiers())
        override var containerSize by mutableStateOf(IntSize.Zero)
        override var containerDpSize by mutableStateOf(DpSize.Zero)
    }

    /** The Compose page over the film: laid out at the window's size, drawn into one bitmap, handed to the compositor. */
    private inner class Page(private val ctx: Pointer) : AutoCloseable {
        private val info = LinuxWindowInfo()
        private val platform = object : PlatformContext.Empty() {
            override val windowInfo: WindowInfo get() = info
            override fun setPointerIcon(pointerIcon: PointerIcon) = native.ps_wayland_cursor(ctx, if (pointerIcon === NoCursor) 0 else 1)
        }
        private val recomposer = FrameRecomposer(MainUIDispatcher) { }
        private val scene = CanvasLayersComposeScene(recomposer, Density(1f), LayoutDirection.Ltr, null, platform, { }, { })
        private var bitmap: Bitmap? = null
        private var canvas: org.jetbrains.skia.Canvas? = null
        private var width = 0
        private var height = 0
        private var scale = 0
        private var stale = true
        private var lastFrame = 0L
        private val event = IntArray(3)
        private var at = Offset.Zero
        private var held = 0
        private var pressed = false
        private var repeating: Pair<Int, Int>? = null
        private var repeatAt = 0L
        var releaseSoon = false

        init { scene.setContent { LinuxPlayer.content?.invoke(this@LinuxPlayerWindow) } }

        fun place(w: Int, h: Int, s: Int) {
            if (w == width && h == height && s == scale) return
            width = w; height = h; scale = s; stale = true
            canvas?.close(); bitmap?.close()
            bitmap = Bitmap().also { check(it.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))) }
            canvas = org.jetbrains.skia.Canvas(bitmap!!)
            info.containerSize = IntSize(w, h); info.containerDpSize = DpSize((w / s).dp, (h / s).dp)
            scene.density = Density(s.toFloat())
            scene.size = IntSize(w, h)
            layout(w, h)
        }

        fun read() {
            if (releaseSoon) { releaseSoon = false; if (pressed) pointer(PointerEventType.Release, button = true) }
            while (native.ps_wayland_input(ctx, event) > 0) take(event[0], event[1], event[2])
            val key = repeating
            if (key != null && System.nanoTime() >= repeatAt) { repeatAt = System.nanoTime() + 45_000_000; press(key.first, key.second, true) }
        }

        /** One event as the native side queues it. */
        fun take(kind: Int, a: Int, b: Int) { when (kind) {
            1, 2 -> { at = Offset(a.toFloat(), b.toFloat()); pointer(if (kind == 1) PointerEventType.Press else PointerEventType.Release, button = true) }
            3 -> key(a, b, true)
            4 -> key(a, b, false)
            5 -> { at = Offset(a.toFloat(), b.toFloat()); pointer(PointerEventType.Move) }
            6 -> pointer(PointerEventType.Exit)
            // One notch of a wheel is 15 units there and 1 here.
            7 -> (b / 1500f).let { pointer(PointerEventType.Scroll, scroll = if (a == 0) Offset(0f, it) else Offset(it, 0f)) }
            8 -> { held = a; if (held == 0) repeating = null; info.keyboardModifiers = modifiers() }
        } }

        private fun modifiers() = PointerKeyboardModifiers(isCtrlPressed = held and 2 != 0, isMetaPressed = held and 8 != 0, isAltPressed = held and 4 != 0, isShiftPressed = held and 1 != 0)

        private fun pointer(type: PointerEventType, button: Boolean = false, scroll: Offset = Offset.Zero) {
            if (button) pressed = type == PointerEventType.Press
            scene.sendPointerEvent(type, at, scrollDelta = scroll, buttons = PointerButtons(isPrimaryPressed = pressed), keyboardModifiers = modifiers(), button = if (button) PointerButton.Primary else null)
        }

        /** The compositor sends a held key once; arrows and Tab go on by themselves, as in every other window. */
        private fun key(code: Int, symbol: Int, down: Boolean) {
            val again = down && linuxKeyCode(code, symbol) in LINUX_REPEATING
            repeating = if (again) code to symbol else repeating?.takeIf { it.first != code }
            if (again) repeatAt = System.nanoTime() + 450_000_000
            press(code, symbol, down)
        }

        private fun press(code: Int, symbol: Int, down: Boolean) {
            val key = linuxKeyCode(code, symbol)
            val char = linuxKeyChar(code, symbol, held and 1 != 0)
            if (key == java.awt.event.KeyEvent.VK_UNDEFINED && char == java.awt.event.KeyEvent.CHAR_UNDEFINED) return
            val e = KeyEvent(Key(key), if (down) KeyEventType.KeyDown else KeyEventType.KeyUp, if (char == java.awt.event.KeyEvent.CHAR_UNDEFINED) 0 else char.code,
                isCtrlPressed = held and 2 != 0, isMetaPressed = held and 8 != 0, isAltPressed = held and 4 != 0, isShiftPressed = held and 1 != 0, nativeEvent = null)
            preview(e) || scene.sendKeyEvent(e) || fallback(e)
        }

        fun draw() {
            if (!stale && !recomposer.hasPendingWork() && !scene.hasPendingMeasureOrLayout && !scene.hasPendingDraw) return
            val now = System.nanoTime()
            if (!stale && now - lastFrame < 14_000_000) return
            lastFrame = now; stale = false
            val into = canvas ?: return
            recomposer.performFrame(now)
            scene.measureAndLayout()
            into.clear(0)
            scene.draw(into.asComposeCanvas())
            native.ps_wayland_ui(ctx, Pointer(requireNotNull(bitmap?.peekPixels()).addr), width, height)
        }

        override fun close() { scene.close(); recomposer.close(); canvas?.close(); bitmap?.close(); canvas = null; bitmap = null }
    }
}

private val LINUX_REPEATING = setOf(java.awt.event.KeyEvent.VK_LEFT, java.awt.event.KeyEvent.VK_RIGHT, java.awt.event.KeyEvent.VK_UP, java.awt.event.KeyEvent.VK_DOWN, java.awt.event.KeyEvent.VK_TAB)

/** Keys without a letter, by what the system says they mean (X keysyms). */
private val LINUX_NAMED_KEYS = mapOf(
    0xff1b to java.awt.event.KeyEvent.VK_ESCAPE, 0xff08 to java.awt.event.KeyEvent.VK_BACK_SPACE, 0xff09 to java.awt.event.KeyEvent.VK_TAB, 0xfe20 to java.awt.event.KeyEvent.VK_TAB,
    0xff0d to java.awt.event.KeyEvent.VK_ENTER, 0xff8d to java.awt.event.KeyEvent.VK_ENTER, 0x20 to java.awt.event.KeyEvent.VK_SPACE, 0xffc8 to java.awt.event.KeyEvent.VK_F11,
    0xff50 to java.awt.event.KeyEvent.VK_HOME, 0xff51 to java.awt.event.KeyEvent.VK_LEFT, 0xff52 to java.awt.event.KeyEvent.VK_UP, 0xff53 to java.awt.event.KeyEvent.VK_RIGHT,
    0xff54 to java.awt.event.KeyEvent.VK_DOWN, 0xff55 to java.awt.event.KeyEvent.VK_PAGE_UP, 0xff56 to java.awt.event.KeyEvent.VK_PAGE_DOWN, 0xff57 to java.awt.event.KeyEvent.VK_END,
    0xff95 to java.awt.event.KeyEvent.VK_HOME, 0xff96 to java.awt.event.KeyEvent.VK_LEFT, 0xff97 to java.awt.event.KeyEvent.VK_UP, 0xff98 to java.awt.event.KeyEvent.VK_RIGHT,
    0xff99 to java.awt.event.KeyEvent.VK_DOWN, 0xff9a to java.awt.event.KeyEvent.VK_PAGE_UP, 0xff9b to java.awt.event.KeyEvent.VK_PAGE_DOWN, 0xff9c to java.awt.event.KeyEvent.VK_END
)

/** The same keys by their place on the board (evdev codes), for a system without the layout library. */
private val LINUX_FIXED_KEYS = mapOf(
    1 to 0xff1b, 14 to 0xff08, 15 to 0xff09, 28 to 0xff0d, 96 to 0xff8d, 57 to 0x20, 87 to 0xffc8, 102 to 0xff50, 103 to 0xff52, 104 to 0xff55,
    105 to 0xff51, 106 to 0xff53, 107 to 0xff57, 108 to 0xff54, 109 to 0xff56
)

/** What a US board has at each place, for a system without the layout library. */
private val LINUX_US_BOARD: Map<Int, Pair<Char, Char>> = buildMap {
    fun row(from: Int, plain: String, shifted: String) = plain.forEachIndexed { i, c -> put(from + i, c to shifted[i]) }
    row(2, "1234567890-=", "!@#$%^&*()_+")
    row(16, "qwertyuiop[]", "QWERTYUIOP{}")
    row(30, "asdfghjkl;'`", "ASDFGHJKL:\"~")
    row(43, "\\zxcvbnm,./", "|ZXCVBNM<>?")
}

/** The character a key types: the layout's own symbol when the system told us, else the US board's. */
internal fun linuxKeyChar(code: Int, symbol: Int, shift: Boolean): Char = when (symbol) {
    0 -> if (code == 57) ' ' else LINUX_US_BOARD[code]?.let { if (shift) it.second else it.first } ?: java.awt.event.KeyEvent.CHAR_UNDEFINED
    in 0x20..0x7E, in 0xA0..0xFF -> symbol.toChar()
    in 0xffb0..0xffb9 -> '0' + (symbol - 0xffb0)
    in 0x1000100..0x100FFFF -> (symbol - 0x1000000).toChar()
    else -> java.awt.event.KeyEvent.CHAR_UNDEFINED
}

/**
 * The AWT key for a Linux key, by what it means and not by where it sits: M is the key that types m, and an on-screen or
 * remote keyboard numbers its keys as it likes.
 */
internal fun linuxKeyCode(code: Int, symbol: Int): Int = LINUX_NAMED_KEYS[if (symbol != 0) symbol else LINUX_FIXED_KEYS[code] ?: 0] ?: when (val c = linuxKeyChar(code, symbol, false).lowercaseChar()) {
    in 'a'..'z', in '0'..'9' -> c.uppercaseChar().code
    '[', '{' -> java.awt.event.KeyEvent.VK_OPEN_BRACKET
    ']', '}' -> java.awt.event.KeyEvent.VK_CLOSE_BRACKET
    '/', '?' -> java.awt.event.KeyEvent.VK_SLASH
    ',', '<' -> java.awt.event.KeyEvent.VK_COMMA
    '.', '>' -> java.awt.event.KeyEvent.VK_PERIOD
    '-' -> java.awt.event.KeyEvent.VK_MINUS
    '=', '+' -> java.awt.event.KeyEvent.VK_EQUALS
    else -> java.awt.event.KeyEvent.VK_UNDEFINED
}

/** The player page in the film's own window, with that window's buttons, keys and moves around it. */
@Composable
internal fun LinuxPlayerContent(window: LinuxPlayerWindow, controller: DesktopController, probed: Boolean) {
    val state by controller.state.collectAsState()
    val menus = remember { DesktopMenuOwner() }
    var help by remember { mutableStateOf(false) }
    LaunchedEffect(help) { if (help) { withFrameNanos { }; withFrameNanos { }; runCatching { DesktopUiProbe.requestFocus["help-close"]?.requestFocus() } } }
    SideEffect {
        window.preview = preview@{ e ->
            if (e.type != KeyEventType.KeyDown) return@preview false
            DesktopInputMode.keyboard = true
            when {
                e.key == Key.F11 || e.key == Key.Enter && e.isAltPressed -> { window.toggleFullscreen(); true }
                e.key == Key.Escape && menus.escape() -> true
                e.key == Key.Escape && help -> { help = false; true }
                help -> e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)
                else -> PlayerKeyboard.handle(e) { help = true }
            }
        }
        window.fallback = fallback@{ e ->
            if (e.type != KeyEventType.KeyDown || help || e.key != Key.Escape) return@fallback false
            if (window.full) window.toggleFullscreen() else controller.back()
            true
        }
    }
    DesktopTheme {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * if (state.settings.largeInterface) 1.25f else 1f, density.fontScale),
            LocalScrollbarStyle provides desktopScrollbars(), LocalDesktopMenus provides menus, LocalModalOpen provides help, LocalProbed provides probed,
            LocalWindowEdges provides WindowEdges(buttons = WINDOW_BUTTONS)
        ) { DesktopHoverHost {
            BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) DesktopInputMode.keyboard = false } }) {
                PlayerPage(state, controller, window::toggleFullscreen, onMini = null, full = window.full, openHelp = { help = true }) { visible ->
                    Box(Modifier.fillMaxWidth().height(44.dp)) {
                        if (!window.full) Spacer(Modifier.matchParentSize().pointerInput(window) { detectDragGestures(onDragStart = { window.drag() }) { _, _ -> } }
                            .pointerInput(window) { detectTapGestures(onDoubleTap = { window.toggleMaximized() }) })
                        if (visible) Row(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            WindowButton(tr("Minimize"), DesktopGlyph.Minimize, onClick = window::minimize)
                            val resizeLabel = if (window.maximized) {
                                // For translators: restores a maximized window to its previous size.
                                tr("Restore")
                            } else {
                                tr("Maximize")
                            }
                            WindowButton(resizeLabel, DesktopGlyph.Maximize, onClick = window::toggleMaximized)
                            WindowButton(tr("Close"), DesktopGlyph.Close) { window.leave() }
                        }
                    }
                }
                if (help) DesktopShortcutsDialog(false, false, (maxHeight - 64.dp).coerceAtLeast(240.dp)) { help = false }
            }
        } }
    }
}
