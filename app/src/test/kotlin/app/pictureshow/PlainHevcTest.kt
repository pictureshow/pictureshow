/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** PLAY-68: a Dolby Vision decoder must never be asked for a file whose Dolby Vision layer is outside Dolby's rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34], application = Application::class)
class PlainHevcTest {
    private val dolby = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs("dvhe.08.03")
        .setWidth(1920).setHeight(804).setInitializationData(listOf(byteArrayOf(1))).build()

    private fun renderer(plain: Boolean, asked: MutableList<String>): EndVideoRenderer {
        val factory = object : PictureshowRenderersFactory(RuntimeEnvironment.getApplication(), plainHevc = plain) {
            override fun buildVideoRenderers(
                context: android.content.Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<androidx.media3.exoplayer.Renderer>
            ) = super.buildVideoRenderers(
                context,
                extensionRendererMode,
                { mime, _, _ ->
                    asked += mime
                    emptyList()
                },
                enableDecoderFallback,
                eventHandler,
                eventListener,
                allowedVideoJoiningTimeMs,
                out
            )
        }
        return factory.createRenderers(
            Handler(Looper.getMainLooper()),
            object : VideoRendererEventListener {},
            object : AudioRendererEventListener {},
            {},
            {}
        ).filterIsInstance<EndVideoRenderer>().single()
    }

    @Test
    fun onlyThisFileIsDecodedAsOrdinaryHevc() {
        val ordinary = mutableListOf<String>()
        renderer(plain = false, ordinary).apply { supportsFormat(dolby) }.release()
        assertContains(ordinary, MimeTypes.VIDEO_DOLBY_VISION, "Control: Media3 looks for a Dolby Vision decoder first")

        val plain = mutableListOf<String>()
        val renderer = renderer(plain = true, plain)
        renderer.supportsFormat(dolby)
        assertContains(plain, MimeTypes.VIDEO_H265)
        assertFalse(MimeTypes.VIDEO_DOLBY_VISION in plain)

        // The same holds for the format the decoder is set up with.
        val holder = FormatHolder().apply { format = dolby }
        MediaCodecVideoRenderer::class.java.getDeclaredMethod("onInputFormatChanged", FormatHolder::class.java).let {
            it.isAccessible = true
            // There is no decoder here to open, which it tries last.
            runCatching { it.invoke(renderer, holder) }
        }
        assertEquals(MimeTypes.VIDEO_H265, holder.format?.sampleMimeType)
        assertEquals(null, holder.format?.codecs)
        assertEquals(dolby.initializationData, holder.format?.initializationData)
        assertEquals(804, holder.format?.height)
        renderer.release()
    }

    @Test
    fun anOrdinaryHevcTrackIsLeftAlone() {
        val hevc = dolby.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.2.4.L120.B0").build()
        assertEquals(hevc, hevc.asPlainHevc())
    }
}
