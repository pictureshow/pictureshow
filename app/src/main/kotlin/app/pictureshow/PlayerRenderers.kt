package app.pictureshow

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import kotlin.math.max

/** Platform decoders first; optional audio extensions fill the gaps by reflection. */
@UnstableApi
open class PictureshowRenderersFactory internal constructor(
    context: Context,
    private val subtitleDelay: SubtitleDelay = SubtitleDelay(),
    private val passthroughEnabled: Boolean = true,
    private val subtitleDiagnostics: SubtitleCueDiagnostics? = null,
    private val disabledPassthrough: Set<app.pictureshow.core.playback.PassthroughEncoding> = emptySet(),
    /** PLAY-35: when set, decoded audio passes through the dialogue boost (passthrough never does). */
    private val dialogueBoost: DialogueBoostControl? = null,
    private val audioDelay: AudioDelay = AudioDelay(),
    /** SET-34: ask for a software video decoder first; the device's own stays the fallback. */
    private val softwareVideo: Boolean = false,
    /** PLAY-68: the file's Dolby Vision layer is outside Dolby's rules, so its HDR10 picture is decoded as ordinary HEVC. */
    private val plainHevc: Boolean = false,
    private val onEncodedAudio: (Boolean) -> Unit = {}
) : DefaultRenderersFactory(context) {
    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        setEnableDecoderFallback(true)
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        val first = out.size
        val videoSelector = if (softwareVideo) MediaCodecSelector.PREFER_SOFTWARE else mediaCodecSelector
        super.buildVideoRenderers(
            context,
            extensionRendererMode,
            videoSelector,
            enableDecoderFallback,
            eventHandler,
            eventListener,
            allowedVideoJoiningTimeMs,
            out
        )
        for (index in first until out.size) {
            if (out[index].javaClass == MediaCodecVideoRenderer::class.java) {
                // Mirror the default builder settings; review this if enabling experimental video flags.
                val probe = VideoCodecProbe(codecAdapterFactory)
                out[index] = EndVideoRenderer(
                    MediaCodecVideoRenderer.Builder(context)
                        .setCodecAdapterFactory(probe)
                        .setMediaCodecSelector(videoSelector)
                        .setEnableDecoderFallback(enableDecoderFallback)
                        .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                        .setEventHandler(eventHandler)
                        .setEventListener(eventListener)
                        .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
                    probe,
                    plainHevc
                )
            }
        }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        // The Context-based sink ignores deprecated setAudioCapabilities. Filter its modern provider
        // instead, retaining route notifications and PCM output for both platform and extension decoders.
        val routeProvider =
            RecoverableAudioOutputProvider(
                AudioTrackAudioOutputProvider.Builder(context).setAudioTrackBufferSizeProvider(EncodedAudioBuffers).build(),
                AudioOutputFailures(context)
            )
        val provider = if (passthroughEnabled) {
            FormatAudioOutputProvider(routeProvider, disabledPassthrough.mapNotNull { AudioOutputFailures.ENCODINGS[it] }.toSet())
        } else {
            PcmAudioOutputProvider(routeProvider)
        }
        val builder = DefaultAudioSink.Builder(context)
        dialogueBoost?.let { builder.setAudioProcessors(arrayOf(DialogueBoostAudioProcessor(it))) }
        val sink = builder
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(false)
            .setAudioOutputProvider(object : androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider(provider) {
                override fun getAudioOutput(
                    config: androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
                ): androidx.media3.exoplayer.audio.AudioOutput = super.getAudioOutput(config).also {
                    onEncodedAudio(!androidx.media3.common.util.Util.isEncodingLinearPcm(config.encoding))
                }
            })
            .build()
        return DelayedAudioSink(sink, audioDelay)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        val first = out.size
        val diagnostics = subtitleDiagnostics
        if (diagnostics == null) {
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
        } else {
            out.add(SubtitleCueRenderer(output, Handler(outputLooper), diagnostics))
        }
        for (index in first until out.size) out[index] = SubtitleDelayRenderer(out[index], subtitleDelay)
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>
    ) {
        val firstNewRenderer = out.size
        super.buildAudioRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out
        )
        // Replace in place. In PREFER mode extensions precede this renderer; in ON they follow it.
        for (index in firstNewRenderer until out.size) {
            if (out[index].javaClass == MediaCodecAudioRenderer::class.java) {
                out[index] = FlacBufferAudioRenderer(
                    context,
                    codecAdapterFactory,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    eventHandler,
                    eventListener,
                    audioSink
                )
            }
        }
    }
}

@UnstableApi
internal open class FlacBufferAudioRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    audioSink: AudioSink
) : MediaCodecAudioRenderer(
    context,
    AudioCodecDiagnostics(codecAdapterFactory),
    mediaCodecSelector,
    enableDecoderFallback,
    eventHandler,
    eventListener,
    audioSink
) {
    override fun getCodecMaxInputSize(codecInfo: MediaCodecInfo, format: Format, streamFormats: Array<Format>): Int {
        val platformSize = super.getCodecMaxInputSize(codecInfo, format, streamFormats)
        if (format.sampleMimeType != MimeTypes.AUDIO_FLAC) return platformSize
        // STREAMINFO can be absent or malformed. Preserve the upstream value in that case.
        return streamFormats.filter { it.sampleMimeType == MimeTypes.AUDIO_FLAC }
            .fold(max(platformSize, flacInputSize(format))) { size, candidate -> max(size, flacInputSize(candidate)) }
    }
}

/** Matroska FLAC codec private data is fLaC + the metadata block header + 34-byte STREAMINFO. */
@UnstableApi
internal fun flacInputSize(format: Format): Int {
    if (format.sampleMimeType != MimeTypes.AUDIO_FLAC) return Format.NO_VALUE
    val data = format.initializationData.firstOrNull() ?: return Format.NO_VALUE
    val offset = when {
        data.size >= 42 &&
            data[0] == 'f'.code.toByte() &&
            data[1] == 'L'.code.toByte() &&
            data[2] == 'a'.code.toByte() &&
            data[3] == 'C'.code.toByte() &&
            (data[4].toInt() and 0x7f) == 0 -> 8
        data.size == 34 -> 0
        else -> return Format.NO_VALUE
    }
    fun byte(index: Int) = data[offset + index].toInt() and 0xff
    val maxBlockSize = (byte(2) shl 8) or byte(3)
    val maxFrameSize = (byte(7) shl 16) or (byte(8) shl 8) or byte(9)
    val channels = ((byte(12) shr 1) and 7) + 1
    val bitsPerSample = (((byte(12) and 1) shl 4) or (byte(13) shr 4)) + 1
    val uncompressedSize = (maxBlockSize.toLong() * channels * bitsPerSample + 7) / 8
    return max(maxFrameSize.toLong(), uncompressedSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** Retaining the keyframe prevents an unbound HLS sample queue discarding it during resume. */
@UnstableApi
fun createPictureshowLoadControl(longer: Boolean = false): DefaultLoadControl = DefaultLoadControl.Builder()
    .setBackBuffer(0, true)
    // SET-34: the size limit stays Media3's own, so a longer buffer never costs a small TV more memory.
    .apply { if (longer) setBufferDurationsMs(180_000, 180_000, 5_000, 15_000) }
    .build()
