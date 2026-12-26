// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import AVKit
import Combine
import OSLog
import SwiftUI
import PictureshowCore
import PictureshowTransport

// Not shown: logger category.
private let log = Logger(subsystem: "app.pictureshow", category: "Playback")

/// Drives one viewing: negotiates the stream with the server, plays it in AVPlayer, reports progress,
/// handles track changes, segment skipping and the next episode. Platform views only draw it.
@MainActor final class PlaybackController: ObservableObject {
    // What the views draw.
    @Published private(set) var item: MediaItem {
        // PLAY-11: subtitle timing belongs to one viewing; the next title starts in sync.
        didSet { if oldValue.id != item.id { subtitleDelayMs = 0; adjustingSubtitleTiming = false } }
    }
    /// PLAY-11: this viewing's subtitle delay; positive shows the app-drawn captions later. Survives track reopens.
    @Published private(set) var subtitleDelayMs = 0
    /// Apple TV: Earlier/Reset/Later are on screen as the player's contextual buttons, over the video, while this is set.
    @Published var adjustingSubtitleTiming = false
    @Published private(set) var decision: PlayDecision?
    @Published private(set) var isPlaying = false
    @Published private(set) var isBuffering = true
    /// Said under the spinner once a wait is long (PLAY-02).
    @Published private(set) var waitingLine: String?
    /// A subtitle file that never arrived; the film goes on without it.
    @Published private(set) var subtitleLine: String?
    /// Whether the subtitles that are picked can show: they are drawn by the player or burned in, or their file came.
    private var subtitleArrived = true
    private var subtitleFailed = false
    /// How often a file is asked for, a second longer apart each time.
    static var subtitleTries = 5
    private var stall = StallWatch()
    /// PLAY-02: what was tried of itself since the viewer asked for this title, and the clocks of the attempt that runs.
    private var starts = StartTries(), patience: StartPatience?, sentBefore = 0.0
    /// The file the system's player just turned down; remembered once its conversion plays.
    private var turnedDown: String?
    private var stallTask: Task<Void, Never>?
    /// PLAY-66: it was playing when the server stopped answering, and is asked for again until its picture is back.
    @Published private(set) var reconnecting = false {
        // The player lets the screen go dark while nothing plays, and an app behind a dark screen can't ask.
        didSet { if oldValue != reconnecting { UIApplication.shared.isIdleTimerDisabled = reconnecting } }
    }
    /// Whether it opens paused; set while no stream is open because the last one was lost.
    private var reconnectPaused: Bool?
    /// How often this viewing was asked for again since it last played, and how often its stream broke off.
    private var reconnectTries = 0, streamBreaks = 0
    private var reconnectTimer: Task<Void, Never>?
    private var lastAsked = Date.distantPast
    /// How long the rule's second is. Tests can't sit out five minutes.
    static var reconnectSecond = 1.0
    /// The server is being asked whether it is there, because nothing arrives.
    private var asking = false
    /// The viewer stopped the picture. A stream that breaks off stops it too.
    private var viewerPaused = false
    /// From the moment automatic quality asks for a smaller stream until it plays: the picture is gone, so the wait says why.
    @Published private(set) var loweringQuality = false
    /// Until a title's first picture stands: its own art and name are on screen instead of an empty player.
    @Published private(set) var opening = true
    /// Live TV, a group and a download show the player from the start.
    var coversOpening: Bool { opening && error == nil && !isLive && !grouped && local == nil }
    /// The first picture is long in coming, so the page offers a way out.
    var openingIsSlow: Bool { coversOpening && waitMessage != nil }
    /// What a wait says, if there is something to say.
    var waitMessage: String? {
        // A server that answers a small question at once isn't slow to answer; what it sends takes long.
        if error == nil, reach == .answers, waitedLong, answersAtOnce, !reconnecting {
            return loweringQuality ? tr("The connection is slow. Lowering the quality…") : waitingLine ?? Self.loadingSlowly
        }
        if error == nil, let why = reachText(failed: false) { return why }
        if reconnecting { return tr("Lost the connection. Reconnecting…") }
        // Bytes that stop coming look like a slow connection at first; only a server that answers makes it one.
        return loweringQuality && reach == .answers ? tr("The connection is slow. Lowering the quality…") : waitingLine
    }
    /// What a failure says: that it is the server or the network, where it is.
    var errorText: String? {
        error.map { own in
            reachText(failed: true) ?? (own == Self.unreached && reach == .answers ? tr("The server took too long to answer. Try again, or go back.") : own)
        }
    }
    /// SYN-10: the viewer left the group to use AirPlay; the route picker opens once.
    @Published var routePickerPending = false
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    @Published private(set) var error: String?
    @Published private(set) var notice: ConversionNotice?
    @Published var noticeDismissed = false
    @Published private(set) var skippable: MediaSegment?
    @Published private(set) var nextEpisode: MediaItem?
    /// Seconds until the next episode starts on its own; nil when the card isn't showing.
    @Published private(set) var nextCountdown: Int?
    /// PLAY-30: the next-episode card asks "Are you still watching?" and nothing plays until the viewer answers.
    @Published private(set) var askingStillWatching = false
    @Published private(set) var cue: String?
    @Published private(set) var finished = false
    /// The AirPlay receiver's name while the picture plays there (CAST-07); nil while it plays here.
    @Published private(set) var externalRoute: String?
    /// Live TV (LIVE-04/05): the measured window, pause/expiry and the programme on air; unused for other items.
    @Published private(set) var live = LivePlayerState()
    /// The current item's display size (pixel aspect applied); zero until the first frame's size is known.
    @Published internal(set) var videoSize: CGSize = .zero
    fileprivate var liveTask: Task<Void, Never>?
    /// When the current live item was opened, and how many times it has been reopened without becoming ready.
    fileprivate var liveOpened = Date()
    fileprivate var liveReopens = 0
    /// A channel plays live; its timeline comes from the player, never a duration.
    var isLive: Bool { item.type == "TvChannel" || decision?.isLive == true }

    let player = AVPlayer()
    /// PLAY-63: the band watch and zoom for this viewing.
    let pictureZoom = PictureZoomModel()
    let app: AppModel
    let account: Account
    let client: JellyfinClient
    private let fromStart: Bool
    /// The playlist or collection this plays through; nil for a title by itself.
    let list: PlayingList?
    /// A film after a film isn't an episode.
    // Not shown: Jellyfin item types.
    var nextIsTitle: Bool { ["Movie", "Video", "MusicVideo"].contains(nextEpisode?.type) }
    var nextHeading: String { nextIsTitle ? tr("Next title") : tr("Next episode") }

    private var nextLook = 0

    private func following(_ item: MediaItem) async -> MediaItem? {
        // What a phone put after this comes first; one that can't be opened changes nothing.
        if app.activeController === self, let queued = app.remoteTarget.upcoming,
           let found = try? await client.item(account: account, id: queued) { return found }
        if let list { return list.after(item.id) }
        return try? await client.nextEpisode(account: account, item: item)
    }

    /// What the player says about the rest of a list that can't be read (BROWSE-06).
    @Published private(set) var listLine: String?
    private var readingOn: Task<Void, Never>?
    private var saidCutShort = false
    /// At the end of the last title here, while the rest is still being asked for.
    private var waitsForRest = false

    /// The list's first titles play; the rest is read meanwhile. A server away for a moment is asked again, from where the
    /// reading stopped.
    private func readOn() {
        guard let list, list.rest != nil, readingOn == nil, local == nil else { return }
        readingOn = Task { [weak self, client, account] in
            var pauses = [3.0, 10, 30, 60]
            while let rest = list.rest, let read = try? await client.read(rest, account: account, upTo: PlayingList.longest) {
                guard let self, !self.finished else { return }
                if list.grow(read) {
                    pauses = [3, 10, 30, 60]
                    self.objectWillChange.send()
                    if self.nextEpisode == nil { self.queueChanged() }
                }
                guard list.rest != nil else { return }
                guard !pauses.isEmpty else { break }
                try? await Task.sleep(for: .seconds(pauses.removeFirst()))
                if Task.isCancelled { return }
            }
            guard let self, !self.finished, list.rest != nil else { return }
            list.cut()
            self.sayCutShort()
        }
    }

    private func sayCutShort() {
        guard list?.cutShort == true, !saidCutShort, nextEpisode == nil, !opening else { return }
        saidCutShort = true
        sayList()
    }

    private func sayList() {
        listLine = tr("Couldn't reach the server to play the rest of this list.")
        Task { try? await Task.sleep(for: .seconds(8)); listLine = nil }
    }

    /// REM-03: a phone changed what comes after this title.
    func queueChanged() {
        guard !finished, local == nil, !isLive, !grouped else { return }
        nextLook += 1
        let look = nextLook, here = item
        Task {
            let next = await following(here)
            guard !finished, look == nextLook, item.id == here.id else { return }
            nextEpisode = next
            if waitsForRest, heldAtEnd, next != nil { waitsForRest = false; moveOn() }
        }
    }

    private let requestedStartTicks: Int64?
    /// Set when this viewing plays a download from this device: nothing is asked of the server, and the
    /// place goes to the download's outbox to be brought back later (OFF-07, OFF-11).
    private(set) var local: LocalMedia?
    private var localAudio: Int?
    private var localSubtitle = -1

    private var segments: [MediaSegment] = []
    private var autoSkipped: Set<String> = []
    private var cues: [TextSubtitleCue] = []
    private var cueTask: Task<Void, Never>?
    private var timeObserver: Any?
    private var observations: [NSKeyValueObservation] = []
    /// The playing item's own observers, retired with it (a replaced or finished episode reports nothing more).
    private var itemObservations: [NSKeyValueObservation] = []
    private weak var observedItem: AVPlayerItem?
    /// The next episode's metadata fetch; a dismissal cancels it.
    private var transitionTask: Task<Void, Never>?
    private var endObserver: NSObjectProtocol?, failObserver: NSObjectProtocol?
    private var lastReport = Date.distantPast
    private var started = false
    /// Picture or sound of this viewing moved; until then there is no stop to report or to show on the pages.
    private(set) var viewingBegan = false
    /// The same for the stream that is open now, and the clock that decides it.
    private var streamPlayed = false
    private var clock = PlayedClock()
    /// Where the open stream was last sent, by us or by the viewer.
    private var askedSeconds = 0.0
    private var seekAsks = 0
    /// When this title was asked for, for the log.
    private var askedAt = Date()
    /// The server heard of this viewing's start. One start per viewing, however many streams it takes.
    private var startTold = false
    /// The report on its way. The next goes after it, so they arrive in order and the stop is the last word.
    private var reporting: Task<Void, Never>?
    /// A report waits behind that one. It says how things stand when its turn comes, so one is enough.
    private var reportWaits = false
    private var lastPing = Date.distantPast
    private var pendingSeek: Double?
    /// The title that follows, from when it is asked for; what "Try again" opens if it couldn't.
    private var coming: (id: String, previous: MediaSource?)?
    private var generation = 0
    /// The conversion that is being started for a title nobody sees yet: whoever leaves now ends it.
    private var beginning: PlayDecision?
    private func dropBeginning() {
        guard let unseen = beginning else { return }
        beginning = nil
        Task { await discard(unseen) }
    }
    /// Each try at opening: Try again starts another while the one before may still be waiting for its answer.
    private var tries = 0
    private var triedTranscodeFallback = false
    /// The open stream is a conversion this app asked for because the file didn't play.
    private var forcedTranscode = false
    private var nextCardDismissed = false
    /// PLAY-17: the card stands over the credits without a countdown.
    @Published private(set) var nextQuiet = false
    private var nextPutAway = false
    /// The viewing played into its end and stays there on the next card (countdown Off or "still watching?").
    @Published private var heldAtEnd = false
    var waitsAtTheEnd: Bool { heldAtEnd }
    /// The current item ran into its end (AVPlayer's played-to-end), for the stop the returning page shows.
    private var reachedNaturalEnd = false
    private var countdownTask: Task<Void, Never>?
    /// The seconds the card counts in all.
    private var nextWindow = 0.0
    /// A sheet stands over the picture, and the card with it.
    var panelOpen = false

    // Watch together (SYN-03..10).
    /// The group entry this viewing was opened for; nil for a solo viewing.
    let sync: SyncStamp?
    /// What the shared engine reads and moves; nil for a solo viewing.
    private(set) var syncRenderer: SyncRendererBox?
    /// The play state the group last asked for. A native rate change that disagrees came from the viewer.
    private var syncExpectPlaying = false
    /// Seeks this controller started; a time jump while any is in flight is ours, not the viewer's.
    private var ownSeeks = 0
    private var lastOwnSeek = Date.distantPast
    private var seekGate = SyncSeekGate()
    private var replacedBySync = false
    private var rateObserver: NSObjectProtocol?
    private var networkObserver: NSObjectProtocol?
    private var jumpObserver: NSObjectProtocol?
    /// Where the last play-state change came from, so a group's barrier pause doesn't reveal the controls.
    private(set) var lastControlOrigin: SyncControlOrigin = .native

    init(app: AppModel, request: PlayerRequest) {
        self.app = app
        self.account = request.account
        self.client = app.client(for: request.account)
        self.item = request.item
        pageTicks = request.item.userData.playbackPositionTicks
        self.fromStart = request.fromStart
        self.requestedStartTicks = request.startTicks
        self.list = request.list
        self.local = request.local
        self.locked = request.locked
        self.sync = request.local == nil ? request.sync : nil
        // SYN-10: AirPlay can't carry a group's timeline at launch; the viewer leaves the group to use it.
        player.allowsExternalPlayback = sync == nil
        player.appliesMediaSelectionCriteriaAutomatically = false
        // Settings' usual speed. A group shares one clock and live TV has nothing to run ahead into, so both stay at 1x.
        if sync == nil, !isLive {
            let usual = UserDefaults.standard.object(forKey: LookSettings.speed) as? Double ?? 1
            if PlaybackSpeeds.canApply(usual, encodedOutput: false) { player.defaultRate = Float(usual) }
        }
        attachObservers()
        app.activeController = self
        app.lastPlayed = item.id
        nowPlaying.attach(self)
        if sync != nil {
            let box = SyncRendererBox(self)
            syncRenderer = box
            app.syncPlay.engine.bind(box)
        }
    }

    /// In a group right now: transport controls become group requests and the server owns continuation.
    var grouped: Bool { syncRenderer != nil && !finished && app.syncPlay.engine.participating && app.syncPlay.engine.isBound(syncRenderer) }

    /// Lock screen, Control Center and AirPlay receiver controls (CAST-07): the same viewing, the same reports.
    let nowPlaying = NowPlayingBridge()

    /// Sends the server the current place right away, so a remote controller sees a command take effect (REM-04).
    func reportNow() { reportProgress(force: true) }

    // MARK: Tracks

    /// The version picked on the title's page, for this opening.
    private var pickedSource: MediaSource?
    /// Where the page said this title resumes. It is the place of the version it named.
    private var pageTicks: Int64
    var source: MediaSource? { decision?.source ?? pickedSource ?? PlayChoices.choosable(item.mediaSources).first ?? item.mediaSources.first }
    var audioStreams: [MediaStream] {
        if let local { return LocalTracks.streams(local, type: "audio") }
        return source?.mediaStreams.filter { $0.type == "Audio" } ?? []
    }
    var subtitleStreams: [MediaStream] {
        if let local { return LocalTracks.streams(local, type: "subtitle") }
        return source?.mediaStreams.filter { $0.type == "Subtitle" } ?? []
    }
    var selectedAudio: Int? { local != nil ? localAudio : (decision?.audioIndex ?? source?.defaultAudioStreamIndex) }
    var selectedSubtitle: Int { local != nil ? localSubtitle : (decision?.subtitleIndex ?? -1) }

    @Published var transportVisible = false
    @Published private var languages: UserConfiguration?
    @Published private(set) var quality = PlaybackQuality()
    @Published private(set) var sleepTimer = PlayerSleepTimer()
    private var timerTask: Task<Void, Never>?
    private var markerTask: Task<Void, Never>?
    private var extrasTask: Task<Void, Never>?
    private var computedSubtitle = false
    private var picks = ViewerPicks()
    var chapters: [ChapterCard] { Catalog.chapterCards(item.chapters) }
    func chapter(at seconds: Double) -> ChapterCard? {
        chapters.last { $0.startTicks <= Ticks.from(seconds: seconds) }
    }

    func rows(_ type: String) -> [(index: Int, label: String)] {
        let audio = type == "Audio"
        let preferred = [audio ? nil : languages?.subtitleLanguage, languages?.audioLanguage,
                         Locale.current.language.languageCode?.identifier].compactMap { $0 }
        return PlaybackTrackLabels.menuRows(type: type, streams: audio ? audioStreams : subtitleStreams,
                                            preferredLanguages: preferred)
    }

