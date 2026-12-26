/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// AUTH-24: what is signed in to the server.
import { useEffect, useState } from "react";
import { tr, Words, type Jellyfin } from "@pictureshow/core";
import {
    devicesLately,
    everyDevice,
    onlyDownloads,
    ownsServer,
    removeDevice,
    type SignedInDevice,
} from "../core/src/signed-in-devices";
import { Icon } from "./icons";
import { Password, type OwnAccount } from "./own-account";
import { Sheet } from "./sheet";

export function DevicesRow({
    client,
    own,
    onOwn,
}: {
    client: Jellyfin;
    /** Set where the viewer may change their password here. */
    own?: OwnAccount;
    onOwn: (own: OwnAccount) => void;
}) {
    const [open, setOpen] = useState<"list" | "password" | "changed">();
    return (
        <>
            <button
                className="ps-choice"
                data-focus="settings:devices"
                onClick={() => setOpen("list")}
            >
                {tr("Devices")}
                <Icon name="chevron-right" />
            </button>
            {open === "password" && own ? (
                <Password
                    client={client}
                    asksCurrent={own.hasPassword}
                    close={() => setOpen("list")}
                    done={() => {
                        onOwn({ ...own, hasPassword: true });
                        setOpen("changed");
                    }}
                />
            ) : (
                open && (
                    <Devices
                        client={client}
                        said={open === "changed" ? tr("Password changed") : ""}
                        password={own && (() => setOpen("password"))}
                        close={() => setOpen(undefined)}
                    />
                )
            )}
        </>
    );
}

/** "Today", "Yesterday" or the day, with the year once it isn't this one; nothing when the server gave no time. */
function lastHere(written?: string) {
    const at = new Date(written ?? "");
    if (isNaN(+at)) return "";
    const today = new Date(),
        yesterday = new Date();
    today.setHours(0, 0, 0, 0);
    yesterday.setHours(0, 0, 0, 0);
    yesterday.setDate(yesterday.getDate() - 1);
    // A server's clock may run ahead.
    if (at >= today) return tr("Today");
    if (at >= yesterday) return tr("Yesterday");
    return at.toLocaleDateString(Words.locale, {
        year: at.getFullYear() === today.getFullYear() ? undefined : "numeric",
        month: "long",
        day: "numeric",
    });
}

function Devices({
    client,
    said,
    password,
    close,
}: {
    client: Jellyfin;
    said: string;
    password?: () => void;
    close: () => void;
}) {
    const [owner, setOwner] = useState(false),
        [list, setList] = useState<SignedInDevice[]>(),
        [asking, setAsking] = useState(true),
        [failed, setFailed] = useState(false),
        [attempt, setAttempt] = useState(0),
        [gone, setGone] = useState<string[]>([]),
        [removing, setRemoving] = useState<SignedInDevice>(),
        [busy, setBusy] = useState(false),
        [problem, setProblem] = useState(""),
        here = client.account?.deviceId ?? client.deviceId;
    useEffect(() => {
        let live = true;
        setAsking(true);
        setFailed(false);
        void (async () => {
            // Shows less, not more, when the server won't say whose it is.
            const owns = (await ownsServer(client).catch(() => false)) === true;
            if (!live) return;
            setOwner(owns);
            // Those that were here lately come at once; the whole list takes the server a while.
            const early = devicesLately(client, owns).then(
                (devices) => live && setList(devices),
            );
            if (owns) {
                await early.catch(() => {});
                const all = live && (await everyDevice(client));
                if (live && all) setList(all);
            } else await early;
        })()
            .catch(() => live && setFailed(true))
            .finally(() => live && setAsking(false));
        return () => {
            live = false;
        };
    }, [client, attempt]);
    async function remove(device: SignedInDevice) {
        if (busy) return;
        setBusy(true);
        setProblem("");
        try {
            await removeDevice(client, device);
            // Off the list at once: reading it all again takes a while.
            setGone((ids) => [...ids, device.id]);
        } catch {
            setProblem(tr("The server didn't remove it. Try again."));
        }
        setBusy(false);
        setRemoving(undefined);
    }
    const nameOf = (device: SignedInDevice) =>
        device.name || tr("Unnamed device");
    if (removing)
        return (
            <Sheet
                key="remove"
                title={tr("Remove {device}?", { device: nameOf(removing) })}
                close={close}
                back={() => setRemoving(undefined)}
            >
                <p>
                    {tr(
                        "It's signed out right away. To get back in it needs a code or the password.",
                    )}
                </p>
                <button
                    className="ps-choice"
                    data-first
                    onClick={() => setRemoving(undefined)}
                >
                    {tr("Cancel")}
                </button>
                <button
                    className="ps-choice danger"
                    aria-disabled={busy}
                    onClick={() => void remove(removing)}
                >
                    {tr("Remove")}
                </button>
            </Sheet>
        );
    const notYours = tr(
        "Not one of yours? Change your password. That signs your other devices out.",
    );
    const shown = list
        ?.filter((device) => !gone.includes(device.id))
        .sort((a, b) => +(b.id === here) - +(a.id === here));
    return (
        <Sheet key="list" title={tr("Devices")} close={close}>
            {problem && <p role="alert">{problem}</p>}
            {said && <p role="status">{said}</p>}
            {failed && !list?.length && (
                <>
                    <p role="alert">
                        {tr("The server didn't answer. Try again.")}
                    </p>
                    <button
                        className="ps-choice"
                        onClick={() => setAttempt((n) => n + 1)}
                    >
                        {tr("Try again")}
                    </button>
                </>
            )}
            {shown?.map((device) => (
                <div className="signed-in-device" key={device.id}>
                    <span>
                        {nameOf(device)}
                        <small>
                            {[
                                owner && device.user,
                                onlyDownloads(device) && tr("Downloads"),
                                device.id === here
                                    ? tr("This device")
                                    : lastHere(device.lastHere),
                            ]
                                .filter(Boolean)
                                .join(" · ")}
                        </small>
                    </span>
                    {owner && device.id !== here && (
                        <button
                            className="text-button"
                            aria-label={tr("Remove {device}", {
                                device: nameOf(device),
                            })}
                            onClick={() => setRemoving(device)}
                        >
                            {tr("Remove")}
                        </button>
                    )}
                </div>
            ))}
            {asking && <p role="status">{tr("Asking the server…")}</p>}
            {failed && !!list?.length && (
                <p>{tr("Only recent devices are shown.")}</p>
            )}
            {!!shown?.length &&
                (password ? (
                    <button className="ps-choice" onClick={password}>
                        {notYours}
                        <Icon name="chevron-right" />
                    </button>
                ) : (
                    <p>{notYours}</p>
                ))}
            {shown && !asking && !owner && (
                <p>{tr("Whoever runs the server can remove a device.")}</p>
            )}
        </Sheet>
    );
}
