// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// "Watch together" on a title page (SYN-01). Live and infinite sources can't share a timeline (SYN-11).
struct WatchTogetherButton: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem?
    /// Apple TV Detail: a round icon button with its name under it.
    var captioned = false
    @State private var showing = false

    var body: some View {
        Button { showing = true } label: { Label("Watch together", systemImage: "person.2") }
            .secondaryAction(captioned: captioned)
            .accessibilityIdentifier("watch-together")
            .lookSheet(isPresented: $showing) { WatchTogetherSheet(sync: app.syncPlay, item: item).environmentObject(app) }
    }
}

/// The group this viewer is in, or the server's groups to join or create (SYN-01).
struct WatchTogetherSheet: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var sync: SyncPlaySession
    /// The title the sheet was opened from: a new group starts with it.
    let item: MediaItem?
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""

    var body: some View {
        LookSheet("Watch together", close: "Done") {
            if sync.participating { current } else { chooser }
        }
        .task {
            if name.isEmpty, let user = app.account?.username { name = "\(user)'s group" }
            if !sync.participating { await sync.refresh() }
        }
    }

    // MARK: In a group

    @ViewBuilder private var current: some View {
        SettingsBlock {
            SettingsFact(sync.groupName ?? "Group", [SyncLabels.phase(sync.phase), SyncLabels.quality(sync.quality)].compactMap { $0 }.joined(separator: "\n"))
            if let notice = sync.notice { SettingsNote(notice, warning: true) }
            if let reminder = sync.stayReminder, reminder.rejoin {
                SettingsButton("Watch") { sync.watch(); dismiss() }
            }
        }
        let transport = sync.transport
        if transport.visible {
            SettingsBlock("For everyone") {
                #if os(tvOS)
                if let primary = transport.primary {
                    SettingsButton(primary == "pause" ? "Pause" : "Play") { sync.requestPlayPause() }.disabled(!transport.playEnabled)
                }
                if transport.nextEnabled || transport.previousEnabled {
                    SettingsButton("Next") { sync.requestNext() }.disabled(!transport.nextEnabled)
                    SettingsButton("Previous") { sync.requestPrevious() }.disabled(!transport.previousEnabled)
                }
                #else
                HStack(spacing: 12) {
                    transportButton("Previous", systemImage: "backward.end.fill", enabled: transport.previousEnabled, id: "sync-previous") { sync.requestPrevious() }
                    if let primary = transport.primary {
                        transportButton(primary == "pause" ? "Pause" : "Play", systemImage: primary == "pause" ? "pause.fill" : "play.fill",
                                        enabled: transport.playEnabled, id: "sync-play") { sync.requestPlayPause() }
                    }
                    transportButton("Next", systemImage: "forward.end.fill", enabled: transport.nextEnabled, id: "sync-next") { sync.requestNext() }
                }
                .frame(maxWidth: .infinity)
                #endif
            }
        }
        let people = SyncPresentation.people(sync.participants)
        SettingsBlock(SyncPresentation.watchingCount(sync.participants.count)) {
            SettingsNote((people.names + (people.remaining > 0 ? ["and \(people.remaining) more"] : [])).joined(separator: "\n"))
        }
        SettingsBlock {
            SettingsToggle("Wait for me", note: "When off, the group plays on while this \(DeviceIdentity.name) loads.",
                           isOn: Binding(get: { sync.waitForMe }, set: { sync.setWaitForMe($0) }))
            SettingsButton("Leave group", role: .destructive) { sync.leave(); dismiss() }
                .accessibilityIdentifier("leave-group")
        }
    }

    #if os(iOS)
    private func transportButton(_ title: String, systemImage: String, enabled: Bool, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: systemImage).labelStyle(.iconOnly).look(.rowHeading).frame(minWidth: 56, minHeight: 48)
        }
        .buttonStyle(.bordered)
        .disabled(!enabled)
        .accessibilityLabel(title)
        .accessibilityIdentifier(id)
    }
    #endif

    // MARK: Choosing a group

    @ViewBuilder private var chooser: some View {
        let access = sync.access
        if SyncLabels.access(access.notice) != nil || sync.notice != nil {
            SettingsBlock {
                if let message = SyncLabels.access(access.notice) { SettingsNote(message) }
                if let notice = sync.notice { SettingsNote(notice, warning: true) }
            }
        }
        if access.canJoin {
            SettingsBlock("Groups on this server") {
                ForEach(sync.groups, id: \.id) { group in
                    SettingsButton(group.name.isEmpty ? "Unnamed group" : group.name, value: SyncLabels.members(group.participants.count)) {
                        sync.join(group)
                        dismiss()
                    }
                    .accessibilityLabel("Join \(group.name), \(SyncLabels.members(group.participants.count))")
                }
                if sync.groups.isEmpty { SettingsNote(sync.listFailed ? "Couldn't load the groups." : "No groups right now.") }
                refresh
            }
        }
        if access.canCreate {
            SettingsBlock("New group") {
                SettingsField("Group name", text: $name)
                    #if os(iOS)
                    .textInputAutocapitalization(.sentences)
                    #endif
                SettingsButton(item == nil ? "Create group" : "Create group and watch this") {
                    let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
                    sync.create(name: trimmed.isEmpty ? "Watch together" : trimmed, item: item, startTicks: item?.userData.playbackPositionTicks ?? 0)
                    dismiss()
                }
                .accessibilityIdentifier("create-group")
                SettingsNote("Everyone on your server can see the group and who is in it.")
            }
        }
        if !access.canJoin { SettingsBlock { refresh } }
    }

    private var refresh: some View {
        SettingsButton(sync.listing ? "Checking…" : "Refresh") { Task { await sync.refresh() } }
            .disabled(!sync.access.canRefresh)
    }
}

