/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { orderedTracks, playerTrackLabels } from "./player-track-labels";
import type { Stream } from "@pictureshow/core";
self.onmessage = (
    event: MessageEvent<{
        source: string;
        streams: Stream[];
        audioLanguages: string[];
        subtitleLanguages: string[];
    }>,
) => {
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
