/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Two viewers in one group on a made-up server (SYN-03, SYN-08): what Play on a title does to the group.
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Jellyfin } from "@pictureshow/core";
import { SyncEngine } from "./sync-engine";

const LENGTH = 100_0000000n,
    GROUP = "group";
type Socket = {
    onmessage?: (e: { data: string }) => void;
    onclose?: () => void;
};
let lines: Map<string, Socket>, server: Server, stops: (() => void)[];

/** Jellyfin's part: one group, its queue, and a word to everybody for each change. */
class Server {
    asked: { who: string; what: string; body: any }[] = [];
    members = new Set<string>();
    unseen = new Set<string>();
    queue?: { ItemId: string; PlaylistItemId: string };
    start = 0;
    /** So many requests from "a" come to nothing. */
    lost = 0;
    state = "Idle";
    /** Messages are kept back until `deliver`. */
    held?: [string, object][];
    private made = 0;
    private tick = 0;
    stamp = () =>
        new Date(Date.now()).toISOString().replace("Z", "") +
        String(++this.tick).padStart(4, "0") +
        "Z";
    tell(who: string, MessageType: string, Data: object) {
        if (this.held) return void this.held.push([who, { MessageType, Data }]);
        lines.get(who)?.onmessage?.({
            data: JSON.stringify({ MessageType, Data }),
        });
    }
    deliver() {
        const held = this.held ?? [];
        this.held = undefined;
        for (const [who, message] of held)
            lines.get(who)?.onmessage?.({ data: JSON.stringify(message) });
    }
    update(who: string, Type: string, Data: unknown) {
        this.tell(who, "SyncPlayGroupUpdate", { GroupId: GROUP, Type, Data });
    }
    all(tell: (who: string) => void) {
        for (const who of this.members) tell(who);
    }
    joined(who: string) {
        this.update(who, "GroupJoined", {
            GroupId: GROUP,
            GroupName: "Evening",
            State: this.state,
            Participants: [...this.members],
            LastUpdatedAt: this.stamp(),
        });
    }
    playQueue(who: string) {
        this.update(who, "PlayQueue", {
            Reason: "NewPlaylist",
            Playlist: this.queue ? [this.queue] : [],
            PlayingItemIndex: this.queue ? 0 : -1,
            StartPositionTicks: this.start,
            IsPlaying: false,
            RepeatMode: "RepeatNone",
            ShuffleMode: "Sorted",
            LastUpdate: this.stamp(),
        });
    }
    become(state: string) {
        this.state = state;
        this.all((who) =>
            this.update(who, "StateUpdate", { State: state, Reason: "Ready" }),
        );
    }
    command(Command: string, PositionTicks: number, when = Date.now()) {
        this.all((who) =>
            this.tell(who, "SyncPlayCommand", {
                GroupId: GROUP,
                PlaylistItemId: this.queue!.PlaylistItemId,
                Command,
                PositionTicks,
                When: new Date(when).toISOString(),
                EmittedAt: this.stamp(),
            }),
        );
    }
    request(who: string, what: string, body: any) {
        if (who === "a" && this.lost) {
            this.lost--;
            throw new Error("Lost");
        }
        this.asked.push({ who, what, body });
        if (what === "New" || what === "Join") {
            this.members.add(who);
            this.joined(who);
            if (this.queue) this.playQueue(who);
        } else if (what === "SetNewQueue") {
            const ItemId = body.PlayingQueue[body.PlayingItemPosition];
            if (this.unseen.has(ItemId)) return;
            this.queue = { ItemId, PlaylistItemId: "entry" + ++this.made };
            this.start = body.StartPositionTicks;
            this.all((one) => this.playQueue(one));
            this.become("Waiting");
        }
    }
    picks = () => this.asked.filter((a) => a.what === "SetNewQueue");
}

