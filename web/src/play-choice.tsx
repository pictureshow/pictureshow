/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useMemo, useState } from "react";
import {
    decimal,
    encode,
    tr,
    trIn,
    type Account,
    type Item,
    type Jellyfin,
    type Source,
} from "@pictureshow/core";
import {
    choosableVersions,
    playChoiceLine,
    playChoiceOf,
    playChoiceOffered,
    playChoiceOnAudio,
    playChoiceOnSubtitle,
    playChoiceOnVersion,
    playChoicePosition,
    playChoiceStart,
    playsTheSame,
    resolvePlayChoice,
    usualPlayChoice,
    versionName,
    type PlayChoice,
    type VersionPlace,
} from "../core/src/play-choice";
import {
    chooseForViewer,
    loadTrackHistory,
    type ViewerConfiguration,
} from "../core/src/track-carry";
import { missing } from "../core/src/discovery";
import { accountKey } from "./accounts";
import { mediaFacts } from "./detail-facts";
import { Icon } from "./icons";
import {
    orderedTracks,
    playerTrackLabels,
    trackLanguage,
} from "./player-track-labels";
import { Sheet } from "./sheet";

/** PLAY-65: the version, audio and subtitles picked before playing, for one title and one viewer, in this browser. */
const storageKey = "pictureshow.play-choices",
    LIMIT = 200,
    /** A version's own place is waited for this long; then the one the page showed stands. */
    PLACE_MS = 2500;
type Saved = [key: string, choice: PlayChoice][];
const keyOf = (account: Account, item: string) =>
    accountKey(account) + "|" + item;
function readAll(): Saved {
    try {
        const all = JSON.parse(localStorage.getItem(storageKey) ?? "[]");
        return Array.isArray(all) ? all : [];
    } catch {
        return [];
    }
}
const read = (account: Account, item: string) =>
    readAll().find(([key]) => key === keyOf(account, item))?.[1];
/** Undefined goes back to the usual rules. The newest titles are kept. */
export function savePlayChoice(
    account: Account,
    item: string,
    choice?: PlayChoice,
) {
    const key = keyOf(account, item),
        all = readAll().filter(([k]) => k !== key);
    if (choice) all.push([key, choice]);
    try {
        localStorage.setItem(storageKey, JSON.stringify(all.slice(-LIMIT)));
    } catch {
        /* It holds for this visit. */
    }
}
/** Signing out or removing someone takes their choices along. */
export function forgetPlayChoices(account: Account) {
    const own = accountKey(account) + "|",
        left = readAll().filter(([key]) => !key.startsWith(own));
    try {
        localStorage.setItem(storageKey, JSON.stringify(left));
    } catch {
        /* A browser that can't write saved nothing either. */
    }
}

/** Read by itself: a list of items leaves out every version but the title's own. */
const place = async (client: Jellyfin, version: string) =>
    (
        await client.catalog<{ UserData?: VersionPlace }>(
            "Items/" + encode(version),
        )
    ).UserData ?? {};

/**
 * What this title opens with: the viewer's choice, checked against the files it has now, or the file it always opens.
 * `page` is the place a resume was asked for, in ticks, and 0 plays from the start. A resume goes on from the place of the
 * version that plays, whether it was picked or is the usual one: each may have a place of its own. `shown` is what the
 * page said, for when that place can't be read.
 */
export async function chosenOpening(
    client: Jellyfin,
    item: Item,
    page: number,
    shown = page,
) {
    const sources = choosableVersions(item.MediaSources),
        saved = read(client.account!, item.Id),
        choice = (saved && resolvePlayChoice(saved, sources)) ?? undefined,
        // A choice whose version is gone plays as usual.
        source = choice?.source ?? sources[0]?.Id;
    if (!choice && sources.length < 2) return undefined;
    const own =
        page > 0 && source !== item.Id
            ? await Promise.race([
                  place(client, source).catch(() => undefined),
                  new Promise<undefined>((done) => setTimeout(done, PLACE_MS)),
              ])
            : undefined;
    return {
        source,
        choice,
        ticks:
            page > 0 && source !== item.Id
                ? playChoiceStart(
                      own ? page : shown || page,
                      item.UserData ?? {},
                      own,
                  )
                : page,
    };
}

