// The look, before any page's own.
import "./tokens.css";
import "./look.css";
import "./shell.css";
import "./sheet.css";
import "./cards.css";
import "./home.css";
import "./title.css";
import "./library.css";
import "./settings.css";
import { forgetPlayChoices } from "./play-choice";
import { forgetLibraryTabs, openedAfresh } from "./catalog-sections";
import { PersonFace } from "./person";
import { forgetSearches } from "./recent-searches";
import { Icon } from "./icons";
import { Pin, proof, needsPin, useRelock, forgetPin } from "./profile";
import { RemoteHost } from "./devices";
import { Requests } from "./requests";
import { forgetRequests } from "./seerr-client";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { TogetherHost } from "./together";
import { MusicHost } from "./music";
import { forgetMusic } from "./music-engine";
import { forgetPosters } from "./wall";
import { LiveTelevision } from "./live-tv";
import { useLiveOpen } from "./live-playback";
import { BeginningOrLive } from "./still-recording";
import React, {
    useEffect,
    useLayoutEffect,
    useMemo,
    useRef,
    useState,
} from "react";
import { createRoot } from "react-dom/client";
import {
    Jellyfin,
    AnotherServer,
    ClientError,
    Unencrypted,
    tr,
    trn,
    type Account,
    type Server,
    type Item,
} from "@pictureshow/core";
import { CardMenuHost } from "./card-menu";
import { spatialKey } from "./navigation";
import { forgetHomePreferences } from "./home-store";
import { viewerLibraries } from "./home-data";
import { RailLibraries, useSideRail } from "./home-rail";
import { serverLabel } from "@pictureshow/core/parity";
import { watchNetwork } from "./network";
import { displayServer } from "../core/src/shell";
import { installLastInput } from "./last-input";
import { startLanguage, useLanguage } from "./language";
import { Player } from "./player";
import { returnStop, type ReturnStop } from "./return-stop";
import type { KeptSleep } from "../core/src/continuation";
import { stopReading, wholeQueue } from "./playing-list";
import {
    forgetPlaying,
    keepAgain,
    keepPlaying,
    playingRoute,
    stillPlaying,
    takePlaying,
} from "./playing-now";
import {
    Home,
    Detail,
    Search,
    Libraries,
    forgetSeasonPlace,
    reachedInSeason,
    type CatalogRoute,
    type PlayQueue,
} from "./catalog";
import {
    AccountChooser,
    Confirmation,
    ServerForm,
    SignIn,
    accountKey,
    newDevice,
    onSavedElsewhere,
    readSaved,
    savedOnOpening,
    someoneWatches,
    saveSaved,
    withLeft,
    type Person,
    type Saved,
} from "./accounts";
import {
    Settings,
    readPreferences,
    defaultPreferences,
    type Preferences,
} from "./settings";
import { Information, type InformationRoute } from "./information";
import {
    useAppHistory,
    validateHistory,
    withRoots,
    rootForPush,
    rootPress,
    rootKinds,
    type RootKind,
} from "./history";
import { restorePageFocus } from "./page-focus";
import { listPlace } from "../core/src/title-lists";
import { pageChanged } from "./front";
import {
    forgetPlaces,
    hasUnsavedStop,
    resumeRoute,
    holdPlaces,
    sendKeptPlaces,
    useUnsavedStop,
} from "./last-stop";
type Route =
    | CatalogRoute
    | InformationRoute
    | { kind: "settings"; group?: string }
    | { kind: "accounts" | "live-tv" }
    | {
          kind: "player";
          item: Item;
          start: number;
          resume?: boolean;
          /** It stood still when the page was reloaded. */
          paused?: boolean;
          /** The sleep timer that ran then. */
          sleep?: KeptSleep;
          queue?: PlayQueue;
      };
type Entry = { route: Route; focus?: string; scroll?: number; root?: RootKind };
const tv =
    /Tizen|Web0S|WebOS|SMART-TV|SmartTV|\bAFT|BRAVIA|GoogleTV|Google TV|CrKey|VIDAA|NetCast|HbbTV|TV Safari/i;
