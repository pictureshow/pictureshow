/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-11: how a library is drawn, remembered for each library with its sort.
import { useState } from "react";
import type { LibraryDisplay } from "../core/src/home-editor";
import { Icon } from "./icons";
import { Sheet } from "./sheet";

const LOOKS = { posters: "Posters", wide: "Wide pictures", list: "List" };
type Look = keyof typeof LOOKS;
const SIZES = ["Small", "Medium", "Large"];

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
    ) => (
        <div role="radiogroup" aria-label={title}>
            <h3>{title}</h3>
            {choices.map(([key, label]) => (
                <button
                    key={key}
                    className="ps-choice"
                    role="radio"
                    aria-checked={key === selected}
                    data-first={
                        (title === "Show as" && key === selected) || undefined
                    }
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
                aria-label={`View: ${LOOKS[look]}`}
                title="View"
                onClick={() => setOpen(true)}
            >
                <Icon name={look === "list" ? "list" : "grid"} />
                <span>View</span>
            </button>
            {/* The sheet stays: the library behind it changes at once, so sizes can be compared. */}
            {open && (
                <Sheet title="View" close={() => setOpen(false)}>
                    {rows("Show as", Object.entries(LOOKS), look, (key) =>
                        change({
                            ...view,
                            list: key === "list",
                            wide: key === "wide",
                        }),
                    )}
                    {look !== "list" &&
                        rows(
                            "Size",
                            SIZES.map((size) => [size, size]),
                            view.size ?? "Medium",
                            (size) => change({ ...view, size }),
                        )}
                </Sheet>
            )}
        </>
    );
}
