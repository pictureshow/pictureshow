/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { begun, TitleMenu, type MenuExtra } from "./title-menu";
import { PlayChoiceLine, usePlayChoice } from "./play-choice";
import { ThemeMusic } from "./theme-music";
import { Devices } from "./devices";
import { MusicPage } from "./music";
import { SubtitleSearch } from "./find-subtitles";
import { LiveTelevision } from "./live-tv";
import React, {
    useCallback,
    useEffect,
    useLayoutEffect,
    useMemo,
    useRef,
    useState,
} from "react";
import {
    Jellyfin,
    ClientError,
    decimal,
    encode,
    progress,
    resumeStartMs,
    sentences,
    tr,
    trn,
    type Item,
} from "@pictureshow/core";
import { detailReadyCue } from "@pictureshow/core/rc26";
import { missing } from "../core/src/discovery";
import {
    actionSlots,
    episodeTitle,
    numberedEpisodeTitle,
    episodeMarker,
    missingLabel,
    playItem,
    playLabel,
    playbackFinishedLine,
    primaryLabel,
    timeLeft,
    seriesYears,
    seriesNetwork,
    personFacts,
    credit,
    seasonTitle,
} from "../core/src/detail-family";
import {
    mediaFacts,
    pictureFacts,
    creditsChoices,
    tagline,
} from "./detail-facts";
import {
    ActionFace,
    Lengths,
    Overview,
    clockTime,
    factLine,
    imageOf,
    pictureWidth,
    titleArt,
    useClock,
} from "./title-parts";
import { Backdrop } from "./backdrop";
import { TitleName } from "./title-logo";
import { Icon } from "./icons";
import { WholeShow } from "./whole-show";
import { readPreferences } from "./settings";
import { PlaylistArt } from "./playlist-art";
import { presentReturn, ReturnHint, type ReturnStop } from "./return-stop";
import { forgetStop, onStopSaved, resumeRoute } from "./last-stop";
import { Chapters, DiscoveryRows } from "./catalog-discovery";
import { LibrarySections } from "./catalog-sections";
import { heroFacts, runtimeLabel } from "../core/src/catalog-presentation";
import {
    collectionRows,
    kindTypes,
    listCountLabel,
    listLengthLabel,
    seasonPageEpisode,
    showPageEpisode,
    seriesNextUp,
} from "../core/src/title-lists";
import { ListButtons, ListOrder, ListRows, useTitleList } from "./title-list";
import {
    projectCompletion,
    completionReadVersion,
    recordPlayedChoice,
    settleCompletionRead,
} from "./completion-intents";

import {
    beginDetailRead,
    publishDetailRead,
    detailReadConfirmedCompletion,
    invalidateCatalogAccount,
} from "./detail-reads";
import {
    useCompletionPresentation,
    CARD_FIELDS,
    containers,
    playable,
    accountKey,
    reportFailureText,
    errorText,
    userPath,
    catalog,
    notifyExpired,
    isLiveTvView,
    isEmptyContainer,
    watched,
    imagePath,
    PrivateImage,
    useScrollMemory,
    RetryNotice,
    type CatalogItem,
    type ItemPage,
    type Props,
} from "./catalog-base";
import { Cards } from "./cards";
import { BrowseGrid, startQueue } from "./browse-grid";
type DetailData = {
    item: CatalogItem;
    seasons: CatalogItem[];
    episodes: CatalogItem[];
    next?: CatalogItem;
    completionRead?: number;
};
const detailCache = new Map<string, DetailData>();
const seasonSelections = new Map<string, string>();
/** The season somebody opened on a show's own page. */
const seasonsOpened = new Map<string, string>();
const mutations = new Map<string, number>();
function freshBudget<T>(
    operation: Promise<T>,
    signal: AbortSignal,
): Promise<T> {
    return new Promise((resolve, reject) => {
        const timer = window.setTimeout(
            () =>
                reject(
                    new Error(
                        tr(
                            "The server took too long. Retry to load fresh item information.",
                        ),
                    ),
                ),
            30000,
        );
        const cancel = () => {
            window.clearTimeout(timer);
            // Not shown: internal abort reason.
            reject(new DOMException("Aborted", "AbortError"));
        };
        signal.addEventListener("abort", cancel, { once: true });
        operation.then(resolve, reject).finally(() => {
            clearTimeout(timer);
            signal.removeEventListener("abort", cancel);
        });
    });
}
async function detailData(client: Jellyfin, id: string): Promise<DetailData> {
    const completionRead = completionReadVersion();
    const item = (await client.detail(id)) as CatalogItem;
    let seasons: CatalogItem[] = [],
        episodes: CatalogItem[] = [],
        next: CatalogItem | undefined;
    if (item.Type === "Series") {
        const [seasonPage, episodePage, nextPage] = await Promise.all([
            catalog<ItemPage>(
                client,
                `Shows/${encode(id)}/Seasons?fields=${encode(CARD_FIELDS)}`,
            ),
            catalog<ItemPage>(
                client,
                `Shows/${encode(id)}/Episodes?fields=${encode(CARD_FIELDS + ",Trickplay")}`,
            ),
            catalog<ItemPage>(
                client,
                `Shows/NextUp?seriesId=${encode(id)}&limit=24&fields=${encode(CARD_FIELDS)}`,
            ),
        ]);
        seasons = seasonPage.Items;
        episodes = episodePage.Items;
        next = nextPage.Items.find(playable);
    } else if (item.Type === "Season" && item.SeriesId) {
        const series = encode(item.SeriesId),
            // Without its tabs, or without knowing where the show goes on, a season still plays.
            optional = (path: string) =>
                catalog<ItemPage>(client, path).then(
                    (page) => page.Items,
                    () => [],
                );
        const [episodePage, siblings, following] = await Promise.all([
            catalog<ItemPage>(
                client,
                `Shows/${series}/Episodes?seasonId=${encode(id)}&fields=${encode(CARD_FIELDS + ",Trickplay")}`,
            ),
            optional(`Shows/${series}/Seasons?fields=${encode(CARD_FIELDS)}`),
            optional(
                `Shows/NextUp?seriesId=${series}&limit=24&fields=${encode(CARD_FIELDS)}`,
            ),
        ]);
        episodes = episodePage.Items;
        seasons = siblings;
        next = following.find(playable);
    }
    return { item, seasons, episodes, next, completionRead };
}
/** The episodes of the season open on a show's page; all of them while none is. */
function openEpisodes(data: DetailData, season: string | undefined) {
    if (!season || data.item.Type !== "Series") return data.episodes;
    const number = data.seasons.find((s) => s.Id === season)?.IndexNumber;
    return data.episodes.filter(
        (e) =>
            e.SeasonId === season ||
            number == null ||
            e.ParentIndexNumber === number,
    );
}
/** What Play starts; on a show's page it follows the season that is open (CAT-06b). */
function detailPlay(
    data: DetailData,
    season?: string,
): CatalogItem | undefined {
    const next = data.next ? [data.next] : [];
    return (
        (data.item.Type === "Series"
            ? showPageEpisode(
                  data.item,
                  data.seasons.find((s) => s.Id === season),
                  openEpisodes(data, season),
                  null,
                  next,
              )
            : playItem(data.item, next, data.episodes)) ?? undefined
    );
}
type PendingAction =
    | { kind: "play" }
    | { kind: "restart" }
    /** `on` is the title it changes: a season's page changes its episode (CAT-06b). */
    | {
          kind: "watched" | "favorite";
          desired: boolean;
          on?: string;
          sure?: true;
      };
function sameAction(a: PendingAction, b: PendingAction) {
    return (
        a.kind === b.kind &&
        (!("desired" in a) ||
            ("desired" in b && a.desired === b.desired && a.on === b.on))
    );
}
/** What a page's buttons are about: a season's episode, else the title itself. */
const pageSubject = (data: DetailData, shown: string | undefined) =>
    seasonPageEpisode(
        data.item,
        data.episodes,
        shown,
        data.next ? [data.next] : [],
    ) ?? data.item;
/** A season opened afresh stands where the viewer is, not on the card rested on last time. */
export function forgetSeasonPlace(id: string) {
    for (const kept of [seasonSelections, seasonsOpened])
        for (const key of kept.keys())
            if (key.endsWith(":" + id)) kept.delete(key);
}
/** The player went on to another episode: Back finds a season's page on it, and a show's page on its season. */
export function reachedInSeason(client: Jellyfin, page: string, item: Item) {
    const { SeasonId, SeriesId } = item as CatalogItem,
        key = `${accountKey(client)}:${page}`;
    if (SeasonId === page) seasonSelections.set(key, item.Id);
    else if (SeriesId === page && SeasonId) seasonsOpened.set(key, SeasonId);
}
/** The page already names the show: "S1 E3 · 11m". */
const episodeCaptions = (episodes: CatalogItem[]) =>
    Object.fromEntries(
        episodes.map((episode) => [
            episode.Id,
            [episodeMarker(episode), runtimeLabel(episode.RunTimeTicks)]
                .filter(Boolean)
                .join(" · "),
        ]),
    );
const countLabel = (seasons: number) =>
    trn(seasons, "{n} season", "{n} seasons");
