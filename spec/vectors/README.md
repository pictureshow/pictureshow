# Language-neutral reference vectors

All `.json` files here are executable test inputs, not schemas or documentation snapshots. Discover them recursively.
The current runners accept schema version 1 and the suites `reference`, `application`, `recovery` and `playback-information`. There is no update mode.

```json
{
  "schemaVersion": 1,
  "suite": "reference",
  "sources": ["core/src/commonTest/kotlin/app/pictureshow/core/playback/PlayDecisionTest.kt"],
  "context": { "server": {}, "identity": {}, "account": {} },
  "cases": [
    { "id": "stable-case-id", "operation": "operation-name", "input": {}, "expected": {} }
  ]
}
```

The schematic context above is abbreviated. Reference files contain a full invented `server` (`id`, `name`, `url`,
`version`), client `identity` (`deviceName`, `deviceId`, `version`) and account (`userId`, `token`, nullable `deviceId`).
Account device identity overrides installation identity for authenticated requests and decisions. The
`authorization` operation deliberately uses installation identity unless explicitly overridden. Application fixtures
have per-case source provenance and their own explicit mocked context; see [APPLICATION.md](APPLICATION.md).

Compare JSON structurally, without subset matching or fuzzy numeric comparison. Object member order is immaterial.
Array order, query value multiplicity, null versus absent keys, integers and exact strings matter. Expected wire JSON
uses Jellyfin PascalCase and enums; normalized fixture inputs use the documented lower-camel-case names. Fixture
numbers fit the exact JavaScript integer range. Compute ticks with integer arithmetic: one millisecond = 10,000 ticks,
one tick = 100 ns. Division truncates toward zero; do not round saved positions to seconds.

`home-browse.json` is packaged as `grid-vectors/home-browse.json` and executed by `HomeBrowseVectorsTest`.
`CorpusVectorsTest` inventories this suite alongside `grid-navigation`; desktop's `vectorTest` reuses the compiled
core suites and resources, so the same Home/browse cases run on Android's JVM gate and every desktop OS.

## Coverage and source boundaries

| File | Production behavior / reference tests |
| --- | --- |
| `network.json` | Server address candidate order/validation; percent-encoded quoted authorization; same-origin checks; base-path resolution; token stripping; image/chapter/trickplay URLs. |
| `profiles.json` | Complete serialized device profiles and PlaybackInfo bodies, bitrate defaults/caps/validation, explicit/null track choices, recovery copy flags. |
| `compatibility.json` | HDR/Dolby Vision base layers, bit depth/profile/level, size/rate, hardware/software evidence, E-AC-3 7.1/TS, containers and subtitle delivery, evaluated against built profiles. |
| `negotiation.json` | Complete prepare request → supplied server response → direct/direct-stream/transcode decision, including account identity, bitrate, track selections and safe stream URL. |
| `playback.json` | Source/method selection, refusal/recovery errors, source order, authenticated headers, URL safety, start/progress/stop payloads, exact tick conversion. |
| `home-browse.json` | Per-viewer home rows, ordering, pins, landing and display choices; filter constraints and access guards; explicit reopening retries a pending failed save once while preserving local edits. |
| `catalog.json` | Home rows' endpoints, browse sort/filter/pagination/bounds, IDs freshness query, detail's batch user-data projection, watched/favorite mutations, five search categories, person items, encoding cleanup and report endpoints. |
| `recovery.json` | Reduced-rate server-seek eligibility/clamping/URL rewrite, copied versus encoded audio, forced video-copy recovery and burn-in subtitle refusal; [RECOVERY.md](RECOVERY.md). |
| `application.json` | Local settings decoding/validation/effective values, server configuration preservation, server-priority track selection, caption accessibility overrides and aliases, resume/final positions, segment safety/boundaries, next-episode adjacency/timing and series track carry (PLAY-31: source episode, intent matching). |
| `player-quality.json` | Explicit viewing quality choices, Auto/manual labels, Home/Remote/Metered automatic ceilings and truthful adaptive quality notices. |
| `playback-settings-layout.json` | Native UI acceptance at the measured 360dp landscape/1.3x text boundary: first setting, current value and Done remain fully visible; the second setting title reveals more content, the preview stays beside the choice list with vertical overlap, and one choice window replaces the group content. A real portrait allocation also remains full-width with the preview above its choices when an injected outer window hint changes between landscape and portrait; preview height follows the actual allocation (64dp compact, 108dp portrait). The 720×360dp/font1.3 player Quality menu uses at least 480dp of scroll-content width, fully renders and shows the Auto limit/reduction explanation before scrolling, reveals lower choices with a visible scroll cue, and commits a scrolled-to lower cap once before closing. Its native runner injects the observed 320dp phone allocation only for platform-default-width dialogs; explicit full-window dialogs use their actual allocation. Android executes this through real Compose layout; ports owe their native UI runner. The Android preview integration also checks the actual subtitle renderer against system caption scaling and an explicit size override. |
| `settings-presentation.json` | Viewer-facing labels, distinct HDR/Dolby Vision consequences, passthrough permission/detection/downmix truth table and stable receiver-format summary order (Dolby Digital, Dolby Digital Plus, Dolby Atmos, Dolby TrueHD, DTS, DTS-HD), independent of the platform enum or detection-set order. |
| `playback-settings.json` | SET-13..21: network caps and IPv6 unique-local classification, adaptation guards and progressive active-read windows (excluding inter-read idle), subtitle style normalization and burn policy, audio/HDR profiles and request channels, credits/resume preferences, tolerant persistence and truthful conversion information. |
| `frame-rate-match.json` | Same-resolution integer cadence selection, fractional timing tolerance, preserving known HDR support and refusing unknown frame rates. A selected mode is a request, not proof the display switched. |
| `playback-start.json` | Rewind only initial saved resume, preserving exact explicit handoff positions and clamping at zero. Operation `press-start` (PLAY-62): input `action` (`resume` or `from-start`), `cardTicks` (the page's copy), `freshTicks` (the server's position read at press time, null when the read failed); expected the start in ms before rewind. Operation `press-resumes` (PLAY-62): input `playsAgain`, `played`, `cardTicks` (the page's copy); expected whether the press is resume-style (true) or starts at zero (false); a watched item with a saved position is a rewatch stopped part-way and resumes. Operation `start-wait` (PLAY-02): input `neededKbps` (the file's bitrate, null when unknown) and `seconds`, runs of `times` equal seconds, optionally `stuckMs` (how long data enough and no picture is borne; 10000 by default) with `answered`, `opened`, `taking` and `kbps` that arrived (null when the player can't tell); expected `next` (`Wait`, `Convert` or `Stop`) and `after` how many seconds. Operation `start-tries` (PLAY-02): input `tries`, attempts at one start that came to nothing, each with `stream` (`Original` or `Conversion`), `end` (`Silent`, also 502 to 504; `Cut`, a line that ended before any byte though the server had just answered; `Slow`; `Hung`, a decoder seen to stand still over data enough; or `Broke`, also a refusal) and `sent` (some of the film came; a playlist isn't film); expected `next` after each (`Again`, `Convert`, `Original` or `Stop`) and the `stuckMs` that then holds. |
| `picture-band.json` | PLAY-63 zoom to a wide picture inside a tall frame. Frames are rows of hex pairs (0..255 grey, top row first); `frameAspect` is the whole frame's displayed width / height. Operation `find`: expected the band `{top, bottom}` as fractions of the frame's height (compare within 0.0001) or null. Operation `watch`: the frames are offered one by one; expected the decision after each (band or null). Operation `zoom-frame`: input `container` and `frame` [width, height], `band` (or null) and `progress` 0..1; expected the frame's [left, top, width, height] on screen (compare within 0.1). Synthetic frames only. |
| `who-answers.json` | AUTH: before a sign-in goes to a saved plain-http address, the address says which server it is (`GET /System/Info/Public`, `Id`), once per network, for everyone who waits. The file holds the rules in words, and cases of steps: `request` (`answers`, `atOnce`, `of`: the server the sign-in belongs to), `network` changes, `connected`, `signIn` (`typed`); expected per step how often the address was asked, whether the sign-in was sent and what is said. |

