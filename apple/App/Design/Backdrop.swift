// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit
import PictureshowCore

/// The numbers a picture is judged by: how bright it is where words stand, and what a logo really covers.
enum PictureLight {
    typealias Pixel = (r: Double, g: Double, b: Double, a: Double)

    static func luminance(_ p: Pixel) -> Double {
        func linear(_ v: Double) -> Double { v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(p.r) + 0.7152 * linear(p.g) + 0.0722 * linear(p.b)
    }

    static func pixel(_ color: Color, dark: Bool) -> Pixel {
        var c = (CGFloat(0), CGFloat(0), CGFloat(0), CGFloat(0))
        UIColor(color).resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light)).getRed(&c.0, green: &c.1, blue: &c.2, alpha: &c.3)
        return (Double(c.0), Double(c.1), Double(c.2), Double(c.3))
    }

    /// The least page colour that keeps the look's text readable over the worst fiftieth of what is behind it, so white letters
    /// painted in a dark picture count, between its two limits.
    static func neededShade(_ pixels: [Pixel], page: Pixel, text: Pixel) -> Double {
        guard !pixels.isEmpty else { return DesignTokens.shadeMaximum }
        let words = luminance(text) + 0.05, lightWords = words > luminance(page) + 0.05
        // Light words are lost in the brightest of the picture, dark ones in the darkest.
        let worst = pixels.sorted { lightWords ? luminance($0) > luminance($1) : luminance($0) < luminance($1) }.prefix(max(1, pixels.count / 50))
        var strength = DesignTokens.shadeMinimum
        while strength < DesignTokens.shadeMaximum {
            func mix(_ a: Double, _ b: Double) -> Double { a * (1 - strength) + b * strength }
            let behind = worst.reduce(0) { $0 + luminance((mix($1.r, page.r), mix($1.g, page.g), mix($1.b, page.b), 1)) } / Double(worst.count) + 0.05
            if (lightWords ? words / behind : behind / words) >= DesignTokens.textContrast { return strength }
            strength += 0.01
        }
        return DesignTokens.shadeMaximum
    }

    /// The picture drawn small, read row by row from the top.
    static func pixels(_ image: CGImage, width: Int, height: Int) -> [Pixel] {
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = bytes.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(data: raw.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                                          space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.interpolationQuality = .medium
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard drawn else { return [] }
        return stride(from: 0, to: bytes.count, by: 4).map { i in
            let a = Double(bytes[i + 3]) / 255
            guard a > 0 else { return (0, 0, 0, 0) }
            return (min(1, Double(bytes[i]) / 255 / a), min(1, Double(bytes[i + 1]) / 255 / a), min(1, Double(bytes[i + 2]) / 255 / a), a)
        }
    }

    /// A logo without the empty border many files have around it; nil when it is too close to the page's colour to be read there.
    static func logo(_ image: UIImage, page: Pixel) -> UIImage? {
        guard let cg = image.cgImage else { return nil }
        let width = min(400, cg.width), height = max(1, cg.height * width / max(1, cg.width))
        let small = pixels(cg, width: width, height: height)
        guard !small.isEmpty else { return image }
        var left = width, right = -1, top = height, bottom = -1, light = 0.0, weight = 0.0
        for y in 0..<height {
            for x in 0..<width {
                let p = small[y * width + x]
                guard p.a >= 8.0 / 255 else { continue }
                left = min(left, x); right = max(right, x); top = min(top, y); bottom = max(bottom, y)
                light += p.a * luminance(p); weight += p.a
            }
        }
        guard weight > 0 else { return nil }
        let drawing = light / weight + 0.05, paper = luminance(page) + 0.05
        guard max(drawing, paper) / min(drawing, paper) >= DesignTokens.logoContrast else { return nil }
        let scale = Double(cg.width) / Double(width)
        let box = CGRect(x: Double(left) * scale, y: Double(top) * scale, width: Double(right - left + 1) * scale, height: Double(bottom - top + 1) * scale).integral
        return cg.cropping(to: box).map { UIImage(cgImage: $0) } ?? image
    }
}

/// Every logo covers the same area, so a tall one and a long one weigh the same, inside the largest box; a very long one is raised to
/// the least height as far as the box is wide.
struct LogoFit {
    let area, maximumWidth, maximumHeight, minimumHeight: CGFloat

    func size(_ picture: CGSize) -> CGSize {
        guard picture.width > 0, picture.height > 0 else { return .zero }
        let ratio = picture.width / picture.height
        var wide = min((area * ratio).squareRoot(), maximumWidth, maximumHeight * ratio)
        if wide / ratio < minimumHeight { wide = min(minimumHeight * ratio, maximumWidth) }
        return CGSize(width: wide, height: wide / ratio)
    }

