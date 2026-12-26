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
        Button { showing = true } label: { Label(tr("Watch together"), systemImage: "person.2") }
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
        LookSheet(tr("Watch together"), close: tr("Done")) {
            if sync.participating { current } else { chooser }
        }
        .task {
            if name.isEmpty, let user = app.account?.username { name = tr("{user}’s group", ["user": user]) }
            if !sync.participating { await sync.refresh() }
        }
    }

    // MARK: In a group

    @ViewBuilder private var current: some View {
        SettingsBlock {
            SettingsFact(sync.groupName ?? tr("Group"), [SyncLabels.phase(sync.phase), SyncLabels.quality(sync.quality)].compactMap { $0 }.joined(separator: "\n"))
            if let notice = sync.notice { SettingsNote(notice, warning: true) }
            if let reminder = sync.stayReminder, reminder.rejoin {
                // For translators: a button: go back to watching with the group.
                SettingsButton(tr("Watch")) { sync.watch(); dismiss() }
            }
        }
        let transport = sync.transport
        if transport.visible {
            SettingsBlock(tr("For everyone")) {
                #if os(tvOS)
                if let primary = transport.primary {
                    SettingsButton(primary == "pause" ? tr("Pause") : tr("Play")) { sync.requestPlayPause() }.disabled(!transport.playEnabled)
                }
                if transport.nextEnabled || transport.previousEnabled {
                    SettingsButton(trIn("the next title", "Next")) { sync.requestNext() }.disabled(!transport.nextEnabled)
                    SettingsButton(tr("Previous")) { sync.requestPrevious() }.disabled(!transport.previousEnabled)
                }
                #else
                HStack(spacing: 12) {
                    transportButton(tr("Previous"), systemImage: "backward.end.fill", enabled: transport.previousEnabled, id: "sync-previous") { sync.requestPrevious() }
                    if let primary = transport.primary {
                        transportButton(primary == "pause" ? tr("Pause") : tr("Play"), systemImage: primary == "pause" ? "pause.fill" : "play.fill",
                                        enabled: transport.playEnabled, id: "sync-play") { sync.requestPlayPause() }
                    }
                    transportButton(trIn("the next title", "Next"), systemImage: "forward.end.fill", enabled: transport.nextEnabled, id: "sync-next") { sync.requestNext() }
                }
                .frame(maxWidth: .infinity)
                #endif
            }
        }
        let people = SyncPresentation.people(sync.participants)
        // For translators: follows a list of names of people watching together.
        let more = people.remaining > 0 ? [trn(people.remaining, "and {n} more", "and {n} more", ["n": counted(people.remaining)])] : []
        SettingsBlock(SyncPresentation.watchingCount(sync.participants.count)) {
            SettingsNote((people.names + more).joined(separator: "\n"))
        }
        SettingsBlock {
            SettingsToggle(
                tr("Wait for me"),
                // For translators: {device} is a product name such as iPhone, iPad or Apple TV.
                note: tr("When off, the group plays on while this {device} loads.", ["device": DeviceIdentity.name]),
                isOn: Binding(get: { sync.waitForMe }, set: { sync.setWaitForMe($0) })
            )
            SettingsButton(tr("Leave group"), role: .destructive) { sync.leave(); dismiss() }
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
            SettingsBlock(tr("Groups on this server")) {
                ForEach(sync.groups, id: \.id) { group in
                    SettingsButton(group.name.isEmpty ? tr("Unnamed group") : group.name, value: SyncLabels.members(group.participants.count)) {
                        sync.join(group)
                        dismiss()
                    }
                    .accessibilityLabel(commas([tr("Join {group}", ["group": group.name]), SyncLabels.members(group.participants.count)]))
                }
                if sync.groups.isEmpty { SettingsNote(sync.listFailed ? tr("Couldn't load the groups.") : tr("No groups right now.")) }
                refresh
            }
        }
        if access.canCreate {
            SettingsBlock(tr("New group")) {
                SettingsField(tr("Group name"), text: $name)
                    #if os(iOS)
                    .textInputAutocapitalization(.sentences)
                    #endif
                SettingsButton(item == nil ? tr("Create group") : tr("Create group and watch this")) {
                    let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
                    sync.create(name: trimmed.isEmpty ? tr("Watch together") : trimmed, item: item, startTicks: item?.userData.playbackPositionTicks ?? 0)
                    dismiss()
                }
                .accessibilityIdentifier("create-group")
                SettingsNote(tr("Everyone on your server can see the group and who is in it."))
            }
        }
        if !access.canJoin { SettingsBlock { refresh } }
    }

    private var refresh: some View {
        SettingsButton(sync.listing ? tr("Checking…") : tr("Refresh")) { Task { await sync.refresh() } }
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
            Text(reminder.leaveUnconfirmed
                 ? (reminder.groupName.map { tr("Leaving {group}…", ["group": $0]) } ?? tr("Leaving the group…"))
                 : (reminder.groupName.map { tr("Still in {group}", ["group": $0]) } ?? tr("Still in a group")))
                .look(.cardTitle)
                .lineLimit(2)
        }
    }

    @ViewBuilder func buttons(_ reminder: SyncStayReminder) -> some View {
        if reminder.rejoin {
            // For translators: a button: go back to watching with the group.
            Button(tr("Watch")) { sync.watch() }.primaryAction().fixedSize().accessibilityIdentifier("stay-watch")
        }
        Button(reminder.leaveUnconfirmed ? tr("Try again") : tr("Leave")) { sync.leave() }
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
        .confirmationDialog(sync.groupName.map { tr("Leave {group} to use AirPlay?", ["group": $0]) } ?? tr("Leave the group to use AirPlay?"), isPresented: Binding(
            get: { consent != nil },
            set: { if !$0, let consent, sync.airPlayConsent == consent { sync.cancelAirPlay(consent) } }
        ), titleVisibility: .visible) {
            // Each answer carries the consent this dialog showed; an older dialog can't answer a newer question.
            if let consent {
                Button(tr("Leave group and use AirPlay"), role: .destructive) { sync.leaveForAirPlay(consent) }
                Button(tr("Cancel"), role: .cancel) { sync.cancelAirPlay(consent) }
            }
        } message: {
            Text(tr("AirPlay can't stay in step with the group. Everyone else keeps watching together."))
        }
    }
}
#endif

