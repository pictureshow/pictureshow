/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-62 and OFF-08: which place counts when a title is started right after it was left, and what becomes of one the
// server refused, also after the tab was closed.
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ClientError, type Item, type Jellyfin } from "@pictureshow/core";

type Places = typeof import("./last-stop");
let page: Places;
const disk = new Map<string, string>();
/** The tab is closed and opened again: only what the browser wrote down is left. */
async function openTab() {
    vi.resetModules();
    page = await import("./last-stop");
}
beforeEach(async () => {
    disk.clear();
    vi.stubGlobal("localStorage", {
        getItem: (k: string) => disk.get(k) ?? null,
        setItem: (k: string, v: string) => void disk.set(k, v),
        removeItem: (k: string) => void disk.delete(k),
    });
    vi.useFakeTimers({ now: Date.parse("2026-12-24T20:00:00Z") });
    await openTab();
});
afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
});

const film = {
    Id: "film",
    Name: "Film",
    Type: "Movie",
    RunTimeTicks: 6000e7,
} as Item;
type Data = NonNullable<Item["UserData"]>;
/** One person's Jellyfin, holding one film. */
function household(user = "one", data: Data = {}) {
    const server = {
        data: { PlaybackPositionTicks: 0, Played: false, ...data } as Data,
        up: true,
        refuses: undefined as string | undefined,
        writes: [] as Data[],
        client: undefined as unknown as Jellyfin,
    };
    server.client = {
        server: { id: "home" },
        account: { user: { Id: user }, accessToken: "secret-token" },
        request: async (path: string, body?: Data) => {
            if (server.refuses) throw new ClientError(server.refuses, "No.");
            if (!server.up) throw new ClientError("NETWORK", "Gone.");
            if (body) {
                server.writes.push(body);
                Object.assign(server.data, JSON.parse(JSON.stringify(body)));
            }
            return { ...server.data };
        },
    } as unknown as Jellyfin;
    return server;
}
type Server = ReturnType<typeof household>;
/** Watched here from `from`, stopped at `at` (seconds), and the server never took the stop. */
async function refusedStop(
    s: Server,
    at = 900,
    start = "2026-12-24T20:00:00Z",
) {
    const keeper = new page.PlaceKeeper(s.client, film);
    keeper.opened({ ...s.data });
    s.data.LastPlayedDate = start;
    await keeper.started();
    await vi.advanceTimersByTimeAsync(60_000);
    s.up = false;
    keeper.left(at * 1e7).refused();
    return keeper;
}
const kept = (s: Server) => page.unsavedTicks(s.client, "film");

it("a stop the server hasn't taken counts for more than its answer; one it has gives way to it", () => {
    const { client } = household();
    expect(page.resumeTicks(client, "film", 5e7, 7e7)).toBe(7e7);
    const keeper = new page.PlaceKeeper(client, film);
    keeper.opened({});
    const stop = keeper.left(900e7);
    expect(page.resumeTicks(client, "film", 5e7, 7e7)).toBe(900e7);
    stop.refused();
    expect(page.hasUnsavedStop(client)).toBe(true);
    stop.saved();
    expect(page.hasUnsavedStop(client)).toBe(false);
    expect(disk.size).toBe(0);
    // Another screen has gone on since.
    expect(page.resumeTicks(client, "film", 5e7, 950e7)).toBe(950e7);
    // No answer: what was seen here last, not the page's older copy.
    expect(page.resumeTicks(client, "film", 5e7, undefined)).toBe(900e7);
});
it("a page's old copy neither hides the place nor brings one back", () => {
    const { client } = household(),
        card = (PlaybackPositionTicks: number, Played = false) => ({
            ...film,
            UserData: { PlaybackPositionTicks, Played },
        });
    new page.PlaceKeeper(client, film).left(900e7);
    expect(page.resumeRoute(client, card(0, true))).toMatchObject({
        start: 900,
        resume: true,
    });
    new page.PlaceKeeper(client, film).left(6000e7, true);
    expect(page.resumeRoute(client, card(900e7))).toMatchObject({
        start: 0,
        resume: false,
    });
    page.forgetStop(client, "film");
    expect(page.resumeRoute(client, card(5e7))).toMatchObject({
        start: 5,
        resume: true,
    });
});
it("a refused stop is sent by itself once the server is back, also by the next tab", async () => {
    const s = household();
    await refusedStop(s);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(page.hasUnsavedStop(s.client)).toBe(true);
    expect(JSON.stringify([...disk])).not.toContain("secret-token");

    await openTab();
    expect(kept(s)).toBeUndefined();
    await page.sendKeptPlaces(s.client);
    // Still gone: the place is there for whoever presses Resume.
    expect(kept(s)).toBe(900e7);
    s.up = true;
    await vi.advanceTimersByTimeAsync(30_000);
    expect(s.data.PlaybackPositionTicks).toBe(900e7);
    expect(kept(s)).toBeUndefined();
    expect(disk.size).toBe(0);
    await vi.advanceTimersByTimeAsync(3_600_000);
    expect(s.writes).toHaveLength(1);
});
it("a tab closed on a pause, or while reports failed, loses nothing", async () => {
    for (const how of ["keep", "untold"] as const) {
        const s = household("two" + how),
            keeper = new page.PlaceKeeper(s.client, film);
        keeper.opened({ ...s.data });
        keeper.told(500e7);
        s.data.PlaybackPositionTicks = 500e7;
        keeper[how](900e7);
        await openTab();
        await page.sendKeptPlaces(s.client);
        expect(s.data.PlaybackPositionTicks, how).toBe(900e7);
        // Told since: nothing waits any more.
        keeper.told(950e7);
        expect(disk.size, how).toBe(0);
    }
});
it("a report that landed after the stop, and was thought lost, is this browser's own", async () => {
    const s = household(),
        keeper = await refusedStop(s);
    keeper.untold(890e7);
    s.data.PlaybackPositionTicks = 890e7;
    s.up = true;
    await openTab();
    await page.sendKeptPlaces(s.client);
    expect(s.data.PlaybackPositionTicks).toBe(900e7);
});

