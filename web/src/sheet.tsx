/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useLayoutEffect, useRef } from "react";
import { spatialKey } from "./navigation";
import { Icon } from "./icons";
import "./sheet.css";
export function Sheet({
    title,
    close,
    back,
    children,
}: {
    title: string;
    close: () => void;
    /** A page inside the sheet: the page before it, for the arrow and the Back key. */
    back?: () => void;
    children: React.ReactNode;
}) {
    const ref = useRef<HTMLDialogElement>(null);
    useLayoutEffect(() => {
        const el = ref.current!;
        el.showModal();
        // React's autoFocus runs while the sheet is still closed, so the browser would pick the close button.
        el.querySelector<HTMLElement>("[data-first]")?.focus();
        return () => el.close();
    }, []);
    return (
        <dialog
            className="ps-sheet"
            ref={ref}
            aria-label={title}
            onCancel={(e) => {
                e.preventDefault();
                (back ?? close)();
            }}
            onKeyDown={(e) => {
                e.stopPropagation();
                if (!e.defaultPrevented)
                    spatialKey(e.nativeEvent, back ?? close);
            }}
        >
            <div className="sheet-top">
                {back && (
                    <button
                        className="sheet-close"
                        aria-label="Back"
                        onClick={back}
                    >
                        <Icon name="back" />
                    </button>
                )}
                <h2>{title}</h2>
                <button
                    className="sheet-close"
                    aria-label="Done"
                    title="Close"
                    onClick={close}
                >
                    <Icon name="close" />
                </button>
            </div>
            {children}
        </dialog>
    );
}
