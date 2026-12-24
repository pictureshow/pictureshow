/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.LumaFrame
import com.sun.jna.*
import com.sun.jna.ptr.PointerByReference
import java.io.File

interface MpvApi : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_node(ctx: Pointer, args: Pointer, result: Pointer): Int
    fun mpv_free_node_contents(node: Pointer)
    fun mpv_free(p: Pointer)
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_error_string(error: Int): String
    fun mpv_render_context_create(out: PointerByReference, ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_free(ctx: Pointer)
}

// Struct arrays are passed as contiguous native memory (including the INVALID terminator).
@Structure.FieldOrder("type", "data")
class RenderParam : Structure() {
    @JvmField var type = 0
    @JvmField var data: Pointer? = null
}
fun renderParams(vararg values: Pair<Int, Pointer>): Array<RenderParam> {
    @Suppress("UNCHECKED_CAST")
    val array = RenderParam().toArray(values.size + 1) as Array<RenderParam>
    values.forEachIndexed { i, (type, ptr) -> array[i].type = type; array[i].data = ptr }
    array.forEach { it.write() }
    return array
}
fun intMemory(value: Int) = Memory(4).apply { setInt(0, value) }
fun cString(value: String) = Memory((value.toByteArray().size + 1).toLong()).apply { setString(0, value) }

private const val MPV_FORMAT_STRING = 1
private const val MPV_FORMAT_INT64 = 4
private const val MPV_FORMAT_NODE_ARRAY = 7
private const val MPV_FORMAT_NODE_MAP = 8
private const val MPV_FORMAT_BYTE_ARRAY = 9

/**
 * The source points one output cell of [size] samples, cell [i] of [count] over [total] source pixels: up to 4
 * distinct ones spread evenly, -1 for an unused slot (a cell smaller than 4 pixels).
 */
private fun cellPoints(total: Int, count: Int, i: Int, into: IntArray, at: Int) {
    val start = (i.toLong() * total / count).toInt()
    val end = maxOf(start + 1, ((i + 1).toLong() * total / count).toInt()).coerceAtMost(total)
    val n = minOf(4, end - start)
    for (k in 0 until 4) into[at + k] = if (k < n) (start + (end - start) * k / n).coerceAtMost(total - 1) else -1
}

/** The rows a [shrinkToLuma] of an [h]-row picture to [height] rows reads: 4 slots per output row, -1 unused. */
internal fun lumaSourceRows(h: Int, height: Int): IntArray = IntArray(height * 4).also { rows -> for (y in 0 until height) cellPoints(h, height, y, rows, y * 4) }

/**
 * Box-averages copied rows of a 4-byte-per-pixel picture [w] pixels wide down to [width] x [height] grey (BT.601
 * weights, as Android's copy). [rows] holds the bytes of [lumaSourceRows], in order (empty for an unused slot). Each
 * output pixel averages up to 4 x 4 distinct points of its source cell, each counted once, so a 4K frame costs what
 * a small one does and a small cell is averaged exactly.
 */
internal fun shrinkToLuma(rows: Array<ByteArray>, w: Int, r: Int, g: Int, b: Int, width: Int, height: Int): LumaFrame {
    val luma = IntArray(width * height)
    val xs = IntArray(width * 4).also { for (x in 0 until width) cellPoints(w, width, x, it, x * 4) }
    for (y in 0 until height) {
        for (x in 0 until width) {
            var sum = 0L
            var count = 0
            for (j in 0 until 4) {
                val row = rows[y * 4 + j]
                if (row.isEmpty()) continue
                for (k in 0 until 4) {
                    val px = xs[x * 4 + k]
                    if (px < 0) continue
                    val o = px * 4
                    sum += (row[o + r].toInt() and 0xFF) * 299 + (row[o + g].toInt() and 0xFF) * 587 + (row[o + b].toInt() and 0xFF) * 114
                    count++
                }
            }
            luma[y * width + x] = if (count == 0) 0 else (sum / (count * 1000L)).toInt()
        }
    }
    return LumaFrame(width, height, luma)
}

private interface NumericLocale : Library { fun setlocale(category: Int, locale: String): String? }

