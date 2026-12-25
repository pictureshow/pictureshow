/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Waiting } from "./waiting";
import React, {
    createContext,
    useContext,
    useEffect,
    useState,
    useRef,
} from "react";
import {
    clockLabel,
    counted,
    encode,
    Jellyfin,
    lyricLineAt,
    sentences,
    tr,
    trIn,
    trn,
    type Lyrics,
} from "@pictureshow/core";
import {
    MUSIC_PAGE,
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
    musicForYou,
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
    type MusicForYou,
    type PlaylistTrack,
} from "./music-data";
import { musicCardKey, useMusicEngine, type MusicEngine } from "./music-engine";
import { PrivateImage, type CatalogDestination } from "./catalog";
import { Sheet } from "./sheet";
import { Icon } from "./icons";
import { ActionFace, Lengths } from "./title-parts";
import { spatialKey } from "./navigation";
import { useLastInput } from "./last-input";
import "./music.css";

const artist = (s: Song) =>
    trackArtistLine(s, s.AlbumArtist) ?? albumArtistLine(s);
const playTime = (songs: Song[]) => {
    const minutes = Math.round(
        songs.reduce((sum, s) => sum + (s.RunTimeTicks ?? 0), 0) / 6e8,
    );
    return minutes < 60
        ? // For translators: how long an album plays, kept short: "54m", "1h 37m". h is hours, m is minutes.
          tr("{m}m", { m: Math.max(1, minutes) })
        : // For translators: a length in hours and minutes, as short as it can be.
          tr("{h}h {m}m", { h: Math.floor(minutes / 60), m: minutes % 60 });
};
type Music = {
    client: Jellyfin;
    m: MusicEngine;
    putAway: () => void;
    expand: () => void;
    options: (song: Song) => void;
    /** Opens the album or the artist a song belongs to. */
    visit: (id: string, artist?: boolean) => void;
    here?: string;
};
const context = createContext<Music>(null!);
function Art({ song, lazy = true }: { song: Song; lazy?: boolean }) {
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
                lazy={lazy}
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
        <div className="music-photo" data-cover={path ? undefined : ""}>
            {path ? (
                <PrivateImage client={client} path={path} />
            ) : (
                <Art song={song} lazy={false} />
            )}
        </div>
    );
}
/** A song's or album's heart, saved on the server. */
function useFavorite(song: Song, failed: (words: string) => void) {
    const { client } = useContext(context),
        [favorite, F] = useState(!!song.UserData?.IsFavorite);
    useEffect(() => F(!!song.UserData?.IsFavorite), [song.Id]);
    const toggle = async () => {
        try {
            await client.request(
                "UserFavoriteItems/" +
                    encode(song.Id) +
                    "?userId=" +
                    encode(client.account!.user.Id),
                undefined,
                favorite ? "DELETE" : "POST",
            );
            song.UserData = {
                ...song.UserData,
                IsFavorite: !favorite,
            } as Song["UserData"];
            F(!favorite);
        } catch {
            failed(tr("Could not update favorites."));
        }
    };
    return [favorite, toggle] as const;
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
                  ? tr("Could not load lyrics.")
                  : lyrics === null
                    ? tr("No lyrics for this song.")
                    : tr("Loading lyrics…")}
        </div>
    );
}
function Queue({ close }: { close: () => void }) {
    const { m } = useContext(context),
        here = useRef<HTMLButtonElement>(null),
        undoRow = useRef<HTMLButtonElement>(null),
        // What was taken out last, and where it stood; it can come back until the list is closed.
        [taken, setTaken] = useState<
            | { at: number; kind: "cleared"; count: number; undo: () => void }
            | { at: number; kind: "removed"; name: string; undo: () => void }
        >();
    useEffect(() => undoRow.current?.focus(), [taken]);
    const undo = taken && (
        // Not shown: CSS class names.
        <div className="ps-line queue-line" key="taken">
            <span
                className={
                    taken.kind === "cleared" ? "queue-cleared" : "queue-taken"
                }
            >
                {taken.kind === "cleared"
                    ? trn(taken.count, "Cleared {n} song", "Cleared {n} songs", {
                          n: counted(taken.count),
                      })
                    : taken.name}
            </span>
            <button
                ref={undoRow}
                aria-label={
                    taken.kind === "cleared"
                        ? tr("Undo Clear")
                        : tr("Put {name} back", { name: taken.name })
                }
                onClick={() => {
                    taken.undo();
                    setTaken(undefined);
                    here.current?.focus();
                }}
            >
                {tr("Undo")}
            </button>
        </div>
    );
    // Open on the song that plays, with the ones after it below.
    React.useLayoutEffect(() => {
        here.current?.focus({ preventScroll: true });
        here.current?.scrollIntoView({ block: "center" });
    }, []);
    return (
        <Sheet close={close} title={tr("Up next")}>
            <button
                className="queue-clear"
                aria-label={tr("Clear up next")}
                disabled={m.index >= m.items.length - 1}
                onClick={() => {
                    const cleared = m.clearUpcoming();
                    if (cleared)
                        setTaken({
                            at: m.index + 1,
                            kind: "cleared",
                            count: cleared.count,
                            undo: cleared.undo,
                        });
                }}
            >
                {tr("Clear")}
            </button>
            <div className="queue-list">
                {m.items.map((s, i) => (
                    <React.Fragment key={i}>
                        {taken?.at === i && undo}
                        <div
                            // Not shown: CSS class names.
                            className="ps-line queue-line"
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
                                ref={m.index === i ? here : undefined}
                                onClick={() => m.jump(i)}
                            >
                                {s.Name}
                                <small>{artist(s)}</small>
                            </button>
                            <span className="queue-time">
                                {clockLabel((s.RunTimeTicks ?? 0) / 1e7)}
                            </span>
                            <button
                                disabled={!i}
                                aria-label={tr("Move up")}
                                title={tr("Move up")}
                                onClick={() => m.move(i, i - 1)}
                            >
                                <Icon name="arrow-up" />
                            </button>
                            <button
                                disabled={i === m.items.length - 1}
                                aria-label={tr("Move down")}
                                title={tr("Move down")}
                                onClick={() => m.move(i, i + 1)}
                            >
                                <Icon name="arrow-down" />
                            </button>
                            <button
                                aria-label={tr("Remove {name}", {
                                    name: s.Name,
                                })}
                                title={tr("Remove")}
                                onClick={() => {
                                    const back = m.remove(i);
                                    if (back)
                                        setTaken({
                                            at: i,
                                            kind: "removed",
                                            name: s.Name,
                                            undo: back,
                                        });
                                }}
                            >
                                <Icon name="close" />
                            </button>
                        </div>
                    </React.Fragment>
                ))}
                {taken && taken.at >= m.items.length && undo}
            </div>
        </Sheet>
    );
}
function Now({ song, close }: { song: Song; close: () => void }) {
    const { m, options } = useContext(context),
        ref = useRef<HTMLDialogElement>(null),
        [queue, Q] = useState(false),
        [words, W] = useState(false),
        [note, N] = useState(""),
        [favorite, heart] = useFavorite(song, N),
        start = useRef(0),
        loud = useRef(1);
    const next = m.items[m.index + 1],
        length = m.duration || 1,
        at = Math.min(length, m.position);
    const favoriteButton = (
        <button
            className="music-heart"
            // For translators: the button with a heart that keeps a title among the favorites.
            aria-label={tr("Favorite")}
            // For translators: the button with a heart that keeps a title among the favorites.
            title={tr("Favorite")}
            aria-pressed={favorite}
            onClick={heart}
        >
            <Icon name={favorite ? "heart" : "heart-outline"} />
        </button>
    );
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
            aria-label={tr("Now playing")}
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
                <button
                    className="round-button"
                    aria-label={tr("Back to browsing")}
                    title={tr("Back to browsing")}
                    onClick={close}
                >
                    <Icon name="chevron-down" />
                </button>
                <button
                    className="round-button"
                    aria-label={tr("Lyrics")}
                    title={tr("Lyrics")}
                    aria-pressed={words}
                    onClick={() => W(!words)}
                >
                    <Icon name="lyrics" />
                </button>
                <button
                    className="round-button"
                    aria-label={tr("Song options")}
                    title={tr("Song options")}
                    onClick={() => options(song)}
                >
                    <Icon name="more" />
                </button>
            </div>
            {words && <Words key={song.Id} song={song} />}
            <div className="music-bottom">
                <div className="music-title">
                    <Art song={song} />
                    <div>
                        <h2>{song.Name}</h2>
                        <span className="music-artist">{artist(song)}</span>
                        <small>{song.Album}</small>
                    </div>
                    {next && (
                        <p className="music-next">
                            <small>
                                {trIn("the song after this one", "Next")}
                            </small>
                            {next.Name}
                        </p>
                    )}
                    {favoriteButton}
                </div>
                {(m.error || note) && <p role="alert">{m.error || note}</p>}
                <input
                    type="range"
                    aria-label={tr("Song position")}
                    aria-valuetext={
                        // For translators: how far into the song: "1:12 of 3:40".
                        tr("{position} of {total}", {
                            position: clockLabel(at),
                            total: clockLabel(m.duration),
                        })
                    }
                    min={0}
                    max={length}
                    value={at}
                    step=".1"
                    style={
                        {
                            "--played": (at / length) * 100 + "%",
                        } as React.CSSProperties
                    }
                    onChange={(e) => m.seek(+e.target.value)}
                />
                <div className="music-times">
                    <span>{clockLabel(m.position)}</span>
                    <span>{m.output?.label}</span>
                    <span>
                        -{clockLabel(Math.max(0, m.duration - m.position))}
                    </span>
                </div>
                <div className="music-transport">
                    <span className="music-side">
                        {favoriteButton}
                        <button
                            aria-label={tr("Shuffle")}
                            title={tr("Shuffle")}
                            aria-pressed={m.shuffle}
                            onClick={m.toggleShuffle}
                        >
                            <Icon name="shuffle" />
                        </button>
                    </span>
                    <button
                        aria-label={tr("Previous song")}
                        title={tr("Previous song")}
                        onClick={() => m.step(-1)}
                    >
                        <Icon name="previous" />
                    </button>
                    <button
                        className="music-play"
                        aria-label={m.playing ? tr("Pause") : tr("Play")}
                        onClick={m.toggle}
                    >
                        <Icon name={m.playing ? "pause" : "play"} />
                    </button>
                    <button
                        aria-label={tr("Next song")}
                        title={tr("Next song")}
                        onClick={() => m.step(1)}
                    >
                        <Icon name="next" />
                    </button>
                    <span className="music-side">
                        <button
                            aria-label={
                                m.repeat === "one"
                                    ? tr("Repeat one")
                                    : m.repeat === "all"
                                      ? tr("Repeat all")
                                      : tr("Repeat off")
                            }
                            title={tr("Repeat")}
                            aria-pressed={m.repeat !== "off"}
                            onClick={m.cycleRepeat}
                        >
                            <Icon
                                name={
                                    m.repeat === "one" ? "repeat-one" : "repeat"
                                }
                            />
                        </button>
                        <span className="music-volume">
                            <button
                                aria-label={
                                    m.volume ? tr("Mute") : tr("Unmute")
                                }
                                title={m.volume ? tr("Mute") : tr("Unmute")}
                                onClick={() => {
                                    if (m.volume) loud.current = m.volume;
                                    m.setVolume(m.volume ? 0 : loud.current);
                                }}
                            >
                                <Icon
                                    name={m.volume ? "audio" : "volume-off"}
                                />
                            </button>
                            <input
                                type="range"
                                aria-label={tr("Volume")}
                                min={0}
                                max={1}
                                step={0.05}
                                value={m.volume}
                                style={
                                    {
                                        "--played": m.volume * 100 + "%",
                                    } as React.CSSProperties
                                }
                                onChange={(e) => m.setVolume(+e.target.value)}
                            />
                        </span>
                        <button
                            className="music-queue"
                            aria-label={tr("Up next")}
                            title={tr("Up next")}
                            onClick={() => Q(true)}
                        >
                            <Icon name="queue" />
                        </button>
                    </span>
                </div>
                <button className="music-up" onClick={() => Q(true)}>
                    <small>
                        {next
                            ? trIn("the song after this one", "Next")
                            : tr("Up next")}
                    </small>
                    <span>{next?.Name ?? tr("Nothing after this song")}</span>
                    <Icon name="queue" />
                </button>
            </div>
            {queue && <Queue close={() => Q(false)} />}
        </dialog>
    );
}
function SongMenu({ song, close }: { song: Song; close: () => void }) {
    const { m, client, expand, visit, here } = useContext(context),
        album = song.AlbumId?.trim(),
        singer = song.ArtistItems?.[0]?.Id?.trim(),
        [name, N] = useState(""),
        [lists, L] = useState<Song[]>(),
        [message, M] = useState("");
    const run = async (fn: () => Promise<unknown>) => {
        try {
            await fn();
            close();
        } catch {
            M(
                tr(
                    "Could not complete this action. Check your access and try again.",
                ),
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
                {tr("Play next")}
            </button>
            <button
                className="ps-choice"
                onClick={() => {
                    m.enqueue([song]);
                    close();
                }}
            >
                {tr("Add to queue")}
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
                {tr("Instant mix")}
            </button>
            <button
                className="ps-choice"
                onClick={() =>
                    musicPage(
                        client,
                        musicSectionRequest("PLAYLISTS", ""),
                    ).then(
                        (r) => L(r.Items),
                        () => M(tr("Could not load playlists.")),
                    )
                }
            >
                {tr("Add to playlist")}
                <Icon name="chevron-right" />
            </button>
            {album && album !== here && (
                <button className="ps-choice" onClick={() => visit(album)}>
                    {tr("Go to album")}
                </button>
            )}
            {singer && singer !== here && (
                <button
                    className="ps-choice"
                    onClick={() => visit(singer, true)}
                >
                    {tr("Go to artist")}
                </button>
            )}
            {lists && (
                <>
                    <input
                        aria-label={tr("New playlist name")}
                        placeholder={tr("New playlist name")}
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
                        {tr("Create playlist")}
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
            {song.Id === m.track?.Id && (
                <label className="ps-line">
                    {tr("Music quality")}
                    <MusicQuality />
                </label>
            )}
            {message && <p role="alert">{message}</p>}
        </Sheet>
    );
}
// A TV has a keyboard-reachable card instead of a floating bar on Home.
/** Whether music the viewer started is playing now. */
export const useMusicPlaying = () => !!useContext(context)?.m.playing;
const listening = createContext(false);
export const useListeningCard = () => useContext(listening);
export function ListeningHero() {
    const { m } = useContext(context);
    if (!m.track) return null;
    return (
        <>
            <div className="backdrop" aria-hidden="true">
                <Photo song={m.track} />
                <div className="backdrop-shades" />
            </div>
            <div className="home-hero" aria-label={tr("Featured song")}>
                <div className="home-hero-copy">
                    <div className="title-place">
                        <h2 className="title-name">{m.track.Name}</h2>
                    </div>
                    <div className="home-episode">{artist(m.track)}</div>
                    <p
                        // Not shown: CSS class names.
                        className="home-facts facts"
                    >
                        {m.track.Album
                            ? m.playing
                                ? tr("Playing at {time} on {album}", {
                                      time: clockLabel(m.position),
                                      album: m.track.Album,
                                  })
                                : tr("Paused at {time} on {album}", {
                                      time: clockLabel(m.position),
                                      album: m.track.Album,
                                  })
                            : m.playing
                              ? tr("Playing at {time}", {
                                    time: clockLabel(m.position),
                                })
                              : tr("Paused at {time}", {
                                    time: clockLabel(m.position),
                                })}
                    </p>
                </div>
            </div>
        </>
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
                // Not shown: CSS class names.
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
                    <strong aria-hidden="true">
                        <Icon name={m.playing ? "pause" : "play"} />
                    </strong>
                </span>
                <span className="catalog-card-title">{m.track.Name}</span>
                <span className="catalog-muted">
                    {artist(m.track)} ·{" "}
                    {m.playing ? tr("Playing") : tr("Paused")}
                </span>
            </button>
        </li>
    );
    if (!standalone) return card;
    return (
        <section
            // Not shown: CSS class names.
            className="catalog-shelf catalog-resume-shelf"
            aria-label={tr("Continue listening")}
        >
            <h2>{tr("Continue listening")}</h2>
            <ul className="catalog-cards" data-shelf="listening">
                {card}
            </ul>
        </section>
    );
}

function ReplaceQueue({
    replace,
    keep,
}: {
    replace: () => void;
    keep: () => void;
}) {
    const ref = useRef<HTMLDialogElement>(null);
    React.useLayoutEffect(() => {
        const el = ref.current!;
        el.showModal();
        return () => el.close();
    }, []);
    return (
        <dialog
            ref={ref}
            className="ask"
            aria-labelledby="replace-queue"
            onCancel={(e) => {
                e.preventDefault();
                keep();
            }}
            onClick={(e) => {
                if (e.target === ref.current) keep();
            }}
            onKeyDown={(e) => {
                e.stopPropagation();
                if (!e.defaultPrevented) spatialKey(e.nativeEvent, keep);
            }}
        >
            <h2 id="replace-queue">{tr("Replace the queue?")}</h2>
            <p>{tr("Playing this clears your current queue.")}</p>
            <div className="ask-actions">
                <button onClick={keep}>{tr("Keep queue")}</button>
                <button className="primary" autoFocus onClick={replace}>
                    {tr("Replace queue")}
                </button>
            </div>
        </dialog>
    );
}

export function MusicHost({
    onError,
    client,
    video,
    navigate,
    here,
    children,
}: {
    client: Jellyfin;
    navigate: (r: CatalogDestination) => void;
    /** The title whose page is open. */
    here?: string;
    video: boolean;
    onError: (e: unknown) => void;
    children: React.ReactNode;
}) {
    const m = useMusicEngine(client, video, onError),
        [full, F] = useState(false),
        [menu, options] = useState<Song>();
    const before = useRef(false);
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
            value={{
                client,
                m,
                expand: () => {
                    before.current = full;
                    F(true);
                },
                options,
                // Now playing covers the page, so its menu offers that page too.
                here: full ? undefined : here,
                visit: (id, artist) => {
                    if (!scopes.has(client)) scopes.set(client, new Map());
                    const known = scopes.get(client)!;
                    known.set(id, {
                        // The library it was opened from, itself or a page within it.
                        library:
                            (here &&
                                (memo.get(client)?.has(here)
                                    ? here
                                    : known.get(here)?.library)) ||
                            "",
                        section: artist ? "ARTISTS" : undefined,
                    });
                    options(undefined);
                    F(false);
                    navigate({ kind: "detail", id });
                },
                putAway,
            }}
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
                (full && !m.replacing ? (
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
                                m.playing ? tr("Pause music") : tr("Play music")
                            }
                            onClick={m.toggle}
                        >
                            <Icon name={m.playing ? "pause" : "play"} />
                        </button>
                        <button
                            aria-label={tr("Next song")}
                            onClick={() => m.step(1)}
                        >
                            <Icon name="next" />
                        </button>
                        <span
                            className="music-mini-progress"
                            aria-hidden="true"
                            style={{
                                width:
                                    Math.min(
                                        100,
                                        (m.position / (m.duration || 1)) * 100,
                                    ) + "%",
                            }}
                        />
                    </div>
                ))}
            {m.replacing && (
                <ReplaceQueue
                    replace={m.replacing}
                    keep={() => {
                        F(before.current);
                        m.keepQueue();
                    }}
                />
            )}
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
                    {s.Type !== "MusicArtist" && (
                        <small>{albumArtistLine(s) || s.ProductionYear}</small>
                    )}
                </button>
            ))}
        </div>
    );
}
const forYou = new WeakMap<Jellyfin, Map<string, MusicForYou>>();
/** Shelves of what was played, added and released, and a mix made from it. */
function ForYou({ library, open }: { library: Song; open: Open }) {
    const { m, client, expand, options } = useContext(context);
    // Coming back finds the page as it was left, while it is read again.
    const [page, P] = useState(() => forYou.get(client)?.get(library.Id)),
        [error, E] = useState(false),
        [attempt, again] = useState(0);
    useEffect(() => {
        let live = true;
        E(false);
        musicForYou(client, library.Id, (next, whole) => {
            if (!forYou.has(client)) forYou.set(client, new Map());
            const kept = forYou.get(client)!;
            if (!live || (!whole && kept.has(library.Id))) return;
            kept.set(library.Id, next);
            P(next);
        }).catch(() => {
            if (live) E(true);
        });
        return () => {
            live = false;
        };
    }, [client, library.Id, attempt]);
    const shelf = (title: string, items: Song[] = []) =>
        items.length > 0 && (
            <section
                className="music-shelf"
                aria-label={title}
                onKeyDown={(e) => {
                    // A row ends where it ends, as every other row does.
                    const button = e.target as HTMLElement;
                    if (
                        (e.key === "ArrowRight" &&
                            !button.nextElementSibling) ||
                        (e.key === "ArrowLeft" &&
                            !button.previousElementSibling)
                    ) {
                        e.preventDefault();
                        e.stopPropagation();
                    }
                }}
            >
                <h2>{title}</h2>
                <Covers items={items} open={open} />
            </section>
        );
    const mix = page?.mix ?? [];
    const play = (index = 0) => {
        m.play(mix, index);
        expand();
    };
    if (!page)
        return error ? (
            <button className="music-status" onClick={() => again(attempt + 1)}>
                {tr("Could not load music. Retry")}
            </button>
        ) : (
            <Waiting shape="square">{tr("Loading music…")}</Waiting>
        );
    if (
        ![page.played, page.added, mix, page.artists, page.albums].some(
            (items) => items.length,
        ) &&
        !page.released.length
    )
        return (
            <p className="music-status">
                {tr("Play some music and it will show up here.")}
            </p>
        );
    const mixTitle = page.mixSeed
        ? tr("Instant mix · {title}", { title: page.mixSeed })
        : tr("Instant mix");
    return (
        <div className="music-for-you">
            {shelf(tr("Recently played"), page.played)}
            {shelf(tr("Recently added"), page.added)}
            {mix.length > 0 && (
                <section className="music-shelf" aria-label={mixTitle}>
                    <div className="music-shelf-head">
                        <h2>{mixTitle}</h2>
                        <button
                            className="tool-button"
                            aria-label={tr("Play {title}", { title: mixTitle })}
                            title={tr("Play")}
                            onClick={() => play()}
                        >
                            <Icon name="play" />
                        </button>
                    </div>
                    <div className="music-mix">
                        {mix.slice(0, 6).map((s, i) => (
                            <div className="music-track" key={s.Id}>
                                <button
                                    aria-current={m.track?.Id === s.Id}
                                    onClick={() => play(i)}
                                >
                                    <Art song={s} />
                                    <strong>
                                        {s.Name}
                                        <small>{artist(s)}</small>
                                    </strong>
                                    <span>
                                        {clockLabel(
                                            (s.RunTimeTicks ?? 0) / 1e7,
                                        )}
                                    </span>
                                </button>
                                <button
                                    aria-label={tr("Options for {name}", {
                                        name: s.Name,
                                    })}
                                    onClick={() => options(s)}
                                >
                                    <Icon name="more" />
                                </button>
                            </div>
                        ))}
                    </div>
                </section>
            )}
            {shelf(tr("Most played artists"), page.artists)}
            {shelf(tr("Most played albums"), page.albums)}
            {shelf(tr("New releases"), page.released)}
        </div>
    );
}
type Browse = {
    section: MusicSection | "FOR_YOU";
    sort: MusicSort;
    filter: MusicFilter;
    term: string;
    offset: number;
    /** How many are on the page, so coming back lands among the same covers. */
    count: number;
};
const memo = new WeakMap<Jellyfin, Map<string, Browse>>();
const MUSIC_SECTIONS: readonly Browse["section"][] = [
    "FOR_YOU",
    "ALBUMS",
    "ALBUM_ARTISTS",
    "ARTISTS",
    "SONGS",
    "GENRES",
    "PLAYLISTS",
    "FAVORITES",
];
function musicTabTitle(section: Browse["section"]): string {
    return section === "FOR_YOU"
        ? tr("For you")
        : MUSIC_SECTION_TITLES[section];
}
function sectionCountLabel(section: MusicSection, total: number): string {
    const n = counted(total);
    switch (section) {
        case "ALBUMS":
            return trn(total, "{n} album", "{n} albums", { n });
        case "ALBUM_ARTISTS":
            return trn(total, "{n} album artist", "{n} album artists", { n });
        case "ARTISTS":
            return trn(total, "{n} artist", "{n} artists", { n });
        case "SONGS":
            return trn(total, "{n} song", "{n} songs", { n });
        case "GENRES":
            return trn(total, "{n} genre", "{n} genres", { n });
        case "PLAYLISTS":
            return trn(total, "{n} playlist", "{n} playlists", { n });
        case "FAVORITES":
            return trn(total, "{n} favorite", "{n} favorites", { n });
    }
}
function showEarlierLabel(section: MusicSection): string {
    switch (section) {
        case "ALBUMS":
            return tr("Show earlier albums");
        case "ALBUM_ARTISTS":
            return tr("Show earlier album artists");
        case "ARTISTS":
            return tr("Show earlier artists");
        case "SONGS":
            return tr("Show earlier songs");
        case "GENRES":
            return tr("Show earlier genres");
        case "PLAYLISTS":
            return tr("Show earlier playlists");
        case "FAVORITES":
            return tr("Show earlier favorites");
    }
}
function emptySectionLabel(section: MusicSection, filtered: boolean): string {
    if (filtered) {
        switch (section) {
            case "ALBUMS":
                return tr("No albums match.");
            case "ALBUM_ARTISTS":
                return tr("No album artists match.");
            case "ARTISTS":
                return tr("No artists match.");
            case "SONGS":
                return tr("No songs match.");
            case "GENRES":
                return tr("No genres match.");
            case "PLAYLISTS":
                return tr("No playlists match.");
            case "FAVORITES":
                return tr("No favorites match.");
        }
    }
    switch (section) {
        case "ALBUMS":
            return tr("No albums here yet.");
        case "ALBUM_ARTISTS":
            return tr("No album artists here yet.");
        case "ARTISTS":
            return tr("No artists here yet.");
        case "SONGS":
            return tr("No songs here yet.");
        case "GENRES":
            return tr("No genres here yet.");
        case "PLAYLISTS":
            return tr("No playlists here yet.");
        case "FAVORITES":
            return tr("No favorites here yet.");
    }
}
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
                count: MUSIC_PAGE,
            },
    );
    const { sort, filter, term, offset, count } = state,
        personal = state.section === "FOR_YOU",
        section = state.section === "FOR_YOU" ? "ALBUMS" : state.section;
    const input = useLastInput();
    const [items, I] = useState<Song[]>([]),
        [total, T] = useState(0),
        [letters, A] = useState<Record<string, number>>({}),
        [genres, G] = useState<Song[]>([]),
        [busy, B] = useState(true),
        [error, E] = useState(""),
        [filtering, F] = useState(false);
    const patch = (p: Partial<Browse>) =>
        S({ ...state, offset: 0, count: MUSIC_PAGE, ...p });
    const loaded = useRef("");
    useEffect(() => {
        if (!memo.has(client)) memo.set(client, new Map());
        memo.get(client)!.set(item.Id, state);
        if (personal) return;
        let live = true;
        // The same list, longer: keep the covers and add the next ones after them.
        const list = JSON.stringify([section, sort, filter, term, offset]),
            have = loaded.current === list ? items.length : 0;
        if (have >= count) return;
        B(true);
        E("");
        if (!have) I([]);
        const timer = setTimeout(
            async () => {
                try {
                    const r = musicBrowseRequest(
                        section,
                        item.Id,
                        sort,
                        filter,
                        offset + have,
                        count - have,
                    );
                    if (term.trim()) r.parameters.searchTerm = term.trim();
                    const page = await musicPage(client, r);
                    if (live) {
                        loaded.current = list;
                        I((old) =>
                            have ? [...old, ...page.Items] : page.Items,
                        );
                        T(page.TotalRecordCount);
                    }
                } catch {
                    if (live) E(tr("Could not load music."));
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
    const more = !busy && !error && offset + items.length < total;
    const end = useRef<HTMLDivElement>(null);
    useEffect(() => {
        if (!more || !end.current) return;
        const seen = new IntersectionObserver(
            (found) =>
                found.some((f) => f.isIntersecting) &&
                S((now) => ({ ...now, count: items.length + MUSIC_PAGE })),
            { rootMargin: "900px" },
        );
        seen.observe(end.current);
        return () => seen.disconnect();
    }, [more, items.length]);
    const filterCount = musicFilterCount(filter);
    const letterKeys = (e: React.KeyboardEvent<HTMLElement>) => {
        const upright =
            e.currentTarget.clientHeight > e.currentTarget.clientWidth;
        const step =
            e.key === (upright ? "ArrowDown" : "ArrowRight")
                ? 1
                : e.key === (upright ? "ArrowUp" : "ArrowLeft")
                  ? -1
                  : 0;
        const list = [...e.currentTarget.querySelectorAll("button")],
            to = list[list.indexOf(e.target as HTMLButtonElement) + step];
        if (!step) return;
        e.preventDefault();
        e.stopPropagation();
        to?.focus();
    };
    return (
        // Not shown: CSS class names.
        <section className="catalog-library-page music-library">
            <div className="music-library-head">
                <h1>{item.Name}</h1>
                <div className="catalog-tabs" aria-label={tr("Library views")}>
                    {MUSIC_SECTIONS.map((s) => (
                        <button
                            key={s}
                            aria-pressed={state.section === s}
                            onClick={() =>
                                patch({
                                    section: s,
                                    sort: "TITLE",
                                    filter: {},
                                    // A search goes along to the next list.
                                    term: s === "FOR_YOU" ? "" : term,
                                })
                            }
                        >
                            {musicTabTitle(s)}
                        </button>
                    ))}
                </div>
            </div>
            <div className="catalog-browse-heading">
                {!personal && (
                    <p className="catalog-count">
                        {total > 0 && sectionCountLabel(section, total)}
                    </p>
                )}
                <span
                    // Not shown: CSS class names.
                    className="sort-field music-search"
                >
                    <Icon name="search" />
                    <input
                        type="search"
                        aria-label={tr("Search music")}
                        placeholder={tr("Search music")}
                        value={term}
                        onChange={(e) =>
                            patch({ section, term: e.target.value })
                        }
                    />
                </span>
                {!personal && (
                    <div className="catalog-sort">
                        <span className="sort-field">
                            <Icon name="sort" />
                            <select
                                aria-label={tr("Sort music")}
                                title={tr("Sort music")}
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
                        </span>
                        <button
                            className={`tool-button${filterCount ? " catalog-filter-on" : ""}`}
                            title={tr("Filter")}
                            aria-label={
                                filterCount
                                    ? trn(
                                          filterCount,
                                          "Filter, {n} on",
                                          "Filter, {n} on",
                                      )
                                    : tr("Filter")
                            }
                            onClick={() => {
                                F(true);
                                musicPage(
                                    client,
                                    musicSectionRequest("GENRES", item.Id),
                                ).then(
                                    (p) => G(p.Items),
                                    () => E(tr("Could not load genres.")),
                                );
                            }}
                        >
                            <Icon name="filter" />
                            {filterCount > 0 && (
                                <span>{counted(filterCount)}</span>
                            )}
                        </button>
                    </div>
                )}
                <div className="catalog-queue-actions">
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
                                () => E(tr("Could not shuffle.")),
                            )
                        }
                    >
                        <Icon name="shuffle" />
                        <span>{tr("Shuffle")}</span>
                    </button>
                </div>
            </div>
            {filtering && (
                <Sheet title={tr("Filter music")} close={() => F(false)}>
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
                        {tr("Favorites")}
                        <span>{filter.favorites ? tr("On") : tr("Off")}</span>
                    </button>
                    <label className="ps-line">
                        {tr("Genre")}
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
                            <option value="">{trIn("genre", "Any")}</option>
                            {genres.map((g) => (
                                <option key={g.Id} value={g.Id}>
                                    {g.Name}
                                </option>
                            ))}
                        </select>
                    </label>
                    <label className="ps-line">
                        {tr("Decade")}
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
                            <option value="">{trIn("years", "Any")}</option>
                            {Array.from(
                                { length: 13 },
                                (_, i) =>
                                    Math.floor(new Date().getFullYear() / 10) *
                                        10 -
                                    i * 10,
                            ).map((y) => (
                                <option key={y} value={y}>
                                    {
                                        // For translators: a decade of music: "1990s".
                                        tr("{year}s", { year: y })
                                    }
                                </option>
                            ))}
                        </select>
                    </label>
                    <button onClick={() => patch({ filter: {} })}>
                        {tr("Clear all")}
                    </button>
                </Sheet>
            )}
            {offset > 0 && !term && (
                <button
                    className="text-button"
                    onClick={() =>
                        patch({ offset: Math.max(0, offset - MUSIC_PAGE) })
                    }
                >
                    {showEarlierLabel(section)}
                </button>
            )}
            {!personal && <Covers items={items} open={open} />}
            {personal ? (
                <ForYou library={item} open={open} />
            ) : busy ? (
                <Waiting shape="square">{tr("Loading music…")}</Waiting>
            ) : error ? (
                <button onClick={() => S({ ...state })}>
                    {sentences([error, tr("Retry")])}
                </button>
            ) : (
                !items.length && (
                    <p className="music-status">
                        {emptySectionLabel(
                            section,
                            Boolean(term || filterCount),
                        )}
                    </p>
                )
            )}
            {!personal && more && <div ref={end} aria-hidden="true" />}
            {!personal && Object.keys(letters).length > 0 && (
                <nav
                    className="catalog-letter-rail"
                    aria-label={tr("Jump to letter")}
                    onKeyDown={letterKeys}
                >
                    {Object.entries(letters).map(([l, start], i) => (
                        <button
                            key={l}
                            aria-label={tr("Jump to {letter}", { letter: l })}
                            tabIndex={i && input === "keyboard" ? -1 : 0}
                            onClick={() => patch({ offset: start })}
                        >
                            {l}
                        </button>
                    ))}
                </nav>
            )}
        </section>
    );
}

const scopes = new WeakMap<
    Jellyfin,
    Map<string, { library: string; section?: Browse["section"] }>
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
        [favorite, heart] = useFavorite(item, (words) => E(words));
    useEffect(() => {
        if (item.CollectionType === "music") return;
        let live = true;
        musicTracks(client, item, library, role).then(
            (v) => {
                if (live) T(v);
            },
            () => {
                if (live) E(tr("Could not load tracks."));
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
        // A queue that played out, or never began, stands at its first song: then this is Play.
        active =
            (m.playing || m.index > 0 || m.position > 1) &&
            songs.some((i) => i.Id === m.track?.Id);
    const start = (index = 0, shuffle = false) => {
        m.play(songs, index, shuffle);
        expand();
    };
    const edit = (operation: Promise<Song[]>) =>
        operation.then(T, () => E(tr("Could not edit this playlist.")));
    return (
        // Not shown: CSS class names.
        <div className="music-detail title-page">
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
                        <span className="music-artist">{artist(item)}</span>
                        <small>
                            <Lengths>
                                {[
                                    item.ProductionYear,
                                    tracks?.length &&
                                        trn(
                                            tracks.length,
                                            "{n} song",
                                            "{n} songs",
                                            { n: counted(tracks.length) },
                                        ),
                                    tracks?.length && playTime(tracks),
                                    albums.length > 0 &&
                                        trn(
                                            albums.length,
                                            "{n} album",
                                            "{n} albums",
                                            { n: counted(albums.length) },
                                        ),
                                ]
                                    .filter(Boolean)
                                    .join(" · ")}
                            </Lengths>
                        </small>
                    </div>
                </div>
                <div className="catalog-detail-actions">
                    <button
                        // Not shown: CSS class names.
                        className="primary music-start"
                        data-autofocus
                        disabled={!songs.length}
                        onClick={() => (active ? expand() : start())}
                    >
                        <Icon name={active ? "music" : "play"} />
                        <span>{active ? tr("Now playing") : tr("Play")}</span>
                    </button>
                    <button
                        className="action-tile"
                        disabled={!songs.length}
                        onClick={() => start(0, true)}
                    >
                        <ActionFace icon="shuffle">{tr("Shuffle")}</ActionFace>
                    </button>
                    <button
                        className="action-tile"
                        aria-pressed={favorite}
                        // For translators: the button with a heart that keeps a title among the favorites.
                        aria-label={tr("Favorite")}
                        onClick={heart}
                    >
                        <ActionFace icon={favorite ? "heart" : "heart-outline"}>
                            {tr("Favorite")}
                        </ActionFace>
                    </button>
                    <button
                        className="action-tile"
                        onClick={() =>
                            musicMix(client, item.Id).then(
                                (v) => {
                                    m.play(v);
                                    expand();
                                },
                                () => E(tr("Could not start a mix.")),
                            )
                        }
                    >
                        <ActionFace icon="music">
                            {tr("Instant mix")}
                        </ActionFace>
                    </button>
                    {editable && (
                        <button className="action-tile" onClick={() => R(true)}>
                            <ActionFace icon="customize">
                                {tr("Rename")}
                            </ActionFace>
                        </button>
                    )}
                </div>
                {renaming && (
                    <Sheet title={tr("Rename playlist")} close={() => R(false)}>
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
                                        () =>
                                            E(
                                                tr(
                                                    "Could not rename playlist.",
                                                ),
                                            ),
                                    );
                            }}
                        >
                            <input
                                name="name"
                                aria-label={tr("Playlist name")}
                                required
                                defaultValue={name}
                            />
                            <button>{tr("Save")}</button>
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
                            <span className="track-number">{i + 1}</span>
                            <strong>
                                {s.Name}
                                {artist(s) &&
                                    (item.Type !== "MusicAlbum" ||
                                        artist(s) !== artist(item)) && (
                                        <small>{artist(s)}</small>
                                    )}
                            </strong>
                            <span>
                                {clockLabel((s.RunTimeTicks ?? 0) / 1e7)}
                            </span>
                        </button>
                        {editable && s.PlaylistItemId && (
                            <>
                                <button
                                    disabled={!i}
                                    aria-label={tr("Move earlier")}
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
                                    <Icon name="arrow-up" />
                                </button>
                                <button
                                    aria-label={tr("Remove from playlist")}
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
                                    <Icon name="close" />
                                </button>
                            </>
                        )}
                        <button
                            aria-label={tr("Options for {name}", {
                                name: s.Name,
                            })}
                            onClick={() => options(s)}
                        >
                            <Icon name="more" />
                        </button>
                    </div>
                )) ??
                    (!error && <p>{tr("Loading songs…")}</p>)}
            </div>
        </div>
    );
}

export function MusicQuality() {
    const { m } = useContext(context);
    return (
        <select
            aria-label={tr("Music quality")}
            value={m.quality}
            onChange={(e) => m.setQuality(e.target.value)}
        >
            <option value="auto">
                {
                    // For translators: the music quality the app picks by itself.
                    tr("Auto")
                }
            </option>
            <option value="original">
                {
                    // For translators: music quality: the file as it is on the server.
                    tr("Original")
                }
            </option>
            <option value="256">{tr("{n} kbps", { n: 256 })}</option>
            <option value="128">{tr("{n} kbps", { n: 128 })}</option>
        </select>
    );
}
