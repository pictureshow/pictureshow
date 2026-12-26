/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    clockLabel,
    episodeLabel,
    resumeLabel,
    progress,
    type Item,
} from "./index";
import { Words, tr, trIn, trn } from "./words";
import { emptyContainer, type PresentationItem } from "./catalog-presentation";
import { missing, type DiscoveryItem } from "./discovery";
export type Chapter = {
    Name?: string;
    StartPositionTicks: number;
    ImageTag?: string;
};
type Tiles = {
    Width: number;
    Height: number;
    TileWidth: number;
    TileHeight: number;
    ThumbnailCount: number;
    Interval: number;
};
export interface FamilyItem extends DiscoveryItem {
    PremiereDate?: string;
    EndDate?: string;
    Status?: string;
    Studios?: { Name: string }[];
    ProductionLocations?: string[];
    Taglines?: string[];
    SortName?: string;
    SeriesPrimaryImageTag?: string;
    Chapters?: Chapter[];
    Trickplay?: Record<string, Record<string, Tiles>>;
    BackdropImageTags?: string[];
    ParentBackdropItemId?: string;
    ParentBackdropImageTags?: string[];
}
const months =
    // Not shown: English month names for Words.ENGLISH; other languages use Intl.DateTimeFormat.
    "January February March April May June July August September October November December".split(
        " ",
    );
function dateInWords(y: number, m: number, d: number, short: boolean) {
    if (Words.language === Words.ENGLISH || Words.isTest)
        return Words.given(
            `${short ? months[m - 1].slice(0, 3) : months[m - 1]} ${d}, ${y}`,
        );
    try {
        return new Intl.DateTimeFormat(Words.locale, {
            month: short ? "short" : "long",
            day: "numeric",
            year: "numeric",
            timeZone: "UTC",
        }).format(new Date(Date.UTC(y, m - 1, d)));
    } catch {
        return `${y}-${String(m).padStart(2, "0")}-${String(d).padStart(2, "0")}`;
    }
}
function iso(value?: string) {
    const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value?.trim() ?? "");
    if (!match) return null;
    const [y, m, d] = match.slice(1).map(Number);
    return y > 1 && m >= 1 && m <= 12 && d >= 1 && d <= 31
        ? { y, m, d, iso: match[0] }
        : null;
}
export function localToday() {
    const d = new Date();
    return [
        d.getFullYear(),
        String(d.getMonth() + 1).padStart(2, "0"),
        String(d.getDate()).padStart(2, "0"),
    ].join("-");
}
export const airDate = (i: FamilyItem) => {
    const d = iso(i.PremiereDate);
    return d ? dateInWords(d.y, d.m, d.d, true) : null;
};
export function missingLabel(i: FamilyItem, today = localToday()) {
    if (!missing(i)) return null;
    const date = airDate(i);
    if (!date) return tr("Not in your library");
    const airs =
        i.PremiereDate!.slice(0, 10) > today
            ? tr("Airs {date}", { date })
            : tr("Aired {date}", { date });
    return tr("Not in your library") + " · " + airs;
}
export const episodeCode = (i: Item) =>
    (i.ParentIndexNumber ?? 0) >= 1900 ||
    (i.IndexNumber ?? 0) >= 10000 ||
    (i.IndexNumber == null && i.ParentIndexNumber == null)
        ? null
        : episodeLabel(i);
export const episodeMarker = (i: FamilyItem) => episodeCode(i) ?? airDate(i);
/**
 * CAT-06: a season's name in the viewer's language. The server calls a season nobody named "Season 3" and season 0
 * "Specials", whatever the viewer reads: exactly those become our words. Any other name is somebody's choice and stays.
 */
