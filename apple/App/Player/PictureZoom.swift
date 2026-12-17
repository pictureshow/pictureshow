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

    /// A new picture shape: the old band would crop the wrong rows, so it goes until the watch finds the new one. The
    /// viewer's choice stays and applies to that band. A quality change rounds the frame to new even sizes, which moves
    /// the aspect a little; that is the same picture, so the band stays too.
    mutating func restart(frameAspect: Float) {
        if let current = watch?.frameAspect, abs(current - frameAspect) <= current * Self.sameShape { return }
        watch = PictureBandWatch(frameAspect: frameAspect)
        band = nil
        automatic = false
    }
}

/// How long the picture takes to zoom in or out (PLAY-63, Android's 450 ms FastOutSlowIn).
let pictureZoomSeconds: TimeInterval = 0.45

/// Watches the playing item for a band (PLAY-63) and publishes what the video surface and controls need.
///
/// Sampling: an `AVPlayerItemVideoOutput` gives the decoded frame; its luma plane is averaged down to a 72-px-wide grey
/// copy at the watch's pace. The output is on the item only while frames can still teach the watch something (a tall
/// frame, a path that may zoom, the picture on this screen, no band-and-choice yet), and copies run only while it plays.
/// Every input that changes that is an event here, so nothing polls while it can't be used.
@MainActor final class PictureZoomModel: ObservableObject {
    /// The band, the watch's wish and the viewer's choice. Internal so tests can put the model in a known state.
    @Published var state = PictureZoomState()
    /// False where a zoom would cut subtitles off (the server burns them into the frame's bars). A pause, not a reset:
    /// the band and the viewer's choice come back with the subtitles off.
    @Published private(set) var zoomable = true
    /// Whether AVFoundation draws (or may be drawing) a subtitle track of the stream itself, as Apple TV's own
    /// Subtitles menu makes it do: nil while the item's subtitle tracks are still unknown. AVFoundation draws them near
    /// the bottom of the whole frame, which a zoom pushes off screen, so the picture stays whole until this is false.
    @Published private(set) var legibleShowing: Bool? = false

    var systemSubtitles: Bool { legibleShowing != false }
    var zoomed: Bool { zoomable && !systemSubtitles && state.zoomed }
    var offered: Bool { zoomable && !systemSubtitles && state.offered }
    var band: PictureBand? { zoomable && !systemSubtitles ? state.band : nil }

    /// Whether the viewing is playing (set by the controller).
    var playing = false { didSet { if playing != oldValue { reconcile() } } }
    /// The picture is in the picture-in-picture window, which shows the whole frame.
    var pictureInPicture = false { didSet { if pictureInPicture != oldValue { reconcile() } } }
    /// The picture is on an AirPlay receiver, not this screen.
    var externalPlayback = false { didSet { if externalPlayback != oldValue { reconcile() } } }
    private var background = false

    private enum Legible { case unknown, absent, group(AVMediaSelectionGroup) }

    private var output: AVPlayerItemVideoOutput?
    private weak var outputItem: AVPlayerItem?
    private weak var item: AVPlayerItem?
    private var viewing: String?
    private var task: Task<Void, Never>?
    private var describeTask: Task<Void, Never>?
    private var legible = Legible.unknown
    /// The stream's closed-caption option while it is still the one AVFoundation picked on its own (see checkLegible).
    private var automaticCaption: AVMediaSelectionOption?
    private var transform = CGAffineTransform.identity
    private var failures = 0
    private var gaveUp = false
    private var closed = false
    private var observers: [NSObjectProtocol] = []
    private var itemObservers: [NSObjectProtocol] = []
    private var statusObservation: NSKeyValueObservation?

    static let copyFailures = 5

    /// For tests: settle the item's subtitle tracks as AVFoundation would report them.
    func legibleKnownForTests(showing: Bool) {
        legible = .absent
        legibleShowing = showing
        reconcile()
    }

    /// For tests: whether an output is on the item, and whether the copy loop runs.
    var hasOutput: Bool { output != nil }
    var sampling: Bool { task != nil }

