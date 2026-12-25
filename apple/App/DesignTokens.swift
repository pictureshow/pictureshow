// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
// Generated from spec/design/tokens.json; run apple/generate-design-tokens.py.
import SwiftUI

enum DesignTokens {
    static let page = look(dark: (0.06275, 0.07451, 0.10980, 1.00000), light: (0.96863, 0.96471, 0.98431, 1.00000))
    static let panel = look(dark: (0.10588, 0.12549, 0.18824, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    static let raised = look(dark: (0.15294, 0.17647, 0.25098, 1.00000), light: (0.89412, 0.89804, 0.93333, 1.00000))
    static let text = look(dark: (0.95294, 0.95686, 0.97255, 1.00000), light: (0.06275, 0.07451, 0.10980, 1.00000))
    static let second = look(dark: (0.74902, 0.77255, 0.83137, 1.00000), light: (0.26275, 0.29020, 0.36078, 1.00000))
    static let quiet = look(dark: (0.55686, 0.58431, 0.65882, 1.00000), light: (0.36863, 0.39608, 0.47059, 1.00000))
    static let amber = look(dark: (1.00000, 0.70980, 0.27843, 1.00000), light: (0.54118, 0.32549, 0.00000, 1.00000))
    static let onAmber = look(dark: (0.06275, 0.07451, 0.10980, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    static let error = look(dark: (1.00000, 0.70588, 0.65882, 1.00000), light: (0.63922, 0.16078, 0.10980, 1.00000))
    static let main = look(dark: (1.00000, 1.00000, 1.00000, 1.00000), light: (0.06275, 0.07451, 0.10980, 1.00000))
    static let onMain = look(dark: (0.06275, 0.07451, 0.10980, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    static let quietButton = look(dark: (1.00000, 1.00000, 1.00000, 0.16078), light: (0.06275, 0.07451, 0.10980, 0.10196))
    static let overPicture = look(dark: (0.06275, 0.07451, 0.10980, 0.72157), light: (0.96863, 0.96471, 0.98431, 0.80000))
    static let fieldEdge = look(dark: (0.55686, 0.58431, 0.65882, 1.00000), light: (0.36863, 0.39608, 0.47059, 1.00000))
    static let focus = look(dark: (1.00000, 1.00000, 1.00000, 1.00000), light: (0.06275, 0.07451, 0.10980, 1.00000))
    static let onFocus = look(dark: (0.06275, 0.07451, 0.10980, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    static let keyboardRing = look(dark: (1.00000, 1.00000, 1.00000, 1.00000), light: (0.06275, 0.07451, 0.10980, 1.00000))
    static let track = look(dark: (1.00000, 1.00000, 1.00000, 0.25098), light: (0.06275, 0.07451, 0.10980, 0.21961))
    static let switchOffKnob = look(dark: (0.74902, 0.77255, 0.83137, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    static let badge = look(dark: (0.06275, 0.07451, 0.10980, 0.85098), light: (0.96863, 0.96471, 0.98431, 0.87843))
    static let mouseDim = look(dark: (0.00000, 0.00000, 0.00000, 0.29804), light: (0.00000, 0.00000, 0.00000, 0.29804))
    static let mouseMore = look(dark: (0.06275, 0.07451, 0.10980, 0.80000), light: (0.96863, 0.96471, 0.98431, 0.85098))
    static let sheetDim = look(dark: (0.00000, 0.00000, 0.00000, 0.50196), light: (0.00000, 0.00000, 0.00000, 0.40000))
    static let shadow = look(dark: (0.00000, 0.00000, 0.00000, 0.50196), light: (0.00000, 0.00000, 0.00000, 0.25098))
    static let playerShade = look(dark: (0.00000, 0.00000, 0.00000, 1.00000), light: (0.00000, 0.00000, 0.00000, 1.00000))
    static let playerText = look(dark: (0.95294, 0.95686, 0.97255, 1.00000), light: (0.95294, 0.95686, 0.97255, 1.00000))
    static let playerPlayed = look(dark: (1.00000, 0.70980, 0.27843, 1.00000), light: (1.00000, 0.70980, 0.27843, 1.00000))
    static let playerLoaded = look(dark: (1.00000, 1.00000, 1.00000, 0.45098), light: (1.00000, 1.00000, 1.00000, 0.45098))
    static let playerRest = look(dark: (1.00000, 1.00000, 1.00000, 0.25098), light: (1.00000, 1.00000, 1.00000, 0.25098))
    static let playerKnob = look(dark: (1.00000, 1.00000, 1.00000, 1.00000), light: (1.00000, 1.00000, 1.00000, 1.00000))
    #if os(tvOS)
    static let titleType = TypeRole(size: 80, line: 88, weight: 700, display: true)
    static let pageNameType = TypeRole(size: 56, line: 64, weight: 700, display: true)
    static let rowHeadingType = TypeRole(size: 36, line: 44, weight: 700, display: false)
    static let bodyType = TypeRole(size: 32, line: 44, weight: 400, display: false)
    static let buttonType = TypeRole(size: 32, line: 44, weight: 600, display: false)
    static let cardTitleType = TypeRole(size: 28, line: 36, weight: 600, display: false)
    static let factsType = TypeRole(size: 28, line: 36, weight: 500, display: false)
    static let smallType = TypeRole(size: 24, line: 32, weight: 500, display: false)
    static let buttonHeight: CGFloat = 80
    static let buttonPadding: CGFloat = 40
    static let roundButton: CGFloat = 80
    static let roundButtonLabelGap: CGFloat = 12
    static let pillHeight: CGFloat = 64
    static let tabHeight: CGFloat = 64
    static let chosenBar: CGFloat = 4
    static let wideCardWidth: CGFloat = 384
    static let posterWidth: CGFloat = 248
    static let libraryPosterWidth: CGFloat = 256
    static let squareWidth: CGFloat = 256
    static let personWidth: CGFloat = 176
    static let badgeSize: CGFloat = 40
    static let badgeRing: CGFloat = 4
    static let badgeInset: CGFloat = 8
    static let badgeTick: CGFloat = 28
    static let badgeCountPadding: CGFloat = 12
    static let progressHeight: CGFloat = 6
    static let progressInset: CGFloat = 12
    static let progressShadeHeight: CGFloat = 72
    static let fieldHeight: CGFloat = 96
    static let sheetPadding: CGFloat = 48
    static let sheetRow: CGFloat = 88
    static let settingsRow: CGFloat = 88
    static let switchWidth: CGFloat = 72
    static let switchHeight: CGFloat = 40
    static let switchKnob: CGFloat = 28
    static let emptyIcon: CGFloat = 96
    static let margin: CGFloat = 96
    static let cardGap: CGFloat = 32
    static let headingToCards: CGFloat = 24
    static let rowToRow: CGFloat = 48
    static let captionGap: CGFloat = 20
    static let pictureRadius: CGFloat = 16
    static let panelRadius: CGFloat = 24
    static let logo = LogoFit(area: 64000, maximumWidth: 640, maximumHeight: 180, minimumHeight: 72)
    static let homeLogo = LogoFit(area: 64000, maximumWidth: 640, maximumHeight: 150, minimumHeight: 72)
    static let ringWidth: CGFloat = 4
    static let ringGap: CGFloat = 4
    static let shadowOffset: CGFloat = 16
    static let shadowBlur: CGFloat = 40
    static let cardScale: CGFloat = 1.05
    #else
    static let titleType = TypeRole(size: 34, line: 40, weight: 700, display: true)
    static let pageNameType = TypeRole(size: 28, line: 34, weight: 700, display: true)
    static let rowHeadingType = TypeRole(size: 20, line: 26, weight: 700, display: false)
    static let bodyType = TypeRole(size: 16, line: 24, weight: 400, display: false)
    static let buttonType = TypeRole(size: 16, line: 24, weight: 600, display: false)
    static let cardTitleType = TypeRole(size: 14, line: 20, weight: 600, display: false)
    static let factsType = TypeRole(size: 14, line: 20, weight: 500, display: false)
    static let smallType = TypeRole(size: 12, line: 16, weight: 500, display: false)
    static let buttonHeight: CGFloat = 48
    static let buttonPadding: CGFloat = 24
    static let roundButton: CGFloat = 48
    static let roundButtonLabelGap: CGFloat = 8
    static let pillHeight: CGFloat = 36
    static let tabHeight: CGFloat = 40
    static let chosenBar: CGFloat = 2
    static let wideCardWidth: CGFloat = 260
    static let posterWidth: CGFloat = 120
    static let libraryPosterWidth: CGFloat = 118
    static let squareWidth: CGFloat = 148
    static let personWidth: CGFloat = 88
    static let badgeSize: CGFloat = 24
    static let badgeRing: CGFloat = 2
    static let badgeInset: CGFloat = 8
    static let badgeTick: CGFloat = 16
    static let badgeCountPadding: CGFloat = 8
    static let progressHeight: CGFloat = 4
    static let progressInset: CGFloat = 8
    static let progressShadeHeight: CGFloat = 44
    static let fieldHeight: CGFloat = 56
    static let sheetPadding: CGFloat = 16
    static let sheetRow: CGFloat = 52
    static let settingsRow: CGFloat = 56
    static let switchWidth: CGFloat = 48
    static let switchHeight: CGFloat = 28
    static let switchKnob: CGFloat = 20
    static let emptyIcon: CGFloat = 56
    static let margin: CGFloat = 16
    static let cardGap: CGFloat = 12
    static let headingToCards: CGFloat = 12
    static let rowToRow: CGFloat = 32
    static let captionGap: CGFloat = 8
    static let pictureRadius: CGFloat = 10
    static let panelRadius: CGFloat = 16
    static let logo = LogoFit(area: 14000, maximumWidth: 280, maximumHeight: 96, minimumHeight: 0)
    static let wideLogo = LogoFit(area: 32000, maximumWidth: 440, maximumHeight: 130, minimumHeight: 0)
    static let tabletMargin: CGFloat = 24
    #endif
    static let focusInTime: Double = 0.14
    static let focusOutTime: Double = 0.18
    static let pressTime: Double = 0.09
    static let pageTime: Double = 0.24
    static let heroTime: Double = 0.4
    static let pressScale: CGFloat = 0.97
    static let curve: [Double] = [0.2, 0, 0, 1]
    static let shadeEdge: Double = 0.88
    static let shadeMinimum: Double = 0.3
    static let shadeMaximum: Double = 0.66
    static let shadeFade: Double = 0.2
    static let titleShade: [[Double]] = [[0.45, 0], [1, 1]]
    static let homeShade: [[Double]] = [[0.35, 0], [0.68, 0.8], [0.84, 1]]
    static let showShade: [[Double]] = [[0.35, 0], [0.72, 0.85], [0.95, 1]]
    static let clockShade: Double = 0.6
    static let touchTopShade: Double = 0.85
    static let touchTopShadeHeight: Double = 112
    static let underRowsShade: Double = 0.8
    static let textContrast: Double = 4.5
    static let logoContrast: Double = 3
    static let loadingDelay: Double = 0.15
    static let loadingSweep: Double = 1.4
    static let loadingFade: Double = 0.2

    typealias RGBA = (Double, Double, Double, Double)
    /// Apple TV is always dark; iPhone and iPad follow the viewer.
    private static func look(dark: RGBA, light: RGBA) -> Color {
        func color(_ c: RGBA) -> UIColor { UIColor(red: c.0, green: c.1, blue: c.2, alpha: c.3) }
        #if os(tvOS)
        return Color(color(dark))
        #else
        return Color(UIColor { $0.userInterfaceStyle == .light ? color(light) : color(dark) })
        #endif
    }
}
