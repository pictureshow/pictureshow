/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef, useState, type RefObject } from "react";
import { counted, tr, trIn } from "@pictureshow/core";
import {
    boostAvailability,
    dialogueModes,
    tunings,
    type DialogueMode,
} from "../core/src/dialogue-boost";
import { normalizeDelay } from "./player-subtitles";
import moduleUrl from "./dialogue-worklet.ts?worker&url";

type Graph = {
    ctx: AudioContext;
    voice: BiquadFilterNode;
    bass: BiquadFilterNode;
    compress: AudioWorkletNode;
    delay: DelayNode;
    input: MediaElementAudioSourceNode;
};
function modeName(mode: DialogueMode) {
    switch (mode) {
        case "Off":
            return tr("Off");
        case "Dialogue":
            return tr("Clear dialogue");
        case "Night":
            return tr("Night mode");
    }
}
/** A browser can hold the sound back but never bring it forward (PLAY-64). */
const LONGEST_DELAY_MS = 10000;
export function useDialogue(
    media: RefObject<HTMLVideoElement | null>,
    ready: boolean,
    /** SET-33: what every viewing starts with. */
    usual: DialogueMode = "Off",
) {
    const graph = useRef<Graph | null>(null),
        making = useRef<Promise<Graph | undefined>>(undefined),
        live = useRef(true),
        operation = useRef(0);
    const [delay, setDelay] = useState(0);
    const wantedDelay = useRef(0);
    const [mode, setMode] = useState<DialogueMode>("Off"),
        [message, setMessage] = useState(""),
        [busy, setBusy] = useState(false);
    useEffect(() => {
        live.current = true;
        return () => {
            live.current = false;
            operation.current++;
            if (graph.current) void graph.current.ctx.close().catch(() => {});
        };
    }, []);
    const [speaker, setSpeaker] = useState<{
        kind: "system" | "selected";
        label?: string;
    }>({ kind: "system" });
    const devices = navigator.mediaDevices as
        | (MediaDevices & {
              selectAudioOutput?: () => Promise<MediaDeviceInfo>;
          })
        | undefined;
    const el = media.current;
    const sink = graph.current?.ctx as
        | (AudioContext & { setSinkId?: (id: string) => Promise<void> })
        | undefined;
    const routeTarget = sink ?? el;
    async function chooseSpeaker(useDefault: boolean) {
        if (!routeTarget?.setSinkId || busy) return;
        setBusy(true);
        setMessage("");
        try {
            const selected = useDefault
                ? undefined
                : await devices?.selectAudioOutput?.();
            if (!live.current || (!useDefault && !selected)) return;
            await routeTarget.setSinkId(selected?.deviceId ?? "");
            if (live.current)
                setSpeaker(
                    selected
                        ? {
                              kind: "selected",
                              label: selected.label || undefined,
                          }
                        : { kind: "system" },
                );
        } catch {
            if (live.current)
                setMessage(
                    tr(
                        "Couldn’t switch audio output. Choose System output to use the device default.",
                    ),
                );
        } finally {
            if (live.current) setBusy(false);
        }
    }
    const hasRoute =
        !!el &&
        ready &&
        !!el.currentSrc &&
        (el.currentSrc.startsWith("blob:") ||
            el.crossOrigin === "anonymous" ||
            new URL(el.currentSrc, location.href).origin === location.origin) &&
        // WebKit hands Web Audio only silence for a segmented stream (bug 180696, measured 2026-12-22).
        !(
            "GestureEvent" in window &&
            /^blob:|\.m3u8(\?|$)/.test(el.currentSrc)
        );
    const available =
        boostAvailability(
            false,
            hasRoute &&
                typeof AudioWorkletNode !== "undefined" &&
                typeof AudioContext !== "undefined" &&
                window.isSecureContext,
        ) === "Applies";
    /** The sound graph, made once, the first time something needs it. */
    function soundGraph(): Promise<Graph | undefined> {
        return (making.current ??= (async () => {
            const ctx = new AudioContext();
            try {
                await ctx.resume();
                await ctx.audioWorklet.addModule(moduleUrl);
                if (el!.sinkId) {
                    const routed = ctx as AudioContext & {
                        setSinkId?: (id: string) => Promise<void>;
                    };
                    if (!routed.setSinkId)
                        // Not shown: internal audio graph error.
                        throw new Error("Speaker route unavailable");
                    await routed.setSinkId(el!.sinkId);
                }
                if (!live.current) {
                    await ctx.close();
                    return;
                }
                const bass = ctx.createBiquadFilter(),
                    delay = ctx.createDelay(LONGEST_DELAY_MS / 1000 + 0.1),
                    voice = ctx.createBiquadFilter(),
                    compress = new AudioWorkletNode(
                        ctx,
                        "pictureshow-dialogue",
                    );
                bass.type = "lowshelf";
                bass.frequency.value = 180;
                voice.type = "peaking";
                voice.frequency.value = 2600;
                voice.Q.value = 0.8;
                delay
                    .connect(bass)
                    .connect(voice)
                    .connect(compress)
                    .connect(ctx.destination);
                // Media ownership is taken last, after the optional graph is fully connected.
                const input = ctx.createMediaElementSource(el!);
                input.connect(delay);
                return (graph.current = {
                    ctx,
                    voice,
                    bass,
                    compress,
                    delay,
                    input,
                });
            } catch (e) {
                making.current = undefined;
                void ctx.close().catch(() => {});
                throw e;
            }
        })());
    }
    async function choose(next: DialogueMode) {
        if (!el || !available || busy) return;
        const ticket = ++operation.current;
        setMessage("");
        setBusy(true);
        try {
            const g = next === "Off" ? graph.current : await soundGraph();
            if (!live.current || operation.current !== ticket) return;
            if (g) {
                await g.ctx.resume();
                if (!live.current || operation.current !== ticket) return;
                const tuning = next === "Off" ? null : tunings[next];
                g.voice.gain.setTargetAtTime(
                    tuning?.speech ?? 0,
                    g.ctx.currentTime,
                    0.02,
                );
                g.bass.gain.setTargetAtTime(
                    tuning?.bass ?? 0,
                    g.ctx.currentTime,
                    0.02,
                );
                g.compress.port.postMessage(next);
            }
            setMode(next);
        } catch {
            if (live.current)
                setMessage(
                    tr("This browser can’t change the sound of this video."),
                );
        } finally {
            if (live.current && operation.current === ticket) setBusy(false);
        }
    }
    // The press that opened the player lets the sound graph start; without one, sound stays as it is.
    const started = useRef(false);
    useEffect(() => {
        if (!available || started.current || usual === "Off") return;
        if (navigator.userActivation && !navigator.userActivation.hasBeenActive)
            return;
        started.current = true;
        void choose(usual);
    }, [available, usual]);
    async function holdBack(ms: number) {
        const next = Math.min(
            LONGEST_DELAY_MS,
            Math.max(0, normalizeDelay(ms)),
        );
        if (!available || busy) return;
        const before = wantedDelay.current;
        wantedDelay.current = next;
        setDelay(next);
        try {
            const g = next || making.current ? await soundGraph() : undefined;
            if (!g || !live.current) return;
            await g.ctx.resume();
            g.delay.delayTime.setValueAtTime(
                wantedDelay.current / 1000,
                g.ctx.currentTime,
            );
        } catch {
            wantedDelay.current = before;
            if (live.current) setDelay(before);
        }
    }
    const delayView = available && (
        <section className="subtitle-timing" aria-label={tr("Audio delay")}>
            <p className="subtitle-delay-value" aria-live="polite">
                {delay
                    ? tr("Audio delay: {value}", {
                          value: tr("+{n} ms (later)", {
                              n: counted(Math.abs(delay)),
                          }),
                      })
                    : tr("Audio delay: in sync")}
            </p>
            <div className="subtitle-delay">
                {(
                    [
                        [
                            "earlier",
                            trIn("subtitle timing", "Earlier"),
                            tr("Audio delay, earlier"),
                            delay - 100,
                            !delay,
                        ],
                        [
                            "reset",
                            tr("Reset"),
                            tr("Audio delay, reset"),
                            0,
                            false,
                        ],
                        [
                            "later",
                            trIn("subtitle timing", "Later"),
                            tr("Audio delay, later"),
                            delay + 100,
                            delay >= LONGEST_DELAY_MS,
                        ],
                    ] as const
                ).map(([key, name, spoken, to, off]) => (
                    <button
                        key={key}
                        aria-label={spoken}
                        // Not `disabled`: at the end of its reach it still holds a remote's place.
                        aria-disabled={off || busy}
                        onClick={() => void (off || holdBack(to))}
                    >
                        {name}
                    </button>
                ))}
            </div>
            <p className="subtitle-delay-help">
                {tr(
                    "Use Later if you hear things before you see them. A browser can’t play sound earlier than the picture.",
                )}
            </p>
        </section>
    );
    const label = modeName(mode);
    const speakerText =
        speaker.kind === "system"
            ? tr("System output")
            : (speaker.label ?? tr("Selected speaker"));
    const view = (
        <section>
            <div aria-label={tr("Audio output")}>
                <h3>{tr("Audio output")}</h3>
                <p>{speakerText}</p>
                {devices?.selectAudioOutput && routeTarget?.setSinkId ? (
                    <>
                        <button
                            disabled={busy}
                            onClick={() => void chooseSpeaker(false)}
                        >
                            {tr("Choose speaker")}
                        </button>
                        {speaker.kind !== "system" && (
                            <button
                                disabled={busy}
                                onClick={() => void chooseSpeaker(true)}
                            >
                                {tr("System output")}
                            </button>
                        )}
                    </>
                ) : (
                    <p>
                        {tr(
                            "Choose a speaker in your device’s sound settings.",
                        )}
                    </p>
                )}
            </div>
            <h3>{tr("Dialogue boost")}</h3>
            <div role="radiogroup" aria-label={tr("Dialogue boost")}>
                {dialogueModes.map((value) => (
                    <button
                        role="radio"
                        key={value}
                        disabled={busy || !available}
                        aria-checked={mode === value}
                        onClick={() => void choose(value)}
                    >
                        {modeName(value)}
                    </button>
                ))}
            </div>
            {(!available || message) && (
                <p role="status">
                    {message ||
                        tr("This browser can’t change the sound of this video.")}
                </p>
            )}
        </section>
    );
    return { view, label, delayView };
}
