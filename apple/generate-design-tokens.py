#!/usr/bin/env python3
"""Generate the Apple palette and type roles from spec/design/tokens.json.
Usage: python3 apple/generate-design-tokens.py [path/to/tokens.json]
Only token values are emitted; private worktree paths never enter generated source.
"""
import json, pathlib, sys
root = pathlib.Path(__file__).resolve().parent
source = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else root.parent / 'spec/design/tokens.json'
tokens = json.loads(source.read_text())['tokens']
colors = {'background':'color.app.window','muted':'color.app.muted','placeholder':'color.app.artworkPlaceholder','warning':'color.app.warning','field':'color.app.field','outline':'color.app.fieldOutline','surface':'color.touch.card'}
lines = ['// SPDX-License-Identifier: MPL-2.0', '// Copyright (c) Legitimate LLC.', '// Generated from spec/design/tokens.json; run apple/generate-design-tokens.py.', 'import SwiftUI', '', 'enum DesignTokens {']
def color(name, key):
    h = tokens[key]['value'].removeprefix('#')
    rgba = [int(h[i:i+2], 16)/255 for i in (0,2,4,6)]
    lines.append(f'    static let {name} = Color(red: {rgba[0]:.8f}, green: {rgba[1]:.8f}, blue: {rgba[2]:.8f}, opacity: {rgba[3]:.8f})')
for name,key in colors.items(): color(name, key)
# The two device classes have their own accents, as on Android: headings on a TV are blue, phones and tablets are violet.
platform_colors = {
    'tv': {'accent':'color.app.accent','onAccent':'color.tv.onPrimary','switchOn':'color.tv.primary','switchKnob':'color.tv.onPrimary','selected':'color.tv.secondaryContainer','onSelected':'color.tv.onSecondaryContainer','focused':'color.tv.buttonFocused','onFocused':'color.tv.buttonFocusedContent'},
    'touch': {'accent':'color.touch.primary','onAccent':'color.touch.onPrimary','selected':'color.touch.secondaryContainer','onSelected':'color.touch.onSecondaryContainer'},
}
# Adapt the shared TV type roles to tvOS's native living-room point scale.
# The 2x mapping keeps the 12sp caption role at a legible 24pt on television.
for platform, scale in [('tv', 2), ('touch', 1)]:
    lines.append('    #if os(tvOS)' if platform == 'tv' else '    #else')
    for name,key in platform_colors[platform].items(): color(name, key)
    for role,key in [('display','headlineLarge'),('title','titleLarge'),('body','bodyLarge'),('label','titleMedium'),('caption','bodySmall')]:
        v=tokens['type.'+platform+'.'+key]['value']
        lines.append(f'    static let {role}Size: CGFloat = {v["fontSize"] * scale}')
lines.append('    #endif')
lines += ['}', '', 'struct TokenFont: ViewModifier {', '    @ScaledMetric private var size: CGFloat', '    let weight: Font.Weight', '    init(_ size: CGFloat, weight: Font.Weight = .regular) { _size = ScaledMetric(wrappedValue: size); self.weight = weight }', '    func body(content: Content) -> some View { content.font(.system(size: size, weight: weight)) }', '}', '']
(root/'App/DesignTokens.swift').write_text('\n'.join(lines))
