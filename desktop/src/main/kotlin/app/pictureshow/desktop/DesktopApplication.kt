/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import app.pictureshow.core.tr
import app.pictureshow.ui.PictureshowTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/** For the taskbar and Alt+Tab, each size drawn for itself. Without them Windows shows Java's own mascot. macOS takes the app's. */
private val desktopIcons: List<java.awt.Image> by lazy {
    listOf(16, 20, 24, 32, 40, 48, 64, 128, 256).map { size -> javax.imageio.ImageIO.read(DesktopController::class.java.getResource("/icon/$size.png")) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun desktopMain(args: Array<String>) {
    val smoke = args.firstOrNull() == "app-smoke"
    // Not shown: smoke CLI usage.
    if(smoke) require(args.size == 5) { "Usage: app-smoke SERVER USER PASSWORD EVIDENCE" }
    val mac = com.sun.jna.Platform.isMac()
    val claim = if (smoke || mac) null else DesktopOneWindow.claim(desktopDataDirectory()) ?: return
    // Disposable smoke confines the real UDP discovery implementation to its
    // owned loopback responder. Installed viewers retain normal LAN broadcast.
    val discoveryPort=if(smoke) System.getenv("PICTURESHOW_SMOKE_DISCOVERY_PORT")?.toInt() else null
    val discovery=if(discoveryPort!=null) app.pictureshow.core.JvmServerDiscovery(port=discoveryPort,targets={setOf(java.net.InetAddress.getByName("127.0.0.1"))}) else app.pictureshow.core.JvmServerDiscovery()
    // Before anything says a word.
    DesktopLanguage.load(runCatching { DesktopSettingsStore(File(desktopDataDirectory(), "settings.properties")).read().language }.getOrNull())
    val controller = DesktopController(discovery=discovery)
    val pictures = okhttp3.OkHttpClient.Builder().addInterceptor(pictureRetry).addInterceptor(DesktopWhoAnswers.interceptor).addNetworkInterceptor(DesktopWhoAnswers.interceptor).addNetworkInterceptor(ServerHeaders.interceptor).build()
    coil3.SingletonImageLoader.setSafe { context -> coil3.ImageLoader.Builder(context).components { addPictureLoading(pictures) { coil3.SingletonImageLoader.get(context).diskCache } }.diskCache { pictureDiskCache(desktopDataDirectory()) }.build() }
    DesktopInputMode.keyboard = false
    // macOS puts a window's menu bar in the screen menu bar, the platform's place for it.
    if(mac) System.setProperty("apple.laf.useScreenMenuBar", "true")
    application { CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides remember { goingOn(smoke) }) {
        val places = remember { DesktopWindowPlaces() }
        val opened = remember { if (smoke) null else openingPlace(places.read(), desktopScreens()) }
        val state = rememberWindowState(placement = if (opened?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating, width = (opened?.width ?: 1280).dp, height = (opened?.height ?: 800).dp,
            position = when {
                opened != null -> WindowPosition.Absolute(opened.x.dp, opened.y.dp)
                System.getenv("PICTURESHOW_SMOKE_WINDOW_X") != null -> WindowPosition.Absolute(System.getenv("PICTURESHOW_SMOKE_WINDOW_X").toInt().dp, (System.getenv("PICTURESHOW_SMOKE_WINDOW_Y") ?: "0").toInt().dp)
                else -> WindowPosition.PlatformDefault
            })
        var closing by remember { mutableStateOf(false) }
        var miniRestore by remember { mutableStateOf<java.awt.Rectangle?>(null) }
        var miniFit by remember { mutableStateOf<Dimension?>(null) }
        var full by remember { mutableStateOf(false) }
        var macChrome by remember { mutableStateOf(false) }
        val keys = remember { java.util.concurrent.atomic.AtomicReference<(androidx.compose.ui.input.key.KeyEvent) -> Boolean>({ false }) }
        val fallbackKeys = remember { java.util.concurrent.atomic.AtomicReference<(androidx.compose.ui.input.key.KeyEvent) -> Boolean>({ false }) }
        val viewer by controller.state.collectAsState()
        var restore by remember { mutableStateOf<java.awt.Rectangle?>(null) }
        var restoreMaximized by remember { mutableStateOf(false) }
        /** The window as it was before it was made as large as the screen. */
        var floating by remember { mutableStateOf(opened) }
        fun close(source: String = "window") {
            if(closing) return
            closing=true
            fun receipt(complete: Boolean) { if(smoke) java.io.File(args[4], "close-lifecycle.json").writeText("{\"source\":\"$source\",\"shutdownComplete\":$complete}\n") }
            receipt(false)
            Thread {
                runBlocking { controller.shutdown() }
                receipt(true)
                SwingUtilities.invokeLater { exitApplication() }
            }.start()
        }
        // Linux: the film has its own window (DesktopLinuxPlayer.kt) and this one steps aside for it, also over the short gap
        // between two episodes. It stays for the smoke run, which drives the player from here.
        val filmShows by LinuxPlayer.showing.collectAsState()
        var filmElsewhere by remember { mutableStateOf(false) }
        LaunchedEffect(filmShows, viewer.route, viewer.error) {
            if (filmShows) filmElsewhere = !smoke
            else {
                if (viewer.route == DesktopRoute.Player && viewer.error == null) delay(700)
                filmElsewhere = false
            }
        }
        DisposableEffect(controller) {
            LinuxPlayer.content = { LinuxPlayerContent(it, controller, probed = !smoke) }
            onDispose { LinuxPlayer.content = null }
        }
        Window(onCloseRequest={ close("window") },state=state,visible=!filmElsewhere,title="Pictureshow",undecorated=true,transparent=true,resizable=true,onPreviewKeyEvent={keys.get().invoke(it)},onKeyEvent={fallbackKeys.get().invoke(it)}) {
            val signedIn = viewer.account != null && viewer.route in DESKTOP_SIDEBAR_ROUTES
            if(mac) {
                // The app menu's Settings… item (⌘,) is the macOS convention; AppKit adds it once a handler exists.
                DisposableEffect(Unit) {
                    val desktop = java.awt.Desktop.getDesktop()
                    val supported = desktop.isSupported(java.awt.Desktop.Action.APP_PREFERENCES)
                    if(supported) desktop.setPreferencesHandler {
                        val s = controller.state.value
                        if(s.account != null && s.route in DESKTOP_SIDEBAR_ROUTES && s.route != DesktopRoute.Settings) controller.settings()
                    }
                    onDispose { if(supported) desktop.setPreferencesHandler(null) }
                }
                MenuBar {
                    Menu(tr("Account")) {
                        Item(tr("Switch Account…"), enabled = signedIn, onClick = controller::accounts)
                        Item(tr("Sign Out"), enabled = signedIn, onClick = controller::signOut)
                    }
                }
            }
            fun toggleMini() {
                val previous = miniRestore
                val mini = miniWindowSize(controller.filmAspect() ?: (16f / 9f))
                val bounds = previous ?: java.awt.Rectangle(window.x, window.y, mini.width, mini.height)
                miniFit = mini
                miniRestore = if (previous == null) java.awt.Rectangle(window.bounds) else null
                window.minimumSize = if (previous == null) Dimension(MINI_MIN, 100) else Dimension(WINDOW_MIN_WIDTH, WINDOW_MIN_HEIGHT)
                if (window.isAlwaysOnTopSupported) window.isAlwaysOnTop = previous == null
                state.placement = WindowPlacement.Floating
                state.position = WindowPosition.Absolute(bounds.x.dp, bounds.y.dp)
                state.size = DpSize(bounds.width.dp, bounds.height.dp)
            }
            LaunchedEffect(viewer.route) {
                if (viewer.route != DesktopRoute.Player && miniRestore != null) toggleMini()
            }
            // The system's own "make it large" button means the full window here.
            LaunchedEffect(state.placement) { if (miniRestore != null && state.placement != WindowPlacement.Floating) toggleMini() }
            // Another film, a zoom past black bars or a drag at the edge: the window takes the picture's shape again.
            val zoom = viewer.playback?.zoom
            LaunchedEffect(miniRestore == null, state.size, viewer.playback?.item?.id, viewer.playback?.ready, zoom?.zoomed, zoom?.band) {
                if (miniRestore == null) return@LaunchedEffect
                delay(200)
                val now = Dimension(state.size.width.value.roundToInt(), state.size.height.value.roundToInt())
                val fit = miniWindowSize(controller.filmAspect() ?: return@LaunchedEffect, now, miniFit)
                miniFit = fit
                if (fit != now) state.size = DpSize(fit.width.dp, fit.height.dp)
            }
            fun largest() { if (!full && miniRestore == null) state.placement = if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized }
            var framed by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { DesktopWindowsFrame.onMaximize = { SwingUtilities.invokeLater { largest() } } }
            // The film's own window comes with the film and takes the same corners.
            LaunchedEffect(viewer.playback?.ready, viewer.playback?.item?.id) { DesktopWindowsFrame.round() }
            // The next start opens where this one was left, not in full screen and not as the small window.
            LaunchedEffect(Unit) {
                if (smoke) return@LaunchedEffect
                snapshotFlow { if (full || miniRestore != null || state.isMinimized) null else Triple(state.placement, state.position, state.size) }.collectLatest { now ->
                    delay(400)
                    val (placement, position, size) = now ?: return@collectLatest
                    val at = DesktopWindowPlace(position.x.value.roundToInt(), position.y.value.roundToInt(), size.width.value.roundToInt(), size.height.value.roundToInt())
                    if (placement == WindowPlacement.Floating) floating = at
                    val kept = (floating ?: at).copy(maximized = placement == WindowPlacement.Maximized)
                    withContext(Dispatchers.IO) { places.keep(kept) }
                }
            }
            fun fullscreen() {
                if (miniRestore != null) { toggleMini(); return }
                val screen = window.graphicsConfiguration.bounds
                val bounds = if (!full) {
                    restoreMaximized = state.placement == WindowPlacement.Maximized
                    restore = java.awt.Rectangle(window.bounds)
                    screen
                } else restore ?: window.bounds
                full = !full
                DesktopWindowsFrame.fullscreen(full)
                if (!full && restoreMaximized) {
                    // Full screen was a size of its own: without this, leaving Maximized would go back to that one.
                    floating?.let { window.setBounds(it.x, it.y, it.width, it.height) }
                    window.extendedState = java.awt.Frame.MAXIMIZED_BOTH
                    state.placement = WindowPlacement.Maximized
                }
                else {
                    state.placement = WindowPlacement.Floating
                    state.position = WindowPosition.Absolute(bounds.x.dp, bounds.y.dp)
                    state.size = DpSize(bounds.width.dp, bounds.height.dp)
                }
                controller.fullscreen(full)
            }
            DisposableEffect(Unit) {
                claim?.held?.show = {
                    var up = false
                    // Asked on the window's own thread, so it can't begin to close in between.
                    SwingUtilities.invokeAndWait { if (!closing) {
                        up = true
                        if (window.extendedState and java.awt.Frame.ICONIFIED != 0) window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
                        // Windows may keep the front for whoever has it; above the others it is seen either way.
                        val above = window.isAlwaysOnTop
                        window.isAlwaysOnTop = true; window.toFront(); window.isAlwaysOnTop = above; window.requestFocus()
                    } }
                    up
                }
                claim?.held?.quit = { SwingUtilities.invokeLater { close("installer") } }
                onDispose { claim?.held?.show = { false } }
            }
            LaunchedEffect(Unit) {
                if(com.sun.jna.Platform.isMac()) java.awt.Desktop.getDesktop().requestForeground(true)
                window.minimumSize=Dimension(WINDOW_MIN_WIDTH,WINDOW_MIN_HEIGHT)
                if (com.sun.jna.Platform.isWindows()) framed = DesktopWindowsFrame.install(window)
                if(com.sun.jna.Platform.isMac()) {
                    macChrome = runCatching { configureDesktopMacChrome() }.getOrElse { recordDesktopPlayerFailure("window-chrome", it); false }
                    if(smoke) {
                        java.io.File(args[4]).mkdirs()
                        java.io.File(args[4], "window-chrome.json").writeText("{\"nativeMacChrome\":$macChrome}\n")
                    }
                }
                if (!mac) window.iconImages = desktopIcons
                controller.attachWindow(window)
                if (smoke) {
                    System.getenv("PICTURESHOW_SMOKE_WINDOWS_STORE")?.let { expected ->
                        val productId = controller.packagedSupporterStore()?.supporterProductId
                        check(productId == if (expected == "1") WINDOWS_SUPPORTER_PRODUCT else null) {
                            // Not shown: smoke check.
                            "Unexpected Windows Supporter provider for the installed package"
                        }
                    }
                }
                controller.start()
                // Stream E: remote target and Watch together. The smoke starts them too, on its own disposable server, so a
                // startup throw here (a missing Main dispatcher stopped the macOS app at launch, 2026-11-19) fails CI.
                controller.startTogether()
                if(smoke) Thread { runDesktopSmoke(controller,window,state,args.drop(1)) { close("smoke") } }.apply { name="desktop-ui-smoke";isDaemon=true;start() }
            }
            DisposableEffect(window) {
                val listener=object:WindowAdapter() {
                    override fun windowIconified(e:WindowEvent) { controller.outOfSight.value = true; controller.pauseForBackground() }
                    override fun windowDeiconified(e:WindowEvent) { controller.outOfSight.value = false }
                }
                window.addWindowListener(listener)
                val hiding = object : java.awt.desktop.AppHiddenListener {
                    override fun appHidden(e: java.awt.desktop.AppHiddenEvent) { controller.outOfSight.value = true }
                    override fun appUnhidden(e: java.awt.desktop.AppHiddenEvent) { controller.outOfSight.value = false }
                }
                val system = runCatching { java.awt.Desktop.getDesktop().takeIf { it.isSupported(java.awt.Desktop.Action.APP_EVENT_HIDDEN) } }.getOrNull()
                system?.addAppEventListener(hiding)
                onDispose { system?.removeAppEventListener(hiding); macChromeWindow = null; window.removeWindowListener(listener);controller.detachWindow() }
            }
            DesktopScreenRate(controller, window, full && viewer.route == DesktopRoute.Player && viewer.settings.playback.tuning.matchFrameRate)
            PictureshowTheme {
                DesktopApp(controller, ::fullscreen, full, { keys.set(it) }, macChrome,
                    onPlayerControls = { if (macChrome) runCatching { showDesktopMacChrome(it) } }, mini = miniRestore != null, filmElsewhere = filmElsewhere, onMini = { if (full) fullscreen() else toggleMini() }, windowFallbackKeys = { fallbackKeys.set(it) }, macShortcuts = mac,
                    chrome = { content -> WindowTopLine(framed, ::largest) { content() } },
                    windowControls = {
                        if (!macChrome) {
                            WindowButton(tr("Minimize"), DesktopGlyph.Minimize) { state.isMinimized = true }
                            val isLargest = state.placement == WindowPlacement.Maximized
                            DisposableEffect(Unit) { onDispose { DesktopWindowsFrame.maximizeButton = null } }
                            val resizeLabel = if (isLargest) {
                                // For translators: restores a maximized window to its previous size.
                                tr("Restore")
                            } else {
                                tr("Maximize")
                            }
                            WindowButton(resizeLabel, DesktopGlyph.Maximize, Modifier.onGloballyPositioned { DesktopWindowsFrame.maximizeButton = it.boundsInWindow() }, DesktopWindowsFrame.overMaximize) { largest() }
                            WindowButton(tr("Close"), DesktopGlyph.Close) { close("window-button") }
                        }
                    })
            }
        }
    } }
}

/** The window's top line: a drag moves the window and a double click makes it large, as on any other. */
@Composable
private fun androidx.compose.ui.window.WindowScope.WindowTopLine(native: Boolean, onLargest: () -> Unit, content: @Composable () -> Unit) {
    val largest by rememberUpdatedState(onLargest)
    val hold = Modifier.fillMaxWidth().pointerInput(native) {
        var last = 0L
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            if (down.uptimeMillis - last < viewConfiguration.doubleTapTimeoutMillis) {
                last = 0L
                if (waitForUpOrCancellation() != null) largest()
                return@awaitEachGesture
            }
            last = down.uptimeMillis
            if (native && awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } != null) { last = 0L; DesktopWindowsFrame.move() }
        }
    }
    if (native) Box(hold) { content() } else WindowDraggableArea(hold) { content() }
}

