# Application vector operations

`application.json` uses the shared envelope `{ "schemaVersion": 1, "suite": "application", "cases": [...] }`.
Each case has a stable `id`, `operation`, `input`, exact `expected` JSON value, and `source` pointing to the Android
reference or its existing tests. Compare JSON structurally: object member order is immaterial, array order, null,
integers, enum spelling, and string values are significant. The Kotlin runner invokes the production core policy,
collects all assertion/operation failures, and reports them together after every case has run. Cancellation still
propagates. A malformed envelope or duplicate IDs fails before execution.

The Android application delegates these extracted functions to core. `PlaybackPreferences`, `SubtitleSize`, and
`SubtitleBackground` retain Kotlin source names through app typealiases; their runtime class names now belong to
core. Persisted enum names and primitive preference keys remain unchanged. This is not a binary compatibility
promise for separately compiled consumers of app classes.

## `settings`

Input is a raw stored-preference object. All members are optional or nullable:

```json
{
  "bitrateMbps": 40,
  "passthrough": false,
  "subtitleSize": "ExtraLarge",
  "subtitleBackground": "Box",
  "segmentModes": { "Intro": "Automatic", "Outro": "Off" }
}
```

Expected contains `bitrateMbps`, `passthrough`, `subtitleSize`, `subtitleBackground`, `segmentModes`,
`maxStreamingBitrate`, and `passthroughEnabled`. The bitrate choices are null (Auto), 120, 80, 40, 20, 10, and 4 Mbps;
invalid persisted choices decode as Auto. Auto is an explicit 200,000,000 bits/second protocol ceiling. A finite
choice is multiplied by 1,000,000. Null or absent passthrough decodes as true. This is the **app preference default**;
the lower-level `PlaybackSettings()` capability model defaults passthrough to false until a caller provides its
actual preference. A platform must not accidentally adopt that lower-level default for its settings screen.

Subtitle sizes are `System`, `Small`, `Normal`, `Large`, and `ExtraLarge`; backgrounds are `System`, `None`, `Shadow`,
and `Box`. Invalid/missing enum strings decode as `System`. Segment keys are `Intro`, `Outro`, `Recap`, `Preview`,
and `Commercial`; each decodes to `Ask`, `Automatic`, or `Off`, with `Ask` for invalid/missing values. The complete
five-key map appears in expected. The unknown segment type has no setting and is ignored.

This operation tests decoding and effective profile settings, not subtitle platform rendering or disk I/O.

## `validate-bitrate`

Input: `{ "bitrateMbps": null }` or an integer choice. Expected: `{ "valid": true }` or `{ "valid": false }`.
The same set of choices above is accepted when writing app preferences; an invalid write is rejected rather than
silently persisted. This differs intentionally from recovery when decoding corrupted stored values.

## `default-stream`

Input: `streams` (an array of Jellyfin `MediaStream` objects), `type` (`Audio` or `Subtitle`), nullable `serverIndex`,
and `preferredLanguage` (string). Expected is an integer server stream index, or `-1` for no track.

For subtitles, the server index wins directly, including `-1`; a null index means off. The client must not enable
a default/forced/language-matching subtitle when Jellyfin has selected none. For audio, a nonnegative server index
wins, followed by the first matching-type stream marked `IsDefault`, followed by the first matching-type stream
whose normalized language matches the preference, followed by the first audio stream. An empty list yields `-1`.
Server indices are authoritative even if absent from the supplied stream list; index validation/mapping to the
platform demuxer is a later concern. The server's default audio index carries its user audio-language and remembered
selection decisions; client language fallback does not override it.

The `tracks.prepared-menu.current-source-server-index` fixture uses this operation to verify only the current
source's selected subtitle index. Its native preparation/lifecycle source references are acceptance provenance, not
additional operations executed by the vector runner. Eager preparation of both menus off the UI thread, reuse across
opens, source-generation invalidation, stale-worker rejection, and cancellation of pending opens on Back or stop are
PLAY-08 native acceptance requirements in [player.md](../features/player.md). Android's executable application-vector
gate is `ApplicationParityVectorsTest` under `:core:jvmTest`; it does not drive `PlayerScreen`, Compose or lifecycle
callbacks. Track entry focus, the native modal boundary and opener return additionally require the track
focus/accessibility suites and installed-device acceptance; this core index-policy vector does not execute them or
establish installed TalkBack speech/focus. The `panel-open title=... inActivityWindow=...` diagnostic is a first-layout
timing receipt, not an accessibility or presentation oracle. Keep native preparation/input/lifecycle acceptance
alongside the vector gate on each platform.

