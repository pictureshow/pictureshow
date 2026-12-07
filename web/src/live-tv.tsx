/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useMemo, useRef, useState } from "react";
import { ClientError, type Item, type Jellyfin } from "@pictureshow/core";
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
    recordingMetadata,
    scheduleGroup,
    scheduleGroups,
    scheduleKey,
    scheduleStatus,
    scheduleDays,
    schedulePriority,
    startWindow,
    timeRange,
    programTimeState,
} from "../core/src/live-presentation";
import {
    liveEmpty,
    type LiveTab as Tab,
    type recoveryActions,
} from "../core/src/live-empty";
import { LivePlayback } from "./live-playback";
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
        [channel, setChannel] = useState<Channel | null>(null),
        [cancel, setCancel] = useState<Rule | null>(null);
    const [busy, setBusy] = useState(false),
        [notice, setNotice] = useState(""),
        [now, setNow] = useState(Date.now);
    const active = useRef(true),
        write = useRef(false),
        errors = useRef(onError),
        opener = useRef<HTMLElement | null>(null),
        dialog = useRef<HTMLDialogElement>(null);
    errors.current = onError;
    useEffect(() => {
        active.current = true;
        return () => {
            active.current = false;
        };
    }, []);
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
                        : "Could not refresh Live TV.",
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
    const dialogOpen = !!program || !!cancel;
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
        setCancel(null);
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
    async function mutate(op: () => Promise<string | void>) {
        if (write.current) return;
        write.current = true;
        setBusy(true);
        setNotice("");
        try {
            const msg = await op();
            if (active.current) {
                dismiss();
                setNotice(msg || "Schedule cancelled.");
                setReload((n) => n + 1);
            }
        } catch (e) {
            if (active.current)
                setNotice(
                    e instanceof Error
                        ? e.message
                        : "Could not confirm this change. Refresh Schedules.",
                );
        } finally {
            write.current = false;
            if (active.current) setBusy(false);
        }
    }
    if (channel)
        return (
            <LivePlayback
                client={client}
                channel={channel}
                onBack={() => {
                    setChannel(null);
                    requestAnimationFrame(() =>
                        document
                            .querySelector<HTMLElement>(
                                '[data-live-channel="' +
                                    CSS.escape(channel.Id) +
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
        if (action === "Channels") dest("Channels");
        if (action === "Guide") dest("Guide");
        if (action === "AllChannels" || action === "ClearFilters") {
            setSearch("");
            setFavorites(false);
        }
    }
    return (
        <section className="live-tv">
            <h1>Live TV</h1>
            {permitted && (
                <nav aria-label="Live TV sections">
                    {(
                        [
                            "Channels",
                            "Guide",
                            "Recordings",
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
                            {t}
                        </button>
                    ))}
                </nav>
            )}
            {reading && <p role="status">Updating {tab.toLowerCase()}…</p>}
            {failure && !empty && (
                <div role="status">
                    <p>{failure}</p>
                    <button onClick={() => setReload((n) => n + 1)}>
                        Retry Live TV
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
                    <h2>{tab}</h2>
                    {(tab === "Guide" || tab === "Channels") && (
                        <>
                            <div className="live-tools">
                                <label>
                                    Find a channel{" "}
                                    <input
                                        type="search"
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
                                    Favorite channels
                                </button>
                            </div>
                            {tab === "Guide" && (
                                <div className="live-tools">
                                    <button
                                        onClick={() =>
                                            changeWindow(hour - guideDuration)
                                        }
                                    >
                                        Earlier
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
                                        Now
                                    </button>
                                    <button
                                        onClick={() =>
                                            changeWindow(hour + guideDuration)
                                        }
                                    >
                                        Later
                                    </button>
                                    <GuideDay
                                        start={hour}
                                        now={now}
                                        change={changeWindow}
                                    />
                                    <strong>
                                        {new Date(hour).toLocaleDateString()} ·{" "}
                                        {time(new Date(hour).toISOString())} –{" "}
                                        {time(
                                            new Date(
                                                hour + guideDuration,
                                            ).toISOString(),
                                        )}
                                    </strong>
                                </div>
                            )}
                            {updated != null && (
                                <p>{freshnessLabel(updated, !!failure)}</p>
                            )}
                            {guideReference(updated, !!failure, now) && (
                                <p role="status">
                                    {guideReference(updated, !!failure, now)}{" "}
                                    <button
                                        onClick={() => setReload((n) => n + 1)}
                                    >
                                        Refresh guide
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
                                                <div>
                                                    <button
                                                        data-live-channel={c.Id}
                                                        onClick={() => tune(c)}
                                                        aria-label={
                                                            "Watch " + c.Name
                                                        }
                                                    >
                                                        {c.ChannelNumber && (
                                                            <small>
                                                                {
                                                                    c.ChannelNumber
                                                                }{" "}
                                                            </small>
                                                        )}
                                                        {c.Name}
                                                    </button>
                                                </div>
                                                <div>
                                                    {current ? (
                                                        <button
                                                            onClick={(event) =>
                                                                inspect(
                                                                    current,
                                                                    event.currentTarget,
                                                                )
                                                            }
                                                        >
                                                            {guidePreview(
                                                                current,
                                                                c.Name,
                                                                now,
                                                            )}
                                                        </button>
                                                    ) : (
                                                        <p>
                                                            {channelIdle(
                                                                !!failure,
                                                                shows.length >
                                                                    0,
                                                            )}
                                                        </p>
                                                    )}
                                                    {next && (
                                                        <button
                                                            onClick={(event) =>
                                                                inspect(
                                                                    next,
                                                                    event.currentTarget,
                                                                )
                                                            }
                                                        >
                                                            Next ·{" "}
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
                                {data.recordings.map((i) => {
                                    const r = recordingMetadata(i, now);
                                    return (
                                        <button
                                            key={i.Id}
                                            onClick={() => openRecording(i)}
                                        >
                                            {i.SeriesName &&
                                                i.SeriesName !== r.title && (
                                                    <small>
                                                        {i.SeriesName}
                                                    </small>
                                                )}
                                            <strong>{r.title}</strong>
                                            {r.metadata && (
                                                <span>{r.metadata}</span>
                                            )}
                                            {r.progress !== null && (
                                                <progress
                                                    aria-label="Recording progress"
                                                    max={1}
                                                    value={r.progress}
                                                />
                                            )}
                                        </button>
                                    );
                                })}
                            </div>
                        </>
                    )}
                    {tab === "Schedules" && policy.EnableLiveTvManagement && (
                        <>
                            {scheduleGroups.map((group) => {
                                const rules = data.rules.filter(
                                    (r) =>
                                        (r.series
                                            ? "Series rules"
                                            : scheduleGroup(
                                                  r.schedule,
                                                  now,
                                              )) === group,
                                );
                                return rules.length ? (
                                    <section key={group}>
                                        <h3>{group}</h3>
                                        {rules.map(
                                            ({ schedule: s, series }) => (
                                                <article
                                                    key={scheduleKey({
                                                        schedule: s,
                                                        series,
                                                    })}
                                                >
                                                    <h4>
                                                        {s.Name ||
                                                            "Scheduled recording"}
                                                    </h4>
                                                    <p>
                                                        {series
                                                            ? "Series recording"
                                                            : "Single recording"}{" "}
                                                        ·{" "}
                                                        {[
                                                            s.ChannelName,
                                                            s.StartDate &&
                                                                timeRange(
                                                                    s.StartDate,
                                                                    s.EndDate,
                                                                    now,
                                                                ),
                                                            scheduleStatus(
                                                                s,
                                                                series,
                                                            ),
                                                            series &&
                                                                Array.isArray(
                                                                    s.Days,
                                                                ) &&
                                                                scheduleDays(
                                                                    s.Days,
                                                                ),
                                                            s.Priority !=
                                                                null &&
                                                                "Priority: " +
                                                                    schedulePriority(
                                                                        Number(
                                                                            s.Priority,
                                                                        ),
                                                                    ),
                                                        ]
                                                            .filter(Boolean)
                                                            .join(" · ")}
                                                    </p>
                                                    {policy.EnableLiveTvManagement &&
                                                        s.Id &&
                                                        s.Status !==
                                                            "Cancelled" && (
                                                            <button
                                                                onClick={(
                                                                    event,
                                                                ) => {
                                                                    opener.current =
                                                                        event.currentTarget;
                                                                    setCancel({
                                                                        schedule:
                                                                            s,
                                                                        series,
                                                                    });
                                                                    setNotice(
                                                                        "",
                                                                    );
                                                                }}
                                                            >
                                                                Cancel recording
                                                            </button>
                                                        )}
                                                </article>
                                            ),
                                        )}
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
                    <h2 id="live-dialog-title">
                        {program?.Name || "Cancel this recording?"}
                    </h2>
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
                                    "(pointer:coarse) and (min-width: 1000px)",
                                ).matches,
                            ).map((line) => (
                                <p key={line}>{line}</p>
                            ))}
                            {isScheduled(program.TimerId) && (
                                <p>Recording scheduled</p>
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
                                        Watch channel
                                    </button>
                                )}
                            {policy.EnableLiveTvManagement ? (
                                !isScheduled(program.TimerId) &&
                                programTimeState(program.EndDate, now)
                                    .creationAvailable &&
                                guideActionAllowed(
                                    guideAge,
                                    ids,
                                    program,
                                    now,
                                ) && (
                                    <>
                                        <button
                                            disabled={busy}
                                            onClick={() =>
                                                void mutate(() =>
                                                    api.create(program, false),
                                                )
                                            }
                                        >
                                            Record airing
                                        </button>
                                        {program.IsSeries && (
                                            <button
                                                disabled={busy}
                                                onClick={() =>
                                                    void mutate(() =>
                                                        api.create(
                                                            program,
                                                            true,
                                                        ),
                                                    )
                                                }
                                            >
                                                Record series
                                            </button>
                                        )}
                                    </>
                                )
                            ) : (
                                <p>Recording is unavailable for this viewer.</p>
                            )}
                        </>
                    )}
                    {cancel && (
                        <>
                            <p>
                                {cancel.schedule.Name} ·{" "}
                                {cancel.series
                                    ? "All airings in this series"
                                    : "This airing"}
                            </p>
                            <button
                                disabled={busy}
                                onClick={() =>
                                    void mutate(() =>
                                        api.cancel(
                                            cancel.schedule.Id!,
                                            cancel.series,
                                        ),
                                    )
                                }
                            >
                                Confirm cancellation
                            </button>
                        </>
                    )}
                    {notice && <p role="status">{notice}</p>}
                    <button onClick={dismiss}>Back</button>
                </dialog>
            )}
            {!dialogOpen && notice && <p role="status">{notice}</p>}
        </section>
    );
}
