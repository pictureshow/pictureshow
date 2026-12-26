// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Combine
import OSLog
import PictureshowCore
import SwiftUI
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

    /// What the watch learned no longer describes the frames (they are read turned differently): it starts again.
    /// The viewer's choice stays.
    mutating func forget() {
        watch = nil
        band = nil
        automatic = false
    }
}

/// How long the picture takes to zoom in or out (PLAY-63, Android's 450 ms FastOutSlowIn).
let pictureZoomSeconds: TimeInterval = 0.45

/// One attempt to read a frame for the watch.
enum PictureCopy: Sendable {
    case frame(LumaFrame)
    /// No new frame at this moment (an empty edit, a stall, an output still filling): says nothing about the stream.
    case noFrame
    /// A frame the copy can't read (its format, size or memory): five in a row and this item stops watching.
    case unusable
}

/// The rotation the decoded frames need before they look like the picture: unknown until the asset says.
enum PictureOrientation: Equatable {
    case unknown
    case known(CGAffineTransform)
    /// The asset couldn't say even once it was ready: the picture stays whole rather than be read on its side.
    case unreadable
}

/// Whether AVFoundation draws subtitles of the stream itself (which a zoom would push off screen).
enum SystemSubtitles {
    /// `selected` is the media type of the item's selected subtitle option (nil: none); `captionsSeen` whether a
    /// closed-caption cue has arrived on this viewing.
    ///
    /// A subtitle track counts as soon as it is selected. A closed-caption option is different: every HLS stream that
    /// doesn't rule out 608 captions lists one, AVFoundation selects it by itself (OBSERVED on Jellyfin conversions:
    /// option CC, type clcp), and neither Jellyfin's media streams nor the playlist say whether the video carries any.
    /// So the captions themselves decide: a legible output hands over each cue a second before it shows, and from the
    /// first one the picture stays whole for the rest of the viewing, so a caption never lands in the cut-off bars.
    static func showing(selected: AVMediaType?, captionsSeen: Bool) -> Bool {
        guard let selected else { return false }
        return selected != .closedCaption || captionsSeen
    }
}

/// Watches the playing item for a band (PLAY-63) and publishes what the video surface and controls need.
///
/// Sampling: an `AVPlayerItemVideoOutput` gives the decoded frame; its luma plane is averaged down to a 72-px-wide grey
/// copy at the watch's pace. The output is on the item only while a copy can be used: the item ready and playing, its
/// size, rotation and subtitle tracks known, a tall frame, a path that may zoom, the picture on this screen, and no
/// band-and-choice yet. Every input that changes that is an event here, so nothing polls while it can't be used.
@MainActor final class PictureZoomModel: ObservableObject {
    /// The band, the watch's wish and the viewer's choice. Internal so tests can put the model in a known state.
    @Published var state = PictureZoomState()
    /// False where a zoom would cut subtitles off (the server burns them into the frame's bars). A pause, not a reset:
    /// the band and the viewer's choice come back with the subtitles off.
    @Published private(set) var zoomable = true
    /// Whether AVFoundation draws subtitles itself (`SystemSubtitles`); nil while the item's tracks are unknown.
    @Published private(set) var legibleShowing: Bool? = false
    /// Whether the attached item has reported its size. A replacement item's band stays hidden until then: it may be
    /// another shape.
    @Published private(set) var sizeKnown = false

    var systemSubtitles: Bool { legibleShowing != false }
    private var visible: Bool { zoomable && !systemSubtitles && sizeKnown }
    var zoomed: Bool { visible && state.zoomed }
    var offered: Bool { visible && state.offered }
    var band: PictureBand? { visible ? state.band : nil }

    /// Whether the viewing is playing (set by the controller).
    var playing = false { didSet { if playing != oldValue { reconcile() } } }
    /// The picture is in the picture-in-picture window, which shows the whole frame.
    var pictureInPicture = false { didSet { if pictureInPicture != oldValue { reconcile() } } }
    /// The picture is on an AirPlay receiver, not this screen.
    /// AirPlay shows the picture on another screen; published so the phone player stops holding its window to it.
    @Published var externalPlayback = false { didSet { if externalPlayback != oldValue { reconcile() } } }
    private var background: Bool

