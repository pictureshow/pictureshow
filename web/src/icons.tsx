/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The same marks the Android app draws (TouchIcons, PlayerActionIcons, TvIcons), as SVG paths.
const FILLED = {
    "arrow-down":
        "M12 20L5 13L7 11L10.5 14.5L10.5 4L13.5 4L13.5 14.5L17 11L19 13Z",
    "arrow-up":
        "M12 4L19 11L17 13L13.5 9.5L13.5 20L10.5 20L10.5 9.5L7 13L5 11Z",
    audio: "M3 9L7 9L12 4L12 20L7 15L3 15ZM15 6L16.5 4.5C22 8 22 16 16.5 19.5L15 18C19 15 19 9 15 6Z",
    back: "M20 11L7 11L13 5L11 3L2 12L11 21L13 19L7 13L20 13Z",
    cast: "M3 7L3 4L21 4L21 20L16 20L16 18L19 18L19 6L5 6L5 7ZM3 17A3 3 0 0 1 6 20L3 20ZM3 13A7 7 0 0 1 10 20L8 20A5 5 0 0 0 3 15ZM3 9A11 11 0 0 1 14 20L12 20A9 9 0 0 0 3 11Z",
    cc: "M2 5L22 5L22 19L2 19ZM4 7L4 17L20 17L20 7ZM10 9L6 9L6 15L10 15L10 13L8 13L8 11L10 11ZM18 9L14 9L14 15L18 15L18 13L16 13L16 11L18 11Z",
    chapters:
        "M3 5L6 5L6 7.5L3 7.5ZM8 5L21 5L21 7.5L8 7.5ZM3 11L6 11L6 13.5L3 13.5ZM8 11L21 11L21 13.5L8 13.5ZM3 17L6 17L6 19.5L3 19.5ZM8 17L21 17L21 19.5L8 19.5Z",
    check: "M4 12.5L6 10.5L10 14.5L18 6.5L20 8.5L10 18.5Z",
    "chevron-down": "M6 8L12 14L18 8L20 10L12 18L4 10Z",
    "chevron-right": "M8.5 4L16.5 12L8.5 20L6.5 18L12.5 12L6.5 6Z",
    close: "M5 3L12 10L19 3L21 5L14 12L21 19L19 21L12 14L5 21L3 19L10 12L3 5Z",
    download:
        "M11 3L13 3L13 12.2L16.1 9.1L17.5 10.5L12 16L6.5 10.5L7.9 9.1L11 12.2ZM4 18L20 18L20 20L4 20Z",
    filter: "M3 4L21 4L14 12.5L14 19L10 21L10 12.5Z",
    fullscreen:
        "M3 3L10 3L10 5L5 5L5 10L3 10ZM14 3L21 3L21 10L19 10L19 5L14 5ZM3 14L5 14L5 19L10 19L10 21L3 21ZM19 14L21 14L21 21L14 21L14 19L19 19Z",
    grid: "M3 3L11 3L11 11L3 11ZM3 13L11 13L11 21L3 21ZM13 3L21 3L21 11L13 11ZM13 13L21 13L21 21L13 21Z",
    heart: "M12 21C5 15.5 2 12 2 8C2 5 4.5 3 7 3C9 3 11 4 12 6C13 4 15 3 17 3C19.5 3 22 5 22 8C22 12 19 15.5 12 21Z",
    "heart-outline":
        "M12 21C5 15.5 2 12 2 8C2 5 4.5 3 7 3C9 3 11 4 12 6C13 4 15 3 17 3C19.5 3 22 5 22 8C22 12 19 15.5 12 21ZM12 18.4C17.4 14 20 11.2 20 8C20 6.1 18.5 5 17 5C15.4 5 13.9 5.9 12 9C10.1 5.9 8.6 5 7 5C5.5 5 4 6.1 4 8C4 11.2 6.6 14 12 18.4Z",
    info: "M12 2A10 10 0 1 1 12 22A10 10 0 1 1 12 2ZM12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM11 7L13 7L13 9L11 9ZM11 11L13 11L13 17L11 17Z",
    list: "M3 4L21 4L21 7L3 7ZM3 10L21 10L21 13L3 13ZM3 16L21 16L21 19L3 19Z",
    more: "M10.5 4L13.5 4L13.5 7L10.5 7ZM10.5 11L13.5 11L13.5 14L10.5 14ZM10.5 18L13.5 18L13.5 21L10.5 21Z",
    next: "M16 5L19 5L19 19L16 19ZM5 5L15 12L5 19Z",
    pause: "M6 4L10 4L10 20L6 20ZM14 4L18 4L18 20L14 20Z",
    play: "M7 4L20 12L7 20Z",
    portrait:
        "M3 8L8 8L8 3L10 3L10 10L3 10ZM14 3L16 3L16 8L21 8L21 10L14 10ZM3 14L10 14L10 21L8 21L8 16L3 16ZM14 14L21 14L21 16L16 16L16 21L14 21Z",
    previous: "M5 5L8 5L8 19L5 19ZM19 5L19 19L9 12Z",
    quality:
        "M3 6L13 6L13 8L3 8ZM17 6L21 6L21 8L17 8ZM15 4.5A2.5 2.5 0 1 1 15 9.5A2.5 2.5 0 1 1 15 4.5ZM3 11L7 11L7 13L3 13ZM11 11L21 11L21 13L11 13ZM9 9.5A2.5 2.5 0 1 1 9 14.5A2.5 2.5 0 1 1 9 9.5ZM3 16L13 16L13 18L3 18ZM17 16L21 16L21 18L17 18ZM15 14.5A2.5 2.5 0 1 1 15 19.5A2.5 2.5 0 1 1 15 14.5Z",
    send: "M3 3L21 12L3 21L3 14L13 12L3 10Z",
    sort: "M3 5L21 5L21 7.5L3 7.5ZM3 11L16 11L16 13.5L3 13.5ZM3 17L11 17L11 19.5L3 19.5Z",
    speed: "M3 17C0 5 12 0 20 7L18.5 8.5C12 3 3 7 5 17ZM10 14L20 5L14 17Z",
    stop: "M6 6L18 6L18 18L6 18Z",
    syncplay:
        "M9 6A3 3 0 1 1 9 12A3 3 0 1 1 9 6ZM3 19C3 15.5 6 14 9 14C12 14 15 15.5 15 19ZM16.5 7A2.5 2.5 0 1 1 16.5 12A2.5 2.5 0 1 1 16.5 7ZM15.5 14.3C18.5 14.5 21 15.8 21 19L16.5 19C16.5 16.8 16 15.2 15.5 14.3Z",
    watched:
        "M22 12A10 10 0 1 1 2 12A10 10 0 1 1 22 12ZM10.6 16.6L6.4 12.4L7.8 11L10.6 13.8L16.2 8.2L17.6 9.6Z",
    "watched-outline":
        "M22 12A10 10 0 1 1 2 12A10 10 0 1 1 22 12ZM20 12A8 8 0 1 1 4 12A8 8 0 1 1 20 12Z",
} as const;
const DRAWN = {
    home: "M3 11L12 4L21 11M5 9.5V20H19V9.5",
    palette:
        "M12 3A9 9 0 1 0 12 21C14 21 13.5 19 13 18C12.4 16.6 13.4 15.5 15 15.5H17.5A3.5 3.5 0 0 0 21 12A9 9 0 0 0 12 3ZM7.5 12H7.6M9.5 8H9.6M14.5 8H14.6",
    "play-outline": "M7 5L19 12L7 19Z",
    search: "M15.5 15.5L21 21M17 10A7 7 0 1 1 3 10A7 7 0 0 1 17 10Z",
    add: "M12 4.5L12 19.5M4.5 12L19.5 12",
    clear: "M6 6L18 18M18 6L6 18",
    customize: "M4 20L4.5 16L15.5 5L19 8.5L8 19.5ZM13 7.5L16.5 11",
    downloads: "M12 3.5L12 13M8 9L12 13L16 9M4 14L4 19.5L20 19.5L20 14",
    history:
        "M3.5 12A8.5 8.5 0 1 1 20.5 12A8.5 8.5 0 1 1 3.5 12ZM12 7.5L12 12L15.5 14",
    lyrics: "M6.5 4.5L17.5 4.5A3 3 0 0 1 20.5 7.5L20.5 13.5A3 3 0 0 1 17.5 16.5L11.5 16.5L7.5 20L7.5 16.5L6.5 16.5A3 3 0 0 1 3.5 13.5L3.5 7.5A3 3 0 0 1 6.5 4.5ZM10 8.8L9 12M15 8.8L14 12",
    mic: "M12 3.5L12 3.5A3 3 0 0 1 15 6.5L15 10.5A3 3 0 0 1 12 13.5L12 13.5A3 3 0 0 1 9 10.5L9 6.5A3 3 0 0 1 12 3.5ZM6.5 11.5A5.5 5.5 0 0 0 17.5 11.5M12 17L12 20.5M8.5 20.5L15.5 20.5",
    move: "M8 19L8 5M4.5 8.5L8 5L11.5 8.5M16 5L16 19M12.5 15.5L16 19L19.5 15.5",
    movies: "M5.5 5L18.5 5A2 2 0 0 1 20.5 7L20.5 17A2 2 0 0 1 18.5 19L5.5 19A2 2 0 0 1 3.5 17L3.5 7A2 2 0 0 1 5.5 5ZM8 5L8 19M16 5L16 19M3.5 12L20.5 12",
    music: "M9 17.5L9 5.5L19 3.5L19 15.5M4 17.5A2.5 2.5 0 1 1 9 17.5A2.5 2.5 0 1 1 4 17.5ZM14 15.5A2.5 2.5 0 1 1 19 15.5A2.5 2.5 0 1 1 14 15.5Z",
    mute: "M16 9.5L21 14.5M21 9.5L16 14.5",
    person: "M8.5 8.5A3.5 3.5 0 1 1 15.5 8.5A3.5 3.5 0 1 1 8.5 8.5ZM5.5 20A6.5 6.5 0 0 1 18.5 20",
    playlist: "M4 6L17 6M4 11L17 11M4 16L10 16M14 14L14 20L19 17Z",
    queue: "M3.5 6L13 6M3.5 11L13 11M3.5 16L9 16M17.5 16.5L17.5 6L21 6M12.9 16.8A2.3 2.3 0 1 1 17.5 16.8A2.3 2.3 0 1 1 12.9 16.8Z",
    repeat: "M4 11.5L4 9.5A2.5 2.5 0 0 1 6.5 7L19.5 7M16.5 4L19.5 7L16.5 10M20 12.5L20 14.5A2.5 2.5 0 0 1 17.5 17L4.5 17M7.5 14L4.5 17L7.5 20",
    "repeat-one":
        "M4 11.5L4 9.5A2.5 2.5 0 0 1 6.5 7L19.5 7M16.5 4L19.5 7L16.5 10M20 12.5L20 14.5A2.5 2.5 0 0 1 17.5 17L4.5 17M7.5 14L4.5 17L7.5 20M11 10.8L12.5 10L12.5 14",
    requests: "M3 12A9 9 0 1 1 21 12A9 9 0 1 1 3 12ZM12 8L12 16M8 12L16 12",
    restart: "M5.5 9A7.5 7.5 0 1 1 4.5 13M5.5 4.5L5.5 9L10 9",
    settings:
        "M4 7L20 7M4 12L20 12M4 17L20 17M7 7A2 2 0 1 1 11 7A2 2 0 1 1 7 7ZM13 12A2 2 0 1 1 17 12A2 2 0 1 1 13 12ZM6 17A2 2 0 1 1 10 17A2 2 0 1 1 6 17Z",
    shuffle:
        "M3 7L7.5 7L15.5 17L20.5 17M3 17L7.5 17L15.5 7L20.5 7M18 4.5L20.5 7L18 9.5M18 14.5L20.5 17L18 19.5",
    "switch-server":
        "M4 8L19 8M15.5 4.5L19 8L15.5 11.5M20 16L5 16M8.5 12.5L5 16L8.5 19.5",
} as const;
export type IconName =
    | keyof typeof FILLED
    | keyof typeof DRAWN
    | "back10"
    | "forward10"
    | "volume-off"
    | "rotate";