export function seasonTitle(i: { Name: string; IndexNumber?: number | null }) {
    const number = /^Season (\d{1,4})$/.exec(i.Name)?.[1];
    if (number) return tr("Season {n}", { n: Number(number) });
    return i.Name === "Specials" && i.IndexNumber === 0
        ? tr("Specials")
        : i.Name;
}
export function episodeTitle(i: FamilyItem) {
    if (i.Type === "Season") return seasonTitle(i);
    if (i.Type !== "Episode") return i.Name;
    // A leading file-name code ("s2025.e013075 - ", "S01E02 - ") goes when it is the episode's own season and number.
    const coded =
        /^\s*[sS](\d{1,4})[ ._-]?[eE](\d{1,7})(?!\d)\s*(?:[-–—:_|]\s*)?(?=\S)/.exec(
            i.Name,
        );
    if (
        coded &&
        i.ParentIndexNumber != null &&
        i.IndexNumber != null &&
        Number(coded[1]) === i.ParentIndexNumber &&
        Number(coded[2]) === i.IndexNumber
    ) {
        const rest = i.Name.slice(coded[0].length).trim();
        if (rest) return rest;
    }
    const date = iso(i.PremiereDate);
    if (!date) return i.Name;
    const match = /^\s*(\d{4}[-.]\d{2}[-.]\d{2})\s*(?:[-–—:_|]\s*)?(?=\S)/.exec(
        i.Name,
    );
    return match?.[1].replaceAll(".", "-") === date.iso
        ? i.Name.slice(match[0].length).trim() || i.Name
        : i.Name;
}
/** CAT-06b: an episode where its season is named already: "4. Code of Honor"; one numbered by date is its title alone. */
export function numberedEpisodeTitle(i: FamilyItem) {
    const n = i.IndexNumber;
    return n != null && n > 0 && n < 1000 && episodeCode(i) != null
        ? `${n}. ${episodeTitle(i)}`
        : episodeTitle(i);
}
export function seriesYears(i: FamilyItem) {
    const start = i.ProductionYear ?? iso(i.PremiereDate)?.y;
    if (!start) return null;
    const end = iso(i.EndDate)?.y;
    if (i.Type === "Series" && i.Status === "Continuing")
        // For translators: a show that has run since {year} and isn't over.
        return tr("{year} – present", { year: start });
    if (i.Type === "Series" && i.Status === "Ended" && end && end > start)
        return start + " – " + end;
    return String(start);
}
export const seriesNetwork = (i: FamilyItem) =>
    i.Studios?.find((v) => v.Name.trim())?.Name ?? null;
