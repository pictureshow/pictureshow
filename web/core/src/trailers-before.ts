/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Translated from core/src/commonMain/kotlin/app/pictureshow/core/playback/TrailersBefore.kt.
import { encode, type Item, type Jellyfin } from "./index";

/**
 * PLAY-36: whether trailers may stand before this play. Only a film, and only from its start: whoever resumes it or
 * watches with others wants the film.
 */
export const trailersMayPlay = (
    film: Pick<Item, "Type">,
    startMs: number,
    wanted: boolean,
    grouped = false,
) => wanted && film.Type === "Movie" && startMs <= 0 && !grouped;

/** What the server wants shown before a film: nothing on most, a plugin adds them. No answer is nothing. */
export const trailersBefore = (client: Jellyfin, film: Item) =>
    client.catalog<{ Items?: Item[] }>(`Items/${encode(film.Id)}/Intros`).then(
        (page) => (page.Items ?? []).filter((i) => i.Id !== film.Id),
        () => [],
    );

const TO_BEGIN_MS = 4000,
    STANDS_STILL_MS = 8000;
/**
 * PLAY-36: when the film stops waiting for a trailer: it hasn't begun within four seconds, or has stood still for eight.
 * One for each trailer; `givesWay` is asked again and again with where the trailer is, or null while it has no picture.
 */
export class TrailerPatience {
    private last = 0;
    private begun = false;
    constructor(private movedAt: number) {}
    givesWay(now: number, position: number | null, paused: boolean) {
        // Forward or back: a trailer the viewer rewinds isn't standing still.
        if (position !== null && position !== this.last) {
            this.last = position;
            this.begun = true;
            this.movedAt = now;
        }
        // The viewer's own pause may last as long as it likes.
        if (paused) this.movedAt = now;
        return (
            now - this.movedAt > (this.begun ? STANDS_STILL_MS : TO_BEGIN_MS)
        );
    }
}
