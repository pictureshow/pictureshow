/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Stream } from "./index";

export function languageKey(value?: string | null) {
    const tag = value?.trim().toLowerCase().split(/[-_]/)[0];
    if (!tag || tag === "und") return undefined;
    try {
        return new Intl.Locale(tag).language;
    } catch {
        return tag;
    }
}
export function languageOption(saved: string | undefined, options: string[]) {
    const key = languageKey(saved);
    return key
        ? (options.find((option) => languageKey(option) === key) ??
              saved!.trim())
        : "";
}
export function trackRoles(s: Stream) {
    const title =
        s.Type === "Subtitle"
            ? (s.Title?.replace(
                  /\b(?:non|not)[\s\p{Pd}]+(?:forced|sdh|external)\b/giu,
                  " ",
              ) ?? "")
            : "";
    return {
        forced: !!s.IsForced || /\bforced\b/i.test(title),
        sdh: !!s.IsHearingImpaired || /\bsdh\b/i.test(title),
        external:
            !!(s.IsExternal || s.IsExternalUrl) || /\bexternal\b/i.test(title),
    };
}
