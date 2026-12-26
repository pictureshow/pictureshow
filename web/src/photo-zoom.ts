/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// CAT-44: a photo looked at closely. Whole, a finger turns the page; closer, it moves the photo.
import { useEffect, useRef, useState, type RefObject } from "react";

const TWICE = 2.5,
    MOST = 6,
    /** Two taps this close in time and place are one gesture. */
    TWICE_MS = 300,
    TAP_PX = 12,
    TURN_PX = 45;
type Point = { x: number; y: number };

/** `photo` is moved within `stage`; `turn` goes to the next (true) or the one before. True while it is closer. */
export function usePhotoZoom(
    stage: RefObject<HTMLElement | null>,
    photo: RefObject<HTMLElement | null>,
    id: string,
    turn: (forward: boolean) => void,
) {
    const [closer, setCloser] = useState(false),
        turning = useRef(turn);
    turning.current = turn;
    useEffect(() => {
        const area = stage.current,
            moved = photo.current;
        if (!area || !moved) return;
        let scale = 1,
            at: Point = { x: 0, y: 0 },
            /** Since the first finger came down: where, whether it wandered, whether a second joined. */
            first: (Point & { still: boolean; alone: boolean }) | undefined,
            tap: (Point & { when: number }) | undefined;
        const fingers = new Map<number, Point>(),
            clamp = (v: number, most: number) =>
                Math.min(most, Math.max(-most, v)),
            middle = (p: Point) => {
                const box = area.getBoundingClientRect();
                return {
                    x: p.x - box.left - box.width / 2,
                    y: p.y - box.top - box.height / 2,
                };
            };
        function draw(smooth = false) {
            const img = moved!.querySelector("img"),
                wide = area!.clientWidth,
                high = area!.clientHeight,
                fit = img?.naturalWidth
                    ? Math.min(
                          wide / img.naturalWidth,
                          high / img.naturalHeight,
                      )
                    : 0,
                w = fit ? img!.naturalWidth * fit : wide,
                h = fit ? img!.naturalHeight * fit : high;
            at = {
                x: clamp(at.x, Math.max(0, (w * scale - wide) / 2)),
                y: clamp(at.y, Math.max(0, (h * scale - high) / 2)),
            };
            moved!.style.transition = smooth ? "transform 0.2s" : "none";
            moved!.style.transform =
                scale === 1
                    ? ""
                    : `translate(${at.x}px, ${at.y}px) scale(${scale})`;
            setCloser(scale > 1);
        }
        /** What is under `p` stays under it. */
        function zoom(to: number, p: Point, smooth = false) {
            const next = Math.min(MOST, Math.max(1, to)),
                by = next / scale;
            at = { x: p.x - (p.x - at.x) * by, y: p.y - (p.y - at.y) * by };
            scale = next < 1.02 ? 1 : next;
            draw(smooth);
        }
        const spread = () => {
            const [a, b] = [...fingers.values()];
            return {
                far: Math.hypot(a.x - b.x, a.y - b.y),
                mid: middle({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 }),
            };
        };
        const down = (e: PointerEvent) => {
            if (e.button !== 0 || fingers.size > 1) return;
            e.preventDefault();
            area.setPointerCapture(e.pointerId);
            fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
            if (fingers.size === 1)
                first = {
                    x: e.clientX,
                    y: e.clientY,
                    still: true,
                    alone: true,
                };
            else if (first) first.alone = first.still = false;
        };
        const move = (e: PointerEvent) => {
            const was = fingers.get(e.pointerId);
            if (!was || !first) return;
            const before = fingers.size === 2 ? spread() : undefined;
            fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
            if (Math.hypot(e.clientX - first.x, e.clientY - first.y) > TAP_PX)
                first.still = false;
            if (before) {
                const now = spread();
                at = {
                    x: at.x + now.mid.x - before.mid.x,
                    y: at.y + now.mid.y - before.mid.y,
                };
                zoom((scale * now.far) / Math.max(1, before.far), now.mid);
            } else if (scale > 1) {
                at = {
                    x: at.x + e.clientX - was.x,
                    y: at.y + e.clientY - was.y,
                };
                draw();
            }
        };
        const up = (e: PointerEvent) => {
            if (!fingers.delete(e.pointerId) || fingers.size || !first) return;
            const { x, y, still, alone } = first,
                along = e.clientX - x;
            first = undefined;
            if (e.type === "pointercancel") return;
            if (still) {
                const near =
                    tap &&
                    e.timeStamp - tap.when < TWICE_MS &&
                    Math.hypot(e.clientX - tap.x, e.clientY - tap.y) <
                        3 * TAP_PX;
                tap = near
                    ? undefined
                    : { x: e.clientX, y: e.clientY, when: e.timeStamp };
                if (near)
                    zoom(
                        scale > 1 ? 1 : TWICE,
                        middle({ x: e.clientX, y: e.clientY }),
                        true,
                    );
            } else if (
                alone &&
                scale === 1 &&
                e.pointerType !== "mouse" &&
                Math.abs(along) > TURN_PX &&
                Math.abs(along) > Math.abs(e.clientY - y)
            )
                turning.current(along < 0);
        };
        // A trackpad's pinch comes as a wheel with Ctrl; a mouse has only its wheel.
        const wheel = (e: WheelEvent) => {
            e.preventDefault();
            zoom(
                scale * Math.exp(-e.deltaY / (e.ctrlKey ? 100 : 400)),
                middle({ x: e.clientX, y: e.clientY }),
            );
        };
        const again = () => {
            scale = 1;
            at = { x: 0, y: 0 };
            draw();
        };
        again();
        area.addEventListener("pointerdown", down);
        area.addEventListener("pointermove", move);
        area.addEventListener("pointerup", up);
        area.addEventListener("pointercancel", up);
        area.addEventListener("wheel", wheel, { passive: false });
        window.addEventListener("resize", again);
        return () => {
            area.removeEventListener("pointerdown", down);
            area.removeEventListener("pointermove", move);
            area.removeEventListener("pointerup", up);
            area.removeEventListener("pointercancel", up);
            area.removeEventListener("wheel", wheel);
            window.removeEventListener("resize", again);
        };
    }, [id]);
    return closer;
}