export function personFacts(i: FamilyItem, today = localToday()) {
    const born = iso(i.PremiereDate),
        died = iso(i.EndDate),
        now = iso(today);
    type D = NonNullable<typeof born>;
    const label = (d: D) => dateInWords(d.y, d.m, d.d, false);
    const age = (a: D, b: D) =>
        b.y - a.y - (b.m < a.m || (b.m === a.m && b.d < a.d) ? 1 : 0);
    const life =
        born && died
            ? trn(
                  age(born, died),
                  "{born} – {died} (aged {n})",
                  "{born} – {died} (aged {n})",
                  { born: label(born), died: label(died) },
              )
            : born
              ? now
                  ? trn(
                        age(born, now),
                        "Born {date} (age {n})",
                        "Born {date} (age {n})",
                        { date: label(born) },
                    )
                  : tr("Born {date}", { date: label(born) })
              : died
                ? tr("Died {date}", { date: label(died) })
                : null;
    return (
        [life, i.ProductionLocations?.find((v) => v.trim())?.trim()]
            .filter(Boolean)
            .join(" · ") || null
    );
}
function personKindWords(type: string) {
    switch (type) {
        case "Actor":
            return tr("Actor");
        case "GuestStar":
            return tr("Guest star");
        case "Director":
            // For translators: a film's director, under their name.
            return tr("Director");
        case "Writer":
            return tr("Writer");
        case "Producer":
            // For translators: a film's or record's producer, under their name.
            return tr("Producer");
        case "Creator":
            // For translators: who thought up a show, under their name.
            return tr("Creator");
        case "Composer":
            return tr("Composer");
        case "Conductor":
            // For translators: who leads an orchestra, under their name.
            return tr("Conductor");
        case "Lyricist":
            return tr("Lyricist");
        case "Arranger":
            return tr("Arranger");
        case "Engineer":
            // For translators: a sound engineer, under their name.
            return tr("Engineer");
        case "Mixer":
            // For translators: who mixes a record's sound, under their name.
            return tr("Mixer");
        case "Remixer":
            // For translators: who made a remix, under their name.
            return tr("Remixer");
        case "Artist":
            return tr("Artist");
        case "AlbumArtist":
            return tr("Album artist");
        case "Author":
            return tr("Author");
        case "Illustrator":
            return tr("Illustrator");
        case "Penciller":
            // For translators: who draws a comic in pencil, under their name.
            return tr("Penciller");
        case "Inker":
            // For translators: who inks a comic's drawings, under their name.
            return tr("Inker");
        case "Colorist":
            // For translators: who colors a comic, under their name.
            return tr("Colorist");
        case "Letterer":
            // For translators: who letters a comic, under their name.
            return tr("Letterer");
        case "CoverArtist":
            // For translators: who drew a book's or comic's cover, under their name.
            return tr("Cover artist");
        case "Editor":
            // For translators: who edited a film, under their name.
            return tr("Editor");
        case "Translator":
            return tr("Translator");
        default: {
            const words = type
                .replace(/([a-z])([A-Z])/g, "$1 $2")
                .toLowerCase();
            return words[0].toUpperCase() + words.slice(1);
        }
    }
}
export function credit(person: { Role?: string; Type?: string }) {
    const known = (s?: string) =>
        s?.trim() && s.trim().toLowerCase() !== "unknown" ? s.trim() : null;
    const type = known(person.Type);
    // A server that repeats the kind as the role has said nothing more; then it's the kind, in the viewer's words.
    const bare = (s: string) => s.replace(/\s+/g, "").toLowerCase();
    const role = known(person.Role);
    if (role && !(type && bare(role) === bare(type))) return role;
    return type ? personKindWords(type) : null;
}
export function filmography(items: FamilyItem[]) {
    const year = (i: FamilyItem) =>
        i.ProductionYear ?? iso(i.PremiereDate)?.y ?? -Infinity;
    const series = new Map(
        items.filter((i) => i.Type === "Series").map((i) => [i.Id, i]),
    );
    const grouped = new Map<string, FamilyItem[]>();
    for (const i of items.filter(
        (i) => i.Type === "Episode" && i.SeriesId?.trim(),
    )) {
        const group = grouped.get(i.SeriesId!) ?? [];
        group.push(i);
        grouped.set(i.SeriesId!, group);
    }
    const captions: Record<string, string> = {};
    for (const [id, episodes] of grouped) {
        captions[id] = trn(episodes.length, "{n} episode", "{n} episodes");
        if (series.has(id)) continue;
        const tag = episodes.find(
            (i) => i.SeriesPrimaryImageTag,
        )?.SeriesPrimaryImageTag;
        const latest = Math.max(...episodes.map(year));
        series.set(id, {
            Id: id,
            Type: "Series",
            Name:
                episodes.find((i) => i.SeriesName?.trim())?.SeriesName ??
                episodes[0].Name,
            ProductionYear: Number.isFinite(latest) ? latest : undefined,
            ImageTags: tag ? { Primary: tag } : undefined,
        });
    }
    return [
        { title: tr("Movies"), items: items.filter((i) => i.Type === "Movie") },
        {
            // For translators: series on television, a heading over them.
            title: tr("Shows"),
            items: [...series.values()],
            captions,
        },
        {
            title: tr("Episodes"),
            items: items.filter(
                (i) => i.Type === "Episode" && !i.SeriesId?.trim(),
            ),
        },
        {
            title: trIn("other titles", "More"),
            items: items.filter(
                (i) => !["Movie", "Series", "Episode"].includes(i.Type),
            ),
        },
    ]
        .filter((r) => r.items.length)
        .map((r) => ({
            ...r,
            items: r.items.sort(
                (a, b) =>
                    year(b) - year(a) ||
                    (a.SortName ?? a.Name).localeCompare(b.SortName ?? b.Name),
            ),
        }));
}
const watchedAt = (i: Item) =>
    (i.UserData as { LastPlayedDate?: string } | undefined)?.LastPlayedDate ??
    "";
