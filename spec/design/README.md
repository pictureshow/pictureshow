# The look

A dark room, a lit picture, a few amber bulbs. Every platform follows this page; `tokens.json` holds the numbers.

**Three rules.** The picture is the page. White means "here" or "go". Amber means "yours": progress, watched, chosen, on.
Nothing else has colour.

## Reading `tokens.json`

Every entry has a stable dotted name, a `type`, a `value` and, where it has one, a `unit`. A generator turns
`color.dark.page` into `--color-dark-page`, `colorDarkPage` or a Kotlin constant. Values are literal; nothing refers to
another entry.

- `tv`, `touch` and `wide` are the television, the phone and the desktop or browser window. A tablet takes `touch` type and
  touch targets, and the `wide` title page and text width. A name with none of the three holds everywhere.
- TV values are in units of a 960 x 540 screen, so they are half of what you measure on a 1920 x 1080 picture. Apple TV
  doubles them.
- `color.dark` and `color.light` have the same names. TV is always dark. `color.player` is the same in both.
- Type follows the viewer's text size, letter spacing is 0, and these are the only sizes. `system` is the platform's own
  face (Roboto on Android, web, Windows and Linux; SF on Apple).
- `stops` are `[position, strength]` pairs down the picture. `fit` is a box for a logo: trim the picture's empty edge, scale
  it to `area`, then hold it inside the maximums and above the minimum height.
- An entry with `replacedBy` is an old name that shipped code still reads. It has the new value, so regenerating changes the
  look at once. Move to the new name; the old ones go when nothing reads them.

## The font

`fonts/fraunces.ttf` (63 KB) and `fonts/fraunces.woff2` (28 KB) are one fixed cut of Fraunces: weight 700, soft 100, wonk 0,
optical size 40, 624 characters (Latin with its accents, Vietnamese). Family `Fraunces`, PostScript name `Fraunces-Bold`. The
licence is the SIL Open Font License, `fonts/OFL.txt`; ship it with the app's other licences. `fonts/make-fraunces.py` cuts it
again from the variable font. Fraunces is for page names, the wordmark, and a title that has no logo. Any other script
falls back to the system face in bold.

`signin-wall/01.webp` to `12.webp` (480x720) are posters of invented films for the wall behind sign-in, made with AI for Pictureshow.
Lay them in rows at 35% over `page`, under the shade the words stand on; if the wall drifts, it stands still with Reduce Motion on.

## Rules the numbers can't hold

**Buttons.** One main button on a page: white with dark ink (dark with white in the light theme), the full width on a phone.
Second buttons have the quiet fill and no outline. At most four round buttons with their label under them, the last is More. On TV
the main button rests in the quiet fill like its neighbours and turns white when focused; a page opens with focus on it.

**Focus on TV.** One thing on screen is filled white or ringed, never two. Cards grow to `focus.tv.cardScale` with a white
ring standing `focus.tv.ringGap` clear of the picture, and their title goes from `second` to `text`. Buttons, rows, tabs and the menu turn white
with dark ink and don't grow. What is chosen while focus is elsewhere has an amber icon or the amber bar, never white.

**Focus by keyboard.** A ring, never after a touch or a click.

**Cards.** No box behind any card. Picture, title on one line, second line on one line. An episode's second line starts with
its number: "S1 E4 · Star Trek". Rows run off the right edge; headings, cards, text and buttons share one left edge.

**Mouse on a card.** The picture darkens; Play is a white circle in its exact centre, More a dark one at the bottom right.
Both fade in from the second movement of the mouse; the card doesn't grow. No Play on people, genres, libraries or empty
collections. Right-click and Shift+F10 open More's menu. On touch: hold the card, no buttons.

**Badges.** One per card, top right. Watched is an amber disc with a dark tick and a ring of page colour round it; never the word, and never
a tick on something unwatched. Progress is amber on white at 25%, over a shade at the foot of the picture.

**Watched button.** Before: an empty ring, "Mark watched". After: the amber disc with the tick, "Watched".

**Switches.** Amber when on. On a white focused row the switch turns dark and its knob amber.

**Sheets.** TV and desktop: from the right, full height, the page behind darkened. Phone: from the bottom, with a grab bar.
Swipe, a tap outside or Back closes them; there is no Done.

**Seek bar.** Played amber, loaded and rest white, knob white, a gap at each chapter.

**Loading.** Nothing for `loading.delay`, then the page's shapes in the panel colour with a slow sweep, then a fade. A spinner
only in the player. **Empty**: one icon, one line, one button, in the middle.

**Motion.** A new page fades in and rises. Pictures behind a title crossfade. Less motion is a short fade and nothing else.

