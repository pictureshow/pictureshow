/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useMemo, useRef, useState } from "react";
import {
    ClientError,
    tr,
    trIn,
    Words,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import { LiveTv, type Policy, type Schedule } from "../core/src/live-tv";
import {
    onAir,
    guidePreview,
    refreshDue,
    guideActionAllowed,
    type Channel,
    type Program,
} from "../core/src/live-guide";
import { useLastInput } from "./last-input";
import { GuideDay, LiveGuideGrid } from "./live-guide-grid";
import {
    channelIdle,
    freshnessLabel,
    guideClock,
    nowEnabled,
    guideDuration,
    guideReference,
    isScheduled,
    programEpisode,
    programLines,
    relativeAiring,
    scheduleGroup,
    scheduleGroupLabel,
    scheduleGroups,
    scheduleKey,
    startWindow,
    timeRange,
    programTimeState,
} from "../core/src/live-presentation";
import {
    liveEmpty,
    type LiveTab as Tab,
    type recoveryActions,
} from "../core/src/live-empty";
import {
    DvrProgramActions,
    DvrScheduleActions,
    DvrRecordingActions,
} from "./live-dvr-actions";
import { LivePlayback } from "./live-playback";
import { Icon } from "./icons";
import { imagePath, PrivateImage, type CatalogItem } from "./catalog";
import "./live-tv.css";
type Rule = { schedule: Schedule; series: boolean };
type Listing = {
    channels: Channel[];
    programs: Program[];
    recordings: Item[];
    rules: Rule[];
};
const blank = (): Listing => ({
    channels: [],
    programs: [],
    recordings: [],
    rules: [],
});
const time = (stamp?: string) => guideClock(Date.parse(stamp ?? ""));
function tabLabel(tab: Tab) {
    if (tab === "Channels")
        // For translators: tab showing what is playing on live TV channels right now.
        return tr("On now");
    if (tab === "Guide")
        // For translators: the TV guide, what is on and when.
        return tr("Guide");
    if (tab === "Recordings") return tr("Recordings");
    return tr("Schedules");
}
function updatingLabel(tab: Tab) {
    if (tab === "Channels") return tr("Updating channels…");
    if (tab === "Guide") return tr("Updating guide…");
    if (tab === "Recordings") return tr("Updating recordings…");
    return tr("Updating schedules…");
}
/** How far a programme has come, as a width. */
const gone = (p: Program, now: number) => {
    const from = Date.parse(p.StartDate ?? ""),
        to = Date.parse(p.EndDate ?? "");
    return to > from
        ? Math.min(100, Math.max(0, (100 * (now - from)) / (to - from))) + "%"
        : 0;
};
/** The programme's picture; without one the channel's logo, small, on the panel. */
function LiveArt({
    client,
    channel,
    program,
}: {
    client: Jellyfin;
    channel: Channel;
    program?: Program;
}) {
    const picture = imagePath((program ?? {}) as CatalogItem, 640, true),
        logo = imagePath(channel as CatalogItem, 320);
    return picture || logo ? (
        <PrivateImage
            client={client}
            path={(picture || logo)!}
            className={picture ? "live-picture" : "live-logo"}
        />
    ) : (
        <Icon name="live-tv" />
    );
}
export function LiveTelevision({
    client,
    openRecording,
    onError,
}: {
    client: Jellyfin;
    openRecording: (item: Item) => void;
    onError: (e: unknown) => void;
}) {
    const input = useLastInput();
    const api = useMemo(() => new LiveTv(client), [client]);
    // Not shown: internal tab id.
    const [tab, setTab] = useState<Tab>("Channels"),
        [hour, setHour] = useState(() => startWindow(Date.now())),
        [focusRequest, setFocusRequest] = useState(0),
        [scrolledGuide, setScrolledGuide] = useState(false),
        [reload, setReload] = useState(0);
    const [policy, setPolicy] = useState<Policy>({}),
        [availability, setAvailability] = useState("loading"),
        [data, setData] = useState(blank),
        [reading, setReading] = useState(true),
        [failure, setFailure] = useState("");
    const [updated, setUpdated] = useState<number | null>(null),
        [search, setSearch] = useState(""),
        [favorites, setFavorites] = useState(false);
    const [program, setProgram] = useState<Program | null>(null),
        [channel, setChannel] = useState<Channel | null>(null);
    const [notice, setNotice] = useState(""),
        [now, setNow] = useState(Date.now);
    const errors = useRef(onError),
        opener = useRef<HTMLElement | null>(null),
        dialog = useRef<HTMLDialogElement>(null);
    errors.current = onError;
    useEffect(() => {
        let current = true;
        setReading(true);
        setFailure("");
        const read = async () => {
            const result = await api.availability();
            if (!current) return;
            setAvailability(result.state);
            setPolicy(result.policy);
            if (result.state !== "available") {
                setData(blank());
                return;
            }
            const listing = blank();
            if (tab === "Recordings")
                listing.recordings = await api.recordings();
            else if (tab === "Schedules") {
                if (!result.policy.EnableLiveTvManagement) {
                    setData(blank());
                    return;
                }
                const [one, series] = await Promise.all([
                    api.schedules(false),
                    api.schedules(true),
                ]);
                listing.rules = [
                    ...one.map((schedule) => ({ schedule, series: false })),
                    ...series.map((schedule) => ({ schedule, series: true })),
                ];
            } else {
                listing.channels = await api.channels();
                if (current) {
                    setData((d) => ({ ...d, channels: listing.channels }));
                }
                if (listing.channels.length)
                    listing.programs = await api.guide(
                        listing.channels.map((c) => c.Id),
                        new Date(hour).toISOString(),
                        new Date(hour + guideDuration).toISOString(),
                    );
            }
            if (current) {
                setData(listing);
                const stamp = Date.now();
                setNow(stamp);
                setUpdated(stamp);
            }
        };
        void read()
            .catch((e) => {
                if (!current) return;
                if (e instanceof ClientError && e.kind === "EXPIRED")
                    errors.current(e);
                setFailure(
                    e instanceof Error
                        ? e.message
                        : tr("Could not refresh Live TV."),
                );
            })
            .finally(() => {
                if (current) setReading(false);
            });
        return () => {
            current = false;
        };
    }, [api, tab, hour, reload]);
    useEffect(() => {
        const id = setInterval(() => {
            const stamp = Date.now();
            setNow(stamp);
            if (
                (tab === "Guide" || tab === "Channels") &&
                refreshDue(
                    {
                        fetchedAt: updated,
                        refreshing: reading,
                        offline: !!failure,
                    },
                    stamp,
                )
            )
                setReload((n) => n + 1);
        }, 30000);
        return () => clearInterval(id);
    }, [updated, reading, failure, tab]);
    const dialogOpen = !!program;
    useEffect(() => {
        if (!dialogOpen) return;
        const el = dialog.current;
        if (el && !el.open) el.showModal();
        return () => {
            el?.close();
            if (opener.current?.isConnected) opener.current.focus();
        };
    }, [dialogOpen]);
    const dismiss = () => {
        setProgram(null);
    };
    const inspect = (p: Program, trigger: HTMLElement) => {
        opener.current = trigger;
        setProgram(p);
        setNotice("");
    };
    const tune = (c: Channel) => {
        opener.current = document.activeElement as HTMLElement;
        dismiss();
        setChannel(c);
    };
    const [starring, setStarring] = useState("");
    async function star(c: Channel) {
        if (starring) return;
        const on = !c.UserData?.IsFavorite;
        setStarring(c.Id);
        setNotice("");
        try {
            await api.favorite(c, on);
            setData((d) => ({
                ...d,
                channels: d.channels.map((x) =>
                    x.Id === c.Id
                        ? { ...x, UserData: { ...x.UserData, IsFavorite: on } }
                        : x,
                ),
            }));
            setReload((n) => n + 1);
        } catch {
            setNotice(tr("Could not update favorites."));
        } finally {
            setStarring("");
        }
    }
    function onDvrSaved(message: string) {
        dismiss();
        setNotice(message);
        setReload((n) => n + 1);
    }
    if (channel)
        return (
            <LivePlayback
                client={client}
                channel={channel}
                channels={data.channels}
                onBack={(last) => {
                    setChannel(null);
                    requestAnimationFrame(() =>
                        document
                            .querySelector<HTMLElement>(
                                '[data-live-channel="' +
                                    CSS.escape(last.Id) +
                                    '"]',
                            )
                            ?.focus(),
                    );
                }}
            />
        );
    const ids = data.channels.map((c) => c.Id),
        permitted = availability === "available",
        filtered = data.channels.filter(
            (c) =>
                (!favorites || c.UserData?.IsFavorite) &&
                (!search ||
                    [c.Name, c.ChannelNumber].some((s) =>
                        s?.toLowerCase().includes(search.toLowerCase()),
                    )),
        );
    const guideAge = {
        fetchedAt: updated,
        offline: !!failure,
        refreshing: reading,
    };
    function changeWindow(next: number) {
        if (next === hour) return;
        setUpdated(null);
        setFailure("");
        setReading(true);
        setData((d) => ({ ...d, programs: [] }));
        setHour(next);
        setScrolledGuide(false);
    }
    function dest(t: Tab) {
        if (t === "Guide" || t === "Channels") setHour(startWindow(Date.now()));
        setReading(true);
        setTab(t);
        setData(blank());
        setUpdated(null);
        setNotice("");
        setFailure("");
    }
    const empty = liveEmpty({
        tab,
        loading: reading,
        offline: !!failure,
        access:
            availability === "loading" ? undefined : availability !== "denied",
        manage:
            availability === "loading"
                ? undefined
                : !!policy.EnableLiveTvManagement,
        tuner: availability !== "no-tuner",
        channels: data.channels.length,
        programs: data.programs.length,
        filtered: filtered.length,
        recordings: data.recordings.length,
        schedules: data.rules.length,
        search,
        favorites,
    });
    function recover(action: keyof typeof recoveryActions) {
        if (action === "Retry") setReload((n) => n + 1);
        // Not shown: internal tab id.
        if (action === "Channels") dest("Channels");
        // Not shown: internal tab id.
        if (action === "Guide") dest("Guide");
        if (action === "AllChannels" || action === "ClearFilters") {
            setSearch("");
            setFavorites(false);
        }
    }
    return (
        <section className="live-tv">
            <h1>{tr("Live TV")}</h1>
            {permitted && (
                <nav
                    aria-label={tr("Live TV sections")}
                    className="catalog-tabs"
                >
                    {(
                        [
                            // Not shown: internal tab id.
                            "Channels",
                            // Not shown: internal tab id.
                            "Guide",
                            // Not shown: internal tab id.
                            "Recordings",
                            // Not shown: internal tab id.
                            "Schedules",
                        ] as Tab[]
                    ).map((t) => (
                        <button
                            key={t}
                            aria-current={tab === t ? "page" : undefined}
                            onClick={() => {
                                if (t !== tab) dest(t);
                            }}
                        >
                            {tabLabel(t)}
                        </button>
                    ))}
                </nav>
            )}
            {reading && (
                <p role="status" className="sr-only">
                    {updatingLabel(tab)}
                </p>
            )}
            {failure && !empty && (
                <div role="status">
                    <p>{failure}</p>
                    <button onClick={() => setReload((n) => n + 1)}>
                        {tr("Retry Live TV")}
                    </button>
                </div>
            )}
            {empty && (
                <section className="live-empty" aria-live="polite">
                    <h2>{empty.title}</h2>
                    <p>{empty.body}</p>
                    {empty.action !== "Back" && (
                        <button onClick={() => recover(empty.action)}>
                            {empty.label}
                        </button>
                    )}
                </section>
            )}
            {permitted && (
                <>
                    <h2 className="sr-only">{tabLabel(tab)}</h2>
                    {(tab === "Guide" || tab === "Channels") && (
                        <>
                            <div className="live-tools">
                                <label>
                                    <span className="sr-only">
                                        {tr("Find a channel")}
                                    </span>
                                    <input
                                        type="search"
                                        placeholder={tr("Find a channel")}
                                        value={search}
                                        onChange={(e) =>
                                            setSearch(e.target.value)
                                        }
                                    />
                                </label>
                                <button
                                    aria-pressed={favorites}
                                    onClick={() => setFavorites(!favorites)}
                                >
                                    {tr("Favorite channels")}
                                </button>
                            </div>
                            {tab === "Guide" && (
                                <div className="live-tools">
                                    <button
                                        onClick={() =>
                                            changeWindow(hour - guideDuration)
                                        }
                                    >
                                        {
                                            // For translators: shifts the TV guide window back in time.
                                            tr("Earlier")
                                        }
                                    </button>
                                    <button
                                        disabled={
                                            !nowEnabled(
                                                input !== "touch",
                                                !reading,
                                                hour === startWindow(now) &&
                                                    !scrolledGuide,
                                            )
                                        }
                                        onClick={() => {
                                            changeWindow(
                                                startWindow(Date.now()),
                                            );
                                            setFocusRequest((n) => n + 1);
                                        }}
                                    >
                                        {trIn("the TV guide", "Now")}
                                    </button>
                                    <button
                                        onClick={() =>
                                            changeWindow(hour + guideDuration)
                                        }
                                    >
                                        {
                                            // For translators: shifts the TV guide window forward in time.
                                            tr("Later")
                                        }
                                    </button>
                                    <GuideDay
                                        start={hour}
                                        now={now}
                                        change={changeWindow}
                                    />
                                    <strong>
                                        {Words.given(
                                            new Date(hour).toLocaleDateString(
                                                Words.locale,
                                            ),
                                        )}{" "}
                                        · {time(new Date(hour).toISOString())} –{" "}
                                        {time(
                                            new Date(
                                                hour + guideDuration,
                                            ).toISOString(),
                                        )}
                                    </strong>
                                </div>
                            )}
                            {updated != null && (
                                <p className="live-fresh">
                                    {freshnessLabel(updated, !!failure)}
                                </p>
                            )}
                            {guideReference(updated, !!failure, now) && (
                                <p role="status">
                                    {guideReference(updated, !!failure, now)}{" "}
                                    <button
                                        onClick={() => setReload((n) => n + 1)}
                                    >
                                        {tr("Refresh guide")}
                                    </button>
                                </p>
                            )}
                            {tab === "Guide" ? (
                                <LiveGuideGrid
                                    channels={filtered}
                                    programs={data.programs}
                                    start={hour}
                                    now={now}
                                    unavailable={!!failure}
                                    reading={reading}
                                    onScrollTime={setScrolledGuide}
                                    focusRequest={focusRequest}
                                    tune={tune}
                                    inspect={inspect}
                                />
                            ) : (
                                <div className="live-channels">
                                    {filtered.map((c) => {
                                        const shows = data.programs.filter(
                                            (p) => p.ChannelId === c.Id,
                                        );
                                        const current =
                                            shows.find((p) => onAir(p, now)) ??
                                            (c.CurrentProgram &&
                                            onAir(c.CurrentProgram, now)
                                                ? c.CurrentProgram
                                                : undefined);
                                        const next = shows.find(
                                            (p) =>
                                                Date.parse(p.StartDate ?? "") >
                                                now,
                                        );
                                        return (
                                            <article key={c.Id}>
                                                <button
                                                    className="live-card"
                                                    data-live-channel={c.Id}
                                                    onClick={() => tune(c)}
                                                    aria-label={tr(
                                                        "Watch {channel}",
                                                        { channel: c.Name },
                                                    )}
                                                >
                                                    <LiveArt
                                                        client={client}
                                                        channel={c}
                                                        program={current}
                                                    />
                                                    {current && (
                                                        <i
                                                            className="live-gone"
                                                            style={{
                                                                width: gone(
                                                                    current,
                                                                    now,
                                                                ),
                                                            }}
                                                        />
                                                    )}
                                                </button>
                                                <div className="live-facts">
                                                    {policy.EnableUserPreferenceAccess !==
                                                        false && (
                                                        <button
                                                            className="live-star"
                                                            aria-pressed={
                                                                !!c.UserData
                                                                    ?.IsFavorite
                                                            }
                                                            aria-label={
                                                                (c.UserData
                                                                    ?.IsFavorite
                                                                    ? tr(
                                                                          "Remove favorite",
                                                                      )
                                                                    : tr(
                                                                          "Add favorite",
                                                                      )) +
                                                                " · " +
                                                                c.Name
                                                            }
                                                            onClick={() =>
                                                                void star(c)
                                                            }
                                                        >
                                                            <Icon name="star" />
                                                        </button>
                                                    )}
                                                    {current ? (
                                                        <button
                                                            className="live-name"
                                                            aria-label={guidePreview(
                                                                current,
                                                                c.Name,
                                                                now,
                                                            )}
                                                            onClick={(event) =>
                                                                inspect(
                                                                    current,
                                                                    event.currentTarget,
                                                                )
                                                            }
                                                        >
                                                            {current.Name}
                                                        </button>
                                                    ) : (
                                                        <p className="live-name">
                                                            {channelIdle(
                                                                !!failure,
                                                                shows.length >
                                                                    0,
                                                            )}
                                                        </p>
                                                    )}
                                                    <p className="live-on">
                                                        {[
                                                            c.ChannelNumber,
                                                            c.Name,
                                                        ]
                                                            .filter(Boolean)
                                                            .join(" · ")}
                                                    </p>
                                                    {next && (
                                                        <button
                                                            className="live-next"
                                                            onClick={(event) =>
                                                                inspect(
                                                                    next,
                                                                    event.currentTarget,
                                                                )
                                                            }
                                                        >
                                                            {
                                                                // For translators: introduces the next show on a channel: "Next · 8:00 PM · News".
                                                                tr("Next")
                                                            }{" "}
                                                            ·{" "}
                                                            {time(
                                                                next.StartDate,
                                                            )}{" "}
                                                            · {next.Name}
                                                        </button>
                                                    )}
                                                </div>
                                            </article>
                                        );
                                    })}
                                </div>
                            )}
                        </>
                    )}
                    {tab === "Recordings" && (
                        <>
                            <div className="live-recordings">
                                {data.recordings.map((item) => (
                                    <DvrRecordingActions
                                        key={item.Id}
                                        api={api}
                                        recording={item}
                                        policy={policy}
                                        now={now}
                                        openRecording={openRecording}
                                        onSaved={onDvrSaved}
                                    />
                                ))}
                            </div>
                        </>
                    )}
                    {tab === "Schedules" && policy.EnableLiveTvManagement && (
                        <>
                            {scheduleGroups.map((group) => {
                                const rules = data.rules.filter(
                                    (r) =>
                                        (r.series
                                            ? // Not shown: internal schedule group name.
                                              "Series rules"
                                            : scheduleGroup(
                                                  r.schedule,
                                                  now,
                                              )) === group,
                                );
                                return rules.length ? (
                                    <section key={group}>
                                        <h3>{scheduleGroupLabel(group)}</h3>
                                        {rules.map((rule) => (
                                            <DvrScheduleActions
                                                key={scheduleKey(rule)}
                                                api={api}
                                                schedule={rule.schedule}
                                                series={rule.series}
                                                policy={policy}
                                                now={now}
                                                onSaved={onDvrSaved}
                                            />
                                        ))}
                                    </section>
                                ) : null;
                            })}
                        </>
                    )}
                </>
            )}
            {dialogOpen && (
                <dialog
                    ref={dialog}
                    onCancel={(e) => {
                        e.preventDefault();
                        dismiss();
                    }}
                    aria-labelledby="live-dialog-title"
                >
                    <h2 id="live-dialog-title">{program?.Name}</h2>
                    {program && (
                        <>
                            {programLines(
                                program.ChannelName ||
                                    data.channels.find(
                                        (c) => c.Id === program.ChannelId,
                                    )?.Name,
                                relativeAiring(
                                    timeRange(
                                        program.StartDate,
                                        program.EndDate,
                                        now,
                                    ),
                                    program.StartDate,
                                    program.EndDate,
                                    now,
                                ),
                                programEpisode(
                                    program.SeasonNumber,
                                    program.EpisodeNumber,
                                ),
                                program.EpisodeTitle,
                                matchMedia(
                                    // Not shown: CSS media query.
                                    "(pointer:coarse) and (min-width: 1000px)",
                                ).matches,
                            ).map((line, i) => (
                                <p key={i}>{line}</p>
                            ))}
                            {isScheduled(program.TimerId) && (
                                <p>{tr("Recording scheduled")}</p>
                            )}
                            <p>{program.Overview}</p>
                            {onAir(program, now) &&
                                guideActionAllowed(
                                    guideAge,
                                    ids,
                                    program,
                                    now,
                                ) && (
                                    <button
                                        onClick={() => {
                                            const c = data.channels.find(
                                                (c) =>
                                                    c.Id === program.ChannelId,
                                            );
                                            if (c) tune(c);
                                        }}
                                    >
                                        {tr("Watch channel")}
                                    </button>
                                )}
                            {policy.EnableLiveTvManagement ? (
                                !isScheduled(program.TimerId) && (
                                    <DvrProgramActions
                                        api={api}
                                        program={program}
                                        onSaved={onDvrSaved}
                                        canSubmit={
                                            programTimeState(
                                                program.EndDate,
                                                now,
                                            ).creationAvailable &&
                                            guideActionAllowed(
                                                guideAge,
                                                ids,
                                                program,
                                                now,
                                            )
                                        }
                                    />
                                )
                            ) : (
                                <p>
                                    {tr(
                                        "Recording is unavailable for this viewer.",
                                    )}
                                </p>
                            )}
                        </>
                    )}
                    {notice && <p role="status">{notice}</p>}
                    <button onClick={dismiss}>{tr("Back")}</button>
                </dialog>
            )}
            {!dialogOpen && notice && <p role="status">{notice}</p>}
        </section>
    );
}
