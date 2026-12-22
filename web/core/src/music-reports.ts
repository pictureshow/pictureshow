/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type MusicViewing = {
    entry: string;
    media: string;
    serial: string;
    started: boolean;
};

export type MusicReportEffect = {
    report: string;
    media: string;
    serial: string;
    ticks: string;
    paused: boolean;
    failed: boolean;
};

export type MusicReportState = {
    viewing: MusicViewing | null;
    serial: string;
    effects: MusicReportEffect[];
};

export type MusicReportEvent = {
    op: string;
    entry?: string | null;
    media?: string | null;
    ticks?: string | number;
    paused?: boolean;
    failed?: boolean;
    natural?: boolean;
    durationTicks?: string | number;
};

function toDecimal(value: string | number | bigint | undefined): string {
    return BigInt(value ?? 0).toString();
}

export function defaultMusicReportState(
    partial: Partial<MusicReportState> = {},
): MusicReportState {
    return {
        viewing: partial.viewing
            ? {
                  entry: partial.viewing.entry,
                  media: partial.viewing.media,
                  serial: toDecimal(partial.viewing.serial),
                  started: partial.viewing.started ?? false,
              }
            : null,
        serial: toDecimal(partial.serial),
        effects: [...(partial.effects ?? [])],
    };
}

export function reduceMusicReport(
    state: Partial<MusicReportState>,
    event: MusicReportEvent,
): MusicReportState {
    const s = { ...defaultMusicReportState(state), effects: [] as MusicReportEffect[] };
    const viewing = s.viewing;
    const ticks = toDecimal(event.ticks);
    const durationTicks = BigInt(event.durationTicks ?? 0);
    const close = (failed = false): MusicReportEffect[] => {
        if (!viewing?.started) return [];
        const at =
            event.natural && durationTicks > 0n
                ? durationTicks.toString()
                : ticks;
        return [
            {
                report: "stopped",
                media: viewing.media,
                serial: viewing.serial,
                ticks: at,
                paused: false,
                failed,
            },
        ];
    };
    switch (event.op) {
        case "load": {
            const entry = event.entry;
            const media = event.media;
            if (entry == null || media == null) return s;
            if (viewing?.entry === entry && !viewing.started) return s;
            const serial = (BigInt(s.serial) + 1n).toString();
            return {
                viewing: { entry, media, serial, started: false },
                serial,
                effects: close(),
            };
        }
        case "playing":
            if (viewing === null) return s;
            if (!viewing.started) {
                return {
                    ...s,
                    viewing: { ...viewing, started: true },
                    effects: [
                        {
                            report: "start",
                            media: viewing.media,
                            serial: viewing.serial,
                            ticks,
                            paused: false,
                            failed: false,
                        },
                    ],
                };
            }
            return {
                ...s,
                effects: [
                    {
                        report: "progress",
                        media: viewing.media,
                        serial: viewing.serial,
                        ticks,
                        paused: Boolean(event.paused),
                        failed: false,
                    },
                ],
            };
        case "progress":
            if (!viewing?.started) return s;
            return {
                ...s,
                effects: [
                    {
                        report: "progress",
                        media: viewing.media,
                        serial: viewing.serial,
                        ticks,
                        paused: Boolean(event.paused),
                        failed: false,
                    },
                ],
            };
        case "ended":
        case "stop":
            return {
                ...s,
                viewing: null,
                effects: close(Boolean(event.failed)),
            };
        default:
            throw new Error(`Unknown music report operation: ${event.op}`);
    }
}
