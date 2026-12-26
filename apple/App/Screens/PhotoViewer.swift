// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// PHOTO-01/02: a photo full screen among the photos of its folder, with a slideshow.
struct PhotoViewer: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var settings = ViewingSettings.shared
    @Environment(\.dismiss) private var dismiss
    let photo: MediaItem
    let sortBy: String
    let descending: Bool

    @State private var photos: [MediaItem] = []
    @State private var index = 0
    @State private var controlsShown = true
    @State private var slideshow = false
    @State private var zoomed = false
    @State private var fadeTask: Task<Void, Never>?
    @State private var slideTask: Task<Void, Never>?
    #if os(tvOS)
    @FocusState private var photoFocused: Bool
    @FocusState private var slideshowFocused: Bool
    #endif

    private var current: MediaItem? { photos.indices.contains(index) ? photos[index] : nil }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black.ignoresSafeArea()
                pages(size: geo.size)
                if controlsShown, let current { controls(current) }
            }
        }
        .ignoresSafeArea()
        .background(Color.black)
        #if os(iOS)
        .toolbar(controlsShown ? .visible : .hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .statusBarHidden(!controlsShown)
        .navigationBarTitleDisplayMode(.inline)
        #else
        .toolbar(.hidden, for: .navigationBar, .tabBar)
        .onPlayPauseCommand { toggleSlideshow() }
        .onExitCommand {
            if controlsShown { controlsShown = false; photoFocused = true } else { dismiss() }
        }
        #endif
        .task { await load() }
        .onAppear { ScreensaverGate.shared.blockers += 1; showControls() }
        .onDisappear {
            ScreensaverGate.shared.blockers -= 1
            fadeTask?.cancel(); slideTask?.cancel()
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .onChange(of: slideshow) { _, running in
            // PHOTO-02: the screen stays on only while the slideshow runs.
            UIApplication.shared.isIdleTimerDisabled = running
            scheduleSlide()
        }
        .onChange(of: settings.slideshowSeconds) { scheduleSlide() }
        .onChange(of: index) { zoomed = false; scheduleSlide() }
        // CAT-44: the slideshow waits while somebody looks closer.
        .onChange(of: zoomed) { scheduleSlide() }
    }

    // MARK: Pages

    @ViewBuilder private func pages(size: CGSize) -> some View {
        #if os(iOS)
        TabView(selection: $index) {
            ForEach(Array(photos.enumerated()), id: \.element.id) { offset, item in
                PhotoImage(item: item, size: size, current: offset == index, zoomed: $zoomed) { controlsShown ? hideControls() : showControls() }.tag(offset)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .ignoresSafeArea() // the photo stands still when the controls come and go
        .accessibilityLabel(current?.name ?? photo.name)
        #else
        Button { showControls() } label: {
            ZStack { if let current { PhotoImage(item: current, size: size).id(current.id).transition(.opacity) } }
                .frame(width: size.width, height: size.height)
        }
        .buttonStyle(BareButtonStyle())
        .focused($photoFocused)
        .onMoveCommand { direction in
            switch direction {
            case .left: step(forward: false)
            case .right: step(forward: true)
            default: showControls()
            }
        }
        .defaultFocus($photoFocused, true)
        .accessibilityLabel(current?.name ?? photo.name)
        #endif
    }

    // MARK: Controls

    private func controls(_ item: MediaItem) -> some View {
        VStack {
            HStack(alignment: .firstTextBaseline) {
                Text(item.name).look(platformValue(tv: .rowHeading, touch: .button)).lineLimit(1)
                Spacer()
                // For translators: which photo of how many: "3 of 27".
                Text(tr("{n} of {total}", ["n": counted(index + 1), "total": counted(photos.count)])).look(platformValue(tv: .body, touch: .facts)).monospacedDigit()
                    .accessibilityIdentifier("photo-position")
            }
            .foregroundStyle(.white)
            .padding(.horizontal, Theme.gutter)
            .padding(.top, platformValue(tv: 50, touch: 100))
            Spacer()
            HStack(spacing: 20) {
                Button { toggleSlideshow() } label: {
                    Label(slideshow ? tr("Stop slideshow") : tr("Start slideshow"), systemImage: slideshow ? "pause.fill" : "play.fill")
                }
                .primaryAction()
                .disabled(photos.count < 2)
                #if os(tvOS)
                .focused($slideshowFocused)
                #endif
                Menu {
                    Picker(tr("Speed"), selection: $settings.slideshowSeconds) {
                        ForEach(Discovery.slideshowSeconds, id: \.self) { Text(trn($0, "{n} second", "{n} seconds")).tag($0) }
                    }
                // For translators: slideshow interval button, short: "Every 5 s".
                } label: { Label(tr("Every {n} s", ["n": settings.slideshowSeconds]), systemImage: "timer") }
                .secondaryAction()
            }
            .padding(.bottom, platformValue(tv: 60, touch: 40))
            #if os(tvOS)
            .focusSection()
            #endif
        }
        .background(alignment: .top) { LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .top, endPoint: .bottom).frame(height: 220).allowsHitTesting(false) }
        .background(alignment: .bottom) { LinearGradient(colors: [.clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom).frame(height: 220).allowsHitTesting(false) }
        .ignoresSafeArea()
        .transition(.opacity)
    }

    // MARK: Behaviour

    private func load() async {
        guard photos.isEmpty else { return }
        photos = [photo]
        guard let account = app.account, let client = app.client else { return }
        var parent = photo.parentId
        if parent == nil { parent = (try? await client.item(account: account, id: photo.id))?.parentId }
        guard let parent else { return }
        // PHOTO-01: a failed folder read still shows the chosen photo.
        guard let list = try? await client.photos(account: account, parentID: parent, sortBy: sortBy, descending: descending),
              let position = list.firstIndex(where: { $0.id == photo.id }) else { return }
        photos = list
        index = position
    }

    private func step(forward: Bool) {
        guard let next = Discovery.photoStep(index: index, count: photos.count, forward: forward, slideshow: false) else { return }
        withAnimation(LookSettings.motion(.easeInOut(duration: 0.3))) { index = next }
    }

    private func toggleSlideshow() {
        guard photos.count > 1 else { return }
        slideshow.toggle()
        if slideshow { hideControls() } else { showControls() }
    }

    private func scheduleSlide() {
        slideTask?.cancel()
        guard slideshow, !zoomed else { return }
        let seconds = settings.slideshowSeconds
        slideTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            guard !Task.isCancelled, slideshow else { return }
            if let next = Discovery.photoStep(index: index, count: photos.count, forward: true, slideshow: true) {
                withAnimation(LookSettings.motion(.easeInOut(duration: 0.8))) { index = next }
            }
        }
    }

    private func showControls() {
        withAnimation(LookSettings.motion(.easeOut(duration: 0.2))) { controlsShown = true }
        #if os(tvOS)
        // The remote lands on Start slideshow, so OK starts it; Menu hides the controls again.
        if photos.count > 1 { Task { @MainActor in slideshowFocused = true } }
        #endif
        fadeTask?.cancel()
        // PHOTO-01: the controls fade after five seconds.
        fadeTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled else { return }
            hideControls()
        }
    }

    private func hideControls() {
        fadeTask?.cancel()
        withAnimation(LookSettings.motion(.easeIn(duration: 0.3))) { controlsShown = false }
        #if os(tvOS)
        photoFocused = true
        #endif
    }
}

