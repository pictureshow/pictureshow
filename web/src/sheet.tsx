/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useLayoutEffect, useRef } from "react";
import { spatialKey } from "./navigation";
import { Icon } from "./icons";
import "./sheet.css";
export function Sheet({
    title,
    close,
    children,
}: {
    title: string;
    close: () => void;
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
                close();
            }}
            onKeyDown={(e) => {
                e.stopPropagation();
                if (!e.defaultPrevented) spatialKey(e.nativeEvent, close);
            }}
        >
            <div className="sheet-top">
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
