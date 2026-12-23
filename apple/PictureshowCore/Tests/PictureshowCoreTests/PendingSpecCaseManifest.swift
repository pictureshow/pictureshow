// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Explicit exclusions: what only Android can measure, and what Apple's platforms leave no room for. A new vector must be reviewed before the gate passes.
enum PendingSpecCaseManifest {
    struct Suite {
        let count: Int
        let reason: String
    }

    private static let exclusions: [(id: String, contract: String, reason: String)] = {
        let rows = """
        live-presentation.review-surface-normal|live-presentation/tv-review-surface|Measures Android TV review text alignment and rendered focus contrast.
        live-presentation.review-surface-large|live-presentation/tv-review-surface|Measures Android TV review text alignment and rendered focus contrast.
        live-presentation.review-surface-wrapped|live-presentation/tv-review-surface|Measures Android TV review text alignment and rendered focus contrast.
        playback-settings-layout.subtitle-landscape-360-font1.3|playback-settings-layout/settings-first-row-visible|Checks visible Compose dialog rows, preview centering and dialog count.
        playback-settings-layout.choice-consequence-target|playback-settings-layout/settings-choice-target|Measures Compose choice hit rectangles and consequence text bounds.
        playback-settings-layout.radio-first-line-font1.3|playback-settings-layout/settings-radio-first-line|Measures the Android radio control against rendered text baselines.
        playback-settings-layout.choice-returns-to-scrolled-opener|playback-settings-layout/settings-choice-scroll-return|Checks Compose scroll restoration and focus on the opening control.
        playback-settings-layout.allocated-portrait-supersedes-stale-window-hint|playback-settings-layout/settings-allocated-viewport-wins|Measures Compose reflow after Android changes the allocated viewport.
        playback-settings-layout.player-quality-landscape-overflow-font1.3|playback-settings-layout/player-quality-short-window-overflow|Checks Android dialog overflow, scroll and reachable controls in a short window.
        vod-seeks-white-large-font|player-control-affordances/case|Samples seek control paint over white video in the Android player.
        landscape-portrait-upright-phone|player-control-affordances/case|Measures orientation control geometry in the Android activity and its native insets.
        portrait-landscape-sideways-phone|player-control-affordances/case|Measures orientation control geometry in the Android activity and its native insets.
        tv-action-overflow-large-font|player-control-affordances/case|Measures painted overflow cues and focus on the Android TV action row.
        phone-empty-one-person|sync-group-social-summary-and-picker-role/case|Measures the Android panel on arrival, including footer clearance and native scrolling.
        phone-empty-two-people-large-font|sync-group-social-summary-and-picker-role/case|Measures the Android panel on arrival, including footer clearance and native scrolling.
        phone-empty-count-snapshot-lifecycle|sync-group-social-summary-and-picker-role/case|Measures the Android panel on arrival, including footer clearance and native scrolling.
        tv-joined-name-count-first-baseline-font10|sync-group-social-summary-and-picker-role/case|Requires Android TV font baselines within one physical pixel at 156 dpi.
        tv-joined-name-count-first-baseline-font13|sync-group-social-summary-and-picker-role/case|Requires Android TV font baselines within one physical pixel at 156 dpi.
        phone-joined-shared-playback-scope-font10|sync-group-social-summary-and-picker-role/case|Measures the Android panel on arrival, including footer clearance and native scrolling.
        phone-joined-shared-playback-scope-font13|sync-group-social-summary-and-picker-role/case|Measures the Android panel on arrival, including footer clearance and native scrolling.
        scrim-transparent-upper-edge|sync-phone-player-chrome/case|Samples the Android player scrim at physical pixel positions.
        scrim-opacity-ramp|sync-phone-player-chrome/case|Samples the Android player scrim at physical pixel positions.
        seek-time-row-font-1-0|sync-phone-player-chrome/case|Requires native Android seek-row baseline and pixel alignment.
        quality-detail-context-font-1-0|sync-phone-player-chrome/case|Counts persistent Compose notice nodes in the rendered Android player.
        targets-font-1-0|sync-phone-player-chrome/case|Measures Android tagged controls and touch hit bounds.
        seek-time-row-font-1-3|sync-phone-player-chrome/case|Requires native Android seek-row baseline and pixel alignment.
        quality-detail-context-font-1-3|sync-phone-player-chrome/case|Counts persistent Compose notice nodes in the rendered Android player.
        targets-font-1-3|sync-phone-player-chrome/case|Measures Android tagged controls and touch hit bounds.
        grouped-centered-transport-blockers-font-1-3|sync-phone-player-chrome/case|Measures Android overlay clearance against rendered controls, system insets and title ink.
        live-secondary-header-alignment|sync-phone-player-chrome/case|Measures Android overlay clearance against rendered controls, system insets and title ink.
        quality-detail-reachable|sync-phone-quality-cue/case|Requires scrolling the native Android quality dialog to the Auto detail and dismissing it.
        remote-contained-status-first-bar|sync-phone-remote-chrome/case|Measures the Android status bar, icon pixels and divider coverage.
        remote-exit-actions-scroll-reachable|sync-phone-remote-chrome/case|Checks reachable exit hit areas after scrolling the Android remote.
        group-body-structural-scroll-position|sync-phone-remote-chrome/case|Samples native Android scroll-thumb pixels against the panel background.
        remote-search-submit-adjacency-and-first-viewport|sync-phone-remote-search/case|Measures helper and submit bounds in the first Android viewport.
        compact-native-font1|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        compact-native-font13|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        speed-reason-at-point-of-use|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        compact-shorter-window-no-notice-font1|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        compact-shorter-window-no-notice-font13|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        compact-initial-reveal-defers-actionable-recovery|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        compact-initial-reveal-does-not-repeat-for-same-group|sync-phone-surfaces/case|Requires Android compact-window sizing, physical scroll offsets or rendered text placement.
        create-quiet-rest-focus-font10|sync-tv-attention/case|Compares Android Material color tokens and measured focus fill contrast.
        create-quiet-rest-focus-font13|sync-tv-attention/case|Compares Android Material color tokens and measured focus fill contrast.
        create-heading-privacy-before-editor|sync-tv-attention/case|Measures native Android heading gaps, reading order and initial focus.
        joined-shared-personal-is-group-context|sync-tv-attention/case|Measures native Android heading gaps, reading order and initial focus.
        tv-actions-one-row-font-one|sync-tv-player-coherence/case|Measures Android TV action geometry, target sizes and painted title edges.
        tv-actions-one-row-large-font|sync-tv-player-coherence/case|Measures Android TV action geometry, target sizes and painted title edges.
        tv-safe-edges-font-one|sync-tv-player-coherence/case|Measures Android TV action geometry, target sizes and painted title edges.
        tv-safe-edges-large-font|sync-tv-player-coherence/case|Measures Android TV action geometry, target sizes and painted title edges.
        pinned-preview-rule-separation-native-156dpi|sync-tv-rhythm/case|Requires Android TV typography tokens or pixel spacing at 156 dpi.
        repeat-next-setting-painted-separation-native-156dpi|sync-tv-rhythm/case|Requires Android TV typography tokens or pixel spacing at 156 dpi.
        repeat-setting-title-hierarchy-native-156dpi|sync-tv-rhythm/case|Requires Android TV typography tokens or pixel spacing at 156 dpi.
        forward-discovery-font10|sync-tv-structure-discovery/case|Requires Compose scroll indicators, footer paint or reveal after native scrolling.
        forward-discovery-font13|sync-tv-structure-discovery/case|Requires Compose scroll indicators, footer paint or reveal after native scrolling.
        create-privacy-to-floating-label-font10|sync-tv-structure-discovery/case|Measures the gap to the floating label of the Android name field.
        create-privacy-to-floating-label-font13|sync-tv-structure-discovery/case|Measures the gap to the floating label of the Android name field.
        phone640-discovery-font10|sync-tv-structure-discovery/case|Requires Compose scroll indicators, footer paint or reveal after native scrolling.
        phone640-discovery-font13|sync-tv-structure-discovery/case|Requires Compose scroll indicators, footer paint or reveal after native scrolling.
        phone800-discovery-font13|sync-tv-structure-discovery/case|Requires Compose scroll indicators, footer paint or reveal after native scrolling.
        create-visible-focus-default|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        create-visible-focus-alternate|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        create-footer-during-edit|sync-tv-surfaces/case|Checks the Android IME transition and rendered footer divider.
        create-footer-after-platform-dismissal|sync-tv-surfaces/case|Checks the Android IME transition and rendered footer divider.
        whole-row-full-ink-font-1-0|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        whole-row-full-ink-font-1-3|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        empty-status-clearance|sync-tv-surfaces/case|Asserts Android Material typography or measured empty-state spacing.
        empty-status-hierarchy|sync-tv-surfaces/case|Asserts Android Material typography or measured empty-state spacing.
        cut-row-full-mask-font-1-0|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        cut-row-full-mask-font-1-3|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        repeat-stable-paint-font-1-0|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        repeat-stable-paint-font-1-3|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        back-after-zero-inset-ime-dismissal|sync-tv-surfaces/case|Exercises Android zero-inset IME and Back dispatch. tvOS uses its own keyboard.
        back-with-zero-inset-ime-visible|sync-tv-surfaces/case|Exercises Android zero-inset IME and Back dispatch. tvOS uses its own keyboard.
        whole-repeat-full-ink-native-156dpi|sync-tv-surfaces/case|Samples Android TV focus, fade, text ink or repeat-control paint at native resolution.
        joined-landscape-free-band-clearance|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        bright-video-whole-seek-target-backing-and-hidden-release|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        quality-and-total-clock-painted-right-edge|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-skip-intro-portrait-normal|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-next-episode-portrait-normal|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-skip-intro-portrait-large-font|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-next-episode-portrait-large-font|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-skip-intro-landscape-guard|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-next-episode-landscape-guard|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-skip-intro-landscape-rtl|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-next-episode-landscape-rtl|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        group-chip-next-episode-portrait-large-font-rtl|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        conversion-notice-reserved-action-band|touch-player-director-clearance-paint-edges/case|Measures native Android player pixels or bounds against rendered video and overlays.
        title-lists.season-page.first-unwatched|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.the-one-rested-on|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.keeps-the-one-just-marked|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.all-watched|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.missing-episode|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.shown-from-another-season|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.nothing-to-play|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.not-a-season|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.series-next-up.leaves-out-plays-episode|title-lists/series-next-up|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.series-next-up.only-plays-episode|title-lists/series-next-up|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.series-next-up.nothing-plays|title-lists/series-next-up|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.next-up.leaves-out-shows-in-progress|title-lists/next-up-beside-resume|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.next-up.leaves-out-another-episode-of-that-show|title-lists/next-up-beside-resume|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.next-up.a-film-in-progress-changes-nothing|title-lists/next-up-beside-resume|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.next-up.keeps-a-later-started-episode|title-lists/next-up-beside-resume|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.collection.rows-by-kind-in-own-order|title-lists/collection-rows|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.collection.one-kind|title-lists/collection-rows|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.collection.empty|title-lists/collection-rows|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.queue.in-order|title-lists/list-queue|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.queue.from-a-row|title-lists/list-queue|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.queue.from-a-row-that-cannot-play|title-lists/list-queue|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.queue.nothing-plays|title-lists/list-queue|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.place.first|title-lists/list-place|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.place.moves-on|title-lists/list-place|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.place.a-title-listed-twice|title-lists/list-place|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.place.a-title-from-elsewhere|title-lists/list-place|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.place.never-back|title-lists/list-place|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.count.one-kind|title-lists/list-count|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.count.single|title-lists/list-count|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.count.mixed|title-lists/list-count|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.count.more-than-is-loaded|title-lists/list-count|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.length.hours-and-minutes|title-lists/list-length|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.length.under-an-hour|title-lists/list-length|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.length.long-lists-in-hours|title-lists/list-length|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.length.unknown|title-lists/list-length|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.where-the-show-goes-on|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.rested-on-beats-next-up|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.next-up-in-another-season|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.started-before-first-unwatched|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        title-lists.season-page.next-up-without-a-file|title-lists/season-page-episode|The season page's buttons, playlist and collection pages (CAT-06b, BROWSE-06, BROWSE-12): Apple port owed.
        card-badge.collection-shows-its-titles|browse-cards/card-badge|A collection's card says how many titles its page lists (BROWSE-12): Apple port owed.
        facts-dolby-vision-outside-its-rules-names-the-picture-under-it|detail-facts/detail-media-facts|Dolby Vision outside its rules is named by the picture under it: Apple port owed.
        player-strip-episode|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        player-strip-episode-in-a-group|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        player-strip-episode-in-a-playlist|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        player-strip-film|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        player-strip-one-chapter|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        player-strip-episode-without-season|detail-family/player-strip|The pictures Down opens in the player (PLAY-67): Apple port owed.
        put-away-show-stays-out-with-its-next-episode|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        put-away-show-takes-its-older-started-episode-with-it|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        put-away-show-is-back-once-watched-again|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        put-away-show-is-back-while-an-episode-is-started-again|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        put-away-show-without-a-date-stays-out|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        put-away-show-leaves-a-separate-next-up-too|home-browse/home-rows-captioned|Remove from Continue watching (HOME-32): Apple port owed.
        watching-removal-film-only-loses-its-place|home-browse/watching-removal|Remove from Continue watching (HOME-32): Apple port owed.
        watching-removal-episode-takes-its-show-along|home-browse/watching-removal|Remove from Continue watching (HOME-32): Apple port owed.
        watching-removal-dates-the-show-by-its-newest-episode|home-browse/watching-removal|Remove from Continue watching (HOME-32): Apple port owed.
        watching-removal-next-episode-writes-no-place|home-browse/watching-removal|Remove from Continue watching (HOME-32): Apple port owed.
        watching-removal-show-without-a-date|home-browse/watching-removal|Remove from Continue watching (HOME-32): Apple port owed.
        home-card-caption-film-in-continue-watching|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-film-in-a-resume-row|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-film-in-a-librarys-row|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-video-in-continue-watching|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-film-in-another-row|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-film-not-started|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-film-of-unknown-length|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-episode-keeps-its-code|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        home-card-caption-own-caption-wins|home-browse/home-card-caption|The line under a started film's card on Home: Apple port owed.
        viewer-settings.louder.off|viewer-settings/louder-sample|AVPlayer gives an app no way to raise the sound of a stream, so Apple has no Stereo volume setting to run this for.
        viewer-settings.louder.plain-gain|viewer-settings/louder-sample|AVPlayer gives an app no way to raise the sound of a stream, so Apple has no Stereo volume setting to run this for.
        viewer-settings.louder.never-clips|viewer-settings/louder-sample|AVPlayer gives an app no way to raise the sound of a stream, so Apple has no Stereo volume setting to run this for.
        viewer-settings.louder.bends-before-full-scale|viewer-settings/louder-sample|AVPlayer gives an app no way to raise the sound of a stream, so Apple has no Stereo volume setting to run this for.
        viewer-settings.discovered-server.named-keeps-its-address|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        viewer-settings.discovered-server.a-container-id-is-its-address|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        viewer-settings.discovered-server.an-ip-address-drops-the-port|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        viewer-settings.discovered-server.two-unnamed-at-one-host-keep-their-ports|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        viewer-settings.discovered-server.a-blank-name-is-its-address|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        viewer-settings.discovered-server.a-word-of-hex-letters-stays-a-name|viewer-settings/discovered-server-label|Finding servers on the network needs a permission Apple grants per app, so the Apple apps list none and have nothing to name.
        """
        return rows.split(separator: "\n").map { row in
            let fields = row.split(separator: "|", maxSplits: 2).map(String.init)
            return (fields[0], fields[1], fields[2])
        }
    }()