`ProfileEvaluator` is the existing Kotlin test model of the relevant Jellyfin direct-play conditions; it is not a
production negotiation engine. `compatibility` runs the real `DeviceProfileBuilder`, then that reduced independent
model. It returns sorted direct-play failure names. It excludes server policy, actual bitrate/network limits,
permissions, encoder availability and server remux/transcode ranking. **The server chooses compatibility and produces
PlaybackInfo.** `decision` consumes that response; it does not decide from raw file metadata whether a server will
encode. `negotiation` makes that boundary explicit by supplying the response separately from capability inputs.

The full-profile fixtures and compatibility fixtures are Android Media3 reference cases. A port passes them when
translating the shared profile logic for equivalent inputs, while supplying honest native capabilities in its app.
A web or Apple player must not advertise Media3's container/subtitle support if its actual playback stack lacks it.
A genuinely platform-specific profile difference needs a documented exception and native capability tests; changing
the expected Android fixture silently would destroy the shared reference.

## Reference operations

| Operation | Input | Exact output |
| --- | --- | --- |
| `address` | `value`: user server address. | `{ "urls": [candidate URLs in order] }` or `{ "error": "IllegalArgumentException" }`. |
| `authorization` | Optional `deviceName`, `deviceId`, `version`, `token`. | Full `MediaBrowser` header string; null/absent token is omitted. Percent-encode UTF-8 delimiter bytes, including literal plus/percent/quote. |
| `sameOrigin` | Absolute `url`. | Boolean: equal HTTP(S) scheme, case-insensitive host, effective port; reject ambiguous/credential-bearing/malformed URLs. Relative references are not origins. |
| `resolve` | `url`: relative, protocol-relative or absolute reference. | Exact resolved URL. Root-relative Jellyfin paths retain the configured server base path; protocol-relative URLs retain their own authority. Validate origin after resolution, before forwarding auth. |
| `stripApiKey` | `url`. | URL with all recognized token query names removed, including encoded/case variants; preserve other parameters and fragment. |
| `image` | Jellyfin `item`, `width`, optional `height`, `wide` (default false). | Exact public image URL or null. Pixel bounds clamp to at least one; quality is 85. No token. |
| `chapterImage` | `itemId`, `index`, `tag`. | Exact chapter URL with maxWidth 320. |
| `trickplaySheet` | `itemId`, `mediaSourceId`, `width`, `sheet`. | Exact sheet URL with mediaSourceId; no token. |
| `decision` | `itemId`, Jellyfin `response`, optional `mediaSourceId`. | `{method,mediaSourceId,url,headers,playSessionId,transcodeReasons}` or `{unplayable: REASON}`. Source/session fields are explicit null when absent. |
| `reports` | `method`, integer `positionMs`, `paused`, nullable `audioStreamIndex` / `subtitleStreamIndex`, `canSeek`, `failed`. | `{progress,stopped}` containing complete serialized payloads for fixture film/source/session/live. The protocol layer preserves a supplied negative position; app call sites bound their actual positions first. |
| `ticks` | Signed integer `nanoseconds`. | Signed integer tick count; truncate sub-100ns remainder toward zero. |
| `profile` | `capabilities` as below. | Complete serialized Jellyfin DeviceProfile, including defaults and array ordering. |
| `request` | `capabilities`, optional `startMs` (0), nullable source/track indices, and optional `enableDirectPlay`, `enableDirectStream`, `allowVideoStreamCopy`, `allowAudioStreamCopy` (all true). | Complete serialized PlaybackInfo request. Null optionals are omitted; subtitle `-1` remains explicit off. |
| `validateBitrate` | `value`: lower-level bits/sec ceiling. | Positive value or `{error: IllegalArgumentException}`. UI choices use application `validate-bitrate` instead. |
| `compatibility` | `capabilities` and reduced `combo`. | Sorted array of failure reason names; empty means the reduced model finds no direct-play violation. |
| `http` | `action`, action parameters, explicit ordered `responses` (`status`, JSON `body`). | `{requests:[{method,path,query,authorization,body}],result}` from the actual production clients on a mock transport. |

`decision` takes the first playable source in the server's order, or the explicitly requested source; it does not
reorder candidates to prefer a later direct source. `SupportsDirectPlay` wins over `SupportsDirectStream`; either uses
the static original-file URL in today's Android implementation. A nonblank TranscodingUrl is sufficient for transcode
eligibility even when SupportsTranscoding is false. The method name `DirectStream` is the report enum, not proof that
the client has requested a remux. A cross-origin URL yields UNSAFE_STREAM_URL. Required credential header variants
cannot replace account authorization; noncredential required headers remain. These constraints apply to subsequent
media, caption, manifest, segment and redirect requests too; the vectors exercise the core decisions, while native
transport integration must enforce them on every outgoing request.

### Capability input

`capabilities` has required `name`, `videoDecoders`, `display`, `audioDecoders`, `audioOutput`, and optional `settings`.
A video decoder has `codec` (Kotlin enum spelling H264/HEVC/VP8/VP9/AV1/MPEG2/MPEG4/VC1), ordered `profiles`, optional
`maxLevel:{major,minor}`, required `maxWidth`, `maxHeight`, `maxFrameRate`, optional `maxFrameRateAtMaxSize` (defaults to
maxFrameRate), `maxBitDepth` (8), `hdrFormats` ([]), `dolbyVisionProfiles` ([]), `hardware` (true),
`sustainablePerformance:{width,height,frameRate}`, and `profileCapabilities:[{profile,maxLevel,maxBitDepth,hdrFormats}]`.
A missing profile list's *contents* (empty array) means unknown and gets conservative fallback profiles, not permission
to play every profile. The arrays are treated in their supplied order where the reference's sets preserve insertion.

Display has `maxWidth`, `maxHeight`, `maxRefreshRate`, `hdrFormats` ([]). Audio decoder has `codec` (AAC/AC3/EAC3/TRUEHD/
DTS/FLAC/ALAC/OPUS/VORBIS/MP3/MP2/PCM), `maxChannels`, `hardware` (true). Audio output has `pcmChannels`, `passthrough`
([]; AC3/EAC3/EAC3_JOC/DTS/DTS_HD/TRUEHD). HDR enums are HDR10/HDR10_PLUS/HLG/DOLBY_VISION. Settings has
`maxStreamingBitrate` (200000000) and `passthroughEnabled` (false in the low-level capability model; the app preference
is true). Each decoder's HDR/profile/depth/level/performance tuple belongs to it and cannot be combined with a
complementary decoder to invent a capability.

A reduced `combo` has `container`, nullable `videoCodec`, `videoProfile`, `bitDepth`, `rangeType`, `audioCodec`,
`audioChannels`, optional `subtitles` ([]), nullable `width`, `height`, `frameRate`, `level`. Spellings are ffprobe/
Jellyfin strings such as `hevc`, `Main 10`, `DOVIWithHDR10`. It intentionally does not contain bitrate because the
reduced evaluator does not implement server bitrate policy.

### Mock HTTP actions

`catalog.views`, `.resume`, `.nextUp` (optional seriesId), `.latest` (parentId), `.items` (BrowseQuery parameters),
`.item` (itemId), `.seasons` (seriesId), `.episodes` (seriesId, seasonId), `.played` / `.favorite` (itemId, value) call the
real CatalogClient. Browse defaults: parentId library, recursive false, sortBy SortName, descending false,
startIndex 0, limit 60, ids empty. Null includeItemTypes and seriesId are omitted. Indices clamp to >=0; limit to 1–200.
An IDs freshness query uses its dedicated smaller field projection instead of browse pagination/sort parameters.

