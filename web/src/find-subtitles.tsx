/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef, useState } from "react";
import {
    counted,
    encode,
    tr,
    trn,
    type Item,
    type Jellyfin,
    type Source,
} from "@pictureshow/core";
import {
    adoptSubtitle,
    initialLanguage,
    languageChoices,
    rankedSubtitles,
    searchCode,
    subtitleAccess,
    subtitleFacts,
    subtitleFailure,
    subtitleTitle,
    type Adopted,
    type Culture,
    type Candidate,
} from "../core/src/remote-subtitles";
import type { ViewerConfiguration } from "../core/src/track-carry";

type AccessReason =
    | "NotAllowed"
    | "NoProvider"
    | "Unreachable"
    | "Failed"
    | "Unavailable";
function accessMessage(reason: AccessReason) {
    switch (reason) {
        case "NotAllowed":
            return tr(
                "Your account isn't allowed to download subtitles. Ask your administrator to enable Allow subtitle management.",
            );
        case "NoProvider":
            return tr(
                "Your server has no subtitle provider. An administrator can install OpenSubtitles in Dashboard → Plugins.",
            );
        case "Unreachable":
            return tr(
                "Couldn’t reach your server. Check your connection and try again.",
            );
        case "Failed":
            return tr("The server couldn’t complete this request. Try again.");
        case "Unavailable":
            return tr("Subtitle download is unavailable for this title.");
    }
}
function factLabel(token: string) {
    if (token.startsWith("downloads:")) {
        const count = Number(token.slice(10));
        return trn(count, "{n} download", "{n} downloads", {
            n: counted(count),
        });
    }
    if (token.includes(":")) return token.slice(token.indexOf(":") + 1);
    switch (token) {
        case "hash-match":
            return tr("Made for this video");
        case "hearing-impaired":
            return tr("Hearing impaired");
        case "forced":
            return tr("Forced");
        case "machine-translated":
            return tr("Machine translated");
        default:
            return undefined;
    }
}
type Props = {
    client: Jellyfin;
    item: Item;
    source?: Source;
    selectedAudio?: number;
    onAdded?: (tracks: Adopted, language: string) => void;
    /** Draws the button that opens the search; its name stays "Find subtitles". */
    face?: { className: string; children: React.ReactNode };
};
export function FindSubtitles(props: Props) {
    const [open, setOpen] = useState(false);
    const opener = useRef<HTMLButtonElement>(null);
    const item = props.item as Item & {
        IsMissing?: boolean;
        LocationType?: string;
        IsVirtualItem?: boolean;
    };
    if (
        !["Episode", "Movie", "Video", "MusicVideo"].includes(item.Type) ||
        item.IsMissing ||
        item.IsVirtualItem ||
        item.LocationType === "Virtual"
    )
        return null;
    return (
        <>
            <button
                type="button"
                ref={opener}
                className={props.face?.className}
                aria-label={tr("Find subtitles")}
                data-focus="find-subtitles"
                onClick={() => setOpen(true)}
            >
                {props.face?.children ?? tr("Find subtitles")}
            </button>
            {open && (
                <SubtitleSearch
                    {...props}
                    key={item.Id}
                    close={() => {
                        setOpen(false);
                        opener.current?.focus();
                    }}
                />
            )}
        </>
    );
}
export function SubtitleSearch({
    client,
    item,
    source,
    selectedAudio = -1,
    onAdded,
    close,
}: Props & { close: () => void }) {
    const dialog = useRef<HTMLDialogElement>(null),
        active = useRef(true),
        version = useRef(0),
        writing = useRef(false);
    const [languages, setLanguages] = useState<Culture[]>([]),
        [language, setLanguage] = useState(""),
        [results, setResults] = useState<Candidate[]>([]);
    const [status, setStatus] = useState(() =>
            tr("Checking subtitle providers…"),
        ),
        [retry, setRetry] = useState(false),
        [busy, setBusy] = useState(false),
        [search, setSearch] = useState(0);
    const path = "Items/" + encode(item.Id) + "/RemoteSearch/Subtitles/";
    useEffect(() => {
        active.current = true;
        dialog.current?.showModal();
        const safe = <T,>(read: Promise<T>) => read.catch(() => undefined);
        void Promise.all([
            safe(
                client.request<{
                    Configuration?: ViewerConfiguration;
                    Policy?: {
                        IsAdministrator?: boolean;
                        EnableSubtitleManagement?: boolean;
                    };
                }>("Users/Me"),
            ),
            safe(
                client.request<{ SubtitleFetchers?: unknown[] }>(
                    "Libraries/AvailableOptions?libraryContentType=" +
                        (item.Type === "Episode" ? "tvshows" : "movies"),
                ),
            ),
            safe(client.request<Culture[]>("Localization/Cultures")),
        ]).then(([user, options, rawCultures]) => {
            if (!active.current) return;
            const access = subtitleAccess(
                true,
                user?.Policy?.IsAdministrator,
                user?.Policy?.EnableSubtitleManagement,
                options?.SubtitleFetchers,
            );
            if (access !== "Allowed") {
                setStatus(accessMessage(access));
                return;
            }
            const prefs = [
                user?.Configuration?.SubtitleLanguagePreference,
                user?.Configuration?.AudioLanguagePreference,
                navigator.language,
            ];
            const cultures = rawCultures ?? [],
                initial = initialLanguage(prefs, cultures);
            const ordered = languageChoices(
                [initial, ...prefs.map((p) => searchCode(p, cultures) ?? "")],
                cultures,
            );
            setLanguages(
                ordered.length
                    ? ordered
                    : [
                          {
                              ThreeLetterISOLanguageName: initial,
                              DisplayName: initial,
                          },
                      ],
            );
            setLanguage(initial);
        });
        return () => {
            active.current = false;
            version.current++;
        };
    }, [client, item.Id]);
    async function request<T>(suffix: string, method = "GET") {
        let code: number | null = null;
        try {
            return await client.request<T>(
                path + encode(suffix),
                undefined,
                method,
                false,
                (outcome) => {
                    code = outcome.status;
                },
            );
        } catch {
            throw new Error(accessMessage(subtitleFailure(code)));
        }
    }
    useEffect(() => {
        if (!language) return;
        const ticket = ++version.current;
        setResults([]);
        setRetry(false);
        setStatus(tr("Searching for subtitles…"));
        void request<Candidate[]>(language)
            .then((found) => {
                if (ticket !== version.current) return;
                const rows = rankedSubtitles(found);
                setResults(rows);
                setStatus(
                    rows.length
                        ? ""
                        : tr("No subtitles found. Try another language."),
                );
            })
            .catch((e) => {
                if (ticket === version.current) {
                    setStatus(e.message);
                    setRetry(true);
                }
            });
        return () => {
            version.current++;
        };
    }, [language, search]);
    async function download(result: Candidate) {
        if (writing.current) return;
        writing.current = true;
        setBusy(true);
        setStatus(tr("Adding subtitles…"));
        const ticket = ++version.current;
        const current = () => active.current && version.current === ticket;
        try {
            const old =
                source ?? (await client.detail(item.Id)).MediaSources?.[0];
            if (!current()) return;
            if (!old)
                throw new Error(
                    tr("This media source is no longer available."),
                );
            await request(result.Id, "POST");
            if (!current()) return;
            setStatus(tr("Waiting for the server to list the new subtitle…"));
            const deadline = performance.now() + 30000;
            while (current() && performance.now() < deadline) {
                await new Promise((resolve) => setTimeout(resolve, 1000));
                if (!current()) return;
                const detail = await client.detail(item.Id);
                if (!current()) return;
                const fresh = detail.MediaSources?.find((s) => s.Id === old.Id);
                if (!fresh) continue;
                const added = adoptSubtitle(
                    old.MediaStreams ?? [],
                    fresh.MediaStreams ?? [],
                    selectedAudio,
                    result.ThreeLetterISOLanguageName ?? language,
                    result.Format,
                );
                if (!added) continue;
                const name =
                    languages.find(
                        (c) => c.ThreeLetterISOLanguageName === language,
                    )?.DisplayName ?? language;
                setStatus(tr("Added. Available in Subtitles."));
                setResults([]);
                if (onAdded) {
                    close();
                    onAdded(added, name);
                }
                return;
            }
            if (current()) {
                setStatus(
                    tr(
                        "Downloaded. The server hasn’t listed the new subtitle yet.",
                    ),
                );
                setResults([]);
            }
        } catch (e) {
            if (current())
                setStatus(
                    e instanceof Error ? e.message : accessMessage("Failed"),
                );
        } finally {
            if (current()) {
                writing.current = false;
                setBusy(false);
            }
        }
    }
    return (
        <dialog
            className="subtitle-search"
            aria-label={tr("Find subtitles")}
            ref={dialog}
            onCancel={(e) => {
                e.preventDefault();
                e.stopPropagation();
                close();
            }}
            onKeyDown={(e) => {
                e.stopPropagation();
                if (e.key === "Escape" || e.key === "Backspace") {
                    e.preventDefault();
                    close();
                } else if (
                    e.target instanceof HTMLButtonElement &&
                    ["ArrowUp", "ArrowDown"].includes(e.key)
                ) {
                    e.preventDefault();
                    const controls = Array.from(
                        dialog.current!.querySelectorAll<HTMLElement>(
                            "button:not(:disabled), select:not(:disabled)",
                        ),
                    );
                    controls[
                        Math.min(
                            controls.length - 1,
                            Math.max(
                                0,
                                controls.indexOf(e.target) +
                                    (e.key === "ArrowDown" ? 1 : -1),
                            ),
                        )
                    ]?.focus();
                }
            }}
        >
            <h2>{tr("Find subtitles")}</h2>
            {languages.length > 0 && (
                <label>
                    {tr("Language")}{" "}
                    <select
                        value={language}
                        disabled={busy}
                        onChange={(e) => setLanguage(e.target.value)}
                    >
                        {languages.map((c) => (
                            <option
                                key={c.ThreeLetterISOLanguageName}
                                value={c.ThreeLetterISOLanguageName}
                            >
                                {c.DisplayName}
                            </option>
                        ))}
                    </select>
                </label>
            )}
            <p role="status">{status}</p>
            {retry && (
                <button onClick={() => setSearch((s) => s + 1)}>
                    {tr("Try again")}
                </button>
            )}
            <div className="subtitle-results">
                {results.map((r) => (
                    <button
                        key={r.Id}
                        disabled={busy}
                        onClick={() => void download(r)}
                    >
                        {subtitleTitle(r)}
                        <small>
                            {subtitleFacts(r).map(factLabel).join(" · ")}
                        </small>
                    </button>
                ))}
            </div>
            <button onClick={close}>{tr("Done")}</button>
        </dialog>
    );
}
