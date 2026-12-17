/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The physical end a viewing reached, held until the viewer seeks away from it.

/** How close to the end a position still counts as the end (as `atNaturalEnd`). */
export const END_TOLERANCE_S = 1.5;

export class PlaybackEnd {
    /** The decoder reached the end of the media (the held final frame). */
    current = false;
    /** Moves each time the end is left, so a completion begun there can tell it was abandoned. */
    generation = 0;

    /**
     * A seek to `at` (seconds) of an item `duration` long. Away from the end it
     * clears the end, and the next card follows the position again; true then.
     */
    leave(at: number, duration: number): boolean {
        if (!this.current) return false;
        if (duration > 0 && duration - at <= END_TOLERANCE_S) return false;
        this.current = false;
        this.generation++;
        return true;
    }
}

/** Whether the next card is up: at the physical end, or once the position reaches the trigger. */
export function nextCardDue(
    end: PlaybackEnd,
    positionMs: number,
    triggerMs: number | null,
): boolean {
    return end.current || (triggerMs !== null && positionMs >= triggerMs);
}
