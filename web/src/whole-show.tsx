/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Marking a whole show can't be taken back episode by episode, so it asks first.
import React from "react";
import { tr, trn } from "@pictureshow/core";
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
        question = watched
            ? count > 0
                ? trn(
                      count,
                      "Mark its one episode watched? Your place in any of them is lost.",
                      "Mark all {n} episodes watched? Your place in any of them is lost.",
                  )
                : tr(
                      "Mark every episode watched? Your place in any of them is lost.",
                  )
            : count > 0
              ? trn(
                    count,
                    "Mark its one episode unwatched?",
                    "Mark all {n} episodes unwatched?",
                )
              : tr("Mark every episode unwatched?"),
        mark = watched ? tr("Mark watched") : tr("Mark unwatched");
    return (
        <Sheet title={show.Name} close={close}>
            <p className="sheet-question">{question}</p>
            <button className="ps-choice" data-first onClick={close}>
                {tr("Cancel")}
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