    private var extrasRead = false
    private func readExtras() {
        extrasTask?.cancel()
        let id = item.id
        extrasRead = false
        extrasTask = Task { [weak self, client, account] in
            async let prefs = try? client.configuration(account: account)
            let extras = try? await client.playbackExtras(account: account, itemID: id)
            if let self, self.item.id == id, !Task.isCancelled, let extras {
                if !extras.chapters.isEmpty { self.item.chapters = extras.chapters }
                self.item.trickplay = extras.trickplay
                if let current = self.player.currentItem { self.installChapters(current) }
            }
            if let self, self.item.id == id { self.extrasRead = true }
            let settings = await prefs
            if !Task.isCancelled { self?.languages = settings }
        }
    }

    var speed: Double { Double(player.defaultRate) }
    func setSpeed(_ rate: Double) {
        guard !grouped, PlaybackSpeeds.canApply(rate, encodedOutput: false) else { return }
        player.defaultRate = Float(rate)
        if isUnpaused { player.rate = Float(rate) }
        nowPlaying.refresh(force: true)
        objectWillChange.send()
    }

    @Published private(set) var fast = false
    /// TOUCH-16: the picture takes no touches. The next episode keeps it, a downloaded one too.
    @Published var locked = false
    /// TOUCH-17: twice as fast while a finger rests on the picture. The speed the viewer chose stays. A rate also starts a
    /// paused player, so the player itself is asked: `isPlaying` hears of a pause a moment later.
    func holdFast(_ on: Bool) {
        if on {
            guard !fast, player.timeControlStatus == .playing, player.rate != 0, !viewerPaused, reconnectPaused == nil, prelude == nil,
                  !grouped, !isLive, externalRoute == nil, speed < 2 else { return }
            fast = true; player.rate = 2
        } else if fast {
            fast = false
            if player.rate != 0 { player.rate = player.defaultRate }
        }
    }

    var endsAt: String? {
        guard duration.isFinite, duration > position, duration < 86400 * 7, speed > 0 else { return nil }
        let end = Date().addingTimeInterval((duration - position) / speed)
        return tr("Ends at {time}", ["time": end.formatted(Date.FormatStyle(date: .omitted, time: .shortened).locale(Words.locale))])
    }

    private var clockMs: Int { Int(ProcessInfo.processInfo.systemUptime * 1000) }
    var timerCaption: String? { sleepTimer.caption(nowMs: clockMs, movie: item.type == "Movie") }
    var timerChoices: [PlayerSleepTimer.Choice] { isLive ? [.off, .thirty, .sixty, .ninety] : [.off, .end, .thirty, .sixty, .ninety] }

