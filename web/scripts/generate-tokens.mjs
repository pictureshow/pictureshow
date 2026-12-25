/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Lengths are written in rem, so a page grows with the browser's text size and a TV's browser can scale it whole.
import { readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
const file = resolve(
    process.env.PICTURESHOW_SPEC ?? "../spec",
    "design/tokens.json",
);
const tokens = JSON.parse(readFileSync(file, "utf8")).tokens;
const rem = (dp) => (dp === 0 ? "0" : +(dp / 16).toFixed(5) + "rem");
const css = {
    color: (t) => t.value,
    number: (t) => t.value,
    duration: (t) => t.value + "ms",
    dimension: (t) => (t.unit === "dp" ? rem(t.value) : t.value),
    typography: ({ value: v }) =>
        `${v.fontWeight} ${rem(v.fontSize)}/${rem(v.lineHeight)} ${v.fontFamily === "Fraunces" ? "Fraunces, " : ""}Roboto, system-ui, sans-serif`,
    cubicBezier: (t) => `cubic-bezier(${t.value.join(", ")})`,
};
const lines = Object.entries(tokens).flatMap(([name, t]) =>
    css[t.type] ? [`  --${name.replaceAll(".", "-")}: ${css[t.type](t)};`] : [],
);
writeFileSync(
    "src/tokens.css",
    "/* Generated from spec/design/tokens.json; regenerate with npm run tokens. */\n:root {\n" +
        lines.join("\n") +
        "\n}\n",
);