**Text over a picture.** Text holds `shade.minimumTextContrast` against the brightest fiftieth of what is behind it. The left shade is
`shade.left.edge` at the edge, a strength worked out per picture where the text ends (the least that holds the contrast,
between the minimum and the maximum), and nothing `shade.left.fade` of the width further on.

## Home

TV, in pixels at 1920 x 1080, everything at x 192:

| Part | y |
| --- | --- |
| Logo, bottom edge (75 units tall at most) | 216 |
| Film: facts / two lines of overview, 800 wide | 236 / 284 |
| Episode: its name / facts / one line of overview | 232 / 284 / 328 |
| First row heading / wide cards / captions | 424 / 492 to 708 / from 728 |
| Next heading / posters | 844 / 912 |

Phone, 412 wide: the first Continue watching title fills the top 480 behind the status bar, or the newest film when nothing is in progress. Logo bottom 372, facts 384, white
Resume 416; the account and cast top right. First heading 496, cards 534. No page heading, no question.

Laptop, 1440 x 900, everything at x 104: logo bottom 166, facts 178, overview 206, Resume and Details 274, heading 370, cards 408,
next heading 623, posters 661.

## A film

TV, everything at x 96. The picture fills the screen and stays while the rows scroll over it, darkening to 80%.

| Part | y |
| --- | --- |
| Logo, bottom edge | 460 |
| One facts line: year, length, rating, stars, 4K, HDR format | 492 |
| Overview, three lines, 800 wide | 544 |
| Resume · 1h 53m left, From start, Watched, Favorite, More | 716 |
| Chosen audio and subtitles, with their codec | 868 |
| Cast heading / faces | 948 / 1012 |

Tagline, genres, director, "Ends at" and file facts are in an About row at the foot. Resume has no bar inside it: its label
says what is left.

Phone: picture 340 tall, logo bottom 328, facts 340, white Resume 376, then Watched, Favorite, Download, More at 444, tracks 536,
overview 572 (four lines), cast 700.

Tablet and laptop: the TV page. Logo bottom 330 on a tablet and 400 on a laptop; from there facts +16, overview +48, buttons +144, tracks +236,
cast +284. The laptop keeps the side menu on a title page; TV and tablet don't.

## Names that went

Schema 1 listed Material's defaults and every size in the Android code. What replaces them:

| Old | New |
| --- | --- |
| `color.tv.*` and `color.touch.*`: background, surface | `color.dark.page` |
| card, surfaceContainer*, surfaceVariant | `color.dark.panel`, or `color.dark.raised` when pressed |
| onSurface, onBackground, hero.facts / onSurfaceVariant, hero.summary, rail.content | `color.dark.text` / `color.dark.second` |
| action.primary, rail.focused / action.secondary, button | `color.dark.focus` / `color.dark.quietButton` |
| error, errorContainer | `color.dark.error` |
| tertiary*, *Fixed*, inverse*, surfaceTint, scrim | nothing: the look has no such colour |
| `color.app.badge`, `catalogProgressTrack`, `timelineTrack` | `color.dark.badge`, `color.dark.track`, `color.player.rest` |
| `color.app.playerControls`, `playerPanel`, `playerStatus` | `color.player.shade`; a panel is `color.dark.panel` |
| `focus.tv.cardRing*`, `cardInnerKeyline` | `color.dark.focus`, `focus.tv.ringWidth`, `focus.tv.ringGap` |
| `focus.tv.field*`, `readableText*`, `selectedSeason*` | a field has a 2 unit `color.dark.focus` edge when focused; what is chosen has `size.*.chosenBar` in amber |
| `motion.tv.*`, `motion.touch.standard.*` | `focus.tv.cardScale`, `motion.focusIn`, `focusOut`, `press`, `curve`; no springs |
| `radius.*` small to extraLarge, card, field, button | `radius.*.picture`, `radius.*.panel`, `radius.full` |
| `size.tv.button*`, `detailHeroHeight`, `home.heroHeight`, `rail.*`, `trickplay*`, `playerPanel*`, `gridCellMinimum`, `nextEpisodeWidth` | `size.tv.buttonHeight`, the tables above, `size.tv.menu*`, `size.tv.seekPreview*`, `size.tv.sheetWidth`, `size.tv.libraryPosterWidth`, `size.tv.wideCardWidth` |
| `size.touch.short*`, `pageMaximumWidth` | the same card sizes in every window |
| `space.tv.*`, `space.touch.*` | `space.4` to `space.48`, `layout.*` |
| `type.*` display*, headline*, title*, body*, label* | title, pageName, rowHeading, body, button, cardTitle, facts, small |
| `aspect.tv.*`, `aspect.touch.*` | `aspect.wide`, `aspect.poster` |
| `dimension.dp*` | nothing: an inventory, not a design |
