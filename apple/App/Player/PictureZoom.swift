// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Combine
import OSLog
import PictureshowCore
import UIKit

private let log = Logger(subsystem: "app.pictureshow", category: "PictureZoom")

/// PLAY-63 for one viewing: the band the watch has found, and whether the picture is zoomed to it. The viewer's own
/// choice holds for the rest of the viewing; until then the watch decides. Same rules as Android's PictureZoomState.
struct PictureZoomState {
    /// The band found in the playing video, or nil. Kept after a zoom out, so the control can zoom back in.
    private(set) var band: PictureBand?
    /// Whether the watch currently wants the zoom.
    private(set) var automatic = false
    /// The viewer's choice for this viewing, once they make one.
    private(set) var chosen: Bool?
    private(set) var watch: PictureBandWatch?

    static let sameShape: Float = 0.02

    var zoomed: Bool { band != nil && (chosen ?? automatic) }
    /// A zoom control belongs in the controls only once a band has been seen.
    var offered: Bool { band != nil }

    mutating func decide(_ found: PictureBand?) {
        if let found { band = found }
        automatic = found != nil
    }

    mutating func choose(_ zoom: Bool) { chosen = zoom }
    mutating func toggle() { choose(!zoomed) }

    /// A new picture shape (a different video): start over. A quality change rounds the frame to new even sizes, which
    /// moves the aspect a little; that is the same picture, so the band and the viewer's choice stay.
    mutating func restart(frameAspect: Float) {
        if let current = watch?.frameAspect, abs(current - frameAspect) <= current * Self.sameShape { return }
        watch = PictureBandWatch(frameAspect: frameAspect)
        band = nil
        automatic = false
    }

    /// No zoom on this path (the server burns the subtitles into the frame): forget the band so no control shows.
    mutating func clear() {
        watch = nil
        band = nil
        automatic = false
    }
}

/// How long the picture takes to zoom in or out (PLAY-63, Android's 450 ms FastOutSlowIn).
let pictureZoomSeconds: TimeInterval = 0.45

/// Watches the playing item for a band (PLAY-63) and publishes what the video surface and controls need.
///
/// Sampling: an `AVPlayerItemVideoOutput` on each item gives the decoded frame; its luma plane is averaged down to a
/// 72-px-wide grey copy at the watch's pace, only while the viewing plays, and stops once the viewer chose or five
/// copies in a row failed (a protected stream, say).
@MainActor final class PictureZoomModel: ObservableObject {
    @Published private(set) var state = PictureZoomState()
    /// False where a zoom would cut subtitles off (the server burns them into the frame's bars).
    @Published private(set) var zoomable = true
    /// True while AVFoundation draws a subtitle track of the stream itself (chosen in AVKit's own Subtitles menu on
    /// Apple TV). It draws them inside the video layer, near the bottom of the whole frame, which a zoom pushes off
    /// screen; so while one shows, the picture stays whole and the control goes away. The band and choice are kept.
    @Published private(set) var systemSubtitles = false

    var zoomed: Bool { zoomable && !systemSubtitles && state.zoomed }
    var offered: Bool { zoomable && !systemSubtitles && state.offered }
    var band: PictureBand? { zoomable && !systemSubtitles ? state.band : nil }

    /// Read by the sampler: whether the viewing is playing right now.
    var isPlaying: () -> Bool = { false }
    /// Read by the sampler: the item's display size (pixel aspect applied), zero until known.
    var videoSize: () -> CGSize = { .zero }

    private var output: AVPlayerItemVideoOutput?
    private weak var item: AVPlayerItem?
    private var viewing: String?
    private var task: Task<Void, Never>?
    private var failures = 0
    private var legible: AVMediaSelectionGroup?
    private var selectionObserver: NSObjectProtocol?

    static let copyFailures = 5

    /// The viewer picked "Whole frame" or "Zoom to picture".
    func toggle() {
        mutate { $0.toggle() }
        log.info("chosen=\(self.state.zoomed, privacy: .public)")
    }

    /// Changes the state, publishing only when something a view reads moved (the sampler runs twice a second).
    private func mutate(_ change: (inout PictureZoomState) -> Void) {
        var next = state
        change(&next)
        if next.band != state.band || next.automatic != state.automatic || next.chosen != state.chosen || next.watch !== state.watch {
            state = next
        }
    }