    func setTimer(_ value: PlayerSleepTimer.Choice) {
        guard !grouped else { return }
        timerTask?.cancel()
        sleepTimer.choose(value, nowMs: clockMs)
        if value == .end { countdownTask?.cancel(); nextCountdown = nil }
        if let delay = sleepTimer.remaining(nowMs: clockMs) {
            timerTask = Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(delay))
                guard !Task.isCancelled else { return }
                self?.checkSleep(ended: false)
            }
        }
    }

    func wake() {
        sleepTimer.wake()
        if heldAtEnd {
            if nextEpisode != nil { nextCountdown = -1 }
            else { finishedToEnd() }
        }
    }

    private func checkSleep(ended: Bool) {
        guard !finished, sleepTimer.tick(nowMs: clockMs, item: item.id, ended: ended) else { return }
        countdownTask?.cancel()
        nextCountdown = nil
        userPause()
    }

    func setQuality(_ mbps: Int?) {
        starts = StartTries()
        guard local == nil, !isLive, decision != nil else { return }
        do { try quality.choose(mbps); resetAutomaticQuality() } catch { return }
        Task { await renegotiate(audio: selectedAudio, subtitle: selectedSubtitle) }
    }

    private let tuning: PlaybackTuning = {
        var fields = UserDefaults.standard.dictionaryRepresentation()
        for key in ["remoteBitrateMbps", "meteredBitrateMbps"] where fields[key] as? Int == 0 { fields[key] = NSNull() }
        return PlaybackTuning(fields)
    }()
    /// Whether the app draws these subtitles itself; the viewer can have the server draw them into the video instead.
    private func drawsText(_ stream: MediaStream) -> Bool { Captions.isText(stream) && (tuning.subtitleBurnIn != "Always" || local != nil) }
    private(set) var subtitleStyle = PlaybackSubtitleStyle(UserDefaults.standard.dictionaryRepresentation())
    /// The viewer changed how subtitles look from the player: the next line is drawn the new way.
    func subtitleLookChanged() {
        subtitleStyle = PlaybackSubtitleStyle(UserDefaults.standard.dictionaryRepresentation())
        if let current = player.currentItem { applySubtitleStyle(current) }
        objectWillChange.send()
    }
    private var loweredEstimate: Int?
    private var bandwidth = BandwidthGuard()
    private var convertedRate = ConvertedStreamRate()
    /// What the player had fetched when the last reading was taken.
    private var fetched: Int?
    private var line = LineReading()
    /// The stream being read, and since when.
    private var reading: (item: ObjectIdentifier, sinceMs: Int)?
    /// Looked up before each title opens, and again while it plays. A name for a server at home counts as home only while it
    /// leads there.
    private var network = PlaybackNetwork.remote
    private var networkLooks = 0

    /// PLAY-26: what Auto lowered to and why: a moment over the picture, and as long as it holds beside Quality.
    @Published private(set) var lowered: String?
    @Published private(set) var loweredShows = false
    private func sayLowered(_ words: String?) {
        guard let words, words != lowered else { return }
        lowered = words; loweredShows = false
        Task {
            // The wait before the picture says it by itself.
            while opening || loweringQuality, lowered == words, !finished { try? await Task.sleep(for: .milliseconds(300)) }
            guard lowered == words, !finished else { return }
            loweredShows = true
            try? await Task.sleep(for: .seconds(5))
            if lowered == words { loweredShows = false }
        }
    }

    private func resetAutomaticQuality() {
        loweredEstimate = nil
        lowered = nil; loweredShows = false
        bandwidth = BandwidthGuard()
        interruptQualityReadings()
    }

    private func interruptQualityReadings() {
        bandwidth.interrupt()
        convertedRate.reset()
        fetched = nil; line = LineReading()
    }

    private var streamingPreferences: PlaybackPreferences {
        var value = app.preferences.playback
        let bits = tuning.bitrate(homeMbps: value.bitrateMbps, network: network, estimate: loweredEstimate, overrideMbps: quality.overrideMbps)
        value.bitrateMbps = bits == 200_000_000 ? nil : bits / 1_000_000
        return value
    }

    /// PLAY-26, once a second: what arrived since the last look, how fast, and how much film is ready ahead.
    private func checkBandwidth() {
        guard tuning.autoAdjustQuality, quality.overrideMbps == nil, local == nil, !grouped, !isLive, !heldAtEnd else { return }
        // From the first film on, not from the first picture: AVPlayer doesn't start at all on a line it can't get through on. For
        // a resume it even fetches the film's beginning first.
        guard isUnpaused, reconnectPaused == nil, error == nil, let playing = player.currentItem,
              let events = playing.accessLog()?.events else { interruptQualityReadings(); reading = nil; return }
        if reading?.item != ObjectIdentifier(playing) { reading = (ObjectIdentifier(playing), clockMs) }
        let bytes = events.reduce(0) { $0 + Int(max(0, $1.numberOfBytesTransferred)) }
        let estimate = Int(min(Double(Int32.max), max(0, events.last?.observedBitrate ?? 0)))
        line.look(bytes: bytes, nowMs: clockMs)
        let now = CMTime(seconds: currentSeconds, preferredTimescale: 600)
        guard let ready = playing.loadedTimeRanges.map(\.timeRangeValue).first(where: { $0.containsTime(now) || abs(($0.end - now).seconds) < 0.5 }) else { return }
        if opening, let reading, startTook(bytes: bytes, readyMs: Int(ready.duration.seconds * 1000), tookMs: clockMs - reading.sinceMs, estimate: estimate) { return }
        arrived(bytes: bytes, estimate: estimate, bufferedMs: Int(ready.end.seconds * 1000), positionMs: Int(currentSeconds * 1000), nowMs: clockMs, waiting: isBuffering)
    }

    /// A stream that takes longer to bring its first film than the film lasts is lowered then, not after ten more seconds of it.
    func startTook(bytes: Int, readyMs: Int, tookMs: Int, estimate: Int) -> Bool {
        guard let decision, loweredEstimate == nil else { return false }
        let known = PlaybackQuality.streamBitrate(method: decision.method.rawValue, url: decision.url.absoluteString, source: decision.source)
        let ceiling = streamingPreferences.maxStreamingBitrate
        guard let start = BandwidthGuard.slowStart(cap: ceiling, estimate: line.estimate(player: estimate), stream: known, bytes: bytes, readyMs: readyMs, tookMs: tookMs) else { return false }
        lower(to: start.estimate, ceiling: ceiling, stream: start.stream, measured: known == nil)
        return true
    }

    private func lower(to lower: Int, ceiling: Int, stream: Int?, measured: Bool) {
        // Not shown: log.
        log.notice("Lowering the quality estimate=\(lower) stream=\(stream ?? 0) measured=\(measured)")
        loweredEstimate = lower
        loweringQuality = true
        sayLowered(PlaybackQuality.adjustment(ceiling: ceiling, estimate: lower, stream: stream).notice)
        Task { await renegotiate(audio: selectedAudio, subtitle: selectedSubtitle) }
    }

    /// `bytes` is all of this stream so far, `estimate` the player's own reading of the line: the log counts bytes as they come
    /// but the time they took only when a piece is complete, so one can't be held against the other. A player that waits is short of film, however much it has:
    /// AVPlayer goes on when it expects to get through, not at five seconds, and on a line that is too slow it never does.
    func arrived(bytes: Int, estimate: Int, bufferedMs: Int, positionMs: Int, nowMs: Int, waiting: Bool = false) {
        guard let decision else { return }
        line.look(bytes: bytes, nowMs: nowMs)
        let came = bytes - (fetched ?? 0)
        guard came >= BandwidthGuard.leastBytes else { return }
        fetched = bytes
        let known = PlaybackQuality.streamBitrate(method: decision.method.rawValue, url: decision.url.absoluteString, source: decision.source)
        let measured = convertedRate.sample(stream: generation, bytes: came, bufferedMs: bufferedMs, positionMs: positionMs, nowMs: nowMs, speed: Float(speed))
        let ceiling = streamingPreferences.maxStreamingBitrate
        guard let lower = bandwidth.reduction(cap: ceiling, estimate: line.estimate(player: estimate), bytes: came, nowMs: nowMs, bufferedMs: bufferedMs, positionMs: waiting ? bufferedMs : positionMs,
                                              speed: Float(speed), applies: { PlaybackQuality.adjustment(ceiling: ceiling, estimate: $0, stream: known ?? measured).reroute })
        else { return }
        self.lower(to: lower, ceiling: ceiling, stream: known ?? measured, measured: known == nil)
    }

    /// PLAY-26: every ten seconds, whether the server is reached another way than before.
    private func checkNetwork() {
        networkLooks += 1
        guard networkLooks % 10 == 0, local == nil, !isLive else { return }
        Task {
            guard let now = await MediaRequests.reachedNetwork(account.server.url), !finished, now != network else { return }
            // A film isn't interrupted for a moment's change.
            try? await Task.sleep(for: .seconds(3))
            guard !finished, await MediaRequests.reachedNetwork(account.server.url) == now else { return }
            networkIs(now)
        }
    }

    /// A title that plays as it is and fits the new network's limit is left alone. Without a network nothing changes: there is
    /// nothing to change to, and what is loaded plays on.
    func networkIs(_ now: PlaybackNetwork) {
        guard now != network, let decision else { return }
        network = now
        resetAutomaticQuality()
        let rate = PlaybackQuality.streamBitrate(method: decision.method.rawValue, url: decision.url.absoluteString, source: decision.source)
        let keeps = PlaybackNetwork.keepsStream(original: decision.method != .transcode, streamBitrate: rate, cap: streamingPreferences.maxStreamingBitrate)
        // Not shown: log.
        log.notice("Network is \(now.rawValue, privacy: .public) keeps=\(keeps)")
        // One that is being asked for again reads the new limit by itself, and a chosen quality holds on every network.
        guard !keeps, reconnectPaused == nil, error == nil, quality.overrideMbps == nil else { return }
        Task { await renegotiate(audio: selectedAudio, subtitle: selectedSubtitle) }
    }

    private func resumePosition(_ saved: Int64, first: Bool = true) -> Int64 {
        if first, let requestedStartTicks { return requestedStartTicks }
        if first && fromStart { return 0 }
        guard tuning.rewindSeconds > 0, !grouped else { return saved }
        return Int64(tuning.startPosition(ms: Int(saved / 10_000), savedResume: true)) * 10_000
    }

    private func reportable(_ source: PlayDecision) -> PlayDecision {
        picks.reported(source)
    }

    // MARK: Lifecycle

    func start() async {
        guard !started else { return }
        started = true
        if let local { await startLocal(local); return }
        watchServer()
        let mine = generation, turn = tries
        do {
            await lookAtNetwork()
            // Stopped a moment ago: its place may still be on its way to the server.
            await app.stops.settled(account, itemID: item.id)
            let full = try await client.item(account: account, id: item.id)
            // Dismissed or replaced while the server answered: nothing opens for a viewing that moved on.
            guard !finished, mine == generation, turn == tries else { return }
            item = full
            if full.type == "TvChannel" {
                // LIVE-04: always the live point; no resume, segments or next episode.
                try await load(startTicks: 0, audio: full.mediaSources.first?.defaultAudioStreamIndex, subtitle: -1)
                startLiveTick()
                return
            }
            async let segments = try? client.segments(account: account, itemID: full.id)
            askForPrelude(full)
            let look = nextLook
            async let next = following(full)
            let kept = app.stops.place(account, full)
            let resumeTicks = resumePosition(kept ?? full.userData.playbackPositionTicks)
            readExtras()
            try await open(full, startTicks: resumeTicks, kept: kept != nil)
            self.segments = await segments ?? []
            let found = await next
            if look == nextLook { nextEpisode = found }
            readOn()
        } catch is CancellationError {
        } catch ClientError.invalidCredentials {
            app.expire(account); close()
        } catch {
            if !finished, turn == tries { self.error = words(for: error) }
        }
    }

    /// Why a title didn't open, never in the system's words. A channel's number says nothing to a viewer; what a refusal of the
    /// account means does.
    private func words(for problem: Error) -> String {
        if PlaybackReconnect.unanswered(problem) { return Self.unreached }
        if let address = problem as? ServerPlaybackURL.Failure { return address.localizedDescription }
        let known = problem as? ClientError ?? .invalidResponse
        if isLive {
            switch known {
            case .server(let status) where status != 403: return tr("Your server couldn't open it. Try again, or choose another channel.")
            default: break
            }
        }
        return known.localizedDescription
    }

    /// Before a title opens. A way that can't be told counts as away from home.
    private func lookAtNetwork() async {
        let now = await MediaRequests.reachedNetwork(account.server.url) ?? .classify(metered: MusicNetwork.shared.metered, localEndpoint: false)
        if now != network { network = now; resetAutomaticQuality() }
    }

    /// Opens a title with what its page said would play (PLAY-65), or as usual when nothing was picked or the picked
    /// file is gone. A resume starts from the place of the version that plays, picked or not, where the server keeps one.
    /// `kept` when `startTicks` is a stop the server hasn't taken yet.
    private func open(_ full: MediaItem, startTicks: Int64, kept: Bool = false, first: Bool = true, previousEpisode: MediaSource? = nil) async throws {
        let mine = generation
        let versions = PlayChoices.choosable(full.mediaSources)
        let picked = PlayChoiceStore.read(account, full.id).flatMap { PlayChoices.resolve($0, versions) }
        let file = picked.flatMap { pick in versions.first { $0.id == pick.source } }
        pickedSource = nil
        var start = startTicks
        if !kept, let plays = file?.id ?? versions.first?.id, plays != full.id, versions.count > 1, !(first && (fromStart || requestedStartTicks != nil)), sync == nil {
            let own = try? await client.item(account: account, id: plays).userData
            let page = first ? pageTicks : full.userData.playbackPositionTicks
            start = resumePosition(PlayChoices.start(page: page, title: full.userData, version: own), first: first)
        }
        guard !finished, mine == generation else { throw CancellationError() }
        picks = ViewerPicks(picked)
        pickedSource = file
        guard let picked, let file else {
            let usual = versions.first ?? full.mediaSources.first
            try await load(startTicks: start, audio: usual?.defaultAudioStreamIndex,
                           subtitle: usual.flatMap(Captions.usableDefaultIndex) ?? -1, opening: true, previousEpisode: previousEpisode)
            return
        }
        try await load(startTicks: start, audio: picked.audio ?? file.defaultAudioStreamIndex,
                       subtitle: picked.subtitle ?? Captions.usableDefaultIndex(source: file) ?? -1, opening: true)
    }

    /// Negotiates and opens the stream. Text subtitles are always fetched separately and drawn by the app, so
    /// choosing one never makes the server convert the video; picture subtitles have to be burned in by the server.
    private func load(startTicks: Int64, audio: Int?, subtitle: Int, forceTranscode: Bool = false, opening: Bool = false, previousEpisode: MediaSource? = nil) async throws {
        // A closed viewing never opens a stream again (a late metadata answer, a next episode that was on its way).
        guard !finished else { throw CancellationError() }
        reconnectTimer?.cancel()
        generation += 1
        let mine = generation
        let itemID = item.id
        // Every wait below may outlive this load: a dismissal, a next episode or a newer load. Each answer is checked
        // on arrival, and one that lost its viewing releases what it opened (an encoder, a tuner).
        var current: Bool { mine == generation && !finished && item.id == itemID }
        isBuffering = true
        let stream = source?.mediaStreams.first { $0.type == "Subtitle" && $0.index == subtitle }
        let textSubtitle = stream.map(drawsText) ?? false
        // A channel's listed source id is the channel itself, and a recording still being written lists its file while
        // PlaybackInfo offers a growing stream under another id; pinning either is refused (NoCompatibleStream, OBSERVED).
        // Neither pins a listed source before the server has named the one it plays.
        let pinned: String? = switch item.type {
        case "TvChannel": nil
        // Not shown: Jellyfin item type.
        case "Recording": decision?.source.id
        default: source?.id
        }
        // A failure belongs to its viewing too: one that arrives after the viewing moved on says nothing about the new one.
        func owned<T>(_ work: () async throws -> T) async throws -> T {
            do { return try await work() } catch { guard current else { throw CancellationError() }; throw error }
        }
        let carry = opening && pickedSource == nil ? client.seriesTrackCarry(account: account, item: item, handoff: sync != nil) : nil
        let preferences = streamingPreferences, conversion = LookSettings.conversion
        // A direct file would start with its own embedded audio, ignoring the stream pinned in PlaybackInfo.
        let pinAudio = !isLive && audio != nil && audioStreams.count > 1
        let file = isLive || local != nil ? nil : RefusedFiles.name(account.server, source)
        let refused = file != nil && (file == turnedDown || RefusedFiles.has(file)), converted = forceTranscode || refused
        var next = try await owned { try await client.prepare(account: account, itemID: itemID, startTicks: startTicks, audioIndex: audio, subtitleIndex: subtitle,
                                                              forceTranscode: converted, mediaSourceID: pinned,
                                                              preferences: preferences, conversion: conversion, maxAudioChannels: tuning.maxAudioChannels, forceHLS: pinAudio, externalTextSubtitle: textSubtitle) }
        guard current else { await discard(next); throw CancellationError() }
        // The server may pick a default subtitle we didn't know about until now.
        if !textSubtitle, let chosen = next.subtitleIndex, chosen >= 0,
           let picked = next.source.mediaStreams.first(where: { $0.type == "Subtitle" && $0.index == chosen }), drawsText(picked) {
            await discard(next)
            guard current else { throw CancellationError() }
            let source = next.source.id
            next = try await owned { try await client.prepare(account: account, itemID: itemID, startTicks: startTicks, audioIndex: audio, subtitleIndex: chosen,
                                                              forceTranscode: converted, mediaSourceID: source, preferences: preferences, conversion: conversion, maxAudioChannels: tuning.maxAudioChannels, forceHLS: pinAudio, externalTextSubtitle: true) }
            guard current else { await discard(next); throw CancellationError() }
        }
        if opening { computedSubtitle = false }
        if let carry, let choice = try? await carry.resolve(target: next.source, audio: next.audioIndex ?? -1,
                                                            subtitle: next.subtitleIndex ?? -1, previous: previousEpisode), choice.changes, current {
            let selected = choice.subtitleIndex ?? next.subtitleIndex
            let text = next.source.mediaStreams.contains { $0.type == "Subtitle" && $0.index == selected && drawsText($0) }
            // Until the pinned request succeeds the first answer is still usable.
            if let pinned = try? await client.prepare(account: account, itemID: itemID, startTicks: startTicks,
                    audioIndex: choice.audioIndex ?? next.audioIndex, subtitleIndex: selected, forceTranscode: converted,
                    mediaSourceID: next.source.id, preferences: preferences, conversion: conversion, maxAudioChannels: tuning.maxAudioChannels, forceHLS: choice.audioIndex != nil || pinAudio, externalTextSubtitle: text) {
                guard current else { await discard(pinned); await discard(next); throw CancellationError() }
                if next.playSessionId != pinned.playSessionId { await discard(next) }
                next = pinned
                computedSubtitle = choice.subtitleComputed
                picks.carried(audio: choice.audioIndex != nil, subtitle: choice.subtitleIndex != nil && !choice.subtitleComputed)
            }
        }
        guard current else { await discard(next); throw CancellationError() }
        // An opened tuner source lists the headers the server sends upstream (an M3U tuner's User-Agent); the player
        // only ever fetches the server's own same-origin URL, so those never apply to it.
        next.refusedAsIs = refused
        let url: URL
        do {
            url = try await MediaRequests.settled(ServerPlaybackURL.make(decisionURL: next.url, server: account.server.url, token: account.accessToken,
                                                                         requiredHeaders: next.isLive ? [:] : next.headers), at: next.initialSeekSeconds)
            // Only while nothing plays: another track or quality is opened under the picture, which goes on meanwhile.
            if next.method == .transcode, !next.isLive, decision == nil || reconnectPaused != nil || player.currentItem?.status != .readyToPlay {
                beginning = next
                let asked = await MediaRequests.begin(url, at: next.initialSeekSeconds, session: client.session)
                if !current { asked?.cancel() }
                if beginning?.playSessionId == next.playSessionId { beginning = nil }
            }
        } catch { await discard(next); throw error }
        guard current else { await discard(next); throw CancellationError() }
        #if os(tvOS)
        // Before the new stream takes the old one's place, so a close during this wait finds the old one to stop.
        let previews = await makeScrubPreviews(next)
        guard current else { previews?.stop(); await discard(next); throw CancellationError() }
        #endif
        let previous = decision
        let wasPaused = reconnectPaused ?? (viewerPaused || (previous != nil && !isUnpaused && !forceTranscode && !tryingAgain))
        // The viewer moved on while the server was away: it starts there.
        let start = reconnectPaused == nil ? next.initialSeekSeconds : pendingSeek ?? next.initialSeekSeconds
        tryingAgain = false
        reconnectPaused = nil
        forcedTranscode = forceTranscode
        interruptQualityReadings()
        decision = next
        clock = PlayedClock(); streamPlayed = false; lastPing = Date(); patience = nil
        // PLAY-63: subtitles the server burns into the frame sit on the bars a zoom pushes off screen, so that path
        // never zooms. Text subtitles are drawn by the app and keep to the band.
        pictureZoom.setZoomable(subtitleTimingOffer != .burnedIn)
        // Not shown: log.
        log.notice("Negotiated item=\(next.itemID, privacy: .public) method=\(next.method.rawValue, privacy: .public) session=\(next.playSessionId ?? "none", privacy: .public)")
        notice = app.preferences.playback.showConversionNotice ? ConversionNotice.of(next, subtitleIndex: next.subtitleIndex ?? -1, device: DeviceIdentity.name, plays: .device) : nil
        noticeDismissed = false
        // An opened tuner source lists the headers the server sends upstream (an M3U tuner's User-Agent); the player
        // only ever fetches the server's own same-origin URL, so those never apply to it.
        #if os(tvOS)
        let playerItem = AVPlayerItem(asset: MediaRequests.asset(previews?.address ?? url))
        #else
        let playerItem = AVPlayerItem(asset: MediaRequests.asset(url))
        #endif
        playerItem.externalMetadata = metadata()
        installChapters(playerItem)
        applySubtitleStyle(playerItem)
        // SET-34. The player fills this while it plays; it still starts as soon as it can.
        if UserDefaults.standard.bool(forKey: LookSettings.loadAhead), !next.isLive { playerItem.preferredForwardBufferDuration = 180 }
        pendingSeek = start > 1 ? start : nil
        askedSeconds = start
        observe(playerItem)
        player.replaceCurrentItem(with: playerItem)
        // Before anything is loaded, so that nothing of the beginning is: the server would convert that first.
        // It isn't the viewer's own seek, which a group would follow.
        lastOwnSeek = Date()
        if start > 1 { playerItem.seek(to: CMTime(seconds: start, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero, completionHandler: nil) }
        #if os(tvOS)
        scrubPreviews?.stop()
        scrubPreviews = previews
        #endif
        liveOpened = Date(); liveReopens = 0
        // A live remux names no audio track (AudioStreamIndex=-1) yet copies the tuner's audio (OBSERVED), so only a
        // recorded item's "no audio" choice mutes.
        player.isMuted = next.audioIndex == -1 && !next.isLive
        // A group viewing starts paused; the server's command starts it on every device at once.
        if grouped || wasPaused || sleepTimer.asleep || waitsBehindPrelude(from: start) { syncExpectPlaying = false; player.pause() } else { player.play() }
        if let previous, previous.playSessionId != next.playSessionId {
            try? await client.stopEncoding(account: account, decision: previous)
        }
        if let previous, let owned = previous.ownedLiveStreamId, owned != next.ownedLiveStreamId {
            try? await client.closeLiveStream(account: account, liveStreamID: owned)
        }
        // From here the decision belongs to the viewing: a close or a newer load stops it.
        guard current else { return }
        loadCues(for: next)
    }

    // MARK: Trailers before a film (PLAY-36)

    @Published private(set) var prelude: Prelude?
    private var comingPrelude: Prelude?
    private var preludeAsked: Task<Void, Never>?

    /// Asked for beside the opening. What isn't here when the film could begin isn't waited for.
    private func askForPrelude(_ film: MediaItem) {
        // Not shown: Jellyfin item type.
        guard film.type == "Movie", LookSettings.preludesOn, sync == nil, !grouped, externalRoute == nil, app.remote.target == nil else { return }
        // Resumed, it goes on where it was.
        guard fromStart || (app.stops.place(account, film) ?? film.userData.playbackPositionTicks) == 0, (requestedStartTicks ?? 0) == 0 else { return }
        let account = self.account, client = self.client
        preludeAsked = Task { [weak self] in
            guard let found = try? await client.intros(account: account, itemID: film.id), !Task.isCancelled, let self, self.decision == nil, !self.finished else { return }
            let titles = found.filter { $0.id != film.id }
            guard !titles.isEmpty else { return }
            self.comingPrelude = self.makePrelude(titles)
            self.comingPrelude?.prepare()
        }
    }

    private func waitsBehindPrelude(from start: Double) -> Bool {
        if prelude != nil { return true }
        preludeAsked?.cancel(); preludeAsked = nil
        guard let coming = comingPrelude else { return false }
        comingPrelude = nil
        guard start <= 1, externalRoute == nil else { coming.stop(); return false }
        prelude = coming
        return true
    }

    /// Another title, or none.
    private func dropPrelude() {
        preludeAsked?.cancel(); preludeAsked = nil
        comingPrelude?.stop(); comingPrelude = nil
        prelude?.stop(); prelude = nil
    }

    private func makePrelude(_ titles: [MediaItem]) -> Prelude {
        let account = self.account, client = self.client, preferences = streamingPreferences, conversion = LookSettings.conversion, channels = tuning.maxAudioChannels
        return Prelude(titles) { title in
            let stream = try await client.prepare(account: account, itemID: title.id, subtitleIndex: -1, preferences: preferences, conversion: conversion, maxAudioChannels: channels)
            let url = try ServerPlaybackURL.make(decisionURL: stream.url, server: account.server.url, token: account.accessToken, requiredHeaders: stream.headers)
            return (stream, AVPlayerItem(asset: MediaRequests.asset(url)))
        } ended: { stream in
            Task { try? await client.stopEncoding(account: account, decision: stream) }
        } over: { [weak self] in
            guard let self, !self.finished else { return }
            self.prelude = nil
            self.askedAt = Date()
            if !self.sleepTimer.asleep { self.userPlay() }
        }
    }

    /// PLAY-20: the open stream's clock, looked at four times a second. Nothing is told about a viewing whose picture or
    /// sound hasn't moved: a start alone changes when the title was last watched, and a stop would move the viewer's place.
    func looked(at seconds: Double, playing: Bool) {
        guard !streamPlayed, !finished, error == nil else { return }
        clock = clock.next(positionMs: Int64(seconds * 1000), playing: playing)
        if clock.played { hasPlayed() }
    }

    private func hasPlayed() {
        // Not shown: log.
        log.notice("Plays after=\(Date().timeIntervalSince(self.askedAt), format: .fixed(precision: 1)) at=\(Int(self.currentSeconds))")
        opening = false
        streamPlayed = true
        viewingBegan = true
        reconnecting = false; loweringQuality = false
        reconnectTries = 0; streamBreaks = 0; starts = StartTries()
        if let turnedDown, decision?.isOriginal == false { RefusedFiles.add(turnedDown) }
        turnedDown = nil
        guard local == nil, !startTold, let decision else { return }
        startTold = true
        lastReport = Date()
        let account = self.account, client = self.client, paused = !isPlaying
        let report = reportable(decision), ticks = decision.serverPositionTicks(playerSeconds: place), silent = decision.audioIndex == -1
        reporting = Task {
            do {
                try await client.reportStart(account: account, decision: report, positionTicks: ticks, paused: paused, isMuted: silent)
                knowStart()
            } catch { log.error("A start report was lost: \(error.localizedDescription, privacy: .public)") }
        }
    }

    /// A start moves the server's date. It is read, so that a kept place doesn't take this device's own start for another's.
    private func knowStart() {
        guard !isLive else { return }
        let account = self.account, client = self.client, stops = app.stops, downloads = app.downloads, id = item.id
        Task { [weak self] in
            guard let data = try? await client.item(account: account, id: id).userData, let date = data.lastPlayedDate else { return }
            stops.started(account, itemID: id, date: date)
            downloads.onlineViewingStarted(account, itemID: id, data: data)
            if let self, self.item.id == id { self.item.userData.lastPlayedDate = date }
        }
    }

    /// The seek to a resume's place is over: it landed, or gave way to a seek of the viewer's. A file that is cut off before
    /// that place has nothing to play from there.
    func arrived(at target: Double, landed: Bool) {
        pendingSeek = nil
        if landed, target - currentSeconds > 1, endedEarly(at: target) { cutOff(at: target) }
    }

    private func endedEarly(at target: Double) -> Bool {
        !isLive && PlaybackStops.endedEarly(played: streamPlayed, requestedTicks: Ticks.from(seconds: target), runtimeTicks: decision?.source.runTimeTicks ?? item.runTimeTicks)
    }

    /// PLAY-20: a stream that ends before anything of it played isn't a finished viewing. The server is asked to convert
    /// the title from the same place, and if that is no better the viewer is told; it is never marked as watched.
    private func cutOff(at target: Double) {
        guard !finished, error == nil else { return }
        pendingSeek = target
        guard local == nil, decision?.isOriginal != false, !triedTranscodeFallback else {
            pauseHereOnly()
            picks.failed()
            error = tr("This file stops before the place you left off. Try another version, or play it from the start.")
            reportFailure()
            return
        }
        convert(from: target)
    }

    /// The file itself doesn't play: once in a viewing, the server is asked to convert it.
    private func convert(from seconds: Double) {
        triedTranscodeFallback = true
        reconnecting = false
        let audio = selectedAudio, subtitle = selectedSubtitle
        Task {
            do { try await load(startTicks: Ticks.from(seconds: seconds), audio: audio, subtitle: subtitle, forceTranscode: true) }
            catch is CancellationError {}
            catch { openingFailed(error, audio: audio, subtitle: subtitle, forced: true) }
        }
    }

    #if os(tvOS)
    /// The system scrubber's pictures, for a stream the server repackages or converts. Nothing here can stop the film: when
    /// they can't be had in time it opens as it is.
    private var scrubPreviews: ScrubPreviews?
    var systemPreviews: Bool { scrubPreviews != nil }
    private func makeScrubPreviews(_ decision: PlayDecision) async -> ScrubPreviews? {
        guard decision.method != .directPlay, !decision.isLive, local == nil, let source = decision.source.id,
              let url = try? ServerPlaybackURL.make(decisionURL: decision.url, server: account.server.url, token: account.accessToken, requiredHeaders: decision.headers),
              // The player sends an address's own headers to that address only, and this playlist would come from here.
              HeaderStore.fields(for: url).isEmpty else { return nil }
        for _ in 0..<20 where !extrasRead { try? await Task.sleep(for: .milliseconds(25)) }
        guard let info = PlaybackExtras.chooseTrickplay(item: item, mediaSourceID: source, preferredWidth: 320),
              let ticks = decision.source.runTimeTicks ?? item.runTimeTicks, ticks > 0 else { return nil }
        let previews = ScrubPreviews(master: url, pictures: .init(item: item, source: source, info: info, seconds: Ticks.seconds(ticks), account: account, client: client))
        return await previews.start() ? previews : nil
    }
    #endif

    /// Releases a negotiation nobody will play: its encoder, and a live source this client opened.
    private func discard(_ decision: PlayDecision) async {
        try? await client.stopEncoding(account: account, decision: decision)
        if let owned = decision.ownedLiveStreamId { try? await client.closeLiveStream(account: account, liveStreamID: owned) }
    }

    /// Ends the viewing: reports where the viewer stopped, tells the server to stop converting, refreshes the catalog.
    /// In a group the device stays a member (SYN-08) unless `reason` leaves.
    func close(reason: SyncCloseReason = .CLOSE, reportPlayed: Bool = false) {
        guard !finished else { return }
        keepPicks(leaving: true)
        if let box = syncRenderer {
            if replacedBySync { app.syncPlay.engine.unbind(box) } else { app.syncPlay.engine.closeViewing(box, reason: reason) }
            app.syncPlay.changed()
        }
        finished = true
        dropPrelude()
        endReconnect()
        #if os(tvOS)
        scrubPreviews?.stop()
        #endif
        timerTask?.cancel(); extrasTask?.cancel(); markerTask?.cancel(); stallTask?.cancel(); lookTask?.cancel(); readingOn?.cancel()
        generation += 1
        dropBeginning()
        let decision = self.decision
        let seconds = place
        let durationMs = Int64(duration * 1000)
        player.pause()
        player.replaceCurrentItem(with: nil)
        cueTask?.cancel(); countdownTask?.cancel(); liveTask?.cancel(); transitionTask?.cancel()
        pictureZoom.stop()
        detachObservers()
        nowPlaying.detach()
        if app.activeController === self { app.activeController = nil }
        let account = self.account, client = self.client, app = self.app
        let naturalEnd = reason == .NATURAL_END || reachedNaturalEnd
        let runtimeTicks = durationMs > 0 ? durationMs * 10_000 : item.runTimeTicks
        if let local {
            let ms = PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs)
            // One that never played has no place to keep.
            if viewingBegan {
                if durationMs > 0 && ms == durationMs { app.downloads.recordCompleted(local.accountKey, itemID: local.entry.itemId) }
                else { app.downloads.recordViewing(local.accountKey, itemID: local.entry.itemId, positionTicks: ms * 10_000) }
            }
            // Display only: a download's stop goes to the local outbox, not straight to the server, so the pages keep showing
            // it until the server says something newer about the item (its synced progress, another device).
            let itemID = local.entry.itemId
            let token = viewingBegan
                ? app.stopReported(itemID: itemID, type: item.type, positionTicks: ms * 10_000, runtimeTicks: runtimeTicks, naturalEnd: naturalEnd)
                : nil
            app.player = nil
            Task {
                await app.downloads.sync(local.accountKey)
                if let token { app.stopReportLanded(itemID: itemID, token: token, acknowledged: false) } else { app.catalogChanged() }
            }
            return
        }
        let itemID = item.id
        // Display only: armed before the player closes, so the page it returns to shows this stop from its first frame.
        let token = decision != nil && !isLive && viewingBegan && item.type != "TvChannel"
            ? app.stopReported(itemID: itemID, type: item.type,
                               positionTicks: PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs) * 10_000,
                               runtimeTicks: runtimeTicks, naturalEnd: naturalEnd, next: nextEpisode)
            : nil
        let reports = PlaybackStops.reports(started: viewingBegan, failed: false, live: isLive), reporting = self.reporting
        let stop = reports ? keepStop(itemID, decision, positionTicks: PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs) * 10_000,
                                      runtimeTicks: runtimeTicks, naturalEnd: naturalEnd) : nil
        Task {
            await reporting?.value
            var acknowledged = false
            if let decision {
                let ms = PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs)
                // First: the server answers a stop only once it has thrown its conversion away, which takes it seconds.
                try? await client.stopEncoding(account: account, decision: decision, timeout: 3)
                if reports { acknowledged = (try? await client.reportStopped(account: account, decision: decision, positionTicks: ms * 10_000)) != nil }
                // A grouped natural end reports Played once, after Stopped (sync-completion-reporting).
                if reportPlayed { _ = try? await client.played(account: account, itemID: itemID, value: true) }
                // LIVE-04: the stopped report carried LiveStreamId; then the stream this client opened is closed.
                if let owned = decision.ownedLiveStreamId { try? await client.closeLiveStream(account: account, liveStreamID: owned) }
            }
            if let stop { app.stops.answered(stop, taken: acknowledged); app.stops.sendAgain(app: app) }
            app.downloads.onlineViewingStopped(account: account, itemID: itemID)
            if let token { app.stopReportLanded(itemID: itemID, token: token, acknowledged: acknowledged) } else { app.catalogChanged() }
        }
        app.player = nil
    }

    // MARK: Controls

    var currentSeconds: Double {
        let t = player.currentTime().seconds
        return t.isFinite ? t : position
    }

    /// Where this viewing is, also while its stream is still opening or after it failed: the player says 0 then, and a 0
    /// sent to the server would take the viewer's place in the film away.
    var place: Double {
        if let pendingSeek { return pendingSeek }
        return player.currentItem?.status == .readyToPlay ? currentSeconds : position
    }

    // MARK: Why nothing comes (PLAY-66)

    private enum ServerWait { case preparing, stalled, lowering, reconnecting, failed }
    /// Looked up while the player waits or has failed; nil when it doesn't, or isn't known yet.
    @Published private(set) var reach: ServerReach?
    /// This wait has lasted long enough to call a server that answers slow.
    @Published private var waitedLong = false
    /// Its answer came within a few seconds.
    @Published private var answersAtOnce = false
    private static var loadingSlowly: String { tr("Loading slowly. Still trying…") }
    /// The server is still looked for.
    @Published private var watching = true
    private var lookedFor: ServerWait?, lookTask: Task<Void, Never>?
    private static var unreached: String { tr("Couldn't reach your server. Check your connection and try again.") }

    /// What the player waits for the server with. A copy on this device never does.
    private var serverWait: ServerWait? {
        guard local == nil, !finished else { return nil }
        if error != nil { return .failed }
        if reconnecting { return .reconnecting }
        if loweringQuality { return .lowering }
        if opening { return .preparing }
        return isBuffering ? .stalled : nil
    }

    private func reachText(failed: Bool) -> String? {
        guard let reach, reach.lost || waitedLong else { return nil }
        return reach.playbackText(failed: failed, played: viewingBegan, watching: watching && !isLive, device: "this " + DeviceIdentity.name, serverName: account.server.name)
    }

    /// Once a second: a wait that began, changed or ended.
    private func followWait() {
        let wait = serverWait
        guard wait != lookedFor else { return }
        lookedFor = wait
        lookTask?.cancel()
        guard let wait else { reach = nil; waitedLong = false; return }
        waitedLong = false; watching = true
        lookTask = Task { [weak self] in await self?.lookForServer(wait) }
    }

    /// While `wait` lasts, looks for the server and tells the viewer which of the three it is. One that was gone and is back is
    /// asked for the title at once, from the same place.
    private func lookForServer(_ wait: ServerWait) async {
        if wait == .preparing || wait == .stalled { try? await Task.sleep(for: .seconds(3)) }
        let since = ProcessInfo.processInfo.systemUptime
        var looks = 0, missed = 0
        while !Task.isCancelled {
            let before = reach, asked = ProcessInfo.processInfo.systemUptime
            let now = await client.look(account.server, network: app.downloads.networkUp)
            guard !Task.isCancelled, lookedFor == wait else { return }
            answersAtOnce = ProcessInfo.processInfo.systemUptime - asked < 4
            looks += 1
            missed = now.lost ? missed + 1 : 0
            let waited = ProcessInfo.processInfo.systemUptime - since
            // One look that failed can be a busy server.
            if now != .unreachable || missed > 1 || wait == .failed || wait == .reconnecting {
                // Not shown: log.
                if now != before { log.notice("Server reach=\(now.rawValue, privacy: .public)"); reach = now }
                if now.lost, wait == .lowering {
                    // What was measured was the connection going, not its speed.
                    loweringQuality = false; loweredEstimate = nil
                    interruptQualityReadings()
                } else if !now.lost, before?.lost == true {
                    app.stops.sendAgain(app: app)
                    if wait == .failed, !isLive { retry(asLeft: true); return }
                    if wait == .reconnecting { askAgainNow?() }
                }
            }
            if waited >= 10 { waitedLong = true }
            guard let next = PlaybackReconnect.lookMs(looks: looks, forMs: Int64(waited * 1000), network: now != .noNetwork) else { watching = false; return }
            try? await Task.sleep(for: .milliseconds(next))
        }
    }

    /// PLAY-02. AVPlayer waits about a minute for a server that sends nothing, and its answer then reads as a file that
    /// can't play, which asked the same silent server to convert it.
    private func watchServer() {
        stallTask?.cancel()
        guard local == nil else { return }
        stallTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                guard let self, !self.finished else { return }
                self.checkServer()
            }
        }
    }

    private func checkServer() {
        followWait()
        if error == nil, let decision {
            if startTold {
                // The player's clock stops with the picture, and the server still wants to hear from a paused viewing.
                if !isPlaying { reportProgress(force: false) }
            } else if decision.method == .transcode, Date().timeIntervalSince(lastPing) >= 10 {
                lastPing = Date()
                let account = self.account, client = self.client
                Task { try? await client.keepEncoding(account: account, decision: decision) }
            }
        }
        let playing = player.currentItem
        let bytes = playing?.accessLog()?.events.reduce(0.0) { $0 + Double(max(0, $1.numberOfBytesTransferred)) } ?? 0
        let loaded = playing?.loadedTimeRanges.map(\.timeRangeValue.duration.seconds).filter(\.isFinite).reduce(0, +) ?? 0
        let step = stall.step(waiting: isBuffering && error == nil && !isLive && !grouped && reconnectPaused == nil, arrived: bytes + loaded)
        checkBandwidth()
        checkNetwork()
        waitingLine = switch step {
        case .still: Self.loadingSlowly
        case .silent: tr("Waiting for the server to send this title. You can go back and try again.")
        // Asked once more: what was said stays.
        case .quiet: starts.waited && !startTold && isBuffering ? tr("Waiting for the server to send this title. You can go back and try again.") : nil
        case .stop: nil
        }
        if let playing, takesTooLong(playing, bytes: bytes) {
            if !startFailed(.slow) { silent(tr("The video stopped loading. Try again, or go back.")) }
            return
        }
        guard step == .stop else { askServer(); return }
        if startTold { stoppedLoading() } else { sentNothing() }
    }

    private func sentNothing(cut: Bool = false) {
        if !startFailed(cut ? .cut : .silent) { silent(tr("The server hasn't sent any of this title. Try again, or go back.")) }
    }

    /// PLAY-02, once a second until the picture stands: an original that has all it needs, or gets less than it plays, isn't
    /// waited for without end. How long the server may send nothing is the stall watch's business.
    private func takesTooLong(_ playing: AVPlayerItem, bytes: Double) -> Bool {
        guard let decision, decision.isOriginal, isBuffering, !startTold, error == nil, !isLive, !grouped, reconnectPaused == nil, externalRoute == nil
        else { patience = nil; return false }
        if patience == nil {
            let needed = PlaybackQuality.streamBitrate(method: decision.method.rawValue, url: decision.url.absoluteString, source: decision.source) ?? decision.source.bitrate.flatMap(Int.init(exactly:))
            patience = StartPatience(neededBitsPerSecond: needed.map(Int64.init), stuckSeconds: starts.stuckSeconds)
            sentBefore = bytes
        }
        let has = playing.isPlaybackLikelyToKeepUp || playing.isPlaybackBufferFull, came = max(0, bytes - sentBefore)
        sentBefore = bytes
        return patience?.second(answered: has || stall.silence == 0, opened: playing.status == .readyToPlay, taking: !has, bytes: Int64(came)) == .convert
    }

    /// An attempt to start this title came to nothing; true when another is on its way, with the same version, tracks and place.
    private func startFailed(_ end: StartTries.End, converting: Bool = false) -> Bool {
        guard !startTold, !finished, error == nil, local == nil, !isLive, !grouped, let decision else { return false }
        let playing = converting ? nil : player.currentItem, loaded = playing?.loadedTimeRanges.contains { $0.timeRangeValue.duration.seconds > 0 } ?? false
        // A playlist isn't film; of a plain file every byte is.
        let sent = loaded || (decision.method == .directPlay && (playing?.accessLog()?.events.contains { $0.numberOfBytesTransferred > 0 } ?? false))
        let next = starts.next(converting || !decision.isOriginal ? .conversion : .original, end, sent: sent)
        // Not shown: log.
        log.notice("Start came to nothing end=\(end.rawValue, privacy: .public) sent=\(sent) next=\(next.rawValue, privacy: .public)")
        // Nothing has played, so the place is where the stream was sent.
        let here = pendingSeek ?? askedSeconds, audio = selectedAudio, subtitle = selectedSubtitle
        guard next != .stop else { return false }
        // The failed stream goes at once: left there it would fail again while the server prepares the next one. Until that is
        // here the clocks stand, and Pause and Play say how it opens.
        let paused = reconnectPaused ?? viewerPaused, covered = opening
        pendingSeek = here
        retireStream()
        reconnectPaused = paused; isBuffering = true; opening = covered
        stall = StallWatch(); patience = nil
        if next == .convert { convert(from: here) } else { Task { await renegotiate(audio: audio, subtitle: subtitle) } }
        return true
    }

    /// PLAY-66: what was loaded has played and nothing more comes. The player never says so for a plain file, and not for some
    /// time for a converted one, so the server is asked whether it is there. One that answers and still sends nothing of a
    /// plain file has let go of it, as after a restart; a conversion can take its time.
    private func askServer() {
        guard startTold, !asking, stall.silence >= 3, let decision else { return }
        asking = true
        let mine = generation, server = account.server
        Task {
            let answers = await client.reached(server)
            asking = false
            guard mine == generation, !finished, error == nil, isBuffering, stall.silence >= 3 else { return }
            if !answers || (decision.method != .transcode && stall.silence >= StallWatch.speaks) { stoppedLoading() }
        }
    }

    /// The stream broke off with the picture under way: the film waits at its place, unfinished, and nothing follows it. It is
    /// asked for again as it was; one that keeps breaking off while the server answers is a file that doesn't play.
    private func stoppedLoading() {
        guard !finished, error == nil, reconnectPaused == nil else { return }
        streamBreaks += 1
        if streamBreaks <= PlaybackReconnect.streamBreaks, reconnect(audio: selectedAudio, subtitle: selectedSubtitle, forced: forcedTranscode) { return }
        if startTold, local == nil, !isLive, decision?.isOriginal != false, !triedTranscodeFallback { let here = place; pendingSeek = here; convert(from: here); return }
        silent(tr("The video stopped loading. Try again, or go back."))
    }

    /// AUTH-25: the system's player goes on asking wherever the address leads, with the sign-in in it. Where somebody else has it now, the
    /// film is taken out and asked for again, which waits for the right server.
    private func networkChanged() {
        guard !finished, local == nil, error == nil, decision != nil else { return }
        let mine = generation, server = account.server
        Task {
            guard await SignInGate.taken(server), mine == generation, !finished else { return }
            // Not shown: log.
            log.notice("Another machine has the server's address")
            if reconnect(audio: selectedAudio, subtitle: selectedSubtitle, forced: forcedTranscode) { player.replaceCurrentItem(with: nil) } else { silent(words(for: ClientError.network)) }
        }
    }

    /// Play and a jump beyond what is loaded open new lines, perhaps on another network than the film was opened on.
    private func whenOurs(_ go: @escaping () -> Void) {
        let server = account.server
        guard local == nil, !SignInGate.isOpen(server) else { return go() }
        let mine = generation
        Task {
            let taken = await SignInGate.taken(server)
            guard mine == generation, !finished else { return }
            if taken { networkChanged() } else { go() }
        }
    }

    /// Asks for the same file, tracks and place again after a wait; false when it is over.
    func reconnect(audio: Int?, subtitle: Int, forced: Bool) -> Bool {
        guard !finished, local == nil, let wait = PlaybackReconnect.waitMs(tries: reconnectTries, played: startTold, live: isLive) else { return false }
        reconnectTries += 1
        let paused = reconnectPaused ?? viewerPaused
        // Not shown: log.
        log.notice("Reconnecting try=\(self.reconnectTries) waitMs=\(wait)")
        retireStream(keepsPicture: true)
        reconnectPaused = paused
        reconnecting = true
        loweringQuality = false
        isBuffering = true
        // The wait counts from the last time the server was asked, so one that never answers doesn't stretch the five minutes.
        let since = reconnectTries == 1 ? 0 : Date().timeIntervalSince(lastAsked)
        let seconds = max(0, Double(wait) / 1000 * Self.reconnectSecond - since)
        reconnectTimer?.cancel()
        reconnectTimer = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            guard !Task.isCancelled, let self else { return }
            self.lastAsked = Date()
            let there = await self.client.reached(self.account.server)
            guard !Task.isCancelled, self.reconnectPaused != nil else { return }
            self.askAgainNow = nil
            // Its own task: opening cancels this one.
            Task {
                if there { await self.renegotiate(audio: audio, subtitle: subtitle, forced: forced) }
                else { self.openingFailed(ClientError.network, audio: audio, subtitle: subtitle, forced: forced) }
            }
        }
        askAgainNow = { [weak self] in
            guard let self, self.reconnectPaused != nil else { return }
            self.askAgainNow = nil
            self.reconnectTimer?.cancel()
            self.lastAsked = Date()
            Task { await self.renegotiate(audio: audio, subtitle: subtitle, forced: forced) }
        }
        return true
    }

    /// The server is back before the next try is due.
    private var askAgainNow: (() -> Void)?

    private func endReconnect() {
        reconnectTimer?.cancel(); reconnectTimer = nil; askAgainNow = nil
        reconnectPaused = nil
        reconnecting = false; loweringQuality = false
        reconnectTries = 0; streamBreaks = 0
    }

    /// A film that had played and got no answer is asked for again; anything else is said.
    private func openingFailed(_ problem: Error, audio: Int?, subtitle: Int, forced: Bool = false) {
        guard !finished else { return }
        let unanswered = PlaybackReconnect.unanswered(problem)
        if unanswered, reconnect(audio: audio, subtitle: subtitle, forced: forced) { return }
        if forced, startFailed(unanswered ? .silent : .broke, converting: true) { return }
        let why = words(for: problem)
        if reconnectPaused != nil { silent(why); return }
        picks.failed()
        loweringQuality = false
        error = why
    }

    /// A pause of this device's own making (another stream, a file that ends early): a group isn't asked to pause with it.
    private func pauseHereOnly() {
        syncExpectPlaying = false
        player.pause()
    }

    /// Lets go of the open stream and keeps the place. Its last picture can stay up until another stream takes over.
    private func retireStream(keepsPicture: Bool = false) {
        pendingSeek = isLive ? nil : place
        generation += 1
        holdFast(false)
        retireItemObservers()
        pauseHereOnly()
        if !keepsPicture { player.replaceCurrentItem(with: nil) }
        countdownTask?.cancel(); nextCountdown = nil; nextQuiet = false
        pictureZoom.release()
    }

    private func silent(_ why: String) {
        retireStream()
        endReconnect()
        isBuffering = false
        picks.failed()
        error = why
        reportFailure()
    }

    /// The longest this stream has said it is. When pieces of a converted film can't be had, the player drops them from its
    /// length and calls the last one it got the end, so a length that shrinks isn't believed.
    private var streamLength = 0.0
    #if DEBUG
    private static var lost = false
    #endif

    func streamIs(_ seconds: Double) {
        guard seconds.isFinite, seconds > 0 else { return }
        streamLength = max(streamLength, seconds)
        duration = isLive ? seconds : streamLength
        viewingChanged()
    }

    /// An end well short of the stream's length is a stream that was cut. A file's length is its own, whatever the server
    /// thinks. The list of a converted film is made from the title's length, so one that closes early was cut as well, with
    /// no piece missing.
    private var brokeOff: Bool {
        guard !isLive, local == nil, let decision else { return false }
        let own = streamLength > 0 ? decision.serverPositionTicks(playerSeconds: streamLength) : 0
        let length = decision.url.pathExtension == "m3u8" ? max(own, decision.source.runTimeTicks ?? item.runTimeTicks ?? 0) : own
        return PlaybackStops.brokeOff(cut: length > 0, playedToTicks: decision.serverPositionTicks(playerSeconds: place), runtimeTicks: length)
    }

    private func reportFailure() {
        guard let decision else { return }
        let ticks = Ticks.from(seconds: place), account = self.account, client = self.client, before = reporting
        let failed = PlaybackStops.failed(started: viewingBegan, failed: true, live: isLive, runtimeTicks: decision.source.runTimeTicks ?? item.runTimeTicks)
        // A try after this is a start of its own.
        startTold = false
        reporting = Task {
            await before?.value
            try? await client.reportStopped(account: account, decision: decision, positionTicks: ticks, failed: failed)
        }
    }

    /// SYN-10: the server accepted the Leave the viewer chose for AirPlay; external playback is allowed again.
    func airPlayAfterLeaving() {
        guard !finished else { return }
        player.allowsExternalPlayback = true
        routePickerPending = true
    }

    /// The group's newer entry replaces this viewing; that isn't the viewer closing playback.
    func closeReplacedBySync() { replacedBySync = true; close() }

    /// Native play intent (Jellyfin's IsPlaying): set while buffering too.
    var isUnpaused: Bool { reconnectPaused.map { !$0 } ?? (player.rate != 0) }

    func togglePlay() {
        if let prelude { prelude.toggle(); return }
        isUnpaused || isPlaying ? userPause() : userPlay()
    }

    /// The viewer's own Play and Pause. In a group they ask the server, which moves every device (SYN-03).
    func userPlay(origin: SyncControlOrigin = .viewer) {
        lastControlOrigin = origin
        if let prelude { prelude.play(); return }
        // LIVE-05: a paused buffer that slid out of the window can only resume at the live point.
        if isLive, live.expired { goLive(); return }
        if grouped { app.syncPlay.engine.requestUnpause(); return }
        viewerPaused = false
        if reconnectPaused != nil { reconnectPaused = false; return }
        whenOurs { [weak self] in if self?.viewerPaused == false { self?.player.play() } }
    }

    func userPause(origin: SyncControlOrigin = .viewer) {
        lastControlOrigin = origin
        if let prelude { prelude.pause(); return }
        if grouped { app.syncPlay.engine.requestPause(); return }
        viewerPaused = true
        if reconnectPaused != nil { reconnectPaused = true; return }
        player.pause()
        holdFast(false)
    }

    func seek(to seconds: Double, origin: SyncControlOrigin = .viewer) {
        guard prelude == nil else { return }
        if isLive {
            // LIVE-05: only inside the measured window and never past the live point.
            if let target = live.clampedSeek(seconds), abs(target - currentSeconds) > 0.25 { nativeSeek(target) }
            return
        }
        let target = max(0, duration > 0 ? min(seconds, duration - 1) : seconds)
        if reconnectPaused != nil, !grouped {
            // Nothing plays to seek in: what is asked for again starts there.
            pendingSeek = target; position = target
            return
        }
        let ready = player.currentItem?.status == .readyToPlay && pendingSeek == nil
        switch seekGate.seek(millis: Int64(target * 1000), origin: origin, grouped: grouped, ready: ready || !grouped) {
        case let .native(ms)?: nativeSeek(Double(ms) / 1000)
        case let .group(ms)?: app.syncPlay.engine.requestSeek(ticks: (decision?.serverPositionTicks(playerSeconds: Double(ms) / 1000)) ?? ms * 10_000)
        case nil: break
        }
    }

    fileprivate func nativeSeek(_ target: Double, asked: Bool = false, then: ((Bool) -> Void)? = nil) {
        let mine = generation
        position = target
        askedSeconds = target
        heldAtEnd = false
        if !asked {
            seekAsks += 1
            let ask = seekAsks
            // While the server is asked who it is, a later jump takes this one's place.
            if local == nil, !SignInGate.isOpen(account.server) {
                return whenOurs { [weak self] in
                    if ask == self?.seekAsks { self?.nativeSeek(target, asked: true, then: then) } else { then?(false) }
                }
            }
        }
        // PLAY-26: what was short before a skip says nothing about the place it leads to.
        interruptQualityReadings()
        ownSeeks += 1
        lastOwnSeek = Date()
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] landed in
            Task { @MainActor in
                guard let self else { return }
                self.ownSeeks = max(0, self.ownSeeks - 1)
                self.lastOwnSeek = Date()
                // One that ends after a newer stream was asked for says nothing about that one.
                if mine == self.generation { then?(landed) }
                self.reportProgress(force: true)
                self.syncNotify()
            }
        }
    }

    func skip(by seconds: Double) { seek(to: (reconnectPaused == nil ? currentSeconds : place) + seconds) }

    func skipSegment() {
        guard let segment = skippable else { return }
        seek(to: Double(segment.endMs) / 1000)
        skippable = nil
    }

    func selectAudio(_ index: Int) {
        guard index != selectedAudio else { choseAgain(.audio); return }
        if local != nil { selectLocalAudio(index); return }
        picks.pick(.audio, at: currentSeconds, reopens: true, current: selectedSubtitle); starts = StartTries()
        Task { await renegotiate(audio: index, subtitle: selectedSubtitle) }
    }

    func selectSubtitle(_ index: Int) {
        guard index != selectedSubtitle else { choseAgain(.subtitle); return }
        computedSubtitle = false
        if let local { localSubtitle = index; loadLocalCues(local); return }
        guard let decision else { return }
        let current = subtitleStreams.first { $0.index == selectedSubtitle }
        let next = subtitleStreams.first { $0.index == index }
        let currentLocal = current.map(drawsText) ?? true
        let nextLocal = next.map(drawsText) ?? true
        // Moving between text subtitles (or turning them off) needs no new stream: the video doesn't change.
        if currentLocal && nextLocal && reconnectPaused == nil {
            picks.pick(.subtitle, at: currentSeconds, reopens: false, current: selectedSubtitle)
            var updated = decision
            updated.subtitleIndex = index
            self.decision = updated
            loadCues(for: updated)
            reportProgress(force: true)
            return
        }
        picks.pick(.subtitle, at: currentSeconds, reopens: true, current: selectedSubtitle); starts = StartTries()
        Task { await renegotiate(audio: selectedAudio, subtitle: index) }
    }

    /// PLAY-23: picking the track that already plays changes nothing on screen and makes it the viewer's choice.
    private func choseAgain(_ kind: ViewerPicks.Kind) {
        guard local == nil, decision != nil else { return }
        if kind == .subtitle { computedSubtitle = false }
        picks.pick(kind, at: currentSeconds, reopens: false, current: selectedSubtitle)
        // Picked again because nothing came of it the first time.
        if kind == .subtitle, subtitleFailed, let decision { loadCues(for: decision) }
        reportProgress(force: true)
    }

    /// Keeps a track picked in the player as this title's choice once it has played (PLAY-65).
    private func keepPicks(leaving: Bool = false) {
        guard local == nil, error == nil, viewingBegan, player.currentItem?.status == .readyToPlay, let source = decision?.source else { return }
        if let now = picks.settled(at: currentSeconds, leaving: leaving, source: source, audio: selectedAudio, subtitle: selectedSubtitle,
                                   arrived: subtitleArrived) {
            PlayChoiceStore.save(account, item.id, now)
        }
    }

    /// PLAY-11: what the Subtitles menu offers for timing: nothing with subtitles Off, one line for a picture track the
    /// server burns into the video, otherwise Earlier/Reset/Later for the captions this app draws.
    enum SubtitleTimingOffer: Equatable { case none, burnedIn, adjustable }
    var subtitleTimingOffer: SubtitleTimingOffer {
        guard selectedSubtitle >= 0 else { return .none }
        if local != nil { return .adjustable }
        guard let stream = subtitleStreams.first(where: { $0.index == selectedSubtitle }) else { return .none }
        return drawsText(stream) ? .adjustable : .burnedIn
    }

    /// Earlier (-1), Later (+1) or Reset (0); the caption on screen follows at once, paused or playing.
    func adjustSubtitleTiming(_ direction: Int) {
        subtitleDelayMs = direction == 0 ? 0 : SubtitleTiming.step(subtitleDelayMs, by: direction)
        if !cues.isEmpty {
            cue = TextSubtitles.text(cues: cues, positionMs: SubtitleTiming.cueTime(positionMs: Int64(currentSeconds * 1000), delayMs: subtitleDelayMs))
        }
    }

    private func renegotiate(audio: Int?, subtitle: Int, forced: Bool = false) async {
        let ticks = Ticks.from(seconds: place)
        do { try await load(startTicks: ticks, audio: audio, subtitle: subtitle, forceTranscode: forced); picks.opened(at: Ticks.seconds(ticks)) }
        catch is CancellationError {}
        catch { openingFailed(error, audio: audio, subtitle: subtitle, forced: forced) }
    }

    /// SUB-DL-04: a subtitle downloaded mid-viewing. The server renumbers streams when it adds an external file, so
    /// the controller takes the refreshed list and reopens at the current place with the remapped audio and new track.
    func adoptDownloadedSubtitle(_ adopted: AdoptedSubtitle, streams: [MediaStream]) {
        guard local == nil, var updated = decision else { return }
        computedSubtitle = false
        updated.source.mediaStreams = streams
        decision = updated
        // The server renumbered the streams, so the one before has no number to go back to.
        picks.pick(.subtitle, at: currentSeconds, reopens: true, current: -1)
        Task { await renegotiate(audio: adopted.audioIndex >= 0 ? adopted.audioIndex : selectedAudio, subtitle: adopted.subtitleIndex) }
    }

    /// What the subtitle panel searches for from the player: only server playback, never a download or live channel.
    var subtitleDownloadTarget: RemoteSubtitleTarget {
        // Not shown: Jellyfin item types.
        RemoteSubtitleTarget(itemID: item.id, itemType: item.type, playable: local == nil && !["TvChannel", "Program"].contains(item.type) && decision != nil,
                             mediaSourceID: source?.id, streams: source?.mediaStreams ?? [], selectedAudio: selectedAudio ?? -1)
    }

    /// The player was stopped for the message, not by the viewer: Try again plays.
    private var tryingAgain = false

    /// The same title, version and tracks from the place it stopped, as the original file first.
    func retry() { retry(asLeft: false) }

    /// `asLeft`: nobody pressed Try again, so a film the viewer had paused stays paused.
    private func retry(asLeft: Bool) {
        error = nil
        tries += 1
        stall = StallWatch(); waitingLine = nil
        if !asLeft { starts = StartTries(); turnedDown = nil; RefusedFiles.forget(RefusedFiles.name(account.server, source)) }
        tryingAgain = !(asLeft && viewerPaused)
        if !asLeft { viewerPaused = false }
        endReconnect()
        triedTranscodeFallback = false
        if local == nil, decision == nil {
            // Nothing has opened yet, so there are no tracks or place to go back to: the opening starts over,
            // and an answer to the first one that comes late after all opens nothing.
            generation += 1
            dropBeginning()
            isBuffering = true
            if let coming { openNext(coming.id, previousEpisode: coming.previous) } else { started = false; Task { await start() } }
            return
        }
        Task { await renegotiate(audio: selectedAudio, subtitle: selectedSubtitle) }
    }

    // MARK: What the viewer can pick without leaving the player (PLAY-67)

    /// What the strip under the controls holds now; the system's own Chapters tab shows chapters on Apple TV.
    var strip: Catalog.PlayerStrip? {
        guard !isLive else { return nil }
        return Catalog.playerStrip(item: item, chapters: chapters.count, alone: local == nil && !grouped, inList: list != nil)
    }
    @Published private(set) var seasonEpisodes: [MediaItem] = []
    private var seasonRead: String?
    private var seasonRevision = -1

    /// The titles to pick from, and which one plays.
    var stripTitles: (name: String, titles: [MediaItem], now: Int?) {
        switch strip {
        // For translators: the movies or episodes in the list being played.
        case .titles: return (list?.name ?? tr("Titles"), list?.titles ?? [], list?.place(of: item.id))
        case .episodes:
            let titles = seasonRead == item.seasonId ? seasonEpisodes : []
            return (item.seasonName ?? tr("Episodes"), titles, titles.firstIndex { $0.id == item.id })
        default: return ("", [], nil)
        }
    }

    /// Reads the season once, and again when something in it was watched since.
    func readStrip() async {
        guard strip == .episodes, let show = item.seriesId, let season = item.seasonId,
              seasonRead != season || seasonRevision != app.catalogRevision else { return }
        let revision = app.catalogRevision
        guard let found = try? await client.episodes(account: account, seriesID: show, seasonID: season), item.seasonId == season else { return }
        seasonEpisodes = found.filter { !$0.isMissing || $0.id == item.id }
        seasonRead = season; seasonRevision = revision
    }

    /// Plays the title at `place` from where the viewer left it; a list goes on from there. False for the one already playing.
    @discardableResult func pick(_ place: Int) -> Bool {
        let shown = stripTitles
        guard shown.titles.indices.contains(place), place != shown.now, !grouped, local == nil else { return false }
        if strip == .titles { list?.choose(place) }
        ViewerInput.shared.record()
        playNext(shown.titles[place])
        return true
    }

    /// PLAY-18: the card's Play now, its countdown and the end complete the episode; a Next while it isn't due keeps resume.
    private func completes(at seconds: Double) -> Bool {
        PlaybackExtras.nextCompletes(
            positionMs: Int64(seconds * 1000), durationMs: Int64(duration * 1000), segments: segments,
            earlyNext: tuning.earlyNext(hasPostCreditsScene: true), ended: reachedNaturalEnd, episode: item.type == "Episode")
    }

    /// The title that follows, or the one the viewer picked.
    func playNext(_ picked: MediaItem? = nil) {
        if local != nil { playNextLocal(); return }
        if grouped { app.syncPlay.engine.requestNext(); return }
        guard let next = picked ?? nextEpisode else { return }
        keepPicks(leaving: true)
        countdownTask?.cancel()
        let decision = self.decision.map(reportable)
        let seconds = place, durationMs = Int64(duration * 1000)
        let account = self.account, client = self.client
        // Display only: the finishing episode shows its stop (ticked watched) on the pages until its report lands.
        let finishing = item.id
        let completes = completes(at: seconds)
        let token = viewingBegan ? decision.map { _ in
            self.app.stopReported(itemID: finishing, type: item.type,
                             positionTicks: PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs) * 10_000,
                             runtimeTicks: durationMs > 0 ? durationMs * 10_000 : item.runTimeTicks, naturalEnd: completes, next: next)
        } : nil
        var previousEpisode = item.seriesId == next.seriesId && item.seriesId != nil && viewingBegan ? decision?.source : nil
        previousEpisode?.defaultAudioStreamIndex = selectedAudio
        previousEpisode?.defaultSubtitleStreamIndex = computedSubtitle ? nil : selectedSubtitle
        let marksPlayed = completes && viewingBegan, reports = PlaybackStops.reports(started: viewingBegan, failed: false, live: isLive)
        let stop = reports ? keepStop(finishing, decision, positionTicks: PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs) * 10_000,
                                      runtimeTicks: durationMs > 0 ? durationMs * 10_000 : item.runTimeTicks, naturalEnd: completes, completes: completes) : nil
        reachedNaturalEnd = false
        endReconnect(); viewerPaused = false; forcedTranscode = false
        let app = self.app, reporting = self.reporting
        viewingBegan = false; startTold = false; reportWaits = false; self.reporting = nil
        clock = PlayedClock(); streamPlayed = false
        Task {
            await reporting?.value
            var acknowledged = false
            if let decision {
                let ms = PlaybackEndPosition.completed(Int64(seconds * 1000), durationMs: durationMs)
                // First: the server answers a stop only once it has thrown its conversion away, which takes it seconds.
                try? await client.stopEncoding(account: account, decision: decision, timeout: 3)
                if reports { acknowledged = (try? await client.reportStopped(account: account, decision: decision, positionTicks: ms * 10_000)) != nil }
                if marksPlayed { let marked = await client.marked(account, finishing); acknowledged = acknowledged && marked }
                // LIVE-04: the stopped report carried LiveStreamId; then the stream this client opened is closed.
                if let owned = decision.ownedLiveStreamId { try? await client.closeLiveStream(account: account, liveStreamID: owned) }
            }
            if let stop { app.stops.answered(stop, taken: acknowledged); app.stops.sendAgain(app: app) }
            if let token { app.stopReportLanded(itemID: finishing, token: token, acknowledged: acknowledged) }
        }
        self.decision = nil
        // The finishing episode is retired now, not when the next one opens: while the next one's details load, its end,
        // its frames and its reports must not act on the viewing (an end here would close it).
        generation += 1
        dropPrelude(); holdFast(false)
        player.pause()
        player.replaceCurrentItem(with: nil)
        retireItemObservers()
        pictureZoom.release()
        cueTask?.cancel()
        videoSize = .zero
        item = next
        opening = true
        app.lastPlayed = next.id
        nextEpisode = nil; nextCountdown = nil; nextCardDismissed = false; nextQuiet = false; nextPutAway = false; askingStillWatching = false; heldAtEnd = false; waitsForRest = false
        segments = []; autoSkipped = []; skippable = nil; cues = []; cue = nil
        position = 0; duration = 0; triedTranscodeFallback = false; starts = StartTries(); turnedDown = nil
        pendingSeek = nil
        started = false
        app.catalogChanged()
        openNext(next.id, previousEpisode: previousEpisode)
    }

    /// A place in a film or an episode, kept until the server has it.
    private func keepStop(_ itemID: String, _ decision: PlayDecision?, positionTicks: Int64, runtimeTicks: Int64?, naturalEnd: Bool, stillPlays: Bool = false, completes: Bool = false) -> UnsentStop? {
        guard let decision, !isLive, AppModel.reportedStopVideoTypes.contains(item.type) else { return nil }
        let place = DetailReturn.reportedStop(positionTicks: positionTicks, runtimeTicks: runtimeTicks, naturalEnd: naturalEnd)
        let stop = UnsentStop(accountKey: account.key, itemID: itemID, sourceID: decision.source.id, reportedTicks: positionTicks, placeTicks: place.positionTicks,
                              parents: [item.seasonId, item.seriesId].compactMap { $0 }, wasWatched: item.userData.played, dateBefore: item.userData.lastPlayedDate, completes: completes)
        if stillPlays { app.stops.held(stop) } else { app.stops.sent(stop) }
        return stop
    }

    /// The server may not have this place, and the app may be closed before it does: it left the screen, or a report failed.
    func holdPlace() {
        guard !finished, viewingBegan, local == nil, let decision else { return }
        _ = keepStop(item.id, decision, positionTicks: decision.serverPositionTicks(playerSeconds: place),
                     runtimeTicks: duration > 0 ? Ticks.from(seconds: duration) : item.runTimeTicks, naturalEnd: false, stillPlays: true)
    }

    private func openNext(_ id: String, previousEpisode: MediaSource?) {
        askedAt = Date()
        coming = (id, previousEpisode)
        let mine = generation, turn = tries
        transitionTask?.cancel()
        transitionTask = Task {
            started = true
            do {
                await lookAtNetwork()
                await app.stops.settled(account, itemID: id)
                let full = try await client.item(account: account, id: id)
                guard !finished, mine == generation else { return }
                item = full
                async let segments = try? client.segments(account: account, itemID: full.id)
                app.remoteTarget.viewingChanged()
                let look = nextLook
                async let after = following(full)
                readExtras()
                let kept = app.stops.place(account, full)
                try await open(full, startTicks: resumePosition(kept ?? full.userData.playbackPositionTicks, first: false), kept: kept != nil, first: false,
                               previousEpisode: previousEpisode)
                self.segments = await segments ?? []
                let found = await after
                if look == nextLook { nextEpisode = found }
                sayCutShort()
            } catch is CancellationError {
            } catch { if !finished, turn == tries { self.error = words(for: error) } }
        }
    }

    /// PLAY-30: the viewer answered "Keep watching".
    func keepWatching() { ViewerInput.shared.record(); playNext() }

    func dismissNextCard() {
        // "Not now" is for these credits only: the countdown brings the card back.
        if nextQuiet { nextPutAway = true; nextQuiet = false; nextCountdown = nil; return }
        nextCardDismissed = true; nextCountdown = nil; countdownTask?.cancel()
        // PLAY-17: Hide after the card was left waiting at the very end exits, as the end would have.
        if heldAtEnd { close() }
    }

    // MARK: Observation

    private func attachObservers() {
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main) { [weak self] time in
            MainActor.assumeIsolated { self?.tick(time.seconds); self?.nowPlaying.refresh() }
        }
        observations.append(player.observe(\.isExternalPlaybackActive, options: [.initial, .new]) { [weak self] player, _ in
            let active = player.isExternalPlaybackActive
            Task { @MainActor in self?.externalRouteChanged(active) }
        })
        observations.append(player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            let status = player.timeControlStatus
            Task { @MainActor in self?.statusChanged(status) }
        })
        networkObserver = NotificationCenter.default.addObserver(forName: NetworkNow.changed, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.networkChanged() }
        }
        rateObserver = NotificationCenter.default.addObserver(forName: AVPlayer.rateDidChangeNotification, object: player, queue: .main) { [weak self] note in
            let reason = note.userInfo?[AVPlayer.rateDidChangeReasonKey] as? AVPlayer.RateDidChangeReason
            MainActor.assumeIsolated { self?.rateChanged(reason) }
        }
    }

    /// In a group, a play or pause the system player made on its own controls (Apple TV's transport bar, a headset
    /// button) is the viewer asking the group: the local player goes back to the group's state and the request goes out.
    private func rateChanged(_ reason: AVPlayer.RateDidChangeReason?) {
        guard grouped, reason == .setRateCalled else { syncNotify(); return }
        let unpaused = player.rate != 0
        defer { syncNotify() }
        guard unpaused != syncExpectPlaying else { return }
        if duration > 0, currentSeconds >= duration - 0.5 { return }
        lastControlOrigin = .viewer
        if unpaused {
            player.pause()
            app.syncPlay.engine.requestUnpause()
        } else {
            app.syncPlay.engine.requestPause()
        }
    }

    /// A jump this controller didn't start, in a group, is the viewer scrubbing on the system controls: ask the group.
    private func timeJumped() {
        guard grouped, ownSeeks == 0, Date().timeIntervalSince(lastOwnSeek) > 0.5, player.currentItem?.status == .readyToPlay else { return }
        let ticks = decision?.serverPositionTicks(playerSeconds: currentSeconds) ?? Ticks.from(seconds: currentSeconds)
        app.syncPlay.engine.requestSeek(ticks: ticks)
    }

    private func externalRouteChanged(_ active: Bool) {
        pictureZoom.externalPlayback = active
        guard active else { externalRoute = nil; return }
        holdFast(false)
        // SYN-10: an external route can't follow the group's timeline; leave before it takes the picture.
        if let box = syncRenderer, grouped { app.syncPlay.engine.closeViewing(box, reason: .EXTERNAL_ROUTE); app.syncPlay.changed() }
        let outputs = AVAudioSession.sharedInstance().currentRoute.outputs
        externalRoute = (outputs.first { $0.portType == .airPlay } ?? outputs.first)?.portName ?? "AirPlay"
    }

    private func detachObservers() {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        observations.forEach { $0.invalidate() }
        observations = []
        retireItemObservers()
        if let rateObserver { NotificationCenter.default.removeObserver(rateObserver) }
        rateObserver = nil
        if let networkObserver { NotificationCenter.default.removeObserver(networkObserver) }
        networkObserver = nil
    }

    private func retireItemObservers() {
        itemObservations.forEach { $0.invalidate() }
        itemObservations = []
        observedItem = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        if let failObserver { NotificationCenter.default.removeObserver(failObserver) }
        failObserver = nil
        if let jumpObserver { NotificationCenter.default.removeObserver(jumpObserver) }
        jumpObserver = nil
    }

    private func observe(_ playerItem: AVPlayerItem) {
        retireItemObservers()
        observedItem = playerItem
        videoSize = .zero
        pictureZoom.attach(playerItem, viewing: item.id)
        // Only the item on screen sets the size: a retired one's late report would lay out the wrong shape.
        itemObservations.append(playerItem.observe(\.presentationSize, options: [.initial, .new]) { [weak self] item, _ in
            let size = item.presentationSize
            Task { @MainActor [weak item] in
                guard let self, let item, self.observedItem === item else { return }
                self.videoSize = size
                self.pictureZoom.sizeChanged(size, of: item)
            }
        })
        itemObservations.append(playerItem.observe(\.status, options: [.new]) { [weak self] item, _ in
            let status = item.status, error = item.error
            Task { @MainActor [weak item] in
                guard let self, let item, self.observedItem === item else { return }
                self.itemStatusChanged(status, error: error)
            }
        })
        itemObservations.append(playerItem.observe(\.duration, options: [.new]) { [weak self] item, _ in
            let seconds = item.duration.seconds
            Task { @MainActor [weak item] in
                guard let self, let item, self.observedItem === item else { return }
                self.streamIs(seconds)
            }
        })
        streamLength = 0
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        if let failObserver { NotificationCenter.default.removeObserver(failObserver) }
        failObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: playerItem, queue: .main) { [weak self, weak playerItem] note in
            let error = note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error
            MainActor.assumeIsolated {
                guard let self, let playerItem, self.observedItem === playerItem else { return }
                // The item still says it is ready, and the player only stops. One asked for again that breaks off before its
                // picture is back counts as another break, not as a file that can't play.
                self.streamPlayed || self.startTold ? self.stoppedLoading() : self.itemStatusChanged(.failed, error: error)
            }
        }
        #if DEBUG
        // PICTURESHOW_LOSE=8: the connection goes after so many seconds, once, to look at what the viewer then sees.
        if !Self.lost, let after = ProcessInfo.processInfo.environment["PICTURESHOW_LOSE"].flatMap(Double.init) {
            Self.lost = true
            Task { [weak playerItem] in
                try? await Task.sleep(for: .seconds(after))
                if let playerItem { NotificationCenter.default.post(name: AVPlayerItem.failedToPlayToEndTimeNotification, object: playerItem) }
            }
        }
        #endif
        let viewing = generation
        endObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: playerItem, queue: .main) { [weak self, weak playerItem] _ in
            // The ended item and viewing are captured: a retired item's late end can't finish a replacement (SYN-09).
            MainActor.assumeIsolated {
                guard let self else { return }
                self.reachedEnd(current: !self.finished && viewing == self.generation && playerItem != nil && self.player.currentItem === playerItem)
            }
        }
        if let jumpObserver { NotificationCenter.default.removeObserver(jumpObserver) }
        jumpObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.timeJumpedNotification, object: playerItem, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.timeJumped() }
        }
        itemObservations.append(playerItem.observe(\.isPlaybackLikelyToKeepUp, options: [.new]) { [weak self] _, _ in
            Task { @MainActor in self?.syncNotify() }
        })
    }

    /// What reaches the screen, for whoever asks why a film isn't HDR.
    private func logPicture() {
        guard let playing = player.currentItem else { return }
        Task { [weak self, weak playing] in
            try? await Task.sleep(for: .seconds(4))
            guard let self, let playing, self.player.currentItem === playing else { return }
            for track in playing.tracks.compactMap(\.assetTrack) where track.mediaType == .video {
                guard let format = try? await track.load(.formatDescriptions).first else { continue }
                let codec = String(bytes: [24, 16, 8, 0].map { UInt8(truncatingIfNeeded: format.mediaSubType.rawValue >> $0) }, encoding: .ascii) ?? "?"
                let transfer = format.extensions[.transferFunction]?.propertyListRepresentation as? String ?? "none"
                #if os(iOS)
                let headroom = "\(UIScreen.main.currentEDRHeadroom) of \(UIScreen.main.potentialEDRHeadroom)"
                #else
                let headroom = "-"
                #endif
                // Not shown: a line for the log.
                log.notice("Picture codec=\(codec, privacy: .public) \(format.dimensions.width)x\(format.dimensions.height) transfer=\(transfer, privacy: .public) headroom=\(headroom, privacy: .public)")
            }
        }
    }

    private func itemStatusChanged(_ status: AVPlayerItem.Status, error problem: Error?) {
        switch status {
        case .readyToPlay:
            // A track changed while paused opens paused: the player's state doesn't change, so nothing else ends the wait.
            if player.timeControlStatus == .paused { isBuffering = false; reconnecting = false; loweringQuality = false; opening = false }
            if duration == 0, let ticks = item.runTimeTicks { duration = Ticks.seconds(ticks) }
            logPicture()
            if let seek = pendingSeek, abs(currentSeconds - seek) < 0.5 {
                // It opened there.
                lastOwnSeek = Date()
                position = seek
                arrived(at: seek, landed: true)
                reportProgress(force: true)
            } else if let seek = pendingSeek {
                // The start position lands before the group sees this renderer as prepared.
                nativeSeek(seek) { [weak self] landed in self?.arrived(at: seek, landed: landed) }
            } else {
                reportProgress(force: true)
            }
            switch seekGate.becameReady(grouped: grouped) {
            case let .native(ms)?: nativeSeek(Double(ms) / 1000)
            case let .group(ms)?: app.syncPlay.engine.requestSeek(ticks: decision?.serverPositionTicks(playerSeconds: Double(ms) / 1000) ?? ms * 10_000)
            case nil: break
            }
            syncNotify()
        case .failed:
            log.error("Item failed method=\(self.decision?.method.rawValue ?? "none", privacy: .public) \(PlaybackReconnect.causes(problem), privacy: .public)")
            // A lost connection says nothing about the file, so there is nothing to convert.
            if local == nil, PlaybackReconnect.unansweredStream(problem) || (streamPlayed && (problem as NSError?)?.domain == NSURLErrorDomain) {
                if startTold { stoppedLoading() } else { sentNothing(cut: PlaybackReconnect.cutStream(problem)) }
                return
            }
            // A file the server said would play directly can still trip AVPlayer; ask the server to convert it instead.
            // Only what the player says of a file it couldn't begin: later failures, and an AirPlay receiver's, say nothing about it.
            if decision?.isOriginal == true, !startTold, !isLive, local == nil, externalRoute == nil, Self.isTheFile(problem) {
                turnedDown = RefusedFiles.name(account.server, source)
            }
            if startFailed(.broke) { return }
            if decision?.isOriginal != false, !triedTranscodeFallback, local == nil {
                convert(from: max(position, decision?.initialSeekSeconds ?? 0))
            } else {
                picks.failed()
                reconnecting = false; loweringQuality = false
                // Never the system's own words: "resource unavailable" helps nobody, and it isn't in the viewer's language.
                error = isLive ? tr("This channel can't be played right now. Try again.") : local != nil ? tr("The downloaded copy can't be played. Delete it and download it again.")
                    : item.mediaSources.count > 1 ? tr("The server converted it, and it still can't be played. Try again, or choose another version.")
                    : tr("The server converted it, and it still can't be played. Try again, or check the file on your server.")
                reportFailure()
            }
        default: break
        }
    }

    private static func isTheFile(_ problem: Error?) -> Bool {
        guard let code = (problem as? AVError)?.code else { return false }
        return [.fileFormatNotRecognized, .fileFailedToParse, .decoderNotFound, .undecodableMediaData].contains(code)
    }

    private func statusChanged(_ status: AVPlayer.TimeControlStatus) {
        let playing = status == .playing
        // Paused with its picture ready is no longer opening either: the viewer, or a call, stopped it there.
        if playing || (status == .paused && player.currentItem?.status == .readyToPlay) { opening = false }
        isBuffering = status == .waitingToPlayAtSpecifiedRate || reconnectPaused != nil
        if playing != isPlaying {
            isPlaying = playing
            if playing { viewerPaused = false } else if status == .paused { holdFast(false) }
            pictureZoom.playing = playing
            if status != .waitingToPlayAtSpecifiedRate { reportProgress(force: true) }
            viewingChanged()
        }
        syncNotify()
    }

    /// Tells the group engine the renderer's facts may have changed (prepared, buffering, paused, moved).
    private func syncNotify() {
        guard let box = syncRenderer, !finished else { return }
        app.syncPlay.engine.rendererChanged()
        _ = box
    }

    /// Tells the remote target and the Now Playing card that the viewing moved on (ready, paused, playing).
    private func viewingChanged() {
        if app.activeController === self { app.remoteTarget.viewingChanged() }
        nowPlaying.refresh(force: true)
    }

    private func tick(_ seconds: Double) {
        guard seconds.isFinite, !finished, pendingSeek == nil else { return }
        looked(at: seconds, playing: player.timeControlStatus == .playing)
        if isLive { position = seconds; sampleLive(); reportProgress(force: false); return }
        position = seconds
        let ms = Int64(seconds * 1000)
        if !cues.isEmpty { cue = TextSubtitles.text(cues: cues, positionMs: SubtitleTiming.cueTime(positionMs: ms, delayMs: subtitleDelayMs)) } else if cue != nil { cue = nil }
        updateSegment(ms)
        updateNextCard(ms)
        keepPicks()
        reportProgress(force: false)
        if grouped { app.syncPlay.engine.tick() }
    }

    private func updateSegment(_ ms: Int64) {
        let modes = app.preferences.playback.segmentModes
        let active = PlaybackExtras.activeSegment(segments, positionMs: ms, modes: modes)
        // SYN-09: no independent automatic skip in a group; the Skip button still asks the group to seek.
        if let active, modes[active.type] == .automatic, !autoSkipped.contains(active.id), !grouped {
            autoSkipped.insert(active.id)
            seek(to: Double(active.endMs) / 1000)
            skippable = nil
            return
        }
        // Skipping credits is pointless when the next episode card already offers to move on.
        if active?.type == .outro, nextEpisode != nil, tuning.earlyNext(hasPostCreditsScene: true) { skippable = nil; return }
        if skippable?.id != active?.id { skippable = active }
    }

    private func updateNextCard(_ ms: Int64) {
        // SYN-09: the group's queue owns continuation; no local next-episode countdown.
        guard sleepTimer.allowsAutomaticNext(item: item.id), nextEpisode != nil, !nextCardDismissed, duration > 0, !grouped else { return }
        let durationMs = Int64(duration * 1000)
        let card = PlaybackExtras.nextCard(positionMs: ms, durationMs: durationMs, segments: segments,
                                           earlyNext: tuning.earlyNext(hasPostCreditsScene: true), putAway: nextPutAway, episode: item.type == "Episode")
        guard card == .counting, let trigger = nextTrigger else {
            let quiet = card == .quiet
            if quiet != nextQuiet || (nextCountdown != nil) != quiet { countdownTask?.cancel(); nextQuiet = quiet; nextCountdown = quiet ? -1 : nil }
            askingStillWatching = false
            return
        }
        if nextQuiet { nextQuiet = false; nextCountdown = nil }
        let credits = tuning.earlyNext(hasPostCreditsScene: true) && PlaybackExtras.creditsStart(durationMs: durationMs, segments: segments) != nil
        if nextCountdown != nil {
            // Without credits to start it, or with their scenes kept, the card counts to the end itself.
            if !credits, !askingStillWatching, nextCountdown != -1 { countToEnd(ms, of: durationMs) }
            return
        }
        guard advancesByItself else { nextCountdown = -1; return }
        if ViewerInput.shared.stillWatchingDue(policy: ViewingSettings.shared.stillWatching) {
            askingStillWatching = true; nextCountdown = -1; return
        }
        nextWindow = credits ? Double(ViewingSettings.shared.countdownSeconds) : Double(durationMs - trigger) / 1000 / max(0.25, speed)
        guard credits else { countToEnd(ms, of: durationMs); return }
        nextCountdown = ViewingSettings.shared.countdownSeconds
        countdownTask?.cancel()
        countdownTask = Task { [weak self] in
            while let self, let left = self.nextCountdown, left > 0 {
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
                if self.isPlaying, !self.panelOpen { self.nextCountdown = left - 1 }
            }
            if !Task.isCancelled, let self, self.nextCountdown == 0 { ViewerInput.shared.startedByItself(); self.playNext() }
        }
    }

    /// SET-17: scenes after the credits are kept unless the viewer chose otherwise.
    private var nextTrigger: Int64? {
        PlaybackExtras.nextTrigger(durationMs: Int64(duration * 1000), segments: segments, earlyNext: tuning.earlyNext(hasPostCreditsScene: true))
    }
    /// PLAY-17: with VoiceOver the next one waits for Play now.
    private var advancesByItself: Bool {
        app.preferences.autoplayNextEpisode && ViewingSettings.shared.countdownSeconds > 0 && !UIAccessibility.isVoiceOverRunning
    }
    private func countToEnd(_ ms: Int64, of durationMs: Int64) {
        nextCountdown = max(1, Int((Double(durationMs - ms) / 1000 / max(0.25, speed)).rounded(.up)))
    }
    /// How much of the countdown is left, 0 to 1; nil while the next one waits for the viewer.
    var nextShare: Double? {
        guard let nextCountdown, nextCountdown > 0, nextWindow > 0 else { return nil }
        return min(1, Double(nextCountdown) / nextWindow)
    }

    func reachedEnd(current: Bool) {
        // A cut-off file is nobody's reason to move on, not this viewer's and not the group's.
        if current, endedEarly(at: askedSeconds) { cutOff(at: askedSeconds); return }
        if current, brokeOff { stoppedLoading(); return }
        if let box = syncRenderer, grouped {
            // SYN-09: the server owns continuation. The last entry ends the viewing and the device stays in the group;
            // an obsolete decision does nothing. AVPlayer posts played-to-end only for playback that ran into the end.
            let plan = SyncVideoCompletion.plan(app.syncPlay.engine, ended: box, decisionCurrent: current, unpaused: true)
            if plan.exits { close(reason: .NATURAL_END, reportPlayed: plan.reports.contains(.played)) }
            return
        }
        guard current else { return }
        // What plays to its end has played, however short it was.
        if !streamPlayed { hasPlayed() }
        reachedNaturalEnd = true
        checkSleep(ended: true)
        if let local {
            app.downloads.recordCompleted(local.accountKey, itemID: local.entry.itemId)
            // Read again at the end, so an episode that finished downloading during this one follows it.
            if sleepTimer.asleep { heldAtEnd = true; return }
            nextEpisode = app.downloads.next(after: local)?.entry.offlineItem
        }
        if sleepTimer.asleep { heldAtEnd = true; return }
        if nextEpisode == nil, list?.rest != nil {
            // The rest of the list may still come.
            heldAtEnd = true; waitsForRest = true
            sayList()
            Task {
                try? await Task.sleep(for: .seconds(8))
                if waitsForRest, heldAtEnd { finishedToEnd() }
            }
            return
        }
        moveOn()
    }

    private func moveOn() {
        let action = NaturalEndAction.decide(
            hasNext: nextEpisode != nil, cardDismissed: nextCardDismissed,
            // Nor does another title start behind an open sheet.
            automatic: sleepTimer.allowsAutomaticNext(item: item.id) && advancesByItself && !panelOpen,
            stillWatchingDue: askingStillWatching || ViewerInput.shared.stillWatchingDue(policy: ViewingSettings.shared.stillWatching))
        switch action {
        case .playNext:
            ViewerInput.shared.startedByItself()
            playNext()
        case .askStillWatching:
            // PLAY-30: an unanswered "still watching?" waits at the end; nothing starts by itself.
            askingStillWatching = true; nextCountdown = -1; countdownTask?.cancel(); heldAtEnd = true
        case .waitForPlayNow:
            // PLAY-30: with the countdown Off the card stays at the end and waits for Play now.
            nextCountdown = -1; countdownTask?.cancel(); heldAtEnd = true
        case .close:
            finishedToEnd()
        }
    }

    /// PLAY-17: this viewing played to its end with nothing next, so the page it returns to says it finished.
    private func finishedToEnd() {
        guard !finished else { return }
        app.playbackFinished(item)
        close()
    }

    private func reportProgress(force: Bool) {
        if let local {
            guard !finished, viewingBegan, force || Date().timeIntervalSince(lastReport) >= 10 else { return }
            lastReport = Date()
            app.downloads.recordViewing(local.accountKey, itemID: local.entry.itemId, positionTicks: Ticks.from(seconds: place))
            return
        }
        guard !finished, startTold, reconnectPaused == nil, !reportWaits, force || Date().timeIntervalSince(lastReport) >= 10 else { return }
        reportWaits = true
        let before = reporting, account = self.account, client = self.client, id = item.id
        reporting = Task {
            await before?.value
            guard !finished, item.id == id else { return }
            reportWaits = false
            guard let decision else { return }
            let said = Date()
            lastReport = said
            do {
                try await client.reportProgress(account: account, decision: reportable(decision), positionTicks: decision.serverPositionTicks(playerSeconds: place),
                                                paused: !isPlaying, isMuted: decision.audioIndex == -1)
                app.stops.reported(account, itemID: id, at: said)
            } catch {
                holdPlace()
                // The film goes on, and the next report says where it is.
                log.error("A progress report was lost: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    // MARK: Subtitles drawn by the app

    private func loadCues(for decision: PlayDecision) {
        cueTask?.cancel()
        cues = []; cue = nil
        subtitleArrived = true; subtitleFailed = false; subtitleLine = nil
        guard let index = decision.subtitleIndex, index >= 0,
              let stream = decision.source.mediaStreams.first(where: { $0.type == "Subtitle" && $0.index == index }), drawsText(stream),
              let sourceID = decision.source.id else { return }
        let account = self.account, itemID = item.id
        subtitleArrived = false
        cueTask = Task { [weak self] in
            var failures = 0
            while !Task.isCancelled {
                do {
                    let reference = try ServerURLs.endpoint(account.server,
                        path: "Videos/\(ServerURLs.encode(itemID))/\(ServerURLs.encode(sourceID))/Subtitles/\(index)/0/Stream.vtt",
                        query: [URLQueryItem(name: "CopyTimestamps", value: "true")])
                    let url = try ServerPlaybackURL.make(decisionURL: reference, server: account.server.url, token: account.accessToken)
                    try await SignInGate.pass(url)
                    let (data, response) = try await URLSession.shared.data(for: MediaRequests.adding(URLRequest(url: url, timeoutInterval: 20)))
                    guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
                    let parsed = try TextSubtitles.parse(data: data, format: "vtt")
                    guard !Task.isCancelled else { return }
                    self?.cues = parsed
                    self?.subtitleArrived = true
                    return
                } catch is CancellationError { return }
                catch {
                    failures += 1
                    if failures >= Self.subtitleTries {
                        await self?.subtitlesMissed(tr("These subtitles didn't arrive from the server. You can choose others."))
                        return
                    }
                    try? await Task.sleep(for: .milliseconds(ExternalSubtitleLoading.retryDelayMs(errorCount: failures)))
                }
            }
        }
    }

    /// Nothing else changes: the film goes on, and the pick isn't kept for next time.
    private func subtitlesMissed(_ line: String) async {
        guard !Task.isCancelled else { return }
        subtitleFailed = true
        subtitleLine = line
        try? await Task.sleep(for: .seconds(8))
        if !Task.isCancelled { subtitleLine = nil }
    }

    var subtitleScale: Double { app.preferences.playback.subtitleSize.scale ?? 1 }
    var subtitleBackground: SubtitleBackground { app.preferences.playback.subtitleBackground }

    private func applySubtitleStyle(_ playerItem: AVPlayerItem) {
        var attributes: [String: Any] = [:]
        if let scale = app.preferences.playback.subtitleSize.scale { attributes[kCMTextMarkupAttribute_RelativeFontSize as String] = scale * 100 }
        if subtitleStyle.overrideEmbedded {
            if let color = subtitleStyle.argb { attributes[kCMTextMarkupAttribute_ForegroundColorARGB as String] = color }
            // Not shown: stored subtitle preference keys.
            if let line = ["Top": 10, "Middle": 50, "Bottom": 90][subtitleStyle.position] {
                attributes[kCMTextMarkupAttribute_OrthogonalLinePositionPercentageRelativeToWritingDirection as String] = line
            }
            // Not shown: stored subtitle preference keys.
            let edges = ["None": kCMTextMarkupCharacterEdgeStyle_None, "Outline": kCMTextMarkupCharacterEdgeStyle_Uniform,
                         // Not shown: stored subtitle preference key.
                         "Shadow": kCMTextMarkupCharacterEdgeStyle_DropShadow]
            if let edge = edges[subtitleStyle.edge] { attributes[kCMTextMarkupAttribute_CharacterEdgeStyle as String] = edge }
        }
        if !attributes.isEmpty, let rule = AVTextStyleRule(textMarkupAttributes: attributes) { playerItem.textStyleRules = [rule] }
    }

    private func installChapters(_ playback: AVPlayerItem, images: [Int: Data]? = nil) {
        #if os(tvOS)
        let cards = chapters
        let markers = cards.enumerated().compactMap { index, chapter -> AVTimedMetadataGroup? in
            let end = index + 1 < cards.count ? cards[index + 1].startTicks : item.runTimeTicks ?? 0
            guard end > chapter.startTicks else { return nil }
            let title = AVMutableMetadataItem()
            title.identifier = .commonIdentifierTitle
            title.value = chapter.name as NSString
            title.extendedLanguageTag = "und"
            let range = CMTimeRange(start: CMTime(value: chapter.startTicks, timescale: 10_000_000),
                                    end: CMTime(value: end, timescale: 10_000_000))
            var values = [title]
            if let data = images?[chapter.index] {
                let art = AVMutableMetadataItem()
                art.identifier = .commonIdentifierArtwork
                art.value = data as NSData
                art.extendedLanguageTag = "und"
                values.append(art)
            }
            return AVTimedMetadataGroup(items: values, timeRange: range)
        }
        guard !markers.isEmpty else { return }
        // For translators: the parts a film is divided into.
        playback.navigationMarkerGroups = [AVNavigationMarkersGroup(title: tr("Chapters"), timedNavigationMarkers: markers)]
        guard images == nil, local == nil else { return }
        markerTask?.cancel()
        markerTask = Task { [weak self, weak playback, item, client, account] in
            var art: [Int: Data] = [:]
            for card in cards.prefix(64) {
                guard !Task.isCancelled, playback != nil else { return }
                guard let tag = item.chapters[card.index].imageTag,
                      let url = client.chapterImageURL(account: account, itemID: item.id, index: card.index, tag: tag) else { continue }
                let image = await ArtworkLoader.shared.image(url, account: account, client: client)
                art[card.index] = image?.jpegData(compressionQuality: 0.8)
            }
            if !Task.isCancelled, !art.isEmpty, let playback, self?.player.currentItem === playback {
                self?.installChapters(playback, images: art)
            }
        }
        #endif
    }

    fileprivate func metadata() -> [AVMetadataItem] {
        func entry(_ id: AVMetadataIdentifier, _ value: String) -> AVMetadataItem {
            let item = AVMutableMetadataItem(); item.identifier = id; item.value = value as NSString; item.extendedLanguageTag = "und"; return item
        }
        if isLive {
            // LIVE-05: the programme on air leads; the channel and airing time are secondary.
            var items = [entry(.commonIdentifierTitle, live.program?.name ?? item.name)]
            items.append(entry(.iTunesMetadataTrackSubTitle, liveSubtitle ?? item.name))
            if let overview = live.program?.overview { items.append(entry(.commonIdentifierDescription, overview)) }
            return items
        }
        var items = [entry(.commonIdentifierTitle, item.type == "Episode" ? (item.seriesName ?? item.displayEpisodeTitle) : item.displayEpisodeTitle)]
        if item.type == "Episode" { items.append(entry(.iTunesMetadataTrackSubTitle, [Format.episode(item).nilIfBlank, item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · "))) }
        if let overview = item.overview { items.append(entry(.commonIdentifierDescription, overview)) }
        return items
    }

    /// Title line for the player chrome.
    var title: String { isLive ? (live.program?.name ?? item.displayEpisodeTitle) : item.type == "Episode" ? (item.seriesName ?? item.displayEpisodeTitle) : item.displayEpisodeTitle }
    var subtitle: String? { isLive ? liveSubtitle : item.type == "Episode" ? [Format.episode(item).nilIfBlank, item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ") : nil }

    var methodDescription: String {
        switch decision?.method {
        case .directPlay: return tr("Playing the original file")
        case .directStream: return tr("Repackaged by the server")
        case .transcode: return decision?.copiesPicture == true ? tr("Repackaged by the server") : tr("Converted by the server")
        case nil: return ""
        }
    }
}

// MARK: - Playing a download

extension PlaybackController {
    fileprivate func startLocal(_ media: LocalMedia) async {
        guard !finished else { return }
        let account = self.account
        let ticks = resumePosition(offlineDetailStartTicks(fromStart: false, outbox: app.downloads.outbox(account, media.entry.itemId),
                                                             lastKnown: app.downloads.lastKnown(account, media.entry.itemId), server: nil))
        localAudio = media.entry.tracks.first { $0.type == "audio" && $0.available && $0.isDefault }?.serverIndex
            ?? media.entry.tracks.first { $0.type == "audio" && $0.available }?.serverIndex
        localSubtitle = media.subtitles.first { sub in media.entry.tracks.contains { $0.serverIndex == sub.serverIndex && ($0.isDefault || $0.isForced) } }?.serverIndex ?? -1
        notice = nil
        let asset = AVURLAsset(url: media.url)
        let playerItem = AVPlayerItem(asset: asset)
        playerItem.externalMetadata = metadata()
        installChapters(playerItem)
        applySubtitleStyle(playerItem)
        let seconds = Ticks.seconds(ticks)
        pendingSeek = seconds > 1 ? seconds : nil
        askedSeconds = seconds
        observe(playerItem)
        player.replaceCurrentItem(with: playerItem)
        player.play()
        lastReport = Date()
        loadLocalCues(media)
        nextEpisode = app.downloads.next(after: media)?.entry.offlineItem
    }

    fileprivate func loadLocalCues(_ media: LocalMedia) {
        cueTask?.cancel()
        cues = []; cue = nil; subtitleLine = nil
        guard localSubtitle >= 0, let file = media.subtitles.first(where: { $0.serverIndex == localSubtitle }) else { return }
        cueTask = Task { [weak self] in
            guard let data = try? Data(contentsOf: file.url), let parsed = try? TextSubtitles.parse(data: data, format: "vtt") else {
                await self?.subtitlesMissed(tr("These subtitles didn't arrive from this download. You can choose others."))
                return
            }
            if !Task.isCancelled { self?.cues = parsed }
        }
    }

    /// An Original keeps its own audio tracks; the player's audible group lists them in the file's order.
    fileprivate func selectLocalAudio(_ index: Int) {
        guard let local, let playerItem = player.currentItem else { return }
        let order = local.entry.tracks.filter { $0.type == "audio" && $0.available }.map(\.serverIndex)
        guard let position = order.firstIndex(of: index) else { return }
        localAudio = index
        Task {
            guard let group = try? await playerItem.asset.loadMediaSelectionGroup(for: .audible), position < group.options.count else { return }
            playerItem.select(group.options[position], in: group)
        }
    }

    /// The next title opens its own local player, from its own place; an episode that isn't here ends the viewing.
    fileprivate func playNextLocal() {
        guard let current = local, let next = app.downloads.next(after: current) else { close(); return }
        // PLAY-18, as for a stream. The end has said so itself.
        if viewingBegan, !reachedNaturalEnd {
            if completes(at: place) { app.downloads.recordCompleted(current.accountKey, itemID: current.entry.itemId) }
            else { app.downloads.recordViewing(current.accountKey, itemID: current.entry.itemId, positionTicks: Ticks.from(seconds: place)) }
        }
        let locked = self.locked
        countdownTask?.cancel()
        finished = true
        player.pause()
        player.replaceCurrentItem(with: nil)
        cueTask?.cancel()
        pictureZoom.stop()
        detachObservers()
        nowPlaying.detach()
        if app.activeController === self { app.activeController = nil }
        app.playLocal(next, locked: locked)
    }
}

/// Track rows for a download, in the shape the player menus already draw.
enum LocalTracks {
    static func streams(_ media: LocalMedia, type: String) -> [MediaStream] {
        let tracks = media.entry.tracks.filter { track in track.type == type && track.available && (type == "audio" || media.subtitles.contains { s in s.serverIndex == track.serverIndex }) }
        let rows: [[String: Any]] = tracks.map { track in
            // Not shown: Jellyfin MediaStream JSON keys and types.
            var row: [String: Any] = ["Index": track.serverIndex, "Type": type == "audio" ? "Audio" : "Subtitle", "DisplayTitle": track.label,
                                      "IsDefault": track.isDefault, "IsForced": track.isForced, "IsExternal": type == "subtitle",
                                      "IsTextSubtitleStream": type == "subtitle"]
            // Not shown: Jellyfin MediaStream JSON key.
            if let language = track.language { row["Language"] = language }
            // Not shown: Jellyfin MediaStream JSON key.
            if let codec = track.codec { row["Codec"] = codec }
            return row
        }
        guard let data = try? JSONSerialization.data(withJSONObject: rows) else { return [] }
        return (try? JSONDecoder().decode([MediaStream].self, from: data)) ?? []
    }
}

// MARK: - Watch together renderer

extension PlaybackController {
    /// What the group engine reads: the actual native state, never a guess.
    var syncFacts: SyncRendererFacts {
        let playerItem = player.currentItem
        let prepared = playerItem?.status == .readyToPlay && pendingSeek == nil && decision != nil && ownSeeks == 0
        // Playing is never buffering, even when HLS reports a pessimistic keep-up estimate. AVPlayer also passes through
        // "waiting" (evaluating the buffering rate) on every start: only a wait to minimise stalls is a real stall, or the
        // group would see Buffering after each Unpause and wait again. A paused player is buffering until it can keep up.
        let buffering: Bool
        switch player.timeControlStatus {
        case .playing: buffering = false
        case .waitingToPlayAtSpecifiedRate: buffering = player.reasonForWaitingToPlay != .evaluatingBufferingRate
        default: buffering = playerItem.map { !($0.isPlaybackLikelyToKeepUp || $0.isPlaybackBufferFull) } ?? true
        }
        let durationTicks = duration > 0 ? Ticks.from(seconds: duration) : (item.runTimeTicks ?? 0)
        let eligible = SyncTiming.sourceEligible(durationTicks: durationTicks, seekable: durationTicks > 0, live: item.type == "TvChannel",
                                                 infinite: source?.isInfiniteStream ?? false, offline: local != nil)
        return SyncRendererFacts(entryId: sync?.playlistItemId, generation: sync?.generation ?? -1, prepared: prepared, buffering: buffering,
                                 unpaused: isUnpaused, positionTicks: decision?.serverPositionTicks(playerSeconds: currentSeconds) ?? Ticks.from(seconds: currentSeconds),
                                 durationTicks: durationTicks, eligible: eligible)
    }

    /// Server-origin application: moves only this player, never a group request.
    func syncApply(positionTicks: Int64?, playing: Bool) {
        guard !finished else { return }
        // Not shown: log.
        log.debug("sync apply seek=\(positionTicks != nil, privacy: .public) playing=\(playing, privacy: .public)")
        lastControlOrigin = .server
        syncExpectPlaying = playing
        if let positionTicks {
            let offsetTicks = (decision?.serverPositionTicks(playerSeconds: 0)) ?? 0
            nativeSeek(Double(max(0, positionTicks - offsetTicks)) / 10_000_000)
        }
        if playing { player.play() } else { player.pause() }
    }
}

/// Lets the shared engine (which isn't actor-bound) read and move a main-actor controller. The engine is only ever
/// driven from the main actor.
final class SyncRendererBox: SyncRenderer {
    private weak var controller: PlaybackController?
    init(_ controller: PlaybackController) { self.controller = controller }

    var syncFacts: SyncRendererFacts {
        MainActor.assumeIsolated {
            controller?.syncFacts ?? SyncRendererFacts(entryId: nil, generation: -1, prepared: false, buffering: true, unpaused: false,
                                                       positionTicks: 0, durationTicks: 0, eligible: false)
        }
    }

    func syncApply(positionTicks: Int64?, playing: Bool) {
        MainActor.assumeIsolated { controller?.syncApply(positionTicks: positionTicks, playing: playing) }
    }
}

// MARK: - Live TV (LIVE-04/05)

extension PlaybackController {
    /// Samples the player's seekable range once a second (the periodic observer stops while paused) and keeps the
    /// on-air programme current.
    fileprivate func startLiveTick() {
        liveTask?.cancel()
        liveTask = Task { [weak self] in
            var lastProgramRead = Date.distantPast
            while !Task.isCancelled {
                guard let self, !self.finished else { return }
                self.sampleLive()
                let now = LiveFormat.nowMs()
                let ended = self.live.program.map { LiveRules.instant($0.endDate).map { $0 <= now } ?? true } ?? true
                if Date().timeIntervalSince(lastProgramRead) >= (ended ? 30 : 300) {
                    lastProgramRead = Date()
                    await self.readLiveProgram()
                }
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    fileprivate func sampleLive() {
        guard isLive, let playerItem = player.currentItem else { return }
        if LiveStartWatchdog.shouldReopen(ready: playerItem.status != .unknown, openedSecondsAgo: Date().timeIntervalSince(liveOpened), reopens: liveReopens),
           let asset = playerItem.asset as? AVURLAsset {
            let place = asset.url
            liveReopens += 1; liveOpened = Date()
            let mine = generation
            Task {
                guard (try? await SignInGate.pass(place)) != nil, mine == generation, !finished, player.currentItem === playerItem, playerItem.status == .unknown else { return }
                reopenLive(place)
            }
            return
        }
        var next = live
        let range = playerItem.liveRange
        next.observe(rangeStart: range?.start, rangeDuration: range?.duration, currentSeconds: player.currentTime().seconds,
                     paused: player.rate == 0 && !isBuffering)
        if next != live { live = next }
    }

    fileprivate func readLiveProgram() async {
        let channel = try? await app.liveService(for: account).channel(account: account, id: item.id)
        guard !finished else { return }
        let program = LiveRules.playerProgram(channel: channel, nowMs: LiveFormat.nowMs())
        var next = live
        next.channel = channel ?? next.channel
        next.program = program
        guard next != live else { return }
        live = next
        player.currentItem?.externalMetadata = metadata()
        nowPlaying.refresh(force: true)
    }

    /// Channel, then the programme's airing time: "Test A · 2:00 – 3:00 PM".
    var liveSubtitle: String? {
        guard isLive else { return nil }
        let channel = live.channel.map(\.accessibleName) ?? item.name
        guard let program = live.program, let start = program.startDate, let end = program.endDate else { return channel }
        return "\(channel) · \(LiveFormat.time(nowMs: LiveFormat.nowMs()).range(start, end))"
    }

    /// A fresh live remux starts with two segments, less than the player's hold-back. The Apple TV player can give up
    /// on that first playlist and never ask again (OBSERVED on the tvOS simulator: item status unknown, error -12783,
    /// playlist reloads stop while the server's playlist keeps growing). The same URL opened again plays.
    fileprivate func reopenLive(_ url: URL) {
        liveOpened = Date()
        // Not shown: log.
        log.notice("Reopening live item attempt=\(self.liveReopens)")
        let playerItem = AVPlayerItem(asset: MediaRequests.asset(url))
        playerItem.externalMetadata = metadata()
        installChapters(playerItem)
        applySubtitleStyle(playerItem)
        observe(playerItem)
        player.replaceCurrentItem(with: playerItem)
        if !viewerPaused { player.play() }
    }

    /// LIVE-05: jump to the player's own live point and play.
    func goLive() {
        viewerPaused = false
        guard let edge = live.liveEdgeSeconds else { player.play(); return }
        nativeSeek(edge) { [weak self] _ in if self?.viewerPaused == false { self?.player.play() } }
    }
}

/// When a live item that never became ready is opened again: after 10 seconds, at most three times.
enum LiveStartWatchdog {
    static let patienceSeconds: Double = 10
    static let maxReopens = 3
    static func shouldReopen(ready: Bool, openedSecondsAgo: Double, reopens: Int) -> Bool {
        !ready && openedSecondsAgo >= patienceSeconds && reopens < maxReopens
    }
}

// MARK: Picture in picture (TOUCH-15)

extension PlaybackController {
    /// TOUCH-15's gate, read from this viewing. The interface and the device's support come from the platform.
    func pictureInPictureState(tvInterface: Bool, deviceSupports: Bool) -> PictureInPictureState {
        PictureInPictureState(
            tvInterface: tvInterface,
            deviceSupports: deviceSupports,
            hasVideo: player.currentItem != nil && videoSize.width > 0 && videoSize.height > 0,
            error: error != nil,
            // A stream being negotiated (the next episode, a reopened source) has nothing settled on screen yet.
            switching: local == nil && decision == nil,
            exiting: finished,
            atEnd: pictureInPictureAtEnd,
            // The picture plays on an AirPlay receiver; there is nothing here to keep watching in a small window.
            handedOff: externalRoute != nil
        )
    }

    /// A finished title, or one waiting at its end on "Are you still watching?".
    var pictureInPictureAtEnd: Bool {
        if isLive { return false }
        if askingStillWatching, nextCountdown == -1 { return true }
        return duration > 0 && position >= duration - 0.5
    }

    /// Back 10, Play or Pause, Forward 10 for the window, with what each can do right now.
    var pictureInPictureActions: [PictureInPictureAction] {
        let canSeek = !isLive || (live.canTimeShift && !live.expired)
        let primary: String? = isLive && !live.canTimeShift ? nil : (isUnpaused || isPlaying ? "pause" : "play")
        return PictureInPicture.actions(primary: primary, canSeekBack: canSeek, canSeekForward: canSeek && !(isLive && live.atEdge))
    }
}

/// What a viewing does when it plays into its physical end (PLAY-17, PLAY-30).
enum NaturalEndAction: Equatable {
    case playNext, askStillWatching, waitForPlayNow, close

    /// - Parameters:
    ///   - automatic: the countdown is on (Settings' "Next episode countdown" isn't Off).
    ///   - cardDismissed: the viewer chose Hide; the end then exits.
    static func decide(hasNext: Bool, cardDismissed: Bool, automatic: Bool, stillWatchingDue: Bool) -> NaturalEndAction {
        guard hasNext, !cardDismissed else { return .close }
        guard automatic else { return .waitForPlayNow }
        return stillWatchingDue ? .askStillWatching : .playNext
    }
}

extension PlaybackSubtitleStyle {
    var argb: [Double]? {
        switch foreground {
        // Not shown: stored subtitle color keys.
        case "Black": return [1, 0, 0, 0]
        // Not shown: stored subtitle color keys.
        case "White": return [1, 1, 1, 1]
        // Not shown: stored subtitle color keys.
        case "Yellow": return [1, 1, 1, 0]
        // Not shown: stored subtitle color keys.
        case "Cyan": return [1, 0, 1, 1]
        // Not shown: stored subtitle color keys.
        case "Green": return [1, 0, 1, 0]
        default: return nil
        }
    }
}
