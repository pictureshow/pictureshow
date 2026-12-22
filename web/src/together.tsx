/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    createContext,
    useContext,
    useEffect,
    useMemo,
    useRef,
    useState,
} from "react";
import { encode, type Jellyfin, type Item } from "@pictureshow/core";
import { spokenServerName } from "../core/src/home";
import { SyncEngine } from "./sync-engine";
import {
    parseSyncGroup,
    syncGroupList,
    type SyncGroup,
} from "../core/src/sync-protocol";
import { syncPeople, syncPhase } from "../core/src/sync-presentation";
import { Sheet } from "./sheet";
import { subscribeSocket } from "./socket";

const context = createContext<{
    engine: SyncEngine;
    client: Jellyfin;
    revision: number;
}>(null!);
export const useTogether = () => useContext(context).engine;
export function TogetherHost({
    client,
    open,
    children,
}: {
    client: Jellyfin;
    open: (item: Item, seconds: number) => void;
    children: React.ReactNode;
}) {
    const latest = useRef(open);
    latest.current = open;
    const [revision, update] = useState(0),
        [error, E] = useState("");
    const engine = useMemo(
        () =>
            new SyncEngine(
                client,
                () => update((i) => i + 1),
                (id, seconds) => {
                    const generation = engine.host.membership.generation,
                        entry = engine.currentEntry?.playlistItemId;
                    client.catalog<Item>("Items/" + encode(id)).then(
                        (item) => {
                            if (
                                engine.host.membership.generation ===
                                    generation &&
                                engine.host.participating &&
                                engine.currentEntry?.playlistItemId === entry &&
                                engine.currentEntry?.itemId === id
                            )
                                latest.current(item, seconds);
                        },
                        () => E("This title is unavailable to your profile."),
                    );
                },
            ),
        [client],
    );
    useEffect(() => engine.connect(), [engine]);
    useEffect(
        () =>
            subscribeSocket(
                client,
                (text) => {
                    try {
                        if (JSON.parse(text).MessageType === "UserDataChanged")
                            window.dispatchEvent(
                                new Event("pictureshow-data-changed"),
                            );
                    } catch {}
                },
                () => {},
            ),
        [client],
    );
    return (
        <context.Provider value={{ engine, client, revision }}>
            {engine.host.reminder && (
                <section
                    className="ps-line stay-reminder"
                    aria-label="Watch together"
                >
                    <span>
                        {engine.host.reminder.leaveUnconfirmed
                            ? "Leaving wasn’t confirmed"
                            : "Still in " +
                              (engine.host.reminder.groupName || "the group")}
                    </span>
                    {engine.host.reminder.rejoin && (
                        <button onClick={() => engine.watch()}>Watch</button>
                    )}
                    <button onClick={() => void engine.leave()}>Leave</button>
                </section>
            )}
            {children}
            {error && (
                <Sheet title="Watch together" close={() => E("")}>
                    <p>{error}</p>
                </Sheet>
            )}
        </context.Provider>
    );
}
export function Together({
    id,
    player = false,
}: {
    id?: string;
    player?: boolean;
}) {
    const { engine, client } = useContext(context),
        [visible, V] = useState(false),
        [groups, G] = useState<SyncGroup[]>(),
        [name, N] = useState(""),
        [error, E] = useState(""),
        [busy, B] = useState(false),
        [attempt, A] = useState(0);
    const { host } = engine,
        state = host.membership;
    useEffect(() => {
        if (!visible) return;
        let live = true;
        E("");
        G(undefined);
        Promise.all([
            client.request<{ Policy?: { SyncPlayAccess?: string } }>(
                "Users/Me",
            ),
            client.request<Record<string, unknown>[]>("SyncPlay/List"),
        ])
            .then(([user, groups]) => {
                if (live) {
                    host.policyKnown = !!user.Policy?.SyncPlayAccess;
                    host.policy = user.Policy?.SyncPlayAccess ?? "None";
                    G(groups.map(parseSyncGroup));
                }
            })
            .catch(() => {
                if (live)
                    E(
                        "Could not load groups. Check your account’s Watch together access.",
                    );
            });
        return () => {
            live = false;
        };
    }, [visible, attempt, client, host]);
    const list = syncGroupList(
        host.policy !== "None",
        host.policy,
        !groups && !error,
        !!error,
        groups?.length ?? 0,
    );
    const act = async (fn: () => Promise<void>) => {
        if (busy) return;
        B(true);
        E("");
        try {
            await fn();
        } catch {
            E(
                "Could not update the group. Check the connection and try again.",
            );
        } finally {
            B(false);
        }
    };
    const people = syncPeople(state.group?.participants ?? []);
    return (
        <>
            <button
                className="ps-choice"
                data-focus="together"
                onClick={() => V(true)}
            >
                Watch together
                <span>{state.group?.name || "Start or join a group"}</span>
            </button>
            {visible && (
                <Sheet title="Watch together" close={() => V(false)}>
                    <p>
                        {client.account?.user.Name} ·{" "}
                        {spokenServerName(client.server.name)}
                    </p>
                    {!engine.connected && (
                        <p role="status">Connecting to your server…</p>
                    )}
                    {(error || engine.notice || state.notice) && (
                        <p role="status">
                            {error || engine.notice || state.notice}
                        </p>
                    )}
                    {host.participating ? (
                        <>
                            <h3>{state.group?.name ?? "Joining group…"}</h3>
                            <p>
                                {syncPhase(state.phase)
                                    .toLowerCase()
                                    .replaceAll("_", " ")}{" "}
                                ·{" "}
                                {engine.quality
                                    .toLowerCase()
                                    .replaceAll("_", " ")}
                            </p>
                            {host.membership.queue &&
                                host.membership.queue.entries.length > 1 && (
                                    <div className="ps-line">
                                        <button
                                            disabled={
                                                !host.navigationAuthority()
                                                    .previous
                                            }
                                            onClick={() =>
                                                host.requestPrevious()
                                            }
                                        >
                                            Previous
                                        </button>
                                        <button
                                            disabled={
                                                !host.navigationAuthority().next
                                            }
                                            onClick={() => host.requestNext()}
                                        >
                                            Next
                                        </button>
                                    </div>
                                )}
                            {people.names.map((n, i) => (
                                <div className="ps-line" key={i}>
                                    {n}
                                </div>
                            ))}
                            {people.remaining > 0 && (
                                <p>And {people.remaining} more</p>
                            )}
                            <button
                                className="ps-choice"
                                disabled={busy}
                                onClick={() => act(() => engine.leave())}
                            >
                                Leave group
                            </button>
                        </>
                    ) : (
                        <>
                            {list.canCreate && (
                                <form
                                    onSubmit={(e) => {
                                        e.preventDefault();
                                        void act(() =>
                                            engine.create(
                                                name.trim(),
                                                player ? undefined : id,
                                            ),
                                        );
                                    }}
                                >
                                    <h3>Start a group</h3>
                                    <p>
                                        Other viewers on this server can see the
                                        group name and who joins.
                                    </p>
                                    <input
                                        maxLength={200}
                                        aria-label="Group name"
                                        placeholder="Group name"
                                        value={name}
                                        onChange={(e) => N(e.target.value)}
                                    />
                                    <button
                                        className="primary"
                                        disabled={
                                            !engine.connected ||
                                            busy ||
                                            !name.trim()
                                        }
                                    >
                                        Create group
                                    </button>
                                </form>
                            )}
                            <h3>Join a group</h3>
                            {list.state === "EMPTY" && (
                                <p>No groups are watching right now.</p>
                            )}
                            {list.state === "LOADING" && (
                                <p>Looking for groups…</p>
                            )}
                            {list.state === "HIDDEN" && (
                                <p>
                                    Watch together is disabled for this profile.
                                </p>
                            )}
                            {list.state === "GROUPS" &&
                                groups?.map((g) => (
                                    <button
                                        key={g.id}
                                        className="ps-choice"
                                        disabled={busy || !engine.connected}
                                        onClick={() =>
                                            act(() => engine.join(g.id))
                                        }
                                    >
                                        {g.name}
                                        <span>
                                            Join · {g.participants.length}
                                        </span>
                                    </button>
                                ))}
                            <button onClick={() => A((a) => a + 1)}>
                                Refresh
                            </button>
                        </>
                    )}
                </Sheet>
            )}
        </>
    );
}