    /// A viewing (`id`) opened `item`. A new viewing starts over; a reopened item of the same viewing (quality, audio or
    /// subtitle change, retry) keeps the band and the choice unless its shape changes by more than 2%.
    func attach(_ item: AVPlayerItem, viewing id: String) {
        if viewing != id {
            viewing = id
            state = PictureZoomState()
        }
        let output = AVPlayerItemVideoOutput(pixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
        ])
        item.add(output)
        self.output = output
        self.item = item
        failures = 0
        watchSystemSubtitles(item)
        start()
    }

    private func watchSystemSubtitles(_ item: AVPlayerItem) {
        if let selectionObserver { NotificationCenter.default.removeObserver(selectionObserver) }
        legible = nil
        systemSubtitles = false
        selectionObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.mediaSelectionDidChangeNotification, object: item, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.checkSystemSubtitles() }
        }
        Task { [weak self] in
            let group = try? await item.asset.loadMediaSelectionGroup(for: .legible)
            guard let self, self.item === item else { return }
            self.legible = group
            self.checkSystemSubtitles()
        }
    }

    private func checkSystemSubtitles() {
        guard let item, let legible else { return }
        let showing = item.currentMediaSelection.selectedMediaOption(in: legible) != nil
        if showing != systemSubtitles {
            systemSubtitles = showing
            log.info("system subtitles=\(showing, privacy: .public)")
        }
    }

    /// Whether this path may zoom. Turning it off forgets the band, so no control shows.
    func setZoomable(_ value: Bool) {
        guard value != zoomable else { return }
        zoomable = value
        if !value { mutate { $0.clear() } }
        start()
    }

    func stop() {
        task?.cancel()
        task = nil
        output = nil
        if let selectionObserver { NotificationCenter.default.removeObserver(selectionObserver) }
        selectionObserver = nil
    }

    private func start() {
        task?.cancel()
        task = nil
        guard zoomable, state.chosen == nil, output != nil else { return }
        task = Task { [weak self] in await self?.run() }
    }

    private func run() async {
        while !Task.isCancelled {
            let watch = state.watch
            let quick = watch == nil || (watch?.band == nil && (watch?.samples ?? 0) < PictureBandWatch.quickSamples)
            let wait = quick ? PictureBandWatch.sampleEveryMs : PictureBandWatch.sampleSettledMs
            try? await Task.sleep(for: .milliseconds(wait))
            // Once the viewer has chosen, the choice holds for this viewing, so there is nothing left to watch for.
            if Task.isCancelled || state.chosen != nil || !zoomable { return }
            let size = videoSize()
            guard size.width > 0, size.height > 0, let output, let item, item.status == .readyToPlay else { continue }
            let aspect = Float(size.width / size.height)
            mutate { $0.restart(frameAspect: aspect) }
            guard let watch = state.watch, watch.applies else { continue }
            guard isPlaying() else { continue }
            let rows = PictureBandRules.sampleHeight(frameAspect: aspect)
            let time = item.currentTime()
            let frame = await Task.detached(priority: .utility) {
                Self.copy(output, at: time, width: PictureBandRules.sampleWidth, height: rows)
            }.value
            if Task.isCancelled || state.chosen != nil { return }
            guard let frame else {
                failures += 1
                if failures >= Self.copyFailures {
                    log.info("copies failing; no zoom for this viewing")
                    return
                }
                continue
            }
            failures = 0
            let before = state.watch?.band
            let found = watch.offer(frame: frame)
            if found != before {
                log.info("band=\(found.map { "\($0.top)-\($0.bottom)" } ?? "none", privacy: .public) samples=\(watch.samples, privacy: .public) at=\(time.seconds, privacy: .public)")
            }
            if state.chosen == nil { mutate { $0.decide(found) } }
        }
    }

    /// The decoded frame at `time`, averaged down to `width` x `height` grey values (full-range luma).
    nonisolated static func copy(_ output: AVPlayerItemVideoOutput, at time: CMTime, width: Int, height: Int) -> LumaFrame? {
        guard let buffer = output.copyPixelBuffer(forItemTime: time, itemTimeForDisplay: nil) else { return nil }
        return luma(buffer, width: width, height: height)
    }

    /// Box-averages the first plane (luma for the bi-planar format asked for) to `width` x `height`.
    nonisolated static func luma(_ buffer: CVPixelBuffer, width: Int, height: Int) -> LumaFrame? {
        guard CVPixelBufferGetPlaneCount(buffer) >= 1 else { return nil }
        CVPixelBufferLockBaseAddress(buffer, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        let sourceWidth = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let sourceHeight = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        guard sourceWidth >= width, sourceHeight >= height,
              let base = CVPixelBufferGetBaseAddressOfPlane(buffer, 0)?.assumingMemoryBound(to: UInt8.self) else { return nil }
        // At most 8 x 8 source pixels per cell: a 4K frame costs the same as a 576-px one, and the watch only reads
        // whole rows of cells.
        let stepX = max(1, sourceWidth / (width * 8))
        let stepY = max(1, sourceHeight / (height * 8))
        var sums = [Int](repeating: 0, count: width * height)
        var counts = [Int](repeating: 0, count: width * height)
        for y in Swift.stride(from: 0, to: sourceHeight, by: stepY) {
            let row = (y * height / sourceHeight) * width
            let line = base + y * stride
            for x in Swift.stride(from: 0, to: sourceWidth, by: stepX) {
                let cell = row + x * width / sourceWidth
                sums[cell] += Int(line[x])
                counts[cell] += 1
            }
        }
        return LumaFrame(width: width, height: height, luma: zip(sums, counts).map { $0 / max(1, $1) })
    }
}