private interface DesktopMacChrome : com.sun.jna.Library {
    fun ps_window_find(title: String): com.sun.jna.Pointer?
    fun ps_window_desktop_chrome(window: com.sun.jna.Pointer): Int
    fun ps_window_chrome_visible(window: com.sun.jna.Pointer, visible: Int)
    fun ps_window_info(window: com.sun.jna.Pointer): String
}
private val macChromeBridge by lazy {
    val layer = System.getenv("SPIKE_LAYER_BRIDGE") ?: System.getProperty("spike.layer.bridge")
    val path = layer?.let { java.io.File(java.io.File(it).parentFile, "libpictureshow_window.dylib").absolutePath } ?: "pictureshow_window"
    com.sun.jna.Native.load(path, DesktopMacChrome::class.java)
}
private var macChromeWindow: com.sun.jna.Pointer? = null
private fun configureDesktopMacChrome(): Boolean {
    macChromeWindow = macChromeBridge.ps_window_find("Pictureshow")
    return macChromeWindow?.let { macChromeBridge.ps_window_desktop_chrome(it) == 1 } ?: false
}
/** The three window buttons leave the picture with the player's controls. */
private fun showDesktopMacChrome(visible: Boolean) { macChromeWindow?.let { macChromeBridge.ps_window_chrome_visible(it, if (visible) 1 else 0) } }

@Composable
internal fun WindowButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, over: Boolean = false, onClick: () -> Unit) =
    IconButton(onClick, modifier.controlFocus().size(44.dp).background(if (over) veil(.10f) else androidx.compose.ui.graphics.Color.Transparent, androidx.compose.foundation.shape.CircleShape)) { Icon(icon, label, Modifier.size(20.dp), tint = veil(.84f)) }

internal fun recordDesktopMacChrome(file: java.io.File, window: java.awt.Window) {
    val layer = System.getenv("SPIKE_LAYER_BRIDGE") ?: System.getProperty("spike.layer.bridge") ?: return
    val path = java.io.File(java.io.File(layer).parentFile, "libpictureshow_window.dylib").absolutePath
    val bridge = com.sun.jna.Native.load(path, DesktopMacChrome::class.java)
    bridge.ps_window_find((window as? java.awt.Frame)?.title ?: "Pictureshow")?.let { file.writeText(bridge.ps_window_info(it)) }
}
