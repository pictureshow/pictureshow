#!/usr/bin/env python3
"""Write the look's numbers as Kotlin for Android and desktop. Usage: python3 spec/design/generate-kotlin.py [--check]
--check changes nothing and fails when the Kotlin is behind tokens.json."""
import json, pathlib, sys
root = pathlib.Path(__file__).resolve().parents[2]
target = root / 'ui-shared/src/commonMain/kotlin/app/pictureshow/ui/LookTokens.kt'
tokens = {k: v for k, v in json.loads((root / 'spec/design/tokens.json').read_text())['tokens'].items() if 'replacedBy' not in v}

def color(value):
    h = value.lstrip('#')
    return f'Color(0x{h[6:8]}{h[0:6]})'

def number(value):
    return f'{value:g}f'

def literal(t):
    kind, value = t['type'], t['value']
    if kind == 'color': return color(value)
    if kind == 'dimension': return f'{value:g}.dp'
    if kind == 'duration': return str(value)
    if kind in ('number', 'ratio'): return number(round(value, 4))
    if kind == 'cubicBezier': return 'CubicBezierEasing(' + ', '.join(number(v) for v in value) + ')'
    if kind == 'fit': return f"LogoFit({number(value['area'])}, {value['maximumWidth']}.dp, {value['maximumHeight']}.dp, {value['minimumHeight']}.dp)"
    if kind == 'stops': return 'listOf(' + ', '.join(f'{number(a)} to {number(b)}' for a, b in value) + ')'
    if kind == 'typography':
        return f"TextStyle(fontSize = {value['fontSize']:g}.sp, lineHeight = {value['lineHeight']:g}.sp, fontWeight = FontWeight({value['fontWeight']}), letterSpacing = {value['letterSpacing']:g}.sp)"
    raise SystemExit(f'unknown type {kind}')

def camel(parts):
    words = [w for part in parts for w in part.split('.')]
    return words[0] + ''.join(w[0].upper() + w[1:] for w in words[1:])

def block(name, doc, entries):
    lines = ['', f'/** {doc} */', f'object {name} {{']
    for key, t in entries:
        if t.get('description'): lines.append(f"    /** {t['description']} */")
        lines.append(f'    val {key} = {literal(t)}')
    return lines + ['}']

colors = [k.split('.')[2] for k in tokens if k.startswith('color.dark.')]
out = ['/* SPDX-License-Identifier: MPL-2.0', ' * Copyright (c) Legitimate LLC.', ' */',
       '// Generated from spec/design/tokens.json; run spec/design/generate-kotlin.py.', '@file:Suppress("ktlint")', '',
       'package app.pictureshow.ui', '',
       'import androidx.compose.animation.core.CubicBezierEasing', 'import androidx.compose.ui.graphics.Color',
       'import androidx.compose.ui.text.TextStyle', 'import androidx.compose.ui.text.font.FontWeight',
       'import androidx.compose.ui.unit.Dp', 'import androidx.compose.ui.unit.dp', 'import androidx.compose.ui.unit.sp', '',
       '/** The colours of one theme. White means "here" or "go"; amber means "yours". */', 'class LookColors(']
out += [f'    val {c}: Color,' for c in colors]
out += [')', '', '/** A logo is scaled to [area] square units, then held inside the largest size and above the smallest height. */',
        'class LogoFit(val area: Float, val maxWidth: Dp, val maxHeight: Dp, val minHeight: Dp)']
for theme in ('dark', 'light'):
    out += ['', f'val {theme.capitalize()}Look = LookColors(']
    out += [f"    {c} = {color(tokens[f'color.{theme}.{c}']['value'])}," for c in colors] + [')']
out += block('PlayerLook', 'Over video, in both themes.', [(k.split('.')[2], t) for k, t in tokens.items() if k.startswith('color.player.')])
docs = {'tv': 'Television: a 960 x 540 screen.', 'touch': 'Phone, and a tablet\'s type and targets.', 'wide': 'Desktop windows, and a tablet\'s title page.'}
for mode, name in (('tv', 'TvLook'), ('touch', 'TouchLook'), ('wide', 'WideLook')):
    entries = []
    for k, t in tokens.items():
        p = k.split('.')
        if len(p) < 3 or p[1] != mode or p[0] not in ('layout', 'size', 'radius', 'focus'): continue
        entries.append((camel([p[2], 'radius']) if p[0] == 'radius' else camel(['focus'] + p[2:]) if p[0] == 'focus' else camel(p[2:]), t))
    if mode in ('tv', 'wide', 'touch'): entries.append(('logo', tokens[f'logo.{mode}']))
    if mode == 'tv': entries.append(('homeLogo', tokens['logo.tvHome']))
    if mode == 'touch': entries.append(('tabletMargin', tokens['layout.tablet.margin']))
    out += block(name, docs[mode], entries)
    out += block(name.replace('Look', 'Type'), 'Title and page name take the Fraunces family from the theme.', [(k.split('.')[2], t) for k, t in tokens.items() if k.startswith(f'type.{mode}.')])
out += block('Motion', 'Milliseconds, one curve.', [(k.split('.', 1)[1].replace('.', ''), t) for k, t in tokens.items() if k.startswith('motion.')])
out += block('Loading', 'Milliseconds.', [(k.split('.')[1], t) for k, t in tokens.items() if k.startswith('loading.')])
out += block('Shade', 'Page colour over a picture, 0 to 1.', [(camel(k.split('.')[1:]), t) for k, t in tokens.items() if k.startswith('shade.')])
text = '\n'.join(out) + '\n'
if '--check' in sys.argv:
    if not target.exists() or target.read_text() != text: sys.exit('LookTokens.kt is behind tokens.json: run spec/design/generate-kotlin.py')
else: target.write_text(text)
