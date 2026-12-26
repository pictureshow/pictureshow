import { Waiting } from "./waiting";
import { mobileDataHere } from "./network";
import { EditHome } from "./edit-home";
import { useHomePreferences } from "./home-store";
import { MusicQuality } from "./music";
import { ProfileSettings } from "./profile";
import { Devices } from "./devices";
import { Requests } from "./requests";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    useEffect,
    useRef,
    useState,
    useSyncExternalStore,
} from "react";
import { Icon, type IconName } from "./icons";
import { Backdrop } from "./backdrop";
import { TitleName } from "./title-logo";
import { imageOf } from "./title-parts";
import { imagePath, PrivateImage, type CatalogItem } from "./catalog-base";
import { heroArt } from "../core/src/catalog-presentation";
import {
    Jellyfin,
    Words,
    counted,
    decimal,
    encode,
    tr,
    trIn,
    trn,
} from "@pictureshow/core";
import { countdownChoices, watchingChoices } from "../core/src/continuation";
import { resumeSteps } from "../core/src/playback-tuning";
import { qualityChoices } from "../core/src/player-quality";
import {
    chooseLanguage,
    chosenLanguage,
    spokenLanguages,
    useLanguage,
} from "./language";
import { languageOption } from "../core/src/track-language";
import { CaptionEditor } from "./caption-style";
import {
    normalizeSubtitleStyle,
    type SubtitleStyle,
} from "../core/src/playback-settings";
import {
    controlsSeconds,
    conversionChoices,
    convertChoices,
    nextUpDays,
    playbackSpeeds,
    playerChoices,
    skipSeconds,
    type ConversionChoices,
    type PlayerChoices,
} from "../core/src/viewer-settings";
import { dialogueModes, type DialogueMode } from "../core/src/dialogue-boost";
import { deviceName, renameDevice, WEB_DEVICE_NAME } from "../core/src/index";
import { Sheet } from "./sheet";
import { ChoiceRow, SwitchRow } from "./settings-rows";
import { displayServer } from "../core/src/shell";
import {
    Confirmation,
    askWhoWatches,
    asksWhoWatches,
    readSaved,
} from "./accounts";
import { DevicesRow } from "./signed-in-devices";
import { OwnAccountRows, ownAccount, type OwnAccount } from "./own-account";
import { version } from "../package.json";
export type Preferences = PlayerChoices &
    ConversionChoices & {
        /** SET-28: "System" follows the rest of the device. */
        theme: (typeof themes)[number];
        themeMusic: boolean;
        libraryOpens: (typeof libraryOpenings)[number];
        dialogueBoost: DialogueMode;
        showClock: boolean;
        showLogo: boolean;
        /** SET-28: the picture behind a title, the marks on posters, and moving pages. */
        showArtwork: boolean;
        showMarks: boolean;
        lessMotion: boolean;
        subtitleStyle: SubtitleStyle;
        bitrateMbps: number | null;
        passthrough: boolean;
        /** SET-11: PLAY-27's notice, default On; read when the player opens. */
        conversionNotice: boolean;
        subtitleSize: "System" | "Small" | "Normal" | "Large" | "ExtraLarge";
        subtitleBackground: "System" | "None" | "Shadow" | "Box";
        segments: Record<
            "Intro" | "Recap" | "Preview" | "Commercial" | "Outro",
            "Ask" | "Auto" | "Off"
        >;
        screenReader: boolean;
        /** The controls never hide on their own: a browser can't tell when a screen reader is in use. */
        keepControls: boolean;
        countdownSeconds: number;
        autoAdjustQuality: boolean;
        remoteBitrateMbps: number | null;
        meteredBitrateMbps: number | null;
        rewindSeconds: number;
        subtitleBurnIn: "Automatic" | "ImageOnly" | "Always";
        postCredits: "KeepScenes" | "NextEpisode";
        trailersBefore: boolean;
        stillWatchingEpisodes: number;
    };
