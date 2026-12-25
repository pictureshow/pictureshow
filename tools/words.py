#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
"""Pictureshow's words for translators (spec/words/README.md).

words.py check   what CI runs: every tr() can be read, text in moved files goes through tr(), translations keep their {names}
words.py pot     writes spec/words/pictureshow.pot, the list translators work from
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
WORDS = ROOT / 'spec/words'
SOURCES = ['app/src', 'core/src', 'desktop/src', 'ui-shared/src', 'apple', 'web/src', 'web/core/src']
KINDS = {'.kt', '.swift', '.ts', '.tsx'}
CALLS = {'tr': 1, 'trIn': 2, 'trn': 3}
NOTE = 'For translators:'
HOLE = re.compile(r'\{(\w+)\}')
ESCAPES = {'n': '\n', 't': '\t', 'r': '\r', '"': '"', "'": "'", '\\': '\\', '$': '$', '`': '`', '0': '\0'}


class Text:
    """A string literal: where it is, what it says, and whether code runs inside it."""

    def __init__(self, start, end, value, computed):
        self.start, self.end, self.value, self.computed = start, end, value, computed


def read(source, kind):
    """The string literals of a file, and the file with literals and comments blanked out."""
    texts, notes, blank = [], [], list(source)
    size = len(source)

    def wipe(a, b):
        for i in range(a, b):
            if blank[i] != '\n':
                blank[i] = ' '

    def literal(at):
        quote = source[at]
        triple = source.startswith('"""', at) and kind in ('.kt', '.swift')
        width = 3 if triple else 1
        i, value, computed = at + width, [], False
        while i < size:
            if source.startswith(quote * width, i):
                i += width
                while triple and i < size and source[i] == '"':
                    i += 1
                break
            letter = source[i]
            opens = None
            if letter == '\\' and not (triple and kind == '.kt'):
                if kind == '.swift' and source.startswith('\\(', i):
                    opens = (i + 2, '(', ')')
                elif source.startswith('\\u', i):
                    found = re.match(r'\\u\{?([0-9a-fA-F]{1,8})\}?' if kind != '.kt' else r'\\u([0-9a-fA-F]{4})', source[i:i + 12])
                    value.append(chr(int(found[1], 16)))
                    i += len(found[0])
                    continue
                else:
                    value.append(ESCAPES.get(source[i + 1], source[i + 1]))
                    i += 2
                    continue
            elif letter == '$' and kind == '.kt' and re.match(r'\$[A-Za-z_`]', source[i:i + 2]):
                computed = True
            elif source.startswith('${', i) and (kind == '.kt' or quote == '`'):
                opens = (i + 2, '{', '}')
            if opens:
                computed = True
                i = code(opens[0], opens[1], opens[2])
                value.append('{}')
                continue
            value.append(letter)
            i += 1
        texts.append(Text(at, i, ''.join(value), computed))
        return i

    def code(i, opening=None, closing=None):
        depth = 1
        while i < size:
            letter = source[i]
            if source.startswith('//', i):
                end = source.find('\n', i)
                end = size if end < 0 else end
                notes.append((i, end, source[i + 2:end].strip()))
                wipe(i, end)
                i = end
            elif source.startswith('/*', i):
                end = source.find('*/', i + 2)
                end = size if end < 0 else end + 2
                wipe(i, end)
                i = end
            elif letter in '"`' or letter == "'" and kind in ('.ts', '.tsx'):
                if letter == "'" and i and source[i - 1].isalnum():
                    i += 1  # an apostrophe in JSX text
                    continue
                if letter == '`' and kind != '.ts' and kind != '.tsx':
                    i += 1
                    continue
                i = literal(i)
            elif letter == "'" and kind == '.kt':
                i += 3 if source[i + 1:i + 2] != '\\' else source.index("'", i + 3) + 1 - i
            else:
                if letter == opening:
                    depth += 1
                elif letter == closing:
                    depth -= 1
                    if depth == 0:
                        return i + 1
                i += 1
        return i

    code(0)
    for text in texts:
        wipe(text.start, text.end)
        # Its quotes stay, so what comes after one literal is never taken for what comes after the one before.
        blank[text.start] = blank[text.end - 1] = '"'
    texts.sort(key=lambda t: t.start)
    return texts, notes, ''.join(blank)


def line(source, at):
    return source.count('\n', 0, at) + 1