type Group = {
    id: "version" | "audio" | "subtitles";
    title: string;
    rows: [key: string, label: string][];
    selected: string;
};

/**
 * What Play will open on a title's page, and everything it could open instead. Nothing while there is nothing to choose.
 * The usual pick is worked out the way the player will: the first file, and the show's last choice for an episode.
 * `ready` is false while the page waits for its data, and for the last viewing's report after a return from the player.
 */
export function usePlayChoice(client: Jellyfin, item?: Item, ready = true) {
    const sources = choosableVersions(item?.MediaSources),
        offered =
            !!item &&
            ["Movie", "Episode", "Video"].includes(item.Type) &&
            !missing(item) &&
            playChoiceOffered(sources),
        files = JSON.stringify(sources.map((s) => [s.Id, s.MediaStreams])),
        id = offered ? item.Id : undefined,
        language = navigator.language;
    const [saved, setSaved] = useState<PlayChoice>(),
        [usual, setUsual] = useState<PlayChoice>(),
        [viewer, setViewer] = useState<ViewerConfiguration>(),
        [version, setVersion] = useState<{ id: string; at: VersionPlace }>();
    useEffect(() => {
        if (!id || !item) return;
        let live = true;
        setSaved(read(client.account!, id));
        const plain = usualPlayChoice(sources[0], language),
            episode = item.Type === "Episode";
        setUsual(episode ? undefined : plain);
        const history = episode
            ? loadTrackHistory(client, item).catch(() => [])
            : [];
        void Promise.all([
            history,
            client
                .request<{ Configuration?: ViewerConfiguration }>("Users/Me")
                .then((me) => me.Configuration)
                .catch(() => undefined),
        ]).then(([before, configuration]) => {
            if (!live) return;
            setViewer(configuration);
            if (!episode) return;
            const carried = chooseForViewer(before, sources[0], configuration);
            setUsual(
                playChoiceOf(
                    sources[0],
                    carried.audio ?? plain.audio,
                    carried.subtitle ?? plain.subtitle,
                ),
            );
        });
        return () => {
            live = false;
        };
    }, [client, id, files, language]);
    const current = useMemo(() => {
        const chosen = saved && resolvePlayChoice(saved, sources);
        if (!chosen) return usual;
        // A kind of track the file no longer has goes back to that file's own.
        const source = sources.find((s) => s.Id === chosen.source)!,
            own = usualPlayChoice(source, language);
        return playChoiceOf(
            source,
            chosen.audio ?? own.audio,
            chosen.subtitle ?? own.subtitle,
            chosen.picked,
        );
    }, [saved, usual, files, language]);
    const other =
        id && current && sources.length > 1 && current.source !== id
            ? current.source
            : undefined;
    useEffect(() => {
        if (!other || !ready) return;
        let live = true;
        place(client, other).then(
            (at) => live && setVersion({ id: other, at }),
            () => {},
        );
        return () => {
            live = false;
        };
    }, [client, other, ready]);
    const source = current && sources.find((s) => s.Id === current.source);
    if (!id || !item || !current || !source) return undefined;
    const facts = mediaFacts({
        ...source,
        DefaultAudioStreamIndex: current.audio ?? undefined,
        DefaultSubtitleStreamIndex: current.subtitle ?? -1,
    });
    /** Worked out when the sheet asks: a file can hold dozens of tracks. */
    const groups = () => {
        const all: Group[] = [];
        // The viewer's own languages lead each list, as in the player.
        const rows = (type: string, languages: (string | undefined)[]) => {
            const own = orderedTracks(
                    (source.MediaStreams ?? []).filter((s) => s.Type === type),
                    languages.filter((l) => !!l) as string[],
                ),
                labels = playerTrackLabels(own);
            return own.map((s, i): [string, string] => [
                String(s.Index),
                labels[i],
            ]);
        };
        if (sources.length > 1)
            all.push({
                id: "version",
                title: tr("Version"),
                rows: sources.map((s, i) => [
                    s.Id,
                    versionLabel(s, sources, i),
                ]),
                selected: source.Id,
            });
        const audio = rows("Audio", [
                viewer?.AudioLanguagePreference,
                language,
            ]),
            subtitles = rows("Subtitle", [
                viewer?.SubtitleLanguagePreference,
                viewer?.AudioLanguagePreference,
                language,
            ]);
        if (audio.length > 1)
            all.push({
                id: "audio",
                title: tr("Audio"),
                rows: audio,
                selected: String(current.audio),
            });
        if (subtitles.length)
            all.push({
                id: "subtitles",
                title: tr("Subtitles"),
                rows: [["-1", trIn("subtitles", "Off")], ...subtitles],
                selected: String(current.subtitle ?? -1),
            });
        return all;
    };
    const subtitlesOff = !(source.MediaStreams ?? []).some(
        (s) => s.Type === "Subtitle" && s.Index === current.subtitle,
    );
    return {
        line: playChoiceLine(current, sources, trackLanguage),
        /** The same for the eye, with what kind of sound it is. */
        parts: [
            sources.length > 1 ? versionName(source, sources) : null,
            facts.audio?.label,
            !facts.subtitle
                ? null
                : subtitlesOff
                  ? tr("Subtitles off")
                  : facts.subtitle.label,
        ].filter((part): part is string => !!part),
        groups,
        /** The file as it will open, so File details says what plays. */
        source,
        /** Where Play goes on, when this version has a place of its own. */
        ticks:
            version && version.id === other
                ? playChoicePosition(item.UserData ?? {}, version.at)
                : undefined,
        /**
         * One pick saves all three as the page shows them, so what the line says is what opens, and marks the one that
         * was picked: only that one is the viewer's.
         */
        choose(group: Group["id"], key: string) {
            const next =
                group === "version"
                    ? playChoiceOnVersion(
                          current,
                          source,
                          sources.find((s) => s.Id === key)!,
                          language,
                      )
                    : (group === "audio"
                          ? playChoiceOnAudio
                          : playChoiceOnSubtitle)(current, source, Number(key));
            if (playsTheSame(next, current)) return;
            const plain = playsTheSame(next, usual);
            savePlayChoice(client.account!, item.Id, plain ? undefined : next);
            setSaved(plain ? undefined : next);
        },
    };
}
function versionLabel(
    source: Source & { Size?: number },
    sources: Source[],
    index: number,
) {
    const name =
        versionName(source, sources) ?? tr("Version {n}", { n: index + 1 });
    return [
        name,
        ...mediaFacts(source).badges.filter((b) => b && b !== name),
        source.Size
            ? tr("{size} GB", { size: decimal(source.Size / 1e9, 1, true) })
            : "",
    ]
        .filter(Boolean)
        .join(" · ");
}

