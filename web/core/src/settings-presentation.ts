/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { commas, sentences, tr, trIn } from "./words";

export type PassthroughEncoding =
    | "AC3"
    | "EAC3"
    | "EAC3_JOC"
    | "TRUEHD"
    | "DTS"
    | "DTS_HD";

export type PostCredits = "KeepScenes" | "NextEpisode";
export type SubtitleBurnInMode = "Always" | "Automatic" | "ImageOnly";
export type CapabilityOverride = "Detected" | "Force" | "Disable";

const PASSTHROUGH_ORDER: readonly PassthroughEncoding[] = [
    "AC3",
    "EAC3",
    "EAC3_JOC",
    "TRUEHD",
    "DTS",
    "DTS_HD",
];

export const PlaybackSettingsPresentation = {
    canConfigurePassthrough(
        passthrough: boolean,
        downmix: boolean,
        supported: boolean,
    ): boolean {
        return passthrough && !downmix && supported;
    },

    passthroughSummary(
        enabled: boolean,
        supported: Iterable<PassthroughEncoding>,
        checking = false,
        downmix = false,
    ): string {
        const supportedSet = new Set(supported);
        const permission = enabled
            ? tr("On when a compatible receiver is connected.")
            : tr("Off.");
        let capability: string;
        if (checking) {
            capability = tr("Checking connected receiver support.");
        } else if (supportedSet.size === 0) {
            capability = enabled
                ? tr("None detected now.")
                : tr("No compatible receiver detected now.");
        } else {
            const labels = PASSTHROUGH_ORDER.filter((e) =>
                supportedSet.has(e),
            ).map((e) => this.passthroughLabel(e));
            capability = tr("Detected now: {formats}.", {
                formats: commas(labels),
            });
        }
        const parts = [permission];
        if (enabled && downmix) {
            parts.push(tr("Downmix is on, so passthrough is not used."));
        }
        parts.push(capability);
        return sentences(parts);
    },

    subtitleValueLabel(value: string): string {
        switch (value) {
            case "System":
                return tr("Default");
            case "Small":
                return tr("Small");
            case "Normal":
                return trIn("text size", "Normal");
            case "Large":
                return tr("Large");
            case "ExtraLarge":
                return tr("Extra large");
            case "None":
                return trIn("subtitle edge or background", "None");
            case "Outline":
                return tr("Outline");
            case "Shadow":
                return tr("Shadow");
            case "Box":
                return tr("Box");
            case "White":
                return tr("White");
            case "Yellow":
                return tr("Yellow");
            case "Black":
                return tr("Black");
            case "Green":
                return tr("Green");
            case "Cyan":
                return tr("Cyan");
            case "Authored":
                return tr("As in the file");
            case "Bottom":
                return tr("Bottom");
            case "Middle":
                return tr("Middle");
            case "Top":
                return tr("Top");
            default:
                return value;
        }
    },

    postCreditsLabel(value: PostCredits): string {
        return value === "KeepScenes"
            ? tr("Play to the end")
            : tr("Next episode when credits start");
    },

    audioChannelLabel(value?: number | null): string {
        switch (value) {
            case 2:
                return tr("Stereo ({n})", { n: 2 });
            case 6:
                return "5.1";
            case 8:
                return "7.1";
            default:
                return tr("Automatic");
        }
    },

    passthroughLabel(value: PassthroughEncoding): string {
        switch (value) {
            case "AC3":
                return "Dolby Digital";
            case "EAC3":
                return "Dolby Digital Plus";
            case "EAC3_JOC":
                return "Dolby Atmos (Dolby Digital Plus)";
            case "TRUEHD":
                return "Dolby TrueHD";
            case "DTS":
                return "DTS";
            case "DTS_HD":
                return "DTS-HD";
        }
    },

    burnConsequence(value: SubtitleBurnInMode): string {
        switch (value) {
            case "Always":
                return tr(
                    "The server draws every subtitle into the video. This converts the video, and your subtitle style and timing settings won't apply.",
                );
            case "ImageOnly":
                return tr(
                    "Image subtitles are burned into the video, requiring video conversion. Supported text subtitles can still use your style. Unsupported text may also need conversion.",
                );
            default:
                return tr(
                    "Plays supported subtitles on this device. Your server converts the video when a selected subtitle cannot play here.",
                );
        }
    },

    capabilityLabel(value: CapabilityOverride): string {
        switch (value) {
            case "Detected":
                return tr("Automatic");
            case "Force":
                return tr("Always on");
            case "Disable":
                return tr("Off");
        }
    },

    capabilityConsequence(value: CapabilityOverride, hdr: boolean): string {
        switch (value) {
            case "Force":
                return tr(
                    "Only if your device supports it but Automatic gets it wrong. Video may fail to play.",
                );
            case "Disable":
                return hdr
                    ? tr(
                          "Converts HDR video to SDR. This may require video conversion on your server.",
                      )
                    : tr(
                          "Uses another supported format or converts the video. This may require conversion on your server.",
                      );
            case "Detected":
                return hdr
                    ? tr("Plays HDR when this device and display support it.")
                    : tr(
                          "Plays Dolby Vision when this device and display support it.",
                      );
        }
    },
};