    static let contracts = Dictionary(uniqueKeysWithValues: exclusions.map { ($0.id, $0.contract) })
    static let reasonsByID = Dictionary(uniqueKeysWithValues: exclusions.map { ($0.id, $0.reason) })
    static let suites = Dictionary(grouping: exclusions) { String($0.contract.prefix { $0 != "/" }) }
        .mapValues { cases in
            Suite(count: cases.count, reason: Set(cases.map(\.reason)).sorted().joined(separator: " "))
        }
    static let reasons = suites.mapValues(\.reason)

    /// Every shared case as `id → suite/operation` (live-source cases are `observed-window`, cases without an operation
    /// are `case`), read from spec/vectors.
    static let vectorContracts: [String: String] = {
        let vectors = RemoteVectorRunner.specRoot().appendingPathComponent("vectors")
        var contracts: [String: String] = [:]
        let files = (FileManager.default.enumerator(at: vectors, includingPropertiesForKeys: nil)?.compactMap { $0 as? URL } ?? [])
            .filter { $0.pathExtension == "json" }.sorted { $0.path < $1.path }
        for file in files {
            guard let data = try? Data(contentsOf: file), let document = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                  let suite = document["suite"] as? String, let cases = document["cases"] as? [[String: Any]] else { continue }
            for vector in cases {
                guard let id = vector["id"] as? String, contracts[id] == nil else { continue }
                contracts[id] = suite + "/" + (suite == "live-source" ? "observed-window" : (vector["operation"] as? String ?? "case"))
            }
        }
        return contracts
    }()