/// One photo, asked at the screen's size and fitted inside it.
private struct PhotoImage: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    let size: CGSize
    #if os(iOS)
    let current: Bool
    @Binding var zoomed: Bool
    let tapped: () -> Void
    /// Asked for once it is looked at closely.
    @State private var sharper = false
    #endif
    @State private var image: UIImage?
    @State private var failed = false
    @Environment(\.displayScale) private var scale

    var body: some View {
        ZStack {
            if let image {
                #if os(iOS)
                ZoomablePhoto(image: image, current: current, zoomed: $zoomed, tapped: tapped)
                    .onChange(of: zoomed) { _, closer in if closer, current { sharper = true } }
                #else
                Image(uiImage: image).resizable().aspectRatio(contentMode: .fit)
                #endif
            } else if failed {
                Image(systemName: "photo").font(.system(size: 48, weight: .light)).foregroundStyle(.white.opacity(0.5))
            } else {
                ProgressView().tint(.white)
            }
        }
        .frame(width: size.width, height: size.height)
        #if os(iOS)
        // Only until the photo is there: over it, this would take the touches it zooms with.
        .overlay { if image == nil { Color.clear.contentShape(Rectangle()).onTapGesture(perform: tapped) } }
        .task(id: sharper) { await load(times: sharper ? 2.5 : 1) }
        #else
        .task(id: item.id) { await load() }
        #endif
    }

    private func load(times: CGFloat = 1) async {
        guard let account = app.account, let client = app.client,
              let url = Discovery.photoImageURL(server: account.server.url, item: item, maxWidth: Int(size.width * scale * times), maxHeight: Int(size.height * scale * times)) else { failed = true; return }
        let result = await ArtworkLoader.shared.image(url, account: account, client: client)
        guard !Task.isCancelled, result != nil || image == nil else { return }
        image = result
        failed = result == nil
    }
}

