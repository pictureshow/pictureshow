#!/usr/bin/env python3
"""Generate the Apple palette, type roles and sizes from spec/design/tokens.json.
Usage: python3 apple/generate-design-tokens.py [path/to/tokens.json]
Only token values are emitted; private worktree paths never enter generated source.
"""
import json, pathlib, sys
root = pathlib.Path(__file__).resolve().parent
source = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else root.parent / 'spec/design/tokens.json'
tokens = json.loads(source.read_text())['tokens']

def rgba(key):
    h = tokens[key]['value'].removeprefix('#')
    return ', '.join(f'{int(h[i:i+2], 16)/255:.5f}' for i in (0, 2, 4, 6))

def number(value): return f'{value:g}'

lines = ['// SPDX-License-Identifier: MPL-2.0', '// Copyright (c) Legitimate LLC.',
         '// Generated from spec/design/tokens.json; run apple/generate-design-tokens.py.', 'import SwiftUI', '', 'enum DesignTokens {']
for key in tokens:
    if not key.startswith('color.dark.') or 'replacedBy' in tokens[key]: continue
    name = key.rsplit('.', 1)[1]
    lines.append(f'    static let {name} = look(dark: ({rgba(key)}), light: ({rgba("color.light." + name)}))')
for name in ('shade', 'text', 'played', 'loaded', 'rest', 'knob'):
    r = rgba('color.player.' + name)
    lines.append(f'    static let player{name[0].upper() + name[1:]} = look(dark: ({r}), light: ({r}))')

ROLES = ('title', 'pageName', 'rowHeading', 'body', 'button', 'cardTitle', 'facts', 'small')
SIZES = ('buttonHeight', 'buttonPadding', 'roundButton', 'roundButtonLabelGap', 'pillHeight', 'tabHeight', 'chosenBar', 'wideCardWidth',
         'posterWidth', 'libraryPosterWidth', 'squareWidth', 'personWidth', 'badge', 'badgeRing', 'badgeInset', 'badgeTick', 'badgeCountPadding',
         'progressHeight', 'progressInset', 'progressShadeHeight', 'fieldHeight', 'sheetPadding', 'sheetRow', 'settingsRow',
         'switchWidth', 'switchHeight', 'switchKnob', 'emptyIcon')
LAYOUT = ('margin', 'cardGap', 'headingToCards', 'rowToRow', 'captionGap')
# A television's numbers are for a 960 x 540 screen; tvOS draws on 1920 x 1080.
for platform, scale in (('tv', 2), ('touch', 1)):
    lines.append('    #if os(tvOS)' if platform == 'tv' else '    #else')
    for role in ROLES:
        v = tokens[f'type.{platform}.{role}']['value']
        lines.append(f'    static let {role}Type = TypeRole(size: {number(v["fontSize"] * scale)}, line: {number(v["lineHeight"] * scale)}, weight: {v["fontWeight"]}, display: {"true" if v["fontFamily"] == "Fraunces" else "false"})')
    for group, names in (('size', SIZES), ('layout', LAYOUT)):
        for name in names:
            # `badge` is a colour too.
            swift = 'badgeSize' if name == 'badge' else name
            lines.append(f'    static let {swift}: CGFloat = {number(tokens[f"{group}.{platform}.{name}"]["value"] * scale)}')
    for name in ('picture', 'panel'):
        lines.append(f'    static let {name}Radius: CGFloat = {number(tokens[f"radius.{platform}.{name}"]["value"] * scale)}')
    for name, key in ((('logo', 'logo.tv'), ('homeLogo', 'logo.tvHome')) if platform == 'tv' else (('logo', 'logo.touch'), ('wideLogo', 'logo.wide'))):
        v = tokens[key]['value']
        lines.append(f'    static let {name} = LogoFit(area: {number(v["area"] * scale * scale)}, maximumWidth: {number(v["maximumWidth"] * scale)}, maximumHeight: {number(v["maximumHeight"] * scale)}, minimumHeight: {number(v["minimumHeight"] * scale)})')
    if platform == 'tv':
        for name in ('ringWidth', 'ringGap', 'shadowOffset', 'shadowBlur'):
            lines.append(f'    static let {name}: CGFloat = {number(tokens["focus.tv." + name]["value"] * scale)}')
        lines.append(f'    static let cardScale: CGFloat = {number(tokens["focus.tv.cardScale"]["value"])}')
    else:
        lines.append(f'    static let tabletMargin: CGFloat = {number(tokens["layout.tablet.margin"]["value"])}')
lines.append('    #endif')
for name in ('focusIn', 'focusOut', 'press', 'page', 'hero'):
    lines.append(f'    static let {name}Time: Double = {number(tokens["motion." + name]["value"] / 1000)}')
lines.append(f'    static let pressScale: CGFloat = {number(tokens["motion.pressScale"]["value"])}')
lines.append(f'    static let curve: [Double] = {tokens["motion.curve"]["value"]}')
for name in ('edge', 'minimum', 'maximum', 'fade'):
    lines.append(f'    static let shade{name.capitalize()}: Double = {number(tokens["shade.left." + name]["value"])}')
for name in ('title', 'home', 'show'):
    lines.append(f'    static let {name}Shade: [[Double]] = {tokens["shade.bottom." + name]["value"]}')
for name, key in (('clockShade', 'shade.clock'), ('touchTopShade', 'shade.touch.top'), ('touchTopShadeHeight', 'shade.touch.topHeight'), ('underRowsShade', 'shade.titleUnderRows'), ('textContrast', 'shade.minimumTextContrast'), ('logoContrast', 'logo.minimumContrast')):
    lines.append(f'    static let {name}: Double = {number(tokens[key]["value"])}')
for name in ('delay', 'sweep', 'fade'):
    lines.append(f'    static let loading{name.capitalize()}: Double = {number(tokens["loading." + name]["value"] / 1000)}')
lines += ['', '    typealias RGBA = (Double, Double, Double, Double)',
          '    /// Apple TV is always dark; iPhone and iPad follow the viewer.',
          '    private static func look(dark: RGBA, light: RGBA) -> Color {',
          '        func color(_ c: RGBA) -> UIColor { UIColor(red: c.0, green: c.1, blue: c.2, alpha: c.3) }',
          '        #if os(tvOS)', '        return Color(color(dark))', '        #else',
          '        return Color(UIColor { $0.userInterfaceStyle == .light ? color(light) : color(dark) })', '        #endif', '    }', '}', '']
(root / 'App/DesignTokens.swift').write_text('\n'.join(lines))
