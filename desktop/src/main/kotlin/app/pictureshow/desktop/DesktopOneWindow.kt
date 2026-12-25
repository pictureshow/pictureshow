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
    /** Closes the app the way its own close button does, so a film's place is saved. */
    @Volatile var quit: () -> Unit = {}

    private fun listen() = thread(isDaemon = true, name = "one-window") {
        while (!door.isClosed) runCatching {
            door.accept().use {
                it.soTimeout = 2000
                if (it.getInputStream().read() == QUIT) quit() else if (show()) it.getOutputStream().write(SHOWN)
            }
        }
    }

    override fun close() { runCatching { door.close() }; runCatching { lock.release() }; runCatching { file.close() } }

    companion object {
        private const val SHOWN = 1
        private const val SHOW = 1
        private const val QUIT = 2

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

        /** The installer's request before it replaces or removes the program's files: returns once no window is open on [directory]. */
        fun closeOpen(directory: File, patienceMs: Long = 12_000): Boolean {
            val lock = File(directory, "window.lock")
            if (!lock.isFile) return true
            val until = System.nanoTime() + patienceMs * 1_000_000
            while (true) {
                val free = runCatching { RandomAccessFile(lock, "rw").use { file -> file.channel.tryLock()?.use { true } ?: false } }.getOrDefault(false)
                // The process lets go of its files a moment after its window.
                if (free) { Thread.sleep(1_500); return true }
                if (System.nanoTime() > until) return false
                runCatching { knock(File(directory, "window.port"), QUIT).close() }
                Thread.sleep(300)
            }
        }

        private fun knock(port: File, word: Int): Socket = Socket().also {
            it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port.readText().trim().toInt()), 1000)
            it.soTimeout = 3000
            it.getOutputStream().write(word)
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
            knock(port, SHOW).use { it.getInputStream().read() == SHOWN }
        }.getOrDefault(false)
    }

    internal class Claim(val held: DesktopOneWindow?)
    private interface Foreground : StdCallLibrary { fun AllowSetForegroundWindow(process: Int): Boolean }
}
