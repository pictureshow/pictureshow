/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError, encode, type Item } from "./index";
import { tr } from "./words";
import { LiveTv, timerDraft, type Policy, type Schedule } from "./live-tv";
import type { Program } from "./live-guide";

export const days = [
    // Not shown: Jellyfin API weekday names.
    "Sunday",
    // Not shown: Jellyfin API weekday names.
    "Monday",
    // Not shown: Jellyfin API weekday names.
    "Tuesday",
    // Not shown: Jellyfin API weekday names.
    "Wednesday",
    // Not shown: Jellyfin API weekday names.
    "Thursday",
    // Not shown: Jellyfin API weekday names.
    "Friday",
    // Not shown: Jellyfin API weekday names.
    "Saturday",
];
export const keepUntil = [
    "UntilDeleted",
    "UntilSpaceNeeded",
    "UntilWatched",
    "UntilDate",
];
export const fieldLabels: Record<string, string> = {
    get PrePaddingSeconds() {
        return tr("Start early (seconds)");
    },
    get PostPaddingSeconds() {
        return tr("End late (seconds)");
    },
    get Priority() {
        return tr("Recording priority");
    },
    get RecordNewOnly() {
        return tr("New episodes only");
    },
    get RecordAnyTime() {
        return tr("Any time");
    },
    get RecordAnyChannel() {
        return tr("Any channel");
    },
    get Days() {
        return tr("Days");
    },
    get SkipEpisodesInLibrary() {
        return tr("Skip episodes already in your library");
    },
    get KeepUpTo() {
        return tr("Maximum recordings to keep");
    },
    get KeepUntil() {
        return tr("Keep recordings until");
    },
};
// Not shown: Jellyfin schedule field names.
const timerKeys = ["PrePaddingSeconds", "PostPaddingSeconds", "Priority"];
const same = (a: unknown, b: unknown) =>
    JSON.stringify(a) === JSON.stringify(b);
const instant = (v: unknown) =>
    typeof v === "string" && /(?:z|[+-]\d\d:\d\d)$/i.test(v)
        ? Date.parse(v)
        : NaN;
const pathFor = (series: boolean) =>
    // Not shown: Jellyfin API path.
    "LiveTv/" + (series ? "SeriesTimers" : "Timers");
export function optionsFor(series: boolean) {
    return series ? Object.keys(fieldLabels) : timerKeys;
}
export function editSchedule(
    original: Schedule,
    edits: Schedule,
    series: boolean,
) {
    const allowed = optionsFor(series);
    for (const [key, value] of Object.entries(edits)) {
        if (!allowed.includes(key) || !Object.hasOwn(original, key))
            throw new Error(
                tr("This provider does not support that recording option."),
            );
        if (timerKeys.includes(key) || key === "KeepUpTo") {
            if (
                typeof value !== "number" ||
                !Number.isSafeInteger(value) ||
                value > 2147483647 ||
                value < -2147483648 ||
                (key !== "Priority" && value < 0)
            )
                throw new Error(
                    tr(
                        "Enter a whole number. Padding and retention must be zero or greater.",
                    ),
                );
        } else if (key === "Days") {
            if (
                !Array.isArray(value) ||
                !value.length ||
                new Set(value).size !== value.length ||
                !value.every((d) => days.includes(d))
            )
                throw new Error(tr("Select at least one valid day without duplicates."));
        } else if (key === "KeepUntil") {
            if (!keepUntil.includes(String(value)))
                throw new Error(tr("Choose a supported retention option."));
        } else if (typeof value !== "boolean")
            throw new Error(tr("Select an on or off value."));
    }
    return { ...original, ...edits };
}
export function statusTone(status?: string) {
    // Not shown: semantic tone identifier for styling and vectors.
    if (status === "InProgress") return "Live";
    // Not shown: semantic tone identifier for styling and vectors.
    if (status === "Error" || status === "ConflictedNotOk") return "Error";
    // Not shown: semantic tone identifier for styling and vectors.
    return status === "Cancelled" ? "Muted" : "Neutral";
}
export function mayDelete(
    policy: Policy,
    item: Item & { CanDelete?: boolean },
) {
    return (
        policy.EnableLiveTvAccess === true &&
        (item.CanDelete === true ||
            (item.CanDelete !== false && policy.EnableContentDeletion === true))
    );
}
type Write = {
    outcome: "ok" | "failed" | "unknown" | "denied";
    message: string;
    schedule?: Schedule;
};
const result = (
    outcome: Write["outcome"],
    message: string,
    schedule?: Schedule,
): Write => ({ outcome, message, schedule });
const sameScope = (a: Schedule, b: Schedule) =>
    !!a.ProgramId &&
    !!a.ChannelId &&
    a.ProgramId === b.ProgramId &&
    a.ChannelId === b.ChannelId &&
    instant(a.StartDate) === instant(b.StartDate) &&
    instant(a.EndDate) === instant(b.EndDate);