// A leading arrow or a list reads the other way round in a right-to-left page.
const MIRRORED = new Set<IconName>([
    "back",
    "chevron-right",
    "send",
    "queue",
    "list",
    "sort",
]);
export function Icon({
    name,
    className,
    seconds = 10,
}: {
    name: IconName;
    className?: string;
    /** The number inside the skip marks. */
    seconds?: number;
}) {
    const skip = name === "back10" || name === "forward10";
    return (
        <svg
            className={[
                "icon",
                MIRRORED.has(name) && "icon-mirrored",
                className,
            ]
                .filter(Boolean)
                .join(" ")}
            viewBox={skip ? "0 0 32 32" : "0 0 24 24"}
            aria-hidden="true"
            focusable="false"
        >
            {skip ? (
                <>
                    <g
                        transform={
                            name === "back10"
                                ? undefined
                                : "matrix(-1 0 0 1 32 0)"
                        }
                    >
                        <path
                            className="icon-drawn"
                            d="M19.76 6.66A11 11 0 1 1 8.4 9.05"
                        />
                        <path d="M5 6L12 6L5 13Z" />
                    </g>
                    <text
                        x="16"
                        y="20.7"
                        textAnchor="middle"
                        className="icon-number"
                    >
                        {seconds}
                    </text>
                </>
            ) : name === "volume-off" ? (
                <>
                    <path d="M3 9L7 9L12 4L12 20L7 15L3 15Z" />
                    <path className="icon-drawn" d={DRAWN.mute} />
                </>
            ) : name === "rotate" ? (
                <>
                    <path
                        fillRule="evenodd"
                        d="M8.5 4L15.5 4L15.5 20L8.5 20ZM10.3 5.8L10.3 18.2L13.7 18.2L13.7 5.8ZM22.2 11.4L23.4 9L20 10ZM1.8 12.6L0.6 15L4 14Z"
                    />
                    <path
                        className="icon-drawn"
                        d="M14.5 2.3A10 10 0 0 1 21.7 9.5M9.5 21.7A10 10 0 0 1 2.3 14.5"
                    />
                </>
            ) : name in FILLED ? (
                <path
                    fillRule="evenodd"
                    d={FILLED[name as keyof typeof FILLED]}
                />
            ) : (
                <path
                    className="icon-drawn"
                    d={DRAWN[name as keyof typeof DRAWN]}
                />
            )}
        </svg>
    );
}
