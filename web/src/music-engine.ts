/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { onMobileData } from "./network";
import { flacFrom } from "./flac-cut";
import { useLayoutEffect, useMemo, useRef, useSyncExternalStore } from "react";
import {
    guardedMediaRequest,
    AnotherServer,
    ClientError,
    counted,
    encode,
    fetchPicture,
    localAddressSpace,
    mayGo,
    mediaUrl,
    ticks,
    tr,
    trn,
    type Account,
    type Decision,
    type Jellyfin,
    type Source,
} from "@pictureshow/core";
import { reduceQueue } from "../core/src/control";
import {
    MUSIC_QUEUE_LIMIT,
    musicIdBatches,
    musicItemsByIdsRequest,
    trackArtistLine,
    trackIsAvailable,
    type MusicItem,
} from "../core/src/music-catalog";
import {
    musicEntries,
    musicPermutation,
    musicPlayDecision,
    musicByHandWaiting,
    musicUpcoming,
    musicWindow,
    musicOutputRepeats,
    type MusicQueueEntry,
    type MusicQueueState,
} from "../core/src/music-queue";
import {
    MUSIC_QUALITIES,
    musicBitrateCeiling,
    musicDeviceProfile,
    musicOutputFacts,
    type MusicAudioCodec,
    type MusicOutput,
} from "../core/src/music-quality";
import {
    defaultMusicReportState,
    reduceMusicReport,
} from "../core/src/music-reports";
import {
    defaultMusicSessionState,
    reduceMusicSession,
} from "../core/src/music-session";
import { accountKey } from "./accounts";
import {
    PAUSES_MS,
    readSong,
    sendsParts,
    SILENCE_MS,
    soundUntil,
} from "./song-file";

/** Seconds of sound held decoded at once: about 140 MB. */
const LONGEST_DECODED = 6 * 60,
    MOST_BYTES = 64 * 1024 * 1024,
    /** Of a song that plays from the server, read beside it for an exact jump: a phone has to hold it. */
    MOST_READ = 256 * 1024 * 1024;
/** Seconds of a song that have to be there before it starts while the rest comes in, and by how many it grows at least. */
const FIRST_PART = 6,
    MORE = 4;
type Queue = MusicQueueState & {
    server: string;
    viewer: string;
    entries: MusicQueueEntry[];
    revision: string;
    generation: string;
    completion: string;
    positionTicks: string;
    paused: boolean;
    shuffled: boolean;
    visited: string[];
    automatic: string[];
    byHand: string[];
};
type State = {
    track?: MusicItem;
    items: MusicItem[];
    index: number;
    playing: boolean;
    position: number;
    duration: number;
    error: string;
    volume: number;
    /** Another queue is up: the page asks before this one takes its place. */
    replacing?: () => void;
    quality: string;
    shuffle: boolean;
    repeat: string;
    output?: MusicOutput;
    controls?: boolean;
};

const queueKey = (a: Account) => "pictureshow.music.queue:" + accountKey(a);
export const musicCardKey = (a: Account) => queueKey(a) + ":hidden";
const qualityKey = "pictureshow.music.quality";
const validQuality = (s: string | null) =>
    MUSIC_QUALITIES.find((v) => s === v) ?? "auto";
export function forgetMusic(account: Account) {
    localStorage.removeItem(queueKey(account));
    localStorage.removeItem(musicCardKey(account));
}

const probes: [MusicAudioCodec, string][] = [
    ["FLAC", "audio/flac"],
    ["AAC", 'audio/mp4; codecs="mp4a.40.2"'],
    ["MP3", "audio/mpeg"],
    ["ALAC", 'audio/mp4; codecs="alac"'],
    // Not shown: MIME type probe.
    ["OPUS", 'audio/ogg; codecs="opus"'],
    // Not shown: MIME type probe.
    ["VORBIS", 'audio/ogg; codecs="vorbis"'],
    // Not shown: MIME type probe.
    ["PCM", 'audio/wav; codecs="1"'],
];

/** Where one song plays from: the file itself, or a stream the server converts for this browser. */
export async function openSong(
    client: Jellyfin,
    item: Pick<MusicItem, "Id">,
    audio: HTMLAudioElement,
    quality: string,
    convert = false,
) {
    const ceiling = musicBitrateCeiling(quality, onMobileData());
    const profile = musicDeviceProfile(
        probes
            .filter(([, mime]) => audio.canPlayType(mime))
            .map(([codec]) => codec),
        ceiling,
    );
    if (convert) profile.DirectPlayProfiles = [];
    const info = await client.request<{
        MediaSources?: Source[];
        PlaySessionId?: string;
    }>("Items/" + encode(item.Id) + "/PlaybackInfo", {
        UserId: client.account!.user.Id,
        DeviceProfile: profile,
        MaxStreamingBitrate: ceiling,
        EnableDirectPlay: !convert,
        EnableDirectStream: false,
        EnableTranscoding: true,
        MaxAudioChannels: 2,
    });
    const direct =
        !convert &&
        info.MediaSources?.find(
            (s) => s.SupportsDirectPlay && (!s.Bitrate || s.Bitrate <= ceiling),
        );
    const source = direct || info.MediaSources?.find((s) => s.TranscodingUrl);
    if (!source || Object.keys(source.RequiredHttpHeaders ?? {}).length)
        // Not shown: internal error replaced by callers.
        throw new Error("No playable audio source.");
    const path = direct
        ? "Audio/" +
          encode(item.Id) +
          "/stream?" +
          new URLSearchParams({
              static: "true",
              mediaSourceId: source.Id,
              playSessionId: info.PlaySessionId ?? "",
          })
        : source.TranscodingUrl!;
    const decision: Decision = {
        itemId: item.Id,
        source,
        method: direct ? "DirectPlay" : "Transcode",
        url: mediaUrl(client.account!, path),
        playSessionId: info.PlaySessionId,
    };
    const reasons =
        new URL(decision.url).searchParams
            .get("TranscodeReasons")
            ?.split(",") ?? [];
    const output = musicOutputFacts(
        source,
        decision.method,
        "local",
        ceiling,
        reasons,
    );
    return { decision, output, quality };
}
type Opened = Awaited<ReturnType<typeof openSong>>;
const isFlac = ({ decision: { source } }: Opened) =>
    source.Container === "flac" ||
    !!source.MediaStreams?.some(
        (s) => s.Type === "Audio" && s.Codec === "flac",
    );