    /// The same weight in a lower place.
    func within(_ slot: CGFloat) -> LogoFit {
        maximumHeight <= slot ? self : LogoFit(area: area, maximumWidth: maximumWidth, maximumHeight: slot, minimumHeight: min(minimumHeight, slot))
    }
}

/// Where words stand over a full picture, and how it darkens toward the page there. Positions are shares of the picture.
struct PageShade: Equatable {
    var bottom: [[Double]]
    /// The box the words stand in.
    var text: CGRect
    /// A clock or the bar's buttons stand at the top right.
    var corner = true

    static let title = PageShade(bottom: DesignTokens.titleShade, text: CGRect(x: 0.05, y: 0.4, width: 0.42, height: 0.38))
    static let home = PageShade(bottom: DesignTokens.homeShade, text: CGRect(x: 0.05, y: 0.22, width: 0.42, height: 0.24))
    static let show = PageShade(bottom: DesignTokens.showShade, text: CGRect(x: 0.05, y: 0.2, width: 0.42, height: 0.25))

    func strength(_ image: CGImage, dark: Bool) -> Double {
        let width = 96, height = 54, all = PictureLight.pixels(image, width: width, height: height)
        guard !all.isEmpty else { return DesignTokens.shadeMaximum }
        // Written out in steps: as one expression it is too much for a slower Mac's compiler.
        var behind: [PictureLight.Pixel] = []
        for y in 0..<height {
            let down = (Double(y) + 0.5) / Double(height)
            for x in 0..<width where text.contains(CGPoint(x: (Double(x) + 0.5) / Double(width), y: down)) { behind.append(all[y * width + x]) }
        }
        return PictureLight.neededShade(behind, page: PictureLight.pixel(Theme.background, dark: dark), text: PictureLight.pixel(Theme.text, dark: dark))
    }
}

/// The picture behind a page. It fills its frame, darkens toward the page where words and rows stand, and crossfades when it changes.
struct PageBackdrop: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.colorScheme) private var scheme
    let url: URL?
    var shade = PageShade.title
    /// How far the page's rows have come up over it, 0 to 1.
    var covered: Double = 0
    /// How long the picture before may stay while this one is on its way, in milliseconds.
    var patience = 700
    @State private var shown: Shown?

    private struct Shown: Equatable { let url: URL; let image: UIImage; let strength: Double }
    private struct Key: Equatable { let url: URL?; let account: String?; let dark: Bool }
    private var dark: Bool { isTelevision || scheme == .dark }

    var body: some View {
        GeometryReader { box in
            ZStack {
                Theme.background
                if let shown {
                    let size = shown.image.size, scale = max(box.size.width / max(1, size.width), box.size.height / max(1, size.height))
                    // Faces sit high, so on another shape it is cut from the bottom first.
                    Image(uiImage: shown.image).resizable()
                        .frame(width: size.width * scale, height: size.height * scale)
                        .offset(y: (box.size.height - size.height * scale) * 0.2)
                        .frame(width: box.size.width, height: box.size.height, alignment: .top)
                        .clipped()
                        .overlay { veil(shown.strength) }
                        .id(shown.url).transition(.opacity)
                }
                Theme.background.opacity(covered * DesignTokens.underRowsShade)
            }
        }
        .allowsHitTesting(false).accessibilityHidden(true)
        .task(id: Key(url: url, account: app.account?.key, dark: dark)) { await load() }
    }

    private func veil(_ strength: Double) -> some View {
        let end = shade.text.maxX
        return ZStack {
            LinearGradient(stops: [.init(color: Theme.background.opacity(DesignTokens.shadeEdge), location: 0),
                                   .init(color: Theme.background.opacity(strength), location: end),
                                   .init(color: Theme.background.opacity(0), location: min(1, end + DesignTokens.shadeFade))], startPoint: .leading, endPoint: .trailing)
            LinearGradient(stops: shade.bottom.map { .init(color: Theme.background.opacity($0[1]), location: $0[0]) }, startPoint: .top, endPoint: .bottom)
            if shade.corner {
                EllipticalGradient(stops: [.init(color: Theme.background.opacity(DesignTokens.clockShade), location: 0.35), .init(color: Theme.background.opacity(0), location: 1)],
                                   center: .topTrailing, startRadiusFraction: 0, endRadiusFraction: 0.35)
            }
        }
    }

    private func load() async {
        guard let url, let account = app.account, let client = app.client else {
            withAnimation(Theme.curve(DesignTokens.heroTime)) { shown = nil }
            return
        }
        // The old picture stays whole for a moment; one that is slow to come leaves the page's colour rather than the wrong title's.
        let slow = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(patience))
            if !Task.isCancelled, shown?.url != url { withAnimation(Theme.curve(DesignTokens.heroTime)) { shown = nil } }
        }
        defer { slow.cancel() }
        guard let image = await ArtworkLoader.shared.image(url, account: account, client: client), !Task.isCancelled, let cg = image.cgImage else { return }
        let shade = shade, dark = dark
        let strength = await Task.detached(priority: .userInitiated) { shade.strength(cg, dark: dark) }.value
        guard !Task.isCancelled else { return }
        withAnimation(Theme.curve(DesignTokens.heroTime)) { shown = Shown(url: url, image: image, strength: strength) }
    }
}

