/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, it } from "vitest";
import { Jellyfin } from "./index";
import { LiveTv, type Schedule } from "./live-tv";
import { LiveDvr } from "./live-dvr";
import { fixtureAccount } from "./live-dvr-vectors";

it("merges only the viewer's edited fields onto the latest provider rule and confirms them", async () => {
    let rule: Schedule = {
        Id: "rule",
        Name: "Evening films",
        Priority: 1,
        PrePaddingSeconds: 15,
        KeepUpTo: 10,
        ProviderRevision: { value: 22 },
    };
    const writes: Schedule[] = [];
    const jf = new Jellyfin(
        fixtureAccount.server,
        "browser",
        fixtureAccount,
        async (input, init) => {
            const path = new URL(input.toString()).pathname;
            if (path === "/Users/viewer")
                return Response.json({
                    Policy: {
                        EnableLiveTvAccess: true,
                        EnableLiveTvManagement: true,
                    },
                });
            expect(path).toBe("/LiveTv/SeriesTimers/rule");
            if (init?.method === "POST") {
                const updated = JSON.parse(String(init.body));
                writes.push(updated);
                rule = updated;
                return new Response(null, { status: 204 });
            }
            return Response.json(rule);
        },
    );
    const dvr = new LiveDvr(new LiveTv(jf));
    const result = await dvr.update("rule", true, { Priority: 9 });
    expect(result.outcome).toBe("ok");
    expect(writes).toEqual([
        {
            Id: "rule",
            Name: "Evening films",
            Priority: 9,
            PrePaddingSeconds: 15,
            KeepUpTo: 10,
            ProviderRevision: { value: 22 },
        },
    ]);
    delete rule.KeepUpTo;
    expect((await dvr.update("rule", true, { KeepUpTo: 5 })).outcome).toBe(
        "failed",
    );
    expect(writes).toHaveLength(1);
});