type Scheduled = Opened & {
    /** The second of the song its buffer begins with. */
    base: number;
    entry: string;
    node: AudioBufferSourceNode;
    start: number;
    end: number;
    /** Its buffer is only the beginning of the song, up to here; the rest is still coming in. */
    until?: number;
    /** It played to there, and waits at this place for more. */
    dry?: number;
};

export function orderedSongs(
    order: string[],
    titles: ReadonlyMap<string, MusicItem>,
) {
    return order.map((id) => titles.get(id)!);
}
function createEngine(client: Jellyfin, expired: (e: unknown) => void) {
    const account = client.account;
    const identity = {
        server: client.server.id,
        viewer: account?.user.Id ?? "",
    };
    let q: Queue = reduceQueue(identity, { op: "pause" }).queue;
    const titles = new Map<string, MusicItem>();
    let sequence = 0,
        active = false,
        video = false;
    let state: State = {
        items: [],
        index: -1,
        playing: false,
        position: 0,
        duration: 0,
        error: "",
        volume: 1,
        quality: "auto",
        shuffle: false,
        repeat: "off",
    };
    const listeners = new Set<() => void>();
    function update(changes: Partial<State>) {
        state = { ...state, ...changes };
        listeners.forEach((f) => f());
    }
    const audio = new Audio();
    let context: AudioContext | undefined,
        destination: MediaStreamAudioDestinationNode | undefined;
    let current: Scheduled | undefined, next: Scheduled | undefined;
    let preload: AbortController | undefined,
        opening: AbortController | undefined;
    // A song too long to be decoded whole plays from its file; near its end a jump decodes what is left of it.
    let long:
            | {
                  /** All of it. From the server it is only read for an exact jump. */
                  file?: Blob | Promise<unknown>;
                  url: string;
                  opened: Opened;
                  jumped?: boolean;
              }
            | undefined,
        /** The server was lost while such a song played: how often it has been asked again, and from which place. */
        lost = { tries: 0, at: 0 },
        /** Its file is being opened again, and tells of its beginning until it stands at the song's place. */
        unplaced = false,
        /** The songs no browser can jump in on their way from this server. */
        readWhole = new Set<string>(),
        /** The song stands still since then for want of the server. */
        dryAt = 0,
        stood = "",
        askTimer: ReturnType<typeof setTimeout> | undefined,
        jumps = 0,
        /** The file's clock stands at its end since then, and the browser doesn't say that it ended. */
        stoodSince = 0,
        /** The rest of a long song is being cut after a jump: the place or end its file tells of meanwhile is a guess. */
        cutting = false,
        brokeOff: string | null | undefined;
    let decision: Decision | undefined, disposeStream: (() => void) | undefined;
    /** Makes sound of what came in since, when the part that plays runs out. */
    let topUp: (() => void) | undefined;
    let session = defaultMusicSessionState(),
        reports = defaultMusicReportState();
    let reportChain = Promise.resolve();
    let lastProgress = 0;
    const enabled = () => active && !!account && !video;
    function store(queue: Queue) {
        if (!account) return false;
        try {
            // Only queue identities and reducer history persist, never stream URLs,
            // cover art, playback decisions, or privileged item responses.
            if (queue.order.length)
                localStorage.setItem(
                    queueKey(account),
                    JSON.stringify({ ...queue, paused: true }),
                );
            else forgetMusic(account);
            return true;
        } catch {
            update({
                error: tr(
                    "Could not save this queue on this device. Try again.",
                ),
            });
            return false;
        }
    }
    function edit(op: string, parameters: Record<string, unknown> = {}) {
        return reduceQueue(q, {
            op,
            generation: q.generation,
            revision: q.revision,
            ...parameters,
        }) as { queue: Queue; outcome: string };
    }
    function publish(queue: Queue, reset = false) {
        q = queue;
        const entries = new Map(q.entries.map((e) => [e.id, e.media]));
        const items = orderedSongs(q.order, titles);
        const index = q.current
            ? q.order.indexOf(q.current)
            : items.length
              ? 0
              : -1;
        const track = items[index];
        update({
            items,
            index,
            track,
            repeat: q.repeat,
            shuffle: q.shuffled,
            ...(reset || !q.current
                ? {
                      position: Number(q.positionTicks) / 1e7,
                      duration: (track?.RunTimeTicks ?? 0) / 1e7,
                      controls: !q.paused,
                      playing: false,
                      output: undefined,
                  }
                : {}),
        });
        for (const id of titles.keys()) if (!entries.has(id)) titles.delete(id);
    }
    function failure(err: unknown) {
        if (err instanceof ClientError && err.kind === "EXPIRED" && active) {
            stop();
            expired(err);
            return true;
        }
        return false;
    }
    function report(op: string, failed = false) {
        const d = decision;
        if (!d) return;
        reports = reduceMusicReport(reports, {
            op,
            entry: q.current,
            media: d.itemId,
            ticks: ticks(state.position),
            paused: q.paused,
            natural: op === "ended",
            durationTicks: ticks(state.duration),
            failed,
        });
        for (const effect of reports.effects) {
            const type =
                effect.report === "start"
                    ? "start"
                    : effect.report === "stopped"
                      ? "stop"
                      : "progress";
            reportChain = reportChain
                .then(() =>
                    client.report(
                        d,
                        type,
                        Number(effect.ticks) / 1e7,
                        effect.paused,
                        undefined,
                        undefined,
                        effect.failed,
                        type === "stop",
                    ),
                )
                .catch((err) => {
                    // What plays straight from that address stops.
                    if (err instanceof AnotherServer) {
                        if (type === "progress" && decision === d)
                            strangers(err);
                        return;
                    }
                    if (!failure(err) && active)
                        update({
                            error: tr(
                                "The server could not save your listening progress.",
                            ),
                        });
                });
        }
        if (op === "playing" || op === "progress") lastProgress = Date.now();
    }
    function cancelNext() {
        preload?.abort();
        preload = undefined;
        if (next) {
            next.node.onended = null;
            next.node.stop();
            next = undefined;
        }
    }
    function release(natural = false, failed = false) {
        opening?.abort();
        opening = undefined;
        cancelNext();
        topUp = undefined;
        if (current) {
            current.node.onended = null;
            current.node.stop();
            current = undefined;
        }
        audio.onpause = null;
        audio.onplaying = null;
        audio.onended = null;
        audio.onerror = null;
        audio.onloadedmetadata = null;
        audio.pause();
        disposeStream?.();
        disposeStream = undefined;
        long = undefined;
        clearTimeout(askTimer);
        askTimer = undefined;
        lost = { tries: 0, at: 0 };
        unplaced = false;
        dryAt = 0;
        cutting = false;
        jumps++;
        audio.srcObject = null;
        audio.removeAttribute("src");
        audio.load();
        report(natural ? "ended" : "stop", failed);
        if (decision?.method === "Transcode")
            void client.stopEncoding(decision).catch(() => {});
        decision = undefined;
    }
    function clock() {
        if (!decision || q.paused || !state.playing) return;
        topUp?.();
        if ((cutting && !current) || current?.dry !== undefined) return;
        const at = current
            ? Math.min(context!.currentTime, current.end) - current.start
            : audio.currentTime;
        if (!Number.isFinite(at)) return;
        const position = unplaced ? state.position : Math.max(0, at);
        if (!current && long && streams(long)) {
            if (askTimer) return;
            if (position > lost.at + 5) lost.tries = 0;
            // Safari says it has enough of a file whose server is gone: only what moves counts.
            const loaded = audio.buffered.length
                    ? audio.buffered.end(audio.buffered.length - 1)
                    : 0,
                stands = `${audio.currentTime} ${loaded}`;
            if (stands !== stood || !dryAt) {
                stood = stands;
                dryAt = Date.now();
            } else if (Date.now() - dryAt > SILENCE_MS) return askAgain();
        }
        q.positionTicks = String(ticks(position));
        update({ position });
        if (!current && state.duration) {
            const left = state.duration - position;
            // After a jump that was only a guess, the last minute is played exactly.
            if (long?.jumped && left < 60) void playRest(position, true);
            // Safari leaves such a file standing at its end for good.
            if (left > 0.3 || audio.ended) stoodSince = 0;
            else if (!stoodSince) stoodSince = Date.now();
            else if (Date.now() - stoodSince > 1500) {
                stoodSince = 0;
                return change("end");
            }
        }
        if (Date.now() - lastProgress >= 10000) {
            report("progress");
            store(q);
        }
    }
    function stop() {
        clock();
        release();
        session = reduceMusicSession(session, {
            op: video ? "video-start" : "stop",
        });
        q = edit("pause").queue;
        if (q.order.length && active) store(q);
        update({ playing: false, output: undefined, controls: false });
    }
    function pause() {
        if (!enabled() || q.paused) return;
        clock();
        session = reduceMusicSession(session, { op: "viewer-pause" });
        q = edit("pause").queue;
        if (current) void context?.suspend();
        audio.pause();
        report("progress");
        store(q);
        update({ playing: false });
    }
    function gesture() {
        if (!context && typeof AudioContext !== "undefined") {
            try {
                context = new AudioContext();
                destination = context.createMediaStreamDestination();
            } catch {
                context = undefined;
            }
        }
        if (context?.state === "suspended")
            void context.resume().catch(() => {});
    }
    function run() {
        if (!enabled() || q.paused) return;
        const token = opening;
        const started = () => {
            // Safari's engine doesn't always say "playing" after a file that broke off.
            if (token === opening && !q.paused && !state.playing)
                audio.onplaying?.(new Event("playing"));
        };
        void audio.play().then(started, (err) => {
            if (token !== opening || q.paused || err?.name === "AbortError")
                return;
            if (err?.name === "NotAllowedError") {
                pause();
                update({ error: tr("Tap Play to start the song.") });
            } else refused(err);
        });
    }
    /** Safari plays nothing at all from a server that can't send a part of a file. */
    function refused(error: unknown) {
        const song = long;
        if (!song || !streams(song) || !unplaced || lost.tries)
            return failed(error);
        void sendsParts(account!, song.url, AbortSignal.timeout(10000)).then(
            (parts) => {
                if (long !== song) return;
                if (parts) failed(error);
                else wholeInstead();
            },
        );
    }
    function resume() {
        if (!enabled() || !state.track) return;
        gesture();
        update({ error: "", controls: true });
        if (!q.current) return change("jump", { entry: q.order[0] });
        if (!q.paused) return;
        session = reduceMusicSession(session, { op: "viewer-play" });
        q = edit("play").queue;
        // The server was lost while it stood still.
        if (long && !current && audio.error) return reopen(run);
        if (decision && (audio.srcObject || audio.src)) run();
        else if (!opening) void open();
    }
    const streams = (song: { file?: unknown; url: string }) =>
        !song.url.startsWith("blob:");
    /** A server, or a proxy before it, that only sends a file from its beginning: the browser can't go to a place in it. */
    function outOfReach(position: number) {
        if (current || !long || !streams(long) || !audio.readyState)
            return false;
        const { seekable } = audio;
        for (let i = 0; i < seekable.length; i++)
            if (
                seekable.start(i) <= position + 1 &&
                seekable.end(i) >= position - 1
            )
                return false;
        return position > 1;
    }
    /** Read as a whole first, then, and played from there. */
    function wholeInstead() {
        readWhole.add(decision!.itemId);
        release();
        update({ playing: false });
        void open();
    }
    /** The long song's file once more, when its address has said it is still the server's (AUTH-25). */
    function reopen(then: () => void, unanswered = failed) {
        const song = long!,
            still = () => enabled() && long === song && !current,
            set = () => {
                unplaced = true;
                audio.src = song.url;
                then();
            },
            wait = streams(song) ? mayGo(account!) : undefined;
        if (!wait) return set();
        wait.then(
            () => still() && set(),
            (e) =>
                still() &&
                (e instanceof AnotherServer ? failed : unanswered)(e),
        );
    }
    /** A song that plays from the server is asked for again where it stands, a few times. */
    function askAgain() {
        const song = long;
        if (askTimer || !song) return;
        dryAt = 0;
        if (lost.tries >= PAUSES_MS.length)
            // Not shown: internal error replaced by failed().
            return failed(new ClientError("NETWORK", "The server is gone."));
        lost.at = state.position;
        askTimer = setTimeout(() => {
            askTimer = undefined;
            if (long !== song || current || q.paused) return;
            reopen(run, askAgain);
        }, PAUSES_MS[lost.tries++]);
    }
    const strangers = (error: AnotherServer) => failed(error);
    function failed(error: unknown) {
        if (!enabled() || failure(error)) return;
        if (error instanceof ClientError && error.kind === "NETWORK") {
            stop();
            update({
                error:
                    error instanceof AnotherServer
                        ? error.message
                        : tr("Couldn’t reach the server. Press Play to retry."),
            });
            return;
        }
        // A long file that broke off goes on where it stood, converted, before the next song is taken; once.
        const again = !!long && brokeOff !== q.current;
        if (long) brokeOff = q.current;
        if (decision?.method === "DirectPlay" && (again || !state.playing)) {
            release(false, true);
            void open(true);
            return;
        }
        const name = state.track?.Name;
        change("error", { music: true });
        update({
            error: name
                ? tr("Couldn’t play {song}.", { song: name })
                : tr("Couldn’t play this song."),
        });
    }

    // Two decoded buffers maximum. Both sources run on the same sample clock
    // through a persistent media element, so a JS timer never sets the boundary.
    function eligible(item: MusicItem) {
        return (
            context &&
            destination &&
            item.RunTimeTicks &&
            item.RunTimeTicks <= LONGEST_DECODED * 1e7
        );
    }
    function schedule(
        entry: string,
        opened: Opened,
        buffer: AudioBuffer,
        when: number,
        offset = 0,
        /** The second of the song the buffer begins with. */
        base = 0,
        until?: number,
    ): Scheduled {
        const node = context!.createBufferSource();
        node.buffer = buffer;
        node.connect(destination!);
        const start = when - offset;
        const slot: Scheduled = {
            decision: opened.decision,
            output: opened.output,
            quality: opened.quality,
            entry,
            node,
            start,
            base,
            end: start + (until ?? base + buffer.duration),
            until,
        };
        node.onended = () => {
            if (current !== slot) return;
            if (until === undefined) change("end");
            else slot.dry ??= until;
        };
        node.start(when, Math.max(0, offset - base));
        if (until !== undefined) node.stop(slot.end);
        return slot;
    }
    /** Puts more of the playing song in place of what there was of it, on the same clock and between two samples. */
    function sound(opened: Opened, buffer: AudioBuffer, until?: number) {
        const was = current,
            running = was && was.dry === undefined,
            rate = context!.sampleRate,
            when =
                Math.ceil(
                    (context!.currentTime + (running ? 0.05 : 0)) * rate,
                ) / rate,
            at = running ? when - was.start : (was?.dry ?? state.position);
        // One that waits needs more than a blink of sound to go on with.
        if (until !== undefined && at > until - (running ? 0 : MORE / 2))
            return;
        if (was) {
            was.node.onended = null;
            was.node.stop(when);
        }
        current = schedule(q.current!, opened, buffer, when, at, 0, until);
        if (was) return;
        audio.srcObject = destination!.stream;
        run();
    }
    /** For a song that takes its time to come in: sounds what is there. */
    function early(item: MusicItem, opened: Opened, signal: AbortSignal) {
        const began = performance.now(),
            seconds = (item.RunTimeTicks ?? 0) / 1e7;
        let decoded = 0,
            busy = false;
        const grow = (pieces: BlobPart[], bytes: number, of: number) => {
            if (busy || !of || of > MOST_BYTES || !eligible(item)) return;
            // Nearly there: all of it, then, and nothing decoded twice.
            const took = performance.now() - began;
            if (!current && ((of - bytes) * took) / bytes < 1000) return;
            const second = of / seconds,
                left = !current
                    ? 0
                    : current.dry !== undefined
                      ? 0
                      : current.end - context!.currentTime;
            if (
                bytes <
                (decoded
                    ? Math.min(
                          decoded * 2,
                          left < 1.5
                              ? decoded + second
                              : left < 3
                                ? decoded + MORE * second
                                : Infinity,
                      )
                    : (state.position + FIRST_PART) * second)
            )
                return;
            busy = true;
            decoded = bytes;
            void new Blob(pieces)
                .arrayBuffer()
                .then((data) => context!.decodeAudioData(data))
                .then((buffer) => {
                    if (signal.aborted || (!current && q.paused)) return;
                    // All of it was quicker.
                    if (current && current.until === undefined) return;
                    sound(opened, buffer, soundUntil(buffer));
                })
                // A file that can't be read from its beginning alone sounds once it is all there.
                .catch(() => {})
                .finally(() => (busy = false));
        };
        return (pieces: BlobPart[], bytes: number, of: number) => {
            // Also when no more comes: a line that broke leaves sound that wasn't needed before.
            topUp = () => grow(pieces, bytes, of);
            topUp();
        };
    }
    function following() {
        return musicOutputRepeats(q)
            ? q.current
            : (musicWindow(q, 2)[1] ?? null);
    }
    async function prepareNext() {
        cancelNext();
        const previous = current,
            entry = following();
        if (!previous || previous.until !== undefined) return;
        if (!entry || !enabled()) return;
        const item = state.items[q.order.indexOf(entry)];
        if (!item || !eligible(item)) return;
        if (
            previous.entry === entry &&
            !previous.base &&
            previous.node.buffer &&
            previous.quality === state.quality
        ) {
            next = schedule(
                entry,
                previous,
                previous.node.buffer,
                previous.end,
            );
            return;
        }
        const controller = (preload = new AbortController());
        const { signal } = controller;
        try {
            const opened = await openSong(client, item, audio, state.quality);
            if (signal.aborted || opened.decision.method !== "DirectPlay")
                return;
            const file = await readSong(
                account!,
                opened.decision.url,
                signal,
                undefined,
                MOST_BYTES,
            );
            if (!file || signal.aborted) return;
            const buffer = await context!.decodeAudioData(
                await file.arrayBuffer(),
            );
            if (
                signal.aborted ||
                previous.entry !== current?.entry ||
                current.end <= context!.currentTime
            )
                return;
            next = schedule(entry, opened, buffer, current.end);
        } catch (err) {
            // A failed lookahead can still use normal negotiation at the boundary.
            if (!signal.aborted) failure(err);
        }
    }
    /** The browser jumps by itself at once; what is left is played exactly when all of the file is here. */
    function readForJump(song: NonNullable<typeof long>) {
        if (song.file || !opening || !isFlac(song.opened)) return;
        const { signal } = opening;
        // What sounds now comes first.
        const heard = new Promise((done) => {
            audio.addEventListener("canplaythrough", done, { once: true });
            setTimeout(done, 10_000);
        });
        song.file = heard
            .then(() =>
                signal.aborted
                    ? undefined
                    : readSong(
                          account!,
                          song.url,
                          signal,
                          undefined,
                          MOST_READ,
                          () => long === song && !q.paused,
                      ),
            )
            .then((file) => {
                if (long !== song || !file) return;
                song.file = file;
                if (!song.jumped && !current)
                    void playRest(
                        q.paused ? state.position : audio.currentTime,
                        !q.paused,
                    );
            })
            .catch(() => {});
    }
    /**
     * What is left of a long FLAC from a jump on, on the same exact clock as a short song: the browser's own jump in
     * such a file is a guess, and the song would end early or late. It plays on from its file until this is ready.
     */
    async function playRest(position: number, playing = false) {
        const song = long,
            jump = ++jumps;
        cutting = false;
        if (song) {
            song.jumped = state.duration - position > LONGEST_DECODED;
            readForJump(song);
        }
        if (
            !song ||
            !context ||
            !destination ||
            !q.current ||
            !state.duration ||
            state.duration - position > LONGEST_DECODED
        )
            return;
        const stale = () => jump !== jumps || long !== song;
        const file = song.file;
        if (!(file instanceof Blob)) return;
        const asked = performance.now();
        cutting = true;
        try {
            const cut = await flacFrom(file, position);
            if (!cut || cut.file.size > MOST_BYTES || stale()) return;
            const buffer = await context.decodeAudioData(
                await cut.file.arrayBuffer(),
            );
            if (stale() || !q.current) return;
            // What sounded meanwhile isn't heard twice; a jump begins where the finger let go.
            const at =
                playing && !q.paused
                    ? position + (performance.now() - asked) / 1000
                    : position;
            if (at >= cut.from + buffer.duration) return;
            // A paused song waits where it is.
            if (q.paused) void context.suspend();
            current = schedule(
                q.current,
                song.opened,
                buffer,
                context.currentTime,
                at,
                cut.from,
            );
            audio.srcObject = destination.stream;
            if (!q.paused) run();
            void prepareNext();
        } catch {
            // It plays on from its file.
        } finally {
            if (!stale()) {
                cutting = false;
                if (!current && audio.error) failed(audio.error);
                else if (!current && audio.ended) change("end");
            }
        }
    }
    async function open(convert = false) {
        const item = state.track;
        if (!item || !enabled() || q.paused || !q.current) return;
        const { signal } = (opening = new AbortController());
        session = reduceMusicSession(session, { op: "viewer-play" });
        try {
            const opened = await openSong(
                client,
                item,
                audio,
                state.quality,
                convert,
            );
            if (signal.aborted) return;
            decision = opened.decision;
            update({ output: opened.output });
            report("load");
            audio.onplaying = () => {
                if (signal.aborted || q.paused) return;
                update({ playing: true, error: "" });
                report("playing");
            };
            audio.onpause = () => {
                if (audio.paused && !audio.ended && state.playing) pause();
            };
            audio.onerror = () => {
                // A server that is gone looks like a file nobody can play once it is asked again.
                if (
                    !signal.aborted &&
                    !cutting &&
                    long &&
                    streams(long) &&
                    (audio.error?.code === MediaError.MEDIA_ERR_NETWORK ||
                        lost.tries)
                )
                    return askAgain();
                if (signal.aborted || cutting) return;
                const { error } = audio;
                // Safari may give up on a long file it was made to jump in; what is left of it is on its way.
                refused(error);
            };
            audio.onended = () => {
                if (!signal.aborted && !current && !cutting && audio.ended)
                    change("end");
            };
            audio.onloadedmetadata = () => {
                if (outOfReach(state.position)) return wholeInstead();
                if (!current && Number.isFinite(audio.duration)) {
                    update({ duration: audio.duration });
                    if (state.position) audio.currentTime = state.position;
                }
                unplaced = false;
            };
            if (
                decision.method === "DirectPlay" &&
                // Too much of it to be held decoded: the browser takes what it needs from the server, as with a film.
                (!eligible(item) || (decision.source.Size ?? 0) > MOST_BYTES) &&
                // A secure page may read from a server at home, and not play from it.
                !(
                    location.protocol === "https:" &&
                    localAddressSpace(decision.url)
                ) &&
                !readWhole.has(decision.itemId)
            ) {
                await mayGo(account!);
                if (signal.aborted) return;
                long = { url: decision.url, opened };
                unplaced = true;
                audio.src = decision.url;
                if (state.position) void playRest(state.position);
            } else if (decision.method === "DirectPlay") {
                const blob = (await readSong(
                    account!,
                    decision.url,
                    signal,
                    early(item, opened, signal),
                    Infinity,
                    () =>
                        !q.paused &&
                        current?.until !== undefined &&
                        current.dry === undefined,
                ))!;
                if (signal.aborted) return;
                topUp = undefined;
                if (eligible(item) && blob.size <= MOST_BYTES) {
                    const buffer = await context!
                        .decodeAudioData(await blob.arrayBuffer())
                        .catch(() => null);
                    if (signal.aborted) return;
                    if (buffer && (current || !q.paused)) {
                        update({ duration: buffer.duration });
                        sound(opened, buffer);
                        void prepareNext();
                        return;
                    }
                    // Not shown: internal error replaced by failed().
                    if (current) throw new Error("Unreadable song.");
                }
                if (!current) {
                    const url = URL.createObjectURL(blob);
                    disposeStream = () => URL.revokeObjectURL(url);
                    long = { file: blob, url, opened };
                    audio.src = url;
                    if (state.position) void playRest(state.position);
                }
            } else {
                const { default: Hls, FetchLoader } = await import("hls.js");
                if (signal.aborted) return;
                if (!Hls.isSupported())
                    // Not shown: internal error replaced by failed().
                    throw new Error("Audio conversion unavailable.");
                const hls = new Hls({
                    loader: FetchLoader,
                    startPosition: state.position,
                    fetchSetup: (request, init) =>
                        guardedMediaRequest(account!, request.url, init),
                });
                disposeStream = () => hls.destroy();
                hls.on(Hls.Events.ERROR, (_event, data) => {
                    if (!signal.aborted && data.fatal)
                        failed(
                            data.response?.code === 401
                                ? new ClientError(
                                      "EXPIRED",
                                      tr("Sign in again."),
                                  )
                                : data.error,
                        );
                });
                hls.loadSource(decision.url);
                hls.attachMedia(audio);
            }
            run();
        } catch (err) {
            if (!signal.aborted) failed(err);
        }
    }
    function change(
        op: string,
        parameters: Record<string, unknown> = {},
        additions: MusicItem[] = [],
    ) {
        if (!enabled()) return;
        clock();
        const { queue, outcome } = edit(op, parameters);
        if (outcome === "unchanged") return;
        const transition = q.completion !== queue.completion;
        if (!store(queue) && op !== "clear-all") {
            if (transition) {
                release(op === "end");
                q.paused = true;
                update({ playing: false });
            }
            return;
        }
        if (additions.length) {
            const entries = parameters.entries as MusicQueueEntry[];
            entries.forEach((entry, i) => titles.set(entry.id, additions[i]));
        }
        update({ error: "" });
        if (
            op === "end" &&
            next &&
            next.entry === queue.current &&
            !queue.paused
        ) {
            report("ended");
            current = next;
            next = undefined;
            long = undefined;
            decision = current.decision;
            publish(queue, true);
            update({
                duration: current.end - current.start,
                playing: true,
                output: current.output,
            });
            report("load");
            report("playing");
            void prepareNext();
            return;
        }
        if (transition) release(op === "end", op === "error");
        publish(queue, transition);
        if (transition && !queue.paused) {
            gesture();
            void open();
        } else if (current && next?.entry !== following()) void prepareNext();
    }
    function add(
        items: MusicItem[],
        op: string,
        index = 0,
        shuffle = false,
        replace = false,
    ) {
        if (!enabled() || !items.length) return;
        if (
            op === "play-now" &&
            (!items[index] || !trackIsAvailable(items[index]))
        ) {
            update({ error: tr("This song is unavailable.") });
            return;
        }
        const tracks = items.filter(trackIsAvailable);
        if (!tracks.length) {
            update({ error: tr("No playable songs.") });
            return;
        }
        const chosen = items.slice(0, index).filter(trackIsAvailable).length;
        const ids = tracks.map((t) => t.Id);
        if (op === "play-now") {
            const action = musicPlayDecision({
                context: JSON.stringify(ids),
                queueEntries: q.entries.length,
                queueContext: JSON.stringify(q.entries.map((e) => e.media)),
                byHandWaiting: musicByHandWaiting(q),
            });
            if (
                action === "jump" &&
                !shuffle &&
                q.order.includes(q.entries[chosen]?.id)
            )
                return change("jump", { entry: q.entries[chosen].id });
            if (action === "confirm-replace" && !replace) {
                update({
                    replacing: () => add(items, op, index, shuffle, true),
                });
                return;
            }
            update({ replacing: undefined });
        }
        if (
            ids.length + (op === "play-now" ? 0 : q.entries.length) >
            MUSIC_QUEUE_LIMIT
        ) {
            update({
                error: trn(
                    MUSIC_QUEUE_LIMIT,
                    "The queue can hold up to {n} song.",
                    "The queue can hold up to {n} songs.",
                    { n: counted(MUSIC_QUEUE_LIMIT) },
                ),
            });
            return;
        }
        const entries = musicEntries(ids, sequence);
        sequence += entries.length;
        change(
            op,
            {
                entries,
                ...(op === "play-now"
                    ? shuffle
                        ? {
                              permutation: musicPermutation(
                                  entries.map((e) => e.id),
                                  Date.now(),
                              ),
                          }
                        : { entry: entries[chosen].id }
                    : {}),
            },
            tracks,
        );
    }
    function seek(seconds: number) {
        if (
            !enabled() ||
            !state.track ||
            !state.duration ||
            !Number.isFinite(seconds)
        )
            return;
        const position = Math.min(state.duration, Math.max(0, seconds));
        q.positionTicks = String(ticks(position));
        update({ position });
        if (current && position < current.base && long) {
            current.node.onended = null;
            current.node.stop();
            current = undefined;
            cancelNext();
            audio.srcObject = null;
            reopen(() => {
                if (!q.paused) run();
                void playRest(state.position);
            });
        } else if (current && current.until !== undefined) {
            const { until, decision, output, quality, node } = current,
                there = position < until - 1;
            node.onended = null;
            node.stop();
            current = schedule(
                current.entry,
                { decision, output, quality },
                node.buffer!,
                context!.currentTime,
                there ? position : until,
                0,
                until,
            );
            // Not come in yet: it goes on there once it has.
            if (!there) current.dry = position;
        } else if (current) {
            current.node.onended = null;
            current.node.stop();
            const buffered = next;
            current = schedule(
                current.entry,
                current,
                current.node.buffer!,
                context!.currentTime,
                position,
                current.base,
            );
            if (buffered) {
                cancelNext();
                next = schedule(
                    buffered.entry,
                    buffered,
                    buffered.node.buffer!,
                    current.end,
                );
            }
        } else if (outOfReach(position)) {
            store(q);
            return wholeInstead();
        } else if (audio.readyState) {
            audio.currentTime = position;
            void playRest(position);
        }
        report("progress");
        store(q);
    }
    async function restore(signal: AbortSignal) {
        if (!account) return;
        try {
            const raw = localStorage.getItem(queueKey(account));
            if (!raw) return;
            const parsed = JSON.parse(raw);
            const saved: Queue = reduceQueue(parsed, {
                op: "pause",
                generation: parsed.generation,
                revision: parsed.revision,
            }).queue;
            if (
                saved.server !== identity.server ||
                saved.viewer !== identity.viewer ||
                saved.entries.length > MUSIC_QUEUE_LIMIT ||
                saved.entries.some(
                    (entry) => !/^m[0-9]{1,14}$/.test(entry.id),
                ) ||
                (saved.current !== null && !saved.order.includes(saved.current))
            )
                // Not shown: internal error replaced by restore().
                throw new Error("Invalid queue.");
            const initial = q;
            const records = new Map<string, MusicItem>();
            for (const batch of musicIdBatches([
                ...new Set(saved.entries.map((e) => e.media)),
            ])) {
                const { path, parameters } = musicItemsByIdsRequest(batch);
                const result = await client.catalog<{ Items: MusicItem[] }>(
                    path + "?" + new URLSearchParams(parameters),
                );
                if (signal.aborted || initial !== q) return;
                for (const item of result.Items)
                    if (item.Type === "Audio" && trackIsAvailable(item))
                        records.set(item.Id, item);
            }
            if (
                saved.entries.some((e) => !records.has(e.media)) ||
                saved.order.some(
                    (id) => !saved.entries.some((e) => e.id === id),
                )
            ) {
                update({
                    error: tr(
                        "Some songs are unavailable. The saved queue could not be restored.",
                    ),
                });
                return;
            }
            saved.entries.forEach((e) => {
                titles.set(e.id, records.get(e.media)!);
                sequence = Math.max(sequence, Number(e.id.slice(1)) + 1);
            });
            publish(saved, true);
        } catch (err) {
            if (!signal.aborted && !failure(err))
                update({
                    error: tr("The saved queue could not be restored."),
                });
        }
    }
    const actions = {
        play: (items: MusicItem[], index = 0, shuffle = false) =>
            add(items, "play-now", index, shuffle),
        enqueue: (items: MusicItem[], next = false) =>
            add(items, next ? "play-next" : "append"),
        keepQueue: () => update({ replacing: undefined }),
        toggle: () => (q.paused ? resume() : pause()),
        step: (direction: number) =>
            change(direction < 0 ? "previous" : "next"),
        seek,
        /** Takes out what is still to come; what it gives back puts it all where it was. */
        clearUpcoming: () => {
            const before = q,
                coming = musicUpcoming(q),
                // The queue forgets the songs it no longer holds.
                known = new Map(titles);
            change("clear-upcoming");
            const gone = before.entries.filter(
                    (e) => !q.entries.some((kept) => kept.id === e.id),
                ),
                cleared = coming.filter((id) => gone.some((e) => e.id === id));
            if (!cleared.length) return;
            return {
                count: cleared.length,
                undo: () => {
                    for (const { id } of gone) titles.set(id, known.get(id)!);
                    const chosen = (e: MusicQueueEntry) =>
                        !before.automatic.includes(e.id);
                    change("put-back-upcoming", {
                        entries: gone.filter(chosen),
                        automatic: gone.filter((e) => !chosen(e)),
                        entry: before.current,
                        permutation: before.order,
                        list: before.entries.map((e) => e.id),
                    });
                },
            };
        },
        jump: (index: number) => {
            if (q.order[index]) change("jump", { entry: q.order[index] });
        },
        move: (from: number, to: number) => {
            if (q.order[from] && q.order[to])
                change("move", { entry: q.order[from], index: to });
        },
        /** Takes a song out; what it gives back puts the song where it was. */
        remove: (index: number) => {
            const id = q.order[index],
                at = q.entries.findIndex((e) => e.id === id),
                song = titles.get(id);
            if (!id || at < 0 || !song) return;
            const entry = q.entries[at],
                back = {
                    entry: q.entries[at - 1]?.id ?? null,
                    follows: q.order[index - 1] ?? null,
                    index,
                    ...(q.automatic.includes(id)
                        ? { entries: [], automatic: [entry] }
                        : { entries: [entry] }),
                };
            change("remove", { entry: id });
            if (q.order.includes(id)) return;
            return () => {
                titles.set(id, song);
                change("put-back", back);
            };
        },
        toggleShuffle: () =>
            q.shuffled
                ? change("unshuffle")
                : change("shuffle", {
                      permutation: musicPermutation(
                          musicUpcoming(q).filter(
                              (id) => !q.visited.includes(id),
                          ),
                          Date.now(),
                      ),
                  }),
        setVolume: (level: number) => {
            audio.volume = Math.min(1, Math.max(0, level));
            update({ volume: audio.volume });
        },
        cycleRepeat: () => {
            if (!enabled()) return;
            const repeat =
                q.repeat === "off" ? "all" : q.repeat === "all" ? "one" : "off";
            const changed = { ...q, repeat };
            if (store(changed)) {
                q = changed;
                update({ repeat });
                void prepareNext();
            }
        },
        setQuality: (value: string) => {
            if (!active) return;
            const quality = validQuality(value);
            try {
                localStorage.setItem(qualityKey, quality);
            } catch {
                update({
                    error: tr("Could not save Music quality on this device."),
                });
                return;
            }
            update({ quality });
            void prepareNext();
        },
    };
    function mediaControls(track: MusicItem) {
        const abort = new AbortController();
        const media = navigator.mediaSession;
        const handlers: Partial<
            Record<MediaSessionAction, MediaSessionActionHandler>
        > = {
            play: resume,
            pause,
            stop,
            nexttrack: () => actions.step(1),
            previoustrack: () => actions.step(-1),
            seekto: (e) => seek(e.seekTime ?? state.position),
            seekforward: (e) => seek(state.position + (e.seekOffset ?? 10)),
            seekbackward: (e) => seek(state.position - (e.seekOffset ?? 10)),
        };
        const keys: Record<string, () => void> = {
            MediaPlayPause: actions.toggle,
            MediaPlay: resume,
            MediaPause: pause,
            MediaStop: stop,
            MediaTrackNext: () => actions.step(1),
            MediaTrackPrevious: () => actions.step(-1),
        };
        function keyDown(e: KeyboardEvent) {
            if (!Object.hasOwn(keys, e.key) || e.defaultPrevented || e.repeat)
                return;
            e.preventDefault();
            session = reduceMusicSession(session, {
                op: "key",
                key: e.key + ":" + e.timeStamp,
            });
            if (session.effect === "accept") keys[e.key]();
        }
        window.addEventListener("keydown", keyDown);
        let cover: string | undefined;
        function metadata() {
            if (media && typeof MediaMetadata !== "undefined")
                media.metadata = new MediaMetadata({
                    title: track.Name,
                    artist: trackArtistLine(track) ?? "",
                    album: track.Album ?? "",
                    artwork: cover ? [{ src: cover }] : [],
                });
        }
        if (media) {
            metadata();
            const id = track.AlbumId || track.Id;
            void fetchPicture(
                account!,
                "Items/" + encode(id) + "/Images/Primary?maxWidth=512",
                { signal: abort.signal },
            )
                .then((blob) => {
                    if (abort.signal.aborted || !blob.type.startsWith("image/"))
                        return;
                    cover = URL.createObjectURL(blob);
                    metadata();
                })
                .catch(() => {});
            for (const action of Object.keys(
                handlers,
            ) as MediaSessionAction[]) {
                try {
                    media.setActionHandler(action, handlers[action]!);
                } catch {
                    /* Unsupported action. */
                }
            }
        }
        return () => {
            abort.abort();
            window.removeEventListener("keydown", keyDown);
            if (media) {
                for (const action of Object.keys(
                    handlers,
                ) as MediaSessionAction[]) {
                    try {
                        media.setActionHandler(action, null);
                    } catch {
                        /* Unsupported action. */
                    }
                }
                media.metadata = null;
                media.playbackState = "none";
                media.setPositionState?.();
            }
            if (cover) URL.revokeObjectURL(cover);
        };
    }
    return {
        actions,
        mediaControls,
        snapshot: () => state,
        subscribe: (f: () => void) => {
            listeners.add(f);
            return () => {
                listeners.delete(f);
            };
        },
        setVideo: (open: boolean) => {
            video = open;
            if (open && opening) stop();
        },
        connect: () => {
            active = true;
            const controller = new AbortController();
            try {
                update({
                    quality: validQuality(localStorage.getItem(qualityKey)),
                });
            } catch {
                /* Device default. */
            }
            void restore(controller.signal);
            const timer = setInterval(clock, 250);
            window.addEventListener("pagehide", stop);
            return () => {
                // A PIN comes before the page: the place and what is up next stay. A sign-out has removed them already.
                try {
                    if (account && localStorage.getItem(queueKey(account)))
                        stop();
                } catch {
                    /* No storage: nothing to keep. */
                }
                active = false;
                controller.abort();
                clearInterval(timer);
                window.removeEventListener("pagehide", stop);
                release();
                void context?.close();
            };
        },
    };
}