/** Under Play, what it will open; a press changes it. */
export function PlayChoiceLine({
    choice,
}: {
    choice: NonNullable<ReturnType<typeof usePlayChoice>>;
}) {
    const [open, setOpen] = useState(false);
    // For translators: read out for the button under Play. {choice} is what Play opens, "4K · English"; pressing it changes that.
    const spoken = tr("Plays {choice}. Change", { choice: choice.line });
    return (
        <>
            <button
                className="play-choice"
                data-focus="play-choice"
                aria-haspopup="dialog"
                aria-label={spoken}
                onClick={() => setOpen(true)}
            >
                {choice.parts.map((part, i) => (
                    <span key={i}>
                        {part}
                        {i === choice.parts.length - 1 && (
                            <Icon name="drop-down" />
                        )}
                    </span>
                ))}
            </button>
            {open && (
                <Sheet title={tr("What to play")} close={() => setOpen(false)}>
                    {choice.groups().map((group, g) => (
                        <div
                            key={group.id}
                            role="radiogroup"
                            aria-label={group.title}
                        >
                            <h3>{group.title}</h3>
                            {group.rows.map(([key, label]) => {
                                const chosen = key === group.selected;
                                return (
                                    <button
                                        key={key}
                                        className="ps-choice"
                                        role="radio"
                                        aria-checked={chosen}
                                        data-first={
                                            (g === 0 && chosen) || undefined
                                        }
                                        onClick={() =>
                                            choice.choose(group.id, key)
                                        }
                                    >
                                        {label}
                                        {chosen && <Icon name="check" />}
                                    </button>
                                );
                            })}
                        </div>
                    ))}
                </Sheet>
            )}
        </>
    );
}
