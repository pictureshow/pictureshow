/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React from "react";
import { tr, trIn } from "@pictureshow/core";
import {
    normalizeSubtitleStyle,
    SUBTITLE_COLORS,
    SUBTITLE_EDGES,
    SUBTITLE_POSITIONS,
    type SubtitleStyle,
} from "../core/src/playback-settings";
import type { Preferences } from "./settings";
export type CaptionPreferences = Pick<
    Preferences,
    "subtitleSize" | "subtitleBackground" | "subtitleStyle"
>;
export function captionCSS(value: Partial<CaptionPreferences>) {
    const s = normalizeSubtitleStyle(value.subtitleStyle);
    const shadow =
        s.edge === "Outline"
            ? ["1px 1px", "1px -1px", "-1px 1px", "-1px -1px"]
                  .map((offset) => offset + " 1px " + s.edgeColor)
                  .join(",")
            : s.edge === "Shadow"
              ? "2px 2px 3px " + s.edgeColor
              : s.edge === "None"
                ? "none"
                : undefined;
    const box = value.subtitleBackground === "Box";
    return {
        color: s.foreground === "System" ? undefined : s.foreground,
        textShadow: shadow,
        fontWeight: s.bold ? "bold" : undefined,
        fontStyle: s.italic ? "italic" : undefined,
        backgroundColor: box
            ? // Not shown: CSS color value.
              "color-mix(in srgb," +
              s.backgroundColor +
              " " +
              s.backgroundOpacity +
              "%,transparent)"
            : undefined,
    } as React.CSSProperties;
}
function captionOptionLabel(option: string): string {
    switch (option) {
        case "System":
            // For translators: uses the system or browser default for this subtitle style setting.
            return tr("System");
        case "Small":
            return tr("Small");
        case "Normal":
            return trIn("text size", "Normal");
        case "Large":
            return tr("Large");
        case "ExtraLarge":
            return tr("Extra large");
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
        case "None":
            return trIn("subtitle edge or background", "None");
        case "Outline":
            return tr("Outline");
        case "Shadow":
            return tr("Shadow");
        case "Box":
            return tr("Box");
        case "Authored":
            // For translators: keeps the subtitle position set by the video file itself.
            return tr("Authored");
        case "Bottom":
            return tr("Bottom");
        case "Middle":
            return tr("Middle");
        case "Top":
            return tr("Top");
        default:
            return option;
    }
}
export function CaptionEditor({
    value,
    change,
}: {
    value: CaptionPreferences;
    change: (v: CaptionPreferences) => void;
}) {
    const style = value.subtitleStyle;
    function field<K extends keyof SubtitleStyle>(key: K, v: SubtitleStyle[K]) {
        change({
            ...value,
            subtitleStyle: normalizeSubtitleStyle({ ...style, [key]: v }),
        });
    }
    const choices = (
        name: string,
        v: string,
        options: readonly string[],
        set: (v: string) => void,
    ) => (
        <label className="ps-line">
            {name}
            <select value={v} onChange={(e) => set(e.target.value)}>
                {options.map((o) => (
                    <option key={o} value={o}>
                        {captionOptionLabel(o)}
                    </option>
                ))}
            </select>
        </label>
    );
    return (
        <div className="caption-editor">
            <div
                className="caption-example"
                style={{
                    alignItems:
                        style.position === "Top"
                            ? "start"
                            : style.position === "Middle"
                              ? "center"
                              : "end",
                }}
            >
                <span
                    style={{
                        fontSize:
                            {
                                System: 1,
                                Small: 0.75,
                                Normal: 1,
                                Large: 1.25,
                                ExtraLarge: 1.5,
                            }[value.subtitleSize] + "em",
                        background:
                            value.subtitleBackground === "None"
                                ? "transparent"
                                : "#0009",
                        ...captionCSS(value),
                    }}
                >
                    {tr("The night is still young.")}
                </span>
            </div>
            {choices(
                tr("Subtitle size"),
                value.subtitleSize,
                ["System", "Small", "Normal", "Large", "ExtraLarge"],
                (v) =>
                    change({
                        ...value,
                        subtitleSize: v as Preferences["subtitleSize"],
                    }),
            )}
            {choices(
                tr("Text colour"),
                style.foreground,
                SUBTITLE_COLORS,
                (v) => field("foreground", v),
            )}
            {choices(tr("Edge"), style.edge, SUBTITLE_EDGES, (v) =>
                field("edge", v),
            )}
            {["Outline", "Shadow"].includes(style.edge) &&
                choices(
                    tr("Edge colour"),
                    style.edgeColor,
                    SUBTITLE_COLORS.slice(1),
                    (v) => field("edgeColor", v),
                )}
            {choices(
                tr("Position"),
                style.position,
                SUBTITLE_POSITIONS,
                (v) => field("position", v),
            )}
            {choices(
                tr("Subtitle background"),
                value.subtitleBackground,
                ["System", "None", "Shadow", "Box"],
                (v) =>
                    change({
                        ...value,
                        subtitleBackground:
                            v as Preferences["subtitleBackground"],
                    }),
            )}
            {value.subtitleBackground === "Box" &&
                choices(
                    tr("Box colour"),
                    style.backgroundColor,
                    SUBTITLE_COLORS.slice(1),
                    (v) => field("backgroundColor", v),
                )}
            {(
                [
                    ["bold", tr("Bold")],
                    ["italic", tr("Italic")],
                    ["overrideEmbedded", tr("Override embedded styles")],
                ] as const
            ).map(([k, label]) => (
                <button
                    key={k}
                    className="ps-choice"
                    aria-pressed={style[k]}
                    onClick={() => field(k, !style[k])}
                >
                    {label}
                    <span className="switch-face">
                        {style[k] ? tr("On") : tr("Off")}
                    </span>
                </button>
            ))}
            <p>
                {tr(
                    "Applies to text subtitles. Subtitles drawn into the video keep their original appearance.",
                )}
            </p>
        </div>
    );
}
