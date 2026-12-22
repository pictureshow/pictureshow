/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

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
            ? "On when a compatible receiver is connected."
            : "Off.";
        let capability: string;
        if (checking) {
            capability = "Checking connected receiver support.";
        } else if (supportedSet.size === 0) {
            capability = enabled
                ? "None detected now."
                : "No compatible receiver detected now.";
        } else {
            const labels = PASSTHROUGH_ORDER.filter((e) =>
                supportedSet.has(e),
            ).map((e) => this.passthroughLabel(e));
            capability = `Detected now: ${labels.join(", ")}.`;
        }
        const output =
            enabled && downmix
                ? " Downmix is on, so passthrough is not used."
                : "";
        return `${permission}${output} ${capability}`;
    },

    subtitleValueLabel(value: string): string {
        switch (value) {
            case "System":
                return "Default";
            case "ExtraLarge":
                return "Extra large";
            case "Authored":
                return "As in the file";
            default:
                return value;
        }
    },

    postCreditsLabel(value: PostCredits): string {
        return value === "KeepScenes"
            ? "Play to the end"
            : "Next episode when credits start";
    },

    audioChannelLabel(value?: number | null): string {
        switch (value) {
            case 2:
                return "Stereo (2)";
            case 6:
                return "5.1";
            case 8:
                return "7.1";
            default:
                return "Automatic";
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
                return "The server draws every subtitle into the video. This converts the video, and your subtitle style and timing settings won't apply.";
            case "ImageOnly":
                return "Image subtitles are burned into the video, requiring video conversion. Supported text subtitles can still use your style. Unsupported text may also need conversion.";
            default:
                return "Plays supported subtitles on this device. Your server converts the video when a selected subtitle cannot play here.";
        }
    },

    capabilityLabel(value: CapabilityOverride): string {
        switch (value) {
            case "Detected":
                return "Automatic";
            case "Force":
                return "Always on";
            case "Disable":
                return "Off";
        }
    },

    capabilityConsequence(value: CapabilityOverride, hdr: boolean): string {
        switch (value) {
            case "Force":
                return "Only if your device supports it but Automatic gets it wrong. Video may fail to play.";
            case "Disable":
                return hdr
                    ? "Converts HDR video to SDR. This may require video conversion on your server."
                    : "Uses another supported format or converts the video. This may require conversion on your server.";
            case "Detected":
                return hdr
                    ? "Plays HDR when this device and display support it."
                    : "Plays Dolby Vision when this device and display support it.";
        }
    },
};
