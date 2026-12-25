/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import {
    ClientError,
    encode,
    type Item,
    type Jellyfin,
    type Source,
} from "@pictureshow/core";
import type { CatalogItem } from "./catalog";
import { Icon, type IconName } from "./icons";
import { playerTrackLabels } from "./player-track-labels";
import { Sheet } from "./sheet";
import { ActionFace } from "./title-parts";
import {
    canPutBack,
    putBackInWatching,
    removedNote,
    takeOutOfWatching,
    watchingChanged,
} from "./watching";

type Place =
    | "menu"
    | "playlists"
    | "newPlaylist"
    | "collections"
    | "newCollection"
    | "rating"
    | "file";
type List = { Id: string; Name: string; MediaType?: string };
type Likes = boolean | null;

const PLAYLISTS_ASKED = 8;

/** Whether the server lets this viewer change its collections; no when it won't say. */
async function managesCollections(client: Jellyfin) {
    try {
        const { Policy } = await client.catalog<{
            Policy?: {
                IsAdministrator?: boolean;
                EnableCollectionManagement?: boolean;
            };
        }>("Users/Me");
        return !!(
            Policy?.IsAdministrator || Policy?.EnableCollectionManagement
        );
    } catch {
        return false;
    }
}
async function mayEdit(client: Jellyfin, playlist: string) {
    try {
        const right = await client.catalog<{ CanEdit?: boolean }>(
            `Playlists/${encode(playlist)}/Users/${encode(client.account!.user.Id)}`,
        );
        return right.CanEdit === true;
    } catch (error) {
        // One the server gives no answer for stays in the list; it says no when it is chosen.
        return !(
            error instanceof ClientError && [403, 404].includes(error.status!)
        );
    }
}
/** The viewer's playlists for video, or the server's collections, by name. */
async function lists(client: Jellyfin, collections: boolean) {
    const { Items } = await client.catalog<{ Items: List[] }>(
        "Items?" +
            new URLSearchParams({
                includeItemTypes: collections ? "BoxSet" : "Playlist",
                recursive: "true",
                sortBy: "SortName",
                sortOrder: "Ascending",
                limit: "500",
                enableUserData: "false",
            }),
    );
    if (collections) return Items;
    const video = Items.filter((i) => i.MediaType?.toLowerCase() !== "audio"),
        own: List[] = [];
    for (let i = 0; i < video.length; i += PLAYLISTS_ASKED) {
        const some = video.slice(i, i + PLAYLISTS_ASKED),
            rights = await Promise.all(some.map((v) => mayEdit(client, v.Id)));
        own.push(...some.filter((_, n) => rights[n]));
    }
    return own;
}
const post = (client: Jellyfin, path: string, body?: unknown) =>
    client.request<unknown>(path, body, "POST");
/** A new playlist is its maker's alone (MUS-09); a collection belongs to the server. */
const create = (
    client: Jellyfin,
    collections: boolean,
    name: string,
    item: string,
) =>
    collections
        ? post(
              client,
              "Collections?" + new URLSearchParams({ name, ids: item }),
          )
        : post(client, "Playlists", {
              Name: name,
              MediaType: "Video",
              UserId: client.account!.user.Id,
              Ids: [item],
              IsPublic: false,
          });

