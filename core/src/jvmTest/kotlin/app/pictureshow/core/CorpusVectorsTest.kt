/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Reject unregistered contracts; native presentation contracts name their Android executor explicitly.
 * This inventory validates packaging and envelopes. Each registered runner separately executes its rules.
 */
class CorpusVectorsTest {
    @Test fun everyJsonContractHasAnExecutor() {
        val groups = mapOf(
            "parity-vectors" to
                setOf(
                    "application",
                    "account-sign-out",
                    "catalog",
                    "catalog-return",
                    "discovery",
                    "compatibility",
                    "native-regressions",
                    "negotiation",
                    "network",
                    "playback-information",
                    "playback-formats",
                    "playback",
                    "profiles",
                    "frame-rate-match",
                    "picture-band",
                    "playback-engine",
                    // Hdr10BaseVectorsTest executes PLAY-68.
                    "hdr10-base",
                    "playback-settings-layout",
                    "playback-settings",
                    "playback-start",
                    // WhoAnswersVectorsTest executes AUTH-25.
                    "who-answers",
                    "surprise-me",
                    "player-quality",
                    "quality-auto-floor",
                    "playback-info-reasons",
                    "settings-presentation",
                    "recovery",
                    // SubtitleDownloadVectorsTest executes SUB-DL-01..04.
                    "subtitle-download",
                    // SubtitleTimingVectorsTest executes PLAY-11's timing rules.
                    "subtitle-timing",
                    // SeerrVectorsTest executes the Seerr request rules.
                    "seerr",
                    // JoinExchangeVectorsTest executes JOIN-04, how a new device proves a code or a QR.
                    "join-exchange",
                    // HomeHeroVectorsTest executes HOME-20..23.
                    "home-hero",
                    // HeroSwitchVectorsTest executes HOME-29, a hero that changes as one unit.
                    "hero-switch",
                    "whole-picture",
                    // ShellVectorsTest executes SHELL-01 server display names.
                    "shell",
                    // DetailActionsVectorsTest executes CAT-05/06 TV detail action order.
                    "detail-actions",
                    // SeekPreviewsVectorsTest executes SET-24 seek previews for server admins.
                    "seek-previews",
                    // DetailFactsVectorsTest executes CAT-05a/05b Detail file facts and Resume progress.
                    "detail-facts",
                    // DetailFamilyVectorsTest executes the Detail family suite (series years, person facts, trailers, chapters).
                    "detail-family",
                    // TrackListsVectorsTest executes PLAY-08/PLAY-32 uniform track labels and ordering.
                    "track-lists",
                    // PlayerFinishVectorsTest executes PLAY-34 sleep timer and PLAY-35 dialogue boost rules.
                    "player-finish",
                    // PersonalDiscoveryVectorsTest executes HOME-15 personal discovery, search suggestions and music rows.
                    "personal-discovery",
                    // PlayChoiceVectorsTest executes PLAY-65.
                    "play-choice",
                    // ViewerSettingsVectorsTest executes SET-25 and after.
                    "viewer-settings",
                    // TitleListsVectorsTest executes season page, playlist and collection rules.
                    "title-lists",
                    // ServerHeadersVectorsTest executes AUTH-21 custom HTTP headers per server.
                    "server-headers"
                ),
            "control-vectors" to
                setOf(
                    "cast-capability",
                    "cast-handoff",
                    "cast-session",
                    "cast-queue",
                    "music-browse",
                    "music-catalog",
                    "music-lyrics",
                    "music-offline",
                    "music-photo",
                    "music-playlists",
                    "music-quality",
                    "music-queue",
                    "music-reports",
                    "music-session",
                    "playback-mode",
                    "queue-edit",
                    "queue-order",
                    "session-command",
                    "session-owner"
                ),
            "offline-vectors" to
                setOf(
                    "offline-budget",
                    "offline-detail-source",
                    "offline-fmp4",
                    "offline-job",
                    "offline-manifest",
                    "offline-next",
                    "offline-outbox",
                    "offline-plan",
                    "offline-reconnect",
                    "offline-resume"
                ),
            "remote-vectors" to setOf("remote-queue", "remote-receive", "remote-reconnect", "remote-targets", "remote-wire"),
            // Core policies run in SyncProtocol/Timing/SourceVectorsTest. Native adapter contracts
            // run in app's SyncPlayHost, RemoteTargetHost, PlaybackSpeed, Controls and SeekFeedback tests.
            "sync-vectors" to
                setOf(
                    "sync-application",
                    "sync-clock",
                    "sync-presentation",
                    // Actual SyncDeparture/LocalDisplay/ChipNameVectorsTest executors.
                    "sync-departure",
                    // SyncStayVectorsTest executes the SYN-08 stay-in-group policy.
                    "sync-stay",
                    "sync-local-display",
                    "sync-chip-name",
                    // Actual Android SyncPlayHostTest scope/identity traces.
                    "sync-route-consent",
                    // Android native render/input tests execute TV and phone surface profiles.
                    "sync-tv-surfaces",
                    // SyncPlayTvRhythmRegressionTest executes native header and setting rhythm.
                    "sync-tv-rhythm",
                    "sync-tv-player-coherence",
                    "sync-tv-attention",
                    "sync-tv-structure-discovery",
                    "sync-group-social-summary-and-picker-role",
                    "sync-phone-surfaces",
                    "sync-phone-player-chrome",
                    "sync-phone-quality-cue",
                    // SyncPhoneRemoteChromeRegressionTest executes native identity, chrome and scroll reachability.
                    "sync-phone-remote-chrome",
                    // RemoteSearchPresentationRegressionTest executes native search layout and deliberate submission.
                    "sync-phone-remote-search",
                    "sync-player-intent-presentation",
                    "sync-speed-intent-origin",
                    "sync-drift",
                    "sync-membership-registration",
                    // SyncPlayHostTest executes create-with-item queueing through the Android host.
                    "sync-create-queue",
                    "sync-queue",
                    "sync-completion",
                    "sync-completion-reporting",
                    "sync-rate-presentation",
                    "sync-socket-readiness",
                    "sync-source",
                    "sync-state"
                ),
            "grid-vectors" to setOf("grid-navigation", "home-browse", "search-presentation", "browse-cards"),
            "live-vectors" to setOf("live-guide", "live-dvr", "live-source"),
            "android-native-vectors" to
                setOf(
                    "live-presentation",
                    "player-overlay-layout",
                    // TouchPlayerDirectorRegressionTest and TouchTransportClearanceVectorsTest.
                    "touch-player-director-clearance-paint-edges",
                    // TouchPlayerSeekOrientationRegressionTest and TvPlayerOverflowAffordanceRegressionTest.
                    "player-control-affordances"
                )
        )
        fun directory(name: String) = File(requireNotNull(javaClass.classLoader.getResource(name)) { "Missing packaged $name" }.toURI())
        val inventory = directory("vector-inventory").listFiles()!!.filter {
            it.extension == "json"
        }.associateBy { it.nameWithoutExtension }
        assertEquals(groups.values.flatten().toSet(), inventory.keys, "A new contract needs a registered executor")
        groups.forEach { (resource, names) ->
            assertEquals(
                names,
                directory(resource).listFiles()!!.filter {
                    it.extension == "json"
                }.map { it.nameWithoutExtension }.toSet(),
                resource
            )
            names.forEach { name ->
                val source = inventory.getValue(name).readText()
                assertEquals(source, File(directory(resource), "$name.json").readText(), "Stale resource $name")
                val envelope = Json.parseToJsonElement(source).jsonObject
                assertEquals("1", envelope.getValue("schemaVersion").jsonPrimitive.content, "Schema version $name")
                assertTrue(envelope.getValue("suite").jsonPrimitive.content.isNotBlank(), "Missing suite $name")
                val cases = envelope.getValue("cases").jsonArray
                assertTrue(cases.isNotEmpty(), "Empty contract $name")
                val ids = cases.map { it.jsonObject.getValue("id").jsonPrimitive.content }
                assertEquals(ids.size, ids.toSet().size, "Duplicate ids in $name")
            }
        }
    }
}
