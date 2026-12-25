/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The video in a small window of its own, over whatever else the viewer has open (TOUCH-15). The browser draws
// that window: the picture and its own buttons, which work through the media session.
type SafariVideo = HTMLVideoElement & {
    webkitSupportsPresentationMode?: (mode: string) => boolean;
    webkitSetPresentationMode?: (mode: string) => void;
    webkitPresentationMode?: string;
};
const SMALL = "picture-in-picture";

export function pictureInPictureHere(el: HTMLVideoElement | null): boolean {
    if (!el) return false;
    return (
        (!!document.pictureInPictureEnabled && !el.disablePictureInPicture) ||
        !!(el as SafariVideo).webkitSupportsPresentationMode?.(SMALL)
    );
}
export async function togglePictureInPicture(el: HTMLVideoElement) {
    if (document.pictureInPictureEnabled) {
        if (document.pictureInPictureElement)
            await document.exitPictureInPicture();
        else await el.requestPictureInPicture();
        return;
    }
    const safari = el as SafariVideo;
    safari.webkitSetPresentationMode?.(
        safari.webkitPresentationMode === SMALL ? "inline" : SMALL,
    );
}