export const themes = ["System", "Light", "Dark"] as const;
export const libraryOpenings = ["Recommended", "All", "LastUsed"] as const;
export const defaultPreferences: Preferences = {
    ...playerChoices({}),
    ...conversionChoices({}),
    theme: "Dark",
    themeMusic: false,
    libraryOpens: "Recommended",
    dialogueBoost: "Off",
    showClock: true,
    showLogo: true,
    showArtwork: true,
    showMarks: true,
    lessMotion: false,
    subtitleStyle: normalizeSubtitleStyle(),
    bitrateMbps: null,
    passthrough: true,
    conversionNotice: true,
    subtitleSize: "System",
    subtitleBackground: "System",
    segments: {
        Intro: "Ask",
        Recap: "Ask",
        Preview: "Ask",
        Commercial: "Ask",
        Outro: "Ask",
    },
    screenReader: false,
    keepControls: false,
    countdownSeconds: 10,
    subtitleBurnIn: "Automatic",
    autoAdjustQuality: true,
    remoteBitrateMbps: 20,
    meteredBitrateMbps: 4,
    rewindSeconds: 0,
    postCredits: "KeepScenes",
    trailersBefore: true,
    stillWatchingEpisodes: 3,
};
export function readPreferences(): Preferences {
    const raw = localStorage.getItem("pictureshow.preferences");
    let v: any = {};
    try {
        const parsed = JSON.parse(raw ?? "{}");
        if (parsed && typeof parsed === "object" && !Array.isArray(parsed))
            v = parsed;
    } catch {}
    return {
        ...playerChoices(v),
        ...conversionChoices(v),
        theme: themes.includes(v.theme) ? v.theme : "Dark",
        themeMusic: v.themeMusic === true,
        libraryOpens: libraryOpenings.includes(v.libraryOpens)
            ? v.libraryOpens
            : "Recommended",
        dialogueBoost: dialogueModes.includes(v.dialogueBoost)
            ? v.dialogueBoost
            : "Off",
        showClock: v.showClock !== false,
        showLogo: v.showLogo !== false,
        bitrateMbps: qualityChoices.includes(v.bitrateMbps)
            ? v.bitrateMbps
            : null,
        passthrough: typeof v.passthrough === "boolean" ? v.passthrough : true,
        conversionNotice:
            typeof v.conversionNotice === "boolean" ? v.conversionNotice : true,
        subtitleStyle: normalizeSubtitleStyle(v.subtitleStyle),
        subtitleSize: [
            "System",
            "Small",
            "Normal",
            "Large",
            "ExtraLarge",
        ].includes(v.subtitleSize)
            ? v.subtitleSize
            : "System",
        subtitleBackground: ["System", "None", "Shadow", "Box"].includes(
            v.subtitleBackground,
        )
            ? v.subtitleBackground
            : "System",
        segments: Object.fromEntries(
            Object.keys(defaultPreferences.segments).map((k) => [
                k,
                ["Ask", "Auto", "Off"].includes(v.segments?.[k])
                    ? v.segments[k]
                    : "Ask",
            ]),
        ) as Preferences["segments"],
        subtitleBurnIn:
            v.subtitleBurnIn === "Always" || v.subtitleBurnIn === "ImageOnly"
                ? v.subtitleBurnIn
                : "Automatic",
        showArtwork: v.showArtwork !== false,
        showMarks: v.showMarks !== false,
        lessMotion: v.lessMotion === true,
        autoAdjustQuality: v.autoAdjustQuality !== false,
        remoteBitrateMbps: qualityChoices.includes(v.remoteBitrateMbps)
            ? v.remoteBitrateMbps
            : 20,
        meteredBitrateMbps: qualityChoices.includes(v.meteredBitrateMbps)
            ? v.meteredBitrateMbps
            : 4,
        rewindSeconds: resumeSteps.includes(v.rewindSeconds)
            ? v.rewindSeconds
            : 0,
        trailersBefore: v.trailersBefore !== false,
        postCredits:
            v.postCredits === "NextEpisode" ? "NextEpisode" : "KeepScenes",
        countdownSeconds: countdownChoices.includes(v.countdownSeconds)
            ? v.countdownSeconds
            : 10,
        stillWatchingEpisodes: watchingChoices.includes(v.stillWatchingEpisodes)
            ? v.stillWatchingEpisodes
            : 3,
        screenReader: v.screenReader === true,
        keepControls: v.keepControls === true,
    };
}
const languageCodes = [
    "",
    "eng",
    "spa",
    "fra",
    "deu",
    "jpn",
    "zho",
    "kor",
    "por",
    "ita",
    "rus",
    "ara",
    "hin",
] as const;

function preferenceLanguageLabel(code: string): string {
    if (!code) return tr("No preference");
    const locale = Words.locale;
    try {
        const tag = new Intl.Locale(code).language;
        const name = new Intl.DisplayNames([locale], {
            type: "language",
        }).of(tag);
        if (name) {
            const first = Array.from(name)[0] ?? "";
            return Words.given(
                first.toLocaleUpperCase(locale) + name.slice(first.length),
            );
        }
    } catch {
        /* Fall back to the code when the browser has no name for it. */
    }
    return code;
}

/** A language in its own words, so whoever needs it can find it. */
function languageName(tag: string): string {
    if (tag === Words.TEST) return tr("Test language");
    if (tag === Words.TEST_RIGHT_TO_LEFT) {
        return tr("Test language, right to left");
    }
    try {
        const own = new Intl.DisplayNames([tag], { type: "language" }).of(tag);
        if (own) {
            const first = Array.from(own)[0] ?? "";
            return first.toLocaleUpperCase(tag) + own.slice(first.length);
        }
    } catch {
        /* Fall back to the tag when the browser has no name for it. */
    }
    return tag;
}