    init() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.background = true; self?.reconcile() }
        })
        observers.append(center.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.background = false; self?.reconcile() }
        })
    }

    /// The viewer picked "Whole frame" or "Zoom to picture".
    func toggle() {
        state.toggle()
        log.info("chosen=\(self.state.zoomed, privacy: .public)")
        reconcile()
    }

    /// A viewing (`id`) opened `item`. A new viewing starts over; a reopened item of the same viewing (quality, audio or
    /// subtitle change, retry) keeps the band and the choice until its size says the shape changed by more than 2%.
    func attach(_ item: AVPlayerItem, viewing id: String) {
        guard !closed else { return }
        if viewing != id {
            viewing = id
            state = PictureZoomState()
        }
        detachItem()
        self.item = item
        failures = 0
        gaveUp = false
        transform = .identity
        legible = .unknown
        legibleShowing = nil
        automaticCaption = nil
        itemObservers.append(NotificationCenter.default.addObserver(forName: AVPlayerItem.mediaSelectionDidChangeNotification, object: item, queue: .main) { [weak self, weak item] _ in
            MainActor.assumeIsolated {
                guard let self, let item, self.item === item else { return }
                if case .unknown = self.legible { self.describe(item) } else { self.checkLegible() }
            }
        })
        statusObservation = item.observe(\.status, options: [.new]) { [weak self, weak item] observed, _ in
            let ready = observed.status == .readyToPlay
            Task { @MainActor in
                guard ready, let self, let item, self.item === item else { return }
                // A first try can fail before the stream is open; try again once it is.
                if case .unknown = self.legible { self.describe(item) }
                self.reconcile()
            }
        }
        describe(item)
        reconcile()
    }

    /// The item's display size changed: a new shape (more than 2% off) drops the band until the watch finds the new
    /// one; the viewer's choice stays and applies to it.
    func sizeChanged(_ size: CGSize, of item: AVPlayerItem) {
        guard item === self.item, size.width > 0, size.height > 0 else { return }
        state.restart(frameAspect: Float(size.width / size.height))
        reconcile()
    }

    /// Whether this path may zoom (false while the server burns subtitles in).
    func setZoomable(_ value: Bool) {
        guard value != zoomable else { return }
        zoomable = value
        reconcile()
    }

    /// The viewing ended: nothing may start again.
    func stop() {
        closed = true
        detachItem()
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
    }

    private func detachItem() {
        task?.cancel(); task = nil
        describeTask?.cancel(); describeTask = nil
        removeOutput()
        itemObservers.forEach(NotificationCenter.default.removeObserver)
        itemObservers = []
        statusObservation?.invalidate(); statusObservation = nil
        item = nil
    }

    private func removeOutput() {
        if let output, let outputItem { outputItem.remove(output) }
        output = nil
        outputItem = nil
    }

    /// Whether frames could still change anything on this screen.
    var wantsFrames: Bool {
        guard !closed, item != nil, zoomable, legibleShowing != true, !pictureInPicture, !externalPlayback, !background, !gaveUp,
              let watch = state.watch, watch.applies else { return false }
        // A band and a choice: the choice holds for the viewing, so there is nothing left to learn.
        return state.band == nil || state.chosen == nil
    }

    private func reconcile() {
        guard wantsFrames, let item else {
            task?.cancel(); task = nil
            removeOutput()
            return
        }
        if output == nil || outputItem !== item {
            removeOutput()
            let output = AVPlayerItemVideoOutput(pixelBufferAttributes: [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
            ])
            item.add(output)
            self.output = output
            outputItem = item
        }
        if playing {
            if task == nil {
                // Holds the model only for one sample at a time, so a model nobody owns lets the loop end.
                task = Task { [weak self] in
                    while !Task.isCancelled {
                        guard let wait = self?.nextWait else { return }
                        try? await Task.sleep(for: .milliseconds(wait))
                        guard !Task.isCancelled, let self else { return }
                        if await !self.sample() { return }
                    }
                }
            }
        } else {
            task?.cancel(); task = nil
        }
    }

    private var nextWait: Int64 {
        let watch = state.watch
        let quick = watch == nil || (watch?.band == nil && (watch?.samples ?? 0) < PictureBandWatch.quickSamples)
        return quick ? PictureBandWatch.sampleEveryMs : PictureBandWatch.sampleSettledMs
    }

    /// One copy for the watch. False ends the loop.
    private func sample() async -> Bool {
        guard wantsFrames, playing, let output, let item, item.status == .readyToPlay, let watch = state.watch else { return true }
        let time = output.itemTime(forHostTime: CACurrentMediaTime())
        // No new frame (an empty edit, a stall): nothing to learn now, and not a sign the stream can't be copied.
        guard output.hasNewPixelBuffer(forItemTime: time) else { return true }
        let rows = PictureBandRules.sampleHeight(frameAspect: watch.frameAspect)
        let transform = self.transform
        let frame = await Task.detached(priority: .utility) {
            Self.copy(output, at: time, width: PictureBandRules.sampleWidth, height: rows, transform: transform)
        }.value
        if Task.isCancelled { return false }
        // Paused, replaced or reshaped while copying: this frame no longer speaks for what is on screen.
        guard self.item === item, state.watch === watch, playing, wantsFrames else { return true }
        guard let frame else {
            failures += 1
            if failures >= Self.copyFailures {
                log.info("copies failing; no zoom for this item")
                gaveUp = true
                task = nil
                reconcile()
                return false
            }
            return true
        }
        failures = 0
        let before = watch.band
        let found = watch.offer(frame: frame)
        if found != before {
            log.info("band=\(found.map { "\($0.top)-\($0.bottom)" } ?? "none", privacy: .public) samples=\(watch.samples, privacy: .public) at=\(time.seconds, privacy: .public)")
        }
        // Once chosen, the watch only supplies a band (after a shape change); it never overrides the choice.
        if state.chosen == nil || state.band == nil {
            var next = state
            next.decide(found)
            if next.band != state.band || next.automatic != state.automatic { state = next }
        }
        reconcile()
        return true
    }

    /// Reads the item's subtitle group and display rotation; an unknown group is tried again when the item is ready and
    /// whenever its selection changes.
    private func describe(_ item: AVPlayerItem) {
        describeTask?.cancel()
        describeTask = Task { [weak self] in
            let asset = item.asset
            var found = Legible.unknown
            do {
                found = try await asset.loadMediaSelectionGroup(for: .legible).map(Legible.group) ?? .absent
            } catch {
                found = .unknown
            }
            var rotation = CGAffineTransform.identity
            if let track = try? await asset.loadTracks(withMediaType: .video).first,
               let preferred = try? await track.load(.preferredTransform) {
                rotation = preferred
            }
            guard !Task.isCancelled, let self, self.item === item else { return }
            self.transform = rotation
            self.legible = found
            if case .group(let group) = found, let first = item.currentMediaSelection.selectedMediaOption(in: group),
               first.mediaType == .closedCaption {
                self.automaticCaption = first
            }
            self.checkLegible()
        }
    }

    private func checkLegible() {
        let showing: Bool?
        switch legible {
        case .unknown: showing = nil
        case .absent: showing = false
        case .group(let group):
            if let item {
                let selected = item.currentMediaSelection.selectedMediaOption(in: group)
                // An HLS stream that doesn't rule out 608 captions (every Jellyfin conversion) lists a "CC" option, and
                // with the app not applying selection criteria AVFoundation selects it by itself (OBSERVED on the
                // iPhone simulator: option=CC type=clcp). Clips carry no 608 data, so nothing is drawn, and nobody chose
                // it; counting it would keep every converted stream from zooming. Once the selection moves (Apple TV's
                // player turns it off, the viewer turns captions on in its Subtitles menu), it counts like any other.
                log.debug("legible selected=\(selected?.displayName ?? "none", privacy: .public) automatic=\(self.automaticCaption?.displayName ?? "none", privacy: .public)")
                if selected != automaticCaption { automaticCaption = nil }
                showing = selected != nil && selected != automaticCaption
            } else {
                showing = nil
            }
        }
        if showing != legibleShowing {
            legibleShowing = showing
            var detail = ""
            if case .group(let group) = legible, let option = item?.currentMediaSelection.selectedMediaOption(in: group) {
                detail = " option=\(option.displayName) type=\(option.mediaType.rawValue) forcedOnly=\(option.hasMediaCharacteristic(.containsOnlyForcedSubtitles)) of=\(group.options.count)"
            }
            log.info("system subtitles=\(showing.map(String.init) ?? "unknown", privacy: .public)\(detail, privacy: .public)")
        }
        reconcile()
    }

    /// The decoded frame at `time`, as the viewer sees it, averaged down to `width` x `height` grey values.
    nonisolated static func copy(_ output: AVPlayerItemVideoOutput, at time: CMTime, width: Int, height: Int, transform: CGAffineTransform) -> LumaFrame? {
        guard let buffer = output.copyPixelBuffer(forItemTime: time, itemTimeForDisplay: nil) else { return nil }
        return luma(buffer, width: width, height: height, transform: transform)
    }

    /// Box-averages the luma plane of an 8-bit bi-planar buffer to `width` x `height`, full range, in display
    /// orientation: `transform` is the track's preferred transform (a phone's portrait recording is stored on its side
    /// and turned for display), so each source pixel lands in the cell where the viewer sees it. Any other format is
    /// refused rather than misread.
    nonisolated static func luma(_ buffer: CVPixelBuffer, width: Int, height: Int, transform: CGAffineTransform = .identity) -> LumaFrame? {
        let format = CVPixelBufferGetPixelFormatType(buffer)
        let videoRange = format == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        guard videoRange || format == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
              CVPixelBufferGetPlaneCount(buffer) == 2,
              CVPixelBufferLockBaseAddress(buffer, .readOnly) == kCVReturnSuccess else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        let sourceWidth = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let sourceHeight = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        guard sourceWidth > 0, sourceHeight > 0, width > 0, height > 0,
              let base = CVPixelBufferGetBaseAddressOfPlane(buffer, 0)?.assumingMemoryBound(to: UInt8.self) else { return nil }
        // Only the rotation counts; a translation just moves the picture back into view.
        let turn = CGAffineTransform(a: transform.a, b: transform.b, c: transform.c, d: transform.d, tx: 0, ty: 0)
        let shown = CGRect(x: 0, y: 0, width: sourceWidth, height: sourceHeight).applying(turn)
        guard shown.width >= CGFloat(width), shown.height >= CGFloat(height) else { return nil }
        let upright = turn.isIdentity
        // At most 8 x 8 source pixels per cell: a 4K frame costs the same as a 576-px one.
        // A quarter turn lays the stored columns along the copy's rows.
        let sideways = abs(turn.b) > 0.5
        let stepX = max(1, sourceWidth / ((sideways ? height : width) * 8))
        let stepY = max(1, sourceHeight / ((sideways ? width : height) * 8))
        var sums = [Int](repeating: 0, count: width * height)
        var counts = [Int](repeating: 0, count: width * height)
        for y in Swift.stride(from: 0, to: sourceHeight, by: stepY) {
            let line = base + y * stride
            for x in Swift.stride(from: 0, to: sourceWidth, by: stepX) {
                let column: Int, row: Int
                if upright {
                    column = x * width / sourceWidth
                    row = y * height / sourceHeight
                } else {
                    let point = CGPoint(x: CGFloat(x) + 0.5, y: CGFloat(y) + 0.5).applying(turn)
                    column = min(width - 1, max(0, Int((point.x - shown.minX) / shown.width * CGFloat(width))))
                    row = min(height - 1, max(0, Int((point.y - shown.minY) / shown.height * CGFloat(height))))
                }
                let cell = row * width + column
                sums[cell] += Int(line[x])
                counts[cell] += 1
            }
        }
        return LumaFrame(width: width, height: height, luma: zip(sums, counts).map { sum, count in
            let value = sum / max(1, count)
            return videoRange ? min(255, max(0, (value - 16) * 255 / 219)) : value
        })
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
    /// The box size the running animation is heading for.
    private var animatedBounds: CGRect = .zero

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
        animator.addCompletion { [weak self] _ in
            // The box may have changed size while it ran; land where the picture belongs now.
            guard let self else { return }
            self.animator = nil
            self.playerView.frame = self.target()
        }
        animatedBounds = bounds
        self.animator = animator
        animator.startAnimation()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // A rotation or resize moves the picture straight to where it belongs, ending a zoom that was heading for the
        // old size; a zoom in a box that kept its size keeps going.
        if let animator, bounds != animatedBounds {
            animator.stopAnimation(true)
            self.animator = nil
        }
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
