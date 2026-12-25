// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Combine
import PictureshowCore
import SwiftUI

/// MUS-12: what a music page stands on. The artist's wide photo, or the cover, blurred, where there is none. The last picture
/// stays until the next one has loaded.
@MainActor final class MusicPhoto: ObservableObject {
    struct Picture: Equatable {
        let id: String
        let image: UIImage
        /// A cover: never stretched sharp behind a page.
        let soft: Bool
    }
    @Published private(set) var picture: Picture?
    private var wanted: String?

    func load(app: AppModel, _ item: MusicItem?, cover: URL?) async {
        guard let account = app.account, let client = app.client else { return }
        let artists = item.map { MusicCatalog.photoArtists($0) } ?? []
        let key = "\(account.key) \(artists.joined(separator: " "))"
        // The next song of the same artist keeps the photo.
        if !artists.isEmpty, wanted == key, picture?.soft == false { return }
        wanted = key
        var found: Picture?
        for id in artists {
            guard let artist = try? await client.item(account: account, id: id), let photo = MusicCatalog.artistPhoto(artist) else { continue }
            let url = client.image(account: account, id: photo.itemId, type: "Backdrop/0", tag: photo.tag, width: platformValue(tv: 1920, touch: 1280))
            if let url, let image = await ArtworkLoader.shared.image(url, account: account, client: client) {
                found = Picture(id: url.absoluteString, image: image, soft: false)
                break
            }
        }
        if found == nil, let cover, let image = await ArtworkLoader.shared.image(cover, account: account, client: client) {
            found = Picture(id: cover.absoluteString, image: image.preparingThumbnail(of: CGSize(width: 48, height: 48)) ?? image, soft: true)
        }
        guard !Task.isCancelled, wanted == key else { return }
        picture = found
    }
}

struct MusicStage: View {
    @ObservedObject var photo: MusicPhoto
    var body: some View {
        ZStack {
            Theme.background
            if let picture = photo.picture {
                Color.clear
                    .overlay(alignment: .top) {
                        Image(uiImage: picture.image).resizable().aspectRatio(contentMode: .fill)
                            .blur(radius: picture.soft ? platformValue(tv: 80, touch: 40) : 0, opaque: true)
                            .opacity(picture.soft ? 0.75 : 1)
                    }
                    .clipped()
                    .id(picture.id).transition(.opacity)
            }
        }
        .animation(LookSettings.motion(.easeOut(duration: DesignTokens.heroTime)), value: photo.picture)
        .allowsHitTesting(false).accessibilityHidden(true)
    }
}

/// What plays, for the pages that light it and needn't follow its clock.
@MainActor final class MusicMark: ObservableObject {
    struct Now: Equatable {
        var song: String?
        var context: String?
        var sounding = false
        /// Its queue has begun.
        var underway = false
    }
    @Published private(set) var now = Now()
    private var watch: AnyCancellable?

    init(_ music: MusicHost) {
        watch = music.objectWillChange.receive(on: DispatchQueue.main).sink { [weak self, weak music] _ in
            guard let self, let music else { return }
            let next = Now(song: music.currentCard?.id, context: music.playContext, sounding: music.sounding, underway: music.underway)
            if next != self.now { self.now = next }
        }
    }
}

/// The bars of the song that plays, moving while it does.
struct SongBars: View {
    var moving: Bool
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        Image(systemName: "waveform").symbolEffect(.variableColor.iterative, options: .repeating, isActive: moving && !still)
            .accessibilityLabel(moving ? tr("Now playing") : tr("Paused"))
    }
}

/// The song in the player as the server knows it: whose photo to stand on, and whether it is a favorite.
@MainActor final class MusicSong: ObservableObject {
    @Published private(set) var item: MusicItem?

    func load(app: AppModel, id: String) async {
        if item?.id != id { item = nil }
        guard let account = app.account, let client = app.client else { return }
        let found = try? await client.musicItems(account: account, ids: [id]).first
        if !Task.isCancelled { item = found }
    }

    func toggleFavorite(app: AppModel) async {
        guard let item, let account = app.account, let client = app.client else { return }
        self.item?.isFavorite.toggle()
        do {
            let data = try await client.favorite(account: account, itemID: item.id, value: !item.isFavorite)
            if self.item?.id == item.id { self.item?.isFavorite = data.isFavorite }
        } catch {
            if self.item?.id == item.id { self.item?.isFavorite = item.isFavorite }
            if case ClientError.invalidCredentials = error { app.expire(account) } else { app.music.message = tr("That change didn't save. Try again.") }
        }
    }
}

/// An icon of the music player. `on` is lit; `main` is the one round Play.
struct MusicIconStyle: ButtonStyle {
    var on = false
    var main = false
    var disc = false
    func makeBody(configuration: Configuration) -> some View { MusicIconBody(configuration: configuration, on: on, main: main, disc: disc) }
}

/// Play or Pause, and a turning ring while the song waits for the server.
struct MusicToggleLabel: View {
    @ObservedObject var music: MusicHost

    var body: some View {
        Label { Text(music.sounding ? tr("Pause") : tr("Play")) } icon: {
            if music.sounding, music.waiting {
                TimelineView(.animation) { time in
                    Circle().trim(from: 0, to: 0.72).stroke(style: StrokeStyle(lineWidth: platformValue(tv: 5, touch: 3), lineCap: .round))
                        .rotationEffect(.degrees(time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1) * 360))
                }
                .frame(width: platformValue(tv: 36, touch: 22), height: platformValue(tv: 36, touch: 22))
            } else { Image(systemName: music.sounding ? "pause.fill" : "play.fill") }
        }
        .accessibilityValue(music.sounding && music.waiting ? tr("Waiting for the server") : "")
    }
}

private struct MusicIconBody: View {
    let configuration: ButtonStyleConfiguration
    let on, main, disc: Bool
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        let side: CGFloat = main ? platformValue(tv: 104, touch: 68) : platformValue(tv: 80, touch: 48)
        configuration.label.labelStyle(.iconOnly)
            .font(.system(size: main ? platformValue(tv: 44, touch: 28) : platformValue(tv: 34, touch: 21), weight: .semibold))
            .frame(width: side, height: side)
            #if os(tvOS)
            // Under the remote the button is white and its amber gone; the dot still says it's on.
            .overlay(alignment: .bottom) { if on, !main { Circle().frame(width: 7, height: 7).padding(.bottom, 9) } }
            #endif
            .foregroundStyle(ink)
            .background(Circle().fill(ground))
            .contentShape(Circle())
            .opacity(enabled ? 1 : 0.4)
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
            .animation(Theme.focusMotion(focused), value: focused)
    }

    private var ink: Color {
        #if os(tvOS)
        focused ? Theme.onFocused : on ? Theme.amber : Theme.text
        #else
        main ? Theme.onMain : on ? Theme.amber : Theme.text
        #endif
    }
    private var ground: Color {
        #if os(tvOS)
        focused ? Theme.focused : main ? Theme.quietButton : .clear
        #else
        main ? Theme.main : disc ? DesignTokens.overPicture : .clear
        #endif
    }
}