def calls(source, texts, notes, blank):
    """Every tr(), trIn() and trn(), as (at, name, sentences or None, note for translators, literals used)."""
    for call in re.finditer(r'(?<![\w.`])(tr|trIn|trn)\(', blank):
        if re.search(r'\bfun(c|ction)?\s+$', blank[:call.start()]):
            continue
        name, at, said, used, whole = call[1], call.end(), [], [], True
        if name == 'trn':
            # The count comes first and is code; the two sentences follow its comma.
            said.append(None)
            at = after_argument(blank, at) or len(blank)
        while whole and len(said) < CALLS[name]:
            parts, more = [], True
            while more:
                # The next thing in the call must be a plain literal; "one" + "two" is one sentence.
                here = next((t for t in texts if t.start >= at), None)
                if here is None or here.computed or blank[at:here.start].strip():
                    whole = False
                    break
                parts.append(here.value)
                used.append(here)
                rest = re.match(r'\s*\+', blank[here.end:])
                more = bool(rest)
                at = here.end + (rest.end() if rest else 0)
            said.append(''.join(parts))
            comma = re.match(r'\s*,', blank[at:])
            at += comma.end() if comma else 0
        above = []
        at_line = line(source, call.start())
        for start, _, note in reversed([n for n in notes if n[0] < call.start()]):
            if line(source, start) in (at_line, at_line - 1 - len(above)) and (note.startswith(NOTE) or above):
                above.insert(0, note)
            elif start < call.start() - 2000:
                break
        yield call.start(), name, said if whole else None, ' '.join(above).replace(NOTE, '').strip(), used


def after_argument(blank, at):
    depth = 0
    for i in range(at, len(blank)):
        if blank[i] in '([{':
            depth += 1
        elif blank[i] in ')]}':
            depth -= 1
            if depth < 0:
                return None
        elif blank[i] == ',' and depth == 0:
            return i + 1
    return None


def files():
    for source in SOURCES:
        for path in sorted((ROOT / source).rglob('*')):
            parts = path.relative_to(ROOT).parts
            skipped = any(p in ('node_modules', 'build', '.build') or 'test' in p.lower() for p in parts)
            if path.suffix in KINDS and not skipped and path.name not in ('Words.swift', 'words.ts'):
                yield path


def gather(problems):
    """Everything the apps say, by (context, sentence): (the form for many, notes, where)."""
    said = {}
    for path in files():
        source = path.read_text(encoding='utf-8')
        if not re.search(r'\btr(In|n)?\(', source):
            continue
        name = path.relative_to(ROOT).as_posix()
        for at, call, words, note, _ in calls(source, *read(source, path.suffix)):
            place = f'{name}:{line(source, at)}'
            if words is None:
                problems.append(f'{place}: {call}() needs the whole sentence written out, not computed or glued')
                continue
            context, one, many = {
                'tr': lambda w: (None, w[0], None), 'trIn': lambda w: (w[0], w[1], None), 'trn': lambda w: (None, w[1], w[2])
            }[call](words)
            if not one.strip() or one != one.strip():
                problems.append(f'{place}: a sentence can\'t be empty or start or end with a space: "{one}"')
            entry = said.setdefault((context, one), [many, set(), set()])
            if many and entry[0] and many != entry[0]:
                problems.append(f'{place}: "{one}" already has another sentence for many')
            entry[0] = entry[0] or many
            if note:
                entry[1].add(note)
            entry[2].add(name)
    return said


def quoted(text):
    return '"' + text.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n').replace('\t', '\\t') + '"'


def pot(said):
    out = ['# Pictureshow. Copyright (c) Legitimate LLC. SPDX-License-Identifier: MPL-2.0',
           '# Written by tools/words.py; translations go in po/.', 'msgid ""', 'msgstr ""',
           '"Project-Id-Version: Pictureshow\\n"', '"Report-Msgid-Bugs-To: https://github.com/pictureshow/pictureshow/issues\\n"',
           '"MIME-Version: 1.0\\n"', '"Content-Type: text/plain; charset=UTF-8\\n"', '"Content-Transfer-Encoding: 8bit\\n"',
           '"Plural-Forms: nplurals=INTEGER; plural=EXPRESSION;\\n"', '']
    for (context, one), (many, notes, where) in sorted(said.items(), key=lambda e: (e[0][1].lower(), e[0][1], e[0][0] or '')):
        out += [f'#. {note}' for note in sorted(notes)]
        out += [f'#: {place}' for place in sorted(where)]
        if HOLE.search(one + (many or '')):
            out.append('#, python-brace-format')
        if context:
            out.append(f'msgctxt {quoted(context)}')
        out.append(f'msgid {quoted(one)}')
        out += [f'msgid_plural {quoted(many)}', 'msgstr[0] ""', 'msgstr[1] ""'] if many else ['msgstr ""']
        out.append('')
    return '\n'.join(out)


# Names of things are the same in every language.
NAMES = {'Pictureshow', 'Jellyfin', 'Dolby Vision', 'Dolby Digital', 'Dolby Digital Plus', 'Dolby Atmos (Dolby Digital Plus)', 'Dolby TrueHD',
         'Google Cast', 'Legitimate LLC', '<1 kbps'}
# Text nobody sees: tags, logs, keys, errors for developers.
UNSEEN = re.compile(
    r'(testTag|Log\.\w+|require|requireNotNull|check|checkNotNull|error|getString|putString|getBoolean|putBoolean|getInt|putInt|getLong|putLong|'
    r'getSharedPreferences|Regex|composable|navigate|stringResource)\s*\($')


