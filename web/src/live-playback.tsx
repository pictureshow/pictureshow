/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Live TV on the whole screen, with the film player's look and keys.
import {
    useEffect,
    useMemo,
    useRef,
    useState,
    useSyncExternalStore,
    type CSSProperties,
    type KeyboardEvent as ReactKeyboardEvent,
    type ReactNode,
} from "react";
import { createPortal } from "react-dom";
import type Hls from "hls.js";
import {
    AnotherServer,
    guardedMediaRequest,
    elementProbe,
    localAddressSpace,
    tr,
    trIn,
    trn,
    type Jellyfin,
} from "@pictureshow/core";
import {
    tuneChannel,
    livePosition,
    type LiveChoice,
    type LiveWindow,
} from "../core/src/live-player";
import { onAir, type Channel, type Program } from "../core/src/live-guide";
import {
    guideClock,
    liveBufferScrubEnd,
    liveBufferSliderPosition,
    liveForwardSeekAllowed,
    liveTimelineLabel,
    liveTimelineReadout,
    timeRange,
} from "../core/src/live-presentation";
import { LiveTv } from "../core/src/live-tv";
import { SleepTimer, sleepLabel, sleepOptions } from "../core/src/continuation";
import { qualityChoices, qualityLabel } from "../core/src/player-quality";
import { classifyNetwork, qualityCap } from "../core/src/playback-tuning";
import { controlsTimeout } from "../core/src/viewer-settings";
import { imagePath, PrivateImage, type CatalogItem } from "./catalog";
import { nativeHlsHere } from "./hls-end";
import { Icon } from "./icons";
import { lastInput, mouseMoved } from "./last-input";
import { spatialKey } from "./navigation";
import { onMobileData } from "./network";
import {
    pictureInPictureHere,
    togglePictureInPicture,
} from "./picture-in-picture";
import { PLAYER_SHORTCUTS } from "./player-keys";
import {
    PlayerOrientationLock,
    type OrientationApi,
} from "./player-orientation";
import {
    FullscreenButton,
    ShortcutList,
    shortcutOf,
    useFlash,
    useFullscreen,
    VolumeControl,
} from "./player-parts";
import { PlayerLock, touchHere } from "./player-touch";
import { emptyTrackMessage, playerTrackLabels } from "./player-track-labels";
import { readPreferences } from "./settings";
import "./player.css";

/** Music stops for a channel as it does for a film. */
let open = 0;
const heard = new Set<() => void>(),
    opened = (by: number) => {
        open += by;
        heard.forEach((tell) => tell());
    };
export const useLiveOpen = () =>
    useSyncExternalStore(
        (tell) => {
            heard.add(tell);
            return () => heard.delete(tell);
        },
        () => open > 0,
    );

const HOUR = 3_600_000;
type Panel = "channels" | "tracks" | "more" | "quality" | "sleep" | "shortcuts";
const panelTitle = (panel: Panel) => {
    switch (panel) {
        case "channels":
            return tr("Channels");
        case "tracks":
            return tr("Audio & subtitles");
        case "more":
            return tr("Options");
        case "quality":
            return trIn("video or sound", "Quality");
        case "sleep":
            return tr("Sleep timer");
        case "shortcuts":
            return tr("Keyboard shortcuts");
    }
};
const SHORTCUTS = [
    // A broadcast has one speed.
    ...PLAYER_SHORTCUTS.filter((s) => s.keys[0][0].cap !== "<"),
    {
        keys: [
            [
                {
                    get cap() {
                        // For translators: a key on a keyboard, "Page Up".
                        return tr("Page Up");
                    },
                },
                {
                    get cap() {
                        // For translators: a key on a keyboard, "Page Down".
                        return tr("Page Down");
                    },
                },
            ],
        ],
        get action() {
            return tr("Next or previous channel");
        },
    },
];
type Ask = LiveChoice & { channel: Channel; again: number };

