/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    createContext,
    useContext,
    useEffect,
    useMemo,
    useRef,
    useState,
} from "react";
import {
    counted,
    encode,
    tr,
    trIn,
    trn,
    type Jellyfin,
    type Item,
} from "@pictureshow/core";
import { spokenServerName } from "../core/src/home";
import { SyncEngine } from "./sync-engine";
import {
    parseSyncGroup,
    syncGroupList,
    type SyncGroup,
} from "../core/src/sync-protocol";
import {
    syncPeople,
    syncPhase,
    type SyncPhase,
    type SyncQuality,
} from "../core/src/sync-presentation";
import { Sheet } from "./sheet";
import { subscribeSocket } from "./socket";

function syncPhaseLabel(phase: SyncPhase): string {
    switch (phase) {
        case "EMPTY":
            return tr("empty");
        case "JOINING":
            return tr("joining");
        case "WAITING":
            return tr("waiting");
        case "WAITING_BUFFER":
            return tr("waiting for everyone");
        case "WAITING_SEEK":
            return tr("waiting for everyone");
        case "PLAYING":
            return tr("playing");
        case "PAUSED":
            return tr("paused");
        case "RECONNECTING":
            return tr("reconnecting");
        case "LEAVING":
            return tr("leaving");
        case "ERROR":
            return tr("error");
    }
}

function syncQualityLabel(quality: SyncQuality): string {
    switch (quality) {
        case "UNKNOWN":
            return tr("unknown");
        case "IN_SYNC":
            return tr("in sync");
        case "CATCHING_UP":
            return tr("catching up");
        case "OUT_OF_SYNC":
            return tr("out of sync");
    }
}

const context = createContext<{
    engine: SyncEngine;
    client: Jellyfin;
    revision: number;
}>(null!);
export const useTogether = () => useContext(context).engine;
export function TogetherHost({
    client,
    open,
    player,
    children,
}: {
    /** The player shows what the group says itself; read out it is from here, where it outlives a change of player. */
    player: boolean;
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
                        () =>
                            E(tr("This title is unavailable to your profile.")),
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
                        const message = JSON.parse(text);
                        if (message.MessageType === "UserDataChanged")
                            window.dispatchEvent(
                                new CustomEvent("pictureshow-data-changed", {
                                    detail: message.Data,
                                }),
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
                    // Not shown: CSS class names.
                    className="ps-line stay-reminder"
                    aria-label={tr("Watch together")}
                >
                    <span>
                        {engine.host.reminder.leaveUnconfirmed
                            ? tr("Leaving wasn’t confirmed")
                            : engine.host.reminder.groupName
                              ? tr("Still in {group}", {
                                    group: engine.host.reminder.groupName,
                                })
                              : tr("Still in the group")}
                    </span>
                    {engine.host.reminder.rejoin && (
                        <button onClick={() => engine.watch()}>
                            {
                                // For translators: a button: go back to watching with the group.
                                tr("Watch")
                            }
                        </button>
                    )}
                    <button onClick={() => void engine.leave()}>
                        {tr("Leave")}
                    </button>
                </section>
            )}
            <p
                aria-live="polite"
                // Not shown: CSS class names.
                className={engine.said && !player ? "together-says" : "sr-only"}
            >
                {engine.said}
            </p>
            {children}
            {error && (
                <Sheet title={tr("Watch together")} close={() => E("")}>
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
                    // Not shown: Jellyfin SyncPlay access level.
                    host.policy = user.Policy?.SyncPlayAccess ?? "None";
                    G(groups.map(parseSyncGroup));
                }
            })
            .catch(() => {
                if (live)
                    E(
                        tr(
                            "Could not load groups. Check your account’s Watch together access.",
                        ),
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
                tr(
                    "Could not update the group. Check the connection and try again.",
                ),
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
                {tr("Watch together")}
                <span>{state.group?.name || tr("Start or join a group")}</span>
            </button>
            {visible && (
                <Sheet title={tr("Watch together")} close={() => V(false)}>
                    <p>
                        {client.account?.user.Name} ·{" "}
                        {spokenServerName(client.server.name)}
                    </p>
                    {!engine.connected && (
                        <p role="status">{tr("Connecting to your server…")}</p>
                    )}
                    {(error ||
                        engine.said ||
                        engine.notice ||
                        state.notice) && (
                        <p role="status">
                            {error ||
                                engine.said ||
                                engine.notice ||
                                state.notice}
                        </p>
                    )}
                    {host.participating ? (
                        <>
                            <h3>{state.group?.name ?? tr("Joining group…")}</h3>
                            <p>
                                {syncPhaseLabel(syncPhase(state.phase))} ·{" "}
                                {syncQualityLabel(engine.quality)}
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
                                            {tr("Previous")}
                                        </button>
                                        <button
                                            disabled={
                                                !host.navigationAuthority().next
                                            }
                                            onClick={() => host.requestNext()}
                                        >
                                            {trIn("the next title", "Next")}
                                        </button>
                                    </div>
                                )}
                            {people.names.map((n, i) => (
                                <div className="ps-line" key={i}>
                                    {n}
                                </div>
                            ))}
                            {people.remaining > 0 && (
                                <p>
                                    {trn(
                                        people.remaining,
                                        "And {n} more",
                                        "And {n} more",
                                        { n: counted(people.remaining) },
                                    )}
                                </p>
                            )}
                            <button
                                className="ps-choice"
                                disabled={busy}
                                onClick={() => act(() => engine.leave())}
                            >
                                {tr("Leave group")}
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
                                    <h3>{tr("Start a group")}</h3>
                                    <p>
                                        {tr(
                                            "Other viewers on this server can see the group name and who joins.",
                                        )}
                                    </p>
                                    <input
                                        maxLength={200}
                                        aria-label={tr("Group name")}
                                        placeholder={tr("Group name")}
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
                                        {tr("Create group")}
                                    </button>
                                </form>
                            )}
                            <h3>{tr("Join a group")}</h3>
                            {list.state === "EMPTY" && (
                                <p>{tr("No groups are watching right now.")}</p>
                            )}
                            {list.state === "LOADING" && (
                                <p>{tr("Looking for groups…")}</p>
                            )}
                            {list.state === "HIDDEN" && (
                                <p>
                                    {tr(
                                        "Watch together is disabled for this profile.",
                                    )}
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
                                            {tr("Join")} ·{" "}
                                            {counted(g.participants.length)}
                                        </span>
                                    </button>
                                ))}
                            <button onClick={() => A((a) => a + 1)}>
                                {tr("Refresh")}
                            </button>
                        </>
                    )}
                </Sheet>
            )}
        </>
    );
}