const stop = "2026-12-24T20:01:00Z",
    later = "2026-12-24T20:30:00Z",
    earlier = "2026-12-24T19:00:00Z";
it.each([
    ["watched after our stop", {}, { LastPlayedDate: later }, false],
    [
        "watched again after it",
        { Played: true },
        { LastPlayedDate: later },
        false,
    ],
    ["watched elsewhere before it", {}, { LastPlayedDate: earlier }, true],
    ["marked by a client that says no time", {}, {}, false],
    ["watched before, and watched again here", { Played: true }, {}, true],
])("%s (OFF-08)", async (_, before: Data, since: Data, ours) => {
    const s = household("one", before);
    await refusedStop(s);
    expect(stop > s.data.LastPlayedDate!).toBe(true);
    Object.assign(s.data, { Played: true, PlaybackPositionTicks: 0 }, since);
    s.up = true;
    await openTab();
    await page.sendKeptPlaces(s.client);
    expect(s.data.PlaybackPositionTicks).toBe(ours ? 900e7 : 0);
    expect(kept(s)).toBeUndefined();
    expect(disk.size).toBe(0);
});
it("a start of today doesn't make yesterday's waiting place look old", async () => {
    const s = household("one", { Played: true, LastPlayedDate: earlier });
    await refusedStop(s);
    await vi.advanceTimersByTimeAsync(86_400_000);
    await openTab();
    s.up = true;
    // Opened again and closed before anything of it was told.
    const today = new page.PlaceKeeper(s.client, film);
    today.opened({ ...s.data });
    s.data.LastPlayedDate = new Date().toISOString();
    await today.started();
    page.settleStop(s.client, "film", s.data);
    await page.sendKeptPlaces(s.client);
    expect(s.data.PlaybackPositionTicks).toBe(900e7);
});
it("a place another device set meanwhile stands", async () => {
    const s = household();
    await refusedStop(s);
    s.data.PlaybackPositionTicks = 2000e7;
    page.settleStop(s.client, "film", s.data);
    expect(kept(s)).toBeUndefined();
    s.up = true;
    await vi.advanceTimersByTimeAsync(3_600_000);
    expect(s.data.PlaybackPositionTicks).toBe(2000e7);
});
it("a kept place belongs to one viewer on one server, and waits for the next sign-in", async () => {
    const [ann, bob] = [household("ann"), household("bob")];
    await refusedStop(ann);
    page.forgetStop(bob.client, "film");
    expect(kept(bob)).toBeUndefined();
    expect(kept(ann)).toBe(900e7);
    ann.up = true;
    ann.refuses = "EXPIRED";
    await vi.advanceTimersByTimeAsync(3_600_000);
    ann.refuses = undefined;
    await page.sendKeptPlaces(bob.client);
    expect(bob.writes).toEqual([]);
    await page.sendKeptPlaces(ann.client);
    expect(ann.data.PlaybackPositionTicks).toBe(900e7);

    await refusedStop(ann, 1200);
    page.forgetPlaces(
        ann.client.account!.server
            ? ann.client.account!
            : ({ ...ann.client.account!, server: ann.client.server } as never),
    );
    expect(disk.size).toBe(0);
    expect(kept(ann)).toBeUndefined();
});

it("doesn't call an episode finished once it was opened again, though its place is saved", async () => {
    const s = household(),
        first = new page.PlaceKeeper(s.client, film);
    first.opened({ ...s.data });
    await first.started();
    s.up = false;
    const finished = first.left(5300e7, true);
    finished.refused();
    const again = new page.PlaceKeeper(s.client, film);
    again.opened({ ...s.data });
    again.left(1200e7).refused();
    s.up = true;
    // What waits for this title by now is the newer place.
    await finished.again();
    expect(s.data.PlaybackPositionTicks).toBe(1200e7);
    expect(finished.counts()).toBe(false);
});