/** One row of seasons; on a phone, one word that opens the list of them. */
function Seasons({
    seasons,
    chosen,
    page,
    ready,
    choose,
}: {
    seasons: CatalogItem[];
    chosen?: string;
    /** Each season is a page of its own, so the chosen one is the page on screen. */
    page: boolean;
    ready: boolean;
    choose: (id: string) => void;
}) {
    if (page && seasons.length < 2) return null;
    return (
        <nav aria-label={tr("Seasons")} className="season-pick">
            <div
                // Not shown: CSS class names.
                className="catalog-tabs season-tabs"
            >
                {seasons.map((s) => (
                    <button
                        key={s.Id}
                        data-focus={(page ? "season-tab:" : "season:") + s.Id}
                        {...(page
                            ? {
                                  "aria-current":
                                      s.Id === chosen
                                          ? ("page" as const)
                                          : undefined,
                              }
                            : {
                                  "aria-pressed": ready
                                      ? s.Id === chosen
                                      : undefined,
                                  "aria-disabled": !ready,
                                  "aria-label": tr(
                                      "Show episodes from {season}",
                                      { season: seasonTitle(s) },
                                  ),
                              })}
                        onKeyDown={(e) => {
                            if (e.repeat && ["Enter", " "].includes(e.key)) {
                                e.preventDefault();
                                e.stopPropagation();
                            }
                        }}
                        onClick={() => choose(s.Id)}
                    >
                        {seasonTitle(s)}
                    </button>
                ))}
            </div>
            <select
                aria-label={tr("Season")}
                value={chosen}
                disabled={seasons.length < 2}
                onChange={(e) => choose(e.target.value)}
            >
                {seasons.map((s) => (
                    <option key={s.Id} value={s.Id}>
                        {seasonTitle(s)}
                    </option>
                ))}
            </select>
        </nav>
    );
}
const focusMore = () =>
    document
        .querySelector<HTMLElement>('.title-page [data-focus="more"]')
        ?.focus();
/** Shows "Saving…" on a narrow button while readers and text checks still hear the full label. */
function savingFace(full: string, short: string) {
    const cut = short.endsWith("…") ? short.slice(0, -1) : "";
    if (cut && full.startsWith(cut) && full.endsWith("…"))
        return (
            <>
                {cut}
                <span className="sr-only">{full.slice(cut.length, -1)}</span>…
            </>
        );
    return full;
}
/** The rest, for whoever scrolls this far. */
function About({
    tagline,
    overview,
    rows,
    credits,
}: {
    tagline?: string | null;
    overview?: string | null;
    rows: [string, string, string | null | undefined][];
    credits?: string | null;
}) {
    const said = rows.filter(([, , words]) => words);
    if (!tagline && !overview && !said.length && !credits) return null;
    return (
        <section className="title-about">
            <h2>
                {
                    // For translators: heading over a film's or show's tagline, makers and genres.
                    tr("About")
                }
            </h2>
            {tagline && <p className="title-tagline">{tagline}</p>}
            {overview && <p className="catalog-overview">{overview}</p>}
            {credits && <p className="title-credits">{credits}</p>}
            {!!said.length && (
                <dl>
                    {said.map(([key, name, words]) => (
                        <React.Fragment key={key}>
                            <dt>{name}</dt>
                            <dd>{words}</dd>
                        </React.Fragment>
                    ))}
                </dl>
            )}
        </section>
    );
}
/** What the server tells this viewer's other devices when a title's marks change. */
type UserDataChange = {
    UserId?: string;
    UserDataList?: ({ ItemId: string } & NonNullable<
        CatalogItem["UserData"]
    >)[];
};
/** The live line may write an id with dashes. */
const sameId = (a: string, b?: string) =>
    a.replaceAll("-", "").toLowerCase() ===
    b?.replaceAll("-", "").toLowerCase();