def unwrapped(source, texts, notes, blank, sentences=False):
    wrapped = {id(t) for _, _, _, _, used in calls(source, texts, notes, blank) for t in used}
    for text in texts:
        words = text.value.replace('{}', ' ')
        glued = '=' not in text.value and re.search(r"\b[A-Z][a-z]{2,}[:,]? \{\}|\{\} (?!kbps\b)[a-z]{3,}", text.value)
        looks = glued or re.search(r"[A-Za-z][a-z'’]+[,.:;?!…]*\s+(\S+\s+)*[a-zA-Z(]|\b[A-Z]*\d\w* [a-z]{3,}", words) or not sentences and re.fullmatch(r"\s*[A-Z][a-z'’]+[.…?!]?\s*", words)
        before, after = blank[:text.start].rstrip(' \n'), blank[text.end:text.end + 40]
        if id(text) in wrapped or not looks or text.value in NAMES or re.match(r'[a-z-]+:|https?:', text.value):
            continue
        # A value compared or matched on is a name in the code, not something shown.
        if re.search(r'(==|!=|\bin)\s*$', before) or re.match(r'\s*(->|==|!=|to\b)', after) or UNSEEN.search(before[-60:]):
            continue
        if re.search(r'@\w+(:\w+)?\([^)]*$', before[-120:]):
            continue
        at = line(source, text.start)
        if any(line(source, n[0]) in (at, at - 1) and n[2].lower().startswith('not shown') for n in notes):
            continue
        yield at, text.value


def po(path):
    """The entries of a translation: (context, sentence, plural, forms, marked fuzzy)."""
    entry, field, fuzzy, found = {}, None, False, []

    def keep():
        nonlocal entry, fuzzy
        if 'msgid' in entry:
            found.append((entry.get('msgctxt'), entry['msgid'], entry.get('msgid_plural'),
                          [v for k, v in entry.items() if k.startswith('msgstr')], fuzzy))
        entry, fuzzy = {}, False

    for row in path.read_text(encoding='utf-8').splitlines() + ['']:
        row = row.strip()
        if not row:
            keep()
        elif row.startswith('#'):
            if any(k.startswith('msgstr') for k in entry):
                keep()
            fuzzy = fuzzy or row.startswith('#,') and 'fuzzy' in row
        else:
            if not row.startswith('"'):
                field, row = row.split(' ', 1)
                if field in entry or field == 'msgctxt' and entry:
                    keep()
                entry[field] = ''
            entry[field] += re.sub(r'\\(.)', lambda m: ESCAPES.get(m[1], m[1]), row.strip()[1:-1])
    return found


def translations(problems):
    for path in sorted((WORDS / 'po').glob('*.po')):
        name, forms = path.relative_to(ROOT).as_posix(), None
        for context, one, many, said, fuzzy in po(path):
            if not one and context is None:
                rule = re.search(r'nplurals\s*=\s*(\d+)', said[0])
                forms = int(rule[1]) if rule else None
                continue
            if fuzzy or not all(said):
                continue
            if many and forms is None:
                problems.append(f'{name}: no Plural-Forms in the header')
                forms = len(said)
            if many and len(said) != forms:
                problems.append(f'{name}: "{one}" has {len(said)} forms, the language needs {forms}')
            allowed = set(HOLE.findall(one)) | set(HOLE.findall(many or ''))
            for form in said:
                names = set(HOLE.findall(form))
                # A form for exactly one or two may say the number in words.
                if names - allowed or (allowed - names) - ({'n'} if many else set()):
                    problems.append(f'{name}: "{form}" doesn\'t keep the names in "{one}"')


def android_languages(problems):
    """Android's own language page can't read the folder, so its list is written by hand."""
    listed = set(re.findall(r'android:name="([^"]+)"', (ROOT / 'app/src/main/res/xml/languages.xml').read_text())) - {'en'}
    files = {path.stem for path in (WORDS / 'po').glob('*.po')}
    if listed != files:
        problems.append(f'app/src/main/res/xml/languages.xml: {", ".join(sorted(listed ^ files))} is here or in spec/words/po, not in both')


def main():
    problems = []
    said = gather(problems)
    if sys.argv[1:] == ['pot']:
        if problems:
            sys.exit('\n'.join(problems))
        (WORDS / 'pictureshow.pot').write_text(pot(said), encoding='utf-8')
        print(f'{len(said)} sentences')
        return
    if sys.argv[1:] != ['check']:
        sys.exit(__doc__)
    moved = [row for row in (WORDS / 'moved.txt').read_text().splitlines() if row and not row.startswith('#')]
    for row in moved:
        name, _, only = row.partition(' ')
        path = ROOT / name
        if not path.exists():
            problems.append(f'spec/words/moved.txt: {name} is gone')
            continue
        source = path.read_text(encoding='utf-8')
        problems += [f'{name}:{at}: not through tr(): "{text}"' for at, text in
                     unwrapped(source, *read(source, path.suffix), sentences=only.strip() == 'sentences')]
    translations(problems)
    android_languages(problems)
    if problems:
        sys.exit('\n'.join(problems) + f'\n{len(problems)} to fix. How words work: spec/words/README.md')
    print(f'{len(said)} sentences, {len(moved)} files moved')


if __name__ == '__main__':
    main()