`search` takes kind MOVIES/SHOWS/EPISODES/COLLECTIONS/PEOPLE and query; `personItems` takes personId/startIndex/limit.
The five searches use separate requests. Fewer than two trimmed characters yields success without a request.
`prepare` takes capabilities, itemId, optional startMs/source/audio/subtitle indices; it calls PlaybackClient.prepare.
`stopEncoding` takes playSessionId and issues device-and-session-scoped DELETE. `reportStart`, `reportProgress`,
`reportStopped` take a full wire `body`, decode it to the production DTO and send it to its actual endpoint.

Request `query` is the complete decoded map of names to ordered arrays of values, so semantically equivalent encoding
of spaces is allowed for API queries while missing or duplicated values fail. Request `path` is the encoded path,
`body` is complete JSON or explicit null for no body; Authorization is exact. `result` is `{kind:success}` or
`{kind:failure,errorKind}`; detail success additionally returns `resumeTicks`, prepare success additionally returns
`outcome`. Response lists are explicit and ordered; an unexpected extra request fails. Catalog 401 maps to EXPIRED,
while playback 401 maps to INVALID_CREDENTIALS in the reference.

`native-regressions.json` adds source binding (including explicit Off and encoded bitmap captions), full-source HLS
positions through an internal track replacement, healthy home-row preservation when another shelf is absent, and
configuration HTTP preservation. `homeRows` invokes production row assembly with unsuccessful sections represented
as empty arrays; runtime error presentation is a separate UI check. `timelineThroughTrackSwitch` consumes two actual
PlaybackInfo responses and reports observed absolute positions, retaining the new session identity without adding
resume time a second time. These fixtures do not establish decoder output or native lifecycle delivery.

The source-binding fixtures initially failed Android's reference on 2026-10-31: its unbound explicit track request
could return a different default on Jellyfin 12. The production prepare path now discovers the preferred source and
reissues explicit selections bound to that source. It does not open the first response's stream URL, so the discovery
step starts no encoder. The final decision retains the bound response's session; ordinary cleanup uses that account
and session. The committed expectations were kept unchanged through the red-to-green fix.

The `native.catalog.projection-503.*` cases require a failed UserData batch projection to fail the complete detail
read for Movie, Episode and Video, as it already does for containers. Android and the initial Apple port returned
primary detail on a non-401 playable projection failure, contradicting CAT-08/11/13 freshness/Retry requirements:
Jellyfin 12's primary projection may carry ambiguous resume/watched state. Both implementations now propagate the
failure. The primary metadata remains available to the UI's retained presentation, but the API does not label its
user state authoritative. The `native.catalog.projection-missing.*` cases also require INVALID_RESPONSE when a
successful batch contains no matching item (empty array or only another ID). That is missing authoritative UserData,
not a usable fallback. Both implementations require a matching item before completing the detail read.

## Playback information and speed (PLAY-25/26)

`playback-information.json` uses suite `playback-information`, schema 1, executed by
`PlaybackInformationVectorsTest`. Cases use exact string expectations. Operations: `reason` takes a server
`reason` code and optional `qualityMbps`; `method` takes a report-enum `method` and invented playback `url`;
`subtitle` takes a Jellyfin `source` and selected `index`; `bitrate` takes nullable bits per second; `speed`
takes a numeric rate and boolean `encoded` and returns the string `true` or `false`. Reasons use device-neutral
wording so TV, phone, Apple and web can share it. Unknown reason strings are never displayed verbatim.
A quality cap is a possible remedy, not proof it is the only conversion cause. The server may rewrite its media
metadata: label that metadata separately from the actual received formats, and never turn a list of candidate
codecs into a claim about the output. An explicit all-copy audio/video URL is remux; otherwise retain the
server's negotiated method. These vectors do not prove real decoder speed, pitch or encoded output behavior.

