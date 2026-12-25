// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import SwiftUI
import PictureshowCore

/// One list of everywhere this can play (CAST-24, REM-01): "Devices" from Home's header, "Play on" with a title waiting.
struct PlayOnSheet: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var remote: RemoteControl
    @ObservedObject var sync: SyncPlaySession
    @State private var targets: [RemotePlaybackTarget] = []
    @State private var loading = true
    @State private var failed = false
    @State private var fromStart = false

    private var waiting: MediaItem? { remote.pendingPlay }
    private var attached: RemotePlaybackTarget? { remote.link == .attached ? remote.target : nil }

    var body: some View {
        NavigationStack {
            SettingsPage(title: waiting == nil ? tr("Devices") : RemotePickerPresentation(mediaRequestPresent: true).title) {
                if let place = waiting?.userData.playbackPositionTicks, place > 0 {
                    SettingsBlock {
                        SettingsOptionRows(selection: $fromStart, options: [(false, Catalog.resumeLabel(place)), (true, tr("From the start"))], closes: false)
                    }
                }
                SettingsBlock {
                    DeviceRow(symbol: UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone", title: tr("This device"),
                              notes: [waiting != nil ? nil : attached == nil ? tr("Titles play here") : tr("Stop controlling the other device")]) { here() }
                    if let attached, waiting == nil {
                        DeviceRow(symbol: symbol(attached), title: name(attached), notes: [tr("Open the remote")]) { remote.open() }
                    }
                }
                SettingsBlock(tr("TVs and other devices")) {
                    // The one being controlled has its own row above.
                    let others = targets.filter { waiting != nil || $0.id != attached?.id }
                    if others.isEmpty {
                        SettingsNote(loading ? tr("Looking for TVs…") : failed ? tr("Couldn't reach the server. Check your connection.")
                                     : attached == nil || waiting != nil ? tr("None found. Open Pictureshow on your TV and sign in.") : tr("No others found."))
                    }
                    ForEach(others) { target in
                        DeviceRow(symbol: symbol(target), title: name(target), notes: [
                            target.sameViewer ? nil : target.viewerName.map { tr("Signed in as {user}", ["user": $0]) }, otherApp(target),
                            target.playingTitle.map { tr("Playing {title}", ["title": $0]) } ?? (target.playing ? tr("In use") : tr("Ready")),
                        ]) { remote.attach(target, fromStart: fromStart) }
                            .accessibilityIdentifier("play-on-\(target.name)")
                        // Only a TV that is playing something has a next and a queue; its row itself plays the title there now.
                        if let waiting, target.playing {
                            HStack(spacing: 24) {
                                Button(trIn("a title on a TV", "Play next")) { remote.queue(waiting, on: target, next: true) }
                                Button(tr("Add to queue")) { remote.queue(waiting, on: target, next: false) }
                                Spacer(minLength: 0)
                            }
                            .buttonStyle(.borderless).tint(Theme.text).padding(.leading, DeviceRow.inset)
                        }
                    }
                }
                if waiting == nil {
                    SettingsBlock {
                        DeviceRow(symbol: "person.2", title: tr("Watch together"), notes: [sync.groupName.map { tr("In {group}", ["group": $0]) } ?? tr("Play in step with people elsewhere")]) { remote.watchTogether() }
                    }
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if waiting == nil { ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { remote.choosing = false } } }
                else { ToolbarItem(placement: .cancellationAction) { Button(tr("Cancel")) { remote.choosing = false } } }
            }
        }
        .presentationDetents([.medium, .large])
        // The list asks again by itself while it is open, so there is nothing to press.
        .task {
            while !Task.isCancelled {
                do { targets = try await remote.targets(); failed = false }
                catch { failed = true }
                loading = false
                try? await Task.sleep(for: .seconds(4))
            }
        }
    }

    private func here() {
        let item = waiting
        remote.choosing = false
        if let item { app.play(item, fromStart: fromStart) } else { remote.disconnect() }
    }

    /// Same-named devices stay tellable apart by the end of their id, never by an address.
    private func name(_ target: RemotePlaybackTarget) -> String {
        guard target.duplicateName, let device = target.reducerValue["device"] as? String else { return target.name }
        return "\(target.name) (\(device.suffix(4)))"
    }

    /// Which app is open there, where it isn't Pictureshow and the device's name doesn't already say.
    private func otherApp(_ target: RemotePlaybackTarget) -> String? {
        let client = target.client
        return client.isEmpty || client.hasPrefix("Pictureshow") || target.name.localizedCaseInsensitiveContains(client) ? nil : client
    }

    /// The server doesn't say what a device is, so its own name and its app's do.
    private func symbol(_ target: RemotePlaybackTarget) -> String {
        let words = "\(target.name) \(target.client)".lowercased()
        if words.contains("tv") { return "tv" }
        if ["web", "browser", "desktop", "mac", "windows", "linux"].contains(where: { words.contains($0) }) { return "desktopcomputer" }
        return ["phone", "ipad", "tablet", "pixel", "galaxy"].contains(where: { words.contains($0) }) ? "iphone" : "tv"
    }
}

