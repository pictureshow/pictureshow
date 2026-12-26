/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { type Jellyfin, type Item } from "./index";
import { tr, trIn } from "./words";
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
    // Not shown: Jellyfin timer field names.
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
            ? // Not shown: Jellyfin schedule field names.
              !["Id", "SeriesTimerId", "Status"].includes(k)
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
    // Not shown: Jellyfin recording status values.
    if (status === "New")
        // For translators: these say how a planned TV recording stands, beside its name.
        return trIn("a TV recording", "Scheduled");
    if (status === "InProgress") return trIn("a TV recording", "Recording");
    if (status === "Completed") return trIn("a TV recording", "Completed");
    if (status === "Cancelled") return trIn("a TV recording", "Cancelled");
    if (status === "ConflictedOk") return trIn("a TV recording", "Overlaps");
    if (status === "ConflictedNotOk") return tr("Won’t record");
    if (status === "Error") return trIn("a TV recording", "Failed");
    return tr("Unknown status ({status})", { status });
}
async function pages<T>(read: (offset: number) => Promise<Page<T>>) {
    const items: T[] = [];
    for (let offset = 0; offset < 50000;) {
        const page = await read(offset);
        if (!Array.isArray(page?.Items))
            throw new Error(tr("The server returned an incomplete list."));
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
        tr(
            "The server returned too many guide entries. Narrow the channel list.",
        ),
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
    /** What the viewer's other devices see as well; a channel of this list, so the list is read again after it. */
    async favorite(channel: Channel, on: boolean) {
        await this.client.request(
            "UserFavoriteItems/" + encodeURIComponent(channel.Id) + "?userId=" + encodeURIComponent(this.user),
            undefined,
            on ? "POST" : "DELETE",
        );
    }
    async availability() {
        const policy = await this.policy();
        if (!policy.EnableLiveTvAccess)
            return { state: "denied" as const, policy };
        const info = await this.get<LiveInfo>("LiveTv/Info");
        const viewer = this.user.replaceAll("-", "").toLowerCase();
        if (info.EnabledUsers && !info.EnabledUsers.some(id => id.replaceAll("-", "").toLowerCase() === viewer))
            return {state: "denied" as const, policy};
        let available = tunerOffered(info, this.user);
        if (!available && info.IsEnabled && info.Services?.length) {
            // Jellyfin 12's M3U service can report an empty physical tuner list
            // while returning authorized virtual channels for this viewer.
            const page = await this.get<Page<Channel>>("LiveTv/Channels", {startIndex:"0",limit:"1"});
            if (!Array.isArray(page.Items))
                throw new Error(
                    tr("The server returned an incomplete channel list."),
                );
            available = page.Items.length > 0;
        }
        return { state: available ? "available" as const : "no-tuner" as const, policy };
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
        // Not shown: Jellyfin API path.
        return "LiveTv/" + (series ? "SeriesTimers" : "Timers");
    }
}
