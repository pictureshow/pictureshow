/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useMemo, useState } from "react";
import {
    encode,
    type Account,
    type Item,
    type Jellyfin,
    type Source,
} from "@pictureshow/core";
import {
    playChoiceLine,
    playChoiceOf,
    playChoiceOffered,
    playChoiceOnVersion,
    playChoicePosition,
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
import { playerTrackLabels, trackLanguage } from "./player-track-labels";
import { Sheet } from "./sheet";

/** PLAY-65: the version, audio and subtitles picked before playing, for one title and one viewer, in this browser. */
const storageKey = "pictureshow.play-choices",
    LIMIT = 200;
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
function save(account: Account, item: string, choice?: PlayChoice) {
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

const place = async (client: Jellyfin, version: string) =>
    (
        await client.catalog<{ UserData?: VersionPlace }>(
            "Items/" + encode(version),
        )
    ).UserData ?? {};

/**
 * What a saved choice opens: the file and tracks, and that version's own place where the server keeps one. Nothing when
 * nothing was picked, or the picked version is gone from the server.
 */
export async function chosenOpening(client: Jellyfin, item: Item) {
    const saved = read(client.account!, item.Id),
        choice = saved && resolvePlayChoice(saved, item.MediaSources ?? []);
    if (!choice) return undefined;
    const version =
        choice.source === item.Id
            ? undefined
            : await place(client, choice.source).catch(() => undefined);
    return {
        source: choice.source,
        audio: choice.audio ?? undefined,
        subtitle: choice.subtitle ?? undefined,
        ticks: version && playChoicePosition(item.UserData ?? {}, version),
    };
}

type Group = {
    title: "Version" | "Audio" | "Subtitles";
    rows: [key: string, label: string][];
    selected: string;
};

/**
 * What Play will open on a title's page, and everything it could open instead. Nothing while there is nothing to choose.
 * The usual pick is worked out the way the player will: the first file, and the show's last choice for an episode.
 */
export function usePlayChoice(client: Jellyfin, item?: Item) {
    const sources = item?.MediaSources ?? [],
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
        [version, setVersion] = useState<{ id: string; at: VersionPlace }>();
    useEffect(() => {
        if (!id || !item) return;
        let live = true;
        setSaved(read(client.account!, id));
        const plain = usualPlayChoice(sources[0], language);
        setUsual(item.Type === "Episode" ? undefined : plain);
        if (item.Type === "Episode")
            loadTrackHistory(client, item)
                .catch(() => [])
                .then((history) => {
                    if (!live) return;
                    const carried = chooseForViewer(
                        history,
                        sources[0],
                        (
                            client.account!.user as {
                                Configuration?: ViewerConfiguration;
                            }
                        ).Configuration,
                    );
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
        );
    }, [saved, usual, files, language]);
    const other =
        id && current && current.source !== id ? current.source : undefined;
    useEffect(() => {
        if (!other) return;
        let live = true;
        place(client, other).then(
            (at) => live && setVersion({ id: other, at }),
            () => {},
        );
        return () => {
            live = false;
        };
    }, [client, other]);
    const source = current && sources.find((s) => s.Id === current.source);
    if (!id || !item || !current || !source) return undefined;
    const groups: Group[] = [],
        streams = (type: string) =>
            (source.MediaStreams ?? []).filter((s) => s.Type === type),
        rows = (type: string) => {
            const own = streams(type),
                labels = playerTrackLabels(own);
            return own.map((s, i): [string, string] => [
                String(s.Index),
                labels[i],
            ]);
        };
    if (sources.length > 1)
        groups.push({
            title: "Version",
            rows: sources.map((s, i) => [s.Id, versionLabel(s, sources, i)]),
            selected: source.Id,
        });
    if (streams("Audio").length > 1)
        groups.push({
            title: "Audio",
            rows: rows("Audio"),
            selected: String(current.audio),
        });
    if (streams("Subtitle").length)
        groups.push({
            title: "Subtitles",
            rows: [["-1", "Off"], ...rows("Subtitle")],
            selected: String(current.subtitle ?? -1),
        });
    return {
        line: playChoiceLine(current, sources, trackLanguage),
        groups,
        /** The file as it will open, so the page's facts say what plays. */
        source: {
            ...source,
            DefaultAudioStreamIndex: current.audio ?? undefined,
            DefaultSubtitleStreamIndex: current.subtitle ?? undefined,
        } as Source,
        /** Where Play goes on, when this version has a place of its own. */
        ticks:
            version && version.id === other
                ? playChoicePosition(item.UserData ?? {}, version.at)
                : undefined,
        /** One pick saves all three as the page shows them, so what the line says is what opens. */
        choose(group: Group["title"], key: string) {
            const next =
                group === "Version"
                    ? playChoiceOnVersion(
                          current,
                          source,
                          sources.find((s) => s.Id === key)!,
                          language,
                      )
                    : group === "Audio"
                      ? playChoiceOf(source, Number(key), current.subtitle)
                      : playChoiceOf(source, current.audio, Number(key));
            const plain = JSON.stringify(next) === JSON.stringify(usual);
            save(client.account!, item.Id, plain ? undefined : next);
            setSaved(plain ? undefined : next);
        },
    };
}
function versionLabel(
    source: Source & { Size?: number },
    sources: Source[],
    index: number,
) {
    const name = versionName(source, sources) ?? `Version ${index + 1}`;
    return [
        name,
        ...mediaFacts(source).badges.filter((b) => b && b !== name),
        source.Size ? (source.Size / 1e9).toFixed(1) + " GB" : "",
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
    return (
        <>
            <button
                className="play-choice"
                data-focus="play-choice"
                aria-haspopup="dialog"
                aria-label={`Plays ${choice.line}. Change`}
                onClick={() => setOpen(true)}
            >
                {choice.line}
                <Icon name="chevron-down" />
            </button>
            {open && (
                <Sheet title="What to play" close={() => setOpen(false)}>
                    {choice.groups.map((group, g) => (
                        <div
                            key={group.title}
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
                                            choice.choose(group.title, key)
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