/** Not shown while English is the only language there is. */
function LanguageRow() {
    useLanguage();
    const available = spokenLanguages();
    if (available.length < 2) return null;
    return (
        <ChoiceRow
            label={tr("Language")}
            focus="setting:language"
            value={chosenLanguage() ?? ""}
            options={[
                ["", tr("Same as the rest of this device")],
                ...available.map((tag): [string, string] => [
                    tag,
                    languageName(tag),
                ]),
            ]}
            onChange={(v) => void chooseLanguage(v || null)}
        />
    );
}
export function Settings({
    forgot,
    client,
    value,
    onChange,
    navigate,
    onError,
    group,
    onSignOut,
}: {
    forgot: () => void;
    onSignOut: () => void;
    client: Jellyfin;
    value: Preferences;
    onChange: (p: Preferences) => void;
    navigate: (r: any) => void;
    onError: (e: unknown) => void;
    /** The group a phone shows as its own page. */
    group?: string;
}) {
    const wide = useSyncExternalStore(
            (changed) => {
                const query = matchMedia(twoPanes);
                query.addEventListener("change", changed);
                return () => query.removeEventListener("change", changed);
            },
            () => matchMedia(twoPanes).matches,
        ),
        [open, setOpen] = useState<GroupId>(
            () => groups.find((g) => g.id === group)?.id ?? lastGroup(),
        );
    function choose(id: GroupId) {
        setOpen(id);
        try {
            sessionStorage.setItem(openKey, id);
        } catch {
            /* It opens on Account next time. */
        }
    }
    const { ready, prefs, change } = useHomePreferences(client, onError);
    const [editing, edit] = useState(false),
        [leaving, leave] = useState(false),
        [trouble, setTrouble] = useState(false);
    const account = client.account!,
        // SHELL-01: a machine id is no name, and one server needs none.
        serverName = displayServer(account.server, readSaved().servers),
        seconds = (n: number) => trn(n, "{n} second", "{n} seconds");
    const [config, setConfig] = useState<Record<string, unknown>>(),
        [error, setError] = useState(""),
        // A failed read of the server preferences, shown where they would be.
        [loadError, setLoadError] = useState(""),
        [busy, setBusy] = useState(false),
        [own, setOwn] = useState<OwnAccount>(),
        [asksWho, setAsksWho] = useState(asksWhoWatches),
        [attempt, setAttempt] = useState(0);
    const live = useRef(true),
        write = useRef(false),
        pending = useRef<{ name: string; value: string | boolean } | undefined>(
            undefined,
        );
    useEffect(() => {
        live.current = true;
        setConfig(undefined);
        setLoadError("");
        client
            .request<
                { Configuration: Record<string, unknown> } & Parameters<
                    typeof ownAccount
                >[0]
            >("Users/" + encode(client.account!.user.Id))
            .then((v) => {
                if (!live.current) return;
                setConfig(v.Configuration ?? {});
                setOwn(ownAccount(v));
                keepConfiguration(v.Configuration ?? {});
            })
            .catch((e) => {
                if (live.current) {
                    setLoadError(
                        e instanceof Error
                            ? e.message
                            : tr("Your language settings could not be loaded."),
                    );
                    onError(e);
                }
            });
        return () => {
            live.current = false;
        };
    }, [client.account!.accessToken, attempt]);
    // Home and the title pages read it from the signed-in person, without asking again.
    function keepConfiguration(next: Record<string, unknown>) {
        Object.assign(client.account!.user, { Configuration: next });
    }
    async function save(name: string, val: string | boolean) {
        if (!config || write.current) return;
        write.current = true;
        setBusy(true);
        pending.current = { name, value: val };
        try {
            const next = { ...config, [name]: val };
            await client.request(
                "Users/Configuration?userId=" + encode(client.account!.user.Id),
                next,
                "POST",
            );
            keepConfiguration(next);
            if (live.current) {
                setConfig(next);
                setError("");
                pending.current = undefined;
            }
        } catch (e) {
            if (live.current) {
                setError(
                    e instanceof Error
                        ? e.message
                        : tr("Could not save preference."),
                );
                onError(e);
            }
        } finally {
            write.current = false;
            if (live.current) setBusy(false);
        }
    }
    function patch<K extends keyof Preferences>(k: K, v: Preferences[K]) {
        patchAll({ [k]: v } as Partial<Preferences>);
    }
    function patchAll(part: Partial<Preferences>) {
        try {
            const next = { ...value, ...part };
            localStorage.setItem(
                "pictureshow.preferences",
                JSON.stringify(next),
            );
            onChange(next);
            setError("");
        } catch {
            setError(
                tr(
                    "This browser could not save your preference. Your previous choice is still active.",
                ),
            );
        }
    }
    const loading = loadError ? (
        // SET-09: a failed read says so where the settings would be, with
        // its Retry, instead of a Loading label that never finishes.
        <div role="alert" className="setting-load-error">
            <p>{tr("Your language settings could not be loaded.")}</p>
            <p className="muted">{loadError}</p>
            <button
                data-focus="settings:languages-retry"
                onClick={() => setAttempt((x) => x + 1)}
            >
                {tr("Retry loading languages")}
            </button>
        </div>
    ) : (
        <Waiting as="lines">{tr("Loading your language settings…")}</Waiting>
    );
    // The server's own settings for this viewer, saved with every other field untouched.
    const serverSwitch = (name: string, label: string, fallback: boolean) => (
        <SwitchRow
            key={name}
            label={label}
            captionId={"server-" + name}
            focus={"setting:" + name}
            busy={busy}
            checked={
                typeof config?.[name] === "boolean"
                    ? (config[name] as boolean)
                    : fallback
            }
            onChange={(v) => void save(name, v)}
        />
    );
    const content: Record<GroupId, () => React.ReactNode> = {
        account: () => (
            <>
                <p className="muted">
                    {serverName
                        ? tr("Signed in as {user} on {server}", {
                              user: account.user.Name,
                              server: serverName,
                          })
                        : tr("Signed in as {user}", {
                              user: account.user.Name,
                          })}
                </p>
                <button
                    className="ps-choice"
                    data-focus="settings:accounts"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    {tr("Switch user")}
                    <Icon name="chevron-right" />
                </button>
                {readSaved().accounts.length > 1 && (
                    <SwitchRow
                        label={tr("Ask who's watching when the app opens")}
                        captionId="ask-who"
                        focus="setting:ask-who"
                        checked={asksWho}
                        onChange={(on) => {
                            try {
                                askWhoWatches(on);
                                setAsksWho(on);
                            } catch {
                                setError(
                                    tr(
                                        "This browser could not save your preference. Your previous choice is still active.",
                                    ),
                                );
                            }
                        }}
                    />
                )}
                <ProfileSettings client={client} forgot={forgot} />
                {own?.mayChange &&
                    document.documentElement.dataset.screen !== "tv" && (
                        <OwnAccountRows
                            client={client}
                            own={own}
                            onOwn={setOwn}
                        />
                    )}
                <DevicesRow
                    client={client}
                    own={
                        own?.mayChange &&
                        document.documentElement.dataset.screen !== "tv"
                            ? own
                            : undefined
                    }
                    onOwn={setOwn}
                />
                <button
                    className="ps-choice"
                    data-focus="settings:server"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    <span className="choice-copy">
                        {tr("Your server")}
                        <small>
                            {[
                                serverName,
                                account.server.url,
                                account.server.version &&
                                    "Jellyfin" + " " + account.server.version,
                            ]
                                .filter(Boolean)
                                .join(" · ")}
                        </small>
                    </span>
                    <Icon name="chevron-right" />
                </button>
                <button
                    className="ps-choice"
                    data-focus="settings:sign-out"
                    onClick={() => leave(true)}
                >
                    {tr("Sign out")}
                </button>
                {leaving && (
                    <Confirmation
                        question={tr("Sign out of {user}?", {
                            user: account.user.Name,
                        })}
                        note={tr("You'll need the password to sign in again.")}
                        action={tr("Sign out")}
                        busy={false}
                        error=""
                        onCancel={() => leave(false)}
                        onConfirm={onSignOut}
                    />
                )}
            </>
        ),
        home: () => (
            <>
                <button
                    className="ps-choice"
                    disabled={!ready}
                    data-focus="settings:edit-home"
                    onClick={() => edit(true)}
                >
                    <span className="choice-name">{tr("Edit Home")}</span>
                    <span>
                        {!ready
                            ? tr("Loading…")
                            : prefs.pins.length || prefs.hidden.length
                              ? // For translators: count of rows pinned on the Home page.
                                trn(
                                    prefs.pins.length,
                                    "{n} pinned",
                                    "{n} pinned",
                                    { n: counted(prefs.pins.length) },
                                ) +
                                " · " +
                                // For translators: count of rows hidden from the Home page.
                                trn(
                                    prefs.hidden.length,
                                    "{n} hidden",
                                    "{n} hidden",
                                    { n: counted(prefs.hidden.length) },
                                )
                              : ""}
                    </span>
                    <Icon name="chevron-right" />
                </button>
                {editing && (
                    <EditHome client={client} close={() => edit(false)} />
                )}
                <SwitchRow
                    label={tr("Separate Next up row")}
                    captionId="home-separate"
                    focus="setting:separate-next-up"
                    busy={!ready}
                    checked={!prefs.mergeWatching}
                    onChange={(v) =>
                        change((p) => ({ ...p, mergeWatching: !v }))
                    }
                />
                <ChoiceRow
                    label={tr("Open libraries on")}
                    focus="setting:library-opens"
                    value={value.libraryOpens}
                    options={[
                        ["Recommended", tr("Recommended")],
                        ["All", tr("All titles")],
                        ["LastUsed", tr("Where I left it")],
                    ]}
                    onChange={(v) =>
                        patch("libraryOpens", v as Preferences["libraryOpens"])
                    }
                />
                <ChoiceRow
                    label={tr("Drop shows I stopped watching")}
                    focus="setting:next-up-days"
                    busy={!ready}
                    value={prefs.nextUp.days ?? "never"}
                    options={nextUpDays.map((n) => [
                        n ?? "never",
                        n === null
                            ? tr("Never")
                            : n === 365
                              ? tr("After a year without watching")
                              : trn(
                                    n / 30,
                                    "After a month without watching",
                                    "After {n} months without watching",
                                ),
                    ])}
                    onChange={(v) =>
                        change((p) => ({
                            ...p,
                            nextUp: {
                                ...p.nextUp,
                                days: v === "never" ? null : Number(v),
                            },
                        }))
                    }
                />
                <SwitchRow
                    label={tr("Offer the next episode of shows I rewatch")}
                    captionId="home-rewatches"
                    focus="setting:rewatches"
                    busy={!ready}
                    checked={prefs.nextUp.rewatches}
                    onChange={(v) =>
                        change((p) => ({
                            ...p,
                            nextUp: { ...p.nextUp, rewatches: v },
                        }))
                    }
                />
                {config ? (
                    <>
                        {serverSwitch(
                            "HidePlayedInLatest",
                            tr("Hide watched from Latest"),
                            true,
                        )}
                        {serverSwitch(
                            "DisplayMissingEpisodes",
                            tr("Show missing episodes"),
                            false,
                        )}
                    </>
                ) : (
                    loading
                )}
            </>
        ),
        appearance: () => (
            <>
                <LookNow client={client} value={value} />
                <ChoiceRow
                    label={tr("Theme")}
                    focus="setting:theme"
                    value={value.theme}
                    options={[
                        ["System", tr("Same as the rest of this device")],
                        ["Light", tr("Light")],
                        ["Dark", tr("Dark")],
                    ]}
                    onChange={(v) => patch("theme", v as Preferences["theme"])}
                />
                <LanguageRow />
                <SwitchRow
                    label={tr("Show pictures behind titles")}
                    captionId="appearance-artwork"
                    checked={value.showArtwork}
                    onChange={(v) => patch("showArtwork", v)}
                />
                <SwitchRow
                    label={tr("Show title logos")}
                    captionId="appearance-logo"
                    checked={value.showLogo}
                    onChange={(v) => patch("showLogo", v)}
                />
                <SwitchRow
                    label={tr("Ticks and counts on posters")}
                    captionId="appearance-marks"
                    checked={value.showMarks}
                    onChange={(v) => patch("showMarks", v)}
                />
                <SwitchRow
                    label={tr("Less motion")}
                    captionId="appearance-motion"
                    checked={value.lessMotion}
                    onChange={(v) => patch("lessMotion", v)}
                />
                <SwitchRow
                    label={tr("Play theme music on title pages")}
                    captionId="appearance-music"
                    checked={value.themeMusic}
                    onChange={(v) => patch("themeMusic", v)}
                />
                <SwitchRow
                    label={tr("Show the clock on Home")}
                    captionId="appearance-clock"
                    checked={value.showClock}
                    onChange={(v) => patch("showClock", v)}
                />
            </>
        ),
        playback: () => (
            <>
                <h3>{trIn("video or sound", "Quality")}</h3>
                <ChoiceRow
                    label={tr("At home")}
                    focus="setting:bitrate"
                    value={value.bitrateMbps ?? "auto"}
                    options={[
                        ["auto", tr("Auto · up to 200 Mbps")],
                        ...qualityChoices
                            .filter((v) => v !== null)
                            .map(
                                (v) =>
                                    [v, tr("{n} Mbps", { n: v })] as [
                                        number,
                                        string,
                                    ],
                            ),
                    ]}
                    onChange={(v) =>
                        patch("bitrateMbps", v === "auto" ? null : Number(v))
                    }
                />
                {(
                    [
                        ["remoteBitrateMbps", tr("Away from home")],
                        ...(mobileDataHere()
                            ? ([
                                  ["meteredBitrateMbps", tr("On mobile data")],
                              ] as const)
                            : []),
                    ] as const
                ).map(([key, label]) => (
                    <ChoiceRow
                        key={key}
                        label={label}
                        focus={"setting:" + key}
                        value={value[key] ?? "auto"}
                        options={qualityChoices.map((n) => [
                            n ?? "auto",
                            n === null
                                ? // For translators: the video quality the app picks by itself.
                                  tr("Auto")
                                : tr("{n} Mbps", { n }),
                        ])}
                        onChange={(v) =>
                            patch(key, v === "auto" ? null : Number(v))
                        }
                    />
                ))}
                <SwitchRow
                    label={tr("Lower the quality when the connection is slow")}
                    captionId="quality-adjust-help"
                    checked={value.autoAdjustQuality}
                    onChange={(v) => patch("autoAdjustQuality", v)}
                />
                <label className="choice-row">
                    <span className="switch-copy">
                        <span className="switch-text">
                            {tr("Music quality")}
                        </span>
                    </span>
                    <MusicQuality />
                </label>
                <h3>{tr("Controls")}</h3>
                {(
                    [
                        ["skipBackSeconds", tr("Skip back")],
                        ["skipForwardSeconds", tr("Skip forward")],
                    ] as const
                ).map(([key, label]) => (
                    <ChoiceRow
                        key={key}
                        label={label}
                        focus={"setting:" + key}
                        value={value[key]}
                        options={skipSeconds.map((n) => [n, seconds(n)])}
                        onChange={(v) => patch(key, Number(v))}
                    />
                ))}
                {!touchOnly() && (
                    <ChoiceRow
                        label={tr("Left and Right keys")}
                        focus="setting:arrows"
                        value={value.arrows}
                        options={[
                            ["Skip", trIn("arrow keys", "Skip")],
                            ["ShowControls", tr("Show controls")],
                        ]}
                        onChange={(v) =>
                            patch("arrows", v as Preferences["arrows"])
                        }
                    />
                )}
                <ChoiceRow
                    label={tr("Hide controls after")}
                    focus="setting:controls-time"
                    value={
                        value.keepControls
                            ? "never"
                            : (value.controlsSeconds ?? "auto")
                    }
                    options={[
                        ["auto", tr("Automatic")],
                        ...controlsSeconds.map(
                            (n) => [n, seconds(n)] as [number, string],
                        ),
                        ["never", tr("Never")],
                    ]}
                    onChange={(v) =>
                        patchAll({
                            keepControls: v === "never",
                            controlsSeconds: Number(v) || null,
                        })
                    }
                />
                <ChoiceRow
                    label={tr("Usual speed")}
                    focus="setting:speed"
                    value={value.defaultSpeed}
                    options={playbackSpeeds.map((n) => [
                        n,
                        n === 1
                            ? trIn("speed", "Normal")
                            : tr("{speed}×", { speed: decimal(n, 2) }),
                    ])}
                    onChange={(v) => patch("defaultSpeed", Number(v))}
                />
                <h3>{tr("Starting and ending")}</h3>
                <SwitchRow
                    label={tr("Trailers before films")}
                    captionId="trailers-before"
                    focus="setting:trailers"
                    checked={value.trailersBefore}
                    onChange={(v) => patch("trailersBefore", v)}
                />
                <ChoiceRow
                    label={tr("Go back a little when resuming")}
                    focus="setting:rewind"
                    value={value.rewindSeconds}
                    options={resumeSteps.map((n) => [
                        n,
                        n ? seconds(n) : tr("Off"),
                    ])}
                    onChange={(v) => patch("rewindSeconds", Number(v))}
                />
                <ChoiceRow
                    label={tr("When the credits start")}
                    focus="setting:credits"
                    value={value.postCredits}
                    options={[
                        ["KeepScenes", tr("Play to the end")],
                        ["NextEpisode", tr("Next episode")],
                    ]}
                    onChange={(v) =>
                        patch("postCredits", v as Preferences["postCredits"])
                    }
                />
                <ChoiceRow
                    label={tr("Countdown to the next episode")}
                    focus="setting:countdown"
                    value={value.countdownSeconds}
                    options={countdownChoices.map((n) => [
                        n,
                        n ? seconds(n) : tr("Off"),
                    ])}
                    onChange={(v) => patch("countdownSeconds", Number(v))}
                />
                <SwitchRow
                    label={tr("Ask before playing the next episode")}
                    focus="setting:next-episode-ask"
                    captionId="screen-reader-caption"
                    checked={value.screenReader}
                    onChange={(v) => patch("screenReader", v)}
                />
                <ChoiceRow
                    label={tr("Ask if I'm still watching")}
                    focus="setting:still-watching"
                    value={value.stillWatchingEpisodes}
                    options={watchingChoices.map((n) => [
                        n,
                        n
                            ? trn(
                                  n,
                                  "After {n} episode or {minutes} minutes",
                                  "After {n} episodes or {minutes} minutes",
                                  { n, minutes: n * 30 },
                              )
                            : tr("Off"),
                    ])}
                    onChange={(v) => patch("stillWatchingEpisodes", Number(v))}
                />
                <h3>{tr("Skip intros and ads")}</h3>
                {(
                    [
                        ["Intro", tr("Intros")],
                        ["Recap", tr("Recaps")],
                        ["Preview", tr("Previews")],
                        ["Commercial", tr("Ads")],
                        ["Outro", tr("Credits")],
                    ] as const
                ).map(([kind, label]) => (
                    <ChoiceRow
                        key={kind}
                        label={label}
                        focus={"setting:skip-" + kind}
                        value={value.segments[kind]}
                        options={[
                            ["Ask", tr("Show a Skip button")],
                            ["Auto", tr("Skip")],
                            ["Off", tr("Play")],
                        ]}
                        onChange={(v) =>
                            patch("segments", {
                                ...value.segments,
                                [kind]: v as "Ask" | "Auto" | "Off",
                            })
                        }
                    />
                ))}
            </>
        ),
        subtitles: () => (
            <>
                <h3>{tr("Subtitle size and look")}</h3>
                <CaptionEditor
                    value={value}
                    change={(v) => {
                        try {
                            const next = { ...value, ...v };
                            localStorage.setItem(
                                "pictureshow.preferences",
                                JSON.stringify(next),
                            );
                            onChange(next);
                        } catch {
                            setError(tr("Could not save subtitle settings."));
                        }
                    }}
                />
                <h3>{tr("Languages")}</h3>
                {!config || loadError ? (
                    loading
                ) : (
                    <div aria-busy={busy} className="setting-rows">
                        {(
                            [
                                [
                                    "AudioLanguagePreference",
                                    tr("Spoken language"),
                                ],
                                [
                                    "SubtitleLanguagePreference",
                                    tr("Subtitle language"),
                                ],
                            ] as const
                        ).map(([key, label]) => (
                            <ChoiceRow
                                key={key}
                                label={label}
                                busy={busy}
                                focus={"setting:" + key}
                                value={languageOption(
                                    String(config[key] ?? ""),
                                    [...languageCodes],
                                )}
                                options={languageCodes.map((code) => [
                                    code,
                                    preferenceLanguageLabel(code),
                                ])}
                                onChange={(v) => void save(key, v)}
                            />
                        ))}
                        <ChoiceRow
                            label={tr("Show subtitles")}
                            busy={busy}
                            focus="setting:SubtitleMode"
                            value={String(config.SubtitleMode ?? "Default")}
                            options={[
                                ["Default", tr("As the file says")],
                                ["Always", tr("Always")],
                                ["OnlyForced", tr("Only foreign parts")],
                                ["None", tr("Never")],
                                ["Smart", tr("When I don't speak it")],
                            ]}
                            onChange={(v) => void save("SubtitleMode", v)}
                        />
                        {serverSwitch(
                            "PlayDefaultAudioTrack",
                            tr("Use the file's main audio"),
                            true,
                        )}
                        {serverSwitch(
                            "RememberAudioSelections",
                            tr("Remember the audio I pick"),
                            true,
                        )}
                        {serverSwitch(
                            "RememberSubtitleSelections",
                            tr("Remember the subtitles I pick"),
                            true,
                        )}
                    </div>
                )}
                <h3>{tr("Subtitles that can't be shown here")}</h3>
                <ChoiceRow
                    label={tr("Draw subtitles into the video")}
                    focus="setting:burn-in"
                    value={value.subtitleBurnIn}
                    options={[
                        ["Automatic", tr("Automatic")],
                        ["ImageOnly", tr("Image subtitles")],
                        ["Always", tr("Always")],
                    ]}
                    onChange={(v) =>
                        patch(
                            "subtitleBurnIn",
                            v as Preferences["subtitleBurnIn"],
                        )
                    }
                />
            </>
        ),
        sound: () => (
            // SET-02: a browser always decodes the sound itself, so there is
            // no passthrough to switch on or off; say so instead.
            <>
                <ChoiceRow
                    label={tr("Dialogue boost")}
                    focus="setting:dialogue-boost"
                    value={value.dialogueBoost}
                    options={[
                        ["Off", tr("Off")],
                        ["Dialogue", tr("Clear dialogue")],
                        ["Night", tr("Night mode")],
                    ]}
                    onChange={(v) => patch("dialogueBoost", v as DialogueMode)}
                />
                <div className="setting-readonly" id="passthrough-row">
                    <span className="switch-text">
                        {tr("Audio passthrough")}
                    </span>
                    <span className="muted">
                        {tr("Not available in browsers")}
                    </span>
                </div>
            </>
        ),
        devices: () => (
            <>
                <DeviceName />
                <Devices settings />
                <Requests client={client} settings />
            </>
        ),
        help: () => (
            <>
                <button
                    className="ps-choice"
                    data-focus="settings:troubleshooting"
                    onClick={() => setTrouble(true)}
                >
                    <span className="choice-name">
                        {tr("Playback troubleshooting")}
                    </span>
                    <Icon name="chevron-right" />
                </button>
                {trouble && (
                    <Sheet
                        title={tr("Playback troubleshooting")}
                        close={() => setTrouble(false)}
                    >
                        <Troubleshooting value={value} patch={patch} />
                    </Sheet>
                )}
                <SwitchRow
                    label={tr("Say when a video is converted")}
                    focus="setting:conversion-notice"
                    captionId="conversion-notice-caption"
                    checked={value.conversionNotice}
                    onChange={(v) => patch("conversionNotice", v)}
                />
                {(
                    [
                        ["device", tr("What this browser can play")],
                        ["support", tr("Support Pictureshow")],
                        ["about", tr("About Pictureshow")],
                    ] as const
                ).map(([kind, label]) => (
                    <button
                        key={kind}
                        className="ps-choice"
                        data-focus={"settings:" + kind}
                        onClick={() => navigate({ kind })}
                    >
                        <span className="choice-name">{label}</span>
                        {kind === "about" && (
                            <span>{tr("Version {version}", { version })}</span>
                        )}
                        <Icon name="chevron-right" />
                    </button>
                ))}
            </>
        ),
    };
    const shown = groups.find((g) => g.id === (wide ? open : group));
    return (
        <section
            className="settings-page"
            data-page={!wide && shown ? "group" : undefined}
        >
            <h1 tabIndex={-1} data-autofocus>
                {!wide && shown ? groupTitle(shown.id) : tr("Settings")}
            </h1>
            {error && (
                <div role="alert">
                    <p>{error}</p>
                    <button
                        onClick={() =>
                            pending.current
                                ? void save(
                                      pending.current.name,
                                      pending.current.value,
                                  )
                                : setAttempt((x) => x + 1)
                        }
                    >
                        {tr("Retry preferences")}
                    </button>
                </div>
            )}
            {(wide || !shown) && (
                <nav
                    className="settings-groups"
                    aria-label={tr("Settings sections")}
                >
                    {groups.map((g) => (
                        <button
                            key={g.id}
                            aria-current={
                                wide && g.id === open ? "true" : undefined
                            }
                            data-focus={"settings-group:" + g.id}
                            onFocus={(e) => {
                                const list = e.currentTarget.parentElement!;
                                // Coming from outside, focus lands on the open group.
                                if (
                                    wide &&
                                    g.id !== open &&
                                    document.documentElement.dataset.input ===
                                        "keyboard" &&
                                    e.relatedTarget &&
                                    !list.contains(e.relatedTarget)
                                ) {
                                    list.querySelector<HTMLElement>(
                                        "[aria-current]",
                                    )?.focus();
                                    return;
                                }
                                // With a remote the group beside the list follows the focus, as on TV.
                                if (
                                    wide &&
                                    document.documentElement.dataset.input ===
                                        "keyboard"
                                )
                                    choose(g.id);
                            }}
                            onClick={() =>
                                wide
                                    ? choose(g.id)
                                    : navigate({
                                          kind: "settings",
                                          group: g.id,
                                      })
                            }
                        >
                            <Icon name={g.icon} />
                            <span>{groupTitle(g.id)}</span>
                            <Icon name="chevron-right" />
                        </button>
                    ))}
                </nav>
            )}
            {shown && (
                <div className="setting-list" data-lines key={shown.id}>
                    {wide && <h2>{groupTitle(shown.id)}</h2>}
                    {content[shown.id]()}
                    {busy && <p role="status">{tr("Saving…")}</p>}
                </div>
            )}
        </section>
    );
}

