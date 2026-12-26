/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    useEffect,
    useLayoutEffect,
    useMemo,
    useRef,
    useState,
    type CSSProperties,
} from "react";
import { tr, Words } from "@pictureshow/core";
import type { Channel, Program } from "../core/src/live-guide";
import { Icon } from "./icons";
import {
    compactGuide,
    revealDistance,
    viewportFocus,
    isScheduled,
    channelIdle,
    guideCells,
    guideClock,
    guideColumn,
    guideDuration,
    guideLane,
    guideRuler,
    guideTextFits,
    nowFocus,
    rulerVisible,
    slotDuration,
    startWindow,
    textWindow,
    tickX,
} from "../core/src/live-presentation";

export function LiveGuideGrid({
    channels,
    programs,
    start,
    now,
    unavailable,
    reading,
    focusRequest,
    tune,
    inspect,
    onScrollTime,
}: {
    channels: Channel[];
    programs: Program[];
    start: number;
    now: number;
    unavailable: boolean;
    reading: boolean;
    focusRequest: number;
    tune: (c: Channel) => void;
    inspect: (p: Program, trigger: HTMLElement) => void;
    onScrollTime: (scrolled: boolean) => void;
}) {
    const viewport = useRef<HTMLDivElement>(null),
        selectedChannel = useRef<string | null>(null),
        consumed = useRef(focusRequest);
    const [linear, setLinear] = useState(false),
        [scroll, setScroll] = useState(0),
        [size, setSize] = useState({
            width: 900,
            scale: 1,
            tv: false,
            compact: false,
        });
    useLayoutEffect(() => {
        const el = viewport.current;
        if (!el) return;
        const resize = () => {
            const tv = matchMedia(
                // Not shown: CSS media query.
                "(pointer:coarse) and (min-width: 1000px)",
            ).matches;
            setSize({
                width: el.clientWidth,
                scale:
                    parseFloat(
                        getComputedStyle(document.documentElement).fontSize,
                    ) / 16,
                tv,
                compact: compactGuide(innerHeight, tv),
            });
        };
        const observer = new ResizeObserver(resize);
        observer.observe(el);
        resize();
        return () => observer.disconnect();
    }, []);
    const rows = useMemo(
        () =>
            programs.map((p) => ({
                id: p.Id,
                channel: p.ChannelId,
                start: Date.parse(p.StartDate ?? ""),
                end: Date.parse(p.EndDate ?? ""),
            })),
        [programs],
    );
    const byId = useMemo(
        () => new Map(programs.map((p) => [p.Id, p])),
        [programs],
    );
    const cellsByChannel = useMemo(() => {
        const grouped = new Map<string, typeof rows>();
        for (const row of rows) {
            const found = grouped.get(row.channel);
            if (found) found.push(row);
            else grouped.set(row.channel, [row]);
        }
        return new Map(
            Array.from(grouped, ([id, airings]) => [
                id,
                guideCells(airings, start, start + guideDuration),
            ]),
        );
    }, [rows, start]);
    const rangeById = useMemo(
        () =>
            new Map(
                programs.map((p) => [
                    p.Id,
                    guideClock(Date.parse(p.StartDate ?? "")) +
                        " – " +
                        guideClock(Date.parse(p.EndDate ?? "")),
                ]),
            ),
        [programs],
    );
    useEffect(() => {
        if (!focusRequest || consumed.current === focusRequest || reading)
            return;
        const key = nowFocus(
            channels.map((c) => c.Id),
            rows,
            selectedChannel.current,
            start,
            now,
        );
        if (!key) return;
        const target = viewport.current?.querySelector<HTMLElement>(
            '[data-live-key="' + CSS.escape(key) + '"]',
        );
        if (target) {
            target.focus();
            consumed.current = focusRequest;
        }
    }, [focusRequest, reading, channels, rows, start, now]);
    const labelWidth = guideColumn(size.tv, size.width, size.scale),
        visible = size.width - labelWidth,
        laneHeight = guideLane(size.tv, size.scale),
        totalWidth = tickX(guideDuration / slotDuration);
    return (
        <>
            {!reading &&
                !unavailable &&
                channels.length > 0 &&
                !rows.length && <p>{tr("No guide listings for this time.")}</p>}
            <button
                aria-pressed={linear}
                onClick={() => {
                    setLinear(!linear);
                    setScroll(0);
                    onScrollTime(false);
                    if (viewport.current) viewport.current.scrollLeft = 0;
                }}
            >
                {tr("List view")}
            </button>
            <div
                className={linear ? "live-guide-list" : "live-guide-scroll"}
                ref={viewport}
                onScroll={(e) => {
                    setScroll(e.currentTarget.scrollLeft);
                    onScrollTime(e.currentTarget.scrollLeft > 0);
                }}
                onKeyDown={(event) => {
                    if (
                        linear ||
                        ![
                            "ArrowLeft",
                            "ArrowRight",
                            "ArrowUp",
                            "ArrowDown",
                        ].includes(event.key)
                    )
                        return;
                    const button = (
                        event.target as HTMLElement
                    ).closest<HTMLButtonElement>("[data-live-key]");
                    const row =
                        button?.closest<HTMLElement>("[data-channel-row]");
                    if (!row || !button) return;
                    const id = row.dataset.channelRow!,
                        index = channels.findIndex((c) => c.Id === id);
                    const key = button.dataset.liveKey!,
                        programKey = key.startsWith("p:") ? key.slice(2) : null;
                    let target: string | undefined;
                    if (
                        event.key === "ArrowLeft" ||
                        event.key === "ArrowRight"
                    ) {
                        const keys = [
                            "c:" + id,
                            ...(cellsByChannel.get(id) ?? []).map(
                                (c) => "p:" + c.id,
                            ),
                        ];
                        target =
                            keys[
                                keys.indexOf(key) +
                                    (event.key === "ArrowRight" ? 1 : -1)
                            ];
                    } else {
                        const channel =
                            channels[
                                index + (event.key === "ArrowDown" ? 1 : -1)
                            ];
                        if (channel) {
                            const cells = cellsByChannel.get(channel.Id) ?? [];
                            const source = (cellsByChannel.get(id) ?? []).find(
                                (c) => c.id === programKey,
                            );
                            const x = source
                                ? Math.max(
                                      scroll,
                                      ((source.start - start) / guideDuration) *
                                          totalWidth,
                                  )
                                : scroll;
                            const candidate =
                                source &&
                                viewportFocus(
                                    cells.map((c) => ({
                                        id: c.id,
                                        x:
                                            ((c.start - start) /
                                                guideDuration) *
                                            totalWidth,
                                        width:
                                            ((c.end - c.start) /
                                                guideDuration) *
                                            totalWidth,
                                        lane: c.lane,
                                    })),
                                    null,
                                    x,
                                    Math.max(1, visible),
                                );
                            target = candidate
                                ? "p:" + candidate
                                : "c:" + channel.Id;
                        }
                    }
                    const next =
                        target &&
                        viewport.current?.querySelector<HTMLElement>(
                            '[data-live-key="' + CSS.escape(target) + '"]',
                        );
                    if (next) {
                        event.preventDefault();
                        next.focus({ preventScroll: true });
                        next.scrollIntoView({
                            block: "nearest",
                            inline: "nearest",
                        });
                    }
                }}
                style={
                    {
                        "--channel-width": labelWidth + "px",
                        "--timeline-width": totalWidth + "px",
                    } as CSSProperties
                }
            >
                {!linear && (
                    <div
                        // Not shown: CSS class names.
                        className="guide-grid-row guide-ruler"
                        aria-hidden="true"
                        style={{
                            height: guideRuler(
                                size.tv,
                                size.scale,
                                size.compact,
                            ),
                        }}
                    >
                        <span className="guide-channel">{tr("Channel")}</span>
                        <div className="guide-track">
                            {Array.from(
                                { length: guideDuration / slotDuration },
                                (_, i) => (
                                    <span
                                        key={i}
                                        style={{
                                            left: tickX(i) + 8,
                                            visibility: rulerVisible(
                                                tickX(i) + 8,
                                                80,
                                                scroll,
                                                visible,
                                            )
                                                ? "visible"
                                                : "hidden",
                                        }}
                                    >
                                        {guideClock(start + i * slotDuration)}
                                    </span>
                                ),
                            )}
                        </div>
                    </div>
                )}
                {channels.map((c) => {
                    const cells = cellsByChannel.get(c.Id) ?? [];
                    return (
                        <div
                            key={c.Id}
                            data-channel-row={c.Id}
                            className={
                                linear ? "guide-linear-row" : "guide-grid-row"
                            }
                            onFocus={() => {
                                selectedChannel.current = "c:" + c.Id;
                            }}
                        >
                            <div className="guide-channel">
                                <button
                                    data-live-key={"c:" + c.Id}
                                    data-live-channel={c.Id}
                                    aria-label={tr("Watch {channel}", {
                                        channel: c.Name,
                                    })}
                                    aria-description={
                                        c.UserData?.IsFavorite
                                            ? tr("Favorite")
                                            : undefined
                                    }
                                    onClick={() => tune(c)}
                                >
                                    {c.ChannelNumber && (
                                        <small>{c.ChannelNumber} </small>
                                    )}
                                    {c.Name}
                                    {c.UserData?.IsFavorite && (
                                        <Icon
                                            name="star"
                                            className="guide-star"
                                        />
                                    )}
                                </button>
                            </div>
                            <div
                                className={
                                    linear
                                        ? "guide-linear-track"
                                        : "guide-track"
                                }
                                style={
                                    linear
                                        ? undefined
                                        : {
                                              height:
                                                  (1 +
                                                      Math.max(
                                                          0,
                                                          ...cells.map(
                                                              (p) => p.lane,
                                                          ),
                                                      )) *
                                                  laneHeight,
                                          }
                                }
                            >
                                {!cells.length && (
                                    <span className="guide-idle">
                                        {channelIdle(unavailable, false)}
                                    </span>
                                )}
                                {!linear &&
                                    now >= start &&
                                    now < start + guideDuration && (
                                        <i
                                            className="guide-playhead"
                                            aria-hidden="true"
                                            style={{
                                                left:
                                                    ((now - start) /
                                                        guideDuration) *
                                                    totalWidth,
                                            }}
                                        />
                                    )}
                                {cells.map((cell) => {
                                    const p = byId.get(cell.id)!;
                                    const range = rangeById.get(cell.id)!;
                                    const x =
                                            ((cell.start - start) /
                                                guideDuration) *
                                            totalWidth,
                                        width =
                                            ((cell.end - cell.start) /
                                                guideDuration) *
                                            totalWidth;
                                    const text = textWindow(
                                            x,
                                            width,
                                            scroll,
                                            visible,
                                        ),
                                        current =
                                            cell.start <= now && now < cell.end;
                                    return (
                                        <button
                                            key={p.Id}
                                            data-live-key={"p:" + p.Id}
                                            onFocus={() => {
                                                const el = viewport.current;
                                                if (el && !linear)
                                                    el.scrollLeft +=
                                                        revealDistance(
                                                            x - el.scrollLeft,
                                                            width,
                                                            visible,
                                                        );
                                            }}
                                            className="guide-program"
                                            aria-current={
                                                current ? "time" : undefined
                                            }
                                            aria-label={
                                                p.Name +
                                                " · " +
                                                range +
                                                (isScheduled(p.TimerId)
                                                    ? " · " +
                                                      tr("Recording scheduled")
                                                    : "")
                                            }
                                            title={p.Name + " · " + range}
                                            style={
                                                linear
                                                    ? undefined
                                                    : {
                                                          left: x,
                                                          width: Math.max(
                                                              1,
                                                              width - 2,
                                                          ),
                                                          top:
                                                              cell.lane *
                                                              laneHeight,
                                                          height:
                                                              laneHeight - 3,
                                                      }
                                            }
                                            onClick={(e) =>
                                                inspect(p, e.currentTarget)
                                            }
                                        >
                                            <span
                                                style={
                                                    linear
                                                        ? undefined
                                                        : {
                                                              marginLeft:
                                                                  text.inset,
                                                              maxWidth:
                                                                  text.width,
                                                          }
                                                }
                                            >
                                                <small>{range}</small>
                                                {isScheduled(p.TimerId)
                                                    ? "● "
                                                    : ""}
                                                {linear || guideTextFits(width)
                                                    ? p.Name
                                                    : "…"}
                                            </span>
                                        </button>
                                    );
                                })}
                            </div>
                        </div>
                    );
                })}
            </div>
        </>
    );
}