class Mpv(val out: File, val probe: Boolean = true) : AutoCloseable {
    @Volatile private var closed = false
    init {
        // libmpv rejects a JVM process with a non-C numeric locale.
        // LC_NUMERIC is 1 on Linux, 4 on Darwin/Windows; preserve other locale categories.
        val libraries = if (Platform.isWindows()) listOf("msvcrt", "ucrtbase") else listOf(Platform.C_LIBRARY_NAME)
        libraries.forEach { library ->
            Native.load(library, NumericLocale::class.java).setlocale(if (Platform.isLinux()) 1 else 4, "C")
        }
    }
    val api = Native.load(System.getenv("MPV_LIBRARY") ?: System.getProperty("spike.mpv.library") ?: "mpv", MpvApi::class.java)
    val handle = requireNotNull(api.mpv_create()) { "mpv_create failed" }
    init {
        out.mkdirs()
        option("config", "no")
        option("terminal", "yes")
        // A libmpv with scripts would hand a title it can't open to a download tool, private address and all.
        runCatching { option("ytdl", "no") }
        option("msg-level", "all=warn,vd=info,vo=info")
        // One mpv.log per viewing; keep the previous four so an autoplayed episode does not erase the one before it.
        rotateDesktopLog(File(out, "mpv.log"), keep = 4)
        option("log-file", File(out, "mpv.log").absolutePath)
        option("hwdec", "auto-safe")
        if (System.getenv("SPIKE_SOFTWARE_GPU") == "1") option("gpu-sw", "yes")
        System.getenv("SPIKE_MPV_OPTIONS")?.split(';')?.filter { it.isNotBlank() }?.forEach { pair -> option(pair.substringBefore('='), pair.substringAfter('=')) }
        option("audio-channels", "auto")
        option("volume", if (probe) "0" else "80") // Diagnostic entry points remain muted.
        if (System.getenv("SPIKE_NULL_AUDIO") == "1") option("ao", "null")
        option("keep-open", "yes")
        option("loop-file", if (probe) "inf" else "no")
        option("input-default-bindings", "no")
        option("input-vo-keyboard", "no")
        // Lua-free LGPL builds have no OSC option or controller.
        val osc = api.mpv_set_option_string(handle, "osc", "no")
        if (osc != -5) check(osc) // MPV_ERROR_OPTION_NOT_FOUND
        option("osd-level", "0")
        option("sub-margin-y", "80")
        option("sub-pos", "85") // Reserve the bottom 15% for the always-visible proof controls.
    }
    fun check(code: Int) { check(code >= 0) { api.mpv_error_string(code) } }
    fun option(name: String, value: String) {
        val rc=api.mpv_set_option_string(handle,name,value)
        check(rc>=0) { "$name=$value: ${api.mpv_error_string(rc)}" }
    }
    fun initialize() = check(api.mpv_initialize(handle))
    @Synchronized fun set(name: String, value: String) { if (!closed) check(api.mpv_set_property_string(handle, name, value)) }
    @Synchronized fun command(vararg args: String) { if (!closed) check(api.mpv_command(handle, arrayOf(*args, null))) }
    /** A command that may wait for a file. It doesn't hold this object's monitor, so the player's other calls aren't queued behind it. */
    fun commandBeside(vararg args: String) {
        val lock = inFlight.readLock()
        lock.lock()
        try { if (!closed) check(api.mpv_command(handle, arrayOf(*args, null))) } finally { lock.unlock() }
    }
    @Synchronized fun get(name: String): String? {
        if (closed) return null
        val p = api.mpv_get_property_string(handle, name) ?: return null
        return try { p.getString(0) } finally { api.mpv_free(p) }
    }
    /** Native calls that run without this object's monitor (a frame copy, a file being loaded) hold this, so [close] waits for them. */
    private val inFlight = java.util.concurrent.locks.ReentrantReadWriteLock()

