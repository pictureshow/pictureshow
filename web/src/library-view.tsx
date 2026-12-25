/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-11: how a library is drawn, remembered for each library with its sort.
import { useState } from "react";
import { tr } from "@pictureshow/core";
import type { LibraryDisplay } from "../core/src/home-editor";
import { Icon } from "./icons";
import { Sheet } from "./sheet";

type Look = "posters" | "wide" | "list";
const LOOK_KEYS: readonly Look[] = ["posters", "wide", "list"];
function lookLabel(look: Look): string {
    switch (look) {
        case "posters":
            // For translators: how a library is drawn: as film posters, as wide pictures or as a list of names.
            return tr("Posters");
        case "wide":
            return tr("Wide pictures");
        case "list":
            // For translators: how a library is drawn: a list of names rather than pictures.
            return tr("List");
    }
}
const SIZES = ["Small", "Medium", "Large"] as const;
function sizeLabel(size: (typeof SIZES)[number]): string {
    switch (size) {
        case "Small":
            return tr("Small");
        case "Medium":
            return tr("Medium");
        case "Large":
            return tr("Large");
    }
}

export const libraryLook = (view?: LibraryDisplay): Look =>
    view?.list ? "list" : view?.wide ? "wide" : "posters";

export function LibraryViewButton({
    view = {},
    change,
}: {
    view?: LibraryDisplay;
    change: (next: Pick<LibraryDisplay, "list" | "wide" | "size">) => void;
}) {
    const [open, setOpen] = useState(false),
        look = libraryLook(view);
    const rows = (
        title: string,
        choices: [string, string][],
        selected: string,
        choose: (key: string) => void,
        first = false,
    ) => (
        <div role="radiogroup" aria-label={title}>
            <h3>{title}</h3>
            {choices.map(([key, label]) => (
                <button
                    key={key}
                    className="ps-choice"
                    role="radio"
                    aria-checked={key === selected}
                    data-first={(first && key === selected) || undefined}
                    onClick={() => choose(key)}
                >
                    {label}
                    {key === selected && <Icon name="check" />}
                </button>
            ))}
        </div>
    );
    return (
        <>
            <button
                className="tool-button"
                data-focus="library-view"
                aria-haspopup="dialog"
                aria-label={tr("View: {look}", { look: lookLabel(look) })}
                title={tr("View")}
                onClick={() => setOpen(true)}
            >
                <Icon name={look === "list" ? "list" : "grid"} />
                <span>{tr("View")}</span>
            </button>
            {/* The sheet stays: the library behind it changes at once, so sizes can be compared. */}
            {open && (
                <Sheet title={tr("View")} close={() => setOpen(false)}>
                    {rows(
                        tr("Show as"),
                        LOOK_KEYS.map((key) => [key, lookLabel(key)]),
                        look,
                        (key) =>
                            change({
                                ...view,
                                list: key === "list",
                                wide: key === "wide",
                            }),
                        true,
                    )}
                    {look !== "list" &&
                        rows(
                            tr("Size"),
                            SIZES.map((size) => [size, sizeLabel(size)]),
                            view.size ?? "Medium",
                            (size) => change({ ...view, size }),
                        )}
                </Sheet>
            )}
        </>
    );
}