export function GuideDay({
    start,
    now,
    change,
}: {
    start: number;
    now: number;
    change: (stamp: number) => void;
}) {
    const selected = new Date(start).toDateString();
    const days = Array.from({ length: 7 }, (_, offset) => {
        const date = new Date(now);
        date.setDate(date.getDate() + offset);
        date.setHours(0, 0, 0, 0);
        return {
            id: date.toDateString(),
            stamp: offset === 0 ? startWindow(now) : +date,
            label:
                offset === 0
                    ? tr("Today")
                    : offset === 1
                      ? tr("Tomorrow")
                      : Words.given(
                            date.toLocaleDateString(Words.locale, {
                                weekday: "short",
                                month: "short",
                                day: "numeric",
                            }),
                        ),
        };
    });
    if (!days.some((day) => day.id === selected)) {
        days.push({
            id: selected,
            stamp: start,
            label: Words.given(
                new Date(start).toLocaleDateString(Words.locale),
            ),
        });
    }
    return (
        <label>
            <span className="sr-only">{tr("Guide day")}</span>

            <select
                value={selected}
                onChange={(e) => {
                    const day = days.find((day) => day.id === e.target.value);
                    if (day) change(day.stamp);
                }}
            >
                {days.map((day) => (
                    <option key={day.id} value={day.id}>
                        {day.label}
                    </option>
                ))}
            </select>
        </label>
    );
}
