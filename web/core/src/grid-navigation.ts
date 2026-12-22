/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export const UNBOUNDED_TITLE_FONT_SCALE = 1.15;

export function fixedHeadCollapses(
    fontScale: number,
    contentFocused: boolean,
    assistiveServiceInUse: boolean,
): boolean {
    return (
        contentFocused &&
        !assistiveServiceInUse &&
        fontScale > UNBOUNDED_TITLE_FONT_SCALE
    );
}

export function fixedHeadInList(
    fontScale: number,
    assistiveServiceInUse: boolean,
): boolean {
    return assistiveServiceInUse && fontScale > UNBOUNDED_TITLE_FONT_SCALE;
}
