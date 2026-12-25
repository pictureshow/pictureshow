import { Together } from "./together";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { createContext, useContext, useState, useEffect } from "react";
import { tr, trIn, type Item, type Jellyfin } from "@pictureshow/core";
import {
    RemoteNavigationCommands,
    type RemoteCommand,
} from "../core/src/remote-wire";
import { remoteTrackSelected } from "../core/src/remote-targets";
import { useRemoteEngine, type RemotePolicy } from "./remote-engine";
import { Icon } from "./icons";
import { ChoiceRow } from "./settings-rows";
import { Sheet } from "./sheet";

function transportLabel(
    op: "previous" | "play" | "pause" | "next" | "stop",
): string {
    switch (op) {
        case "previous":
            return tr("Previous");
        case "play":
            // For translators: the button that starts a film or episode.
            return tr("Play");
        case "pause":
            return tr("Pause");
        case "next":
            return trIn("the next title", "Next");
        case "stop":
            return tr("Stop");
    }
}

function remoteCommandLabel(name: string): string {
    switch (name) {
        case "MoveUp":
            // For translators: remote control button moving focus up on the other device.
            return tr("Move up");
        case "MoveDown":
            // For translators: remote control button moving focus down on the other device.
            return tr("Move down");
        case "MoveLeft":
            // For translators: remote control button moving focus left on the other device.
            return tr("Move left");
        case "MoveRight":
            // For translators: remote control button moving focus right on the other device.
            return tr("Move right");
        case "Select":
            // For translators: remote control button pressing the focused item on the other device.
            return trIn("a button on a remote", "Select");
        case "Back":
            return tr("Back");
        case "GoHome":
            // For translators: remote control button opening Home on the other device.
            return tr("Go Home");
        case "VolumeDown":
            return tr("Volume Down");
        case "ToggleMute":
            return tr("Toggle Mute");
        case "VolumeUp":
            return tr("Volume Up");
        default:
            return name;
    }
}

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
    open = false,
    onClose,
}: {
    /** Opened from somewhere else, such as a title's More. */
    open?: boolean;
    onClose?: () => void;
    /** Draws the button that opens the sheet; its name stays "Devices". */
    face?: { className: string; children: React.ReactNode } | null;
    id?: string;
    start?: number;
    settings?: boolean;
    player?: boolean;
}) {
    const engine = useContext(remote);
    const [own, setOwn] = useState(false),
        opened = own || open,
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
                    label={tr("Who can control this browser")}
                    note={
                        engine.enabled && !engine.connected
                            ? tr("Reconnecting…")
                            : undefined
                    }
                    focus="setting:phone-remote"
                    value={engine.policy}
                    options={[
                        ["same-viewer", tr("Only me")],
                        ["server-allowed", tr("Anyone on the server")],
                        ["off", tr("Nobody")],
                    ]}
                    onChange={(v) => engine.setPolicy(v as RemotePolicy)}
                />
            )}
            {!settings && face !== null && (
                <button
                    className={
                        face?.className ?? (id ? undefined : "devices-icon")
                    }
                    aria-label={tr("Devices")}
                    title={tr("Watch together or control another device")}
                    data-focus="devices"
                    onClick={() => setOwn(true)}
                >
                    {face ? (
                        face.children
                    ) : id ? (
                        tr("Devices")
                    ) : (
                        <Icon name="cast" />
                    )}
                </button>
            )}
            {opened && (
                <Sheet
                    title={tr("Devices")}
                    close={() => {
                        setOwn(false);
                        onClose?.();
                        select("");
                        setText("");
                    }}
                >
                    <Together id={id} player={player} />
                    <h3>
                        {id
                            ? tr("Play on another device")
                            : tr("Control another device")}
                    </h3>
                    {engine.targets.map((t) => (
                        <button
                            // Not shown: CSS class names.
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
                        {tr("Refresh")}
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
                                        {tr("Play now")}
                                    </button>
                                    <button
                                        onClick={() =>
                                            send({
                                                op: "play-next",
                                                items: [id],
                                            })
                                        }
                                    >
                                        {trIn("a title on a TV", "Play next")}
                                    </button>
                                    <button
                                        onClick={() =>
                                            send({
                                                op: "add-to-queue",
                                                items: [id],
                                            })
                                        }
                                    >
                                        {tr("Add to queue")}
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
                                                aria-label={tr(
                                                    "Playback position",
                                                )}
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
                                        {(
                                            [
                                                "previous",
                                                now.paused ? "play" : "pause",
                                                "next",
                                                "stop",
                                            ] as const
                                        ).map((op) => (
                                            <button
                                                key={op}
                                                onClick={() => send({ op })}
                                            >
                                                {transportLabel(op)}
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
                                                    {type === "Audio"
                                                        ? tr("Audio")
                                                        : tr("Subtitle")}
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
                                                                {trIn(
                                                                    "subtitles",
                                                                    "Off",
                                                                )}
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
                                                {tr("Volume")}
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
                                            {remoteCommandLabel(name)}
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
                                        aria-label={tr("Text to send")}
                                        value={text}
                                        onChange={(e) =>
                                            setText(e.target.value)
                                        }
                                    />
                                    <button>{tr("Send text")}</button>
                                </form>
                            )}
                        </>
                    )}
                </Sheet>
            )}
        </>
    );
}