export function playItem<T extends FamilyItem>(
    item: T,
    next: T[],
    episodes: T[],
) {
    const available = episodes.filter((i) => !missing(i));
    if (item.Type === "Series" || item.Type === "Season") {
        const following = next.find((i) => !missing(i));
        // CAT-06b: a season goes on where the show does, else at the one started and watched last.
        const own =
            item.Type === "Series"
                ? following
                : (available.find((i) => i.Id === following?.Id) ??
                  available
                      .filter(
                          (i) =>
                              (i.UserData?.PlaybackPositionTicks ?? 0) > 0 &&
                              !i.UserData?.Played,
                      )
                      .reduce<T | undefined>(
                          (last, i) =>
                              last && watchedAt(last) >= watchedAt(i)
                                  ? last
                                  : i,
                          undefined,
                      ));
        return (
            own ??
            available.find((i) => !i.UserData?.Played) ??
            available[0] ??
            null
        );
    }
    return ["Movie", "Episode", "Video"].includes(item.Type) && !missing(item)
        ? item
        : null;
}
function hoursMinutes(h: number, m: number, whole = false) {
    if (h === 0)
        // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
        return tr("{m}m", { m });
    if (m === 0 && !whole)
        // For translators: a length in hours, as short as it can be.
        return tr("{h}h", { h });
    // For translators: a length in hours and minutes, as short as it can be.
    return tr("{h}h {m}m", { h, m });
}
function playVerb(resumes: boolean, code?: string | null) {
    if (code)
        return resumes
            ? tr("Resume {episode}", { episode: code })
            : tr("Play {episode}", { episode: code });
    // For translators: a button that goes on with a film or episode where the viewer stopped.
    if (resumes) return tr("Resume");
    // For translators: the button that starts a film or episode.
    return tr("Play");
}
export function playLabel(
    i: FamilyItem,
    target?: FamilyItem | null,
    finished = false,
) {
    if (missing(i)) return tr("Not in your library");
    if (finished && !["Series", "Season"].includes(i.Type))
        return tr("Play again");
    const pos = target?.UserData?.PlaybackPositionTicks ?? 0;
    if (
        !target ||
        !["Series", "Season"].includes(i.Type) ||
        target.Type !== "Episode"
    )
        return pos > 0 ? resumeLabel(pos) : playVerb(false);
    const name = episodeTitle(target);
    return [
        playVerb(pos > 0, episodeCode(target)),
        name && name !== "Untitled" && name !== tr("Untitled") ? name : null,
    ]
        .filter(Boolean)
        .join(" · ");
}
export function timeLeft(item: FamilyItem) {
    const pos = item.UserData?.PlaybackPositionTicks ?? 0,
        ticks = item.RunTimeTicks;
    if (pos <= 0 || missing(item) || !ticks || ticks < 1 || ticks > 864e9)
        return null;
    const minutes = Math.max(1, Math.ceil((ticks - pos) / 6e8));
    const h = Math.floor(minutes / 60),
        m = minutes % 60;
    // For translators: how much of a film or episode is still to play: "1h 53m left".
    return tr("{time} left", { time: hoursMinutes(h, m) });
}
export function primaryLabel(
    i: FamilyItem,
    target?: FamilyItem | null,
    finished = false,
) {
    const base = playLabel(i, target, finished);
    if (
        !target ||
        missing(i) ||
        (finished && !["Series", "Season"].includes(i.Type))
    )
        return base;
    const left = timeLeft(target);
    if (!["Series", "Season"].includes(i.Type))
        return left ? playVerb(true) + " · " + left : base;
    if (target.Type !== "Episode") return base;
    if (i.Type === "Season")
        return [
            playVerb((target.UserData?.PlaybackPositionTicks ?? 0) > 0),
            left,
        ]
            .filter(Boolean)
            .join(" · ");
    return i.Type === "Series" && left
        ? [playVerb(true, episodeCode(target)), left]
              .filter(Boolean)
              .join(" · ")
        : base;
}
export function resumeProgress(item: FamilyItem) {
    const pos = item.UserData?.PlaybackPositionTicks ?? 0;
    if (pos <= 0 || missing(item)) return null;
    const ticks = item.RunTimeTicks;
    const remain =
        ticks && ticks <= 864e9 && ticks > pos
            ? Math.floor((ticks - pos) / 6e8)
            : null;
    return {
        fraction: progress(item),
        remaining:
            remain == null
                ? null
                : tr("{time} left", {
                      time: hoursMinutes(
                          Math.floor(remain / 60),
                          remain % 60,
                          true,
                      ),
                  }),
    };
}
export function chapterCards(chapters: Chapter[]) {
    if (chapters.length < 2) return [];
    return chapters.map((c, index) => {
        const ticks = Math.max(0, c.StartPositionTicks);
        return {
            index,
            name: c.Name?.trim() || tr("Chapter {n}", { n: index + 1 }),
            start: clockLabel(ticks / 1e7),
            startTicks: ticks,
        };
    });
}
/** PLAY-67: what lies below the player's buttons. A group can't change episodes, so there it is the chapters. */
export function playerStrip(
    item: FamilyItem & { SeasonId?: string },
    chapters: number,
    alone = true,
    inList = false,
): "Titles" | "Episodes" | "Chapters" | null {
    if (alone && inList) return "Titles";
    if (
        alone &&
        item.Type === "Episode" &&
        item.SeriesId?.trim() &&
        item.SeasonId?.trim()
    )
        return "Episodes";
    return chapters >= 2 ? "Chapters" : null;
}
export function chapterTile(i: FamilyItem, index: number) {
    const c = i.Chapters?.[index],
        sources = i.Trickplay;
    if (!c || !sources) return null;
    const id = sources[i.Id]
        ? i.Id
        : Object.keys(sources).length === 1
          ? Object.keys(sources)[0]
          : null;
    if (!id) return null;
    const sizes = Object.values(sources[id])
        .filter(
            (t) =>
                [
                    t.Width,
                    t.Height,
                    t.TileWidth,
                    t.TileHeight,
                    t.ThumbnailCount,
                    t.Interval,
                ].every((v) => Number.isSafeInteger(v) && v > 0) &&
                t.Width * t.TileWidth * t.Height * t.TileHeight <= 32e6,
        )
        .sort((a, b) => a.Width - b.Width);
    const t = sizes.find((t) => t.Width >= 320) ?? sizes.at(-1);
    if (!t) return null;
    const frame = Math.max(
        0,
        Math.min(
            t.ThumbnailCount - 1,
            Math.floor(c.StartPositionTicks / 10000 / t.Interval),
        ),
    );
    const cells = t.TileWidth * t.TileHeight;
    return {
        id,
        size: t.Width,
        page: Math.floor(frame / cells),
        col: frame % t.TileWidth,
        row: Math.floor((frame % cells) / t.TileWidth),
        cols: t.TileWidth,
        rows: t.TileHeight,
    };
}
export function chapterArt(i: FamilyItem, index: number) {
    return i.Chapters?.[index]?.ImageTag?.trim()
        ? "ChapterImage"
        : chapterTile(i, index)
          ? "Trickplay"
          : "QuietTile";
}
export const chapterTimesOnly = (i: FamilyItem) =>
    !!i.Chapters?.length &&
    i.Chapters.every((_, index) => chapterArt(i, index) === "QuietTile");
