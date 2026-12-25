/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/** CAT-39: another player on this computer that can open a film at the viewer's place. Only ones that are here are offered. */
internal class OtherPlayer(val name: String, private val program: File, private val kind: Kind) {
    enum class Kind { Vlc, Mpv, Iina, Mpc }

    fun command(address: String, title: String, seconds: Double, subtitle: String?): List<String> {
        val at = String.format(Locale.ROOT, "%.0f", seconds.coerceAtLeast(0.0))
        return listOf(program.path) + when (kind) {
            Kind.Vlc -> listOfNotNull("--start-time=$at", "--meta-title=$title", subtitle?.let { "--input-slave=$it" }, address)
            Kind.Mpv -> listOfNotNull("--force-window=yes", "--start=$at", "--force-media-title=$title", subtitle?.let { "--sub-file=$it" }, "--", address)
            Kind.Iina -> listOfNotNull("--mpv-start=$at", "--mpv-force-media-title=$title", subtitle?.let { "--mpv-sub-file=$it" }, address)
            Kind.Mpc -> listOf(address, "/start", "${at}000") + subtitle?.let { listOf("/sub", it) }.orEmpty()
        }
    }

    fun open(address: String, title: String, seconds: Double, subtitle: String?) {
        ProcessBuilder(command(address, title, seconds, subtitle)).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().outputStream.close()
    }

    companion object {
        /** An app from a store's sandbox may not start another program. */
        val here: List<OtherPlayer> by lazy {
            if (MacStoreStorage.packaged != null || System.getenv("FLATPAK_ID") != null) return@lazy emptyList()
            val system = System.getProperty("os.name")
            val path = System.getenv("PATH").orEmpty().split(File.pathSeparator).filter(String::isNotBlank).map(::File)
            fun first(files: List<File>) = files.firstOrNull { runCatching { it.isFile }.getOrDefault(false) }
            when {
                // Not shown: OS name prefix.
                system.startsWith("Windows") -> {
                    val programs = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), System.getenv("LOCALAPPDATA")?.let { "$it\\Programs" }).map(::File)
                    fun program(vararg names: String) = first(programs.flatMap { folder -> names.map { File(folder, it) } })
                    listOfNotNull(program("VideoLAN/VLC/vlc.exe")?.let { OtherPlayer("VLC", it, Kind.Vlc) },
                        // Not shown: external player executable paths.
                        program("MPC-HC/mpc-hc64.exe", "MPC-HC/mpc-hc.exe", "K-Lite Codec Pack/MPC-HC64/mpc-hc64.exe")?.let { OtherPlayer("MPC-HC", it, Kind.Mpc) },
                        (program("mpv/mpv.exe") ?: first(path.map { File(it, "mpv.exe") }))?.let { OtherPlayer("mpv", it, Kind.Mpv) })
                }
                // Not shown: OS name prefix.
                system.startsWith("Mac") -> {
                    // Not shown: macOS applications folder.
                    val folders = listOf(File("/Applications"), File(System.getProperty("user.home"), "Applications"))
                    fun app(inside: String) = first(folders.map { File(it, inside) })
                    listOfNotNull(app("IINA.app/Contents/MacOS/iina-cli")?.let { OtherPlayer("IINA", it, Kind.Iina) }, app("VLC.app/Contents/MacOS/VLC")?.let { OtherPlayer("VLC", it, Kind.Vlc) })
                }
                else -> listOfNotNull(first(path.map { File(it, "vlc") })?.let { OtherPlayer("VLC", it, Kind.Vlc) }, first(path.map { File(it, "mpv") })?.let { OtherPlayer("mpv", it, Kind.Mpv) })
            }
        }
    }
}

private fun part(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

/** Never with our sign-in: Jellyfin hands the file out by its address alone, and the other app would keep the key. */
internal fun otherPlayerAddress(account: Account, item: MediaItem, source: MediaSourceInfo): String =
    "${account.server.url.trimEnd('/')}/Videos/${part(item.id)}/stream?static=true&mediaSourceId=${part(source.id ?: item.id)}"

internal fun otherPlayerSubtitle(account: Account, item: MediaItem, source: MediaSourceInfo, subtitle: MediaStream?): String? =
    subtitle?.takeIf { it.type == MediaStreamType.Subtitle && it.isTextSubtitleStream && it.isExternal }
        ?.let { "${account.server.url.trimEnd('/')}/Videos/${part(item.id)}/${part(source.id ?: item.id)}/Subtitles/${it.index}/0/Stream.srt" }

/** The title's page on the viewer's own server: anyone who can sign in there can open it. */
internal fun copyTitleLink(account: Account, item: MediaItem): Boolean = runCatching {
    val link = "${account.server.url.trimEnd('/')}/web/#/details?id=${item.id}&serverId=${account.server.id}"
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(link), null)
}.isSuccess
