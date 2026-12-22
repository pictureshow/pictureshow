/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    createContext,
    useContext,
    useEffect,
    useState,
    useRef,
} from "react";
import { encode, Jellyfin, lyricLineAt, type Lyrics } from "@pictureshow/core";
import {
    MUSIC_SECTION_TITLES,
    albumArtistLine,
    trackArtistLine,
    playableTracks,
    musicRandomSongsRequest,
    musicArtistAlbumsRequest,
    musicGenreAlbumsRequest,
    musicSectionRequest,
    type MusicItem as Song,
    type MusicSection,
} from "../core/src/music-catalog";
import {
    musicSorts,
    musicHasLetters,
    musicBrowseRequest,
    musicFilterCount,
    MUSIC_SORT_META,
    type MusicFilter,
    type MusicSort,
} from "../core/src/music-browse";
import {
    musicPage,
    musicTracks,
    musicMix,
    musicPhoto,
    musicLetters,
    createPlaylist,
    renamePlaylist,
    addPlaylist,
    movePlaylist,
    removePlaylist,
    playlistCanEdit,
    type PlaylistTrack,
} from "./music-data";
import { musicCardKey, useMusicEngine, type MusicEngine } from "./music-engine";
import { PrivateImage, type CatalogDestination } from "./catalog";
import { Sheet } from "./sheet";
import { spatialKey } from "./navigation";
import "./music.css";

const clock = (s: number) =>
    Math.floor(s / 60) + ":" + String(Math.floor(s % 60)).padStart(2, "0");
const artist = (s: Song) =>
    trackArtistLine(s, s.AlbumArtist) ?? albumArtistLine(s);
