/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export const focusable =
    'button:not([disabled]),input:not([disabled]),select:not([disabled]),a[href],[tabindex="0"]';
/**
 * On a closed list Up and Down move on, as on TV, instead of changing or opening it. Only where the
 * browser can say whether the list is open.
 */
const CLOSABLE = globalThis.CSS?.supports?.("selector(select:open)") ?? false;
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
    const choosing = active?.matches("select") && CLOSABLE;
    // An open list has the keys to itself.
    if (choosing && active!.matches(":open")) return;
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
        // Above the first row: what can be done with the title it shows.
        const above =
                step === "top"
                    ? document.querySelector<HTMLElement>(
                          ".home-page .hero-actions button",
                      )
                    : null,
            root =
                step === "start"
                    ? "home"
                    : step === "top" && !above
                      ? "search"
                      : null;
        const target =
            above ??
            (root
                ? sideRail
                    ? rail.querySelector<HTMLElement>(`[data-root="${root}"]`)
                    : null
                : step === "bottom"
                  ? null
                  : (step as HTMLElement | null));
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
    if (e.key === "ArrowDown" && active?.closest(".home-page .hero-actions")) {
        const first = document.querySelector<HTMLElement>(
            '.home-page .catalog-shelf .catalog-card[tabindex="0"]',
        );
        if (first) {
            e.preventDefault();
            first.focus();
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
    // A remote has no other way to open a list.
    if (choosing && e.key === "Enter") {
        e.preventDefault();
        try {
            (active as HTMLSelectElement).showPicker();
        } catch {
            /* The browser wants a real key press; Space still opens it. */
        }
        return;
    }
    if (
        !e.key.startsWith("Arrow") ||
        active?.matches("textarea") ||
        (active?.matches("video,input[type=range]") &&
            (e.key === "ArrowLeft" || e.key === "ArrowRight")) ||
        (active?.matches("select") &&
            !choosing &&
            (e.key === "ArrowUp" || e.key === "ArrowDown")) ||
        (active?.matches(
            "input:not([type=range],[type=checkbox],[type=radio])",
        ) &&
            (e.key === "ArrowLeft" || e.key === "ArrowRight"))
    )
        return;
    const nodes = [...scope.querySelectorAll<HTMLElement>(focusable)].filter(
        (n) =>
            n.getClientRects().length &&
            !n.closest("[inert]") &&
            // Tab reaches a card's More; arrows go from card to card.
            !n.matches(".card-more, .card-play") &&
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
    // A list of settings goes line by line, whatever side of the line its control is on.
    const lines = active.closest<HTMLElement>("[data-lines]");
    if (lines && (e.key === "ArrowDown" || e.key === "ArrowUp")) {
        const inside = nodes.filter((n) => lines.contains(n)),
            at = inside.indexOf(active),
            top = active.getBoundingClientRect(),
            onAnotherLine = (n: HTMLElement) => {
                const t = n.getBoundingClientRect();
                return e.key === "ArrowDown"
                    ? t.top >= top.bottom - 4
                    : t.bottom <= top.top + 4;
            },
            next =
                e.key === "ArrowDown"
                    ? inside.slice(at + 1).find(onAnotherLine)
                    : inside.slice(0, at).reverse().find(onAnotherLine);
        if (next) {
            e.preventDefault();
            next.focus();
            next.scrollIntoView({ block: "nearest", inline: "nearest" });
            return;
        }
    }
    const r = active.getBoundingClientRect(),
        x = r.x + r.width / 2,
        y = r.y + r.height / 2;
    // What Play will open is the row under every button of a title, however far along the row the key is pressed.
    const actions = active.closest(".catalog-detail-actions"),
        choice = actions && document.querySelector<HTMLElement>(".play-choice");
    const below = (n: HTMLElement) =>
        n.getBoundingClientRect().top >= r.bottom - 4;
    if (
        e.key === "ArrowDown" &&
        choice &&
        below(choice) &&
        !nodes.some((n) => n !== choice && actions.contains(n) && below(n))
    ) {
        e.preventDefault();
        choice.focus();
        choice.scrollIntoView({ block: "nearest", inline: "nearest" });
        return;
    }
    const horizontal = e.key === "ArrowLeft" || e.key === "ArrowRight",
        sign = e.key === "ArrowLeft" || e.key === "ArrowUp" ? -1 : 1;
    const beside = (n: HTMLElement) => {
        const t = n.getBoundingClientRect();
        return t.top < r.bottom && t.bottom > r.top;
    };
    const candidates = nodes
        .filter(
            (n) =>
                n !== active &&
                (!lines || !horizontal || !lines.contains(n) || beside(n)),
        )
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
