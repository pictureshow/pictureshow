/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export { episodeCode } from "./index";
import { episodeCode, progress, type Item } from "./index";
import { artworkWithheld, nextCardOverview } from "./parity";
import { Words, tr, trn } from "./words";

export type TileInfo = {
    Width: number;
    Height: number;
    TileWidth: number;
    TileHeight: number;
    Interval: number;
    ThumbnailCount: number;
};
export type PresentationItem = Item & {
    IsFolder?: boolean;
    Genres?: string[];
    PremiereDate?: string;
    Status?: string;
    EndDate?: string;
    LocationType?: string;
    IsMissing?: boolean;
    OfficialRating?: string;
    CommunityRating?: number;
    ParentLogoItemId?: string;
    ParentLogoImageTag?: string;
    BackdropImageTags?: string[];
    ParentBackdropItemId?: string;
    ParentBackdropImageTags?: string[];
    ParentThumbItemId?: string;
    ParentThumbImageTag?: string;
    ImageBlurHashes?: Record<string, Record<string, string>>;
    Trickplay?: Record<string, Record<string, TileInfo>>;
};
export function episodeMarker(item: PresentationItem) {
    const code = episodeCode(item);
    if (code) return code;
    const date = item.PremiereDate?.match(/^(\d{4}-\d{2}-\d{2})(?:T|$)/)?.[1];
    if (!date) return null;
    const day = new Date(date + "T00:00:00Z");
    if (!Number.isFinite(+day) || !day.toISOString().startsWith(date))
        return null;
    if (Words.language === Words.ENGLISH || Words.isTest)
        return Words.given(
            day.toLocaleDateString("en-US", {
                timeZone: "UTC",
                month: "short",
                day: "numeric",
                year: "numeric",
            }),
        );
    return day.toLocaleDateString(Words.locale, {
        timeZone: "UTC",
        month: "short",
        day: "numeric",
        year: "numeric",
    });
}
export const compactRuntime = (ticks?: number) => runtimeLabel(ticks) || null;
export function emptyContainer(item: PresentationItem) {
    return (
        !!(
            item.IsFolder ||
            [
                "Series",
                "Season",
                "BoxSet",
                "Folder",
                "CollectionFolder",
                "UserView",
                "Playlist",
            ].includes(item.Type)
        ) &&
        !(item.ChildCount! > 0 || item.RecursiveItemCount! > 0) &&
        (item.ChildCount === 0 || item.RecursiveItemCount === 0)
    );
}
export function cardBadge(item: PresentationItem) {
    if (emptyContainer(item)) return null;
    // A collection says how many titles its page lists, not every episode inside its shows (BROWSE-12).
    if (item.Type === "BoxSet" && item.ChildCount)
        return item.UserData?.Played ? "watched" : String(item.ChildCount);
    if (item.UserData?.Played) return "watched";
    const count = item.UserData?.UnplayedItemCount ?? 0;
    return count > 999 ? "999+" : count > 0 ? String(count) : null;
}
export function cardProgress(item: PresentationItem, override?: number) {
    if (emptyContainer(item) || (override == null && item.UserData?.Played))
        return null;
    return Math.min(1, Math.max(0, override ?? progress(item))) || null;
}
export function cardCaption(item: PresentationItem) {
    if (item.Type === "Episode")
        return [
            episodeMarker(item),
            item.SeriesName,
            compactRuntime(item.RunTimeTicks),
        ]
            .filter(Boolean)
            .join(" · ");
    if (item.Type === "Series") {
        const start =
            item.ProductionYear ?? Number(item.PremiereDate?.slice(0, 4));
        if (!start) return null;
        const end = Number(item.EndDate?.slice(0, 4));
        if (item.Status === "Continuing")
            // For translators: a show that has run since {year} and isn't over.
            return tr("{year} – present", { year: start });
        if (item.Status === "Ended" && end > start) return start + " – " + end;
        return String(start);
    }
    return ["Movie", "Video", "MusicVideo", "Trailer"].includes(item.Type)
        ? [item.ProductionYear, versionsLabel(item)]
              .filter(Boolean)
              .join(" · ") || null
        : null;
}
/** CAT-02a: "2 versions" where the server keeps a title in more than one, so the choice is known before its page opens. */
export function versionsLabel(item: PresentationItem) {
    const n = item.MediaSourceCount ?? 0;
    return n > 1 && item.Type !== "Episode"
        ? // For translators: a film kept in more than one version, in 1080p and in 4K for example. Stands after its year.
          trn(n, "{n} version", "{n} versions")
        : null;
}
export type ArtRef = { itemId: string; type: string; tag: string };
export function heroArt(item: PresentationItem) {
    const ref = (
        itemId: string | undefined,
        type: string,
        tag?: string,
    ): ArtRef | null => (itemId && tag?.trim() ? { itemId, type, tag } : null);
    if (artworkWithheld(item)) return { backdrop: null, logo: null };
    return {
        backdrop:
            ref(item.Id, "Backdrop", item.BackdropImageTags?.[0]) ??
            ref(
                item.ParentBackdropItemId,
                "Backdrop",
                item.ParentBackdropImageTags?.[0],
            ) ??
            ref(item.Id, "Thumb", item.ImageTags?.Thumb) ??
            ref(item.ParentThumbItemId, "Thumb", item.ParentThumbImageTag) ??
            (item.Type === "Episode"
                ? ref(item.Id, "Primary", item.ImageTags?.Primary)
                : null),
        logo:
            ref(item.Id, "Logo", item.ImageTags?.Logo) ??
            ref(item.ParentLogoItemId, "Logo", item.ParentLogoImageTag),
    };
}
export function heroFacts(item: PresentationItem, now: number) {
    const ticks = item.RunTimeTicks,
        runtime = compactRuntime(ticks);
    const playable =
        ["Episode", "Movie", "MusicVideo", "Video"].includes(item.Type) &&
        !item.IsMissing &&
        item.LocationType !== "Virtual";
    const remaining = ticks
        ? ticks -
          Math.min(
              ticks,
              Math.max(0, item.UserData?.PlaybackPositionTicks ?? 0),
          )
        : 0;
    return {
        episodeCode:
            item.Type === "Episode" && item.IndexNumber != null
                ? episodeCode(item)
                : null,
        year:
            item.ProductionYear ??
            (Number(item.PremiereDate?.slice(0, 4)) || null),
        runtime,
        officialRating: item.OfficialRating?.trim() || null,
        communityRating:
            item.CommunityRating &&
            Number.isFinite(item.CommunityRating) &&
            item.CommunityRating > 0
                ? item.CommunityRating
                : null,
        endsAtEpochMillis:
            runtime && playable ? now + Math.trunc(remaining / 10000) : null,
    };
}
export function heroSummary(item: PresentationItem) {
    // An importer's ids ("vid:v12044gd0000…", a hash) are left out as on the next-up card (core summaryWithoutLinks).
    return nextCardOverview(
        item.Overview?.split(/\r?\n|(?<=[.!?])\s+/)
            .filter((s) => !/\b(?:https?:\/\/|www\.)\S+/i.test(s))
            .join(" ")
            .replace(/\s+/g, " ")
            .trim(),
    );
}
export function homeSummary(item: PresentationItem) {
    return (
        heroSummary(item) ??
        ([...new Set(item.Genres?.map((g) => g.trim()).filter(Boolean))]
            .slice(0, 3)
            .join(" · ") ||
            null)
    );
}
export function showHeroFacts(item: PresentationItem, now: number) {
    const { officialRating, ...facts } = heroFacts(item, now);
    return (
        !officialRating ||
        !!homeSummary(item) ||
        Object.values(facts).some((f) => f != null)
    );
}
export function resumeFrame(item: PresentationItem, width = 320) {
    const positionMs = Math.trunc(
        (item.UserData?.PlaybackPositionTicks ?? 0) / 10000,
    );
    if (
        !positionMs ||
        positionMs < 0 ||
        emptyContainer(item) ||
        item.UserData?.Played
    )
        return null;
    const sources = item.Trickplay ?? {},
        keys = Object.keys(sources);
    const sourceId = sources[item.Id]
        ? item.Id
        : keys.length === 1
          ? keys[0]
          : null;
    if (!sourceId) return null;
    const sizes = Object.values(sources[sourceId])
        .filter(
            (t) =>
                t &&
                Object.values(t).every(
                    (v) => typeof v !== "number" || Number.isFinite(v),
                ) &&
                [
                    t.Width,
                    t.Height,
                    t.TileWidth,
                    t.TileHeight,
                    t.Interval,
                    t.ThumbnailCount,
                ].every((v) => Number.isSafeInteger(v) && v > 0) &&
                Math.max(t.Width, t.Height) <= 4096 &&
                Math.max(t.TileWidth, t.TileHeight) <= 100,
        )
        .sort((a, b) => a.Width - b.Width);
    const info = sizes.find((t) => t.Width >= width) ?? sizes.at(-1);
    if (!info) return null;
    const frame = Math.min(
        info.ThumbnailCount - 1,
        Math.floor(positionMs / info.Interval),
    );
    const perSheet = info.TileWidth * info.TileHeight;
    return {
        sourceId,
        info,
        width: info.Width,
        positionMs,
        sheet: Math.floor(frame / perSheet),
        column: frame % info.TileWidth,
        row: Math.floor((frame % perSheet) / info.TileWidth),
    };
}

