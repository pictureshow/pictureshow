/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.commas
import app.pictureshow.core.sentences
import app.pictureshow.core.tr
import app.pictureshow.core.trIn

/** Viewer-facing labels; stored protocol and enum identifiers never become UI choices. */
object PlaybackSettingsPresentation {
    private val passthroughOrder = listOf(
        PassthroughEncoding.AC3,
        PassthroughEncoding.EAC3,
        PassthroughEncoding.EAC3_JOC,
        PassthroughEncoding.TRUEHD,
        PassthroughEncoding.DTS,
        PassthroughEncoding.DTS_HD
    )

    fun canConfigurePassthrough(passthrough: Boolean, downmix: Boolean, supported: Boolean) = passthrough && !downmix && supported

    /** The saved permission and current receiver detection are different facts. */
    fun passthroughSummary(
        enabled: Boolean,
        supported: Set<PassthroughEncoding>,
        checking: Boolean = false,
        downmix: Boolean = false
    ): String {
        val permission = if (enabled) tr("On when a compatible receiver is connected.") else tr("Off.")
        val capability = when {
            checking -> tr("Checking connected receiver support.")
            supported.isEmpty() -> if (enabled) tr("None detected now.") else tr("No compatible receiver detected now.")
            else -> tr(
                "Detected now: {formats}.",
                "formats" to commas(passthroughOrder.filter { it in supported }.map(::passthroughLabel))
            )
        }
        val output = if (enabled && downmix) tr("Downmix is on, so passthrough is not used.") else null
        return sentences(listOfNotNull(permission, output, capability))
    }

    fun subtitleSizeLabel(value: SubtitleSize) = subtitleValueLabel(value.name)
    fun subtitleBackgroundLabel(value: SubtitleBackground) = subtitleValueLabel(value.name)
    fun subtitleValueLabel(value: String) = when (value) {
        "System" -> tr("Default")
        "Small" -> tr("Small")
        "Normal" -> trIn("text size", "Normal")
        "Large" -> tr("Large")
        "ExtraLarge" -> tr("Extra large")
        "None" -> trIn("subtitle edge or background", "None")
        "Outline" -> tr("Outline")
        "Shadow" -> tr("Shadow")
        "Box" -> tr("Box")
        "White" -> tr("White")
        "Yellow" -> tr("Yellow")
        "Black" -> tr("Black")
        "Green" -> tr("Green")
        "Cyan" -> tr("Cyan")
        "Authored" -> tr("As in the file")
        "Bottom" -> tr("Bottom")
        "Middle" -> tr("Middle")
        "Top" -> tr("Top")
        else -> value
    }
    fun postCreditsLabel(value: PostCredits) = if (value ==
        PostCredits.KeepScenes
    ) {
        tr("Play to the end")
    } else {
        tr("Next episode when credits start")
    }
    fun audioChannelLabel(value: Int?) = when (value) {
        2 -> tr("Stereo ({n})", "n" to 2)
        6 -> "5.1"
        8 -> "7.1"
        else -> tr("Automatic")
    }
    fun passthroughLabel(value: PassthroughEncoding) = when (value) {
        PassthroughEncoding.AC3 -> "Dolby Digital"
        PassthroughEncoding.EAC3 -> "Dolby Digital Plus"
        PassthroughEncoding.EAC3_JOC -> "Dolby Atmos (Dolby Digital Plus)"
        PassthroughEncoding.TRUEHD -> "Dolby TrueHD"
        PassthroughEncoding.DTS -> "DTS"
        PassthroughEncoding.DTS_HD -> "DTS-HD"
    }
    fun burnConsequence(value: SubtitleBurnIn) = when (value) {
        SubtitleBurnIn.Always ->
            tr(
                "The server draws every subtitle into the video. This converts the video, " +
                    "and your subtitle style and timing settings won't apply."
            )
        SubtitleBurnIn.ImageOnly ->
            tr(
                "Image subtitles are burned into the video, requiring video conversion. Supported text " +
                    "subtitles can still use your style. Unsupported text may also need conversion."
            )
        else -> tr("Plays supported subtitles on this device. Your server converts the video when a selected subtitle cannot play here.")
    }
    fun capabilityLabel(value: CapabilityOverride) = when (value) {
        CapabilityOverride.Detected -> tr("Automatic")
        CapabilityOverride.Force -> tr("Always on")
        CapabilityOverride.Disable -> tr("Off")
    }
    fun capabilityConsequence(value: CapabilityOverride, hdr: Boolean) = when (value) {
        CapabilityOverride.Force -> tr("Only if your device supports it but Automatic gets it wrong. Video may fail to play.")
        CapabilityOverride.Disable -> if (hdr) {
            tr("Converts HDR video to SDR. This may require video conversion on your server.")
        } else {
            tr("Uses another supported format or converts the video. This may require conversion on your server.")
        }
        CapabilityOverride.Detected -> if (hdr) {
            tr("Plays HDR when this device and display support it.")
        } else {
            tr("Plays Dolby Vision when this device and display support it.")
        }
    }
}
