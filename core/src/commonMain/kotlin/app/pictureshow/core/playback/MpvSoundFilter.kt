/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.math.abs
import kotlin.math.pow

/** What mpv does to the sound for these choices, as its `af` option; empty when it does nothing. */
fun mpvSoundFilter(mode: DialogueBoostMode, gainDb: Int): String = listOf(
    mpvDialogueBoostFilter(mode),
    // SET-33: the gain, then a limiter, so louder never clips.
    if (gainDb > 0) "lavfi=[volume=${gainDb}dB,alimiter=limit=0.95:level=disabled]" else ""
).filter(String::isNotEmpty).joinToString(",")

/**
 * PLAY-35 for mpv: the same shaping as the Media3 processor, from the filters this build's libavfilter carries
 * (equalizer, acompressor, alimiter). alimiter limits sample peaks without oversampling, so its limit sits 1 dB lower
 * than the Media3 limiter's true-peak ceiling. Gains and times follow [DialogueBoostTuning].
 */
fun mpvDialogueBoostFilter(mode: DialogueBoostMode): String {
    val tuning = DialogueBoostTuning.of(mode) ?: return ""
    val limit = 10.0.pow((DialogueBoostTuning.CEILING_DBTP - 1.0) / 20.0)
    return "lavfi=[" +
        "equalizer=f=${thousandths(tuning.speechHz)}:t=q:w=${thousandths(tuning.speechQ)}:g=${thousandths(tuning.speechGainDb)}," +
        "lowshelf=f=120:g=${thousandths(tuning.shelfGainDb)}," +
        "acompressor=threshold=${thousandths(tuning.thresholdDb)}dB:ratio=${thousandths(tuning.ratio)}" +
        ":knee=${thousandths(10.0.pow(tuning.kneeDb / 20.0).coerceAtMost(8.0))}" +
        ":attack=10:release=250:makeup=${thousandths(10.0.pow(tuning.makeupDb / 20.0))}:link=maximum," +
        "alimiter=limit=${thousandths(limit)}:attack=5:release=80:level=disabled" +
        "]"
}

/** Three decimals and always a point, whatever the device's language writes. */
private fun thousandths(value: Double): String {
    val whole = (abs(value) * 1000 + 0.5).toLong()
    return (if (value < 0 && whole > 0) "-" else "") + "${whole / 1000}.${(whole % 1000).toString().padStart(3, '0')}"
}
