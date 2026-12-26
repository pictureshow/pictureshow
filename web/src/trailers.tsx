/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-36: what the server has to show before a film. It plays over the film, which is open and waits behind it, and the
// server hears nothing of it: a trailer is never watched and never the place to resume.
import {
    useEffect,
    useImperativeHandle,
    useLayoutEffect,
    useRef,
    useState,
    type Ref,
} from "react";
import type Hls from "hls.js";
import {
    elementProbe,
    encode,
    guardedMediaRequest,
    tr,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import { TrailerPatience } from "../core/src/trailers-before";
import { nativeHlsHere } from "./hls-end";
import { Icon } from "./icons";
import { spatialKey } from "./navigation";

export type TrailersHandle = { toggle: () => void };

export function Trailers({
    client,
    titles,
    sound,
    over,
    close,
    ref,
}: {
    client: Jellyfin;
    titles: Item[];
    /** As loud as the film will be. */
    sound: { volume: number; muted: boolean };
    /** To the film. */
    over: () => void;
    close: () => void;
    ref: Ref<TrailersHandle>;
}) {
    const [at, setAt] = useState(0),
        [paused, setPaused] = useState(false),
        [moving, setMoving] = useState(false),
        video = useRef<HTMLVideoElement>(null),
        dialog = useRef<HTMLDialogElement>(null),
        stopped = useRef(false),
        act = useRef({ over, close });
    act.current = { over, close };
    const done = useRef(false),
        finish = (how: "over" | "close") => {
            if (done.current) return;
            done.current = true;
            act.current[how]();
        },
        toggle = () => {
            stopped.current = !stopped.current;
            setPaused(stopped.current);
            if (stopped.current) video.current?.pause();
            else void video.current?.play().catch(() => {});
        };
    useImperativeHandle(ref, () => ({ toggle }));
    useLayoutEffect(() => {
        const el = dialog.current!;
        el.showModal();
        el.querySelector<HTMLElement>(".primary")?.focus();
        return () => el.close();
    }, []);
    useEffect(() => {
        const el = video.current!,
            stream = client
                .catalog<Item>("Items/" + encode(titles[at].Id))
                .then((item) => client.prepare(item, elementProbe(el), 0)),
            patience = new TrailerPatience(performance.now());
        let live = true,
            hls: Hls | undefined;
        const next = () => {
            if (!live) return;
            live = false;
            if (at + 1 < titles.length) setAt(at + 1);
            else finish("over");
        };
        setMoving(false);
        el.volume = sound.volume;
        el.muted = sound.muted;
        void (async () => {
            const { url } = await stream;
            if (!live) return;
            if (
                /\.m3u8(?:\?|$)/i.test(url) &&
                !nativeHlsHere(el)
            ) {
                const { default: Hls, FetchLoader } = await import("hls.js");
                if (!live) return;
                hls = new Hls({
                    loader: FetchLoader,
                    fetchSetup: (context, init) =>
                        guardedMediaRequest(client.account!, context.url, init),
                });
                hls.on(Hls.Events.ERROR, (_event, data) => {
                    if (data.fatal) next();
                });
                hls.attachMedia(el);
                hls.loadSource(url);
            } else el.src = url;
            if (!stopped.current) await el.play();
        })().catch((e) => {
            // A pause while it still loads ends its play() too.
            if (!(e instanceof DOMException && e.name === "AbortError")) next();
        });
        const timer = setInterval(() => {
            const shows = el.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA;
            if (shows && el.currentTime > 0) setMoving(true);
            if (
                patience.givesWay(
                    performance.now(),
                    shows ? el.currentTime : null,
                    stopped.current,
                )
            )
                finish("over");
        }, 200);
        el.addEventListener("ended", next);
        el.addEventListener("error", next);
        return () => {
            live = false;
            clearInterval(timer);
            el.removeEventListener("ended", next);
            el.removeEventListener("error", next);
            hls?.destroy();
            el.pause();
            el.removeAttribute("src");
            el.load();
            // The server needn't go on with it.
            void stream.then((d) => client.stopEncoding(d)).catch(() => {});
        };
    }, [at]);
    const stay = (e: React.SyntheticEvent) => e.stopPropagation();
    return (
        <dialog
            ref={dialog}
            className="trailers"
            aria-label={titles[at].Name}
            onPointerDown={stay}
            onPointerUp={stay}
            onPointerMove={stay}
            onClick={stay}
            onDoubleClick={stay}
            onContextMenu={stay}
            onCancel={(e) => {
                e.preventDefault();
                finish("close");
            }}
            onKeyDown={(e) => {
                e.stopPropagation();
                // Not shown: keyboard key names.
                const plays = [
                    "k",
                    "MediaPlayPause",
                    "MediaPlay",
                    "MediaPause",
                ];
                if (plays.includes(e.key)) {
                    e.preventDefault();
                    if (!e.repeat) toggle();
                } else spatialKey(e.nativeEvent, () => finish("close"));
            }}
        >
            <video ref={video} playsInline disableRemotePlayback />
            {!moving && !paused && (
                <span className="wait-ring" aria-hidden="true" />
            )}
            <div className="trailers-top">
                <button
                    aria-label={tr("Close player")}
                    onClick={() => finish("close")}
                >
                    <Icon name="back" />
                </button>
                <button
                    aria-label={paused ? tr("Play") : tr("Pause")}
                    onClick={toggle}
                >
                    <Icon name={paused ? "play" : "pause"} />
                </button>
            </div>
            <div className="trailers-foot">
                <p>
                    <strong>{titles[at].Name}</strong>
                    {titles.length > 1 && (
                        <small>
                            {
                                // For translators: which of the trailers before a film is playing.
                                tr("{n} of {total}", {
                                    n: at + 1,
                                    total: titles.length,
                                })
                            }
                        </small>
                    )}
                </p>
                <button className="primary" onClick={() => finish("over")}>
                    <Icon name="next" />
                    {
                        // For translators: leaves the trailers before a film.
                        tr("Skip to the film")
                    }
                </button>
            </div>
        </dialog>
    );
}
