/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Words } from "@pictureshow/core";

/** The translations by language, each fetched when it is first needed. */
export const languageFiles = new Map<string, () => Promise<string>>();
for (const [path, loadFile] of Object.entries(
    import.meta.glob<string>("../../spec/words/po/*.po", {
        query: "?raw",
        import: "default",
    }),
)) {
    const match = /(?:^|[\\/])([^\\/]+)\.po$/.exec(path);
    if (match && match[1] !== Words.ENGLISH) {
        languageFiles.set(match[1], loadFile);
    }
}
