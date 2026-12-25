/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useEffect, useRef, type ReactNode } from "react";
import { commas, sentences, tr, type Item } from "@pictureshow/core";
import {
    LiveTv,
    recordingStatus,
    type Policy,
    type Schedule,
} from "../core/src/live-tv";
import type { Program } from "../core/src/live-guide";
import {
    days,
    keepUntil,
    optionsFor,
    fieldLabels,
    editSchedule,
    mayDelete,
    getDvr,
    statusTone,
} from "../core/src/live-dvr";
import "./live-dvr.css";
import {
    recordingMetadata,
    canConfirm,
    reviewLabel,
    reviewSummary,
    effectiveChanges,
    scheduleStatus,
    schedulePriority,
    scheduleDays,
    timeRange,
    weekdayLabel,
    type Recording,
} from "../core/src/live-presentation";
import { spatialKey } from "./navigation";
type Props = { api: LiveTv; onSaved: (message: string) => void };
type Write = Awaited<ReturnType<ReturnType<typeof getDvr>["create"]>>;
const words = (s: string) =>
    s.replace(/([a-z])([A-Z])/g, "$1 $2").replace(/^./, (s) => s.toUpperCase());
function keepUntilLabel(value: string) {
    switch (value) {
        case "UntilDeleted":
            return tr("Until Deleted");
        case "UntilSpaceNeeded":
            return tr("Until Space Needed");
        case "UntilWatched":
            return tr("Until Watched");
        case "UntilDate":
            return tr("Until Date");
        default:
            return words(value);
    }
}
function facts(s: Schedule, now = Date.now()) {
    return [
        s.ChannelName,
        (s.StartDate || s.EndDate) && timeRange(s.StartDate, s.EndDate, now),
    ]
        .filter(Boolean)
        .join(" · ");
}
function useWrite(onSaved: Props["onSaved"]) {
    const [busy, setBusy] = useState(false),
        [error, setError] = useState("");
    const active = useRef(true),
        writing = useRef(false);
    useEffect(() => {
        active.current = true;
        return () => {
            active.current = false;
        };
    }, []);
    const submit = async (task: () => Promise<Write>) => {
        if (writing.current) return;
        writing.current = true;
        setBusy(true);
        setError("");
        try {
            const result = await task();
            if (!active.current) return;
            if (result.outcome === "ok") onSaved(result.message);
            else setError(result.message);
        } catch (e) {
            if (active.current)
                setError(
                    e instanceof Error
                        ? e.message
                        : tr("Could not confirm this change."),
                );
        } finally {
            writing.current = false;
            if (active.current) setBusy(false);
        }
    };
    return { busy, error, setError, submit };
}
function Dialog({
    title,
    close,
    cancelLabel,
    children,
}: {
    title: string;
    cancelLabel?: string;
    close: () => void;
    children: ReactNode;
}) {
    const ref = useRef<HTMLDialogElement>(null),
        titleId = React.useId();
    useEffect(() => {
        const opener = document.activeElement as HTMLElement,
            dialog = ref.current!;
        dialog.showModal();
        dialog.querySelector<HTMLButtonElement>("button")?.focus();
        return () => {
            dialog.close();
            if (opener?.isConnected) opener.focus();
        };
    }, []);
    return (
        <dialog
            className="dvr-dialog"
            ref={ref}
            aria-labelledby={titleId}
            onKeyDown={(event) => {
                if (!event.nativeEvent.repeat)
                    spatialKey(event.nativeEvent, close);
            }}
            onCancel={(e) => {
                e.preventDefault();
                close();
            }}
        >
            <h2 id={titleId}>{title}</h2>
            <button onClick={close}>{cancelLabel ?? tr("Cancel")}</button>
            {children}
        </dialog>
    );
}
function RecordingOptions({
    schedule,
    series,
    busy,
    existing = false,
    canSubmit = true,
    onConfirm,
    label,
}: {
    schedule: Schedule;
    series: boolean;
    busy: boolean;
    existing?: boolean;
    canSubmit?: boolean;
    onConfirm: (edits: Schedule) => void;
    label: string;
}) {
    const [edits, setEdits] = useState<Schedule>({}),
        [error, setError] = useState("");
    const keys = optionsFor(series),
        missing = keys.filter((k) => schedule[k] == null),
        current = { ...schedule, ...edits };
    const changed = effectiveChanges(schedule, edits),
        allowed = canConfirm(existing, changed, busy, canSubmit);
    const change = (key: string, value: unknown) =>
        setEdits((previous) => {
            const next = { ...previous };
            if (!effectiveChanges(schedule, { [key]: value })) delete next[key];
            else next[key] = value;
            return next;
        });
    return (
        <form
            className="dvr-options"
            onSubmit={(e) => {
                e.preventDefault();
                if (!allowed) return;
                try {
                    editSchedule(schedule, edits, series);
                    setError("");
                    onConfirm(edits);
                } catch (ex) {
                    setError((ex as Error).message);
                }
            }}
        >
            <h4>{reviewLabel(existing, changed)}</h4>
            <p>
                {reviewSummary(
                    current,
                    series,
                    existing,
                    matchMedia("(pointer:coarse)").matches,
                )}
            </p>
            {(series || existing) && <p>{facts(schedule)}</p>}
            <fieldset disabled={busy}>
                <legend>{tr("Recording options")}</legend>
                {keys
                    .filter((k) => schedule[k] != null)
                    .map((key) => {
                        const value = current[key];
                        if (key === "Days") {
                            const selected = Array.isArray(value) ? value : [];
                            return (
                                <fieldset key={key} className="dvr-week">
                                    <legend>{tr("Days")}</legend>
                                    {days.map((day) => (
                                        <label key={day}>
                                            <input
                                                type="checkbox"
                                                checked={selected.includes(day)}
                                                onChange={(e) =>
                                                    change(
                                                        key,
                                                        e.target.checked
                                                            ? [...selected, day]
                                                            : selected.filter(
                                                                  (d) =>
                                                                      d !== day,
                                                              ),
                                                    )
                                                }
                                            />
                                            {weekdayLabel(day)}
                                        </label>
                                    ))}
                                </fieldset>
                            );
                        }
                        if (key === "KeepUntil")
                            return (
                                <label key={key}>
                                    {fieldLabels[key]}
                                    <select
                                        value={String(value)}
                                        onChange={(e) =>
                                            change(key, e.target.value)
                                        }
                                    >
                                        {!keepUntil.includes(String(value)) && (
                                            <option value={String(value)}>
                                                {String(value)}
                                            </option>
                                        )}
                                        {keepUntil.map((k) => (
                                            <option key={k} value={k}>
                                                {keepUntilLabel(k)}
                                            </option>
                                        ))}
                                    </select>
                                </label>
                            );
                        if (
                            [
                                "RecordNewOnly",
                                "RecordAnyTime",
                                "RecordAnyChannel",
                                "SkipEpisodesInLibrary",
                            ].includes(key)
                        )
                            return (
                                <label key={key}>
                                    <input
                                        type="checkbox"
                                        checked={value === true}
                                        onChange={(e) =>
                                            change(key, e.target.checked)
                                        }
                                    />
                                    {fieldLabels[key]}
                                </label>
                            );
                        return (
                            <label key={key}>
                                {fieldLabels[key]}
                                <input
                                    type="number"
                                    required
                                    step={1}
                                    min={key === "Priority" ? -2147483648 : 0}
                                    max={2147483647}
                                    value={
                                        typeof value === "number" &&
                                        Number.isFinite(value)
                                            ? value
                                            : ""
                                    }
                                    onChange={(e) =>
                                        change(
                                            key,
                                            e.target.value === ""
                                                ? null
                                                : e.target.valueAsNumber,
                                        )
                                    }
                                />
                            </label>
                        );
                    })}
            </fieldset>
            {missing.length > 0 && (
                <details>
                    <summary>
                        {tr("Options unavailable from this provider")}
                    </summary>
                    <p>{missing.map((k) => fieldLabels[k]).join(" · ")}</p>
                </details>
            )}
            {error && <p role="alert">{error}</p>}
            <button type="submit" aria-disabled={!allowed}>
                {busy ? tr("Saving…") : label}
            </button>
        </form>
    );
}
/** Mount inside the existing program details dialog, which owns the Back action and guide focus. */
export function DvrProgramActions({
    api,
    program,
    canSubmit,
    onSaved,
}: Props & { program: Program; canSubmit: boolean }) {
    const [review, setReview] = useState<{
            draft: Schedule;
            series: boolean;
        }>(),
        [reading, setReading] = useState(false);
    const generation = useRef(0),
        dvr = getDvr(api),
        write = useWrite(onSaved);
    useEffect(
        () => () => {
            generation.current++;
        },
        [program.Id, api],
    );
    async function open(series: boolean) {
        if (reading || write.busy || !canSubmit) return;
        const ticket = ++generation.current;
        setReading(true);
        write.setError("");
        try {
            const draft = await dvr.review(program, series);
            if (generation.current === ticket) setReview({ draft, series });
        } catch (e) {
            if (generation.current === ticket)
                write.setError((e as Error).message);
        } finally {
            if (generation.current === ticket) setReading(false);
        }
    }
    if (!canSubmit && !review) return null;
    return (
        <section className="dvr-actions" aria-label={tr("Schedule recording")}>
            {review ? (
                <>
                    <h3>
                        {review.series
                            ? tr("Record this series")
                            : tr("Record this airing")}
                    </h3>
                    <button
                        onClick={() => {
                            setReview(undefined);
                            write.setError("");
                        }}
                        disabled={write.busy}
                    >
                        {tr("Choose airing or series")}
                    </button>
                    <RecordingOptions
                        canSubmit={canSubmit}
                        schedule={review.draft}
                        series={review.series}
                        busy={write.busy}
                        label={
                            review.series
                                ? tr("Confirm series recording")
                                : tr("Confirm this airing")
                        }
                        onConfirm={(edits) =>
                            void write.submit(() =>
                                dvr.create(
                                    editSchedule(
                                        review.draft,
                                        edits,
                                        review.series,
                                    ),
                                    review.series,
                                ),
                            )
                        }
                    />
                </>
            ) : (
                <>
                    <button
                        aria-disabled={reading}
                        onClick={() => void open(false)}
                    >
                        {tr("Record airing")}
                    </button>
                    {program.IsSeries && (
                        <button
                            aria-disabled={reading}
                            onClick={() => void open(true)}
                        >
                            {tr("Record series")}
                        </button>
                    )}
                    {reading && (
                        <p role="status">{tr("Loading recording options…")}</p>
                    )}
                </>
            )}
            {write.error && <p role="alert">{write.error}</p>}
        </section>
    );
}
export function DvrScheduleActions({
    api,
    schedule: s,
    series,
    policy,
    now,
    onSaved,
}: Props & {
    schedule: Schedule;
    series: boolean;
    now: number;
    policy: Policy;
}) {
    const [panel, setPanel] = useState<"edit" | "cancel" | null>(null);
    const dvr = getDvr(api),
        write = useWrite((message) => {
            setPanel(null);
            onSaved(message);
        });
    const reason = s.ErrorMessage ?? s.Error;
    const options = optionsFor(series)
        .filter((key) => s[key] != null)
        .map((key) => {
            const v = s[key];
            const formatted = Array.isArray(v)
                ? commas(v.map((d) => weekdayLabel(String(d))))
                : typeof v === "boolean"
                  ? v
                      ? tr("On")
                      : tr("Off")
                  : typeof v === "string"
                    ? keepUntilLabel(v)
                    : String(v);
            return { key, text: fieldLabels[key] + " · " + formatted };
        });
    return (
        <article className="dvr-schedule">
            <h4>{s.Name || tr("Scheduled recording")}</h4>
            <p>
                <strong data-tone={statusTone(s.Status)}>
                    {scheduleStatus(s, series)}
                </strong>{" "}
                · {series ? tr("Series recording") : tr("Single recording")}
            </p>
            <p>
                {[
                    facts(s, now),
                    series && Array.isArray(s.Days) && scheduleDays(s.Days),
                    s.Priority != null &&
                        tr("Priority: {priority}", {
                            priority: schedulePriority(Number(s.Priority)),
                        }),
                ]
                    .filter(Boolean)
                    .join(" · ")}
            </p>
            {!!options.length && (
                <details>
                    <summary>{tr("Recording policy")}</summary>
                    <ul>
                        {options.map((option) => (
                            <li key={option.key}>{option.text}</li>
                        ))}
                    </ul>
                </details>
            )}
            {typeof reason === "string" && !!reason.trim() && <p>{reason}</p>}
            {s.Id &&
                policy.EnableLiveTvAccess &&
                policy.EnableLiveTvManagement &&
                s.Status !== "Cancelled" && (
                    <>
                        <button
                            onClick={() => {
                                write.setError("");
                                setPanel("edit");
                            }}
                        >
                            {tr("Edit recording options")}
                        </button>
                        <button
                            onClick={() => {
                                write.setError("");
                                setPanel("cancel");
                            }}
                        >
                            {series
                                ? tr("Cancel series")
                                : tr("Cancel recording")}
                        </button>
                    </>
                )}
            {panel && (
                <Dialog
                    title={
                        panel === "edit"
                            ? tr("Edit recording options")
                            : series
                              ? tr("Cancel this series recording?")
                              : tr("Cancel this airing?")
                    }
                    cancelLabel={panel === "edit" ? tr("Back") : tr("Cancel")}
                    close={() => setPanel(null)}
                >
                    <h3>{s.Name || tr("Scheduled recording")}</h3>
                    {panel === "edit" ? (
                        <RecordingOptions
                            existing
                            schedule={s}
                            series={series}
                            busy={write.busy}
                            label={tr("Save recording options")}
                            onConfirm={(edits) =>
                                void write.submit(() =>
                                    dvr.update(s.Id!, series, edits),
                                )
                            }
                        />
                    ) : (
                        <>
                            <p>
                                {sentences([
                                    series
                                        ? tr(
                                              "Future recordings for the whole series will stop.",
                                          )
                                        : tr(
                                              "Only this airing will be cancelled.",
                                          ),
                                    tr(
                                        "Completed recordings stay in your library.",
                                    ),
                                ])}
                            </p>
                            <button
                                aria-disabled={write.busy}
                                onClick={() =>
                                    void write.submit(() =>
                                        dvr.cancel(s.Id!, series),
                                    )
                                }
                            >
                                {tr("Confirm cancellation")}
                            </button>
                        </>
                    )}
                    {write.error && <p role="alert">{write.error}</p>}
                </Dialog>
            )}
        </article>
    );
}
export function DvrRecordingActions({
    api,
    recording,
    policy,
    now,
    openRecording,
    onSaved,
}: Props & {
    recording: Recording & { CanDelete?: boolean };
    now: number;
    policy: Policy;
    openRecording: (item: Item) => void;
}) {
    const [confirm, setConfirm] = useState(false),
        dvr = getDvr(api),
        write = useWrite((msg) => {
            setConfirm(false);
            onSaved(msg);
        });
    const { title, metadata, progress } = recordingMetadata(recording, now);
    return (
        <article className="dvr-recording">
            <button onClick={() => openRecording(recording)}>
                {recording.SeriesName && recording.SeriesName !== title && (
                    <small>{recording.SeriesName}</small>
                )}
                <strong>{title}</strong>
                {metadata && <span>{metadata}</span>}
                {progress !== null && (
                    <progress
                        aria-label={tr("Recording progress")}
                        max={1}
                        value={progress}
                    />
                )}
            </button>
            {recording.Status && (
                <span data-tone={statusTone(recording.Status)}>
                    {recordingStatus(recording.Status)}
                </span>
            )}
            {mayDelete(policy, recording) && (
                <button
                    onClick={() => {
                        write.setError("");
                        setConfirm(true);
                    }}
                >
                    {tr("Delete recorded file")}
                </button>
            )}
            {confirm && (
                <Dialog
                    title={tr("Delete this recorded file?")}
                    close={() => setConfirm(false)}
                >
                    <h3>{title}</h3>
                    <p>
                        {tr(
                            "The file will be removed from this server for everyone. Its recording schedule stays in place.",
                        )}
                    </p>
                    <button
                        aria-disabled={write.busy}
                        onClick={() =>
                            void write.submit(() =>
                                dvr.deleteRecording(recording.Id),
                            )
                        }
                    >
                        {tr("Confirm file deletion")}
                    </button>
                    {write.error && <p role="alert">{write.error}</p>}
                </Dialog>
            )}
        </article>
    );
}