/// The player's compact group chip (SYN-06): group name and phase, plus this device's own sync estimate.
struct SyncGroupChip: View {
    @ObservedObject var sync: SyncPlaySession
    let action: () -> Void

    private var accessibilityText: String {
        let heading = sync.groupName.map { tr("Watch together: {group}", ["group": $0]) } ?? tr("Watch together: group")
        return commas([heading, SyncLabels.phase(sync.phase), SyncLabels.quality(sync.quality)].compactMap { $0 })
    }

    var body: some View {
        Button(action: action) {
            // The whole status where it fits, else the group's name, else the icon (the sheet has the rest), so the
            // chip never shows clipped fragments beside the player's other buttons.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 6) {
                    Image(systemName: "person.2.fill")
                    Text(sync.groupName ?? tr("Group")).lineLimit(1).fixedSize()
                    Text("·").opacity(0.6)
                    Text(SyncLabels.phase(sync.phase)).lineLimit(1).fixedSize()
                }
                HStack(spacing: 6) {
                    Image(systemName: "person.2.fill")
                    Text(sync.groupName ?? tr("Group")).lineLimit(1).fixedSize()
                }
                Image(systemName: "person.2.fill")
            }
            .look(.small, .semibold)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .background(Capsule().fill(.black.opacity(0.55)))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityText)
        .accessibilityIdentifier("sync-chip")
    }
}

enum SyncLabels {
    static func phase(_ phase: SyncPhase) -> String {
        switch phase {
        case .EMPTY: return tr("Nothing playing yet")
        case .JOINING: return tr("Joining…")
        case .WAITING, .WAITING_BUFFER, .WAITING_SEEK: return tr("Waiting for everyone")
        case .PLAYING: return tr("Playing together")
        case .PAUSED: return tr("Paused")
        case .RECONNECTING: return tr("Reconnecting…")
        case .LEAVING: return tr("Leaving…")
        case .ERROR: return tr("Needs attention")
        }
    }

    /// Only this device's estimate; never a claim about other people's screens.
    static func quality(_ quality: SyncQuality) -> String? {
        switch quality {
        case .UNKNOWN: return nil
        case .IN_SYNC: return tr("This device: in sync")
        case .CATCHING_UP: return tr("This device: catching up")
        case .OUT_OF_SYNC: return tr("This device: out of sync")
        }
    }

    static func access(_ notice: SyncAccessNotice) -> String? {
        switch notice {
        case .UNKNOWN: return nil
        case .CHECKING: return tr("Checking whether this viewer can use Watch together…")
        case .UNAVAILABLE: return tr("Couldn't check Watch together on this server. Try Refresh.")
        case .DENIED: return tr("This server's administrator hasn't allowed this viewer to use Watch together.")
        case .ALLOWED: return nil
        }
    }

    static func members(_ count: Int) -> String { trn(count, "{n} person", "{n} people", ["n": counted(count)]) }
}
