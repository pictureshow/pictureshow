/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Account } from "@pictureshow/core";
import { rememberedSearches } from "../core/src/catalog-search";
import { accountKey } from "./accounts";

// CAT-15: what one person searched for, on this browser only, under their own sign-in.
const saved = (key: string) => `pictureshow.search:${key}`;
const draft = (key: string) => `pictureshow.search-draft:${key}`;
/** What Search shows when its page comes back; forgotten with the person. */
export const searchResults = new Map<string, unknown>();
/** The rows of Search before anything is typed, as they last stood. */
export const suggested = new Map<string, unknown>();

export function readSearches(key: string): string[] {
    const value = JSON.parse(localStorage.getItem(saved(key)) ?? "[]");
    return Array.isArray(value)
        ? value.filter((v): v is string => typeof v === "string").slice(0, 8)
        : [];
}
export function recordSearch(key: string, term: string): string[] {
    const next = rememberedSearches(readSearches(key), term);
    localStorage.setItem(saved(key), JSON.stringify(next));
    return next;
}
export const clearSearches = (key: string) =>
    localStorage.removeItem(saved(key));

export function readDraft(key: string) {
    try {
        return sessionStorage.getItem(draft(key)) ?? "";
    } catch {
        return "";
    }
}
export const saveDraft = (key: string, text: string) =>
    sessionStorage.setItem(draft(key), text);

/** Signing out or removing someone takes their searches along: the next person here never sees them. */
export function forgetSearches(account: Account) {
    const key = accountKey(account);
    searchResults.delete(key);
    suggested.delete(key);
    try {
        localStorage.removeItem(saved(key));
        sessionStorage.removeItem(draft(key));
    } catch {
        /* A browser that can't remove them couldn't save them either. */
    }
}