/** What a person might want to know about the file, in the order they would ask. */
function fileFacts(source: Source & { Path?: string; Size?: number }) {
    const facts: [string, string][] = [],
        number = (n: number, digits: number) =>
            n.toLocaleString(undefined, {
                minimumFractionDigits: digits,
                maximumFractionDigits: digits,
            }),
        streams = source.MediaStreams ?? [],
        named = (type: string) => {
            const own = streams.filter((s) => s.Type === type);
            return playerTrackLabels(own).join("\n");
        };
    const name = source.Path?.split(/[\\/]/).at(-1);
    if (name) facts.push(["Name", name]);
    if (source.Size) facts.push(["Size", number(source.Size / 1e9, 2) + " GB"]);
    const video = streams.find((s) => s.Type === "Video") as
        | (NonNullable<Source["MediaStreams"]>[number] & {
              RealFrameRate?: number;
              AverageFrameRate?: number;
              VideoRangeType?: string;
          })
        | undefined;
    if (video) {
        const rate = video.RealFrameRate ?? video.AverageFrameRate;
        facts.push([
            "Video",
            [
                video.Codec?.toUpperCase(),
                video.Width && video.Height
                    ? `${video.Width} × ${video.Height}`
                    : "",
                rate ? +rate.toPrecision(3) + " fps" : "",
                video.VideoRangeType,
            ]
                .filter(Boolean)
                .join(" · "),
        ]);
    }
    if (source.Bitrate)
        facts.push(["Bitrate", number(source.Bitrate / 1e6, 1) + " Mbps"]);
    if (named("Audio")) facts.push(["Audio", named("Audio")]);
    if (named("Subtitle")) facts.push(["Subtitles", named("Subtitle")]);
    if (source.Container)
        facts.push(["Container", source.Container.toUpperCase()]);
    return facts;
}

