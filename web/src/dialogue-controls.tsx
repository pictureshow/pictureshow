/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef, useState, type RefObject } from "react";
import {
    boostAvailability,
    dialogueModes,
    tunings,
    type DialogueMode,
} from "../core/src/dialogue-boost";
import moduleUrl from "./dialogue-worklet.ts?worker&url";

type Graph = {
    ctx: AudioContext;
    voice: BiquadFilterNode;
    bass: BiquadFilterNode;
    compress: AudioWorkletNode;
    input: MediaElementAudioSourceNode;
};
export function useDialogue(
    media: RefObject<HTMLVideoElement | null>,
    ready: boolean,
    /** SET-33: what every viewing starts with. */
    usual: DialogueMode = "Off",
) {
    const graph = useRef<Graph | null>(null),
        live = useRef(true),
        operation = useRef(0);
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
    const [speaker, setSpeaker] = useState("System output");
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
                    selected?.label ||
                        (selected ? "Selected speaker" : "System output"),
                );
        } catch {
            if (live.current)
                setMessage(
                    "Couldn’t switch audio output. Choose System output to use the device default.",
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
            new URL(el.currentSrc, location.href).origin === location.origin);
    const available =
        boostAvailability(
            false,
            hasRoute &&
                typeof AudioWorkletNode !== "undefined" &&
                typeof AudioContext !== "undefined" &&
                window.isSecureContext,
        ) === "Applies";
    async function choose(next: DialogueMode) {
        if (!el || !available || busy) return;
        const ticket = ++operation.current;
        setMessage("");
        setBusy(true);
        let pending: AudioContext | undefined;
        try {
            if (!graph.current && next !== "Off") {
                const ctx = new AudioContext();
                pending = ctx;
                await ctx.resume();
                await ctx.audioWorklet.addModule(moduleUrl);
                if (el.sinkId) {
                    const routed = ctx as AudioContext & {
                        setSinkId?: (id: string) => Promise<void>;
                    };
                    if (!routed.setSinkId)
                        throw new Error("Speaker route unavailable");
                    await routed.setSinkId(el.sinkId);
                }
                if (!live.current || operation.current !== ticket) {
                    await ctx.close();
                    return;
                }
                const bass = ctx.createBiquadFilter(),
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
                bass.connect(voice).connect(compress).connect(ctx.destination);
                // Media ownership is taken last, after the optional graph is fully connected.
                const input = ctx.createMediaElementSource(el);
                input.connect(bass);
                graph.current = { ctx, voice, bass, compress, input };
                pending = undefined;
            }
            const g = graph.current;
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
            if (pending) void pending.close().catch(() => {});
            if (live.current)
                setMessage(
                    "Dialogue boost is unavailable for this playback route.",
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
    const label = mode === "Night" ? "Night mode" : mode;
    const view = (
        <section>
            <div aria-label="Audio output">
                <h3>Audio output</h3>
                <p>{speaker}</p>
                {devices?.selectAudioOutput && routeTarget?.setSinkId ? (
                    <>
                        <button
                            disabled={busy}
                            onClick={() => void chooseSpeaker(false)}
                        >
                            Choose speaker
                        </button>
                        {speaker !== "System output" && (
                            <button
                                disabled={busy}
                                onClick={() => void chooseSpeaker(true)}
                            >
                                System output
                            </button>
                        )}
                    </>
                ) : (
                    <p>Choose a speaker in your device’s sound settings.</p>
                )}
            </div>
            <h3>Dialogue boost</h3>
            <div role="radiogroup" aria-label="Dialogue boost">
                {dialogueModes.map((value) => (
                    <button
                        role="radio"
                        key={value}
                        disabled={busy || !available}
                        aria-checked={mode === value}
                        onClick={() => void choose(value)}
                    >
                        {value === "Night" ? "Night mode" : value}
                    </button>
                ))}
            </div>
            {(!available || message) && (
                <p role="status">
                    {message ||
                        "Dialogue boost is unavailable for this playback route."}
                </p>
            )}
        </section>
    );
    return { view, label };
}