const active = (s: Schedule) => s.Status !== "Cancelled";
function confirmed(draft: Schedule, saved: Schedule) {
    const comparable = [
        ...Object.keys(fieldLabels),
        "IsPrePaddingRequired",
        "IsPostPaddingRequired",
    ];
    return comparable.every(
        (key) => !Object.hasOwn(draft, key) || same(draft[key], saved[key]),
    )
        ? result("ok", tr("Recording scheduled"), saved)
        : result(
              "failed",
              tr(
                  "A schedule for this airing exists with different recording options. Review or edit that schedule.",
              ),
              saved,
          );
}
function status(error: unknown) {
    if (!(error instanceof ClientError)) return undefined;
    if (error.kind === "NOT_FOUND") return 404;
    if (error.kind === "EXPIRED") return 401;
    return (
        (error as ClientError & { status?: number }).status ??
        Number(error.message.match(/\((\d{3})\)/)?.[1])
    );
}
function refused(error: unknown) {
    const code = status(error);
    if ([401, 403, 404].includes(code ?? 0))
        return result(
            "denied",
            tr("Permission changed or the item was removed. Refresh Live TV."),
        );
    return code && code !== 408 && code >= 400 && code < 500
        ? result(
              "failed",
              tr("The server refused the change ({code}).", { code }),
          )
        : null;
}
function checked<T>(list: T[]) {
    if (!Array.isArray(list))
        throw new Error(tr("The server returned an incomplete schedule list."));
    return list;
}
type Journal = {
    has: (key: string) => boolean;
    mark: (key: string) => void;
    clear: (key: string) => void;
};
const pending = new Set<string>();
const journal: Journal = {
    has: (key) =>
        pending.has(key) ||
        (typeof localStorage !== "undefined" &&
            localStorage.getItem(key) === "pending"),
    mark: (key) => {
        if (typeof localStorage !== "undefined")
            localStorage.setItem(key, "pending");
        pending.add(key);
    },
    clear: (key) => {
        pending.delete(key);
        if (typeof localStorage !== "undefined") localStorage.removeItem(key);
    },
};
const accounts = new WeakMap<LiveTv, LiveDvr>();
export function getDvr(api: LiveTv) {
    let dvr = accounts.get(api);
    if (!dvr) {
        dvr = new LiveDvr(api);
        accounts.set(api, dvr);
    }
    return dvr;
}
export class LiveDvr {
    private last: Promise<unknown> = Promise.resolve();
    constructor(
        readonly api: LiveTv,
        private now = Date.now,
        private pending = journal,
    ) {}
    private get owner() {
        const { server, user } = this.api.client.account!;
        return (
            "pictureshow.dvr.v1:" +
            JSON.stringify([server.url, server.id, user.Id])
        );
    }
    private run(task: () => Promise<Write>) {
        const run = async () => {
            try {
                return typeof navigator !== "undefined" && navigator.locks
                    ? await navigator.locks.request(this.owner, task)
                    : await task();
            } catch (error) {
                return (
                    refused(error) ??
                    result(
                        "failed",
                        error instanceof Error
                            ? error.message
                            : tr("Could not refresh the recording. Try again."),
                    )
                );
            }
        };
        const next = this.last.then(run, run);
        this.last = next;
        return next;
    }
    async review(airing: Program, series: boolean) {
        const policy = await this.api.policy();
        if (
            policy.EnableLiveTvAccess !== true ||
            policy.EnableLiveTvManagement !== true
        )
            throw new Error(tr("This account cannot schedule recordings."));
        const [program, defaults] = await Promise.all([
            this.api.program(airing.Id),
            this.api.get<Schedule>("LiveTv/Timers/Defaults", {
                programId: airing.Id,
            }),
        ]);
        if (
            !defaults ||
            Array.isArray(defaults) ||
            typeof defaults !== "object"
        )
            throw new Error(
                tr("The provider did not return recording defaults."),
            );
        if (
            program.Id !== airing.Id ||
            !sameScope(
                { ...airing, ProgramId: airing.Id },
                { ...program, ProgramId: program.Id },
            ) ||
            instant(program.EndDate) <= this.now() ||
            (series && !program.IsSeries)
        )
            throw new Error(
                tr("This airing changed or ended. Refresh the guide."),
            );
        const draft = timerDraft(defaults, program, series);
        if (!draft)
            throw new Error(tr("Refresh the guide to get the airing times."));
        return draft;
    }
    private async manage() {
        const p = await this.api.policy();
        return p.EnableLiveTvAccess === true &&
            p.EnableLiveTvManagement === true
            ? null
            : result(
                  "denied",
                  tr("This account cannot manage recording schedules."),
              );
    }
    /** Set the unresolved marker before transport. Repeat attempts reconcile by reading the server. */
    private async submit(
        key: string,
        path: string,
        body: Schedule | undefined,
        method: string,
        reconcile: () => Promise<Write>,
    ) {
        let acknowledged = false;
        if (!this.pending.has(key)) {
            this.pending.mark(key);
            try {
                await this.api.client.request(path, body, method);
                acknowledged = true;
            } catch (e) {
                const definitive = refused(e);
                if (definitive) {
                    this.pending.clear(key);
                    return definitive;
                }
            }
        }
        let after: Write;
        try {
            after = await reconcile();
        } catch {
            after = result(
                "unknown",
                tr(
                    "The change may have reached the server. Refresh to confirm its status.",
                ),
            );
        }
        if (!acknowledged && after.outcome === "failed")
            return result(
                "unknown",
                tr(
                    "The server has not confirmed the requested options. Refresh and review its saved schedule.",
                ),
                after.schedule,
            );
        if (after.outcome === "ok" || after.outcome === "failed")
            this.pending.clear(key);
        return after;
    }
    create(draft: Schedule, series: boolean) {
        return this.run(async () => {
            const denied = await this.manage();
            if (denied) return denied;
            const route = pathFor(series),
                key =
                    this.owner +
                    JSON.stringify([
                        route,
                        draft.ProgramId,
                        draft.ChannelId,
                        instant(draft.StartDate),
                        instant(draft.EndDate),
                    ]);
            const programId = draft.ProgramId;
            if (
                !programId ||
                !draft.ChannelId ||
                !(instant(draft.EndDate) > instant(draft.StartDate))
            )
                return result(
                    "failed",
                    tr("The airing is missing its channel or time."),
                );
            const before = checked(await this.api.schedules(series)).filter(
                active,
            );
            const fresh = await this.api.program(programId);
            if (fresh.Id !== programId)
                return result(
                    "failed",
                    tr(
                        "The server returned a different program. Refresh the guide.",
                    ),
                );
            if (series && fresh.SeriesTimerId?.trim()) {
                const linked = before.filter(
                    (s) => s.Id === fresh.SeriesTimerId,
                );
                if (linked.length !== 1)
                    return result(
                        "failed",
                        tr(
                            "The linked series rule could not be read. Refresh schedules.",
                        ),
                    );
                this.pending.clear(key);
                return confirmed(draft, linked[0]);
            }
            const prior = before.filter((s) => sameScope(s, draft));
            if (prior.length === 1) {
                this.pending.clear(key);
                return confirmed(draft, prior[0]);
            }
            if (prior.length > 1 || this.pending.has(key))
                return result(
                    "unknown",
                    tr(
                        "An earlier request is still unresolved. Check schedules before creating another recording.",
                    ),
                );
            if (
                !sameScope(draft, { ...fresh, ProgramId: fresh.Id }) ||
                instant(fresh.EndDate) <= this.now() ||
                (series && !fresh.IsSeries)
            )
                return result(
                    "failed",
                    tr("This airing changed or ended. Refresh the guide."),
                );
            const channel = await this.api.get<{ Id?: string }>(
                "LiveTv/Channels/" + encode(draft.ChannelId),
            );
            if (channel.Id !== draft.ChannelId)
                return result(
                    "denied",
                    tr("This channel, program or recording is no longer available."),
                );
            return this.submit(key, route, draft, "POST", async () => {
                const matches = checked(
                    await this.api.schedules(series),
                ).filter((s) => active(s) && sameScope(s, draft));
                return matches.length === 1
                    ? confirmed(draft, matches[0])
                    : result(
                          "unknown",
                          tr(
                              "Recording request sent. Check schedules for confirmation.",
                          ),
                      );
            });
        });
    }
    update(id: string, series: boolean, edits: Schedule) {
        return this.run(async () => {
            const denied = await this.manage();
            if (denied) return denied;
            const route = pathFor(series) + "/" + encode(id);
            const fresh = await this.api.get<Schedule>(route);
            if (fresh.Id !== id || !active(fresh))
                return result(
                    "failed",
                    tr("This schedule changed. Refresh schedules."),
                );
            const revised = editSchedule(fresh, edits, series);
            const matches = (s: Schedule) =>
                s.Id === id &&
                Object.entries(edits).every(([key, v]) => same(s[key], v));
            const key =
                this.owner +
                JSON.stringify([
                    "edit",
                    route,
                    Object.entries(edits).sort(([a], [b]) =>
                        a.localeCompare(b),
                    ),
                ]);
            if (matches(fresh)) {
                this.pending.clear(key);
                return result("ok", tr("Recording options saved."), fresh);
            }
            return this.submit(key, route, revised, "POST", async () => {
                const saved = await this.api.get<Schedule>(route);
                return matches(saved)
                    ? result("ok", tr("Recording options saved."), saved)
                    : result(
                          "failed",
                          tr(
                              "The server did not retain every edit. Review its saved values before retrying.",
                          ),
                          saved,
                      );
            });
        });
    }
    cancel(id: string, series: boolean) {
        return this.run(async () => {
            const denied = await this.manage();
            if (denied) return denied;
            const route = pathFor(series) + "/" + encode(id),
                key = this.owner + JSON.stringify(["cancel", route]);
            const exists = async () =>
                checked(await this.api.schedules(series)).some(
                    (s) => s.Id === id && active(s),
                );
            if (!(await exists())) {
                this.pending.clear(key);
                return result("ok", tr("Schedule cancelled."));
            }
            return this.submit(key, route, undefined, "DELETE", async () =>
                (await exists())
                    ? result(
                          "unknown",
                          tr(
                              "The schedule is still listed. Refresh to confirm cancellation.",
                          ),
                      )
                    : result("ok", tr("Schedule cancelled.")),
            );
        });
    }
    deleteRecording(id: string) {
        return this.run(async () => {
            const policy = await this.api.policy();
            if (policy.EnableLiveTvAccess !== true)
                return result(
                    "denied",
                    tr("This account cannot access Live TV recordings."),
                );
            const entry = "LiveTv/Recordings/" + encode(id),
                file = "Items/" + encode(id),
                key = this.owner + JSON.stringify(["delete", id]);
            const absent = async (path: string) => {
                try {
                    await this.api.get(path);
                    return false;
                } catch (e) {
                    if (status(e) === 404) return true;
                    throw e;
                }
            };
            const reconcile = async () =>
                (await absent(entry)) && (await absent(file))
                    ? result("ok", tr("Recording deleted."))
                    : result(
                          "unknown",
                          tr(
                              "The recorded item is still available. Refresh recordings.",
                          ),
                      );
            if (this.pending.has(key)) {
                const after = await reconcile();
                if (after.outcome === "ok") this.pending.clear(key);
                return after;
            }
            const recording = await this.api.get<
                Item & { CanDelete?: boolean }
            >(entry);
            if (recording.Id !== id || !mayDelete(policy, recording))
                return result(
                    "denied",
                    tr("This account cannot delete this recorded file."),
                );
            return this.submit(key, file, undefined, "DELETE", reconcile);
        });
    }
}
