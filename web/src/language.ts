/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useSyncExternalStore } from "react";
import { Words } from "@pictureshow/core";

const STORAGE_KEY = "pictureshow.language";

const files = new Map<string, () => Promise<string>>();
for (const [path, loadFile] of Object.entries(
    import.meta.glob<string>("../../spec/words/po/*.po", {
        query: "?raw",
        import: "default",
    }),
)) {
    const match = /(?:^|[\\/])([^\\/]+)\.po$/.exec(path);
    if (match && match[1] !== Words.ENGLISH) {
        files.set(match[1], loadFile);
    }
}

let version = 0;
let request = 0;
const listeners = new Set<() => void>();

function isTestLanguage(tag: string): boolean {
    return tag === Words.TEST || tag === Words.TEST_RIGHT_TO_LEFT;
}

function realLanguages(): string[] {
    return [Words.ENGLISH, ...[...files.keys()].sort()];
}

function browserLanguages(): readonly string[] {
    if (typeof navigator === "undefined") return [];
    if (navigator.languages?.length) return navigator.languages;
    return navigator.language ? [navigator.language] : [];
}

function applyDocument(language: string): void {
    if (typeof document === "undefined") return;
    const root = document.documentElement;
    if (!root) return;
    root.lang = language;
    root.dir = Words.readsRightToLeft(language) ? "rtl" : "ltr";
}

function notify(): void {
    version++;
    listeners.forEach((listener) => listener());
}

async function load(language: string): Promise<void> {
    const mine = ++request;
    if (language === Words.ENGLISH || isTestLanguage(language)) {
        Words.use(language);
        applyDocument(language);
        notify();
        return;
    }
    const loader = files.get(language);
    if (!loader) {
        Words.use(Words.ENGLISH);
        applyDocument(Words.ENGLISH);
        notify();
        return;
    }
    try {
        const file = await loader();
        if (mine !== request) return;
        Words.use(language, file);
        applyDocument(language);
        notify();
    } catch {
        if (mine !== request) return;
        Words.use(Words.ENGLISH);
        applyDocument(Words.ENGLISH);
        notify();
    }
}

/** Our languages: English, one for each file in spec/words/po, and in dev builds the two made-up ones. */
export function spokenLanguages(): string[] {
    const real = realLanguages();
    return import.meta.env.DEV
        ? [...real, Words.TEST, Words.TEST_RIGHT_TO_LEFT]
        : real;
}

/** What the viewer picked, or null for the browser's own language. */
export function chosenLanguage(): string | null {
    let saved: string | null = null;
    try {
        saved = localStorage.getItem(STORAGE_KEY);
    } catch {
        return null;
    }
    if (!saved) return null;
    if (!import.meta.env.DEV && isTestLanguage(saved)) return null;
    return Words.pick([saved], spokenLanguages());
}

/** Loads the viewer's pick, else the browser's first language we speak, else English. Never rejects. */
export async function startLanguage(): Promise<void> {
    const picked =
        chosenLanguage() ??
        Words.pick(browserLanguages(), realLanguages()) ??
        Words.ENGLISH;
    await load(picked);
}

/** Keeps the viewer's choice (or clears it for null) and loads the language now in force. */
export async function chooseLanguage(tag: string | null): Promise<void> {
    const picked =
        tag !== null && (import.meta.env.DEV || !isTestLanguage(tag))
            ? Words.pick([tag], spokenLanguages())
            : null;
    try {
        if (picked === null) localStorage.removeItem(STORAGE_KEY);
        else localStorage.setItem(STORAGE_KEY, picked);
    } catch {
        /* Storage may be unavailable; the session still switches language. */
    }
    const target =
        picked ??
        Words.pick(browserLanguages(), realLanguages()) ??
        Words.ENGLISH;
    await load(target);
}

export function subscribeLanguage(listener: () => void): () => void {
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
    };
}

export function languageVersion(): number {
    return version;
}

export function useLanguage(): number {
    return useSyncExternalStore(
        subscribeLanguage,
        languageVersion,
        languageVersion,
    );
}