export function libraryTabCount(
    heldAny: boolean,
    total: number,
    settled: boolean,
): number | null {
    if (heldAny) return Math.max(1, total);
    return settled ? total : null;
}

export function runtimeLabel(ticks?: number | null): string {
    if (ticks == null || ticks < 1 || ticks > 864_000_000_000) return "";
    if (ticks < 6_000_000_000) {
        const seconds = Math.max(
            1,
            Math.floor((ticks + 5_000_000) / 10_000_000),
        );
        const minutes = Math.floor(seconds / 60);
        const remainder = seconds % 60;
        if (minutes === 0)
            // For translators: a length in seconds, as short as it can be.
            return tr("{s} s", { s: seconds });
        if (remainder === 0)
            // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
            return tr("{m}m", { m: minutes });
        // For translators: a length in minutes and seconds, as short as it can be.
        return tr("{m}m {s}s", { m: minutes, s: remainder });
    }
    const minutes = Math.floor(ticks / 600_000_000);
    const hours = Math.floor(minutes / 60);
    return hours > 0
        ? // For translators: a length in hours and minutes, as short as it can be.
          tr("{h}h {m}m", { h: hours, m: minutes % 60 })
        : // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
          tr("{m}m", { m: minutes });
}

/** "1h 41m left" for someone who hears it: "1 hour 41 minutes left". */
export function spokenLength(text: string): string {
    const hours = (n: string) => trn(Number(n), "{n} hour", "{n} hours");
    const minutes = (n: string) => trn(Number(n), "{n} minute", "{n} minutes");
    const seconds = (n: string) => trn(Number(n), "{n} second", "{n} seconds");
    return text.replace(
        /(?<!\S)(?:(\d+)h(?: (\d+)m)?|(\d+)m(?: (\d+)s)?|(\d+) s)(?= left| ·|$)/g,
        (_, h, hm, m, s, only) =>
            [
                h && hours(h),
                hm && hm !== "0" && minutes(hm),
                m && minutes(m),
                (s ?? only) && seconds(s ?? only),
            ]
                .filter(Boolean)
                .join(" "),
    );
}

export function catalogPlaceholderKind(item: PresentationItem): string | null {
    const library =
        item.Type === "CollectionFolder" ||
        item.Type === "UserView" ||
        (item.Type === "Folder" && item.CollectionType != null);
    if (library) {
        switch (item.CollectionType) {
            case "movies":
                return "movies";
            case "tvshows":
                return "shows";
            case "music":
                return "music";
            case "musicvideos":
            case "homevideos":
                return "videos";
            case "photos":
                return "photos";
            case "books":
                return "books";
            case "livetv":
                return "livetv";
            case "playlists":
                return "playlists";
            case "boxsets":
                return "collections";
            default:
                return "folder";
        }
    }
    if (item.Type === "BoxSet") return "collections";
    if (item.Type === "Playlist") return "playlists";
    if (item.Type === "Folder") return "folder";
    return null;
}