The JVM reference normalizes with Java `Locale`: blank and literal `und` become null; underscores become hyphens;
`Locale.forLanguageTag(value).isO3Language` supplies the ISO 639-2 language, and a thrown conversion falls back to
`value.lowercase()`. Region tags such as `fr-CA` match `fra`, while `en` matches `eng`. These language conversions
must be reproduced by equivalent platform APIs/tables. Locale edge cases beyond these committed vectors remain
subject to the Android reference; do not infer that this is a generic BCP 47 validation operation.

## `resume-start`

Input: integer `ticks`, boolean `resume`, and nullable integer `explicitPositionMs`. Expected is integer milliseconds.
A non-null, already-validated explicit position wins, including zero. Otherwise resume uses
`max(ticks, 0) / 10000`, truncating the fractional millisecond; Play from start (`resume: false`) uses zero.
This policy is called by normal navigation, external-entry resolution, and next-episode playback. It does not
replace item authorization or external URI/position validation. In particular, an episode selected as next can
resume its existing saved position; it is not unconditionally restarted.

## `caption-language`

Input: boolean `enabled` (system captions), nullable `configuration` (whole Jellyfin configuration fields), and string
`tvLanguage` (platform locale). Expected is a preferred-language string or null. Captions off, an unavailable/failed
configuration read, or a case-insensitive SubtitleMode `None` all return null, leaving the server's original selection
in charge. Otherwise use a nonblank SubtitleLanguagePreference before the TV locale. Other modes, including
OnlyForced, permit system-caption fallback when the server supplies no selection. The selected language is returned verbatim here; normalization
occurs when matching tracks. This opt-in system-caption policy precedes negotiation, while `default-stream` maps the
server's resulting default index after negotiation. It does not override an explicit per-playback Off choice.

## `caption-index`

Input: `source` (Jellyfin MediaSourceInfo, including MediaStreams and nullable DefaultSubtitleStreamIndex), and string
`preferredLanguage`. Expected is a subtitle index, -1 for retained Off, or null when no selection can be made.
First retain -1 or any nonnegative server default that identifies an actual subtitle stream. Retention precedes
language normalization and ranking: the server may be returning a viewer's choice, including another language,
an unknown language, a forced track or an image track. Audio/video and absent stream indices are not usable defaults.

Only when there is no usable default, match subtitle streams using normalized language keys, then sort by:

1. Full captions (`IsForced=false`) before forced-only translations.
2. Hearing-impaired tracks before other tracks.
3. Text before image, using IsTextSubtitleStream or a known text codec.
4. `IsDefault=true` before other streams.
5. Lowest numerical index.

No language match or an unknown/blank preferred language returns null in that fallback. Jellyfin 12 represents
remembered Off as -1 and computed no-default as null/omitted; preserve that distinction. Server defaults do not reveal
whether a remembered choice or language/default rules produced them, so keep valid defaults in both cases. A server
image default can therefore require burn-in even when text exists. Per-device choice history would compete with
cross-client choices and is not used.

DeliveryMethod does not rank tracks; a fallback choice must be renegotiated with Jellyfin so extraction or burn-in
is decided by the server. The pure choice is covered here; source/resume preservation and panel pick -> Stop ->
reopen are app acceptance tests in CaptionSubtitlesTest and TrackReportingSessionTest. ServerPlaybackGateway bypasses
the override for explicit per-playback indices, including -1. A fallback differing from the server default triggers
a second PlaybackInfo pinned to that source and index, retaining start/flags/capabilities; the first decision is not
opened before negotiation succeeds. A retained default needs no caption-override request. Reopening still has
automatic provenance and omits subtitle indices from reports until the viewer picks in that viewing (PLAY-20).

Matching trims and lowercases language input, then uses the same JVM normalization described under `default-stream`.
It additionally maps every ISO 639-2 bibliographic alias to its terminology form:

| Bibliographic | Terminology | Bibliographic | Terminology |
| --- | --- | --- | --- |
| alb | sqi | arm | hye |
| baq | eus | bur | mya |
| chi | zho | cze | ces |
| dut | nld | fre | fra |
| geo | kat | ger | deu |
| gre | ell | ice | isl |
| mac | mkd | mao | mri |
| may | msa | per | fas |
| rum | ron | slo | slk |
| tib | bod | wel | cym |

An individual vector covers each alias so removing one mapping produces a named failure. Both the chosen preference
and each stream language use this mapping; region and underscore forms such as `fr_CA` are normalized too.