/// "Still in {group} · Leave", with Watch when there's something to rejoin (SYN-08). Shown on Home, Libraries and
/// title pages while this device stays in a group without a player open.
struct SyncStayBanner: View {
    @ObservedObject var sync: SyncPlaySession

    var body: some View {
        if let reminder = sync.stayReminder {
            // One row where it fits (iPad, TV); on a phone the buttons go under the group name rather than squeezing it.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 14) {
                    label(reminder).fixedSize()
                    Spacer(minLength: 8)
                    buttons(reminder)
                }
                VStack(alignment: .leading, spacing: 10) {
                    label(reminder)
                    HStack(spacing: 12) { buttons(reminder) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 18).padding(.vertical, 10)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.surface))
            .padding(.horizontal, Theme.gutter)
            #if os(tvOS)
            .focusSection()
            #endif
            .accessibilityElement(children: .contain)
        }
    }
}

private extension SyncStayBanner {
    func label(_ reminder: SyncStayReminder) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "person.2.fill").foregroundStyle(Theme.amber).accessibilityHidden(true)
            Text(reminder.leaveUnconfirmed ? "Leaving \(reminder.groupName ?? "the group")…" : "Still in \(reminder.groupName ?? "a group")")
                .look(.cardTitle)
                .lineLimit(2)
        }
    }

    @ViewBuilder func buttons(_ reminder: SyncStayReminder) -> some View {
        if reminder.rejoin {
            Button("Watch") { sync.watch() }.primaryAction().fixedSize().accessibilityIdentifier("stay-watch")
        }
        Button(reminder.leaveUnconfirmed ? "Try again" : "Leave") { sync.leave() }
            .secondaryAction().fixedSize().accessibilityIdentifier("stay-leave")
    }
}

#if os(iOS)
/// AirPlay while grouped (SYN-10): asks to leave the group first; AirPlay opens once the server accepted the Leave.
struct SyncAirPlayButton: View {
    @ObservedObject var sync: SyncPlaySession
    let route: () -> Void

    var body: some View {
        let consent = sync.airPlayConsent
        Button { sync.askToLeaveForAirPlay(route) } label: {
            Image(systemName: "airplayvideo").look(.rowHeading).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("AirPlay")
        .accessibilityIdentifier("sync-airplay")
        .confirmationDialog("Leave \(sync.groupName ?? "the group") to use AirPlay?", isPresented: Binding(
            get: { consent != nil },
            set: { if !$0, let consent, sync.airPlayConsent == consent { sync.cancelAirPlay(consent) } }
        ), titleVisibility: .visible) {
            // Each answer carries the consent this dialog showed; an older dialog can't answer a newer question.
            if let consent {
                Button("Leave group and use AirPlay", role: .destructive) { sync.leaveForAirPlay(consent) }
                Button("Cancel", role: .cancel) { sync.cancelAirPlay(consent) }
            }
        } message: {
            Text("AirPlay can't stay in step with the group. Everyone else keeps watching together.")
        }
    }
}
#endif

/// The player's compact group chip (SYN-06): group name and phase, plus this device's own sync estimate.
struct SyncGroupChip: View {
    @ObservedObject var sync: SyncPlaySession
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            // The whole status where it fits, else the group's name, else the icon (the sheet has the rest), so the
            // chip never shows clipped fragments beside the player's other buttons.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 6) {
                    Image(systemName: "person.2.fill")
                    Text(sync.groupName ?? "Group").lineLimit(1).fixedSize()
                    Text("·").opacity(0.6)
                    Text(SyncLabels.phase(sync.phase)).lineLimit(1).fixedSize()
                }
                HStack(spacing: 6) {
                    Image(systemName: "person.2.fill")
                    Text(sync.groupName ?? "Group").lineLimit(1).fixedSize()
                }
                Image(systemName: "person.2.fill")
            }
            .look(.small, .semibold)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .background(Capsule().fill(.black.opacity(0.55)))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Watch together: \(sync.groupName ?? "group"), \(SyncLabels.phase(sync.phase))\(SyncLabels.quality(sync.quality).map { ", \($0)" } ?? "")")
        .accessibilityIdentifier("sync-chip")
    }
}

enum SyncLabels {
    static func phase(_ phase: SyncPhase) -> String {
        switch phase {
        case .EMPTY: return "Nothing playing yet"
        case .JOINING: return "Joining…"
        case .WAITING, .WAITING_BUFFER, .WAITING_SEEK: return "Waiting for everyone"
        case .PLAYING: return "Playing together"
        case .PAUSED: return "Paused"
        case .RECONNECTING: return "Reconnecting…"
        case .LEAVING: return "Leaving…"
        case .ERROR: return "Needs attention"
        }
    }

    /// Only this device's estimate; never a claim about other people's screens.
    static func quality(_ quality: SyncQuality) -> String? {
        switch quality {
        case .UNKNOWN: return nil
        case .IN_SYNC: return "This device: in sync"
        case .CATCHING_UP: return "This device: catching up"
        case .OUT_OF_SYNC: return "This device: out of sync"
        }
    }

    static func access(_ notice: SyncAccessNotice) -> String? {
        switch notice {
        case .UNKNOWN: return nil
        case .CHECKING: return "Checking whether this viewer can use Watch together…"
        case .UNAVAILABLE: return "Couldn't check Watch together on this server. Try Refresh."
        case .DENIED: return "This server's administrator hasn't allowed this viewer to use Watch together."
        case .ALLOWED: return nil
        }
    }

    static func members(_ count: Int) -> String { count == 1 ? "1 person" : "\(count) people" }
}
