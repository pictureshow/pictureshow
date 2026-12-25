/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// A Play that has to ask the server first opens the player only over the page it was pressed on.
let page = 0,
    latest = 0,
    asking: string | undefined;
export function pageChanged() {
    page++;
    asking = undefined;
}
/** Asked at the press; the answer says whether that page is still in front. */
export function pageInFront() {
    const own = page;
    return () => own === page;
}
/** One start at a time: the same press again waits with the first, another title takes its place. */
export async function onceInFront(
    id: string,
    start: (still: () => boolean) => Promise<boolean>,
) {
    if (asking === id) return true;
    const own = ++latest,
        front = pageInFront(),
        still = () => front() && own === latest;
    asking = id;
    try {
        return (await start(still)) || !still();
    } catch (error) {
        if (still()) throw error;
        return true;
    } finally {
        if (own === latest) asking = undefined;
    }
}
