/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { PictureBand } from "../core/src/picture-band";
import { fastOutSlowIn, lumaFrame, PictureZoomState } from "./picture-zoom";

const band = new PictureBand(0.34, 0.66);

describe("PictureZoomState (PLAY-63)", () => {
    it("offers no control until a band is found", () => {
        const zoom = new PictureZoomState();
        zoom.restart(9 / 16);
        expect(zoom.offered).toBe(false);
        expect(zoom.zoomed).toBe(false);
        zoom.decide(null);
        expect(zoom.offered).toBe(false);
        zoom.decide(band);
        expect(zoom.offered).toBe(true);
        expect(zoom.zoomed).toBe(true);
    });
    it("keeps the band after the watch lets go, so the control can zoom back in", () => {
        const zoom = new PictureZoomState();
        zoom.restart(9 / 16);
        zoom.decide(band);
        zoom.decide(null);
        expect(zoom.zoomed).toBe(false);
        expect(zoom.offered).toBe(true);
    });
    it("holds the viewer's choice over the watch", () => {
        const zoom = new PictureZoomState();
        zoom.restart(9 / 16);
        zoom.decide(band);
        zoom.toggle();
        expect(zoom.chosen).toBe(false);
        expect(zoom.zoomed).toBe(false);
        zoom.decide(band);
        expect(zoom.zoomed).toBe(false);
        zoom.toggle();
        expect(zoom.zoomed).toBe(true);
        zoom.decide(null);
        expect(zoom.zoomed).toBe(true);
    });
    it("keeps the band and choice through a quality change, and starts over for a new shape", () => {
        const zoom = new PictureZoomState();
        zoom.restart(720 / 1280);
        zoom.decide(band);
        zoom.choose(true);
        const watch = zoom.watch;
        zoom.restart(718 / 1280); // 0.3% narrower: the same picture at another size
        expect(zoom.watch).toBe(watch);
        expect(zoom.band).toBe(band);
        expect(zoom.zoomed).toBe(true);
        zoom.restart(1080 / 1920 + 0.05);
        expect(zoom.watch).not.toBe(watch);
        expect(zoom.band).toBeNull();
        expect(zoom.offered).toBe(false);
    });
    it("clears the band where the path cannot zoom", () => {
        const zoom = new PictureZoomState();
        zoom.restart(9 / 16);
        zoom.decide(band);
        zoom.clear();
        expect(zoom.offered).toBe(false);
        expect(zoom.watch).toBeNull();
    });
});

describe("picture-zoom helpers", () => {
    it("turns RGBA into grey", () => {
        const frame = lumaFrame(2, 1, [255, 255, 255, 255, 0, 0, 0, 255]);
        expect(frame.get(0, 0)).toBe(255);
        expect(frame.get(1, 0)).toBe(0);
    });
    it("eases fast out, slow in", () => {
        expect(fastOutSlowIn(0)).toBe(0);
        expect(fastOutSlowIn(1)).toBe(1);
        expect(fastOutSlowIn(0.5)).toBeGreaterThan(0.7);
        expect(fastOutSlowIn(0.5)).toBeLessThan(0.85);
    });
});
