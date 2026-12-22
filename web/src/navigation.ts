/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export const focusable =
    'button:not([disabled]),input:not([disabled]),select:not([disabled]),a[href],[tabindex="0"]';
let railOpener: HTMLElement | null = null;
/** Where an arrow goes on Home, as on TV: along a row, and between rows to the card each
 *  row was left on (its tab stop). The row's heading link sits after its last card. */
function homeStep(
    key: string,
    from: HTMLElement,
    shelf: HTMLElement,
): HTMLElement | "start" | "top" | "bottom" | null {
    const cards = [...shelf.querySelectorAll<HTMLElement>(".catalog-card")],
        index = cards.indexOf(from),
        stop = (s?: Element) =>
            s?.querySelector<HTMLElement>('.catalog-card[tabindex="0"]') ??
            null;
    if (key === "ArrowLeft") return index > 0 ? cards[index - 1] : "start";
    if (key === "ArrowRight")
        return index < 0
            ? stop(shelf)
            : (cards[index + 1] ??
                  shelf.querySelector<HTMLElement>(".home-row-link"));
    if (key === "ArrowDown" && index < 0) return stop(shelf);
    const shelves = [...document.querySelectorAll(".home-page .catalog-shelf")];
    const at = shelves.indexOf(shelf);
    return key === "ArrowDown"
        ? (stop(shelves[at + 1]) ?? "bottom")
        : (stop(shelves[at - 1]) ?? "top");
}
export function spatialKey(e: KeyboardEvent, back: () => void) {
    const active = document.activeElement as HTMLElement | null;
    const editing = active?.matches("input,textarea,select");
    const scope =
        active?.closest("dialog[open]") ??
        document.querySelector("dialog[open]") ??
        document;
    const rail = document.querySelector<HTMLElement>(".root-navigation");
    const sideRail =
        rail &&
        rail.getClientRects().length &&
        rail.clientHeight > rail.clientWidth;
    const inRail = !!rail?.contains(active);
    const backKey = e.key === "Escape" || e.key === "Backspace";
    const shelf =
        scope === document
            ? active?.closest<HTMLElement>(".home-page .catalog-shelf")
            : null;
    if (
        shelf &&
        active?.matches(".catalog-card, .home-row-link") &&
        e.key.startsWith("Arrow")
    ) {
        const dir = getComputedStyle(shelf).direction;
        const key =
            dir !== "rtl"
                ? e.key
                : e.key === "ArrowRight"
                  ? "ArrowLeft"
                  : e.key === "ArrowLeft"
                    ? "ArrowRight"
                    : e.key;
        const step = homeStep(key, active, shelf);
        if (step === null && key === "ArrowRight") {
            const edit = document.querySelector<HTMLElement>(".edit-home");
            if (edit) {
                e.preventDefault();
                edit.focus();
                return;
            }
        }
        const root =
            step === "start" ? "home" : step === "top" ? "search" : null;
        const target = root
            ? sideRail
                ? rail.querySelector<HTMLElement>(`[data-root="${root}"]`)
                : null
            : step === "bottom"
              ? null
              : (step as HTMLElement | null);
        if (target && root) railOpener = active;
        // The first row's Up and the last row's Down have the rest of the page beyond them.
        if (target || (step !== "top" && step !== "bottom")) {
            e.preventDefault();
            target?.focus();
            if (!root)
                target?.scrollIntoView({ block: "nearest", inline: "nearest" });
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
    const nodes = [...scope.querySelectorAll<HTMLElement>(focusable)].filter(
        (n) =>
            n.getClientRects().length &&
            !n.closest("[inert]") &&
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
