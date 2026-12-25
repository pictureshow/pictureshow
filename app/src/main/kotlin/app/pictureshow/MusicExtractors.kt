/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class,
    androidx.media3.common.util.ExperimentalApi::class
)

package app.pictureshow

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.ConstantBitrateSeekMap
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorInput
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingSeekMap
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.text.SubtitleParser
import kotlin.math.abs

private const val LENGTH_DIFF_FLOOR_US = 2_000_000L

/** Opens a song's file. [serverLengthUs] is the song's length as the server knows it, or C.TIME_UNSET. */
internal class MusicExtractorsFactory(private val serverLengthUs: Long) : ExtractorsFactory {
    private val delegate = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory = apply {
        delegate.setSubtitleParserFactory(subtitleParserFactory)
    }
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory = apply {
        delegate.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
    }
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): ExtractorsFactory =
        apply {
            delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        }
    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory = apply {
        delegate.setParseHagcMetadata(parseHagcMetadata)
    }
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> {
        if (serverLengthUs == C.TIME_UNSET || serverLengthUs <= 0L) return extractors
        return extractors.map {
            if (it.underlyingImplementation is Mp3Extractor) CheckedMp3Extractor(it, serverLengthUs) else it
        }.toTypedArray()
    }
}

internal class CheckedMp3Extractor(private val first: Extractor, private val serverLengthUs: Long) : Extractor {
    private var second: Mp3Extractor? = null
    private var realOutput: ExtractorOutput? = null
    private var gate: GateOutput? = null
    private var secondHasMap = false
    private var pendingSeekTimeUs = C.TIME_UNSET
    private val active: Extractor get() = second ?: first

    override fun sniff(input: ExtractorInput): Boolean = active.sniff(input)
    override fun getSniffFailureDetails() = active.sniffFailureDetails
    override fun release() = active.release()
    override fun getUnderlyingImplementation(): Extractor = active.underlyingImplementation

    override fun init(output: ExtractorOutput) {
        realOutput = output
        second?.init(indexOutput(output)) ?: run {
            gate = GateOutput(output, serverLengthUs).also(first::init)
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        val index = second
        if (index == null) {
            if (gate?.decided != true) pendingSeekTimeUs = timeUs.takeIf { it > 0L } ?: C.TIME_UNSET
            first.seek(position, timeUs)
        } else {
            if (!secondHasMap) pendingSeekTimeUs = timeUs.takeIf { it > 0L } ?: C.TIME_UNSET
            index.seek(position, timeUs)
        }
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        second?.let { return readSecond(it, input, seekPosition) }
        val gated = requireNotNull(gate)
        val result = first.read(input, seekPosition)
        if (!gated.rejected) {
            if (result == Extractor.RESULT_END_OF_INPUT) gated.flushEmpty()
            return result
        }
        first.release()
        val index = Mp3Extractor(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING).also {
            second = it
            secondHasMap = false
            it.init(indexOutput(requireNotNull(realOutput)))
        }
        input.resetPeekPosition()
        return readSecond(index, input, seekPosition)
    }

    private fun readSecond(index: Mp3Extractor, input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!secondHasMap && input.position != 0L) {
            seekPosition.position = 0L
            return Extractor.RESULT_SEEK
        }
        // Mp3Extractor only falls back to IndexSeeker when ConstantBitrateSeeker cannot seek (unknown length).
        val hidden = object : ForwardingExtractorInput(input) {
            override fun getLength(): Long = C.LENGTH_UNSET.toLong()
        }
        val result = index.read(hidden, seekPosition)
        val targetUs = pendingSeekTimeUs
        if (secondHasMap && targetUs != C.TIME_UNSET) {
            pendingSeekTimeUs = C.TIME_UNSET
            index.seek(input.position, targetUs)
            input.resetPeekPosition()
            return index.read(hidden, seekPosition)
        }
        return result
    }

