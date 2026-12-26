/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.io.File
import kotlin.math.abs

private const val ROOT = "org.mpris.MediaPlayer2"
private const val PLAYER = "$ROOT.Player"
private const val APP = "app.pictureshow.Pictureshow"
private const val PATH = "/org/mpris/MediaPlayer2"
private const val BUS = "org.freedesktop.DBus"
private const val PROPERTIES = "$BUS.Properties"

// Not shown: D-Bus MPRIS2 introspection XML.
private val interfaces = """
    <node>
      <interface name="$ROOT">
        <method name="Raise"/><method name="Quit"/>
        <property name="CanQuit" type="b" access="read"/>
        <property name="CanRaise" type="b" access="read"/>
        <property name="HasTrackList" type="b" access="read"/>
        <property name="Identity" type="s" access="read"/>
        <property name="DesktopEntry" type="s" access="read"/>
        <property name="SupportedUriSchemes" type="as" access="read"/>
        <property name="SupportedMimeTypes" type="as" access="read"/>
      </interface>
      <interface name="$PLAYER">
        <method name="Play"/><method name="Pause"/><method name="PlayPause"/>
        <method name="Previous"/><method name="Next"/><method name="Stop"/>
        <method name="Seek"><arg type="x" direction="in"/></method>
        <method name="SetPosition"><arg type="o" direction="in"/><arg type="x" direction="in"/></method>
        <signal name="Seeked"><arg type="x"/></signal>
        <property name="PlaybackStatus" type="s" access="read"/>
        <property name="Rate" type="d" access="readwrite"/>
        <property name="MinimumRate" type="d" access="read"/>
        <property name="MaximumRate" type="d" access="read"/>
        <property name="Volume" type="d" access="readwrite"/>
        <property name="Metadata" type="a{sv}" access="read"/>
        <property name="Position" type="x" access="read"/>
        <property name="CanGoNext" type="b" access="read"/>
        <property name="CanGoPrevious" type="b" access="read"/>
        <property name="CanPlay" type="b" access="read"/>
        <property name="CanPause" type="b" access="read"/>
        <property name="CanSeek" type="b" access="read"/>
        <property name="CanControl" type="b" access="read"/>
      </interface>
    </node>
""".trimIndent()