/// Whether a title stands on its picture as a written name instead of its lettering: a phone's picture darkens more for it.
struct WrittenName: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
    /// `shade.bottom.name` of the design tokens.
    static let shade: [Gradient.Stop] = [(0.3, 0), (0.55, 0.5), (0.8, 0.85), (1, 1)].map { .init(color: Theme.background.opacity($0.1), location: $0.0) }
}

/// A title in its own lettering, or its name when it has none, when it can't be read on the page, or when the viewer turned logos off.
struct TitleLogo: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.colorScheme) private var scheme
    let item: MediaItem?
    let fallback: String
    var fit = DesignTokens.logo
    /// Whether the name stands in while the lettering is on its way.
    var named = false
    @AppStorage(LookSettings.logos) private var logos = true
    @State private var logo: UIImage?
    @State private var logoURL: URL?
    @State private var plain = false
    @MainActor private static let trimmed = NSCache<NSString, UIImage>()

    private var url: URL? {
        guard logos, let item, let account = app.account, let client = app.client else { return nil }
        return Self.address(item, account: account, client: client)
    }
    private static func address(_ item: MediaItem, account: Account, client: JellyfinClient) -> URL? {
        client.artworkURL(account: account, item: item, kind: .logo, width: 800)
    }
    private var dark: Bool { isTelevision || scheme == .dark }
    /// This title's own lettering; never the one before it.
    private var ready: UIImage? {
        guard let url, let account = app.account else { return nil }
        return logoURL == url && logo != nil ? logo : Self.trimmed.object(forKey: Self.key(url, account: account, dark: dark))
    }

    var body: some View {
        Group {
            if let logo = ready {
                let size = fit.size(logo.size)
                Image(uiImage: logo).resizable().frame(width: size.width, height: size.height).transition(.opacity)
            } else if plain || named || url == nil {
                Text(fallback).look(.title).foregroundStyle(Theme.text).lineLimit(textSize.isAccessibilitySize ? 5 : 2).minimumScaleFactor(0.7).fixedSize(horizontal: false, vertical: true)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2) // a name is large already
            } else {
                Color.clear.frame(width: 1, height: fit.minimumHeight)
            }
        }
        .preference(key: WrittenName.self, value: ready == nil && (plain || named || url == nil))
        .accessibilityElement(children: .ignore).accessibilityLabel(fallback).accessibilityAddTraits(.isHeader)
        .task(id: "\(url?.absoluteString ?? "") \(dark)") { await load() }
    }

    private func load() async {
        guard let url, let account = app.account, let client = app.client else { logo = nil; plain = true; return }
        if let ready = Self.trimmed.object(forKey: Self.key(url, account: account, dark: dark)) { logo = ready; logoURL = url; plain = false; return }
        logo = nil; plain = false
        let cut = await Self.cut(url, account: account, client: client, dark: dark)
        guard !Task.isCancelled else { return }
        withAnimation(Theme.curve(DesignTokens.pageTime)) { logo = cut; logoURL = url; plain = cut == nil }
    }

    private static func key(_ url: URL, account: Account, dark: Bool) -> NSString { "\(account.key) \(url.absoluteString) \(dark)" as NSString }

    @discardableResult private static func cut(_ url: URL, account: Account, client: JellyfinClient, dark: Bool) async -> UIImage? {
        let image = await ArtworkLoader.shared.image(url, account: account, client: client)
        let page = PictureLight.pixel(Theme.background, dark: dark)
        let cut = await Task.detached(priority: .userInitiated) { image.flatMap { PictureLight.logo($0, page: page) } }.value
        if let cut { trimmed.setObject(cut, forKey: key(url, account: account, dark: dark)) }
        return cut
    }

    /// Has the lettering ready before its title is shown.
    static func prepare(_ item: MediaItem, account: Account, client: JellyfinClient) async {
        guard UserDefaults.standard.object(forKey: LookSettings.logos) as? Bool ?? true, let url = address(item, account: account, client: client),
              trimmed.object(forKey: key(url, account: account, dark: true)) == nil else { return }
        await cut(url, account: account, client: client, dark: true)
    }
}
