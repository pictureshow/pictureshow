/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Marking a whole show can't be taken back episode by episode, so it asks first.
import React from "react";
import type { CatalogItem } from "./catalog-base";
import { Sheet } from "./sheet";

export function WholeShow({
    show,
    watched,
    sure,
    close,
}: {
    show: CatalogItem;
    watched: boolean;
    sure: () => void;
    close: () => void;
}) {
    const count = show.RecursiveItemCount ?? 0,
        what =
            count === 1
                ? "its one episode"
                : count
                  ? `all ${count} episodes`
                  : "every episode",
        mark = watched ? "Mark watched" : "Mark unwatched";
    return (
        <Sheet title={show.Name} close={close}>
            <p className="sheet-question">
                {watched
                    ? `Mark ${what} watched? Your place in any of them is lost.`
                    : `Mark ${what} unwatched?`}
            </p>
            <button className="ps-choice" data-first onClick={close}>
                Cancel
            </button>
            <button
                className="ps-choice"
                onClick={() => {
                    close();
                    sure();
                }}
            >
                {mark}
            </button>
        </Sheet>
    );
}
