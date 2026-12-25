// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

// MARK: - On now (LIVE-02)

/// Every channel as what is on it: the programme's picture with how far it is, its name, the channel and when it ends. Pressing
/// one tunes; focus and scrolling never do. An iPhone has them as rows.
struct LiveOnNow: View {
    @EnvironmentObject private var model: LiveTVModel
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    private var rows: Bool { width != .regular }
    #else
    private let rows = false
    #endif
    let channels: [LiveChannel]
    let nowMs: Int64

    var body: some View {
        let shows = Dictionary(grouping: model.state.programs, by: \.channelId)
        ScrollView {
            LazyVGrid(columns: rows ? [GridItem(.flexible())] : [GridItem(.adaptive(minimum: platformValue(tv: 340, touch: 220), maximum: platformValue(tv: 420, touch: 340)), spacing: platformValue(tv: 40, touch: 16), alignment: .top)],
                      alignment: .leading, spacing: platformValue(tv: 44, touch: rows ? 12 : 22)) {
                ForEach(channels) { channel in
                    let own = shows[channel.id] ?? []
                    let now = channel.currentProgram.flatMap { LiveRules.canTune($0, nowMs: nowMs) ? $0 : nil } ?? own.first { LiveRules.canTune($0, nowMs: nowMs) }
                    LiveNowCard(channel: channel, now: now, idle: LivePresentation.channelIdleLabel(hasPrograms: !own.isEmpty || now != nil, unavailable: model.state.offline),
                                row: rows, nowMs: nowMs)
                }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.vertical, platformValue(tv: 24, touch: 10))
        }
        #if os(tvOS)
        .scrollClipDisabled()
        #endif
    }
}

private struct LiveNowCard: View {
    @EnvironmentObject private var app: AppModel
    @EnvironmentObject private var model: LiveTVModel
    let channel: LiveChannel
    let now: LiveProgram?
    let idle: String
    let row: Bool
    let nowMs: Int64
    @FocusState private var focused: Bool

    private var canAct: Bool { model.state.actionsAvailable(nowMs: nowMs) }
    private var place: String { [channel.number, channel.name].compactMap { $0 }.joined(separator: " ") }
    private var line: String {
        guard let now else { return [channel.number, idle].compactMap { $0 }.joined(separator: " · ") }
        // For translators: when the TV show that is on now ends, after the channel name: "7 News · until 8:00 PM".
        return "\(place) · " + tr("until {time}", ["time": LiveFormat.time(nowMs: nowMs).clock(now.endDate)])
    }

