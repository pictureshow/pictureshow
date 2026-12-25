/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The shapes of what is on its way, in the page's own sizes. A reader hears the words instead.
import React from "react";

export function Waiting({
    children,
    shape = "poster",
    as = "grid",
}: {
    children: string;
    shape?: "poster" | "wide" | "square";
    /** A grid of cards, one row of them under a heading, or a list of lines. */
    as?: "grid" | "row" | "lines";
}) {
    const cards = [...Array(as === "row" ? 9 : 18).keys()].map((n) => (
        <li key={n} data-shape={shape}>
            <span
                // Not shown: CSS class names.
                className="shape catalog-art"
            />
        </li>
    ));
    return (
        <div className="waiting">
            <p role="status" className="sr-only">
                {children}
            </p>
            {as === "lines" ? (
                <div aria-hidden="true">
                    {[...Array(6).keys()].map((n) => (
                        <span
                            key={n}
                            // Not shown: CSS class names.
                            className="shape shape-line"
                        />
                    ))}
                </div>
            ) : as === "grid" ? (
                <ul className="catalog-grid" aria-hidden="true">
                    {cards}
                </ul>
            ) : (
                <div className="catalog-shelf" aria-hidden="true">
                    <span
                        // Not shown: CSS class names.
                        className="shape shape-heading"
                    />
                    <ul className="catalog-cards">{cards}</ul>
                </div>
            )}
        </div>
    );
}
