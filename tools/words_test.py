#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
"""What tools/words.py must catch, and what it must leave alone."""
import pathlib
import tempfile
import unittest

import words


def said(source, kind='.kt'):
    return [w for _, _, w, _, _ in words.calls(source, *words.read(source, kind))]


def missed(source, sentences=False):
    return [text for _, text in words.unwrapped(source, *words.read(source, '.kt'), sentences=sentences)]


class Finds(unittest.TestCase):
    def test_the_sentence_in_every_kind_of_call(self):
        self.assertEqual(said('tr("Sign out")'), [['Sign out']])
        self.assertEqual(said('trIn("speed", "Normal")'), [['speed', 'Normal']])
        self.assertEqual(said('trn(list.count { it > 1 }, "{n} night", "{n} nights")'), [[None, '{n} night', '{n} nights']])
        self.assertEqual(said('tr(\n    "One half, " +\n        "and the other"\n)'), [['One half, and the other']])
        self.assertEqual(said("tr('Sign out')", '.ts'), [['Sign out']])

    def test_a_computed_sentence_is_refused(self):
        for source in ('tr(title)', 'tr("Hello $name")', 'tr(if (on) "On" else "Off")', 'tr("Hello " + name)'):
            self.assertEqual(said(source), [None], source)

    def test_text_nobody_wrapped(self):
        self.assertEqual(missed('Text("Sign out")'), ['Sign out'])
        self.assertEqual(missed('Text("Signed in as $user")'), ['Signed in as $user'])
        self.assertEqual(missed('label = "Off"'), ['Off'])

    def test_every_arm_of_a_when(self):
        arms = 'when (mode) {\n    "Default" -> "As the file says"\n    "None" -> "Never"\n}'
        self.assertEqual(missed(arms), ['As the file says', 'Never'])

    def test_what_is_not_text(self):
        for source in ('Text(tr("Sign out"))', 'Modifier.testTag("Sign out")', 'if (mode == "Always") x()', '// Text("Sign out")',
                       'val id = "settings:Sign out now"', 'Text("Dolby Vision")', '// Not shown: the server\'s name\nval mode = "Always"'):
            self.assertEqual(missed(source), [], source)

    def test_single_words_can_be_the_servers(self):
        self.assertEqual(missed('put("Policy", x)', sentences=True), [])
        self.assertEqual(missed('fail("Try again later")', sentences=True), ['Try again later'])


class Translations(unittest.TestCase):
    HEAD = 'msgid ""\nmsgstr ""\n"Plural-Forms: nplurals=3; plural=n==1 ? 0 : 1;\\n"\n\n'

    def problems(self, text):
        with tempfile.TemporaryDirectory() as folder:
            before = words.ROOT, words.WORDS
            words.ROOT = words.WORDS = pathlib.Path(folder)
            try:
                (words.WORDS / 'po').mkdir()
                (words.WORDS / 'po/pl.po').write_text(self.HEAD + text, encoding='utf-8')
                found = []
                words.translations(found)
                return found
            finally:
                words.ROOT, words.WORDS = before

    def test_a_lost_name_is_caught(self):
        self.assertEqual(len(self.problems('msgid "Sign out of {user}?"\nmsgstr "Wylogować {uzytkownik}?"\n')), 1)
        self.assertEqual(self.problems('msgid "Sign out of {user}?"\nmsgstr "Wylogować {user}?"\n'), [])

    def test_unfinished_ones_are_left_alone(self):
        self.assertEqual(self.problems('#, fuzzy\nmsgid "Hi {user}"\nmsgstr "Cześć"\n\nmsgid "Bye {user}"\nmsgstr ""\n'), [])

    def test_a_missing_plural_form_is_caught(self):
        entry = 'msgid "{n} night"\nmsgid_plural "{n} nights"\nmsgstr[0] "noc"\nmsgstr[1] "{n} noce"\n'
        self.assertEqual(len(self.problems(entry)), 1)
        self.assertEqual(self.problems(entry + 'msgstr[2] "{n} nocy"\n'), [])


if __name__ == '__main__':
    unittest.main()
