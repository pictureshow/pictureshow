/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// What the film's player and the one for live TV have in common.
import { Fragment, useEffect, useRef, useState } from "react";
import { tr } from "@pictureshow/core";
import { Icon } from "./icons";
import { PLAYER_SHORTCUTS, playerShortcut } from "./player-keys";

export function VolumeControl({
    volume,
    muted,
    toggle,
    change,
}: {
    volume: number;
    muted: boolean;
    toggle: () => void;
    change: (level: number) => void;
}) {
    return (
        <div className="volume-control">
            <button
                className="icon-control"
                aria-label={muted ? tr("Unmute") : tr("Mute")}
                aria-keyshortcuts="M"
                title={muted ? tr("Unmute (M)") : tr("Mute (M)")}
                onClick={toggle}
            >
                <Icon name={muted || !volume ? "volume-off" : "audio"} />
            </button>
            <input
                aria-label={tr("Volume")}
                type="range"
                min="0"
                max="1"
                step=".05"
                value={muted ? 0 : volume}
                style={{ "--fill": muted ? 0 : volume } as React.CSSProperties}
                onChange={(e) => change(+e.target.value)}
            />
        </div>
    );
}

/** Whether the page fills the screen, and the way in and out; `say` gets why it doesn't work here. */
export function useFullscreen(
    root: React.RefObject<HTMLElement | null>,
    say: (text: string) => void,
) {
    const [on, setOn] = useState(() => !!document.fullscreenElement),
        available = document.fullscreenEnabled !== false;
    useEffect(() => {
        const changed = () => setOn(!!document.fullscreenElement);
        document.addEventListener("fullscreenchange", changed);
        return () => document.removeEventListener("fullscreenchange", changed);
    }, []);
    function toggle() {
        if (document.fullscreenElement) {
            void document.exitFullscreen?.().catch(() => {});
            return;
        }
        if (!available || !root.current?.requestFullscreen) {
            say(tr("This browser does not allow full screen here."));
            return;
        }
        void root.current
            .requestFullscreen()
            .catch(() =>
                say(
                    tr(
                        "Your browser blocked full screen. Try its own full-screen command.",
                    ),
                ),
            );
    }
    return { on, available, toggle };
}
export function FullscreenButton({
    on,
    toggle,
}: {
    on: boolean;
    toggle: () => void;
}) {
    return (
        <button
            // Not shown: CSS class names.
            className="icon-control fullscreen-control"
            aria-label={on ? tr("Exit full screen") : tr("Full screen")}
            title={on ? tr("Exit full screen (F)") : tr("Full screen (F)")}
            aria-keyshortcuts="F"
            onClick={toggle}
        >
            <Icon name={on ? "portrait" : "fullscreen"} />
        </button>
    );
}

/** What a key means in a player; `surfaces` are the picture and what lies behind it. */
export function shortcutOf(
    e: KeyboardEvent,
    ...surfaces: (HTMLElement | null)[]
) {
    const node = e.target instanceof HTMLElement ? e.target : null,
        // Not shown: CSS selector.
        field = node?.closest("input, select, textarea, [contenteditable]"),
        action = playerShortcut(e, {
            surface: !node || node === document.body || surfaces.includes(node),
            control: !!node?.closest(
                // Not shown: CSS selector.
                "button, a, summary, [role=button], [role=radio]",
            ),
            editable: !!field,
            range: field instanceof HTMLInputElement && field.type === "range",
        });
    if (!action) return;
    e.preventDefault();
    if (e.repeat && !["back", "forward", "louder", "quieter"].includes(action))
        return;
    return action;
}

/** Something said for a moment. */
export function useFlash() {
    const [said, setSaid] = useState(""),
        timer = useRef<ReturnType<typeof setTimeout>>(undefined);
    useEffect(() => () => clearTimeout(timer.current), []);
    return [
        said,
        (text: string, ms = 2000) => {
            setSaid(text);
            clearTimeout(timer.current);
            if (text) timer.current = setTimeout(() => setSaid(""), ms);
        },
    ] as const;
}

export function ShortcutList({ list = PLAYER_SHORTCUTS }) {
    return (
        <dl className="shortcut-list">
            {list.map(({ keys, action }, i) => (
                <div key={i}>
                    <dt>
                        {keys.map((group, g) => (
                            <Fragment key={g}>
                                {g > 0 && (
                                    <span className="shortcut-or">
                                        {" "}
                                        {
                                            // For translators: between two alternative keyboard shortcuts: "Space or K".
                                            tr("or")
                                        }{" "}
                                    </span>
                                )}
                                {group.map((key, k) => (
                                    <kbd key={k}>
                                        <span
                                            aria-hidden={
                                                key.name ? "true" : undefined
                                            }
                                        >
                                            {key.cap}
                                        </span>
                                        {key.name && (
                                            <span className="sr-only">
                                                {key.name}
                                            </span>
                                        )}
                                    </kbd>
                                ))}
                            </Fragment>
                        ))}
                    </dt>
                    <dd>{action}</dd>
                </div>
            ))}
        </dl>
    );
}
