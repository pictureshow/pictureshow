/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The settings every platform shares (spec/features/settings.md, "The nine groups").
import { tr } from "./words";

/** SET-25: how far one press of Back or Forward skips. */
export const skipSeconds = [5, 10, 15, 20, 30, 45, 60];
/** SET-26: seconds the controls stay without a press. */
export const controlsSeconds = [3, 5, 10, 15, 20, 30];
export const playbackSpeeds = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];
/** SET-34: which videos the server converts even though this device could play them as they are. */
export const convertChoices = [
    "WhenNeeded",
    "FourK",
    "Av1",
    "FourKAndAv1",
    "Everything",
] as const;
export const convertedFormats = ["Automatic", "H264", "Hevc"] as const;

export type PlayerChoices = {
    skipBackSeconds: number;
    skipForwardSeconds: number;
    /** Null keeps the player's own timing. */
    controlsSeconds: number | null;
    /** What Left and Right do while the picture has the screen to itself. */
    arrows: "Skip" | "ShowControls";
    /** SET-27: the speed every new viewing starts at. */
    defaultSpeed: number;
};
export type ConversionChoices = {
    playOriginals: boolean;
    convert: (typeof convertChoices)[number];
    convertedFormat: (typeof convertedFormats)[number];
};

const one = <T>(choices: readonly T[], value: unknown, fallback: T) =>
    choices.includes(value as T) ? (value as T) : fallback;

/** A value this app doesn't know falls back on its own; the others stay. */
export function playerChoices(v: Record<string, unknown>): PlayerChoices {
    return {
        skipBackSeconds: one(skipSeconds, v.skipBackSeconds, 10),
        skipForwardSeconds: one(skipSeconds, v.skipForwardSeconds, 10),
        controlsSeconds: one<number | null>(
            controlsSeconds,
            v.controlsSeconds,
            null,
        ),
        arrows: v.arrows === "ShowControls" ? "ShowControls" : "Skip",
        defaultSpeed: one(playbackSpeeds, v.defaultSpeed, 1),
    };
}
export function conversionChoices(
    v: Record<string, unknown>,
): ConversionChoices {
    return {
        playOriginals: v.playOriginals !== false,
        convert: one(convertChoices, v.convert, "WhenNeeded"),
        convertedFormat: one(convertedFormats, v.convertedFormat, "Automatic"),
    };
}
export const controlsTimeout = (seconds: number | null, automaticMs: number) =>
    seconds !== null && controlsSeconds.includes(seconds)
        ? seconds * 1000
        : automaticMs;

/** What a conversion choice means for one video (width and height as the file has them). */
export function conversionRules(choices: ConversionChoices) {
    const { convert } = choices;
    return {
        everything: convert === "Everything",
        fourK: convert === "FourK" || convert === "FourKAndAv1",
        av1: convert === "Av1" || convert === "FourKAndAv1",
    };
}

/** SET-29: which episodes Next up offers. Null keeps every show. */
export type NextUpRule = { days: number | null; rewatches: boolean };
export const nextUpDays = [null, 30, 90, 180, 365] as const;
export const nextUpRule = (v: unknown): NextUpRule => {
    const rule = (v ?? {}) as Partial<NextUpRule>;
    return {
        days: typeof rule.days === "number" ? rule.days : null,
        rewatches: rule.rewatches === true,
    };
};
/** What Jellyfin's Next up is asked for on top of the usual; nothing when both are as they always were. */
export function nextUpParameters(
    rule: NextUpRule,
    now = new Date(),
): Record<string, string> {
    return {
        ...(rule.days && rule.days > 0
            ? {
                  nextUpDateCutoff: new Date(
                      now.getTime() - rule.days * 86_400_000,
                  )
                      .toISOString()
                      .replace(".000Z", "Z"),
              }
            : {}),
        ...(rule.rewatches ? { enableRewatching: "true" } : {}),
    };
}

/** SET-25: Downloads only where they can be kept. */
export const settingsGroupTitles = (downloads: boolean) => [
    tr("Account"),
    tr("Home"),
    tr("Appearance"),
    tr("Playback"),
    tr("Subtitles & languages"),
    tr("Sound & picture"),
    ...(downloads ? [tr("Downloads")] : []),
    tr("Devices & services"),
    tr("Help & about"),
];
