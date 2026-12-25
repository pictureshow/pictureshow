/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useLayoutEffect, useRef } from "react";
import { tr } from "@pictureshow/core";
import { spatialKey } from "./navigation";
import { Icon } from "./icons";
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
    const ref = useRef<HTMLDialogElement>(null),
        outside = useRef(false);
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
            onPointerDown={(e) => {
                if (e.target !== e.currentTarget) return;
                const own = e.currentTarget.getBoundingClientRect();
                outside.current =
                    e.clientX < own.left ||
                    e.clientX > own.right ||
                    e.clientY < own.top ||
                    e.clientY > own.bottom;
            }}
            onClick={(e) => {
                if (e.target === e.currentTarget && outside.current) close();
            }}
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
                        aria-label={tr("Back")}
                        onClick={back}
                    >
                        <Icon name="back" />
                    </button>
                )}
                <h2>{title}</h2>
                <button
                    // Not shown: CSS class names.
                    className="sheet-close sheet-done"
                    aria-label={tr("Done")}
                    title={tr("Close")}
                    onClick={close}
                >
                    <Icon name="close" />
                </button>
            </div>
            {children}
        </dialog>
    );
}
