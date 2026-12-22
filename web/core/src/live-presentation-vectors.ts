/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { liveEmpty } from "./live-empty";
import * as live from "./live-presentation";

// The shared envelope uses operation-specific input shapes. Each adapter calls the browser implementation.
type Input = Record<string, any>;
const clockSettings = (i: Input) => ({
    zone: i.zone,
    locale: i.locale,
    hour24: i.twentyFour,
});
const toLiveWindow = (w: any): live.ObservedLiveWindowInput | null =>
    w
        ? {
              offsetMs: 100_000,
              durationMs: w.duration,
              defaultPositionMs: w.default,
              seekable: w.seekable,
          }
        : null;
export const livePresentationVectors: Record<string, (i: Input) => unknown> = {
    "schedule-effective-changes": (i) =>
        live.effectiveChanges(i.fields, i.edits),
    "schedule-confirm-guard": (i) =>
        live.canConfirm(i.existing, i.changed, i.busy, i.canSubmit),
    "schedule-review-label": (i) => live.reviewLabel(i.existing, i.changed),
    "schedule-review-summary": (i) =>
        live.reviewSummary(
            i.fields,
            i.series,
            i.existing,
            !!i.touch,
            Date.parse("2026-11-13T12:00:00Z"),
            { zone: "UTC", locale: "en-US", hour24: true },
        ),
    "empty-state": (i) => {
        const value = liveEmpty({
            tab: i.tab ?? "Channels",
            loading: i.loading ?? false,
            offline: i.offline ?? false,
            tuner: i.tuner,
            access: i.policyKnown === false ? undefined : (i.access ?? true),
            manage: i.policyKnown === false ? undefined : (i.manage ?? true),
            channels: i.channels ?? 0,
            filtered: i.filtered ?? i.channels ?? 0,
            programs: i.programs ?? 0,
            recordings: 0,
            schedules: 0,
            favorites: i.favorites ?? false,
            search: i.search ?? "",
        });
        return value
            ? [
                  value.title,
                  value.label,
                  ...(i.includeAction ? [value.action] : []),
                  ...(i.includeBody ? [value.body] : []),
              ]
            : null;
    },
    "guide-scroll": (i) => live.revealDistance(i.offset, i.size, i.container),
    "guide-viewport-focus": (i) =>
        live.viewportFocus(
            i.cells,
            i.current,
            i.viewportStart,
            i.viewportWidth,
        ),
    "compact-height": (i) => live.compactGuide(i.heightDp, i.tv),
    "guide-now-enabled": (i) => live.nowEnabled(i.tv, i.enabled, i.atNow),
    tick: (i) => live.tickX(i.tick),
    text: (i) => live.guideTextFits(i.width),
    "guide-channel-column": (i) =>
        live.guideColumn(i.tv, i.windowDp, i.fontScale),
    "lane-height": (i) => live.guideLane(i.tv, i.fontScale),
    "ruler-height": (i) => live.guideRuler(i.tv, i.fontScale, i.compact),
    "guide-ruler-label-fit": (i) =>
        live.rulerVisible(i.x, i.width, i.viewportStart, i.viewportWidth),
    "guide-text-window": (i) =>
        live.textWindow(i.cellX, i.cellWidth, i.viewportStart, i.viewportWidth),
    "initial-focus": (i) =>
        live.initialFocus(live.guideCells(i.programs, i.start, i.end), i.now)
            ?.id ?? null,
    "guide-now-focus": (i) =>
        live.nowFocus(i.channels, i.programs, i.selectedKey, i.start, i.now),
    "window-start": (i) =>
        new Date(live.startWindow(Date.parse(i.now), i.zone))
            .toISOString()
            .replace(".000Z", "Z"),
    clock: (i) =>
        live.guideClock(Date.parse(i.instant), i.zone, i.locale, i.twentyFour),
    range: (i) =>
        live.timeRange(i.start, i.end, Date.parse(i.now), clockSettings(i)),
    "guide-freshness-label": (i) =>
        live.freshnessLabel(
            i.fetchedAt == null ? null : Date.parse(i.fetchedAt),
            i.offline,
            clockSettings(i),
        ),
    "guide-reference-notice": (i) =>
        live.guideReference(i.fetchedAt, i.offline, i.now),
    "channel-idle-label": (i) => live.channelIdle(i.unavailable, i.hasPrograms),
    "guide-empty-message": (i) => live.channelIdle(i.unavailable, false),
    "schedule-order": () => live.scheduleGroups,
    "schedule-focus": (i) =>
        live.scheduleKey({ schedule: i.fields, series: i.series }),
    "schedule-status": (i) => live.scheduleStatus(i.fields, i.series),
    "schedule-group": (i) => live.scheduleGroup(i.fields, Date.parse(i.now)),
    "recording-days": (i) => live.scheduleDays(i.days),
    "recording-priority": (i) =>
        live.schedulePriority(i.value == null ? NaN : Number(i.value)),
    "recording-metadata": (i) =>
        live.recordingMetadata(i.item, Date.parse(i.now), clockSettings(i)),
    "recording-dot": (i) => live.isScheduled(i.timerId),
    "program-episode": (i) => live.programEpisode(i.season, i.episode),
    "program-metadata-lines": (i) =>
        live.programLines(i.channel, i.range, i.episode, i.title, i.tv),
    "program-recording-time-state": (i) =>
        live.programTimeState(i.endDate, i.now),
    "program-relative-time": (i) =>
        live.relativeAiring(i.range, i.start, i.end, Date.parse(i.now)),
    "channel-monogram": (i) =>
        live.liveChannelMonogramVisible(i.imageState === "success"),
    "touch-live-slider": (i) =>
        live.touchLiveSliderAvailable(toLiveWindow(i.window), i.expired),
    "live-seek-presentation": () => ({
        glyphDp: live.LIVE_SEEK_MARK_DP,
        disabledAlpha: live.LIVE_SEEK_DISABLED_ALPHA,
        scrimAlpha: live.LIVE_SEEK_SCRIM_ALPHA,
    }),
    "tv-review-surface": () => ({
        minimumRowHeightDp: live.LIVE_REVIEW_SUMMARY_MIN_HEIGHT_DP,
        disabledFocusBorderDp: live.LIVE_DISABLED_FOCUS_BORDER_DP,
    }),
    "review-header-navigation": (i) => ({
        fullHeadingVisible: live.liveEditorShouldRevealHeader(i.tv, true),
    }),
    "review-header-reveal": (i) =>
        live.liveEditorShouldRevealHeader(i.tv, i.firstActionRowFocused),
    "quality-overflow-affordance": (i) => {
        const [above, below] = live.qualityScrollCues(
            i.offsetDp,
            i.remainingDp,
        );
        return { above, below, dividerDp: live.QUALITY_SCROLL_DIVIDER_DP };
    },
    "quality-scroll-cues": (i) =>
        live.qualityScrollCues(i.offsetDp, i.remainingDp),
    "recording-label-body": () => live.RECORDING_DETAIL_LABEL_MIN_HEIGHT_DP,
    "review-summary-focus": (i) => live.liveReviewSummaryFocusable(i.tv),
    "recording-mutation-slot": () => live.RECORDING_DETAIL_MUTATION_SIZE_DP,
    "recording-action-order": (i) =>
        live.recordingDetailActionOrder(i.hasFromStart, i.hasDownload),
    "disclosure-rotation": (i) => live.liveDisclosureRotation(i.expanded),
    "touch-parent": (i) => live.touchTabFor(i.route),
    "library-cards": (i) => [
        "destination:live-tv",
        ...live.liveOrdinaryLibraries(i.items).map((item: any) => item.Id),
    ],
    "library-destination": (i) =>
        live.isLiveTvLibrary({
            Type: i.type,
            CollectionType: i.collectionType,
        })
            ? "live-tv"
            : "catalog",
    "visible-error": (i) => live.liveVisibleError(i.message),
    refresh: (i) =>
        live.liveRefreshPresentation(i.loading, i.writing, i.tv, i.pulled),
    "live-readout": (i) =>
        live.liveTimelineReadout(
            toLiveWindow(i.window),
            i.position,
            i.paused,
            i.expired,
            i.canTimeShift,
        ),
    "live-forward": (i) =>
        live.liveForwardSeekAllowed(
            i.live,
            toLiveWindow(i.window),
            i.position,
            i.expired,
        ),
    "live-reader-sequence": (i) =>
        i.steps.map((step: any) => {
            const w = toLiveWindow(step)!;
            const behind =
                w.durationMs > 0 &&
                w.defaultPositionMs >= 0 &&
                w.defaultPositionMs <= w.durationMs &&
                i.position >= 0 &&
                i.position <= w.durationMs
                    ? Math.max(0, w.defaultPositionMs - i.position)
                    : null;
            return live.liveTimelineLabel(
                i.paused,
                w.seekable && w.durationMs > 0,
                false,
                behind,
            );
        }),
    "guide-read-status": (i) => live.liveGuideUnavailable(i.readFailed),
    "scroll-owner": (i) => live.liveScrollOwner(i.tab, i.linear),
    "recording-shelf-pivot": (i) =>
        live.liveRecordingScrollDistance(
            i.offset,
            i.size,
            i.containerSize,
            i.margin,
            i.above,
            i.heading,
            i.topInset,
            i.bottomInset,
        ),
    "recording-shelf-tail": (i) =>
        live.liveRecordingTrailingSpace(
            i.viewportHeight,
            i.shelfHeight,
            i.topInset,
            i.contentPadding,
        ),
    "recording-caption-height": (i) =>
        live.liveRecordingCaptionHeight(
            i.fontScale,
            i.titleLineHeight,
            i.metadataLineHeight,
        ),
    "focus-shift": (i) =>
        live.liveGuideFocusShift(
            i.x,
            i.width,
            i.viewportLeft,
            i.viewportWidth,
        ),
    "live-pause-focus": (i) =>
        live.livePauseRequestsControlFocus(i.live, i.surfaceFocused),
    "live-buffer-fill": (i) =>
        live.liveTrackPositionFraction(
            toLiveWindow(i.window),
            i.position,
            i.expired,
        ),
    "live-buffer-thumb": (i) =>
        live.liveBufferSliderPosition(
            toLiveWindow(i.window)!,
            i.position,
            i.expired,
        ),
    "live-buffer-scrub-end": (i) =>
        live.liveBufferScrubEnd(toLiveWindow(i.window)!),
    "live-buffer-endpoints": (i) =>
        live.liveBufferEndpointLabels(
            toLiveWindow(i.window),
            i.position,
            i.expired,
        ),
    "live-buffer-status": (i) =>
        live.liveTimelineVisualStatus(
            { status: i.status, clock: i.clock },
            i.behind,
        ),
    "program-recording-label": (i) => live.liveProgramRecordingLabel(i.status),
    "program-record-entry-focus": (i) =>
        live.liveProgramRecordInitialFocus(i.tv, i.primary),
    "program-content-inset": (i) => live.liveProgramContentInset(i.tv),
};
