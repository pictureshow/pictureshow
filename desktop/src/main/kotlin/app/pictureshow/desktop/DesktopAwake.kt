/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.tr
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.util.concurrent.TimeUnit

private interface Kernel32 : Library { fun SetThreadExecutionState(flags: Int): Int }
private interface IoKit : Library { fun IOPMAssertionCreateWithName(type: Pointer, level: Int, name: Pointer, id: IntByReference): Int; fun IOPMAssertionRelease(id: Int): Int }
private interface CoreFoundation : Library { fun CFStringCreateWithCString(allocator: Pointer?, text: String, encoding: Int): Pointer?; fun CFRelease(value: Pointer) }

/** Keeps the screen on and the computer awake while a film plays, and lets go when it is paused, ends or the app closes. */
internal class DesktopAwake {
    private var release: (() -> Unit)? = null

    @Synchronized fun hold(on: Boolean) {
        if (on == (release != null)) return
        if (!on) { runCatching { release?.invoke() }; release = null; return }
        release = runCatching { when {
            Platform.isWindows() -> windows()
            Platform.isMac() -> mac()
            Platform.isLinux() -> linux()
            else -> null
        } }.getOrElse { recordDesktopPlayerFailure("keep-awake", it); null } ?: {}
    }

    /** Windows ties the request to a thread, so one stands still for it. */
    private fun windows(): () -> Unit {
        val kernel = Native.load("kernel32", Kernel32::class.java)
        val thread = Thread({
            kernel.SetThreadExecutionState(0x80000003.toInt())
            try { Thread.sleep(Long.MAX_VALUE) } catch (_: InterruptedException) { } finally { kernel.SetThreadExecutionState(0x80000000.toInt()) }
        // Not shown: thread name.
        }, "Keep the screen on").apply { isDaemon = true; start() }
        return { thread.interrupt() }
    }

    private fun mac(): (() -> Unit)? {
        val foundation = Native.load("CoreFoundation", CoreFoundation::class.java)
        val power = Native.load("IOKit", IoKit::class.java)
        val type = foundation.CFStringCreateWithCString(null, "PreventUserIdleDisplaySleep", 0x08000100) ?: return null
        // For translators: shown by macOS as the reason the screen stays awake while video plays.
        val name = foundation.CFStringCreateWithCString(null, tr("Pictureshow is playing"), 0x08000100) ?: return null.also { foundation.CFRelease(type) }
        val id = IntByReference()
        val answer = power.IOPMAssertionCreateWithName(type, 255, name, id)
        foundation.CFRelease(type); foundation.CFRelease(name)
        return if (answer == 0) ({ power.IOPMAssertionRelease(id.value) }) else null
    }

    /** The desktop's own tool holds the request for as long as it runs: GNOME's first, then the one KDE and the rest listen to. */
    private fun linux(): (() -> Unit)? {
        val reason = tr("Playing")
        for (command in listOf(
            listOf("gnome-session-inhibit", "--app-id", "app.pictureshow.Pictureshow", "--reason", reason, "--inhibit", "idle", "--inhibit-only"),
            listOf("systemd-inhibit", "--what=idle:sleep", "--who=Pictureshow", "--why=$reason", "--mode=block", "sleep", "infinity")
        )) {
            val process = runCatching { ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull() ?: continue
            if (process.waitFor(400, TimeUnit.MILLISECONDS)) continue
            val hook = Thread { process.destroy() }
            Runtime.getRuntime().addShutdownHook(hook)
            return { process.destroy(); runCatching { Runtime.getRuntime().removeShutdownHook(hook) } }
        }
        return null
    }
}
