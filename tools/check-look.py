#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
"""Android screens take their colours, text sizes, corners and focus from the look (spec/design/tokens.json).

Fails when LookTokens.kt is not what the tokens generate, and when a screen writes its own colour, text size, corner or
focus growth. The shared pieces that draw the look (ui/, ui/look/, tv/) are the only place for those. A line with a
reason has "// look: <the reason>" above it or at its end.
"""
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
RULES = {
    "a colour of its own": r"\bColor\(0x|\bColor\.(Red|Green|Blue|Yellow|Cyan|Magenta|Gray|LightGray|DarkGray)\b",
    "a text size of its own": r"fontSize = [\d.]+\.sp|lineHeight = [\d.]+\.sp",
    "a corner of its own": r"RoundedCornerShape\([^)]*\d+\.dp",
    "focus growth of its own": r"focusedScale|pressedScale",
    "a stock Material control the look replaces": r"^import androidx\.(tv|compose)\.material3\.(Button|OutlinedButton|Switch|Slider|FilterChip|AssistChip"
    r"|InputChip|RadioButton|Checkbox|OutlinedTextField|SegmentedButton|ListItem|Surface)$",
}
# A plain touch Button, Surface and ListItem already are the look's: the theme colours them.
THEMED = re.compile(r"^import androidx\.compose\.material3\.(Button|ListItem|Surface)$")

found = []
for path in sorted((ROOT / "app/src/main/kotlin").rglob("*.kt")):
    if path.parent.name == "tv":
        continue
    above = ""
    for number, line in enumerate(path.read_text().splitlines(), 1):
        excused = "// look: " in line or "// look: " in above
        above = line
        if excused or line.lstrip().startswith(("//", "*")) or THEMED.search(line):
            continue
        for what, rule in RULES.items():
            if re.search(rule, line):
                found.append(f"{path.relative_to(ROOT)}:{number}: {what}: {line.strip()[:110]}")
for line in found:
    print(line)
tokens = subprocess.run([sys.executable, ROOT / "spec/design/generate-kotlin.py", "--check"]).returncode
if found:
    print(f"\n{len(found)} to take from LookTokens.kt or a shared control instead.")
sys.exit(1 if found or tokens else 0)
