/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    heldSeekStep,
    allowRepeat,
    playerBack,
    BackPressGate,
    restoreLastControl,
} from "./player-input";
import * as tuning from "./playback-tuning";
import * as quality from "./player-quality";
import * as remote from "./remote-subtitles";
import * as timing from "../../src/player-subtitles";
import {
    playerTrackLabels,
    orderedTracks,
    emptyTrackMessage,
} from "../../src/player-track-labels";
import { languageOption } from "./track-language";
import { nextAdvanceCompletes } from "./parity";
import { carryTracks, carrySources } from "./track-carry";
import { automaticNext, countdownFraction, SleepTimer } from "./continuation";
import {
    tunings,
    compressorGainDb,
    ceilingDbtp,
    boostAvailability,
} from "./dialogue-boost";

export const tuningOperations = [
    "subtitle-policy",
    "quality-cap",
    "quality-reduction",
    "quality-falling-behind",
    "quality-shortage-start",
    "quality-shortage-sustained",
    "network-classification",
    "resume-position",
    "early-next",
    "automatic-next",
];
export const playerSuites = [
    "player-quality",
    "quality-auto-floor",
    "subtitle-download",
    "subtitle-timing",
    "player-finish",
    "track-lists",
];
export const playerOperations = [
    "controls-restore-last-action",
    "held-seek-step",
    "held-seek-repeat",
    "tv-player-back",
    "tv-player-back-gate",
    "track-carry",
    "track-carry-source",
    "track-menu-empty",
    "next-episode-will-auto-advance",
    "next-episode-countdown-progress",
];
export function playerVector(suite: string, operation: string, i: any) {
    switch (suite) {
        case "playback-settings":
            switch (operation) {
                case "subtitle-policy":
                    return tuning.subtitlePolicy(i.tuning?.subtitleBurnIn);
                case "quality-cap":
                    return tuning.qualityCap(
                        i.homeMbps,
                        i.network,
                        i.estimatedBandwidth,
                        i.overrideMbps,
                        i.tuning,
                    );
                case "quality-reduction":
                    return tuning.canReduceQuality(
                        i.currentCap,
                        i.proposedCap,
                        i.sampleCount,
                        i.sampleBytes,
                        i.elapsedSinceAdjustmentMs,
                    );
                case "quality-falling-behind":
                    return tuning.fallingBehind(
                        i.bufferedAheadMs,
                        i.bufferedGainMs,
                        i.elapsedMs,
                        i.speed ?? 1,
                    );
                case "quality-shortage-start":
                    return tuning.shortageStart(
                        i.previousSampleMs,
                        i.previousBufferedAheadMs,
                        i.nowMs,
                    );
                case "quality-shortage-sustained":
                    return tuning.sustainedShortage(i.shortageMs);
                case "network-classification":
                    return tuning.classifyNetwork(i.metered, i.localEndpoint);
                case "resume-position":
                    return tuning.resumePosition(
                        i.savedPositionMs,
                        i.tuning?.rewindSeconds,
                    );
                case "early-next":
                    return tuning.allowEarlyNext(
                        i.hasPostCreditsScene,
                        i.tuning?.postCredits,
                    );
                case "automatic-next":
                    return tuning.canAutoAdvance(i.ended, i.tuning ?? {});
            }
            break;
        case "quality-auto-floor":
            if (operation === "stream-bitrate")
                return quality.streamBitrate(i.method, i.source, i.url);
            if (operation === "measured-bitrate")
                return tuning.measuredBitrate(i.bytes, i.mediaMs);
            if (operation === "network-keeps-stream")
                return tuning.keepsStream(i.original, i.streamBitrate, i.cap);
            return quality.automaticQuality(
                i.estimate,
                i.streamBitrate,
                i.ceiling,
            );
        case "player-quality":
            switch (operation) {
                case "choices":
                    return quality.qualityChoices.map(quality.qualityLabel);
                case "label":
                    return quality.qualityLabel(i.overrideMbps);
                case "context":
                    return quality.qualityContext(
                        i.network,
                        i.configuredBitrate,
                    );
                case "notice":
                    return quality.qualityNotice(
                        i.overrideMbps,
                        i.activeBitrate,
                        i.configuredBitrate,
                        i.streamBitrate,
                    );
                case "choose":
                    return quality.chooseQuality(i.chooseMbps);
            }
            break;
        case "subtitle-download":
            switch (operation) {
                case "access":
                    return remote.subtitleAccess(
                        i.playable,
                        i.isAdministrator,
                        i.subtitleManagement,
                        i.fetchers,
                    );
                case "failure":
                    return i.statuses.map(remote.subtitleFailure);
                case "order":
                    return remote.rankedSubtitles(i.results).map((r) => r.Id);
                case "details":
                    return remote.subtitleFacts(i.result);
                case "title":
                    return remote.subtitleTitle(i.result);
                case "initial-language":
                    return remote.initialLanguage(
                        [
                            i.subtitlePreference,
                            i.audioPreference,
                            i.deviceLanguage,
                        ],
                        i.cultures,
                    );
                case "language-choices":
                    return remote
                        .languageChoices(i.first, i.cultures)
                        .map((c) => c.ThreeLetterISOLanguageName);
                case "adopt":
                    return remote.adoptSubtitle(
                        i.before,
                        i.after,
                        i.selectedAudio,
                        i.language,
                        i.format,
                    );
            }
            break;
        case "subtitle-timing":
            switch (operation) {
                case "label":
                    return timing.subtitleDelayLabel(i.ms);
                case "normalize":
                    return timing.normalizeDelay(i.ms);
                case "can-step":
                    return timing.canStepDelay(i.ms, i.direction);
                case "step":
                    return timing.stepDelay(i.ms, i.direction);
                case "held-step":
                    return timing.heldStepDelay(i.ms, i.direction, i.heldMs);
                case "section":
                    return timing.timingSection(i.subtitleOn, i.burnedIn);
                case "help":
                    return timing.timingHelp;
                case "burned-in":
                    return timing.burnedTiming;
            }
            break;
        case "player-finish":
            if (operation === "sleep-timer") {
                const timer = new SleepTimer();
                return i.steps.map((s: any) => {
                    if (s.choose) timer.choose(s.choose, s.at);
                    if (s.wake) timer.wake();
                    const fired = timer.update(s.at, s.item, s.ended);
                    return {
                        fired,
                        asleep: timer.asleep,
                        allowsAutomaticNext: timer.allowsNext(s.item),
                        caption: timer.caption(s.at),
                    };
                });
            }
            if (operation === "next-advance")
                return nextAdvanceCompletes(i.positionMs, i.triggerMs, i.ended);
            if (operation === "dialogue-boost-availability")
                return i.cases.map((c: any) =>
                    boostAvailability(c.encodedAudio, c.engineSupports),
                );
            if (operation === "dialogue-boost-compressor") {
                const curve = (t: typeof tunings.Dialogue) => ({
                    gainDb: i.levelsDb.map(
                        (db: number) => +compressorGainDb(db, t).toFixed(2),
                    ),
                    makeupDb: t.makeupDb,
                });
                return {
                    Dialogue: curve(tunings.Dialogue),
                    Night: curve(tunings.Night),
                    ceilingDbtp,
                };
            }
            break;
        case "track-lists":
            if (operation === "language-preference-option")
                return languageOption(i.saved, i.options);
            if (operation === "track-menu-rows") {
                const ordered = orderedTracks(i.streams, i.preferredLanguages),
                    labels = playerTrackLabels(ordered);
                const rows = ordered.map((s, n) => ({
                    index: s.Index,
                    label: labels[n],
                }));
                if (rows.length && i.type === "Subtitle")
                    rows.unshift({ index: -1, label: "Off" });
                return rows;
            }
            break;
        case "application":
            switch (operation) {
                case "controls-restore-last-action":
                    return restoreLastControl(i.hiddenAtMs, i.nowMs);
                case "held-seek-step":
                    return heldSeekStep(i.heldMs, i.durationMs);
                case "held-seek-repeat":
                    return allowRepeat(
                        i.repeatCount,
                        i.lastStepAtMs,
                        i.eventTimeMs,
                    );
                case "tv-player-back":
                    return playerBack(i.controlsVisible);
                case "tv-player-back-gate": {
                    const gate = new BackPressGate();
                    return i.events.map(
                        (e: { path: "Key" | "System"; nowMs: number }) =>
                            gate.admit(e.path, e.nowMs),
                    );
                }
                case "track-carry":
                    return carryTracks(i);
                case "track-carry-source":
                    return carrySources(i.recent, i.targetId).map(
                        (it) => it.Id,
                    );
                case "track-menu-empty":
                    return emptyTrackMessage(i.type, i.tracks);
                case "next-episode-will-auto-advance":
                    return automaticNext(i);
                case "next-episode-countdown-progress":
                    return countdownFraction(i.remainingMs, i.totalMs);
            }
            break;
    }
    throw new Error("Unknown player vector " + suite + " / " + operation);
}
