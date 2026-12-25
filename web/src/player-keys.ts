/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "@pictureshow/core";
// PLAY-29: the web and desktop player keyboard, shown by the ? sheet.
/** One key as drawn on a keycap, with its spoken name when the cap is a symbol. */
export type ShortcutKey = { cap: string; name?: string };
/**
 * The ? sheet: each row lists alternative key groups ("Space" or "K"); the keys
 * inside a group are pressed for its two directions (← back, → forward).
 */
export const PLAYER_SHORTCUTS: ReadonlyArray<{
    keys: ShortcutKey[][];
    action: string;
}> = [
    {
        keys: [
            [
                {
                    get cap() {
                        // For translators: key on a keyboard.
                        return tr("Space");
                    },
                },
            ],
            [{ cap: "K" }],
        ],
        get action() {
            return tr("Play or pause");
        },
    },
    {
        keys: [
            [
                {
                    cap: "\u2190",
                    get name() {
                        return tr("Left arrow");
                    },
                },
                {
                    cap: "\u2192",
                    get name() {
                        return tr("Right arrow");
                    },
                },
            ],
            [{ cap: "J" }, { cap: "L" }],
        ],
        get action() {
            return tr("Back or forward 10 seconds");
        },
    },
    {
        keys: [[{ cap: "F" }]],
        get action() {
            return tr("Full screen");
        },
    },
    {
        keys: [[{ cap: "M" }]],
        get action() {
            return tr("Mute or unmute");
        },
    },
    {
        keys: [
            [
                {
                    cap: "\u2212",
                    get name() {
                        return tr("Minus");
                    },
                },
                {
                    cap: "+",
                    get name() {
                        return tr("Plus");
                    },
                },
            ],
        ],
        get action() {
            return tr("Volume down or up");
        },
    },
    {
        keys: [
            [
                {
                    cap: "<",
                    get name() {
                        return tr("Less than");
                    },
                },
                {
                    cap: ">",
                    get name() {
                        return tr("Greater than");
                    },
                },
            ],
        ],
        get action() {
            return tr("Slower or faster");
        },
    },
    {
        keys: [
            [
                {
                    get cap() {
                        // For translators: key on a keyboard.
                        return tr("Enter");
                    },
                },
            ],
        ],
        get action() {
            return tr("Show the controls");
        },
    },
    {
        keys: [
            [
                {
                    get cap() {
                        // For translators: short label on the Escape key of a keyboard.
                        return tr("Esc");
                    },
                    get name() {
                        // For translators: key on a keyboard.
                        return tr("Escape");
                    },
                },
            ],
        ],
        get action() {
            return tr(
                "Close a panel, hide the controls, then leave the player",
            );
        },
    },
    {
        keys: [
            [
                {
                    cap: "?",
                    get name() {
                        return tr("Question mark");
                    },
                },
            ],
        ],
        get action() {
            return tr("This list");
        },
    },
];
/**
 * PLAY-29: which player shortcut a key press means, given what has focus.
 * Space keeps its meaning on buttons and form controls; arrows keep moving
 * between focused controls and sliders, and seek only from the picture.
 */
export function playerShortcut(
    e: Pick<KeyboardEvent, "key" | "ctrlKey" | "metaKey" | "altKey">,
    target: {
        surface: boolean;
        control: boolean;
        editable: boolean;
        range: boolean;
    },
):
    | "toggle"
    | "back"
    | "forward"
    | "fullscreen"
    | "mute"
    | "louder"
    | "quieter"
    | "faster"
    | "slower"
    | "help"
    | undefined {
    if (e.ctrlKey || e.metaKey || e.altKey) return undefined;
    const typing = target.editable && !target.range;
    switch (e.key) {
        case " ":
            return target.surface && !target.control && !target.editable
                ? "toggle"
                : undefined;
        case "k":
        case "K":
            return typing ? undefined : "toggle";
        case "ArrowLeft":
        case "ArrowRight":
            return target.surface && !target.control && !target.editable
                ? e.key === "ArrowLeft"
                    ? "back"
                    : "forward"
                : undefined;
        case "j":
        case "J":
            return typing ? undefined : "back";
        case "l":
        case "L":
            return typing ? undefined : "forward";
        case "f":
        case "F":
            return typing ? undefined : "fullscreen";
        case "m":
        case "M":
            return typing ? undefined : "mute";
        case "+":
        case "=":
            return typing ? undefined : "louder";
        case "-":
        case "_":
            return typing ? undefined : "quieter";
        case ">":
            return typing ? undefined : "faster";
        case "<":
            return typing ? undefined : "slower";
        case "?":
            return typing ? undefined : "help";
        default:
            return undefined;
    }
}
