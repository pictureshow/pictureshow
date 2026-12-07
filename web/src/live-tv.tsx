/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useMemo, useRef, useState } from "react";
import { ClientError, type Item, type Jellyfin } from "@pictureshow/core";
import {
    LiveTv,
    recordingStatus,
    type Policy,
    type Schedule,
} from "../core/src/live-tv";
import {
    onAir,
    guidePreview,
    refreshDue,
    guideActionAllowed,
    type Channel,
    type Program,
} from "../core/src/live-guide";
import { LivePlayback } from "./live-playback";
import "./live-tv.css";
type Tab = "Channels" | "Guide" | "Recordings" | "Schedules";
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
const time = (stamp?: string) =>
    stamp && Number.isFinite(Date.parse(stamp))
        ? new Date(stamp).toLocaleTimeString(undefined, {
              hour: "numeric",
              minute: "2-digit",
          })
        : "";
const startOfHour = () => {
    const d = new Date();
    d.setMinutes(0, 0, 0);
    return +d;
};
export function LiveTelevision({
    client,
    openRecording,
    onError,
}: {
    client: Jellyfin;
    openRecording: (item: Item) => void;
    onError: (e: unknown) => void;
}) {
    const api = useMemo(() => new LiveTv(client), [client]);
    const [tab, setTab] = useState<Tab>("Channels"),
        [hour, setHour] = useState(startOfHour),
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
                const [one, series] = await Promise.all([
                    api.schedules(false),
                    api.schedules(true),
                ]);
                listing.rules = [
                    ...one.map((schedule) => ({ schedule, series: false })),
                    ...series.map((schedule) => ({ schedule, series: true })),
                ].sort((a, b) =>
                    (a.schedule.StartDate ?? "").localeCompare(
                        b.schedule.StartDate ?? "",
                    ),
                );
            } else {
                listing.channels = await api.channels();
                if (current) {
                    setData((d) => ({ ...d, channels: listing.channels }));
                }
                if (listing.channels.length)
                    listing.programs = await api.guide(
                        listing.channels.map((c) => c.Id),
                        new Date(hour).toISOString(),
                        new Date(hour + 2 * 3600000).toISOString(),
                    );
            }
            if (current) {
                setData(listing);
                const receivedAt = Date.now();
                setUpdated(receivedAt);
                setNow(receivedAt);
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
    const inspect = (p: Program) => {
        opener.current = document.activeElement as HTMLElement;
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
    function dest(t: Tab) {
        setTab(t);
        setData(blank());
        setUpdated(null);
        setNotice("");
        setFailure("");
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
            {failure && (
                <div role="status">
                    <p>{failure}</p>
                    <button onClick={() => setReload((n) => n + 1)}>
                        Retry Live TV
                    </button>
                </div>
            )}
            {availability === "denied" && (
                <>
                    <h2>Live TV access is off</h2>
                    <p>
                        Ask the server administrator to enable Live TV for this
                        viewer.
                    </p>
                </>
            )}
            {availability === "no-tuner" && (
                <>
                    <h2>No tuner available</h2>
                    <p>
                        Ask the server administrator to check the tuners in the
                        Jellyfin Live TV dashboard.
                    </p>
                </>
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
                                            setHour((h) => h - 2 * 3600000)
                                        }
                                    >
                                        Earlier
                                    </button>
                                    <button
                                        onClick={() => setHour(startOfHour())}
                                    >
                                        Now
                                    </button>
                                    <button
                                        onClick={() =>
                                            setHour((h) => h + 2 * 3600000)
                                        }
                                    >
                                        Later
                                    </button>
                                    <strong>
                                        {new Date(hour).toLocaleDateString()} ·{" "}
                                        {time(new Date(hour).toISOString())} –{" "}
                                        {time(
                                            new Date(
                                                hour + 2 * 3600000,
                                            ).toISOString(),
                                        )}
                                    </strong>
                                </div>
                            )}
                            {!reading && !failure && !filtered.length && (
                                <p>
                                    {data.channels.length
                                        ? "No channels match."
                                        : "Your server returned no channels for this viewer."}
                                </p>
                            )}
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
                                            Date.parse(p.StartDate ?? "") > now,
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
                                            {tab === "Guide" ? (
                                                <div className="airings">
                                                    {shows.length ? (
                                                        shows.map((p) => (
                                                            <button
                                                                key={p.Id}
                                                                onClick={() =>
                                                                    inspect(p)
                                                                }
                                                            >
                                                                <small>
                                                                    {time(
                                                                        p.StartDate,
                                                                    )}{" "}
                                                                    –{" "}
                                                                    {time(
                                                                        p.EndDate,
                                                                    )}
                                                                </small>
                                                                {p.Name}
                                                            </button>
                                                        ))
                                                    ) : (
                                                        <p>
                                                            No guide listings
                                                            for this time.
                                                        </p>
                                                    )}
                                                </div>
                                            ) : (
                                                <div>
                                                    {current ? (
                                                        <button
                                                            onClick={() =>
                                                                inspect(current)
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
                                                            No current listing
                                                        </p>
                                                    )}
                                                    {next && (
                                                        <button
                                                            onClick={() =>
                                                                inspect(next)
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
                                            )}
                                        </article>
                                    );
                                })}
                            </div>
                        </>
                    )}
                    {tab === "Recordings" && (
                        <>
                            {!reading &&
                                !failure &&
                                !data.recordings.length && (
                                    <p>
                                        No recordings on this server for this
                                        viewer.
                                    </p>
                                )}
                            {data.recordings.map((i) => (
                                <button
                                    key={i.Id}
                                    onClick={() => openRecording(i)}
                                >
                                    {i.Name}
                                </button>
                            ))}
                        </>
                    )}
                    {tab === "Schedules" && (
                        <>
                            {!reading && !failure && !data.rules.length && (
                                <p>No scheduled recordings.</p>
                            )}
                            {data.rules.map(({ schedule: s, series }) => (
                                <article key={String(series) + s.Id}>
                                    <h3>{s.Name || "Scheduled recording"}</h3>
                                    <p>
                                        {series
                                            ? "Series recording"
                                            : "Single recording"}{" "}
                                        · {s.ChannelName} {time(s.StartDate)} ·{" "}
                                        {recordingStatus(s.Status ?? "Unknown")}
                                    </p>
                                    {policy.EnableLiveTvManagement &&
                                        s.Id &&
                                        s.Status !== "Cancelled" && (
                                            <button
                                                onClick={() => {
                                                    opener.current =
                                                        document.activeElement as HTMLElement;
                                                    setCancel({
                                                        schedule: s,
                                                        series,
                                                    });
                                                    setNotice("");
                                                }}
                                            >
                                                Cancel recording
                                            </button>
                                        )}
                                </article>
                            ))}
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
                            <p>
                                {time(program.StartDate)} –{" "}
                                {time(program.EndDate)} ·{" "}
                                {program.ChannelName ||
                                    data.channels.find(
                                        (c) => c.Id === program.ChannelId,
                                    )?.Name}
                            </p>
                            <p>{program.Overview}</p>
                            {onAir(program, now) && (
                                <button
                                    onClick={() => {
                                        const c = data.channels.find(
                                            (c) => c.Id === program.ChannelId,
                                        );
                                        if (c) tune(c);
                                    }}
                                >
                                    Watch channel
                                </button>
                            )}
                            {policy.EnableLiveTvManagement ? (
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
