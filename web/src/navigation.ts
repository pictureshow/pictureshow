/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export const focusable =
    'button:not([disabled]),input:not([disabled]),select:not([disabled]),a[href],[tabindex="0"]';
let railOpener: HTMLElement | null = null;
export function spatialKey(e: KeyboardEvent, back: () => void) {
    const active = document.activeElement as HTMLElement | null;
    const editing = active?.matches("input,textarea,select");
    const scope = document.querySelector("dialog[open]") ?? document;
    const rail = document.querySelector<HTMLElement>(".root-navigation");
    const sideRail =
        rail &&
        rail.getClientRects().length &&
        rail.clientHeight > rail.clientWidth;
    const inRail = !!rail?.contains(active);
    const backKey = e.key === "Escape" || e.key === "Backspace";
    if (
        sideRail &&
        scope === document &&
        active &&
        !inRail &&
        active.matches(".home-page .catalog-card")
    ) {
        const shelf = active.closest(".catalog-shelf");
        const atLeft = shelf?.querySelector(".catalog-card") === active;
        const atTop =
            shelf === document.querySelector(".home-page .catalog-shelf");
        const target =
            e.key === "ArrowLeft" && atLeft
                ? "home"
                : e.key === "ArrowUp" && atTop
                  ? "search"
                  : null;
        if (target) {
            e.preventDefault();
            railOpener = active;
            rail.querySelector<HTMLElement>(
                '[data-root="' + target + '"]',
            )?.focus();
            return;
        }
    }
    if (
        sideRail &&
        inRail &&
        (e.key === "ArrowRight" || backKey) &&
        !document.querySelector("dialog[open]")
    ) {
        const main = document.getElementById("main");
        const target = railOpener?.isConnected
            ? railOpener
            : (main?.querySelector<HTMLElement>("[data-autofocus]") ?? main);
        if (target) {
            e.preventDefault();
            target.focus();
            target.scrollIntoView({ block: "nearest", inline: "nearest" });
        }
        return;
    }
    if (backKey && !editing) {
        e.preventDefault();
        back();
        return;
    }
    if (
        !e.key.startsWith("Arrow") ||
        active?.matches("textarea") ||
        (active?.matches("video,input[type=range]") &&
            (e.key === "ArrowLeft" || e.key === "ArrowRight")) ||
        (active?.matches("select") &&
            (e.key === "ArrowUp" || e.key === "ArrowDown")) ||
        (active?.matches("input:not([type=range])") &&
            (e.key === "ArrowLeft" || e.key === "ArrowRight"))
    )
        return;
    // In a scrolled Home row the rail can sit closer than the card before; only the
    // first card (handled above) leaves the row to the left.
    const row =
        e.key === "ArrowLeft"
            ? active?.closest<HTMLElement>(".home-page .catalog-cards")
            : null;
    const nodes = [...scope.querySelectorAll<HTMLElement>(focusable)].filter(
        (n) =>
            n.getClientRects().length &&
            !n.closest("[inert]") &&
            (!row || row.contains(n)) &&
            (!sideRail ||
                !["ArrowDown", "ArrowUp"].includes(e.key) ||
                !!rail.contains(n) === inRail),
    );
    if (!active || !nodes.includes(active)) {
        // From a page heading or <main> holding focus, the first control after it,
        // as Tab would go; from nowhere, the first control on the screen.
        const after =
            active && active !== document.body
                ? nodes.find(
                      (n) =>
                          active.compareDocumentPosition(n) &
                          Node.DOCUMENT_POSITION_FOLLOWING,
                  )
                : undefined;
        (after ?? nodes[0])?.focus();
        return;
    }
    const r = active.getBoundingClientRect(),
        x = r.x + r.width / 2,
        y = r.y + r.height / 2;
    const horizontal = e.key === "ArrowLeft" || e.key === "ArrowRight",
        sign = e.key === "ArrowLeft" || e.key === "ArrowUp" ? -1 : 1;
    const candidates = nodes
        .filter((n) => n !== active)
        .map((n) => {
            const t = n.getBoundingClientRect(),
                dx = t.x + t.width / 2 - x,
                dy = t.y + t.height / 2 - y;
            const along = horizontal ? dx : dy,
                cross = horizontal ? dy : dx;
            return {
                n,
                along: along * sign,
                cross: Math.abs(cross),
                score: Math.abs(along) + Math.abs(cross) * 3,
            };
        })
        .filter((t) => t.along > 2)
        .sort((a, b) => a.score - b.score);
    if (candidates[0]) {
        e.preventDefault();
        if (sideRail && !inRail && rail.contains(candidates[0].n))
            railOpener = active;
        candidates[0].n.focus();
        candidates[0].n.scrollIntoView({ block: "nearest", inline: "nearest" });
    }
}