    static func validate(id: String, suite: String, operation: String) throws {
        guard contracts[id] == suite + "/" + operation else {
            throw NSError(domain: "Unknown pending vector ID or mismatched operation: \(id)", code: 1)
        }
    }

    static func validateEnvelope(_ vector: [String: Any], suite: String) throws {
        if suite == "live-source" {
            guard vector["operation"] == nil, vector["input"] == nil, vector["state"] == nil, vector["steps"] == nil,
                  vector["window"] is [String: Any], vector["positionMs"] is NSNumber,
                  vector["pausedAbsoluteMs"] is NSNumber || vector["pausedAbsoluteMs"] is NSNull,
                  vector["expected"] is [String: Any] else {
                throw NSError(domain: "Malformed pending observed live-window vector", code: 1)
            }
        } else if suite.hasPrefix("offline-") || ["cast-capability", "cast-session", "cast-handoff", "cast-queue"].contains(suite) {
            let permitsNoRecord = suite == "offline-outbox" && (vector["operation"] as? String) == "outbox"
            guard vector["state"] is [String: Any] || (permitsNoRecord && vector["state"] is NSNull),
                  let steps = vector["steps"] as? [[String: Any]], !steps.isEmpty,
                  vector["input"] == nil, vector["expected"] == nil else {
                throw NSError(domain: "Malformed pending trace vector", code: 1)
            }
            for step in steps {
                guard step["event"] is [String: Any], let expected = step["expected"] as? [String: Any], !expected.isEmpty else {
                    throw NSError(domain: "Malformed pending trace vector step", code: 1)
                }
            }
        } else {
            guard vector["input"] is [String: Any], vector["expected"] != nil,
                  vector["state"] == nil, vector["steps"] == nil else {
                throw NSError(domain: "Malformed pending policy or layout vector", code: 1)
            }
        }
    }
}
