/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { homeVectorOperations } from "./home-vector-adapter";
import {
    detailDisplayedUserData,
    detailSeasonShownWatched,
    reportedStop,
} from "./detail-return";
import { runDvrVector } from "./live-dvr-vectors";
import { livePresentationVectors } from "./live-presentation-vectors";
import { livePosition } from "./live-player";
import {
    guidePrograms,
    sortedChannels,
    onAir,
    guidePreview,
    programQuery,
    refreshDue,
    acceptGuidePage,
    guideActionAllowed,
} from "./live-guide";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { describe, it, expect } from "vitest";
import {
    wholePicture,
    LumaFrame,
    PictureBand,
    PictureBandRules,
    PictureBandWatch,
    pictureZoomFrame,
    pictureOrientation,
    frameDisplayAspect,
    addressCandidates,
    asksFirst,
    suggestedAddress,
    authorization,
    sameOrigin,
    resolve,
    stripApiKey,
    resumeStartMs,
    ticksFromNanoseconds,
    progressReport,
    stopReport,
    assembleHome,
    browserProfile,
} from "./index";
import {
    decodeSettings,
    validateBitrate,
    validateMaxStreamingBitrate,
    defaultStream,
    audioTrackIndex,
    captionLanguage,
    captionIndex,
    userConfiguration,
    endPosition,
    activeSegment,
    nextCard,
    nextCompletes,
    nextTrigger,
    nextCardOverview,
    gridVerticalMove,
    nextCountdown,
    nextAdjacency,
    imageUrl,
    chapterImageUrl,
    trickplaySheetUrl,
    protocolDecision,
    decisionProjection,
    seekRequired,
    seekStart,
    seekUrl,
    audioEncodes,
    preserveVideo,
    urlProjection,
    ParityCatalogClient,
    playbackRequest,
    serverLabel,
    searchDuplicateLabels,
} from "./parity";
import { referenceProfile, referenceCompatibility } from "./reference-profile";
import * as rc26 from "./rc26";
import * as rc28 from "./rc28";
import * as playbackInformation from "./playback-information";
import * as playbackFormats from "./playback-formats";
import * as catalogReturn from "./catalog-return";
import {
    controlProjection,
    controlSuites,
    reduceQueue,
    runControlCase,
} from "./control";
import {
    playerSuites,
    playerOperations,
    tuningOperations,
    playerVector,
} from "./player-vector-adapter";
import { playerTrackLabels } from "../../src/player-track-labels";
import { browseSliceVectors } from "./browse-slice-vectors.test-support";
import * as cardPresentation from "./catalog-presentation";
import { discoveryRequest, photoRequest } from "./discovery";
import * as family from "./detail-family";
import { HeroSwitch } from "./hero-switch";
import { normalizeHomePreferences } from "./home-editor";
import * as choices from "./viewer-settings";
import * as playChoice from "./play-choice";
import { heldSeekStep } from "./player-input";
import { WhoAnswers } from "./who-answers";
import { narrowedSearch, searchTypes } from "./catalog-search";
import { reduceOutbox, type OutboxEntry, type OutboxEvent } from "./outbox";
import { lookWaitMs, playbackReachText, serverReach } from "./server-reach";
import * as browse from "../../src/library-browse";
import { runSyncStayVector } from "./sync-stay";
import { lyricLineAt, parseLyrics } from "./music-lyrics";
import * as musicCatalog from "./music-catalog";
import * as musicBrowse from "./music-browse";
import * as musicPhoto from "./music-photo";
import * as musicQueue from "./music-queue";
import * as musicSession from "./music-session";
import * as musicReports from "./music-reports";
import * as musicQuality from "./music-quality";
import * as musicPlaylists from "./music-playlists";
import * as playbackStart from "./playback-start";
import * as playbackSettings from "./playback-settings";
import { PlaybackSettingsPresentation } from "./settings-presentation";
import {
    touchTransportPlacement,
    type LayoutRect,
} from "./touch-transport-placement";
import * as touchWindow from "./touch-player-window";
import * as seerr from "./seerr";
import * as serverHeaders from "./server-headers";
import * as accountStore from "./account-store";
import * as quickConnect from "./quick-connect";
import * as profileLock from "./profile-lock";
import * as remoteTargets from "./remote-targets";
import * as remoteWire from "./remote-wire";
import * as remoteReceive from "./remote-receive";
import * as remoteController from "./remote-controller";
import * as remoteQueue from "./remote-queue";
import * as syncTiming from "./sync-timing";
import * as syncProtocol from "./sync-protocol";
import * as syncPresentation from "./sync-presentation";
import * as syncDeparture from "./sync-departure";
import * as syncHost from "./sync-host";
import * as castCapability from "./cast-capability";
import * as castQueue from "./cast-queue";
import * as castSession from "./cast-session";
import * as castHandoff from "./cast-handoff";
function decodeLuma(rows: string[]): LumaFrame {
    const width = rows[0].length / 2;
    const luma = new Uint8Array(width * rows.length);
    for (const [y, row] of rows.entries()) {
        if (row.length !== width * 2 || !/^(?:[0-9a-f]{2})+$/i.test(row)) {
            throw new Error("Invalid picture-band hex row " + y);
        }
        for (let x = 0; x < width; x++) {
            luma[y * width + x] = parseInt(row.slice(2 * x, 2 * x + 2), 16);
        }
    }
    return new LumaFrame(width, rows.length, luma);
}

function expectBand(
    actual: PictureBand | null,
    expected: { top: number; bottom: number } | null,
) {
    if (actual === null || expected === null) {
        expect(actual).toEqual(expected);
        return;
    }
    expect(Math.abs(actual.top - expected.top)).toBeLessThanOrEqual(0.0001);
    expect(Math.abs(actual.bottom - expected.bottom)).toBeLessThanOrEqual(
        0.0001,
    );
}

const spec =
    process.env.PICTURESHOW_SPEC ??
    fileURLToPath(new URL("../../../spec", import.meta.url));
// Suites intentionally excluded on web, each with why a browser cannot or should not run it.
const browserExcludedSuites: Record<string, string> = {
    "join-exchange":
        "owed: letting a device in by joining (JOIN-02) isn't on the web yet",
    "hdr10-base":
        "a page can't choose the browser's decoder, so it never asks for a faulty Dolby Vision layer",
    "frame-rate-match": "a browser has no control of the display refresh rate",
    "playback-engine": "a browser has one HTML5 media engine",
    "music-offline": "no in-app offline downloads in the browser at launch",
    "offline-job": "no in-app offline downloads in the browser at launch",
    "offline-budget": "no in-app offline downloads in the browser at launch",
    "offline-resume": "no in-app offline downloads in the browser at launch",
    "offline-manifest": "no in-app offline downloads in the browser at launch",
    "offline-plan": "no in-app offline downloads in the browser at launch",
    "offline-reconnect": "no in-app offline downloads in the browser at launch",
    "offline-next": "no in-app offline downloads in the browser at launch",
    "offline-detail-source":
        "no in-app offline downloads in the browser at launch",
    "offline-fmp4": "no in-app offline downloads in the browser at launch",
    "playback-settings-layout":
        "Android Compose measured dp/dialog layout profile with no pure rule function",
    "player-control-affordances":
        "Android Compose measured pixel-ink and TV overflow profile with no pure rule function",
    "sync-phone-player-chrome":
        "Android Compose measured phone player chrome/scrim pixel profile with no pure rule function",
    "sync-phone-quality-cue":
        "Android Compose measured phone quality-cue/dialog settle profile with no pure rule function",
    "sync-phone-remote-chrome":
        "Android Compose measured phone remote bar/scroll-thumb pixel profile with no pure rule function",
    "sync-phone-remote-search":
        "Android Compose measured phone IME/viewport geometry profile with no pure rule function",
    "sync-phone-surfaces":
        "Android Compose measured compact phone transport reveal profile with no pure rule function",
    "sync-tv-surfaces":
        "Android TV Compose measured focus-mark/divider/IME paint profile with no pure rule function",
    "sync-tv-rhythm":
        "Android TV Compose 156 dpi spacing and typography paint profile with no pure rule function",
    "sync-tv-attention":
        "Android TV Compose focus contrast and reading-order measurement profile with no pure rule function",
    "sync-tv-structure-discovery":
        "Android TV Compose panel scroll-indicator contrast and focus measurement profile with no pure rule function",
};
const catalogSuites = new Set([
    "title-lists",
    "shell",
    "home-hero",
    "browse-cards",
    "detail-actions",
    "seek-previews",
    "detail-facts",
    "detail-family",
    "personal-discovery",
    "search-presentation",
    "discovery",
    "grid-navigation",
]);
const musicSuites = new Set([
    "music-catalog",
    "music-queue",
    "music-session",
    "music-reports",
    "music-quality",
    "music-playlists",
    "music-browse",
    "music-photo",
]);
const remoteSuites = new Set([
    "remote-targets",
    "remote-wire",
    "remote-receive",
    "remote-reconnect",
    "remote-queue",
]);
const syncCoreSuites = new Set([
    "sync-clock",
    "sync-drift",
    "sync-state",
    "sync-queue",
    "sync-presentation",
    "sync-completion",
    "sync-source",
    "sync-departure",
    "sync-chip-name",
    "sync-local-display",
    "sync-player-intent-presentation",
]);
const syncHostSuites = new Set([
    "sync-application",
    "sync-completion-reporting",
    "sync-create-queue",
    "sync-membership-registration",
    "sync-route-consent",
    "sync-socket-readiness",
    "sync-rate-presentation",
    "sync-speed-intent-origin",
    "sync-group-social-summary-and-picker-role",
    "sync-tv-player-coherence",
]);
const castSuites = new Set([
    "cast-capability",
    "cast-queue",
    "cast-session",
    "cast-handoff",
]);
const homeBrowse: Record<string, (i: any) => unknown> = {
    ...homeVectorOperations,
    "library-filter-parameters": (i) => browse.filterParameters(i),
    "library-filter-remove": (i) => browse.withoutConstraint(i.filters, i.key),
    "filter-presentation": (i) => ({
        keys: browse.constraintKeys(i.filters),
        active: browse.constraintKeys(i.filters).length > 0,
        empty: browse.filteredEmptyLabel(i.collectionType),
        ...(i.remove
            ? {
                  remaining: browse.constraintKeys(
                      browse.withoutConstraint(i.filters, i.remove),
                  ),
              }
            : {}),
    }),
    "filter-constraint-label": (i) => browse.constraintLabel(i.filters, i.key),
    "resolution-summary": (i) => browse.resolutionSummary(i.resolution),
    "title-count-label": (i) =>
        browse.titleCountLabel(i.count, i.exact ?? true),
    "sort-direction-label": (i) => browse.sortDirectionLabel(i.descending),
    "library-browse-scope": (i) => browse.libraryBrowseScope(i.collectionType),
    "letter-jump": (i) => browse.letterJump(i.sortNames, i.letter),
    "collection-play-scope": (i) =>
        browse.collectionPlayScope(i.type, i.collectionType),
    "queue-limit": () => browse.QUEUE_LIMIT,
    "missing-item-label": (i) => family.missingLabel(i.item, i.today),
    "detail-play-item": (i) =>
        family.playItem(i.item, i.nextUp, i.episodes)?.Id ?? null,
};
const viewerSettingsExcluded: Record<string, string> = {
    "downloads-starting-limit": "no in-app offline downloads in the browser",
    "discovered-server-label":
        "a browser cannot look for servers on the network",
    "server-choices":
        "a browser cannot look for servers on the network, so it has only the servers used before to offer",
    "louder-sample": "the browser mixes the sound down itself",
};
const viewerSettings: Record<string, (i: any) => unknown> = {
    "player-choices": (i) => choices.playerChoices(JSON.parse(i.raw)),
    "held-step": (i) => heldSeekStep(i.heldMs, i.durationMs, i.baseMs),
    "controls-timeout": (i) =>
        choices.controlsTimeout(i.controlsSeconds, i.automaticMs),
    "settings-groups": (i) => choices.settingsGroupTitles(i.downloads),
    "next-up-query": (i) => choices.nextUpParameters(i, new Date(i.now)),
    "search-types": (i) => {
        const names: Record<string, string> = {
                Movies: "MOVIES",
                Shows: "SHOWS",
                "TV Shows": "SHOWS",
                Episodes: "EPISODES",
                People: "PEOPLE",
                Collections: "COLLECTIONS",
                Playlists: "PLAYLISTS",
                Albums: "ALBUMS",
                Songs: "SONGS",
                Artists: "ARTISTS",
            },
            kinds = i.titles.map((title: string) => names[title] ?? title),
            shown = narrowedSearch(kinds, i.chosen);
        return {
            types: searchTypes(kinds),
            rows: i.titles.filter((_: string, at: number) =>
                shown.includes(kinds[at]),
            ),
        };
    },
    "library-filter-query": (i) => browse.filterParameters(i.filters, i.shows),
    "watch-state": (i) =>
        Object.fromEntries(
            Object.entries(
                browse.withWatchState(i.filters, i.key, i.on),
            ).filter(([, value]) => value !== false),
        ),
    "filter-languages": (i) => browse.filterLanguages(i.facets),
    conversion: (i) => conversionRequest(i),
};
/** A browser that decodes H.264, HEVC and AV1, asked for a 4K file it could play as it is. */
function conversionRequest(i: any) {
    const tuning = choices.conversionChoices(i);
    // Music, and a repair that needs the picture copied, are never touched by these choices.
    const applied = i.audio || i.requireVideoStreamCopy ? undefined : tuning;
    const probe = (type: string) => /avc1|hvc1|hev1|av01|mp4a/.test(type);
    const profile: any = browserProfile(
        probe,
        undefined,
        undefined,
        undefined,
        applied ?? { ...tuning, convert: "WhenNeeded" },
    );
    const width = profile.CodecProfiles?.[0].Conditions.find(
        (c: any) => c.Property === "Width",
    );
    const videos = profile.TranscodingProfiles.flatMap((t: any) =>
        t.VideoCodec.split(","),
    );
    return {
        directPlay:
            !applied ||
            (applied.playOriginals && applied.convert !== "Everything"),
        directStream: false,
        copyVideo: applied?.convert !== "Everything",
        playsAv1: videos.includes("av1"),
        widest: width ? Number(width.Value) : 3840,
        firstConverted: profile.TranscodingProfiles[0].VideoCodec.split(",")[0],
    };
}
/** AUTH-25: who is asked, how often, and whether the sign-in then goes. */
async function runWhoAnswers(c: any) {
    let network = 0,
        asked = 0,
        answers = "";
    const who = new WhoAnswers(
        () => network,
        async () => {
            asked++;
            const [now, then] = answers.split("; then ");
            if (then) {
                network++;
                answers = then;
            }
            const said = now.split(",")[0];
            return ["home", "other"].includes(said) ? said : undefined;
        },
    );
    for (const step of c.steps) {
        if (step.network) network++;
        if (step.connected) who.saw(c.address, step.connected, network);
        const what = step.request ?? step.signIn;
        if (!what) continue;
        asked = 0;
        answers = what.answers ?? "";
        const verdicts = await Promise.all(
            Array.from({ length: what.atOnce ?? 1 }, () =>
                who.check(c.address, what.of ?? c.saved ?? ""),
            ),
        );
        expect(asked).toBe(step.asked);
        for (const verdict of verdicts)
            expect(verdict).toBe(
                step.signInSent
                    ? "go"
                    : step.says.startsWith("another server answers")
                      ? "another"
                      : "unreachable",
            );
    }
}
const files = readdirSync(spec + "/vectors", { recursive: true })
    .filter((p) => String(p).endsWith(".json"))
    .map((p) => String(p));
const ids = new Set<string>(),
    foundControlSuites = new Set<string>();