type Music = {
    client: Jellyfin;
    m: MusicEngine;
    putAway: () => void;
    expand: () => void;
    options: (song: Song) => void;
};
const context = createContext<Music>(null!);
function Art({ song }: { song: Song }) {
    const { client } = useContext(context);
    return (
        <span
            className={
                "music-art " + (song.Type === "MusicArtist" ? "round" : "")
            }
        >
            <PrivateImage
                client={client}
                path={
                    "Items/" +
                    encode(song.AlbumId || song.Id) +
                    "/Images/Primary?maxWidth=450&quality=85"
                }
                lazy
            />
        </span>
    );
}
function Photo({ song }: { song: Song }) {
    const { client } = useContext(context);
    const [path, set] = useState<string>();
    useEffect(() => {
        let live = true;
        set(undefined);
        musicPhoto(client, song).then(
            (v) => {
                if (live) set(v);
            },
            () => {},
        );
        return () => {
            live = false;
        };
    }, [client, song.Id]);
    return (
        <div className="music-photo">
            {path ? (
                <PrivateImage client={client} path={path} />
            ) : (
                <Art song={song} />
            )}
        </div>
    );
}
function Words({ song }: { song: Song }) {
    const { client, m } = useContext(context),
        [lyrics, set] = useState<Lyrics | null>(),
        [error, fail] = useState(false);
    useEffect(() => {
        let live = true;
        client.lyrics(song.Id).then(
            (v) => {
                if (live) set(v);
            },
            () => {
                if (live) fail(true);
            },
        );
        return () => {
            live = false;
        };
    }, [client, song.Id]);
    const index = lyrics?.synced
        ? lyricLineAt(
              lyrics.lines.map((l) => l.startMs),
              m.position * 1000,
          )
        : -1;
    const ref = useRef<HTMLDivElement>(null);
    useEffect(() => {
        ref.current
            ?.querySelector("[aria-current=true]")
            ?.scrollIntoView({ block: "center", behavior: "smooth" });
    }, [index]);
    return (
        <div className="music-words" ref={ref}>
            {lyrics
                ? lyrics.lines.map((line, i) =>
                      lyrics.synced ? (
                          <button
                              key={i}
                              aria-current={i === index}
                              onClick={() => m.seek(line.startMs! / 1000)}
                          >
                              {line.text || "♪"}
                          </button>
                      ) : (
                          <p key={i}>{line.text}</p>
                      ),
                  )
                : error
                  ? "Could not load lyrics."
                  : lyrics === null
                    ? "No lyrics for this song."
                    : "Loading lyrics…"}
        </div>
    );
}
function Queue({ close }: { close: () => void }) {
    const { m } = useContext(context);
    return (
        <Sheet close={close} title="Up next">
            <button
                className="ps-choice"
                onClick={() => {
                    m.clear();
                    close();
                }}
            >
                Clear queue
            </button>
            {m.items.map((s, i) => (
                <div
                    className="ps-line"
                    key={i}
                    draggable
                    onDragStart={(e) =>
                        e.dataTransfer.setData("text/plain", String(i))
                    }
                    onDragOver={(e) => e.preventDefault()}
                    onDrop={(e) => {
                        e.preventDefault();
                        const from = Number(
                            e.dataTransfer.getData("text/plain"),
                        );
                        if (
                            Number.isInteger(from) &&
                            from >= 0 &&
                            from < m.items.length
                        )
                            m.move(from, i);
                    }}
                >
                    <button
                        aria-current={m.index === i}
                        onClick={() => m.jump(i)}
                    >
                        {s.Name}
                        <small>{artist(s)}</small>
                    </button>
                    <button
                        disabled={!i}
                        aria-label="Move up"
                        onClick={() => m.move(i, i - 1)}
                    >
                        ↑
                    </button>
                    <button
                        disabled={i === m.items.length - 1}
                        aria-label="Move down"
                        onClick={() => m.move(i, i + 1)}
                    >
                        ↓
                    </button>
                    <button
                        aria-label={"Remove " + s.Name}
                        onClick={() => m.remove(i)}
                    >
                        ×
                    </button>
                </div>
            ))}
        </Sheet>
    );
}
function Now({ song, close }: { song: Song; close: () => void }) {
    const { m, options } = useContext(context),
        ref = useRef<HTMLDialogElement>(null),
        [queue, Q] = useState(false),
        [words, W] = useState(false),
        start = useRef(0);
    React.useLayoutEffect(() => {
        const el = ref.current!;
        const previous = document.activeElement;
        el.showModal();
        el.querySelector<HTMLElement>(".music-play")?.focus();
        return () => {
            el.close();
            if (previous instanceof HTMLElement && previous.isConnected)
                previous.focus({ preventScroll: true });
        };
    }, []);
    return (
        <dialog
            className="music-now"
            aria-label="Now playing"
            ref={ref}
            onCancel={(e) => {
                e.preventDefault();
                words ? W(false) : close();
            }}
            onTouchStart={(e) => (start.current = e.touches[0].clientY)}
            onTouchEnd={(e) => {
                if (!words && start.current - e.changedTouches[0].clientY > 70)
                    Q(true);
            }}
            onKeyDown={(e) => {
                if (e.defaultPrevented || e.target instanceof HTMLSelectElement)
                    return;
                if (
                    e.key === "ArrowDown" &&
                    (e.target as HTMLElement).closest(".music-transport")
                ) {
                    e.preventDefault();
                    Q(true);
                    return;
                }
                spatialKey(e.nativeEvent, () => (words ? W(false) : close()));
            }}
        >
            <Photo song={song} />
            <div className="music-top">
                <button aria-label="Back to browsing" onClick={close}>
                    ⌄
                </button>
                <button aria-pressed={words} onClick={() => W(!words)}>
                    Lyrics
                </button>
                <MusicQuality />
            </div>
            {words && <Words key={song.Id} song={song} />}
            <div className="music-bottom">
                <div className="music-title">
                    <Art song={song} />
                    <div>
                        <h2>{song.Name}</h2>
                        {artist(song)}
                        <small>{song.Album}</small>
                    </div>
                    <button
                        aria-label="Song options"
                        onClick={() => options(song)}
                    >
                        •••
                    </button>
                </div>
                {m.error && <p role="alert">{m.error}</p>}
                <input
                    type="range"
                    aria-label="Song position"
                    max={m.duration || 1}
                    value={Math.min(m.duration || 1, m.position)}
                    step=".1"
                    onChange={(e) => m.seek(+e.target.value)}
                />
                <div className="music-times">
                    <span>{clock(m.position)}</span>
                    <span>{m.output?.label}</span>
                    <span>{clock(m.duration)}</span>
                </div>
                <div className="music-transport">
                    <button
                        aria-label="Shuffle"
                        aria-pressed={m.shuffle}
                        onClick={m.toggleShuffle}
                    >
                        ⤨
                    </button>
                    <button
                        aria-label="Previous song"
                        onClick={() => m.step(-1)}
                    >
                        ◀◀
                    </button>
                    <button
                        className="music-play"
                        aria-label={m.playing ? "Pause" : "Play"}
                        onClick={m.toggle}
                    >
                        {m.playing ? "Ⅱ" : "▶"}
                    </button>
                    <button aria-label="Next song" onClick={() => m.step(1)}>
                        ▶▶
                    </button>
                    <button
                        aria-label={"Repeat " + m.repeat}
                        aria-pressed={m.repeat !== "off"}
                        onClick={m.cycleRepeat}
                    >
                        {m.repeat === "one" ? "↻¹" : "↻"}
                    </button>
                </div>
                <button className="music-up" onClick={() => Q(true)}>
                    Up next　{m.items[m.index + 1]?.Name}
                    <span>☷</span>
                </button>
            </div>
            {queue && <Queue close={() => Q(false)} />}
        </dialog>
    );
}
function SongMenu({ song, close }: { song: Song; close: () => void }) {
    const { m, client, expand } = useContext(context),
        [name, N] = useState(""),
        [lists, L] = useState<Song[]>(),
        [message, M] = useState("");
    const run = async (fn: () => Promise<unknown>) => {
        try {
            await fn();
            close();
        } catch {
            M(
                "Could not complete this action. Check your access and try again.",
            );
        }
    };
    return (
        <Sheet title={song.Name} close={close}>
            <button
                className="ps-choice"
                onClick={() => {
                    m.enqueue([song], true);
                    close();
                }}
            >
                Play next
            </button>
            <button
                className="ps-choice"
                onClick={() => {
                    m.enqueue([song]);
                    close();
                }}
            >
                Add to queue
            </button>
            <button
                className="ps-choice"
                onClick={() =>
                    run(async () => {
                        m.play(await musicMix(client, song.Id));
                        expand();
                    })
                }
            >
                Instant mix
            </button>
            <button
                className="ps-choice"
                onClick={() =>
                    musicPage(
                        client,
                        musicSectionRequest("PLAYLISTS", ""),
                    ).then(
                        (r) => L(r.Items),
                        () => M("Could not load playlists."),
                    )
                }
            >
                Add to playlist<span>›</span>
            </button>
            {lists && (
                <>
                    <input
                        aria-label="New playlist name"
                        placeholder="New playlist name"
                        value={name}
                        onChange={(e) => N(e.target.value)}
                    />
                    <button
                        disabled={!name.trim()}
                        onClick={() =>
                            run(() =>
                                createPlaylist(client, name.trim(), [song.Id]),
                            )
                        }
                    >
                        Create playlist
                    </button>
                    {lists.map((i) => (
                        <button
                            className="ps-choice"
                            key={i.Id}
                            onClick={() =>
                                run(() => addPlaylist(client, i.Id, [song.Id]))
                            }
                        >
                            {i.Name}
                        </button>
                    ))}
                </>
            )}
            {message && <p role="alert">{message}</p>}
        </Sheet>
    );
}
// A TV has a keyboard-reachable card instead of a floating bar on Home.
const listening = createContext(false);
export const useListeningCard = () => useContext(listening);
export function ListeningHero() {
    const { m } = useContext(context);
    if (!m.track) return null;
    return (
        <div className="home-hero" aria-label="Featured song">
            <Photo song={m.track} />
            <div className="home-hero-copy">
                <h2 className="home-title">{m.track.Name}</h2>
                <div className="home-episode">{artist(m.track)}</div>
                <p className="home-facts">
                    {m.playing ? "Playing" : "Paused"} at {clock(m.position)}
                    {m.track.Album && " on " + m.track.Album}
                </p>
                <p className="home-summary">Hold OK to put away</p>
            </div>
        </div>
    );
}
export function ListeningCard({
    select,
    standalone = false,
}: {
    select: () => void;
    standalone?: boolean;
}) {
    const { m, expand, putAway } = useContext(context);
    const held = useRef<number | undefined>(undefined);
    if (!m.track) return null;
    const open = () => {
        if (!m.playing) m.toggle();
        expand();
    };
    const card = (
        <li>
            <button
                className="catalog-card listening-card"
                data-focus="listening"
                tabIndex={standalone ? 0 : -1}
                onFocus={select}
                onPointerEnter={select}
                onClick={open}
                onBlur={() => {
                    held.current = undefined;
                }}
                onKeyDown={(e) => {
                    if (e.key !== "Enter") return;
                    e.preventDefault();
                    if (!e.repeat) held.current = performance.now();
                }}
                onKeyUp={(e) => {
                    if (e.key !== "Enter" || held.current == null) return;
                    e.preventDefault();
                    const long = performance.now() - held.current >= 550;
                    held.current = undefined;
                    if (!long) return open();
                    const root = standalone
                        ? document
                        : e.currentTarget.closest("ul");
                    root?.querySelector<HTMLElement>(
                        ".catalog-card:not(.listening-card)",
                    )?.focus();
                    putAway();
                }}
            >
                <span className="catalog-art">
                    <Art song={m.track} />
                    <strong aria-hidden="true">{m.playing ? "Ⅱ" : "▶"}</strong>
                </span>
                <span className="catalog-card-title">{m.track.Name}</span>
                <span className="catalog-muted">
                    {artist(m.track)} · {m.playing ? "Playing" : "Paused"}
                </span>
            </button>
        </li>
    );
    if (!standalone) return card;
    return (
        <section
            className="catalog-shelf catalog-resume-shelf"
            aria-label="Continue listening"
        >
            <h2>Continue listening</h2>
            <ul className="catalog-cards" data-shelf="listening">
                {card}
            </ul>
        </section>
    );
}