/** A private GIO connection. Only the panel worker dispatches the associated GLib context. */
internal class LinuxMpris : MusicPanel {
    private val gio by lazy {
        Native.load("libgio-2.0.so.0", Gio::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    }
    private val pending = ArrayDeque<MusicPanelEvent>()
    private var context: Pointer? = null
    private var connection: Pointer? = null
    private val registrations = mutableListOf<Int>()
    private var info: MusicPanelInfo? = null
    private var track = 0L
    private val trackPath get() = "$PATH/track/$track"
    private var updated = 0L

    // Keep strong references to the callbacks as long as GIO has their function pointers.
    private val method = Method { _, _, _, _, name, args, invocation, _ ->
        info?.let { current ->
            when (name) {
                "Play" -> enqueue(1)
                "Pause" -> enqueue(2)
                "PlayPause" -> enqueue(3)
                "Previous" -> if (current.canPrevious) enqueue(4)
                "Next" -> if (current.canNext) enqueue(5)
                "SetPosition" -> if (child(args, 0) { gio.g_variant_get_string(it, null) } == trackPath) {
                    val seconds = child(args, 1, gio::g_variant_get_int64) / 1e6
                    if (seconds in 0.0..current.duration) enqueue(6, seconds)
                }
                "Stop" -> enqueue(7)
                "Seek" -> if (current.duration > 0) enqueue(8, child(args, 0, gio::g_variant_get_int64) / 1e6)
            }
        }
        gio.g_dbus_method_invocation_return_value(invocation, null)
    }
    private val getter = Getter { _, _, _, _, name, _, _ -> property(name) }
    private val setter = Setter { _, _, _, _, name, value, _, _ ->
        val number = gio.g_variant_get_double(value)
        if (name == "Volume" && number.isFinite()) enqueue(9, number.coerceIn(0.0, 1.0) * 100)
        if (name == "Rate" && number == 0.0) enqueue(2)
        1
    }
    // GDBusInterfaceVTable contains three function pointers followed by eight reserved slots.
    private val vtable by lazy {
        Memory(11L * Native.POINTER_SIZE).apply {
            clear()
            listOf(method, getter, setter).forEachIndexed { i, callback ->
                setPointer(i.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(callback))
            }
        }
    }

    private fun enqueue(code: Int, seconds: Double = 0.0) {
        if (pending.size < 64) pending.addLast(MusicPanelEvent(code, seconds))
    }

    override fun poll(): MusicPanelEvent? {
        context?.let { ctx ->
            for (i in 0 until 32) if (gio.g_main_context_iteration(ctx, 0) == 0) break
        }
        return pending.removeFirstOrNull()
    }

    override fun publish(info: MusicPanelInfo): Boolean {
        if (connection?.let { gio.g_dbus_connection_is_closed(it) != 0 } == true) clear()
        val old = this.info
        val now = System.nanoTime()
        val changed = old == null || old.trackKey != info.trackKey
        if (changed) track++
        val sought = !changed && abs(info.position - position(old, now)) > 0.5
        this.info = info
        updated = now
        if (connection == null) {
            val ready = try { register() } catch (_: LinkageError) { false }
            if (!ready) clear()
            return ready
        }
        if (changed || old.copy(position = info.position) != info) {
            // Not shown: MPRIS2 property names.
            val names = listOf("Metadata", "PlaybackStatus", "Volume", "CanGoNext", "CanGoPrevious", "CanSeek")
            signal(PROPERTIES, "PropertiesChanged", string(PLAYER), dictionary(names.associateWith(::property)), strings())
        }
        // Not shown: MPRIS2 signal name.
        if (sought) signal(PLAYER, "Seeked", micros(info.position))
        return true
    }

    private fun register(): Boolean {
        val bus = gio.g_dbus_address_get_for_bus_sync(2, null, null) ?: return false // G_BUS_TYPE_SESSION
        val conn = try {
            // AUTHENTICATION_CLIENT | MESSAGE_BUS_CONNECTION. Never close the shared connection used by other libraries.
            gio.g_dbus_connection_new_for_address_sync(bus, 1 or 8, null, null, null)
        } finally { gio.g_free(bus) } ?: return false
        connection = conn
        val ctx = gio.g_main_context_new()
        context = ctx
        val node = gio.g_dbus_node_info_new_for_xml(interfaces, null) ?: return false
        gio.g_main_context_push_thread_default(ctx)
        try {
            for (name in listOf(ROOT, PLAYER)) {
                val iface = gio.g_dbus_node_info_lookup_interface(node, name)
                val id = gio.g_dbus_connection_register_object(conn, PATH, iface, vtable, null, null, null)
                if (id == 0) return false
                registrations.add(id)
            }
        } finally {
            gio.g_main_context_pop_thread_default(ctx)
            gio.g_dbus_node_info_unref(node)
        }
        // DO_NOT_QUEUE. An existing player keeps its controls if another instance starts.
        val reply = gio.g_dbus_connection_call_sync(conn, BUS, "/org/freedesktop/DBus", BUS, "RequestName",
            tuple(string("$ROOT.$APP"), gio.g_variant_new_uint32(4)), null, 0, 1500, null, null) ?: return false
        return try { child(reply, 0, gio::g_variant_get_uint32) == 1 } finally { gio.g_variant_unref(reply) }
    }

    override fun clear() {
        connection?.let { conn ->
            registrations.forEach { gio.g_dbus_connection_unregister_object(conn, it) }
            registrations.clear()
            gio.g_dbus_connection_close_sync(conn, null, null)
            gio.g_object_unref(conn)
        }
        connection = null
        context?.let { gio.g_main_context_unref(it) }
        context = null
        info = null
        pending.clear()
    }

    private fun position(s: MusicPanelInfo, now: Long): Double =
        (s.position + if (s.playing) (now - updated) / 1e9 else 0.0).coerceAtMost(s.duration)

    private fun property(name: String): Pointer {
        val s = checkNotNull(info)
        return when (name) {
            "Identity" -> string("Pictureshow")
            "DesktopEntry" -> string(APP)
            "SupportedUriSchemes", "SupportedMimeTypes" -> strings()
            // Not shown: MPRIS2 PlaybackStatus values.
            "PlaybackStatus" -> string(if (s.playing) "Playing" else "Paused")
            // Not shown: MPRIS2 property names.
            "Rate", "MinimumRate", "MaximumRate" -> gio.g_variant_new_double(1.0)
            "Volume" -> gio.g_variant_new_double(s.volume / 100.0)
            "Position" -> micros(position(s, System.nanoTime()))
            "Metadata" -> dictionary(buildMap {
                put("mpris:trackid", gio.g_variant_new_object_path(trackPath))
                put("mpris:length", micros(s.duration))
                put("xesam:title", string(s.title))
                put("xesam:artist", strings(s.artist))
                put("xesam:album", string(s.album))
                if (s.artPath.isNotEmpty()) put("mpris:artUrl", string(File(s.artPath).toURI().toASCIIString()))
            })
            "CanGoNext" -> bool(s.canNext)
            "CanGoPrevious" -> bool(s.canPrevious)
            "CanSeek" -> bool(s.duration > 0)
            "CanPlay", "CanPause", "CanControl" -> bool(true)
            else -> bool(false)
        }
    }

    // Typed constructors keep metadata out of variant format strings. Each container sinks its floating children.
    private fun bool(value: Boolean) = gio.g_variant_new_boolean(if (value) 1 else 0)
    private fun micros(seconds: Double) = gio.g_variant_new_int64((seconds * 1e6).toLong())
    private fun string(value: String) = gio.g_variant_new_string(value)
    private fun strings(vararg values: String) = gio.g_variant_new_strv(values, NativeLong(values.size.toLong()))
    private fun tuple(vararg values: Pointer) = gio.g_variant_new_tuple(values, NativeLong(values.size.toLong()))
    private fun dictionary(values: Map<String, Pointer>): Pointer {
        val entries = values.map { (key, value) -> gio.g_variant_new_dict_entry(string(key), gio.g_variant_new_variant(value)) }
        return gio.g_variant_new_array(null, entries.toTypedArray(), NativeLong(entries.size.toLong()))
    }
    private fun signal(iface: String, name: String, vararg args: Pointer) {
        gio.g_dbus_connection_emit_signal(checkNotNull(connection), null, PATH, iface, name, tuple(*args), null)
    }
    private fun <T> child(args: Pointer, index: Int, read: (Pointer) -> T): T {
        val value = gio.g_variant_get_child_value(args, NativeLong(index.toLong()))
        return try { read(value) } finally { gio.g_variant_unref(value) }
    }
}

private fun interface Method : Callback {
    fun invoke(conn: Pointer, sender: Pointer, path: Pointer, iface: Pointer, name: String, args: Pointer, call: Pointer, data: Pointer?)
}
private fun interface Getter : Callback {
    fun invoke(conn: Pointer, sender: Pointer, path: Pointer, iface: Pointer, name: String, error: Pointer?, data: Pointer?): Pointer
}
private fun interface Setter : Callback {
    fun invoke(conn: Pointer, sender: Pointer, path: Pointer, iface: Pointer, name: String, value: Pointer, error: Pointer?, data: Pointer?): Int
}

private interface Gio : Library {
    fun g_dbus_address_get_for_bus_sync(type: Int, cancel: Pointer?, error: Pointer?): Pointer?
    fun g_free(value: Pointer)
    fun g_dbus_connection_new_for_address_sync(address: Pointer, flags: Int, auth: Pointer?, cancel: Pointer?, error: Pointer?): Pointer?
    fun g_dbus_connection_call_sync(conn: Pointer, destination: String, path: String, iface: String, method: String,
        args: Pointer, replyType: Pointer?, flags: Int, timeout: Int, cancel: Pointer?, error: Pointer?): Pointer?
    fun g_dbus_connection_register_object(conn: Pointer, path: String, iface: Pointer, vtable: Pointer,
        data: Pointer?, destroy: Pointer?, error: Pointer?): Int
    fun g_dbus_connection_unregister_object(conn: Pointer, id: Int): Int
    fun g_dbus_connection_is_closed(conn: Pointer): Int
    fun g_dbus_connection_close_sync(conn: Pointer, cancel: Pointer?, error: Pointer?): Int
    fun g_dbus_connection_emit_signal(conn: Pointer, destination: Pointer?, path: String, iface: String,
        name: String, args: Pointer, error: Pointer?): Int
    fun g_dbus_node_info_new_for_xml(xml: String, error: Pointer?): Pointer?
    fun g_dbus_node_info_lookup_interface(node: Pointer, name: String): Pointer
    fun g_dbus_node_info_unref(node: Pointer)
    fun g_dbus_method_invocation_return_value(call: Pointer, result: Pointer?)
    fun g_main_context_new(): Pointer
    fun g_main_context_push_thread_default(ctx: Pointer)
    fun g_main_context_pop_thread_default(ctx: Pointer)
    fun g_main_context_iteration(ctx: Pointer, block: Int): Int
    fun g_main_context_unref(ctx: Pointer)
    fun g_object_unref(obj: Pointer)
    fun g_variant_new_object_path(value: String): Pointer
    fun g_variant_new_string(value: String): Pointer
    fun g_variant_new_boolean(value: Int): Pointer
    fun g_variant_new_double(value: Double): Pointer
    fun g_variant_new_int64(value: Long): Pointer
    fun g_variant_new_uint32(value: Int): Pointer
    fun g_variant_new_strv(values: Array<out String>, count: NativeLong): Pointer
    fun g_variant_new_tuple(values: Array<out Pointer>, count: NativeLong): Pointer
    fun g_variant_new_array(type: Pointer?, values: Array<Pointer>, count: NativeLong): Pointer
    fun g_variant_new_dict_entry(key: Pointer, value: Pointer): Pointer
    fun g_variant_new_variant(value: Pointer): Pointer
    fun g_variant_get_child_value(value: Pointer, index: NativeLong): Pointer
    fun g_variant_get_string(value: Pointer, length: Pointer?): String
    fun g_variant_get_int64(value: Pointer): Long
    fun g_variant_get_uint32(value: Pointer): Int
    fun g_variant_get_double(value: Pointer): Double
    fun g_variant_unref(value: Pointer)
}