function viewer(name: string) {
    const client = {
        server: { id: "server", url: "https://jellyfin.example" },
        account: {
            server: { id: "server", url: "https://jellyfin.example" },
            user: {
                Id: name,
                Policy: { SyncPlayAccess: "CreateAndJoinGroups" },
            },
            accessToken: name,
            deviceId: name,
        },
        request: async (path: string, body: unknown) => {
            if (path === "GetUtcTime") {
                const now = new Date().toISOString();
                return {
                    RequestReceptionTime: now,
                    ResponseTransmissionTime: now,
                };
            }
            server.request(name, path.replace("SyncPlay/", ""), body);
        },
    } as unknown as Jellyfin;
    let unbind: (() => void) | undefined;
    const me = {
        opened: [] as string[],
        item: undefined as string | undefined,
        at: 0n,
        playing: false,
        ready: true,
        failed: false,
        /** So far beside the place it is sent to does this player land. */
        beside: 0n,
        moves: 0,
        engine: new SyncEngine(
            client,
            () => {},
            (id, seconds) => {
                me.opened.push(id);
                if (me.follows) me.play(id, seconds);
            },
        ),
        /** The app opens what the group says; off, it is slower than the group. */
        follows: true,
        /** A player with this title opens. */
        play(id: string, seconds = 0) {
            me.leave();
            me.item = id;
            me.at = BigInt(Math.round(seconds * 1e7));
            unbind = me.engine.bind({
                sourceIdentity: {},
                failed: () => me.failed,
                snapshot: () => ({
                    itemId: id,
                    positionTicks: me.at,
                    durationTicks: me.ready ? LENGTH : 0n,
                    ready: me.ready,
                    buffering: !me.ready,
                    playing: me.playing,
                    playWhenReady: me.playing,
                    seekable: me.ready,
                }),
                apply: (ticks: bigint | null, playing: boolean | null) => {
                    if (ticks !== null) {
                        me.at = ticks + me.beside;
                        me.moves++;
                    }
                    if (playing !== null) me.playing = playing;
                    return ticks !== null;
                },
            } as Parameters<SyncEngine["bind"]>[0]);
        },
        leave() {
            unbind?.();
            unbind = undefined;
            me.item = undefined;
        },
        line(up: boolean) {
            if (up)
                lines.get(name)!.onmessage!({
                    data: JSON.stringify({
                        MessageType: "ForceKeepAlive",
                        Data: 60,
                    }),
                });
            else lines.get(name)!.onclose!();
        },
    };
    stops.push(me.engine.connect(), () => me.leave());
    me.line(true);
    return me;
}
const settle = (ms = 600) => vi.advanceTimersByTimeAsync(ms);
/** Two viewers watch "film" from its beginning. */
async function watching() {
    const a = viewer("a"),
        b = viewer("b");
    void a.engine.create("Evening");
    await settle();
    void b.engine.join(GROUP);
    await settle();
    a.play("film");
    await settle();
    server.command("Unpause", 0);
    server.become("Playing");
    await settle(10_000);
    expect([a.item, b.item]).toEqual(["film", "film"]);
    expect([a.playing, b.playing]).toEqual([true, true]);
    server.asked.length = 0;
    a.opened.length = b.opened.length = 0;
    return { a, b };
}

beforeEach(() => {
    vi.useFakeTimers();
    lines = new Map();
    stops = [];
    server = new Server();
    vi.stubGlobal("window", globalThis);
    vi.stubGlobal("document", {
        hidden: false,
        addEventListener() {},
        removeEventListener() {},
    });
    vi.stubGlobal(
        "WebSocket",
        class {
            readyState = 1;
            constructor(url: URL) {
                lines.set(url.searchParams.get("deviceId")!, this as Socket);
            }
            send() {}
            close() {}
        },
    );
});
afterEach(() => {
    for (const stop of stops) stop();
    vi.unstubAllGlobals();
    vi.useRealTimers();
});

