/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Jellyfin, type Account } from "./index";
import {
    LiveTv,
    recordingStatus,
    timerDraft,
    type Schedule,
    type Policy,
} from "./live-tv";
import type { Program } from "./live-guide";
import { LiveDvr, editSchedule, statusTone } from "./live-dvr";
export const fixtureAccount: Account = {
    server: {
        id: "fixture",
        name: "Fixture",
        url: "https://media.example.test",
        version: "12",
    },
    user: { Id: "viewer", Name: "Viewer" },
    deviceId: "browser",
    accessToken: "fixture",
};
type Input = {
    policy: Policy;
    series: boolean;
    draft: Schedule;
    stored?: Schedule;
    defaults: Schedule;
    program: Program;
    edits: Schedule;
    original: Schedule;
    statuses: string[];
    applied: boolean;
    disconnect: boolean;
    retainFile: boolean;
    canDelete: boolean;
    reportSchedule?: boolean;
};
async function trace(i: Input, operation: string) {
    const route = i.series ? "/LiveTv/SeriesTimers" : "/LiveTv/Timers";
    const requests: string[] = [],
        posts: string[] = [];
    let unlisted = false,
        fileDeleted = false,
        stored = i.stored;
    const fetcher: typeof fetch = async (input, init) => {
        const path = new URL(input.toString()).pathname,
            method = init?.method ?? "GET";
        requests.push(method + " " + path);
        const json = (value: unknown, status = 200) =>
            new Response(JSON.stringify(value), { status });
        if (path === "/Users/viewer") return json({ Policy: i.policy });
        if (method === "GET" && path === route)
            return json({ Items: stored ? [stored] : [] });
        if (path === "/LiveTv/Programs/p")
            return json({ ...i.draft, ...i.program, Id: "p", IsSeries: true });
        if (path === "/LiveTv/Channels/c")
            return json({ Id: "c", Name: "Channel" });
        if (method === "POST" && path === route) {
            posts.push(method + " " + path);
            if (i.applied)
                stored = {
                    ...JSON.parse(String(init?.body)),
                    Id: "saved",
                    Status: "New",
                };
            if (i.disconnect) throw new TypeError("Fixture disconnected");
            return new Response(null, { status: 204 });
        }
        if (method === "DELETE" && path === "/Items/recording") {
            unlisted = true;
            fileDeleted = !i.retainFile;
            return new Response(null, { status: 204 });
        }
        if (
            path === "/LiveTv/Recordings/recording" ||
            path === "/Items/recording"
        )
            return json(
                { Id: "recording", CanDelete: i.canDelete },
                (path.startsWith("/Items") ? fileDeleted : unlisted)
                    ? 404
                    : 200,
            );
        throw new Error(
            "Unexpected DVR fixture request " + method + " " + path,
        );
    };
    const client = new Jellyfin(
        fixtureAccount.server,
        "browser",
        fixtureAccount,
        fetcher,
    );
    const pending = new Set<string>();
    const dvr = new LiveDvr(new LiveTv(client), () => 1893456000000, {
        has: (k) => pending.has(k),
        mark: (k) => {
            pending.add(k);
        },
        clear: (k) => {
            pending.delete(k);
        },
    });
    if (operation === "delete-trace") {
        const answer = await dvr.deleteRecording("recording");
        return { outcome: answer.outcome, fileDeleted, requests };
    }
    const first = await dvr.create(i.draft, i.series),
        second = await dvr.create(i.draft, i.series);
    return {
        first: first.outcome,
        second: second.outcome,
        postCount: posts.length,
        posts,
        ...(i.reportSchedule
            ? {
                  firstRuleId: first.schedule?.Id ?? null,
                  secondRuleId: second.schedule?.Id ?? null,
              }
            : {}),
    };
}
export function runDvrVector(c: { operation: string; input: Input }) {
    const i = c.input;
    switch (c.operation) {
        case "draft":
            return timerDraft(i.defaults, i.program, i.series);
        case "edit":
            try {
                return editSchedule(i.original, i.edits, i.series);
            } catch {
                return { error: true };
            }
        case "statuses":
            return i.statuses.map(recordingStatus);
        case "status-tones":
            return i.statuses.map(statusTone);
        case "create-trace":
        case "delete-trace":
            return trace(i, c.operation);
        default:
            throw new Error("Unknown DVR vector " + c.operation);
    }
}