/** A phone or tablet with nothing but its screen has no Left and Right keys. */
const touchOnly = () =>
    // Not shown: CSS media query.
    matchMedia("(hover: none) and (pointer: coarse)").matches;

/** What the choices below do, on a title of the viewer's own. */
function LookNow({ client, value }: { client: Jellyfin; value: Preferences }) {
    const [item, setItem] = useState<CatalogItem>();
    useEffect(() => {
        let live = true;
        client
            .catalog<{ Items: CatalogItem[] }>(
                "Items?" +
                    new URLSearchParams({
                        includeItemTypes: "Movie,Series",
                        imageTypes: "Backdrop",
                        recursive: "true",
                        sortBy: "DatePlayed,DateCreated",
                        sortOrder: "Descending",
                        limit: "12",
                    }),
            )
            .then(
                ({ Items }) =>
                    live &&
                    setItem(Items.find((i) => i.ImageTags?.Logo) ?? Items[0]),
                () => {},
            );
        return () => {
            live = false;
        };
    }, [client]);
    if (!item) return null;
    const art = heroArt(item),
        poster = imagePath(item, 240);
    return (
        <div className="look-now" aria-hidden="true">
            {value.showArtwork && art.backdrop && (
                <Backdrop
                    client={client}
                    path={imageOf(art.backdrop, 1280)}
                    words=".look-now-words"
                />
            )}
            <div className="look-now-words">
                <div className="title-place">
                    <TitleName
                        client={client}
                        logo={value.showLogo ? art.logo : undefined}
                        name={item.Name}
                        level={2}
                    />
                </div>
                <p className="facts">
                    {[item.ProductionYear, item.OfficialRating]
                        .filter(Boolean)
                        .join(" · ")}
                </p>
            </div>
            {poster && (
                <span className="catalog-art">
                    <PrivateImage client={client} path={poster} />
                    <span className="catalog-badges" data-watched>
                        <Icon name="check" />
                    </span>
                </span>
            )}
        </div>
    );
}