## `end-position`

Input: integer `positionMs` and `durationMs`, both read from the same player/stream timeline. Expected is
`{ "bounded": integer, "completed": integer }`. Bounded position clamps negative positions to zero and, only when
stream duration is positive, caps renderer overrun at that duration. Unknown or negative duration does not cap the
physical position. A confirmed completion rounds bounded position up to duration only when the stream duration is
plausible (`1..86400000` ms, inclusive) and the remaining difference is within `0..1000` ms, inclusive. Overstated
container timelines above that ceiling remain at physical EOS even when very close to the declared end. Earlier
physical endings more than one second away retain their real position. Server catalog runtime is not an input.

The app retains its internal function wrappers and Player-dependent `boundedPlaybackPosition`; both pure policies
now delegate to common core. Server-seek player wrappers must expose absolute item time consistently before invoking
this operation, as described in the playback feature manifest. This operation supplies final reporting/spoken-clock
positions; it does not establish that physical EOS has occurred.

## `active-segment`

Input: `segments` (Jellyfin `MediaSegment` objects), integer `positionMs`, and `modes` mapping type names to enum names.
Expected is the chosen segment ID string or null. The interval is start-inclusive and end-exclusive. Off, Unknown,
negative start, end not after start, end beyond 24 hours, and implausibly long segments never produce a seek.
Intro/Recap/Preview are limited to ten minutes; Outro/Commercial to thirty. Among eligible overlaps the earliest
`StartTicks` wins, retaining source order on ties. Missing modes use Ask behavior; Automatic remains eligible.

## `next-trigger`

Input: integer `durationMs`, `segments` and optional boolean `earlyNext` (default true; false is KeepScenes, post-credits
"keep watching"). Expected is integer milliseconds or null. Unknown/nonpositive duration yields null. With `earlyNext`, a
plausible Outro that starts before the duration triggers at its start, even when its end exceeds the runtime. Otherwise
trigger at `durationMs - min(lead, durationMs * 10 / 100)` in integer milliseconds, where `lead` is 10000 with
`earlyNext` and 30000 without it (KeepScenes ignores credits): the card never covers more than the last tenth of a short
clip (an 81 s clip gets 8.1 s, not 30 s). Malformed/implausible credits never cut hours of story.
This operation establishes eligibility timing; UI pause, cancellation, auto-play configuration, countdown, and
physical playback-end guards are specified in the feature manifest.

## `next-card`

Input: `positionMs`, `durationMs`, `segments`, boolean `earlyNext` as in `next-trigger`, and optional boolean `putAway`
(the viewer sent the quiet card away). Expected `card`: `counting` from the `next-trigger` moment on; before it `quiet`
while the position is inside the last plausible Outro (start inclusive, end exclusive; earlier ones belong to the first of
two episodes in one file) and the card isn't put away; else `none`.
A quiet card shows the next episode in the corner over the running picture, with no countdown and no number, and its
second button says "Not now". `completes`: whether going on now completes this episode (PLAY-18), true exactly while the
card is due, seen or put away; a scene after the credits is an ordinary stop with its place. An unknown length gives
`none` and false.

## `next-overview`

Input: `overview`, a string or null. Split it on whitespace and drop every id-like word, judged after trimming the
characters `()[]{}"'<>,.;!?` from its ends: a colon-prefixed key with a digit after the colon (regex
`^[A-Za-z][A-Za-z0-9+.-]*:\S*\d\S*$`: an importer's `vid:…` id, a URL with digits), or a token of 16 or more
characters from `[A-Za-z0-9_-]` that has both letters and digits, with digits at least a quarter of its letters and
digits together (a hash, a UUID). Join what is left with single spaces and trim whitespace and the marks `-–—|·•:;,`
from both ends. Expected is that string, or null when it has no letter left (blank, or only ids). Real words with
digits stay: "COVID-19", "4K", "S01E02", "2046", "R2-D2", "Blade Runner 2049". The next-episode card shows no summary
line for null.

## `season-watched-shown`

Input: `season` (a Jellyfin item with `Type` and `UserData.Played`), `episodes` (the page's episodes as shown, with
`UserData.Played` and optional `LocationType`) and boolean `reportPending`. Expected `Played`: true when a stop report
is pending, the item is a `Season`, and every episode that isn't missing (`LocationType: "Virtual"`) shows played (the
server marks a folder played once all its children are); otherwise the season's own value. Display only: the server's
answer wins once the report lands. A `Series` page lists one season, so it is never predicted.

