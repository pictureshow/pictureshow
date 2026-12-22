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
export type Preferences = {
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
    group,
}: {
    forgot: () => void;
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
                <button
                    className="ps-choice"
                    data-focus="settings:accounts"
                    onClick={() => navigate({ kind: "accounts" })}
                >
                    Switch user or sign out
                    <span>{client.account!.user.Name}</span>
                </button>
                <ProfileSettings client={client} forgot={forgot} />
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
                {config
                    ? serverSwitch(
                          "HidePlayedInLatest",
                          "Hide watched from Latest",
                          "In every Jellyfin app you use.",
                          true,
                      )
                    : loading}
            </>
        ),
        appearance: () => (
            <>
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
            <div className="setting-readonly" id="passthrough-row">
                <span className="switch-text">Audio passthrough</span>
                <span className="muted">
                    Not available in browsers. The browser decodes the sound
                    itself.
                </span>
            </div>
        ),
        devices: () => (
            <>
                <Devices settings />
                <Requests client={client} settings />
            </>
        ),
        help: () => (
            <>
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
        inside: "Logos, ticks, motion",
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
        inside: "What the browser does with sound",
        icon: "audio",
    },
    {
        id: "devices",
        title: "Devices & services",
        inside: "Who can control this device, requests",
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

/** One choice: its name and what it does at the start, what it is set to at the end. */
function ChoiceRow({
    label,
    help,
    value,
    options,
    onChange,
    focus,
    busy,
}: {
    label: string;
    help?: string;
    value: string | number;
    options: readonly (readonly [string | number, string])[];
    onChange: (value: string) => void;
    focus?: string;
    busy?: boolean;
}) {
    const id = React.useId();
    return (
        <label className="choice-row">
            <span className="switch-copy">
                <span className="switch-text" id={id}>
                    {label}
                </span>
                {help && (
                    <span className="muted switch-caption" id={id + "help"}>
                        {help}
                    </span>
                )}
            </span>
            <select
                aria-labelledby={id}
                aria-describedby={help ? id + "help" : undefined}
                aria-disabled={busy}
                data-focus={focus}
                value={value}
                onChange={(e) => onChange(e.target.value)}
            >
                {options.map(([v, text]) => (
                    <option key={v} value={v}>
                        {text}
                    </option>
                ))}
            </select>
        </label>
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
    busy,
}: {
    label: string;
    caption: string;
    captionId: string;
    checked: boolean;
    onChange: (value: boolean) => void;
    focus?: string;
    busy?: boolean;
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
                aria-disabled={busy}
                checked={checked}
                onChange={(e) => onChange(e.target.checked)}
            />
        </label>
    );
}