/** SET-32: what other devices and the server call this browser. */
function DeviceName() {
    const [name, setName] = useState(deviceName()),
        [typed, type] = useState<string>();
    return (
        <>
            <button
                className="ps-choice"
                data-focus="settings:device-name"
                onClick={() => type(name)}
            >
                <span className="choice-name">
                    {tr("Name of this browser")}
                </span>
                <span>{name}</span>
            </button>
            {typed !== undefined && (
                <Sheet
                    title={tr("Name of this browser")}
                    close={() => type(undefined)}
                >
                    <form
                        onSubmit={(e) => {
                            e.preventDefault();
                            renameDevice(typed);
                            setName(deviceName());
                            type(undefined);
                        }}
                    >
                        <label>
                            {
                                // For translators: label for the text field where the viewer names this browser.
                                tr("Name")
                            }
                            <input
                                data-first
                                onFocus={(e) => e.target.select()}
                                autoComplete="off"
                                maxLength={40}
                                placeholder={WEB_DEVICE_NAME}
                                value={typed}
                                onChange={(e) => type(e.target.value)}
                            />
                        </label>
                        <button className="primary">{tr("Save")}</button>
                    </form>
                </Sheet>
            )}
        </>
    );
}

function convertChoiceLabel(choice: Preferences["convert"]): string {
    switch (choice) {
        case "WhenNeeded":
            return tr("Only when needed");
        case "FourK":
            return tr("4K videos");
        case "Av1":
            return tr("AV1 videos");
        case "FourKAndAv1":
            return tr("4K and AV1 videos");
        case "Everything":
            return tr("Every video");
    }
}

