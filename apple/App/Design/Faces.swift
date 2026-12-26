// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// A viewer in a circle: their picture on the server, else the first letter of their name on a colour of their own.
struct Face: View {
    let viewer: Account
    let size: CGFloat
    /// Headers typed while signing in, which aren't kept yet.
    var pending: SignInHeaders?
    @State private var picture: UIImage?

    static func addresses(_ viewer: Account) -> [URL] {
        [("UserImage", [URLQueryItem(name: "userId", value: viewer.userId)]),
         ("Users/\(ServerURLs.encode(viewer.userId))/Images/Primary", [URLQueryItem(name: "maxWidth", value: "400")])]
            .compactMap { try? ServerURLs.endpoint(viewer.server, path: $0.0, query: $0.1) }
    }

    /// Steady for a viewer, and dark enough for white letters.
    private var color: Color {
        let hue = viewer.userId.unicodeScalars.reduce(UInt32(7)) { $0 &* 31 &+ $1.value } % 360
        return Color(hue: Double(hue) / 360, saturation: 0.55, brightness: 0.5)
    }

    var body: some View {
        ZStack {
            color
            if let picture { Image(uiImage: picture).resizable().scaledToFill() } else {
                Text(viewer.username.trimmingCharacters(in: .whitespaces).prefix(1).uppercased().nilIfBlank ?? "?")
                    .font(.system(size: size * 0.4, weight: .semibold)).foregroundStyle(.white)
            }
        }
        .frame(width: size, height: size).clipShape(Circle())
        .accessibilityHidden(true)
        .task(id: viewer.key) {
            let client = AppModel.makeClient(deviceID: viewer.deviceID, pending: pending)
            picture = nil
            for url in Self.addresses(viewer) {
                guard let image = await ArtworkLoader.shared.image(url, account: viewer, client: client) else { continue }
                picture = image
                // The address stays the same when somebody picks another picture, so it is read again once.
                if let newer = await ArtworkLoader.shared.reread(url, account: viewer, client: client), !Task.isCancelled { picture = newer }
                return
            }
        }
    }
}

/// One person to choose, or the place to add one.
struct FaceButton<Picture: View>: View {
    let name: String
    var lines: [String] = []
    var current = false
    let action: () -> Void
    @ViewBuilder let picture: () -> Picture
    static var size: CGFloat { platformValue(tv: 240, touch: 88) }

    @FocusState private var focused: Bool
    @Environment(\.dynamicTypeSize) private var textSize
    private var large: Bool { textSize.isAccessibilitySize }

    var body: some View {
        #if os(tvOS)
        VStack(spacing: 28) {
            Button(action: action) { picture() }.buttonStyle(.lookFace).focused($focused)
                .accessibilityLabel(commas([name] + lines))
                .accessibilityAddTraits(current ? .isSelected : [])
            words(focused ? Theme.text : Theme.muted).accessibilityHidden(true)
        }
        .frame(width: Self.size + 60)
        #else
        Button(action: action) {
            if large {
                HStack(spacing: 16) { picture(); words(Theme.text); Spacer(minLength: 0) }
            } else {
                VStack(spacing: 10) { picture(); words(Theme.text) }.frame(width: Self.size + 16)
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(commas([name] + lines))
        .accessibilityAddTraits(current ? [.isButton, .isSelected] : .isButton)
        #endif
    }

    private func words(_ color: Color) -> some View {
        VStack(alignment: large ? .leading : .center, spacing: 4) {
            Text(name).look(platformValue(tv: .button, touch: .cardTitle)).foregroundStyle(color).lineLimit(large ? 3 : 2)
            ForEach(lines, id: \.self) { Text($0).look(.small).foregroundStyle(Theme.muted).lineLimit(large ? 3 : 1) }
        }
        .multilineTextAlignment(large ? .leading : .center)
    }
}

/// AUTH-20: who is watching. Taking someone off this device is on another page, never beside the choice.
struct FacePicker: View {
    @EnvironmentObject private var app: AppModel
    var adds = true
    /// The one already watching was chosen: back to where they were.
    var stays: () -> Void = {}
    @FocusState private var focused: String?
    @Environment(\.dynamicTypeSize) private var textSize

    private func lines(_ viewer: Account) -> [String] {
        let status: String?
        if !viewer.isSignedIn {
            status = tr("Signed out")
        } else if app.pinGateNeeded(viewer) {
            // For translators: short label under a profile name meaning it is locked with a PIN.
            status = tr("PIN")
        } else {
            status = nil
        }
        return [app.servers.count > 1 ? ServerLabels.spoken(viewer.server, all: app.servers) : nil, status].compactMap { $0 }
    }

    var body: some View {
        #if os(tvOS)
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: 40) { people }
            ScrollView(.horizontal, showsIndicators: false) { HStack(alignment: .top, spacing: 40) { people }.padding(.vertical, 40) }.scrollClipDisabled()
        }
        .focusSection()
        .defaultFocus($focused, app.account?.key ?? app.accounts.first?.key)
        #else
        if textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 20) { people }
        } else { ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: 12) { people }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 12, alignment: .top)], spacing: 24) { people }
        } }
        #endif
    }

    @ViewBuilder private var people: some View {
        ForEach(app.accounts, id: \.key) { viewer in
            FaceButton(name: viewer.username, lines: lines(viewer), current: viewer.key == app.account?.key) {
                if viewer.key == app.account?.key, viewer.isSignedIn { stays() } else { app.select(viewer) }
            } picture: {
                Face(viewer: viewer, size: FaceButton<Face>.size)
                    .overlay { if !isTelevision, viewer.key == app.account?.key { Circle().strokeBorder(Theme.text, lineWidth: 3).padding(-5) } }
            }
            .focused($focused, equals: viewer.key)
        }
        if adds {
            FaceButton(name: tr("Add user")) { app.addingAccount = true } picture: {
                Circle().fill(Theme.raised).frame(width: FaceButton<Face>.size, height: FaceButton<Face>.size)
                    .overlay { Image(systemName: "plus").font(.system(size: platformValue(tv: 72, touch: 28), weight: .medium)).foregroundStyle(Theme.muted) }
            }
            .focused($focused, equals: "add")
        }
    }
}
