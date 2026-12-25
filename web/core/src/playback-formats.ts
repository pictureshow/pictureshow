/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
import { tr } from "./words";
// Shared PLAY-26 format wording. Browser UI still uses its own capability/output evidence.
export function sourceRange(range?: string, profile?: number): string {
    const dv =
        profile != null && profile >= 1 && profile <= 10
            ? tr("Dolby Vision profile {n}", { n: profile })
            : "Dolby Vision";
    // For translators: a Dolby Vision picture is stored as an ordinary HDR or SDR picture plus more: "HDR10 base layer".
    const base = (format: string) =>
        `${dv} · ` + tr("{format} base layer", { format });
    switch (range) {
        case "SDR": return "SDR";
        case "HDR10": return "HDR10";
        case "HDR10Plus": return "HDR10+";
        case "HLG": return "HLG";
        case "DOVI": return dv;
        case "DOVIWithHDR10": return base("HDR10");
        case "DOVIWithHLG": return base("HLG");
        case "DOVIWithSDR": return base("SDR");
        case "DOVIWithEL": return `${dv} · ` + tr("enhancement layer");
        case "DOVIWithHDR10Plus": return base("HDR10+");
        case "DOVIWithELHDR10Plus":
            return (
                `${dv} · ` +
                tr("{format} enhancement layer", { format: "HDR10+" })
            );
        case "DOVIInvalid": return tr("Dolby Vision (invalid metadata)");
        default: return tr("Not reported");
    }
}
export function transfer(value?: string | null): string {
    switch (value?.toLowerCase()) {
        case "pq": case "smpte2084": return "HDR (PQ)";
        case "hlg": case "arib-std-b67": return "HDR (HLG)";
        case "bt.1886": case "bt.709": case "srgb": case "gamma2.2": case "gamma2.4": return "SDR";
        case "linear": return tr("Linear light");
        default: return tr("Not reported");
    }
}
export function display(value: string | null | undefined, output: string): string {
    const received = transfer(value);
    if (received === "SDR") return tr("SDR video");
    if (!received.startsWith("HDR")) return tr("Not reported");
    switch (output) {
        case "HdrEdR": return tr("HDR active ({format})", { format: "EDR" });
        case "HdrScRgb": return tr("HDR active ({format})", { format: "scRGB" });
        // Not shown: HdrOutput identifier.
        case "Sdr": return tr("SDR display · mapped to SDR");
        case "HdrInactive": return tr("HDR display, HDR not active right now · mapped to SDR");
        case "WaylandPq": return tr("HDR sent to compositor (PQ / BT.2020) · display HDR not reported");
        default: return tr("Not reported");
    }
}
export function decoder(hwdec?: string | null): string {
    if (hwdec === "no") return tr("Software ({name})", { name: "mpv" });
    return hwdec && /^[a-zA-Z0-9_-]{1,40}$/.test(hwdec)
        ? tr("Hardware ({name})", { name: `mpv · ${hwdec}` })
        : tr("Not reported");
}

export function profile(value?: string | null): string {
    return value && /^[A-Za-z0-9_. ()-]{1,48}$/.test(value)
        ? value
        : tr("Not reported");
}
