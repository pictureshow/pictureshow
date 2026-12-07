/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { type Jellyfin, type Item } from "./index";
import {
    sortedChannels,
    guidePrograms,
    programQuery,
    tunerOffered,
    type Program,
    type Channel,
    type LiveInfo,
} from "./live-guide";

export type Policy = {
    EnableLiveTvAccess?: boolean;
    EnableLiveTvManagement?: boolean;
    EnableContentDeletion?: boolean;
    EnableUserPreferenceAccess?: boolean;
};
export type Schedule = {
    Id?: string;
    Name?: string;
    ChannelId?: string;
    ProgramId?: string;
    StartDate?: string;
    EndDate?: string;
    Status?: string;
    ChannelName?: string;
} & Record<string, unknown>;
type Page<T> = { Items: T[]; TotalRecordCount?: number };
const recordFields = new Set(
    "ChannelId ProgramId Name Overview StartDate EndDate PrePaddingSeconds PostPaddingSeconds IsPrePaddingRequired IsPostPaddingRequired Priority ServiceName ExternalChannelId ExternalId ExternalProgramId KeepUntil ChannelName".split(
        " ",
    ),
);
export function timerDraft(
    defaults: Schedule,
    p: Program,
    series: boolean,
): Schedule | null {
    if (!(Date.parse(p.EndDate ?? "") > Date.parse(p.StartDate ?? "")))
        return null;
    const fields = Object.entries(defaults).filter(([k]) =>
        series
            ? !["Id", "SeriesTimerId", "Status"].includes(k)
            : recordFields.has(k),
    );
    return {
        ...Object.fromEntries(fields),
        ProgramId: p.Id,
        ChannelId: p.ChannelId,
        Name: p.Name,
        StartDate: p.StartDate,
        EndDate: p.EndDate,
    };
}
export function recordingStatus(status: string) {
    const names: Record<string, string> = {
        New: "Scheduled",
        InProgress: "Recording",
        Completed: "Completed",
        Cancelled: "Cancelled",
        ConflictedOk: "Overlaps",
        ConflictedNotOk: "Won’t record",
        Error: "Failed",
    };
    return names[status] ?? "Unknown status (" + status + ")";
}
async function pages<T>(read: (offset: number) => Promise<Page<T>>) {
    const items: T[] = [];
    for (let offset = 0; offset < 50000;) {
        const page = await read(offset);
        if (!Array.isArray(page?.Items))
            throw new Error("The server returned an incomplete list.");
        items.push(...page.Items);
        offset += page.Items.length;
        if (
            page.Items.length < 100 ||
            (page.TotalRecordCount != null &&
                page.TotalRecordCount > 0 &&
                offset >= page.TotalRecordCount)
        )
            return items;
    }
    throw new Error(
        "The server returned too many guide entries. Narrow the channel list.",
    );
}
export class LiveTv {
    constructor(readonly client: Jellyfin) {}
    get user() {
        return this.client.account!.user.Id;
    }
    get<T>(path: string, query: Record<string, string> = {}) {
        return this.client.request<T>(
            path + "?" + new URLSearchParams({ userId: this.user, ...query }),
        );
    }
    async policy() {
        const user = await this.client.request<{ Policy?: Policy }>(
            "Users/" + encodeURIComponent(this.user),
        );
        return user.Policy ?? {};
    }
    async availability() {
        const policy = await this.policy();
        if (!policy.EnableLiveTvAccess)
            return { state: "denied" as const, policy };
        const info = await this.get<LiveInfo>("LiveTv/Info");
        return {
            state: tunerOffered(info, this.user)
                ? ("available" as const)
                : ("no-tuner" as const),
            policy,
        };
    }
    async channels() {
        return sortedChannels(
            await pages<Channel>((i) =>
                this.get("LiveTv/Channels", {
                    startIndex: String(i),
                    limit: "100",
                    enableUserData: "true",
                    enableImages: "true",
                    addCurrentProgram: "true",
                }),
            ),
        );
    }
    async guide(ids: string[], start: string, end: string) {
        const incoming: Program[] = [];
        for (let i = 0; i < ids.length; i += 100) {
            const batch = ids.slice(i, i + 100);
            incoming.push(
                ...(await pages<Program>((offset) =>
                    this.get(
                        "LiveTv/Programs",
                        programQuery(this.user, batch, start, end, offset),
                    ),
                )),
            );
        }
        return guidePrograms(incoming, ids, start, end);
    }
    recordings() {
        return pages<Item>((i) =>
            this.get("LiveTv/Recordings", {
                startIndex: String(i),
                limit: "100",
                enableUserData: "true",
            }),
        );
    }
    schedules(series: boolean) {
        return this.get<Page<Schedule>>(this.schedulePath(series)).then(
            (p) => p.Items,
        );
    }
    program(id: string) {
        return this.get<Program>("LiveTv/Programs/" + encodeURIComponent(id));
    }
    private schedulePath(series: boolean) {
        return "LiveTv/" + (series ? "SeriesTimers" : "Timers");
    }
    async create(airing: Program, series: boolean) {
        if (!(await this.policy()).EnableLiveTvManagement)
            throw new Error("Your server account cannot schedule recordings.");
        const [program, defaults, timers] = await Promise.all([
            this.program(airing.Id),
            this.get<Schedule>("LiveTv/Timers/Defaults", {
                programId: airing.Id,
            }),
            this.schedules(series),
        ]);
        if (
            program.ChannelId !== airing.ChannelId ||
            Date.parse(program.StartDate ?? "") !==
                Date.parse(airing.StartDate ?? "") ||
            Date.parse(program.EndDate ?? "") !==
                Date.parse(airing.EndDate ?? "") ||
            Date.parse(program.EndDate ?? "") <= Date.now()
        )
            throw new Error(
                "The airing changed. Refresh the guide before recording.",
            );
        const draft = timerDraft(defaults, program, series);
        if (!draft)
            throw new Error("Refresh the guide to get the airing times.");
        const matches = (t: Schedule) =>
            t.Status !== "Cancelled" &&
            ((series &&
                !!program.SeriesTimerId &&
                t.Id === program.SeriesTimerId) ||
                (t.ProgramId === program.Id &&
                    t.ChannelId === program.ChannelId &&
                    Date.parse(t.StartDate ?? "") ===
                        Date.parse(program.StartDate ?? "") &&
                    Date.parse(t.EndDate ?? "") ===
                        Date.parse(program.EndDate ?? "")));
        if (timers.some(matches)) return "This airing already has a schedule.";
        if (series && program.SeriesTimerId)
            throw new Error(
                "The linked series schedule could not be read. Refresh Schedules.",
            );
        let uncertain = false;
        try {
            await this.client.request(this.schedulePath(series), draft);
        } catch {
            uncertain = true;
        }
        const after = await this.schedules(series);
        if (after.filter(matches).length === 1) return "Recording scheduled.";
        throw new Error(
            uncertain
                ? "The change may have reached the server. Check Schedules before trying again."
                : "The server has not confirmed this schedule. Refresh Schedules.",
        );
    }
    async cancel(id: string, series: boolean) {
        if (!(await this.policy()).EnableLiveTvManagement)
            throw new Error("Your server account cannot cancel recordings.");
        if (
            !(await this.schedules(series)).some(
                (t) => t.Id === id && t.Status !== "Cancelled",
            )
        )
            return;
        await this.client.request(
            this.schedulePath(series) + "/" + encodeURIComponent(id),
            undefined,
            "DELETE",
        );
        if (
            (await this.schedules(series)).some(
                (t) => t.Id === id && t.Status !== "Cancelled",
            )
        )
            throw new Error(
                "The server has not confirmed the cancellation. Refresh Schedules.",
            );
    }
}
