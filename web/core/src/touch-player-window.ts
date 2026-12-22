/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export function touchPlayerBack(sheetOpen: boolean, menuOpen: boolean): string {
    if (sheetOpen) return "close-sheet";
    if (menuOpen) return "close-menu";
    return "exit";
}

export type PictureInPictureState = {
    tvInterface: boolean;
    deviceSupports: boolean;
    hasVideo: boolean;
    error: boolean;
    switching: boolean;
    exiting: boolean;
    atEnd: boolean;
    handedOff: boolean;
};

export function pictureInPictureAllowed(state: PictureInPictureState): boolean {
    return (
        !state.tvInterface &&
        state.deviceSupports &&
        state.hasVideo &&
        !state.error &&
        !state.switching &&
        !state.exiting &&
        !state.atEnd &&
        !state.handedOff
    );
}

export type PictureInPictureAction = {
    action: string;
    enabled: boolean;
};

export function pictureInPictureActions(
    primary: string | null | undefined,
    canSeekBack: boolean,
    canSeekForward: boolean,
): PictureInPictureAction[] {
    return [
        { action: "back10", enabled: canSeekBack },
        { action: primary === "pause" ? "pause" : "play", enabled: primary != null },
        { action: "forward10", enabled: canSeekForward },
    ];
}

export const PIP_MAX_RATIO_NUMERATOR = 239;
export const PIP_MAX_RATIO_DENOMINATOR = 100;

function gcd(a: number, b: number): number {
    let x = a;
    let y = b;
    while (y !== 0) {
        const t = x % y;
        x = y;
        y = t;
    }
    return x;
}

export function pictureInPictureAspect(
    width: number,
    height: number,
    pixelRatio = 1,
): [number, number] {
    if (width <= 0 || height <= 0) return [16, 9];
    const shownWidth = Math.max(
        1,
        Math.trunc(width * (pixelRatio > 0 ? pixelRatio : 1)),
    );
    const ratio = shownWidth / height;
    const max = PIP_MAX_RATIO_NUMERATOR / PIP_MAX_RATIO_DENOMINATOR;
    if (ratio > max) return [PIP_MAX_RATIO_NUMERATOR, PIP_MAX_RATIO_DENOMINATOR];
    if (ratio < 1 / max) return [PIP_MAX_RATIO_DENOMINATOR, PIP_MAX_RATIO_NUMERATOR];
    const divisor = gcd(shownWidth, height);
    return [shownWidth / divisor, height / divisor];
}
