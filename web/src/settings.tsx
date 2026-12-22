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
import { Jellyfin, encode } from "@pictureshow/core";
import { countdownChoices, watchingChoices } from "../core/src/continuation";
import { resumeSteps } from "../core/src/playback-tuning";
import { qualityChoices, qualityLabel } from "../core/src/player-quality";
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
import { Confirmation, readSaved } from "./accounts";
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
        bitrateMbps: [4, 10, 20, 40, 80, 120].includes(v.bitrateMbps)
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
const languages = [
    ["", "No preference"],
    ["eng", "English"],
    ["spa", "Spanish"],
    ["fra", "French"],
    ["deu", "German"],
    ["jpn", "Japanese"],
    ["zho", "Chinese"],
    ["kor", "Korean"],
    ["por", "Portuguese"],
    ["ita", "Italian"],
    ["rus", "Russian"],
    ["ara", "Arabic"],
    ["hin", "Hindi"],
];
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
        seconds = (n: number) => n + " seconds";
    const [config, setConfig] = useState<Record<string, unknown>>(),
        [error, setError] = useState(""),
        // A failed read of the server preferences, shown where they would be.
        [loadError, setLoadError] = useState(""),
        [busy, setBusy] = useState(false),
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
            .request<{ Configuration: Record<string, unknown> }>(
                "Users/" + encode(client.account!.user.Id),
            )
            .then((v) => {
                if (!live.current) return;
                setConfig(v.Configuration ?? {});
                keepConfiguration(v.Configuration ?? {});
            })
            .catch((e) => {
                if (live.current) {
                    setLoadError(
                        e instanceof Error
                            ? e.message
                            : "Your language settings could not be loaded.",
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
                        : "Could not save preference.",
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
                "This browser could not save your preference. Your previous choice is still active.",
            );
        }
    }
    const loading = loadError ? (
        // SET-09: a failed read says so where the settings would be, with
        // its Retry, instead of a Loading label that never finishes.
        <div role="alert" className="setting-load-error">
            <p>Your language settings could not be loaded.</p>
            <p className="muted">{loadError}</p>
            <button
                data-focus="settings:languages-retry"
                onClick={() => setAttempt((x) => x + 1)}
            >
                Retry loading languages
            </button>
        </div>
    ) : (
        <p role="status">Loading your language settings…</p>
    );
    // The server's own settings for this viewer, saved with every other field untouched.
    const serverSwitch = (
        name: string,
        label: string,
        caption: string,
        fallback: boolean,
    ) => (
        <SwitchRow
            key={name}
            label={label}
            captionId={"server-" + name}
            caption={caption}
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
                    Signed in as {account.user.Name}
                    {serverName ? " on " + serverName : ""}
                </p>
                <button
                    className="ps-choice"
                    data-focus="settings:accounts"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    Switch user
                    <Icon name="chevron-right" />
                </button>
                <ProfileSettings client={client} forgot={forgot} />
                <button
                    className="ps-choice"
                    data-focus="settings:server"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    <span className="choice-copy">
                        Your server
                        <small>
                            {[
                                serverName,
                                account.server.url,
                                account.server.version &&
                                    "Jellyfin " + account.server.version,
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
                    Sign out
                </button>
                {leaving && (
                    <Confirmation
                        question={`Sign out of ${account.user.Name}?`}
                        note="You'll need the password to sign in again."
                        action="Sign out"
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
                    <span className="choice-copy">
                        Edit Home
                        <small>Choose the rows on Home and their order.</small>
                    </span>
                    <span>
                        {!ready
                            ? "Loading…"
                            : prefs.pins.length || prefs.hidden.length
                              ? prefs.pins.length +
                                " pinned · " +
                                prefs.hidden.length +
                                " hidden"
                              : ""}
                    </span>
                    <Icon name="chevron-right" />
                </button>
                {editing && (
                    <EditHome client={client} close={() => edit(false)} />
                )}
                <SwitchRow
                    label="Separate Next up row"
                    captionId="home-separate"
                    caption={
                        prefs.mergeWatching
                            ? "Next episodes follow what you're watching in one Continue watching row on Home."
                            : "Next up has its own row on Home."
                    }
                    focus="setting:separate-next-up"
                    busy={!ready}
                    checked={!prefs.mergeWatching}
                    onChange={(v) =>
                        change((p) => ({ ...p, mergeWatching: !v }))
                    }
                />
                <ChoiceRow
                    label="Open libraries on"
                    focus="setting:library-opens"
                    value={value.libraryOpens}
                    options={[
                        ["Recommended", "Recommended"],
                        ["All", "All titles"],
                        ["LastUsed", "Where I left it"],
                    ]}
                    onChange={(v) =>
                        patch("libraryOpens", v as Preferences["libraryOpens"])
                    }
                />
                <ChoiceRow
                    label="Drop shows from Next up"
                    help="Clears out shows you gave up on. Watch one again and it comes back."
                    focus="setting:next-up-days"
                    busy={!ready}
                    value={prefs.nextUp.days ?? "never"}
                    options={nextUpDays.map((n) => [
                        n ?? "never",
                        n === null
                            ? "Never"
                            : n === 30
                              ? "After a month without watching"
                              : n === 365
                                ? "After a year without watching"
                                : `After ${n / 30} months without watching`,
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
                    label="Next up for shows you watch again"
                    captionId="home-rewatches"
                    caption="Offers the next episode of a show you've finished and started over."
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
                            "Hide watched from Latest",
                            "In every Jellyfin app you use.",
                            true,
                        )}
                        {serverSwitch(
                            "DisplayMissingEpisodes",
                            "Show missing episodes",
                            "Lists the episodes your server doesn't have yet.",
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
                <ChoiceRow
                    label="Theme"
                    help="Videos always play on black."
                    focus="setting:theme"
                    value={value.theme}
                    options={[
                        ["System", "Same as the rest of this device"],
                        ["Light", "Light"],
                        ["Dark", "Dark"],
                    ]}
                    onChange={(v) => patch("theme", v as Preferences["theme"])}
                />
                <SwitchRow
                    label="Artwork behind titles"
                    captionId="appearance-artwork"
                    caption="The large picture behind a film or show."
                    checked={value.showArtwork}
                    onChange={(v) => patch("showArtwork", v)}
                />
                <SwitchRow
                    label="Title logos"
                    captionId="appearance-logo"
                    caption="Shows a title's own lettering when it has any. Off writes the name out."
                    checked={value.showLogo}
                    onChange={(v) => patch("showLogo", v)}
                />
                <SwitchRow
                    label="Ticks and counts on posters"
                    captionId="appearance-marks"
                    caption="Marks what you've watched and how many episodes are left."
                    checked={value.showMarks}
                    onChange={(v) => patch("showMarks", v)}
                />
                <SwitchRow
                    label="Less motion"
                    captionId="appearance-motion"
                    caption="Pages and pictures change at once instead of sliding and fading."
                    checked={value.lessMotion}
                    onChange={(v) => patch("lessMotion", v)}
                />
                <SwitchRow
                    label="Theme music"
                    captionId="appearance-music"
                    caption="Plays a show's or film's theme quietly on its page, if your server has it."
                    checked={value.themeMusic}
                    onChange={(v) => patch("themeMusic", v)}
                />
                <SwitchRow
                    label="Clock"
                    captionId="appearance-clock"
                    caption="Shows the time beside the featured title on Home."
                    checked={value.showClock}
                    onChange={(v) => patch("showClock", v)}
                />
            </>
        ),
        playback: () => (
            <>
                <h3>Quality</h3>
                <ChoiceRow
                    label="At home"
                    help="Max streaming bitrate on the same network as your server."
                    focus="setting:bitrate"
                    value={value.bitrateMbps ?? "auto"}
                    options={[
                        ["auto", "Auto · up to 200 Mbps"],
                        ...[120, 80, 40, 20, 10, 4].map(
                            (v) => [v, v + " Mbps"] as [number, string],
                        ),
                    ]}
                    onChange={(v) =>
                        patch("bitrateMbps", v === "auto" ? null : Number(v))
                    }
                />
                {(
                    [
                        ["remoteBitrateMbps", "Away from home", undefined],
                        [
                            "meteredBitrateMbps",
                            "On mobile data",
                            "Choose a lower number to use less data. Also for a hotspot.",
                        ],
                    ] as const
                ).map(([key, label, help]) => (
                    <ChoiceRow
                        key={key}
                        label={label}
                        help={help}
                        focus={"setting:" + key}
                        value={value[key] ?? "auto"}
                        options={qualityChoices.map((n) => [
                            n ?? "auto",
                            qualityLabel(n),
                        ])}
                        onChange={(v) =>
                            patch(key, v === "auto" ? null : Number(v))
                        }
                    />
                ))}
                <SwitchRow
                    label="Lower quality when it's slow"
                    captionId="quality-adjust-help"
                    caption="Keeps playing instead of stopping to load."
                    checked={value.autoAdjustQuality}
                    onChange={(v) => patch("autoAdjustQuality", v)}
                />
                <label className="choice-row">
                    <span className="switch-copy">
                        <span className="switch-text">Music quality</span>
                    </span>
                    <MusicQuality />
                </label>
                <h3>Controls</h3>
                {(
                    [
                        ["skipBackSeconds", "Skip back"],
                        ["skipForwardSeconds", "Skip forward"],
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
                        label="Left and Right keys"
                        help="While nothing is over the picture."
                        focus="setting:arrows"
                        value={value.arrows}
                        options={[
                            ["Skip", "Skip"],
                            ["ShowControls", "Show controls"],
                        ]}
                        onChange={(v) =>
                            patch("arrows", v as Preferences["arrows"])
                        }
                    />
                )}
                <ChoiceRow
                    label="Hide controls after"
                    focus="setting:controls-time"
                    help={
                        value.keepControls
                            ? "Useful with a screen reader."
                            : undefined
                    }
                    value={
                        value.keepControls
                            ? "never"
                            : (value.controlsSeconds ?? "auto")
                    }
                    options={[
                        ["auto", "Automatic"],
                        ...controlsSeconds.map(
                            (n) => [n, seconds(n)] as [number, string],
                        ),
                        ["never", "Never"],
                    ]}
                    onChange={(v) =>
                        patchAll({
                            keepControls: v === "never",
                            controlsSeconds: Number(v) || null,
                        })
                    }
                />
                <ChoiceRow
                    label="Usual speed"
                    help="Every film and episode starts at this speed."
                    focus="setting:speed"
                    value={value.defaultSpeed}
                    options={playbackSpeeds.map((n) => [
                        n,
                        n === 1 ? "Normal" : n + "×",
                    ])}
                    onChange={(v) => patch("defaultSpeed", Number(v))}
                />
                <h3>Starting and ending</h3>
                <ChoiceRow
                    label="Go back a little when resuming"
                    focus="setting:rewind"
                    value={value.rewindSeconds}
                    options={resumeSteps.map((n) => [
                        n,
                        n ? n + " seconds" : "Off",
                    ])}
                    onChange={(v) => patch("rewindSeconds", Number(v))}
                />
                <ChoiceRow
                    label="When the credits start"
                    help={
                        value.postCredits === "NextEpisode"
                            ? "The next episode starts during the credits, unless you cancel it."
                            : "Plays any scenes after the credits before the next episode starts."
                    }
                    focus="setting:credits"
                    value={value.postCredits}
                    options={[
                        ["KeepScenes", "Play to the end"],
                        ["NextEpisode", "Next episode"],
                    ]}
                    onChange={(v) =>
                        patch("postCredits", v as Preferences["postCredits"])
                    }
                />
                <ChoiceRow
                    label="Countdown to the next episode"
                    help={
                        value.countdownSeconds
                            ? undefined
                            : "Waits for you to choose Play next."
                    }
                    focus="setting:countdown"
                    value={value.countdownSeconds}
                    options={countdownChoices.map((n) => [
                        n,
                        n ? n + " seconds" : "Off",
                    ])}
                    onChange={(v) => patch("countdownSeconds", Number(v))}
                />
                <SwitchRow
                    label="Ask before playing the next episode"
                    focus="setting:next-episode-ask"
                    captionId="screen-reader-caption"
                    caption="Useful with a screen reader: the next episode waits until you press Play now."
                    checked={value.screenReader}
                    onChange={(v) => patch("screenReader", v)}
                />
                <ChoiceRow
                    label="Ask if I'm still watching"
                    focus="setting:still-watching"
                    value={value.stillWatchingEpisodes}
                    options={watchingChoices.map((n) => [
                        n,
                        n
                            ? "After " +
                              n +
                              " episodes or " +
                              n * 30 +
                              " minutes"
                            : "Off",
                    ])}
                    onChange={(v) => patch("stillWatchingEpisodes", Number(v))}
                />
                <h3>Skip intros and ads</h3>
                {(
                    [
                        ["Intro", "Intros"],
                        ["Recap", "Recaps"],
                        ["Preview", "Previews"],
                        ["Commercial", "Ads"],
                        ["Outro", "Credits"],
                    ] as const
                ).map(([kind, label]) => (
                    <ChoiceRow
                        key={kind}
                        label={label}
                        focus={"setting:skip-" + kind}
                        value={value.segments[kind]}
                        options={[
                            ["Ask", "Show a Skip button"],
                            ["Auto", "Skip"],
                            ["Off", "Play"],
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
                <h3>Subtitle size and look</h3>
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
                            setError("Could not save subtitle settings.");
                        }
                    }}
                />
                <h3>Languages</h3>
                <p className="muted">
                    These follow your account to every Jellyfin app.
                </p>
                {!config || loadError ? (
                    loading
                ) : (
                    <div aria-busy={busy} className="setting-rows">
                        {[
                            ["AudioLanguagePreference", "Spoken language"],
                            ["SubtitleLanguagePreference", "Subtitle language"],
                        ].map(([key, label]) => (
                            <ChoiceRow
                                key={key}
                                label={label}
                                busy={busy}
                                focus={"setting:" + key}
                                value={languageOption(
                                    String(config[key] ?? ""),
                                    languages.map(([code]) => code),
                                )}
                                options={languages as [string, string][]}
                                onChange={(v) => void save(key, v)}
                            />
                        ))}
                        <ChoiceRow
                            label="Show subtitles"
                            busy={busy}
                            focus="setting:SubtitleMode"
                            help={
                                {
                                    Default:
                                        "Subtitles the file marks to show by themselves.",
                                    OnlyForced:
                                        "Only the lines the film expects you to need.",
                                    Smart: "When the sound isn't in your spoken language.",
                                }[String(config.SubtitleMode ?? "Default")]
                            }
                            value={String(config.SubtitleMode ?? "Default")}
                            options={[
                                ["Default", "As the file says"],
                                ["Always", "Always"],
                                ["OnlyForced", "Only foreign parts"],
                                ["None", "Never"],
                                ["Smart", "When I don't speak it"],
                            ]}
                            onChange={(v) => void save("SubtitleMode", v)}
                        />
                        {serverSwitch(
                            "PlayDefaultAudioTrack",
                            "Use the file's main audio",
                            "Off looks for your spoken language first.",
                            true,
                        )}
                        {serverSwitch(
                            "RememberAudioSelections",
                            "Remember the audio I pick",
                            "For the title, and for a show's next episodes.",
                            true,
                        )}
                        {serverSwitch(
                            "RememberSubtitleSelections",
                            "Remember the subtitles I pick",
                            "For the title, and for a show's next episodes.",
                            true,
                        )}
                    </div>
                )}
                <h3>Subtitles that can't be shown here</h3>
                <ChoiceRow
                    label="Draw subtitles into the video"
                    help="The server draws them, so they keep their original look."
                    focus="setting:burn-in"
                    value={value.subtitleBurnIn}
                    options={[
                        ["Automatic", "Automatic"],
                        ["ImageOnly", "Image subtitles"],
                        ["Always", "Always"],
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
                    label="Dialogue boost"
                    help={
                        {
                            Off: "Clearer speech, and loud and quiet parts closer together.",
                            Dialogue: "Lifts voices above music and effects.",
                            Night: "Evens out loud and quiet parts for late evenings.",
                        }[value.dialogueBoost]
                    }
                    focus="setting:dialogue-boost"
                    value={value.dialogueBoost}
                    options={[
                        ["Off", "Off"],
                        ["Dialogue", "Clear dialogue"],
                        ["Night", "Night mode"],
                    ]}
                    onChange={(v) => patch("dialogueBoost", v as DialogueMode)}
                />
                <div className="setting-readonly" id="passthrough-row">
                    <span className="switch-text">Audio passthrough</span>
                    <span className="muted">
                        Not available in browsers. The browser decodes the sound
                        itself.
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
                    <span className="choice-copy">
                        Playback troubleshooting
                        <small>
                            Try these when a video won't play, stutters or has
                            no sound.
                        </small>
                    </span>
                    <Icon name="chevron-right" />
                </button>
                {trouble && (
                    <Sheet
                        title="Playback troubleshooting"
                        close={() => setTrouble(false)}
                    >
                        <Troubleshooting value={value} patch={patch} />
                    </Sheet>
                )}
                <SwitchRow
                    label="Say when a video is converted"
                    focus="setting:conversion-notice"
                    captionId="conversion-notice-caption"
                    caption="A short note when your server has to change a video for this browser, and how to avoid it."
                    checked={value.conversionNotice}
                    onChange={(v) => patch("conversionNotice", v)}
                />
                {(
                    [
                        [
                            "device",
                            "What this browser can play",
                            "A report to share when you ask for help.",
                        ],
                        ["support", "Support Pictureshow", undefined],
                        ["about", "About Pictureshow", undefined],
                    ] as const
                ).map(([kind, label, help]) => (
                    <button
                        key={kind}
                        className="ps-choice"
                        data-focus={"settings:" + kind}
                        aria-describedby={help && "settings-help-" + kind}
                        onClick={() => navigate({ kind })}
                    >
                        <span className="choice-copy">
                            {label}
                            {help && (
                                <small
                                    id={"settings-help-" + kind}
                                    aria-hidden="true"
                                >
                                    {help}
                                </small>
                            )}
                        </span>
                        {kind === "about" && <span>Version {version}</span>}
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
                {!wide && shown ? shown.title : "Settings"}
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
                        Retry preferences
                    </button>
                </div>
            )}
            {(wide || !shown) && (
                <nav className="settings-groups" aria-label="Settings sections">
                    {groups.map((g) => (
                        <button
                            key={g.id}
                            aria-describedby={"settings-inside-" + g.id}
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
                            <span>
                                {g.title}
                                <small
                                    id={"settings-inside-" + g.id}
                                    aria-hidden="true"
                                >
                                    {g.inside}
                                </small>
                            </span>
                            <Icon name="chevron-right" />
                        </button>
                    ))}
                </nav>
            )}
            {shown && (
                <div className="setting-list" data-lines key={shown.id}>
                    {wide && <h2>{shown.title}</h2>}
                    {content[shown.id]()}
                    {busy && <p role="status">Saving…</p>}
                </div>
            )}
        </section>
    );
}

/** A phone or tablet with nothing but its screen has no Left and Right keys. */
const touchOnly = () =>
    matchMedia("(hover: none) and (pointer: coarse)").matches;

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
                <span className="choice-copy">
                    Name of this browser
                    <small>What other devices and your server see.</small>
                </span>
                <span>{name}</span>
            </button>
            {typed !== undefined && (
                <Sheet
                    title="Name of this browser"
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
                            Name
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
                        <button className="primary">Save</button>
                    </form>
                </Sheet>
            )}
        </>
    );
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
                label="Play files as they are"
                captionId="trouble-originals"
                caption="Off asks your server to repack every video first."
                focus="setting:play-originals"
                checked={value.playOriginals}
                onChange={(v) => patch("playOriginals", v)}
            />
            <ChoiceRow
                label="Convert on the server"
                help={
                    value.convert.startsWith("FourK")
                        ? "4K plays in Full HD. It makes your server work harder."
                        : "For videos that stutter here. It makes your server work harder."
                }
                focus="setting:convert"
                value={value.convert}
                options={convertChoices.map((choice) => [
                    choice,
                    {
                        WhenNeeded: "Only when needed",
                        FourK: "4K videos",
                        Av1: "AV1 videos",
                        FourKAndAv1: "4K and AV1 videos",
                        Everything: "Every video",
                    }[choice],
                ])}
                onChange={(v) => patch("convert", v as Preferences["convert"])}
            />
            <ChoiceRow
                label="Convert to"
                help={
                    {
                        Automatic: undefined,
                        H264: "Works almost everywhere.",
                        Hevc: "Looks better on a slow connection, if this browser can play it and your server can make it.",
                    }[value.convertedFormat]
                }
                focus="setting:convert-to"
                value={value.convertedFormat}
                options={[
                    ["Automatic", "Automatic"],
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
        title: "Account",
        inside: "Switch user, PIN, sign out",
        icon: "person",
    },
    {
        id: "home",
        title: "Home",
        inside: "Rows, Next up, Latest",
        icon: "home",
    },
    {
        id: "appearance",
        title: "Appearance",
        inside: "Theme, logos, ticks, motion",
        icon: "palette",
    },
    {
        id: "playback",
        title: "Playback",
        inside: "Quality, mobile data, skipping, what plays next",
        icon: "play-outline",
    },
    {
        id: "subtitles",
        title: "Subtitles & languages",
        inside: "Size and look, spoken language",
        icon: "cc",
    },
    {
        id: "sound",
        title: "Sound & picture",
        inside: "Dialogue boost",
        icon: "audio",
    },
    {
        id: "devices",
        title: "Devices & services",
        inside: "Name, who can control this browser, requests",
        icon: "cast",
    },
    {
        id: "help",
        title: "Help & about",
        inside: "Fix playback problems, support, version",
        icon: "info",
    },
] as const satisfies readonly {
    id: string;
    title: string;
    inside: string;
    icon: IconName;
}[];
type GroupId = (typeof groups)[number]["id"];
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