export type MenuExtra = {
    label: string;
    icon: IconName;
    run: () => void;
    /** Only where the page itself has no room for it. */
    phone?: boolean;
};
/** Everything a title offers beyond its buttons, in one order, and only what applies to it. */
export function TitleMenu({
    client,
    item,
    source,
    playAll,
    season,
    changed,
    more = [],
}: {
    /** What the page offers besides, first. */
    more?: MenuExtra[];
    client: Jellyfin;
    item: CatalogItem;
    /** The file the page is about to play. */
    source?: Source;
    /** A show somebody has begun: its first episode, from the start. */
    playAll?: () => void;
    /** A season's page acts on its episodes; the season as a whole is changed here (CAT-06b). */
    season?: { label: string; run: () => void }[];
    /** The title's place was cleared or restored. */
    changed: () => void;
}) {
    const [place, setPlace] = useState<Place>(),
        [choices, setChoices] = useState<List[]>(),
        [note, setNote] = useState(""),
        [name, setName] = useState(""),
        [collects, setCollects] = useState(false),
        [likes, setLikes] = useState<Likes>(
            (item.UserData as { Likes?: boolean } | undefined)?.Likes ?? null,
        );
    const page = useRef<HTMLDivElement>(null),
        busy = useRef(false),
        asked = useRef(0);
    const open = !!place;
    useEffect(() => {
        if (!open) return;
        let live = true;
        void managesCollections(client).then((v) => live && setCollects(v));
        return () => {
            live = false;
        };
    }, [client, open]);
    // Each page of the menu starts at its top; the first one leaves that to the sheet.
    useLayoutEffect(() => {
        page.current?.querySelector<HTMLElement>("[data-first]")?.focus();
    }, [place]);
    function go(next: Place | undefined) {
        const request = ++asked.current;
        setPlace(next);
        setNote("");
        setName("");
        if (next !== "playlists" && next !== "collections") return;
        setChoices(undefined);
        lists(client, next === "collections").then(
            (v) => request === asked.current && setChoices(v),
            (e) => {
                if (request !== asked.current) return;
                setChoices([]);
                setNote(refusal(e));
            },
        );
    }
    /** One change at a time: a second press while the server answers would send it twice. */
    async function task(run: () => Promise<unknown>, done: () => void) {
        if (busy.current) return;
        busy.current = true;
        try {
            await run();
            done();
        } catch (e) {
            setNote(refusal(e));
        } finally {
            busy.current = false;
        }
    }
    const refusal = (e: unknown) =>
        e instanceof ClientError && e.status === 403
            ? "Your account can't change this on the server."
            : e instanceof Error
              ? e.message
              : "The server didn't answer. Try again.";
    const add = (listName: string, send: () => Promise<unknown>) =>
        void task(send, () => {
            go("menu");
            setNote(`Added to ${listName}.`);
        });
    const rate = (value: Likes) =>
        void task(
            () =>
                client.request(
                    `UserItems/${encode(item.Id)}/Rating` +
                        (value === null ? "" : "?likes=" + value),
                    undefined,
                    value === null ? "DELETE" : "POST",
                ),
            () => {
                setLikes(value);
                setNote("");
            },
        );
    /** The title's page on the viewer's own server: anyone who can sign in there can open it. */
    const out = canPutBack(client, item.Id),
        started =
            ["Movie", "Episode", "Video"].includes(item.Type) &&
            (item.UserData?.PlaybackPositionTicks ?? 0) > 0;
    /** HOME-32. */
    const move = () =>
        void task(
            async () =>
                watchingChanged(
                    client,
                    await (out ? putBackInWatching : takeOutOfWatching)(
                        client,
                        item,
                    ),
                    !out,
                ),
            () => {
                setNote(out ? "" : removedNote(item));
                changed();
            },
        );
    async function share() {
        const { url, id } = client.server,
            link = `${url.replace(/\/+$/, "")}/web/#/details?id=${encode(item.Id)}&serverId=${encode(id)}`,
            title =
                item.Type === "Episode" && item.SeriesName
                    ? `${item.SeriesName} · ${item.Name}`
                    : item.Name;
        try {
            if (navigator.share) {
                await navigator.share({ title, url: link });
                go(undefined);
            } else {
                await navigator.clipboard.writeText(link);
                setNote("Link copied.");
            }
        } catch (e) {
            // Closing the share sheet is an answer too; a page without the clipboard shows the link instead.
            if ((e as Error).name !== "AbortError") setNote(link);
        }
    }
    const collections = place === "collections" || place === "newCollection",
        inside = place !== "menu",
        opens = <Icon name="chevron-right" />;
    const row = (
        label: string,
        onClick: () => void,
        extra?: React.ReactNode,
        first = false,
        icon?: IconName,
    ) => (
        <button
            className="ps-choice"
            data-first={first || undefined}
            onClick={onClick}
        >
            {icon && <Icon className="lead" name={icon} />}
            <span className="choice-name">{label}</span>
            {extra}
        </button>
    );
    const titles: Record<Place, string> = {
        menu: item.Name,
        playlists: "Add to playlist",
        newPlaylist: "New playlist",
        collections: "Add to collection",
        newCollection: "New collection",
        rating: "Rate",
        file: "File details",
    };
    return (
        <>
            <button
                className="action-tile"
                data-focus="more"
                aria-haspopup="dialog"
                onClick={() => go("menu")}
            >
                <ActionFace icon="more">More</ActionFace>
            </button>
            {place && (
                <Sheet
                    title={titles[place]}
                    close={() => go(undefined)}
                    back={
                        inside
                            ? () =>
                                  go(
                                      place === "newPlaylist"
                                          ? "playlists"
                                          : place === "newCollection"
                                            ? "collections"
                                            : "menu",
                                  )
                            : undefined
                    }
                >
                    <div ref={page} key={place}>
                        {place === "menu" && (
                            <>
                                {more.map((offer) => (
                                    <button
                                        key={offer.label}
                                        className={
                                            "ps-choice" +
                                            (offer.phone ? " phone-only" : "")
                                        }
                                        onClick={() => {
                                            go(undefined);
                                            offer.run();
                                        }}
                                    >
                                        <Icon
                                            className="lead"
                                            name={offer.icon}
                                        />
                                        <span className="choice-name">
                                            {offer.label}
                                        </span>
                                    </button>
                                ))}
                                {season?.map(({ label, run }, index) => (
                                    <button
                                        key={label}
                                        className="ps-choice"
                                        data-first={!index || undefined}
                                        onClick={() => {
                                            go(undefined);
                                            run();
                                        }}
                                    >
                                        <Icon
                                            className="lead"
                                            name={
                                                index
                                                    ? "heart-outline"
                                                    : "check"
                                            }
                                        />
                                        <span className="choice-name">
                                            {label}
                                        </span>
                                    </button>
                                ))}
                                {playAll &&
                                    row(
                                        "Play all from episode 1",
                                        () => {
                                            go(undefined);
                                            playAll();
                                        },
                                        undefined,
                                        true,
                                        "play",
                                    )}
                                {item.Type !== "Season" &&
                                    row(
                                        "Add to playlist",
                                        () => go("playlists"),
                                        opens,
                                        !playAll,
                                        "playlist",
                                    )}
                                {collects &&
                                    ["Movie", "Series", "Video"].includes(
                                        item.Type,
                                    ) &&
                                    row(
                                        "Add to collection",
                                        () => go("collections"),
                                        opens,
                                        undefined,
                                        "collections",
                                    )}
                                {item.Type !== "Season" &&
                                    row(
                                        "Rate",
                                        () => go("rating"),
                                        <>
                                            {likes !== null && (
                                                <span>
                                                    {likes
                                                        ? "Liked"
                                                        : "Not for me"}
                                                </span>
                                            )}
                                            {opens}
                                        </>,
                                        undefined,
                                        "thumb",
                                    )}
                                {(started || out) &&
                                    row(
                                        out
                                            ? "Put back in Continue watching"
                                            : "Remove from Continue watching",
                                        move,
                                        undefined,
                                        undefined,
                                        "history",
                                    )}
                                {item.Type !== "Season" &&
                                    row(
                                        "Share",
                                        () => void share(),
                                        undefined,
                                        undefined,
                                        "share",
                                    )}
                                {source &&
                                    row(
                                        "File details",
                                        () => go("file"),
                                        opens,
                                        undefined,
                                        "info",
                                    )}
                            </>
                        )}
                        {(place === "playlists" || place === "collections") && (
                            <>
                                {row(
                                    collections
                                        ? "New collection"
                                        : "New playlist",
                                    () =>
                                        go(
                                            collections
                                                ? "newCollection"
                                                : "newPlaylist",
                                        ),
                                    opens,
                                    true,
                                )}
                                {choices?.map((list) => (
                                    <button
                                        className="ps-choice"
                                        key={list.Id}
                                        onClick={() =>
                                            add(list.Name, () =>
                                                post(
                                                    client,
                                                    `${collections ? "Collections" : "Playlists"}/${encode(list.Id)}/Items?ids=${encode(item.Id)}`,
                                                ),
                                            )
                                        }
                                    >
                                        {list.Name}
                                    </button>
                                ))}
                                {!choices && <p role="status">Loading…</p>}
                            </>
                        )}
                        {(place === "newPlaylist" ||
                            place === "newCollection") && (
                            <form
                                onSubmit={(e) => {
                                    e.preventDefault();
                                    const typed = name.trim();
                                    if (typed)
                                        add(typed, () =>
                                            create(
                                                client,
                                                collections,
                                                typed,
                                                item.Id,
                                            ),
                                        );
                                }}
                            >
                                <label>
                                    Name
                                    <input
                                        data-first
                                        autoComplete="off"
                                        value={name}
                                        onChange={(e) =>
                                            setName(e.target.value)
                                        }
                                    />
                                </label>
                                <p className="muted">
                                    {collections
                                        ? "Everyone who can see this title sees the collection."
                                        : "Only you can see a new playlist."}
                                </p>
                                <button
                                    className="primary"
                                    disabled={!name.trim()}
                                >
                                    Create
                                </button>
                            </form>
                        )}
                        {place === "rating" &&
                            (
                                [
                                    [true, "I like it"],
                                    [false, "Not for me"],
                                    [null, "No rating"],
                                ] as const
                            ).map(([value, label]) => (
                                <button
                                    className="ps-choice"
                                    key={label}
                                    data-first={likes === value || undefined}
                                    aria-pressed={likes === value}
                                    onClick={() => rate(value)}
                                >
                                    {label}
                                    {likes === value && <Icon name="check" />}
                                </button>
                            ))}
                        {place === "file" && source && (
                            <dl className="file-facts" tabIndex={0} data-first>
                                {fileFacts(source).map(([term, words]) => (
                                    <div key={term}>
                                        <dt>{term}</dt>
                                        <dd>{words}</dd>
                                    </div>
                                ))}
                            </dl>
                        )}
                        {note && <p role="status">{note}</p>}
                    </div>
                </Sheet>
            )}
        </>
    );
}

/** Whether a show has been begun: then "Play" goes on, and starting over is a choice of its own. */
export const begun = (next: Item | undefined, first: Item) =>
    !!next && (next.Id !== first.Id || !!next.UserData?.PlaybackPositionTicks);
