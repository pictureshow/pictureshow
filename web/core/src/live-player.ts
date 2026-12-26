/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    browserProfile,
    ClientError,
    mediaUrl,
    type Decision,
    type Jellyfin,
    type Probe,
    type Source,
} from "./index";
import { tr } from "./words";
type LiveSource = Source & {
    RequiresOpening?: boolean;
    RequiresClosing?: boolean;
    OpenToken?: string;
    DirectStreamUrl?: string;
    SupportsTranscoding?: boolean;
};
export type LiveWindow = {
    offsetMs: number;
    durationMs: number;
    defaultPositionMs: number;
    seekable: boolean;
};
export function livePosition(
    w: LiveWindow,
    position: number,
    paused: number | null,
) {
    const canTimeShift = w.seekable && w.durationMs > 0,
        inside = position >= 0 && position <= w.durationMs;
    const expired =
        paused !== null &&
        canTimeShift &&
        (paused < w.offsetMs || paused - w.offsetMs > w.durationMs);
    const goLiveMs =
        w.durationMs > 0 &&
        w.defaultPositionMs >= 0 &&
        w.defaultPositionMs <= w.durationMs
            ? w.defaultPositionMs
            : null;
    const behindLiveMs =
        goLiveMs !== null && inside ? Math.max(0, goLiveMs - position) : null;
    return {
        canTimeShift,
        contains: canTimeShift && inside,
        expired,
        goLiveMs,
        behindLiveMs,
        atLiveEdge: !expired && behindLiveMs !== null && behindLiveMs <= 2000,
    };
}
const busy = () =>
    tr("The server could not tune this channel. The tuner may be busy.");
async function closeTuner(client: Jellyfin, id: string) {
    try {
        await client.request(
            "LiveStreams/Close?liveStreamId=" + encodeURIComponent(id),
            undefined,
            "POST",
        );
    } catch (e) {
        if (!(e instanceof ClientError && e.kind === "NOT_FOUND")) throw e;
    }
}
/** What the viewer asked for on top of the channel; a server that makes the stream has to be told before it begins. */
export type LiveChoice = { audio?: number; subtitle?: number; bitrate?: number };
export async function tuneChannel(
    client: Jellyfin,
    id: string,
    probe: Probe,
    { audio, subtitle, bitrate = 200_000_000 }: LiveChoice = {},
) {
    const options = {
        UserId: client.account!.user.Id,
        // A subtitle of a running broadcast is no file of its own: it comes in the picture.
        // Not shown: how subtitles are asked for.
        DeviceProfile: browserProfile(probe, bitrate, undefined, "Always"),
        MaxStreamingBitrate: bitrate,
        ...(audio !== undefined && { AudioStreamIndex: audio }),
        ...(subtitle !== undefined && { SubtitleStreamIndex: subtitle }),
        EnableDirectPlay: false,
        EnableDirectStream: true,
        EnableTranscoding: true,
        MaxAudioChannels: 2,
    };
    const response = await client.request<{
        PlaySessionId?: string;
        MediaSources?: LiveSource[];
        ErrorCode?: string;
    }>("Items/" + encodeURIComponent(id) + "/PlaybackInfo", {
        ...options,
        AutoOpenLiveStream: false,
    });
    if (response.ErrorCode)
        throw new Error(
            busy(),
        );
    let source = response.MediaSources?.find(
        (s) => s.RequiresOpening || s.TranscodingUrl || s.DirectStreamUrl,
    );
    if (!source)
        throw new Error(
            tr("The server did not offer a playable live source."),
        );
    let owned: string | undefined;
    if (source.RequiresOpening) {
        if (!source.OpenToken)
            throw new Error(
                tr("The tuner did not provide an open token. Refresh channels."),
            );
        const opened = await client.request<{ MediaSource?: LiveSource }>(
            "LiveStreams/Open",
            {
                ...options,
                ItemId: id,
                OpenToken: source.OpenToken,
                PlaySessionId: response.PlaySessionId,
                StartTimeTicks: 0,
            },
        ).catch((e) => {
            // It doesn't say why. The channel itself was offered a moment ago.
            if (e instanceof ClientError && e.kind === "SERVER")
                throw new Error(busy());
            throw e;
        });
        source = opened.MediaSource;
        if (!source)
            throw new Error(
                tr("The tuner opened without returning a source."),
            );
        if (source.RequiresClosing !== false) owned = source.LiveStreamId;
    }
    try {
        // Jellyfin fetches M3U feeds with the provider's User-Agent. The
        // browser only requests Jellyfin's negotiated HLS master and segments.
        const pathPart = source.TranscodingUrl?.split("?")[0].toLowerCase();
        const master = pathPart?.match(/^\/videos\/([a-z0-9-]+)\/master\.m3u8$/);
        const generatedMaster = master?.[1].replaceAll("-", "") === id.toLowerCase().replaceAll("-", "");
        const supplied = Object.keys(source.RequiredHttpHeaders ?? {}).map(name => name.toLowerCase());
        if (supplied.some(name => !["authorization", "x-emby-token", "apikey", "api_key"].includes(name)
            && !(generatedMaster && name === "user-agent")))
            throw new Error(
                tr(
                    "This live source requires headers the browser player cannot send.",
                ),
            );
        const path = source.TranscodingUrl || source.DirectStreamUrl;
        if (!path)
            throw new Error(
                tr("The tuner did not return a browser stream URL."),
            );
        const decision: Decision = {
            itemId: id,
            source,
            playSessionId: response.PlaySessionId,
            // Not shown: playback decision method id.
            method: source.TranscodingUrl ? "Transcode" : "DirectStream",
            url: mediaUrl(client.account!, path),
        };
        return {
            decision,
            release: async () => {
                try {
                    await client.stopEncoding(decision);
                } finally {
                    if (owned) await closeTuner(client, owned);
                }
            },
        };
    } catch (e) {
        if (owned) await closeTuner(client, owned);
        throw e;
    }
}