    /// Reads one frame; replaceable so tests can hand the watch frames, gaps and failures.
    var fetch: @Sendable (AVPlayerItemVideoOutput, Int, Int, CGAffineTransform) -> PictureCopy = { output, width, height, transform in
        PictureZoomModel.copy(output, width: width, height: height, transform: transform)
    }

    private enum Legible { case unknown, absent, group(AVMediaSelectionGroup) }

    /// The asset's subtitle group and its video's rotation (identity when it lists no video track, as a stream doesn't);
    /// replaceable so tests can make them slow or fail.
    var loadLegible: @Sendable (AVAsset) async throws -> AVMediaSelectionGroup? = { asset in
        try await asset.loadMediaSelectionGroup(for: .legible)
    }
    var loadTransform: @Sendable (AVAsset) async throws -> CGAffineTransform = { asset in
        guard let track = try await asset.loadTracks(withMediaType: .video).first else { return .identity }
        return try await track.load(.preferredTransform)
    }

    private var output: AVPlayerItemVideoOutput?
    private weak var outputItem: AVPlayerItem?
    private var captions: AVPlayerItemLegibleOutput?
    private var captionReader: CaptionReader?
    private weak var item: AVPlayerItem?
    private var itemReady = false
    private var size: CGSize = .zero
    private var viewing: String?
    private var task: Task<Void, Never>?
    private var legibleTask: Task<Void, Never>?
    private var orientationTask: Task<Void, Never>?
    private var legible = Legible.unknown
    private var orientation = PictureOrientation.unknown
    /// The rotation the watch's samples were read with.
    private var watchedTransform: CGAffineTransform?
    private var captionsSeen = false
    /// Moves whenever what a copy depends on changes (item, size, rotation); a copy made before is dropped.
    private var geometry = 0
    private var failures = 0
    private var gaps = 0
    private var gaveUp = false
    private var closed = false
    private var observers: [NSObjectProtocol] = []
    private var itemObservers: [NSObjectProtocol] = []
    private var statusObservation: NSKeyValueObservation?

    static let copyFailures = 5

    /// For tests: whether an output is on the item, and whether the copy loop runs.
    var hasOutput: Bool { output != nil }
    var sampling: Bool { task != nil }