describe("Play on a title while in a group", () => {
    it("rejoins what the group is watching, where the group is", async () => {
        const { a, b } = await watching();
        a.leave();
        await settle(5000);
        expect(server.asked.filter((x) => x.who === "a").at(-1)).toMatchObject({
            what: "SetIgnoreWait",
            body: { IgnoreWait: true },
        });
        a.play("film", 3);
        await settle(1500);
        expect(a.playing).toBe(true);
        expect(Number(a.at) / 1e7).toBeGreaterThan(14);
        expect(
            server.asked.filter((x) => x.what === "SetIgnoreWait").at(-1),
        ).toMatchObject({ who: "a", body: { IgnoreWait: false } });
        expect(server.picks()).toEqual([]);
        expect(b.playing).toBe(true);
    });

    it("rejoins at once though the device's clock was set meanwhile", async () => {
        const { a } = await watching();
        a.leave();
        await settle(5000);
        vi.setSystemTime(Date.now() + 700);
        a.play("film", 3);
        await settle(1500);
        expect(a.playing).toBe(true);
    });

    it("says nothing of a report that was lost, and sends it again", async () => {
        const { a } = await watching();
        server.lost = 100;
        a.ready = false;
        await settle();
        expect(server.lost).toBeLessThan(100);
        expect([a.engine.notice, a.engine.said]).toEqual(["", ""]);
        server.lost = 0;
        a.ready = true;
        await settle(2000);
        expect(server.asked.filter((x) => x.who === "a").at(-1)?.what).toBe(
            "Ready",
        );
    });

    it("waits for the group's queue after a lost connection, and leaves the others where they are", async () => {
        const { a } = await watching();
        a.leave();
        await settle();
        a.line(false);
        a.play("film", 3);
        await settle(1100);
        server.held = [];
        a.line(true);
        server.joined("a");
        server.playQueue("a");
        const [joined, queue] = server.held;
        server.held = [joined];
        server.deliver();
        await settle(2000);
        expect(server.picks()).toEqual([]);
        server.held = [queue];
        server.deliver();
        await settle(1000);
        expect(server.picks()).toEqual([]);
        expect(
            server.asked.some((x) => x.who === "a" && x.what === "Ready"),
        ).toBe(true);
    });

    it("lets the last of two picks win, without the other one flashing up", async () => {
        const { a, b } = await watching();
        b.ready = false;
        b.play("two");
        a.play("one");
        await settle();
        // The group has "one" now, and b's own title is still loading.
        expect(server.queue!.ItemId).toBe("one");
        expect(b.item).toBe("two");
        expect(b.opened).toEqual([]);
        b.ready = true;
        await settle();
        expect(server.queue!.ItemId).toBe("two");
        expect([a.item, b.item]).toEqual(["two", "two"]);
        expect(server.picks()).toHaveLength(2);
    });

    it("gives the group a title it had skipped past before", async () => {
        const { a, b } = await watching();
        b.follows = false;
        a.play("skipped");
        await settle();
        a.play("next");
        await settle();
        expect(b.opened).toEqual(["skipped", "next"]);
        b.follows = true;
        b.play("skipped");
        await settle();
        expect(server.queue!.ItemId).toBe("skipped");
        expect(a.item).toBe("skipped");
    });

    it("says so when the group can't have it, and goes on with the group", async () => {
        const { a } = await watching();
        server.unseen.add("secret");
        a.play("secret");
        await settle(3000);
        expect([a.item, a.engine.said]).toEqual(["secret", ""]);
        expect(a.engine.asking).toBe(true);
        await settle(3500);
        expect(a.item).toBe("film");
        await settle(1000);
        expect(a.playing).toBe(true);
        // Still there in the group's player, and not for the rest of the evening.
        expect(a.engine.said).toBe("Your group can't play this title.");
        expect(a.engine.asking).toBe(false);
        await settle(8000);
        expect(a.engine.said).toBe("");
    });

    it("lets the group go on when the title doesn't start here, until it is tried again", async () => {
        const { a } = await watching();
        a.failed = true;
        a.ready = false;
        await settle();
        const waits = () =>
            server.asked
                .filter((x) => x.who === "a" && x.what === "SetIgnoreWait")
                .map((x) => x.body.IgnoreWait);
        expect(waits()).toEqual([true]);
        expect(a.engine.asking).toBe(false);
        a.failed = false;
        a.ready = true;
        await settle(1500);
        expect(waits()).toEqual([true, false]);
        expect(a.playing).toBe(true);
        expect(server.picks()).toEqual([]);
    });

    it("doesn't bring everybody back to the group's title that failed here", async () => {
        const { a, b } = await watching();
        a.failed = true;
        a.ready = false;
        await settle();
        b.leave();
        b.play("other");
        await settle(3000);
        const picks = server.picks().length;
        expect(server.queue?.ItemId).toBe("other");
        // The line comes and goes, and then the first title could play after all.
        a.line(false);
        await settle(1100);
        a.line(true);
        await settle(3000);
        // Again nobody waits for a player that has given up.
        expect(
            server.asked
                .filter((x) => x.who === "a" && x.what === "SetIgnoreWait")
                .at(-1)?.body.IgnoreWait,
        ).toBe(true);
        a.failed = false;
        a.ready = true;
        await settle(3000);
        expect(server.picks()).toHaveLength(picks);
        expect(a.opened.at(-1)).toBe("other");
    });

    it("comes to rest at a pause though the player lands beside the place", async () => {
        const { a } = await watching();
        a.beside = 1_500_000n;
        a.moves = 0;
        server.become("Paused");
        // The server answers every "ready" with the pause again.
        for (let i = 0; i < 6; i++) {
            server.command("Pause", 12_0000000);
            await settle(700);
        }
        expect(a.playing).toBe(false);
        expect(a.moves).toBe(1);
        // Another place is another place, however near.
        server.command("Pause", 12_2000000);
        await settle(700);
        expect(a.moves).toBe(2);
    });

    it("plays a title that has ended in the group again, from the viewer's own place", async () => {
        const { a } = await watching();
        a.leave();
        await settle(120_000);
        a.play("film", 0);
        await settle(1500);
        expect(server.picks()).toHaveLength(1);
        expect(server.picks()[0].body.StartPositionTicks).toBe(0);
        expect(Number(a.at)).toBe(0);
    });
});