    var body: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
            Button { app.tune(channel) } label: { picture }
                .buttonStyle(.lookCard)
                .focused($focused)
                .disabled(!canAct)
                .modifier(Spoken(label: spoken, canAct: canAct))
                .contextMenu { menu }
            caption.environment(\.cardFocused, focused).accessibilityHidden(true)
        }
        #else
        HStack(spacing: 4) {
            Button { app.tune(channel) } label: {
                let layout = row ? AnyLayout(HStackLayout(spacing: 12)) : AnyLayout(VStackLayout(alignment: .leading, spacing: Theme.captionSpacing))
                layout {
                    picture.frame(width: row ? 136 : nil).clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                    caption.frame(maxWidth: .infinity, alignment: .leading)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canAct)
            .modifier(Spoken(label: spoken, canAct: canAct))
            .contextMenu { menu }
            if row, let now {
                NavigationLink(value: LiveRoute.program(now)) { Image(systemName: "info.circle").foregroundStyle(Theme.muted).frame(width: 44, height: 44) }
                    // For translators: read out for the info button beside a TV program: opens details about {program}.
                    .accessibilityLabel(tr("About {program}", ["program": now.name]))
            }
        }
        .opacity(canAct ? 1 : 0.5)
        #endif
    }

    private var picture: some View {
        LivePicture(program: now, channel: channel)
            .overlay(alignment: .bottom) {
                if let progress {
                    LinearGradient(colors: [.black.opacity(0), .black.opacity(0.7)], startPoint: .top, endPoint: .bottom)
                        .frame(height: row ? 20 : DesignTokens.progressShadeHeight)
                        .overlay(alignment: .bottom) { ProgressStrip(value: progress).padding(row ? 5 : DesignTokens.progressInset) }
                }
            }
            .overlay(alignment: .topTrailing) {
                if channel.userData.isFavorite {
                    Image(systemName: "heart.fill").look(.small).foregroundStyle(Theme.amber).padding(platformValue(tv: 10, touch: 5))
                        .background(Circle().fill(.black.opacity(0.55))).padding(platformValue(tv: 12, touch: 5))
                }
            }
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 2) {
            Group {
                if row { Text(now?.name ?? channel.name).look(.cardTitle).lineLimit(2) } else { CardLine(now?.name ?? channel.name, .cardTitle) }
            }
            .foregroundStyle(platformValue(tv: focused, touch: true) ? Theme.text : Theme.muted)
            CardLine(line, .small).foregroundStyle(Theme.muted)
        }
    }

    private var progress: Double? {
        guard let now, let start = LiveRules.instant(now.startDate), let end = LiveRules.instant(now.endDate), end > start else { return nil }
        return min(1, max(0, Double(nowMs - start) / Double(end - start)))
    }

    private var spoken: String {
        let end = now.map {
            // For translators: when the TV show that is on now ends, after the channel name: "7 News · until 8:00 PM".
            tr("until {time}", ["time": LiveFormat.time(nowMs: nowMs).clock($0.endDate)])
        } ?? idle
        return commas([now?.name, channel.accessibleName, end, channel.userData.isFavorite ? tr("Favorite") : nil].compactMap { $0 })
    }

    private struct Spoken: ViewModifier {
        let label: String
        let canAct: Bool
        func body(content: Content) -> some View {
            content.accessibilityElement(children: .ignore).accessibilityLabel(label)
                .accessibilityHint(canAct ? tr("Plays this channel") : tr("Refresh the guide before tuning")).accessibilityAddTraits(.isButton)
        }
    }

    @ViewBuilder private var menu: some View {
        // For translators: a button that tunes to a live TV channel.
        Button { app.tune(channel) } label: { Label(tr("Watch"), systemImage: "play.fill") }.disabled(!canAct)
        if let now { NavigationLink(value: LiveRoute.program(now)) { Label(tr("Details"), systemImage: "info.circle") } }
        if model.state.policy?.userData ?? false {
            Button { Task { await model.favorite(channel) } } label: {
                Label(channel.userData.isFavorite ? tr("Remove from favorites") : tr("Add to favorites"), systemImage: channel.userData.isFavorite ? "heart.slash" : "heart")
            }
        }
    }
}

/// What has the focus in the guide, in words. Only the line itself is drawn again when it changes, not the guide under it.
@Observable @MainActor final class LivePreviewLine { var text: String? }
struct LivePreviewText: View {
    let line: LivePreviewLine
    var body: some View { Text(line.text ?? " ").look(.rowHeading).lineLimit(1).accessibilityHidden(line.text == nil) }
}

/// Writes a preview line into the header while this view has focus (tvOS only does anything).
struct LivePreviewOnFocus: ViewModifier {
    let text: String
    @Environment(LivePreviewLine.self) private var line: LivePreviewLine?
    @FocusState private var focused: Bool
    func body(content: Content) -> some View {
        content.focused($focused).onChange(of: focused) { _, now in if now { line?.text = text } }
            .onChange(of: text) { _, value in if focused { line?.text = value } }
    }
}

// MARK: - Guide (LIVE-03, PD03)

/// The bounded three-hour guide. TV: a fixed channel column and one time axis for every lane, ruler, now-line, overlaps
/// in lanes, gaps empty, Earlier/day/Later/Now. Touch: the same grid scrolling sideways under a shared ruler, or a List.
struct LiveGuide: View {
    @EnvironmentObject private var app: AppModel
    @EnvironmentObject private var model: LiveTVModel
    let channels: [LiveChannel]
    let list: Bool
    let clock: Int64
    let preview: LivePreviewLine
    @State private var choosingDay = false
    @State private var offsetX: CGFloat = 0

