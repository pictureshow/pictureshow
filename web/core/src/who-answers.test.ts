/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, it } from "vitest";
import { WhoAnswers } from "./who-answers";

it("an old answer is asked for again, beside what plays, and stops it only for somebody else", async () => {
    const home = "http://192.0.2.7:8096";
    let at = 0,
        asked = 0,
        answers: string | undefined = "home";
    const who = new WhoAnswers(
        () => 0,
        async () => (asked++, answers),
        1000,
        () => at,
    );
    expect(await who.check(home, "home")).toBe("go");
    at = 999;
    expect(who.check(home, "home")).toBe("go");
    expect(asked).toBe(1);
    // Nobody answers for a moment: what plays goes on, anything else waits and hears it.
    at = 1000;
    answers = undefined;
    expect(who.check(home, "home", true)).toBe("go");
    expect(await who.check(home, "home")).toBe("unreachable");
    expect(asked).toBe(2);
    answers = "other";
    expect(who.check(home, "home", true)).toBe("go");
    await new Promise((done) => setTimeout(done));
    expect(await who.check(home, "home", true)).toBe("another");
});
