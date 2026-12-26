/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// LIVE-13: a recording that is still being made plays from its beginning, or as it is on now.
import { useEffect, useState, type ReactNode } from "react";
import { encode, tr, type Item, type Jellyfin } from "@pictureshow/core";
import type { Channel } from "../core/src/live-guide";
import { recordingMetadata } from "../core/src/live-presentation";
import { LivePlayback } from "./live-playback";
import { Sheet } from "./sheet";
import { useTogether } from "./together";

type Recording = Item & {
    IsInProgress?: boolean;
    Status?: string;
    TimerId?: string | null;
    ChannelId?: string | null;
};
/** Without a channel by then there is nothing to choose, and it plays. */
const CHANNEL_MS = 1000;

const growing = (item: Recording) =>
    (item.IsInProgress || item.Status === "InProgress") &&
    !!(item.ChannelId || item.TimerId);

/** The channel it comes from, if this viewer may watch it. */
async function channelOf(client: Jellyfin, item: Recording) {
    const id =
        item.ChannelId ||
        (
            await client.request<{ ChannelId?: string }>(
                "LiveTv/Timers/" + encode(item.TimerId!),
            )
        ).ChannelId;
    if (!id) return null;
    return client.request<Channel>(
        "LiveTv/Channels/" +
            encode(id) +
            "?userId=" +
            encode(client.account!.user.Id),
    );
}

/** `fresh`: the viewer pressed Play on it and has no place in it. */
export function BeginningOrLive({
    client,
    item,
    fresh,
    onBack,
    children,
}: {
    client: Jellyfin;
    item: Item;
    fresh: boolean;
    onBack: () => void;
    children: ReactNode;
}) {
    const together = useTogether(),
        [asks] = useState(
            () => fresh && !together.host.participating && growing(item),
        ),
        [channel, setChannel] = useState<Channel | null>(),
        [choice, setChoice] = useState<"beginning" | "live">();
    useEffect(() => {
        if (!asks) return;
        let live = true;
        const settle = (found: Channel | null) => {
                if (live)
                    setChannel((first) =>
                        first === undefined ? found : first,
                    );
            },
            timer = setTimeout(() => settle(null), CHANNEL_MS);
        channelOf(client, item).then(settle, () => settle(null));
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, []);
    if (!asks || choice === "beginning" || channel === null) return children;
    if (choice === "live")
        return (
            <LivePlayback
                client={client}
                channel={channel!}
                onBack={() => onBack()}
            />
        );
    return (
        // Not shown: CSS class names.
        <div className="player player-overlay">
            {channel && (
                <Sheet
                    title={recordingMetadata(item, Date.now()).title}
                    close={onBack}
                >
                    <p>{tr("This is still being recorded.")}</p>
                    <button
                        // Not shown: CSS class names.
                        className="ps-choice"
                        data-first
                        onClick={() => setChoice("beginning")}
                    >
                        {tr("From the start")}
                    </button>
                    <button
                        className="ps-choice"
                        onClick={() => setChoice("live")}
                    >
                        {tr("Watch live")}
                    </button>
                </Sheet>
            )}
        </div>
    );
}
