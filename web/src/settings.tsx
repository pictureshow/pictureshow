import { EditHome } from "./edit-home";
import { useHomePreferences } from "./home-store";
import { MusicQuality } from "./music";
import { ProfileSettings } from "./profile";
import { Devices } from "./devices";
import { Requests } from "./requests";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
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
export type Preferences = {
    showClock: boolean;
    showLogo: boolean;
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
    countdownSeconds: number;
    autoAdjustQuality: boolean;
    remoteBitrateMbps: number | null;
    meteredBitrateMbps: number | null;
    rewindSeconds: number;
    subtitleBurnIn: "Automatic" | "ImageOnly" | "Always";
    postCredits: "KeepScenes" | "NextEpisode";
    stillWatchingEpisodes: number;
};
export const defaultPreferences: Preferences = {
    showClock: true,
    showLogo: true,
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
    screenReader: true,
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
        screenReader:
            typeof v.screenReader === "boolean" ? v.screenReader : true,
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
}: {
    forgot: () => void;
    client: Jellyfin;
    value: Preferences;
    onChange: (p: Preferences) => void;
    navigate: (r: any) => void;
    onError: (e: unknown) => void;
}) {
    const { ready, prefs } = useHomePreferences(client, onError);
    const [editing, edit] = useState(false);
    const [config, setConfig] = useState<Record<string, unknown>>(),
        [error, setError] = useState(""),
        // A failed read of the server preferences, shown where they would be.
        [loadError, setLoadError] = useState(""),
        [busy, setBusy] = useState(false),
        [attempt, setAttempt] = useState(0);
    const live = useRef(true),
        write = useRef(false),
        pending = useRef<{ name: string; value: string } | undefined>(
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
                if (live.current) setConfig(v.Configuration ?? {});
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
    async function save(name: string, val: string) {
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
        try {
            const next = { ...value, [k]: v };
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
    return (
        <section className="settings-page">
            <h1 tabIndex={-1} data-autofocus>
                Settings
            </h1>
            <nav className="settings-jump" aria-label="Settings sections">
                <select
                    className="settings-picker"
                    aria-label="Go to a section"
                    value=""
                    onChange={(e) => jump(e.currentTarget.value)}
                >
                    <option value="" disabled>
                        Go to a section
                    </option>
                    {sections.map(([id, label]) => (
                        <option key={id} value={id}>
                            {label}
                        </option>
                    ))}
                </select>
                <ul>
                    {sections.map(([id, label]) => (
                        <li key={id}>
                            <button
                                data-focus={"settings-jump:" + id}
                                onClick={() => jump(id)}
                            >
                                {label}
                            </button>
                        </li>
                    ))}
                </ul>
            </nav>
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
            <div className="setting-list">
                <Heading id="account">Account</Heading>
                <button
                    className="ps-choice"
                    data-focus="settings:accounts"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    Accounts and sign out
                    <span>{client.account!.user.Name}</span>
                </button>
                <ProfileSettings client={client} forgot={forgot} />
                <Heading id="home">Home</Heading>
                <button
                    className="ps-choice"
                    disabled={!ready}
                    onClick={() => edit(true)}
                >
                    Edit Home
                    <span>
                        {!ready
                            ? "Loading…"
                            : prefs.pins.length || prefs.hidden.length
                              ? prefs.pins.length +
                                " pinned · " +
                                prefs.hidden.length +
                                " hidden"
                              : "Arrange rows"}
                    </span>
                </button>
                {editing && (
                    <EditHome client={client} close={() => edit(false)} />
                )}
                <Heading id="appearance">Appearance</Heading>
                <SwitchRow
                    label="Show the clock"
                    captionId="appearance-clock"
                    caption="Show the time beside the featured title on Home."
                    checked={value.showClock}
                    onChange={(v) => patch("showClock", v)}
                />
                <SwitchRow
                    label="Use title logos"
                    captionId="appearance-logo"
                    caption="Use original title artwork on Home when available."
                    checked={value.showLogo}
                    onChange={(v) => patch("showLogo", v)}
                />
                <Heading id="playback">Playback</Heading>{" "}
                <h3>Streaming quality</h3>
                <label>
                    At home · Max streaming bitrate
                    <select
                        aria-label="Max streaming bitrate"
                        data-focus="setting:bitrate"
                        value={value.bitrateMbps ?? "auto"}
                        onChange={(e) =>
                            patch(
                                "bitrateMbps",
                                e.target.value === "auto"
                                    ? null
                                    : Number(e.target.value),
                            )
                        }
                    >
                        <option value="auto">Auto · up to 200 Mbps</option>
                        {[120, 80, 40, 20, 10, 4].map((v) => (
                            <option key={v} value={v}>
                                {v} Mbps
                            </option>
                        ))}
                    </select>
                </label>
                {(
                    [
                        ["remoteBitrateMbps", "Away from home"],
                        ["meteredBitrateMbps", "Metered connection"],
                    ] as const
                ).map(([key, label]) => (
                    <label key={key}>
                        {label}
                        <select
                            value={value[key] ?? "auto"}
                            onChange={(e) =>
                                patch(
                                    key,
                                    e.target.value === "auto"
                                        ? null
                                        : +e.target.value,
                                )
                            }
                        >
                            {qualityChoices.map((n) => (
                                <option key={n ?? "auto"} value={n ?? "auto"}>
                                    {qualityLabel(n)}
                                </option>
                            ))}
                        </select>
                    </label>
                ))}
                <SwitchRow
                    label="Adjust quality when the connection slows"
                    captionId="quality-adjust-help"
                    caption="Auto lowers the bitrate when buffering persists."
                    checked={value.autoAdjustQuality}
                    onChange={(v) => patch("autoAdjustQuality", v)}
                />
                <h3>When it ends</h3>
                <label>
                    Rewind when resuming{" "}
                    <select
                        value={value.rewindSeconds}
                        onChange={(e) =>
                            patch("rewindSeconds", +e.target.value)
                        }
                    >
                        {resumeSteps.map((n) => (
                            <option key={n} value={n}>
                                {n ? n + " seconds" : "Off"}
                            </option>
                        ))}
                    </select>
                </label>
                <label>
                    After the credits start{" "}
                    <select
                        value={value.postCredits}
                        onChange={(e) =>
                            patch(
                                "postCredits",
                                e.target.value as Preferences["postCredits"],
                            )
                        }
                    >
                        <option value="KeepScenes">
                            Keep post-credit scenes
                        </option>
                        <option value="NextEpisode">
                            Start next episode after countdown
                        </option>
                    </select>
                </label>
                <label>
                    Next episode countdown{" "}
                    <select
                        value={value.countdownSeconds}
                        onChange={(e) =>
                            patch("countdownSeconds", +e.target.value)
                        }
                    >
                        {countdownChoices.map((n) => (
                            <option key={n} value={n}>
                                {n ? n + " seconds" : "Off"}
                            </option>
                        ))}
                    </select>
                </label>
                <label>
                    Ask “Are you still watching?”{" "}
                    <select
                        value={value.stillWatchingEpisodes}
                        onChange={(e) =>
                            patch("stillWatchingEpisodes", +e.target.value)
                        }
                    >
                        {watchingChoices.map((n) => (
                            <option key={n} value={n}>
                                {n
                                    ? "After " +
                                      n +
                                      " episodes or " +
                                      n * 30 +
                                      " minutes"
                                    : "Off"}
                            </option>
                        ))}
                    </select>
                </label>
                <SwitchRow
                    label="Ask before playing the next episode"
                    focus="setting:next-episode-ask"
                    captionId="screen-reader-caption"
                    caption="Useful with a screen reader: the next episode waits until you press Play now."
                    checked={value.screenReader}
                    onChange={(v) => patch("screenReader", v)}
                />
                <SwitchRow
                    label="Conversion notice"
                    focus="setting:conversion-notice"
                    captionId="conversion-notice-caption"
                    caption="Shows a short note when the server has to convert a video for this browser."
                    checked={value.conversionNotice}
                    onChange={(v) => patch("conversionNotice", v)}
                />
                <h3>Skip segments</h3>{" "}
                <p className="muted">
                    What happens when a video reaches an intro, recap, preview,
                    ad break or credits.
                </p>
                {Object.entries(value.segments).map(([kind, mode]) => (
                    <label key={kind}>
                        {kind === "Outro"
                            ? "Credits"
                            : kind === "Commercial"
                              ? "Ad breaks"
                              : kind}
                        <select
                            value={mode}
                            onChange={(e) =>
                                patch("segments", {
                                    ...value.segments,
                                    [kind]: e.target.value as
                                        "Ask" | "Auto" | "Off",
                                })
                            }
                        >
                            <option value="Ask">Ask</option>
                            <option value="Auto">Skip automatically</option>
                            <option value="Off">Off</option>
                        </select>
                    </label>
                ))}
                <Heading id="subtitles">Subtitles &amp; languages</Heading>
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
                <p className="muted">
                    System follows your browser's caption settings. Subtitles
                    the server draws into the video keep their original look.
                </p>
                <label>
                    Burn subtitles into video{" "}
                    <select
                        value={value.subtitleBurnIn}
                        onChange={(e) =>
                            patch(
                                "subtitleBurnIn",
                                e.target.value as Preferences["subtitleBurnIn"],
                            )
                        }
                    >
                        <option value="Automatic">Automatic</option>
                        <option value="ImageOnly">Image subtitles</option>
                        <option value="Always">Always</option>
                    </select>
                </label>
                <p className="muted">
                    Saved on your server, so they apply in every Jellyfin app
                    you use.
                </p>
                {loadError ? (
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
                ) : !config ? (
                    <p role="status">Loading your language settings…</p>
                ) : (
                    <fieldset aria-busy={busy}>
                        <legend>Language and subtitles</legend>
                        {[
                            ["AudioLanguagePreference", "Audio language"],
                            ["SubtitleLanguagePreference", "Subtitle language"],
                        ].map(([key, label]) => (
                            <label key={key}>
                                {label}
                                <select
                                    aria-disabled={busy}
                                    value={languageOption(
                                        String(config[key] ?? ""),
                                        languages.map(([code]) => code),
                                    )}
                                    onChange={(e) =>
                                        void save(key, e.target.value)
                                    }
                                >
                                    {languages.map(([code, label]) => (
                                        <option key={code} value={code}>
                                            {label}
                                        </option>
                                    ))}
                                </select>
                            </label>
                        ))}
                        <label>
                            Subtitle mode
                            <select
                                aria-disabled={busy}
                                value={String(config.SubtitleMode ?? "Default")}
                                onChange={(e) =>
                                    void save("SubtitleMode", e.target.value)
                                }
                            >
                                {[
                                    "Default",
                                    "Always",
                                    "OnlyForced",
                                    "None",
                                    "Smart",
                                ].map((v) => (
                                    <option key={v} value={v}>
                                        {v === "OnlyForced" ? "Only forced" : v}
                                    </option>
                                ))}
                            </select>
                        </label>
                    </fieldset>
                )}
                {busy && <p role="status">Saving…</p>}
                <Heading id="sound">Sound &amp; picture</Heading>
                <label>
                    Music quality
                    <MusicQuality />
                </label>{" "}
                {/* SET-02: a browser always decodes the sound itself, so there is
                    no passthrough to switch on or off; say so instead. */}
                <div className="setting-readonly" id="passthrough-row">
                    <span className="switch-text">Audio passthrough</span>
                    <span className="muted">
                        Not available in browsers. The browser decodes the sound
                        itself.
                    </span>
                </div>
                <Heading id="devices">Devices &amp; services</Heading>
                <Devices settings />
                <Requests client={client} settings />
                <Heading id="help">Help &amp; about</Heading>
                <div className="settings-links">
                    <button
                        data-focus="settings:support"
                        onClick={() => navigate({ kind: "support" })}
                    >
                        Support Pictureshow
                    </button>
                    <button
                        data-focus="settings:about"
                        onClick={() => navigate({ kind: "about" })}
                    >
                        About Pictureshow
                    </button>
                    <button
                        data-focus="settings:device"
                        onClick={() => navigate({ kind: "device" })}
                    >
                        Troubleshooting
                    </button>
                </div>
            </div>
        </section>
    );
}

/** W-17: the sections the jump list at the top of Settings opens. */
const sections = [
    ["account", "Account"],
    ["home", "Home"],
    ["appearance", "Appearance"],
    ["playback", "Playback"],
    ["subtitles", "Subtitles & languages"],
    ["sound", "Sound & picture"],
    ["devices", "Devices & services"],
    ["help", "Help & about"],
] as const;
function jump(id: string) {
    const h = document.getElementById("settings-" + id);
    h?.scrollIntoView({ block: "start" });
    h?.focus({ preventScroll: true });
}
function Heading({ id, children }: { id: string; children: string }) {
    return (
        <h2 id={"settings-" + id} tabIndex={-1} className="settings-heading">
            {children}
        </h2>
    );
}

/**
 * The one on/off control for every boolean setting: a drawn switch (track and thumb)
 * at the row's end, its label and help text at the start. The thumb carries the
 * state, and role="switch" tells assistive tech, so no On/Off text is needed.
 */
function SwitchRow({
    label,
    caption,
    captionId,
    checked,
    onChange,
    focus,
}: {
    label: string;
    caption: string;
    captionId: string;
    checked: boolean;
    onChange: (value: boolean) => void;
    focus?: string;
}) {
    const labelId = `${captionId}-label`;
    // The whole row (title and help text) is one label, so a click or tap anywhere
    // on it flips the switch. aria-labelledby keeps the name to the title alone;
    // the help text is the description.
    return (
        <label className="switch-row">
            <span className="switch-copy">
                <span className="switch-text" id={labelId}>
                    {label}
                </span>
                <span className="muted switch-caption" id={captionId}>
                    {caption}
                </span>
            </span>
            <input
                type="checkbox"
                role="switch"
                className="switch"
                data-focus={focus}
                aria-labelledby={labelId}
                aria-describedby={captionId}
                checked={checked}
                onChange={(e) => onChange(e.target.checked)}
            />
        </label>
    );
}