export function chapterBackdrop(i: FamilyItem) {
    const tag = i.BackdropImageTags?.[0],
        parent = i.ParentBackdropImageTags?.[0];
    return tag?.trim()
        ? { itemId: i.Id, type: "Backdrop", tag }
        : i.ParentBackdropItemId?.trim() && parent?.trim()
          ? { itemId: i.ParentBackdropItemId, type: "Backdrop", tag: parent }
          : null;
}

export interface ActionOptions {
    itemType: string;
    isMissing?: boolean;
    hasProgress?: boolean;
    playsAgain?: boolean;
    playbackReturn?: boolean;
    canDownload?: boolean;
    canFindSubtitles?: boolean;
    hasTrailer?: boolean;
    pending?: boolean;
    canShuffle?: boolean;
}
export function actionSlots(o: ActionOptions) {
    if (!["Movie", "Episode", "Video", "Series", "Season"].includes(o.itemType))
        return [];
    const slots = [{ target: "primary", presentation: "primary" }];
    if (!o.isMissing && !o.playsAgain && (o.hasProgress || o.playbackReturn))
        slots.push({ target: "from-start", presentation: "icon" });
    const actions = ["played", "favorite"];
    if (!o.isMissing && !o.pending) {
        if (o.canDownload) actions.push("download");
        if (
            o.canFindSubtitles &&
            ["Movie", "Episode", "Video"].includes(o.itemType)
        )
            actions.push("subtitles");
        if (o.hasTrailer && ["Movie", "Series"].includes(o.itemType))
            actions.push("trailer");
        if (o.canShuffle && o.itemType === "Series") actions.push("shuffle");
    }
    return slots.concat(
        actions.map((target) => ({ target, presentation: "icon" })),
    );
}

