import { chosenOpening, savePlayChoice } from "./play-choice";
import {
    playChoiceOf,
    playsTheSame,
    type PlayChoice,
} from "../core/src/play-choice";
import type { DialogueMode } from "../core/src/dialogue-boost";
import {
    SyncPlaybackApplication,
    SyncPlaybackOutput,
    createSyncNativeTransportPlayer,
} from "../core/src/sync-host";
import { Devices } from "./devices";
import {
    bindRemotePlayer,
    remoteEnded,
    type RemoteCommand,
} from "./remote-engine";
import { useTogether } from "./together";
import { Trailers, type TrailersHandle } from "./trailers";
import { trailersBefore, trailersMayPlay } from "../core/src/trailers-before";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    pictureInPictureHere,
    togglePictureInPicture,
} from "./picture-in-picture";
import {
    automaticNext,
    countdownFraction,
    SleepTimer,
    type KeptSleep,
    sleepLabel,
    sleepOptions,
    stillWatchingDue,
} from "../core/src/continuation";
import { useDialogue } from "./dialogue-controls";
import {
    heldSeekStep,
    allowRepeat,
    playerBack,
    BackPressGate,
    restoreLastControl,
} from "../core/src/player-input";
import {
    automaticQuality,
    chooseQuality,
    streamBitrate,
    qualityChoices,
    qualityContext,
    qualityLabel,
    type QualityNetwork,
} from "../core/src/player-quality";
import * as tuning from "../core/src/playback-tuning";
import { FindSubtitles } from "./find-subtitles";
import {
    loadTrackHistory,
    chooseForViewer,
    type ViewerConfiguration,
} from "../core/src/track-carry";
import { audioTrackIndex } from "../core/src/audio-track-selection";
import {
    nextCardOverview,
    nextCard,
    nextCompletes,
    nextTrigger,
} from "../core/src/parity";
import {
    episodeMarker,
    episodeTitle,
    playerStrip,
    timeLeft,
} from "../core/src/detail-family";
import type { PlayQueue } from "./catalog";
import { reportFailureText } from "./catalog-base";
import {
    PlaceKeeper,
    resumeTicks,
    sendKeptPlaces,
    settleStop,
    unsavedTicks,
} from "./last-stop";
import {
    listCutShort,
    oneMore,
    saidCutShort,
    usePlayingList,
} from "./playing-list";
import { PlayerStrip } from "./player-strip";
import { Icon } from "./icons";
import { lookForServer, THIS_DEVICE } from "./server-look";
import {
    lookWaitMs,
    playbackReachText,
    type ServerReach,
} from "../core/src/server-reach";
import { Lengths, clockTime, endsAtLabel, titleArt } from "./title-parts";
import { TitleName } from "./title-logo";
import { runtimeLabel } from "../core/src/catalog-presentation";
import {
    frameDisplayAspect,
    pictureOrientation,
} from "../core/src/picture-band";
import {
    brokeOff,
    endedEarly,
    PlayedClock,
    StartTries,
    reconnectWaitMs,
    stopFailed,
    stopReports,
    STREAM_BREAKS,
    unanswered,
} from "../core/src/playback-start";
import {
    BandwidthQualityGuard,
    ConvertedStreamRate,
    LineRate,
} from "./stream-quality";
import { StartWait, waitMessages } from "./start-wait";
import {
    controlsTimeout,
    conversionChoices,
    playbackSpeeds,
    type ConversionChoices,
    type PlayerChoices,
} from "../core/src/viewer-settings";
import { decoderArrived, nextCardDue, PlaybackEnd } from "./player-end";
import { PlayerOrientationLock } from "./player-orientation";
import { Fragment, useEffect, useLayoutEffect, useRef, useState } from "react";
import { atNaturalEnd, nativeHlsHere, trimSubFrameTail } from "./hls-end";
import {
    FullscreenButton,
    ShortcutList,
    shortcutOf,
    useFullscreen,
    VolumeControl,
} from "./player-parts";
import { mobileDataHere, onMobileData } from "./network";
import { PlayerLock, touchHere, useHold } from "./player-touch";
import { usePictureZoom } from "./picture-zoom";
import type Hls from "hls.js";
import type { HlsConfig } from "hls.js";
import {
    Jellyfin,
    AnotherServer,
    ClientError,
    errorCopy,
    guardedMediaRequest,
    fetchMedia,
    fetchPicture,
    localAddressSpace,
    encode,
    clockLabel,
    decimal,
    sentences,
    ticks,
    tr,
    trIn,
    trn,
    type Item,
    type Decision,
    type Stream,
    canDecodeVideo,
    elementProbe,
    Words,
} from "@pictureshow/core";
import {
    BROWSER_DEVICE,
    BROWSER_NOTICE_ACTIONS,
    chromiumDecodeSteps,
    browserFamily,
    conversionKind,
    conversionNotice,
    conversionRemedies,
    playableOtherAudioTracks,
    osFamily,
    conversionSummary,
    cueNearTop,
    formatBitrate,
    explainedMethod,
    isBurnedIn,
    speedSupported,
    subtitleDelivery,
    transcodeReason,
    transcodeReasons,
} from "@pictureshow/core/playback-information";
import {
    lastInput as currentInput,
    mouseMoved,
    useLastInput,
} from "./last-input";
import {
    visibilityPlay,
    WEB_FOREGROUND_REQUIRED,
} from "@pictureshow/core/rc28";
import "./player.css";
import { readCompletionDetail, invalidateCatalogAccount } from "./detail-reads";
import {
    beginCompletion,
    completionMayApply,
    finishCompletion,
} from "./completion-intents";
import {
    playbackReportFields,
    externalSubtitleRetryDelay,
} from "@pictureshow/core/rc26";
import { emptyTrackMessage } from "./player-track-labels";
export { playerTrackLabels } from "./player-track-labels";
import {
    subtitleDelayLabel,
    validSubtitleText,
    stepDelay,
    canStepDelay,
    timingSection,
    timingHelpText,
    burnedTimingText,
} from "./player-subtitles";
import type { TrackMenus } from "./player-track-menus";

/** Dispose this player's MSE ownership without mutating live SourceBuffers. */
export function disposeHlsDecoder(
    hls: Pick<Hls, "stopLoad" | "transferMedia" | "destroy">,
    media: HTMLMediaElement,
    resetMedia = true,
) {
    const sourceChildren = Array.from(media.querySelectorAll("source"));
    const objectUrls = new Set(
        [media.getAttribute("src"), ...sourceChildren.map((s) => s.src)].filter(
            (url): url is string => !!url?.startsWith("blob:"),
        ),
    );
    hls.stopLoad();
    // Transfer detaches Hls listeners/append queues without abort/remove/EOS.
    // At unmount, DOM removal releases the complete native MSE graph without
    // resetting a never-played final frame inside React's removal transaction.
    hls.transferMedia();
    try {
        if (resetMedia) {
            // A replacement reuses this element, so release its old resource
            // before the next decoder attaches. Unmount needs no native reset.
            media.removeAttribute("src");
            for (const source of sourceChildren) source.remove();
            media.load();
        }
    } finally {
        try {
            hls.destroy();
        } finally {
            for (const url of objectUrls) URL.revokeObjectURL(url);
        }
    }
}

type Continuation = {
    timer: SleepTimer;
    episodes: number;
    lastInput: number;
    /** TOUCH-16 holds for the episodes that follow by themselves. */
    locked?: boolean;
    /** The stop of the title before this one, while it is on its way. */
    stopped?: Promise<unknown>;
};
const handoffs = new WeakMap<Jellyfin, { id: string; chain: Continuation }>();
type SegmentType = "Intro" | "Recap" | "Preview" | "Commercial" | "Outro";
import {
    CaptionEditor,
    captionCSS,
    type CaptionPreferences,
} from "./caption-style";
import {
    normalizeSubtitleStyle,
    type SubtitleStyle,
} from "../core/src/playback-settings";
export type PlayerPreferences = Partial<PlayerChoices & ConversionChoices> & {
    trailersBefore?: boolean;
    dialogueBoost?: DialogueMode;
    subtitleStyle?: SubtitleStyle;
    bitrateMbps?: number | null;
    subtitleSize?: "System" | "Small" | "Normal" | "Large" | "ExtraLarge";
    subtitleBackground?: "System" | "None" | "Shadow" | "Box";
    segments?: Partial<
        Record<SegmentType, "Ask" | "Auto" | "Automatic" | "Off">
    >;
    screenReader?: boolean;
    keepControls?: boolean;
    countdownSeconds?: number;
    rewindSeconds?: number;
    subtitleBurnIn?: tuning.SubtitleBurnIn;
    postCredits?: "KeepScenes" | "NextEpisode";
    remoteBitrateMbps?: number | null;
    meteredBitrateMbps?: number | null;
    autoAdjustQuality?: boolean;
    stillWatchingEpisodes?: number;
    /** SET-11; missing means On. Read once when the player opens. */
    conversionNotice?: boolean;
};
const SPEEDS = playbackSpeeds;
/** How long the picture stands still before the server is asked whether it is there, how long that may take, and when again. */
const STALL_ASK_MS = 2_000,
    ANSWER_MS = 5_000,
    STALL_AGAIN_MS = 10_000,
    /** A file of which nothing came for this long, from a server that answers, hangs on a dead connection. */
    SILENT_STREAM_MS = 20_000,
    /** Browsers say `progress` about three times a second while data comes; after this long without, a request is waiting. */
    UNANSWERED_MS = 2_000,
    /** A short wait mid-film passes without a flash of the ring. */
    WAIT_RING_MS = 500;
/** PLAY-66: a wait this long is usual; one this long is the server's. */
const USUAL_WAIT_MS = 3_000,
    LONG_WAIT_MS = 10_000;
type WaitNotice = "preparing" | "compatible" | "stillWaiting" | "serverSilent";
type NamedNotice =
    | WaitNotice
    | "pressPlay"
    | "controlsHidden"
    | "controlsHiddenTouch"
    | "subtitlesMissing";
type Notice = NamedNotice | { text: string } | "";
/** What a wait says stands with its ring in the middle of the picture; every other notice at the side. */
const isWait = (value: Notice): value is WaitNotice =>
    value === "preparing" ||
    value === "compatible" ||
    value === "stillWaiting" ||
    value === "serverSilent";
const isSlowWait = (value: Notice): value is "stillWaiting" | "serverSilent" =>
    value === "stillWaiting" || value === "serverSilent";
function noticeText(value: Notice): string {
    if (!value) return "";
    if (typeof value !== "string") return value.text;
    switch (value) {
        case "preparing":
            return tr("Preparing playback…");
        case "compatible":
            return tr("Trying compatible playback…");
        case "stillWaiting":
            return waitMessages.stillWaiting;
        case "serverSilent":
            return waitMessages.serverSilent;
        case "pressPlay":
            return tr("Press Play to start playback.");
        case "controlsHidden":
            return tr("Controls hidden. Press Enter to show them.");
        case "controlsHiddenTouch":
            return tr("Controls hidden. Tap to show them.");
        case "subtitlesMissing":
            return tr(
                "These subtitles didn't arrive from the server. You can choose others.",
            );
    }
}
/** PLAY-66: the request got no answer, or a proxy's word that there was none. */
const noAnswer = (e: unknown) =>
    e instanceof ClientError &&
    unanswered(e.kind === "NETWORK", e.status ?? null);
const rateLabel = (rate: number) => tr("{speed}×", { speed: decimal(rate, 2) });
/** Friendly name for a codec string the decoder actually received. */
function codecName(codec: string | undefined) {
    if (!codec) return tr("Not reported");
    const id = codec.toLowerCase();
    const name = id.startsWith("avc")
        ? "H.264"
        : id.startsWith("hvc") || id.startsWith("hev")
          ? "HEVC"
          : id.startsWith("av01")
            ? "AV1"
            : id.startsWith("vp09") || id === "vp9"
              ? "VP9"
              : id.startsWith("mp4a.40.34") || id === "mp3"
                ? "MP3"
                : id.startsWith("mp4a")
                  ? "AAC"
                  : id === "ac-3"
                    ? "AC-3"
                    : id === "ec-3"
                      ? "E-AC-3"
                      : id === "opus"
                        ? "Opus"
                        : id === "flac" || id === "fLaC".toLowerCase()
                          ? "FLAC"
                          : undefined;
    return name ? `${name} (${codec})` : codec;
}
/** This browser and OS: Client Hints when the browser gives them, else the user agent. */
const viewerBrowser = () => {
    const hints = (
        navigator as Navigator & {
            userAgentData?: {
                brands?: Array<{ brand: string }>;
                platform?: string;
            };
        }
    ).userAgentData;
    return {
        browser: browserFamily(
            navigator.userAgent,
            hints?.brands?.map((b) => b.brand),
        ),
        os: osFamily(navigator.userAgent, hints?.platform),
    };
};
type Chapter = {
    StartPositionTicks?: number;
    Name?: string;
    ImageTag?: string;
};
type Segment = {
    Id?: string;
    Type: string;
    StartTicks: number;
    EndTicks: number;
};
type Trickplay = {
    Width: number;
    Height: number;
    TileWidth: number;
    TileHeight: number;
    ThumbnailCount: number;
    Interval: number;
};
type Extras = {
    Chapters?: Chapter[];
    Trickplay?: Record<string, Record<string, Trickplay>>;
};
type Request = {
    position: number;
    audio?: number;
    subtitle?: number;
    hls: boolean;
    revision: number;
    sourceId?: string;
};
type Viewing = {
    decision?: Decision;
    position: number;
    audio?: number;
    subtitle?: number;
    /** A stream of this viewing was ready once: from there the player knows whether it is paused. */
    opened: boolean;
    /** Its picture or sound has moved, and the server heard of it. Until then nothing is reported (PLAY-20). */
    started: boolean;
    stopped: boolean;
    queue: Promise<unknown>;
};
type Panel =
    | "Quality"
    // Not shown: panel identifier.
    | "Dialogue boost"
    // Not shown: panel identifier.
    | "Sleep timer"
    | "Tracks"
    | "Chapters"
    | "Seek"
    | "Speed"
    | "Info"
    | "Shortcuts"
    // Not shown: panel identifier.
    | "Subtitle appearance"
    | "More";
const panelTitle = (panel: Panel) => {
    switch (panel) {
        case "Quality":
            return trIn("video or sound", "Quality");
        // Not shown: panel identifier.
        case "Dialogue boost":
            return tr("Dialogue boost");
        // Not shown: panel identifier.
        case "Sleep timer":
            return tr("Sleep timer");
        case "Tracks":
            return tr("Audio & subtitles");
        case "Chapters":
            // For translators: the parts a film is divided into.
            return tr("Chapters");
        case "Seek":
            // For translators: the verb, to move to another place in the video. Heading and button name.
            return tr("Seek");
        case "Speed":
            // For translators: how fast the video plays.
            return tr("Speed");
        case "Info":
            return tr("Playback info");
        case "Shortcuts":
            return tr("Keyboard shortcuts");
        // Not shown: panel identifier.
        case "Subtitle appearance":
            return tr("Subtitle appearance");
        case "More":
            return tr("Options");
    }
};
/** The panels Options leads to: Back and their arrow return to it. */
const OPTIONS_PAGES = new Set<Panel>([
    "Quality",
    // Not shown: panel identifier.
    "Dialogue boost",
    // Not shown: panel identifier.
    "Sleep timer",
    "Chapters",
    "Speed",
    "Info",
    "Shortcuts",
]);
const plausibleDuration = (n: number) =>
    Number.isFinite(n) && n > 0 && n <= 86400;
/** The most of a film that is passed over where the server's conversion has no picture. */
const LATE_PICTURE_S = 12;
const arrivedAt = (el: HTMLVideoElement, target: number, askedAt: number) =>
    decoderArrived({
        position: el.currentTime,
        target,
        seeking: el.seeking,
        rate: el.playbackRate,
        since: (performance.now() - askedAt) / 1000,
    });
const frameReady = (el: HTMLVideoElement) =>
    !el.seeking && el.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA;