    init() {
        background = UIApplication.shared.applicationState == .background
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
    /// subtitle change, retry) keeps the band and the choice, shown again once its own size says it is the same shape.
    func attach(_ item: AVPlayerItem, viewing id: String) {
        guard !closed else { return }
        if viewing != id {
            viewing = id
            state = PictureZoomState()
            captionsSeen = false
            watchedTransform = nil
        }
        retire()
        self.item = item
        itemReady = item.status == .readyToPlay
        failures = 0
        gaps = 0
        gaveUp = false
        orientation = .unknown
        legible = .unknown
        legibleShowing = nil
        geometry += 1
        let reader = CaptionReader { [weak self] in self?.captionArrived() }
        let captions = AVPlayerItemLegibleOutput()
        captions.advanceIntervalForDelegateInvocation = 1
        captions.setDelegate(reader, queue: .main)
        item.add(captions)
        self.captions = captions
        captionReader = reader
        itemObservers.append(NotificationCenter.default.addObserver(forName: AVPlayerItem.mediaSelectionDidChangeNotification, object: item, queue: .main) { [weak self, weak item] _ in
            MainActor.assumeIsolated {
                guard let self, let item, self.item === item else { return }
                if case .unknown = self.legible { self.describeLegible(item) } else { self.checkLegible() }
            }
        })
        statusObservation = item.observe(\.status, options: [.new]) { [weak self, weak item] observed, _ in
            let ready = observed.status == .readyToPlay
            Task { @MainActor in
                guard let self, let item, self.item === item else { return }
                self.itemReady = ready
                // A first try can fail before the stream is open; try again once it is.
                if ready, case .unknown = self.legible, self.legibleTask == nil { self.describeLegible(item) }
                if ready, self.orientation == .unknown, self.orientationTask == nil { self.describeOrientation(item, final: true) }
                self.reconcile()
            }
        }
        describeLegible(item)
        describeOrientation(item, final: false)
        let known = item.presentationSize
        if known.width > 0, known.height > 0 { sizeChanged(known, of: item) } else { reconcile() }
    }

    /// The item's display size changed: a new shape (more than 2% off) drops the band until the watch finds the new
    /// one; the viewer's choice stays and applies to it.
    func sizeChanged(_ size: CGSize, of item: AVPlayerItem) {
        guard item === self.item, size.width > 0, size.height > 0 else { return }
        if size != self.size {
            self.size = size
            geometry += 1
            // A new size is a new chance for a stream that wouldn't copy.
            failures = 0
            gaveUp = false
        }
        sizeKnown = true
        state.restart(frameAspect: Float(size.width / size.height))
        reconcile()
    }

    /// Whether this path may zoom (false while the server burns subtitles in).
    func setZoomable(_ value: Bool) {
        guard value != zoomable else { return }
        zoomable = value
        reconcile()
    }

    /// The controller let go of the item (a next episode is on its way): nothing more is read from it.
    func release() { retire() }

    /// The viewing ended: nothing may start again.
    func stop() {
        closed = true
        retire()
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
    }

    private func retire() {
        task?.cancel(); task = nil
        legibleTask?.cancel(); legibleTask = nil
        orientationTask?.cancel(); orientationTask = nil
        removeOutput()
        if let captions, let item { item.remove(captions) }
        captions = nil
        captionReader = nil
        itemObservers.forEach(NotificationCenter.default.removeObserver)
        itemObservers = []
        statusObservation?.invalidate(); statusObservation = nil
        item = nil
        itemReady = false
        size = .zero
        sizeKnown = false
        geometry += 1
    }

    private func removeOutput() {
        if let output, let outputItem { outputItem.remove(output) }
        output = nil
        outputItem = nil
    }

    /// Whether a copy could be used right now.
    var wantsFrames: Bool {
        guard !closed, item != nil, itemReady, playing, sizeKnown, zoomable, legibleShowing == false,
              case .known = orientation, !pictureInPicture, !externalPlayback, !background, !gaveUp,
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
    }

    /// Set by tests that step the watch themselves, so its own timer can't add a sample between theirs.
    var waitForTests: Int64?

    private var nextWait: Int64 {
        if let waitForTests { return waitForTests }
        let watch = state.watch
        let quick = watch == nil || (watch?.band == nil && (watch?.samples ?? 0) < PictureBandWatch.quickSamples)
        let pace = quick ? PictureBandWatch.sampleEveryMs : PictureBandWatch.sampleSettledMs
        // No frames for a while (past the few an output takes to fill): back off, up to 4 s, until one comes.
        let over = max(0, gaps - 3)
        return min(pace << Int64(min(over, 3)), max(pace, 4_000))
    }

    /// One copy for the watch. False ends the loop. Internal so tests can step it.
    func sample() async -> Bool {
        guard wantsFrames, let output, let item, let watch = state.watch, case .known(let transform) = orientation else { return true }
        let revision = geometry
        let rows = PictureBandRules.sampleHeight(frameAspect: watch.frameAspect)
        let fetch = self.fetch
        let result = await Task.detached(priority: .utility) {
            fetch(output, PictureBandRules.sampleWidth, rows, transform)
        }.value
        if Task.isCancelled { return false }
        // Paused, replaced, resized or turned while copying: this frame no longer speaks for what is on screen.
        guard self.item === item, state.watch === watch, geometry == revision, wantsFrames else { return true }
        switch result {
        case .noFrame:
            gaps += 1
            return true
        case .unusable:
            failures += 1
            guard failures >= Self.copyFailures else { return true }
            log.info("copies failing; no zoom until the item changes size")
            gaveUp = true
            task = nil
            reconcile()
            return false
        case .frame(let frame):
            gaps = 0
            failures = 0
            let before = watch.band
            let found = watch.offer(frame: frame)
            if found != before {
                log.info("band=\(found.map { "\($0.top)-\($0.bottom)" } ?? "none", privacy: .public) samples=\(watch.samples, privacy: .public)")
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
    }

    /// The item's subtitle group; an unknown one is tried again when the item is ready and when its selection changes.
    private func describeLegible(_ item: AVPlayerItem, retried: Bool = false) {
        legibleTask?.cancel()
        let load = loadLegible
        legibleTask = Task { [weak self] in
            let found: Legible
            do {
                found = try await load(item.asset).map(Legible.group) ?? .absent
            } catch {
                found = .unknown
            }
            guard !Task.isCancelled, let self, self.item === item else { return }
            self.legibleTask = nil
            // A failed try leaves it unknown, for the next one: the item's readiness, or now if it came while this one
            // was under way (it won't come again).
            if case .unknown = found {
                if self.itemReady, !retried { self.describeLegible(item, retried: true) }
                return
            }
            self.legible = found
            self.checkLegible()
        }
    }

    /// The rotation the decoded frames need. A streamed (HLS) asset lists no tracks and its frames come upright; a file
    /// says through its video track's transform. Until known nothing is copied; `final` is the try once the item is
    /// ready, after which a failure keeps the picture whole.
    private func describeOrientation(_ item: AVPlayerItem, final: Bool) {
        orientationTask?.cancel()
        let load = loadTransform
        orientationTask = Task { [weak self] in
            var found = PictureOrientation.unknown
            do {
                found = .known(try await load(item.asset))
            } catch {
                found = final ? .unreadable : .unknown
            }
            guard !Task.isCancelled, let self, self.item === item else { return }
            self.orientationTask = nil
            // The item became ready while the first try was under way, so readiness won't ask again: this is that try.
            if found == .unknown, self.itemReady, self.orientation == .unknown {
                self.describeOrientation(item, final: true)
                return
            }
            guard found != .unknown, self.orientation == .unknown else { return }
            self.orientationResolved(found)
        }
    }

    private func orientationResolved(_ found: PictureOrientation) {
        orientation = found
        geometry += 1
        if case .known(let transform) = found {
            let turn = Self.rotation(transform)
            if let watchedTransform, watchedTransform != turn {
                // Samples read the other way round describe another picture.
                state.forget()
                if sizeKnown { state.restart(frameAspect: Float(size.width / size.height)) }
            }
            watchedTransform = turn
        }
        reconcile()
    }

    private func captionArrived() {
        guard !captionsSeen else { return }
        captionsSeen = true
        log.info("closed captions arrived; the picture stays whole")
        checkLegible()
    }

    private func checkLegible() {
        let showing: Bool?
        if let selected = selectionForTests {
            showing = SystemSubtitles.showing(selected: selected, captionsSeen: captionsSeen)
        } else { switch legible {
        case .unknown: showing = nil
        case .absent: showing = false
        case .group(let group):
            showing = item.map {
                SystemSubtitles.showing(selected: $0.currentMediaSelection.selectedMediaOption(in: group)?.mediaType, captionsSeen: captionsSeen)
            }
        } }
        if showing != legibleShowing {
            legibleShowing = showing
            log.info("system subtitles=\(showing.map(String.init) ?? "unknown", privacy: .public)")
        }
        reconcile()
    }

    // MARK: Test seams

    /// Stands in for the item's selected subtitle option (its media type, nil for none).
    private var selectionForTests: AVMediaType??

    func legibleSelectedForTests(_ type: AVMediaType?) {
        legibleTask?.cancel(); legibleTask = nil
        legible = .absent
        selectionForTests = .some(type)
        checkLegible()
    }

    func captionArrivedForTests() { captionArrived() }

    func legibleKnownForTests(showing: Bool) {
        legibleTask?.cancel(); legibleTask = nil
        legible = .absent
        legibleShowing = showing
        reconcile()
    }

    func orientationKnownForTests(_ transform: CGAffineTransform = .identity) {
        orientationTask?.cancel(); orientationTask = nil
        orientationResolved(.known(transform))
    }

    func readyForTests() {
        itemReady = true
        reconcile()
    }

    // MARK: Copying

    /// The rotation part of a track transform.
    nonisolated static func rotation(_ transform: CGAffineTransform) -> CGAffineTransform {
        CGAffineTransform(a: transform.a, b: transform.b, c: transform.c, d: transform.d, tx: 0, ty: 0)
    }

    /// The newest decoded frame, as the viewer sees it, averaged down to `width` x `height` grey values.
    nonisolated static func copy(_ output: AVPlayerItemVideoOutput, width: Int, height: Int, transform: CGAffineTransform) -> PictureCopy {
        let time = output.itemTime(forHostTime: CACurrentMediaTime())
        guard output.hasNewPixelBuffer(forItemTime: time),
              let buffer = output.copyPixelBuffer(forItemTime: time, itemTimeForDisplay: nil) else { return .noFrame }
        return luma(buffer, width: width, height: height, transform: transform).map(PictureCopy.frame) ?? .unusable
    }

    /// Box-averages the luma plane of an 8-bit bi-planar buffer to `width` x `height`, full range, in display
    /// orientation. `transform` is the track's preferred transform (a phone's portrait recording is stored on its side
    /// and turned for display). The sample grid is laid out on the picture as shown and each point is mapped back into
    /// the stored raster, so a stored-sideways frame is read at exactly the points an upright one would be. Any other
    /// format is refused rather than misread.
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
        let turn = rotation(transform)
        let shown = CGRect(x: 0, y: 0, width: sourceWidth, height: sourceHeight).applying(turn)
        let shownWidth = Int(shown.width.rounded()), shownHeight = Int(shown.height.rounded())
        guard shownWidth >= width, shownHeight >= height else { return nil }
        // From a point on the picture as shown back to the stored raster.
        let back = turn.inverted()
        // At most 8 x 8 points per cell: a 4K frame costs the same as a 576-px one.
        let stepX = max(1, shownWidth / (width * 8))
        let stepY = max(1, shownHeight / (height * 8))
        var sums = [Int](repeating: 0, count: width * height)
        var counts = [Int](repeating: 0, count: width * height)
        for y in Swift.stride(from: 0, to: shownHeight, by: stepY) {
            let row = y * height / shownHeight * width
            for x in Swift.stride(from: 0, to: shownWidth, by: stepX) {
                let point = CGPoint(x: shown.minX + CGFloat(x) + 0.5, y: shown.minY + CGFloat(y) + 0.5).applying(back)
                let sx = min(sourceWidth - 1, max(0, Int(point.x)))
                let sy = min(sourceHeight - 1, max(0, Int(point.y)))
                let cell = row + x * width / shownWidth
                sums[cell] += Int(base[sy * stride + sx])
                counts[cell] += 1
            }
        }
        return LumaFrame(width: width, height: height, luma: zip(sums, counts).map { sum, count in
            let value = sum / max(1, count)
            return videoRange ? min(255, max(0, (value - 16) * 255 / 219)) : value
        })
    }
}

/// Hands each caption cue AVFoundation is about to show to the model (only whether one came matters).
private final class CaptionReader: NSObject, AVPlayerItemLegibleOutputPushDelegate {
    let arrived: @MainActor @Sendable () -> Void
    init(arrived: @escaping @MainActor @Sendable () -> Void) { self.arrived = arrived }
    func legibleOutput(_ output: AVPlayerItemLegibleOutput, didOutputAttributedStrings strings: [NSAttributedString],
                       nativeSampleBuffers: [Any], forItemTime itemTime: CMTime) {
        guard strings.contains(where: { !$0.string.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) else { return }
        MainActor.assumeIsolated { arrived() }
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

/// AVPlayerLayer-backed view, inside the PLAY-63 zoom box.
struct VideoSurface: UIViewRepresentable {
    let player: AVPlayer
    var videoSize: CGSize = .zero
    var band: PictureBand?
    var zoomed = false
    /// Hands the layer to picture-in-picture (TOUCH-15), which shrinks this same layer into the system window.
    var attached: (AVPlayerLayer) -> Void = { _ in }
    func makeUIView(context: Context) -> PictureZoomView {
        let view = PictureZoomView()
        view.playerLayer.player = player
        attached(view.playerLayer)
        return view
    }
    func updateUIView(_ view: PictureZoomView, context: Context) {
        view.update(videoSize: videoSize, band: band, zoomed: zoomed)
    }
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