/// A place: its picture, its name, and what is going on there in quieter words.
private struct DeviceRow: View {
    static let inset: CGFloat = 44
    let symbol: String
    let title: String
    let notes: [String?]
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: symbol).look(.rowHeading).foregroundStyle(Theme.muted).frame(width: 30).accessibilityHidden(true)
                SettingsRowText(title: title, note: notes.compactMap { $0 }.joined(separator: "\n").nilIfBlank)
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
        }
        .foregroundStyle(.primary)
    }
}

/// Home's way to the list; filled while a TV or a group is attached.
struct DevicesButton: View {
    @ObservedObject var remote: RemoteControl
    @ObservedObject var sync: SyncPlaySession

    var body: some View {
        let on = remote.link == .attached || sync.participating
        Button { remote.choose() } label: { Image(systemName: on ? "tv.fill" : "tv") }
            .accessibilityLabel(on ? tr("Devices, connected") : tr("Devices"))
    }
}

/// The remote for the attached TV (REM-04, REM-06). Every control reflects what the TV reports.
struct RemoteScreen: View {
    @ObservedObject var remote: RemoteControl
    @Environment(\.dismiss) private var dismiss
    @State private var scrub: Double?
    @State private var volume: Double?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    header
                    if remote.link == .lost { lost } else if remote.now != nil { transport; tracks; volumeControl } else { idle }
                    actions
                }
                .padding(20)
            }
            .navigationTitle(remote.targetName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { dismiss() } } }
        }
    }

    private var header: some View {
        VStack(spacing: 6) {
            Image(systemName: "tv").font(.system(size: 40)).foregroundStyle(.secondary)
            if let viewer = remote.otherViewerName {
                Text(tr("Signed in as {user}", ["user": viewer])).look(.note).foregroundStyle(.secondary)
            }
            // A fixed-height line, so a status appearing or clearing never moves a control (REM-04).
            Text(remote.status ?? " ").look(.note).foregroundStyle(.secondary).lineLimit(2)
                .frame(minHeight: 36, alignment: .top).multilineTextAlignment(.center)
        }
    }

    private var idle: some View {
        Text(tr("Nothing is playing on {device}. Pick a title and choose Play on {device}.", ["device": remote.targetName]))
            .multilineTextAlignment(.center).foregroundStyle(.secondary)
    }

    private var lost: some View {
        VStack(spacing: 12) {
            Text(tr("{device} isn't connected any more", ["device": remote.targetName])).look(.button)
            Text(tr("It may have restarted or closed Pictureshow. Choose it again to keep controlling it."))
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            Button(tr("Choose a TV")) { remote.choose() }.primaryAction()
        }
    }

    private var transport: some View {
        VStack(spacing: 16) {
            Text(remote.now?["title"] as? String ?? tr("Playing")).look(.rowHeading).multilineTextAlignment(.center)
            if remote.durationSeconds > 0 {
                VStack(spacing: 4) {
                    Slider(value: Binding(get: { scrub ?? remote.positionSeconds }, set: { scrub = $0 }), in: 0...remote.durationSeconds) { editing in
                        if !editing, let target = scrub { remote.seek(toSeconds: target); scrub = nil }
                    }
                    .disabled(!remote.canSeek)
                    .accessibilityLabel(tr("Position"))
                    HStack {
                        Text(Self.clock(scrub ?? remote.positionSeconds))
                        Spacer()
                        Text(Self.clock(remote.durationSeconds))
                    }
                    .look(.small, digits: true).foregroundStyle(.secondary)
                }
            }
            HStack(spacing: 0) {
                control("backward.end.fill", tr("Previous")) { remote.previous() }
                control("gobackward.10", tr("Back 10 seconds")) { remote.skip(by: -10) }.disabled(!remote.canSeek)
                control(remote.paused ? "play.fill" : "pause.fill", remote.paused ? tr("Play") : tr("Pause"), large: true) { remote.togglePause() }
                control("goforward.30", tr("Forward 30 seconds")) { remote.skip(by: 30) }.disabled(!remote.canSeek)
                control("forward.end.fill", trIn("the next title", "Next")) { remote.next() }
            }
            Button(role: .destructive) { remote.stop() } label: { Label(tr("Stop"), systemImage: "stop.fill") }
                .secondaryAction()
        }
    }

    private func control(_ symbol: String, _ label: String, large: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(large ? .largeTitle : .title2).frame(maxWidth: .infinity, minHeight: 56)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    @ViewBuilder private var tracks: some View {
        let audio = remote.tracks.filter { $0.type == "Audio" }, subtitles = remote.tracks.filter { $0.type == "Subtitle" }
        if !audio.isEmpty || !subtitles.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                if remote.commands.contains("SetAudioStreamIndex"), audio.count > 1 {
                    trackMenu(tr("Audio"), audio, selected: remote.now?["audio"] as? Int, off: false) { remote.audio($0) }
                }
                if remote.commands.contains("SetSubtitleStreamIndex"), !subtitles.isEmpty {
                    trackMenu(tr("Subtitles"), subtitles, selected: remote.now?["subtitle"] as? Int, off: true) { remote.subtitle($0) }
                }
                if remote.now?["audio"] is NSNull || remote.now?["subtitle"] is NSNull {
                    Text(tr("The TV shows its choice here after you pick one.")).look(.note).foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func trackMenu(_ title: String, _ list: [[String: Any]], selected: Int?, off: Bool, pick: @escaping (Int) -> Void) -> some View {
        let label = selected == -1 ? trIn("subtitles", "Off") : list.first { $0.index == selected }?["label"] as? String
        return Menu {
            if off { Button { pick(-1) } label: { if selected == -1 { Label(trIn("subtitles", "Off"), systemImage: "checkmark") } else { Text(trIn("subtitles", "Off")) } } }
            ForEach(list.indices, id: \.self) { i in
                let track = list[i], name = track["label"] as? String ?? tr("Track {n}", ["n": track.index])
                Button { pick(track.index) } label: { if track.index == selected { Label(name, systemImage: "checkmark") } else { Text(name) } }
            }
        } label: {
            HStack {
                Text(title)
                Spacer()
                Text(label ?? tr("Not reported")).foregroundStyle(.secondary).lineLimit(1)
                Image(systemName: "chevron.up.chevron.down").look(.note).foregroundStyle(.secondary)
            }
            .frame(minHeight: 44)
        }
    }

    @ViewBuilder private var volumeControl: some View {
        if remote.supportsVolume, let level = remote.now?["volume"] as? Int {
            HStack {
                Image(systemName: "speaker.fill").foregroundStyle(.secondary)
                Slider(value: Binding(get: { volume ?? Double(level) }, set: { volume = $0 }), in: 0...100) { editing in
                    if !editing, let v = volume { remote.volume(Int(v.rounded())); volume = nil }
                }
                .accessibilityLabel(tr("Volume"))
                Image(systemName: "speaker.wave.3.fill").foregroundStyle(.secondary)
            }
        } else if remote.now != nil {
            Text(tr("Use the TV's own remote for volume.")).look(.note).foregroundStyle(.secondary)
        }
    }

    private var actions: some View {
        VStack(spacing: 12) {
            if remote.link == .attached {
                Button { remote.choose() } label: { Text(tr("Choose another TV")).frame(maxWidth: .infinity, minHeight: 48) }
                    .secondaryAction()
            }
            Button { remote.disconnect(); dismiss() } label: { Text(tr("Disconnect")).frame(maxWidth: .infinity, minHeight: 48) }
                .secondaryAction()
            Text(tr("Disconnecting leaves the TV playing.")).look(.note).foregroundStyle(.secondary)
        }
        .padding(.top, 8)
    }

    static func clock(_ seconds: Double) -> String {
        let s = Int(max(0, seconds)), h = s / 3600, m = s / 60 % 60, r = s % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, r) : String(format: "%d:%02d", m, r)
    }
}

/// The persistent bar while a TV is attached: status first, TV name second; tapping opens the remote and sends nothing.
///
/// On iOS 26.1 and later it sits in the tab bar's accessory slot, where the system draws its background and keeps it
/// clear of the floating tab bar; earlier systems get it as a bar above the tab bar.
struct RemoteBar: View {
    @ObservedObject var remote: RemoteControl
    var accessory = false

    var body: some View {
        if remote.link != .none {
            Button { remote.showingRemote = true } label: {
                HStack(spacing: 12) {
                    Image(systemName: "tv").font(accessory ? .body : .title3)
                    VStack(alignment: .leading, spacing: accessory ? 0 : 2) {
                        Text(line).font(accessory ? .footnote.weight(.semibold) : .subheadline.weight(.semibold)).lineLimit(1)
                        Text(remote.targetName).font(accessory ? .caption2 : .footnote).foregroundStyle(.secondary).lineLimit(1)
                    }
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.up").foregroundStyle(.secondary)
                }
                .padding(.horizontal, 16)
                .frame(minHeight: accessory ? 0 : 64)
                .frame(maxHeight: accessory ? .infinity : nil)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .background { if !accessory { Rectangle().fill(.bar) } }
            .overlay(alignment: .top) { if !accessory { Divider() } }
            .accessibilityIdentifier("remote-bar")
        }
    }

    /// Whether the system accessory slot carries the bar (so the per-tab inset stays empty).
    static var usesAccessory: Bool { if #available(iOS 26.1, *) { true } else { false } }

    private var line: String {
        if let status = remote.status { return status }
        if remote.link == .lost { return tr("Not connected") }
        guard let now = remote.now else { return tr("Nothing playing") }
        let title = now["title"] as? String ?? tr("Playing")
        return remote.paused ? tr("Paused") + " · " + title : title
    }
}

private extension Dictionary where Key == String, Value == Any {
    var type: String { self["type"] as? String ?? "" }
    var index: Int { self["index"] as? Int ?? 0 }
}
#endif