    private var start: Int64 { model.state.windowStart }
    private var end: Int64 { start + LiveTVModel.window }
    private var time: LiveTime { LiveFormat.time(nowMs: clock) }

    #if os(tvOS)
    static let column: CGFloat = 340
    static let lane: CGFloat = 86
    static let ruler: CGFloat = 56
    #else
    static let lane: CGFloat = 64
    static let ruler: CGFloat = 32
    #endif

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            dateBar
            if list { linear } else { grid }
        }
        .environment(preview)
        #if os(tvOS)
        .fullScreenCover(isPresented: $choosingDay) {
            TVPanel(tr("Guide day")) {
                TVOptionList(selection: Binding(get: { selectedDayIndex }, set: { model.refresh(start: dayStart($0)) }),
                             options: (0..<7).map { ($0, LiveFormat.day(dayStart($0))) }) { choosingDay = false }
            }
        }
        #else
        .confirmationDialog(tr("Guide day"), isPresented: $choosingDay, titleVisibility: .visible) {
            ForEach(0..<7, id: \.self) { day in
                let target = dayStart(day)
                Button(LiveFormat.day(target)) { model.refresh(start: target) }
            }
        }
        #endif
    }

    private var selectedDayIndex: Int {
        let target = Date(timeIntervalSince1970: Double(start) / 1000)
        return (0..<7).first { Calendar.current.isDate(Date(timeIntervalSince1970: Double(dayStart($0)) / 1000), inSameDayAs: target) } ?? 0
    }

    /// Earlier, the day picker and Later together, plus a permanent Now slot (round 2/3).
    private var dateBar: some View {
        // A button that turns itself off loses the remote's place; another press only asks for the newer window.
        let enabled = platformValue(tv: true, touch: !model.state.loading)
        let atNow = start == LivePresentation.guideWindowStart(nowMs: clock, zone: .current)
        return HStack(spacing: platformValue(tv: 12, touch: 4)) {
            Button { model.refresh(start: start - LiveTVModel.window) } label: { Image(systemName: "chevron.left").frame(minWidth: platformValue(tv: 0, touch: 44), minHeight: platformValue(tv: 0, touch: 44)).contentShape(Rectangle()) }
                .accessibilityLabel(tr("Earlier"))
            Button { choosingDay = true } label: {
                Text(platformValue(tv: "\(LiveFormat.day(start)) ▾", touch: "\(LiveFormat.day(start)) · \(time.clock(LiveTVModel.iso(start))) ▾"))
                    .lineLimit(1)
                    #if os(iOS)
                    .frame(maxWidth: .infinity)
                    #endif
            }
            .accessibilityLabel(tr("Guide day, {day}", ["day": LiveFormat.day(start)]))
            Button { model.refresh(start: start + LiveTVModel.window) } label: { Image(systemName: "chevron.right").frame(minWidth: platformValue(tv: 0, touch: 44), minHeight: platformValue(tv: 0, touch: 44)).contentShape(Rectangle()) }
                .accessibilityLabel(tr("Later"))
            Button(trIn("the TV guide", "Now")) { model.refresh(start: LivePresentation.guideWindowStart(nowMs: clock, zone: .current)) }
                .disabled(!LivePresentation.guideNowEnabled(tv: platformValue(tv: true, touch: false), enabled: enabled, atNow: atNow))
        }
        .disabled(!enabled)
        #if os(iOS)
        .buttonStyle(.borderless)
        .frame(maxWidth: 400)
        .padding(.horizontal, Theme.gutter)
        .frame(height: 44)
        #else
        .buttonStyle(TVChipStyle())
        .fixedSize() // the TV buttons keep their whole labels
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Theme.gutter)
        .focusSection()
        #endif
    }

    private var emptyWords: String { model.state.loading ? " " : LivePresentation.guideEmptyMessage(unavailable: model.state.offline) }

    private func dayStart(_ day: Int) -> Int64 {
        if day == 0 { return LivePresentation.guideWindowStart(nowMs: clock, zone: .current) }
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: Date(timeIntervalSince1970: Double(clock) / 1000))
        let date = calendar.date(byAdding: .day, value: day, to: today) ?? today
        return Int64(date.timeIntervalSince1970 * 1000)
    }

    // MARK: Grid

    private var grid: some View {
        GeometryReader { geo in
            #if os(tvOS)
            let canvas = max(600, geo.size.width - Self.column - Theme.gutter * 2)
            let columnWidth = Self.column
            #else
            let wide = geo.size.width >= 840
            let columnWidth: CGFloat = wide ? 200 : 80
            let canvas = max(1080, geo.size.width - columnWidth)
            #endif
            let rows = channels.map { channel in
                (channel, LivePresentation.guideCells(model.state.programs.filter { $0.channelId == channel.id }, startMs: start, endMs: end))
            }
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 0) {
                    Color.clear.frame(width: columnWidth, height: Self.ruler)
                    ruler(width: canvas)
                        .frame(width: canvas, height: Self.ruler, alignment: .leading)
                        .offset(x: -offsetX)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .clipped()
                }
                #if os(tvOS)
                .padding(.horizontal, Theme.gutter)
                #endif
                ScrollView(.vertical) {
                    HStack(alignment: .top, spacing: 0) {
                        LazyVStack(spacing: 0) {
                            ForEach(rows, id: \.0.id) { channel, cells in
                                channelCell(channel, cells: cells, width: columnWidth)
                                    .frame(height: laneHeight(cells))
                            }
                        }
                        .frame(width: columnWidth)
                        #if os(tvOS)
                        lanes(rows, canvas: canvas)
                        #else
                        ScrollView(.horizontal, showsIndicators: false) {
                            lanes(rows, canvas: canvas)
                        }
                        .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.x } action: { _, x in offsetX = x }
                        #endif
                    }
                    #if os(tvOS)
                    .padding(.horizontal, Theme.gutter)
                    .padding(.vertical, 10)
                    #endif
                }
                #if os(tvOS)
                .scrollClipDisabled()
                #endif
            }
        }
    }

    private func laneHeight(_ cells: [LiveGuideCell]) -> CGFloat {
        CGFloat(max(1, (cells.map(\.lane).max() ?? 0) + 1)) * Self.lane
    }

    private func ruler(width: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            ForEach(0..<6, id: \.self) { tick in
                let ms = start + Int64(tick) * 30 * 60 * 1000
                let x = width * CGFloat(tick) / 6
                VStack(alignment: .leading, spacing: 2) {
                    Text(time.clock(LiveTVModel.iso(ms))).look(platformValue(tv: .body, touch: .small), digits: true)
                        .foregroundStyle(Theme.muted).lineLimit(1)
                        .padding(.leading, 6)
                    Rectangle().fill(Theme.muted.opacity(0.5)).frame(width: 1, height: 6)
                }
                .offset(x: x)
            }
            nowLine(width: width, height: Self.ruler)
        }
        .accessibilityHidden(true)
    }

    @ViewBuilder private func nowLine(width: CGFloat, height: CGFloat?) -> some View {
        if clock >= start && clock < end {
            Rectangle().fill(Theme.amber).frame(width: 2).frame(maxHeight: height ?? .infinity)
                .offset(x: width * CGFloat(clock - start) / CGFloat(end - start))
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }

    @ViewBuilder private func channelCell(_ channel: LiveChannel, cells: [LiveGuideCell], width: CGFloat) -> some View {
        let canAct = model.state.actionsAvailable(nowMs: clock)
        let idle = LivePresentation.channelIdleLabel(hasPrograms: !cells.isEmpty, unavailable: model.state.offline)
        let current = cells.map(\.program).first { LiveRules.canTune($0, nowMs: clock) }
        let content = HStack(spacing: platformValue(tv: 16, touch: 6)) {
            LiveChannelMark(channel: channel, size: platformValue(tv: 54, touch: 34), showNumber: width < 120)
            if width >= 120 {
                VStack(alignment: .leading, spacing: 2) {
                    Text(channel.name).look(.cardTitle).lineLimit(2)
                    if let number = channel.number { LiveSecondary(text: number, small: true) }
                }
                Spacer(minLength: 0)
            }
        }
        .padding(.horizontal, platformValue(tv: 12, touch: 4))
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        Button { app.tune(channel) } label: { content }
            .disabled(!canAct)
            #if os(tvOS)
            .buttonStyle(LiveTVRowStyle(corner: 10))
            .padding(4)
            // For translators: a TV channel and its guide status, e.g. "Channel 4: Nothing on now".
            .modifier(LivePreviewOnFocus(text: current.map { LiveRules.previewLine(program: $0, channelName: channel.name, nowMs: clock) } ?? tr("{channel}: {status}", ["channel": channel.name, "status": idle])))
            #else
            .buttonStyle(.plain)
            .opacity(canAct ? 1 : 0.38)
            #endif
            .accessibilityLabel(commas([channel.accessibleName, current?.name ?? idle]))
            .accessibilityHint(tr("Plays this channel"))
    }

    private func lanes(_ rows: [(LiveChannel, [LiveGuideCell])], canvas: CGFloat) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            ForEach(rows, id: \.0.id) { channel, cells in
                ZStack(alignment: .topLeading) {
                    Color.clear.frame(width: canvas, height: laneHeight(cells))
                    if cells.isEmpty {
                        emptyLane(channel, width: canvas)
                    }
                    ForEach(cells, id: \.program.id) { cell in
                        programCell(cell, channel: channel, canvas: canvas)
                    }
                }
                .frame(width: canvas, height: laneHeight(cells), alignment: .topLeading)
            }
        }
        .frame(width: canvas)
        .overlay(alignment: .topLeading) { nowLine(width: canvas, height: nil) }
    }

    /// A channel with no programmes in the window: one honest cell, so the remote still has somewhere to go.
    private func emptyLane(_ channel: LiveChannel, width: CGFloat) -> some View {
        let label = emptyWords
        return Button { app.tune(channel) } label: {
            Text(label).look(platformValue(tv: .body, touch: .small)).foregroundStyle(Theme.muted)
                .padding(.horizontal, 12)
                .frame(width: width - 8, height: Self.lane - 8, alignment: .leading)
        }
        .disabled(!model.state.actionsAvailable(nowMs: clock))
        #if os(tvOS)
        .buttonStyle(LiveTVRowStyle(corner: 8))
        // For translators: a TV channel and its guide status, e.g. "Channel 4: Nothing on now".
        .modifier(LivePreviewOnFocus(text: tr("{channel}: {status}", ["channel": channel.name, "status": label])))
        #else
        .buttonStyle(.plain)
        #endif
        .padding(4)
        .accessibilityLabel(commas([channel.accessibleName, label]))
    }

    private func programCell(_ cell: LiveGuideCell, channel: LiveChannel, canvas: CGFloat) -> some View {
        let program = cell.program
        let x = canvas * CGFloat(cell.startFraction)
        let width = max(2, canvas * CGFloat(cell.widthFraction))
        let showsText = LivePresentation.guideShowsText(width: Double(width))
        let range = LiveFormat.hours(program.startDate, program.endDate, time)
        let scheduled = program.hasRecordingTimer
        let label = commas([program.name, channel.name, range, LivePresentation.programEpisodeLabel(program), scheduled ? tr("Recording scheduled") : nil]
            .compactMap { $0 })
        return NavigationLink(value: LiveRoute.program(program)) {
            ZStack(alignment: .topTrailing) {
                VStack(alignment: .leading, spacing: 2) {
                    if showsText {
                        Text(program.name).look(platformValue(tv: .cardTitle, touch: .small)).lineLimit(platformValue(tv: 1, touch: 2))
                        LiveSecondary(text: range, small: true)
                    }
                }
                .padding(.horizontal, platformValue(tv: 12, touch: 6))
                .frame(width: max(2, width - 4), height: Self.lane - 8, alignment: .leading)
                if scheduled {
                    Circle().fill(LiveStatusBadge.liveRed).frame(width: 6, height: 6).padding(6).accessibilityHidden(true)
                }
            }
            #if os(iOS)
            .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(LiveRules.canTune(program, nowMs: clock) ? Theme.raised : Theme.surface))
            #endif
        }
        #if os(tvOS)
        .buttonStyle(LiveTVRowStyle(corner: 8, raised: LiveRules.canTune(program, nowMs: clock)))
        .modifier(LivePreviewOnFocus(text: LiveRules.previewLine(program: program, channelName: channel.name, nowMs: clock)))
        #else
        .buttonStyle(.plain)
        #endif
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isButton)
        .offset(x: x + 2, y: CGFloat(cell.lane) * Self.lane + 4)
    }

    // MARK: List alternative

    /// The linear reader alternative: every channel and programme in order, scheduled state as text.
    @ViewBuilder private var linear: some View {
        #if os(tvOS)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                ForEach(channels) { channel in
                    let shows = LivePresentation.guideCells(model.state.programs.filter { $0.channelId == channel.id }, startMs: start, endMs: end).map(\.program)
                    SectionHeader(title: [channel.number, channel.name].compactMap { $0 }.joined(separator: "  ")).padding(.top, 24)
                    if shows.isEmpty { Text(emptyWords).look(.body).foregroundStyle(Theme.muted) }
                    ForEach(shows) { program in
                        NavigationLink(value: LiveRoute.program(program)) {
                            HStack(spacing: 24) {
                                Text(program.name).look(.body).lineLimit(1)
                                Spacer()
                                LiveSecondary(text: [LiveRules.canTune(program, nowMs: clock) ? tr("On now") : nil, program.hasRecordingTimer ? tr("Recording scheduled") : nil,
                                                     LiveFormat.span(program.startDate, program.endDate, time)].compactMap { $0 }.joined(separator: " · "))
                            }
                            .padding(.horizontal, 24).frame(minHeight: DesignTokens.settingsRow)
                        }
                        .buttonStyle(LiveTVRowStyle())
                        .modifier(LivePreviewOnFocus(text: LiveRules.previewLine(program: program, channelName: channel.name, nowMs: clock)))
                    }
                }
            }
            .padding(.horizontal, Theme.gutter).padding(.bottom, 60)
        }
        #else
        list(of: channels)
        #endif
    }

    #if os(iOS)
    private func list(of channels: [LiveChannel]) -> some View {
        List {
            ForEach(channels) { channel in
                let shows = LivePresentation.guideCells(model.state.programs.filter { $0.channelId == channel.id }, startMs: start, endMs: end).map(\.program)
                Section {
                    if shows.isEmpty {
                        Text(emptyWords).foregroundStyle(Theme.muted)
                    }
                    ForEach(shows) { program in
                        NavigationLink(value: LiveRoute.program(program)) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(program.name).look(.button)
                                LiveSecondary(text: [LiveFormat.span(program.startDate, program.endDate, time),
                                                     LiveRules.canTune(program, nowMs: clock) ? tr("On now") : nil,
                                                     program.hasRecordingTimer ? tr("Recording scheduled") : nil].compactMap { $0 }.joined(separator: " · "))
                            }
                            .accessibilityElement(children: .combine)
                        }
                        .modifier(LivePreviewOnFocus(text: LiveRules.previewLine(program: program, channelName: channel.name, nowMs: clock)))
                    }
                } header: {
                    Text(channel.accessibleName)
                }
                .listRowBackground(Theme.surface)
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
    }
    #endif
}