`conversion-notice` (PLAY-27) takes a report-enum `method`, invented playback `url`, `reasons` (array of
TranscodeReason strings as the server sent them), the platform's `device` noun (`this TV`, `this phone`, `this
browser`), optional Jellyfin `source` (default empty) and optional `subtitleIndex` (default -1, Off). It returns
`title` + newline + `reason` + newline + `fix`, or the string `none` when no notice applies. Each platform shows
`reason fix` as one line and appends its own path to Playback info after it. The cases model observed reason sets: a browser without an HEVC path
(video+audio codec, notice), a browser that copies video and converts audio (no notice), and a Safari remux
(container+codec tag, no notice), plus caps, burn-in, unknown reasons and the all-copy URL. Boundary cases carry a
`description` with the reasoning: a `VideoCodec=copy` URL means remux whatever reasons are listed, except that a
burn-in report always means the video is re-encoded. A missing field, unknown method or misspelled operation must fail
the runner, never pass.

## Shared control trace format (schema 1)

The five control suites below execute `core/control` production reducers through `ControlVectorsTest`.
Each case has `id`, `operation`, `state`, and nonempty `steps`. A step has an `event` and a nonempty
`expected` projection of the returned state. Objects in `expected` recursively select fields; arrays,
strings, booleans and null compare exactly, including JSON type and array order. Omitted expected fields
are deliberately unasserted. Each step feeds its complete actual state into the next step; `queue`
uses the returned `queue` member. Defaults below apply only to input state/events, never to expectations.
Unknown suite, case operation, event operation, or event field is a failure. These traces are Kotlin
reference contracts ready for translation; Apple/web execution is still unproved.

**Exact encoding:** every signed 64-bit control value is a canonical decimal **JSON string**, even zero:
`ticks`, `positionTicks`, `durationTicks`, `generation`, `sequence`, `revision`, `completion`, `ticket`,
`sentAtMs`, `nowMs`, report sequence and command ID. Range is −9223372036854775808 through
9223372036854775807. No leading plus/zero, exponent, fraction, whitespace or negative zero. Kotlin uses
Long; Swift uses Int64; TypeScript must use BigInt/string arithmetic and must not pass these through
Number or JSON numeric decoding. Track indices, move indices and schemaVersion are ordinary small JSON
integers. A millisecond is 10,000 ticks. Signed relative deltas may be negative; positions are nonnegative.
Malformed seek strings are ordinary rejected events, not decoder crashes. Overflowing relative addition
saturates before clamping to [0,durationTicks]. This extends the earlier suites' safe-number encoding;
those existing suites and their immutable expectations retain their original schema.

Gradle packages these five named files in `control-vectors`, and legacy files in `parity-vectors`.
This retains the existing fail-on-unknown legacy runner byte-for-byte. The new runner inventories all
packaged control suites, rejects unknown operations, enforces unique case IDs and runs all trace steps.
There is no snapshot recording/update mode.

### session-owner

Operations: `owner` and `temporary`. `owner` state requires `owner:{server,viewer,device,session,generation,kind}`;
`kind` is local/jellyfin/cast. `local` defaults to owner, candidate is null, phase active, intent empty/paused,
route native, generation owner.generation, reportSequence −1. `ControlIntent` contains entry (nullable), ticks
(0), paused (true), ordered queue entry IDs ([]), repeat (off), stored shuffle ([]), nullable audio/subtitle
indices. IDs are opaque, never credentials or media URLs. Handoff intent is an immutable snapshot.

Owner events: `replace`/`viewer-switch` require a newer identity and reset reporting/route/intent;
`report` requires exact active owner plus a strictly newer sequence; `airplay`/`native-route` retain the
local identity. `select` validates same server/viewer and newer nonlocal target. Then `connect`, `prepare`,
`local-paused`, `ready` use that exact candidate. Prepare emits pause-local; only the local pause acknowledgment
allows request-remote. Readiness must observe exact preserved ticks before ownership commits. `fail`,
`timeout`, `cancel` invalidate the candidate and expose paused Resume here. `disconnect` only requests refresh.
`return` emits stop-remote; `remote-stopped` uses confirmed to choose return-ready versus return-uncertain.
`resume-here` needs a new local generation, and confirmed=true when remote Stop is uncertain. No failure or
network event emits play-local. Effects are instructions to adapters, not evidence an output acted.

`temporary` state has records ([]), effect none, reason null. Each record binds stable server/viewer/device,
requesting sender and generation; phase starts creating, secretRef null. `create` permits one live record per
stable server/viewer/device. `issued` accepts only the bound sender/generation and checks returnedViewer;
a wrong viewer enters cleanup. `end` creates pending-persist; `persisted` permits authenticated logout;
`logout-failed` retains pending-revoke; `reconnect` retries logout before new provisioning. `logout-ok` removes
the record and emits erase-secret. `use` is allowed only while active. secretRef is an opaque private-storage
handle; actual bearer credentials are adapter-owned. This is lifecycle policy, not proof of persistent storage,
HTTP logout, Quick Connect sender addressing, or server device-record cleanup.

### session-command

Operation `command`. Required state owner; defaults: play/pause/seek/stop capabilities, authorized/fresh true,
empty paused observed ControlIntent, maximum Int64 durationTicks, sequence 0, seekTarget/pending null. Each
accepted intent requires matching owner, fresh authorization, advertised capability and increasing positive ID.
Events always carry owner. `intent.value` names play/pause/stop/seek-absolute/seek-relative/play-now. Queue edits use their
separate revision reducer. Track, volume and navigation commands are rejected as unsupported until their
respective observation adapters are implemented; a transport observation cannot confirm them. Seek arguments are `entry` decimal strings; for nonseek intents entry is an optional target
entry ID. Repeated Pause expresses paused=true; there is no toggle operation. A seek's dispatch contains an
absolute bounded ticks target even when the original operation was relative; adapters must apply that absolute
value. Subsequent relative intents accumulate from seekTarget, including while the earlier dispatch is pending.

State pending contains id, operation, nullable entry/ticks/paused, sentAtMs and result sent/confirmed/rejected/
unknown. `http` never confirms playback. `observe` supplies id, nowMs, entry, value (observed ticks) and paused;
only the current sent ID and matching desired fields before 5,000ms confirm it. Stop additionally
requires stopped=true in the observation; paused alone never confirms Stop. Play-now requires an entry ID. `timeout` at 5,000ms makes
it unknown and requests refresh. Late acknowledgments cannot confirm another command. `denied` removes rights;
`disconnect` expires pending intent. `refresh` supplies ticks/entry/paused, authorization and current capabilities;
it enables only new deliberate commands, never dispatches an old one. No event automatically retries a mutation.
Native inputs that still use the accepted player path are explicitly outside this new transport adapter boundary.

### queue-edit

Operations `queue` and `store`. Queue state requires server/viewer. Defaults: entries/order/history/operations/
failed empty, current null, positionTicks/revision/generation/completion zero, paused true, repeat off, shuffled
false. Entries are `{id,media,downloaded:false}`; duplicate media IDs are intentional, entry IDs must be unique.
Order is the stored playback permutation; entries is canonical order. History records navigation history.
Visited defaults to distinct history for initial states and records only this shuffle traversal; Repeat All wrap
starts a new visited set while retaining full Previous history. Previous rebuilds traversal visits before its
selected entry. Shuffle/unshuffle use visited/current, so old traversal history cannot hide upcoming entries.
Every `queue` event includes expected revision/generation (default zero); mismatch refreshes or rejects. A
nonempty operationId deduplicates one successful local operation within this queue generation. Replays are
recognized before revision checking. Reducer output is `{queue,outcome,removed:[]}`. A successful change
increments revision once; a rejected/duplicate operation retains the queue. All returned queues are proposals.

Edits: play-now replaces context/starts first entry; play-next inserts its block after current; append adds
at end. With no current, insertion is at zero and remains stopped. remove uses entry ID and selects the
successor at the removed current index, else final previous; move removes an ID and inserts at final index,
preserving current/clock. The index is a place in order, the audible permutation; during shuffle entries keep their canonical order.
clear-upcoming keeps current/history; clear-all stops. Invalid IDs/blocks/indices are rejected.

Queue state also has automatic (default []): entry IDs that only continue what was asked for. play-now, play-next and
append events may carry automatic entries besides entries. play-now needs a named entry and orders named then automatic.
play-next inserts after current, and in canonical order never behind the first upcoming automatic entry; append inserts before the first upcoming automatic entry, else at the end. A named entry
removes any upcoming automatic entry with the same media. Automatic event entries go last, and only for media no
entry in the queue holds, including media already played. An edit with only automatic entries is valid; one with neither is invalid.
Shuffle keeps the permutation's order within non-automatic then automatic entries. Remove, clear and restore keep automatic consistent.

byHand (default []) lists the entry IDs the viewer placed: the named entries of play-next and append, and the entry of a move.
play-now empties it, or fills it with its named entries when the event says `byHand: true` (an Add to queue on an empty queue);
clear-all and a queue that played out (`queue-order`) empty it. Removed IDs stay listed, so an Undo needs nothing more.

`store` state has committed queue, pending/retry null, ticket 0, effect none, reason null, removed []. `edit` contains
a queue event; a changed proposal becomes pending and emits persist. No second mutation is accepted while
pending. `persisted` with the exact ticket publishes; `persist-failed` rolls back to committed, retains the exact proposal in retry and offers retry.
`retry-persist` moves that exact proposal back to pending with a new ticket; a new edit discards the failed proposal.
Tickets increase across failures; delayed acknowledgments cannot publish another edit. `restore` takes saved,
accessible (validated entry IDs), offline. It checks server/viewer, retains only accessible entries and, offline,
only downloaded entries; removed IDs are disclosed, current is preserved if available, otherwise first retained
at zero. Restores increment generation to invalidate pre-restoration commands, are paused and persist before publish. The adapter supplies accessibility from local storage
when offline: this reducer has no network effect. `partition` switches to an empty paused server/viewer queue
and invalidates old acknowledgments. Storage loading/validation/retry UI remain adapter work.

### queue-order

Operations `queue`, `store` and `transfer`. Same queue schema as queue-edit. repeat accepts off/one/all;
shuffle requires an exact explicit permutation of unvisited upcoming IDs, preserving history/current;
unshuffle restores canonical upcoming order excluding visited IDs. No PRNG is involved.

Replacing/restarting current through play-now/remove-current/previous/play/retry/clear-all also increments the completion token.
end/next/error require the current completion token (default zero), consume it once and increment it even on
stop/error. A natural end with nothing after it (outcome stopped)
stands at the first entry of order, paused at zero: order stays, history, visited, failed and byHand are emptied. Next on the last
entry and a queue whose rest failed (exhausted) stay where they are. Natural end honors One; explicit next ignores One; only All wraps. Previous restarts current only
above 30,000,000 ticks; at/below it selects history/previous, first Off/One restarts and All wraps. position
sets nonnegative ticks; play/pause express intent; retry is deliberate and clears failure traversal. Automatic
music error marks one failed entry per traversal, skips only unfailed upcoming entries, and stops when exhausted
even with All. Video error pauses the same entry. Each skip returns skipped-unavailable for adapter disclosure.

`transfer` state has queue, intent, effect none, unavailable []. prepare compares queue/repeat/shuffle/audio/
subtitle support; matchingAudio/matchingSubtitles list the exact supported selected indices (including
explicit −1 Off). Generic track-selection capability alone does not establish a match. An inconsistent
queue/current intent snapshot requests refresh. Missing selections require explicit replacement confirmation before transfer. It retains
position/current/pause and supported tracks, strips unsupported selections only after confirmation. attach
requires a valid authoritative same-server/viewer queue and replaces the phone snapshot; missing snapshot requests
refresh, wrong partition rejects. Adapters must explain unavailable before confirmation and perform transport I/O.

### hdr10-base

Operation `ask` (PLAY-68): whether to ask the server once more, for this file only, with `DOVIInvalid` allowed. Input:
`stream` (the video stream's details as the server gives them, null when it doesn't), `decoder` (the device's HEVC
decoder) and `display` (the HDR formats the screen shows). Expected: `ask`.

Operation `keep`: whether that second answer replaces the first. Input: its `supportsDirectPlay` and
`supportsDirectStream`. Expected: `keep`. An answer that still converts is dropped and the first one plays.

### playback-engine

Operation `engine` (PLAY-60). Input: `choice` (Automatic, Mpv), `mpvAvailable`, `live`, `offline`, `syncPlay`, `audio`,
the platform player's answer (`platformMethod`, `platformReasons`, TranscodeReason names, case-insensitive) and mpv's
answer `mpvMethod` (null when never asked). Expected: `engine` (Media3 or Mpv) and `askedMpv`, whether a PlaybackInfo
request carried mpv's profile. An explicit mpv choice asks with mpv first and never asks the platform profile; Automatic
asks mpv only when the platform answer converts for mpv-solvable reasons only, and keeps mpv only if mpv's answer
doesn't convert. Optional `mpvFailed` (default false): PLAY-61's watchdog gave up on mpv for this viewing, so neither
choice asks with mpv's profile again.

Operation `first-frame` (PLAY-61). Input: `loaded` (the file opened), `firstFrame`, `dataReadyForMs` (how long at least
2 s of media has been buffered, null if never), `loadedForMs` and `passthrough` (the open passes compressed audio
through). Expected: `action`, one of Wait, WithoutPassthrough (reopen on mpv with decoded audio) or Platform (reopen on
the built-in player with the notice). Stalled means `dataReadyForMs` >= 8000 or `loadedForMs` >= 20000, with no picture.

### playback-mode

Operation `mode`. Defaults: ownerKind local, media video, explicitAudio false, group/requestedRoute null, leaving false, effect
none. background emits pause-video for local video or nonexplicit audio, keep-audio for deliberate audio, and
keep-receiver for remote controllers. transport emits group-request when attached to SyncPlay, otherwise
owner-command. route accepts cast/airplay: with a group it emits require-leave, without one select-route. cancel
retains group. leave requests leave-group; only a subsequent confirmed left acknowledgment selects the route.
No external-route SyncPlay clock is started. OS delivery, browser suspension and actual platform playback
continuation require platform qualification; these vectors decide routing only.

### cast-handoff

Operation `cast`, with `reduceCast` as the reference. It takes a viewing from this device to a Cast receiver, and back. State requires `owner`, an `owner` suite state whose `local` is the sender and whose `owner` kind becomes `cast` once the receiver has proved it started. Defaults: `link` idle, `stop` none, `cleanup` none, `mediaSession`, `observed`, `commands`, `stopPurpose`, `returnPaused`, `returnTicks`, `recovery`, `notice` null or absent, `emptyStatus` false. Each returned state resets `effect` to none and `reason` to null unless the event sets them, and the vectors compare `effect` and `owner.effect`, which are instructions to the adapter.

The start of a handoff, in order:

| `op` | Fields | Meaning |
| --- | --- | --- |
| `pick` | `identity`, `intent` | The viewer chose a device. Answers with the `effect` to take or a refusal in `reason`, without starting anything by itself when the device already holds this viewing. |
| `select` | `identity`, `intent` | Begin: `identity` becomes the candidate, phase `selecting`. |
| `link-connecting` | none | The device was reached: `link` connecting, phase `connecting`. |
| `link-connected` | none | Phase `preparing`, effect `pause-local`: the adapter stops the local player, reads it, and answers with `local-paused`. |
| `local-paused` | `ticks`, `paused` (both optional) | The moment the local player stopped. Phase `awaiting-ready`, effect `request-remote`. |
| `observe` | `observation`, `nowMs` | What the receiver reports. Ownership commits only on the candidate's generation, playing or paused, within `CAST_READY_TOLERANCE_TICKS` (150000000 ticks, 15 s) of the requested position. |
| `load-failed`, `load-timeout`, `cancel` | `recovery` (optional) | The candidate is invalidated, and the viewer gets Resume here. |
| `link-lost`, `link-failed` | none | The link went or never came up. A candidate fails. A detached viewing stays detached, and `link-failed` sets `notice` to `connect-failed`. |

**`local-paused`.** `ticks` and `paused` describe one moment, and each replaces its value in `owner.intent`. An absent field keeps the value already there: `ticks` from the pick, and `paused` from the pick. Absent is neither false nor an error: it is what an adapter sends when no local player is involved, such as a Cast request from a details page, so `paused` then keeps whatever the viewing asked for. Where a player exists, `paused` means the viewer's own pause, measured before the adapter stops the player. A pause the app made itself (going to the background, a playback failure, this handoff's own stop) doesn't count. The receiver is then loaded with autoplay equal to `!owner.intent.paused`.

Two consequences to keep, so the ports don't choose differently. A pause the app made stays the app's after the viewer returns: if the app paused for the background and the viewer comes back and picks a TV without pressing Play, the local player shows paused and the TV loads playing. Of the ways a player stops itself, another app taking the audio for good isn't the viewer's pause, so the TV loads playing, and an unplugged headset is, so the TV loads paused. On Android both set `playWhenReady` false, and `onPlayWhenReadyChanged`'s reason tells them apart. A short loss of the audio doesn't change `playWhenReady`: playback holds and carries on by itself, and it reads as not paused.

**`pick` answers.** The adapter switches on these. With a candidate, or a phase other than `active`, `failed` or `disconnected`: reason `handoff-busy`. A local owner or a `failed` phase: the same as `select`. Otherwise, comparing `identity.device` with the owner's device and `intent.entry` with the observed entry (the owner's intent entry when nothing is observed):

| State | `effect` | `reason` | Adapter |
| --- | --- | --- | --- |
| Detached, other device | none | `detached-elsewhere` | Refuses; the viewer ends or forgets the old one first. |
| Detached, same device, same entry | `reconnect` | `already-casting` | Rejoins. No load. |
| Detached, same device, other entry | `reconnect` | `rejoin-to-replace` | Rejoins, keeps the pick, and picks again once the receiver has answered and the viewing is `active`. |
| Attached, `link` not connected | none | `link-not-ready` | Refuses. |
| Same device, same entry | `show-controls` | `already-casting` | Shows the controls. No load. |
| Same device, other entry | `replace-on-link` | null | Ends the old viewing's report and session, then the new one starts on this link: `link` stays connected. |
| Other device | `replace-elsewhere` | null | The same, then ends the session, joins the new device, and `link` starts idle. |

**`observation`.** Field and default: `mediaSession` -1 (negative means the receiver holds no media), `generation` -1 (what our load carried; negative when the media isn't ours), `playerState` `idle` (`idle`, `playing`, `paused`, or a state such as `buffering` that isn't an answer yet), `idleReason` null (`finished`, `error`, `cancelled`, ...), `ticks` 0, `durationTicks` null (unknown or live length, not zero), `entry` null, `activeTracks` empty, `queue` empty, `commands` `play`, `pause`, `seek`, `stop`. Longs are decimal strings. A reading is rejected with `stale-observation` when the target isn't a Cast identity, `link` isn't connected, the phase isn't `awaiting-ready`, `returning`, `return-uncertain`, `disconnected` or `active`, the generation is older than the target's, or `mediaSession` is lower than the bound one. Exceptions: with a local owner, an idle reading settles a `stop` of `unknown` (`stop` confirmed, effect `cleanup`); a newer `mediaSession` on the same generation is the same viewing, restarted. A newer generation, or a negative one with media, is someone else's media: it is `stale-observation` while `awaiting-ready`, confirms a pending Stop, and otherwise ends the viewing with notice `receiver-taken` (or the idle reason's notice). A reading with no media is `stale-observation` while `awaiting-ready` and confirms a pending Stop. Otherwise, with no `idleReason`, it is answered once with effect `request-status`, reason `unconfirmed-empty`; a second one in a row ends the viewing. `idleReason` maps to a notice: `finished` to `receiver-finished`, `error` to `receiver-error`, anything else to `receiver-stopped`.

The remaining events:

| `op` | Fields | Behaviour |
| --- | --- | --- |
| `link-suspended` | none | `link` suspended; forgets the observation, keeps its position in `owner.intent`, marks commands stale. |
| `progress` | `ticks` | Moves `observed.ticks` between statuses, capped at the duration, only while active, connected and `playing`. Otherwise `stale-observation`, or `position-held` when not playing, `ticks` is zero or less, or a seek is on its way. |
| `command` | `id`, `value`, `entry`, `nowMs` | Runs `reduceCommand`'s intent; effect `send-command` when it should be sent, its rejection in `reason`. `not-attached` unless active and connected. |
| `command-timeout` | `id`, `nowMs` | Times out the pending command; effect `request-status` if the receiver should be asked. |
| `command-rejected` | `id` | Marks that sent command rejected and drops its seek target; any other id is `stale-command`. |
| `disconnect` | none | Detaches: phase `disconnected`, `link` idle, notice `receiver-continues`, effect `detach`, position kept. The receiver plays on. |
| `stop` | none | Phase `returning`, `stop` sent, `stopPurpose` `end`, cleanup pending, effect `stop-remote`. Records `returnPaused` and `returnTicks` once. |
| `play-here` | none | The same with `stopPurpose` `here`, and the local player starts once it is confirmed (effect `resume-here`). |
| `retry-stop` | none | Only with `stop` `unknown`: `stop` again, keeping the recorded return values. Otherwise `stale-stop`. |
| `stop-timeout` | none | Only with `stop` `sent`: phase `return-uncertain`, `stop` `unknown`, effect `stop-unknown`, or `require-choice` for `here`. Reason `remote-may-continue`. |
| `cleanup-done` | none | `cleanup` done, from pending; otherwise `stale-cleanup`. |
| `resume-here` | `identity`, `confirmed` | From `failed` or `return-ready`, or `return-uncertain` with `confirmed`, otherwise `explicit-choice-required`. A new local owner, effect `play-local`, at `returnTicks` and `returnPaused` when recorded. |
| `report` | `sequence`, `identity` (optional) | Effect `report` for a higher sequence on the current owner. `stale-report` otherwise; `not-attached` for a Cast owner that isn't connected and observed. |
| `viewer-switch`, `replace` | `identity`, `intent` | A new local owner on a higher generation (otherwise `stale-generation`), `link` idle, effect `detach`. |

Vocabulary. A port needs these as written, because the vectors assert them.

- `owner.phase`: `active`, `selecting`, `connecting`, `preparing`, `awaiting-ready`, `failed`, `disconnected`, `returning`, `return-ready`, `return-uncertain`.
- `link`: `idle`, `connecting`, `connected`, `suspended`, `lost`. `stop`: `none`, `sent`, `confirmed`, `unknown`. `stopPurpose`: `end`, `here`, `ended`. `cleanup`: `none`, `pending`, `done`.
- `effect`, an instruction to the adapter:
  - Starting: `pause-local` (stop the player, read it, answer `local-paused`), `request-remote` (send the load), `release-local` (the receiver has it, so let the player go).
  - Picks: `reconnect`, `show-controls`, `replace-on-link`, `replace-elsewhere`.
  - Attached: `request-status`, `send-command`, `report`, `detach` (end the session, leaving the receiver).
  - Ending: `stop-remote`, `stop-unknown` and `require-choice` (ask the viewer), `cleanup` (last report, encoder and session), `resume-here` (offer it, or start it for `here`), `play-local`.
- `reason`:
  - Picks: `already-casting`, `rejoin-to-replace`, `detached-elsewhere`, `link-not-ready`, `handoff-busy`, `invalid-target`.
  - Readings: `stale-observation`, `invalid-observation`, `not-ready`, `position-outside-tolerance`, `position-held`, `unconfirmed-empty`.
  - Late or refused events: `stale-owner`, `stale-target`, `stale-report`, `stale-stop`, `stale-cleanup`, `stale-link`, `stale-command`, `stale-generation`, `not-attached`, `explicit-choice-required`, `remote-may-continue`.
  - From `reduceCommand`: `refresh-required`, `unsupported`.
- `recovery`, why a handoff failed: `cancelled`, `connect-failed`, `link-lost`, `receiver-interrupted`, `receiver-load-failed`, `receiver-timeout`, and whatever the adapter passes with `load-failed`, such as `unsupported-media` or `route-gone`.
- `notice`, what the viewer is told: `receiver-continues`, `connect-failed`, `link-lost`, `receiver-finished`, `receiver-error`, `receiver-stopped`, `receiver-taken`.

A seek confirms within `CAST_SEEK_TOLERANCE_TICKS` (50000000 ticks, 5 s) of its target. Field encoding follows the rules above: `ticks` and `generation` are decimal strings. These vectors are the reference for the reducer only; the hold on the next step, the drop at the end of a file, and what the adapter does with the receiver session live in the host and are specified in CAST-15 and CAST-23.

## grid-navigation

A vertical D-pad move's outcome, the end of a held Down, the pinned strip's words and where a fixed head goes, in
`APPLICATION.md`. Runs through `GridNavigationVectorsTest` (Gradle packages it in `grid-vectors`). Web lists it as
`it.todo` through `pendingPortSuites` until it ports it.

## Remote (REM) trace format

`remote-targets`, `remote-wire`, `remote-receive`, `remote-reconnect` and `remote-queue` use the shared trace format and encoding
above and run through `RemoteVectorsTest` (Gradle packages them in `remote-vectors`). Web lists them as `it.todo`
through `pendingPortSuites` until it ports them; delete a name there when the port lands.

Operations: `targets` (state `sessions`, `viewer`, `selfDevice`, the server's PascalCase JSON as received;
expected `targets`), `request` (state `target`, event a command; expected `request` with exact `method`, `path`, `query`,
`body`, or `rejection`), `parse` (event `text`; expected the validated message), `capabilities`, `advertised`,
`relay-rights` (`version`; expected `enforces`), `socket-url` (`server`; expected `url`), `targets-path` (`viewer`;
expected `path`), `receive` (the target's gate: `message`, `viewing`, `resolved`, `field`, `policy`, `tick`, `disconnect`,
`reconnect`, `account`), `queue` (the target's queue, state `{queue}`; events `open`, `add-next`, `add-last`, `observed`, `previous`, `clear`; expected `current` and `upNext`, media IDs) and `controller` (the controller's states: `attach`, `detach`, `account`, `refresh`, `resume`,
`intent`, `sent`, `tick`).

Fixed behaviour worth reading before porting: a 2xx from a send never confirms anything; only a later `refresh` can.
Seek confirms when the observed position lands in [target - 1 s, target + 6 s]; pause, stop and play-now confirm by
state, and next, previous, track and volume by their own observation. Nothing is retried, held input dies at 5 s or on
reconnect, and PlayPause resolves against the viewing's observed state.

## Offline (OFF) trace format

`offline-job`, `offline-budget`, `offline-resume`, `offline-manifest`, `offline-outbox`, `offline-plan`, `offline-reconnect`, `offline-fmp4` and `offline-detail-source` use
the shared trace format and run through `OfflineVectorsTest` (Gradle packages them in `offline-vectors`). Web lists them as
`it.todo` through `pendingPortSuites` until it ports them. Each step's output feeds the next step's state. An expected object
is a projection of the output, except that `{}` and any `reservations` object compare exactly. Outbox ticks and sequences are
decimal strings; byte counts in these fixtures fit the safe integer range and are plain numbers.

Operations: `job`, `admit`, `budget`, `default-cap`, `range-header`, `decision`, `body-end`, `verify`, `blockers`, `commit`,
`reconcile`, `decode`, `roundtrip`, `track-switch`, `entry-id`, `entry-dir`, `safe-path`, `preview`, `outbox`, `download-set`
(`reduceTemporary` under a download-set identity), `sha256`, `device`, `presets`, `select`, the `*-request` builders,
`box-header`, `parse-moof`, `parse-moov`, `index-boxes`, `shift-offsets`, `explicit-data-starts`, `reconnect-tracks`, `reconnect-decision`, `reconnect-track-on-server`,
`handoff-selection`, `detail-source` and `detail-start` (a title page's Play source and start position, OFF-04a). `{"error": true}` means the call refuses its input.

Fixed behaviour worth reading before porting: Ready is reachable only through `committed`, and `commit` checks blockers first.
Reconcile lists only safe paths under no entry's directory, never touches a file directly in the root, and recomputes used bytes
from what it kept. A cap below used bytes evicts nothing and answers `used-over-cap`. The outbox event `started` carries what the server
says after a start from this device landed. An outbox entry's `sent` lists the
places reported online without an answer: a server that holds one of them holds this device's own. The outbox checks `current == desired`
before `current == base`, so a replay never writes, and a read always precedes a retry. An index placeholder is `free` then
`sidx`, because `first_offset` counts from the end of the sidx and 0 must land on the first moof. The placeholder moves every later byte, so file positions the server wrote move with it (`shift-offsets`: tfhd
base-data-offset in each moof, tfra moof offsets in the mfra; ffmpeg's default output uses both), and a file whose samples
would then lie outside the mdat after their moof (`explicit-data-starts`) is refused rather than marked Ready.
### music-catalog, music-queue, music-session, music-reports, music-quality, music-playlists

Frozen by the Android reference for MUS-01 to MUS-09, run on Kotlin by `MusicVectorsTest`, and owed by the web and Apple
runners as visible todos. `music-catalog` freezes each browse request's route and scope, disc-then-track order with its
fallbacks, page merging, a genre's tracks loaded only on Play, and the empty, inaccessible and failed states. `music-queue` adds `entry` and `permutation` to
`play-now`, so a selected track starts inside its context and Shuffle plays a whole order, and freezes the output window,
the smallest edit to it, the replace-queue decision and the seeded shuffle. `music-session` keeps the listener's intent
apart from what the OS did. `music-reports` gives one viewing per time a track is heard. `music-quality` freezes the
ceilings, the audio profile and the lossless claim. `music-playlists` refuses to send an edit again after an ambiguous
answer until the list has been read back, and pins the create body: `IsPublic` is always sent and false unless the viewer chose
otherwise, since the server's own default is public.

SyncPlay SYN-06 evidence records buffer waits and drift-correction seeks separately from scheduled timeline commands. Passing the portable vectors does not qualify rendered-output timing; record the source frame cadence, capture coverage, drift distribution and full measurement uncertainty for each native renderer pair.

For `sync-drift`, optional `input.appliedSeek` is the monotonic millisecond instant at which a scheduled server transport position was actually applied. Set that `lastSeek` deadline and normal rate before evaluating the row only if `input.appliedPositionChanged` is true (the default). If false, preserve the input state's previous `lastSeek` deadline while restoring normal rate; this models an aligned command for which the adapter issued no seek. This prevents Ready-triggered Unpause from erasing the two-second autonomous seek cooldown; explicit server transport remains independent.

For `sync-clock` operation `scheduled-position`, input `command`, exact decimal-string `current` and `target` describe the renderer and the already recomputed execution-time target. Expected null means apply playback/rate without a position; otherwise apply the expected exact tick position. Only Unpause within ±800000 ticks inclusive omits position. Pause/Seek and out-of-band/invalid current positions retain the target. Large signed-64 boundaries must not wrap.

The `sync-state` suite also executes `access-presentation`: unknown/loading/failed access differs from a confirmed denial, all unknown or failed permissions stay closed, and an idle denied viewer can refresh after a server policy change. Platform chooser presentation and dispatch must both consume this decision.
The future-Unpause state trace retains its new command immediately even when Playing is published before When; renderer adapters must honor the existing future-target delay cases rather than advancing an older paused Seek through the wait.

`sync-clock` operation `timeline-playing` takes command and appliedPlaying; Unpause is playing, Pause is paused, and Seek retains its applied mode across independent StateUpdate notifications. Expected is boolean. These cases complement the separate-event host deadline regression.

Operation `scheduled-playing` in `sync-clock` takes intended (retained command authority) and current phase. Output is playing only for intended=true and phase=Playing. Waiting/Paused holds output without erasing pending authority. Command acceptance uses `timeline-playing` with current playing context; after application it uses the retained applied mode, never a fresh phase reinterpretation.

A Paused barrier is distinct from Waiting: pending playing output waits in either phase without repeatedly applying position, retaining its original command authority until the barrier permits output. Host regression cases must emit the selected phase, not merely name it.

## Live TV and DVR

`live-guide.json`, `live-dvr.json` and `live-source.json` are schema-version-1 suites with the same per-case `id`,
`operation`, `input`, `expected` contract. Android's `LiveVectorsTest` and `LiveSourceVectorsTest` execute them from
`live-vectors`. Guide/DVR inputs use Jellyfin PascalCase DTO fields for programs/channels/provider defaults;
normalized operation arguments use lower camel case. `create-trace` supplies a fake viewer policy and a server
write/disconnect outcome, then checks production client outcomes and the exact number and resource of POSTs.
It must never turn an accepted-but-lost response into a duplicate recording request. No mock trace proves a real
tuner or recorder works. Apple, web and desktop owe equivalent runners and device/server evidence.

`live-presentation.json` is the same version-1 envelope, executed by Android's `LivePresentationVectorsTest`.
It fixes a shared half-hour tick/cell mapping and visual narrow-cell threshold, plus device-clock preference,
locale, timezone, DST-fold offset and compact-date examples. Each case supplies explicit clock context; ordinary
spaces normalize the locale's equivalent narrow/nonbreaking period separator. Other platforms owe native formatter
and guide implementations and this runner. Native dimensions can adapt while the time mapping remains exact.

Android settings UI checks distinguish the merged accessibility row from its rendered text. A row that replaces
its accessibility semantics can still have visible text children in Compose's unmerged test tree. Geometry checks
select that visual text, while separate native AccessibilityNodeInfo checks verify the exported checked state.
Centering permits at most one physical pixel of glyph-position rounding; row height and radio alignment remain exact.

The native settings layout suite also checks that a consequence stays inside its row's click target, multiline radio options align on their first label line at 1.3x font scale, and closing a group picker returns to the same scrolled opener. The first-line case runs against both settings and the actual player Quality menu; each platform supplies equivalent native geometry evidence.

Android font and radio geometry checks use Robolectric native graphics so measured text uses Android's native font metrics; simplified legacy paint measurements are insufficient for these layout assertions. Native device captures remain a separate acceptance check.

## SyncPlay native presentation profiles

`sync-tv-surfaces.json` has15 native TV focus, keyboard, footer and paint profiles, executed by SyncPlayTvPrimaryPaintRegressionTest, SyncPlayTvRepeatPaintAndBackRegressionTest and SyncPlayTvWholeRepeatInkRegressionTest. The last profile uses actual156dpi/960×540native pixels and protects whole Repeat ink beside a cut later Shuffle row. `sync-tv-rhythm.json` has3 native156dpi pinned-header, painted Repeat-to-Shuffle separation and setting-title hierarchy profiles, executed by SyncPlayTvRhythmRegressionTest. These are actual native render/input contracts; the core inventory validates packaging and Web lists its owed UI adapters explicitly. `sync-phone-surfaces.json` has7 native compact-window arrival, recovery and one-time-reveal profiles, executed by SyncPhoneInitialTransportRegressionTest.

`sync-phone-remote-chrome.json` has4 native phone device/account identity, contained status-first remote bar, real remote action reachability and structural group-body scroll-position profiles, executed by SyncPhoneRemoteChromeRegressionTest. The reachability profile scrolls the actual page and detaches an actually attached host; an offscreen action is not treated as missing. Bar and position-cue profiles check native paint, while core inventories packaging and Web explicitly lists its owed adapters.

`sync-player-intent-presentation.json` has12 shared-phase/action and Speed-selection cases, executed by SyncPlayerIntentPresentationVectorsTest. SyncTvPlayerIntentRegressionTest, SyncTouchPlayerIntentRegressionTest and SyncTouchSpeedContextRegressionTest independently bind them to real native controls and event dispatch. `sync-speed-intent-origin.json` has4 actual native maintenance profiles, executed by SyncAudioOutputMaintenanceRegressionTest with source ownership, standalone and temporary-rate guards.

`sync-phone-player-chrome.json` has10 native gradient, clock/seek-row, persistent-detail, input-target and group-overlay priority profiles, executed by TouchPlayerChromeRegressionTest, TouchPlayerControlsTest.liveSecondaryControlsUseTheWholeContentColumn and the actual-host geometry methods in SyncTouchPlayerIntentRegressionTest. `sync-phone-quality-cue.json` has5 real Quality context, changed-fact/lifetime/reset and priority profiles, executed by3 methods in TouchPlayerQualityContextRegressionTest. A visible finite message cannot be replaced by an invisible accessibility-only node.

Every applicable platform owes an actual native executor for these contracts. Corpus inventory and Android success do not establish other UIs, native speech delivery or SYN-06 timing.

`live-presentation` also defines minimum-distance guide focus scrolling on each axis: fully visible programmes retain their saved position, clipped programmes reveal their nearest edge, and a programme spanning the viewport stays put. Native Back tests retain the selected key and both time/channel offsets under a parent catalog focus pivot.

Live presentation additionally covers programme entry focus for existing timers and the TV programme48dp keyline (native16dp inset inside destination32dp); touch inset remains0.

Live presentation also fixes bounded TV focus paint, visible-programme reconciliation after manual time scrolling, exact-tick whole-label ruler visibility and permanent Now geometry. Live transport vectors cover surface-only pause focus, measured-default buffer normalization, native thumb/track edge agreement, unknown/expired ranges, human behind-live units and separate programme recording status. The native guide/player regressions additionally exercise real focus, scrolling and large-font button geometry.

Live recording review additionally freezes effective-change detection, read-only inspection versus edit review labels, and the busy/no-op confirmation guard. Native reference tests check warning-icon fallback, muted disabled channels, grouped receipt geometry, selected pickers, anchored destructive overflow and Quality-list scroll cues without changing ordinary playback defaults.

The 357 Live presentation cases include explicit Now focus selection by visible channel (on-air → future → latest past), the always-useful TV Now action versus touch's at-current disabled state, stable reload focus, and transparent disabled quiet controls. The three core Live suites add51 cases (408 Live cases total, including the four live-source metadata cases). Native held-fetch tests verify the screen wiring/repeat-read guard, and image tests verify the disabled-control pixels; inventory registration alone is not execution of these presentation rules on another platform.

Round 3 adds48 presentation cases for unified empty-state precedence/recovery, recording-now interval/status groups and section order, the Libraries parent on touch, shared episode labels, non-repeating relative airing time, review summaries that retain unknown defaults, and HTTP-free viewer errors. Every platform must execute these rules; Android inventory registration alone does not qualify other native UIs.

Round3 director closure adds5live-presentation cases (362presentation +51core Live TV cases): short-height ruler, concise touch once review, in-place Favorites recovery, provider-neutral empty-guide navigation and management-denied navigation. Empty actions withAllChannels preserve destination/time; Channels actually navigates. Android native checks additionally exercise available-width resize, label visibility, three-row short-height layout, identical TV date-header geometry, recording-menu rows and the real once-review caller. Other platforms owe these presentation contracts as well as their native UI proof.

`sync-phone-remote-search.json` adds3 native phone search profiles, executed by RemoteSearchPresentationRegressionTest through the actual TouchShell, attached controller host and fake gateway: helper/submit adjacency and full48dp discoverability in the first viewport; stable retained controls through an actual pending request, validation and fresh-target readiness; explicit IME Send with exactly-once and blank/invalid/unready/detached-target guards. Public status/navigation insets reproduce the native360×640dp allocation. This is Android callback/layout evidence; physical IME delivery remains a native-device obligation.

`touch-player-director-clearance-paint-edges.json` adds3 native player profiles, executed by TouchPlayerDirectorRegressionTest: grouped landscape transport clearance in adequate free space, whole seek-target backing over bright video while controls are shown, and Quality/total-clock painted-edge alignment without shrinking native targets. TouchTransportClearanceVectorsTest also executes the first profile's placementCase through the production placement function; PlayerOverlayLayoutVectorsTest retains its eight original exact-offset cases. Core inventories packaging; Web explicitly lists both new suites as owed adapters, never as passes.

`sync-tv-player-coherence.json` has6 Android-native TV profiles at actual960×540physical pixels/156dpi and font scales1/1.3. `SyncPlayTvPlayerCoherenceRegressionTest` executes localized roster snapshots0→1→2→0 without a focus or command side effect, a single action row with real D-pad reveal/return, and shared48dp chip/title/timeline/action/Skip edges with actual title ink. Core inventories this native suite; Web lists its owed UI adapter rather than counting it as executed.

`player-control-affordances.json` adds4 Android-native render profiles. `TouchPlayerSeekOrientationRegressionTest` executes actual VOD seek arrow/small10 contrast over a neutral white picture at1280×720physical/320dpi, plus inward Portrait and retained outward Landscape glyph geometry. `TvPlayerOverflowAffordanceRegressionTest` executes the real PlayerItemScreen nine-action row at960×540physical/156dpi/font1.3: visible passive overflow paint, actual D-pad progression/end/return, whole focused labels and conservative partial-label edge paint. Core inventories packaging; Web explicitly owes these native adapters. Recording gateways and neutral picture fixtures do not claim physical decoding or native-device verification.

`sync-completion.json` runs in `SyncCompletionVectorsTest`: 25 natural-end cases distinguish Repeat Off terminal departure, authoritative continuation, Repeat One restart and Repeat All wrapping, with snapshot/renderer/unpaused/empty/index/unknown-mode fences. Android host and native adapter tests additionally own actual playlist identity, callback scope, reporting and local cleanup. Explicit Next is a separate group request. Web and Apple owe the native completion adapters and this policy; desktop executes the shared Kotlin cases but still owes native completion integration.

`sync-completion-reporting.json` adds six native video adapter cases: the current terminal decision completes Stopped before Played, leaves once and exits without local continuation; an obsolete decision retains the current membership and output without reporting or navigation. Current and obsolete decisions also exercise earlier Repeat Off and Repeat One: only a current decision requests NextItem or SetPlaylistItem, with no local completion or optimistic advance. Android executes them through the actual SyncPlaybackBinding and PlaybackSession in TouchPlaybackHostTest. Other platforms owe their real completion/session adapter execution; corpus registration is not a native pass.

`search-presentation.json` (suite `search-presentation`) runs through `SearchPresentationVectorsTest` from `grid-vectors`. Operations `search-duplicate-ids` and `search-library-name` take Jellyfin MediaItem DTO arrays and return, respectively, sorted ambiguous IDs or the resolved library string/null. It protects the CAT-14 duplicate-title rule and refuses guessed folder names. Other native ports must implement the same contract.

`title-lists.json` (suite `title-lists`) runs through `TitleListsVectorsTest`: which episode a season page's buttons act on, Next up beside Play and beside Continue watching, a collection's rows, and the order, place, count and length of a list that plays (CAT-06a, CAT-06b, BROWSE-06, BROWSE-12). Web and Apple owe it; desktop runs it with the core.