export function useMusicEngine(
    client: Jellyfin,
    videoOpen: boolean,
    onError?: (error: unknown) => void,
) {
    const callback = useRef(onError);
    callback.current = onError;
    const engine = useMemo(
        () => createEngine(client, (err) => callback.current?.(err)),
        [client],
    );
    const state = useSyncExternalStore(engine.subscribe, engine.snapshot);
    useLayoutEffect(engine.connect, [engine]);
    useLayoutEffect(() => engine.setVideo(videoOpen), [engine, videoOpen]);
    useLayoutEffect(() => {
        if (!videoOpen && state.track && state.controls)
            return engine.mediaControls(state.track);
    }, [engine, videoOpen, state.track, state.controls]);
    useLayoutEffect(() => {
        const media = navigator.mediaSession;
        if (videoOpen || !state.track || !media || !state.controls) return;
        media.playbackState = state.playing ? "playing" : "paused";
        if (state.duration > 0) {
            try {
                media.setPositionState?.({
                    duration: state.duration,
                    playbackRate: 1,
                    position: Math.min(state.position, state.duration),
                });
            } catch {
                /* No position support. */
            }
        }
    }, [state, videoOpen]);
    return useMemo(() => ({ ...state, ...engine.actions }), [state, engine]);
}
export type MusicEngine = ReturnType<typeof useMusicEngine>;
