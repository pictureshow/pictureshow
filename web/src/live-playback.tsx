/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef, useState } from "react";
import type Hls from "hls.js";
import {
    authenticatedMediaRequest,
    elementProbe,
    tr,
    trn,
    type Jellyfin,
} from "@pictureshow/core";
import {
    tuneChannel,
    livePosition,
    type LiveWindow,
} from "../core/src/live-player";
import type { Channel } from "../core/src/live-guide";

export function LivePlayback({
    client,
    channel,
    onBack,
}: {
    client: Jellyfin;
    channel: Channel;
    onBack: () => void;
}) {
    const video = useRef<HTMLVideoElement>(null),
        engine = useRef<Hls | null>(null);
    const [message, setMessage] = useState(() => tr("Tuning channel…")),
        [failed, setFailed] = useState(false);
    const [range, setRange] = useState<LiveWindow | null>(null),
        [position, setPosition] = useState(0),
        [pausedAt, setPausedAt] = useState<number | null>(null);
    const [attempt, retry] = useState(0);
    useEffect(() => {
        const el = video.current!;
        let disposed = false,
            owner: Awaited<ReturnType<typeof tuneChannel>> | undefined,
            started = false,
            running: Promise<unknown> = Promise.resolve(),
            last = 0;
        let releaseTask: Promise<void> | undefined;
        function release() {
            if (!owner) return Promise.resolve();
            if (releaseTask) return releaseTask;
            const session = owner,
                time = last;
            releaseTask = (async () => {
                try {
                    await running.catch(() => {});
                    if (started)
                        await client.report(
                            session.decision,
                            "stop",
                            time,
                            true,
                        );
                } finally {
                    await session.release();
                }
            })();
            return releaseTask;
        }
        function error(e: unknown) {
            if (disposed) return;
            setFailed(true);
            setMessage(
                e instanceof Error
                    ? e.message
                    : tr("The live stream stopped. Tune again."),
            );
            engine.current?.destroy();
            engine.current = null;
            void release().catch(() => {
                if (!disposed)
                    setMessage(
                        tr(
                            "Could not confirm tuner cleanup. Check active sessions on your server.",
                        ),
                    );
            });
        }
        const sample = () => {
            last = el.currentTime;
            if (!el.seekable.length) {
                setRange(null);
                return;
            }
            const i = el.seekable.length - 1,
                start = el.seekable.start(i),
                end = el.seekable.end(i);
            const target = engine.current?.liveSyncPosition ?? end;
            setRange({
                offsetMs: start * 1000,
                durationMs: (end - start) * 1000,
                defaultPositionMs: (target - start) * 1000,
                seekable: true,
            });
            setPosition((last - start) * 1000);
        };
        const playing = () => {
            if (!owner || disposed || releaseTask) return;
            if (!started) {
                started = true;
                const d = owner.decision;
                running = client
                    .report(d, "start", el.currentTime, false)
                    // A lost report is nothing the viewer can act on.
                    .catch(() => {});
            }
            setMessage("");
            setPausedAt(null);
        };
        function pause() {
            if (started && !disposed) setPausedAt(el.currentTime * 1000);
        }
        const progress = setInterval(() => {
            sample();
            if (!owner || !started || releaseTask) return;
            const d = owner.decision,
                time = el.currentTime,
                paused = el.paused;
            running = running
                .catch(() => {})
                .then(() => {
                    if (!disposed && !releaseTask)
                        return client.report(d, "progress", time, paused);
                })
                .catch(() => {});
        }, 10000);
        el.addEventListener("playing", playing);
        el.addEventListener("pause", pause);
        el.addEventListener("timeupdate", sample);
        el.addEventListener("progress", sample);
        setMessage(tr("Tuning channel…"));
        setFailed(false);
        setRange(null);
        setPausedAt(null);
        void (async () => {
            owner = await tuneChannel(client, channel.Id, elementProbe(el));
            if (disposed) {
                await release();
                return;
            }
            const d = owner.decision;
            const isHls = /\.m3u8(?:\?|$)/i.test(d.url);
            if (isHls && !el.canPlayType("application/vnd.apple.mpegurl")) {
                const { default: Hls, FetchLoader } = await import("hls.js");
                if (disposed) return;
                if (!Hls.isSupported())
                    throw new Error(
                        tr(
                            "This browser cannot play the HLS stream the tuner returned.",
                        ),
                    );
                const hls = new Hls({
                    loader: FetchLoader,
                    fetchSetup: (ctx, init) =>
                        authenticatedMediaRequest(
                            client.account!,
                            ctx.url,
                            init,
                        ),
                });
                engine.current = hls;
                hls.on(Hls.Events.ERROR, (_event, data) => {
                    if (data.fatal)
                        error(
                            new Error(
                                tr(
                                    "The live stream was interrupted. Tune again.",
                                ),
                            ),
                        );
                });
                hls.attachMedia(el);
                hls.loadSource(d.url);
            } else el.src = d.url;
            try {
                await el.play();
            } catch (e) {
                if (disposed) return;
                if (e instanceof DOMException && e.name === "NotAllowedError")
                    setMessage(tr("Press Play to watch this channel."));
                else throw e;
            }
        })().catch(error);
        return () => {
            disposed = true;
            clearInterval(progress);
            el.removeEventListener("playing", playing);
            el.removeEventListener("pause", pause);
            el.removeEventListener("timeupdate", sample);
            el.removeEventListener("progress", sample);
            engine.current?.destroy();
            engine.current = null;
            el.pause();
            el.removeAttribute("src");
            el.load();
            void release().catch(() => {});
        };
    }, [client, channel.Id, attempt]);
    const status = range ? livePosition(range, position, pausedAt) : null;
    return (
        <section className="live-playback">
            <button onClick={onBack}>{tr("Back to Live TV")}</button>
            <h1>{channel.Name}</h1>
            <video
                ref={video}
                playsInline
                controls
                aria-label={tr("{channel} live stream", {
                    channel: channel.Name,
                })}
            />
            <p role="status">
                {message ||
                    (status?.expired
                        ? tr("The paused position has left the live buffer.")
                        : status?.atLiveEdge
                          ? tr("Live")
                          : status?.behindLiveMs != null
                            ? trn(
                                  Math.round(status.behindLiveMs / 1000),
                                  "{n} second behind live",
                                  "{n} seconds behind live",
                              )
                            : tr("Time shift unavailable for this stream."))}
            </p>
            {failed && (
                <button onClick={() => retry((a) => a + 1)}>
                    {tr("Tune again")}
                </button>
            )}
            {range && status?.goLiveMs != null && (
                <button
                    onClick={() => {
                        const el = video.current;
                        if (!el || !el.seekable.length) return;
                        const target =
                                (range.offsetMs + status.goLiveMs!) / 1000,
                            i = el.seekable.length - 1;
                        if (
                            target >= el.seekable.start(i) &&
                            target <= el.seekable.end(i)
                        ) {
                            el.currentTime = target;
                            void el
                                .play()
                                .catch(() =>
                                    setMessage(tr("Press Play to continue.")),
                                );
                        }
                    }}
                >
                    {tr("Go live")}
                </button>
            )}
        </section>
    );
}