export function LivePlayback({
    client,
    channel: first,
    channels: known,
    onBack,
}: {
    client: Jellyfin;
    channel: Channel;
    /** The list it was opened from; asked for when there is none. */
    channels?: Channel[];
    /** With the channel that was on last. */
    onBack: (last: Channel) => void;
}) {
    const root = useRef<HTMLElement>(null),
        video = useRef<HTMLVideoElement>(null),
        engine = useRef<Hls | null>(null),
        dialog = useRef<HTMLDialogElement>(null),
        play = useRef<HTMLButtonElement>(null),
        retry = useRef<HTMLButtonElement>(null),
        /** One tuner may be all there is: the last channel is let go before the next one is asked for. */
        before = useRef<Promise<unknown>>(Promise.resolve()),
        lastActivity = useRef(Date.now());
    const [ask, setAsk] = useState<Ask>({ channel: first, again: 0 }),
        channel = ask.channel;
    const [message, setMessage] = useState(""),
        [failed, setFailed] = useState(false),
        [ready, setReady] = useState(false),
        [buffering, setBuffering] = useState(false),
        [paused, setPaused] = useState(false),
        [range, setRange] = useState<LiveWindow | null>(null),
        [position, setPosition] = useState(0),
        [pausedAt, setPausedAt] = useState<number | null>(null),
        [streams, setStreams] = useState<
            NonNullable<
                Awaited<
                    ReturnType<typeof tuneChannel>
                >["decision"]["source"]["MediaStreams"]
            >
        >([]),
        [playsAudio, setPlaysAudio] = useState<number>();
    const [preferences] = useState(readPreferences),
        [network] = useState(() => {
            const server = new URL(client.account!.server.url);
            return classifyNetwork(
                onMobileData(),
                server.origin === location.origin ||
                    !!localAddressSpace("http://" + server.host),
            );
        }),
        [mbps, setMbps] = useState<number | null>(null),
        bitrate = qualityCap(
            preferences.bitrateMbps,
            network,
            undefined,
            mbps,
            preferences,
        );
    useEffect(() => {
        const page = document.getElementById("root");
        opened(1);
        page?.toggleAttribute("inert", true);
        video.current?.focus({ preventScroll: true });
        return () => {
            page?.toggleAttribute("inert", false);
            opened(-1);
        };
    }, []);
    useEffect(() => {
        const el = video.current!;
        let disposed = false,
            owner: Awaited<ReturnType<typeof tuneChannel>> | undefined,
            started = false,
            running: Promise<unknown> = Promise.resolve(),
            last = 0,
            releaseTask: Promise<void> | undefined;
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
            before.current = release().catch(() => {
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
                hls = engine.current,
                kept = hls?.levels[hls.currentLevel]?.details?.fragmentStart,
                // The browser counts from the start; the server or the player may have let go of that long since.
                start = Math.max(
                    el.seekable.start(i),
                    Math.min(
                        kept ?? 0,
                        el.buffered.length ? el.buffered.start(0) : Infinity,
                    ),
                ),
                end = el.seekable.end(i),
                target = engine.current?.liveSyncPosition ?? end;
            setRange({
                offsetMs: start * 1000,
                durationMs: (end - start) * 1000,
                defaultPositionMs:
                    (Math.min(end, Math.max(start, target)) - start) * 1000,
                seekable: true,
            });
            setPosition((last - start) * 1000);
        };
        const playing = () => {
            if (!owner || disposed || releaseTask) return;
            if (!started) {
                started = true;
                running = client
                    .report(owner.decision, "start", el.currentTime, false)
                    // A lost report is nothing the viewer can act on.
                    .catch(() => {});
            }
            setMessage("");
            setReady(true);
            setBuffering(false);
        };
        const pause = () => {
                if (disposed) return;
                setPaused(true);
                if (started) setPausedAt(el.currentTime * 1000);
            },
            resume = () => {
                setPaused(false);
                setPausedAt(null);
            },
            wait = () => setBuffering(true);
        const progress = setInterval(() => {
                if (!owner || !started || releaseTask) return;
                const d = owner.decision,
                    time = el.currentTime,
                    held = el.paused;
                running = running
                    .catch(() => {})
                    .then(() => {
                        if (!disposed && !releaseTask)
                            return client.report(d, "progress", time, held);
                    })
                    .catch((e) => {
                        if (e instanceof AnotherServer) {
                            el.removeAttribute("src");
                            error(e);
                        }
                    });
            }, 10000),
            // Paused, the broadcast still goes on.
            clock = setInterval(sample, 1000);
        /** The page goes: the report ends the tuner on the server, what comes after it may not be sent any more. */
        const gone = () => {
            if (owner && started && !releaseTask)
                void client
                    .report(
                        owner.decision,
                        "stop",
                        last,
                        true,
                        undefined,
                        undefined,
                        false,
                        true,
                    )
                    .catch(() => {});
        };
        const back = (e: PageTransitionEvent) => {
            if (e.persisted) setAsk((a) => ({ ...a, again: a.again + 1 }));
        };
        const events = {
            playing,
            pause,
            play: resume,
            waiting: wait,
            timeupdate: sample,
            progress: sample,
        };
        for (const [name, heard] of Object.entries(events))
            el.addEventListener(name, heard);
        const broke = () => {
            if (owner && !engine.current && el.getAttribute("src"))
                error(
                    new Error(
                        tr("The live stream was interrupted. Tune again."),
                    ),
                );
        };
        el.addEventListener("error", broke);
        addEventListener("pagehide", gone);
        addEventListener("pageshow", back);
        setMessage("");
        setFailed(false);
        setReady(false);
        setBuffering(false);
        setPaused(false);
        setRange(null);
        setPausedAt(null);
        const earlier = before.current;
        void (async () => {
            // Someone going through the channels wants the one they stop at.
            if (ask.again) await new Promise((done) => setTimeout(done, 300));
            if (disposed) return;
            await earlier;
            if (disposed) return;
            owner = await tuneChannel(client, channel.Id, elementProbe(el), {
                audio: ask.audio,
                subtitle: ask.subtitle,
                bitrate: ask.bitrate ?? bitrate,
            });
            if (disposed) return;
            const d = owner.decision;
            setStreams(d.source.MediaStreams ?? []);
            setPlaysAudio(d.source.DefaultAudioStreamIndex ?? undefined);
            if (/\.m3u8(?:\?|$)/i.test(d.url) && !nativeHlsHere(el)) {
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
                        guardedMediaRequest(client.account!, ctx.url, init),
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
                if (disposed || el.error) return;
                if (e instanceof DOMException && e.name === "NotAllowedError") {
                    setReady(true);
                    setPaused(true);
                    setMessage(tr("Press Play to watch this channel."));
                } else if ((e as Error)?.name !== "AbortError") throw e;
            }
        })()
            .catch(error)
            // Given up while the server was still opening it.
            .finally(() => disposed && release().catch(() => {}))
            .then(settled);
        let settle = () => {};
        const all = new Promise<void>((done) => (settle = done));
        function settled() {
            settle();
        }
        return () => {
            disposed = true;
            clearInterval(progress);
            clearInterval(clock);
            for (const [name, heard] of Object.entries(events))
                el.removeEventListener(name, heard);
            el.removeEventListener("error", broke);
            removeEventListener("pagehide", gone);
            removeEventListener("pageshow", back);
            engine.current?.destroy();
            engine.current = null;
            el.pause();
            el.removeAttribute("src");
            el.load();
            before.current = Promise.all([
                all,
                release().catch(() => {}),
                earlier,
            ]);
        };
    }, [client, ask]);
    useEffect(() => {
        if (failed) retry.current?.focus();
        // A button that went while the channel changes takes the keys with it.
        else if (!document.activeElement?.closest(".live-player"))
            video.current?.focus({ preventScroll: true });
    }, [failed, ready]);

    const status = range ? livePosition(range, position, pausedAt) : null,
        expired = !!status?.expired,
        shifts = !!status?.canTimeShift && ready && !failed,
        seeks = shifts && !expired,
        mayGoOn = liveForwardSeekAllowed(true, range, position, expired),
        readout = liveTimelineReadout(range, position, paused, expired, shifts),
        atEdge = !!status?.atLiveEdge && !paused;
    function seekTo(ms: number) {
        const el = video.current;
        if (!el || !range) return;
        el.currentTime =
            (range.offsetMs +
                Math.min(liveBufferScrubEnd(range), Math.max(0, ms))) /
            1000;
        setPosition(el.currentTime * 1000 - range.offsetMs);
        if (el.paused) setPausedAt(el.currentTime * 1000);
    }
    function start() {
        void video.current
            ?.play()
            .catch(() => setMessage(tr("Press Play to continue.")));
    }
    function goLive() {
        if (status?.goLiveMs == null) return;
        seekTo(status.goLiveMs);
        start();
    }
    function toggle() {
        const el = video.current;
        if (!el || !ready || failed) return;
        lastActivity.current = Date.now();
        if (!el.paused) {
            // Where the server keeps nothing back there is nothing to come back to.
            if (!shifts) return;
            el.pause();
            setControls(true);
        } else if (expired) goLive();
        else start();
    }
    const steps = {
        back: preferences.skipBackSeconds ?? 10,
        forward: preferences.skipForwardSeconds ?? 10,
    };
    function step(sign: number) {
        if (!seeks || (sign > 0 && !mayGoOn)) return;
        seekTo(
            position + sign * (sign < 0 ? steps.back : steps.forward) * 1000,
        );
    }

    // The channels beside this one, and what they show.
    const api = useMemo(() => new LiveTv(client), [client]),
        [channels, setChannels] = useState(known ?? []),
        [programs, setPrograms] = useState<Program[]>([]),
        [now, setNow] = useState(Date.now),
        place = channels.findIndex((c) => c.Id === channel.Id),
        beside = (by: number) =>
            place < 0 || channels.length < 2
                ? undefined
                : channels[(place + by + channels.length) % channels.length],
        airing = programs.find((p) => onAir(p, now)),
        next = programs.find((p) => Date.parse(p.StartDate ?? "") > now),
        ends = airing?.EndDate;
    function tune(to: Channel | undefined) {
        if (!to || to.Id === channel.Id) return;
        lastActivity.current = Date.now();
        setControls(true);
        setPrograms([]);
        setStreams([]);
        setAsk((a) => ({
            channel: to,
            bitrate: a.bitrate,
            again: a.again + 1,
        }));
    }
    const readChannels = () =>
        api.channels().then(
            (list) => list.length && setChannels(list),
            () => {},
        );
    useEffect(() => {
        if (!known?.length) void readChannels();
        const timer = setInterval(() => setNow(Date.now()), 15000);
        return () => clearInterval(timer);
    }, []);
    useEffect(() => {
        let live = true;
        void api
            .guide(
                [channel.Id],
                new Date().toISOString(),
                new Date(Date.now() + 6 * HOUR).toISOString(),
            )
            .then(
                (list) => live && setPrograms(list),
                // The channel's own name says enough without a guide.
                () => {},
            );
        return () => {
            live = false;
        };
        // Again when a programme ends, for the one after the next.
    }, [api, channel.Id, ends]);

    const [controls, setControls] = useState(true),
        [panel, setPanel] = useState<Panel>(),
        [inner, setInner] = useState(false),
        [anchor, setAnchor] = useState<{ x: number; y: number }>(),
        [locked, setLocked] = useState(false),
        [lockThere, setLockThere] = useState(false),
        [lockAsked, setLockAsked] = useState(0),
        [timer] = useState(() => new SleepTimer()),
        [volume, setVolume] = useState(1),
        [muted, setMuted] = useState(false),
        [said, say] = useFlash(),
        screenful = useFullscreen(root, say),
        [turn] = useState(
            () =>
                new PlayerOrientationLock(
                    () => screen.orientation as OrientationApi,
                    () => !!document.fullscreenElement,
                ),
        );
    useEffect(() => {
        turn.fullscreenChanged(screenful.on);
        // A broadcast is wide: a phone that may turn does so for the whole screen.
        if (
            screenful.on &&
            matchMedia(
                // Not shown: CSS media query.
                "(pointer: coarse)",
            ).matches
        )
            void turn.follow("landscape");
    }, [screenful.on]);
    function lock(on: boolean) {
        setLocked(on);
        if (on) {
            setControls(false);
            setPanel(undefined);
        }
    }
    useEffect(() => {
        if (failed) lock(false);
    }, [failed]);
    useEffect(() => {
        const el = video.current!,
            heard = () => {
                setVolume(el.volume);
                setMuted(el.muted);
            };
        el.addEventListener("volumechange", heard);
        const tick = setInterval(() => {
            if (timer.update(performance.now(), channel.Id)) {
                timer.wake();
                lock(false);
                el.pause();
                setControls(true);
            }
        }, 1000);
        return () => {
            el.removeEventListener("volumechange", heard);
            clearInterval(tick);
        };
    }, [channel.Id]);
    useEffect(() => {
        if (
            !controls ||
            panel ||
            paused ||
            !ready ||
            failed ||
            preferences.keepControls
        )
            return;
        const tick = setInterval(() => {
            if (
                Date.now() - lastActivity.current <
                    controlsTimeout(
                        preferences.controlsSeconds ?? null,
                        10000,
                    ) ||
                (lastInput() === "keyboard" &&
                    document.activeElement !== video.current &&
                    document.activeElement !== document.body)
            )
                return;
            setControls(false);
            video.current?.focus();
        }, 500);
        return () => clearInterval(tick);
    }, [controls, panel, paused, ready, failed]);
    // What is said stands clear of the bar.
    useEffect(() => {
        const bar = root.current?.querySelector<HTMLElement>(".player-bar");
        if (!bar) {
            root.current?.style.removeProperty("--controls-top");
            return;
        }
        const measure = () =>
            root.current?.style.setProperty(
                "--controls-top",
                // The bar begins with the shade above its first line.
                `${(bar.firstElementChild ?? bar).getBoundingClientRect().top}px`,
            );
        const seen = new ResizeObserver(measure);
        seen.observe(bar);
        return () => seen.disconnect();
    }, [controls, failed, locked]);
    function reveal(focus = true) {
        lastActivity.current = Date.now();
        setControls(true);
        if (focus) requestAnimationFrame(() => play.current?.focus());
    }
    function hide() {
        setControls(false);
        video.current?.focus();
    }
    function changeVolume(level: number) {
        const el = video.current;
        if (!el) return;
        el.volume = Math.round(Math.min(1, Math.max(0, level)) * 100) / 100;
        if (el.volume) el.muted = false;
    }
    function toggleMute() {
        const el = video.current;
        if (!el) return;
        el.muted = !el.muted;
        say(el.muted ? tr("Muted") : tr("Sound on"));
    }

    // Panels stand above the button that opened them on a computer, at the foot of the screen elsewhere.
    const opener = useRef<HTMLElement>(null);
    function openPanel(to: Panel, from?: HTMLElement | null) {
        const own = !panel;
        if (own) opener.current = from ?? null;
        setInner(panel === "more");
        if (own) {
            const edges = from
                ?.closest<HTMLElement>(".bar-button")
                ?.getBoundingClientRect();
            setAnchor(
                edges?.width &&
                    matchMedia(
                        // Not shown: CSS media query.
                        "(pointer: fine) and (min-width: 600px)",
                    ).matches &&
                    lastInput() !== "touch"
                    ? {
                          x:
                              getComputedStyle(from!).direction === "rtl"
                                  ? innerWidth - edges.right
                                  : edges.left,
                          y: innerHeight - edges.top,
                      }
                    : undefined,
            );
        }
        if (to === "channels") void readChannels();
        setPanel(to);
    }
    function closePanel() {
        setPanel(undefined);
        lastActivity.current = Date.now();
        (opener.current?.isConnected ? opener.current : video.current)?.focus();
    }
    useEffect(() => {
        const el = dialog.current!;
        if (!panel) {
            el.close();
            return;
        }
        if (!el.open) el.showModal();
        const first =
            el.querySelector<HTMLElement>('[aria-checked="true"]') ??
            el.querySelector<HTMLElement>(
                // Not shown: CSS selector.
                ".player-panel-body :is(button, input):not(:disabled)",
            ) ??
            el.querySelector<HTMLElement>(".player-panel-done");
        first?.focus();
        first?.scrollIntoView({ block: "nearest" });
    }, [panel]);
    const leave = () => onBack(channel);
    function back() {
        if (locked) setLockAsked((n) => n + 1);
        else if (controls && ready && !failed) hide();
        else leave();
    }

    const act = useRef<(e: KeyboardEvent) => void>(() => {});
    act.current = (e) => {
        if (e.defaultPrevented || panel || locked) return;
        if (
            ["PageUp", "ChannelUp", "PageDown", "ChannelDown"].includes(e.key)
        ) {
            e.preventDefault();
            tune(beside(/Up$/.test(e.key) ? 1 : -1));
            return;
        }
        const action = shortcutOf(e, video.current, root.current);
        if (!action) return;
        lastActivity.current = Date.now();
        const from = video.current?.muted ? 0 : (video.current?.volume ?? 1);
        switch (action) {
            case "toggle":
                return toggle();
            case "back":
            case "forward":
                reveal(false);
                return step(action === "back" ? -1 : 1);
            case "fullscreen":
                return screenful.toggle();
            case "mute":
                return toggleMute();
            case "louder":
            case "quieter": {
                const level = Math.min(
                    1,
                    Math.max(0, from + (action === "louder" ? 0.05 : -0.05)),
                );
                changeVolume(level);
                return say(tr("Volume {n}%", { n: Math.round(level * 100) }));
            }
            case "help":
                return openPanel("shortcuts");
        }
    };
    useEffect(() => {
        const key = (e: KeyboardEvent) => act.current(e);
        addEventListener("keydown", key);
        return () => removeEventListener("keydown", key);
    }, []);
    // The system's own controls: a headset, a keyboard's media keys, a phone's lock screen, picture in picture.
    const media = useRef({ toggle, step, tune, beside, paused, leave });
    media.current = { toggle, step, tune, beside, paused, leave };
    useEffect(() => {
        const session = navigator.mediaSession;
        if (!session) return;
        const m = () => media.current,
            handlers: [MediaSessionAction, () => void][] = [
                ["play", () => m().paused && m().toggle()],
                ["pause", () => !m().paused && m().toggle()],
                ["stop", () => m().leave()],
                ["seekbackward", () => m().step(-1)],
                ["seekforward", () => m().step(1)],
                ["nexttrack", () => m().tune(m().beside(1))],
                ["previoustrack", () => m().tune(m().beside(-1))],
            ];
        const set = (on: boolean) => {
            for (const [action, handler] of handlers)
                try {
                    session.setActionHandler(action, on ? handler : null);
                } catch {
                    // Not every browser has each of them.
                }
        };
        set(true);
        return () => {
            set(false);
            session.metadata = null;
        };
    }, []);
    useEffect(() => {
        if (navigator.mediaSession)
            navigator.mediaSession.metadata = new MediaMetadata({
                title: airing?.Name ?? channel.Name,
                artist: airing ? channel.Name : "",
            });
    }, [airing?.Id, channel.Id]);

    const audio = streams.filter((s) => s.Type === "Audio"),
        subtitles = streams.filter((s) => s.Type === "Subtitle"),
        number = channel.ChannelNumber?.trim(),
        name = [number, channel.Name].filter(Boolean).join(" "),
        logo = imagePath(channel as CatalogItem, 320),
        waits = !failed && (!ready || (buffering && !paused)),
        beyond = beside(1),
        previous = beside(-1);
    const again = (choice: LiveChoice) => {
        setAsk((a) => ({ ...a, ...choice, again: a.again + 1 }));
        closePanel();
    };
    const radio = (
        key: string | number,
        label: ReactNode,
        chosen: boolean,
        pick: () => void,
    ) => (
        <button key={key} role="radio" aria-checked={chosen} onClick={pick}>
            {label}
        </button>
    );
    const tracks = (
        type: "audio" | "subtitles",
        list: typeof streams,
        chosen: number | undefined,
        pick: (index: number) => void,
    ) => {
        const labels = playerTrackLabels(list);
        return (
            <section>
                <h3>{type === "audio" ? tr("Audio") : tr("Subtitles")}</h3>
                <div
                    role="radiogroup"
                    aria-label={
                        type === "audio"
                            ? tr("Audio tracks")
                            : tr("Subtitle tracks")
                    }
                >
                    {type === "subtitles" &&
                        radio(
                            "off",
                            trIn("subtitles", "Off"),
                            (chosen ?? -1) < 0,
                            () => pick(-1),
                        )}
                    {list.map((s, i) =>
                        radio(s.Index, labels[i], chosen === s.Index, () =>
                            pick(s.Index),
                        ),
                    )}
                </div>
                {!list.length && (
                    <p className="muted">
                        {emptyTrackMessage(
                            // Not shown: kind of track.
                            type === "audio" ? "Audio" : "Subtitles",
                            0,
                        )}
                    </p>
                )}
            </section>
        );
    };
    const row = (
        label: string,
        click: () => void,
        value?: string,
        icon: ReactNode = <Icon name="chevron-right" />,
        opens?: Panel,
    ) => (
        <button
            data-opens={opens}
            className="option-row"
            aria-description={value}
            onClick={click}
        >
            <span>{label}</span>
            {value && <span className="option-value">{value}</span>}
            {icon}
        </button>
    );
    const barButton = (to: Panel, icon: string, extra = "") => (
        <button
            // Not shown: CSS class name.
            className={"bar-button" + extra}
            aria-label={panelTitle(to)}
            aria-haspopup="dialog"
            data-opens={to}
            onClick={(e) => openPanel(to, e.currentTarget)}
        >
            <Icon name={icon as Parameters<typeof Icon>[0]["name"]} />
            <span>{panelTitle(to)}</span>
        </button>
    );
    const sleep = timer.caption(performance.now());
    return createPortal(
        <section
            ref={root}
            // Not shown: CSS class names.
            className={`player player-overlay live-player ${controls || failed ? "controls-visible" : "controls-hidden"}`}
            aria-label={tr("Playing {title}", { title: channel.Name })}
            onPointerDownCapture={() => (lastActivity.current = Date.now())}
            onPointerMove={(e) => {
                if (e.pointerType === "touch" || !mouseMoved()) return;
                lastActivity.current = Date.now();
                if (!controls && !locked) setControls(true);
            }}
            onKeyDown={(e: ReactKeyboardEvent) => {
                lastActivity.current = Date.now();
                if (e.defaultPrevented || panel) return;
                if (e.key === "Escape" || e.key === "Backspace") {
                    e.preventDefault();
                    e.stopPropagation();
                    if (!e.repeat) back();
                } else if (
                    e.target === video.current &&
                    /^(Enter|ArrowUp|ArrowDown)$/.test(e.key)
                ) {
                    e.preventDefault();
                    e.stopPropagation();
                    if (!e.repeat) reveal();
                } else if (
                    /^Arrow/.test(e.key) &&
                    e.target instanceof HTMLElement &&
                    e.target !== video.current &&
                    // Left and Right on a slider are its own.
                    (!(e.target instanceof HTMLInputElement) ||
                        /Up|Down/.test(e.key))
                ) {
                    const line = [
                            ...(e.target
                                // Not shown: CSS selectors.
                                .closest(".track-controls, .transport")
                                ?.querySelectorAll<HTMLElement>(
                                    "button:not(:disabled), input",
                                ) ?? []),
                        ].filter((n) => n.getClientRects().length),
                        rtl =
                            getComputedStyle(line[0]?.parentElement ?? e.target)
                                .direction === "rtl",
                        to =
                            line[
                                line.indexOf(e.target) +
                                    ((e.key === "ArrowRight") !== rtl ? 1 : -1)
                            ];
                    if (/Left|Right/.test(e.key) && line.length) {
                        e.preventDefault();
                        to?.focus();
                    } else spatialKey(e.nativeEvent, back);
                }
            }}
        >
            <video
                ref={video}
                playsInline
                crossOrigin="anonymous"
                tabIndex={0}
                aria-label={tr("{channel} live stream", {
                    channel: channel.Name,
                })}
                onClick={(e) => {
                    if (
                        (e.nativeEvent as PointerEvent).pointerType ===
                            "mouse" &&
                        ready &&
                        !failed
                    )
                        toggle();
                    else if (controls && !failed) hide();
                    else reveal(false);
                }}
                onDoubleClick={(e) => {
                    if ((e.nativeEvent as PointerEvent).pointerType !== "touch")
                        screenful.toggle();
                }}
            />
            {(locked || lockThere) && (
                <PlayerLock
                    asked={lockAsked}
                    paused={paused}
                    quiet={false}
                    gone={() => setLockThere(false)}
                    unlock={() => {
                        setLockThere(true);
                        lock(false);
                        reveal(false);
                        video.current?.focus();
                    }}
                />
            )}
            <div
                className="player-wait"
                role="status"
                data-shown={waits ? "" : undefined}
                data-quiet={ready ? "" : undefined}
            >
                {waits && (
                    <>
                        <i className="wait-ring" aria-hidden="true" />
                        <span>{tr("Tuning channel…")}</span>
                    </>
                )}
            </div>
            <div
                className="player-messages"
                data-covered={panel ? "" : undefined}
                data-error={failed ? "" : undefined}
            >
                <div className="playback-feedback" role="status">
                    {message || said}
                </div>
                {failed && (
                    <div className="player-error">
                        <button ref={retry} onClick={() => again({})}>
                            {tr("Tune again")}
                        </button>
                        <button onClick={leave}>{tr("Go back")}</button>
                    </div>
                )}
            </div>
            {(controls || failed) && !locked && (
                <div className="player-controls">
                    <div className="player-top">
                        {logo ? (
                            <PrivateImage
                                client={client}
                                path={logo}
                                className="playing-logo"
                            />
                        ) : (
                            <span />
                        )}
                        <time>{guideClock(now)}</time>
                    </div>
                    {!failed && (
                        <div className="transport">
                            {previous && (
                                <button
                                    // Not shown: CSS class names.
                                    className="skip-button channel-button"
                                    aria-label={tr("Previous channel")}
                                    title={previous.Name}
                                    aria-keyshortcuts="PageDown"
                                    onClick={() => tune(previous)}
                                >
                                    <Icon name="previous" />
                                </button>
                            )}
                            <button
                                className="skip-button"
                                disabled={!seeks}
                                onClick={() => step(-1)}
                                aria-label={trn(
                                    steps.back,
                                    "Back {n} second",
                                    "Back {n} seconds",
                                )}
                                aria-keyshortcuts="J ArrowLeft"
                            >
                                <Icon name="back10" seconds={steps.back} />
                            </button>
                            <button
                                ref={play}
                                // Not shown: CSS class names.
                                className="primary play-button"
                                disabled={!ready || (!paused && !shifts)}
                                onClick={toggle}
                                aria-label={paused ? tr("Play") : tr("Pause")}
                                aria-keyshortcuts="K Space"
                            >
                                <Icon name={paused ? "play" : "pause"} />
                            </button>
                            <button
                                className="skip-button"
                                disabled={!seeks || !mayGoOn}
                                onClick={() => step(1)}
                                aria-label={trn(
                                    steps.forward,
                                    "Forward {n} second",
                                    "Forward {n} seconds",
                                )}
                                aria-keyshortcuts="L ArrowRight"
                            >
                                <Icon
                                    name="forward10"
                                    seconds={steps.forward}
                                />
                            </button>
                            {beyond && (
                                <button
                                    // Not shown: CSS class names.
                                    className="skip-button channel-button"
                                    aria-label={tr("Next channel")}
                                    title={beyond.Name}
                                    aria-keyshortcuts="PageUp"
                                    onClick={() => tune(beyond)}
                                >
                                    <Icon name="next" />
                                </button>
                            )}
                        </div>
                    )}
                    <div className="player-bar">
                        {sleep && <p className="sleep-caption">{sleep}</p>}
                        <div className="player-heading">
                            <button
                                // Not shown: CSS class names.
                                className="icon-control leave-button"
                                aria-label={tr("Stop and go back")}
                                title={tr("Stop and go back")}
                                onClick={leave}
                            >
                                <Icon name="back" />
                            </button>
                            <div className="player-title">
                                <h1>{airing?.Name ?? name}</h1>
                                <p className="live-line">
                                    {airing
                                        ? [
                                              name,
                                              timeRange(
                                                  airing.StartDate,
                                                  airing.EndDate,
                                                  now,
                                              ),
                                          ].join(" · ")
                                        : ""}
                                </p>
                                {next && (
                                    <p className="live-next">
                                        {
                                            // For translators: what a TV channel shows next, and when: "8:30 PM · News".
                                            tr("Next: {title}", {
                                                title: [
                                                    guideClock(
                                                        Date.parse(
                                                            next.StartDate!,
                                                        ),
                                                    ),
                                                    next.Name,
                                                ].join(" · "),
                                            })
                                        }
                                    </p>
                                )}
                            </div>
                        </div>
                        <div className="player-timeline">
                            {shifts && range ? (
                                <>
                                    <span
                                        // Not shown: CSS class names.
                                        className="total-time live-behind"
                                        aria-hidden="true"
                                    >
                                        {readout.clock ||
                                            (atEdge ? "" : readout.status)}
                                    </span>
                                    <div className="player-track">
                                        <span
                                            className="track-fill"
                                            style={
                                                {
                                                    "--fill":
                                                        liveBufferSliderPosition(
                                                            range,
                                                            position,
                                                            expired,
                                                        ) /
                                                        (liveBufferScrubEnd(
                                                            range,
                                                        ) || 1),
                                                } as CSSProperties
                                            }
                                        />
                                        <input
                                            type="range"
                                            aria-label={tr(
                                                "Live playback position",
                                            )}
                                            aria-valuetext={liveTimelineLabel(
                                                paused,
                                                shifts,
                                                expired,
                                                status?.behindLiveMs,
                                            )}
                                            min={0}
                                            max={liveBufferScrubEnd(range) || 1}
                                            step="any"
                                            value={liveBufferSliderPosition(
                                                range,
                                                position,
                                                expired,
                                            )}
                                            disabled={!seeks}
                                            onChange={(e) =>
                                                seekTo(+e.target.value)
                                            }
                                        />
                                    </div>
                                </>
                            ) : (
                                <span className="bar-space">
                                    {ready &&
                                        !failed &&
                                        tr("Time shift unavailable")}
                                </span>
                            )}
                            {ready &&
                                !failed &&
                                (atEdge || status?.goLiveMs == null ? (
                                    <span
                                        // Not shown: CSS class names.
                                        className="total-time live-mark"
                                        data-live=""
                                    >
                                        {tr("Live")}
                                    </span>
                                ) : (
                                    <button
                                        // Not shown: CSS class names.
                                        className="live-mark"
                                        onClick={() => {
                                            goLive();
                                            play.current?.focus();
                                        }}
                                    >
                                        {tr("Go live")}
                                    </button>
                                ))}
                        </div>
                        <div className="track-controls">
                            {channels.length > 1 &&
                                barButton("channels", "live-tv")}
                            {barButton("tracks", "cc")}
                            {barButton("more", "quality", " more-control")}
                            <span className="bar-space" />
                            <VolumeControl
                                volume={volume}
                                muted={muted}
                                toggle={toggleMute}
                                change={changeVolume}
                            />
                            {screenful.available && (
                                <FullscreenButton
                                    on={screenful.on}
                                    toggle={screenful.toggle}
                                />
                            )}
                        </div>
                    </div>
                </div>
            )}
            <dialog
                ref={dialog}
                // Not shown: CSS class names.
                className={"player-panel" + (anchor ? " player-popover" : "")}
                style={
                    anchor &&
                    ({
                        "--from-start": `${anchor.x}px`,
                        "--from-foot": `${anchor.y}px`,
                    } as CSSProperties)
                }
                aria-label={panel ? panelTitle(panel) : tr("Player controls")}
                onCancel={(e) => {
                    e.preventDefault();
                    closePanel();
                }}
                onClick={(e) => e.target === e.currentTarget && closePanel()}
                onKeyDown={(e) => {
                    e.stopPropagation();
                    if (!e.defaultPrevented)
                        spatialKey(
                            e.nativeEvent,
                            inner && !anchor
                                ? () => {
                                      setInner(false);
                                      setPanel("more");
                                  }
                                : closePanel,
                        );
                }}
            >
                <div className="player-panel-top">
                    {inner && (
                        <button
                            className="icon-control"
                            aria-label={tr("Back to Options")}
                            onClick={() => {
                                setInner(false);
                                setPanel("more");
                            }}
                        >
                            <Icon name="back" />
                        </button>
                    )}
                    <h2>{panel && panelTitle(panel)}</h2>
                    <button className="player-panel-done" onClick={closePanel}>
                        {tr("Done")}
                    </button>
                </div>
                <div className="player-panel-body">
                    {panel === "channels" && (
                        <div role="radiogroup" aria-label={tr("Channels")}>
                            {channels.map((c) =>
                                radio(
                                    c.Id,
                                    <span className="live-choice">
                                        {[c.ChannelNumber?.trim(), c.Name]
                                            .filter(Boolean)
                                            .join(" ")}
                                        <small>
                                            {c.CurrentProgram &&
                                            onAir(c.CurrentProgram, now)
                                                ? c.CurrentProgram.Name
                                                : ""}
                                        </small>
                                    </span>,
                                    c.Id === channel.Id,
                                    () => {
                                        tune(c);
                                        closePanel();
                                    },
                                ),
                            )}
                        </div>
                    )}
                    {panel === "tracks" && (
                        <div className="track-lists">
                            {tracks(
                                "audio",
                                audio,
                                ask.audio ?? playsAudio ?? audio[0]?.Index,
                                (index) => again({ audio: index }),
                            )}
                            {tracks(
                                "subtitles",
                                subtitles,
                                ask.subtitle,
                                (index) => again({ subtitle: index }),
                            )}
                        </div>
                    )}
                    {panel === "more" && (
                        <div className="more-tools">
                            {row(
                                panelTitle("quality"),
                                () => openPanel("quality"),
                                qualityLabel(mbps),
                            )}
                            {row(
                                panelTitle("sleep"),
                                () => openPanel("sleep"),
                                sleep ?? trIn("sleep timer", "Off"),
                            )}
                            {ready &&
                                pictureInPictureHere(video.current) &&
                                row(
                                    tr("Picture in picture"),
                                    () => {
                                        closePanel();
                                        void togglePictureInPicture(
                                            video.current!,
                                        ).catch(() =>
                                            say(
                                                tr(
                                                    "Your browser didn’t open picture in picture.",
                                                ),
                                            ),
                                        );
                                    },
                                    undefined,
                                    null,
                                )}
                            {touchHere() &&
                                ready &&
                                row(
                                    tr("Lock controls"),
                                    () => {
                                        closePanel();
                                        lock(true);
                                    },
                                    undefined,
                                    <Icon name="lock" />,
                                )}
                            {row(
                                panelTitle("shortcuts"),
                                () => openPanel("shortcuts"),
                                undefined,
                                undefined,
                                "shortcuts",
                            )}
                        </div>
                    )}
                    {panel === "quality" && (
                        <div
                            role="radiogroup"
                            aria-label={trIn("video or sound", "Quality")}
                        >
                            {qualityChoices.map((n) =>
                                radio(
                                    n ?? "auto",
                                    qualityLabel(n),
                                    n === mbps,
                                    () => {
                                        setMbps(n);
                                        again({
                                            bitrate: qualityCap(
                                                preferences.bitrateMbps,
                                                network,
                                                undefined,
                                                n,
                                                preferences,
                                            ),
                                        });
                                    },
                                ),
                            )}
                        </div>
                    )}
                    {panel === "sleep" && (
                        <div role="radiogroup" aria-label={tr("Sleep timer")}>
                            {sleepOptions
                                .filter((c) => c !== "EndOfEpisode")
                                .map((c) =>
                                    radio(
                                        c,
                                        sleepLabel(c, true),
                                        timer.choice === c,
                                        () => {
                                            timer.choose(c, performance.now());
                                            closePanel();
                                        },
                                    ),
                                )}
                        </div>
                    )}
                    {panel === "shortcuts" && <ShortcutList list={SHORTCUTS} />}
                </div>
            </dialog>
        </section>,
        document.body,
    );
}