export function catalogAnnouncement(
    item: FamilyItem & PresentationItem,
): string {
    const parts: string[] = [];
    const episode = item.Type === "Episode";
    const dated = episode && episodeCode(item) == null;
    parts.push(episode ? episodeTitle(item) : item.Name);
    const aired = airDate(item);
    if (episode) {
        if (item.SeriesName?.trim()) parts.push(item.SeriesName);
        if (dated) {
            if (aired) parts.push(aired);
        } else {
            if (item.ParentIndexNumber != null)
                parts.push(tr("Season {n}", { n: item.ParentIndexNumber }));
            if (item.IndexNumber != null)
                parts.push(tr("Episode {n}", { n: item.IndexNumber }));
        }
    }
    if (!(dated && aired != null) && item.ProductionYear != null) {
        parts.push(String(item.ProductionYear));
    }
    const empty = emptyContainer(item);
    const watched = Boolean(item.UserData?.Played) && !empty;
    if (watched) {
        parts.push(tr("Watched"));
    } else if (!empty && (item.UserData?.PlaybackPositionTicks ?? 0) > 0) {
        parts.push(resumeLabel(item.UserData!.PlaybackPositionTicks!));
    }
    if (!empty && item.UserData?.UnplayedItemCount != null) {
        parts.push(
            trn(
                item.UserData.UnplayedItemCount,
                "{n} unplayed",
                "{n} unplayed",
            ),
        );
    }
    if (item.UserData?.IsFavorite) parts.push(trIn("title", "Favorite"));
    return parts.join(", ");
}

export function playbackFinishedLine(title?: string | null): string {
    const name = title?.trim();
    return name
        ? tr("Finished. You watched {title} to the end.", { title: name })
        : tr("Finished. You watched this to the end.");
}

export type BadgeMediaStream = {
    Type?: string;
    Index?: number;
    IsExternal?: boolean;
    Width?: number | null;
    Height?: number | null;
    VideoRangeType?: string | null;
    Channels?: number | null;
    ChannelLayout?: string | null;
    AudioSpatialFormat?: string | null;
    Profile?: string | null;
};

export type BadgeMediaSource = {
    DefaultAudioStreamIndex?: number | null;
    MediaStreams?: BadgeMediaStream[];
};

const DOVI_RANGES = new Set([
    "DOVI",
    "DOVIWithHDR10",
    "DOVIWithHLG",
    "DOVIWithSDR",
    "DOVIWithEL",
    "DOVIWithHDR10Plus",
    "DOVIWithELHDR10Plus",
]);

export function mediaBadges(source?: BadgeMediaSource | null): string[] {
    if (!source) return [];
    const streams = source.MediaStreams ?? [];
    const video = streams.find((s) => s.Type === "Video" && !s.IsExternal);
    const audio =
        streams.find(
            (s) =>
                s.Type === "Audio" &&
                source.DefaultAudioStreamIndex != null &&
                s.Index === source.DefaultAudioStreamIndex,
        ) ?? streams.find((s) => s.Type === "Audio");
    const badges: string[] = [];
    if (video) {
        if ((video.Width ?? 0) >= 3200 || (video.Height ?? 0) >= 2000) {
            badges.push("4K");
        }
        const range = video.VideoRangeType;
        if (range && DOVI_RANGES.has(range)) badges.push("Dolby Vision");
        else if (range === "HDR10Plus") badges.push("HDR10+");
        else if (range === "HDR10") badges.push("HDR10");
        else if (range === "HLG") badges.push("HLG");
    }
    if (audio) {
        const layout = (audio.ChannelLayout ?? "").toLowerCase();
        if (layout.startsWith("7.1") || audio.Channels === 8)
            badges.push("7.1");
        else if (layout.startsWith("5.1") || audio.Channels === 6)
            badges.push("5.1");
        const format = audio.AudioSpatialFormat;
        const profile = audio.Profile ?? "";
        if (format != null) {
            if (format.toLowerCase() === "dolbyatmos") badges.push("Atmos");
            else if (format.toLowerCase() === "dtsx") badges.push("DTS:X");
        } else if (
            profile.toLowerCase().includes(
                // Not shown: how the server names it.
                "dolby atmos",
            )
        ) {
            badges.push("Atmos");
        } else if (profile.toLowerCase().includes("dts:x")) {
            badges.push("DTS:X");
        }
    }
    return badges;
}
