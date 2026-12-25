#!/usr/bin/env python3
"""Cut Fraunces' variable font down to the one style the look uses.
Usage: python3 make-fraunces.py Fraunces[SOFT,WONK,opsz,wght].ttf   (needs fonttools and brotli)
Writes fraunces.ttf (apps) and fraunces.woff2 (web) beside this script. Every character is kept.
"""
import pathlib, sys
from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
here = pathlib.Path(__file__).resolve().parent
font = instantiateVariableFont(TTFont(sys.argv[1]), {'opsz': 40, 'wght': 700, 'SOFT': 100, 'WONK': 0})
options = subset.Options(hinting=False, notdef_outline=True, name_IDs=[0, 1, 2, 3, 4, 5, 6, 13, 14, 16, 17])
options.layout_features = ['ccmp', 'kern', 'liga', 'locl', 'mark', 'mkmk']
cutter = subset.Subsetter(options)
cutter.populate(unicodes=font.getBestCmap())
cutter.subset(font)
# One installed name on every platform: family "Fraunces", bold, PostScript name "Fraunces-Bold".
for record in list(font['name'].names):
    if record.nameID in (16, 17, 25): font['name'].removeNames(nameID=record.nameID)
for name_id, text in {1: 'Fraunces', 2: 'Bold', 3: 'Fraunces-Bold;opsz40;SOFT100', 4: 'Fraunces Bold', 6: 'Fraunces-Bold'}.items():
    font['name'].setName(text, name_id, 3, 1, 0x409)
font['OS/2'].usWeightClass = 700
font['OS/2'].fsSelection = (font['OS/2'].fsSelection & ~0x41) | 0x20
font['head'].macStyle = 1
font.save(here / 'fraunces.ttf')
font.flavor = 'woff2'
font.save(here / 'fraunces.woff2')
