/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "vitest";
import { normalizeHomePreferences } from "./home-editor";

test("a Home saved in a browser keeps what was chosen on a phone or TV", () => {
    const phone = {
        nextUp: { days: 90, rewatches: true },
        libraries: {
            films: { sortBy: "DateCreated", wide: true, size: "Large" },
        },
    };
    const saved = normalizeHomePreferences({
        ...normalizeHomePreferences(phone),
        mergeWatching: false,
    });
    expect(saved).toMatchObject(phone);
});
