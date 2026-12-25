/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-06: what a long list goes on to while its first titles play.
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ListReader } from "../core/src/title-lists";
import type { PlayQueue } from "./catalog-base";
import {
    goOnReading,
    oneMore,
    saidCutShort,
    stopReading,
    wholeQueue,
} from "./playing-list";

const title = (Id: string, Type = "Movie") => ({ Id, Name: Id, Type }),
    list = [title("a"), title("show", "Series"), title("b")];
beforeEach(() => void vi.useFakeTimers());
afterEach(() => {
    stopReading();
    vi.useRealTimers();
});
/** A list whose show the server gives only on the `on`th time it is asked. */
async function playing(on: number) {
    const page = vi.fn(async () =>
            page.mock.calls.length < on
                ? null
                : { items: [title("e1", "Episode")], total: 1 },
        ),
        reader = new ListReader(list, page),
        first = await reader.read(300),
        queue: PlayQueue = {
            ids: first.map((t) => t.Id),
            titles: first,
            index: 0,
            name: "List",
            list: goOnReading(reader, first),
        };
    return { page, queue };
}

it("plays on with what a second try brings", async () => {
    const { queue } = await playing(3),
        next = oneMore(queue, 60_000);
    expect(queue.ids).toEqual(["a"]);
    await vi.advanceTimersByTimeAsync(3_000);
    expect(await next).toBe("e1");
    expect(wholeQueue(queue)).toMatchObject({
        ids: ["a", "e1", "b"],
        index: 0,
    });
});
it("gives up after four pauses, and asks no more once the player is closed", async () => {
    const lost = await playing(99);
    await vi.advanceTimersByTimeAsync(200_000);
    expect(lost.page).toHaveBeenCalledTimes(6);
    expect(await oneMore(lost.queue, 8_000)).toBeUndefined();
    saidCutShort(lost.queue);

    const left = await playing(99);
    stopReading();
    await vi.advanceTimersByTimeAsync(200_000);
    expect(left.page).toHaveBeenCalledTimes(2);
});
