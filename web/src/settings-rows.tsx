/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React from "react";

/** One choice: its name at the start, what it is set to at the end. */
export function ChoiceRow({
    label,
    note,
    value,
    options,
    onChange,
    focus,
    busy,
}: {
    label: string;
    /** What is happening to it right now. */
    note?: string;
    value: string | number;
    options: readonly (readonly [string | number, string])[];
    onChange: (value: string) => void;
    focus?: string;
    busy?: boolean;
}) {
    const id = React.useId();
    return (
        <label className="choice-row">
            <span className="switch-copy">
                <span className="switch-text" id={id}>
                    {label}
                </span>
                {note && (
                    <small id={id + "note"} role="status">
                        {note}
                    </small>
                )}
            </span>
            <select
                aria-labelledby={id}
                aria-describedby={note && id + "note"}
                aria-disabled={busy}
                data-focus={focus}
                value={value}
                onChange={(e) => onChange(e.target.value)}
            >
                {options.map(([v, text]) => (
                    <option key={v} value={v}>
                        {text}
                    </option>
                ))}
            </select>
        </label>
    );
}

/**
 * The one on/off control for every boolean setting: a drawn switch (track and thumb)
 * at the row's end, its label at the start. The thumb carries the
 * state, and role="switch" tells assistive tech, so no On/Off text is needed.
 */
export function SwitchRow({
    label,
    captionId,
    checked,
    onChange,
    focus,
    busy,
}: {
    label: string;
    captionId: string;
    checked: boolean;
    onChange: (value: boolean) => void;
    focus?: string;
    busy?: boolean;
}) {
    const labelId = `${captionId}-label`;
    // The whole row is one label, so a click or tap anywhere on it flips the switch.
    return (
        <label className="switch-row">
            <span className="switch-copy">
                <span className="switch-text" id={labelId}>
                    {label}
                </span>
            </span>
            <input
                type="checkbox"
                role="switch"
                className="switch"
                data-focus={focus}
                aria-labelledby={labelId}
                aria-disabled={busy}
                checked={checked}
                onChange={(e) => onChange(e.target.checked)}
            />
        </label>
    );
}