export function MusicHost({
    onError,
    client,
    video,
    children,
}: {
    client: Jellyfin;
    video: boolean;
    onError: (e: unknown) => void;
    children: React.ReactNode;
}) {
    const m = useMusicEngine(client, video, onError),
        [full, F] = useState(false),
        [menu, options] = useState<Song>();
    const key = musicCardKey(client.account!);
    const [away, hide] = useState(() => {
        try {
            return localStorage.getItem(key) === "1";
        } catch {
            return false;
        }
    });
    const [tv, wide] = useState(
        () => matchMedia("(min-width: 1600px)").matches,
    );
    useEffect(() => {
        const query = matchMedia("(min-width: 1600px)");
        const change = () => wide(query.matches);
        query.addEventListener("change", change);
        return () => query.removeEventListener("change", change);
    }, []);
    function putAway() {
        hide(true);
        try {
            localStorage.setItem(key, "1");
        } catch {}
    }
    useEffect(() => {
        if (!m.playing) return;
        hide(false);
        try {
            localStorage.removeItem(key);
        } catch {}
    }, [key, m.playing, m.track?.Id]);
    useEffect(() => {
        if (video || !m.track) F(false);
    }, [video, m.track?.Id]);
    return (
        <context.Provider
            value={{ client, m, expand: () => F(true), options, putAway }}
        >
            <listening.Provider value={tv && !!m.track && !away}>
                {children}
            </listening.Provider>
            {m.error && !m.track && (
                <p className="music-mini" role="alert">
                    {m.error}
                </p>
            )}
            {!video &&
                m.track &&
                (full ? (
                    <Now song={m.track} close={() => F(false)} />
                ) : (
                    <div className="music-mini">
                        <button onClick={() => F(true)}>
                            <Art song={m.track} />
                            <span>
                                {m.track.Name}
                                <small>{artist(m.track)}</small>
                            </span>
                        </button>
                        <button
                            aria-label={
                                m.playing ? "Pause music" : "Play music"
                            }
                            onClick={m.toggle}
                        >
                            {m.playing ? "Ⅱ" : "▶"}
                        </button>
                        <button
                            aria-label="Next song"
                            onClick={() => m.step(1)}
                        >
                            ▶▶
                        </button>
                    </div>
                ))}
            {menu && <SongMenu song={menu} close={() => options(undefined)} />}
        </context.Provider>
    );
}

