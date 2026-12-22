/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import com.sun.jna.*
import com.sun.jna.ptr.DoubleByReference
import java.awt.Window
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class MusicPanelInfo(
    val title: String, val artist: String, val album: String, val artPath: String,
    val duration: Double, val position: Double, val playing: Boolean, val canPrevious: Boolean, val canNext: Boolean,
    val trackKey: String = "", val volume: Int = 100
)
internal data class MusicPanelEvent(val code: Int, val seconds: Double = 0.0)
internal interface MusicPanel {
    fun publish(info: MusicPanelInfo): Boolean
    fun poll(): MusicPanelEvent?
    fun clear()
}

private interface NativeTransport : Library {
    fun ps_music_publish(window: Pointer?, title: String, artist: String, album: String, path: String,
        duration: Double, position: Double, playing: Int, previous: Int, next: Int): Int
    fun ps_music_poll(seconds: DoubleByReference): Int
    fun ps_music_clear()
}

private class NativeMusicPanel(window: Window) : MusicPanel {
    private val handle = if (Platform.isWindows()) Native.getWindowPointer(window) else null
    private val bridge = Native.load(if (Platform.isWindows())
        System.getProperty("pictureshow.windows.music.library", "pictureshow_music")
    else {
        val layer = System.getenv("SPIKE_LAYER_BRIDGE") ?: System.getProperty("spike.layer.bridge")
        System.getenv("SPIKE_WINDOW_BRIDGE") ?: System.getProperty("spike.window.bridge") ?: layer?.let { File(File(it).parentFile, "libpictureshow_window.dylib").absolutePath } ?: "pictureshow_window"
    }, NativeTransport::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    private fun Boolean.bit() = if (this) 1 else 0
    override fun publish(info: MusicPanelInfo) = with(info) {
        bridge.ps_music_publish(handle, title, artist, album, artPath, duration, position, playing.bit(),
            canPrevious.bit(), canNext.bit()) != 0
    }
    override fun poll(): MusicPanelEvent? {
        val seconds = DoubleByReference()
        val code = bridge.ps_music_poll(seconds)
        return if (code > 0) MusicPanelEvent(code, seconds.value) else null
    }
    override fun clear() = bridge.ps_music_clear()
}

internal fun DesktopMusicUi.panelInfo(art: String): MusicPanelInfo? {
    if (!outputActive || account == null) return null
    val row = current ?: return null
    return MusicPanelInfo(row.track.title, row.track.artist.orEmpty(), row.track.album.orEmpty(), art,
        (durationMs ?: 0L) / 1000.0, positionMs / 1000.0, isPlaying, true, upNext.isNotEmpty() || repeat == "all",
        row.entry, volume)
}

/** Single thread for native registration, updates and teardown. Network reads never block key delivery. */
internal class DesktopMusicPanel(private val music: DesktopMusic, private val directory: File) {
    @Volatile var registered = false
        private set
    private var job: Job? = null

    fun attach(window: Window, scope: CoroutineScope) {
        if (job != null) return
        val worker = Executors.newSingleThreadExecutor { Thread(it, "Music controls").apply { isDaemon = true } }
            .asCoroutineDispatcher()
        job = scope.launch(worker) {
            try {
                var panel: MusicPanel? = null
                var serial = 0L
                music.state.map { ui ->
                    ui.current?.takeIf { ui.outputActive }?.let { ui.account?.let { a -> a to it } }
                }.distinctUntilChanged().collectLatest { selection ->
                        val (owner, row) = selection ?: return@collectLatest
                        val api = panel ?: (if (Platform.isLinux()) LinuxMpris() else NativeMusicPanel(window)).also { panel = it }
                        val file = File(directory, "cover-${java.util.UUID.randomUUID()}.jpg")
                        try {
                            coroutineScope {
                                var art = ""
                                launch(Dispatchers.IO) {
                                    if (copyCover(owner, row.track.artUrl, file)) withContext(worker) { art = file.absolutePath }
                                }
                                var last: MusicPanelInfo? = null
                                while (isActive) {
                                    val ui = music.state.value
                                    if (ui.account != owner || ui.current != row) break
                                    val info = ui.panelInfo(art) ?: break
                                    if (last == null || info.copy(position = last.position) != last ||
                                        kotlin.math.abs(last.position - info.position) >= 0.9) {
                                        registered = api.publish(info)
                                        if (!registered) break
                                        last = info
                                    }
                                    val event = api.poll()
                                    if (event != null && music.acceptKey("panel-${serial++}")) music.dispatchPanelEvent(event, ui)
                                    delay(100)
                                }
                            }
                        } finally {
                            registered = false
                            file.delete()
                            api.clear()
                        }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: LinkageError) { /* Development builds may lack the platform bridge. */ }
            catch (_: Exception) { /* An unavailable desktop session must not stop local playback. */ }
            finally { registered = false; worker.close() }
        }
    }

    suspend fun shutdown() { job?.cancelAndJoin() }

    // The panel gets a short-lived private copy, never a server URL, a token or an arbitrary local file.
    private fun copyCover(owner: Account, url: String?, file: File): Boolean {
        if (url == null) return false
        return runCatching {
            val bytes = if (url.startsWith("file:")) {
                val art = File(URI(url)).canonicalFile
                require(art.toPath().startsWith(directory.parentFile.canonicalFile.toPath()))
                art.inputStream().use { it.readNBytes(4_194_305) }
            } else {
                require(url.startsWith(owner.server.url.trimEnd('/') + "/Items/"))
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 2500
                connection.readTimeout = 3500
                try {
                    require(connection.responseCode == 200)
                    connection.inputStream.use { it.readNBytes(4_194_305) }
                } finally { connection.disconnect() }
            }
            require(bytes.size in 1..4_194_304)
            atomicPrivateWrite(file, bytes)
            true
        }.getOrDefault(false)
    }
}

internal fun DesktopMusic.dispatchPanelEvent(event: MusicPanelEvent, ui: DesktopMusicUi) {
    if (state.value.account != ui.account || state.value.current != ui.current || !state.value.outputActive) return
    when (event.code) {
        1 -> play()
        2 -> pause()
        3 -> toggle()
        4 -> previous()
        5 -> next()
        6, 8 -> if (event.seconds.isFinite()) {
            val position = (if (event.code == 8) ui.positionMs else 0L) + (event.seconds * 1000).toLong()
            seekTo(position.coerceIn(0, ui.durationMs ?: Long.MAX_VALUE))
        }
        7 -> stop()
        9 -> setVolume(event.seconds.toInt().coerceIn(0, 100))
    }
}
