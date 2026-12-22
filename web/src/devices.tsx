import { Together } from "./together";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { createContext, useContext, useState, useEffect } from "react";
import type { Item, Jellyfin } from "@pictureshow/core";
import {
    RemoteNavigationCommands,
    type RemoteCommand,
} from "../core/src/remote-wire";
import { remoteTrackSelected } from "../core/src/remote-targets";
import { useRemoteEngine, type RemotePolicy } from "./remote-engine";
import { ChoiceRow } from "./settings-rows";
import { Sheet } from "./sheet";

const remote = createContext<ReturnType<typeof useRemoteEngine>>(null!);
export function RemoteHost({
    client,
    open,
    children,
}: {
    client: Jellyfin;
    open: (item: Item, start: number) => void;
    children: React.ReactNode;
}) {
    return (
        <remote.Provider value={useRemoteEngine(client, open)}>
            {children}
        </remote.Provider>
    );
}
export function Devices({
    id,
    start = 0,
    settings = false,
    player = false,
    face,
}: {
    /** Draws the button that opens the sheet; its name stays "Devices". */
    face?: { className: string; children: React.ReactNode };
    id?: string;
    start?: number;
    settings?: boolean;
    player?: boolean;
}) {
    const engine = useContext(remote);
    const [opened, setOpened] = useState(false),
        [selected, select] = useState(""),
        [text, setText] = useState("");
    const target = engine.targets.find((t) => t.session === selected),
        now = target?.now;
    const send = (command: RemoteCommand) => {
        if (target) void engine.send(target, command);
    };
    useEffect(() => {
        if (!opened) return;
        void engine.refresh();
        const timer = setInterval(engine.refresh, 5000);
        return () => clearInterval(timer);
    }, [opened, engine.refresh]);
    useEffect(() => {
        if (!target) select("");
    }, [target]);
    const supported = (name: string) => target?.commands.includes(name);
    return (
        <>
            {settings && (
                <ChoiceRow
                    label="Who can control this browser"
                    help={
                        engine.enabled && !engine.connected
                            ? "Reconnecting…"
                            : engine.policy === "server-allowed"
                              ? "People your server lets control other devices."
                              : "From Pictureshow or Jellyfin on another device."
                    }
                    focus="setting:phone-remote"
                    value={engine.policy}
                    options={[
                        ["same-viewer", "Only me"],
                        ["server-allowed", "Anyone on the server"],
                        ["off", "Nobody"],
                    ]}
                    onChange={(v) => engine.setPolicy(v as RemotePolicy)}
                />
            )}
            {!settings && (
                <button
                    className={
                        face?.className ?? (id ? undefined : "devices-icon")
                    }
                    aria-label="Devices"
                    title="Watch together or control another device"
                    data-focus="devices"
                    onClick={() => setOpened(true)}
                >
                    {face ? (
                        face.children
                    ) : id ? (
                        "Devices"
                    ) : (
                        <svg
                            viewBox="0 0 24 24"
                            width="24"
                            height="24"
                            stroke="currentColor"
                            strokeWidth="1.8"
                            fill="none"
                            aria-hidden="true"
                        >
                            <rect x="2" y="4" width="19" height="13" rx="2" />
                            <path d="M8 20h6" />
                            <rect
                                x="15"
                                y="9"
                                width="7"
                                height="12"
                                rx="1"
                                fill="var(--color-app-window)"
                            />
                        </svg>
                    )}
                </button>
            )}
            {opened && (
                <Sheet
                    title="Devices"
                    close={() => {
                        setOpened(false);
                        select("");
                        setText("");
                    }}
                >
                    <Together id={id} player={player} />
                    <h3>
                        {id
                            ? "Play on another device"
                            : "Control another device"}
                    </h3>
                    <p>Choose a device on this server.</p>
                    {engine.targets.map((t) => (
                        <button
                            className="ps-choice device-line"
                            aria-pressed={t === target}
                            key={t.session}
                            onClick={() => select(t.session)}
                        >
                            {t.name}
                            <span>
                                {[
                                    t.client,
                                    t.viewerName,
                                    t.now?.title,
                                    t.duplicateName ? t.session.slice(-4) : "",
                                ]
                                    .filter(Boolean)
                                    .join(" · ")}
                            </span>
                        </button>
                    ))}
                    <button
                        className="sheet-action"
                        onClick={() => void engine.refresh()}
                    >
                        Refresh
                    </button>
                    <p role="status">{engine.notice}</p>
                    {target && (
                        <>
                            <h3>{target.name}</h3>
                            {id && (
                                <div className="ps-options">
                                    <button
                                        onClick={() =>
                                            send({
                                                op: "play-now",
                                                items: [id],
                                                ticks: Math.round(start * 1e7),
                                            })
                                        }
                                    >
                                        Play now
                                    </button>
                                    <button
                                        onClick={() =>
                                            send({
                                                op: "play-next",
                                                items: [id],
                                            })
                                        }
                                    >
                                        Play next
                                    </button>
                                    <button
                                        onClick={() =>
                                            send({
                                                op: "add-to-queue",
                                                items: [id],
                                            })
                                        }
                                    >
                                        Add to queue
                                    </button>
                                </div>
                            )}
                            {now && (
                                <>
                                    <strong>{now.title}</strong>
                                    {now.canSeek &&
                                        Number(now.durationTicks) > 0 && (
                                            <input
                                                type="range"
                                                aria-label="Playback position"
                                                min={0}
                                                max={Number(now.durationTicks)}
                                                value={Number(
                                                    now.positionTicks,
                                                )}
                                                step={10000000}
                                                onChange={(e) =>
                                                    send({
                                                        op: "seek",
                                                        ticks: e.target.value,
                                                    })
                                                }
                                            />
                                        )}
                                    <div className="ps-options">
                                        {[
                                            "previous",
                                            now.paused ? "play" : "pause",
                                            "next",
                                            "stop",
                                        ].map((op) => (
                                            <button
                                                key={op}
                                                onClick={() => send({ op })}
                                            >
                                                {op[0].toUpperCase() +
                                                    op.slice(1)}
                                            </button>
                                        ))}
                                    </div>
                                    {(["Audio", "Subtitle"] as const).map(
                                        (type) => {
                                            const tracks = now.tracks.filter(
                                                (t) => t.type === type,
                                            );
                                            if (
                                                !tracks.length ||
                                                !supported(
                                                    "Set" +
                                                        type +
                                                        "StreamIndex",
                                                )
                                            )
                                                return null;
                                            const op =
                                                type === "Audio"
                                                    ? "audio"
                                                    : "subtitle";
                                            return (
                                                <label
                                                    key={op}
                                                    className="ps-line"
                                                >
                                                    {type}
                                                    <select
                                                        value={
                                                            tracks.find((t) =>
                                                                remoteTrackSelected(
                                                                    now[op],
                                                                    t.index,
                                                                ),
                                                            )?.index ??
                                                            (op === "subtitle"
                                                                ? -1
                                                                : "")
                                                        }
                                                        onChange={(e) =>
                                                            send({
                                                                op,
                                                                index: +e.target
                                                                    .value,
                                                            })
                                                        }
                                                    >
                                                        {op === "subtitle" && (
                                                            <option value={-1}>
                                                                Off
                                                            </option>
                                                        )}
                                                        {tracks.map((t) => (
                                                            <option
                                                                key={t.index}
                                                                value={t.index}
                                                            >
                                                                {t.label}
                                                            </option>
                                                        ))}
                                                    </select>
                                                </label>
                                            );
                                        },
                                    )}
                                    {supported("SetVolume") &&
                                        now.volume != null && (
                                            <label>
                                                Volume
                                                <input
                                                    type="range"
                                                    value={now.volume}
                                                    onChange={(e) =>
                                                        send({
                                                            op: "volume",
                                                            level: +e.target
                                                                .value,
                                                        })
                                                    }
                                                />
                                            </label>
                                        )}
                                </>
                            )}
                            <div className="ps-options">
                                {[
                                    ...RemoteNavigationCommands,
                                    "VolumeDown",
                                    "ToggleMute",
                                    "VolumeUp",
                                ]
                                    .filter(supported)
                                    .map((name) => (
                                        <button
                                            key={name}
                                            onClick={() =>
                                                send({ op: "general", name })
                                            }
                                        >
                                            {name.replace(
                                                /([a-z])([A-Z])/g,
                                                "$1 $2",
                                            )}
                                        </button>
                                    ))}
                            </div>
                            {supported("SendString") && (
                                <form
                                    onSubmit={(e) => {
                                        e.preventDefault();
                                        send({ op: "text", text });
                                        setText("");
                                    }}
                                >
                                    <input
                                        aria-label="Text to send"
                                        value={text}
                                        onChange={(e) =>
                                            setText(e.target.value)
                                        }
                                    />
                                    <button>Send text</button>
                                </form>
                            )}
                        </>
                    )}
                </Sheet>
            )}
        </>
    );
}
