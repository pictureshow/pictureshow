// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import PictureshowCore
import VideoToolbox

extension AppleVideo {
    private static let decoder = AppleVideo(hevc: VTIsHardwareDecodeSupported(kCMVideoCodecType_HEVC), av1: VTIsHardwareDecodeSupported(kCMVideoCodecType_AV1), hdr: true) {
        AVURLAsset.isPlayableExtendedMIMEType("video/mp4; codecs=\"\($0)\"")
    }
    /// The screen is asked each time: an Apple TV can move to another one.
    static var device: AppleVideo {
        #if DEBUG
        // A simulator names no HEVC decoder. PICTURESHOW_DECODES=all stands in for a current device on an HDR screen.
        if ProcessInfo.processInfo.environment["PICTURESHOW_DECODES"] == "all" {
            return AppleVideo(h264Level: 52, hevcLevel: 153, tenBit: true, cameraColor: true, hdr: true, dolbyVision: true)
        }
        #endif
        var video = decoder
        if !AVPlayer.eligibleForHDRPlayback { video.hdr = false; video.dolbyVision = false }
        return video
    }
}
