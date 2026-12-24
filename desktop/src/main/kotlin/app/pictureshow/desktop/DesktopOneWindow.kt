/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import kotlin.concurrent.thread

/**
 * One Pictureshow for one data folder: two would write over each other's accounts and downloads. Whoever starts it again
 * gets the window that is already open. macOS sees to this itself.
 */
internal class DesktopOneWindow private constructor(private val file: RandomAccessFile, private val lock: FileLock, private val door: ServerSocket) : AutoCloseable {
    /** Brings the window up, or says false because it is about to close. */
    @Volatile var show: () -> Boolean = { true }

    private fun listen() = thread(isDaemon = true, name = "one-window") {
        while (!door.isClosed) runCatching {
            door.accept().use { if (show()) it.getOutputStream().write(SHOWN) }
        }
    }

    override fun close() { runCatching { door.close() }; runCatching { lock.release() }; runCatching { file.close() } }

    companion object {
        private const val SHOWN = 1

        /**
         * The claim on [directory], or null when an open window has come up instead. One that is closing is waited for.
         * [patienceMs] later, or where files can't be locked, the app opens all the same: [Claim.held] is null then.
         */
        fun claim(directory: File, patienceMs: Long = 20_000): Claim? {
            val until = System.nanoTime() + patienceMs * 1_000_000
            directory.mkdirs()
            val port = File(directory, "window.port")
            while (true) {
                val held = try { take(File(directory, "window.lock"), port) } catch (_: Exception) { return Claim(null) }
                if (held != null) return Claim(held)
                if (ask(port)) return null
                if (System.nanoTime() > until) return Claim(null)
                Thread.sleep(150)
            }
        }

        private fun take(at: File, port: File): DesktopOneWindow? {
            val file = RandomAccessFile(at, "rw")
            var kept = false
            try {
                val lock = try { file.channel.tryLock() } catch (_: OverlappingFileLockException) { null } ?: return null
                val door = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
                try { port.writeText(door.localPort.toString()) } catch (e: Exception) { runCatching { door.close() }; throw e }
                return DesktopOneWindow(file, lock, door).also { it.listen(); kept = true }
            } finally { if (!kept) runCatching { file.close() } }
        }

        private fun ask(port: File): Boolean = runCatching {
            // Windows lets only the program the viewer just started hand the front to another.
            if (Platform.isWindows()) runCatching { Native.load("user32", Foreground::class.java).AllowSetForegroundWindow(-1) }
            Socket().use {
                it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port.readText().trim().toInt()), 1000)
                it.soTimeout = 3000
                it.getInputStream().read() == SHOWN
            }
        }.getOrDefault(false)
    }

    internal class Claim(val held: DesktopOneWindow?)
    private interface Foreground : StdCallLibrary { fun AllowSetForegroundWindow(process: Int): Boolean }
}
