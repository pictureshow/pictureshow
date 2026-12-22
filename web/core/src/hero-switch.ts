/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { heroArt, type ArtRef, type PresentationItem } from "./catalog-presentation";

export const HERO_SETTLE_MILLIS = 150;
export const HERO_ART_BUDGET_MILLIS = 600;

function artKey(ref: ArtRef): string {
    return `${ref.itemId}\0${ref.type}\0${ref.tag}`;
}

export function heroArtRefs(item: PresentationItem): ArtRef[] {
    const art = heroArt(item);
    return [art.backdrop, art.logo].filter((r): r is ArtRef => r !== null);
}

export class HeroSwitch {
    readonly shown: PresentationItem | null;
    readonly pending: PresentationItem | null;
    readonly pendingSinceMillis: number;
    readonly settled: ReadonlySet<string>;
    readonly settleMillis: number;
    readonly budgetMillis: number;

    constructor(init?: {
        shown?: PresentationItem | null;
        pending?: PresentationItem | null;
        pendingSinceMillis?: number;
        settled?: ReadonlySet<string>;
        settleMillis?: number;
        budgetMillis?: number;
    }) {
        this.shown = init?.shown ?? null;
        this.pending = init?.pending ?? null;
        this.pendingSinceMillis = init?.pendingSinceMillis ?? 0;
        this.settled = init?.settled ?? new Set<string>();
        this.settleMillis = init?.settleMillis ?? HERO_SETTLE_MILLIS;
        this.budgetMillis = init?.budgetMillis ?? HERO_ART_BUDGET_MILLIS;
    }

    private copy(patch: Partial<{
        shown: PresentationItem | null;
        pending: PresentationItem | null;
        pendingSinceMillis: number;
        settled: ReadonlySet<string>;
    }>): HeroSwitch {
        return new HeroSwitch({
            shown: patch.shown !== undefined ? patch.shown : this.shown,
            pending: patch.pending !== undefined ? patch.pending : this.pending,
            pendingSinceMillis:
                patch.pendingSinceMillis !== undefined
                    ? patch.pendingSinceMillis
                    : this.pendingSinceMillis,
            settled: patch.settled !== undefined ? patch.settled : this.settled,
            settleMillis: this.settleMillis,
            budgetMillis: this.budgetMillis,
        });
    }

    focus(item: PresentationItem, nowMillis: number): HeroSwitch {
        if (this.pending === null && this.shown === null) {
            return this.copy({ shown: item });
        }
        if (this.shown !== null && item.Id === this.shown.Id) {
            return this.copy({
                shown: item,
                pending: null,
                pendingSinceMillis: 0,
                settled: new Set(),
            });
        }
        if (this.pending !== null && item.Id === this.pending.Id) {
            return this.copy({ pending: item }).tick(nowMillis);
        }
        return this.copy({
            pending: item,
            pendingSinceMillis: nowMillis,
            settled: new Set(),
        }).tick(nowMillis);
    }

    artSettled(ref: ArtRef, nowMillis: number): HeroSwitch {
        if (this.pending === null) return this.tick(nowMillis);
        const key = artKey(ref);
        if (!heroArtRefs(this.pending).some((r) => artKey(r) === key)) {
            return this.tick(nowMillis);
        }
        const nextSettled = new Set(this.settled);
        nextSettled.add(key);
        return this.copy({ settled: nextSettled }).tick(nowMillis);
    }

    tick(nowMillis: number): HeroSwitch {
        if (this.pending === null) return this;
        const refs = heroArtRefs(this.pending);
        const artIn = refs.every((r) => this.settled.has(artKey(r)));
        const switched = artIn
            ? nowMillis >= this.pendingSinceMillis + this.settleMillis
            : nowMillis >= this.pendingSinceMillis + this.budgetMillis;
        return switched
            ? this.copy({
                  shown: this.pending,
                  pending: null,
                  pendingSinceMillis: 0,
                  settled: new Set(),
              })
            : this;
    }

    wantedArt(nowMillis: number): ArtRef[] {
        if (this.pending === null) return [];
        if (nowMillis < this.pendingSinceMillis + this.settleMillis) return [];
        return heroArtRefs(this.pending).filter((r) => !this.settled.has(artKey(r)));
    }

    nextWakeMillis(nowMillis: number): number | null {
        if (this.pending === null) return null;
        return nowMillis < this.pendingSinceMillis + this.settleMillis
            ? this.pendingSinceMillis + this.settleMillis
            : this.pendingSinceMillis + this.budgetMillis;
    }
}
