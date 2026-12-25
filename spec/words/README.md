# Words

What Pictureshow says, in every language, for all five apps.

- The English sentence in the code is the key: `tr("Signed in as {user} on {server}", "user" to name, "server" to server)`.
- `po/<language>.po` holds one language (`de`, `pt-BR`, `zh-Hans`). A sentence it doesn't have, or that is marked fuzzy, shows in English.
- `pictureshow.pot` is the list translators work from. `python3 tools/words.py pot` writes it from the code; do that when a change merges, not on every branch.
- `cases.json` is what every app's reader must do. Android and desktop run it in `core`'s `WordsTest`.
- `moved.txt` lists the files whose text all goes through `tr`. `python3 tools/words.py check` fails when one of them says something that doesn't.

## Writing text

| | |
|---|---|
| A sentence | `tr("Sign out")` |
| With a name or number in it | `tr("Sign out of {user}?", "user" to name)` |
| That changes with a count | `trn(count, "{n} episode", "{n} episodes")` |
| One word with two jobs | `trIn("speed", "Normal")` |
| A note for translators | `// For translators: ...` on the line above |
| Text nobody reads (a tag, a server's own value) | `// Not shown: ...` on the line above |

1. Whole sentences. Never glue pieces: "Name of this TV" and "Name of this phone" are two sentences, because other languages bend the noun.
2. Work the text out when it is shown. In a `const`, a top-level `val` or an enum's constructor it stays in the language the app started in; use `get()`.
3. Never compare, store or send shown text. Give the thing a name of its own.
4. The key is plain text, written out: `tr(if (on) "On" else "Off")` can't be found by the tool; `if (on) tr("On") else tr("Off")` can.
5. Names stay as they are: Pictureshow, Jellyfin, Dolby Vision, codecs, whatever the server sends.

## Seeing what was missed

A debug build has two made-up languages under Settings, Appearance, Language. They put ⟦brackets⟧ around everything that went through `tr` and make
every word longer; the second also runs right to left. Plain English was missed, brackets inside brackets were glued, and what doesn't fit
won't fit in German either.

## Adding a language

Copy `pictureshow.pot` to `po/<language>.po`, fill in `Language:` and `Plural-Forms:` at the top, translate. The app finds the file by its name.