/// The part of the container the band covers when zoomed, for subtitles: they keep to the picture rather than the
/// whole frame, much of which is off screen. Nil when there is nothing to keep to.
func pictureZoomSubtitleArea(container: CGSize, videoSize: CGSize, band: PictureBand?) -> CGRect? {
    guard let band, container.width > 0, container.height > 0, videoSize.width > 0, videoSize.height > 0 else { return nil }
    let frame = pictureZoomFrame(containerWidth: Float(container.width), containerHeight: Float(container.height),
                                 frameWidth: Float(videoSize.width), frameHeight: Float(videoSize.height), band: band, progress: 1)
    let left = max(0, CGFloat(frame[0]))
    let right = min(container.width, CGFloat(frame[0] + frame[2]))
    let top = max(0, CGFloat(frame[1] + band.top * frame[3]))
    let bottom = min(container.height, CGFloat(frame[1] + band.bottom * frame[3]))
    guard right > left, bottom > top else { return nil }
    return CGRect(x: left, y: top, width: right - left, height: bottom - top)
}

/// The video layer inside a clipping box. Without a band it fills the box (aspect fit, as before PLAY-63); with one its
/// frame moves between the fitted picture and the band filling the box, 450 ms FastOutSlowIn. Sized, not scaled, so the
/// layer always draws the decoded frame at the size it is shown.
final class PictureZoomView: UIView {
    let playerView = PlayerLayerView()
    private var videoSize: CGSize = .zero
    private var band: PictureBand?
    private var zoomed = false
    private var animator: UIViewPropertyAnimator?

    var playerLayer: AVPlayerLayer { playerView.playerLayer }

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        backgroundColor = .black
        playerView.playerLayer.videoGravity = .resizeAspect
        playerView.backgroundColor = .black
        addSubview(playerView)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    func update(videoSize: CGSize, band: PictureBand?, zoomed: Bool) {
        let size = videoSize.width > 0 && videoSize.height > 0 ? videoSize : self.videoSize
        let wasZoomed = self.zoomed && self.band != nil
        let changedTarget = (zoomed && band != nil) != wasZoomed || band != self.band
        self.videoSize = size
        self.band = band
        self.zoomed = zoomed
        guard changedTarget, window != nil, bounds.width > 0 else { setNeedsLayout(); return }
        if animator == nil, !wasZoomed {
            // Start from the fitted picture, which looks the same as the full box, so the zoom keeps the frame's shape.
            UIView.performWithoutAnimation { playerView.frame = target(progress: 0) }
        }
        animator?.stopAnimation(true)
        let animator = UIViewPropertyAnimator(duration: pictureZoomSeconds, controlPoint1: CGPoint(x: 0.4, y: 0), controlPoint2: CGPoint(x: 0.2, y: 1)) {
            self.playerView.frame = self.target()
        }
        animator.addCompletion { [weak self] _ in self?.animator = nil }
        self.animator = animator
        animator.startAnimation()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // A rotation or resize moves the picture straight to where it belongs; a running zoom keeps going.
        if animator == nil { playerView.frame = target() }
    }

    private func target(progress: Float? = nil) -> CGRect {
        guard let band, videoSize.width > 0, videoSize.height > 0, bounds.width > 0, bounds.height > 0 else { return bounds }
        let frame = pictureZoomFrame(containerWidth: Float(bounds.width), containerHeight: Float(bounds.height),
                                     frameWidth: Float(videoSize.width), frameHeight: Float(videoSize.height),
                                     band: band, progress: progress ?? (zoomed ? 1 : 0))
        return CGRect(x: CGFloat(frame[0]), y: CGFloat(frame[1]), width: CGFloat(frame[2]), height: CGFloat(frame[3]))
    }

    final class PlayerLayerView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}