type Open = (s: Song) => void;
function Covers({ items, open }: { items: Song[]; open: Open }) {
    const { m, expand } = useContext(context);
    return (
        <div className="music-grid">
            {items.map((s, i) => (
                <button
                    key={s.Id}
                    data-focus={"music:" + s.Id}
                    data-autofocus={i === 0 || undefined}
                    onClick={() => {
                        if (s.Type === "Audio") {
                            const songs = playableTracks(
                                items.filter((x) => x.Type === "Audio"),
                            );
                            m.play(songs, songs.indexOf(s));
                            expand();
                        } else open(s);
                    }}
                >
                    <Art song={s} />
                    <strong>{s.Name}</strong>
                    <small>{albumArtistLine(s) || s.ProductionYear}</small>
                </button>
            ))}
        </div>
    );
}
type Browse = {
    section: MusicSection;
    sort: MusicSort;
    filter: MusicFilter;
    term: string;
    offset: number;
};
const memo = new WeakMap<Jellyfin, Map<string, Browse>>();
function Library({ item, open }: { item: Song; open: Open }) {
    const { m, client, expand } = useContext(context);
    const [state, S] = useState<Browse>(
        () =>
            memo.get(client)?.get(item.Id) ?? {
                section: "ALBUMS",
                sort: "TITLE",
                filter: {},
                term: "",
                offset: 0,
            },
    );
    const { section, sort, filter, term, offset } = state;
    const [items, I] = useState<Song[]>([]),
        [total, T] = useState(0),
        [letters, A] = useState<Record<string, number>>({}),
        [genres, G] = useState<Song[]>([]),
        [busy, B] = useState(true),
        [error, E] = useState(""),
        [filtering, F] = useState(false);
    const patch = (p: Partial<Browse>) => S({ ...state, offset: 0, ...p });
    useEffect(() => {
        if (!memo.has(client)) memo.set(client, new Map());
        memo.get(client)!.set(item.Id, state);
        let live = true;
        B(true);
        E("");
        I([]);
        const timer = setTimeout(
            async () => {
                try {
                    const r = musicBrowseRequest(
                        section,
                        item.Id,
                        sort,
                        filter,
                        offset,
                    );
                    if (term.trim()) r.parameters.searchTerm = term.trim();
                    const page = await musicPage(client, r);
                    if (live) {
                        I(page.Items);
                        T(page.TotalRecordCount);
                    }
                } catch {
                    if (live) E("Could not load music.");
                } finally {
                    if (live) B(false);
                }
            },
            term ? 300 : 0,
        );
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [client, item.Id, state]);
    useEffect(() => {
        let live = true;
        A({});
        if (!term && musicHasLetters(section, sort) && total > 60)
            musicLetters(client, section, item.Id, filter, total).then(
                (v) => {
                    if (live) A(v);
                },
                () => {},
            );
        return () => {
            live = false;
        };
    }, [client, item.Id, section, term, sort, filter, total]);
    return (
        <section className="music-library">
            <div className="music-top">
                <h1>{item.Name}</h1>
                <button
                    onClick={() =>
                        musicPage(
                            client,
                            musicRandomSongsRequest(item.Id),
                        ).then(
                            (r) => {
                                m.play(playableTracks(r.Items), 0, true);
                                expand();
                            },
                            () => E("Could not shuffle."),
                        )
                    }
                >
                    Shuffle
                </button>
            </div>
            <div className="catalog-tabs">
                {(Object.keys(MUSIC_SECTION_TITLES) as MusicSection[]).map(
                    (s) => (
                        <button
                            key={s}
                            aria-pressed={section === s}
                            onClick={() =>
                                patch({
                                    section: s,
                                    sort: "TITLE",
                                    filter: {},
                                    term: "",
                                })
                            }
                        >
                            {MUSIC_SECTION_TITLES[s]}
                        </button>
                    ),
                )}
            </div>
            <div className="ps-options">
                <input
                    type="search"
                    aria-label="Search music"
                    placeholder="Search music"
                    value={term}
                    onChange={(e) => patch({ term: e.target.value })}
                />
                <select
                    aria-label="Sort music"
                    value={sort}
                    onChange={(e) =>
                        patch({ sort: e.target.value as MusicSort })
                    }
                >
                    {musicSorts(section).map((s) => (
                        <option key={s} value={s}>
                            {MUSIC_SORT_META[s].title}
                        </option>
                    ))}
                </select>
                <button
                    onClick={() => {
                        F(true);
                        musicPage(
                            client,
                            musicSectionRequest("GENRES", item.Id),
                        ).then(
                            (p) => G(p.Items),
                            () => E("Could not load genres."),
                        );
                    }}
                >
                    Filter
                    {musicFilterCount(filter)
                        ? " · " + musicFilterCount(filter)
                        : ""}
                </button>
            </div>
            {filtering && (
                <Sheet title="Filter music" close={() => F(false)}>
                    <button
                        className="ps-choice"
                        aria-pressed={!!filter.favorites}
                        onClick={() =>
                            patch({
                                filter: {
                                    ...filter,
                                    favorites: !filter.favorites,
                                },
                            })
                        }
                    >
                        Favorites<span>{filter.favorites ? "On" : "Off"}</span>
                    </button>
                    <label className="ps-line">
                        Genre
                        <select
                            value={filter.genreId ?? ""}
                            onChange={(e) =>
                                patch({
                                    filter: {
                                        ...filter,
                                        genreId: e.target.value || null,
                                        genre: genres.find(
                                            (g) => g.Id === e.target.value,
                                        )?.Name,
                                    },
                                })
                            }
                        >
                            <option value="">Any</option>
                            {genres.map((g) => (
                                <option key={g.Id} value={g.Id}>
                                    {g.Name}
                                </option>
                            ))}
                        </select>
                    </label>
                    <label className="ps-line">
                        Decade
                        <select
                            value={filter.decade ?? ""}
                            onChange={(e) =>
                                patch({
                                    filter: {
                                        ...filter,
                                        decade: +e.target.value || null,
                                    },
                                })
                            }
                        >
                            <option value="">Any</option>
                            {Array.from(
                                { length: 13 },
                                (_, i) =>
                                    Math.floor(new Date().getFullYear() / 10) *
                                        10 -
                                    i * 10,
                            ).map((y) => (
                                <option key={y} value={y}>
                                    {y}s
                                </option>
                            ))}
                        </select>
                    </label>
                    <button onClick={() => patch({ filter: {} })}>
                        Clear all
                    </button>
                </Sheet>
            )}
            {busy ? (
                <p role="status">Loading music…</p>
            ) : error ? (
                <button onClick={() => S({ ...state })}>{error} Retry</button>
            ) : (
                <>
                    <div className="music-times">
                        <span>
                            {total}{" "}
                            {MUSIC_SECTION_TITLES[section].toLowerCase()}
                        </span>
                        <span>
                            {items.length ? offset + 1 : 0} –{" "}
                            {offset + items.length}
                        </span>
                    </div>
                    <div className="music-letters">
                        {Object.entries(letters).map(([l, start]) => (
                            <button
                                key={l}
                                onClick={() => patch({ offset: start })}
                            >
                                {l}
                            </button>
                        ))}
                    </div>
                    <Covers items={items} open={open} />
                    <div className="ps-options">
                        {offset > 0 && (
                            <button
                                onClick={() =>
                                    patch({ offset: Math.max(0, offset - 60) })
                                }
                            >
                                Previous
                            </button>
                        )}
                        {offset + items.length < total && (
                            <button
                                onClick={() =>
                                    patch({ offset: offset + items.length })
                                }
                            >
                                Next
                            </button>
                        )}
                    </div>
                </>
            )}
        </section>
    );
}

const scopes = new WeakMap<
    Jellyfin,
    Map<string, { library: string; section?: MusicSection }>
>();
export function MusicPage({
    item,
    navigate,
}: {
    item: Song;
    navigate: (r: CatalogDestination) => void;
}) {
    const { client, m, expand, options } = useContext(context);
    const library =
        item.CollectionType === "music"
            ? item.Id
            : (scopes.get(client)?.get(item.Id)?.library ?? "");
    const role =
        scopes.get(client)?.get(item.Id)?.section === "ARTISTS"
            ? "ARTIST"
            : "ALBUM_ARTIST";
    function open(s: Song) {
        if (!scopes.has(client)) scopes.set(client, new Map());
        scopes.get(client)!.set(s.Id, {
            library,
            section: memo.get(client)?.get(library)?.section,
        });
        navigate({ kind: "detail", id: s.Id });
    }
    const [tracks, T] = useState<PlaylistTrack[]>(),
        [albums, A] = useState<Song[]>([]),
        [error, E] = useState(""),
        [editable, D] = useState(false),
        [name, N] = useState(item.Name),
        [renaming, R] = useState(false),
        [favorite, F] = useState(!!item.UserData?.IsFavorite);
    useEffect(() => {
        if (item.CollectionType === "music") return;
        let live = true;
        musicTracks(client, item, library, role).then(
            (v) => {
                if (live) T(v);
            },
            () => {
                if (live) E("Could not load tracks.");
            },
        );
        if (item.Type === "Playlist")
            playlistCanEdit(client, item.Id).then(
                (v) => {
                    if (live) D(v);
                },
                () => {},
            );
        const request =
            item.Type === "MusicArtist"
                ? musicArtistAlbumsRequest(item.Id, role, library)
                : item.Type === "MusicGenre" || item.Type === "Genre"
                  ? musicGenreAlbumsRequest(item.Id, library)
                  : null;
        if (request)
            musicPage(client, request).then(
                (r) => {
                    if (live) A(r.Items);
                },
                () => {},
            );
        return () => {
            live = false;
        };
    }, [client, item.Id]);
    if (item.CollectionType === "music")
        return <Library item={item} open={open} />;
    const songs = playableTracks(tracks ?? []),
        active = songs.some((i) => i.Id === m.track?.Id);
    const start = (index = 0, shuffle = false) => {
        m.play(songs, index, shuffle);
        expand();
    };
    const edit = (operation: Promise<Song[]>) =>
        operation.then(T, () => E("Could not edit this playlist."));
    return (
        <div className="music-detail">
            <div className="music-hero">
                <Photo
                    song={
                        item.Type === "Playlist" && songs.length
                            ? songs[0]
                            : item
                    }
                />
                <div className="music-title">
                    <Art song={item} />
                    <div>
                        <h1>{name}</h1>
                        {artist(item)}
                        <small>
                            {[
                                item.ProductionYear,
                                tracks && tracks.length + " songs",
                            ]
                                .filter(Boolean)
                                .join(" · ")}
                        </small>
                    </div>
                </div>
                <div className="ps-options">
                    <button
                        className="music-start"
                        data-autofocus
                        disabled={!songs.length}
                        onClick={() => (active ? expand() : start())}
                    >
                        {active ? "Now playing" : "▶　Play"}
                    </button>
                    <button
                        disabled={!songs.length}
                        onClick={() => start(0, true)}
                    >
                        Shuffle
                    </button>
                    <button
                        aria-pressed={favorite}
                        aria-label="Favorite"
                        onClick={async () => {
                            try {
                                await client.request(
                                    "UserFavoriteItems/" +
                                        encode(item.Id) +
                                        "?userId=" +
                                        encode(client.account!.user.Id),
                                    undefined,
                                    favorite ? "DELETE" : "POST",
                                );
                                F(!favorite);
                            } catch {
                                E("Could not update favorites.");
                            }
                        }}
                    >
                        {favorite ? "♥" : "♡"}
                    </button>
                    <button
                        onClick={() =>
                            musicMix(client, item.Id).then(
                                (v) => {
                                    m.play(v);
                                    expand();
                                },
                                () => E("Could not start a mix."),
                            )
                        }
                    >
                        Instant mix
                    </button>
                    {editable && (
                        <button onClick={() => R(true)}>Rename</button>
                    )}
                </div>
                {renaming && (
                    <Sheet title="Rename playlist" close={() => R(false)}>
                        <form
                            onSubmit={(e) => {
                                e.preventDefault();
                                const value = String(
                                    new FormData(e.currentTarget).get("name"),
                                ).trim();
                                if (value)
                                    renamePlaylist(client, item.Id, value).then(
                                        () => {
                                            N(value);
                                            R(false);
                                        },
                                        () => E("Could not rename playlist."),
                                    );
                            }}
                        >
                            <input
                                name="name"
                                aria-label="Playlist name"
                                required
                                defaultValue={name}
                            />
                            <button>Save</button>
                        </form>
                    </Sheet>
                )}
                {error && <p role="alert">{error}</p>}
            </div>
            <div className="music-tracks">
                {albums.length > 0 && <Covers items={albums} open={open} />}
                {tracks?.map((s, i) => (
                    <div className="music-track" key={s.PlaylistItemId ?? i}>
                        <button
                            aria-current={m.track?.Id === s.Id}
                            disabled={!songs.includes(s)}
                            onClick={() => start(songs.indexOf(s))}
                        >
                            <span>{i + 1}</span>
                            <strong>{s.Name}</strong>
                            <span>{clock((s.RunTimeTicks ?? 0) / 1e7)}</span>
                        </button>
                        {editable && s.PlaylistItemId && (
                            <>
                                <button
                                    disabled={!i}
                                    aria-label="Move earlier"
                                    onClick={() =>
                                        edit(
                                            movePlaylist(
                                                client,
                                                item.Id,
                                                s.PlaylistItemId!,
                                                i - 1,
                                            ),
                                        )
                                    }
                                >
                                    ↑
                                </button>
                                <button
                                    aria-label="Remove from playlist"
                                    onClick={() =>
                                        edit(
                                            removePlaylist(
                                                client,
                                                item.Id,
                                                s.PlaylistItemId!,
                                            ),
                                        )
                                    }
                                >
                                    ×
                                </button>
                            </>
                        )}
                        <button
                            aria-label={"Options for " + s.Name}
                            onClick={() => options(s)}
                        >
                            •••
                        </button>
                    </div>
                )) ??
                    (!error && <p>Loading songs…</p>)}
            </div>
        </div>
    );
}

export function MusicQuality() {
    const { m } = useContext(context);
    return (
        <select
            aria-label="Music quality"
            value={m.quality}
            onChange={(e) => m.setQuality(e.target.value)}
        >
            <option value="auto">Auto</option>
            <option value="original">Original</option>
            <option value="256">256 kbps</option>
            <option value="128">128 kbps</option>
        </select>
    );
}
