/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import app.pictureshow.core.Server
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType

/** Another app on this device that plays video, opened on one of the server's files at the viewer's place. */
internal object ExternalPlayer {
    fun available(context: Context): Boolean =
        context.packageManager.queryIntentActivities(view("https://example.invalid/video.mkv".toUri()), 0)
            .any { it.activityInfo.packageName != context.packageName }

    private fun view(uri: Uri) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")

    /** Never with our sign-in: Jellyfin hands out both files by their address alone, and the other app would keep the key. */
    private fun url(server: Server, path: String) = "${server.url.trimEnd('/')}/$path".toUri().buildUpon()

    fun intent(server: Server, itemId: String, sourceId: String, title: String, positionMs: Long, subtitle: MediaStream?): Intent {
        val video = url(server, "Videos/${Uri.encode(itemId)}/stream")
            .appendQueryParameter("static", "true").appendQueryParameter("mediaSourceId", sourceId).build()
        return view(video).apply {
            putExtra("title", title)
            // The players that report back read the place as an int; the one that wants a long reads either.
            putExtra("position", positionMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            putExtra("from_start", positionMs <= 0)
            putExtra("return_result", true)
            subtitle?.takeIf { it.type == MediaStreamType.Subtitle && it.isTextSubtitleStream }?.let {
                val file = url(server, "Videos/${Uri.encode(itemId)}/${Uri.encode(sourceId)}/Subtitles/${it.index}/0/Stream.srt").build()
                putExtra("subs", arrayOf(file))
                putExtra("subs.enable", arrayOf(file))
                putExtra("subs.name", arrayOf(it.displayTitle ?: it.title ?: it.language.orEmpty()))
            }
        }
    }

    /**
     * Where the other app says it stopped. Null when it says nothing usable, and then nothing is saved: a guess would lose
     * the viewer's place. Finished only when the app says so.
     */
    fun stoppedAt(result: Intent?, runtimeMs: Long?): Long? {
        val extras = result?.extras ?: return null

        @Suppress("DEPRECATION")
        fun number(key: String): Long? = (extras.get(key) as? Number)?.toLong()?.takeIf { it > 0 }
        // A title whose length the server doesn't know has a runtime of zero here; that is no limit.
        val length = number("duration") ?: number("extra_duration") ?: runtimeMs?.takeIf { it > 0 }
        val at = number("position") ?: number("extra_position")
        if (extras.getString("end_by") == "playback_completion") return length ?: at
        if (at == null) return null
        return if (length == null) at else at.coerceAtMost(length)
    }
}