#if os(iOS)
/// CAT-44: pinch, or tap twice for 2.5 times and back. Turning to the next photo waits until it is whole again.
private struct ZoomablePhoto: UIViewRepresentable {
    let image: UIImage
    let current: Bool
    @Binding var zoomed: Bool
    let tapped: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> Scroll {
        let view = Scroll(), coordinator = context.coordinator
        view.delegate = coordinator
        view.maximumZoomScale = 6
        view.showsHorizontalScrollIndicator = false; view.showsVerticalScrollIndicator = false
        view.contentInsetAdjustmentBehavior = .never
        view.backgroundColor = .clear
        let twice = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.tappedTwice(_:)))
        twice.numberOfTapsRequired = 2
        let once = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.tappedOnce))
        once.require(toFail: twice)
        view.addGestureRecognizer(twice); view.addGestureRecognizer(once)
        return view
    }
    func updateUIView(_ view: Scroll, context: Context) {
        context.coordinator.photo = self
        view.show(image)
        if !current, view.zoomScale != 1 { view.setZoomScale(1, animated: false) }
    }

    /// The photo at its fitted size, in the middle.
    final class Scroll: UIScrollView {
        let picture = UIImageView()
        override init(frame: CGRect) { super.init(frame: frame); addSubview(picture); panGestureRecognizer.isEnabled = false }
        required init?(coder: NSCoder) { nil }
        private var laidOut = CGSize.zero
        func show(_ image: UIImage) {
            guard picture.image !== image else { return }
            // A sharper copy of the same photo takes its place without a jump.
            let same = picture.image.map { abs($0.size.width / max(1, $0.size.height) - image.size.width / max(1, image.size.height)) < 0.02 } ?? false
            picture.image = image
            if !same { laidOut = .zero; setNeedsLayout() }
        }
        override func layoutSubviews() {
            super.layoutSubviews()
            if laidOut != bounds.size, let image = picture.image, image.size.width > 0, image.size.height > 0, bounds.width > 0 {
                laidOut = bounds.size
                zoomScale = 1
                let fit = min(bounds.width / image.size.width, bounds.height / image.size.height)
                picture.frame = CGRect(x: 0, y: 0, width: image.size.width * fit, height: image.size.height * fit)
                contentSize = picture.frame.size
            }
            let side = max(0, (bounds.width - picture.frame.width) / 2), above = max(0, (bounds.height - picture.frame.height) / 2)
            let room = UIEdgeInsets(top: above, left: side, bottom: above, right: side)
            if contentInset != room { contentInset = room; if zoomScale == 1 { contentOffset = CGPoint(x: -side, y: -above) } }
        }
    }

    @MainActor final class Coordinator: NSObject, UIScrollViewDelegate {
        var photo: ZoomablePhoto
        init(_ photo: ZoomablePhoto) { self.photo = photo }
        func viewForZooming(in view: UIScrollView) -> UIView? { (view as? Scroll)?.picture }
        func scrollViewDidZoom(_ view: UIScrollView) {
            view.setNeedsLayout()
            let closer = view.zoomScale > 1.01
            // Whole, a swipe belongs to the pages; closer, it moves the photo and never turns the page.
            view.panGestureRecognizer.isEnabled = closer
            view.alwaysBounceHorizontal = closer; view.alwaysBounceVertical = closer
            if photo.current, photo.zoomed != closer { Task { @MainActor in photo.zoomed = closer } }
        }
        @objc func tappedOnce() { photo.tapped() }
        @objc func tappedTwice(_ tap: UITapGestureRecognizer) {
            guard let view = tap.view as? Scroll else { return }
            if view.zoomScale > 1.01 { view.setZoomScale(1, animated: true); return }
            let at = tap.location(in: view.picture), room = CGSize(width: view.bounds.width / 2.5, height: view.bounds.height / 2.5)
            view.zoom(to: CGRect(x: at.x - room.width / 2, y: at.y - room.height / 2, width: room.width, height: room.height), animated: true)
        }
    }
}
#endif

/// A button with no focus decoration, for a full-screen surface that only needs the remote's presses.
private struct BareButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label }
}
