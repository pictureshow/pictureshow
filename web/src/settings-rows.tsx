/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React from "react";

/** One choice: its name and what it does at the start, what it is set to at the end. */
export function ChoiceRow({
    label,
    help,
    value,
    options,
    onChange,
    focus,
    busy,
}: {
    label: string;
    help?: string;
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
                {help && (
                    <span className="muted switch-caption" id={id + "help"}>
                        {help}
                    </span>
                )}
            </span>
            <select
                aria-labelledby={id}
                aria-describedby={help ? id + "help" : undefined}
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
 * at the row's end, its label and help text at the start. The thumb carries the
 * state, and role="switch" tells assistive tech, so no On/Off text is needed.
 */
export function SwitchRow({
    label,
    caption,
    captionId,
    checked,
    onChange,
    focus,
    busy,
}: {
    label: string;
    caption: string;
    captionId: string;
    checked: boolean;
    onChange: (value: boolean) => void;
    focus?: string;
    busy?: boolean;
}) {
    const labelId = `${captionId}-label`;
    // The whole row (title and help text) is one label, so a click or tap anywhere
    // on it flips the switch. aria-labelledby keeps the name to the title alone;
    // the help text is the description.
    return (
        <label className="switch-row">
            <span className="switch-copy">
                <span className="switch-text" id={labelId}>
                    {label}
                </span>
                <span className="muted switch-caption" id={captionId}>
                    {caption}
                </span>
            </span>
            <input
                type="checkbox"
                role="switch"
                className="switch"
                data-focus={focus}
                aria-labelledby={labelId}
                aria-describedby={captionId}
                aria-disabled={busy}
                checked={checked}
                onChange={(e) => onChange(e.target.checked)}
            />
        </label>
    );
}