## `stop-rule`

Input: integer `positionTicks` (where the player stopped), optional integer `runtimeTicks`, boolean `naturalEnd` and
optional boolean `video` (default true; false for a type the server records by another rule, such as audio).
Expected: `positionTicks` and `ended`, the stop as a Jellyfin server with default settings records it for video
(`UserDataManager.UpdatePlayState`: MinResumePct 5, MaxResumePct 90, MinResumeDurationSeconds 300). A natural end is
ended at 0; with `video` false, the position as reported, not ended; with no runtime (absent or 0), ended at 0 whatever
the position (Jellyfin 12.0 assumes a video with no runtime was played through); a zero position, position 0; under
5 % of the runtime, position 0; past
90 %, or within one second of the end, ended at 0; an item shorter than 300 s stopped anywhere else, ended at 0;
otherwise the position as reported. Display only: it predicts the server's answer so a returning page doesn't flip;
the server's actual answer wins (`reported-stop`).

## `reported-stop`

Input: `server` (the item's user data as last read: `PlaybackPositionTicks`, `Played`, `IsFavorite`, `PlayCount`),
`reported` (where this device's player stopped: integer `positionTicks` and boolean `ended`, or absent) and boolean
`reportPending` (the stop report has not landed yet). Expected is the user data a Detail page shows: while the report is
pending, an `ended` stop shows played at position 0 and any other stop shows its `positionTicks` (0 clears the resume
point) with `Played` left as the server had it; everything else is the server's. Once the report has landed, or with nothing reported, the server's data is shown as it
is, even where it differs (the server may mark a short item watched). Display only; the report itself is unchanged.

## `next-countdown`

Input: integers `wallSeconds` and `mediaLeftMs`, number `speed`, booleans `creditsCountdown`, `autoPlay`, `ended`,
`suspended`. Expected is the integer a touch next card shows, or null for no number. Null when `autoPlay` is false, or
when `suspended` and not `ended`. A nonpositive `mediaLeftMs` or `speed` keeps `wallSeconds`. Otherwise
`toEnd = ceil(mediaLeftMs / speed / 1000)`, and the result is `min(wallSeconds, toEnd)` with a credits countdown and
`toEnd` without one. See TOUCH-13.

## `grid-vertical-move`

Input: integers `index`, `columns`, `count`, boolean `down`, optional boolean `loadingMore` (default false; true while a
page is on its way). Expected is the index a vertical D-pad move lands on in a grid laid out row by row, or null when it
lands on no card. Up is `index - columns`, null from the first row (the caller decides what is above the grid). Down is
`index + columns`. When that passes the end: null while `loadingMore`, where the press is held. Otherwise the last item
if it is on a later row, and null from the last row. Null when `columns` is not positive or `index` is outside
`0 until count`. Null can mean three different things here, and `grid-navigation.json` tells them apart. See CAT-19.

Owed: web runs these. Apple has no vector runner on main, so `grid-vertical-move` is owed there with the rest of the
application suite.

## `grid-navigation.json`: `grid-vertical-outcome`, `grid-hold-release`, `grid-strip-detail`, `fixed-head-collapses`, `fixed-head-in-list`

`grid-vertical-outcome` has the input of `grid-vertical-move`, with `loadingMore` required. Expected is one of
`{"outcome":"card","index":n}`, `{"outcome":"hold"}` (the press waits for the page), `{"outcome":"stay"}` (the press is
spent and focus stays), `{"outcome":"above"}` (Up from the first row) and `{"outcome":"page-retry"}` (focus goes to the Retry
after the last card). Optional boolean `pageFailed`, absent meaning false, says the next page failed and nothing is loading:
Down from the last row then goes to that Retry rather than staying, so a failed page can't look dead at the end of a long
grid. A retry that fails again keeps focus on Retry. One that succeeds lands as a release from the card the viewer last held.

A hold has an end. `grid-hold-release` is where it goes: input `index`, `columns`, `count` (loaded by then) and
`releasedBy`, one of `page`, `empty-page`, `failure` and `cap`. The result doesn't depend on `releasedBy`, and it is a card
or a stay, never another hold: a page landing in the column, and otherwise the last card if it is on a later row. With
`pageFailed` (`releasedBy` `failure`), the last row goes on to the Retry. The cap is
1.5 s from the first press, and a repeating key doesn't restart it. After it, a late page leaves focus where the viewer
is. Any other key, a sort change by any route (a screen reader's click included) and focus moving drop the hold with no
landing. A newer key also replaces a move still waiting on a card to compose, and a repeat of the same key doesn't.

`grid-strip-detail`: input `sortBy`, boolean `descending`; expected the pinned strip's words for the sort in force, in the
sort chips' own titles. An unknown `sortBy` reads as the first sort.

`fixed-head-collapses`: input number `fontScale`, booleans `contentFocused`, `assistiveServiceInUse`; expected a boolean,
whether the Search or Person head goes off screen. Above font scale 1.15, while the results or grid below it hold focus, and
never with an assistive service in use. `fixed-head-in-list`: input `fontScale`, `assistiveServiceInUse`; expected a boolean,
whether that head is instead the first item of the list below it, as the library grid's header already is, so a tall card
gets the screen and Up scrolls back to the field or Back.

1.15 is one constant with the size above which a card's title has no line limit (`UNBOUNDED_TITLE_FONT_SCALE` in core): that
limit is why a card can outgrow the room under a fixed head. A port that changes one changes both. tvOS Dynamic Type isn't
a number, and no mapping onto these scales exists yet: the Apple port has to choose one when it ports this suite.

An assistive service is one that needs what it acts on to be on screen, not any accessibility API that happens to be active:

- Android: `AccessibilityManager` enabled, and touch exploration on, or an enabled service with spoken or braille feedback,
  or one that can perform gestures (TalkBack, Switch Access, Voice Access). A password manager, an autofill service or a
  `uiautomator dump` turns `isEnabled` on and doesn't count, so that viewer's head still collapses.
- tvOS: VoiceOver or Switch Control running.
- Web: the browser doesn't say whether a reader is on, so the input is always false there. Web owes these two vectors like
  any other suite here, and calls them on screen only if it adds a fixed head; today its head scrolls with the page.

Owed: Android runs these. Web lists the suite in `pendingPortSuites`, and it shows as todo there until ported. Apple has no
vector runner on main, so it owes the suite with the rest.

## `next-adjacency`

Input: a Jellyfin `item` and an `items` array representing the mocked server adjacency response. Expected is the next
item ID string or null. Non-Episode items or episodes without a nonblank SeriesId make no request. Otherwise the
reference calls `Shows/{series}/Episodes` with `adjacentTo`, `isMissing=false`, `enableUserData=true`, `fields=Overview`,
and the account `userId`. The missing filter is sent **before server adjacency selection**. The client finds the
current item and accepts only its immediate following item if it is a different Episode. It keeps server order,
including inserted specials and season boundaries. Missing current, duplicate current, non-Episode successor, and
end-of-series produce null. These fixtures use `series` and `current` so the runner also asserts the exact request.

## `user-configuration`

Input: `fields` (the whole server configuration object) and optional/null `change` with string `name` and `value`.
Expected: `audioLanguage`, `subtitleLanguage`, `subtitleMode`, and full `fields`. Null/absent language reads as an empty
string; absent/null subtitle mode reads as `Default`. A change uses the production `withPreference` operation and
preserves every unrelated and future field. Editable names are AudioLanguagePreference, SubtitleLanguagePreference,
and SubtitleMode. These are server preferences, not local capability flags.

## Integer precision

Jellyfin ticks are signed 64-bit integers in units of 100 ns; milliseconds and ticks are distinct. This suite's JSON
number fixtures are within the exact JavaScript integer range (`abs(n) <= 9007199254740991`), including its large
resume boundary. Parse them without floating-point rounding. Future cases outside that range must use decimal-string
fields and update all platform adapters explicitly; silently rounding an Int64 through JavaScript `Number` is not
parity. Integer expected values are exact, and division truncates according to the operation above.

## `detail-retain-season-focus`

Input: `selectedSection`, `restored`, `semanticsRevealed`, `selectedId`, and `seasonIds`.
Returns true only for an already revealed/restored Seasons selection whose exact card remains present.
An episode-only read (or refresh retaining that card) keeps reader focus. Removing the card for a full
refresh or another item requires normal focus restoration when loading completes. Native tree publication
and reader traversal remain platform UI checks.

## `audio-track-index`

Input: `streams`, nullable `selected`, nullable `serverDefault`. Expected: an integer audio index.
Keep a nonnegative selected index, otherwise a nonnegative server default, otherwise the first audio stream
marked IsDefault, otherwise the first audio stream. With no audio return -1 as an internal silent-file sentinel.
Audio menus never offer Off; subtitle Off and subtitle defaults are unchanged.
