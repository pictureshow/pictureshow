/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { orderedTracks, playerTrackLabels } from "./player-track-labels";
import { languageFiles } from "./language-files";
import { Words, type Stream } from "@pictureshow/core";
// A worker starts in English: it reads the viewer's language itself.
async function speak(language: string) {
    try {
        Words.use(language, await languageFiles.get(language)?.());
    } catch {
        Words.use(Words.ENGLISH);
    }
}
self.onmessage = async (
    event: MessageEvent<{
        source: string;
        language: string;
        streams: Stream[];
        audioLanguages: string[];
        subtitleLanguages: string[];
    }>,
) => {
    await speak(event.data.language);
    const menu = (type: string) => {
        const streams = orderedTracks(
            event.data.streams.filter((s) => s.Type === type),
            type === "Audio"
                ? event.data.audioLanguages
                : event.data.subtitleLanguages,
        );
        return { streams, labels: playerTrackLabels(streams) };
    };
    self.postMessage({
        source: event.data.source,
        audio: menu("Audio"),
        subtitles: menu("Subtitle"),
    });
};