/** SET-34: what to try when a video won't play well here. The player and its decoder are the browser's own. */
function Troubleshooting({
    value,
    patch,
}: {
    value: Preferences;
    patch: <K extends keyof Preferences>(k: K, v: Preferences[K]) => void;
}) {
    return (
        <div className="setting-list" data-lines>
            <SwitchRow
                label={tr("Play files as they are")}
                captionId="trouble-originals"
                focus="setting:play-originals"
                checked={value.playOriginals}
                onChange={(v) => patch("playOriginals", v)}
            />
            <ChoiceRow
                label={tr("Convert on the server")}
                focus="setting:convert"
                value={value.convert}
                options={convertChoices.map((choice) => [
                    choice,
                    convertChoiceLabel(choice),
                ])}
                onChange={(v) => patch("convert", v as Preferences["convert"])}
            />
            <ChoiceRow
                label={tr("Convert to")}
                focus="setting:convert-to"
                value={value.convertedFormat}
                options={[
                    ["Automatic", tr("Automatic")],
                    ["H264", "H.264"],
                    ["Hevc", "HEVC"],
                ]}
                onChange={(v) =>
                    patch(
                        "convertedFormat",
                        v as Preferences["convertedFormat"],
                    )
                }
            />
        </div>
    );
}

/**
 * SET-25: the groups of Settings under the names, order and help lines every platform has. Downloads
 * is left out: a browser has no place to keep them.
 */
