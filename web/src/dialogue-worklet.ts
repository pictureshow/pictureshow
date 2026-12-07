/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    ceilingDbtp,
    compressorGainDb,
    tunings,
    type DialogueMode,
} from "../core/src/dialogue-boost";
declare const sampleRate: number;
declare class AudioWorkletProcessor {
    port: MessagePort;
}
declare function registerProcessor(
    name: string,
    processor: typeof AudioWorkletProcessor,
): void;
class DialogueProcessor extends AudioWorkletProcessor {
    private mode: DialogueMode = "Off";
    private envelope = 0;
    private attack = Math.exp(-1 / (sampleRate * 0.005));
    private release = Math.exp(-1 / (sampleRate * 0.18));
    private ceiling = 10 ** (ceilingDbtp / 20);
    constructor() {
        super();
        this.port.onmessage = (e) => {
            this.mode =
                e.data === "Dialogue" || e.data === "Night" ? e.data : "Off";
        };
    }
    process(inputs: Float32Array[][], outputs: Float32Array[][]) {
        const input = inputs[0],
            output = outputs[0];
        if (!input?.length || !output?.length) return true;
        const tuning = this.mode === "Off" ? null : tunings[this.mode];
        for (let frame = 0; frame < output[0].length; frame++) {
            let peak = 0;
            for (const ch of input) peak = Math.max(peak, Math.abs(ch[frame]));
            const alpha = peak > this.envelope ? this.attack : this.release;
            this.envelope = peak + (this.envelope - peak) * alpha;
            const gain = tuning
                ? Math.min(
                      10 **
                          ((compressorGainDb(
                              20 * Math.log10(this.envelope + 1e-9),
                              tuning,
                          ) +
                              tuning.makeupDb) /
                              20),
                      this.ceiling / (peak + 1e-9),
                  )
                : 1;
            for (let c = 0; c < output.length; c++)
                output[c][frame] = (input[c]?.[frame] ?? 0) * gain;
        }
        return true;
    }
}
registerProcessor("pictureshow-dialogue", DialogueProcessor);