function boot() {
    try {
        return {
            saved: savedOnOpening(),
            error: "",
            preferences: readPreferences(),
        };
    } catch (e) {
        return {
            saved: undefined,
            error:
                e instanceof Error
                    ? e.message
                    : tr("Browser storage could not be read."),
            preferences: defaultPreferences,
        };
    }
}
function App() {
    useLanguage();
    const [initial] = useState(boot),
        [saved, setSaved] = useState<Saved | undefined>(initial.saved),
        [preferences, setPreferences] = useState<Preferences>(
            initial.preferences,
        ),
        [storageError, setStorageError] = useState(initial.error);
    const labelOf = (s: { id: string; name: string; url: string }) =>
        serverLabel(s, saved?.servers ?? []);
    const [account, setAccount] = useState(() =>
            initial.saved?.accounts.find(
                (a) => accountKey(a) === initial.saved?.current,
            ),
        ),
        [server, setServer] = useState<Server | undefined>(
            () =>
                initial.saved?.accounts.find(
                    (a) => accountKey(a) === initial.saved?.current,
                )?.server ?? initial.saved?.servers.at(-1),
        ),
        [username, setUsername] = useState(""),
        [chooser, setChooser] = useState(
            () =>
                !initial.saved?.current &&
                !!(
                    initial.saved?.accounts.length ||
                    initial.saved?.left?.length
                ),
        ),
        // Their card has the focus once they have signed out.
        [justLeft, setJustLeft] = useState<string>(),
        [stack, setStack] = useState<Entry[]>(() => {
            try {
                const k = initial.saved?.current;
                const entries = k
                    ? JSON.parse(
                          sessionStorage.getItem("pictureshow.routes." + k) ??
                              "null",
                      )
                    : null;
                const valid = validateHistory(entries);
                if (valid) return valid as Entry[];
            } catch {}
            return [{ route: { kind: "home" } }];
        }),
        [error, setError] = useState(""),
        // The technical causes behind `error`, shown under "More details".
        // Somebody else's server, or the viewer's own set up anew, stands at a saved address.
        [another, setAnother] = useState<AnotherServer>(),
        // AUTH-29: the address without encryption that the viewer is asked about.
        [plainAddress, setPlainAddress] = useState<Unencrypted>(),
        [errorDetail, setErrorDetail] = useState<{
            message: string;
            detail: readonly string[];
        }>(),
        [busy, setBusy] = useState(false),
        [restoring, setRestoring] = useState(!!initial.saved?.current),
        [verifyAttempt, setVerifyAttempt] = useState(0),
        [verified, setVerified] = useState(false),
        [generation, setGeneration] = useState(0),
        [returnBarrier, setReturnBarrier] = useState<Promise<void> | undefined>(
            undefined,
        ),
        // Display only: where the player stopped, shown by the page it
        // returns to until the stop report and a read after it are in.
        [returnStopHint, setReturnStopHint] = useState<ReturnStop>(),
        [returnReportRetry, setReturnReportRetry] = useState<
            (() => Promise<void>) | undefined
        >(undefined),
        [confirmation, setConfirmation] = useState<{
            account?: Person;
            server?: Server;
            opener: HTMLElement | null;
        }>(),
        [confirmError, setConfirmError] = useState(""),
        // A film that played to its end returns to detail with a polite
        // "Finished" and a visible ring on the control that takes focus.
        [announcement, setAnnouncement] = useState(""),
        // The title that just played to its end, shown on the detail page the
        // player returns to (web-kofi F11): readers hear "Finished", and now
        // everyone sees it too. Cleared by the next viewing.
        [finished, setFinished] = useState<{ id: string; name: string }>();
    const [locked, setLocked] = useState(() =>
        account && needsPin(account) ? account : undefined,
    );
    useRelock(account, () => {
        setLocked(account);
        setStack([{ route: { kind: "home" } }]);
    });
    // What played when the page was reloaded opens again, over the page it was started from.
    const [reopens, setReopens] = useState(() =>
        takePlaying(initial.saved?.current, location.hash.includes("item=")),
    );
    useEffect(() => {
        if (!reopens) return;
        const keep = () => keepAgain(reopens);
        window.addEventListener("pagehide", keep);
        return () => window.removeEventListener("pagehide", keep);
    }, [reopens]);
    /** Somebody else's turn, or nobody's. */
    const dropPlaying = () => {
        forgetPlaying();
        setReopens(undefined);
    };
    useEffect(() => {
        if (!reopens || !account || !verified || locked) return;
        if (reopens.of !== accountKey(account) || !stillPlaying(reopens))
            return setReopens(undefined);
        let live = true;
        playingRoute(client, reopens)
            .then((playing) => {
                if (!live || !stillPlaying(reopens)) return;
                const next: Entry[] = [
                    ...stack,
                    { route: playing, root: rootForPush(stack, playing) },
                ];
                appHistory.publish(next, true);
                setStack(next);
            })
            .catch((e) => {
                if (
                    live &&
                    !(e instanceof ClientError && e.kind === "NOT_FOUND")
                )
                    fail(e);
            })
            .finally(() => live && setReopens(undefined));
        return () => {
            live = false;
        };
    }, [reopens, account, verified, locked]);
    const ringReturn = useRef(false);
    const device = useRef(
            (() => {
                try {
                    let id = sessionStorage.getItem("pictureshow.login.device");
                    if (!id) {
                        id = newDevice();
                        sessionStorage.setItem("pictureshow.login.device", id);
                    }
                    return id;
                } catch {
                    return newDevice();
                }
            })(),
        ),
        active = useRef(account);
    active.current = account;
    useEffect(() => {
        if (account) someoneWatches();
    }, [account]);
    const client = useMemo(
        () =>
            new Jellyfin(
                server ?? { id: "", name: "", url: "", version: "" },
                account?.deviceId ?? device.current,
                account,
            ),
        [server, account],
    );
    const route = stack.at(-1)!.route;
    // A Play still asking the server belongs to the page it was pressed on.
    useLayoutEffect(() => pageChanged, [stack, chooser, account, locked]);
    const unsaved = useUnsavedStop(client);
    // PLAY-62: a place an earlier visit couldn't tell the server.
    useEffect(() => {
        holdPlaces(locked);
        if (account && verified && !locked) void sendKeptPlaces(client);
    }, [client, account, verified, locked]);
    useLayoutEffect(() => {
        const look = document.documentElement.dataset;
        // A TV's own browser: everything larger, and focus told in white.
        if (tv.test(navigator.userAgent)) look.screen = "tv";
        look.artwork = preferences.showArtwork ? "on" : "off";
        look.marks = preferences.showMarks ? "on" : "off";
        look.motion = preferences.lessMotion ? "less" : "full";
        // Not shown: media query.
        const bright = matchMedia("(prefers-color-scheme: light)");
        const paint = () => {
            const light =
                preferences.theme === "Light" ||
                (preferences.theme === "System" && bright.matches);
            look.theme = light ? "light" : "dark";
        };
        paint();
        bright.addEventListener("change", paint);
        return () => bright.removeEventListener("change", paint);
    }, [preferences]);
    // The lit navigation item is the root stored on the page showing (TOUCH-02).
    const rooted = withRoots(stack);
    const pageRoot = rooted.at(-1)!.root;
    // Inside a library, that library is the place: its own icon in the side bar, Libraries where
    // the bar has no icons for them.
    const [libraryIds, setLibraryIds] = useState<string[]>([]);
    const sideRail = useSideRail();
    const place = [...stack]
        .reverse()
        .reduce<string | undefined>(
            (found, { route: r }, back) =>
                found ??
                (rooted[stack.length - 1 - back].root !== pageRoot
                    ? undefined
                    : r.kind === "live-tv"
                      ? "live-tv"
                      : r.kind === "detail" && libraryIds.includes(r.id)
                        ? r.id
                        : undefined),
            undefined,
        );
    const navRoot =
        route.kind === "accounts"
            ? "settings"
            : !place
              ? pageRoot
              : sideRail
                ? undefined
                : "libraries";
    const player = !!account && route.kind === "player",
        reopening = !!reopens && !error && (restoring || verified);
    useEffect(() => {
        if (player) return;
        stopReading();
        forgetPlaying();
    }, [player]);
    useEffect(() => {
        if (!account || !verified || locked) return;
        let live = true;
        viewerLibraries(client).then(
            (items) => live && setLibraryIds(items.map((i) => i.Id)),
            () => {},
        );
        return () => {
            live = false;
        };
    }, [client, account, verified, locked]);
    const shortServer = server
        ? displayServer(server, saved?.servers ?? [])
        : null;
    const viewerLabel = [account?.user.Name, shortServer]
        .filter(Boolean)
        .join(" · ");
    const appHistory = useAppHistory(
        account ? accountKey(account) : undefined,
        stack,
        (entries) => {
            setStack(entries);
            setError("");
        },
        () =>
            player ||
            !!confirmation ||
            !!document.querySelector(".photo-viewer[open]"),
        () => {
            if (confirmation && !busy) {
                document
                    .querySelector<HTMLDialogElement>("dialog[open]")
                    ?.close();
                const opener = confirmation.opener;
                setConfirmation(undefined);
                opener?.focus();
            } else if (document.querySelector(".photo-viewer[open]")) {
                document
                    .querySelector<HTMLDialogElement>(".photo-viewer[open]")
                    ?.close();
            } else if (player) {
                (
                    // Not shown: CSS selector.
                    document.querySelector(".player-overlay dialog[open]") ??
                    // Not shown: CSS selector.
                    document.querySelector(".player-overlay video") ??
                    window
                ).dispatchEvent(
                    new KeyboardEvent("keydown", {
                        // Not shown: keyboard key name.
                        key: "Escape",
                        bubbles: true,
                        cancelable: true,
                    }),
                );
            }
        },
    );
    /** From what is saved now: another tab may have written since. */
    function commit(change: (saved: Saved) => Saved) {
        const next = change(readSaved());
        saveSaved(next);
        setSaved(next);
    }
    // Signed out, removed or signed in again in another tab.
    const elsewhere = useRef(() => {});
    elsewhere.current = () => {
        let now: Saved;
        try {
            now = readSaved();
        } catch {
            return;
        }
        setSaved(now);
        const same = (a?: Account) =>
            a && now.accounts.find((x) => accountKey(x) === accountKey(a));
        if (locked && !same(locked)) setLocked(undefined);
        if (!account) return;
        const mine = same(account);
        if (mine?.accessToken === account.accessToken) return;
        proof.delete(account);
        dropPlaying();
        setVerified(false);
        if (mine) take(mine);
        else {
            setAccount(undefined);
            setStack([{ route: { kind: "home" } }]);
            setChooser(true);
        }
    };
    useEffect(() => onSavedElsewhere(() => elsewhere.current()), []);
    /** Goes on with a newer sign-in of the same viewer. */
    function take(a: Account) {
        setLocked(needsPin(a) ? a : undefined);
        setServer(a.server);
        setRestoring(true);
        setAccount(a);
    }
    function fail(e: unknown) {
        setError(
            e instanceof Error
                ? e.message
                : tr("The request failed. Try again."),
        );
        setAnother(e instanceof AnotherServer ? e : undefined);
        setErrorDetail(
            e instanceof ClientError && e.detail
                ? { message: e.message, detail: e.detail }
                : undefined,
        );
        if (
            e instanceof ClientError &&
            ["EXPIRED", "INVALID_CREDENTIALS"].includes(e.kind) &&
            client.account &&
            active.current?.accessToken === client.account.accessToken
        ) {
            const a = active.current;
            try {
                const newer = readSaved().accounts.find(
                    (x) =>
                        accountKey(x) === accountKey(a) &&
                        x.accessToken !== a.accessToken,
                );
                if (newer) {
                    setError("");
                    elsewhere.current();
                    return;
                }
                commit((s) => withLeft(s, a, true));
                setAccount(undefined);
                setUsername(a.user.Name);
                setServer(a.server);
                setChooser(false);
                setVerified(false);
                setRestoring(false);
                setError(tr("This saved sign-in has expired. Sign in again."));
            } catch {
                setError(
                    tr(
                        "Your sign-in ended, but browser storage could not update. Retry after browser storage is available.",
                    ),
                );
            }
        }
    }
    function select(a: Account, confirmed = false) {
        if (!confirmed && needsPin(a, true)) {
            setLocked(a);
            return;
        }
        if (account) proof.delete(account);
        dropPlaying();
        setLocked(undefined);
        setJustLeft(undefined);
        try {
            // Signed out in another tab meanwhile: its card is left.
            const now = readSaved().accounts.find(
                (x) => accountKey(x) === accountKey(a),
            );
            if (!now) {
                elsewhere.current();
                login(a.server);
                setUsername(a.user.Name);
                return;
            }
            a = now;
            commit((s) => ({ ...s, current: accountKey(a) }));
            setAccount(a);
            setServer(a.server);
            setChooser(false);
            setStack([{ route: { kind: "home" } }]);
            setError("");
            setRestoring(true);
            setVerified(false);
            setVerifyAttempt((x) => x + 1);
            setGeneration((x) => x + 1);
        } catch {
            setError(
                tr(
                    "Could not save the selected account. Your previous account remains selected.",
                ),
            );
        }
    }
    function signedIn(a: Account) {
        proof.add(a);
        setLocked(undefined);
        setJustLeft(undefined);
        try {
            const others = (x: Person) => accountKey(x) !== accountKey(a);
            commit((s) => ({
                ...s,
                accounts: [...s.accounts.filter(others), a],
                left: s.left?.filter(others),
                servers: [
                    ...s.servers.filter((x) => x.id !== a.server.id),
                    a.server,
                ],
                current: accountKey(a),
            }));
            setAccount(a);
            setServer(a.server);
            setChooser(false);
            setStack([{ route: { kind: "home" } }]);
            setRestoring(false);
            setVerified(true);
            setError("");
            setUsername("");
            setGeneration((x) => x + 1);
        } catch {
            setError(
                tr(
                    "Browser storage could not save this sign-in. Try again after storage is available.",
                ),
            );
        }
    }
    useEffect(() => {
        if (!account) return;
        let live = true;
        client
            .request("Users/Me")
            .then(() => {
                if (live) {
                    setRestoring(false);
                    setVerified(true);
                }
            })
            .catch((e) => {
                if (live) {
                    setRestoring(false);
                    setVerified(false);
                    fail(e);
                }
            });
        return () => {
            live = false;
        };
    }, [account?.accessToken, verifyAttempt]);
    function navigate(next: Route) {
        if (
            next.kind === "detail" &&
            next.replaceSeason &&
            route.kind === "detail"
        ) {
            const replacement = [
                ...stack.slice(0, -1),
                {
                    route: { kind: "detail" as const, id: next.id },
                    root: stack.at(-1)?.root,
                },
            ];
            setReturnBarrier(undefined);
            setReturnReportRetry(undefined);
            appHistory.publish(replacement, true);
            setStack(replacement);
            setError("");
            return;
        }
        setReturnBarrier(undefined);
        setReturnReportRetry(undefined);
        if (next.kind === "detail") {
            openedAfresh(next.id);
            forgetSeasonPlace(next.id);
        }
        const current = document.activeElement as HTMLElement;
        const nextStack = [
            ...stack.slice(0, -1),
            {
                ...stack.at(-1)!,
                focus: current?.dataset.focus,
                scroll: window.scrollY,
            },
            { route: next, root: rootForPush(stack, next) },
        ];
        appHistory.publish(nextStack, false, nextStack.slice(0, -1));
        setStack(nextStack);
        setError("");
    }
    /** The player goes on to another title: the next one, or one picked from what it plays from. */
    function goOn(
        from: Extract<Route, { kind: "player" }>,
        item: Item,
        pick?: { index?: number },
    ) {
        const under = stack.at(-2),
            page = under?.route,
            own = page?.kind === "detail" && page.id === from.item.Id,
            playing = from.queue && wholeQueue(from.queue),
            queue = playing && {
                ...playing,
                index:
                    pick?.index ??
                    listPlace(playing.ids, playing.index + 1, item.Id),
            };
        let below = stack.slice(0, -1);
        // The finished title's own page gives way to the next one's. Any other page it was
        // started from (Home, a season, a list) stays, and stands on the title reached.
        if (own && !queue)
            below = [
                ...stack.slice(0, -2),
                { route: { kind: "detail", id: item.Id }, root: under!.root },
            ];
        else if (page?.kind === "detail" && !queue)
            reachedInSeason(client, page.id, item);
        const reached = queue?.keys?.[queue.index];
        if (under && reached)
            below = [...below.slice(0, -1), { ...under, focus: reached }];
        const replaces = own && !queue;
        if (replaces) appHistory.publish(below, true);
        else appHistory.reviseParent(below);
        const next: Entry[] = [
            ...below,
            {
                route: {
                    ...resumeRoute(client, item),
                    queue,
                },
            },
        ];
        appHistory.publish(next, !replaces);
        setStack(next);
    }
    function rawBack() {
        if (confirmation) {
            if (!busy) {
                document
                    .querySelector<HTMLDialogElement>("dialog[open]")
                    ?.close();
                const opener = confirmation.opener;
                setConfirmation(undefined);
                opener?.focus();
            }
            return;
        }
        if (chooser) {
            setChooser(false);
            return;
        }
        if (stack.length > 1) {
            appHistory.back(
                () => {
                    const parent = stack.slice(0, -1);
                    appHistory.publish(parent, true);
                    setStack(parent);
                },
                stack.slice(0, -1),
            );
            setError("");
        } else if (!account) {
            setServer(undefined);
            setError("");
        }
    }
    function back() {
        if (player) {
            window.dispatchEvent(new Event("pictureshow-stop"));
            return;
        }
        rawBack();
    }
    useEffect(() => {
        const handler = (e: KeyboardEvent) => {
            if (
                e.defaultPrevented ||
                (document.querySelector("dialog[open]") && !confirmation)
            )
                return;
            if (
                !player &&
                e.repeat &&
                (e.key === "Enter" ||
                    e.key === "Escape" ||
                    e.key === "Backspace" ||
                    // Not shown: keyboard key prefix.
                    e.key.startsWith("Arrow"))
            ) {
                e.preventDefault();
                return;
            }
            if (
                (e.key === "BrowserSearch" ||
                    (e.key === "f" && (e.ctrlKey || e.metaKey))) &&
                account &&
                !player
            ) {
                e.preventDefault();
                navigate({ kind: "search" });
                return;
            }
            spatialKey(e, back);
        };
        window.addEventListener("keydown", handler);
        return () => window.removeEventListener("keydown", handler);
    }, [stack, account, chooser, confirmation, busy]);
    useEffect(() => {
        // Focus moved by code shows no :focus-visible ring after pointer use, so
        // the control that receives focus on the return from a finished film is
        // marked until it loses focus. Any input from the viewer ends the window.
        const mark = (e: FocusEvent) => {
            const target = e.target;
            if (
                !ringReturn.current ||
                !(target instanceof HTMLButtonElement) ||
                !document.getElementById("main")?.contains(target)
            )
                return;
            target.dataset.ring = "";
            target.addEventListener("blur", () => delete target.dataset.ring, {
                once: true,
            });
        };
        const disarm = () => {
            ringReturn.current = false;
        };
        document.addEventListener("focusin", mark);
        window.addEventListener("pointerdown", disarm, true);
        window.addEventListener("keydown", disarm, true);
        return () => {
            document.removeEventListener("focusin", mark);
            window.removeEventListener("pointerdown", disarm, true);
            window.removeEventListener("keydown", disarm, true);
        };
    }, []);
    useEffect(() => {
        // "Finished" belongs to the return from that viewing, not to later visits.
        if (finished && (route.kind !== "detail" || route.id !== finished.id))
            setFinished(undefined);
    }, [route]);
    useEffect(() => {
        if (!announcement) return;
        const timer = setTimeout(() => {
            setAnnouncement("");
            ringReturn.current = false;
        }, 8000);
        return () => clearTimeout(timer);
    }, [announcement]);
    useEffect(() => {
        if (player || restoring) return;
        return restorePageFocus(
            document.getElementById("main")!,
            stack.at(-1)!,
        );
    }, [stack, account, server, restoring, chooser]);
    // Retain safe catalog entries across reloads; never persist an Item DTO. What plays is kept by playing-now.ts.
    useEffect(() => {
        if (!account || !verified || locked) return;
        try {
            const safe = stack.filter((e) => e.route.kind !== "player");
            sessionStorage.setItem(
                "pictureshow.routes." + accountKey(account),
                JSON.stringify(safe),
            );
        } catch {}
    }, [stack, account, verified]);
    useEffect(() => {
        if (!account || !verified || locked) return;
        let live = true,
            generation = 0;
        // A hash event with an already-consumed URL must not dispose its pending read.
        // Only a newer link or an account/effect release supersedes that work.
        const consume = () => {
            const q = new URLSearchParams(location.hash.slice(1)),
                id = q.get("item"),
                position = q.get("positionMs");
            if (!id) return;
            const request = ++generation;
            history.replaceState(null, "", location.pathname + location.search);
            if (
                !/^[a-zA-Z0-9_-]{1,128}$/.test(id) ||
                (position !== null &&
                    (!Number.isSafeInteger(Number(position)) ||
                        Number(position) < 0 ||
                        Number(position) > Number.MAX_SAFE_INTEGER / 10000))
            ) {
                setError(
                    tr(
                        "This playback link is invalid. Choose an item from your library.",
                    ),
                );
                return;
            }
            client
                .detail(id)
                .then((item) => {
                    if (live && request === generation) {
                        const detail: Entry[] = [
                            { route: { kind: "home" } },
                            { route: { kind: "detail", id: item.Id } },
                        ];
                        appHistory.publish(detail, true);
                        const runtime =
                            item.RunTimeTicks &&
                            item.RunTimeTicks > 0 &&
                            item.RunTimeTicks < 99 * 3600 * 1e7
                                ? item.RunTimeTicks / 1e7
                                : undefined;
                        const start =
                            runtime === undefined
                                ? Number(position ?? 0) / 1000
                                : Math.min(
                                      Number(position ?? 0) / 1000,
                                      runtime,
                                  );
                        const playback: Entry[] = [
                            ...detail,
                            {
                                route: {
                                    kind: "player",
                                    item,
                                    start,
                                    resume: position === null,
                                },
                            },
                        ];
                        appHistory.publish(playback);
                        setStack(playback);
                    }
                })
                .catch((e) => {
                    if (live && request === generation) fail(e);
                });
        };
        window.addEventListener("hashchange", consume);
        consume();
        return () => {
            live = false;
            window.removeEventListener("hashchange", consume);
        };
    }, [verified, client, locked]);

    async function logout() {
        if (busy) return;
        setBusy(true);
        const old = client;
        try {
            commit((s) => withLeft(s, account!));
            try {
                sessionStorage.removeItem(
                    "pictureshow.routes." + accountKey(account!),
                );
            } catch {}
            forgetPin(account!);
            forgetHomePreferences(account!);
            forgetSearches(account!);
            forgetLibraryTabs(account!);
            forgetPlayChoices(account!);
            forgetMusic(account!);
            forgetPosters(account!);
            void forgetRequests(account!).catch(() =>
                setError(tr("Could not clear saved request settings.")),
            );
            dropPlaying();
            setAccount(undefined);
            setVerified(false);
            setUsername("");
            setStack([{ route: { kind: "home" } }]);
            setJustLeft(accountKey(account!));
            setChooser(true);
            setError("");
            // A place still waiting goes first, and nothing of it stays behind.
            void Promise.race([
                sendKeptPlaces(old),
                new Promise((done) => setTimeout(done, 5000)),
            ]).finally(() => {
                forgetPlaces(old.account!);
                old.request("Sessions/Logout", {}, "POST").catch((e) => {
                    // A sign-in the server no longer knows needs no signing out.
                    const known = !(
                        e instanceof ClientError &&
                        ["EXPIRED", "INVALID_CREDENTIALS"].includes(e.kind)
                    );
                    if (known && !active.current)
                        setError(
                            tr(
                                "You're signed out in this browser. Your server didn't answer, so its list of devices still shows this browser until someone removes it there.",
                            ),
                        );
                });
            });
        } catch {
            setError(
                tr(
                    "Could not save sign-out locally. Your account is still available; try again.",
                ),
            );
        } finally {
            setBusy(false);
        }
    }
    function login(s: Server) {
        if (account) proof.delete(account);
        dropPlaying();
        setLocked(undefined);
        device.current = newDevice();
        try {
            sessionStorage.setItem("pictureshow.login.device", device.current);
        } catch {}
        setAccount(undefined);
        setServer(s);
        setChooser(false);
        setStack([{ route: { kind: "home" } }]);
        setError("");
        setUsername("");
    }
    async function connect(address: string) {
        if (busy) return;
        setBusy(true);
        setError("");
        try {
            const s = await Jellyfin.probe(address, device.current);
            commit((now) => ({
                ...now,
                servers: [...now.servers.filter((x) => x.id !== s.id), s],
            }));
            login(s);
        } catch (e) {
            if (e instanceof Unencrypted) setPlainAddress(e);
            else fail(e);
        } finally {
            setBusy(false);
        }
    }
    function addServer() {
        dropPlaying();
        setAccount(undefined);
        setServer(undefined);
        setChooser(false);
        setStack([{ route: { kind: "home" } }]);
    }
    // A navigation press opens that root's top page, from anywhere, and pushes a
    // browser history entry so Back returns to the page it was pressed on.
    function rootTab(kind: RootKind) {
        setReturnBarrier(undefined);
        setReturnReportRetry(undefined);
        const next: Entry[] | undefined = rootPress(stack, kind);
        if (!next) {
            window.scrollTo({ top: 0 });
            return;
        }
        const current = document.activeElement as HTMLElement;
        appHistory.publish(next, false, [
            ...stack.slice(0, -1),
            {
                ...stack.at(-1)!,
                // A press in the navigation has no place on the page to return to.
                focus: document.getElementById("main")?.contains(current)
                    ? current.dataset.focus
                    : undefined,
                scroll: window.scrollY,
            },
        ]);
        setStack(next);
        setError("");
    }
    async function remove() {
        if (!confirmation || busy) return;
        setBusy(true);
        setConfirmError("");
        try {
            const goes = (a: Person) =>
                    confirmation.account
                        ? accountKey(a) === accountKey(confirmation.account)
                        : a.server.id === confirmation.server!.id,
                now = readSaved(),
                doomed = now.accounts.filter(goes),
                cards = (now.left ?? []).filter(goes),
                keys = new Set(doomed.map(accountKey));
            commit((s) => ({
                ...s,
                accounts: s.accounts.filter((a) => !goes(a)),
                left: s.left?.filter((a) => !goes(a)),
                servers: confirmation.server
                    ? s.servers.filter((x) => x.id !== confirmation.server!.id)
                    : s.servers,
                current:
                    s.current && keys.has(s.current) ? undefined : s.current,
            }));
            if (account && keys.has(accountKey(account))) {
                dropPlaying();
                setAccount(undefined);
                setVerified(false);
                setChooser(true);
                setStack([{ route: { kind: "home" } }]);
            }
            setJustLeft(undefined);
            // A session the server ended left its things here; one signed out of has none.
            for (const a of [...doomed, ...(cards as Account[])]) {
                forgetPin(a);
                forgetHomePreferences(a);
                forgetSearches(a);
                forgetLibraryTabs(a);
                forgetPlayChoices(a);
                forgetMusic(a);
                forgetPlaces(a);
                forgetPosters(a);
                void forgetRequests(a).catch(() =>
                    setError(tr("Could not clear saved request settings.")),
                );
                try {
                    sessionStorage.removeItem(
                        "pictureshow.routes." + accountKey(a),
                    );
                } catch {}
                if (a.accessToken)
                    void new Jellyfin(a.server, a.deviceId!, a)
                        .request("Sessions/Logout", {}, "POST")
                        .catch(() => {});
            }
            setConfirmation(undefined);
        } catch {
            setConfirmError(
                tr(
                    "Could not save removal. Nothing was forgotten. Try again or Cancel.",
                ),
            );
        } finally {
            setBusy(false);
        }
    }
    if (storageError || !saved)
        return (
            <main id="main" tabIndex={-1}>
                <h1>{tr("Browser storage unavailable")}</h1>
                <p role="alert">{storageError}</p>
                <button
                    data-autofocus
                    onClick={() => {
                        try {
                            const recovered = readSaved();
                            const selected = recovered.accounts.find(
                                (a) => accountKey(a) === recovered.current,
                            );
                            setSaved(recovered);
                            setAccount(selected);
                            setLocked(
                                selected && needsPin(selected)
                                    ? selected
                                    : undefined,
                            );
                            setServer(
                                selected?.server ?? recovered.servers.at(-1),
                            );
                            setRestoring(!!selected);
                            setVerified(false);
                            setPreferences(readPreferences());
                            setStorageError("");
                        } catch (e) {
                            setStorageError(
                                e instanceof Error
                                    ? e.message
                                    : tr("Could not read browser storage."),
                            );
                        }
                    }}
                >
                    {tr("Retry saved sign-ins")}
                </button>
            </main>
        );
    if (locked)
        return (
            <main id="main">
                <Pin
                    key={accountKey(locked)}
                    account={locked}
                    action="unlock"
                    close={() => {
                        if (locked === account) {
                            dropPlaying();
                            setAccount(undefined);
                            setVerified(false);
                            setChooser(true);
                        }
                        setLocked(undefined);
                    }}
                    done={() => {
                        if (locked === account) {
                            setLocked(undefined);
                            setChooser(false);
                        } else select(locked, true);
                    }}
                    forgot={() => login(locked.server)}
                />
            </main>
        );
    const accounts = (
        <AccountChooser
            saved={saved}
            onSelect={select}
            landOn={justLeft}
            onAgain={(a) => {
                login(a.server);
                setUsername(a.user.Name);
            }}
            onLogin={login}
            onAdd={addServer}
            onRemove={(a, opener) => {
                setConfirmError("");
                setConfirmation({
                    account: a,
                    opener: opener ?? (document.activeElement as HTMLElement),
                });
            }}
            onRemoveServer={(s, opener) => {
                setConfirmError("");
                setConfirmation({
                    server: s,
                    opener: opener ?? (document.activeElement as HTMLElement),
                });
            }}
            onBack={account ? rawBack : undefined}
            onSignOut={account ? logout : undefined}
        />
    );
    return (
        <>
            <a
                className="skip"
                href="#main"
                onClick={(e) => {
                    // A fragment navigation fires popstate, which the app history
                    // would read as leaving for Home. Move focus without navigating.
                    e.preventDefault();
                    document
                        .getElementById("main")
                        ?.focus({ preventScroll: true });
                }}
            >
                {tr("Skip to content")}
            </a>
            {!account && !chooser && !locked && (
                <p className="wordmark" aria-hidden="true">
                    Pictureshow
                </p>
            )}
            <MusicSession
                open={(item, start) =>
                    navigate({ kind: "player", item, start })
                }
                onError={fail}
                client={client}
                active={!!account && verified && !chooser}
                video={player}
                navigate={navigate}
                here={route.kind === "detail" ? route.id : undefined}
            >
                {" "}
                <main
                    id="main"
                    tabIndex={-1}
                    onClickCapture={(e) => {
                        if (e.target instanceof Element)
                            e.target
                                .closest<HTMLElement>("[data-focus]")
                                ?.focus({ preventScroll: true });
                    }}
                    className={
                        player ? "theater" : account ? "app-content" : undefined
                    }
                >
                    <div className="topline">
                        {(stack.length > 1 ||
                            chooser ||
                            (!account && server)) && (
                            <button
                                className="back"
                                aria-label={tr("Back")}
                                title={tr("Back")}
                                onClick={back}
                            >
                                <Icon name="back" />
                            </button>
                        )}
                    </div>
                    {error && (
                        <div role="alert" className="error">
                            <span
                                id="app-error-message"
                                className="error-message"
                            >
                                {error}
                            </span>
                            {errorDetail?.message === error && (
                                <details className="error-detail">
                                    <summary>{tr("More details")}</summary>
                                    <p>{tr("Other possible causes:")}</p>
                                    <ul>
                                        {errorDetail.detail.map((d, i) => (
                                            <li key={i}>{d}</li>
                                        ))}
                                    </ul>
                                </details>
                            )}
                            {another?.message === error && (
                                <>
                                    <p
                                        // Not shown: CSS class name.
                                        className="error-hint"
                                    >
                                        {
                                            // For translators: below "Another server is using your server's address on this network." The viewer may have reinstalled their own Jellyfin at the same address, so it counts as a new server now.
                                            tr(
                                                "Did you reinstall your server? Add it as a new one.",
                                            )
                                        }
                                    </p>
                                    <button
                                        disabled={busy}
                                        onClick={() =>
                                            void connect(another.at.url)
                                        }
                                    >
                                        {tr("Add this server")}
                                    </button>
                                </>
                            )}
                            <button onClick={() => setError("")}>
                                {tr("Dismiss")}
                            </button>
                        </div>
                    )}
                    {/* A title's own page says it itself, beside the buttons it holds back. */}
                    {unsaved &&
                        !player &&
                        !(route.kind === "detail" && returnReportRetry) && (
                            <UnsavedPlace
                                key={unsaved.item.Id}
                                name={unsaved.item.Name}
                                retry={unsaved.retry}
                            />
                        )}
                    {chooser ? (
                        accounts
                    ) : !server ? (
                        <ServerForm
                            busy={busy}
                            remembered={saved.servers}
                            onRemembered={login}
                            onAccounts={
                                saved.accounts.length || saved.left?.length
                                    ? () => setChooser(true)
                                    : undefined
                            }
                            onSubmit={connect}
                        />
                    ) : !account ? (
                        <SignIn
                            key={server.id + device.current}
                            client={client}
                            label={labelOf(server)}
                            accounts={saved?.accounts}
                            initialUsername={username}
                            onAccount={signedIn}
                            onError={fail}
                            onBack={() => {
                                setServer(undefined);
                                setError("");
                            }}
                        />
                    ) : reopening ? (
                        <div className="player-first" role="status">
                            <span className="sr-only">
                                {tr("Preparing playback…")}
                            </span>
                        </div>
                    ) : restoring ? (
                        <p role="status">{tr("Checking your sign-in…")}</p>
                    ) : !verified ? (
                        <section>
                            <h1>{tr("Could not verify your sign-in")}</h1>
                            <p>
                                {tr(
                                    "Your saved account remains available. Check your connection and retry.",
                                )}
                            </p>
                            <div
                                // Not shown: CSS class name.
                                className="action-row"
                            >
                                <button
                                    data-autofocus
                                    onClick={() => {
                                        setRestoring(true);
                                        setVerifyAttempt((x) => x + 1);
                                    }}
                                >
                                    {tr("Retry sign-in check")}
                                </button>
                                <button onClick={() => setChooser(true)}>
                                    {tr("Remembered accounts")}
                                </button>
                            </div>
                        </section>
                    ) : route.kind === "home" ? (
                        <Home
                            showClock={preferences.showClock}
                            showLogo={preferences.showLogo}
                            key={generation}
                            client={client}
                            label={shortServer ?? ""}
                            navigate={navigate}
                            onError={fail}
                            onSwitchUser={() => navigate({ kind: "accounts" })}
                            onSignOut={logout}
                        />
                    ) : route.kind === "libraries" ? (
                        <Libraries
                            key={accountKey(account)}
                            client={client}
                            navigate={navigate}
                            onError={fail}
                        />
                    ) : route.kind === "search" ? (
                        <Search
                            key={accountKey(account)}
                            client={client}
                            navigate={navigate}
                            onError={fail}
                        />
                    ) : route.kind === "live-tv" ? (
                        <LiveTelevision
                            key={accountKey(account)}
                            client={client}
                            onError={fail}
                            openRecording={(item) =>
                                navigate(resumeRoute(client, item))
                            }
                        />
                    ) : route.kind === "detail" ? (
                        <Detail
                            key={
                                accountKey(account) +
                                ":" +
                                route.id +
                                (route.only ?? "")
                            }
                            client={client}
                            id={route.id}
                            only={route.only}
                            reportBarrier={returnBarrier}
                            returnStop={returnStopHint}
                            retryReport={returnReportRetry}
                            navigate={navigate}
                            onError={fail}
                            onBack={rawBack}
                            finished={
                                finished?.id === route.id
                                    ? finished.name
                                    : undefined
                            }
                        />
                    ) : route.kind === "player" ? (
                        <BeginningOrLive
                            key={route.item.Id}
                            client={client}
                            item={route.item}
                            fresh={
                                route.start === 0 &&
                                (!!route.resume ||
                                    !!route.item.UserData?.Played)
                            }
                            onBack={rawBack}
                        >
                            <Player
                                client={client}
                                item={route.item}
                                start={route.start}
                                resume={route.resume}
                                startsPaused={route.paused}
                                sleep={route.sleep}
                                onGone={(position, paused, unread, sleep) =>
                                    keepPlaying(
                                        accountKey(account),
                                        route.item.Id,
                                        position,
                                        paused,
                                        unread,
                                        route.queue,
                                        sleep,
                                    )
                                }
                                queue={route.queue}
                                preferences={preferences}
                                onCaptions={(v) => {
                                    const next = { ...preferences, ...v };
                                    localStorage.setItem(
                                        "pictureshow.preferences",
                                        JSON.stringify(next),
                                    );
                                    setPreferences(next);
                                }}
                                onLeaving={(
                                    barrier: Promise<void>,
                                    retryReport?: () => Promise<void>,
                                    outcome?: "finished",
                                    stopped?: {
                                        positionTicks: number;
                                        naturalEnd: boolean;
                                    },
                                ) => {
                                    void barrier.catch(() => {});
                                    const hint = stopped
                                        ? returnStop(
                                              route.item,
                                              stopped.positionTicks,
                                              stopped.naturalEnd,
                                          )
                                        : undefined;
                                    if (hint)
                                        void barrier
                                            .catch(() => {})
                                            .then(() => (hint.settled = true));
                                    setReturnStopHint(hint);
                                    setReturnBarrier(barrier);
                                    setReturnReportRetry(() => retryReport);
                                    if (outcome === "finished") {
                                        ringReturn.current = true;
                                        setAnnouncement(tr("Finished"));
                                        const back = stack.at(-2)?.route;
                                        if (back?.kind === "detail")
                                            setFinished({
                                                id: back.id,
                                                name: route.item.Name,
                                            });
                                    } else setFinished(undefined);
                                    rawBack();
                                }}
                                onBack={(message?: string) => {
                                    rawBack();
                                    // A place that wasn't saved has its own line, with a button.
                                    if (message && !hasUnsavedStop(client))
                                        setError(message);
                                }}
                                onExpired={fail}
                                onNext={(item, pick) => goOn(route, item, pick)}
                            />
                        </BeginningOrLive>
                    ) : route.kind === "settings" ? (
                        <Settings
                            forgot={() => login(account.server)}
                            client={client}
                            value={preferences}
                            onChange={setPreferences}
                            onSignOut={() => void logout()}
                            navigate={navigate}
                            onError={fail}
                            group={route.group}
                        />
                    ) : route.kind === "accounts" ? (
                        accounts
                    ) : (
                        <Information
                            route={route as InformationRoute}
                            navigate={navigate}
                        />
                    )}
                </main>
            </MusicSession>
            {account && verified && (
                <CardMenuHost
                    client={client}
                    navigate={navigate}
                    page={route}
                />
            )}
            <p
                // Not shown: CSS class names.
                className="sr-only app-announcement"
                aria-live="polite"
            >
                {announcement}
            </p>
            {account && !player && !reopening && !chooser && (
                <nav
                    className="root-navigation"
                    aria-label={tr("Main navigation")}
                    onPointerMove={(event) => {
                        if (event.pointerType !== "touch")
                            event.currentTarget.classList.add(
                                "rail-hover-ready",
                            );
                    }}
                    onPointerDown={(event) => {
                        if (
                            event.target instanceof Element &&
                            event.target.closest("button")
                        )
                            event.currentTarget.classList.add("rail-returning");
                    }}
                    onPointerLeave={(event) =>
                        event.currentTarget.classList.remove(
                            "rail-returning",
                            "rail-hover-ready",
                        )
                    }
                    onKeyDown={(event) =>
                        event.currentTarget.classList.remove(
                            "rail-returning",
                            "rail-hover-ready",
                        )
                    }
                >
                    <button
                        className="rail-account"
                        data-focus="rail-account"
                        onClick={() => navigate({ kind: "accounts" })}
                        title={viewerLabel}
                    >
                        <PersonFace account={account} className="rail-avatar" />
                        <span className="rail-account-label">
                            {viewerLabel}
                        </span>
                    </button>
                    {(sideRail ? sideKinds : rootKinds).map((kind) => (
                        <React.Fragment key={kind}>
                            {kind === "settings" && verified && (
                                <Requests client={client} />
                            )}
                            {kind === "settings" && verified && (
                                <RailLibraries
                                    onLiveTv={() =>
                                        navigate({ kind: "live-tv" })
                                    }
                                    key={accountKey(account)}
                                    client={client}
                                    current={sideRail ? place : undefined}
                                    open={(id) =>
                                        navigate({ kind: "detail", id })
                                    }
                                />
                            )}
                            <button
                                title={rootLabel(kind)}
                                data-root={kind}
                                data-focus={`header:${kind}`}
                                aria-current={
                                    navRoot === kind ? "page" : undefined
                                }
                                onClick={() => rootTab(kind)}
                            >
                                <NavigationIcon kind={kind} />
                                <span>{rootLabel(kind)}</span>
                            </button>
                        </React.Fragment>
                    ))}
                </nav>
            )}

            {plainAddress && (
                <Confirmation
                    question={tr("Connect without encryption?")}
                    note={plainAddress.message}
                    action={tr("Connect")}
                    busy={false}
                    error=""
                    onCancel={() => setPlainAddress(undefined)}
                    onConfirm={() => {
                        setPlainAddress(undefined);
                        void connect(plainAddress.url);
                    }}
                />
            )}
            {confirmation && (
                <Confirmation
                    question={(() => {
                        if (confirmation.account) {
                            const name = displayServer(
                                confirmation.account.server,
                                saved.servers,
                            );
                            return name
                                ? tr(
                                      "Remove {user} on {server} from this browser?",
                                      {
                                          user: confirmation.account.user.Name,
                                          server: name,
                                      },
                                  )
                                : tr(
                                      "Remove {user} on this server from this browser?",
                                      {
                                          user: confirmation.account.user.Name,
                                      },
                                  );
                        }
                        const name = displayServer(
                            confirmation.server!,
                            saved.servers,
                        );
                        const count = [
                            ...saved.accounts,
                            ...(saved.left ?? []),
                        ].filter(
                            (a) => a.server.id === confirmation.server!.id,
                        ).length;
                        return name
                            ? trn(
                                  count,
                                  "Remove {server} and {n} saved account from this browser?",
                                  "Remove {server} and {n} saved accounts from this browser?",
                                  { server: name },
                              )
                            : trn(
                                  count,
                                  "Remove this server and {n} saved account from this browser?",
                                  "Remove this server and {n} saved accounts from this browser?",
                              );
                    })()}
                    busy={busy}
                    error={confirmError}
                    onCancel={() => {
                        const o = confirmation.opener;
                        setConfirmation(undefined);
                        o?.focus();
                    }}
                    onConfirm={() => void remove()}
                />
            )}
        </>
    );
}
function UnsavedPlace({
    name,
    retry,
}: {
    name: string;
    retry: () => Promise<void>;
}) {
    const [busy, setBusy] = useState(false);
    return (
        <div role="alert" className="error">
            <span className="error-message">
                {tr("Your place in {title} couldn’t be saved on the server.", {
                    title: name,
                })}
            </span>
            <button
                aria-disabled={busy}
                onClick={() => {
                    if (busy) return;
                    setBusy(true);
                    void retry()
                        .catch(() => {})
                        .finally(() => setBusy(false));
                }}
            >
                {busy ? tr("Saving progress…") : tr("Retry saving progress")}
            </button>
        </div>
    );
}
/** At the side, Search stands under Home and the libraries follow each other. */
const sideKinds = ["home", "search", "libraries", "settings"] as const;
function rootLabel(kind: RootKind) {
    switch (kind) {
        case "home":
            // For translators: the app's start page, as a tab at the foot of the phone's screen. As short as you can.
            return tr("Home");
        case "libraries":
            // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
            return tr("Libraries");
        case "search":
            // For translators: a tab at the foot of the phone's screen. As short as you can.
            return tr("Search");
        case "settings":
            // For translators: a tab at the foot of the phone's screen. As short as you can.
            return tr("Settings");
    }
}
function NavigationIcon({ kind }: { kind: RootKind }) {
    if (kind === "home")
        return (
            <>
                <Icon
                    // Not shown: CSS class names.
                    className="navigation-icon home-off"
                    name="home"
                />
                <Icon
                    // Not shown: CSS class names.
                    className="navigation-icon home-on"
                    name="home-on"
                />
            </>
        );
    if (kind === "settings")
        return (
            <>
                <Icon
                    // Not shown: CSS class names.
                    className="navigation-icon home-off"
                    name="settings"
                />
                <Icon
                    // Not shown: CSS class names.
                    className="navigation-icon home-on"
                    name="settings-on"
                />
            </>
        );
    return <Icon className="navigation-icon" name={kind} />;
}
installLastInput();
void startLanguage().finally(() => {
    watchNetwork();
    createRoot(document.getElementById("root")!).render(<App />);
});

function MusicSession({
    open,
    onError,
    client,
    active,
    video,
    navigate,
    here,
    children,
}: {
    client: Jellyfin;
    navigate: React.ComponentProps<typeof MusicHost>["navigate"];
    here?: string;
    active: boolean;
    open: (item: Item, start: number) => void;
    onError: (e: unknown) => void;
    video: boolean;
    children: React.ReactNode;
}) {
    const live = useLiveOpen();
    return active ? (
        <MusicHost
            onError={onError}
            key={accountKey(client.account!)}
            client={client}
            video={video || live}
            navigate={navigate}
            here={here}
        >
            <TogetherHost client={client} open={open} player={video}>
                <RemoteHost client={client} open={open}>
                    {children}
                </RemoteHost>
            </TogetherHost>
        </MusicHost>
    ) : (
        <>{children}</>
    );
}