    /**
     * PLAY-63: mpv's `screenshot-raw video` (the decoded picture, no subtitles or OSD) shrunk to a [width] x [height]
     * grey copy. Null when mpv has no picture to give. The frame is read through `mpv_command_node`; the node layout
     * is mpv's client.h (a 16-byte `mpv_node`, a `{int num; mpv_node *values; char **keys}` list). The copy doesn't
     * hold this object's monitor, so the player's other calls aren't queued behind it here (mpv's own core still
     * does the copy, so they can wait there); only the rows the shrink reads are copied out before mpv's frees it.
     */
    fun screenshotLuma(width: Int, height: Int): LumaFrame? {
        val lock = inFlight.readLock()
        lock.lock()
        val copied: Triple<Array<ByteArray>, Int, Triple<Int, Int, Int>>
        try {
            if (closed) return null
            val node = Native.POINTER_SIZE.toLong() * 2 // union + format, padded
            val words = listOf(cString("screenshot-raw"), cString("video"))
            val values = Memory(node * words.size).apply { clear() }
            words.forEachIndexed { i, word -> values.setPointer(i * node, word); values.setInt(i * node + Native.POINTER_SIZE, MPV_FORMAT_STRING) }
            val list = Memory(Native.POINTER_SIZE * 3L).apply { clear(); setInt(0, words.size); setPointer(Native.POINTER_SIZE.toLong(), values) }
            val args = Memory(node).apply { clear(); setPointer(0, list); setInt(Native.POINTER_SIZE.toLong(), MPV_FORMAT_NODE_ARRAY) }
            val result = Memory(node).apply { clear() }
            val rc = api.mpv_command_node(handle, args, result)
            // The argument memory must outlive the native call.
            java.lang.ref.Reference.reachabilityFence(words); java.lang.ref.Reference.reachabilityFence(values); java.lang.ref.Reference.reachabilityFence(list)
            if (rc < 0) return null
            try {
                if (result.getInt(Native.POINTER_SIZE.toLong()) != MPV_FORMAT_NODE_MAP) return null
                val map = result.getPointer(0) ?: return null
                val count = map.getInt(0)
                val entries = map.getPointer(Native.POINTER_SIZE.toLong()) ?: return null
                val keys = map.getPointer(Native.POINTER_SIZE * 2L) ?: return null
                var w = 0L; var h = 0L; var stride = 0L; var format = ""; var data: Pointer? = null; var size = 0L
                for (i in 0 until count) {
                    val entry = entries.share(i * node)
                    val type = entry.getInt(Native.POINTER_SIZE.toLong())
                    when (keys.getPointer(i * Native.POINTER_SIZE.toLong())?.getString(0)) {
                        "w" -> if (type == MPV_FORMAT_INT64) w = entry.getLong(0)
                        "h" -> if (type == MPV_FORMAT_INT64) h = entry.getLong(0)
                        "stride" -> if (type == MPV_FORMAT_INT64) stride = entry.getLong(0)
                        "format" -> if (type == MPV_FORMAT_STRING) format = entry.getPointer(0)?.getString(0).orEmpty()
                        "data" -> if (type == MPV_FORMAT_BYTE_ARRAY) entry.getPointer(0)?.let { array ->
                            data = array.getPointer(0); size = if (Native.SIZE_T_SIZE == 8) array.getLong(Native.POINTER_SIZE.toLong()) else array.getInt(Native.POINTER_SIZE.toLong()).toLong()
                        }
                    }
                }
                val pixels = data ?: return null
                // bgr0 / bgra / rgba / rgb0 are the 4-byte layouts mpv returns; anything else is not ours to read.
                val channels = when (format) { "bgr0", "bgra" -> Triple(2, 1, 0); "rgb0", "rgba" -> Triple(0, 1, 2); else -> return null }
                if (w <= 0 || h <= 0 || stride < w * 4 || size < stride * h) return null
                val rows = lumaSourceRows(h.toInt(), height).map { y -> if (y < 0) ByteArray(0) else ByteArray(w.toInt() * 4).also { pixels.read(y * stride, it, 0, it.size) } }
                copied = Triple(rows.toTypedArray(), w.toInt(), channels)
            } finally { api.mpv_free_node_contents(result) }
        } finally { lock.unlock() }
        val (rows, w, channels) = copied
        return shrinkToLuma(rows, w, channels.first, channels.second, channels.third, width, height)
    }
    fun dump(stage: String, geometry: String) {
        val keys = listOf("mpv-version", "ffmpeg-version", "mpv-configuration", "current-vo", "hwdec-current",
            "video-codec", "video-format", "video-params/pixelformat", "video-params/primaries",
            "video-params/gamma", "video-out-params/primaries", "video-out-params/gamma",
            "video-params/w", "video-params/h", "audio-codec-name", "audio-params/channels",
            "audio-params/channel-count", "audio-out-params/channels", "audio-out-params/channel-count",
            "audio-device", "sid", "sub-codec", "sub-text", "time-pos", "vo-configured", "eof-reached",
            "estimated-vf-fps", "container-fps", "video-sync", "mistimed-frame-count", "vo-delayed-frame-count", "frame-drop-count", "decoder-frame-drop-count", "display-hidpi-scale")
        fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""
        val data = keys.associateWith(::get).toMutableMap()
        val count = get("track-list/count")?.toIntOrNull() ?: 0
        repeat(count) { n -> listOf("id", "type", "codec", "selected", "title", "demux-channel-count").forEach { k ->
            data["track-list/$n/$k"] = get("track-list/$n/$k")
        } }
        data["geometry"] = geometry
        File(out, "$stage.json").writeText(data.entries.joinToString(",\n", "{\n", "\n}\n") { (k,v) -> "  ${quote(k)}: ${v?.let(::quote) ?: "null"}" })
    }
    @Synchronized override fun close() {
        if (closed) return
        val lock = inFlight.writeLock()
        lock.lock() // waits for a frame copy in flight
        try { if (!closed) { closed = true; api.mpv_terminate_destroy(handle) } } finally { lock.unlock() }
    }
}