export function Detail({
    client,
    id,
    navigate,
    onError,
    reportBarrier,
    returnStop,
    retryReport,
    onBack,
    finished,
    only,
}: Props & {
    id: string;
    only?: string;
    reportBarrier?: Promise<void>;
    /** Where the player that returned here stopped; shown until its report and a read after it are in. */
    returnStop?: ReturnStop;
    retryReport?: () => Promise<void>;
    onBack?: () => void;
    /** Name of the title that just played to its end and returned here. */
    finished?: string;
}) {
    useCompletionPresentation(client);
    const clock = useClock();
    const cacheKey = `${accountKey(client)}:${id}`,
        initial = detailCache.get(cacheKey);
    const [data, setData] = useState<DetailData | undefined>(initial),
        [header, setHeader] = useState<CatalogItem | undefined>(initial?.item),
        [loading, setLoading] = useState(true),
        [readError, setReadError] = useState(""),
        [writeError, setWriteError] = useState(""),
        [wholeShow, setWholeShow] = useState<{
            show: CatalogItem;
            watched: boolean;
        }>(),
        [reportError, setReportError] = useState(""),
        [savingReport, setSavingReport] = useState(!!reportBarrier),
        [attempt, setAttempt] = useState(0),
        [writing, setWriting] = useState(false),
        [pendingMessage, setPendingMessage] = useState(""),
        [season, setSeason] = useState(seasonsOpened.get(cacheKey)),
        seasonRef = useRef(season),
        [asking, setAsking] = useState<"subtitles" | "devices">(),
        [pageWidth] = useState(pictureWidth),
        [episodeId, setEpisodeId] = useState(seasonSelections.get(cacheKey)),
        episodeRef = useRef<string | undefined>(seasonSelections.get(cacheKey)),
        [feedback, setFeedback] = useState(""),
        [focusedAction, setFocusedAction] = useState<string>(),
        [graceElapsed, setGraceElapsed] = useState(false),
        // Created once per visit, only while the stop report is still on its way.
        [hint, setHint] = useState(() =>
            returnStop && reportBarrier && !returnStop.settled
                ? new ReturnHint(returnStop.id, returnStop.stop)
                : undefined,
        );
    seasonRef.current = season;
    const hintRef = useRef(hint);
    hintRef.current = hint;
    const dataRef = useRef(data),
        readyRef = useRef(false),
        queue = useRef<{ action: PendingAction; expires: number }[]>([]),
        alive = useRef(true),
        readGen = useRef(0),
        writePending = useRef<PendingAction | undefined>(undefined),
        processing = useRef(false),
        openingPlayback = useRef(false),
        retryRef = useRef<HTMLButtonElement>(null),
        reportRetryRef = useRef<HTMLButtonElement>(null),
        primaryRef = useRef<HTMLButtonElement>(null),
        favoriteRef = useRef<HTMLButtonElement>(null),
        statusRef = useRef<HTMLDivElement>(null),
        lastWrite = useRef<PendingAction | undefined>(undefined),
        externalPlay = useRef<() => void>(() => {}),
        heldFocus = useRef<string | undefined>(undefined),
        heldElement = useRef<HTMLElement | null>(null),
        requestedCue = useRef<string | undefined>(undefined),
        presentedCompletion = useRef(false),
        latestRead = useRef(0),
        requestExpired = useRef(false),
        cueTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined),
        cuePending = useRef<
            | {
                  text: string;
                  expires: number;
                  kind: "ready" | "request" | "failure";
              }
            | undefined
        >(undefined);
    dataRef.current = data;
    const reportReady = useRef(!reportBarrier),
        retryReportRef = useRef(retryReport),
        reportRetryRunning = useRef(false),
        barrierIdentity = useRef(reportBarrier),
        clearReportErrorOnRead = useRef(false);
    retryReportRef.current = retryReport;
    barrierIdentity.current = reportBarrier;
    const notify = useCallback(
        (error: unknown) => notifyExpired(client, error, onError),
        [client.account!.accessToken],
    );
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            queue.current = [];
            heldFocus.current = undefined;
            heldElement.current = null;
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
            readGen.current++;
        };
    }, [cacheKey]);
    function flushCue() {
        clearTimeout(cueTimer.current);
        const pending = cuePending.current;
        if (!pending || !alive.current) return;
        if (
            Date.now() >= pending.expires ||
            document.visibilityState !== "visible"
        ) {
            cuePending.current = undefined;
            return;
        }
        setFeedback(pending.text);
        cuePending.current = undefined;
    }
    function cue(text: string, kind: "ready" | "request" | "failure") {
        clearTimeout(cueTimer.current);
        setFeedback("");
        cuePending.current = { text, kind, expires: Date.now() + 30000 };
        cueTimer.current = setTimeout(flushCue, 180);
    }
    function cancelReady() {
        heldFocus.current = undefined;
        heldElement.current = null;
        if (cuePending.current?.kind === "ready") {
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
        }
        setFeedback("");
    }
    useEffect(() => {
        const clearReaderVisit = () => {
            if (document.visibilityState === "visible") return;
            heldFocus.current = undefined;
            heldElement.current = null;
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
            setFeedback("");
        };
        document.addEventListener("visibilitychange", clearReaderVisit);
        return () =>
            document.removeEventListener("visibilitychange", clearReaderVisit);
    }, [cacheKey]);
    function publishReportOutcome(error?: unknown) {
        // Pre-ack detail data cannot authorize a resume/next target. Invalidate
        // synchronously before scheduling the authoritative post-report read.
        readyRef.current = false;
        readGen.current++;
        reportReady.current = error === undefined || !retryReportRef.current;
        setSavingReport(false);
        if (
            error === undefined &&
            detailReadConfirmedCompletion(client, id, latestRead.current)
        ) {
            // That read already is the server's answer after the report.
            hintRef.current?.end();
            setHint(undefined);
            setReportError("");
            setLoading(false);
            return;
        }
        setLoading(true);
        clearReportErrorOnRead.current = error === undefined;
        if (error !== undefined) {
            cancelReady();
            cue(reportFailureText(), "failure");
            setReportError(reportFailureText());
        }
        setAttempt((value) => value + 1);
    }
    async function retrySavingProgress() {
        const retry = retryReportRef.current;
        if (
            !retry ||
            reportRetryRunning.current ||
            clearReportErrorOnRead.current
        )
            return;
        const owner = barrierIdentity.current;
        reportRetryRunning.current = true;
        readyRef.current = false;
        reportReady.current = false;
        setSavingReport(true);
        try {
            await retry();
            hintRef.current?.reportLanded();
            if (alive.current && barrierIdentity.current === owner)
                publishReportOutcome();
        } catch (error) {
            if (alive.current && barrierIdentity.current === owner)
                publishReportOutcome(error);
        } finally {
            reportRetryRunning.current = false;
        }
    }
    useEffect(() => {
        reportReady.current = !reportBarrier;
        clearReportErrorOnRead.current = false;
        if (reportBarrier) readyRef.current = false;
        setSavingReport(!!reportBarrier);
        setReportError("");
        let live = true;
        reportBarrier
            ?.then(() => {
                hintRef.current?.reportLanded();
                if (live) publishReportOutcome();
            })
            .catch((error) => {
                // A failed report never landed: the hint keeps the stop over
                // what the server still says until a retry lands it.
                // A report failure is separate from a watched/favorite write. Read
                // current server data now, but guard commands until explicit report
                // retry succeeds when the player supplied a snapshot retry callback.
                if (live) publishReportOutcome(error);
            });
        return () => {
            live = false;
        };
    }, [reportBarrier]);
    useEffect(() => {
        const gen = ++readGen.current,
            ticket = beginDetailRead(),
            controller = new AbortController(),
            revision = mutations.get(cacheKey) ?? 0,
            afterReport = hintRef.current?.readStarted() ?? true,
            unasked = quiet.current;
        quiet.current = false;
        let live = true;
        readyRef.current = false;
        setLoading(true);
        setGraceElapsed(false);
        cancelReady();
        const grace = setTimeout(() => {
            if (live) setGraceElapsed(true);
        }, 1500);
        freshBudget(detailData(client, id), controller.signal)
            .then((value) => {
                if (!live || gen !== readGen.current) return;
                if ((mutations.get(cacheKey) ?? 0) !== revision) {
                    setAttempt((v) => v + 1);
                    return;
                }
                for (const raw of [
                    value.item,
                    ...value.seasons,
                    ...value.episodes,
                    ...(value.next ? [value.next] : []),
                ])
                    settleCompletionRead(client, raw, value.completionRead);
                detailCache.set(cacheKey, value);
                dataRef.current = value;
                setData(value);
                const shownHint = hintRef.current;
                if (shownHint) {
                    shownHint.readLanded(afterReport);
                    if (!shownHint.active) setHint(undefined);
                }
                setHeader((old) => old ?? value.item);
                setSeason((old) =>
                    value.item.Type === "Season"
                        ? value.item.Id
                        : old && value.seasons.some((s) => s.Id === old)
                          ? old
                          : // Where the viewer is in the show.
                            (
                                value.seasons.find(
                                    (s) =>
                                        s.IndexNumber != null &&
                                        s.IndexNumber ===
                                            detailPlay(value)
                                                ?.ParentIndexNumber,
                                ) ?? value.seasons[0]
                            )?.Id,
                );
                const hadRetryFocus =
                    document.activeElement === retryRef.current ||
                    document.activeElement === reportRetryRef.current;
                if (clearReportErrorOnRead.current) {
                    setReportError("");
                    clearReportErrorOnRead.current = false;
                }
                setReadError("");
                setLoading(false);
                latestRead.current = ticket;
                publishDetailRead(client, value.item, ticket);
                if (hadRetryFocus)
                    requestAnimationFrame(() => {
                        const active = document.activeElement;
                        if (
                            alive.current &&
                            (active === document.body ||
                                active === retryRef.current ||
                                active === reportRetryRef.current)
                        )
                            (detailPlay(value)
                                ? primaryRef.current
                                : favoriteRef.current
                            )?.focus();
                    });
            })
            .catch((error) => {
                if (
                    !live ||
                    gen !== readGen.current ||
                    error?.name === "AbortError"
                )
                    return;
                setLoading(false);
                if (
                    unasked &&
                    dataRef.current &&
                    error instanceof ClientError &&
                    error.kind === "NETWORK"
                ) {
                    readWhenBack();
                    return;
                }
                cancelReady();
                requestExpired.current ||= queue.current.length > 0;
                queue.current = [];
                requestedCue.current = undefined;
                setPendingMessage("");
                const reason = errorText(error);
                setReadError(reason);
                if (
                    error instanceof ClientError &&
                    ["FORBIDDEN", "NOT_FOUND", "EXPIRED"].includes(error.kind)
                ) {
                    detailCache.delete(cacheKey);
                    seasonSelections.delete(cacheKey);
                    dataRef.current = undefined;
                    setData(undefined);
                    setHeader(undefined);
                }
                const failedCue = tr(
                    "Loading failed. {reason} Retry is available.",
                    { reason },
                );
                cue(
                    requestExpired.current
                        ? sentences([
                              failedCue,
                              tr(
                                  "The previous request expired and will not run.",
                              ),
                          ])
                        : failedCue,
                    "failure",
                );
                notify(error);
            });
        return () => {
            live = false;
            clearTimeout(grace);
            controller.abort();
        };
    }, [cacheKey, client.account!.accessToken, attempt]);
    const ready =
        !!data &&
        !loading &&
        !readError &&
        !savingReport &&
        reportReady.current;
    readyRef.current = ready;
    // An authoritative read failure refuses detail commands (CAT-11) unless the
    // returning report barrier will still schedule a fresh read (CAT-09/13).
    const refusing = !!readError && !savingReport;
    // Accessibility state follows behavior: a pending slot accepts and queues
    // the press, so it is not aria-disabled; only a refusing slot is.
    function slotState(unavailable: boolean) {
        const state =
            unavailable || refusing
                ? "unavailable"
                : ready
                  ? "ready"
                  : "pending";
        return {
            "data-state": state,
            "aria-disabled": state === "unavailable",
            "aria-description":
                state === "pending"
                    ? tr("Runs when this item is ready")
                    : undefined,
        } as const;
    }
    const selected = focusedAction;
    useLayoutEffect(() => {
        let active = document.activeElement as HTMLElement | null;
        if (
            ready &&
            heldFocus.current &&
            heldElement.current &&
            !heldElement.current.isConnected &&
            active === document.body
        ) {
            const replacement = document.querySelector<HTMLElement>(
                `.catalog-page [data-focus="${heldFocus.current}"]`,
            );
            replacement?.focus();
            active = document.activeElement as HTMLElement | null;
        }
        const action = active?.dataset.focus;
        const sameHeld = action && action === heldFocus.current;
        const usable =
            ready &&
            active?.dataset.state === "ready" &&
            !active?.hasAttribute("disabled");
        if (
            !ready &&
            graceElapsed &&
            !readError &&
            queue.current.length === 0 &&
            action &&
            ["play", "watched", "favorite", "restart"].includes(action)
        ) {
            heldFocus.current = action;
            heldElement.current = active;
        } else if (
            ready &&
            sameHeld &&
            usable &&
            document.visibilityState === "visible"
        ) {
            heldFocus.current = undefined;
            cue(
                detailReadyCue(
                    active?.getAttribute("aria-label") ??
                        active?.textContent ??
                        "",
                ),
                "ready",
            );
        } else if (action !== heldFocus.current) heldFocus.current = undefined;
    }, [ready, selected, graceElapsed, readError]);
    function detailFocus(event: React.FocusEvent) {
        const action = (event.target as HTMLElement).dataset.focus;
        if (action !== focusedAction) {
            // Ordinary focus owns the next speech. A failure/acceptance waits
            // behind it; a Ready for the previous action is discarded.
            if (cuePending.current?.kind === "ready") cancelReady();
            else {
                setFeedback("");
                if (cuePending.current) {
                    clearTimeout(cueTimer.current);
                    cueTimer.current = setTimeout(flushCue, 180);
                }
            }
            requestedCue.current = undefined;
            setFocusedAction(action);
        }
    }
    function retryDetail() {
        if (loading) return;
        requestedCue.current = undefined;
        requestExpired.current = false;
        cuePending.current = undefined;
        clearTimeout(cueTimer.current);
        setFeedback("");
        setAttempt((value) => value + 1);
    }
    /** A read nobody asked for: when the line is gone, the page stays as it is and reads again once it's back. */
    const quiet = useRef(false),
        whenBack = useRef<() => void>(undefined);
    useEffect(() => () => whenBack.current?.(), [cacheKey]);
    function readWhenBack() {
        whenBack.current?.();
        const again = () => {
                whenBack.current?.();
                if (!writePending.current) reread();
            },
            timer = setTimeout(again, 10_000);
        window.addEventListener("online", again);
        whenBack.current = () => {
            clearTimeout(timer);
            window.removeEventListener("online", again);
            whenBack.current = undefined;
        };
    }
    /** Something outside this page's own buttons changed a title on it. */
    function reread() {
        quiet.current = true;
        mutations.set(cacheKey, (mutations.get(cacheKey) ?? 0) + 1);
        readyRef.current = false;
        setLoading(true);
        setAttempt((value) => value + 1);
    }
    // Reached another way than back from the player: what it reported may land after this page was read.
    useEffect(
        () =>
            reportBarrier ? undefined : onStopSaved(client, () => reread(), id),
        [client, id, reportBarrier],
    );
    // Watched, begun or liked on another device.
    const changedElsewhere = useRef((_: UserDataChange) => {});
    changedElsewhere.current = (change) => {
        const shown = dataRef.current;
        // A change or a stop of this page's own is read again when the server has it.
        if (!shown || writePending.current || savingReport) return;
        if (change.UserId && !sameId(change.UserId, client.account!.user.Id))
            return;
        const items = [
            shown.item,
            ...shown.seasons,
            ...shown.episodes,
            ...(shown.next ? [shown.next] : []),
        ];
        const news = (change.UserDataList ?? []).some((now) =>
            items.some((item) => {
                const known = item.UserData;
                return (
                    sameId(item.Id, now.ItemId) &&
                    (!!known?.Played !== !!now.Played ||
                        !!known?.IsFavorite !== !!now.IsFavorite ||
                        (known?.PlaybackPositionTicks ?? 0) !==
                            (now.PlaybackPositionTicks ?? 0) ||
                        (now.UnplayedItemCount != null &&
                            known?.UnplayedItemCount !== now.UnplayedItemCount))
                );
            }),
        );
        if (news) reread();
    };
    useEffect(() => {
        let left: number | undefined;
        const told = (event: Event) => {
            const change = (event as CustomEvent<UserDataChange | undefined>)
                .detail;
            if (change) changedElsewhere.current(change);
        };
        // The browser lets go of the connection of a page nobody looks at.
        const back = () => {
            if (document.hidden) left = Date.now();
            else if (
                left &&
                Date.now() - left > 60_000 &&
                !writePending.current
            )
                reread();
        };
        window.addEventListener("pictureshow-data-changed", told);
        document.addEventListener("visibilitychange", back);
        return () => {
            window.removeEventListener("pictureshow-data-changed", told);
            document.removeEventListener("visibilitychange", back);
        };
    }, [cacheKey]);
    // A refused stop may land by itself while its page says it hasn't.
    const sentAgain = useRef(retrySavingProgress);
    sentAgain.current = retrySavingProgress;
    useEffect(
        () =>
            reportBarrier && reportError
                ? onStopSaved(client, () => void sentAgain.current(), id)
                : undefined,
        [client, id, reportBarrier, reportError],
    );
    const process = useCallback(async () => {
        if (processing.current || !readyRef.current || !alive.current) return;
        processing.current = true;
        try {
            while (queue.current.length && readyRef.current && alive.current) {
                const pending = queue.current.shift()!;
                if (pending.expires < Date.now()) {
                    requestExpired.current = true;
                    setPendingMessage(
                        tr(
                            "The previous request expired and will not run. Choose it again.",
                        ),
                    );
                    continue;
                }
                const current = dataRef.current;
                if (!current) break;
                const action = pending.action;
                requestedCue.current = undefined;
                setFeedback("");
                setPendingMessage("");
                if (action.kind === "play" || action.kind === "restart") {
                    const target =
                        current.item.Type === "Season"
                            ? pageSubject(current, episodeRef.current)
                            : detailPlay(current, seasonRef.current);
                    if (!target || target.Type === "Season") {
                        setPendingMessage(
                            ["Series", "Season"].includes(current.item.Type)
                                ? tr("No episodes are available.")
                                : current.item.Type === "Person"
                                  ? tr(
                                        "Choose a movie or show from this person's filmography to play.",
                                    )
                                  : tr(
                                        "Choose a title from this collection to play.",
                                    ),
                        );
                        requestAnimationFrame(() => {
                            if (alive.current)
                                (
                                    favoriteRef.current ??
                                    document.querySelector<HTMLElement>(
                                        ".catalog-detail-page .catalog-card",
                                    )
                                )?.focus();
                        });
                        continue;
                    }
                    openingPlayback.current = true;
                    readyRef.current = false;
                    queue.current = [];
                    // The chosen version goes on from a place of its own.
                    const own =
                        target.Id === current.item.Id
                            ? chosenTicks.current
                            : undefined;
                    navigate({
                        ...resumeRoute(client, target),
                        ...(action.kind === "restart"
                            ? { start: 0, resume: false }
                            : own !== undefined && {
                                  start: resumeStartMs(own) / 1000,
                                  resume: own > 0,
                              }),
                    });
                    return;
                }
                const subject = !action.on
                    ? pageSubject(current, episodeRef.current)
                    : ([...current.episodes, ...current.seasons].find(
                          (e) => e.Id === action.on,
                      ) ?? current.item);
                if (
                    current.item.Type === "Person" ||
                    (action.kind === "watched" &&
                        (isEmptyContainer(current.item) ||
                            (["Series", "Season"].includes(current.item.Type) &&
                                !current.episodes.length)))
                ) {
                    setPendingMessage(
                        current.item.Type === "Person"
                            ? tr(
                                  "That action is unavailable for a person. Choose a movie or show from the filmography.",
                              )
                            : tr(
                                  "An empty collection cannot be marked watched.",
                              ),
                    );
                    requestAnimationFrame(() => {
                        if (alive.current)
                            (
                                favoriteRef.current ??
                                document.querySelector<HTMLElement>(
                                    ".catalog-detail-page .catalog-card",
                                )
                            )?.focus();
                    });
                    continue;
                }
                const accepted =
                    action.kind === "watched"
                        ? watched(subject)
                        : !!subject.UserData?.IsFavorite;
                if (accepted === action.desired) continue;
                if (
                    action.kind === "watched" &&
                    subject.Type === "Series" &&
                    !action.sure
                ) {
                    setWholeShow({ show: subject, watched: action.desired });
                    continue;
                }
                lastWrite.current = action;
                writePending.current = action;
                setWriting(true);
                setWriteError("");
                try {
                    const response = await client.request<
                        CatalogItem["UserData"]
                    >(
                        userPath(
                            client,
                            `${action.kind === "watched" ? "UserPlayedItems" : "UserFavoriteItems"}/${encode(subject.Id)}` +
                                // OFF-08: when it was marked, so another device can tell which is newer.
                                (action.kind === "watched" && action.desired
                                    ? `?datePlayed=${encode(new Date().toISOString())}`
                                    : ""),
                        ),
                        undefined,
                        action.desired ? "POST" : "DELETE",
                    );
                    invalidateCatalogAccount(client);
                    if (action.kind === "watched")
                        forgetStop(client, subject.Id);
                    if (!alive.current) return;
                    mutations.set(cacheKey, (mutations.get(cacheKey) ?? 0) + 1);
                    // The viewer's own choice replaces a stop shown from the player.
                    if (hintRef.current?.id === subject.Id) {
                        hintRef.current.end();
                        setHint(undefined);
                    }
                    const take = (item: CatalogItem) =>
                        item.Id === subject.Id
                            ? {
                                  ...item,
                                  UserData: { ...item.UserData, ...response },
                              }
                            : item;
                    const next = {
                        ...current,
                        item: take(current.item),
                        episodes: current.episodes.map(take),
                        seasons: current.seasons.map(take),
                    };
                    // Accept the returned authoritative state, never invent parent counts.
                    detailCache.set(cacheKey, next);
                    dataRef.current = next;
                    setData(next);
                    writePending.current = undefined;
                    lastWrite.current = undefined;
                    // Fresh dependent reads can alter resume/Next up; commands wait for them.
                    readyRef.current = false;
                    setAttempt((value) => value + 1);
                } catch (error) {
                    if (!alive.current) return;
                    // Like Android's consumer, a failed write does not cancel the presses
                    // queued behind it (CAT-09: distinct requests serialize): queued
                    // Watched/Favorite changes still run against the unchanged item.
                    // A queued Play does not start over an unsaved change; it says so
                    // instead of vanishing.
                    const playQueued = queue.current.some(
                        (p) =>
                            p.action.kind === "play" ||
                            p.action.kind === "restart",
                    );
                    queue.current = queue.current.filter(
                        (p) =>
                            p.action.kind !== "play" &&
                            p.action.kind !== "restart",
                    );
                    requestedCue.current = undefined;
                    setPendingMessage("");
                    const failure = playQueued
                        ? sentences([
                              errorText(error),
                              tr("Play did not start. Choose it again."),
                          ])
                        : errorText(error);
                    setWriteError(failure);
                    cancelReady();
                    cue(
                        tr(
                            "Change failed. {reason} Retry saving is available.",
                            { reason: failure },
                        ),
                        "failure",
                    );
                    notify(error);
                } finally {
                    if (alive.current) {
                        setWriting(false);
                        writePending.current = undefined;
                    }
                }
            }
        } finally {
            processing.current = false;
        }
    }, [cacheKey, id, client.account!.accessToken, navigate]);
    useEffect(() => {
        if (ready) void process();
    }, [ready, data, process]);
    useEffect(() => {
        if (!queue.current.length) return;
        const timer = window.setInterval(() => {
            const before = queue.current.length;
            queue.current = queue.current.filter((p) => p.expires > Date.now());
            if (before !== queue.current.length) {
                requestedCue.current = undefined;
                requestExpired.current = true;
                cancelReady();
                setPendingMessage(
                    tr(
                        "The previous request expired and will not run. Choose it again.",
                    ),
                );
            }
        }, 1000);
        return () => clearInterval(timer);
    }, [pendingMessage, loading, savingReport]);
    function offer(asked: PendingAction) {
        // The episode a season's page is on now, whatever it is on when the press runs.
        const action: PendingAction =
            "desired" in asked && !asked.on && dataRef.current
                ? {
                      ...asked,
                      on: pageSubject(dataRef.current, episodeRef.current).Id,
                  }
                : asked;
        // A press during "Saving…" is not dropped: like Android's queueReadyMutation it
        // joins the same ordered queue (CAT-09: distinct requests serialize, duplicates
        // deduplicate) and runs against the state the save returns.
        if (!alive.current || openingPlayback.current || refusing) return;
        if (queue.current.some((p) => sameAction(p.action, action))) return;
        if (queue.current.length >= 32) {
            setPendingMessage(
                tr(
                    "Too many actions are waiting. Wait for this item, or go back.",
                ),
            );
            return;
        }
        queue.current.push({ action, expires: Date.now() + 30000 });
        if (action.kind === "watched") {
            const on = action.on ?? id;
            recordPlayedChoice(client, on);
            // The one just marked stays on the page, so a second press takes it back.
            if (dataRef.current?.item.Type === "Season" && on !== id) {
                seasonSelections.set(cacheKey, on);
                episodeRef.current = on;
                setEpisodeId(on);
            } else if (dataRef.current?.item.Type === "Season") {
                // The whole season: what it plays next is another one now.
                seasonSelections.delete(cacheKey);
                episodeRef.current = undefined;
                setEpisodeId(undefined);
            }
        }
        const requestCue = (kind: PendingAction["kind"]) =>
            kind === "play"
                ? // For translators: read out when Play was pressed and playing hasn't begun.
                  tr("Play requested")
                : kind === "restart"
                  ? // For translators: read out when playing from the start was asked for and hasn't begun.
                    tr("Start requested")
                  : kind === "watched"
                    ? // For translators: read out when the Watched button was pressed and the server hasn't answered.
                      tr("Watched change requested")
                    : // For translators: read out when the Favorite button was pressed and the server hasn't answered.
                      tr("Favorite change requested");
        if (writePending.current && readyRef.current) {
            requestedCue.current = action.kind;
            setPendingMessage(
                action.kind === "play"
                    ? tr(
                          "Play requested. It runs after the current change saves.",
                      )
                    : action.kind === "restart"
                      ? tr(
                            "Play from start requested. It runs after the current change saves.",
                        )
                      : action.kind === "watched"
                        ? tr(
                              "Watched change requested. It runs after the current change saves.",
                          )
                        : tr(
                              "Favorite change requested. It runs after the current change saves.",
                          ),
            );
            cue(requestCue(action.kind), "request");
        }
        if (!readyRef.current) {
            cancelReady();
            requestedCue.current = action.kind;
            cue(requestCue(action.kind), "request");
            setPendingMessage(
                action.kind === "play"
                    ? tr("Play requested. Waiting for fresh item information…")
                    : action.kind === "restart"
                      ? tr(
                            "Play from start requested. Waiting for fresh item information…",
                        )
                      : action.kind === "watched"
                        ? tr(
                              "Watched change requested. Waiting for fresh item information…",
                          )
                        : tr(
                              "Favorite change requested. Waiting for fresh item information…",
                          ),
            );
        }
        void process();
    }
    function queuedActionName(kind: PendingAction["kind"]) {
        if (!queue.current.some((p) => p.action.kind === kind))
            return undefined;
        return kind === "play"
            ? // For translators: the Play button was pressed already.
              tr("Play already requested")
            : kind === "restart"
              ? tr("Start already requested")
              : kind === "watched"
                ? // For translators: the Watched button was pressed already.
                  tr("Watched already requested")
                : // For translators: the Favorite button was pressed already.
                  tr("Favorite already requested");
    }
    // A held button keeps its own label on screen; "… when ready" is only
    // in what a reader hears (its accessible name), as on Android.
    function pendingName(
        kind: PendingAction["kind"],
        normal: string,
        whenReady: string,
    ) {
        return (
            queuedActionName(kind) ??
            (!readyRef.current && graceElapsed && !readError
                ? whenReady
                : normal)
        );
    }
    // A press queued behind the read keeps the button's label; a small
    // spinner shows it is on its way, and "already requested" is only in the
    // accessible name (pendingName), as on Android.
    function actionLabel(kind: PendingAction["kind"], normal: string) {
        if (!queuedActionName(kind)) return normal;
        return (
            <span className="catalog-requested-label">
                <span
                    className="catalog-requested-spinner"
                    aria-hidden="true"
                />
                {normal}
            </span>
        );
    }
    const readRecovery = readError ? (
        <div className="catalog-error" aria-live="off">
            <p>
                {loading ? (
                    <>
                        {tr("Loading item. Please wait.")}
                        <small className="catalog-previous-reason">
                            {tr("Previous attempt: {reason}", {
                                reason: readError,
                            })}
                        </small>
                    </>
                ) : (
                    readError
                )}
            </p>
            <button
                data-focus="detail-retry"
                aria-description={
                    requestExpired.current
                        ? tr("The previous request expired and will not run")
                        : undefined
                }
                ref={retryRef}
                aria-disabled={loading}
                onClick={retryDetail}
            >
                {loading ? tr("Retrying…") : tr("Retry")}
            </button>
        </div>
    ) : null;
    const reportRecovery = reportError ? (
        <div className="catalog-error" aria-live="off">
            <p>{reportError}</p>
            {retryReport ? (
                <button
                    ref={reportRetryRef}
                    onClick={() => void retrySavingProgress()}
                    aria-disabled={
                        savingReport || clearReportErrorOnRead.current
                    }
                >
                    {savingReport
                        ? tr("Saving progress…")
                        : clearReportErrorOnRead.current
                          ? tr("Loading item…")
                          : tr("Retry saving progress")}
                </button>
            ) : (
                <button
                    onClick={() => {
                        if (!loading) {
                            readyRef.current = false;
                            setLoading(true);
                            setAttempt((value) => value + 1);
                        }
                    }}
                    aria-disabled={loading}
                >
                    {tr("Reload item information")}
                </button>
            )}
        </div>
    ) : null;
    const feedbackNode = (
        <div
            className="catalog-reader-feedback"
            data-detail-feedback
            aria-live="polite"
            aria-atomic="true"
        >
            {feedback}
        </div>
    );
    externalPlay.current = () => offer({ kind: "play" });
    useEffect(() => {
        const session = navigator.mediaSession;
        if (!session) return;
        try {
            session.setActionHandler("play", () => externalPlay.current());
        } catch {}
        return () => {
            try {
                session.setActionHandler("play", null);
            } catch {}
        };
    }, [cacheKey]);
    function detailInput(event: React.KeyboardEvent) {
        if (["MediaPlay", "MediaPlayPause"].includes(event.key)) {
            event.preventDefault();
            event.stopPropagation();
            if (!event.repeat) offer({ kind: "play" });
        } else if (
            ["Escape", "Backspace"].includes(event.key) &&
            !(event.target instanceof HTMLInputElement)
        )
            queue.current = [];
    }
    function actionKey(event: React.KeyboardEvent) {
        if (event.repeat && ["Enter", " "].includes(event.key)) {
            event.preventDefault();
            event.stopPropagation();
        }
    }
    const shown = header ?? data?.item,
        listType =
            shown?.Type === "BoxSet"
                ? ("BoxSet" as const)
                : shown?.Type === "Playlist" &&
                    (shown as { MediaType?: string }).MediaType !== "Audio"
                  ? ("Playlist" as const)
                  : undefined,
        titleList = useTitleList(
            client,
            id,
            only ? undefined : listType,
            notify,
        ),
        root = useScrollMemory(
            `detail:${cacheKey}${only ? ":" + only : ""}`,
            !!data && (!listType || !!only || titleList.titles.length > 0),
        ),
        // What the page shows: on a return from the player, the stop it just
        // reported stands over the data until the server's answer is in.
        view = useMemo(() => data && presentReturn(data, hint), [data, hint]),
        choice = usePlayChoice(client, view?.item, ready);
    const chosenTicks = useRef<number>(undefined);
    chosenTicks.current = choice?.ticks;
    if (!shown)
        return (
            <div
                // Not shown: CSS class names.
                className="catalog-page title-page catalog-loading-detail"
                ref={root}
                onKeyDown={detailInput}
                onFocusCapture={detailFocus}
            >
                {feedbackNode}
                {readRecovery}
                {reportRecovery}
                <div className="catalog-loading-slots">
                    <h1
                        className={
                            readError || reportError ? undefined : "sr-only"
                        }
                    >
                        {readError && !loading
                            ? tr("Item unavailable")
                            : tr("Loading item")}
                    </h1>
                    {!readError && !reportError && (
                        <div
                            // Not shown: CSS class names.
                            className="waiting loading-words"
                            aria-hidden="true"
                        >
                            <span className="shape" />
                            <span className="shape" />
                            <span className="shape" />
                        </div>
                    )}
                    <div
                        className="catalog-detail-actions"
                        onKeyDown={actionKey}
                    >
                        <button
                            ref={primaryRef}
                            className="primary"
                            data-focus="play"
                            aria-label={pendingName(
                                "play",
                                // For translators: the button that starts a film or episode.
                                tr("Play"),
                                tr("Play when ready"),
                            )}
                            data-autofocus
                            {...slotState(false)}
                            onClick={() => offer({ kind: "play" })}
                        >
                            {!queuedActionName("play") && <Icon name="play" />}
                            {actionLabel("play", tr("Play"))}
                        </button>
                        {!finished && (
                            // A finished viewing leaves no resume position (W-20).
                            <button
                                // Not shown: CSS class names.
                                className="action-tile restart-button"
                                data-focus="restart"
                                aria-label={pendingName(
                                    "restart",
                                    tr("Play from start"),
                                    tr("Play from start when ready"),
                                )}
                                {...slotState(false)}
                                onClick={() => offer({ kind: "restart" })}
                            >
                                <ActionFace
                                    icon="restart"
                                    busy={!!queuedActionName("restart")}
                                >
                                    {
                                        // For translators: under a round button beside Resume: play this from its beginning.
                                        tr("From start")
                                    }
                                </ActionFace>
                            </button>
                        )}
                        {/* The order they keep once the page is here. */}
                        <button
                            className="action-tile"
                            data-focus="watched"
                            aria-label={pendingName(
                                "watched",
                                tr("Mark watched"),
                                tr("Mark watched when ready"),
                            )}
                            {...slotState(false)}
                            onClick={() =>
                                offer({ kind: "watched", desired: true })
                            }
                        >
                            <ActionFace
                                icon="watched-outline"
                                busy={!!queuedActionName("watched")}
                            >
                                {tr("Mark watched")}
                            </ActionFace>
                        </button>
                        <button
                            ref={favoriteRef}
                            className="action-tile"
                            data-focus="favorite"
                            aria-label={pendingName(
                                "favorite",
                                // For translators: the button with a heart that keeps a title among the favorites.
                                tr("Favorite"),
                                tr("Favorite when ready"),
                            )}
                            {...slotState(false)}
                            onClick={() =>
                                offer({ kind: "favorite", desired: true })
                            }
                        >
                            <ActionFace
                                icon="heart-outline"
                                busy={!!queuedActionName("favorite")}
                            >
                                {tr("Favorite")}
                            </ActionFace>
                        </button>
                    </div>
                </div>
                {!readError && !reportError && !writeError && (
                    <p
                        aria-live="off"
                        className={
                            pendingMessage || savingReport
                                ? undefined
                                : "sr-only"
                        }
                    >
                        {pendingMessage ||
                            (savingReport
                                ? tr("Saving progress…")
                                : tr("Loading item…"))}
                    </p>
                )}
            </div>
        );
    if (
        shown.CollectionType === "music" ||
        ["MusicAlbum", "MusicArtist", "MusicGenre", "Audio"].includes(
            shown.Type,
        ) ||
        (shown.Type === "Playlist" &&
            (shown as { MediaType?: string }).MediaType === "Audio")
    )
        return <MusicPage item={shown} navigate={navigate} />;
    if (isLiveTvView(shown))
        return (
            <LiveTelevision
                client={client}
                onError={onError}
                openRecording={(item) => navigate(resumeRoute(client, item))}
            />
        );
    const kind = only ? kindTypes(only) : undefined;
    if (kind)
        return (
            <div
                // Not shown: CSS class names.
                className="catalog-page catalog-detail-page catalog-library-page"
                ref={root}
            >
                <section className="catalog-detail-hero">
                    <div className="catalog-detail-copy">
                        <p className="title-series">{shown.Name}</p>
                        <h1>{kind.title}</h1>
                    </div>
                </section>
                <BrowseGrid
                    client={client}
                    parent={shown}
                    kind={{ key: only!, types: kind.types.join(",") }}
                    navigate={navigate}
                    onError={onError}
                />
            </div>
        );
    const current = projectCompletion(client, view?.item ?? shown),
        shownEpisode =
            view && shown.Type === "Season"
                ? seasonPageEpisode(
                      view.item,
                      view.episodes,
                      episodeId,
                      view.next ? [view.next] : [],
                  )
                : null,
        // What Favorite and Mark watched act on, and whose state they show.
        subject = shownEpisode
            ? projectCompletion(client, shownEpisode)
            : current,
        opens = view
            ? shown.Type === "Season"
                ? (shownEpisode ?? undefined)
                : detailPlay(view, season)
            : undefined,
        // The chosen version goes on from a place of its own.
        target =
            opens && opens.Id === shown.Id && choice?.ticks !== undefined
                ? {
                      ...opens,
                      UserData: {
                          ...opens.UserData,
                          PlaybackPositionTicks: choice.ticks,
                          PlayedPercentage: undefined,
                      },
                  }
                : opens,
        isContainer = ["Series", "Season"].includes(shown.Type),
        // Past the specials, and anything the library doesn't have.
        firstEpisode = view?.episodes
            .filter((e) => (e.ParentIndexNumber ?? 0) > 0 && playable(e))
            .sort(
                (a, b) =>
                    a.ParentIndexNumber! - b.ParentIndexNumber! ||
                    (a.IndexNumber ?? 0) - (b.IndexNumber ?? 0),
            )[0],
        isLibrary = [
            "CollectionFolder",
            "Folder",
            "PhotoAlbum",
            "UserView",
        ].includes(shown.Type),
        empty =
            (listType
                ? titleList.done && !titleList.error && !titleList.titles.length
                : isEmptyContainer(current)) ||
            (isContainer && view && !view.episodes.length),
        canMark = shown.Type !== "Person" && !empty,
        look = readPreferences(),
        ownPicture = titleArt(shown),
        // A collection without a picture of its own has its first title's.
        lent =
            listType === "BoxSet" && !ownPicture.backdrop
                ? titleList.titles.find((t) => titleArt(t).backdrop)
                : undefined,
        picture = lent ? titleArt(lent) : ownPicture,
        plain = isLibrary || ["Person", "Playlist"].includes(shown.Type),
        backdrop = plain || !look.showArtwork ? null : picture.backdrop,
        logo =
            plain || !look.showLogo || shown.Type === "BoxSet"
                ? null
                : picture.logo,
        art = imagePath(shown, 900, shown.Type === "Episode"),
        primary = primaryLabel(shown, target, !!finished),
        // With the page's data on screen (a return shows the reported stop),
        // a held page shows what it knows; presses still wait for the read.
        known = ready || !!view,
        remainingTime =
            known && target && !isContainer && !finished
                ? timeLeft(target)
                : undefined,
        headerItem = shown.Type === "Season" && target ? target : shown,
        // From the freshest place in the title, as the Home hero counts it.
        endsAt = heroFacts(
            {
                ...headerItem,
                UserData: (target?.Id === headerItem.Id ? target : headerItem)
                    .UserData,
            },
            clock,
        ).endsAtEpochMillis,
        facts = mediaFacts(headerItem.MediaSources?.[0], navigator.language),
        credits = creditsChoices(shown.People ?? [])[0],
        slots = actionSlots({
            itemType: shown.Type,
            isMissing: missing(shown),
            hasProgress: (target?.UserData?.PlaybackPositionTicks ?? 0) > 0,
            hasTrailer: false,
            canShuffle: view?.episodes.some(playable),
            pending: !ready,
            playsAgain: !!finished,
        }),
        seriesContext =
            shown.SeriesName ??
            (shown.Type === "Season"
                ? view?.episodes.find((e) => e.SeriesName)?.SeriesName
                : undefined),
        acceptedWatched = watched(subject),
        acceptedFavorite = !!subject.UserData?.IsFavorite;
    // A failed completion restores its own known raw value even while report
    // recovery holds commands. Unrelated cached controls retain neutral state
    // until their current read succeeds.
    if (current !== (view?.item ?? shown)) presentedCompletion.current = true;
    const episodes = view ? openEpisodes(view, season) : [];
    const shownSeason =
            shown.Type === "Season"
                ? current
                : view?.seasons.find((s) => s.Id === season),
        seasonActions = shownSeason && [
            {
                label:
                    shown.Type === "Season"
                        ? watched(shownSeason)
                            ? tr("Mark season unwatched")
                            : tr("Mark season watched")
                        : watched(shownSeason)
                          ? tr("Mark {season} unwatched", {
                                season: seasonTitle(shownSeason),
                            })
                          : tr("Mark {season} watched", {
                                season: seasonTitle(shownSeason),
                            }),
                run: () =>
                    offer({
                        kind: "watched",
                        desired: !watched(shownSeason),
                        on: shownSeason.Id,
                    }),
            },
            {
                label:
                    shown.Type === "Season"
                        ? shownSeason.UserData?.IsFavorite
                            ? tr("Remove season from favorites")
                            : tr("Add season to favorites")
                        : shownSeason.UserData?.IsFavorite
                          ? tr("Remove {season} from favorites", {
                                season: seasonTitle(shownSeason),
                            })
                          : tr("Add {season} to favorites", {
                                season: seasonTitle(shownSeason),
                            }),
                run: () =>
                    offer({
                        kind: "favorite",
                        desired: !shownSeason.UserData?.IsFavorite,
                        on: shownSeason.Id,
                    }),
            },
        ];
    const again =
            (target?.UserData?.PlaybackPositionTicks ?? 0) > 0 &&
            (playable(shown) || isContainer),
        menuExtras: MenuExtra[] = [
            ...(again
                ? [
                      {
                          key: "restart",
                          label: tr("Play from start"),
                          icon: "restart" as const,
                          run: () => offer({ kind: "restart" }),
                          phone: true,
                      },
                  ]
                : []),
            ...(slots.some((s) => s.target === "shuffle") && view
                ? [
                      {
                          key: "shuffle",
                          label: tr("Shuffle"),
                          icon: "shuffle" as const,
                          run: () => {
                              const es = view.episodes.filter(playable);
                              navigate({
                                  kind: "player",
                                  item: es[
                                      Math.floor(Math.random() * es.length)
                                  ],
                                  start: 0,
                              });
                          },
                      },
                  ]
                : []),
            ...(playable(shown)
                ? [
                      {
                          key: "subtitles",
                          label: tr("Find subtitles"),
                          icon: "cc" as const,
                          run: () => setAsking("subtitles"),
                      },
                  ]
                : []),
            ...(shown.Type === "Series" && shownSeason
                ? [
                      {
                          key: "open-season",
                          label: tr("Open {title}", {
                              title: shownSeason.Name,
                          }),
                          icon: "shows" as const,
                          run: () =>
                              navigate({ kind: "detail", id: shownSeason.Id }),
                      },
                  ]
                : []),
            ...(shown.Type === "Season" && target
                ? [
                      {
                          key: "episode-details",
                          label: tr("Episode details"),
                          icon: "info" as const,
                          run: () =>
                              navigate({ kind: "detail", id: target.Id }),
                      },
                  ]
                : []),
            ...(target
                ? [
                      {
                          key: "devices",
                          label: tr("Devices"),
                          icon: "cast" as const,
                          run: () => setAsking("devices"),
                      },
                  ]
                : []),
        ];
    const detailStatus = (!readError || savingReport) &&
        !reportError &&
        !writeError &&
        (!ready || pendingMessage) && (
            <div
                // The page is already on screen here, so the wait is told to
                // screen readers only: a pill saying "Waiting for fresh item
                // information" read as unfinished (Android shows a spinner in
                // the pressed button and nothing else).
                // Not shown: CSS class names.
                className="catalog-detail-status sr-only"
                aria-live="off"
                ref={statusRef}
            >
                {pendingMessage ||
                    (savingReport
                        ? loading || readError
                            ? tr("Saving progress…")
                            : tr("Item loaded. Saving progress…")
                        : loading
                          ? isContainer
                              ? tr("Loading episodes…")
                              : tr("Loading item…")
                          : "")}
            </div>
        );
    return (
        <div
            // Not shown: CSS class names.
            className={`catalog-page catalog-detail-page${isLibrary ? " catalog-library-page" : " title-page"}${backdrop ? " title-pictured" : ""}${shown.Type === "Person" ? " catalog-person-page" : ""}${shown.Type === "Episode" ? " catalog-episode-page" : ""}${listType === "Playlist" ? " list-page" : ""}${isContainer ? " show-page" : ""}`}
            ref={root}
            onKeyDown={detailInput}
            onFocusCapture={detailFocus}
        >
            {wholeShow && (
                <WholeShow
                    {...wholeShow}
                    close={() => setWholeShow(undefined)}
                    sure={() =>
                        offer({
                            kind: "watched",
                            desired: wholeShow.watched,
                            on: wholeShow.show.Id,
                            sure: true,
                        })
                    }
                />
            )}
            {feedbackNode}
            {readRecovery}
            {reportRecovery}
            {detailStatus}
            <article aria-label={shown.Name}>
                <section className="catalog-detail-hero">
                    {backdrop && (
                        <Backdrop
                            client={client}
                            path={imageOf(backdrop, pageWidth)}
                            hash={
                                (lent ?? shown).ImageBlurHashes?.[
                                    backdrop.type
                                ]?.[backdrop.tag]
                            }
                            words=".catalog-detail-copy"
                        />
                    )}
                    <div className="catalog-detail-copy">
                        {listType === "Playlist" && (
                            <span className="list-art">
                                <PlaylistArt client={client} id={id} />
                            </span>
                        )}
                        <div className="title-place">
                            <TitleName
                                client={client}
                                logo={logo}
                                name={seriesContext ?? episodeTitle(shown)}
                                level={seriesContext ? 2 : 1}
                            />
                        </div>
                        {seriesContext && (
                            <h1 className="title-part">
                                {episodeTitle(shown)}
                            </h1>
                        )}
                        {shown.Type === "Season" && target && (
                            <h2 className="title-part">
                                {numberedEpisodeTitle(target)}
                            </h2>
                        )}
                        <p
                            // Not shown: CSS class names.
                            className="catalog-metadata facts"
                        >
                            <Lengths>
                                {factLine([
                                    shown.Type === "Episode"
                                        ? episodeMarker(shown)
                                        : undefined,
                                    shown.Type === "Person"
                                        ? personFacts(shown)
                                        : listType
                                          ? titleList.titles.length > 0 &&
                                            listCountLabel(
                                                titleList.titles,
                                                titleList.total,
                                            )
                                          : seriesYears(headerItem),
                                    listType === "Playlist" &&
                                        titleList.done &&
                                        listLengthLabel(
                                            titleList.titles.reduce(
                                                (n, t) =>
                                                    n + (t.RunTimeTicks ?? 0),
                                                0,
                                            ),
                                        ),
                                    shown.Type === "Series" &&
                                    view?.seasons.length
                                        ? countLabel(
                                              view.seasons.filter(
                                                  (s) => s.IndexNumber !== 0,
                                              ).length || 1,
                                          )
                                        : undefined,
                                    !listType &&
                                        shown.Type !== "Series" &&
                                        runtimeLabel(headerItem.RunTimeTicks),
                                    listType !== "Playlist" &&
                                        (headerItem.OfficialRating ??
                                            shown.OfficialRating),
                                    typeof headerItem.CommunityRating ===
                                    "number"
                                        ? `★ ${decimal(headerItem.CommunityRating, 1, true)}`
                                        : undefined,
                                    ...(isContainer
                                        ? []
                                        : pictureFacts(facts.badges)),
                                ])}
                            </Lengths>
                        </p>
                        <Overview text={headerItem.Overview} />
                        {missing(shown) && <p>{missingLabel(shown)}</p>}
                        {finished &&
                            (() => {
                                const line = playbackFinishedLine(finished);
                                const dot = line.indexOf(". ");
                                return (
                                    // Visible twin of the app's polite "Finished" (PLAY-18 end).
                                    <p className="catalog-finished">
                                        {dot > 0 ? (
                                            <>
                                                <strong>
                                                    {line.slice(0, dot + 1)}
                                                </strong>
                                                {line.slice(dot + 1)}
                                            </>
                                        ) : (
                                            line
                                        )}
                                    </p>
                                );
                            })()}
                        {shown.Type !== "Person" && !isLibrary && (
                            <div
                                className="catalog-detail-actions"
                                onKeyDown={actionKey}
                            >
                                {listType && !empty && (
                                    <ListButtons
                                        client={client}
                                        parent={current}
                                        list={titleList}
                                        navigate={navigate}
                                        onError={notify}
                                        shuffle={
                                            listType === "BoxSet"
                                                ? () =>
                                                      startQueue(
                                                          client,
                                                          current,
                                                          navigate,
                                                          true,
                                                          "",
                                                          false,
                                                          {},
                                                      )
                                                : undefined
                                        }
                                    />
                                )}
                                {(playable(shown) || isContainer) && (
                                    <button
                                        ref={primaryRef}
                                        className="primary"
                                        data-focus="play"
                                        aria-label={
                                            ready
                                                ? (queuedActionName("play") ??
                                                  (remainingTime
                                                      ? playLabel(shown, target)
                                                      : undefined))
                                                : pendingName(
                                                      "play",
                                                      tr("Play"),
                                                      tr("Play when ready"),
                                                  )
                                        }
                                        aria-describedby={
                                            ready && remainingTime
                                                ? "detail-primary-time-left"
                                                : undefined
                                        }
                                        data-autofocus
                                        {...slotState(!target && !loading)}
                                        disabled={!target && !loading}
                                        onClick={() => offer({ kind: "play" })}
                                    >
                                        {known && !queuedActionName("play") ? (
                                            <>
                                                <Icon name="play" />
                                                <span>
                                                    {remainingTime
                                                        ? primary.split(
                                                              " · ",
                                                          )[0]
                                                        : primary}
                                                </span>
                                                {remainingTime && (
                                                    <small id="detail-primary-time-left">
                                                        <Lengths>
                                                            {remainingTime.replaceAll(
                                                                " ",
                                                                "\u00a0",
                                                            )}
                                                        </Lengths>
                                                    </small>
                                                )}
                                            </>
                                        ) : (
                                            actionLabel("play", tr("Play"))
                                        )}
                                    </button>
                                )}
                                {(playable(shown) || isContainer) &&
                                    (target?.UserData?.PlaybackPositionTicks ??
                                        0) > 0 && (
                                        <button
                                            // Not shown: CSS class names.
                                            className="action-tile restart-button"
                                            data-focus="restart"
                                            aria-label={
                                                ready
                                                    ? (queuedActionName(
                                                          "restart",
                                                      ) ??
                                                      tr("Play from start"))
                                                    : pendingName(
                                                          "restart",
                                                          tr("Play from start"),
                                                          tr(
                                                              "Play from start when ready",
                                                          ),
                                                      )
                                            }
                                            {...slotState(false)}
                                            onClick={() =>
                                                offer({ kind: "restart" })
                                            }
                                        >
                                            <ActionFace
                                                icon="restart"
                                                busy={
                                                    !!queuedActionName(
                                                        "restart",
                                                    )
                                                }
                                            >
                                                {
                                                    // For translators: under a round button beside Resume: play this from its beginning.
                                                    tr("From start")
                                                }
                                            </ActionFace>
                                        </button>
                                    )}
                                {!listType && (
                                    <button
                                        // Not shown: CSS class names.
                                        className="action-tile watched-tile"
                                        data-focus="watched"
                                        aria-label={
                                            ready
                                                ? (queuedActionName(
                                                      "watched",
                                                  ) ??
                                                  (writing &&
                                                  writePending.current?.kind ===
                                                      "watched"
                                                      ? undefined
                                                      : acceptedWatched
                                                        ? tr("Mark unwatched")
                                                        : tr("Mark watched")))
                                                : pendingName(
                                                      "watched",
                                                      tr("Watched"),
                                                      tr("Watched when ready"),
                                                  )
                                        }
                                        aria-pressed={
                                            ready ||
                                            (presentedCompletion.current &&
                                                typeof subject.UserData
                                                    ?.Played === "boolean")
                                                ? acceptedWatched
                                                : undefined
                                        }
                                        {...slotState(!canMark)}
                                        disabled={!canMark}
                                        onClick={() =>
                                            offer({
                                                kind: "watched",
                                                desired: !acceptedWatched,
                                            })
                                        }
                                    >
                                        <ActionFace
                                            icon={
                                                known && acceptedWatched
                                                    ? "watched"
                                                    : "watched-outline"
                                            }
                                            busy={
                                                !!queuedActionName("watched") ||
                                                (writing &&
                                                    writePending.current
                                                        ?.kind === "watched")
                                            }
                                        >
                                            {writing &&
                                            writePending.current?.kind ===
                                                "watched"
                                                ? savingFace(
                                                      tr("Saving watched…"),
                                                      tr("Saving…"),
                                                  )
                                                : acceptedWatched
                                                  ? tr("Watched")
                                                  : tr("Mark watched")}
                                        </ActionFace>
                                    </button>
                                )}
                                <button
                                    ref={favoriteRef}
                                    className="action-tile"
                                    data-focus="favorite"
                                    aria-label={
                                        ready
                                            ? (queuedActionName("favorite") ??
                                              (writing &&
                                              writePending.current?.kind ===
                                                  "favorite"
                                                  ? undefined
                                                  : acceptedFavorite
                                                    ? tr("Remove favorite")
                                                    : tr("Add favorite")))
                                            : pendingName(
                                                  "favorite",
                                                  tr("Favorite"),
                                                  tr("Favorite when ready"),
                                              )
                                    }
                                    aria-pressed={
                                        ready ? acceptedFavorite : undefined
                                    }
                                    {...slotState(false)}
                                    onClick={() =>
                                        offer({
                                            kind: "favorite",
                                            desired: !acceptedFavorite,
                                        })
                                    }
                                >
                                    <ActionFace
                                        icon={
                                            known && acceptedFavorite
                                                ? "heart"
                                                : "heart-outline"
                                        }
                                        busy={
                                            !!queuedActionName("favorite") ||
                                            (writing &&
                                                writePending.current?.kind ===
                                                    "favorite")
                                        }
                                    >
                                        {writing &&
                                        writePending.current?.kind ===
                                            "favorite"
                                            ? savingFace(
                                                  tr("Saving favorite…"),
                                                  tr("Saving…"),
                                              )
                                            : tr("Favorite")}
                                    </ActionFace>
                                </button>
                                {view &&
                                    !missing(shown) &&
                                    [
                                        "Movie",
                                        "Episode",
                                        "Video",
                                        "Series",
                                        ...(empty ? [] : ["Season"]),
                                    ].includes(shown.Type) && (
                                        <TitleMenu
                                            more={menuExtras}
                                            key={shown.Id}
                                            client={client}
                                            item={current}
                                            changed={reread}
                                            season={seasonActions}
                                            source={
                                                shown.Type === "Season"
                                                    ? undefined
                                                    : (choice?.source ??
                                                      view.item
                                                          .MediaSources?.[0])
                                            }
                                            playAll={
                                                shown.Type === "Series" &&
                                                firstEpisode &&
                                                begun(target, firstEpisode)
                                                    ? () =>
                                                          navigate({
                                                              kind: "player",
                                                              item: firstEpisode,
                                                              start: 0,
                                                          })
                                                    : undefined
                                            }
                                        />
                                    )}
                                {listType === "Playlist" && !empty && (
                                    <ListOrder list={titleList} />
                                )}
                            </div>
                        )}
                        {choice ? (
                            <PlayChoiceLine choice={choice} />
                        ) : (
                            facts.spoken &&
                            (facts.audio || facts.subtitle) && (
                                <p
                                    // Not shown: CSS class names.
                                    className="title-tracks facts"
                                    role="img"
                                    aria-label={facts.spoken}
                                >
                                    {(
                                        [
                                            ["audio", facts.audio],
                                            ["subtitle", facts.subtitle],
                                        ] as const
                                    ).map(
                                        ([key, track]) =>
                                            track && (
                                                <span key={key}>
                                                    {track.text}
                                                </span>
                                            ),
                                    )}
                                </p>
                            )
                        )}
                        {empty && (
                            <p className="catalog-empty">
                                {isContainer
                                    ? tr("No episodes are available.")
                                    : listType === "Playlist"
                                      ? tr("This playlist is empty.")
                                      : tr("This collection is empty.")}
                            </p>
                        )}
                    </div>
                    {!isLibrary && !backdrop && art && (
                        <PrivateImage
                            className="catalog-detail-art"
                            client={client}
                            path={art}
                        />
                    )}
                </section>
                {writeError && (
                    <RetryNotice
                        announce={false}
                        error={tr("Change failed. {reason}", {
                            reason: writeError,
                        })}
                        retry={() => {
                            const retry = lastWrite.current;
                            setWriteError("");
                            if (retry) offer(retry);
                        }}
                        busy={writing}
                        label={tr("Retry saving")}
                    />
                )}

                {view && view.seasons.length > 0 && (
                    <Seasons
                        seasons={view.seasons}
                        chosen={shown.Type === "Season" ? id : season}
                        page={shown.Type === "Season"}
                        ready={ready}
                        choose={(next) => {
                            if (!readyRef.current || next === id) return;
                            if (shown.Type === "Season")
                                navigate({
                                    kind: "detail",
                                    id: next,
                                    replaceSeason: true,
                                });
                            else {
                                seasonsOpened.set(cacheKey, next);
                                setSeason(next);
                            }
                        }}
                    />
                )}
                {!!view?.episodes.length && (
                    <Cards
                        row={{
                            key: `episodes:${id}:${season ?? "all"}`,
                            title: (() => {
                                const chosen = view.seasons.find(
                                    (s) => s.Id === season,
                                )?.Name;
                                // On a season's own page its tabs say which.
                                return chosen && shown.Type !== "Season"
                                    ? tr("{season} episodes", {
                                          season: chosen,
                                      })
                                    : tr("Episodes");
                            })(),
                            items: episodes,
                        }}
                        captions={episodeCaptions(episodes)}
                        standsOn={shownEpisode?.Id ?? target?.Id}
                        onChanged={reread}
                        onCardFocus={
                            shown.Type === "Season"
                                ? (ep) => {
                                      if (playable(ep)) {
                                          seasonSelections.set(cacheKey, ep.Id);
                                          episodeRef.current = ep.Id;
                                          setEpisodeId(ep.Id);
                                      }
                                  }
                                : undefined
                        }
                        onSelect={(ep) => {
                            if (!ready || !playable(ep))
                                navigate({ kind: "detail", id: ep.Id });
                            else navigate(resumeRoute(client, ep));
                        }}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                    />
                )}
                {/* A season's own strip has it, and a show's Play already names it (CAT-06a). */}
                {shown.Type === "Series" &&
                    view?.next &&
                    seriesNextUp([view.next], target?.Id).length > 0 && (
                        <Cards
                            onChanged={reread}
                            onSelect={(ep) => {
                                if (ready && playable(ep))
                                    navigate(resumeRoute(client, ep));
                                else navigate({ kind: "detail", id: ep.Id });
                            }}
                            row={{
                                key: `next:${id}`,
                                title: tr("Next up"),
                                items: [view.next],
                            }}
                            captions={episodeCaptions([view.next])}
                            client={client}
                            navigate={navigate}
                            onError={onError}
                        />
                    )}
                {!!shown.People?.length && (
                    <Cards
                        row={{
                            key: `people:${id}`,
                            title: tr("Cast & crew"),
                            items: shown.People.map((person) => ({
                                Id: person.Id,
                                Name: person.Name,
                                Type: "Person",
                                Overview: person.Role ?? person.Type,
                                Role: credit(person) ?? undefined,
                                ImageTags: person.PrimaryImageTag
                                    ? { Primary: person.PrimaryImageTag }
                                    : undefined,
                            })),
                        }}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                    />
                )}
                {current && <ThemeMusic client={client} item={current} />}
                {view && (
                    <Chapters
                        client={client}
                        item={shown}
                        navigate={navigate}
                        onError={onError}
                        ready={ready}
                    />
                )}
                {listType === "Playlist" && !empty && (
                    <ListRows
                        client={client}
                        parent={current}
                        list={titleList}
                        navigate={navigate}
                        onError={notify}
                    />
                )}
                {listType === "BoxSet" && titleList.error && (
                    <RetryNotice
                        error={titleList.error}
                        retry={titleList.retry}
                    />
                )}
                {listType === "BoxSet" &&
                    collectionRows(titleList.titles).map((row) => {
                        const long =
                            row.items.length > 20 && row.key !== "more";
                        return (
                            <Cards
                                key={row.key}
                                row={{
                                    key: `collection:${id}:${row.key}`,
                                    title: row.title,
                                    items: long
                                        ? row.items.slice(0, 20)
                                        : row.items,
                                }}
                                all={
                                    long
                                        ? {
                                              // For translators: the last card of a row: opens all {n} titles of this kind.
                                              label: tr("All {n}", {
                                                  n: row.items.length,
                                              }),
                                              open: () =>
                                                  navigate({
                                                      kind: "detail",
                                                      id,
                                                      only: row.key,
                                                  }),
                                          }
                                        : undefined
                                }
                                client={client}
                                navigate={navigate}
                                onError={onError}
                            />
                        );
                    })}
                {containers.has(shown.Type) && !listType && (
                    <LibrarySections
                        client={client}
                        parent={current}
                        navigate={navigate}
                        onError={onError}
                        renderGrid={(genre) => (
                            <BrowseGrid
                                key={genre ?? "library"}
                                initialGenre={genre}
                                client={client}
                                parent={current}
                                navigate={navigate}
                                onError={onError}
                            />
                        )}
                    />
                )}
                {shown.Type === "Person" && (
                    <BrowseGrid
                        client={client}
                        parent={current}
                        navigate={navigate}
                        onError={onError}
                        person
                    />
                )}

                {view && (
                    <DiscoveryRows
                        client={client}
                        item={shown}
                        navigate={navigate}
                        onError={onError}
                        ready={ready}
                    />
                )}
                {!isLibrary && (
                    <About
                        tagline={tagline(shown)}
                        overview={headerItem.Overview}
                        rows={[
                            ["genres", tr("Genres"), shown.Genres?.join(" · ")],
                            [
                                "network",
                                tr("Network"),
                                shown.Type === "Series"
                                    ? seriesNetwork(shown)
                                    : undefined,
                            ],
                            [
                                "ends",
                                tr("Ends"),
                                !isContainer && endsAt
                                    ? clockTime(endsAt)
                                    : undefined,
                            ],
                            [
                                "picture",
                                tr("Picture"),
                                facts.badges.join(" · "),
                            ],
                            ["audio", tr("Audio"), facts.audio?.text],
                            [
                                "subtitles",
                                tr("Subtitles"),
                                facts.subtitle?.text,
                            ],
                        ]}
                        credits={credits}
                    />
                )}
            </article>
            {asking === "subtitles" && (
                <SubtitleSearch
                    client={client}
                    item={shown}
                    close={() => {
                        setAsking(undefined);
                        focusMore();
                    }}
                />
            )}
            {target && (
                <Devices
                    id={target.Id}
                    face={
                        backdrop
                            ? {
                                  // Not shown: CSS class names.
                                  className: "round over-picture phone-cast",
                                  children: <Icon name="cast" />,
                              }
                            : null
                    }
                    open={asking === "devices"}
                    onClose={() => {
                        setAsking(undefined);
                        focusMore();
                    }}
                />
            )}
        </div>
    );
}
