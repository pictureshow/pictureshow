// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// One programme (LIVE-06): what, where and when; Watch while it airs; Record once or the series per the viewer's
/// rights; an existing timer shown with its cancel. Every write goes through the editor.
struct LiveProgramDetail: View {
    @EnvironmentObject private var app: AppModel
    @EnvironmentObject private var model: LiveTVModel
    @State var program: LiveProgram
    @State private var editor: LiveEditorRequest?
    @State private var confirmCancel: LiveCancelRequest?
    @State private var clock = LiveFormat.nowMs()

    init(program: LiveProgram) { _program = State(initialValue: program) }

    private var time: LiveTime { LiveFormat.time(nowMs: clock) }
    private var channel: LiveChannel? { model.state.channels.first { $0.id == program.channelId } }
    private var policy: LivePolicy? { model.state.policy }
    private var fresh: Bool { model.state.actionsAvailable(nowMs: max(clock, LiveFormat.nowMs())) }
    private var timer: LiveSchedule? {
        guard let id = program.timerId, !id.isEmpty else { return nil }
        return model.state.timers.first { $0.id == id } ?? LiveSchedule(fields: ["Id": .string(id), "Name": .string(program.name)])
    }
    private var seriesRule: LiveSchedule? {
        guard let id = program.seriesTimerId, !id.isEmpty else { return nil }
        return model.state.series.first { $0.id == id } ?? LiveSchedule(fields: ["Id": .string(id), "Name": .string(program.name)])
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: platformValue(tv: 22, touch: 16)) {
                #if os(iOS)
                if LivePicture.url(program, app: app) != nil {
                    LivePicture(program: program, channel: channel).clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)).frame(maxWidth: 560)
                }
                #endif
                #if os(tvOS)
                // The picture takes its own room beside the words, so a long title or a fourth button never runs under it.
                HStack(alignment: .top, spacing: 40) {
                    header.frame(maxWidth: .infinity, alignment: .leading)
                    if LivePicture.url(program, app: app) != nil {
                        LivePicture(program: program, channel: channel).clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                            .frame(width: 620)
                    }
                }
                #else
                header
                #endif
                actions
                if let overview = program.overview, !overview.isEmpty {
                    Text(overview).look(.body).foregroundStyle(Theme.muted)
                        .frame(maxWidth: platformValue(tv: 900, touch: 700), alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !fresh, let notice = model.state.core.guideReferenceNotice(nowMs: max(clock, LiveFormat.nowMs())) {
                    LiveWarning(text: notice, retry: { model.refresh() })
                }
            }
            .padding(.horizontal, Theme.gutter)
            .padding(.vertical, platformValue(tv: 48, touch: 16))
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(program.name)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .task {
            if let latest = await model.freshProgram(program.id) { program = latest }
        }
        .onChange(of: model.state.writeVersion) {
            Task {
                guard let latest = await model.freshProgram(program.id) else { return }
                program = latest
                #if os(tvOS)
                // "Record once" is gone now; without this the remote lands on "Cancel recording".
                if latest.hasRecordingTimer { onEdit = true }
                #endif
            }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(5))
                clock = LiveFormat.nowMs()
            }
        }
        .lookSheet(item: $editor) { request in
            LiveScheduleEditor(request: request).environmentObject(model)
        }
        .confirmationDialog(confirmCancel?.title ?? "", isPresented: Binding(get: { confirmCancel != nil }, set: { if !$0 { confirmCancel = nil } }),
                            titleVisibility: .visible, presenting: confirmCancel) { request in
            Button(request.action, role: .destructive) { Task { await model.cancel(request.schedule, series: request.series) } }
            // For translators: dismisses a cancel-recording confirmation without cancelling.
            Button(trIn("the recording", "Keep"), role: .cancel) {}
        } message: { request in
            Text(request.message)
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let channel {
                HStack(spacing: 12) {
                    LiveChannelMark(channel: channel, size: platformValue(tv: 56, touch: 32), showNumber: false)
                    Text(channel.accessibleName).look(platformValue(tv: .button, touch: .cardTitle)).foregroundStyle(Theme.muted)
                }
            }
            Text(program.name).look(.pageName)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            if let episode = LivePresentation.programEpisodeLabel(program) {
                Text(episode).look(.button).foregroundStyle(.primary)
            }
            Text(LivePresentation.programTimeLabel(range: LiveFormat.span(program.startDate, program.endDate, time),
                                                   start: program.startDate, end: program.endDate, nowMs: clock))
                .look(.facts).foregroundStyle(Theme.muted)
            HStack(spacing: 8) {
                if LiveRules.canTune(program, nowMs: clock) { LiveStatusBadge(label: tr("On now"), tone: .live) }
                if program.hasRecordingTimer {
                    LiveStatusBadge(label: LivePresentation.programRecordingLabel(status: timer?.string("Status") ?? "New"), tone: LiveRules.recordingTone(timer?.status))
                }
                if program.seriesTimerId?.isEmpty == false { LiveStatusBadge(label: tr("Series recording"), tone: .neutral) }
                // For translators: a badge on a TV program that is a rerun of an earlier broadcast.
                if program.isRepeat == true { LiveStatusBadge(label: trIn("a TV program", "Repeat"), tone: .muted) }
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var actions: some View {
        let manage = policy?.manage ?? false
        let creatable = LivePresentation.programCreationAvailable(endISO: program.endDate, nowMs: clock)
        let ended = LivePresentation.programEnded(endISO: program.endDate, nowMs: clock)
        let layout = platformValue(tv: AnyLayout(HStackLayout(spacing: 24)), touch: AnyLayout(VStackLayout(alignment: .leading, spacing: 10)))
        layout {
            if LiveRules.canTune(program, nowMs: clock), let channel {
                // For translators: a button that tunes to a live TV channel.
                Button { app.tune(channel) } label: { Label(tr("Watch"), systemImage: "play.fill") }
                    .primaryAction()
                    .disabled(!fresh)
                    #if os(tvOS)
                    .prefersDefaultFocus(in: namespace)
                    #endif
            }
            if manage {
                if let timer {
                    Button { editor = LiveEditorRequest(original: timer, program: program, series: false, existing: true) } label: {
                        Label(tr("Edit recording"), systemImage: "slider.horizontal.3")
                    }
                    .secondaryAction().disabled(!fresh || model.state.writing)
                    #if os(tvOS)
                    .focused($onEdit)
                    #endif
                    Button { confirmCancel = .occurrence(timer, name: program.name) } label: {
                        DestructiveLabel(tr("Cancel recording"), systemImage: "xmark.circle")
                    }
                    .secondaryAction().disabled(model.state.writing)
                } else if creatable && !ended {
                    Button { Task { await openDraft(series: false) } } label: { Label(tr("Record once"), systemImage: "record.circle") }
                        .secondaryAction().disabled(!fresh || model.state.writing)
                }
                if let seriesRule {
                    Button { confirmCancel = .series(seriesRule, name: program.name) } label: {
                        DestructiveLabel(tr("Cancel series"), systemImage: "xmark.circle")
                    }
                    .secondaryAction().disabled(model.state.writing)
                } else if program.isSeries && creatable && !ended {
                    Button { Task { await openDraft(series: true) } } label: { Label(tr("Record series"), systemImage: "square.stack.3d.down.right") }
                        .secondaryAction().disabled(!fresh || model.state.writing)
                }
            } else if policy != nil {
                Text(tr("Recording is not available for this viewer.")).look(.facts).foregroundStyle(Theme.muted)
            }
        }
        #if os(tvOS)
        .focusScope(namespace)
        .focusSection()
        #endif
    }

    #if os(tvOS)
    @Namespace private var namespace
    @FocusState private var onEdit: Bool
    #endif

    private func openDraft(series: Bool) async {
        guard let draft = await model.draft(program: program, series: series) else { return }
        editor = LiveEditorRequest(original: draft, program: program, series: series, existing: false)
    }
}

/// A cancel that names exactly what goes: one airing, or the rule and its future airings (LIVE-07).
struct LiveCancelRequest: Identifiable {
    let schedule: LiveSchedule
    let series: Bool
    let title: String
    let message: String
    let action: String
    var id: String { "\(series):\(schedule.id)" }

    static func occurrence(_ schedule: LiveSchedule, name: String) -> LiveCancelRequest {
        // Cancelling a recording that is already running stops it; what it has written stays (OBSERVED on Jellyfin).
        if schedule.status == "InProgress" {
            return LiveCancelRequest(schedule: schedule, series: false, title: tr("Stop this recording?"),
                                     message: tr("“{name}” stops recording now. What's already recorded stays in Recordings.", ["name": name]),
                                     action: tr("Stop recording"))
        }
        return LiveCancelRequest(schedule: schedule, series: false, title: tr("Cancel this recording?"),
                                 message: tr("“{name}” won't be recorded. Other airings stay in place.", ["name": name]),
                                 action: tr("Cancel recording"))
    }

    static func series(_ schedule: LiveSchedule, name: String) -> LiveCancelRequest {
        LiveCancelRequest(schedule: schedule, series: true, title: tr("Stop recording this series?"),
                          message: tr("Future airings of “{name}” won't be recorded. Recordings you already have stay.", ["name": name]),
                          action: tr("Cancel series"))
    }
}

struct LiveEditorRequest: Identifiable {
    let original: LiveSchedule
    let program: LiveProgram?
    let series: Bool
    let existing: Bool
    var id: String { "\(series):\(existing):\(original.id):\(original.programId)" }
}

/// Recording options (LIVE-06/07). Only fields the server gave are shown; the core's
/// rules validate and keep every untouched provider field.
struct LiveScheduleEditor: View {
    @EnvironmentObject private var model: LiveTVModel
    @Environment(\.dismiss) private var dismiss
    let request: LiveEditorRequest
    @State private var edits: [String: JSONValue] = [:]
    @State private var error: String?

    private var original: LiveSchedule { request.original }
    private func has(_ key: String) -> Bool { original.fields[key] != nil }
    private func int(_ key: String) -> Int { edits[key].flatMap(\.intValue) ?? original.int(key) ?? 0 }
    private func bool(_ key: String) -> Bool { edits[key].flatMap(\.boolValue) ?? original.boolean(key) ?? false }
    private func string(_ key: String) -> String? { edits[key].flatMap(\.stringValue) ?? original.string(key) }
    private var changed: Bool { LivePresentation.scheduleHasChanges(original, edits: edits) }

    var body: some View {
        LookSheet(title) {
            options
        }
        #if os(iOS)
        .presentationDetents([.large])
        #endif
    }

    private var title: String {
        if request.existing {
            if request.series { return tr("Series recording") }
            // For translators: stands where a TV recording's own name would.
            return tr("Recording")
        }
        return request.series ? tr("Record series") : tr("Record once")
    }

    private var saveButtonLabel: String {
        if request.existing { return tr("Save changes") }
        // For translators: the button that starts or schedules a TV recording.
        return tr("Record")
    }

    @ViewBuilder private var options: some View {
        // What it is and recording it as it stands. What can be changed follows, with its values in sight, so nothing asks twice.
        SettingsBlock {
            SettingsFact(original.name, programLine ?? "")
            SettingsButton(saveButtonLabel) { Task { await confirm() } }
                .disabled(!LivePresentation.scheduleCanConfirm(existing: request.existing, changed: changed, busy: model.state.writing,
                                                               canSubmit: model.state.actionsAvailable(nowMs: LiveFormat.nowMs())))
            if let error { SettingsNote(error, warning: true) }
        }
        if has("PrePaddingSeconds") || has("PostPaddingSeconds") {
            // For translators: extra minutes added before or after a TV recording.
            SettingsBlock(tr("Padding")) {
                if has("PrePaddingSeconds") { padding(tr("Start early"), key: "PrePaddingSeconds") }
                if has("PostPaddingSeconds") { padding(tr("End late"), key: "PostPaddingSeconds") }
            }
        }
        if request.series {
            // For translators: a heading above options for a series recording.
            SettingsBlock(trIn("one title", "Series")) {
                if has("RecordNewOnly") {
                    // For translators: names the choice below it, which episodes to record: "New episodes" or "All episodes".
                    choice(trIn("which episodes", "Record"),
                           key: "RecordNewOnly", on: tr("New episodes"), off: tr("All episodes"))
                }
                if has("RecordAnyChannel") {
                    // For translators: names the choice beside it: "This channel" or "Any channel".
                    choice(tr("Channel"),
                           key: "RecordAnyChannel", on: tr("Any channel"), off: tr("This channel"))
                }
                if has("RecordAnyTime") {
                    // For translators: names the choice beside it: "This time" or "Any time".
                    choice(tr("Time"),
                           key: "RecordAnyTime", on: tr("Any time"), off: tr("This time"))
                }
                if has("SkipEpisodesInLibrary") { choice(tr("Episodes in library"), key: "SkipEpisodesInLibrary", on: trIn("episodes in library", "Skip"), off: trIn("episodes in library", "Record")) }
                if has("Days") { days }
                if has("KeepUpTo") {
                    // For translators: names the choice beside it, how many recordings to keep: "All" or "Latest 5".
                    SettingsChoice(tr("Keep"), selection: Binding(get: { int("KeepUpTo") }, set: { edits["KeepUpTo"] = .integer(Int64($0)) }),
                                   options: Self.keepValues(int("KeepUpTo")).map { ($0, Self.keepLabel($0)) })
                }
                if has("KeepUntil") { keepUntil }
            }
        }
        if has("Priority") {
            SettingsBlock {
                SettingsChoice(tr("Priority"), selection: Binding(get: { int("Priority") }, set: { edits["Priority"] = .integer(Int64($0)) }),
                               options: (-2...2).map { ($0, LivePresentation.recordingPriorityLabel(String($0))) })
            }
        }
    }

    private var programLine: String? {
        guard let program = request.program else { return original.channelName }
        let time = LiveFormat.time(nowMs: LiveFormat.nowMs())
        return [original.channelName ?? program.channelName, LiveFormat.span(program.startDate, program.endDate, time)]
            .compactMap { $0 }.joined(separator: " · ")
    }

    private func padding(_ label: String, key: String) -> some View {
        let current = int(key)
        let choices = Array(Set([0, 60, 120, 300, 600, 900, current])).sorted()
        return SettingsChoice(label, selection: Binding(get: { current }, set: { edits[key] = .integer(Int64($0)) }),
                              options: choices.map { ($0, Self.paddingLabel($0)) })
    }

    private static func paddingLabel(_ seconds: Int) -> String {
        if seconds == 0 { return trIn("start early or end late", "Off") }
        if seconds % 60 == 0 { return tr("{n} min", ["n": seconds / 60]) }
        return tr("{n} s", ["n": seconds])
    }

    private static func keepLabel(_ count: Int) -> String {
        if count == 0 { return trIn("recordings to keep", "All") }
        // For translators: how many recordings of a series to keep: the newest five.
        return tr("Latest {n}", ["n": count])
    }

    private func choice(_ label: String, key: String, on: String, off: String) -> some View {
        SettingsChoice(label, selection: Binding(get: { bool(key) }, set: { edits[key] = .bool($0) }), options: [(true, on), (false, off)])
    }

    private static let weekdays = LivePresentation.weekdayOrder

    private var selectedDays: Set<String> {
        let value = edits["Days"] ?? original.fields["Days"]
        if case .array(let items)? = value { return Set(items.compactMap(\.stringValue)) }
        return []
    }

    private var days: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr("Days")).look(.body)
            Text(LivePresentation.recordingDaysLabel(selectedDays)).look(.small).foregroundStyle(Theme.muted)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Self.weekdays, id: \.self) { day in
                        let on = selectedDays.contains(day)
                        let shortDay = LivePresentation.weekdayLabel(day, short: true)
                        Button {
                            var next = selectedDays
                            if on { next.remove(day) } else { next.insert(day) }
                            edits["Days"] = .array(Self.weekdays.filter(next.contains).map { .string($0) })
                        } label: {
                            if platformValue(tv: on, touch: false) { Label(shortDay, systemImage: "checkmark") } else { Text(shortDay) }
                        }
                        #if os(iOS)
                        .buttonStyle(.bordered)
                        .tint(on ? Theme.amber : .secondary)
                        #else
                        .buttonStyle(TVChipStyle(selected: on, outlined: true))
                        #endif
                        .accessibilityLabel(LivePresentation.weekdayLabel(day))
                        .accessibilityValue(on ? tr("Selected") : tr("Not selected"))
                    }
                }
                #if os(tvOS)
                .padding(.vertical, 8)
                #endif
            }
            .scrollClipDisabled()
        }
        #if os(tvOS)
        .padding(.horizontal, TVRow.inset).padding(.vertical, 8)
        .focusSection()
        #endif
    }

    @ViewBuilder private var keepUntil: some View {
        let current = string("KeepUntil") ?? ""
        let editable = ["UntilDeleted", "UntilSpaceNeeded"]
        // For translators: names the choice beside it, when a recording is deleted: "Never", "After watching".
        let deleteLabel = trIn("when a recording is deleted", "Delete")
        if editable.contains(current) {
            SettingsChoice(deleteLabel, selection: Binding(get: { current }, set: { edits["KeepUntil"] = .string($0) }),
                           options: [("UntilDeleted", tr("Never")), ("UntilSpaceNeeded", tr("When space is needed"))])
        } else {
            SettingsFact(deleteLabel, current == "UntilWatched" ? tr("After watching") : current == "UntilDate" ? tr("On the scheduled date") : tr("Set by your server"))
        }
    }

    static func keepValues(_ current: Int) -> [Int] { Array(Set([0, 1, 3, 5, 10, current])).sorted() }

    // MARK: Review

    private func confirm() async {
        let schedule: LiveSchedule
        do { schedule = try LiveRules.editSchedule(original, edits: edits, series: request.series) } catch {
            self.error = (error as? LocalizedError)?.errorDescription ?? tr("These recording settings can't be used."); return
        }
        guard let result = await model.save(schedule, series: request.series, existing: request.existing) else { return }
        if result.outcome == "ok" { dismiss() } else { error = result.message ?? LiveTVModel.outcomeMessage(result.outcome, deleting: false) }
    }
}

extension JSONValue {
    var intValue: Int? {
        switch self {
        case .integer(let v): return Int(v)
        case .number(let v): return Int(v)
        case .string(let v): return Int(v)
        default: return nil
        }
    }
    var boolValue: Bool? {
        switch self {
        case .bool(let v): return v
        case .string(let v): return v == "true" ? true : v == "false" ? false : nil
        default: return nil
        }
    }
    var stringValue: String? { if case .string(let v) = self { return v }; return nil }
}