/** It can play on. Safari may never say more than that there is a picture, with all of the film here. */
function flows(el: HTMLVideoElement) {
    if (el.readyState !== HTMLMediaElement.HAVE_CURRENT_DATA)
        return el.readyState > HTMLMediaElement.HAVE_CURRENT_DATA;
    const need = Math.min(el.currentTime + 2, el.duration - 0.3);
    for (let i = 0; i < el.buffered.length; i++)
        if (
            el.buffered.start(i) <= el.currentTime + 0.05 &&
            el.buffered.end(i) >= need
        )
            return true;
    return false;
}
// A media endpoint is exclusive. Keep the decoder inside the final buffered
// frames while retaining the logical end for the transport and reports.
function decoderPositionBeforeEnd(
    el: HTMLVideoElement,
    end: number,
    canUseTail: boolean,
) {
    let target = Math.max(0, end - 0.1);
    if (canUseTail && el.buffered.length) {
        const last = el.buffered.length - 1;
        const tail = el.buffered.end(last);
        const beginning = el.buffered.start(last);
        if (target >= tail - 0.1 && end - tail <= 0.5)
            target = Math.max(
                beginning,
                tail - Math.min(0.1, (tail - beginning) / 2),
            );
    }
    return target;
}
function usableSegment(s: Segment) {
    const max = ["Intro", "Recap", "Preview"].includes(s.Type)
        ? 600
        : ["Outro", "Commercial"].includes(s.Type)
          ? 1800
          : 0;
    return (
        s.StartTicks >= 0 &&
        s.EndTicks > s.StartTicks &&
        s.EndTicks <= 86400e7 &&
        (s.EndTicks - s.StartTicks) / 1e7 <= max
    );
}
function MediaImage({
    client,
    path,
    ...props
}: {
    client: Jellyfin;
    path: string;
    className?: string;
    style?: React.CSSProperties;
}) {
    const [url, setUrl] = useState("");
    useEffect(() => {
        let live = true,
            object = "";
        setUrl("");
        void fetchPicture(client.account!, path)
            .then((blob) => {
                if (live) {
                    object = URL.createObjectURL(blob);
                    setUrl(object);
                }
            })
            .catch(() => {});
        return () => {
            live = false;
            if (object) URL.revokeObjectURL(object);
        };
    }, [path, client]);
    return url ? <img {...props} src={url} alt="" /> : null;
}
function convertedAfterText(reason: "late" | "failed") {
    return reason === "late"
        ? tr(
              "The original didn't start in time, so the server is converting it this time.",
          )
        : tr(
              "The original wouldn't play in this browser, so the server is converting it.",
          );
}
/** How long the end of a list says that the rest of it can't be read. */
const REST_MS = 8000;
export function Player({
    client,
    item,
    start,
    resume = false,
    startsPaused = false,
    sleep,
    onGone,
    onBack,
    onExpired,
    onNext,
    onLeaving,
    queue: began,
    preferences = {},
    onCaptions,
}: {
    client: Jellyfin;
    item: Item;
    start: number;
    /** PLAY-62: the viewer's own place, asked for on opening; `start` is what the page knew. */
    resume?: boolean;
    startsPaused?: boolean;
    /** The page itself is going away, with this on screen. */
    onGone?: (
        position: number,
        paused: boolean,
        unread: boolean,
        sleep?: KeptSleep,
    ) => void;
    /** The sleep timer that ran when the page was loaded again. */
    sleep?: KeptSleep;
    onBack: (reportError?: string) => void;
    onExpired: (e: unknown) => void;
    /** `pick` is the place in the list of a title chosen in the strip. */
    onNext?: (next: Item, pick?: { index?: number }) => void;
    /** What this title plays from (BROWSE-06); it replaces the episode lookup,
     * and ends with its last title, even on an episode with a next one. */
    queue?: PlayQueue;
    /** `outcome` is "finished" when the viewing ended at the end of the media
     * (no next episode): the returning detail page focuses its primary action
     * and announces "Finished". */
    onLeaving?: (
        barrier: Promise<void>,
        retryReport?: () => Promise<void>,
        outcome?: "finished",
        /** Where the stop report says this viewing stopped (display hint for
         * the returning page); absent when no report goes out. */
        stop?: { positionTicks: number; naturalEnd: boolean },
    ) => void;
    preferences?: PlayerPreferences;
    onCaptions?: (v: CaptionPreferences) => void;
}) {
    const [viewerConfig, setViewerConfig] = useState<ViewerConfiguration>();
    const viewerRead = useRef<
        Promise<ViewerConfiguration | undefined> | undefined
    >(undefined);
    useEffect(() => {
        let active = true;
        const read = client
            .request<{ Configuration?: ViewerConfiguration }>("Users/Me")
            .then((reply) => reply.Configuration)
            .catch(() => undefined);
        viewerRead.current = read;
        void read.then((config) => {
            if (active) setViewerConfig(config);
        });
        return () => {
            active = false;
        };
    }, [client]);
    const itemDuration = (item.RunTimeTicks ?? 0) / 1e7;
    // Settings' "Ask before playing the next episode" (key screenReader) alone
    // decides manual continuation; the player has no control of its own for it.
    const countdownSeconds = preferences.countdownSeconds ?? 10;
    const conversions = conversionChoices(preferences);
    const [stripOpen, setStripOpen] = useState(false),
        stripOpener = useRef<HTMLElement | null>(null);
    const [chain] = useState<Continuation>(() => {
        const prior = handoffs.get(client);
        if (prior?.id === item.Id) return prior.chain;
        const timer = new SleepTimer();
        if (sleep) timer.goOn(sleep, performance.now(), Date.now());
        return { timer, episodes: 1, lastInput: performance.now() };
    });
    useEffect(() => {
        handoffs.delete(client);
    }, [client, item.Id]);
    const [now, setNow] = useState(() => performance.now());
    const [watchingPrompt, setWatchingPrompt] = useState(false),
        askingRef = useRef(false);
    askingRef.current = watchingPrompt;
    const manualNext =
        !!preferences.screenReader ||
        !tuning.canAutoAdvance(true, {
            nextEpisodeCountdownSeconds: countdownSeconds,
            postCredits: preferences.postCredits,
        });
    const reader =
        manualNext || watchingPrompt || !chain.timer.allowsNext(item.Id);
    const stillDue = () =>
        stillWatchingDue(
            preferences.stillWatchingEpisodes ?? 3,
            chain.episodes,
            (performance.now() - chain.lastInput) / 60_000,
        );
    function userInput() {
        chain.episodes = 1;
        chain.lastInput = performance.now();
    }
    function lock(on: boolean) {
        chain.locked = on;
        setLocked(on);
    }
    function tickSleep(ended = false) {
        const time = performance.now();
        if (chain.timer.update(time, item.Id, ended)) {
            pauseIntent.current = true;
            pauseDecoder();
            setPaused(true);
            setControls(true);
            setPanel(undefined);
            lock(false);
            setNotice({ text: tr("Sleep timer ended. Playback paused.") });
        }
        setNow(time);
    }
    useEffect(() => {
        const interval = setInterval(() => tickSleep(), 1000);
        return () => clearInterval(interval);
    }, [chain, item.Id]);
    // A Play or Shuffle queue continues with its next title; an episode with
    // the series' following episode.
    const { queue, rest } = usePlayingList(began),
        queueNext = queue && (queue.ids[queue.index + 1] ?? null);
    const hasNext =
            queueNext !== undefined
                ? !!queueNext
                : item.Type === "Episode" && !!item.SeriesId,
        // What comes next in a list can be anything; only an episode is called one.
        nextIsTitle =
            !!queue && queue.titles[queue.index + 1]?.Type !== "Episode",
        nextHeading = nextIsTitle ? tr("Next title") : tr("Next episode"),
        earlyNext = preferences.postCredits === "NextEpisode";
    async function findNext(id = queueNext): Promise<Item | null> {
        if (id) {
            const page = await client.catalog<{ Items: Item[] }>(
                `Items?ids=${encode(id)}&enableUserData=true&fields=Overview`,
            );
            return page.Items.find((v) => v.Id === id) ?? null;
        }
        const page = await client.catalog<{ Items: Item[] }>(
            `Shows/${encode(item.SeriesId!)}/Episodes?adjacentTo=${encode(item.Id)}&isMissing=false&enableUserData=true&fields=Overview`,
        );
        const index = page.Items.findIndex((v) => v.Id === item.Id),
            following = index < 0 ? undefined : page.Items[index + 1];
        return following &&
            following.Type === "Episode" &&
            following.Id !== item.Id
            ? following
            : null;
    }
    const openAt = (seconds: number) => {
        const from =
            tuning.resumePosition(seconds * 1000, preferences.rewindSeconds) /
            1000;
        return plausibleDuration(itemDuration)
            ? Math.min(from, itemDuration)
            : from;
    };
    const initialPosition = openAt(start);
    const video = useRef<HTMLVideoElement>(null),
        root = useRef<HTMLElement>(null),
        playButton = useRef<HTMLButtonElement>(null),
        retryButton = useRef<HTMLButtonElement>(null),
        positionButton = useRef<HTMLButtonElement>(null),
        panelElement = useRef<HTMLDialogElement>(null),
        optionsRow = useRef<Panel | undefined>(undefined);
    const goneRef = useRef(onGone);
    goneRef.current = onGone;
    const alive = useRef(true),
        leaving = useRef(false),
        replacing = useRef(true),
        /** The viewer's place is still to be asked for, and nobody has moved to another. */
        unplaced = useRef(resume),
        /** Keeps this viewing's place in the browser while the server hasn't got it. */
        [keeper] = useState(() => new PlaceKeeper(client, item)),
        placeRead = useRef(false),
        /** The failure on screen is for want of the server. */
        wantsServer = useRef(false),
        waitsFor = useRef<string | undefined>(undefined),
        lastStop = useRef<ReturnType<PlaceKeeper["left"]> | undefined>(
            undefined,
        ),
        // Background tabs may play. A real lifecycle stop is retained before any decoder exists.
        foreground = useRef(!document.hidden),
        stopGeneration = useRef(0),
        stopLatched = useRef(false),
        playAttempt = useRef(0),
        ownPauses = useRef(new WeakMap<HTMLMediaElement, number>()),
        // latchStop has already sent this stop's paused Progress; the decoder's
        // queued pause event must not report it again.
        latchPauseReported = useRef<HTMLMediaElement | undefined>(undefined),
        // When the decoder's periodic Progress last ran; a stop's own report resets it.
        periodicProgressAt = useRef(0),
        pauseIntent = useRef(startsPaused),
        completionDeferred = useRef(false),
        completionSaved = useRef(false),
        completionProjection = useRef<number | undefined>(undefined),
        completionHandedOff = useRef(false),
        ended = useRef(new PlaybackEnd()).current,
        pausedAtPhysicalEnd = useRef(false),
        completing = useRef(false),
        retries = useRef(0),
        lastActivity = useRef(Date.now()),
        panelOpener = useRef<HTMLElement | null>(null),
        panelInput = useRef(currentInput()),
        pendingSeek = useRef<number | undefined>(undefined),
        /** When the decoder was last sent somewhere (performance.now()). */
        seekAskedAt = useRef(0),
        /** Where the last jump sent the picture, until it is there. */
        sentTo = useRef<number | undefined>(undefined),
        trackOrigins = useRef({ audio: false, subtitle: false }),
        /** The choice saved for this title before it opened, and where a track was picked since that hasn't played yet. */
        ownChoice = useRef<PlayChoice | undefined>(undefined),
        choiceRead = useRef(false),
        pickedAt = useRef<number | undefined>(undefined),
        subtitleSelection = useRef(0),
        reportSequence = useRef(0),
        trackCommands = useRef<Promise<void>>(Promise.resolve()),
        trackReady = useRef(new Set<() => void>()),
        playbackFailed = useRef(false),
        /** PLAY-66: how often this viewing was asked for again since it last played, and how often its stream broke off. */
        reconnectTries = useRef(0),
        streamBreaks = useRef(0),
        reconnectTimer = useRef<ReturnType<typeof setTimeout> | undefined>(
            undefined,
        ),
        lostAt = useRef(0),
        pendingPanel = useRef<
            { value: Panel; source: string | null } | undefined
        >(undefined),
        panelSource = useRef<string | undefined>(undefined),
        menuGeneration = useRef(0),
        menuSource = useRef<string | undefined>(undefined),
        [menus, setMenus] = useState<TrackMenus>(),
        previewTimer = useRef<ReturnType<typeof setTimeout> | undefined>(
            undefined,
        ),
        cleanup = useRef<Promise<unknown>>(Promise.resolve());
    const viewing = useRef<Viewing>({
        position: initialPosition,
        opened: false,
        started: false,
        stopped: false,
        queue: Promise.resolve(),
    });
    const waitRetry = useRef<HTMLButtonElement>(null);
    const initial: Request = {
        position: initialPosition,
        hls: false,
        revision: 0,
    };
    const desired = useRef<Request>(initial);
    const [request, setRequest] = useState(initial),
        [decision, setDecision] = useState<Decision>(),
        [error, setError] = useState(""),
        /** Why nothing comes from the server, while the player waits for it. */
        [reach, setReach] = useState<ServerReach>(),
        /** This wait has lasted long enough to call a server that answers slow. */
        [waitedLong, setWaitedLong] = useState(false),
        /** The player goes on by itself once the server is back. */
        [looking, setLooking] = useState(true),
        [completionError, setCompletionError] = useState(false),
        [notice, setNotice] = useState<Notice>("preparing"),
        [begun, setBegun] = useState(false),
        /** Somebody reached for the controls while the title was still on its way. */
        [awake, setAwake] = useState(false),
        /** PLAY-66: it was playing when the server stopped answering, and is being asked for again. */
        [reconnecting, setReconnecting] = useState(false),
        [lowering, setLowering] = useState(false),
        [ringDue, setRingDue] = useState(false),
        [paused, setPaused] = useState(startsPaused),
        [buffering, setBuffering] = useState(true),
        [position, setPosition] = useState(initialPosition),
        [duration, setDuration] = useState(
            plausibleDuration((item.RunTimeTicks ?? 0) / 1e7)
                ? item.RunTimeTicks! / 1e7
                : 0,
        ),
        [volume, setVolume] = useState(1),
        [muted, setMuted] = useState(false),
        [controlsAsked, setControls] = useState(true),
        // TOUCH-16: what would show the controls still may; they stay away until it is unlocked.
        [locked, setLocked] = useState(!!chain.locked),
        /** It was on already when this title began, so there is nothing to tell. */
        [carriedLock] = useState(locked),
        [lockAsked, setLockAsked] = useState(0),
        [lockThere, setLockThere] = useState(false),
        [panel, setPanel] = useState<Panel>(),
        [panelParent, setPanelParent] = useState(false),
        [hoverAt, setHoverAt] = useState<number>(),
        [mouseSeen, setMouseSeen] = useState(false),
        [seekPreview, setSeekPreview] = useState<number>(),
        [subtitleDelay, setSubtitleDelay] = useState(0),
        [extras, setExtras] = useState<Extras>({}),
        [segments, setSegments] = useState<Segment[]>([]),
        [next, setNext] = useState<Item | null>(),
        [nextState, setNextState] = useState<"pending" | "ready" | "failed">(
            "pending",
        ),
        [cancelNext, setCancelNext] = useState(false),
        // The card that came with the credits was sent away; it is back with the countdown.
        [nextPutAway, setNextPutAway] = useState(false),
        [countdown, setCountdown] = useState(countdownSeconds),
        [orientation, setOrientation] = useState(
            window.innerWidth > window.innerHeight,
        );
    const delayRef = useRef(0),
        trackCueSets = useRef(new WeakMap<TextTrack, Set<TextTrackCue>>()),
        cues = useRef(
            new WeakMap<
                TextTrackCue,
                {
                    start: number;
                    end: number;
                    line?: number | "auto";
                    snap?: boolean;
                }
            >(),
        ),
        skipUsed = useRef(new Set<string>()),
        nextPromise = useRef<Promise<Item | null> | undefined>(undefined),
        /** The show's next episode, for Home; a list's next title is something else. */
        showNext = useRef<Item | null | undefined>(undefined),
        nextRetry = useRef(false),
        stopError = useRef(""),
        stopStages = useRef({ reported: false, encodingStopped: false }),
        safeCaptionLine = useRef<number | null>(null),
        completionNext = useRef<Item | null | undefined>(undefined),
        completionPick = useRef<{ index?: number } | undefined>(undefined),
        orientationLock = useRef(
            new PlayerOrientationLock(
                () =>
                    screen.orientation as
                        | (ScreenOrientation & {
                              lock?: (value: string) => Promise<void>;
                          })
                        | undefined,
                () => !!document.fullscreenElement,
            ),
        ).current,
        stopSnapshot = useRef<
            | {
                  decision: Decision;
                  position: number;
                  audio?: number;
                  subtitle?: number;
                  failed: boolean;
                  muted: boolean;
                  origins: { audio: boolean; subtitle: boolean };
              }
            | undefined
        >(undefined);
    const activeSource = decision?.source ?? viewing.current.decision?.source;
    const streams = activeSource?.MediaStreams ?? [];
    const audioIndex = audioTrackIndex(
        streams,
        viewing.current.audio ?? request.audio,
        activeSource?.DefaultAudioStreamIndex,
    );
    const subtitleIndex =
        viewing.current.subtitle ??
        request.subtitle ??
        activeSource?.DefaultSubtitleStreamIndex ??
        -1;
    const selectedSubtitle = streams.find(
        (s) => s.Type === "Subtitle" && s.Index === subtitleIndex,
    );
    const isText = (s?: Stream) =>
        !!s &&
        (s.IsTextSubtitleStream ||
            [
                "srt",
                "vtt",
                "subrip",
                "mov_text",
                "webvtt",
                "ass",
                "ssa",
                "ttml",
                "tx3g",
                "text",
                "smi",
                "sami",
            ].includes(s.Codec?.toLowerCase() ?? ""));
    const localText = (s?: Stream) =>
        preferences.subtitleBurnIn !== "Always" &&
        isText(s) &&
        !["Encode", "Embed", "Hls", "Drop"].includes(
            (s as Stream & { DeliveryMethod?: string })?.DeliveryMethod ?? "",
        );
    const textSubtitle = localText(selectedSubtitle);
    const burned = subtitleIndex >= 0 && !textSubtitle;
    // PLAY-63. Subtitles the server burns into the frame would sit on the bars a
    // zoom pushes off screen, so that path never zooms.
    const pictureZoom = usePictureZoom(video, root, !burned);
    const [selectionRevision, setSelectionRevision] = useState(0);
    // PLAY-25/26/27 state belongs to this viewing (the player is keyed by item).
    const noticeEnabled = useRef(
        preferences.conversionNotice !== false,
    ).current;
    const quality = useRef(chooseQuality(null));
    const [network, setNetwork] = useState<QualityNetwork>(() => {
        const server = new URL(client.server.url);
        const local =
            server.origin === location.origin ||
            !!localAddressSpace("http://" + server.host);
        return tuning.classifyNetwork(onMobileData(), local);
    });
    const [qualityMessage, setQualityMessage] = useState("");
    const configuredMbps =
        tuning.qualityCap(
            preferences.bitrateMbps,
            network,
            undefined,
            null,
            preferences,
        ) / 1_000_000;
    const activeCap = useRef(configuredMbps);
    const qualityGuard = useRef(new BandwidthQualityGuard());
    function requestQuality(mbps: number | null, profile = network) {
        quality.current = chooseQuality(mbps);
        qualityGuard.current = new BandwidthQualityGuard();
        const ceiling =
            tuning.qualityCap(
                preferences.bitrateMbps,
                profile,
                undefined,
                null,
                preferences,
            ) / 1_000_000;
        activeCap.current = mbps ?? ceiling;
        setQualityMessage("");
        setNetwork(profile);
        // Picked while the title is slow to start: what is under way is given up for it.
        // After a start that failed they are fresh as well.
        if (
            playbackFailed.current ||
            (replacing.current &&
                !viewing.current.started &&
                !reconnectTries.current)
        ) {
            replacing.current = false;
            retries.current = 0;
            startTries.current = new StartTries();
        }
        change(
            desired.current.audio,
            desired.current.subtitle,
            viewing.current.position,
            desired.current.hls,
        );
    }
    const together = useTogether();
    // SET-27: every new viewing starts at the usual speed, except one that others share.
    const usualSpeed = together.host.participating
        ? 1
        : (preferences.defaultSpeed ?? 1);
    const [speed, setSpeed] = useState(usualSpeed),
        [speedMessage, setSpeedMessage] = useState(""),
        // A speed reset the viewer did not ask for, shown in the status line too.
        [speedNote, setSpeedNote] = useState(""),
        [playbackReady, setPlaybackReady] = useState(false),
        [received, setReceived] = useState<{ video?: string; audio?: string }>(
            {},
        ),
        [videoSize, setVideoSize] = useState(""),
        [noticePhase, setNoticePhase] = useState<"waiting" | "active" | "done">(
            "waiting",
        ),
        [announcement, setAnnouncement] = useState(""),
        [topCue, setTopCue] = useState(false),
        [panelAnchor, setPanelAnchor] = useState<{ x: number; y: number }>(),
        [noticeTop, setNoticeTop] = useState<number>();
    // TOUCH-17. The chosen speed stays what it is; only the element runs faster.
    const hold = useHold(
        () => {
            const el = video.current;
            return (
                !!el &&
                !locked &&
                !error &&
                !el.paused &&
                !pauseIntent.current &&
                !replacing.current &&
                !together.host.participating &&
                speedRef.current < 2 &&
                speedSupported(2, false) &&
                (applyRate(el, 2) || (applyRate(el, speedRef.current), false))
            );
        },
        () => {
            if (video.current) applyRate(video.current, speedRef.current);
        },
    );
    // While it is held the picture has the screen to itself.
    const controls = controlsAsked && !locked && !hold.fast;
    // The notice's action line follows the viewer's last input, tracked app-wide
    // from the first interaction (so the press that opened the player counts).
    const viewerInput = useLastInput();
    const noticeInput =
        viewerInput === "keyboard" && mouseSeen ? "mouse" : viewerInput;
    const lastInput = useRef(viewerInput);
    lastInput.current = noticeInput;
    const keyboardHints = useRef(0);
    const speedRef = useRef(usualSpeed),
        speedNoteTimer = useRef<ReturnType<typeof setTimeout> | undefined>(
            undefined,
        ),
        noticeTimer = useRef<ReturnType<typeof setTimeout> | undefined>(
            undefined,
        );
    /** Ask the element for a rate and report whether it is really active. */
    function applyRate(el: HTMLVideoElement, rate: number) {
        try {
            el.preservesPitch = true;
            el.defaultPlaybackRate = rate;
            el.playbackRate = rate;
        } catch {}
        return el.playbackRate === rate;
    }
    function chooseSpeed(rate: number) {
        const el = video.current;
        if (!el || !speedSupported(rate, false)) {
            setSpeedMessage(
                tr(
                    "{rate} is not available for this video. Speed stays at {current}.",
                    {
                        rate: rateLabel(rate),
                        current: rateLabel(speedRef.current),
                    },
                ),
            );
            return;
        }
        if (applyRate(el, rate)) {
            speedRef.current = rate;
            setSpeed(rate);
            setSpeedMessage("");
            setSpeedNote("");
            closePanel();
        } else {
            applyRate(el, speedRef.current);
            setSpeedMessage(
                tr(
                    "This browser could not play this video at {rate}. Speed stays at {current}.",
                    {
                        rate: rateLabel(rate),
                        current: rateLabel(speedRef.current),
                    },
                ),
            );
        }
    }
    /** A new or replaced decoder keeps the viewing's speed, or says why it cannot. */
    function decoderReady(el: HTMLVideoElement) {
        hold.end();
        if (!applyRate(el, speedRef.current)) {
            const previous = speedRef.current;
            speedRef.current = 1;
            applyRate(el, 1);
            setSpeed(1);
            if (previous !== 1) {
                // Shown in the player's status line as well as the Speed panel, so a
                // viewer who never reopens Speed still learns why the rate changed.
                const reason = tr(
                    "Speed went back to 1× because this video couldn't keep up at {rate}.",
                    { rate: rateLabel(previous) },
                );
                setSpeedMessage(
                    sentences([reason, tr("Choose a speed to try again.")]),
                );
                setSpeedNote(
                    sentences([reason, tr("Choose Speed to try again.")]),
                );
                clearTimeout(speedNoteTimer.current);
                speedNoteTimer.current = setTimeout(() => {
                    if (alive.current) setSpeedNote("");
                }, 8000);
            }
        }
        setVideoSize(el.videoWidth ? `${el.videoWidth}×${el.videoHeight}` : "");
        setPlaybackReady(true);
    }
    async function sendReport(
        d: Decision,
        event: "start" | "progress" | "stop",
        at: number,
        pausedState: boolean,
        audio: number | undefined,
        subtitle: number | undefined,
        origins: { audio: boolean; subtitle: boolean },
        failed = false,
        keepalive = false,
        muted = false,
    ) {
        const sequence = ++reportSequence.current;
        const fields = playbackReportFields(
            event,
            ticks(at),
            audio ?? null,
            subtitle ?? null,
            origins.audio,
            origins.subtitle,
        );
        // The outcome comes from the actual attempt; never serialize URLs, titles, tokens or exceptions.
        await client.report(
            d,
            event,
            at,
            pausedState,
            audio,
            subtitle,
            failed,
            keepalive,
            muted,
            (outcome) => {
                console.info(
                    // Not shown: playback diagnostic log.
                    `PictureshowPlayback report item=${d.itemId} session=${d.playSessionId ?? "none"} seq=${sequence} ${fields} status=${outcome.status ?? "none"} failure=${outcome.failure?.toLowerCase() ?? "none"} elapsedMs=${Math.max(0, Math.floor(outcome.elapsedMs))} paused=${event === "stop" ? "omitted" : pausedState}`,
                );
            },
        );
    }
    const report = (event: "start" | "progress") => {
        const s = viewing.current;
        if (!s.decision || s.stopped || (event === "progress" && !s.started))
            return;
        // A page left paused can be closed without another word, and so can one whose last report got no answer.
        if (
            event === "progress" &&
            (stopLatched.current || pauseIntent.current || keeper.waits)
        )
            keeper.keep(ticks(s.position), ended.current);
        s.queue = s.queue
            .catch(() => {})
            .then(async () => {
                // The server ends one viewing before it hears of the next.
                if (event === "start" && chain.stopped)
                    await Promise.race([
                        chain.stopped,
                        new Promise((done) => setTimeout(done, 5000)),
                    ]);
                const d = s.decision!,
                    at = ticks(s.position);
                const origins = { ...trackOrigins.current };
                await sendReport(
                    d,
                    event,
                    s.position,
                    stopLatched.current || pauseIntent.current,
                    origins.audio ? s.audio : undefined,
                    // The server remembers what it is told: only what the viewer could read.
                    origins.subtitle && captionsArrived()
                        ? s.subtitle
                        : undefined,
                    origins,
                    false,
                    false,
                    video.current?.muted ?? false,
                ).catch((e) => {
                    if (event === "progress") keeper.untold(at);
                    throw e;
                });
                if (event === "start") void keeper.started();
                else keeper.told(at);
            })
            // A lost one is nothing the viewer can act on: the next says where they are by then.
            .catch((e) => {
                if (e instanceof ClientError && e.kind === "EXPIRED")
                    onExpired(e);
                // Asked for anew, it says so and stops reading from there.
                if (e instanceof AnotherServer && !s.stopped && alive.current)
                    tryAgain(true);
            });
    };
    function reportStart() {
        if (viewing.current.started) return;
        viewing.current.started = true;
        startTries.current = new StartTries();
        periodicProgressAt.current = 0;
        report("start");
    }
    /** Whether what the viewer chose to read is there: a subtitle the player draws itself comes as a file of its own. */
    function captionsArrived() {
        const { decision, subtitle = -1 } = viewing.current,
            chosen = decision?.source.MediaStreams?.find(
                (s) => s.Type === "Subtitle" && s.Index === subtitle,
            ),
            here = loadedCaption.current;
        return (
            !localText(chosen) ||
            (here?.index === subtitle && here.source === decision?.source.Id)
        );
    }
    const sample = () => {
        const el = video.current,
            s = viewing.current,
            d = s.decision;
        if (
            !el ||
            !d ||
            replacing.current ||
            // A stream that failed before its picture came stands at 0: the viewer's place is the last one known.
            playbackFailed.current ||
            pendingSeek.current !== undefined ||
            pausedAtPhysicalEnd.current
        )
            return pendingSeek.current ?? s.position;
        // Browser HLS masters and direct media both expose the full item clock.
        const p = Number.isFinite(el.currentTime) ? el.currentTime : 0;
        s.position = Math.max(0, p);
        if (alive.current) setPosition(s.position);
        return s.position;
    };
    /**
     * PLAY-65: a title with a choice of its own follows what the viewer changes while watching it, once that has played:
     * a track that can't would fail again next time.
     */
    function keepPick() {
        const before = ownChoice.current,
            { decision, audio, subtitle } = viewing.current,
            arrived = captionsArrived();
        if (arrived) pickedAt.current = undefined;
        if (!before || !decision) return;
        // A subtitle whose file never comes plays like none at all: not this title's choice, unlike the sound picked with it.
        const now = playChoiceOf(
            decision.source,
            audio ?? null,
            arrived ? (subtitle ?? -1) : before.subtitle,
            {
                version: before.picked?.version,
                audio: trackOrigins.current.audio,
                subtitle: arrived
                    ? trackOrigins.current.subtitle
                    : before.picked?.subtitle,
            },
        );
        if (!arrived && playsTheSame(now, before)) return;
        ownChoice.current = now;
        savePlayChoice(client.account!, item.Id, ownChoice.current);
    }
    async function stop(
        failed = false,
        keepalive = false,
        /** Left at the credits for the next one: it was seen, wherever the picture stood. */
        finished = false,
    ) {
        pendingPanel.current = undefined;
        if (alive.current) setPanel(undefined);
        releaseTrackCommands();
        const s = viewing.current;
        if (s.stopped) return s.queue;
        sample();
        // Leaving soon after a pick keeps it, as long as it was ready to play.
        if (
            pickedAt.current !== undefined &&
            s.opened &&
            !failed &&
            !replacing.current &&
            !playbackFailed.current
        )
            keepPick();
        s.stopped = true;
        const d = s.decision;
        const length = d?.source.RunTimeTicks ?? item.RunTimeTicks ?? 0;
        const tells = stopReports(s.started, failed, false),
            fails = stopFailed(s.started, failed, false, length);
        stopStages.current = { reported: !tells, encodingStopped: !d };
        if (d)
            stopSnapshot.current = {
                decision: d,
                // Played to its own last frame it tells that: the library's length can be out of date.
                position:
                    finished && !ended.current && length > 0
                        ? length / 1e7
                        : s.position,
                audio: s.audio,
                subtitle: s.subtitle,
                failed: fails,
                muted: video.current?.muted ?? false,
                origins: { ...trackOrigins.current },
            };
        const snapshot = stopSnapshot.current;
        // The server takes no place from a stop that says playback failed: one it hasn't got is offered another way.
        if (tells && snapshot && s.started && (!fails || keeper.waits))
            lastStop.current = keeper.left(
                ticks(snapshot.position),
                finished || ended.current,
                showNext.current,
            );
        // A page that closes has no time for what still waits its turn.
        s.queue = (keepalive ? Promise.resolve() : s.queue)
            .catch(() => {})
            .then(async () => {
                try {
                    if (tells && snapshot) {
                        const tell = () =>
                            sendReport(
                                snapshot.decision,
                                "stop",
                                snapshot.position,
                                true,
                                snapshot.audio,
                                snapshot.subtitle,
                                snapshot.origins,
                                snapshot.failed,
                                // The page may close right behind it.
                                keepalive || finished,
                                snapshot.muted,
                            );
                        await tell().catch(async (e) => {
                            // A title that never opened has no place to lose.
                            if (!s.started) return;
                            if (
                                e instanceof ClientError &&
                                e.kind === "EXPIRED"
                            )
                                throw e;
                            // Nothing comes after a Stop to put it right, so it is sent twice.
                            await new Promise((done) => setTimeout(done, 500));
                            await tell();
                        });
                        if (fails) await lastStop.current?.again();
                        else lastStop.current?.saved();
                        stopStages.current.reported = true;
                        invalidateCatalogAccount(client);
                    }
                } finally {
                    if (d && !keepalive) {
                        await client.stopEncoding(d);
                        stopStages.current.encodingStopped = true;
                    }
                }
            })
            .catch(() => {
                if (stopStages.current.reported) {
                    // The place is saved. The server ends the conversion with that report, and one nobody reads after a minute.
                    console.info(
                        // Not shown: playback diagnostic log.
                        `PictureshowPlayback encoding-left item=${item.Id}`,
                    );
                    return;
                }
                lastStop.current?.refused();
                stopError.current = reportFailureText();
            });
        return s.queue;
    }
    async function retryFinalReport() {
        const snapshot = stopSnapshot.current;
        if (!snapshot || !stopError.current) return;
        // An acknowledged Stop is never resent merely because ActiveEncodings cleanup failed.
        if (!stopStages.current.reported) {
            // The place alone, after a look at what the server has by now.
            if (lastStop.current) await lastStop.current.again();
            else
                await sendReport(
                    snapshot.decision,
                    "stop",
                    snapshot.position,
                    true,
                    snapshot.audio,
                    snapshot.subtitle,
                    snapshot.origins,
                    snapshot.failed,
                    false,
                    snapshot.muted,
                );
            stopStages.current.reported = true;
            invalidateCatalogAccount(client);
        }
        if (!stopStages.current.encodingStopped) {
            await client.stopEncoding(snapshot.decision);
            stopStages.current.encodingStopped = true;
        }
        stopError.current = "";
    }
    async function leave(failed = false) {
        if (leaving.current) return;
        leaving.current = true;
        if (completionProjection.current !== undefined) {
            finishCompletion(client, item.Id, completionProjection.current);
            completionProjection.current = undefined;
        }
        releaseTrackCommands();
        pendingPanel.current = undefined;
        setPanel(undefined);
        pauseIntent.current = true;
        sample();
        pauseDecoder();
        const barrier = stop(failed).then(() => {
            if (stopError.current) throw new Error(stopError.current);
        });
        if (onLeaving) {
            const reported = stopSnapshot.current;
            onLeaving(
                barrier,
                retryFinalReport,
                undefined,
                viewing.current.started && reported
                    ? {
                          positionTicks: ticks(reported.position),
                          naturalEnd: ended.current,
                      }
                    : undefined,
            );
            return;
        }
        await barrier.catch(() => {});
        onBack(stopError.current || undefined);
    }
    // The round buttons give way to an error's own, and come back when it is gone.
    const failed = !!error,
        hadFailed = useRef(false);
    useEffect(() => {
        if (panelElement.current?.open) return;
        if (failed) retryButton.current?.focus({ preventScroll: true });
        else if (hadFailed.current && document.activeElement === document.body)
            playButton.current?.focus({ preventScroll: true });
        hadFailed.current = failed;
    }, [failed]);
    const controlsHiddenAt = useRef<number | null>(null);
    const lastControl = useRef<string | null>(null);
    function focusKey(node: HTMLElement) {
        return (
            node.getAttribute("aria-label") ?? node.textContent?.trim() ?? ""
        );
    }
    function reveal(focus = true) {
        setControls(true);
        lastActivity.current = Date.now();
        if (focus) {
            const original = document.activeElement;
            requestAnimationFrame(() => {
                if (
                    document.activeElement !== original ||
                    !alive.current ||
                    panelElement.current?.open
                )
                    return;
                const candidates = root.current?.querySelectorAll<HTMLElement>(
                    // Not shown: CSS selector.
                    ".player-controls button:not(:disabled),.player-controls input:not(:disabled)",
                );
                const prior =
                    restoreLastControl(
                        controlsHiddenAt.current,
                        performance.now(),
                    ) && candidates
                        ? [...candidates].find(
                              (node) =>
                                  node.getClientRects().length &&
                                  focusKey(node) === lastControl.current,
                          )
                        : undefined;
                (prior ?? playButton.current ?? retryButton.current)?.focus();
            });
        }
    }
    /** PLAY-29: hidden controls say how to bring them back by keyboard. */
    function hiddenHint(ms: number) {
        setNotice(
            currentInput() === "touch"
                ? "controlsHiddenTouch"
                : "controlsHidden",
        );
        setTimeout(() => {
            if (alive.current)
                setNotice((value) =>
                    value === "controlsHidden" ||
                    value === "controlsHiddenTouch"
                        ? ""
                        : value,
                );
        }, ms);
    }
    const backGate = useRef(new BackPressGate());
    const heldSeek = useRef<{
        key: string;
        start: number;
        last: number | null;
    }>({ key: "", start: 0, last: null });
    const skips = {
        back: preferences.skipBackSeconds ?? 10,
        forward: preferences.skipForwardSeconds ?? 10,
    };
    const skipLength = (sign: number) =>
        sign < 0 ? skips.back : skips.forward;
    function keySeek(key: string, repeat: boolean, sign: number) {
        const now = performance.now();
        if (!repeat || heldSeek.current.key !== key)
            heldSeek.current = { key, start: now, last: null };
        const held = heldSeek.current;
        if (!allowRepeat(+repeat, held.last, now)) return;
        held.last = now;
        seekStep(
            (sign *
                heldSeekStep(
                    now - held.start,
                    duration * 1000,
                    skipLength(sign) * 1000,
                )) /
                1000,
        );
    }
    function hide() {
        controlsHiddenAt.current = performance.now();
        pendingPanel.current = undefined;
        setPanel(undefined);
        setControls(false);
        hiddenHint(1800);
        video.current?.focus();
    }
    function back(path: "Key" | "System" = "Key") {
        if (!backGate.current.admit(path, performance.now())) return;
        if (trailersShow.current) {
            void leave();
            return;
        }
        if (locked) {
            setLockAsked((n) => n + 1);
            return;
        }
        if (pendingPanel.current) {
            pendingPanel.current = undefined;
            setNotice("");
            return;
        }
        if (completing.current) {
            void leave();
            return;
        }
        if (stripOpen) {
            closeStrip();
            return;
        }
        if (panel) {
            // A menu on a computer closes; a sheet goes up one level, as its arrow does.
            if (panelParent && !panelAnchor) backToOptions();
            else closePanel();
            return;
        }
        // While its picture is on the way there is nothing to hide first.
        if (first) {
            void leave();
            return;
        }
        const action = playerBack(controls);
        if (!error && action === "HideControls") {
            hide();
            return;
        }
        void leave(!!error);
    }
    /** PLAY-67. Up, Back or a press on the picture closes it, on the button it was opened from. */
    function openStrip(opener?: HTMLElement) {
        stripOpener.current = opener?.closest(".track-controls")
            ? opener
            : video.current;
        setPanel(undefined);
        setStripOpen(true);
        setControls(true);
    }
    function closeStrip(picked?: boolean) {
        if (picked) stripOpener.current = null;
        const key =
            stripOpener.current && stripOpener.current !== video.current
                ? focusKey(stripOpener.current)
                : undefined;
        setStripOpen(false);
        lastActivity.current = Date.now();
        // The bar was away while the strip was open, so its button is a new one.
        requestAnimationFrame(() => {
            const button =
                key &&
                [
                    ...(root.current?.querySelectorAll<HTMLElement>(
                        // Not shown: CSS selector.
                        ".track-controls button",
                    ) ?? []),
                ].find((b) => focusKey(b) === key);
            (button || video.current)?.focus();
        });
    }
    function openPanel(value: Panel, opener?: HTMLElement) {
        setPanelParent(panel === "More" && OPTIONS_PAGES.has(value));
        if (panel !== "More") {
            panelOpener.current =
                opener ?? (document.activeElement as HTMLElement);
        }
        panelInput.current = currentInput();
        if (panel !== "More") {
            // On a computer a panel opens just above the button that asked for it; a phone, a
            // tablet and a TV get the sheet.
            const bar = root.current?.querySelector<HTMLElement>(
                    `.track-controls [data-opens="${value === "Tracks" ? "Tracks" : "More"}"]`,
                ),
                edges = bar?.getBoundingClientRect(),
                computer =
                    typeof matchMedia === "function" &&
                    // Not shown: media query.
                    matchMedia("(pointer: fine) and (min-width: 600px)")
                        .matches &&
                    panelInput.current !== "touch" &&
                    !(
                        panelInput.current === "keyboard" &&
                        window.innerWidth >= 1800
                    );
            setPanelAnchor(
                computer && edges?.width && value !== "Shortcuts"
                    ? {
                          x:
                              getComputedStyle(bar!).direction === "rtl"
                                  ? window.innerWidth - edges.right
                                  : edges.left,
                          y: window.innerHeight - edges.top,
                      }
                    : undefined,
            );
        }
        if (value === "Tracks") {
            pendingPanel.current = {
                value,
                source: menuSource.current ?? null,
            };
            if (!decision || !menus || menus.source !== menuSource.current) {
                setNotice({
                    text: tr("Preparing audio and subtitle choices…"),
                });
                return;
            }
            pendingPanel.current = undefined;
            panelSource.current = menus.source;
        }
        setPanel(value);
        setControls(true);
        lastActivity.current = Date.now();
        if (value === "Seek") setSeekPreview(viewing.current.position);
    }
    function backToOptions() {
        optionsRow.current = panel;
        setPanelParent(false);
        setPanel("More");
    }
    function closePanel() {
        pendingPanel.current = undefined;
        const opener =
            panelInput.current === "keyboard" &&
            panelOpener.current?.isConnected
                ? panelOpener.current
                : video.current;
        panelElement.current?.close();
        setPanel(undefined);
        setSeekPreview(undefined);
        opener?.focus();
        requestAnimationFrame(() => {
            // Restoration must not overwrite a deliberate move made after dismissing the sheet.
            if (
                !panelElement.current?.open &&
                (document.activeElement === document.body ||
                    panelElement.current?.contains(document.activeElement))
            )
                opener?.focus();
            if (
                document.activeElement === opener &&
                opener === positionButton.current
            )
                setNotice({
                    text: tr("Position {time}", {
                        time: clockLabel(viewing.current.position),
                    }),
                });
        });
    }
    function change(
        audio: number | undefined,
        subtitle: number | undefined,
        at = viewing.current.position,
        hls = desired.current.hls,
    ) {
        if (leaving.current) return;
        desired.current = {
            position: Math.max(0, at),
            audio,
            subtitle,
            hls,
            revision: desired.current.revision + 1,
            sourceId:
                viewing.current.decision?.source.Id ?? desired.current.sourceId,
        };
        setPosition(desired.current.position);
        if (replacing.current) return;
        replacing.current = true;
        sample();
        pauseDecoder();
        setRequest({ ...desired.current });
    }
    /** Whether the server gives any answer at all; what it says doesn't matter. */
    async function serverAnswers(timeoutMs: number) {
        const now = await lookForServer(client, timeoutMs);
        if (alive.current && waitsFor.current) setReach(now);
        return now === "Answers";
    }
    /** What the server says when it is asked for this stream: nothing, no, or here it is. */
    async function streamAnswer(d: Decision) {
        const asking = new AbortController(),
            timer = setTimeout(() => asking.abort(), ANSWER_MS);
        try {
            await fetchMedia(client.account!, d.url, {
                signal: asking.signal,
                headers:
                    d.method === "DirectPlay" ? { Range: "bytes=0-0" } : {},
            });
            return "given";
        } catch (e) {
            if (!noAnswer(e)) return "refused";
            // Without a status the line ended by itself, unless it was this that gave up waiting.
            return (e instanceof ClientError && e.status) ||
                asking.signal.aborted
                ? "none"
                : "cut";
        } finally {
            clearTimeout(timer);
            asking.abort();
        }
    }
    /**
     * PLAY-66: the stream ended, not the viewing. The same file, version and tracks are asked for again at the place it
     * stopped, after a wait that the last try's `spentMs` count toward; false when it is over. The last picture stays.
     */
    function reconnect(spentMs = 0) {
        const wait = reconnectWaitMs(
            reconnectTries.current,
            viewing.current.started,
            false,
        );
        if (wait === null || leaving.current || completing.current)
            return false;
        reconnectTries.current++;
        sample();
        const at = pendingSeek.current ?? viewing.current.position;
        desired.current = {
            ...desired.current,
            position: at,
            sourceId:
                viewing.current.decision?.source.Id ?? desired.current.sourceId,
            revision: desired.current.revision + 1,
        };
        lostAt.current = at;
        if (viewing.current.started) keeper.keep(ticks(at));
        replacing.current = true;
        pauseDecoder();
        setPosition(at);
        setNotice("");
        setBuffering(true);
        setReconnecting(true);
        clearTimeout(reconnectTimer.current);
        reconnectTimer.current = setTimeout(
            () => void askAgain(),
            Math.max(1000, wait - spentMs),
        );
        return true;
    }
    async function askAgain() {
        const asked = performance.now(),
            answered = await serverAnswers(ANSWER_MS);
        if (!alive.current || leaving.current || completing.current) return;
        if (answered) {
            void sendKeptPlaces(client);
            setRequest({ ...desired.current });
        } else if (!reconnect(performance.now() - asked)) {
            playbackFailed.current = true;
            replacing.current = false;
            releaseTrackCommands();
            pendingPanel.current = undefined;
            setPanel(undefined);
            setReconnecting(false);
            setLowering(false);
            setBuffering(false);
            setControls(true);
            setPaused(true);
            wantsServer.current = true;
            setError(errorCopy.network);
        }
    }
    /**
     * The failure's Try again: the same title and tracks from the place it stopped, as the original file first. `asLeft`:
     * nobody pressed it, so a pause stays one.
     */
    function tryAgain(asLeft = false) {
        reconnectTries.current = streamBreaks.current = retries.current = 0;
        converted.current = undefined;
        if (!asLeft) {
            startTries.current = new StartTries();
            if (foreground.current && !document.hidden)
                stopLatched.current = false;
            pauseIntent.current = stopLatched.current;
        }
        change(
            desired.current.audio,
            desired.current.subtitle,
            viewing.current.position,
            false,
        );
    }
    /** Why this viewing left the original file, when the browser found that out by trying. */
    const converted = useRef<"late" | "failed">(undefined);
    /** Starts the clocks of a start that has none. */
    const waitsAgain = useRef<() => void>(() => {});
    /** What this start has tried by itself. */
    const startTries = useRef(new StartTries());
    const local = useRef(false);
    function seek(to: number) {
        if (!local.current && together.command("Seek", Math.max(0, to))) return;

        if (completing.current || leaving.current) return;
        unplaced.current = false;
        const at = Math.max(0, duration ? Math.min(duration, to) : to);
        pendingSeek.current = at;
        viewing.current.position = at;
        if (keeper.waits) keeper.keep(ticks(at));
        setPosition(at);
        pausedAtPhysicalEnd.current = false;
        // Seeking back from the held final frame: the viewing goes on, so the
        // next card follows the position again and a completion pending at the
        // end is dropped.
        if (ended.leave(at, duration)) {
            completionDeferred.current = false;
            completionNext.current = undefined;
            setNotice("");
        }
        if (at !== to)
            setNotice({
                text: at === 0 ? tr("At the beginning") : tr("At the end"),
            });
        if (!local.current) {
            setSeekPreview(at);
            clearTimeout(previewTimer.current);
            previewTimer.current = setTimeout(
                () => setSeekPreview(undefined),
                2000,
            );
        }
        if (replacing.current) {
            pendingSeek.current = at;
            desired.current = {
                ...desired.current,
                position: at,
                revision: desired.current.revision + 1,
            };
            setPosition(at);
            return;
        }
        const method = viewing.current.decision?.method;
        // A clock correction inside the HLS buffer should not tear down the
        // decoder and make every participant wait for another negotiation.
        const buffered = video.current?.buffered;
        const localCorrection =
            local.current &&
            buffered &&
            Array.from({ length: buffered.length }, (_, i) => i).some(
                (i) => at >= buffered.start(i) && at < buffered.end(i),
            );
        if (method === "Transcode" && !localCorrection)
            change(desired.current.audio, desired.current.subtitle, at);
        else if (video.current) {
            const el = video.current;
            // WebKit can seek to the exclusive endpoint while paused without
            // setting ended. Playing from there can stall on an empty buffer.
            pausedAtPhysicalEnd.current =
                pauseIntent.current &&
                method === "DirectPlay" &&
                plausibleDuration(el.duration) &&
                at >= el.duration;
            seekAskedAt.current = performance.now();
            sentTo.current = el.currentTime = pausedAtPhysicalEnd.current
                ? decoderPositionBeforeEnd(el, el.duration, true)
                : at;
            viewing.current.position = at;
            setPosition(at);
            report("progress");
        }
    }
    const holdTimer = useRef<number | undefined>(undefined),
        repeated = useRef(false);
    const stopHold = () => window.clearInterval(holdTimer.current);
    useEffect(() => stopHold, []);
    function skipButton(sign: number) {
        return {
            onPointerDown: (e: React.PointerEvent<HTMLButtonElement>) => {
                if (!e.isPrimary || e.button !== 0) return;
                e.currentTarget.setPointerCapture(e.pointerId);
                stopHold();
                repeated.current = false;
                const start = performance.now();
                holdTimer.current = window.setInterval(() => {
                    repeated.current = true;
                    seekStep(
                        (sign *
                            heldSeekStep(
                                performance.now() - start,
                                duration * 1000,
                                skipLength(sign) * 1000,
                            )) /
                            1000,
                    );
                }, 450);
            },
            onLostPointerCapture: stopHold,
            onPointerUp: stopHold,
            onPointerCancel: stopHold,
            onClick: (e: React.MouseEvent) => {
                if (!e.detail || !repeated.current)
                    seekStep(sign * skipLength(sign));
                repeated.current = false;
            },
        };
    }
    function seekStep(delta: number) {
        seek((pendingSeek.current ?? viewing.current.position) + delta);
    }
    function releaseTrackCommands() {
        for (const resolve of trackReady.current) resolve();
        trackReady.current.clear();
    }
    function pickTrack(type: "Audio" | "Subtitles", index: number) {
        const source = panelSource.current;
        closePanel();
        // A later pick compares after the preceding preparation, not the menu's old selection.
        trackCommands.current = trackCommands.current
            .catch(() => {})
            .then(() => applyTrackPick(type, index, source));
    }
    function applyTrackPick(
        type: "Audio" | "Subtitles",
        index: number,
        source: string | undefined,
    ): void | Promise<void> {
        const d = viewing.current.decision;
        if (
            !d ||
            leaving.current ||
            playbackFailed.current ||
            (source &&
                source !==
                    `${d.source.Id}:${JSON.stringify(d.source.MediaStreams ?? [])}`)
        )
            return;
        const audio = type === "Audio";
        if (audio && index < 0) return;
        const currentStreams = d.source.MediaStreams ?? [];
        trackOrigins.current[audio ? "audio" : "subtitle"] = true;
        pickedAt.current = viewing.current.position;
        const current = audio
            ? video.current?.muted
                ? -1
                : (viewing.current.audio ?? -1)
            : (viewing.current.subtitle ?? -1);
        if (!audio) {
            const selection = ++subtitleSelection.current;
            console.info(
                // Not shown: playback diagnostic log.
                `PictureshowPlayback subtitle-select item=${item.Id} session=${d.playSessionId ?? "none"} stream=${index < 0 ? "off" : index} paused=${pauseIntent.current} positionMs=${Math.floor(viewing.current.position * 1000)} selection=${selection}`,
            );
        }
        if (current === index) {
            if (!replacing.current) report("progress");
            return;
        }
        if (
            !audio &&
            (current < 0 ||
                localText(
                    currentStreams.find(
                        (s) => s.Type === "Subtitle" && s.Index === current,
                    ),
                )) &&
            (index < 0 ||
                localText(
                    currentStreams.find(
                        (s) => s.Type === "Subtitle" && s.Index === index,
                    ),
                ))
        ) {
            viewing.current.subtitle = index;
            desired.current.subtitle = index;
            desired.current.sourceId = d.source.Id;
            setSelectionRevision((v) => v + 1);
            if (!replacing.current) report("progress");
        } else {
            if (audio && video.current) video.current.muted = false;
            change(
                audio ? index : desired.current.audio,
                audio ? desired.current.subtitle : index,
            );
            return new Promise<void>((resolve) =>
                trackReady.current.add(resolve),
            );
        }
    }
    // The transport label in one place (R4-2): it reads Play whenever pressing
    // it would not pause a running picture. Besides the viewer's own pause and
    // a failure, that is the held final frame: the player's own pause at the
    // natural end is an owned pause, so pauseIntent stays false there, and
    // every later pause or timeupdate event must not relabel it Pause.
    function transportPaused() {
        return (
            pauseIntent.current ||
            playbackFailed.current ||
            completionDeferred.current ||
            pausedAtPhysicalEnd.current ||
            (ended.current && !!video.current?.paused)
        );
    }
    // PLAY-36. The film opens as ever and is held at its start while they play; one that has begun isn't interrupted.
    const [trailers, setTrailers] = useState<Item[]>(),
        offered = useRef<Item[]>([]),
        trailersShow = useRef(false),
        trailersPlayer = useRef<TrailersHandle>(null);
    useEffect(() => {
        if (
            !trailersMayPlay(
                item,
                start * 1000,
                preferences.trailersBefore !== false,
                together.host.participating,
            )
        )
            return;
        let live = true;
        void trailersBefore(client, item).then((titles) => {
            if (!live) return;
            offered.current = titles;
            showTrailers();
        });
        return () => {
            live = false;
        };
    }, []);
    function showTrailers() {
        if (
            !offered.current.length ||
            unplaced.current ||
            desired.current.position > 0 ||
            viewing.current.opened ||
            viewing.current.started ||
            pauseIntent.current ||
            playbackFailed.current ||
            leaving.current ||
            document.hidden ||
            together.host.participating
        )
            return;
        trailersShow.current = pauseIntent.current = true;
        setTrailers(offered.current);
        offered.current = [];
    }
    function trailersOver() {
        trailersShow.current = false;
        setTrailers(undefined);
        // What went wrong with the film meanwhile says so itself.
        if (playbackFailed.current) pauseIntent.current = false;
        else if (pauseIntent.current) toggle();
    }
    function toggle() {
        if (trailersShow.current) {
            trailersPlayer.current?.toggle();
            return;
        }
        if (
            !local.current &&
            together.command(pauseIntent.current ? "Unpause" : "Pause")
        )
            return;

        if (completing.current || leaving.current) return;
        // Background Media Session commands work, but only an active foreground
        // Play can clear a stop imposed by page lifecycle or the browser/OS.
        if (stopLatched.current) {
            if (!foreground.current || document.hidden) return;
            stopLatched.current = false;
        }
        if (completionDeferred.current) {
            completionDeferred.current = false;
            void complete(completionNext.current);
            return;
        }
        pauseIntent.current = !pauseIntent.current;
        setPaused(transportPaused());
        lastActivity.current = Date.now();
        setControls(true);
        const el = video.current;
        // A start waits anew after a pause, and not at all during one.
        if (replacing.current) waitsAgain.current();
        if (!el || replacing.current) return;
        if (!pauseIntent.current && (el.ended || pausedAtPhysicalEnd.current)) {
            if (!pausedAtPhysicalEnd.current || frameReady(el))
                void physicalEndRef.current();
            return;
        }
        if (pauseIntent.current) pauseDecoder(el);
        else
            playMedia(el, () => {
                if (document.hidden) latchStop("browser-play-rejected");
                pauseIntent.current = true;
                setPaused(true);
                setNotice("pressPlay");
            });
    }
    useEffect(() => {
        const e = () => back("System");
        window.addEventListener("pictureshow-stop", e);
        return () => window.removeEventListener("pictureshow-stop", e);
    }, [controls, panel, error, locked]);
    useEffect(() => {
        const changed = () =>
            setOrientation(window.innerWidth > window.innerHeight);
        window.addEventListener("resize", changed);
        return () => {
            window.removeEventListener("resize", changed);
            orientationLock.release();
        };
    }, []);
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            if (
                !completionHandedOff.current &&
                completionProjection.current !== undefined
            ) {
                leaving.current = true;
                finishCompletion(client, item.Id, completionProjection.current);
                completionProjection.current = undefined;
            }
            clearTimeout(reconnectTimer.current);
            void stop();
        };
    }, []);
    useEffect(() => {
        const t = setInterval(() => {
            if (
                controls &&
                !pauseIntent.current &&
                !panel &&
                !stripOpen &&
                !preferences.keepControls &&
                !watchingPrompt &&
                !buffering &&
                // The message stands on the controls: hidden, they would push Retry away as the pointer comes for it.
                !error &&
                Date.now() - lastActivity.current >=
                    controlsTimeout(preferences.controlsSeconds ?? null, 10000)
            ) {
                const active = document.activeElement;
                // Someone on a button with the keys is choosing; a button that was only clicked holds nothing.
                if (
                    active === video.current ||
                    active === document.body ||
                    lastInput.current !== "keyboard"
                ) {
                    controlsHiddenAt.current = performance.now();
                    setControls(false);
                    video.current?.focus();
                    // A pointer brings them back by moving; a keyboard viewer
                    // is told the key (web-kofi F3), the first few times only.
                    if (
                        lastInput.current === "keyboard" &&
                        keyboardHints.current < 3
                    ) {
                        keyboardHints.current++;
                        hiddenHint(4000);
                    }
                }
            }
        }, 500);
        return () => clearInterval(t);
    }, [controls, panel, stripOpen, watchingPrompt, buffering, error]);
    const screenful = useFullscreen(root, (text) => setNotice({ text })),
        fullscreen = screenful.on,
        fullscreenAvailable = screenful.available;
    function toggleFullscreen() {
        lastActivity.current = Date.now();
        screenful.toggle();
    }
    const flashTimer = useRef<ReturnType<typeof setTimeout> | undefined>(
        undefined,
    );
    useEffect(() => () => clearTimeout(flashTimer.current), []);
    /** Says what a key just changed, for a moment. */
    function flash(text: string, ms = 2000) {
        const shown = { text };
        setNotice(shown);
        clearTimeout(flashTimer.current);
        flashTimer.current = setTimeout(() => {
            if (alive.current)
                setNotice((value) => (value === shown ? "" : value));
        }, ms);
    }
    function changeVolume(level: number) {
        const el = video.current;
        if (!el) return;
        const next = Math.round(Math.min(1, Math.max(0, level)) * 100) / 100;
        lastActivity.current = Date.now();
        setVolume(next);
        el.volume = next;
        if (next && el.muted) el.muted = false;
    }
    function stepSpeed(by: number) {
        if (together.host.participating) return;
        const rate = SPEEDS[SPEEDS.indexOf(speedRef.current as never) + by];
        if (!rate) return;
        const el = video.current;
        if (!el || !speedSupported(rate, false)) return;
        if (applyRate(el, rate)) {
            speedRef.current = rate;
            setSpeed(rate);
            setSpeedMessage("");
            setSpeedNote("");
            flash(tr("Speed {speed}", { speed: rateLabel(rate) }));
        } else applyRate(el, speedRef.current);
    }
    function toggleMute() {
        const el = video.current;
        if (!el) return;
        lastActivity.current = Date.now();
        el.muted = !el.muted;
        flash(el.muted ? tr("Muted") : tr("Sound on"));
        if (!replacing.current) report("progress");
    }
    // Focus the picture when the player opens, so the keyboard works at once.
    useEffect(() => {
        video.current?.focus({ preventScroll: true });
    }, []);
    // Muting is independent of the selected audio track.
    useEffect(() => {
        const el = video.current;
        if (!el) return;
        const sync = () => setMuted(el.muted);
        sync();
        el.addEventListener("volumechange", sync);
        return () => el.removeEventListener("volumechange", sync);
    }, []);
    const shortcutKey = useRef<(e: KeyboardEvent) => void>(() => {});
    shortcutKey.current = (e: KeyboardEvent) => {
        if (e.defaultPrevented || panelElement.current?.open) return;
        const action = shortcutOf(e, video.current, root.current);
        if (!action) return;
        lastActivity.current = Date.now();
        const live = !error && !!(decision || viewing.current.decision);
        if (action === "toggle") {
            if (live) toggle();
        } else if (action === "back" || action === "forward") {
            if (live) keySeek(e.key, e.repeat, action === "back" ? -1 : 1);
        } else if (action === "fullscreen") toggleFullscreen();
        else if (action === "mute") toggleMute();
        else if (action === "louder" || action === "quieter") {
            const from = video.current?.muted
                ? 0
                : (video.current?.volume ?? 1);
            const level = Math.min(
                1,
                Math.max(0, from + (action === "louder" ? 0.05 : -0.05)),
            );
            changeVolume(level);
            flash(tr("Volume {n}%", { n: Math.round(level * 100) }));
        } else if (action === "faster" || action === "slower") {
            if (live) stepSpeed(action === "faster" ? 1 : -1);
        } else
            openPanel(
                "Shortcuts",
                e.target instanceof HTMLElement
                    ? e.target
                    : (video.current ?? undefined),
            );
    };
    useEffect(() => {
        const key = (e: KeyboardEvent) => shortcutKey.current(e);
        window.addEventListener("keydown", key);
        return () => window.removeEventListener("keydown", key);
    }, []);
    function backgroundPlayAllowed() {
        return visibilityPlay(
            true,
            WEB_FOREGROUND_REQUIRED,
            foreground.current && !document.hidden,
            stopLatched.current,
        );
    }
    function playMedia(el: HTMLMediaElement, rejected: () => void) {
        const attempt = ++playAttempt.current,
            revision = desired.current.revision,
            generation = stopGeneration.current;
        void el.play().catch(() => {
            // A decoder's late rejection cannot stop its successor, or undo a
            // newer deliberate command / lifecycle stop and foreground Play.
            if (
                !alive.current ||
                leaving.current ||
                video.current !== el ||
                desired.current.revision !== revision ||
                attempt !== playAttempt.current ||
                generation !== stopGeneration.current ||
                pauseIntent.current
            )
                return;
            rejected();
        });
    }
    function pauseDecoder(el = video.current) {
        if (!el || el.paused) return;
        // pause events are queued. Account for our own decoder swaps and holds
        // so a later pause event is not mistaken for a browser background stop.
        ownPauses.current.set(el, (ownPauses.current.get(el) ?? 0) + 1);
        el.pause();
    }
    function latchStop(reason: string) {
        foreground.current = false;
        stopGeneration.current++;
        stopLatched.current = true;
        pendingPanel.current = undefined;
        setPanel(undefined);
        pauseIntent.current = true;
        setPaused(true);
        setControls(true);
        sample();
        pauseDecoder();
        report("progress");
        periodicProgressAt.current = Date.now();
        latchPauseReported.current = video.current ?? undefined;
        console.info(
            // Not shown: playback diagnostic log.
            `PictureshowPlayback lifecycle stop=${reason} paused=true positionMs=${Math.floor(viewing.current.position * 1000)}`,
        );
    }
    useEffect(() => {
        const visibility = () => {
            const el = video.current;
            // A suspended page may receive visibility before its queued native
            // pause event. Preserve that stop when the retained decoder was
            // playing, rather than waiting for event delivery while hidden.
            if (
                !foreground.current &&
                !document.hidden &&
                el?.paused &&
                !el.ended &&
                viewing.current.opened &&
                !replacing.current &&
                !pauseIntent.current &&
                !(ownPauses.current.get(el) ?? 0)
            )
                latchStop("browser-pause-on-return");
            foreground.current = !document.hidden;
            console.info(
                // Not shown: playback diagnostic log.
                `PictureshowPlayback lifecycle foreground=${foreground.current} paused=${pauseIntent.current} positionMs=${Math.floor(viewing.current.position * 1000)}`,
            );
        };
        const restore = () => {
            foreground.current = !document.hidden;
        };
        const pagehide = (event: PageTransitionEvent) => {
            // One that others watch too goes on with them, not alone.
            if (!leaving.current && !together.host.participating)
                goneRef.current?.(
                    sample(),
                    // One that ended, or waits to be asked for more, waits again.
                    (pauseIntent.current && !trailersShow.current) ||
                        ended.current ||
                        completionDeferred.current ||
                        askingRef.current,
                    unplaced.current,
                    chain.timer.keep(performance.now(), Date.now()),
                );
            // BFCache retains this viewing; permanent departure best-effort ends it, before anything else is told.
            if (!event.persisted) void stop(false, true);
            latchStop("pagehide");
        };
        const freeze = () => latchStop("freeze");
        document.addEventListener("visibilitychange", visibility);
        document.addEventListener("freeze", freeze);
        document.addEventListener("resume", restore);
        window.addEventListener("pagehide", pagehide);
        window.addEventListener("pageshow", restore);
        visibility();
        return () => {
            document.removeEventListener("visibilitychange", visibility);
            document.removeEventListener("freeze", freeze);
            document.removeEventListener("resume", restore);
            window.removeEventListener("pagehide", pagehide);
            window.removeEventListener("pageshow", restore);
        };
    }, []);
    useEffect(() => {
        if (!("mediaSession" in navigator)) return;
        if (typeof MediaMetadata !== "undefined")
            navigator.mediaSession.metadata = new MediaMetadata({
                title: item.Name,
                artist: item.SeriesName ?? "Pictureshow",
                album:
                    item.Type === "Episode"
                        ? tr("Season {season}, Episode {episode}", {
                              season: item.ParentIndexNumber ?? "",
                              episode: item.IndexNumber ?? "",
                          })
                        : "",
            });
        const handlers: Partial<
            Record<MediaSessionAction, MediaSessionActionHandler>
        > = {
            play: () => {
                if (pauseIntent.current) toggle();
            },
            pause: () => {
                if (!pauseIntent.current) toggle();
            },
            stop: () => {
                void leave();
            },
            seekbackward: () => seekStep(-skipLength(-1)),
            seekforward: () => seekStep(skipLength(1)),
            seekto: (d) => {
                if (d.seekTime !== undefined) seek(d.seekTime);
            },
        };
        for (const [action, handler] of Object.entries(handlers))
            try {
                navigator.mediaSession.setActionHandler(
                    action as MediaSessionAction,
                    handler!,
                );
            } catch {
                /* unsupported action remains absent */
            }
        return () => {
            for (const action of Object.keys(handlers))
                try {
                    navigator.mediaSession.setActionHandler(
                        action as MediaSessionAction,
                        null,
                    );
                } catch {}
            navigator.mediaSession.metadata = null;
        };
    }, [duration, item.Id]);
    useEffect(() => {
        if (!("mediaSession" in navigator)) return;
        navigator.mediaSession.playbackState = paused ? "paused" : "playing";
        if (duration > 0 && navigator.mediaSession.setPositionState)
            try {
                navigator.mediaSession.setPositionState({
                    duration,
                    position: Math.min(duration, Math.max(0, position)),
                    playbackRate: video.current?.playbackRate ?? 1,
                });
            } catch {}
    }, [paused, position, duration]);
    useEffect(() => {
        let live = true;
        void client
            .catalog<Extras>(
                `Items/${encode(item.Id)}?fields=Chapters,Trickplay`,
            )
            .then((value) => {
                if (live) setExtras(value);
            })
            .catch(() => {});
        void client
            .catalog<{ Items: Segment[] }>(`MediaSegments/${encode(item.Id)}`)
            .then((value) => {
                if (live)
                    setSegments((value.Items ?? []).filter(usableSegment));
            })
            .catch(() => {});
        return () => {
            live = false;
        };
    }, [item.Id]);
    // Again when a list that ended here goes on: more of it has been read.
    useEffect(() => {
        let live = true;
        const lookup = async () => {
            if (!hasNext) {
                if (live) {
                    setNext(null);
                    setNextState("ready");
                }
                return null;
            }
            try {
                const found = await findNext();
                // While an old episode is seen again, the show stands where it stood: only the server knows where.
                if (!queue)
                    showNext.current = found?.UserData?.Played
                        ? undefined
                        : found;
                if (live) {
                    setNext(found);
                    setNextState("ready");
                }
                return found;
            } catch (e) {
                if (live) setNextState("failed");
                throw e;
            }
        };
        nextPromise.current = lookup();
        void nextPromise.current.catch(() => {});
        return () => {
            live = false;
        };
    }, [item.Id, queueNext]);
    const listEnds = !!queue && !queueNext && !!rest?.cutShort;
    useEffect(() => {
        if (!listEnds) return;
        saidCutShort(began);
        flash(listCutShort(), REST_MS);
    }, [listEnds]);
    async function saveCompleted(retry = false) {
        if (completionSaved.current) return;
        const projection = beginCompletion(client, item.Id);
        completionProjection.current = projection;
        let succeeded = false;
        try {
            if (retry) await retryFinalReport();
            await stop(false, false, true);
            if (stopError.current) throw new Error(stopError.current);
            if (leaving.current)
                // Not shown: internal cancellation error.
                throw new Error("Completion cancelled.");
            if (
                !completionMayApply(client, item.Id, projection) ||
                // Watched on somewhere else meanwhile.
                lastStop.current?.counts() === false
            ) {
                completionSaved.current = true;
                succeeded = true;
                return;
            }
            const fresh = await readCompletionDetail(client, item.Id);
            if (leaving.current)
                // Not shown: internal cancellation error.
                throw new Error("Completion cancelled.");
            if (!completionMayApply(client, item.Id, projection)) {
                completionSaved.current = true;
                succeeded = true;
                return;
            }
            if (!fresh.UserData?.Played) {
                await client.request(
                    `UserPlayedItems/${encode(item.Id)}?userId=${encode(client.account!.user.Id)}`,
                    undefined,
                    "POST",
                );
                invalidateCatalogAccount(client);
            }
            succeeded = true;
            completionSaved.current = true;
        } finally {
            finishCompletion(client, item.Id, projection, succeeded);
            if (completionProjection.current === projection)
                completionProjection.current = undefined;
        }
    }
    async function complete(
        nextItem?: Item | null,
        retry = false,
        automatic = false,
    ) {
        if (completing.current || leaving.current) return;
        if (!automatic && foreground.current && !document.hidden)
            stopLatched.current = false;
        if (!backgroundPlayAllowed()) return;
        if (automatic && pauseIntent.current) return;
        if (
            automatic &&
            nextItem &&
            (stillDue() || !chain.timer.allowsNext(item.Id))
        ) {
            lock(false);
            if (stillDue()) setWatchingPrompt(true);
            completionNext.current = nextItem;
            completionDeferred.current = ended.current;
            setControls(true);
            return;
        }
        completing.current = true;
        completionDeferred.current = false;
        setError("");
        completionNext.current = nextItem;
        pauseIntent.current = true;
        sample();
        pauseDecoder();
        setNotice({
            text: nextItem
                ? nextIsTitle
                    ? tr("Opening next title…")
                    : tr("Opening next episode…")
                : tr("Saving completed playback…"),
        });
        const barrier = saveCompleted(retry);
        if (nextItem && onNext) {
            // The stop is on its way and kept here until the server has it (OFF-08): the picture needn't wait for that.
            completionHandedOff.current = true;
            chain.stopped = viewing.current.queue;
            void markLater(barrier);
            if (automatic) chain.episodes++;
            else userInput();
            handoffs.set(client, { id: nextItem.Id, chain });
            onNext(nextItem, completionPick.current);
            return;
        }
        if (!nextItem && onLeaving) {
            // The returning detail now owns this barrier and its retry. Ordinary
            // page teardown must not cancel that intentional ownership transfer.
            completionHandedOff.current = true;
            onLeaving(barrier, () => saveCompleted(true), "finished", {
                positionTicks: ticks(viewing.current.position),
                naturalEnd: true,
            });
            return;
        }
        try {
            await barrier;
        } catch (e) {
            completing.current = false;
            if (!alive.current || leaving.current) return;
            setCompletionError(true);
            setError(
                tr("Your place couldn't be saved. Try again, or go back."),
            );
            return;
        }
        if (!alive.current || leaving.current) return;
        onBack(stopError.current || undefined);
    }
    /** The next title plays already: what the server didn't take of this one is tried again behind it. */
    async function markLater(saving: Promise<void>) {
        for (const seconds of [2, 10, 30, 120, 300]) {
            const failed = await saving.then(
                () => false,
                () => true,
            );
            if (!failed) return;
            await new Promise((done) => setTimeout(done, seconds * 1000));
            saving = saveCompleted(true);
        }
        await saving.catch(() => {});
    }
    /**
     * PLAY-18: Next. Past the card's trigger it completes this title; before it, it is an ordinary
     * stop at the real position and the server's own rules decide what that means.
     */
    async function goTo(
        to: Item | null | undefined,
        pick?: { index?: number },
    ) {
        if (!to || !onNext || completing.current || leaving.current) return;
        completionPick.current = pick;
        if (
            nextCompletes(
                position * 1000,
                Math.round((duration || 0) * 1000),
                segments,
                earlyNext,
                ended.current,
            )
        ) {
            await complete(to);
            return;
        }
        completing.current = true;
        pauseIntent.current = true;
        sample();
        pauseDecoder();
        setNotice({
            text: pick
                ? tr("Opening {title}…", { title: episodeTitle(to) })
                : nextIsTitle
                  ? tr("Opening next title…")
                  : tr("Opening next episode…"),
        });
        // A place the server doesn't take is kept here and offered again (OFF-08): nothing to wait for.
        chain.stopped = stop();
        userInput();
        handoffs.set(client, { id: to.Id, chain });
        onNext(to, pick);
    }
    async function physicalEnd() {
        const nativeEnded = video.current?.ended ?? false;
        if (
            ended.current ||
            (pauseIntent.current && !nativeEnded) ||
            !backgroundPlayAllowed()
        )
            return;
        if (cutShort.current()) return;
        if (together.ended() || remoteEnded(client)) return;
        if (nativeEnded) pauseIntent.current = false;
        ended.current = true;
        // What plays to its end has played, however short it was.
        reportStart();
        const endGeneration = ended.generation;
        tickSleep(true);
        // A held final frame represents the logical endpoint, not its 1ms
        // decoder clamp, including when explicit Play completes the viewing.
        if (!pausedAtPhysicalEnd.current) sample();
        setPaused(true);
        setControls(true);

        let found: Item | null = null;
        if (
            !together.host.participating &&
            !cancelNext &&
            queue &&
            !queueNext &&
            rest?.unread
        ) {
            // More of the list is still being asked for: what comes in time plays, else the viewer has been told.
            setNotice({ text: listCutShort() });
            const more = await oneMore(queue, REST_MS);
            if (more) found = await findNext(more).catch(() => null);
        } else if (!together.host.participating && !cancelNext && hasNext) {
            setNotice({
                text: nextIsTitle
                    ? tr("Finding next title…")
                    : tr("Finding next episode…"),
            });
            try {
                found = (await nextPromise.current) ?? null;
            } catch {
                if (!nextRetry.current) {
                    nextRetry.current = true;
                    try {
                        found = await findNext();
                        setNext(found);
                        setNextState("ready");
                    } catch {
                        setNextState("failed");
                    }
                }
            }
        }
        if (
            !alive.current ||
            leaving.current ||
            endGeneration !== ended.generation
        )
            return;
        completionNext.current = found;
        if (!backgroundPlayAllowed() || pauseIntent.current) {
            lock(false);
            completionDeferred.current = true;
            setNotice({
                text: tr(
                    "Playback finished. Press Play to continue or return to details.",
                ),
            });
            return;
        }
        if ((reader || stillDue()) && found && !cancelNext) {
            lock(false);
            if (stillDue()) setWatchingPrompt(true);
            // The viewer chooses: Play now, Cancel, or the transport's Play,
            // which continues exactly as in the deferred case above.
            completionDeferred.current = true;
            setNext(found);
            setNotice({
                text: nextIsTitle
                    ? tr(
                          "Playback finished. Choose Play now for the next title.",
                      )
                    : tr(
                          "Playback finished. Choose Play now for the next episode.",
                      ),
            });
            return;
        }
        completionPick.current = undefined;
        if (!found) lock(false);
        await complete(found, false, true);
    }
    /** Whether what the player calls the end is a stream that broke off; the viewing has then failed where it stands. */
    const cutShort = useRef<() => boolean>(() => false);
    const physicalEndRef = useRef(physicalEnd);
    physicalEndRef.current = physicalEnd;
    // This cleanup runs before decoder cleanup on unmount, but not on a
    // request replacement—even if a newer request is pending while leaving.
    const decoderUnmounting = useRef(false);
    useLayoutEffect(() => {
        decoderUnmounting.current = false;
        return () => {
            decoderUnmounting.current = true;
        };
    }, []);
    // Dispose the native/MSE decoder before React detaches its video node.
    // In particular, WebKit can still own a paused final-frame presentation.
    useLayoutEffect(() => {
        const el = video.current!;
        // Each decoder reports its first Progress on its first clock update.
        periodicProgressAt.current = 0;
        let disposed = false,
            hls: Hls | undefined,
            current: Decision | undefined,
            hasPlayed = false,
            needsGesture = false,
            lastPlaybackClock = Number.NaN,
            playedClock = new PlayedClock(),
            finalFragmentBuffered = false,
            mediaDuration: number | undefined,
            /** The longest this stream has been said to be, in seconds: a player that loses its pieces shortens it. */
            longest = 0;
        let waitTimer: ReturnType<typeof setInterval> | undefined,
            /** Something of this source's picture or sound has arrived. */
            received = false,
            /** When something of it last did, and when the wait for more began (performance.now()). */
            receivedAt = 0,
            waitingAt = 0,
            /** A piece of a conversion has: its playlist isn't one. */
            pieceCame = false,
            /** hls.js asks for a piece and gets no answer. */
            lineLost = false,
            /** The browser gave up on the file (Firefox at once) while some of it was still to be watched. */
            playsOut = false,
            loadTimer: ReturnType<typeof setTimeout> | undefined,
            asking = false,
            askAt = 0;
        playbackFailed.current = false;
        sentTo.current = undefined;
        setError("");
        // Asked for again by the player itself: the wait goes on, and so does what is said of it.
        setNotice((value) =>
            startTries.current.waited && isWait(value) ? value : "preparing",
        );
        setBuffering(true);
        setDecision(undefined);
        setPlaybackReady(false);
        setReceived({});
        setVideoSize("");
        replacing.current = true;
        /**
         * PLAY-20: a conversion lists the whole title, so one that ends well before that lost its pieces or its
         * server, and Safari's own player reports it as the end. A file played as it is stalls or fails instead.
         */
        const brokeOffAt = (seconds: number) => {
            if (!current || current.method === "DirectPlay") return false;
            const whole = Math.max(
                    // The server lists the conversion from this length; the library's own can be out of date.
                    current.source.RunTimeTicks ?? 0,
                    ticks(longest),
                ),
                at = ticks(seconds);
            return brokeOff(at < whole, at, whole);
        };
        cutShort.current = () => {
            if (disposed || !brokeOffAt(el.currentTime)) return false;
            fail("lost");
            return true;
        };
        const lengthChanged = () => {
            if (plausibleDuration(el.duration))
                longest = Math.max(longest, el.duration);
        };
        const probe = elementProbe(el);
        const clearWaiting = () => {
            clearInterval(waitTimer);
            waitTimer = undefined;
        };
        // A stall or decoder error on the final buffered frame is the end of the media.
        // Only hls.js streams: direct play and native HLS end with the element's own
        // `ended` after the final frames (PLAY-02), and a seek into unbuffered media
        // near the end is not the end.
        function naturalEnd() {
            if (
                !hls ||
                !current ||
                el.seeking ||
                replacing.current ||
                pauseIntent.current
            )
                return false;
            const last = el.buffered.length - 1;
            if (
                !atNaturalEnd({
                    position: el.currentTime,
                    duration: fullDuration(),
                    bufferedEnd: last >= 0 ? el.buffered.end(last) : undefined,
                    finalBuffered: finalFragmentBuffered || !!hls.bufferedToEnd,
                })
            )
                return false;
            clearWaiting();
            setBuffering(false);
            setNotice("");
            pauseDecoder(el);
            void physicalEndRef.current();
            return true;
        }
        const rate = new ConvertedStreamRate(),
            line = new LineRate();
        qualityGuard.current.interrupt();
        let bufferedEnd = 0;
        /** Where the film that is loaded without a gap ends, in seconds. */
        function loadedTo() {
            for (let n = 0; n < el.buffered.length; n++)
                if (
                    el.buffered.start(n) <= el.currentTime + 0.05 &&
                    el.buffered.end(n) >= el.currentTime
                )
                    return el.buffered.end(n);
            return el.currentTime;
        }
        const ranOut = () => loadedTo() - el.currentTime < 0.5;
        /** PLAY-26: a piece of `bytes` is in; its bytes came over `ms`. */
        function pieceArrived(bytes: number, ms: number) {
            if (!current) return;
            const now = performance.now(),
                at = el.currentTime,
                before = bufferedEnd,
                estimate = line.sample(bytes, ms);
            bufferedEnd = loadedTo();
            if (
                !viewing.current.opened ||
                replacing.current ||
                pauseIntent.current ||
                el.seeking
            ) {
                qualityGuard.current.interrupt();
                rate.reset();
                return;
            }
            const stream =
                streamBitrate(current.method, current.source, current.url) ??
                rate.sample(
                    bytes,
                    bufferedEnd * 1000,
                    at * 1000,
                    now,
                    el.playbackRate,
                );
            if (
                preferences.autoAdjustQuality === false ||
                quality.current.overrideMbps !== null
            )
                return;
            const reduction = automaticQuality(
                estimate,
                stream,
                activeCap.current * 1_000_000,
            );
            if (
                !qualityGuard.current.reduces(
                    activeCap.current * 1_000_000,
                    {
                        estimate,
                        bytes,
                        nowMs: now,
                        bufferedMs: bufferedEnd * 1000,
                        aheadMs: Math.max(0, before - at) * 1000,
                        speed: el.playbackRate,
                    },
                    () => reduction.reroute,
                )
            )
                return;
            activeCap.current = reduction.cap / 1_000_000;
            setQualityMessage(reduction.notice ?? "");
            setLowering(true);
            change(
                desired.current.audio,
                desired.current.subtitle,
                viewing.current.position,
                true,
            );
        }
        function waiting() {
            if (disposed || pauseIntent.current || ended.current) return;
            if (lineLost && ranOut()) return fail(undefined, false, true);
            if (playsOut && ranOut()) {
                playsOut = false;
                return onError();
            }
            if (waitTimer || naturalEnd()) return;
            setBuffering(true);
            startWait();
        }
        waitsAgain.current = () => {
            if (reconnectTries.current) return;
            clearWaiting();
            waiting();
        };
        function startWait() {
            clearWaiting();
            const wait = new StartWait(startTries.current);
            // Nothing has come of a title still being negotiated, or of an original whose first
            // byte is on its way; or a later request for it has no answer yet, which the page only
            // knows from the silence. A conversion takes the server time of its own.
            const silent = () =>
                replacing.current &&
                current?.method !== "Transcode" &&
                (!received ||
                    (el.networkState === HTMLMediaElement.NETWORK_LOADING &&
                        loadedTo() - el.currentTime < 1 &&
                        performance.now() - receivedAt > UNANSWERED_MS));
            let last = performance.now(),
                nothing = silent(),
                loaded = loadedTo();
            waitingAt = last;
            waitTimer = setInterval(() => {
                if (disposed) return;
                if (ended.current) {
                    clearWaiting();
                    setBuffering(false);
                    return;
                }
                const now = performance.now(),
                    // Only an original says how far it is; a conversion is made while it is sent.
                    file = {
                        opened:
                            current?.method !== "DirectPlay" ||
                            el.readyState >= HTMLMediaElement.HAVE_METADATA,
                        short:
                            current?.method === "DirectPlay" &&
                            el.networkState ===
                                HTMLMediaElement.NETWORK_LOADING &&
                            loadedTo() - loaded < (now - last) / 1000,
                    },
                    wasSilent = nothing,
                    step = wait.tick(now - last, nothing, file);
                last = now;
                loaded = loadedTo();
                nothing = silent();
                if ("end" in step) return fail(step.end);
                askServer(now);
                if (
                    "convert" in step &&
                    current?.method === "DirectPlay" &&
                    replacing.current &&
                    // A lost connection says nothing about the file.
                    reconnectTries.current === 0 &&
                    !hasPlayed &&
                    !needsGesture &&
                    !pauseIntent.current &&
                    !desired.current.hls &&
                    (retries.current === 0 || startTries.current.waited)
                )
                    return fail(retries.current ? "slow" : undefined, true);
                if (step.notice)
                    setNotice(wasSilent ? "serverSilent" : "stillWaiting");
            }, 1000);
        }
        /**
         * PLAY-66: a browser can wait long and in silence for a server that is gone, or on a connection that died while
         * the computer slept. While the picture stands still, the server is asked itself.
         */
        function askServer(now: number) {
            if (
                asking ||
                !viewing.current.started ||
                pauseIntent.current ||
                ended.current
            )
                return;
            askAt ||= now + STALL_ASK_MS;
            // What still trickles in comes from a server that is there.
            if (now < askAt || now - receivedAt < STALL_ASK_MS) return;
            asking = true;
            void serverAnswers(ANSWER_MS).then((answered) => {
                asking = false;
                askAt = performance.now() + STALL_AGAIN_MS;
                if (disposed || !waitTimer || pauseIntent.current) return;
                if (
                    !answered ||
                    (current?.method === "DirectPlay" &&
                        !replacing.current &&
                        performance.now() - Math.max(receivedAt, waitingAt) >
                            SILENT_STREAM_MS)
                )
                    fail(undefined, false, true);
            });
        }
        function settleHeldEndpoint() {
            if (
                pausedAtPhysicalEnd.current &&
                !pauseIntent.current &&
                frameReady(el)
            )
                void physicalEndRef.current();
        }
        function update() {
            if (disposed || !current) return;
            if (replacing.current) {
                settleEndpoint();
                return;
            }
            settleHeldEndpoint();
            sample();
            setPaused(transportPaused());
            if (
                !viewing.current.started &&
                playedClock.look(
                    el.currentTime * 1000,
                    !el.paused &&
                        !el.seeking &&
                        pendingSeek.current === undefined &&
                        !pauseIntent.current,
                )
            )
                reportStart();
            const advanced = el.currentTime > lastPlaybackClock;
            lastPlaybackClock = el.currentTime;
            if (
                advanced &&
                !el.paused &&
                !el.seeking &&
                pendingSeek.current === undefined &&
                !pauseIntent.current &&
                el.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA
            ) {
                // Some engines send stalled without another playing event when
                // media data catches up. A moving decoder clock proves recovery.
                clearWaiting();
                askAt = 0;
                setBuffering(false);
                // It plays again: the next loss is a new one.
                if (
                    reconnectTries.current &&
                    Math.abs(el.currentTime - lostAt.current) >= 1
                )
                    reconnectTries.current = streamBreaks.current = 0;
                if (
                    pickedAt.current !== undefined &&
                    Math.abs(el.currentTime - pickedAt.current) >= 1
                )
                    keepPick();
                setNotice((value) =>
                    value === "stillWaiting" ||
                    value === "serverSilent" ||
                    value === "preparing"
                        ? ""
                        : value,
                );
            }
            if (Date.now() - periodicProgressAt.current >= 10000) {
                periodicProgressAt.current = Date.now();
                if (viewing.current.started) report("progress");
                // The browser wouldn't start it, or its tab was left: the conversion has to outlast the wait.
                else if (!playbackFailed.current)
                    void client.keepEncoding(current).catch(() => {});
            }
        }
        // Metadata establishes the item's logical duration. MSE endOfStream
        // may subsequently trim native duration to its last buffered packet.
        const fullDuration = () =>
            mediaDuration ??
            (plausibleDuration(el.duration) ? el.duration : duration);
        const logicalStart = () => {
            const end = fullDuration();
            return end > 0 ? Math.min(request.position, end) : request.position;
        };
        const atLogicalEnd = () =>
            fullDuration() > 0 && request.position >= fullDuration() - 0.001;
        const decoderStart = () => {
            // HLS has an exclusive physical endpoint. Keep the bounded logical
            // target while decoding its last available frame, including a stale
            // resume position beyond the authoritative duration.
            if (!atLogicalEnd()) return logicalStart();
            // A packet's end is not a presentation timestamp. A 1ms inset can
            // leave WebKit seeking forever even with HAVE_ENOUGH_DATA; keep a
            // small frame window inside the buffer, while reports retain EOF.
            // The final encoded A/V intersection can end before the playlist's
            // declared duration. For MSE use the completed final fragment; native
            // HLS exposes no completion flag and can stay NETWORK_LOADING while
            // seeking beyond its final packet, so require its bounded tail below.
            return decoderPositionBeforeEnd(
                el,
                fullDuration(),
                finalFragmentBuffered || !!hls?.bufferedToEnd || !hls,
            );
        };
        /** The file stops before the place it was asked for: tried once more as a conversion, never "watched". */
        function cutOff() {
            if (
                !replacing.current ||
                desired.current.revision !== request.revision ||
                !(el.ended || atLogicalEnd()) ||
                !endedEarly(
                    !replacing.current,
                    ticks(request.position),
                    current?.source.RunTimeTicks ?? item.RunTimeTicks,
                )
            )
                return false;
            fail(undefined, false, viewing.current.started);
            return true;
        }
        function settleEndpoint() {
            if (
                disposed ||
                !current ||
                !replacing.current ||
                desired.current.revision !== request.revision ||
                !atLogicalEnd()
            )
                return;
            const target = decoderStart();
            if (Math.abs(el.currentTime - target) >= 0.0005)
                try {
                    el.currentTime = target;
                } catch {}
            publishReady();
        }
        function publishReady() {
            if (!current || disposed || !replacing.current) return false;
            if (desired.current.revision !== request.revision) {
                setRequest({ ...desired.current });
                return false;
            }
            // Metadata is not an acknowledgement of a requested seek. All
            // browser engines must actually reach the full-timeline target.
            if (
                !frameReady(el) ||
                !arrivedAt(el, decoderStart(), seekAskedAt.current)
            )
                return false;
            if (cutOff()) return false;
            if (!backgroundPlayAllowed()) pauseIntent.current = true;
            replacing.current = false;
            decoderReady(el);
            setReconnecting(false);
            setLowering(false);
            if (pendingSeek.current === request.position)
                pendingSeek.current = undefined;
            pausedAtPhysicalEnd.current = atLogicalEnd();
            if (pausedAtPhysicalEnd.current) {
                viewing.current.position = logicalStart();
                setPosition(viewing.current.position);
            }
            releaseTrackCommands();
            clearWaiting();
            setBuffering(false);
            setNotice("");
            if (!pausedAtPhysicalEnd.current) sample();
            if (pauseIntent.current) pauseDecoder(el);
            setPaused(transportPaused());
            viewing.current.opened = true;
            if (viewing.current.started) report("progress");
            else periodicProgressAt.current = Date.now();
            // A foreground Play may have arrived after metadata while this
            // request still awaited actual readiness. Apply the latest intent
            // at acknowledgement rather than losing it behind replacement.
            if (!pauseIntent.current) {
                if (pausedAtPhysicalEnd.current) {
                    pauseDecoder(el);
                    void physicalEndRef.current();
                } else if (el.paused)
                    playMedia(el, () => {
                        if (
                            disposed ||
                            desired.current.revision !== request.revision ||
                            pauseIntent.current
                        )
                            return;
                        if (document.hidden) latchStop("browser-play-rejected");
                        pauseIntent.current = true;
                        setPaused(true);
                        setNotice("pressPlay");
                    });
            }
            return true;
        }
        function playing() {
            // A stream that was given up can still say it plays: nothing started.
            if (!current || disposed || playbackFailed.current) return;
            // A latch without a following pause event must not swallow a later one.
            if (latchPauseReported.current === el)
                latchPauseReported.current = undefined;
            if (!backgroundPlayAllowed()) pauseIntent.current = true;
            if (desired.current.revision !== request.revision) {
                setRequest({ ...desired.current });
                return;
            }
            hasPlayed = true;
            if (replacing.current) {
                if (!publishReady() && pauseIntent.current) pauseDecoder(el);
                return;
            }
            releaseTrackCommands();
            clearWaiting();
            setBuffering(false);
            setNotice("");
            if (
                pendingSeek.current !== undefined &&
                arrivedAt(el, pendingSeek.current, seekAskedAt.current)
            )
                pendingSeek.current = undefined;
            if (pauseIntent.current) pauseDecoder(el);
            setPaused(transportPaused());
            viewing.current.opened = true;
            report("progress");
        }
        function pause() {
            const owned = ownPauses.current.get(el) ?? 0;
            if (owned) ownPauses.current.set(el, owned - 1);
            if (disposed || !current) return;
            qualityGuard.current.interrupt();
            rate.reset();
            if (!owned && document.hidden && !el.ended && !pauseIntent.current)
                latchStop("browser-pause");
            if (latchPauseReported.current === el) {
                // latchStop sampled, paused the UI and reported this stop. Of
                // update(), only the clock baseline remains (its recovery
                // branch requires a playing decoder).
                latchPauseReported.current = undefined;
                if (!replacing.current) lastPlaybackClock = el.currentTime;
                return;
            }
            if (replacing.current) return;
            if (!owned && !el.ended) pauseIntent.current = true;
            // This handler reports below; update() must not add its periodic one.
            periodicProgressAt.current = Date.now();
            update();
            if (!el.ended) {
                setPaused(transportPaused());
                if (pauseIntent.current) setControls(true);
                report("progress");
            }
        }
        /** PLAY-02: a start that came to nothing is tried another way first; `StartTries` says which. */
        function startOver(end: "Silent" | "Cut" | "Slow" | "Broke") {
            // It has played, or waits for the viewer's own press.
            if (
                viewing.current.started ||
                hasPlayed ||
                needsGesture ||
                reconnectTries.current
            )
                return false;
            const conversion = current
                    ? current.method !== "DirectPlay"
                    : request.hls,
                next = startTries.current.next(
                    conversion ? "Conversion" : "Original",
                    end,
                    conversion && hls ? pieceCame : received,
                );
            if (next !== "Again" && next !== "Original") return false;
            console.info(
                // Not shown: playback diagnostic log.
                `PictureshowPlayback start-again item=${item.Id} ${conversion ? "conversion" : "original"}=${end} next=${next}`,
            );
            // Its late words are no news any more.
            disposed = true;
            clearWaiting();
            clearTimeout(loadTimer);
            hls?.stopLoad();
            if (next === "Original") converted.current = undefined;
            replacing.current = false;
            change(
                desired.current.audio,
                desired.current.subtitle,
                viewing.current.position,
                next === "Original" ? false : desired.current.hls,
            );
            return true;
        }
        function fail(
            terminal?: "silent" | "cut" | "slow" | "lost",
            late = false,
            network = false,
            /** The server answered, with a no: asking again won't change that. */
            refused = false,
            /** The line ended by itself. */
            cut = false,
        ) {
            if (disposed || leaving.current) return;
            if (terminal !== "lost" && naturalEnd()) return;
            // It played, and then nothing more came.
            const stopped =
                viewing.current.started &&
                !ended.current &&
                (!!terminal || network);
            const lost = stopped && !refused;
            if (
                lost &&
                ++streamBreaks.current <= STREAM_BREAKS &&
                reconnect()
            ) {
                // This decoder has had its turn; its last picture stays until the next one is asked for.
                disposed = true;
                clearWaiting();
                clearTimeout(loadTimer);
                hls?.stopLoad();
                return;
            }
            pendingPanel.current = undefined;
            setPanel(undefined);
            sample();
            clearWaiting();
            if (
                startOver(
                    terminal === "silent" || terminal === "cut"
                        ? "Silent"
                        : terminal || late
                          ? "Slow"
                          : cut
                            ? "Cut"
                            : "Broke",
                )
            )
                return;
            if (
                (lost ? streamBreaks.current > STREAM_BREAKS : !terminal) &&
                current?.method === "DirectPlay" &&
                !desired.current.hls &&
                retries.current++ === 0
            ) {
                setNotice("compatible");
                converted.current = late ? "late" : "failed";
                replacing.current = false;
                change(
                    desired.current.audio,
                    desired.current.subtitle,
                    viewing.current.position,
                    true,
                );
                return;
            }
            playbackFailed.current = true;
            wantsServer.current = !!terminal || network;
            releaseTrackCommands();
            pendingPanel.current = undefined;
            setPanel(undefined);
            setBuffering(false);
            setReconnecting(false);
            setLowering(false);
            replacing.current = false;
            setControls(true);
            // Nothing plays after a failure; never label the button Pause.
            pauseDecoder(el);
            setPaused(true);
            setError(
                stopped
                    ? waitMessages.stoppedLoading
                    : terminal === "silent"
                      ? waitMessages.serverNeverSent
                      : terminal === "cut"
                        ? waitMessages.serverStoppedSending
                        : terminal
                          ? tr(
                                "Playback is taking too long to start. Try again, or go back.",
                            )
                          : tr(
                                "Playback could not continue. Try again, or go back.",
                            ),
            );
        }
        function metadata() {
            arrived();
            if (!current || disposed) return;
            if (desired.current.revision !== request.revision) {
                setRequest({ ...desired.current });
                return;
            }
            // Asked for again, and the list still stops at the place the film broke off: there is nothing there to seek to.
            if (
                viewing.current.started &&
                plausibleDuration(el.duration) &&
                request.position >= el.duration - 0.5 &&
                brokeOffAt(el.duration)
            )
                return fail("lost");
            // Native HLS and direct playback use the same full-media timeline.
            // hls.js also receives this target as startPosition before loading.
            const target = decoderStart();
            seekAskedAt.current = performance.now();
            if (Math.abs(el.currentTime - target) >= 0.0005)
                try {
                    el.currentTime = target;
                } catch {}
            applyCaptions();
            if (plausibleDuration(el.duration)) {
                mediaDuration = el.duration;
                lengthChanged();
                // A list that stops short says nothing of the title's length, and nothing follows its last piece.
                if (!brokeOffAt(mediaDuration)) setDuration(mediaDuration);
            }
            if (!backgroundPlayAllowed()) pauseIntent.current = true;
            if (pauseIntent.current) {
                pauseDecoder(el);
                setPaused(true);
                publishReady();
            } else
                playMedia(el, () => {
                    needsGesture = true;
                    if (document.hidden) latchStop("browser-play-rejected");
                    pauseIntent.current = true;
                    setPaused(true);
                    publishReady();
                    setNotice("pressPlay");
                });
        }
        const onError = () => {
            const network = el.error?.code === MediaError.MEDIA_ERR_NETWORK;
            if (disposed || naturalEnd()) return;
            if (
                !current ||
                (!viewing.current.started &&
                    (received || current.method !== "DirectPlay"))
            )
                return fail(undefined, false, network);
            // What is loaded plays on; `timer` sees it run out.
            if (network && !el.paused && !el.seeking && !ranOut()) {
                playsOut = true;
                return;
            }
            // The browser doesn't say whether the server refused or was gone, and can blame the file for either.
            clearWaiting();
            void streamAnswer(current).then((answer) =>
                fail(
                    // Nothing of the film has come: a server that isn't there says nothing about the file.
                    answer === "none" && !viewing.current.started
                        ? "silent"
                        : undefined,
                    false,
                    network || answer === "none" || answer === "cut",
                    answer === "refused",
                    answer === "cut",
                ),
            );
        };
        // Browsers send `progress` only once some of the source has come.
        const arrived = () => {
            received = true;
            receivedAt = performance.now();
        };
        const onEnd = () => {
            // A file that was given up, or is being asked for again, can still say it ended: nothing of it was watched.
            if (
                disposed ||
                playbackFailed.current ||
                (!viewing.current.started &&
                    desired.current.revision !== request.revision)
            )
                return;
            if (!cutOff()) void physicalEndRef.current();
        };
        // Safari's engine now and then never finishes a jump, though it holds the picture for it: hls.js's own
        // little one past a file's empty first moment left about one start in seven standing.
        let jumpedAt = Number.NaN,
            // When the first piece since that jump came in.
            landedAt = Number.NaN;
        const seeking = () => {
            lastPlaybackClock = Number.NaN;
            jumpedAt = performance.now();
            landedAt = Number.NaN;
        };
        const freeJump = () => {
            const at = el.currentTime,
                now = performance.now();
            if (!el.seeking || now - jumpedAt < 1500) return;
            for (let i = 0; i < el.buffered.length; i++) {
                const from = el.buffered.start(i),
                    to = el.buffered.end(i);
                if (to <= at + 1) continue;
                if (from <= at) {
                    if (el.readyState >= HTMLMediaElement.HAVE_FUTURE_DATA)
                        el.currentTime = at + 0.02;
                } else if (
                    now - landedAt >= 1500 &&
                    from - at <= LATE_PICTURE_S &&
                    // As long as the way is, so that it still counts as arrived.
                    now - seekAskedAt.current >= (from - at) * 1000
                )
                    // The server began the picture later than its list says, and what was asked for is all here:
                    // nothing more comes for this place. hls.js itself passes over two seconds at most.
                    el.currentTime = from + 0.05;
                return;
            }
        };
        /** Safari can lose a jump that comes while another is under way, and stays at the one before: it is sent once more. */
        const lostJump = () => {
            const to = sentTo.current;
            if (
                to === undefined ||
                replacing.current ||
                el.seeking ||
                performance.now() - seekAskedAt.current < 400
            )
                return;
            sentTo.current = undefined;
            if (!el.ended && !arrivedAt(el, to, seekAskedAt.current))
                el.currentTime = to;
        };
        const seeked = () => {
            lastPlaybackClock = el.currentTime;
            if (disposed) return;
            if (replacing.current) {
                publishReady();
                return;
            }
            if (
                current &&
                (pausedAtPhysicalEnd.current ||
                    arrivedAt(
                        el,
                        pendingSeek.current ?? el.currentTime,
                        seekAskedAt.current,
                    ))
            ) {
                pendingSeek.current = undefined;
                sample();
            }
            settleHeldEndpoint();
        };
        el.addEventListener("seeking", seeking);
        el.addEventListener("seeked", seeked);
        el.addEventListener("durationchange", lengthChanged);
        el.addEventListener("loadedmetadata", metadata);
        el.addEventListener("loadeddata", publishReady);
        el.addEventListener("canplay", publishReady);
        el.addEventListener("progress", arrived);
        el.addEventListener("progress", settleEndpoint);
        el.addEventListener("suspend", settleEndpoint);
        el.addEventListener("timeupdate", update);
        el.addEventListener("playing", playing);
        el.addEventListener("pause", pause);
        el.addEventListener("ended", onEnd);
        el.addEventListener("error", onError);
        el.addEventListener("waiting", waiting);
        el.addEventListener("stalled", waiting);
        let stoodAt = Number.NaN;
        const timer = setInterval(() => {
            update();
            lostJump();
            freeJump();
            // Not every browser says that it ran out of film.
            if (
                current &&
                !replacing.current &&
                !el.paused &&
                (el.currentTime === stoodAt || playsOut) &&
                ranOut()
            )
                waiting();
            stoodAt = el.currentTime;
        }, 1000);
        waiting();
        const asked = performance.now();
        void (async () => {
            await cleanup.current;
            // However often it was asked for: until the server has said how the title plays.
            const opening =
                !viewing.current.decision && item.Type === "Episode";
            const history = opening
                ? loadTrackHistory(client, item).catch(() => [])
                : undefined;
            const detail = await client.detail(item.Id);
            settleStop(client, item.Id, detail.UserData);
            if (!placeRead.current) keeper.opened(detail.UserData);
            placeRead.current = true;
            // PLAY-65: what was picked on the title's page opens, from wherever it is played.
            const known = Math.floor(start * 1e7),
                unsaved = resume ? unsavedTicks(client, item.Id) : undefined,
                place = resume
                    ? resumeTicks(
                          client,
                          item.Id,
                          known,
                          detail.UserData?.PlaybackPositionTicks,
                      ) ||
                      // Another version can have a place where the title itself has none.
                      (unsaved === undefined &&
                      (detail.MediaSources?.length ?? 0) > 1
                          ? known
                          : 0)
                    : known;
            const opens = choiceRead.current
                ? undefined
                : await chosenOpening(client, detail, place, known);
            if (disposed || leaving.current) return;
            choiceRead.current = true;
            if (unplaced.current && !together.host.participating) {
                const at = openAt((unsaved ?? opens?.ticks ?? place) / 1e7);
                request.position = desired.current.position = at;
                viewing.current.position = at;
                setPosition(at);
            }
            unplaced.current = false;
            showTrailers();
            if (opens) {
                const { source: sourceId, choice: chosen } = opens,
                    picks = {
                        sourceId,
                        ...(chosen && {
                            audio: chosen.audio ?? undefined,
                            subtitle: chosen.subtitle ?? undefined,
                        }),
                    };
                Object.assign(request, picks);
                // A seek while this was read asks again, for the same file and tracks.
                Object.assign(desired.current, picks);
                if (
                    !resume &&
                    desired.current.revision === 0 &&
                    !together.host.participating
                ) {
                    request.position = openAt(opens.ticks / 1e7);
                    viewing.current.position = request.position;
                    setPosition(request.position);
                }
                if (chosen) {
                    ownChoice.current = chosen;
                    // Only what the viewer changed is theirs; the rest plays the same and stays out of the server's memory.
                    trackOrigins.current = {
                        audio: !!chosen.picked?.audio,
                        subtitle: !!chosen.picked?.subtitle,
                    };
                }
            }
            const source =
                detail.MediaSources?.find((s) => s.Id === request.sourceId) ??
                detail.MediaSources?.[0];
            const sameSource =
                !request.sourceId || source?.Id === request.sourceId;
            let preparedAudio =
                sameSource && request.audio != null && request.audio >= 0
                    ? request.audio
                    : undefined;
            let preparedSubtitle = sameSource
                ? desired.current.subtitle
                : undefined;
            if (!sameSource) {
                trackOrigins.current = { audio: false, subtitle: false };
                desired.current.audio = undefined;
                desired.current.subtitle = undefined;
            }
            // No standard browser API exposes the viewer's OS caption language.
            // Automatic opening therefore leaves selection to user-scoped PlaybackInfo,
            // whose valid default (including remembered Off) is authoritative. Only
            // explicit in-viewing choices are pinned to this source.
            let d = await client.prepare(
                detail,
                probe,
                request.position,
                preparedAudio,
                preparedSubtitle,
                request.hls ||
                    (location.protocol === "https:" &&
                        !!localAddressSpace(client.server.url)),
                activeCap.current,
                source?.Id,
                preferences.subtitleBurnIn,
                conversions,
            );
            if (disposed || leaving.current) {
                await client.stopEncoding(d);
                return;
            }
            if (
                history &&
                !ownChoice.current &&
                desired.current.revision === request.revision
            ) {
                const input = await Promise.race([
                    Promise.all([history, viewerRead.current]),
                    new Promise<undefined>((resolve) =>
                        setTimeout(resolve, 1000),
                    ),
                ]);
                if (
                    input &&
                    !disposed &&
                    !leaving.current &&
                    desired.current.revision === request.revision
                ) {
                    const choice = chooseForViewer(
                        input[0],
                        d.source,
                        input[1],
                    );
                    if (choice.audio !== null || choice.subtitle !== null) {
                        // The server may reject an index that disappeared since the first read.
                        // Keep the already playable decision unless the mapped source is still valid.
                        const selected = await client
                            .prepare(
                                { ...detail, MediaSources: [d.source] },
                                probe,
                                request.position,
                                choice.audio ?? undefined,
                                choice.subtitle ?? undefined,
                                request.hls ||
                                    (location.protocol === "https:" &&
                                        !!localAddressSpace(client.server.url)),
                                activeCap.current,
                                d.source.Id,
                                preferences.subtitleBurnIn,
                                conversions,
                            )
                            .catch(() => undefined);
                        if (
                            selected &&
                            selected.source.Id === d.source.Id &&
                            (choice.audio === null ||
                                selected.source.MediaStreams?.some(
                                    (s) =>
                                        s.Type === "Audio" &&
                                        s.Index === choice.audio,
                                )) &&
                            (choice.subtitle === null ||
                                choice.subtitle < 0 ||
                                selected.source.MediaStreams?.some(
                                    (s) =>
                                        s.Type === "Subtitle" &&
                                        s.Index === choice.subtitle,
                                ))
                        ) {
                            if (selected.playSessionId !== d.playSessionId)
                                await client.stopEncoding(d).catch(() => {});
                            d = selected;
                            preparedAudio = choice.audio ?? undefined;
                            preparedSubtitle = choice.subtitle ?? undefined;
                            desired.current.audio = preparedAudio;
                            desired.current.subtitle = preparedSubtitle;
                            trackOrigins.current = {
                                audio: choice.audio !== null,
                                subtitle:
                                    choice.subtitle !== null &&
                                    !choice.subtitleComputed,
                            };
                        } else if (
                            selected &&
                            selected.playSessionId !== d.playSessionId
                        ) {
                            await client.stopEncoding(selected).catch(() => {});
                        }
                    }
                }
                if (disposed || leaving.current) {
                    await client.stopEncoding(d);
                    return;
                }
            }
            current = d;
            if (desired.current.revision !== request.revision) {
                await client.stopEncoding(d);
                setRequest({ ...desired.current });
                return;
            }
            viewing.current.decision = d;
            viewing.current.position = logicalStart();
            setPosition(viewing.current.position);
            viewing.current.audio = audioTrackIndex(
                d.source.MediaStreams ?? [],
                trackOrigins.current.audio
                    ? desired.current.audio
                    : preparedAudio,
                d.source.DefaultAudioStreamIndex,
            );
            viewing.current.subtitle =
                (trackOrigins.current.subtitle
                    ? desired.current.subtitle
                    : preparedSubtitle) ??
                d.source.DefaultSubtitleStreamIndex ??
                -1;
            // Playback intent survives decoder changes independently of report provenance.
            desired.current.audio = viewing.current.audio;
            desired.current.subtitle ??= viewing.current.subtitle;
            desired.current.sourceId = d.source.Id;
            console.info(
                // Not shown: playback diagnostic log.
                `PictureshowPlayback subtitle-select item=${item.Id} session=${d.playSessionId ?? "none"} stream=${viewing.current.subtitle < 0 ? "off" : viewing.current.subtitle} paused=${pauseIntent.current} positionMs=${Math.floor(viewing.current.position * 1000)} selection=${++subtitleSelection.current}`,
            );
            setDecision(d);
            // The wait for the picture begins when its source opens.
            received = false;
            if (waitTimer) startWait();
            if (
                d.method === "DirectPlay" ||
                (nativeHlsHere(el) &&
                    !(
                        location.protocol === "https:" &&
                        localAddressSpace(d.url)
                    ))
            ) {
                el.src = d.url;
                el.load();
            } else {
                const { default: Hls, FetchLoader } = await import("hls.js");
                if (disposed) return;
                if (!Hls.isSupported())
                    throw new Error(
                        tr(
                            "This browser has no supported HLS playback engine.",
                        ),
                    );
                // Drop a closed playlist's sub-frame final segment (see hls-end.ts).
                class PlaylistLoader extends FetchLoader {
                    load(
                        ...[context, config, callbacks]: Parameters<
                            InstanceType<typeof FetchLoader>["load"]
                        >
                    ) {
                        const onSuccess = callbacks.onSuccess;
                        super.load(context, config, {
                            ...callbacks,
                            onSuccess(response, stats, ctx, details) {
                                if (typeof response.data === "string")
                                    response.data = trimSubFrameTail(
                                        response.data,
                                    );
                                onSuccess(response, stats, ctx, details);
                            },
                        });
                    }
                }
                hls = new Hls({
                    startPosition: decoderStart(),
                    loader: FetchLoader,
                    pLoader: PlaylistLoader as unknown as HlsConfig["pLoader"],
                    fetchSetup(context, init) {
                        return guardedMediaRequest(
                            client.account!,
                            context.url,
                            init,
                        );
                    },
                });
                hls.on(Hls.Events.FRAG_LOADED, () => {
                    pieceCame = true;
                });
                hls.on(Hls.Events.FRAG_BUFFERED, (_event, data) => {
                    if (disposed) return;
                    lineLost = false;
                    if (el.seeking && Number.isNaN(landedAt))
                        landedAt = performance.now();
                    const { loaded, loading } = data.frag.stats;
                    if (data.frag.type === "main" && loaded > 0)
                        pieceArrived(loaded, loading.end - loading.first);
                    if (data.frag.endList) {
                        finalFragmentBuffered = true;
                        settleEndpoint();
                    }
                });
                hls.on(Hls.Events.BUFFERED_TO_END, () => {
                    finalFragmentBuffered = true;
                    settleEndpoint();
                });
                // Codecs the demuxer found in the received stream, not the server's metadata.
                hls.on(Hls.Events.BUFFER_CODECS, (_event, data) => {
                    const codecs = [
                        data.video?.codec,
                        data.audio?.codec,
                        ...(data.audiovideo?.codec?.split(",") ?? []),
                    ]
                        .filter((c): c is string => !!c)
                        .map((c) => c.trim());
                    const audioCodec = (c: string) =>
                        /^(mp4a|ac-3|ec-3|opus|flac|mp3)/i.test(c);
                    if (!disposed)
                        setReceived({
                            video: codecs.find((c) => !audioCodec(c)),
                            audio: codecs.find(audioCodec),
                        });
                });
                hls.on(Hls.Events.ERROR, (_event, data) => {
                    if (disposed) return;
                    const lost =
                        /Load(Error|TimeOut)$/.test(data.details) &&
                        unanswered(true, data.response?.code || null);
                    if (lost && viewing.current.started) {
                        lineLost = true;
                        // What is loaded plays on, and the next piece is asked for meanwhile.
                        if (!ranOut()) {
                            if (data.fatal) {
                                clearTimeout(loadTimer);
                                loadTimer = setTimeout(
                                    () => !disposed && hls?.startLoad(),
                                    STALL_ASK_MS,
                                );
                            }
                            return;
                        }
                        if (!pauseIntent.current)
                            return fail(undefined, false, true);
                    }
                    if (data.fatal)
                        fail(
                            undefined,
                            false,
                            data.type === Hls.ErrorTypes.NETWORK_ERROR,
                            !lost,
                        );
                });
                hls.loadSource(d.url);
                hls.attachMedia(el);
            }
        })().catch((e) => {
            if (!disposed) {
                // It waited long for a server that never said how the title is to be played.
                if (
                    noAnswer(e) &&
                    performance.now() - asked > 20_000 &&
                    startOver("Silent")
                )
                    return;
                if (noAnswer(e) && reconnect(performance.now() - asked)) {
                    disposed = true;
                    clearWaiting();
                    return;
                }
                playbackFailed.current = true;
                wantsServer.current = noAnswer(e);
                releaseTrackCommands();
                pendingPanel.current = undefined;
                setPanel(undefined);
                clearWaiting();
                replacing.current = false;
                setBuffering(false);
                setReconnecting(false);
                setLowering(false);
                setControls(true);
                setPaused(true);
                setError(
                    noAnswer(e)
                        ? errorCopy.network
                        : e instanceof Error
                          ? e.message
                          : tr(
                                "Playback could not continue. Try again, or go back.",
                            ),
                );
                if (e instanceof ClientError && e.kind === "EXPIRED")
                    onExpired(e);
            }
        });
        return () => {
            // Preserve the last full-media position before decoder reset, also
            // for navigation whose final Stop runs in passive cleanup later.
            sample();
            disposed = true;
            clearInterval(timer);
            clearTimeout(loadTimer);
            clearWaiting();
            el.removeEventListener("seeking", seeking);
            el.removeEventListener("seeked", seeked);
            el.removeEventListener("durationchange", lengthChanged);
            el.removeEventListener("loadedmetadata", metadata);
            el.removeEventListener("loadeddata", publishReady);
            el.removeEventListener("canplay", publishReady);
            el.removeEventListener("progress", arrived);
            el.removeEventListener("progress", settleEndpoint);
            el.removeEventListener("suspend", settleEndpoint);
            el.removeEventListener("timeupdate", update);
            el.removeEventListener("playing", playing);
            el.removeEventListener("pause", pause);
            el.removeEventListener("ended", onEnd);
            el.removeEventListener("error", onError);
            el.removeEventListener("waiting", waiting);
            el.removeEventListener("stalled", waiting);
            pauseDecoder(el);
            if (hls) disposeHlsDecoder(hls, el, !decoderUnmounting.current);
            else {
                el.removeAttribute("src");
                if (el.isConnected) el.load();
            }
            if (current)
                cleanup.current = cleanup.current
                    .catch(() => {})
                    .then(() => client.stopEncoding(current!))
                    .catch(() => {});
        };
    }, [request]);
    const subtitleSource = activeSource?.Id;
    // The sideload always requests full authored time. Conversion is independent of A/V and its stall budget.
    const subtitleUrl =
        subtitleSource && textSubtitle
            ? `Videos/${encode(item.Id)}/${encode(subtitleSource)}/Subtitles/${subtitleIndex}/0/Stream.vtt?copyTimestamps=false&addVttTimeMap=false`
            : undefined;
    const [subtitleBlob, setSubtitleBlob] = useState<string>();
    const subtitleCache = useRef(new Map<string, string>());
    const loadedCaption = useRef<
        { index: number; selection: number; source: string } | undefined
    >(undefined);
    const cueReceipts = useRef(new Set<string>());
    const retrySubtitle = useRef<(() => void) | undefined>(undefined);
    useEffect(() => {
        const asked = performance.now();
        let live = true,
            said = false,
            timer: ReturnType<typeof setTimeout> | undefined,
            quiet: ReturnType<typeof setTimeout> | undefined,
            controller: AbortController | undefined;
        setSubtitleBlob(undefined);
        const settled = () =>
            setNotice((value) => (value === "subtitlesMissing" ? "" : value));
        settled();
        retrySubtitle.current = undefined;
        if (!subtitleUrl) return;
        const origin = {
            index: subtitleIndex,
            selection: subtitleSelection.current,
            source: subtitleSource!,
        };
        let attempts = 0;
        const publish = (object: string) => {
            if (live) {
                loadedCaption.current = origin;
                setSubtitleBlob(object);
                if (trackOrigins.current.subtitle && !replacing.current)
                    report("progress");
            }
        };
        const failed = () => {
            if (!live) return;
            // Said once, over a title that plays on. The file is still asked for: a long film's can take minutes to make.
            if (
                !said &&
                !replacing.current &&
                (attempts > 1 || performance.now() - asked > 5000)
            ) {
                said = true;
                setNotice("subtitlesMissing");
                quiet = setTimeout(settled, 6000);
            }
            clearTimeout(timer);
            timer = setTimeout(
                load,
                externalSubtitleRetryDelay(Math.max(1, attempts)),
            );
        };
        const load = async () => {
            attempts++;
            controller = new AbortController();
            const timeout = setTimeout(() => controller?.abort(), 30000);
            try {
                const response = await fetchMedia(
                    client.account!,
                    subtitleUrl,
                    { signal: controller.signal },
                );
                const reader = response.body?.getReader();
                const chunks: Uint8Array[] = [];
                let size = 0;
                // Not shown: internal subtitle fetch error.
                if (!reader) throw new Error("Empty captions");
                for (;;) {
                    const part = await reader.read();
                    if (part.done) break;
                    size += part.value.byteLength;
                    if (size > 16 * 1024 * 1024) {
                        await reader.cancel();
                        // Not shown: internal subtitle fetch error.
                        throw new Error("Caption limit");
                    }
                    chunks.push(part.value);
                }
                const text = new TextDecoder().decode(
                    new Uint8Array(
                        await new Blob(chunks as BlobPart[]).arrayBuffer(),
                    ),
                );
                if (!validSubtitleText(text))
                    // Not shown: internal subtitle fetch error.
                    throw new Error("Malformed captions");
                if (!live) return;
                const object = URL.createObjectURL(
                    new Blob([text], { type: "text/vtt" }),
                );
                subtitleCache.current.set(subtitleUrl, object);
                console.info(
                    // Not shown: playback diagnostic log.
                    `PictureshowPlayback subtitle-loaded item=${item.Id} session=${viewing.current.decision?.playSessionId ?? "none"} stream=${origin.index} attempts=${attempts}`,
                );
                publish(object);
                settled();
            } catch {
                failed();
            } finally {
                clearTimeout(timeout);
            }
        };
        retrySubtitle.current = () => {
            const cached = subtitleCache.current.get(subtitleUrl);
            if (cached) URL.revokeObjectURL(cached);
            subtitleCache.current.delete(subtitleUrl);
            setSubtitleBlob(undefined);
            failed();
        };
        const cached = subtitleCache.current.get(subtitleUrl);
        if (cached) publish(cached);
        else void load();
        return () => {
            live = false;
            clearTimeout(timer);
            clearTimeout(quiet);
            controller?.abort();
        };
    }, [subtitleUrl]);
    useEffect(
        () => () => {
            for (const url of subtitleCache.current.values())
                URL.revokeObjectURL(url);
            subtitleCache.current.clear();
        },
        [],
    );
    function applyCaptions() {
        const track = video.current?.textTracks[0];
        if (!track) return;
        track.mode = "showing";
        const attached = new Set(Array.from(track.cues ?? []));
        let originals = trackCueSets.current.get(track);
        if (!originals) {
            originals = new Set();
            trackCueSets.current.set(track, originals);
        }
        // Retain full-file originals even when a cue is outside the decoder's
        // nonnegative timeline: a later subtitle delay or seek can restore it.
        for (const cue of attached) {
            originals.add(cue);
            if (!cues.current.has(cue))
                cues.current.set(cue, {
                    start: cue.startTime,
                    end: cue.endTime,
                    ...(cue instanceof VTTCue
                        ? { line: cue.line, snap: cue.snapToLines }
                        : {}),
                });
        }
        const authoredStarts = new Set(
            Array.from(originals, (cue) => cues.current.get(cue)!.start),
        );
        for (const cue of originals) {
            const source = cues.current.get(cue)!;
            const start = source.start + delayRef.current / 1000;
            let end = source.end + delayRef.current / 1000;
            // Chrome can keep both touching intervals active at an exact paused
            // boundary. Give that boundary to the arriving cue, preserving truly
            // overlapping authored intervals and immutable full-file times.
            if (authoredStarts.has(source.end))
                end -= Math.min(0.001, (source.end - source.start) / 2);
            if (end <= 0) {
                if (attached.has(cue)) track.removeCue(cue);
                continue;
            }
            cue.startTime = start;
            cue.endTime = Math.max(start + 0.000001, end);
            if (!attached.has(cue)) track.addCue(cue);
            if (cue instanceof VTTCue) {
                const override = preferences.subtitleStyle?.position;
                const line =
                    override === "Top"
                        ? 5
                        : override === "Middle"
                          ? 47
                          : override === "Bottom"
                            ? 90
                            : null;
                if (line !== null) {
                    cue.snapToLines = false;
                    cue.line = Math.min(line, safeCaptionLine.current ?? 100);
                    continue;
                }
                cue.snapToLines =
                    safeCaptionLine.current === null
                        ? (source.snap ?? true)
                        : false;
                cue.line =
                    safeCaptionLine.current === null
                        ? (source.line ?? "auto")
                        : safeCaptionLine.current;
            }
        }
        const origin = loadedCaption.current;
        if (origin && track.cues?.length) {
            const key = `${origin.source}:${origin.index}:${origin.selection}`;
            if (!cueReceipts.current.has(key)) {
                cueReceipts.current.add(key);
                const first =
                    cues.current.get(track.cues[0])?.start ??
                    track.cues[0].startTime;
                console.info(
                    // Not shown: playback diagnostic log.
                    `PictureshowPlayback subtitle-cues item=${item.Id} session=${viewing.current.decision?.playSessionId ?? "none"} stream=${origin.index} firstCueAtMs=${Math.floor(first * 1000)} selection=${origin.selection}`,
                );
            }
        }
    }
    useEffect(() => {
        delayRef.current = subtitleDelay;
        applyCaptions();
    }, [
        subtitleDelay,
        controls,
        panel,
        seekPreview,
        subtitleBlob,
        selectionRevision,
        request,
        decision,
    ]);
    useEffect(() => {
        if (panel) {
            if (!panelElement.current?.open) panelElement.current?.showModal();
            // The committed dialog already exists. Choose initial selection now;
            // a later animation frame must not override the viewer's next move.
            const find = (selector: string) =>
                panelElement.current?.querySelector<HTMLElement>(selector);
            const row = optionsRow.current;
            optionsRow.current = undefined;
            const selected =
                panel === "More"
                    ? ((row && find(`[data-opens="${row}"]`)) ??
                      // Not shown: CSS selector.
                      find(".more-tools button:not([disabled])"))
                    : (find('[aria-checked="true"], [aria-current="true"]') ??
                      find(".player-panel-body [data-panel-first]") ??
                      find("[data-panel-first]"));
            // Firefox marks a row focused by code only if the one before it was marked, which a mouse leaves off.
            selected?.focus(
                currentInput() === "keyboard"
                    ? ({ focusVisible: true } as FocusOptions)
                    : undefined,
            );
            selected?.scrollIntoView({ block: "nearest" });
        } else if (!panel && panelElement.current?.open)
            panelElement.current.close();
    }, [panel]);
    const segment = segments
        .filter(
            (s) =>
                usableSegment(s) &&
                position >= s.StartTicks / 1e7 &&
                position < s.EndTicks / 1e7 &&
                preferences.segments?.[s.Type as SegmentType] !== "Off",
        )
        .sort((a, b) => a.StartTicks - b.StartTicks)[0];
    const segmentKey = segment
        ? (segment.Id ?? `${segment.Type}:${segment.StartTicks}`)
        : "";
    const skip = () => {
        if (segment && !skipUsed.current.has(segmentKey)) {
            skipUsed.current.add(segmentKey);
            seek(segment.EndTicks / 1e7);
            video.current?.focus();
        }
    };
    useEffect(() => {
        if (
            segment &&
            ["Auto", "Automatic"].includes(
                preferences.segments?.[segment.Type as SegmentType] ?? "",
            ) &&
            !skipUsed.current.has(segmentKey)
        )
            skip();
    }, [segmentKey]);
    useEffect(() => {
        if (
            !segment &&
            document.activeElement?.getAttribute("data-skip") === "true"
        )
            video.current?.focus();
    }, [segmentKey]);
    // The card waits for the credits only under post-credits "Next episode"
    // (Android's creditsCountdown); KeepScenes shows it for the end instead.
    const credits = earlyNext
        ? segments
              .filter(
                  (s) =>
                      s.Type === "Outro" &&
                      usableSegment(s) &&
                      s.StartTicks / 1e7 < duration,
              )
              .sort((a, b) => a.StartTicks - b.StartTicks)[0]
        : undefined;
    const nextAtMs =
        duration > 0
            ? nextTrigger(Math.round(duration * 1000), segments, earlyNext)
            : null;
    const allowAtCredits = tuning.allowEarlyNext(
        !!credits && credits.EndTicks / 1e7 < duration - 1,
        preferences.postCredits,
    );
    const nextEligible =
        !together.host.participating &&
        !!next &&
        !cancelNext &&
        nextCardDue(ended, position * 1000, nextAtMs);
    // PLAY-17: from the credits on, before anything counts down.
    const nextQuiet =
        !together.host.participating &&
        !!next &&
        !cancelNext &&
        !nextEligible &&
        nextCard(
            position * 1000,
            Math.round((duration || 0) * 1000),
            segments,
            earlyNext,
            nextPutAway,
        ) === "quiet";
    const nextShown = nextEligible || nextQuiet;
    const willAdvance = automaticNext({
        countdownSeconds,
        syncParticipating: together.host.participating,
        accessible: reader,
        foreground: backgroundPlayAllowed(),
        pauseLatched: stopLatched.current,
        deferred: completionDeferred.current,
    });
    useEffect(() => {
        if (nextEligible && stillDue()) setWatchingPrompt(true);
    }, [nextEligible]);
    useEffect(() => {
        if (!nextEligible) {
            setCountdown(countdownSeconds);
            return;
        }
        if (
            !credits ||
            !allowAtCredits ||
            reader ||
            paused ||
            buffering ||
            panel ||
            seekPreview !== undefined ||
            cancelNext
        )
            return;
        const t = setInterval(() => {
            if (backgroundPlayAllowed() && !pauseIntent.current)
                setCountdown((n) => Math.max(0, n - 1));
        }, 1000);
        return () => clearInterval(t);
    }, [
        nextEligible,
        credits,
        reader,
        paused,
        buffering,
        panel,
        seekPreview,
        cancelNext,
    ]);
    useEffect(() => {
        if (
            countdown === 0 &&
            allowAtCredits &&
            willAdvance &&
            nextEligible &&
            !reader &&
            !paused &&
            backgroundPlayAllowed() &&
            !pauseIntent.current &&
            !buffering &&
            !panel &&
            seekPreview === undefined
        )
            void complete(next, false, true);
    }, [
        countdown,
        nextEligible,
        reader,
        paused,
        buffering,
        panel,
        seekPreview,
    ]);
    // PLAY-27: the decision behind this viewing's picture, gated on this browser's
    // own per-file check so a notice never blames it for video it could decode.
    // Only the current decision counts: while a new negotiation is pending there is
    // nothing settled to describe, and the previous stream's decision would be stale.
    const converting = (() => {
        // Asked for in Settings: nothing is wrong, and nothing needs saying.
        if (!decision || decision.chosen) return null;
        return conversionNotice(
            {
                method: decision.method,
                url: decision.url,
                reasons: transcodeReasons(decision.url),
                source: decision.source,
            },
            subtitleIndex,
            BROWSER_DEVICE,
        );
    })();
    const couldPlay =
            !!converting &&
            !converting.burnIn &&
            canDecodeVideo(
                decision!.source,
                (mime) => video.current?.canPlayType(mime) === "probably",
            ),
        conversion = couldPlay ? null : converting;
    useEffect(() => {
        if (
            noticePhase !== "waiting" ||
            !noticeEnabled ||
            !conversion ||
            !playbackReady
        )
            return;
        setNoticePhase("active");
        // Announced once per viewing; a later return from under a panel is silent.
        setAnnouncement(
            sentences([
                `${conversion.title}.`,
                conversion.reason,
                conversion.fix,
                BROWSER_NOTICE_ACTIONS[noticeInput],
            ]),
        );
        // The 10 seconds keep running while something hides the notice.
        noticeTimer.current = setTimeout(() => {
            if (!alive.current) return;
            setNoticePhase("done");
            setAnnouncement("");
        }, 10000);
    }, [noticePhase, conversion?.reason, playbackReady]);
    useEffect(
        () => () => {
            clearTimeout(noticeTimer.current);
            clearTimeout(speedNoteTimer.current);
        },
        [],
    );
    useEffect(() => {
        // The notice follows the current decision while it is up: a settled decision
        // that no longer converts for this reason (say, burn-in subtitles turned off)
        // ends it early for this viewing. It is never announced again either way.
        if (noticePhase === "active" && decision && !conversion) {
            clearTimeout(noticeTimer.current);
            setNoticePhase("done");
            setAnnouncement("");
        }
    }, [noticePhase, decision, conversion?.reason]);
    useEffect(() => {
        const track = video.current?.textTracks[0];
        if (!track || !subtitleBlob) {
            setTopCue(false);
            return;
        }
        const check = () =>
            setTopCue(
                Array.from(track.activeCues ?? []).some((cue) => {
                    const authored = cues.current.get(cue);
                    return (
                        !!authored && cueNearTop(authored.line, authored.snap)
                    );
                }),
            );
        track.addEventListener("cuechange", check);
        check();
        return () => track.removeEventListener("cuechange", check);
    }, [subtitleBlob]);
    const noticeVisible =
        noticePhase === "active" &&
        // The current decision only; a pending negotiation has none, so it hides.
        !!conversion &&
        !panel &&
        !pendingPanel.current &&
        seekPreview === undefined &&
        !error &&
        !nextShown &&
        !topCue;
    useLayoutEffect(() => {
        // Keep the notice clear of the visible controls' heading at the top.
        const heading = root.current?.querySelector<HTMLElement>(".player-top");
        const top = root.current?.getBoundingClientRect().top ?? 0;
        setNoticeTop(
            controls && heading?.getClientRects().length
                ? heading.getBoundingClientRect().bottom - top + 8
                : undefined,
        );
    }, [controls, noticeVisible]);
    useEffect(() => {
        const el = video.current;
        if (!el) return;
        const size = () =>
            setVideoSize(
                el.videoWidth ? `${el.videoWidth}×${el.videoHeight}` : "",
            );
        el.addEventListener("resize", size);
        el.addEventListener("loadedmetadata", size);
        return () => {
            el.removeEventListener("resize", size);
            el.removeEventListener("loadedmetadata", size);
        };
    }, []);
    function surfaceKey(e: React.KeyboardEvent) {
        if (e.key === "Enter" || e.key === "ArrowUp" || e.key === "ArrowDown") {
            e.preventDefault();
            e.stopPropagation();
            if (e.repeat) return;
            if (e.key === "ArrowDown" && controls && strip && !error) {
                openStrip();
                return;
            }
            if (
                e.key === "Enter" &&
                segment &&
                (preferences.segments?.[segment.Type as SegmentType] ??
                    "Ask") === "Ask"
            )
                skip();
            else reveal();
        } else if (e.key === "ArrowLeft" || e.key === "ArrowRight") {
            e.preventDefault();
            e.stopPropagation();
            lastActivity.current = Date.now();
            if (preferences.arrows === "ShowControls" && !controls) {
                if (!e.repeat) reveal();
                return;
            }
            keySeek(e.key, e.repeat, e.key === "ArrowRight" ? 1 : -1);
        } else if (e.key === " " || e.key === "MediaPlayPause") {
            e.preventDefault();
            e.stopPropagation();
            toggle();
        } else if (e.key === "Escape" || e.key === "Backspace") {
            e.preventDefault();
            e.stopPropagation();
            if (!e.repeat) back();
        }
    }
    // A desktop window made narrow by zoom is not a phone; only a touch
    // device that can lock orientation gets the toggle.
    const orientationLockable =
        typeof matchMedia === "function" &&
        // Not shown: media query.
        matchMedia("(pointer: coarse)").matches &&
        typeof (screen.orientation as { lock?: unknown } | undefined)?.lock ===
            "function";
    // TOUCH-10: in fullscreen on a phone the player turns to the picture: an
    // upright frame upright, a wide one (or a tall one zoomed to its wide band)
    // landscape. Only where the browser lets fullscreen lock orientation; the
    // viewer's own turn (the toggle) wins for the rest of the viewing, and the
    // lock is given back when the player closes.
    // The decoded size once known (browsers report it already turned, as Media3
    // does), else the server's video stream turned by its Rotation tag.
    const [frameW, frameH] = videoSize.split("×").map(Number);
    const serverVideo = activeSource?.MediaStreams?.find(
        (s) => s.Type === "Video",
    );
    const pictureTurn = pictureOrientation(
        frameDisplayAspect(frameW, frameH) ??
            frameDisplayAspect(
                serverVideo?.Width,
                serverVideo?.Height,
                1,
                serverVideo?.Rotation,
            ),
        pictureZoom.band,
        pictureZoom.zoomed,
    );
    useEffect(() => {
        // Leaving fullscreen gives the lock back, and voids one still pending.
        orientationLock.fullscreenChanged(fullscreen);
        if (!orientationLockable || !fullscreen || !pictureTurn) return;
        void orientationLock.follow(pictureTurn).then((locked) => {
            if (locked && alive.current)
                setOrientation(pictureTurn === "landscape");
        });
    }, [orientationLockable, fullscreen, pictureTurn]);
    const audio = menus?.audio.streams ?? [],
        subtitles = menus?.subtitles.streams ?? [];
    const sourceSignature = activeSource
        ? `${activeSource.Id}:${JSON.stringify(activeSource.MediaStreams ?? [])}`
        : undefined;
    useEffect(() => {
        if (!sourceSignature || !activeSource) return;
        const previous = menuSource.current;
        const generation = ++menuGeneration.current;
        menuSource.current = sourceSignature;
        setMenus(undefined);
        if (previous && previous !== sourceSignature) {
            pendingPanel.current = undefined;
            if (panel === "Tracks") closePanel();
        }
        const worker = new Worker(
            new URL("./player-track-worker.ts", import.meta.url),
            { type: "module" },
        );
        worker.onmessage = (event) => {
            if (!alive.current || generation !== menuGeneration.current) return;
            const prepared = event.data as TrackMenus;
            setMenus(prepared);
            const pending = pendingPanel.current;
            if (
                pending &&
                (pending.source === null || pending.source === sourceSignature)
            ) {
                pendingPanel.current = undefined;
                panelSource.current = sourceSignature;
                setPanel(pending.value);
                setNotice("");
            }
        };
        worker.onerror = () => {
            if (generation === menuGeneration.current) {
                pendingPanel.current = undefined;
                setNotice({
                    text: tr("Track choices could not be prepared. Try again."),
                });
            }
        };
        worker.postMessage({
            source: sourceSignature,
            language: Words.language,
            streams: activeSource.MediaStreams ?? [],
            audioLanguages: [
                viewerConfig?.AudioLanguagePreference,
                navigator.language,
            ].filter(Boolean),
            subtitleLanguages: [
                viewerConfig?.SubtitleLanguagePreference,
                viewerConfig?.AudioLanguagePreference,
                navigator.language,
            ].filter(Boolean),
        });
        return () => {
            worker.terminate();
        };
    }, [sourceSignature, viewerConfig]);
    useEffect(() => {
        const pending = pendingPanel.current;
        if (
            !pending ||
            !decision ||
            !menus ||
            menus.source !== sourceSignature ||
            (pending.source !== null && pending.source !== sourceSignature)
        )
            return;
        pendingPanel.current = undefined;
        panelSource.current = sourceSignature;
        setPanel(pending.value);
        setNotice("");
    }, [decision, menus, sourceSignature]);
    const chapters = extras.Chapters ?? [];
    const strip = onNext
            ? playerStrip(
                  item,
                  chapters.length,
                  !together.host.participating,
                  !!queue && queue.titles.length > 1,
              )
            : null,
        stripName =
            strip === "Titles"
                ? queue!.name.trim() || tr("In this list")
                : strip === "Episodes"
                  ? tr("Episodes")
                  : strip === "Chapters"
                    ? // For translators: the parts a film is divided into.
                      tr("Chapters")
                    : null;
    useEffect(() => {
        if (!strip || error) setStripOpen(false);
    }, [strip, error]);
    const currentChapter = chapters.reduce(
        (n, c, i) => ((c.StartPositionTicks ?? 0) / 1e7 <= position ? i : n),
        0,
    );
    const tpSets = extras.Trickplay ?? {},
        tpWidths = decision ? tpSets[decision.source.Id] : undefined;
    const validTrickplay = Object.values(tpWidths ?? {})
        .filter(
            (t) =>
                t.Width > 0 &&
                t.Width <= 4096 &&
                t.Height > 0 &&
                t.Height <= 4096 &&
                t.TileWidth > 0 &&
                t.TileWidth <= 100 &&
                t.TileHeight > 0 &&
                t.TileHeight <= 100 &&
                t.Interval > 0 &&
                t.ThumbnailCount > 0,
        )
        .sort((a, b) => a.Width - b.Width);
    const tp =
        validTrickplay.find((t) => t.Width >= 160) ?? validTrickplay.at(-1);
    const previewAt = seekPreview ?? (panel ? undefined : hoverAt);
    const frame =
        tp && previewAt !== undefined
            ? Math.min(
                  tp.ThumbnailCount - 1,
                  Math.floor((Math.max(0, previewAt) * 1000) / tp.Interval),
              )
            : undefined;
    const size = {
        System: 1,
        Small: 0.75,
        Normal: 1,
        Large: 1.25,
        ExtraLarge: 1.5,
    }[preferences.subtitleSize ?? "System"];
    const cueRules = Object.entries(captionCSS(preferences))
        .filter(([, v]) => v)
        .map(
            ([name, v]) =>
                name.replace(/[A-Z]/g, (c) => "-" + c.toLowerCase()) +
                ":" +
                v +
                (preferences.subtitleStyle?.overrideEmbedded
                    ? " !important"
                    : ""),
        )
        .join(";");
    const captionClass = `caption-${preferences.subtitleBackground ?? "System"}`;
    useEffect(() => {
        const player = root.current,
            media = video.current;
        if (!player || !media) return;
        let frame: number | undefined;
        // The lock's pill counts while it is hidden too: Chromium moves a caption only when the next one comes.
        const overlays = Array.from(
            player.querySelectorAll<HTMLElement>(
                // Not shown: CSS selector.
                ".player-bar, .player-strip, .player-messages, .trickplay-preview, .player-lock button",
            ),
        );
        const measure = () => {
            const bounds = media.getBoundingClientRect();
            const bar = player.querySelector<HTMLElement>(
                ".player-bar, .player-strip",
            );
            const controlsTop =
                bar && bar.getClientRects().length && bounds.height
                    ? Math.max(
                          0,
                          Math.min(
                              100,
                              ((bar.getBoundingClientRect().top - bounds.top) /
                                  bounds.height) *
                                  100,
                          ),
                      )
                    : 100;
            player.style.setProperty("--controls-top", `${controlsTop}%`);
            const occupied = overlays
                .filter(
                    (element) =>
                        element.getClientRects().length &&
                        getComputedStyle(element).visibility !== "hidden",
                )
                .map((element) => element.getBoundingClientRect())
                .filter(
                    (rect) =>
                        rect.height > 0 &&
                        rect.width > 0 &&
                        rect.bottom > bounds.top &&
                        rect.top < bounds.bottom,
                );
            // PLAY-63: zoomed, the frame runs past the screen; captions keep to the band on screen.
            const band = pictureZoom.visibleBand();
            // The size Android's subtitles have: a share of the picture's height, never too small to read.
            const picture = Math.min(
                    bounds.height,
                    media.videoWidth
                        ? (bounds.width * media.videoHeight) / media.videoWidth
                        : bounds.height,
                ),
                pictureBottom = bounds.top + (bounds.height + picture) / 2,
                tall = bounds.height - picture > bounds.height * 0.25;
            const baseFont = Math.max(
                16,
                (band ? band.bottom - band.top : picture) * 0.0533,
            );
            player.style.setProperty("--cue-font", `${baseFont}px`);
            if ((!occupied.length && !band && !tall) || !bounds.height)
                safeCaptionLine.current = null;
            else {
                const edge = Math.min(
                    ...occupied.map((rect) => rect.top),
                    band ? band.bottom : Infinity,
                    // An upright phone: on the picture, not at the foot of the screen.
                    tall ? pictureBottom : Infinity,
                );
                const font = baseFont * size;
                const rows = Math.max(
                    1,
                    ...Array.from(
                        media.textTracks[0]?.activeCues ?? [],
                        (cue) =>
                            cue instanceof VTTCue
                                ? cue.text.split("\n").length
                                : 1,
                    ),
                );
                // Reserve the current caption's line box plus breathing room.
                // Overlay rectangles already include the layout's safe-area insets.
                const margin =
                    font * 1.3 * rows + Math.max(8, bounds.height * 0.01);
                safeCaptionLine.current = Math.max(
                    0,
                    Math.min(
                        95,
                        ((edge - bounds.top - margin) / bounds.height) * 100,
                    ),
                );
            }
            applyCaptions();
        };
        const schedule = () => {
            if (frame !== undefined) cancelAnimationFrame(frame);
            frame = requestAnimationFrame(measure);
        };
        const observer =
            typeof ResizeObserver === "undefined"
                ? undefined
                : new ResizeObserver(schedule);
        observer?.observe(media);
        for (const overlay of overlays) observer?.observe(overlay);
        media.textTracks[0]?.addEventListener("cuechange", schedule);
        window.addEventListener("resize", schedule);
        measure();
        return () => {
            if (frame !== undefined) cancelAnimationFrame(frame);
            observer?.disconnect();
            media.textTracks[0]?.removeEventListener("cuechange", schedule);
            window.removeEventListener("resize", schedule);
        };
    }, [
        nextShown,
        segmentKey,
        seekPreview,
        controls,
        locked,
        panel,
        stripOpen,
        size,
        preferences.subtitleSize,
        preferences.subtitleStyle,
        subtitleBlob,
        pictureZoom.zoomed,
    ]);
    // Playback info shows a divider and a top fade once its rows scroll under the title.
    const markScrolled = (e: React.UIEvent<HTMLElement>) =>
        e.currentTarget.toggleAttribute(
            "data-scrolled",
            e.currentTarget.scrollTop > 0,
        );
    function info() {
        // Only the current decision: a pending negotiation shows no previous stream's data.
        const d = decision;
        if (!d && error)
            return (
                <div
                    className="playback-info"
                    onScroll={markScrolled}
                    data-scroll
                    data-panel-first
                    tabIndex={0}
                    role="region"
                    aria-label={tr("Playback info details")}
                >
                    <p className="playback-info-summary" role="status">
                        {error}
                    </p>
                </div>
            );
        if (!d)
            return (
                <div
                    className="playback-info"
                    onScroll={markScrolled}
                    data-scroll
                    data-panel-first
                    tabIndex={0}
                    role="region"
                    aria-label={tr("Playback info details")}
                >
                    <p className="playback-info-summary" role="status">
                        {tr(
                            "Preparing the new stream. Its details appear here when it is ready.",
                        )}
                    </p>
                </div>
            );
        const source = d.source;
        const sourceStreams = source.MediaStreams ?? [];
        const codes =
            d.method === "Transcode" && !d.chosen && !converted.current
                ? transcodeReasons(d.url)
                : [];
        const reasons = [
            ...new Set(
                codes.map((code) =>
                    // Core wording names "this device"; on the web the decoder is the browser.
                    transcodeReason(code, activeCap.current)
                        // Not shown: English device-to-browser wording rewrite.
                        .replace(/\bThis device\b/g, "This browser")
                        // Not shown: English device-to-browser wording rewrite.
                        .replace(/\bthis device\b/g, "this browser"),
                ),
            ),
        ];
        const videoStream = sourceStreams.find((s) => s.Type === "Video");
        const audioStream = sourceStreams.find(
            (s) => s.Type === "Audio" && s.Index === audioIndex,
        );
        const notReported = (v: unknown) =>
            v === undefined || v === null || v === ""
                ? tr("Not reported")
                : String(v);
        const resolution = (s?: Stream) =>
            s?.Width && s?.Height
                ? `${s.Width}×${s.Height}`
                : tr("Not reported");
        const rows = (entries: Array<[string, string]>) => (
            <dl>
                {entries.map(([k, v], i) => (
                    <div key={i}>
                        <dt>{k}</dt>
                        <dd>{v}</dd>
                    </div>
                ))}
            </dl>
        );
        const subtitlesBurned = burned || isBurnedIn(source, subtitleIndex);
        const subtitles = burned
            ? // For translators: subtitles the server draws into the picture.
              tr("Burned in")
            : subtitleDelivery(source, subtitleIndex);
        const kind = conversionKind(d.method, d.url, codes, subtitlesBurned);
        // Method row and reasons heading come from the same kind as the summary.
        const { method, heading } = explainedMethod(kind, d.method, d.url);
        // What this browser saw comes first: the server's reasons are about the second request, not the file.
        const after =
            d.method === "Transcode" && !d.chosen
                ? converted.current
                : undefined;
        const summary = after ? convertedAfterText(after) : conversionText(d);
        const viewer = viewerBrowser();
        const remedies =
            d.chosen || after
                ? []
                : conversionRemedies(
                      kind,
                      viewer.browser,
                      viewer.os,
                      playableOtherAudioTracks(
                          { MediaStreams: sourceStreams },
                          d.url,
                      ),
                  );
        const browserSteps =
            !d.chosen &&
            !after &&
            kind === "video" &&
            (viewer.browser === "chrome" || viewer.browser === "edge")
                ? chromiumDecodeSteps(viewer.browser)
                : undefined;
        return (
            <div
                className="playback-info"
                onScroll={markScrolled}
                data-scroll
                data-panel-first
                tabIndex={0}
                role="region"
                aria-label={tr("Playback info details")}
            >
                <p className="playback-info-summary">{summary}</p>
                {remedies.length > 0 && (
                    <section aria-label={tr("What you can do")}>
                        <h3>{tr("What you can do")}</h3>
                        <ul>
                            {remedies.map((r, i) => (
                                <li key={i}>{r}</li>
                            ))}
                        </ul>
                    </section>
                )}
                <section aria-label={tr("Playback")}>
                    <h3>{tr("Playback")}</h3>
                    {rows([
                        [tr("Subtitles"), subtitles],
                        [
                            // For translators: how fast the video plays.
                            tr("Speed"),
                            rateLabel(speed),
                        ],
                    ])}
                </section>
                <details className="technical-details">
                    <summary>{tr("Technical details")}</summary>
                    {rows([[tr("Method"), method]])}
                    {heading && !d.chosen && (
                        <section aria-label={heading}>
                            <h3>{heading}</h3>
                            {reasons.length ? (
                                <ul>
                                    {reasons.map((r, i) => (
                                        <li key={i}>{r}</li>
                                    ))}
                                </ul>
                            ) : (
                                <p>
                                    {tr(
                                        "The server did not say why it is converting.",
                                    )}
                                </p>
                            )}
                            {browserSteps && (
                                <>
                                    <p>
                                        {viewer.browser === "edge"
                                            ? tr(
                                                  "Edge may be able to decode it with hardware help. Try these steps in order:",
                                              )
                                            : tr(
                                                  "Chrome may be able to decode it with hardware help. Try these steps in order:",
                                              )}
                                    </p>
                                    <ol>
                                        {browserSteps.map((step, i) => (
                                            <li key={i}>{step}</li>
                                        ))}
                                    </ol>
                                </>
                            )}
                        </section>
                    )}
                    <section aria-label={tr("Reported by the server")}>
                        <h3>{tr("Reported by the server")}</h3>
                        <p className="muted">
                            {tr(
                                "The server may describe the converted stream rather than the file.",
                            )}
                        </p>
                        {rows([
                            [
                                // For translators: the file format that holds the picture and sound, such as MKV.
                                tr("Container"),
                                notReported(source.Container),
                            ],
                            ...(d.method === "Transcode"
                                ? ([
                                      [
                                          tr("Stream container"),
                                          notReported(
                                              source.TranscodingContainer,
                                          ),
                                      ],
                                  ] as Array<[string, string]>)
                                : []),
                            [tr("Bitrate"), formatBitrate(source.Bitrate)],
                            [
                                tr("Video codec"),
                                notReported(videoStream?.Codec),
                            ],
                            [tr("Video resolution"), resolution(videoStream)],
                            [
                                tr("Video bitrate"),
                                formatBitrate(videoStream?.BitRate),
                            ],
                            [
                                tr("Audio codec"),
                                notReported(audioStream?.Codec),
                            ],
                            [
                                tr("Audio channels"),
                                notReported(audioStream?.Channels),
                            ],
                            [
                                tr("Audio bitrate"),
                                formatBitrate(audioStream?.BitRate),
                            ],
                        ])}
                    </section>
                    <section aria-label={tr("Received by this browser")}>
                        <h3>{tr("Received by this browser")}</h3>
                        {!received.video && !received.audio && (
                            <p className="muted">
                                {tr(
                                    "This browser plays this stream itself and does not report the formats it received.",
                                )}
                            </p>
                        )}
                        {/* When neither format is reported, the sentence above says so once. */}
                        {rows(
                            received.video || received.audio
                                ? [
                                      [
                                          tr("Video format"),
                                          codecName(received.video),
                                      ],
                                      [
                                          tr("Resolution"),
                                          videoSize || tr("Not reported"),
                                      ],
                                      [
                                          tr("Audio format"),
                                          codecName(received.audio),
                                      ],
                                  ]
                                : [
                                      [
                                          tr("Resolution"),
                                          videoSize || tr("Not reported"),
                                      ],
                                  ],
                        )}
                    </section>
                </details>
            </div>
        );
    }
    const chapterAt = (at: number) =>
        chapters.filter((c) => (c.StartPositionTicks ?? 0) / 1e7 <= at).at(-1)
            ?.Name;
    const chapter = previewAt === undefined ? undefined : chapterAt(previewAt);
    const preview = previewAt !== undefined && (
        <aside
            className="trickplay-preview"
            style={
                panel || !duration
                    ? undefined
                    : ({
                          "--at": previewAt / duration,
                          "--wide":
                              (tp && frame !== undefined ? tp.Width : 120) +
                              "px",
                      } as React.CSSProperties)
            }
            aria-label={tr("Seek preview {time}", {
                time: clockLabel(previewAt),
            })}
        >
            {tp && frame !== undefined && (
                <div
                    style={{
                        width: tp.Width,
                        height: tp.Height,
                        overflow: "hidden",
                        position: "relative",
                    }}
                >
                    <MediaImage
                        client={client}
                        path={`Videos/${encode(item.Id)}/Trickplay/${tp.Width}/${Math.floor(frame / (tp.TileWidth * tp.TileHeight))}.jpg?mediaSourceId=${encode(decision!.source.Id)}`}
                        style={{
                            position: "absolute",
                            maxWidth: "none",
                            width: tp.Width * tp.TileWidth,
                            height: tp.Height * tp.TileHeight,
                            left: -(frame % tp.TileWidth) * tp.Width,
                            top:
                                -Math.floor(
                                    (frame % (tp.TileWidth * tp.TileHeight)) /
                                        tp.TileWidth,
                                ) * tp.Height,
                        }}
                    />
                </div>
            )}
            <p>
                {clockLabel(previewAt)}
                {chapter ? " · " + chapter : ""}
            </p>
        </aside>
    );
    const [timeline] = useState(
        () =>
            new SyncPlaybackApplication(
                createSyncNativeTransportPlayer(),
                new SyncPlaybackOutput(),
            ),
    );
    // Sample the actual playback clock on each tick. The last timeupdate
    // may already be a full correction interval old.
    function rendererPosition() {
        const el = video.current;
        return (
            pendingSeek.current ??
            (el &&
            !replacing.current &&
            !pausedAtPhysicalEnd.current &&
            Number.isFinite(el.currentTime)
                ? el.currentTime
                : viewing.current.position)
        );
    }
    const renderer = {
        sourceIdentity: viewing.current,
        failed: () => playbackFailed.current,
        snapshot: () => ({
            itemId: item.Id,
            positionTicks: BigInt(
                Math.round(Math.max(0, rendererPosition()) * 1e7),
            ),
            durationTicks: BigInt(Math.round((duration || 0) * 1e7)),
            ready:
                !!video.current && flows(video.current) && !replacing.current,
            // After a stall the group pauses the decoder. It can refill
            // without a playing event or a moving clock to clear the UI hint.
            // Waiting for either here would deadlock the entire group.
            buffering:
                !video.current ||
                !flows(video.current) ||
                video.current.seeking ||
                replacing.current,
            playing: !video.current?.paused,
            playWhenReady: !pauseIntent.current,
            seekable: !!duration && !!decision,
        }),
        apply: (
            ticks: bigint | null,
            playing: boolean | null,
            rate?: number,
        ) => {
            const el = video.current;
            if (!el || leaving.current) return false;
            local.current = true;
            try {
                // A repeated Pause at the current frame must not restart a transcode.
                const transport = timeline.native;
                transport.positionMs = Math.trunc(rendererPosition() * 1000);
                transport.durationMs = Math.trunc(duration * 1000);
                transport.seekable = !!decision && !!duration;
                transport.playWhenReady = !pauseIntent.current;
                transport.seekTo = (ms) => seek(ms / 1000);
                const moved = timeline.applySyncTimeline(ticks, playing);
                if (transport.playWhenReady === pauseIntent.current) toggle();
                if (rate != null) applyRate(el, rate);
                return moved;
            } finally {
                local.current = false;
            }
        },
    };
    useEffect(() => {
        if (together.host.participating) {
            // The group's film doesn't wait for trailers, and their end is no press of Play for everybody.
            trailersShow.current = false;
            setTrailers(undefined);
            hold.end();
            chain.timer.choose("Off", performance.now());
            if (speedRef.current !== 1) chooseSpeed(1);
        }
    }, [together.host.participating]);
    const remoteCommand = (c: RemoteCommand) => {
        const el = video.current;
        if (!el || leaving.current) return;
        switch (c.op) {
            case "play":
            case "pause":
                if ((c.op === "play") === pauseIntent.current) toggle();
                break;
            case "seek":
                seek(Number(c.ticks) / 1e7);
                break;
            case "stop":
                void leave();
                break;
            case "next":
                if (together.host.participating) together.host.requestNext();
                else void goTo(next);
                break;
            case "previous":
                if (together.host.participating)
                    together.host.requestPrevious();
                else seek(0);
                break;
            case "audio":
            case "subtitle":
                panelSource.current = sourceSignature;
                pickTrack(c.op === "audio" ? "Audio" : "Subtitles", c.index!);
                break;
            case "volume":
                setVolume((el.volume = c.level! / 100));
                break;
            case "general":
                if (c.name === "ToggleMute") toggleMute();
                else if (c.name === "Mute" || c.name === "Unmute")
                    el.muted = c.name === "Mute";
                else if (c.name === "VolumeUp" || c.name === "VolumeDown")
                    setVolume(
                        (el.volume = Math.max(
                            0,
                            Math.min(
                                1,
                                el.volume +
                                    (c.name === "VolumeUp" ? 0.05 : -0.05),
                            ),
                        )),
                    );
                break;
        }
    };
    const latestCommand = useRef(remoteCommand);
    latestCommand.current = remoteCommand;
    useEffect(
        () =>
            bindRemotePlayer(client, {
                item,
                command: (c) => latestCommand.current(c),
                grouped: () => together.host.participating,
                snapshot: () => {
                    const s = latestRenderer.current.snapshot();
                    return {
                        // Safari can play a film to its end and never say more than that there is a picture.
                        ready:
                            (video.current?.readyState ?? 0) >= 2 &&
                            !replacing.current,
                        paused: !s.playWhenReady,
                        canSeek: s.seekable,
                        seconds: Number(s.positionTicks) / 1e7,
                        duration: Number(s.durationTicks) / 1e7,
                    };
                },
            }),
        [item.Id, client, together],
    );
    const latestRenderer = useRef(renderer);
    latestRenderer.current = renderer;
    useEffect(
        () =>
            together.bind({
                rateSupported: true,
                sourceIdentity: renderer.sourceIdentity,
                failed: () => latestRenderer.current.failed(),
                snapshot: () => latestRenderer.current.snapshot(),
                apply: (...args) => latestRenderer.current.apply(...args),
            }),
        [together, item.Id],
    );
    const dialogue = useDialogue(
        video,
        playbackReady && !error,
        preferences.dialogueBoost,
    );
    const trackList = (type: "Audio" | "Subtitles") => {
        const list = type === "Audio" ? audio : subtitles;
        const labels =
            (type === "Audio"
                ? menus?.audio.labels
                : menus?.subtitles.labels) ?? [];
        const chosen = type === "Audio" ? audioIndex : subtitleIndex;
        return (
            <>
                <div
                    role="radiogroup"
                    aria-label={
                        type === "Audio"
                            ? tr("Audio tracks")
                            : tr("Subtitle tracks")
                    }
                >
                    {type === "Subtitles" && (
                        <button
                            role="radio"
                            aria-label={trIn("subtitles", "Off")}
                            aria-checked={subtitleIndex === -1}
                            onClick={() => pickTrack("Subtitles", -1)}
                        >
                            {trIn("subtitles", "Off")}
                        </button>
                    )}
                    {list.map((s, i) => (
                        <button
                            key={s.Index}
                            role="radio"
                            aria-label={labels[i]}
                            aria-checked={chosen === s.Index}
                            onClick={() => pickTrack(type, s.Index)}
                        >
                            {labels[i]}
                        </button>
                    ))}
                </div>
                {!list.length && (
                    <p className="muted">{emptyTrackMessage(type, 0)}</p>
                )}
            </>
        );
    };
    const row = (
        opens: Panel,
        value?: string,
        state: { name?: string; disabled?: boolean; label?: string } = {},
    ) => (
        <button
            className="option-row"
            data-opens={opens}
            aria-label={state.name ?? state.label ?? panelTitle(opens)}
            aria-description={value}
            disabled={state.disabled}
            onClick={(e) => openPanel(opens, e.currentTarget)}
        >
            <span>{state.label ?? panelTitle(opens)}</span>
            {value && <span className="option-value">{value}</span>}
            <Icon name="chevron-right" />
        </button>
    );
    /** Why this stream isn't the file itself, as Playback info says it. */
    function conversionText(d: Decision) {
        if (d.chosen)
            return tr(
                "Your server converts this video because you asked for it in Settings, Help & about, Playback troubleshooting. This browser could play the file as it is.",
            );
        const found = d.source.MediaStreams?.find((s) => s.Type === "Video"),
            // Plain name only ("HEVC"), without the raw codec id codecName appends.
            // Dolby Vision with nothing under it is what stops a browser that plays plain HEVC.
            format =
                (found as { VideoRangeType?: string } | undefined)
                    ?.VideoRangeType === "DOVI"
                    ? "Dolby Vision"
                    : found?.Codec
                      ? codecName(found.Codec).replace(/ \(.*\)$/, "")
                      : undefined,
            codes = transcodeReasons(d.url);
        return conversionSummary(
            conversionKind(
                d.method,
                d.url,
                codes,
                burned || isBurnedIn(d.source, subtitleIndex),
            ),
            codes,
            {
                videoFormat: format,
                qualityMbps: activeCap.current,
                url: d.url,
            },
        );
    }
    /** The row's word for what the page behind it explains: repackaging is no conversion. */
    function streamName(d: Decision) {
        const kind = conversionKind(
            d.method,
            d.url,
            transcodeReasons(d.url),
            burned || isBurnedIn(d.source, subtitleIndex),
        );
        return kind === "direct" || kind === "remux"
            ? explainedMethod(kind, d.method, d.url).method
            : tr("Converting");
    }
    const sleepCaption = chain.timer.caption(now, item.Type !== "Episode");
    const sleepEnds = chain.timer.keep(now, now)?.ends;
    // The film isn't there yet, or stands still because more of it has to come.
    const opening = reconnecting || !playbackReady,
        waiting = !error && (opening || (buffering && !paused)),
        // A paused viewer needs Play, on a phone there is no other: then the wait is said at the side.
        aside = opening && paused && !reconnecting,
        ringShown =
            waiting &&
            !aside &&
            !panel &&
            notice !== "pressPlay" &&
            (opening || ringDue),
        /** Before this title's first picture it stands there itself: its own picture, its name and a thin line. */
        first = ringShown && !reconnecting && !begun,
        slow = ringShown && isSlowWait(notice),
        /** PLAY-66: what the player waits for the server with. */
        serverWait = error
            ? wantsServer.current && !completionError
                ? "Failed"
                : undefined
            : !waiting || notice === "pressPlay"
              ? undefined
              : reconnecting
                ? "Reconnecting"
                : lowering
                  ? "Lowering"
                  : opening
                    ? "Preparing"
                    : "Stalled",
        reachText = (failed: boolean) =>
            reach && (reach !== "Answers" || waitedLong)
                ? playbackReachText(
                      reach,
                      failed,
                      viewing.current.started,
                      looking,
                      THIS_DEVICE,
                      client.server.name,
                  )
                : null,
        errorText =
            serverWait === "Failed"
                ? (reachText(true) ??
                  (error === errorCopy.network && reach === "Answers"
                      ? waitMessages.serverTooSlow
                      : error))
                : error,
        reachMessage = reachText(false),
        waitKind = reconnecting
            ? "reconnecting"
            : isSlowWait(notice) || notice === "compatible"
              ? notice
              : // Bytes that stop coming look like a slow connection at first; only a server that answers makes it one.
                lowering && reach === "Answers"
                ? "lowering"
                : "preparing",
        waitText =
            reachMessage ??
            (waitKind === "reconnecting"
                ? waitMessages.reconnecting
                : waitKind === "lowering"
                  ? waitMessages.loweringQuality
                  : noticeText(waitKind));
    // While the player waits for the server, or has failed for want of it, it looks for it and says which of the three
    // it is: slow, out of reach, or no network here. One that was gone and is back is asked for the title at once.
    waitsFor.current = serverWait;
    const reachSeen = useRef(reach);
    reachSeen.current = reach;
    const serverBack = useRef(() => {});
    serverBack.current = () => {
        void sendKeptPlaces(client);
        if (serverWait === "Failed") tryAgain(true);
    };
    useEffect(() => {
        setWaitedLong(false);
        setLooking(true);
        if (!serverWait) return setReach(undefined);
        const since = performance.now();
        let live = true,
            looks = 0,
            missed = 0,
            seen: ServerReach | undefined = reachSeen.current,
            timer: ReturnType<typeof setTimeout>;
        let asking = false;
        const look = async () => {
            if (asking) return;
            clearTimeout(timer);
            asking = true;
            // While it reconnects, the player asks by itself, and says what it found.
            const now =
                serverWait === "Reconnecting"
                    ? undefined
                    : await lookForServer(client);
            asking = false;
            if (!live) return;
            looks++;
            missed = now === "Unreachable" ? missed + 1 : 0;
            const waited = performance.now() - since;
            if (waited >= LONG_WAIT_MS) setWaitedLong(true);
            // One look that failed can be a busy server.
            if (
                now &&
                (now !== "Unreachable" || missed > 1 || serverWait === "Failed")
            ) {
                const back = now === "Answers" && !!seen && seen !== "Answers";
                seen = now;
                setReach(now);
                // What was measured was the connection going, not its speed.
                if (now !== "Answers" && serverWait === "Lowering") {
                    qualityGuard.current = new BandwidthQualityGuard();
                    activeCap.current =
                        quality.current.overrideMbps ?? configuredMbps;
                    setQualityMessage("");
                    setLowering(false);
                }
                if (back) return serverBack.current();
            }
            const next = lookWaitMs(looks, waited, now !== "NoNetwork");
            if (next === null) return setLooking(false);
            timer = setTimeout(look, next);
        };
        timer = setTimeout(
            look,
            ["Preparing", "Stalled"].includes(serverWait) ? USUAL_WAIT_MS : 0,
        );
        const changed = () => {
            if (serverWait !== "Reconnecting") return void look();
            clearTimeout(reconnectTimer.current);
            void askAgain();
        };
        window.addEventListener("online", changed);
        window.addEventListener("offline", changed);
        return () => {
            live = false;
            clearTimeout(timer);
            window.removeEventListener("online", changed);
            window.removeEventListener("offline", changed);
        };
    }, [serverWait, client]);
    useEffect(() => {
        if (error || completionError || watchingPrompt) lock(false);
    }, [error, completionError, watchingPrompt]);
    useEffect(() => {
        if (paused || panel || error) hold.end();
    }, [paused, panel, error]);
    useEffect(() => {
        if (playbackReady) setBegun(true);
    }, [playbackReady]);
    useEffect(() => {
        // The buttons a key would press are out of sight now.
        if (slow && document.documentElement.dataset.input === "keyboard")
            waitRetry.current?.focus();
    }, [slow]);
    useEffect(() => {
        setRingDue(false);
        if (!waiting) return;
        const due = setTimeout(() => setRingDue(true), WAIT_RING_MS);
        return () => clearTimeout(due);
    }, [waiting]);
    /** PLAY-27's words while the server gets a conversion going: such a start takes seconds, and nothing is wrong. */
    const [whyDue, setWhyDue] = useState(false);
    useEffect(() => {
        setWhyDue(false);
        if (!opening) return;
        const due = setTimeout(() => setWhyDue(true), USUAL_WAIT_MS);
        return () => clearTimeout(due);
    }, [opening]);
    const why =
        whyDue &&
        opening &&
        !reconnecting &&
        !lowering &&
        (!reach || reach === "Answers") &&
        decision?.method === "Transcode"
            ? converted.current
                ? { reason: convertedAfterText(converted.current) }
                : (conversion ?? {
                      reason: couldPlay
                          ? tr("The server is converting this video.")
                          : conversionText(decision),
                  })
            : undefined;
    const noStream = (!decision && !viewing.current.decision) || !!error;
    const secondaryTools = (
        <>
            {row("Speed", rateLabel(speed), {
                name: tr("Speed, {speed}", { speed: rateLabel(speed) }),
                disabled: together.host.participating || noStream,
            })}
            {row("Quality", qualityLabel(quality.current.overrideMbps))}
            {row(
                // Not shown: panel identifier.
                "Sleep timer",
                chain.timer.choice === "Off"
                    ? trIn("sleep timer", "Off")
                    : chain.timer.choice === "EndOfEpisode"
                      ? item.Type !== "Episode"
                          ? tr("after this movie")
                          : tr("after this episode")
                      : sleepEnds
                        ? tr("{n} min", {
                              n: Math.max(
                                  1,
                                  Math.ceil((sleepEnds - now) / 60000),
                              ),
                          })
                        : sleepLabel(
                              chain.timer.choice,
                              item.Type !== "Episode",
                          ),
                { disabled: together.host.participating },
            )}
            {row(
                // Not shown: panel identifier.
                "Dialogue boost",
                dialogue.label,
            )}
            {!!chapters.length &&
                strip !== "Chapters" &&
                row("Chapters", chapters[currentChapter]?.Name || undefined)}
            {pictureZoom.offered && (
                <button
                    className="option-row"
                    data-picture-zoom
                    onClick={() => {
                        pictureZoom.toggle();
                        closePanel();
                    }}
                >
                    <span>
                        {pictureZoom.zoomed
                            ? // For translators: enlarges the picture to cut off black bars that are part of the video.
                              tr("Whole frame")
                            : tr("Zoom to picture")}
                    </span>
                </button>
            )}
            {pictureInPictureHere(video.current) && !noStream && (
                <button
                    className="option-row"
                    onClick={() => {
                        const el = video.current;
                        closePanel();
                        if (el)
                            void togglePictureInPicture(el).catch(() =>
                                setNotice({
                                    text: tr(
                                        "Your browser didn’t open picture in picture.",
                                    ),
                                }),
                            );
                    }}
                >
                    <span>{tr("Picture in picture")}</span>
                </button>
            )}
            <Devices
                id={item.Id}
                start={position}
                player
                face={{
                    className: "option-row",
                    children: (
                        <>
                            <span>{tr("Watch together and devices")}</span>
                            {together.host.membership.group?.name && (
                                <span className="option-value">
                                    {together.host.membership.group.name}
                                </span>
                            )}
                            <Icon name="chevron-right" />
                        </>
                    ),
                }}
            />
            {touchHere() && !noStream && (
                <button
                    className="option-row"
                    onClick={() => {
                        closePanel();
                        lock(true);
                    }}
                >
                    <span>{tr("Lock controls")}</span>
                    <Icon name="lock" />
                </button>
            )}
            {row("Info", decision && streamName(decision), {
                label: tr("Playback info"),
                disabled: noStream,
            })}
            {row("Shortcuts", undefined, {
                label: tr("Keyboard shortcuts"),
                name: tr("Keyboard shortcuts (?)"),
            })}
        </>
    );
    const volumeControl = (
        <VolumeControl
            volume={volume}
            muted={muted}
            toggle={toggleMute}
            change={changeVolume}
        />
    );
    const rotate = async () => {
        const target = orientation ? "portrait" : "landscape";
        const screenOrientation = screen.orientation as ScreenOrientation & {
            lock?: (value: string) => Promise<void>;
        };
        if (!screenOrientation?.lock) {
            setNotice({
                text: tr("Rotate your device to change orientation."),
            });
            return;
        }
        try {
            if (!document.fullscreenElement && root.current?.requestFullscreen)
                await root.current.requestFullscreen();
            if (!(await orientationLock.choose(target)))
                // Not shown: internal orientation lock fallback.
                throw new Error("not fullscreen");
            setOrientation(target === "landscape");
        } catch {
            setNotice({
                text: tr("Rotate your device to change orientation."),
            });
        }
    };
    const left = Math.max(0, duration - (seekPreview ?? position));
    const remains = plausibleDuration(duration) && {
        left:
            timeLeft({
                Id: "",
                Name: "",
                Type: "Movie",
                RunTimeTicks: left * 1e7 + 1,
                UserData: { PlaybackPositionTicks: 1 },
            }) ??
            // For translators: how much of a film or episode is still to play: "1h 53m left".
            tr("{time} left", {
                // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
                time: tr("{m}m", { m: 0 }),
            }),
        ends: endsAtLabel(Date.now() + (left * 1000) / speed),
    };
    const opener = titleArt(item as Parameters<typeof titleArt>[0]);
    // An episode wears its show's logo, as on TV.
    const art = item as Item & {
        ParentLogoItemId?: string;
        ParentLogoImageTag?: string;
    };
    const logo = item.ImageTags?.Logo
        ? { id: item.Id, tag: item.ImageTags.Logo }
        : art.ParentLogoItemId && art.ParentLogoImageTag
          ? { id: art.ParentLogoItemId, tag: art.ParentLogoImageTag }
          : undefined;
    const series = item.Type === "Episode" ? item.SeriesName : undefined;
    const shownAt = Math.min(seekPreview ?? position, duration || 1);
    const track = (
        <>
            <span
                className="track-fill"
                style={
                    {
                        "--fill": duration ? shownAt / duration : 0,
                    } as React.CSSProperties
                }
            />
            {duration > 0 &&
                chapters.slice(1).map((c, i) => (
                    <span
                        key={i}
                        className="track-tick"
                        style={
                            {
                                "--fill":
                                    (c.StartPositionTicks ?? 0) /
                                    1e7 /
                                    duration,
                            } as React.CSSProperties
                        }
                    />
                ))}
        </>
    );
    return (
        <section
            ref={root}
            // Not shown: CSS class names.
            className={`player player-overlay ${captionClass} caption-size-${preferences.subtitleSize ?? "System"} ${controls ? "controls-visible" : "controls-hidden"} ${orientation ? "orientation-wide" : ""}${pictureZoom.zoomed ? " picture-zoomed" : ""}`}
            style={{ "--caption-scale": size } as React.CSSProperties}
            aria-label={tr("Playing {title}", { title: item.Name })}
            onPointerDownCapture={(e) => {
                if (chain.timer.asleep) {
                    e.preventDefault();
                    e.stopPropagation();
                    chain.timer.wake();
                    setNow(performance.now());
                }
                userInput();
                if (!begun && !awake) setAwake(true);
            }}
            onPointerMove={(e) => {
                // A finger's tap decides for itself whether the controls show.
                if (e.pointerType === "touch" || !mouseMoved()) return;
                lastActivity.current = Date.now();
                if (!mouseSeen) setMouseSeen(true);
                if (!begun && !awake) setAwake(true);
                if (!controls) setControls(true);
            }}
            onKeyDownCapture={(e) => {
                if ((e.target as Element).closest(".ps-sheet")) return;
                userInput();
                if (chain.timer.asleep) {
                    e.preventDefault();
                    e.stopPropagation();
                    chain.timer.wake();
                    setNow(performance.now());
                    return;
                }
                lastActivity.current = Date.now();
                // Keys reach the controls too, so they show; not for the two buttons of a long wait.
                if (
                    !begun &&
                    !awake &&
                    !["Escape", "Backspace"].includes(e.key) &&
                    !(e.target as Element).closest(".player-ways")
                )
                    setAwake(true);
                if ((e.key === "Escape" || e.key === "Backspace") && !panel) {
                    e.preventDefault();
                    e.stopPropagation();
                    if (!e.repeat) back();
                }
                if (e.key === "MediaPlayPause") {
                    e.preventDefault();
                    e.stopPropagation();
                    toggle();
                }
            }}
        >
            <style>
                {
                    // Not shown: CSS rule for video captions.
                    ".player.player-overlay video::cue{" + cueRules + "}"
                }
            </style>
            {together.said && (
                <p
                    aria-hidden="true"
                    // Not shown: CSS class names.
                    className="group-phase group-says"
                >
                    {together.said}
                </p>
            )}
            {together.host.participating && !panel && !noticeVisible && (
                <span role="status" className="group-phase">
                    {together.notice ||
                        [
                            together.host.membership.group?.name,
                            (() => {
                                // The viewer's own title, until the group has it.
                                if (together.asking) return tr("Waiting");
                                switch (together.host.membership.phase) {
                                    case "Playing":
                                        return tr("Playing");
                                    case "Paused":
                                        return tr("Paused");
                                    case "Waiting":
                                        return tr("Waiting");
                                    case "Joining":
                                        return tr("Joining");
                                    case "Reconnecting":
                                        return tr("Reconnecting");
                                    case "Leaving":
                                        return tr("Leaving");
                                    case "Error":
                                        return tr("Error");
                                    case "Empty":
                                        return tr("Empty");
                                    default:
                                        return together.host.membership.phase;
                                }
                            })(),
                            (() => {
                                if (together.asking) return;
                                switch (together.quality) {
                                    case "UNKNOWN":
                                        return tr("unknown");
                                    case "IN_SYNC":
                                        return tr("in sync");
                                    case "CATCHING_UP":
                                        return tr("catching up");
                                    case "OUT_OF_SYNC":
                                        return tr("out of sync");
                                }
                            })(),
                        ]
                            .filter(Boolean)
                            .join(" · ")}
                </span>
            )}
            <video
                ref={video}
                data-autofocus
                playsInline
                crossOrigin="anonymous"
                tabIndex={0}
                {...hold.surface}
                aria-label={tr(
                    "{title} video. Enter shows controls. Left and right seek.",
                    { title: item.Name },
                )}
                onKeyDown={surfaceKey}
                // A mouse plays and pauses the picture and a double click fills the screen, as
                // on any video site; a finger shows and hides the controls.
                onClick={(e) => {
                    if (hold.wasHeld()) return;
                    if (stripOpen) closeStrip();
                    else if (
                        (e.nativeEvent as PointerEvent).pointerType ===
                            "mouse" &&
                        !error &&
                        (decision || viewing.current.decision)
                    )
                        toggle();
                    else if (controls && !error) hide();
                    else reveal(false);
                }}
                onDoubleClick={(e) => {
                    if ((e.nativeEvent as PointerEvent).pointerType !== "touch")
                        toggleFullscreen();
                }}
            >
                {subtitleBlob && (
                    <track
                        key={subtitleBlob}
                        kind="subtitles"
                        src={subtitleBlob}
                        label={
                            selectedSubtitle?.DisplayTitle ?? tr("Subtitles")
                        }
                        srcLang={selectedSubtitle?.Language ?? "en"}
                        default
                        onLoad={applyCaptions}
                        onError={() => retrySubtitle.current?.()}
                    />
                )}
            </video>
            {hold.fast && (
                <span className="player-fast" aria-hidden="true">
                    {rateLabel(2)}
                </span>
            )}
            {(locked || lockThere) && (
                <PlayerLock
                    asked={lockAsked}
                    // Between two episodes it isn't paused, only on its way.
                    paused={paused && begun && !ended.current}
                    quiet={carriedLock}
                    gone={() => setLockThere(false)}
                    unlock={() => {
                        setLockThere(true);
                        lock(false);
                        reveal(false);
                        video.current?.focus();
                    }}
                />
            )}
            {noticeVisible && conversion && (
                <div
                    className="conversion-notice"
                    role="button"
                    aria-label={sentences([
                        `${conversion.title}.`,
                        conversion.reason,
                        conversion.fix,
                        tr("Opens Playback info."),
                    ])}
                    style={
                        noticeTop !== undefined ? { top: noticeTop } : undefined
                    }
                    // Never takes keyboard focus: a press opens Playback info and
                    // the opener stays whatever the viewer had focused.
                    onMouseDown={(e) => e.preventDefault()}
                    onClick={(e) => {
                        e.stopPropagation();
                        openPanel(
                            "Info",
                            (document.activeElement as HTMLElement | null) ??
                                video.current ??
                                undefined,
                        );
                    }}
                >
                    <p className="conversion-notice-title">
                        {conversion.title}
                    </p>
                    <p className="conversion-notice-line">
                        {sentences([
                            conversion.reason,
                            conversion.fix,
                            BROWSER_NOTICE_ACTIONS[noticeInput],
                        ])}
                    </p>
                </div>
            )}
            {first && (
                <div className="player-first" aria-hidden="true">
                    {opener.backdrop && (
                        <MediaImage
                            client={client}
                            path={`Items/${encode(opener.backdrop.itemId)}/Images/${opener.backdrop.type}?tag=${encode(opener.backdrop.tag)}&maxWidth=1920&quality=80`}
                        />
                    )}
                    <TitleName
                        client={client}
                        logo={opener.logo}
                        name={series ?? item.Name}
                        level={2}
                    />
                </div>
            )}
            {trailers && (
                <Trailers
                    ref={trailersPlayer}
                    client={client}
                    titles={trailers}
                    sound={{ volume, muted }}
                    over={trailersOver}
                    close={() => void leave()}
                />
            )}
            <div
                className="player-wait"
                role="status"
                data-first={first ? "" : undefined}
                data-why={why ? "" : undefined}
                data-slow={slow ? "" : undefined}
                data-shown={ringShown ? "" : undefined}
                // Mid-film the ring says enough until the wait is long.
                data-quiet={
                    !reachMessage && waitKind === "preparing" && !opening
                        ? ""
                        : undefined
                }
            >
                {ringShown && (
                    <>
                        <i className="wait-ring" aria-hidden="true" />
                        {why ? (
                            <span className="wait-why">
                                {"title" in why && <b>{why.title}</b>}
                                {why.reason}
                                {slow && (
                                    <small>{waitMessages.stillWaiting}</small>
                                )}
                            </span>
                        ) : (
                            <span>{waitText}</span>
                        )}
                    </>
                )}
            </div>
            {slow && (
                <div
                    className="player-ways"
                    onClick={(e) => e.stopPropagation()}
                >
                    <button
                        ref={waitRetry}
                        className="primary"
                        onClick={() => {
                            setNotice("preparing");
                            // What was asked for hangs: let it go, and ask anew.
                            replacing.current = false;
                            tryAgain();
                        }}
                    >
                        <Icon name="restart" />
                        {tr("Try again")}
                    </button>
                    <button onClick={() => leave()}>{tr("Go back")}</button>
                </div>
            )}
            <div
                className="player-messages"
                data-covered={panel ? "" : undefined}
                // What went wrong, and its two ways on, stand in the middle of the picture.
                data-error={error ? "" : undefined}
            >
                <div
                    className="playback-feedback"
                    role="status"
                    // A panel owns the screen; its own status says what matters there.
                    data-covered={panel ? "" : undefined}
                >
                    {errorText ||
                        (isWait(notice) ? "" : noticeText(notice)) ||
                        (aside ? waitText : waiting ? "" : speedNote)}
                </div>
                {error && (
                    <div className="player-error">
                        <button
                            ref={retryButton}
                            onClick={() => {
                                if (completionError) {
                                    completing.current = false;
                                    setCompletionError(false);
                                    void complete(completionNext.current, true);
                                } else tryAgain();
                            }}
                        >
                            {tr("Try again")}
                        </button>
                        <button onClick={() => leave(true)}>
                            {tr("Back to details")}
                        </button>
                    </div>
                )}
                <div className="sr-only" aria-live="polite" aria-atomic="true">
                    {announcement}
                </div>
                {nextShown && !panel && !stripOpen && !error && (
                    <aside className="next-episode" aria-label={nextHeading}>
                        <h2>
                            {watchingPrompt && !nextQuiet
                                ? tr("Are you still watching?")
                                : nextHeading}
                            {!nextQuiet &&
                            willAdvance &&
                            (allowAtCredits || !credits) ? (
                                <span aria-hidden="true">
                                    {" · "}
                                    {tr("{n} s left", {
                                        n: credits
                                            ? countdown
                                            : Math.max(
                                                  0,
                                                  Math.ceil(
                                                      duration - position,
                                                  ),
                                              ),
                                    })}
                                </span>
                            ) : null}
                        </h2>
                        {!nextQuiet &&
                            willAdvance &&
                            (allowAtCredits || !credits) && (
                                <progress
                                    aria-label={tr("Time before next episode")}
                                    max={1}
                                    value={countdownFraction(
                                        credits
                                            ? countdown
                                            : duration - position,
                                        countdownSeconds,
                                    )}
                                />
                            )}
                        <p>{next?.Name}</p>
                        {!!runtimeLabel(next?.RunTimeTicks) && (
                            <p className="next-facts">
                                <Lengths>
                                    {`${runtimeLabel(next!.RunTimeTicks)} · ${endsAtLabel(Date.now() + next!.RunTimeTicks! / 1e4 / speed)}`}
                                </Lengths>
                            </p>
                        )}
                        {nextCardOverview(next?.Overview) && (
                            <p className="next-overview">
                                {nextCardOverview(next?.Overview)}
                            </p>
                        )}
                        <div
                            // Not shown: CSS class names.
                            className="next-actions action-row"
                        >
                            <button
                                className="primary"
                                onClick={() => {
                                    completionPick.current = undefined;
                                    void complete(next);
                                }}
                            >
                                {tr("Play now")}
                            </button>
                            {segment?.Type === "Outro" &&
                                !locked &&
                                !skipUsed.current.has(segmentKey) &&
                                (preferences.segments?.Outro ?? "Ask") ===
                                    "Ask" && (
                                    <button data-skip="true" onClick={skip}>
                                        {tr("Skip credits")}
                                    </button>
                                )}
                            <button
                                aria-label={
                                    nextQuiet
                                        ? undefined
                                        : nextIsTitle
                                          ? tr("Cancel next title")
                                          : tr("Cancel next episode")
                                }
                                onClick={() => {
                                    if (nextQuiet) {
                                        setNextPutAway(true);
                                        video.current?.focus();
                                        return;
                                    }
                                    setCancelNext(true);
                                    completionNext.current = null;
                                    if (
                                        completionDeferred.current &&
                                        viewing.current.stopped
                                    ) {
                                        void leave();
                                        return;
                                    }
                                    video.current?.focus();
                                }}
                            >
                                {nextQuiet ? tr("Not now") : tr("Cancel")}
                            </button>
                        </div>
                    </aside>
                )}
                {segment &&
                    !locked &&
                    !first &&
                    !(nextShown && segment.Type === "Outro") &&
                    !panel &&
                    !stripOpen &&
                    (preferences.segments?.[segment.Type as SegmentType] ??
                        "Ask") === "Ask" &&
                    !skipUsed.current.has(segmentKey) && (
                        <button
                            className="skip-segment"
                            data-skip="true"
                            onClick={skip}
                        >
                            {segment.Type === "Intro"
                                ? tr("Skip intro")
                                : segment.Type === "Recap"
                                  ? tr("Skip recap")
                                  : segment.Type === "Preview"
                                    ? tr("Skip preview")
                                    : segment.Type === "Commercial"
                                      ? tr("Skip commercial")
                                      : segment.Type === "Outro"
                                        ? tr("Skip credits")
                                        : tr("Skip segment")}
                        </button>
                    )}
            </div>
            {stripOpen && strip && (
                <PlayerStrip
                    client={client}
                    kind={strip}
                    playing={{ ...item, ...extras } as Item}
                    position={position}
                    list={queue}
                    choose={(to, index) => {
                        setStripOpen(false);
                        void goTo(to, { index });
                    }}
                    seek={seek}
                    close={closeStrip}
                />
            )}
            {controls && !stripOpen && (
                <div
                    className="player-controls"
                    data-away={first && !awake ? "" : undefined}
                    onFocusCapture={(e) => {
                        if (e.target instanceof HTMLElement)
                            lastControl.current = focusKey(e.target);
                    }}
                    onClick={(e) => e.stopPropagation()}
                >
                    <div className="player-top">
                        {logo ? (
                            <MediaImage
                                client={client}
                                className="playing-logo"
                                path={`Items/${encode(logo.id)}/Images/Logo?maxWidth=480&tag=${encode(logo.tag)}`}
                            />
                        ) : (
                            <span />
                        )}
                        <time>{clockTime(Date.now())}</time>
                    </div>
                    {!error && (
                        <div className="transport">
                            <button
                                className="skip-button"
                                disabled={noStream}
                                {...skipButton(-1)}
                                aria-label={
                                    // For translators: a player button that jumps back in the video.
                                    trn(
                                        skips.back,
                                        "Back {n} second",
                                        "Back {n} seconds",
                                    )
                                }
                                aria-keyshortcuts="J ArrowLeft"
                                title={trn(
                                    skips.back,
                                    "Back {n} second (J)",
                                    "Back {n} seconds (J)",
                                )}
                            >
                                <Icon name="back10" seconds={skips.back} />
                            </button>
                            <button
                                ref={playButton}
                                // Not shown: CSS class names.
                                className="primary play-button"
                                disabled={noStream}
                                onClick={toggle}
                                aria-label={
                                    paused
                                        ? // For translators: the button that starts a film or episode.
                                          tr("Play")
                                        : tr("Pause")
                                }
                                aria-keyshortcuts="K Space"
                                title={
                                    paused ? tr("Play (K)") : tr("Pause (K)")
                                }
                            >
                                <Icon name={paused ? "play" : "pause"} />
                            </button>
                            <button
                                className="skip-button"
                                disabled={noStream}
                                {...skipButton(1)}
                                aria-label={
                                    // For translators: a player button that jumps ahead in the video.
                                    trn(
                                        skips.forward,
                                        "Forward {n} second",
                                        "Forward {n} seconds",
                                    )
                                }
                                aria-keyshortcuts="L ArrowRight"
                                title={trn(
                                    skips.forward,
                                    "Forward {n} second (L)",
                                    "Forward {n} seconds (L)",
                                )}
                            >
                                <Icon
                                    name="forward10"
                                    seconds={skips.forward}
                                />
                            </button>
                            {next && !together.host.participating && (
                                <button
                                    // Not shown: CSS class names.
                                    className="skip-button next-button"
                                    aria-label={nextHeading}
                                    title={
                                        next.Name
                                            ? nextIsTitle
                                                ? tr("Next title: {title}", {
                                                      title: next.Name,
                                                  })
                                                : tr("Next episode: {title}", {
                                                      title: next.Name,
                                                  })
                                            : nextHeading
                                    }
                                    onClick={() => void goTo(next)}
                                >
                                    <Icon name="next" />
                                </button>
                            )}
                        </div>
                    )}
                    <div className="player-bar">
                        {sleepCaption && (
                            <p className="sleep-caption">{sleepCaption}</p>
                        )}
                        <div className="player-heading">
                            <button
                                // Not shown: CSS class names.
                                className="icon-control leave-button"
                                aria-label={tr("Stop and go back")}
                                title={tr("Stop and go back")}
                                onClick={() => leave()}
                            >
                                <Icon name="back" />
                            </button>
                            <div className="player-title">
                                {series && (
                                    <p className="player-series">{series}</p>
                                )}
                                <h1>
                                    {series && episodeMarker(item) && (
                                        <span className="player-code">
                                            {episodeMarker(item)}{" "}
                                            <span aria-hidden="true">· </span>
                                        </span>
                                    )}
                                    {episodeTitle(item)}
                                </h1>
                            </div>
                            {remains && (
                                <span className="ends-at">
                                    {remains.left}
                                    <span className="ends-clock">
                                        {" · " + remains.ends}
                                    </span>
                                </span>
                            )}
                        </div>
                        <div className="player-timeline">
                            <button
                                ref={positionButton}
                                className="current-position"
                                onClick={(e) =>
                                    openPanel("Seek", e.currentTarget)
                                }
                                aria-label={
                                    duration
                                        ? tr(
                                              "Current position {position} of {total}. Seek",
                                              {
                                                  position:
                                                      clockLabel(position),
                                                  total: clockLabel(duration),
                                              },
                                          )
                                        : tr(
                                              "Current position {position}. Seek",
                                              {
                                                  position:
                                                      clockLabel(position),
                                              },
                                          )
                                }
                            >
                                {clockLabel(shownAt)}
                            </button>
                            <div
                                className="player-track"
                                onPointerMove={(e) => {
                                    if (e.pointerType !== "mouse" || !duration)
                                        return;
                                    const box =
                                        e.currentTarget.getBoundingClientRect();
                                    const across =
                                        (e.clientX - box.left) / box.width;
                                    const rtl =
                                        getComputedStyle(e.currentTarget)
                                            .direction === "rtl";
                                    setHoverAt(
                                        Math.min(
                                            1,
                                            Math.max(
                                                0,
                                                rtl ? 1 - across : across,
                                            ),
                                        ) * duration,
                                    );
                                }}
                                onPointerLeave={() => setHoverAt(undefined)}
                            >
                                {track}
                                <input
                                    id="seek"
                                    aria-label={tr("Position")}
                                    type="range"
                                    min="0"
                                    max={duration || 1}
                                    step="any"
                                    value={shownAt}
                                    onChange={(e) =>
                                        setSeekPreview(+e.target.value)
                                    }
                                    onPointerUp={(e) =>
                                        seek(
                                            +(e.target as HTMLInputElement)
                                                .value,
                                        )
                                    }
                                    onKeyUp={(e) => {
                                        if (
                                            [
                                                "ArrowLeft",
                                                "ArrowRight",
                                                "Home",
                                                "End",
                                                "PageUp",
                                                "PageDown",
                                            ].includes(e.key)
                                        )
                                            seek(
                                                e.key === "End"
                                                    ? duration
                                                    : e.key === "Home"
                                                      ? 0
                                                      : +(
                                                            e.target as HTMLInputElement
                                                        ).value,
                                            );
                                    }}
                                    aria-valuetext={
                                        duration
                                            ? // For translators: read out for the place in a video, "1:02:03 of 2:10:00".
                                              tr("{position} of {total}", {
                                                  position: clockLabel(
                                                      seekPreview ?? position,
                                                  ),
                                                  total: clockLabel(duration),
                                              })
                                            : clockLabel(
                                                  seekPreview ?? position,
                                              )
                                    }
                                    disabled={!decision || !duration}
                                />
                                {!panel && preview}
                            </div>
                            {plausibleDuration(duration) && (
                                <span className="total-time" aria-hidden="true">
                                    {clockLabel(duration)}
                                </span>
                            )}
                        </div>
                        <div
                            className="track-controls"
                            onKeyDown={(e) => {
                                // One more Down from the lowest row.
                                if (
                                    e.key !== "ArrowDown" ||
                                    !strip ||
                                    error ||
                                    e.target instanceof HTMLInputElement
                                )
                                    return;
                                e.preventDefault();
                                e.stopPropagation();
                                if (!e.repeat)
                                    openStrip(e.target as HTMLElement);
                            }}
                        >
                            <button
                                className="bar-button"
                                aria-label={tr("Audio & subtitles")}
                                aria-haspopup="dialog"
                                data-opens="Tracks"
                                onClick={(e) =>
                                    openPanel("Tracks", e.currentTarget)
                                }
                                disabled={!!error}
                            >
                                <Icon name="cc" />
                                <span>{tr("Audio & subtitles")}</span>
                            </button>
                            <button
                                // Not shown: CSS class names.
                                className="bar-button more-control"
                                aria-haspopup="dialog"
                                data-opens="More"
                                onClick={(e) =>
                                    openPanel("More", e.currentTarget)
                                }
                            >
                                <Icon name="quality" />
                                <span>{tr("Options")}</span>
                            </button>
                            {strip && (
                                <button
                                    // Not shown: CSS class names.
                                    className="bar-button strip-button"
                                    aria-label={stripName!}
                                    aria-expanded={false}
                                    title={stripName!}
                                    disabled={!!error}
                                    onClick={(e) => openStrip(e.currentTarget)}
                                >
                                    <Icon
                                        name={
                                            strip === "Chapters"
                                                ? "chapters"
                                                : "list"
                                        }
                                    />
                                    <span>{stripName}</span>
                                </button>
                            )}
                            <span className="bar-space" />
                            {volumeControl}
                            {orientationLockable && (
                                <button
                                    // Not shown: CSS class names.
                                    className="icon-control orientation-control"
                                    aria-label={
                                        orientation
                                            ? tr("Portrait")
                                            : tr("Landscape")
                                    }
                                    title={
                                        orientation
                                            ? tr("Turn upright")
                                            : tr("Turn sideways")
                                    }
                                    onClick={() => void rotate()}
                                >
                                    <Icon name="rotate" />
                                </button>
                            )}
                            {fullscreenAvailable && (
                                <FullscreenButton
                                    on={fullscreen}
                                    toggle={toggleFullscreen}
                                />
                            )}
                        </div>
                    </div>
                </div>
            )}
            {!controls && !panel && seekPreview !== undefined && (
                // Seeking with the controls away still shows where in the film it lands.
                <div className="seek-strip" aria-hidden="true">
                    <span>{clockLabel(seekPreview)}</span>
                    <div className="player-track">
                        {track}
                        {preview}
                    </div>
                    <span>{duration ? clockLabel(duration) : ""}</span>
                </div>
            )}
            {chain.timer.asleep && (
                <button
                    className="sleep-curtain"
                    autoFocus
                    onClick={() => {
                        chain.timer.wake();
                        setNow(performance.now());
                    }}
                >
                    {tr("Sleep timer ended")} · {tr("Wake screen")}
                </button>
            )}
            {controls && qualityMessage && !panel && !ringShown && (
                <p className="quality-reduction" role="status">
                    {qualityMessage}
                </p>
            )}
            <dialog
                ref={panelElement}
                className={`player-panel${panelAnchor ? " player-popover" : ""}`}
                style={
                    panelAnchor &&
                    ({
                        "--from-start": `${panelAnchor.x}px`,
                        "--from-foot": `${panelAnchor.y}px`,
                    } as React.CSSProperties)
                }
                aria-label={panel ? panelTitle(panel) : tr("Player controls")}
                onCancel={(e) => {
                    e.preventDefault();
                    closePanel();
                }}
                onClick={(e) => {
                    if (e.target === e.currentTarget) closePanel();
                }}
                onKeyDownCapture={(e) => {
                    if (
                        e.target instanceof HTMLSelectElement &&
                        (e.key === "ArrowLeft" || e.key === "ArrowRight")
                    )
                        return;
                    if (
                        e.target instanceof Element &&
                        e.target.closest("dialog") !== e.currentTarget
                    )
                        return;
                    if (
                        panel === "More" &&
                        !e.ctrlKey &&
                        !e.altKey &&
                        !e.metaKey &&
                        ["m", "f"].includes(e.key.toLowerCase())
                    ) {
                        e.preventDefault();
                        e.stopPropagation();
                        if (!e.repeat) {
                            if (e.key.toLowerCase() === "m") toggleMute();
                            else toggleFullscreen();
                        }
                        return;
                    }
                    if (e.key === "Escape" || e.key === "Backspace") {
                        e.preventDefault();
                        e.stopPropagation();
                        if (!e.repeat) back();
                    } else if (
                        e.target instanceof HTMLInputElement &&
                        e.target.type === "range" &&
                        [
                            "ArrowLeft",
                            "ArrowRight",
                            "Home",
                            "End",
                            "PageUp",
                            "PageDown",
                        ].includes(e.key)
                    ) {
                        // Keep the slider's native adjustment; the player's
                        // shortcuts must not also seek or change focus.
                        e.stopPropagation();
                    } else if (e.key.startsWith("Arrow")) {
                        e.preventDefault();
                        e.stopPropagation();
                        // Playback info's text scrolls with Up/Down before focus moves on.
                        const scroller = (
                            document.activeElement as HTMLElement | null
                        )?.closest<HTMLElement>("[data-scroll]");
                        if (
                            scroller &&
                            e.currentTarget.contains(scroller) &&
                            (e.key === "ArrowDown" || e.key === "ArrowUp")
                        ) {
                            const down = e.key === "ArrowDown";
                            if (
                                down
                                    ? scroller.scrollTop +
                                          scroller.clientHeight <
                                      scroller.scrollHeight - 1
                                    : scroller.scrollTop > 0
                            ) {
                                scroller.scrollTop += down ? 64 : -64;
                                return;
                            }
                        }
                        if (e.repeat) return;
                        const nodes = [
                            ...e.currentTarget.querySelectorAll<HTMLElement>(
                                "button:not([disabled]),input:not([disabled]),select:not([disabled]),[data-scroll],summary",
                            ),
                        ].filter((n) => n.getClientRects().length);
                        const current = nodes.indexOf(
                            document.activeElement as HTMLElement,
                        );
                        // Earlier, Reset and Later stand on one line: Left and Right go along it, Up and Down leave it.
                        const line =
                                document.activeElement?.closest(
                                    ".subtitle-delay",
                                ),
                            along =
                                e.key === "ArrowLeft" || e.key === "ArrowRight",
                            back = e.key === "ArrowLeft" || e.key === "ArrowUp";
                        if (line) {
                            const inLine = nodes.filter((n) =>
                                    line.contains(n),
                                ),
                                beside = along
                                    ? nodes[current + (back ? -1 : 1)]
                                    : undefined,
                                beyond =
                                    nodes[
                                        nodes.indexOf(
                                            back ? inLine[0] : inLine.at(-1)!,
                                        ) + (back ? -1 : 1)
                                    ];
                            if (!along) {
                                beyond?.focus();
                                beyond?.scrollIntoView({ block: "nearest" });
                                return;
                            }
                            if (beside && line.contains(beside)) {
                                beside.focus();
                                return;
                            }
                        }
                        // Audio and subtitles side by side: Left and Right cross between them.
                        const column = document.activeElement?.closest(
                                // Not shown: CSS selector.
                                ".track-lists > section",
                            ),
                            other = [
                                ...(column?.parentElement?.children ?? []),
                            ].find((n) => n !== column);
                        if (
                            column &&
                            other &&
                            (e.key === "ArrowLeft" || e.key === "ArrowRight")
                        ) {
                            const from = column.getBoundingClientRect().left,
                                to = other.getBoundingClientRect().left;
                            if (from !== to) {
                                if (to > from === (e.key === "ArrowRight"))
                                    other
                                        .querySelector<HTMLElement>(
                                            '[role="radio"][aria-checked="true"], button:not([disabled])',
                                        )
                                        ?.focus();
                                return;
                            }
                        }
                        // Past the end of a long text, Down reaches Done.
                        if (
                            scroller &&
                            e.key === "ArrowDown" &&
                            current === nodes.length - 1
                        ) {
                            e.currentTarget
                                .querySelector<HTMLElement>(
                                    ".player-panel-done",
                                )
                                ?.focus();
                            return;
                        }
                        const offset =
                            e.key === "ArrowUp" || e.key === "ArrowLeft"
                                ? -1
                                : 1;
                        const target =
                            nodes[
                                Math.max(
                                    0,
                                    Math.min(
                                        nodes.length - 1,
                                        current + offset,
                                    ),
                                )
                            ];
                        target?.focus();
                        target?.scrollIntoView({ block: "nearest" });
                    }
                }}
            >
                <div className="player-panel-top">
                    {panelParent && (
                        <button
                            className="icon-control"
                            aria-label={tr("Back to Options")}
                            onClick={backToOptions}
                        >
                            <Icon name="back" />
                        </button>
                    )}
                    <h2>{panel && panelTitle(panel)}</h2>
                    <button
                        className="player-panel-done"
                        data-panel-first
                        onClick={closePanel}
                    >
                        {tr("Done")}
                    </button>
                </div>
                {/* PLAY-25: the reset explanation sits under the title, outside the
                    scrolling body, so it is never below the fold. */}
                {panel === "Speed" && (
                    <p role="status" className="player-panel-status">
                        {speedMessage}
                    </p>
                )}
                {/* The body scrolls; the title and Done stay in view. */}
                <div className="player-panel-body">
                    {panel === "Quality" && (
                        <section>
                            <label>
                                {tr("Connection profile")}{" "}
                                <select
                                    value={network}
                                    onChange={(e) =>
                                        requestQuality(
                                            quality.current.overrideMbps,
                                            e.target.value as QualityNetwork,
                                        )
                                    }
                                >
                                    {(["Home", "Remote", "Metered"] as const)
                                        .filter(
                                            (n) =>
                                                n !== "Metered" ||
                                                network === n ||
                                                mobileDataHere(),
                                        )
                                        .map((n) => (
                                            <option key={n} value={n}>
                                                {n === "Home"
                                                    ? trIn(
                                                          "a connection",
                                                          "Home",
                                                      )
                                                    : n === "Remote"
                                                      ? trIn(
                                                            "a connection",
                                                            "Remote",
                                                        )
                                                      : tr("Metered")}
                                            </option>
                                        ))}
                                </select>
                            </label>
                            <p>
                                {qualityContext(
                                    network,
                                    configuredMbps * 1_000_000,
                                )}
                            </p>
                            <div
                                role="radiogroup"
                                aria-label={trIn("video or sound", "Quality")}
                            >
                                {qualityChoices.map((mbps) => (
                                    <button
                                        role="radio"
                                        key={mbps ?? "auto"}
                                        aria-checked={
                                            quality.current.overrideMbps ===
                                            mbps
                                        }
                                        onClick={() => {
                                            requestQuality(mbps);
                                            closePanel();
                                        }}
                                    >
                                        {qualityLabel(mbps)}
                                    </button>
                                ))}
                            </div>
                        </section>
                    )}
                    {panel === "Dialogue boost" && dialogue.view}
                    {panel === "Sleep timer" && (
                        <div role="radiogroup" aria-label={tr("Sleep timer")}>
                            {sleepOptions.map((choice) => (
                                <button
                                    key={choice}
                                    role="radio"
                                    aria-checked={chain.timer.choice === choice}
                                    onClick={() => {
                                        chain.timer.choose(
                                            choice,
                                            performance.now(),
                                        );
                                        setNow(performance.now());
                                        closePanel();
                                    }}
                                >
                                    {sleepLabel(
                                        choice,
                                        item.Type !== "Episode",
                                    )}
                                </button>
                            ))}
                        </div>
                    )}
                    {panel === "Subtitle appearance" && (
                        <CaptionEditor
                            value={{
                                subtitleSize:
                                    preferences.subtitleSize ?? "System",
                                subtitleBackground:
                                    preferences.subtitleBackground ?? "System",
                                subtitleStyle: normalizeSubtitleStyle(
                                    preferences.subtitleStyle,
                                ),
                            }}
                            change={(v) => {
                                try {
                                    onCaptions?.(v);
                                } catch {
                                    setNotice({
                                        text: tr(
                                            "Could not save subtitle settings.",
                                        ),
                                    });
                                }
                            }}
                        />
                    )}
                    {panel === "More" && (
                        <div className="more-tools">{secondaryTools}</div>
                    )}
                    {panel === "Speed" && (
                        <div>
                            <div
                                role="radiogroup"
                                aria-label={tr("Playback speed")}
                            >
                                {SPEEDS.map((rate) => (
                                    <button
                                        key={rate}
                                        role="radio"
                                        aria-checked={speed === rate}
                                        onClick={() => chooseSpeed(rate)}
                                    >
                                        {rate === 1
                                            ? tr("1× (normal)")
                                            : rateLabel(rate)}
                                    </button>
                                ))}
                            </div>
                            <p className="muted">
                                {decision?.method === "Transcode"
                                    ? sentences([
                                          tr(
                                              "Pitch is preserved. Speed applies to this video only.",
                                          ),
                                          tr(
                                              "The server is converting this video, so faster speeds may pause to buffer.",
                                          ),
                                      ])
                                    : tr(
                                          "Pitch is preserved. Speed applies to this video only.",
                                      )}
                            </p>
                        </div>
                    )}
                    {panel === "Info" && info()}
                    {panel === "Shortcuts" && <ShortcutList />}
                    {panel === "Seek" ? (
                        <div>
                            {preview}
                            <p>
                                {duration
                                    ? tr("Position {position} of {total}", {
                                          position: clockLabel(position),
                                          total: clockLabel(duration),
                                      })
                                    : tr("Position {position}", {
                                          position: clockLabel(position),
                                      })}
                            </p>
                            <div className="transport">
                                <button
                                    data-panel-first
                                    onClick={() => seekStep(-skips.back)}
                                >
                                    {trn(
                                        skips.back,
                                        "Back {n} second",
                                        "Back {n} seconds",
                                    )}
                                </button>
                                <button onClick={() => seekStep(skips.forward)}>
                                    {trn(
                                        skips.forward,
                                        "Forward {n} second",
                                        "Forward {n} seconds",
                                    )}
                                </button>
                            </div>
                        </div>
                    ) : null}
                    {panel === "Tracks" && (
                        <div className="track-lists">
                            <section>
                                <h3>{tr("Audio")}</h3>
                                {trackList("Audio")}
                                {audio.length > 0 && dialogue.delayView}
                            </section>
                            <section>
                                <h3>{tr("Subtitles")}</h3>
                                {trackList("Subtitles")}
                                {/* PLAY-11: timing is offered only for a text track the player renders;
                                burned-in subtitles get one line, and Off gets nothing. */}
                                {timingSection(subtitleIndex >= 0, burned) !==
                                    "Hidden" && (
                                    <section
                                        className="subtitle-timing"
                                        aria-label={tr("Subtitle timing")}
                                    >
                                        {burned ? (
                                            <p className="muted">
                                                {burnedTimingText()}
                                            </p>
                                        ) : (
                                            <>
                                                <p
                                                    className="subtitle-delay-value"
                                                    aria-live="polite"
                                                >
                                                    {subtitleDelayLabel(
                                                        subtitleDelay,
                                                    )}
                                                </p>
                                                <div className="subtitle-delay">
                                                    <button
                                                        disabled={
                                                            !canStepDelay(
                                                                subtitleDelay,
                                                                -1,
                                                            )
                                                        }
                                                        onClick={() =>
                                                            setSubtitleDelay(
                                                                (v) =>
                                                                    stepDelay(
                                                                        v,
                                                                        -1,
                                                                    ),
                                                            )
                                                        }
                                                    >
                                                        {trIn(
                                                            "subtitle timing",
                                                            "Earlier",
                                                        )}
                                                    </button>
                                                    <button
                                                        onClick={() =>
                                                            setSubtitleDelay(0)
                                                        }
                                                    >
                                                        {tr("Reset")}
                                                    </button>
                                                    <button
                                                        disabled={
                                                            !canStepDelay(
                                                                subtitleDelay,
                                                                1,
                                                            )
                                                        }
                                                        onClick={() =>
                                                            setSubtitleDelay(
                                                                (v) =>
                                                                    stepDelay(
                                                                        v,
                                                                        1,
                                                                    ),
                                                            )
                                                        }
                                                    >
                                                        {trIn(
                                                            "subtitle timing",
                                                            "Later",
                                                        )}
                                                    </button>
                                                </div>
                                                <p className="subtitle-delay-help">
                                                    {timingHelpText()}
                                                </p>
                                            </>
                                        )}
                                    </section>
                                )}
                                <button
                                    className="option-row"
                                    onClick={() =>
                                        setPanel(
                                            // Not shown: panel identifier.
                                            "Subtitle appearance",
                                        )
                                    }
                                >
                                    <span>{tr("Subtitle appearance")}</span>
                                    <Icon name="chevron-right" />
                                </button>
                                <FindSubtitles
                                    face={{
                                        className: "option-row",
                                        children: (
                                            <>
                                                <span>
                                                    {tr("Find subtitles")}
                                                </span>
                                                <Icon name="chevron-right" />
                                            </>
                                        ),
                                    }}
                                    client={client}
                                    item={item}
                                    source={activeSource}
                                    selectedAudio={audioIndex}
                                    onAdded={(added, language) => {
                                        if (
                                            leaving.current ||
                                            !activeSource ||
                                            activeSource.Id !==
                                                viewing.current.decision?.source
                                                    .Id
                                        )
                                            return;
                                        closePanel();
                                        trackOrigins.current.subtitle = true;
                                        pickedAt.current =
                                            viewing.current.position;
                                        change(
                                            added.audioIndex < 0
                                                ? undefined
                                                : added.audioIndex,
                                            added.subtitleIndex,
                                        );
                                        setAnnouncement(
                                            tr(
                                                "Added. Subtitles switched to {language}.",
                                                { language },
                                            ),
                                        );
                                    }}
                                />
                            </section>
                        </div>
                    )}
                    {panel === "Chapters" && (
                        <div className="chapter-list">
                            {chapters.map((c, i) => (
                                <button
                                    key={i}
                                    aria-current={
                                        i === currentChapter
                                            ? "true"
                                            : undefined
                                    }
                                    onClick={() => {
                                        seek(
                                            Math.max(
                                                0,
                                                (c.StartPositionTicks ?? 0) /
                                                    1e7,
                                            ),
                                        );
                                        closePanel();
                                    }}
                                >
                                    {c.ImageTag && (
                                        <MediaImage
                                            client={client}
                                            path={`Items/${encode(item.Id)}/Images/Chapter/${i}?tag=${encode(c.ImageTag)}&maxWidth=320`}
                                        />
                                    )}
                                    <span>
                                        {c.Name ||
                                            tr("Chapter {n}", {
                                                n: i + 1,
                                            })}{" "}
                                        ·{" "}
                                        {clockLabel(
                                            (c.StartPositionTicks ?? 0) / 1e7,
                                        )}
                                        {i === currentChapter &&
                                            " · " +
                                                // For translators: marks the chapter that is playing.
                                                tr("Now")}
                                    </span>
                                </button>
                            ))}
                        </div>
                    )}
                </div>
            </dialog>
            {nextState === "failed" && ended.current && (
                <p role="status">
                    {nextIsTitle
                        ? tr(
                              "Next title lookup failed. Return to details and try again.",
                          )
                        : tr(
                              "Next episode lookup failed. Return to details and try again.",
                          )}
                </p>
            )}
        </section>
    );
}