    private fun indexOutput(real: ExtractorOutput): ExtractorOutput = object : ForwardingExtractorOutput(real) {
        override fun track(id: Int, type: Int): TrackOutput = object : ForwardingTrackOutput(super.track(id, type)) {
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
                if (pendingSeekTimeUs != C.TIME_UNSET) {
                    C.RESULT_END_OF_INPUT
                } else {
                    super.sampleData(input, length, allowEndOfInput, sampleDataPart)
                }
        }

        override fun seekMap(seekMap: SeekMap) {
            secondHasMap = true
            val wrapped = when {
                seekMap.durationUs == C.TIME_UNSET -> IndexLengthSeekMap(seekMap, serverLengthUs)
                seekMap.getSeekPoints(seekMap.durationUs).let { it.first != it.second } ->
                    IndexLengthSeekMap(seekMap, serverLengthUs)
                else -> seekMap
            }
            super.seekMap(wrapped)
        }
    }
}

private class GateOutput(private val real: ExtractorOutput, private val serverLengthUs: Long) : ExtractorOutput {
    var rejected = false
        private set
    val decided: Boolean get() = accepted || rejected
    private var accepted = false
    private var tracksEnded = false
    private val tracks = mutableListOf<GatedTrack>()

    override fun track(id: Int, type: Int): TrackOutput = when {
        accepted -> real.track(id, type)
        rejected -> DiscardingTrackOutput()
        else -> GatedTrack(id, type).also(tracks::add)
    }

    override fun endTracks() {
        tracksEnded = true
        if (accepted) real.endTracks()
    }

    override fun seekMap(seekMap: SeekMap) {
        if (rejected) return
        if (!accepted) {
            if (isMisjudged(seekMap, serverLengthUs)) {
                rejected = true
                return
            }
            accepted = true
            openPending()
            tracks.forEach(GatedTrack::flushDuration)
        }
        real.seekMap(seekMap)
    }

    fun flushEmpty() {
        if (!decided) openPending()
    }

    private fun openPending() {
        tracks.forEach { it.open(real) }
        if (tracksEnded) real.endTracks()
    }

    private class GatedTrack(private val id: Int, private val type: Int) : TrackOutput {
        private var target: TrackOutput? = null
        private var hasDuration = false
        private var pendingDurationUs = C.TIME_UNSET

        fun open(output: ExtractorOutput) {
            target = output.track(id, type)
        }

        fun flushDuration() {
            if (hasDuration) target?.durationUs(pendingDurationUs)
        }

        override fun durationUs(durationUs: Long) {
            target?.durationUs(durationUs) ?: run {
                hasDuration = true
                pendingDurationUs = durationUs
            }
        }

        override fun format(format: Format) {
            target?.format(format)
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            target?.sampleData(input, length, allowEndOfInput, sampleDataPart) ?: C.RESULT_END_OF_INPUT

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            target?.sampleData(data, length, sampleDataPart) ?: data.skipBytes(length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            target?.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }
    }
}

private class IndexLengthSeekMap(private val delegate: SeekMap, private val lengthUs: Long) : ForwardingSeekMap(delegate) {
    override fun getDurationUs(): Long = delegate.durationUs.takeIf { it != C.TIME_UNSET } ?: lengthUs

    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        val points = super.getSeekPoints(timeUs)
        val duration = delegate.durationUs
        // Mp3Extractor indexes the end of the final frame (samplesRead) but sets final duration to samplesRead - 1,
        // which leaves two bracketing points at t = durationUs; clamp to the earlier in-stream point.
        return if (duration != C.TIME_UNSET && timeUs >= duration && points.first != points.second) {
            SeekMap.SeekPoints(points.first)
        } else {
            points
        }
    }
}

private fun isMisjudged(seekMap: SeekMap, serverLengthUs: Long): Boolean {
    // Only ConstantBitrateSeeker (used when there is no Xing, VBRI or MLLT header) extends the
    // public ConstantBitrateSeekMap, so a type check tells them apart safely even after shrinking.
    if (seekMap !is ConstantBitrateSeekMap) return false
    val estimatedUs = seekMap.durationUs
    if (estimatedUs == C.TIME_UNSET) return true
    val diffUs = abs(estimatedUs - serverLengthUs)
    return diffUs > LENGTH_DIFF_FLOOR_US && diffUs > serverLengthUs / 50.0
}
