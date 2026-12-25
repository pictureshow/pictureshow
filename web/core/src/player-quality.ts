/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";
export const qualityChoices = [null, 120, 80, 40, 20, 10, 4, 3, 2, 1] as const;
export type QualityNetwork = "Home" | "Remote" | "Metered";
export type QualitySelection = {
    overrideMbps: number | null;
    estimatedBandwidth: number | null;
};
export const chooseQuality = (mbps: number | null): QualitySelection => ({
    overrideMbps: mbps,
    estimatedBandwidth: null,
});
export const qualityLabel = (mbps: number | null) =>
    // For translators: the video quality the app picks by itself.
    mbps == null ? tr("Auto") : tr("{n} Mbps", { n: mbps });
const bitrate = (bits: number) =>
    bits < 1000
        ? tr("<1 kbps")
        : bits % 1_000_000 === 0
          ? tr("{n} Mbps", { n: bits / 1_000_000 })
          : tr("{n} kbps", { n: Math.floor(bits / 1000) });
export const qualityContext = (
    network: QualityNetwork,
    configured: number,
) => {
    const rate = bitrate(configured);
    switch (network) {
        case "Home":
            // For translators: {rate} is a speed: "Up to 20 Mbps on your home network".
            return tr("Up to {rate} on your home network", { rate });
        case "Remote":
            return tr("Up to {rate} away from home", { rate });
        case "Metered":
            return tr("Up to {rate} on mobile data or a metered hotspot", {
                rate,
            });
    }
};
export function qualityNotice(
    override: number | null,
    active: number,
    configured: number,
    stream?: number | null,
) {
    return override === null &&
        active < configured &&
        stream != null &&
        stream > active
        ? tr(
              "Lowered to {rate} because the connection slowed. Choose Quality → Auto to try again.",
              { rate: bitrate(active) },
          )
        : null;
}
export function automaticQuality(
    estimate: number,
    stream: number | null | undefined,
    ceiling: number,
) {
    const budget = Math.floor(estimate / 5) * 4;
    const rung =
        qualityChoices.find((n) => n !== null && n * 1_000_000 <= budget) ?? 1;
    const cap =
        estimate <= 0 || estimate >= ceiling
            ? ceiling
            : Math.min(ceiling, rung * 1_000_000);
    const notice =
        stream != null && budget < stream
            ? qualityNotice(null, cap, ceiling, stream)
            : null;
    return { cap, reroute: notice !== null, notice };
}

export function streamBitrate(
    method: string,
    source: {
        Bitrate?: number | null;
        MediaStreams?: { Type: string; BitRate?: number }[];
    },
    url: string,
) {
    if (method !== "Transcode")
        return (source.Bitrate ?? 0) > 0 ? source.Bitrate! : null;
    let codec: string | undefined;
    try {
        for (const [key, value] of new URL(url).searchParams)
            if (key.toLowerCase() === "videocodec") codec = value.toLowerCase();
    } catch {
        return null;
    }
    const rate = source.MediaStreams?.find((s) => s.Type === "Video")?.BitRate;
    return codec === "copy" && rate != null && rate > 0 ? rate : null;
}
