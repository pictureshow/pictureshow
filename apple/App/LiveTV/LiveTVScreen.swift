// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// The Live TV destination: Channels, Guide, Recordings and Schedules for the signed-in viewer (LIVE-01).
/// Opened from the Libraries card on iPhone/iPad (Libraries stays selected), Home on Apple TV, or any server view typed
/// `livetv`. The model is owned by this screen and its account, so nothing is shared with another viewer.
struct LiveTVScreen: View {
    @EnvironmentObject private var app: AppModel
    let account: Account

    var body: some View {
        LiveTVContent(account: account, service: app.liveService(for: account))
            .id(account.key)
    }
}

private struct LiveTVContent: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var model: LiveTVModel
    @SceneStorage("live.tab") private var tabName = LiveTab.channels.rawValue
    @State private var favoritesOnly = false
    @State private var search = ""
    @State private var guideList = false
    @State private var preview = LivePreviewLine()
    @State private var clock = LiveFormat.nowMs()
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    private var cards: Bool { tab == .channels && width == .regular }
    #else
    private var cards: Bool { tab == .channels }
    #endif

    init(account: Account, service: LiveTVService) {
        _model = StateObject(wrappedValue: LiveTVModel(account: account, service: service))
    }

    private var tab: LiveTab { LiveTab(rawValue: tabName) ?? .channels }
    private var state: LiveTVModel.State { model.state }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            if state.writing || (state.loading && state.fetchedAtMs != nil) {
                ProgressView().progressViewStyle(.linear).tint(Theme.text).frame(height: 2).padding(.horizontal, Theme.gutter)
            }
            content
        }
        .pageBackground()
        .environmentObject(model)
        #if os(iOS)
        .navigationTitle(tr("Live TV"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 0) {
                    Text(tr("Live TV")).look(.button)
                    if let fresh = freshness { Text(fresh).look(.small).foregroundStyle(Theme.muted) }
                }
                .accessibilityElement(children: .combine)
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button { model.refresh() } label: { Image(systemName: "arrow.clockwise") }
                    .accessibilityLabel(tr("Refresh"))
                    .disabled(state.loading || denied)
            }
        }
        .refreshable { model.refresh(); await model.waitForLoad() }
        #else
        .toolbar(.hidden, for: .navigationBar)
        #endif
        .navigationDestination(for: LiveRoute.self) { route in
            switch route {
            case .program(let program): LiveProgramDetail(program: program).environmentObject(model).modifier(MiniPlayerClearance())
            }
        }
        .task { if state.fetchedAtMs == nil { model.refresh() } }
        // LIVE-11: one clock drives freshness labels, the now-line and the quiet four-minute refresh.
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(5))
                clock = LiveFormat.nowMs()
                if tab == .guide || tab == .channels { model.quietRefreshIfDue(at: clock) }
            }
        }
        .alert(state.notice ?? "", isPresented: Binding(get: { state.notice != nil }, set: { if !$0 { model.clearNotice() } })) {
            Button(tr("OK"), role: .cancel) { model.clearNotice() }
        }
    }

    private var denied: Bool { state.policy.map { !$0.access } ?? false }
    private var time: LiveTime { LiveFormat.time(nowMs: clock) }
    private var freshness: String? { LivePresentation.guideFreshness(fetchedAtMs: state.fetchedAtMs, offline: state.offline, time: time) }

    // MARK: Header

    @ViewBuilder private var header: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 18) {
            HStack(alignment: .firstTextBaseline, spacing: 24) {
                Text(tr("Live TV")).look(.pageName)
                if let fresh = freshness { Text(fresh).look(.small).foregroundStyle(Theme.muted) }
                Spacer()
            }
            if !denied {
                HStack(spacing: 14) {
                    TVTabs(tabs: LiveTab.allCases.map { ($0, $0.label) }, open: tab, choose: select).fixedSize(horizontal: true, vertical: false)
                    Spacer(minLength: 0)
                    filters
                }
                .focusSection()
            }
            // PD03: the focused programme, led by where and when it is. The cards of On now say it themselves.
            if tab == .guide { LivePreviewText(line: preview) }
        }
        .padding(.horizontal, Theme.gutter)
        .padding(.top, 36).padding(.bottom, 12)
        #else
        VStack(alignment: .leading, spacing: 10) {
            if !denied {
                Picker(tr("Live TV section"), selection: Binding(get: { tab }, set: { select($0) })) {
                    ForEach(LiveTab.allCases) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                filters
            }
        }
        .padding(.horizontal, Theme.gutter)
        .padding(.top, 8).padding(.bottom, 8)
        #endif
        if let warning = warningText {
            LiveWarning(text: warning, retry: state.loading ? nil : { model.refresh() })
                .padding(.horizontal, Theme.gutter).padding(.bottom, 8)
        }
    }

    /// LIVE-11 and round 3: a failed read with cached content keeps it, with "Couldn't reach the server" and the last
    /// fetch; a stale snapshot says it's out of date. Denied access has its own empty state instead.
    private var warningText: String? {
        guard !denied else { return nil }
        if state.offline, hasContent {
            if let fetched = state.fetchedAtMs {
                return tr("Couldn't reach the server. Last loaded {time}. Tuning and scheduling stay off until a refresh succeeds.", ["time": time.clock(ms: fetched)])
            }
            return tr("Couldn't reach the server. Tuning and scheduling stay off until a refresh succeeds.")
        }
        // The clock ticks every few seconds; a guide that came since its last tick is new, not one from the future.
        return state.core.guideReferenceNotice(nowMs: max(clock, LiveFormat.nowMs()))
    }

    private var hasContent: Bool {
        switch tab {
        case .channels, .guide: return !state.channels.isEmpty
        case .recordings: return !state.recordings.isEmpty
        case .schedules: return !state.timers.isEmpty || !state.series.isEmpty
        }
    }

    @ViewBuilder private var filters: some View {
        HStack(spacing: platformValue(tv: 14, touch: 10)) {
            #if os(tvOS)
            if tab == .channels { TextField(tr("Search channels"), text: $search).frame(minWidth: 200, maxWidth: 400) }
            if tab == .channels || tab == .guide {
                Button { favoritesOnly.toggle() } label: { Label(tr("Favorites"), systemImage: favoritesOnly ? "heart.fill" : "heart").lineLimit(1) }
                    .buttonStyle(TVChipStyle(selected: favoritesOnly))
                    .accessibilityAddTraits(favoritesOnly ? .isSelected : [])
            }
            if tab == .guide {
                Button { guideList.toggle() } label: { Label(guideLayoutToggleLabel, systemImage: guideList ? "square.grid.3x2" : "list.bullet") }
                    .buttonStyle(TVChipStyle())
            }
            Button { model.refresh() } label: { Image(systemName: "arrow.clockwise") }
                .buttonStyle(TVChipStyle())
                .accessibilityLabel(tr("Refresh"))
            #else
            if tab == .channels {
                TextField(tr("Search channels"), text: $search)
                    .padding(.horizontal, 12).frame(height: 36)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Theme.surface))
                    .submitLabel(.search)
                    .autocorrectionDisabled()
            }
            if tab == .channels || tab == .guide {
                Button { favoritesOnly.toggle() } label: { Label(tr("Favorites"), systemImage: favoritesOnly ? "heart.fill" : "heart").lineLimit(1) }
                    .buttonStyle(.bordered)
                    .tint(favoritesOnly ? Theme.amber : .secondary)
                    .accessibilityAddTraits(favoritesOnly ? .isSelected : [])
                    .accessibilityValue(favoritesOnly ? tr("On") : tr("Off"))
            }
            if tab == .guide {
                Spacer(minLength: 0)
                Picker(tr("Guide layout"), selection: $guideList) {
                    // For translators: how the TV guide is laid out: a grid of channels and times, or a plain list.
                    Text(tr("Grid")).tag(false)
                    // For translators: how the TV guide is laid out: a grid of channels and times, or a plain list.
                    Text(tr("List")).tag(true)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 160)
            }
            #endif
        }
    }

    private func select(_ next: LiveTab) {
        tabName = next.rawValue
        preview.text = nil
    }

    #if os(tvOS)
    private var guideLayoutToggleLabel: String {
        if guideList {
            // For translators: how the TV guide is laid out: a grid of channels and times, or a plain list.
            return tr("Grid")
        }
        // For translators: how the TV guide is laid out: a grid of channels and times, or a plain list.
        return tr("List")
    }
    #endif

    // MARK: Content

    @ViewBuilder private var content: some View {
        if state.loading && state.fetchedAtMs == nil && !denied && state.error == nil {
            LoadingShapes(page: cards ? .wide : .rows)
        } else if let empty = LivePresentation.emptyPresentation(state: state.core, tab: tab.rawValue, filtered: filteredChannels.count, favorites: favoritesOnly, search: search),
                  !empty.showGuideNavigation {
            ScrollView { LiveEmptyView(presentation: empty, act: perform) }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        } else {
            switch tab {
            case .channels: LiveOnNow(channels: filteredChannels, nowMs: clock)
            case .guide:
                LiveGuide(channels: filteredChannels, list: guideList, clock: clock, preview: preview)
            case .recordings: LiveRecordingsView(nowMs: clock)
            case .schedules: LiveSchedulesView(nowMs: clock)
            }
        }
    }

    private var filteredChannels: [LiveChannel] {
        let query = search.trimmingCharacters(in: .whitespaces).lowercased()
        return state.channels.filter { channel in
            (!favoritesOnly || channel.userData.isFavorite)
                && (query.isEmpty || channel.name.lowercased().contains(query) || (channel.number ?? "").lowercased().contains(query))
        }
    }

    private func perform(_ action: LiveEmptyAction) {
        switch action {
        case .retry: model.refresh()
        case .channels: select(.channels)
        case .guide: select(.guide)
        case .allChannels, .clearFilters: favoritesOnly = false; search = ""
        case .back: break // LiveEmptyView leaves by itself.
        }
    }

}