const groups = [
    {
        id: "account",
        icon: "person",
    },
    {
        id: "home",
        icon: "home",
    },
    {
        id: "appearance",
        icon: "palette",
    },
    {
        id: "playback",
        icon: "play-outline",
    },
    {
        id: "subtitles",
        icon: "cc",
    },
    {
        id: "sound",
        icon: "sound",
    },
    {
        id: "devices",
        icon: "cast",
    },
    {
        id: "help",
        icon: "info",
    },
] as const satisfies readonly {
    id: string;
    icon: IconName;
}[];
type GroupId = (typeof groups)[number]["id"];
function groupTitle(id: GroupId): string {
    switch (id) {
        case "account":
            return tr("Account");
        case "home":
            // For translators: the app's first page, with the viewer's own rows.
            return tr("Home");
        case "appearance":
            return tr("Appearance");
        case "playback":
            return tr("Playback");
        case "subtitles":
            return tr("Subtitles & languages");
        case "sound":
            return tr("Sound & picture");
        case "devices":
            return tr("Devices & services");
        case "help":
            return tr("Help & about");
    }
}
const openKey = "pictureshow.settings-group";
function lastGroup(): GroupId {
    try {
        const last = sessionStorage.getItem(openKey);
        return groups.find((g) => g.id === last)?.id ?? "account";
    } catch {
        return "account";
    }
}
const twoPanes = "(min-width: 900px)";