// Full Media3 profile fixtures are evaluated as pure reference-policy translations.
// Runtime browser playback uses its own actual MIME/MSE/native capability probes.
// Passing these inputs is not a claim that browsers render Android formats.
const int64JsonFiles = new Set([
    "remote-targets.json",
    "sync-clock.json",
    "sync-drift.json",
    "sync-state.json",
    "sync-queue.json",
    "sync-departure.json",
    "sync-presentation.json",
]);
function parseVectorJson(file: string, rawText: string): any {
    if (!int64JsonFiles.has(file)) return JSON.parse(rawText);
    return (
        JSON.parse as (
            t: string,
            r: (k: string, v: unknown, ctx?: { source?: string }) => unknown,
        ) => any
    )(rawText, (_k, v, ctx) =>
        typeof v === "number" &&
        ctx?.source &&
        /^-?\d+$/.test(ctx.source) &&
        !Number.isSafeInteger(v)
            ? BigInt(ctx.source)
            : v,
    );
}
for (const file of files) {
    const rawText = readFileSync(spec + "/vectors/" + file, "utf8");
    const suite = parseVectorJson(file, rawText);
    if (
        suite.schemaVersion !== 1 ||
        ![
            "reference",
            "application",
            "recovery",
            "picture-band",
            "playback-information",
            "home-browse",
            "playback-formats",
            "catalog-return",
            "live-guide",
            "live-source",
            "live-dvr",
            "live-presentation",
            "hero-switch",
            "viewer-settings",
            "play-choice",
            ...catalogSuites,
            ...musicSuites,
            ...remoteSuites,
            ...syncCoreSuites,
            ...syncHostSuites,
            ...castSuites,
            ...controlSuites,
            ...Object.keys(browserExcludedSuites),
            ...playerSuites,
            "playback-settings",
            "offline-outbox",
            "playback-start",
            "playback-info-reasons",
            "settings-presentation",
            "player-overlay-layout",
            "touch-player-director-clearance-paint-edges",
            "seerr",
            "server-headers",
            "account-sign-out",
            "music-lyrics",
            "sync-stay",
            "whole-picture",
            "who-answers",
        ].includes(suite.suite) ||
        !Array.isArray(suite.cases)
    )
        throw new Error("Unsupported vector envelope: " + file);
    for (const c of suite.cases) {
        if (ids.has(c.id)) throw new Error("Duplicate vector ID: " + c.id);
        ids.add(c.id);
    }
    if (suite.suite === "who-answers") {
        describe("who-answers " + file, () => {
            for (const c of suite.cases) it(c.id, () => runWhoAnswers(c));
        });
        continue;
    }
    if (suite.suite === "sync-stay") {
        // SYN-08 stay-in-group policy: executed here, not owed.
        describe("sync-stay " + file, () => {
            for (const c of suite.cases)
                it(c.id, () =>
                    expect(runSyncStayVector(c)).toEqual(c.expected),
                );
        });
        continue;
    }
    if (syncCoreSuites.has(suite.suite)) {
        const asBig = (v: any) => BigInt(v);
        const asNullableBig = (v: any) => (v == null ? null : BigInt(v));
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    if (suite.suite === "sync-clock") {
                        const i = c.input;
                        switch (c.op) {
                            case "clock-refresh-due": {
                                const anchor = i.anchor
                                    ? new syncTiming.SyncClockAnchor(
                                          i.anchor.serverTicksAtAnchor,
                                          i.anchor.localWallMillis,
                                          i.anchor.localMonotonicMillis,
                                          i.anchor.uncertaintyTicks,
                                      )
                                    : null;
                                expect(
                                    syncTiming.syncClockRefreshDue(
                                        anchor,
                                        i.lastAttemptFinishedMillis,
                                        i.monotonicMillis,
                                    ),
                                ).toBe(c.expected);
                                return;
                            }
                            case "prepared-future-unpause":
                                expect(
                                    syncTiming.syncPreparedUnpause(
                                        i.command,
                                        i.future,
                                        i.ready,
                                        i.buffering,
                                        i.unpaused,
                                        i.pending,
                                        i.current,
                                        i.base,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "unpause-replay-rate":
                                expect(
                                    syncTiming.syncUnpauseReplayRate(
                                        {
                                            lastSeekMonotonicMillis: null,
                                            rateStartedMonotonicMillis:
                                                asNullableBig(i.started),
                                            rate: i.rate,
                                        },
                                        i.same,
                                        i.playing,
                                        i.allowsRate,
                                        i.now,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "pcm-rate-capability":
                                expect(
                                    syncTiming.syncPcmRateSupported(
                                        i.knownPcm,
                                        i.softwareRate,
                                        i.commandAvailable,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "sample": {
                                const m = syncTiming.measureSyncClockSample({
                                    t0Millis: i[0],
                                    t1Millis: i[1],
                                    t2Millis: i[2],
                                    t3Millis: i[3],
                                });
                                if (c.expected === null) {
                                    expect(m).toBeNull();
                                } else {
                                    expect(m).not.toBeNull();
                                    expect(m!.networkRttMillis).toBe(
                                        asBig(c.expected.rtt),
                                    );
                                    expect(m!.offsetTicks).toBe(
                                        asBig(c.expected.offsetTicks),
                                    );
                                    expect(m!.uncertaintyTicks).toBe(
                                        asBig(c.expected.uncertaintyTicks),
                                    );
                                }
                                return;
                            }
                            case "target": {
                                const tgt = syncTiming.syncTarget(
                                    i.position,
                                    i.when,
                                    i.now,
                                    i.playing,
                                    i.duration,
                                );
                                expect(tgt).not.toBeNull();
                                expect(tgt!.positionTicks).toBe(
                                    asBig(c.expected.position),
                                );
                                expect(tgt!.delayMillis).toBe(
                                    asBig(c.expected.delay),
                                );
                                return;
                            }
                            case "scheduled-position": {
                                const res = syncTiming.syncScheduledPosition(
                                    i.command,
                                    i.current,
                                    i.target,
                                );
                                expect(res).toBe(asNullableBig(c.expected));
                                return;
                            }
                            case "correction-position": {
                                const res = syncTiming.syncCorrectionPosition(
                                    i.current,
                                    i.target,
                                    i.playing,
                                    i.sampledAt,
                                    i.executionAt,
                                    i.duration,
                                    i.resolution,
                                );
                                expect(res).toBe(asNullableBig(c.expected));
                                return;
                            }
                            case "same-unpause-timeline": {
                                const toCmd = (
                                    v: any,
                                ): syncTiming.SyncCommandLike | null =>
                                    v
                                        ? {
                                              groupId: v.group,
                                              playlistItemId: v.entry,
                                              command: v.command,
                                              whenMs: asBig(v.when),
                                              positionTicks: asNullableBig(
                                                  v.position,
                                              ),
                                              emittedAtTicks: asBig(v.emitted),
                                              whenTicks: asNullableBig(
                                                  v.whenTicks,
                                              ),
                                          }
                                        : null;
                                expect(
                                    syncTiming.syncSameUnpauseTimeline(
                                        toCmd(i.applied),
                                        toCmd(i.received)!,
                                    ),
                                ).toBe(c.expected);
                                return;
                            }
                            case "seek-feedback":
                                expect(
                                    syncTiming.seekStepPreview(
                                        asNullableBig(i.previous),
                                        asBig(i.target),
                                        i.showFeedback,
                                    ),
                                ).toBe(asNullableBig(c.expected));
                                return;
                            case "timeline-playing":
                                expect(
                                    syncTiming.syncTimelinePlaying(
                                        i.command,
                                        i.appliedPlaying,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "scheduled-playing":
                                expect(
                                    syncTiming.syncScheduledPlaying(
                                        i.intended,
                                        i.phase,
                                    ),
                                ).toBe(c.expected);
                                return;
                            default:
                                throw new Error(
                                    "Unknown sync-clock op: " + c.op,
                                );
                        }
                    }
                    if (suite.suite === "sync-drift") {
                        const i = c.input;
                        const init: syncTiming.SyncDriftState = {
                            lastSeekMonotonicMillis: asNullableBig(i.lastSeek),
                            rateStartedMonotonicMillis: asNullableBig(
                                i.rateStarted,
                            ),
                            rate: i.oldRate ?? 1.0,
                        };
                        const state =
                            i.appliedSeek != null
                                ? syncTiming.syncTransportApplied(
                                      init,
                                      i.appliedSeek,
                                      i.appliedPositionChanged ?? true,
                                  )
                                : init;
                        const res = syncTiming.syncDrift(
                            state,
                            50_000_000n + asBig(i.driftMs) * 10_000n,
                            50_000_000n,
                            i.playing,
                            i.now,
                            100_000_000n,
                            i.allowsRate,
                            i.rates,
                        );
                        expect({ action: res.action, rate: res.rate }).toEqual(
                            c.expected,
                        );
                        expect(res.targetTicks).toBe(50_000_000n);
                        return;
                    }
                    if (
                        suite.suite === "sync-state" ||
                        suite.suite === "sync-queue"
                    ) {
                        if (c.operation === "access-presentation") {
                            expect(
                                syncProtocol.syncAccessPresentation(
                                    c.policy,
                                    c.known,
                                    c.busy,
                                    c.failed,
                                ),
                            ).toEqual(c.expected);
                            return;
                        }
                        if (c.operation === "readiness") {
                            expect(
                                syncProtocol.syncReportsReadiness(
                                    c.phase,
                                    c.currentEntryId,
                                    c.stoppedEntryId,
                                ),
                            ).toBe(c.expected);
                            return;
                        }
                        if (c.operation === "readiness-cache") {
                            let st: syncProtocol.SyncReadinessState = {
                                entryId: null,
                                ready: null,
                            };
                            for (const step of c.steps) {
                                if (step.op === "observe") {
                                    const obs =
                                        syncProtocol.syncReadinessObserve(
                                            st,
                                            step.entryId,
                                            step.ready,
                                        );
                                    expect(obs.report).toBe(step.report);
                                    st = obs.state;
                                } else if (step.op === "position-applied") {
                                    st =
                                        syncProtocol.syncReadinessAfterPositionApplied(
                                            st,
                                            step.changed,
                                        );
                                } else if (step.op === "reset") {
                                    st = { entryId: null, ready: null };
                                } else {
                                    throw new Error(
                                        "Unknown readiness step: " + step.op,
                                    );
                                }
                            }
                            return;
                        }
                        if (c.operation === "renderer-readiness") {
                            expect(
                                syncProtocol.syncRendererOwnsEntry(
                                    c.pendingEntryId,
                                    c.renderedEntryId,
                                    c.currentEntryId,
                                ),
                            ).toBe(c.expected);
                            return;
                        }
                        if (c.operation === "renderer-bind") {
                            expect(
                                syncProtocol.syncOpenMatches(
                                    c.openGeneration,
                                    c.currentGeneration,
                                    c.openEntryId,
                                    c.currentEntryId,
                                    c.openItemId,
                                    c.currentItemId,
                                ),
                            ).toBe(c.expected);
                            return;
                        }
                        expect(c.operation).toBe("membership");
                        let state = syncProtocol.createSyncMembership({
                            generation: asBig(c.state.generation),
                            groupId: c.state.groupId ?? null,
                            phase: c.state.phase,
                        });
                        const stringifyWithBigInt = (v: any): string =>
                            JSON.stringify(v, (_k, val) =>
                                typeof val === "bigint"
                                    ? `__BIGINT__${val.toString()}__`
                                    : val,
                            ).replace(/"__BIGINT__(-?\d+)__"/g, "$1");
                        for (const step of c.steps) {
                            const ev = step.event;
                            if (ev.op === "join") {
                                state = syncProtocol.beginSyncJoin(
                                    state,
                                    ev.groupId ?? null,
                                );
                            } else if (ev.op === "leave") {
                                state = syncProtocol.leaveSync(state);
                            } else if (ev.op === "message") {
                                const parsed = syncProtocol.parseSyncMessage(
                                    stringifyWithBigInt(ev.envelope),
                                );
                                if (parsed !== null) {
                                    state = syncProtocol.reduceSyncEvent(
                                        state,
                                        parsed,
                                        ev.generation != null
                                            ? asBig(ev.generation)
                                            : state.generation,
                                    );
                                }
                            } else {
                                throw new Error(
                                    "Unknown sync-state op: " + ev.op,
                                );
                            }
                            const summary: Record<string, any> = {
                                generation: Number(state.generation),
                                groupId: state.groupId,
                                phase: state.phase,
                                hasSnapshot:
                                    syncProtocol.syncMembershipHasSnapshot(
                                        state,
                                    ),
                                canSelectSource:
                                    syncProtocol.syncMembershipCanSelectSource(
                                        state,
                                    ),
                                currentEntry:
                                    syncProtocol.syncQueueCurrent(state.queue)
                                        ?.playlistItemId ?? null,
                                entries: (state.queue?.entries ?? []).map(
                                    (e) => e.playlistItemId,
                                ),
                                items: (state.queue?.entries ?? []).map(
                                    (e) => e.itemId,
                                ),
                                participants: state.group?.participants ?? [],
                                command: state.command?.command ?? null,
                                commandTicks:
                                    state.command?.positionTicks != null
                                        ? state.command.positionTicks.toString()
                                        : null,
                                startTicks:
                                    state.queue != null
                                        ? state.queue.startPositionTicks.toString()
                                        : null,
                                repeat: state.queue?.repeatMode ?? null,
                                shuffle: state.queue?.shuffleMode ?? null,
                            };
                            for (const [k, v] of Object.entries(
                                step.expected,
                            )) {
                                if (k === "noticeContains") {
                                    expect(state.notice ?? "").toContain(v);
                                } else {
                                    expect(k in summary).toBe(true);
                                    expect(summary[k]).toEqual(v);
                                }
                            }
                        }
                        return;
                    }
                    if (suite.suite === "sync-presentation") {
                        switch (c.op) {
                            case "chip-quality":
                                expect(
                                    syncPresentation.syncChipShowsQuality(
                                        c.quality,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "panel-quality":
                                expect(
                                    syncPresentation.syncPanelQuality(
                                        c.quality,
                                        c.recoveryOffered,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "quality":
                                expect(
                                    syncPresentation.syncQuality(
                                        c.usableClock,
                                        c.ready,
                                        c.applied,
                                        c.errorTicks,
                                        c.uncertaintyTicks,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "title":
                                expect(
                                    syncPresentation.syncAcceptTitle(
                                        {
                                            account: c.request[0],
                                            membership: asBig(c.request[1]),
                                            revision: asBig(c.request[2]),
                                        },
                                        {
                                            account: c.current[0],
                                            membership: asBig(c.current[1]),
                                            revision: asBig(c.current[2]),
                                        },
                                        c.entries,
                                        c.asked,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "phase":
                                expect(
                                    syncPresentation.syncPhase(
                                        c.phase,
                                        c.reason,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "transport":
                                expect(
                                    syncPresentation.syncTransportAvailable(
                                        c.usable,
                                        c.queueEntries,
                                    ),
                                ).toBe(c.expected);
                                return;
                            case "directional-transport":
                                expect(
                                    syncPresentation.syncDirectionAvailable(
                                        c.usable,
                                        c.queueEntries,
                                        true,
                                        c.navigation,
                                    ),
                                ).toBe(c.expectedPrevious);
                                expect(
                                    syncPresentation.syncDirectionAvailable(
                                        c.usable,
                                        c.queueEntries,
                                        false,
                                        c.navigation,
                                    ),
                                ).toBe(c.expectedNext);
                                return;
                            case "people": {
                                const people = syncPresentation.syncPeople(
                                    c.names,
                                );
                                expect(people.names).toEqual(c.visible);
                                expect(people.remaining).toBe(c.remaining);
                                return;
                            }
                            default:
                                throw new Error(
                                    "Unknown sync-presentation op: " + c.op,
                                );
                        }
                    }
                    if (suite.suite === "sync-completion") {
                        const i = c.input;
                        const queue: syncProtocol.SyncQueue = {
                            entries: Array.from(
                                { length: i.queueCount },
                                (_, idx) => ({
                                    itemId: "same-media",
                                    playlistItemId: `entry-${idx}`,
                                }),
                            ),
                            currentIndex: i.currentIndex,
                            startPositionTicks: 0n,
                            isPlaying: true,
                            repeatMode: i.repeatMode,
                            shuffleMode: "Sorted",
                            lastUpdateTicks: 0n,
                        };
                        expect(
                            syncProtocol.syncCompletionAction(
                                queue,
                                i.hasSnapshot,
                                i.rendererMatches,
                                i.unpaused,
                            ),
                        ).toBe(c.expected);
                        return;
                    }
                    if (suite.suite === "sync-source") {
                        const i = c.input;
                        expect(
                            syncTiming.syncSourceEligible(
                                i.durationTicks,
                                i.seekable,
                                i.live,
                                i.infinite,
                                i.offline,
                            ),
                        ).toBe(c.expected);
                        return;
                    }
                    if (suite.suite === "sync-departure") {
                        const toState = (
                            v: any,
                        ): syncDeparture.SyncDepartureState => ({
                            scope: asBig(v.scope),
                            revision: asBig(v.revision),
                            pending: v.pending
                                ? {
                                      id: asBig(v.pending.id),
                                      groupName: v.pending.groupName ?? null,
                                      cause: v.pending.cause,
                                  }
                                : null,
                            presentedIn: asNullableBig(v.presentedIn),
                        });
                        const toEvent = (
                            v: any,
                        ): syncDeparture.SyncDepartureEvent => {
                            const scope = asBig(v.scope);
                            switch (v.kind) {
                                case "ScopeChanged":
                                    return { kind: "ScopeChanged", scope };
                                case "MembershipStarted":
                                    return { kind: "MembershipStarted", scope };
                                case "Recorded":
                                    return {
                                        kind: "Recorded",
                                        scope,
                                        name: v.name ?? null,
                                        cause: v.cause,
                                    };
                                case "Presented":
                                    return {
                                        kind: "Presented",
                                        scope,
                                        id: asBig(v.id),
                                        chooserSession: asBig(v.chooserSession),
                                    };
                                case "Dismissed":
                                    return {
                                        kind: "Dismissed",
                                        scope,
                                        id: asBig(v.id),
                                        chooserSession: asBig(v.chooserSession),
                                    };
                                default:
                                    throw new Error(
                                        "Unknown departure event: " + v.kind,
                                    );
                            }
                        };
                        let st = toState(c.initial);
                        for (const step of c.steps) {
                            st = syncDeparture.reduceSyncDeparture(
                                st,
                                toEvent(step.event),
                            );
                            expect(st).toEqual(toState(step.expected));
                        }
                        return;
                    }
                    if (suite.suite === "sync-chip-name") {
                        const fits = new Set<string>(c.fittingCandidates);
                        expect(
                            syncPresentation.syncChipName(
                                c.name,
                                c.graphemeEnds,
                                (cand) => fits.has(cand),
                            ),
                        ).toEqual(c.expected);
                        return;
                    }
                    if (suite.suite === "sync-local-display") {
                        expect(
                            syncPresentation.syncShowsLocalPlayback(
                                c.queueEntries,
                            ),
                        ).toBe(c.expectedVisible);
                        return;
                    }
                    if (suite.suite === "sync-player-intent-presentation") {
                        const i = c.input;
                        if (c.profile === "primary-transport") {
                            expect(
                                syncPresentation.syncPlayerPrimaryAction(
                                    i.participating,
                                    i.usable,
                                    i.queueEntries,
                                    i.phase,
                                    i.localShowPlayButton,
                                ),
                            ).toEqual(c.expected.action);
                        } else if (c.profile === "speed-selection") {
                            expect(
                                syncPresentation.syncPlayerSpeedSelection(
                                    i.participating,
                                ),
                            ).toEqual(c.expected);
                        } else {
                            throw new Error(
                                "Unknown sync-player-intent profile: " +
                                    c.profile,
                            );
                        }
                        return;
                    }
                });
            }
        });
        continue;
    }
    if (syncHostSuites.has(suite.suite)) {
        const makeUpdate = (type: string, data: unknown = null): string =>
            JSON.stringify({
                MessageType: "SyncPlayGroupUpdate",
                Data: { GroupId: "g", Type: type, Data: data },
            });
        const makeJoined = (
            state = "Paused",
            participants: string[] = ["Ana", "Bea"],
        ): string =>
            makeUpdate("GroupJoined", {
                GroupId: "g",
                GroupName: "Evening",
                State: state,
                Participants: participants,
                LastUpdatedAt: "2026-11-10T12:00:00.0000000Z",
            });
        const makeQueue = (
            entries: Array<{ ItemId: string; PlaylistItemId: string }> = [
                { ItemId: "local-item", PlaylistItemId: "entry-a" },
            ],
            index = 0,
            repeatMode = "RepeatNone",
            ticks = 55_000_000,
        ): string =>
            makeUpdate("PlayQueue", {
                Reason: "NewPlaylist",
                LastUpdate: "2026-11-10T12:00:00.0000000Z",
                Playlist: entries,
                PlayingItemIndex: index,
                StartPositionTicks: ticks,
                IsPlaying: false,
                RepeatMode: repeatMode,
                ShuffleMode: "Sorted",
            });
        const makeStop = (): string =>
            JSON.stringify({
                MessageType: "SyncPlayCommand",
                Data: {
                    GroupId: "g",
                    PlaylistItemId: "entry-a",
                    Command: "Stop",
                    PositionTicks: 90_000_000,
                    When: "2026-11-10T12:00:00.0000000Z",
                    EmittedAt: "2026-11-10T12:00:00.0000000Z",
                },
            });
        const flush = () =>
            new Promise<void>((resolve) => {
                setTimeout(resolve, 0);
            });
        const makeHostRig = () => {
            const account: syncHost.SyncAccount = {
                key: "s|a",
                accessToken: "token-a",
            };
            const other: syncHost.SyncAccount = {
                key: "s|b",
                accessToken: "token-b",
            };
            const sent: Array<{
                account: syncHost.SyncAccount;
                request: syncProtocol.SyncRequest;
            }> = [];
            let httpStatus = 204;
            let sendGate: Promise<void> | null = null;
            let releaseSendGate: (() => void) | null = null;
            const timers: Array<{
                at: number;
                fn: () => void;
                cancelled: boolean;
            }> = [];
            let nowMs = 0;
            const scheduleTimer: syncHost.SyncHostTimer = (delayMs, fn) => {
                const entry = { at: nowMs + delayMs, fn, cancelled: false };
                timers.push(entry);
                return () => {
                    entry.cancelled = true;
                };
            };
            const advanceMs = async (ms: number) => {
                nowMs += ms;
                for (const t of [...timers]) {
                    if (!t.cancelled && t.at <= nowMs) {
                        t.cancelled = true;
                        t.fn();
                    }
                }
                await flush();
            };
            const rendererState: syncHost.SyncHostRendererState = {
                itemId: "local-item",
                positionTicks: 123_456_789n,
                durationTicks: 9_000_000_000n,
                ready: true,
                buffering: false,
                playing: true,
                seekable: true,
                playlistItemId: null,
                playWhenReady: true,
            };
            const renderer: syncHost.SyncHostRenderer = {
                sourceIdentity: {},
                snapshot: () => ({ ...rendererState }),
                apply: (ticks, playing) => {
                    if (ticks !== null) rendererState.positionTicks = ticks;
                    if (playing !== null) {
                        rendererState.playing = playing;
                        rendererState.playWhenReady = playing;
                    }
                    return ticks !== null;
                },
            };
            const host = new syncHost.SyncPlayHost(
                {
                    send: async (acc, req) => {
                        sent.push({ account: acc, request: req });
                        if (sendGate) await sendGate;
                        return httpStatus;
                    },
                },
                scheduleTimer,
            );
            host.bind(account);
            host.socket(true);
            host.bindRenderer(renderer, renderer);
            return {
                account,
                other,
                sent,
                renderer,
                rendererState,
                host,
                setStatus: (s: number) => {
                    httpStatus = s;
                },
                holdSend: () => {
                    sendGate = new Promise<void>((r) => {
                        releaseSendGate = r;
                    });
                },
                releaseSend: async () => {
                    const r = releaseSendGate;
                    sendGate = null;
                    releaseSendGate = null;
                    r?.();
                    await flush();
                },
                operations: () => sent.map((s) => s.request.operation),
                advanceMs,
            };
        };

        describe(file, () => {
            for (const c of suite.cases as any[]) {
                if (
                    suite.suite ===
                        "sync-group-social-summary-and-picker-role" &&
                    !(
                        (c.profile === "authoritative-directional-transport" &&
                            c.id !== "native-direction-none-middle") ||
                        c.id === "remote-only-picker" ||
                        c.id === "media-play-picker"
                    )
                ) {
                    it.todo(
                        `${c.id} (Android Compose measured layout/baseline/focus spec with no browser rule)`,
                    );
                    continue;
                }
                if (
                    suite.suite === "sync-tv-player-coherence" &&
                    c.profile !== "native-tv-roster"
                ) {
                    it.todo(
                        `${c.id} (Android TV Compose 1 px row/safe-edge/glyph layout spec with no browser rule)`,
                    );
                    continue;
                }
                it(c.id, async () => {
                    if (suite.suite === "sync-socket-readiness") {
                        const readiness = new syncHost.SyncSocketReadiness();
                        const signals: boolean[] = [];
                        readiness.onConnectionChange = (v) => signals.push(v);
                        const original = readiness.open();
                        let current = original;
                        for (const step of c.steps) {
                            switch (step.action) {
                                case "open":
                                    break;
                                case "renew":
                                    current = readiness.renew();
                                    break;
                                case "close":
                                    readiness.close(current);
                                    break;
                                case "ready":
                                    readiness.message(
                                        current,
                                        JSON.stringify({
                                            MessageType: "ForceKeepAlive",
                                            Data: 60,
                                        }),
                                    );
                                    break;
                                case "invalid":
                                    readiness.message(
                                        current,
                                        JSON.stringify({
                                            MessageType: "ForceKeepAlive",
                                            Data: 0,
                                        }),
                                    );
                                    break;
                                case "old-ready":
                                    readiness.message(
                                        original,
                                        JSON.stringify({
                                            MessageType: "ForceKeepAlive",
                                            Data: 60,
                                        }),
                                    );
                                    break;
                                default:
                                    throw new Error(
                                        "Unknown socket readiness action: " +
                                            step.action,
                                    );
                            }
                            expect(readiness.ready).toBe(step.ready);
                            expect(signals[signals.length - 1] === true).toBe(
                                step.ready,
                            );
                        }
                        return;
                    }
                    if (suite.suite === "sync-application") {
                        if (c.operation === "deferred-seek") {
                            const native =
                                syncHost.createSyncNativeTransportPlayer({
                                    seekable: false,
                                });
                            const output = new syncHost.SyncPlaybackOutput();
                            const requests: Array<[string, number | null]> = [];
                            output.syncRequest = (cmd, pos) => {
                                requests.push([cmd, pos]);
                                return true;
                            };
                            const app = new syncHost.SyncPlaybackApplication(
                                native,
                                output,
                            );
                            if (c.source === "server") {
                                app.applySyncTimeline(
                                    BigInt(c.targetMs) * 10_000n,
                                    false,
                                );
                            } else {
                                app.seekToLocal(c.targetMs, false);
                            }
                            expect(app.pendingSeek).toBe(c.targetMs);
                            expect(requests).toEqual([]);
                            native.seekable = true;
                            app.applyPendingSeek();
                            expect(native.seeks).toEqual(c.expectedNativeSeeks);
                            const expectedRequests: Array<
                                [string, number | null]
                            > = c.expectedGroupSeekAfterCompletion
                                ? [["seek", c.targetMs]]
                                : [];
                            expect(requests).toEqual(expectedRequests);
                            expect(app.seekPreview).toBeNull();
                            app.exposedSeekTo(c.nextViewerSeekMs);
                            expect(requests).toEqual([
                                ...expectedRequests,
                                ["seek", c.nextViewerSeekMs],
                            ]);
                            expect(native.seeks).toEqual(c.expectedNativeSeeks);
                            return;
                        }
                        if (c.operation === "readiness-unpaused") {
                            const native =
                                syncHost.createSyncNativeTransportPlayer({
                                    playWhenReady: c.playWhenReady,
                                    buffering: c.buffering,
                                    suppressed: c.suppressed,
                                });
                            const app = new syncHost.SyncPlaybackApplication(
                                native,
                                new syncHost.SyncPlaybackOutput(),
                            );
                            const snap = app.readinessSnapshot();
                            expect(snap.playing).toBe(c.expectedRendering);
                            const req = syncProtocol.syncReadiness(
                                snap.ready,
                                1234n,
                                snap.positionTicks,
                                snap.unpaused,
                                "entry",
                            );
                            expect(req.body?.IsPlaying).toBe(
                                c.expectedIsPlaying,
                            );
                            return;
                        }
                        if (c.operation === "pause-feedback") {
                            const result = syncHost.evaluateSyncPauseFeedback(
                                c.participating,
                                c.origin,
                            );
                            expect(result.revealed).toBe(c.expectedReveal);
                            const awaitingServer =
                                c.participating &&
                                (c.origin === "viewer" ||
                                    c.origin === "remote");
                            expect(result.paused).toBe(!awaitingServer);
                            return;
                        }
                        throw new Error(
                            "Unknown sync-application operation: " +
                                c.operation,
                        );
                    }
                    if (suite.suite === "sync-rate-presentation") {
                        const speed = new syncHost.ViewingPlaybackSpeed();
                        speed.select(c.viewerSpeed, null);
                        for (const rate of c.temporaryRates) {
                            speed.syncRate(rate, null);
                            speed.observed(rate);
                            speed.observed(0.97);
                            expect(speed.state.speed).toBe(c.viewerSpeed);
                            expect(speed.state.message).toBeNull();
                        }
                        speed.endSyncRate(null);
                        speed.observed(0.97, c.viewerSpeed);
                        expect(speed.state.speed).toBe(c.viewerSpeed);
                        expect(speed.state.message).toBeNull();
                        if (c.genuineAdjustedSpeed != null) {
                            speed.observed(c.genuineAdjustedSpeed);
                            expect(speed.state.speed).toBe(
                                c.genuineAdjustedSpeed,
                            );
                            expect(speed.state.message).not.toBeNull();
                        }
                        speed.audioOutput(true, null);
                        expect(speed.state.speed).toBe(1);
                        expect(speed.state.message).toBe(
                            syncHost.ENCODED_AUDIO_SPEED_MESSAGE,
                        );
                        return;
                    }
                    if (suite.suite === "sync-speed-intent-origin") {
                        const i = c.input;
                        const output = new syncHost.SyncPlaybackOutput();
                        const decision = {};
                        const native: syncHost.SpeedPlayerTarget = {
                            canSetSpeedAndPitch: true,
                            playbackRate: 1,
                            playbackPitch: 1,
                            setPlaybackParameters(speed, pitch) {
                                native.playbackRate = speed;
                                native.playbackPitch = pitch;
                            },
                        };
                        const { generation } = output.open(decision, native);
                        output.setSpeed(i.initialViewerSpeed);
                        const groupRequests: string[] = [];
                        output.syncRequest = (cmd) => {
                            if (i.participating) groupRequests.push(cmd);
                            return i.participating;
                        };
                        if (i.origin === "viewer") {
                            output.setSpeed(i.selectedSpeed);
                        } else if (i.origin === "audio-output-maintenance") {
                            output.onSourceAudioOutput(
                                decision,
                                generation,
                                native,
                                i.encoded,
                            );
                        } else {
                            throw new Error("Unknown origin: " + i.origin);
                        }
                        expect(groupRequests).toEqual(c.expected.groupRequests);
                        expect(native.playbackRate).toBe(c.expected.nativeRate);
                        expect(output.speed.speed).toBe(c.expected.viewerSpeed);
                        expect(output.supportsSyncRate()).toBe(
                            c.expected.pcmObserved,
                        );
                        expect(native.playbackPitch).toBe(1);
                        return;
                    }
                    if (suite.suite === "sync-create-queue") {
                        const rig = makeHostRig();
                        if (c.prior === "joined-then-left") {
                            await rig.host.join("g");
                            rig.host.receive(makeJoined());
                            rig.host.receive(makeQueue());
                            await rig.host.leave();
                        }
                        if (c.item === null) {
                            rig.host.clearRenderer(rig.renderer);
                        } else {
                            rig.rendererState.itemId = c.item.itemId;
                            rig.rendererState.positionTicks = BigInt(
                                c.item.startTicks,
                            );
                            rig.rendererState.playlistItemId = null;
                        }
                        rig.sent.length = 0;
                        await rig.host.create("Evening");
                        for (const ev of c.events) {
                            switch (ev) {
                                case "joined-idle":
                                    rig.host.receive(makeJoined("Idle"));
                                    break;
                                case "joined-waiting":
                                    rig.host.receive(makeJoined("Waiting"));
                                    break;
                                case "stop":
                                    rig.host.receive(makeStop());
                                    break;
                                case "queue-empty":
                                    rig.host.receive(
                                        makeQueue([], -1, "RepeatNone", 0),
                                    );
                                    break;
                                case "viewer-leave":
                                    await rig.host.leave();
                                    break;
                                default:
                                    throw new Error(
                                        "Unknown create-queue event: " + ev,
                                    );
                            }
                            await flush();
                        }
                        const membershipOps = new Set([
                            "New",
                            "Join",
                            "Leave",
                            "SetNewQueue",
                        ]);
                        const posted = rig
                            .operations()
                            .filter((op) => membershipOps.has(op));
                        expect(posted).toEqual(c.posted);
                        if (
                            c.item !== null &&
                            c.posted.includes("SetNewQueue")
                        ) {
                            const req = rig.sent.find(
                                (s) => s.request.operation === "SetNewQueue",
                            )!.request;
                            expect(req.body?.PlayingQueue).toEqual([
                                c.item.itemId,
                            ]);
                            expect(String(req.body?.StartPositionTicks)).toBe(
                                c.item.startTicks,
                            );
                        }
                        return;
                    }
                    if (suite.suite === "sync-membership-registration") {
                        const rig = makeHostRig();
                        if (c.priorMembership) {
                            rig.setStatus(c.priorHttp ?? 204);
                            await rig.host.join("g");
                            if ((c.priorHttp ?? 204) === 204) {
                                rig.host.receive(makeJoined());
                                rig.host.receive(makeQueue());
                            }
                            rig.setStatus(204);
                            if (c.priorLeft) {
                                rig.host.receive(makeUpdate("GroupLeft"));
                            }
                            rig.sent.length = 0;
                        }
                        rig.host.socket(false);
                        const rotations: Array<[number, boolean]> = [];
                        rig.host.membershipSocket = (gen, joining) => {
                            rotations.push([gen, joining]);
                        };
                        const pendingOp =
                            c.intent === "create"
                                ? rig.host.create("Evening")
                                : rig.host.join("g");
                        await flush();
                        expect(rig.host.membership.phase).toBe("Joining");
                        expect(rotations).toEqual([
                            [Number(rig.host.membership.generation), true],
                        ]);
                        expect(rig.operations()).toEqual([]);
                        await rig.advanceMs(9_999);
                        expect(rig.operations()).toEqual([]);
                        let routes = 0;
                        switch (c.terminal) {
                            case "ready":
                                rig.host.socket(true);
                                break;
                            case "leave":
                                await rig.host.leave();
                                rig.host.socket(true);
                                await rig.advanceMs(10_001);
                                break;
                            case "route":
                                expect(
                                    rig.host.confirmExternalRoute(() => {
                                        routes += 1;
                                    }),
                                ).toBe(true);
                                await rig.host.leaveForExternalRoute();
                                rig.host.socket(true);
                                await rig.advanceMs(10_001);
                                break;
                            case "timeout":
                                await rig.advanceMs(2);
                                break;
                            default:
                                throw new Error(
                                    "Unknown registration terminal: " +
                                        c.terminal,
                                );
                        }
                        await pendingOp;
                        await flush();
                        expect(rig.operations()).toEqual(c.posted);
                        expect(routes).toBe(c.terminal === "route" ? 1 : 0);
                        expect(rig.host.membership.phase).toBe(c.phase);
                        expect(rig.rendererState.playing).toBe(false);
                        return;
                    }
                    if (suite.suite === "sync-route-consent") {
                        const rig = makeHostRig();
                        await rig.host.join("g");
                        rig.host.receive(makeJoined());
                        rig.host.receive(makeQueue());
                        rig.sent.length = 0;
                        let oldRoutes = 0;
                        let newRoutes = 0;
                        expect(
                            rig.host.confirmExternalRoute(() => {
                                oldRoutes += 1;
                            }),
                        ).toBe(true);
                        if ("rebind" in c) {
                            const replacement: syncHost.SyncAccount | null =
                                c.rebind === "account"
                                    ? rig.other
                                    : c.rebind === "token"
                                      ? {
                                            ...rig.account,
                                            accessToken:
                                                "replacement-test-token",
                                        }
                                      : c.rebind === "logout"
                                        ? null
                                        : { ...rig.account };
                            rig.host.bind(replacement);
                            await flush();
                            expect(rig.host.pendingExternalRoute !== null).toBe(
                                c.expectedPending,
                            );
                            await rig.host.leaveForExternalRoute();
                            expect(oldRoutes).toBe(c.expectedRoutes);
                            await rig.host.leaveForExternalRoute();
                            expect(oldRoutes).toBe(c.expectedRoutes);
                            return;
                        }
                        const old = rig.host.externalRouteConsent!;
                        if (c.id === "duplicate") {
                            await rig.host.leaveForExternalRoute(
                                old.scope,
                                old.id,
                            );
                            await rig.host.leaveForExternalRoute(
                                old.scope,
                                old.id,
                            );
                        } else if (c.id === "scope-change-during-leave") {
                            rig.holdSend();
                            const leaving = rig.host.leaveForExternalRoute(
                                old.scope,
                                old.id,
                            );
                            await flush();
                            expect(oldRoutes).toBe(0);
                            rig.host.bind({
                                ...rig.account,
                                accessToken: "rotated-inflight-test-token",
                            });
                            await rig.releaseSend();
                            await leaving;
                        } else {
                            expect(
                                rig.host.confirmExternalRoute(() => {
                                    newRoutes += 1;
                                }),
                            ).toBe(true);
                            const fresh = rig.host.externalRouteConsent!;
                            expect(fresh.id).toBeGreaterThan(old.id);
                            if (c.id === "stale-confirm") {
                                await rig.host.leaveForExternalRoute(
                                    old.scope,
                                    old.id,
                                );
                            } else if (c.id === "stale-cancel") {
                                rig.host.cancelExternalRoute(old.scope, old.id);
                            } else if (c.id === "wrong-scope-confirm") {
                                await rig.host.leaveForExternalRoute(
                                    fresh.scope - 1n,
                                    fresh.id,
                                );
                            } else if (c.id === "wrong-scope-cancel") {
                                rig.host.cancelExternalRoute(
                                    fresh.scope - 1n,
                                    fresh.id,
                                );
                            }
                            expect(rig.host.pendingExternalRoute !== null).toBe(
                                c.expectedPendingAfterObsolete,
                            );
                            expect(oldRoutes + newRoutes).toBe(
                                c.expectedRoutesAfterObsolete,
                            );
                            expect(rig.host.participating).toBe(true);
                            expect(rig.sent).toEqual([]);
                            await rig.host.leaveForExternalRoute(
                                fresh.scope,
                                fresh.id,
                            );
                            expect(oldRoutes).toBe(0);
                        }
                        expect(oldRoutes + newRoutes).toBe(
                            c.expectedFinalRoutes,
                        );
                        expect(
                            rig.operations().filter((op) => op === "Leave")
                                .length,
                        ).toBe(c.expectedLeaveRequests);
                        expect(rig.host.pendingExternalRoute).toBeNull();
                        expect(rig.host.externalRouteConsent).toBeNull();
                        return;
                    }
                    if (suite.suite === "sync-completion-reporting") {
                        const rig = makeHostRig();
                        await rig.host.join("g");
                        rig.host.receive(makeJoined("Playing"));
                        const entries = Array.from(
                            { length: c.queueCount },
                            (_, idx) => ({
                                ItemId: "same-media",
                                PlaylistItemId: `entry-${idx}`,
                            }),
                        );
                        rig.host.receive(
                            makeQueue(entries, c.currentIndex, c.repeatMode, 0),
                        );
                        rig.rendererState.itemId = "same-media";
                        rig.rendererState.playlistItemId = `entry-${c.currentIndex}`;
                        rig.rendererState.playing = true;
                        rig.rendererState.playWhenReady = true;
                        rig.sent.length = 0;
                        const queueBefore = rig.host.membership.queue;
                        const reports: string[] = [];
                        let exits = 0;
                        if (c.currentDecision) {
                            const handled = rig.host.rendererEnded(
                                rig.renderer,
                                rig.renderer,
                                rig.renderer.sourceIdentity,
                                rig.host.membership.generation,
                                `entry-${c.currentIndex}`,
                                () => {
                                    reports.push(
                                        "/Sessions/Playing/Stopped",
                                        "catalog:played",
                                    );
                                    return true;
                                },
                            );
                            if (!handled) exits += 1;
                        }
                        await flush();
                        const readinessOps = new Set([
                            "Ping",
                            "Ready",
                            "Buffering",
                        ]);
                        const wire = rig
                            .operations()
                            .filter((op) => !readinessOps.has(op));
                        expect(wire).toEqual(c.expectedWire);
                        expect(reports).toEqual(c.expectedReports);
                        expect(exits).toBe(c.expectedExits);
                        expect(c.expectedLocalNext).toEqual([]);
                        expect(rig.host.participating).toBe(
                            c.expectedMembership,
                        );
                        expect(rig.host.departureState.pending).toBeNull();
                        expect(rig.host.membership.queue).toEqual(queueBefore);
                        return;
                    }
                    if (
                        suite.suite ===
                        "sync-group-social-summary-and-picker-role"
                    ) {
                        if (
                            c.profile === "authoritative-directional-transport"
                        ) {
                            const rig = makeHostRig();
                            await rig.host.join("g");
                            rig.host.receive(makeJoined("Paused"));
                            rig.host.receive(
                                makeUpdate("PlayQueue", {
                                    Reason: "NewPlaylist",
                                    ...c.input.snapshot,
                                }),
                            );
                            const queueBefore = rig.host.membership.queue;
                            expect(queueBefore).not.toBeNull();
                            rig.sent.length = 0;
                            const nav = rig.host.navigationAuthority();
                            expect(nav.previous).toBe(
                                c.expected.previousEnabled,
                            );
                            expect(nav.next).toBe(c.expected.nextEnabled);
                            expect(
                                syncPresentation.syncTransportAvailable(
                                    true,
                                    queueBefore!.entries.length,
                                ),
                            ).toBe(c.expected.playEnabled);
                            rig.host.requestPrevious();
                            rig.host.requestNext();
                            await flush();
                            const expectedSent = [
                                ...(nav.previous ? ["PreviousItem"] : []),
                                ...(nav.next ? ["NextItem"] : []),
                            ];
                            expect(rig.operations()).toEqual(expectedSent);
                            expect(rig.host.membership.queue).toEqual(
                                queueBefore,
                            );
                            expect(rig.host.participating).toBe(
                                c.expected.membershipRetained,
                            );
                            return;
                        }
                        const picker =
                            syncPresentation.remotePickerPresentation(
                                c.input.mediaRequestPresent,
                            );
                        expect(picker.dialogTitle).toBe(c.expected.dialogTitle);
                        expect(picker.titleIsHeading).toBe(
                            c.expected.titleIsHeading,
                        );
                        if ("thisDeviceOption" in c.expected) {
                            expect(picker.thisDeviceOption).toBe(
                                c.expected.thisDeviceOption,
                            );
                        }
                        return;
                    }
                    if (suite.suite === "sync-tv-player-coherence") {
                        const rig = makeHostRig();
                        await rig.host.join("g");
                        const snapshots: string[][] =
                            c.input.participantSnapshots;
                        rig.host.receive(
                            makeJoined(c.input.phase, snapshots[0] ?? []),
                        );
                        rig.sent.length = 0;
                        const texts: string[] = [];
                        let prev = snapshots[0] ?? [];
                        for (let idx = 0; idx < snapshots.length; idx++) {
                            const names = snapshots[idx];
                            if (idx > 0) {
                                for (const gone of prev) {
                                    if (!names.includes(gone)) {
                                        rig.host.receive(
                                            makeUpdate("UserLeft", gone),
                                        );
                                    }
                                }
                                for (const added of names) {
                                    if (!prev.includes(added)) {
                                        rig.host.receive(
                                            makeUpdate("UserJoined", added),
                                        );
                                    }
                                }
                            }
                            expect(
                                rig.host.membership.group?.participants ?? [],
                            ).toEqual(names);
                            texts.push(
                                syncPresentation.syncWatchingCount(
                                    rig.host.membership.group?.participants
                                        .length ?? 0,
                                ),
                            );
                            prev = names;
                        }
                        expect(texts).toEqual(c.expected.countTexts);
                        expect(rig.operations().length).toBe(
                            c.expected.groupCommands,
                        );
                        return;
                    }
                });
            }
        });
        continue;
    }
    if (remoteSuites.has(suite.suite)) {
        const remoteProject = (actual: any, expected: any): any => {
            if (
                expected !== null &&
                typeof expected === "object" &&
                !Array.isArray(expected)
            ) {
                if (
                    actual === null ||
                    typeof actual !== "object" ||
                    Array.isArray(actual)
                ) {
                    return actual;
                }
                const out: Record<string, unknown> = {};
                for (const [k, v] of Object.entries(expected)) {
                    out[k] = remoteProject(
                        Object.hasOwn(actual, k) ? actual[k] : null,
                        v,
                    );
                }
                return out;
            }
            return actual;
        };
        const execRemote = (
            operation: string,
            state: any,
            event: any,
        ): unknown => {
            switch (operation) {
                case "targets":
                    return {
                        targets: remoteTargets.remoteTargets(
                            state.sessions,
                            state.viewer,
                            state.selfDevice,
                        ),
                    };
                case "track-selected":
                    return {
                        selected: remoteTargets.remoteTrackSelected(
                            state.reported,
                            state.offered,
                        ),
                    };
                case "request":
                    return remoteWire.remoteRequest(state.target, event);
                case "queue":
                    return remoteQueue.reduceRemoteQueue(state, event);
                case "parse":
                    return remoteWire.parseRemoteMessage(event.text);
                case "capabilities":
                    return remoteWire.remoteCapabilitiesBody(
                        event.enabled,
                        event.commands,
                    );
                case "advertised":
                    return {
                        commands: remoteWire.remoteAdvertisedCommands(
                            event.fixedVolume,
                        ),
                    };
                case "relay-rights":
                    return {
                        enforces: remoteReceive.remoteRelayEnforcesRights(
                            event.version,
                        ),
                    };
                case "socket-url":
                    return {
                        url: remoteTargets.remoteSocketUrl(event.server),
                    };
                case "targets-path":
                    return {
                        path: remoteTargets.remoteTargetsPath(event.viewer),
                    };
                case "cap-note":
                    return {
                        text: remoteWire.remoteCapNote({
                            sent: event.sent,
                            total: event.total,
                        }),
                    };
                case "receive":
                    return remoteReceive.reduceRemoteReceive(state, event);
                case "controller":
                    return remoteController.reduceRemoteController(
                        state,
                        event,
                    );
                default:
                    throw new Error(
                        "Unknown remote vector operation: " + operation,
                    );
            }
        };
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    let state = c.state;
                    for (const step of c.steps) {
                        const out = execRemote(c.operation, state, step.event);
                        expect(remoteProject(out, step.expected)).toEqual(
                            step.expected,
                        );
                        state = out;
                    }
                });
            }
        });
        continue;
    }
    if (musicSuites.has(suite.suite)) {
        const musicOnce = (operation: string, i: any): unknown => {
            switch (operation) {
                case "section":
                    return musicCatalog.musicSectionRequest(
                        i.section,
                        i.library,
                        "SortName",
                        false,
                        i.start ?? 0,
                    );
                case "artist-albums":
                    return musicCatalog.musicArtistAlbumsRequest(
                        i.artist,
                        i.role,
                        i.library ?? null,
                    );
                case "genre-tracks":
                    return musicCatalog.musicGenreTracksRequest(
                        i.genre,
                        i.library,
                        i.start ?? 0,
                    );
                case "order":
                    return musicCatalog.orderTracks(i.tracks).map((t) => t.Id);
                case "discs":
                    return musicCatalog.albumDiscs(i.tracks);
                case "artist-line":
                    return musicCatalog.trackArtistLine(i.track, i.albumArtist);
                case "page":
                    return (
                        i.pages as { ids: string[]; total: number }[]
                    ).reduce<musicCatalog.MusicPageState>(
                        (s, p) =>
                            musicCatalog.mergeMusicPage(s, p.ids, p.total),
                        { ids: [], offset: 0, total: 0, ended: false },
                    );
                case "list-state":
                    return musicCatalog.musicListState(
                        i.loading,
                        i.items,
                        i.kind ? { kind: i.kind, status: i.status } : null,
                    );
                case "playable":
                    return musicCatalog
                        .playableTracks(i.tracks)
                        .map((t) => t.Id);
                case "recently-played":
                    return musicCatalog
                        .musicRecentlyPlayedShelf(i.tracks, i.limit)
                        .map((item) => ({
                            id: item.Id,
                            type: item.Type,
                            name: item.Name,
                            image: item.ImageTags?.Primary ?? "",
                        }));
                case "image":
                    return imageUrl("http://s", i.item, 100);
                case "entries":
                    return musicQueue.musicEntries(i.media, i.first);
                case "permutation":
                    return musicQueue.musicPermutation(i.ids, i.seed);
                case "window":
                    return {
                        window: musicQueue.musicWindow(i),
                        repeats: musicQueue.musicOutputRepeats(i),
                    };
                case "plan":
                    return musicQueue.planWindow(
                        i.held,
                        i.playing ?? null,
                        i.target,
                    );
                case "id-batches": {
                    const batches = musicCatalog.musicIdBatches(i.ids);
                    return {
                        sizes: batches.map((b) => b.length),
                        firsts: batches.map((b) => b[0]),
                        maxJoinedLength: batches.reduce(
                            (m, b) => Math.max(m, b.join(",").length),
                            0,
                        ),
                    };
                }
                case "decision":
                    return musicQueue.musicPlayDecision(i);
                case "create-body":
                    return musicPlaylists.createPlaylistBody(
                        i.name,
                        i.viewer,
                        i.items,
                        Boolean(i.isPublic),
                    );
                case "rename-body":
                    return musicPlaylists.renamePlaylistBody(i.name);
                case "ceiling":
                    return musicQuality.musicBitrateCeiling(
                        i.quality,
                        Boolean(i.metered),
                    );
                case "profile": {
                    const p = musicQuality.musicDeviceProfile(
                        i.decoders,
                        i.ceiling,
                    );
                    return {
                        MaxStreamingBitrate: p.MaxStreamingBitrate,
                        MaxStaticMusicBitrate: p.MaxStaticMusicBitrate,
                        MusicStreamingTranscodingBitrate:
                            p.MusicStreamingTranscodingBitrate,
                        direct: p.DirectPlayProfiles.map(
                            (d) => `${d.Container}:${d.AudioCodec}`,
                        ),
                        conversion: p.TranscodingProfiles.map(
                            (t) =>
                                `${t.Container}:${t.AudioCodec}:${t.Protocol}:${t.VideoCodec}`,
                        ),
                    };
                }
                case "output":
                    return musicQuality.musicOutputFacts(
                        i.source,
                        i.method,
                        i.route,
                        i.ceiling,
                        i.reasons ?? [],
                    );
                case "photo-artists":
                    return musicPhoto.musicPhotoArtists(i.item);
                case "artist-photo":
                    return musicPhoto.artistPhoto(i.item);
                case "browse":
                    return musicBrowse.musicBrowseRequest(
                        i.section,
                        "lib",
                        i.sort,
                        {
                            favorites: i.favorites != null,
                            genreId: i.genre ?? null,
                            decade: i.decade ?? null,
                        },
                        i.start ?? 0,
                    );
                case "letter":
                    return musicBrowse.musicLetterRequest(
                        i.section,
                        "lib",
                        {},
                        i.letter,
                    );
                case "letter-starts":
                    return musicBrowse.musicLetterStarts(i.before, i.total);
                case "letter-at":
                    return musicBrowse.musicLetterAt(
                        musicBrowse.musicLetterStarts(i.before, i.total),
                        i.index,
                    );
                default:
                    throw new Error("Unknown music operation: " + operation);
            }
        };
        const musicStep = (operation: string, state: any, event: any): any => {
            switch (operation) {
                case "queue":
                    return reduceQueue(state, event);
                case "session":
                    return musicSession.reduceMusicSession(state, event);
                case "report":
                    return musicReports.reduceMusicReport(state, event);
                case "playlist":
                    return musicPlaylists.reducePlaylistEdit(state, event);
                default:
                    throw new Error(
                        "Unknown music step operation: " + operation,
                    );
            }
        };
        const musicProject = (actual: any, expected: any): any => {
            if (
                expected !== null &&
                typeof expected === "object" &&
                !Array.isArray(expected)
            ) {
                if (
                    actual === null ||
                    typeof actual !== "object" ||
                    Array.isArray(actual)
                ) {
                    return actual;
                }
                const out: Record<string, unknown> = {};
                for (const [k, v] of Object.entries(expected)) {
                    out[k] = musicProject(
                        Object.hasOwn(actual, k) ? actual[k] : null,
                        v,
                    );
                }
                return out;
            }
            return actual;
        };
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    if (!c.steps) {
                        const actual = musicOnce(c.operation, c.input);
                        if (c.exact != null) {
                            expect(actual).toEqual(c.expected);
                        } else {
                            expect(musicProject(actual, c.expected)).toEqual(
                                c.expected,
                            );
                        }
                    } else {
                        let state = c.state;
                        for (const step of c.steps) {
                            const out = musicStep(
                                c.operation,
                                state,
                                step.event,
                            );
                            expect(musicProject(out, step.expected)).toEqual(
                                step.expected,
                            );
                            state = c.operation === "queue" ? out.queue : out;
                        }
                    }
                });
            }
        });
        continue;
    }
    if (suite.suite === "music-lyrics") {
        describe("shared " + file, () => {
            for (const c of suite.cases)
                it(c.id, () => {
                    if (c.operation === "lyrics")
                        expect(parseLyrics(c.input.body)).toEqual(c.expected);
                    else if (c.operation === "lyric-line-at")
                        expect(
                            lyricLineAt(c.input.starts, c.input.positionMs),
                        ).toEqual(c.expected);
                    else
                        throw new Error(
                            "Unknown music-lyrics operation: " + c.operation,
                        );
                });
        });
        continue;
    }
    if (suite.suite === "seerr") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    const i = c.input;
                    let actual: unknown;
                    switch (c.operation) {
                        case "url":
                            try {
                                actual = seerr.normalizeSeerrUrl(i.value);
                            } catch {
                                actual = null;
                            }
                            break;
                        case "query":
                            actual = seerr.encodeSeerrQuery(i.value);
                            break;
                        case "poster":
                            actual = seerr.seerrPosterUrl(
                                typeof i.path === "string" ? i.path : null,
                            );
                            break;
                        case "media-status":
                            actual = seerr.seerrMediaStatus(i.value);
                            break;
                        case "request-status":
                            actual = seerr.seerrRequestStatus(i.value);
                            break;
                        case "request-display":
                            actual = seerr.seerrRequestDisplay({
                                id: 1,
                                status: i.status,
                                type: "movie",
                                media: { status: i.mediaStatus },
                            });
                            break;
                        case "can-request":
                            actual = seerr.seerrCanRequest(
                                i.permissions,
                                i.type,
                            );
                            break;
                        case "movie-requestable":
                            actual = seerr.seerrMovieRequestable({
                                id: 1,
                                mediaType: "movie",
                                mediaInfo:
                                    i.mediaStatus != null
                                        ? { status: i.mediaStatus }
                                        : null,
                            });
                            break;
                        case "seasons": {
                            const taken = seerr.seerrTakenSeasons(i.title);
                            const sortedTaken = Object.fromEntries(
                                Object.entries(taken).sort(
                                    ([a], [b]) => Number(a) - Number(b),
                                ),
                            );
                            actual = {
                                selectable: seerr.seerrSelectableSeasons(
                                    i.title,
                                ),
                                taken: sortedTaken,
                            };
                            break;
                        }
                        case "offers": {
                            const library: Array<[string, number | null]> =
                                i.library.map((e: any) => [
                                    e.name,
                                    e.year ?? null,
                                ]);
                            actual = seerr
                                .seerrSearchOffers(i.titles, library)
                                .map((t) => `${t.mediaType}-${t.id}`);
                            break;
                        }
                        case "error":
                            actual = seerr.seerrError(
                                i.status,
                                i.body,
                                Boolean(i.login),
                                Boolean(i.apiKey),
                            );
                            break;
                        case "headers":
                            try {
                                actual = seerr.seerrAuthHeaders(
                                    i.mode,
                                    {
                                        apiKey: i.apiKey ?? "",
                                        cookie: i.cookie ?? "",
                                    },
                                    i.userId,
                                    Boolean(i.lookup),
                                );
                            } catch (e) {
                                if (e instanceof seerr.SeerrFailure) {
                                    actual = e.reason;
                                } else {
                                    throw e;
                                }
                            }
                            break;
                        case "link":
                            actual =
                                seerr.seerrLinkedUser(i.users, i.jellyfinUserId)
                                    ?.id ?? null;
                            break;
                        case "session-cookie":
                            actual = seerr.seerrSessionCookie(i.setCookie);
                            break;
                        default:
                            throw new Error(
                                "Unknown seerr operation: " + c.operation,
                            );
                    }
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "server-headers") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    const i = c.input;
                    let actual: unknown;
                    switch (c.operation) {
                        case "validate": {
                            const res = serverHeaders.validateCustomHeader(
                                i.name,
                                i.value,
                                i.existingCount,
                                i.replacingExisting,
                            );
                            actual = res.valid
                                ? {
                                      valid: true,
                                      name: res.header.name,
                                      value: res.header.value,
                                  }
                                : { valid: false, error: res.error };
                            break;
                        }
                        case "origin":
                            actual = serverHeaders.serverHeaderOrigin(i.url);
                            break;
                        case "for-request":
                            actual = serverHeaders.customHeadersForRequest(
                                i.requestUrl,
                                i.headersByOrigin,
                            );
                            break;
                        case "retain-origins":
                            actual = [
                                ...serverHeaders.retainedServerHeaderOrigins(
                                    i.savedOrigins,
                                    i.rememberedServers,
                                ),
                            ].sort();
                            break;
                        case "pending-origins":
                            actual = [
                                ...serverHeaders.pendingHeaderOrigins(
                                    i.address,
                                    Boolean(i.fromDiscovery),
                                ),
                            ].sort();
                            break;
                        case "sign-in-origin": {
                            const attempt = new serverHeaders.SignInHeaders(
                                i.origin,
                                [{ name: "X-Access", value: "test-value" }],
                            );
                            actual = attempt.matches(i.serverUrl);
                            break;
                        }
                        case "sanitize-saved":
                            actual = serverHeaders.sanitizeSavedHeaders(
                                i.stored,
                            );
                            break;
                        default:
                            throw new Error(
                                "Unknown server-headers operation: " +
                                    c.operation,
                            );
                    }
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "account-sign-out") {
        describe("shared " + file, () => {
            const server: accountStore.StoredServer = {
                id: "demo",
                name: "Example",
                url: "https://example.invalid",
                version: "12",
            };
            for (const c of suite.cases) {
                it(c.id, async () => {
                    const i = c.input;
                    const accounts: accountStore.StoredAccount[] =
                        i.accounts.map((id: string) => ({
                            server,
                            user: { id, name: id },
                            accessToken: `token-${id}`,
                            expired: false,
                            signedOut: false,
                        }));
                    const initial: accountStore.AccountSnapshot = {
                        accounts,
                        currentKey: i.current ? `demo:${i.current}` : null,
                        recentSearches: Object.fromEntries(
                            accounts.map((a) => [
                                accountStore.accountKey(a),
                                [`search-${a.user.id}`],
                            ]),
                        ),
                        homePreferences: Object.fromEntries(
                            accounts.map((a) => [
                                accountStore.accountKey(a),
                                {},
                            ]),
                        ),
                        pendingHomePreferences: accounts.map((a) =>
                            accountStore.accountKey(a),
                        ),
                        retiredDeviceAccounts: accounts.map((a) => ({
                            ...a,
                            accessToken: `retired-${a.user.id}`,
                        })),
                    };
                    let persisted = JSON.stringify(initial);
                    const persistence: accountStore.TextPersistence = {
                        async read() {
                            return persisted;
                        },
                        async write(value: string) {
                            persisted = value;
                        },
                    };
                    let store = new accountStore.AccountStore(persistence);
                    await store.load();
                    for (const step of i.steps) {
                        const key = step.account
                            ? `demo:${step.account}`
                            : null;
                        switch (step.action) {
                            case "sign-out":
                                await store.signOutKeepingAccount(key!);
                                break;
                            case "remove":
                                await store.removeAccount(key!);
                                break;
                            case "reload":
                                store = new accountStore.AccountStore(
                                    persistence,
                                );
                                await store.load();
                                break;
                            case "sign-in":
                                await store.remember({
                                    server,
                                    user: {
                                        id: step.account,
                                        name: step.account,
                                    },
                                    accessToken: `fresh-${step.account}`,
                                    expired: false,
                                    signedOut: false,
                                });
                                break;
                            default:
                                throw new Error(
                                    "Unknown account operation: " + step.action,
                                );
                        }
                    }
                    const result = await new accountStore.AccountStore(
                        persistence,
                    ).load();
                    const ids = (keys: string[]) =>
                        keys.map((k) => k.split(":").slice(1).join(":"));
                    const actual = {
                        accounts: result.accounts.map((a) => ({
                            id: a.user.id,
                            token: a.accessToken,
                            expired: Boolean(a.expired),
                            signedOut: Boolean(a.signedOut),
                        })),
                        current: result.currentKey
                            ? result.currentKey.split(":").slice(1).join(":")
                            : null,
                        searches: ids(Object.keys(result.recentSearches)),
                        preferences: ids(Object.keys(result.homePreferences)),
                        pending: ids(result.pendingHomePreferences),
                        retired: ids(
                            result.retiredDeviceAccounts.map((a) =>
                                accountStore.accountKey(a),
                            ),
                        ),
                    };
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "offline-outbox") {
        // A sequence is a decimal string in the shared cases, as ticks are.
        const plain = (value: any): any => {
            if (Array.isArray(value)) return value.map(plain);
            if (!value || typeof value !== "object") return value;
            return Object.fromEntries(
                Object.entries(value).map(([k, v]) => [
                    k,
                    k === "sequence" ? Number(v) : plain(v),
                ]),
            );
        };
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                if (c.operation !== "outbox") {
                    it.todo(`${c.id} (no in-app downloads in the browser)`);
                    continue;
                }
                it(c.id, () => {
                    let entry: OutboxEntry | null = c.state && {
                        conflict: null,
                        writing: null,
                        watchedAt: null,
                        sent: [],
                        ...plain(c.state),
                    };
                    for (const step of c.steps) {
                        const done = reduceOutbox(
                            entry,
                            plain(step.event) as OutboxEvent,
                        );
                        expect(done).toMatchObject(plain(step.expected));
                        entry = done.entry;
                    }
                });
            }
        });
        continue;
    }
    if (suite.suite === "playback-start") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    const i = c.input;
                    let actual: unknown;
                    switch (c.operation) {
                        case "start-position":
                            actual = playbackStart.playbackStartPosition(
                                i.positionMs,
                                i.origin,
                                i.rewindSeconds,
                            );
                            break;
                        case "press-start":
                            actual = playbackStart.pressStartPositionMs(
                                i.action === "from-start",
                                i.cardTicks,
                                i.freshTicks,
                            );
                            break;
                        case "press-resumes":
                            actual = playbackStart.pressResumes(
                                i.playsAgain,
                                i.played,
                                i.cardTicks,
                            );
                            break;
                        case "server-reach":
                            actual = serverReach(
                                i.connected,
                                i.status,
                                i.network,
                            );
                            break;
                        case "reach-text":
                            actual = playbackReachText(
                                i.reach,
                                i.failed,
                                i.played,
                                i.watching,
                                i.device,
                                i.serverName,
                            );
                            break;
                        case "look-wait":
                            actual = lookWaitMs(i.looks, i.forMs, i.network);
                            break;
                        case "start-wait": {
                            const patience = new playbackStart.StartPatience(
                                i.stuckMs,
                            );
                            let after = 0,
                                next = "Wait";
                            for (const s of i.seconds)
                                for (
                                    let n = 0;
                                    n < s.times && next === "Wait";
                                    n++, after++
                                )
                                    next = patience.wait(1000, {
                                        answered: s.answered,
                                        opened: s.opened,
                                        short:
                                            s.taking &&
                                            s.kbps != null &&
                                            i.neededKbps != null &&
                                            s.kbps < i.neededKbps,
                                    });
                            actual = { next, after };
                            break;
                        }
                        case "start-tries": {
                            const tries = new playbackStart.StartTries();
                            actual = {
                                next: i.tries.map((t: any) =>
                                    tries.next(t.stream, t.end, t.sent),
                                ),
                                stuckMs: tries.stuckMs,
                            };
                            break;
                        }
                        case "stop-report":
                            actual = playbackStart.stopReports(
                                i.started,
                                i.failed,
                                i.live,
                            );
                            break;
                        case "stop-failed":
                            actual = playbackStart.stopFailed(
                                i.started,
                                i.failed,
                                i.live,
                                i.runtimeTicks,
                            );
                            break;
                        case "played": {
                            const clock = new playbackStart.PlayedClock();
                            actual = i.clock
                                .map((look: any) =>
                                    clock.look(look.positionMs, look.playing),
                                )
                                .at(-1);
                            break;
                        }
                        case "ended-early":
                            actual = playbackStart.endedEarly(
                                i.played,
                                i.requestedTicks,
                                i.runtimeTicks,
                            );
                            break;
                        case "broke-off":
                            actual = playbackStart.brokeOff(
                                i.cut,
                                i.playedToTicks,
                                i.runtimeTicks,
                            );
                            break;
                        case "reconnect-wait":
                            actual = playbackStart.reconnectWaitMs(
                                i.tries,
                                i.played,
                                i.live,
                            );
                            break;
                        case "unanswered":
                            actual = playbackStart.unanswered(
                                i.network,
                                i.status,
                            );
                            break;
                        default:
                            throw new Error(
                                "Unknown playback-start operation: " +
                                    c.operation,
                            );
                    }
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "whole-picture") {
        describe("shared " + file, () => {
            for (const c of suite.cases)
                it(c.id, () =>
                    expect({
                        whole: wholePicture(
                            Uint8Array.from(Buffer.from(c.input.hex, "hex")),
                        ),
                    }).toEqual(c.expected),
                );
        });
        continue;
    }
    if (suite.suite === "playback-info-reasons") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    const i = c.input;
                    const codes: string[] = i.reasons ?? [];
                    const decision = {
                        method: i.method,
                        source: i.source,
                        transcodeReasons: codes,
                    };
                    const lines = [
                        ...(codes.length
                            ? playbackInformation.playbackInfoReasons(decision)
                            : []),
                        ...playbackInformation.playbackInfoObservations(
                            decision,
                            i.received,
                            playbackInformation.CONVERSION_DEVICE,
                            i.receiverAudio,
                        ),
                    ];
                    expect(lines).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "settings-presentation") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    const i = c.input;
                    const p = PlaybackSettingsPresentation;
                    let actual: unknown;
                    switch (c.operation) {
                        case "passthrough-configurable":
                            actual = p.canConfigurePassthrough(
                                i.passthrough,
                                i.downmix,
                                i.supported,
                            );
                            break;
                        case "passthrough-summary":
                            actual = p.passthroughSummary(
                                i.enabled,
                                i.supported,
                                i.checking,
                                i.downmix,
                            );
                            break;
                        case "subtitle-label":
                            actual = p.subtitleValueLabel(i.value);
                            break;
                        case "credits-label":
                            actual = p.postCreditsLabel(i.value);
                            break;
                        case "channel-label":
                            actual = p.audioChannelLabel(i.value);
                            break;
                        case "passthrough-label":
                            actual = p.passthroughLabel(i.value);
                            break;
                        case "burn-consequence":
                            actual = p.burnConsequence(i.value);
                            break;
                        case "capability-label":
                            actual = p.capabilityLabel(i.value);
                            break;
                        case "capability-consequence":
                            actual = p.capabilityConsequence(i.value, i.hdr);
                            break;
                        default:
                            throw new Error(
                                "Unknown settings-presentation operation: " +
                                    c.operation,
                            );
                    }
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "player-overlay-layout") {
        const toRect = (r: number[]): LayoutRect => ({
            left: r[0],
            top: r[1],
            right: r[2],
            bottom: r[3],
        });
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    expect(c.operation).toBe("transport-placement");
                    const i = c.input;
                    const actual = touchTransportPlacement(
                        i.width,
                        i.height,
                        i.panelHeight,
                        toRect(i.video),
                        i.blockers.map(toRect),
                        i.transportWidth,
                        i.transportHeight,
                        i.safeArea
                            ? toRect(i.safeArea)
                            : {
                                  left: 0,
                                  top: 0,
                                  right: i.width,
                                  bottom: i.height,
                              },
                    );
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "touch-player-director-clearance-paint-edges") {
        const toRect = (r: number[]): LayoutRect => ({
            left: r[0],
            top: r[1],
            right: r[2],
            bottom: r[3],
        });
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                if (c.placementCase) {
                    it(c.id, () => {
                        const p = c.placementCase;
                        const safe = toRect(p.safeArea);
                        const blockers: LayoutRect[] = p.blockers.map(toRect);
                        const offset = touchTransportPlacement(
                            p.width,
                            p.height,
                            p.panelHeight,
                            toRect(p.video),
                            blockers,
                            p.transportWidth,
                            p.transportHeight,
                            safe,
                            p.clearance,
                        );
                        const left =
                            p.width / 2 + offset.x - p.transportWidth / 2;
                        const row: LayoutRect = {
                            left,
                            top: offset.y,
                            right: left + p.transportWidth,
                            bottom: offset.y + p.transportHeight,
                        };
                        const panelTop = p.height - p.panelHeight;
                        expect(
                            row.left >= safe.left &&
                                row.right <= safe.right &&
                                row.top >= safe.top &&
                                row.bottom <= Math.min(safe.bottom, panelTop),
                        ).toBe(p.expected.insideSafeViewport);
                        const minClearance = p.expected.minimumBlockerClearance;
                        for (const b of blockers) {
                            expect(
                                row.right + minClearance <= b.left ||
                                    row.left >= b.right + minClearance ||
                                    row.bottom + minClearance <= b.top ||
                                    row.top >= b.bottom + minClearance,
                            ).toBe(true);
                        }
                        const lowerGap = panelTop - row.bottom;
                        expect(lowerGap).toBeGreaterThanOrEqual(
                            p.expected.minimumPanelClearance,
                        );
                        const blockerBottom = Math.max(
                            ...blockers.map((b) => b.bottom),
                        );
                        const upperGap = row.top - blockerBottom;
                        expect(
                            Math.abs(upperGap - lowerGap),
                        ).toBeLessThanOrEqual(
                            p.expected.maximumFreeBandGapImbalance,
                        );
                    });
                } else {
                    // Android Compose rendered bitmap pixel-paint/ink profile with no core rule function.
                    it.todo(c.id);
                }
            }
        });
        continue;
    }
    if (suite.suite === "playback-settings") {
        const projectorFixture = {
            name: "Projector 1080p HDR10",
            videoDecoders: [
                {
                    codec: "H264",
                    profiles: [
                        "Constrained Baseline",
                        "Baseline",
                        "Main",
                        "High",
                    ],
                    maxLevel: { major: 5, minor: 1 },
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxFrameRateAtMaxSize: 30,
                },
                {
                    codec: "HEVC",
                    profiles: ["Main", "Main 10"],
                    maxLevel: { major: 5, minor: 1 },
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxBitDepth: 10,
                    hdrFormats: ["HDR10", "HLG"],
                },
                {
                    codec: "VP9",
                    profiles: ["Profile 0", "Profile 2"],
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxBitDepth: 10,
                    hdrFormats: ["HDR10", "HLG"],
                },
            ],
            display: {
                width: 1920,
                height: 1080,
                refreshRate: 60,
                hdrFormats: ["HDR10", "HLG"],
            },
            audioDecoders: [
                { codec: "AAC", maxChannels: 8 },
                { codec: "AC3", maxChannels: 6 },
                { codec: "EAC3", maxChannels: 8 },
                { codec: "DTS", maxChannels: 8 },
                { codec: "OPUS", maxChannels: 8 },
                { codec: "FLAC", maxChannels: 8 },
                { codec: "MP3", maxChannels: 2 },
                { codec: "VORBIS", maxChannels: 8 },
                { codec: "ALAC", maxChannels: 8 },
                { codec: "MP2", maxChannels: 2, hardware: false },
                { codec: "TRUEHD", maxChannels: 8, hardware: false },
            ],
            audioOutput: { pcmChannels: 2, passthrough: [] },
            settings: {
                maxStreamingBitrate: 200_000_000,
                passthroughEnabled: false,
            },
        };
        const streamerFixture = {
            name: "4K Dolby Vision streamer",
            videoDecoders: [
                {
                    codec: "H264",
                    profiles: [
                        "Constrained Baseline",
                        "Baseline",
                        "Main",
                        "High",
                    ],
                    maxLevel: { major: 5, minor: 2 },
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                },
                {
                    codec: "HEVC",
                    profiles: ["Main", "Main 10"],
                    maxLevel: { major: 5, minor: 1 },
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxBitDepth: 10,
                    hdrFormats: ["HDR10", "HDR10_PLUS", "HLG", "DOLBY_VISION"],
                    dolbyVisionProfiles: [5, 8],
                },
                {
                    codec: "VP9",
                    profiles: ["Profile 0", "Profile 2"],
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxBitDepth: 10,
                    hdrFormats: ["HDR10", "HLG"],
                },
                {
                    codec: "AV1",
                    profiles: ["Main"],
                    maxLevel: { major: 5, minor: 1 },
                    maxWidth: 3840,
                    maxHeight: 2160,
                    maxFrameRate: 60,
                    maxBitDepth: 10,
                    hdrFormats: ["HDR10", "HDR10_PLUS", "HLG"],
                },
            ],
            display: {
                width: 3840,
                height: 2160,
                refreshRate: 60,
                hdrFormats: ["HDR10", "HDR10_PLUS", "HLG", "DOLBY_VISION"],
            },
            audioDecoders: [
                { codec: "AAC", maxChannels: 8 },
                { codec: "AC3", maxChannels: 6 },
                { codec: "EAC3", maxChannels: 8 },
                { codec: "OPUS", maxChannels: 8 },
                { codec: "FLAC", maxChannels: 8 },
                { codec: "MP3", maxChannels: 2 },
                { codec: "VORBIS", maxChannels: 8 },
                { codec: "DTS", maxChannels: 8, hardware: false },
                { codec: "TRUEHD", maxChannels: 8, hardware: false },
            ],
            audioOutput: {
                pcmChannels: 8,
                passthrough: [
                    "AC3",
                    "EAC3",
                    "EAC3_JOC",
                    "TRUEHD",
                    "DTS",
                    "DTS_HD",
                ],
            },
            settings: {
                maxStreamingBitrate: 120_000_000,
                passthroughEnabled: true,
            },
        };
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                it(c.id, () => {
                    if (tuningOperations.includes(c.operation)) {
                        expect(
                            playerVector(suite.suite, c.operation, c.input),
                        ).toEqual(c.expected);
                        return;
                    }
                    const i = c.input;
                    let actual: unknown;
                    switch (c.operation) {
                        case "active-read-bandwidth": {
                            const meter =
                                new playbackSettings.ActiveReadBandwidth();
                            const samples: playbackSettings.ActiveReadBandwidthSample[] =
                                [];
                            for (const read of i.reads) {
                                if (read.reset) meter.reset();
                                const s = meter.record(
                                    read.bytes,
                                    read.endedNanos - read.beganNanos,
                                    i.network,
                                    i.fullSpeed,
                                );
                                if (s) samples.push(s);
                            }
                            actual = samples;
                            break;
                        }
                        case "information-reason":
                            actual = playbackInformation.playbackInfoReason(
                                i.reason,
                                {
                                    tuning: i.tuning,
                                    activeBitrate: i.activeBitrate,
                                },
                            );
                            break;
                        case "tuning-json":
                            actual = playbackSettings.parsePlaybackTuningJson(
                                i.raw,
                            );
                            break;
                        case "style-json":
                            actual = playbackSettings.parseSubtitleStyleJson(
                                i.raw,
                            );
                            break;
                        case "subtitle-style":
                            actual = playbackSettings.normalizeSubtitleStyle(
                                i.style,
                            );
                            break;
                        case "unique-local-address":
                            actual = playbackSettings.isUniqueLocalAddress(
                                i.addressBytes,
                            );
                            break;
                        case "audio-output": {
                            const effective =
                                playbackSettings.effectiveCapabilities({
                                    ...streamerFixture,
                                    settings: {
                                        ...streamerFixture.settings,
                                        tuning: i.tuning ?? {},
                                    },
                                });
                            actual = {
                                passthrough: [
                                    ...effective.audioOutput.passthrough,
                                ].sort(),
                                pcmChannels: effective.audioOutput.pcmChannels,
                                maximumInputChannels: Math.max(
                                    ...effective.audioDecoders.map(
                                        (d: any) => d.maxChannels,
                                    ),
                                ),
                            };
                            break;
                        }
                        case "hdr-profile": {
                            const detected =
                                i.fixture === "projector"
                                    ? projectorFixture
                                    : streamerFixture;
                            const effective =
                                playbackSettings.effectiveCapabilities({
                                    ...detected,
                                    settings: {
                                        ...detected.settings,
                                        tuning: i.tuning ?? {},
                                    },
                                });
                            const profile = referenceProfile(effective);
                            const ranges = profile.CodecProfiles.filter(
                                (p: any) => p.Codec === "hevc",
                            )
                                .flatMap((p: any) => p.Conditions)
                                .find(
                                    (cond: any) =>
                                        cond.Property === "VideoRangeType",
                                )
                                .Value.split("|");
                            actual = {
                                hdr10: ranges.includes("HDR10"),
                                dolbyVision: ranges.includes("DOVI"),
                                hdr10Plus: ranges.includes("HDR10Plus"),
                                detectedDolbyVision:
                                    detected.display.hdrFormats.includes(
                                        "DOLBY_VISION",
                                    ),
                            };
                            break;
                        }
                        default:
                            throw new Error(
                                "Unknown playback-settings operation: " +
                                    c.operation,
                            );
                    }
                    expect(actual).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (suite.suite === "live-source") {
        describe(suite.suite, () => {
            for (const c of suite.cases)
                it(c.id, () =>
                    expect(
                        livePosition(
                            c.window,
                            c.positionMs,
                            c.pausedAbsoluteMs,
                        ),
                    ).toEqual(c.expected),
                );
        });
        continue;
    }
    if (suite.suite === "live-guide") {
        describe(suite.suite, () => {
            for (const c of suite.cases)
                it(c.id, () => {
                    const i = c.input;
                    const guide = () =>
                        guidePrograms(i.programs, i.channels, i.start, i.end);
                    let value;
                    switch (c.operation) {
                        case "guide":
                            value = guide().map((p) => p.Id);
                            break;
                        case "guide-metadata":
                            value = guide().map((p) => ({
                                id: p.Id,
                                name: p.Name,
                                start: p.StartDate,
                                end: p.EndDate,
                            }));
                            break;
                        case "program-query":
                            value = {
                                query: {
                                    path: "/LiveTv/Programs",
                                    ...programQuery(
                                        "viewer",
                                        i.channels,
                                        i.start,
                                        i.end,
                                        i.startIndex,
                                        i.limit,
                                    ),
                                },
                                overview: guidePrograms(
                                    [
                                        {
                                            Id: "preview",
                                            Name: "Guide",
                                            ChannelId: i.channels[0],
                                            StartDate: i.start,
                                            EndDate: i.end,
                                            Overview: i.overview,
                                        },
                                    ],
                                    i.channels,
                                    i.start,
                                    i.end,
                                )[0]?.Overview,
                            };
                            break;
                        case "sort":
                            value = sortedChannels(i.channels).map((c) => c.Id);
                            break;
                        case "tune":
                            value = onAir(i.program, i.now);
                            break;
                        case "preview-line":
                            value = guidePreview(i.program, i.channel, i.now);
                            break;
                        case "quiet-refresh":
                            value = refreshDue(i, i.now);
                            break;
                        case "cache": {
                            const accepted =
                                i.account === i.responseAccount &&
                                i.generation === i.responseGeneration;
                            const items = acceptGuidePage(
                                i.account,
                                i.generation,
                                i.responseAccount,
                                i.responseGeneration,
                                i.channels,
                                [],
                                i.programs,
                            );
                            value = {
                                ids: items.map((p) => p.Id),
                                actionAllowed: guideActionAllowed(
                                    {
                                        ...i,
                                        fetchedAt: accepted
                                            ? i.fetchedAt
                                            : null,
                                    },
                                    i.channels,
                                    i.candidate,
                                    i.now,
                                ),
                            };
                            break;
                        }
                        default:
                            throw new Error(
                                "Unknown live guide operation: " + c.operation,
                            );
                    }
                    expect(value).toEqual(c.expected);
                });
        });
        continue;
    }
    if (suite.suite === "live-dvr") {
        describe("shared " + file, () => {
            for (const c of suite.cases)
                it(c.id, async () =>
                    expect(await runDvrVector(c)).toEqual(c.expected),
                );
        });
        continue;
    }
    if (suite.suite === "live-presentation") {
        describe(suite.suite, () => {
            for (const c of suite.cases) {
                const run = livePresentationVectors[c.operation];
                if (!run) {
                    throw new Error(
                        `Missing live-presentation operation: ${c.operation} (${c.id})`,
                    );
                }
                it(c.id, () => {
                    const actual = run(c.input);
                    if (
                        c.operation === "tv-review-surface" ||
                        c.operation === "review-header-navigation"
                    ) {
                        for (const [k, v] of Object.entries(
                            actual as Record<string, unknown>,
                        )) {
                            expect(v).toEqual(c.expected[k]);
                        }
                    } else if (
                        typeof actual === "number" &&
                        typeof c.expected === "number"
                    ) {
                        expect(actual).toBeCloseTo(c.expected, 3);
                    } else {
                        expect(actual).toEqual(c.expected);
                    }
                });
            }
        });
        continue;
    }
    if (suite.suite === "hero-switch") {
        describe("shared " + file, () => {
            const items = suite.items;
            for (const c of suite.cases) {
                it(c.id, () => {
                    expect(c.operation).toBe("hero-switch");
                    let state = new HeroSwitch();
                    const actualSteps = c.input.steps.map((step: any) => {
                        const now = step.at;
                        if ("focus" in step) {
                            state = state.focus(items[step.focus], now);
                        } else if ("art" in step) {
                            state = state.artSettled(step.art, now);
                        } else {
                            state = state.tick(now);
                        }
                        return {
                            shown: state.shown?.Id ?? null,
                            pending: state.pending?.Id ?? null,
                            wanted: state.wantedArt(now),
                            wake: state.nextWakeMillis(now),
                        };
                    });
                    expect({ steps: actualSteps }).toEqual(c.expected);
                });
            }
        });
        continue;
    }
    if (catalogSuites.has(suite.suite)) {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                const execute =
                    browseSliceVectors[suite.suite]?.[c.operation] ??
                    homeVectorOperations[c.operation];
                if (!execute) {
                    throw new Error(
                        `Missing web port for ${suite.suite}:${c.operation} (${c.id})`,
                    );
                }
                it(c.id, async () =>
                    expect(await execute(c.input)).toEqual(c.expected),
                );
            }
        });
        continue;
    }
    if (castSuites.has(suite.suite)) {
        const execCast = (operation: string, state: any, event: any): any => {
            switch (operation) {
                case "capability":
                    return castCapability.castCapability(event);
                case "controls":
                    return castCapability.castControls(event);
                case "reach":
                    return castCapability.castReach(event);
                case "profile":
                    return castCapability.castDeviceProfile(false);
                case "profile-music":
                    return castCapability.castDeviceProfile(true);
                case "media": {
                    const decision: castCapability.CastPlayDecision = {
                        itemId: event.itemId,
                        mediaSource: event.source,
                        method: event.method,
                        url: event.url,
                    };
                    return {
                        url: castCapability.castMediaUrl(decision, event.token),
                        contentType: castCapability.castContentType(decision),
                        subtitles: castCapability.castSubtitles(
                            event.serverUrl,
                            decision,
                            event.token,
                        ),
                    };
                }
                case "cast-queue":
                    return castQueue.castQueue(event);
                case "track-reload":
                    return castQueue.castTrackReload(event);
                case "session":
                    return castSession.reduceCastSession(state, event);
                case "reattach":
                    return castSession.castReattach(event);
                case "cast":
                    return castHandoff.reduceCast(state, event);
                default:
                    throw new Error("Unknown cast operation: " + operation);
            }
        };
        describe("shared " + file, () => {
            for (const c of suite.cases as any[]) {
                it(c.id, () => {
                    let state = c.state;
                    for (const step of c.steps) {
                        const actual = execCast(c.operation, state, step.event);
                        expect(
                            controlProjection(actual, step.expected),
                        ).toEqual(step.expected);
                        state = actual;
                    }
                });
            }
        });
        continue;
    }
    if (suite.suite in browserExcludedSuites) {
        const reason = browserExcludedSuites[suite.suite];
        describe(`excluded (${reason}) ${file}`, () => {
            for (const c of suite.cases) it.todo(c.id);
        });
        continue;
    }
    if (suite.suite === "viewer-settings") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                const owed = viewerSettingsExcluded[c.operation];
                if (owed) {
                    it.todo(`${c.id} (${owed})`);
                    continue;
                }
                const run = viewerSettings[c.operation];
                if (!run)
                    throw new Error(
                        `Missing viewer-settings operation: ${c.operation} (${c.id})`,
                    );
                it(c.id, () =>
                    // A browser never asks for a direct stream, and leads with H.264 until told otherwise.
                    expect(run(c.input)).toEqual(
                        c.operation === "conversion"
                            ? {
                                  ...c.expected,
                                  directStream: false,
                                  firstConverted:
                                      c.input.convertedFormat === "Hevc"
                                          ? "hevc"
                                          : "h264",
                              }
                            : c.expected,
                    ),
                );
            }
        });
        continue;
    }
    if (suite.suite === "play-choice") {
        const by = (sources: any[], id: string) =>
            sources.find((s) => s.Id === id);
        const picked = (i: any, sources: any[]) =>
            playChoice.playChoiceOf(
                by(sources, i.pick.source),
                i.pick.audio,
                i.pick.subtitle,
                i.picked,
            );
        const shown = (c: playChoice.PlayChoice | null) =>
            c && { source: c.source, audio: c.audio, subtitle: c.subtitle };
        const marks = ({ picked }: playChoice.PlayChoice) => ({
            version: !!picked?.version,
            audio: !!picked?.audio,
            subtitle: !!picked?.subtitle,
        });
        // What another player is told: only the viewer's rows, and the file they belong to.
        const handed = (c: playChoice.PlayChoice) => {
            const m = marks(c);
            return {
                source: m.version || m.audio || m.subtitle ? c.source : null,
                audio: m.audio ? c.audio : null,
                subtitle: m.subtitle ? c.subtitle : null,
            };
        };
        const run: Record<string, (i: any) => unknown> = {
            offered: (i) => playChoice.playChoiceOffered(i.sources),
            choosable: (i) =>
                playChoice.choosableVersions(i.sources).map((s) => s.Id),
            line: (i) =>
                playChoice.playChoiceLine(
                    picked(i, i.sources),
                    i.sources,
                    (l) => l,
                ),
            resolve: (i) =>
                shown(playChoice.resolvePlayChoice(picked(i, [i.was]), i.now)),
            "on-version": (i) =>
                shown(
                    playChoice.playChoiceOnVersion(
                        picked(i, i.sources),
                        by(i.sources, i.pick.source),
                        by(i.sources, i.to),
                        "eng",
                    ),
                ),
            pick: (i) => {
                const from = picked(i, i.sources),
                    file = by(i.sources, from.source);
                const next =
                    i.row === "version"
                        ? playChoice.playChoiceOnVersion(
                              from,
                              file,
                              by(i.sources, i.key),
                              "eng",
                          )
                        : (i.row === "audio"
                              ? playChoice.playChoiceOnAudio
                              : playChoice.playChoiceOnSubtitle)(
                              from,
                              file,
                              +i.key,
                          );
                return {
                    ...shown(next),
                    picked: marks(next),
                    handed: handed(next),
                };
            },
            handed: (i) => handed(picked(i, i.sources)),
            saved: (i) => marks(i.saved),
            position: (i) => playChoice.playChoicePosition(i.title, i.version),
            start: (i) =>
                playChoice.playChoiceStart(i.page, i.title, i.version),
        };
        describe("shared " + file, () => {
            for (const c of suite.cases)
                it(c.id, () =>
                    expect(run[c.operation](c.input)).toEqual(c.expected),
                );
        });
        continue;
    }
    if (suite.suite === "home-browse") {
        describe("shared " + file, () => {
            for (const c of suite.cases) {
                const run = homeBrowse[c.operation];
                if (!run) {
                    throw new Error(
                        `Missing home-browse operation: ${c.operation} (${c.id})`,
                    );
                }
                it(c.id, async () => {
                    const actual = await run(c.input);
                    if (c.operation === "reset-home-layout") {
                        expect(actual).toEqual(
                            normalizeHomePreferences(c.expected),
                        );
                    } else {
                        expect(actual).toEqual(c.expected);
                    }
                });
            }
        });
        continue;
    }
    if (controlSuites.has(suite.suite)) {
        if (foundControlSuites.has(suite.suite))
            throw new Error("Duplicate control vector suite: " + suite.suite);
        foundControlSuites.add(suite.suite);
        describe("control " + file, () => {
            for (const c of suite.cases)
                it(c.id, () => {
                    const steps = runControlCase(suite.suite, c);
                    for (const step of steps)
                        expect(
                            controlProjection(step.actual, step.expected),
                        ).toEqual(step.expected);
                });
        });
        continue;
    }
    const browserVisibilityExpected: Record<string, boolean> = {
        "visibility-native-foreground": true,
        "visibility-native-stopped": true,
        "visibility-returned-latched": false,
        "visibility-paused-request": false,
        "visibility-web-background": true,
        "visibility-web-paused": false,
    };
    // Preserve every shared case verbatim. Also feed all six visibility inputs
    // our actual background policy, with explicit browser-policy expectations.
    for (const c of suite.cases.filter(
        (c: any) => c.operation === "visibility-play",
    ))
        it("browser background policy: " + c.id, () => {
            expect(browserVisibilityExpected).toHaveProperty(c.id);
            expect(
                rc28.visibilityPlay(
                    c.input.requested,
                    rc28.WEB_FOREGROUND_REQUIRED,
                    c.input.foreground,
                    c.input.pauseLatched,
                ),
            ).toBe(browserVisibilityExpected[c.id]);
        });
    const runnable = suite.cases;
    describe("shared " + file, () => {
        for (const c of runnable) {
            if (c.operation === "movedToHttps") {
                // The browser refuses the redirect and doesn't say where it led.
                it.todo(c.id + " (a page isn't shown where a server sends it)");
                continue;
            }
            it(c.id, async () => {
                const i = c.input,
                    ctx = suite.context;
                let value: unknown;
                if (suite.suite === "picture-band") {
                    switch (c.operation) {
                        case "find":
                            return expectBand(
                                PictureBandRules.find(
                                    i.frames.map(decodeLuma),
                                    i.frameAspect,
                                ),
                                c.expected,
                            );
                        case "watch": {
                            const watch = new PictureBandWatch(i.frameAspect);
                            expect(i.frames).toHaveLength(c.expected.length);
                            for (const [index, rows] of i.frames.entries()) {
                                expectBand(
                                    watch.offer(decodeLuma(rows)),
                                    c.expected[index],
                                );
                            }
                            return;
                        }
                        case "zoom-frame": {
                            const band =
                                i.band === null
                                    ? null
                                    : new PictureBand(
                                          i.band.top,
                                          i.band.bottom,
                                      );
                            const actual = pictureZoomFrame(
                                i.container[0],
                                i.container[1],
                                i.frame[0],
                                i.frame[1],
                                band,
                                i.progress,
                            );
                            expect(actual).toHaveLength(c.expected.length);
                            actual.forEach((v, index) =>
                                expect(
                                    Math.abs(v - c.expected[index]),
                                ).toBeLessThanOrEqual(0.1),
                            );
                            return;
                        }
                        case "display-aspect": {
                            const actual = frameDisplayAspect(
                                i.width,
                                i.height,
                                i.pixelRatio,
                                i.rotation,
                            );
                            if (c.expected === null) expect(actual).toBeNull();
                            else
                                expect(
                                    Math.abs((actual ?? NaN) - c.expected),
                                ).toBeLessThanOrEqual(0.001);
                            return;
                        }
                        case "orientation": {
                            const band =
                                i.band === null
                                    ? null
                                    : new PictureBand(
                                          i.band.top,
                                          i.band.bottom,
                                      );
                            expect(
                                pictureOrientation(
                                    i.frameAspect,
                                    band,
                                    i.zoomed,
                                ),
                            ).toBe(c.expected);
                            return;
                        }
                        default:
                            throw new Error(
                                "Unknown picture-band operation " + c.operation,
                            );
                    }
                }
                if (
                    playerSuites.includes(suite.suite) ||
                    (suite.suite === "application" &&
                        playerOperations.includes(c.operation))
                ) {
                    expect(playerVector(suite.suite, c.operation, i)).toEqual(
                        c.expected,
                    );
                    return;
                }
                if (suite.suite === "catalog-return") {
                    if (c.operation === "refresh")
                        expect(
                            catalogReturn.catalogReturnRefresh(i.page),
                        ).toEqual(c.expected);
                    else if (c.operation === "progress")
                        expect(
                            catalogReturn.playbackReturnData(
                                i.previous,
                                i.positionTicks,
                                i.ended,
                            ),
                        ).toEqual(c.expected);
                    else if (c.operation === "watching-place")
                        expect(
                            catalogReturn.watchingPlace(
                                i.seenFirst,
                                i.ids,
                                i.savedId,
                                i.savedIndex,
                                i.along,
                            ),
                        ).toEqual(c.expected);
                    else throw new Error("Unknown catalog return operation");
                    return;
                }
                if (suite.suite === "playback-formats") {
                    switch (c.operation) {
                        case "range":
                            value = playbackFormats.sourceRange(
                                i.range,
                                i.profile,
                            );
                            break;
                        case "profile":
                            value = playbackFormats.profile(i.profile);
                            break;
                        case "decoder":
                            value = playbackFormats.decoder(i.hwdec);
                            break;
                        case "display":
                            value = playbackFormats.display(
                                i.transfer,
                                i.output,
                            );
                            break;
                        default:
                            throw new Error(
                                "Unknown playback format operation",
                            );
                    }
                    expect(value).toEqual(c.expected);
                    return;
                }
                if (suite.suite === "playback-information") {
                    // One strict runner: unknown operations and malformed inputs throw.
                    expect(playbackInformation.runVector(c)).toEqual(
                        c.expected,
                    );
                    return;
                }
                switch (c.operation) {
                    case "detail-play-item":
                        value =
                            family.playItem(i.item, i.nextUp, i.episodes)?.Id ??
                            null;
                        break;
                    case "detail-play-label":
                        value = family.playLabel(
                            i.item,
                            i.playItem,
                            i.finished ?? false,
                        );
                        break;
                    case "detail-finished-line":
                        value = family.playbackFinishedLine(i.title);
                        break;
                    case "catalog-announcement":
                        value = family.catalogAnnouncement(i.item);
                        break;
                    case "runtime-label":
                        value = cardPresentation.runtimeLabel(i.ticks);
                        break;
                    case "catalog-placeholder-kind":
                        value = cardPresentation.catalogPlaceholderKind(i.item);
                        break;
                    case "media-badges":
                        value = family.mediaBadges(i.source);
                        break;
                    case "touch-player-back":
                        value = touchWindow.touchPlayerBack(
                            i.sheetOpen,
                            i.menuOpen,
                        );
                        break;
                    case "touch-pip-allowed":
                        value = touchWindow.pictureInPictureAllowed(i);
                        break;
                    case "touch-pip-actions":
                        value = touchWindow.pictureInPictureActions(
                            i.primary,
                            i.canSeekBack,
                            i.canSeekForward,
                        );
                        break;
                    case "touch-pip-aspect":
                        value = touchWindow.pictureInPictureAspect(
                            i.width,
                            i.height,
                            i.pixelRatio,
                        );
                        break;
                    case "quick-connect-code":
                        value = {
                            normalized: quickConnect.normalizeQuickConnectCode(
                                i.input,
                            ),
                            valid: quickConnect.validQuickConnectCode(i.input),
                        };
                        break;
                    case "quick-connect-approval-result":
                        value = quickConnect.quickConnectApprovalResult(
                            i.status,
                            i.approved,
                        );
                        break;
                    case "profile-pin-valid":
                        value = profileLock.validProfilePin(i.pin);
                        break;
                    case "profile-pin-needed":
                        value = profileLock.profilePinNeeded(
                            i.hasPin
                                ? { hash: "hash", askOnStart: i.askOnStart }
                                : null,
                            i.reason,
                            i.unlocked,
                        );
                        break;
                    case "profile-pin-attempt": {
                        const next = profileLock.profilePinAttempt(
                            {
                                hash: "hash",
                                failures: i.failures,
                                failedAt: i.failedAt,
                            },
                            i.now,
                            i.correct,
                        );
                        const lockedOut = profileLock.profilePinLockedOut(next);
                        value = {
                            failures: next.failures,
                            failedAt: next.failedAt,
                            cooldownMs: lockedOut
                                ? null
                                : profileLock.profilePinCooldown(next, i.now),
                            lockedOut,
                        };
                        break;
                    }
                    case "profile-pin-relock":
                        value = profileLock.profilePinRelock(
                            i.backgroundedAt,
                            i.now,
                        );
                        break;
                    case "profile-pin-change":
                        value = profileLock.profilePinChangeAllowed(
                            i.hasPin ? { hash: "hash" } : null,
                            i.pinConfirmed,
                            i.passwordProven,
                        );
                        break;
                    case "profile-pin-away":
                        value = profileLock.profilePinAwayRuns(
                            i.sceneVisible,
                            i.pictureInPicture,
                            i.playing,
                        );
                        break;
                    case "profile-pin-proof":
                        value = profileLock.profilePinProofKept(i.event);
                        break;
                    case "access-refusal":
                        value = accountStore.accessRefusal(i.signIn).message;
                        break;
                    case "sync-group-list":
                        value = syncProtocol.syncGroupList(
                            i.accessAllowed,
                            i.policy,
                            i.busy,
                            i.failed,
                            i.count,
                        );
                        break;
                    case "audio-track-index":
                        value = audioTrackIndex(
                            i.streams,
                            i.selected,
                            i.serverDefault,
                        );
                        break;
                    case "track-labels":
                        value = playerTrackLabels(i.streams);
                        break;
                    case "visibility-play":
                        value = rc28.visibilityPlay(
                            i.requested,
                            i.foregroundRequired,
                            i.foreground,
                            i.pauseLatched,
                        );
                        break;
                    case "detail-retry-description":
                        value = rc28.detailRetryDescription(i.reason);
                        break;
                    case "detail-quiet-departing-change":
                        value = rc28.detailQuietDepartingChange(
                            i.handoff,
                            i.action,
                            i.onlyLabelChanged,
                        );
                        break;
                    case "detail-quiet-request-rediscovery":
                        value = rc28.detailQuietRequestRediscovery(
                            i.action,
                            i.onlyLabelChanged,
                            i.rediscovery,
                        );
                        break;
                    case "detail-request-once-feedback": {
                        const feedback = new rc28.DetailRequestOnceFeedback();
                        value = i.steps.map((step: any) =>
                            feedback.update(
                                step.request ?? null,
                                step.eligible,
                                step.submitted,
                            ),
                        );
                        break;
                    }
                    case "detail-held-label-presentation":
                        value = rc28.detailHeldLabelPresentation(
                            i.selectedWhileHeld,
                            i.heldLabelRequested,
                        );
                        break;
                    case "detail-feedback-source":
                        value = rc28.detailFeedbackSource(
                            i.currentPage,
                            i.selectedAction,
                        );
                        break;
                    case "detail-pending-presentation-label":
                        value = rc28.detailPendingPresentationLabel(
                            i.held,
                            i.requested,
                            i.available,
                            i.plain,
                            i.pending,
                        );
                        break;
                    case "detail-completion-presented-played":
                        value = rc28.detailCompletionPresentedPlayed(
                            i.played,
                            i.completionIntent,
                        );
                        break;
                    case "detail-played-request-notice":
                        value = rc28.detailPlayedRequestNotice(
                            i.wanted,
                            i.current,
                        );
                        break;
                    case "detail-reader-focus-clear":
                        value = rc28.detailReaderFocusClear(
                            i.currentPage,
                            i.ownedHeader,
                            i.sameNativeNode,
                        );
                        break;
                    case "detail-retry-failure-cue":
                        value = rc28.detailRetryFailureCue(
                            i.baseline ?? null,
                            i.attempt,
                            i.loading,
                            i.failed,
                            i.resumed,
                        );
                        break;
                    case "detail-retry-attempt-succeeded":
                        value = rc28.detailRetryAttemptSucceeded(
                            i.baseline ?? null,
                            i.attempt,
                            i.loading,
                            i.failed,
                        );
                        break;
                    case "detail-raw-read-acknowledgement":
                        value = rc28.detailRawReadAcknowledgement(
                            i.raw,
                            i.acknowledged,
                        );
                        break;
                    case "detail-pending-presentation-visible":
                        value = rc28.detailPendingPresentationVisible(
                            i.waiting,
                            i.resumed,
                            i.published,
                        );
                        break;
                    case "detail-completion-intent-retained":
                        value = rc28.detailCompletionIntentRetained(
                            i.reportFailed,
                            i.reportPending,
                            i.rawReadSucceeded,
                        );
                        break;
                    case "detail-retry-cue-can-wait":
                        value = rc28.detailRetryCueCanWait(
                            i.accessibilityEnabled,
                            i.elapsedMillis,
                        );
                        break;
                    case "detail-completion-may-apply":
                        value = rc28.detailCompletionMayApply(
                            i.reportChoiceRevision ?? null,
                            i.currentChoiceRevision,
                        );
                        break;
                    case "detail-pending-feedback":
                        value = rc28.detailPendingFeedback(i.steps);
                        break;
                    case "detail-pending-plain-label":
                        value = rc28.detailPendingPlainLabel(
                            i.target,
                            i.known,
                            i.played,
                            i.favorite,
                        );
                        break;
                    case "external-subtitle-loading":
                        value = {
                            retryDelayMs: rc26.externalSubtitleRetryDelay(
                                i.errorCount,
                            ),
                            sourceOffsetMs: rc26.externalSubtitleOffset(
                                i.fullTimeline,
                                i.serverStartMs,
                            ),
                        };
                        break;
                    case "subtitle-selection-local":
                        value = rc26.canSelectSubtitleLocally(
                            i.transcoding,
                            i.subtitle,
                            i.currentLocal,
                            i.nextLocal,
                        );
                        break;
                    case "report-track-index":
                        value = rc26.reportTrackIndex(
                            i.selectedIndex,
                            i.chosenByViewer,
                        );
                        break;
                    case "track-selection-unchanged":
                        value = rc26.unchangedTrack(
                            i.currentIndex,
                            i.pickedIndex,
                        );
                        break;
                    case "playback-report-fields":
                        value = rc26.playbackReportFields(
                            i.kind,
                            i.positionTicks,
                            i.audio,
                            i.subtitle,
                            i.audioViewer,
                            i.subtitleViewer,
                        );
                        break;
                    case "seek-step":
                        value = rc26.seekStepTarget(
                            i.positionMs,
                            i.pendingMs,
                            i.deltaMs,
                            i.durationMs,
                        );
                        break;
                    case "detail-empty":
                        value = rc26.showDetailEmptyState(
                            i.itemType,
                            i.loading,
                            i.readSucceeded,
                            i.readFailed,
                            i.episodeCount,
                            i.seasonCount,
                        );
                        break;
                    case "detail-action-state":
                        value = rc26.detailActionDescription(
                            i.currentState ?? null,
                            i.available,
                        );
                        break;
                    case "detail-held-label":
                        value = rc26.detailHeldActionLabel(i.target);
                        break;
                    case "detail-unavailable-label":
                        value = rc26.detailUnavailableActionLabel(i.target);
                        break;
                    case "detail-failure-key":
                        value = rc26.detailFailureKey(
                            i.readRecovery,
                            i.retrying,
                            i.writeAttempt ?? null,
                        );
                        break;
                    case "detail-failure-presentation": {
                        let previous: rc26.DetailFailurePresentation | null =
                            null;
                        value = i.steps.map((step: any) => {
                            previous = rc26.presentDetailFailure(
                                previous,
                                step.key ?? null,
                                step.message ?? null,
                            );
                            return previous?.message ?? null;
                        });
                        break;
                    }
                    case "detail-ready-cue":
                        value = rc26.detailReadyCue(i.label);
                        break;
                    case "detail-ready-feedback": {
                        const f = new rc26.DetailReadyFeedback();
                        value = i.steps.map((s: any) =>
                            f.update(
                                s.held,
                                s.focused ?? null,
                                s.resumed,
                                s.usable ?? true,
                                {
                                    presented: s.presented ?? false,
                                    cancelled: s.cancelled ?? false,
                                    submitted: s.submitted ?? true,
                                    nativePresented: s.nativePresented ?? null,
                                },
                            ),
                        );
                        break;
                    }
                    case "detail-read-lifecycle": {
                        const lifecycle = new rc26.DetailReadLifecycle();
                        value = i.resumes.map(() => lifecycle.resumed());
                        break;
                    }
                    case "detail-arrival-pending": {
                        let pending = true;
                        value = i.restored.map(
                            (restored: boolean) =>
                                (pending = rc26.detailArrivalStillPending(
                                    pending,
                                    restored,
                                )),
                        );
                        break;
                    }
                    case "detail-request-priority":
                        value = rc26.detailRequestFeedbackIsUrgent(
                            i.newlyAccepted,
                            i.requested,
                            i.available,
                        );
                        break;
                    case "catalog-arrival-animation":
                        value = rc26.catalogArrivalUsesAnimation(
                            i.accessibilityEnabled,
                            i.sourceIsPlayback,
                            i.destinationIsCatalog,
                            i.returning ?? false,
                        );
                        break;
                    case "detail-arrival-publication":
                        value = rc26.detailArrivalAwaitsAction(
                            i.loading,
                            i.contentRevealed,
                            i.returningFromPlayback,
                        );
                        break;
                    case "detail-metadata-handoff":
                        value = rc26.detailMetadataAwaitsHandoff(
                            i.hasActions,
                            i.handoffFinished,
                            i.returningFromPlayback,
                            i.failed,
                        );
                        break;
                    case "detail-retain-season-focus":
                        value = rc26.detailRetainsSeasonFocus(
                            i.selectedSection,
                            i.restored,
                            i.semanticsRevealed,
                            i.selectedId,
                            i.seasonIds,
                        );
                        break;
                    case "detail-host-focus-handoff":
                        value = rc26.detailSuppressesEmptyHostFocus(
                            i.ordinaryArrivalWithActions,
                            i.handoffFinished,
                            i.returningFromPlayback,
                            i.recoveryHandoff,
                            i.failed,
                        );
                        break;
                    case "detail-completion-read":
                        value = rc26.detailReadCanReplaceCompletion(
                            i.completionItem,
                            i.completionRead,
                            i.item,
                            i.read,
                            i.succeeded,
                        );
                        break;
                    case "detail-cold-pending":
                        value = rc26.detailNeedsPendingControls(
                            i.loading,
                            i.firstArrival,
                            i.canQueue,
                            i.returningFromPlayback ?? false,
                        );
                        break;
                    case "detail-requested-label":
                        value = rc26.detailRequestedActionLabel(
                            i.target,
                            i.newlyAccepted,
                        );
                        break;
                    case "catalog-refresh-revision":
                        value = rc26.catalogRevisionNeedsRefresh(
                            i.previous ?? null,
                            i.current,
                        );
                        break;
                    case "detail-read-band":
                        value = rc26.detailReadBandText(i.retrying, i.reason);
                        break;
                    case "detail-session-read":
                        value = rc26.detailSessionNeedsRead(
                            i.newRevision,
                            i.refreshed,
                            i.container,
                            i.alreadyConfirmed,
                        );
                        break;
                    case "detail-read-failure":
                        value = rc26.detailReadHasFailure(
                            i.readFailed,
                            i.reason ?? null,
                            i.mutationReady,
                        );
                        break;
                    case "detail-request-cue-active":
                        value = rc26.detailRequestCueRemainsActive(
                            i.active,
                            i.readerLeftAction,
                            i.requested ?? true,
                            i.presented ?? true,
                        );
                        break;
                    case "detail-confirmed-leaf":
                        value = rc26.detailHasConfirmedLeafRead(
                            i.readSucceeded,
                            i.sameUserData,
                            i.container,
                        );
                        break;
                    case "detail-read-dependencies":
                        value = rc26.detailReadRequiresDependents(i.type);
                        break;
                    case "homeRows":
                        value = assembleHome(
                            i.views,
                            i.resume,
                            i.nextUp,
                            i.latest,
                        ).map((r) => ({
                            key: r.key,
                            title: r.title,
                            items: r.items.map((x) => x.Id),
                            library: r.key === "libraries",
                            wide: ["resume", "nextup"].includes(r.key),
                        }));
                        break;
                    case "timelineThroughTrackSwitch": {
                        const decisions = i.responses.map((r: any) =>
                            protocolDecision(ctx, i.itemId, r),
                        );
                        value = {
                            initialSeekMs: [i.startMs, i.positionsMs[1]],
                            positionTicks: i.positionsMs.map(
                                (p: number, n: number) => {
                                    const d = decisions[n < 2 ? 0 : 1];
                                    if ("unplayable" in d)
                                        throw new Error(
                                            "Unplayable timeline fixture",
                                        );
                                    return progressReport(
                                        d as any,
                                        p / 1000,
                                        false,
                                    ).PositionTicks;
                                },
                            ),
                            sessions: decisions.map(
                                (d: any) => d.playSessionId,
                            ),
                        };
                        break;
                    }
                    case "profile":
                        value = referenceProfile(i.capabilities);
                        break;
                    case "compatibility":
                        value = referenceCompatibility(
                            referenceProfile(i.capabilities),
                            i.combo,
                        );
                        break;
                    case "request":
                        value = playbackRequest(
                            ctx.account.userId,
                            referenceProfile(i.capabilities),
                            i,
                            i.capabilities.settings?.maxStreamingBitrate ??
                                200000000,
                        );
                        break;
                    case "asksFirst":
                        value = asksFirst(i.value, i.url);
                        break;
                    case "suggestedAddress":
                        value = suggestedAddress(i.value);
                        break;
                    case "address":
                        try {
                            value = { urls: addressCandidates(i.value) };
                        } catch {
                            value = { error: "IllegalArgumentException" };
                        }
                        break;
                    case "authorization":
                        value = authorization(
                            i.deviceId ?? ctx.identity.deviceId,
                            i.token,
                            i.deviceName ?? ctx.identity.deviceName,
                            i.version ?? ctx.identity.version,
                        );
                        break;
                    case "sameOrigin":
                        value = sameOrigin(ctx.server.url, i.url);
                        break;
                    case "resolve":
                        value = resolve(ctx.server.url, i.url);
                        break;
                    case "stripApiKey":
                        value = stripApiKey(i.url);
                        break;
                    case "image":
                        value = imageUrl(
                            ctx.server.url,
                            i.item,
                            i.width,
                            i.height,
                            i.wide,
                        );
                        break;
                    case "chapterImage":
                        value = chapterImageUrl(
                            ctx.server.url,
                            i.itemId,
                            i.index,
                            i.tag,
                        );
                        break;
                    case "trickplaySheet":
                        value = trickplaySheetUrl(
                            ctx.server.url,
                            i.itemId,
                            i.mediaSourceId,
                            i.width,
                            i.sheet,
                        );
                        break;
                    case "decision":
                        value = decisionProjection(
                            protocolDecision(
                                ctx,
                                i.itemId,
                                i.response,
                                i.mediaSourceId,
                            ),
                        );
                        break;
                    case "ticks":
                        value = ticksFromNanoseconds(i.nanoseconds);
                        break;
                    case "reports": {
                        const d = {
                            itemId: "film",
                            source: { Id: "source", LiveStreamId: "live" },
                            method: i.method,
                            url: "",
                            playSessionId: "session",
                        };
                        value = {
                            progress: progressReport(
                                d,
                                i.positionMs / 1000,
                                i.paused,
                                i.audioStreamIndex,
                                i.subtitleStreamIndex,
                                i.canSeek,
                            ),
                            stopped: stopReport(
                                d,
                                i.positionMs / 1000,
                                i.failed,
                            ),
                        };
                        break;
                    }
                    case "validateBitrate":
                        try {
                            value = validateMaxStreamingBitrate(i.value);
                        } catch {
                            value = { error: "IllegalArgumentException" };
                        }
                        break;
                    case "server-label":
                        value = serverLabel(i.server, i.all);
                        break;
                    case "search-duplicate-labels":
                        value = searchDuplicateLabels(i.items);
                        break;
                    case "settings":
                        value = decodeSettings(i);
                        break;
                    case "validate-bitrate":
                        value = { valid: validateBitrate(i.bitrateMbps) };
                        break;
                    case "default-stream":
                        value = defaultStream(
                            i.streams,
                            i.type,
                            i.serverIndex,
                            i.preferredLanguage,
                        );
                        break;
                    case "caption-language":
                        value = captionLanguage(
                            i.enabled,
                            i.configuration,
                            i.tvLanguage,
                        );
                        break;
                    case "caption-index":
                        value = captionIndex(i.source, i.preferredLanguage);
                        break;
                    case "resume-start":
                        value = resumeStartMs(
                            i.ticks,
                            i.resume,
                            i.explicitPositionMs,
                        );
                        break;
                    case "user-configuration":
                        value = userConfiguration(i.fields, i.change);
                        break;
                    case "end-position":
                        value = endPosition(i.positionMs, i.durationMs);
                        break;
                    case "active-segment":
                        value =
                            activeSegment(i.segments, i.positionMs, i.modes)
                                ?.Id ?? null;
                        break;
                    case "next-card":
                        value = {
                            card: nextCard(
                                i.positionMs,
                                i.durationMs,
                                i.segments,
                                i.earlyNext,
                                i.putAway,
                            ),
                            completes: nextCompletes(
                                i.positionMs,
                                i.durationMs,
                                i.segments,
                                i.earlyNext,
                            ),
                        };
                        break;
                    case "next-trigger":
                        value = nextTrigger(
                            i.durationMs,
                            i.segments,
                            i.earlyNext ?? true,
                        );
                        break;
                    case "stop-rule":
                        value = reportedStop(
                            i.positionTicks,
                            i.runtimeTicks,
                            i.naturalEnd,
                            i.video ?? true,
                        );
                        break;
                    case "reported-stop": {
                        const shown = detailDisplayedUserData(
                            i.server,
                            i.reported,
                            i.reportPending,
                        );
                        value = {
                            PlaybackPositionTicks:
                                shown.PlaybackPositionTicks ?? 0,
                            Played: shown.Played ?? false,
                            IsFavorite: shown.IsFavorite ?? false,
                            PlayCount: shown.PlayCount ?? 0,
                        };
                        break;
                    }
                    case "season-watched-shown":
                        value = {
                            Played: !!detailSeasonShownWatched(
                                i.season,
                                i.episodes,
                                i.reportPending,
                            ).UserData?.Played,
                        };
                        break;
                    case "next-overview":
                        value = nextCardOverview(i.overview ?? null);
                        break;
                    case "grid-vertical-move":
                        value = gridVerticalMove(
                            i.index,
                            i.columns,
                            i.count,
                            i.down,
                            i.loadingMore ?? false,
                        );
                        break;
                    case "next-countdown":
                        value = nextCountdown(
                            i.wallSeconds,
                            i.creditsCountdown,
                            i.mediaLeftMs,
                            i.speed,
                            i.autoPlay,
                            i.ended,
                            i.suspended,
                        );
                        break;
                    case "next-adjacency":
                        value = nextAdjacency(i.item, i.items)?.Id ?? null;
                        break;
                    case "seek-required":
                        value = seekRequired(i.decision);
                        break;
                    case "seek-start":
                        value = seekStart(i.decision, i.targetMs);
                        break;
                    case "seek-url":
                        value = urlProjection(seekUrl(i.decision, i.startMs));
                        break;
                    case "audio-encodes":
                        value = audioEncodes(i.decision);
                        break;
                    case "preserve-video": {
                        const d = preserveVideo(
                            i.decision,
                            i.subtitleStreamIndex,
                        );
                        value =
                            "unplayable" in d
                                ? d
                                : {
                                      ...decisionProjection(d),
                                      url: urlProjection(d.url),
                                  };
                        break;
                    }
                    case "prepare-preserve-video": {
                        let sent: any;
                        const client = new ParityCatalogClient(
                            ctx,
                            async (url, init) => {
                                expect(String(url)).toBe(
                                    resolve(
                                        ctx.server.url,
                                        "Items/film/PlaybackInfo",
                                    ),
                                );
                                expect(init?.method).toBe("POST");
                                if (sent)
                                    throw new Error(
                                        "Unexpected duplicate prepare",
                                    );
                                sent = JSON.parse(String(init?.body));
                                return new Response(
                                    JSON.stringify(i.response),
                                    { status: 200 },
                                );
                            },
                        );
                        // The operation's documented projection excludes platform DeviceProfile.
                        // Use a native-adapter slot, never Android decoder declarations.
                        const outcome = await client.prepare(
                            "film",
                            {},
                            i.request,
                            ctx.capabilities.settings.maxStreamingBitrate,
                        );
                        for (const key of [
                            "DeviceProfile",
                            "EnableTranscoding",
                            "AutoOpenLiveStream",
                            "AlwaysBurnInSubtitleWhenTranscoding",
                        ])
                            delete sent[key];
                        value = {
                            request: sent,
                            outcome:
                                "unplayable" in outcome
                                    ? outcome
                                    : {
                                          ...decisionProjection(outcome),
                                          url: urlProjection(outcome.url),
                                      },
                        };
                        break;
                    }
                    case "http": {
                        const requests: any[] = [],
                            responses = [...i.responses];
                        const client = new ParityCatalogClient(
                            ctx,
                            async (url, init) => {
                                const u = new URL(String(url));
                                requests.push({
                                    method: init?.method ?? "GET",
                                    path: u.pathname,
                                    query: urlProjection(u.href).query,
                                    authorization: new Headers(
                                        init?.headers,
                                    ).get("Authorization"),
                                    body: init?.body
                                        ? JSON.parse(String(init.body))
                                        : null,
                                });
                                const response = responses.shift();
                                if (!response)
                                    throw new Error("Unexpected extra request");
                                return new Response(
                                    response.status === 204
                                        ? null
                                        : JSON.stringify(response.body),
                                    { status: response.status },
                                );
                            },
                        );
                        let result: any = { kind: "success" };
                        try {
                            let detail: any;
                            switch (i.action) {
                                case "prepare": {
                                    const outcome = await client.prepare(
                                        i.itemId,
                                        referenceProfile(i.capabilities),
                                        i,
                                        i.capabilities.settings
                                            ?.maxStreamingBitrate ?? 200000000,
                                    );
                                    result.outcome =
                                        decisionProjection(outcome);
                                    break;
                                }
                                case "catalog.views":
                                    await client.views();
                                    break;
                                case "catalog.resume":
                                    await client.resume();
                                    break;
                                case "catalog.nextUp":
                                    await client.nextUp(i.seriesId);
                                    break;
                                case "catalog.latest":
                                    await client.latest(i.parentId);
                                    break;
                                case "catalog.localTrailers":
                                case "catalog.specialFeatures":
                                case "catalog.similar": {
                                    const kind =
                                        i.action === "catalog.similar"
                                            ? "similar"
                                            : i.action ===
                                                "catalog.specialFeatures"
                                              ? "extras"
                                              : "trailers";
                                    const r = discoveryRequest(kind, i.itemId);
                                    await client.request(r.path, r.query);
                                    break;
                                }
                                case "catalog.photos": {
                                    const r = photoRequest(
                                        i.parentId,
                                        i.sortBy,
                                        i.descending,
                                    );
                                    await client.request(r.path, r.query);
                                    break;
                                }
                                case "catalog.screensaverItems":
                                    await client.screensaverItems();
                                    break;
                                case "catalog.parentalRatings":
                                    await client.parentalRatings();
                                    break;
                                case "catalog.sortNames":
                                    await client.request(
                                        "Items",
                                        browse.sortNamesParameters(
                                            i.parentId,
                                            i.includeItemTypes,
                                            i.recursive,
                                            i.sortBy,
                                            i.descending,
                                            i.filters,
                                        ),
                                    );
                                    break;
                                case "catalog.items":
                                    await client.items(i);
                                    break;
                                case "catalog.item":
                                    detail = await client.item(i.itemId);
                                    result.resumeTicks =
                                        detail.UserData
                                            ?.PlaybackPositionTicks ?? 0;
                                    break;
                                case "catalog.seasons":
                                    await client.seasons(i.seriesId);
                                    break;
                                case "catalog.episodes":
                                    await client.episodes(
                                        i.seriesId,
                                        i.seasonId,
                                    );
                                    break;
                                case "catalog.played":
                                    await client.played(
                                        i.itemId,
                                        i.value,
                                        i.at,
                                    );
                                    break;
                                case "catalog.favorite":
                                    await client.favorite(i.itemId, i.value);
                                    break;
                                case "search":
                                    await client.search(i.kind, i.query);
                                    break;
                                case "personItems":
                                    await client.personItems(
                                        i.personId,
                                        i.startIndex,
                                        i.limit,
                                    );
                                    break;
                                case "configuration":
                                    result.configuration =
                                        await client.configuration();
                                    break;
                                case "saveConfiguration":
                                    await client.saveConfiguration(i.fields);
                                    break;
                                case "stopEncoding":
                                    await client.stopEncoding(i.playSessionId);
                                    break;
                                case "reportStart":
                                    await client.report("Start", i.body);
                                    break;
                                case "reportProgress":
                                    await client.report("Progress", i.body);
                                    break;
                                case "reportStopped":
                                    await client.report("Stopped", i.body);
                                    break;
                                default:
                                    throw new Error(
                                        "Unknown HTTP action " + i.action,
                                    );
                            }
                        } catch (e: any) {
                            if (!e.kind) throw e;
                            result = { kind: "failure", errorKind: e.kind };
                        }
                        value = { requests, result };
                        break;
                    }
                    default:
                        throw new Error(
                            "Unimplemented portable operation: " + c.operation,
                        );
                }
                expect(value).toEqual(c.expected);
            });
        }
    });
}
for (const suite of controlSuites)
    if (!foundControlSuites.has(suite))
        throw new Error("Missing control vector suite: " + suite);
