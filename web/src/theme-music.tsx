/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef } from "react";
import { encode, type Decision, type Jellyfin } from "@pictureshow/core";
import { openSong } from "./music-engine";
import { useMusicPlaying } from "./music";
import { readPreferences } from "./settings";

const VOLUME = 0.35;

/**
 * SET-28: a film's or show's own theme, once and quietly, while its page is open. It ends when the page is
 * left, and never plays over music or a video the viewer started. Nothing about it is reported to the server.
 */
export function ThemeMusic({
    client,
    item,
}: {
    client: Jellyfin;
    item: { Id: string; Type: string };
}) {
    const wanted =
            ["Movie", "Series", "Season"].includes(item.Type) &&
            readPreferences().themeMusic,
        music = useMusicPlaying(),
        sounding = useRef(music),
        played = useRef(false);
    sounding.current = music;
    useEffect(() => {
        if (!wanted || music || played.current) return;
        let live = true,
            audio: HTMLAudioElement | undefined,
            open: Decision | undefined,
            fade: ReturnType<typeof setInterval> | undefined;
        const end = () => {
            live = false;
            clearTimeout(pause);
            clearInterval(fade);
            audio?.pause();
            audio?.removeAttribute("src");
            if (open?.method === "Transcode")
                void client.stopEncoding(open).catch(() => {});
            open = undefined;
            document.removeEventListener("play", end, true);
            document.removeEventListener("visibilitychange", hidden);
        };
        const hidden = () => {
            if (document.hidden) end();
        };
        async function start() {
            const { Items } = await client.catalog<{
                Items: { Id: string }[];
            }>(
                "Items/" +
                    encode(item.Id) +
                    "/ThemeSongs?inheritFromParent=true",
            );
            const song = Items[Math.floor(Math.random() * Items.length)];
            if (!live || !song) return;
            const element = new Audio(),
                { decision } = await openSong(client, song, element, "256");
            if (!live || sounding.current) return;
            played.current = true;
            audio = element;
            open = decision;
            audio.volume = 0;
            audio.onended = end;
            audio.onerror = end;
            audio.src = decision.url;
            // A browser that wants a press first keeps the page silent.
            await audio.play();
            fade = setInterval(() => {
                if (!audio) return;
                audio.volume = Math.min(VOLUME, audio.volume + 0.02);
                if (audio.volume >= VOLUME) clearInterval(fade);
            }, 100);
        }
        // Passing through a page on the way elsewhere stays silent.
        const pause = setTimeout(() => void start().catch(end), 1200);
        document.addEventListener("play", end, true);
        document.addEventListener("visibilitychange", hidden);
        return end;
    }, [client, item.Id, wanted, music]);
    return null;
}
