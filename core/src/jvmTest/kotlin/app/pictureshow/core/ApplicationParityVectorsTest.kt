/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.PlaybackPreferences
import app.pictureshow.core.playback.StreamDefaults
import app.pictureshow.core.playback.captionSubtitleIndex
import app.pictureshow.core.playback.captionSubtitleLanguage
import app.pictureshow.core.playback.completedPlaybackPosition
import app.pictureshow.core.playback.playbackEndPosition
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** All expectations are committed JSON, shared unchanged with the Apple and web implementations. */
class ApplicationParityVectorsTest {
    @Test
    fun applicationVectors() = runTest {
        val text = assertNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/application.json"))
            .bufferedReader().use { it.readText() }
        val suite = Json.parseToJsonElement(text).jsonObject
        assertEquals(1, suite.getValue("schemaVersion").jsonPrimitive.intOrNull)
        assertEquals("application", suite.getValue("suite").jsonPrimitive.content)
        val cases = suite.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        assertEquals(cases.size, cases.map { it.jsonObject.getValue("id") }.toSet().size, "Duplicate vector IDs")
        val failures = mutableListOf<String>()
        for (entry in cases) {
            val vector = entry.jsonObject
            val id = vector.getValue("id").jsonPrimitive.content
            try {
                val input = vector.getValue("input").jsonObject
                val actual = when (val operation = vector.getValue("operation").jsonPrimitive.content) {
                    "catalog-announcement" -> JsonPrimitive(catalogAnnouncement(Json.decodeFromJsonElement(input.getValue("item"))))
                    "runtime-label" -> JsonPrimitive(runtimeLabel(input.getValue("ticks").jsonPrimitive.long))
                    "catalog-placeholder-kind" -> catalogPlaceholderKind(Json.decodeFromJsonElement(input.getValue("item")))
                        ?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull
                    "media-badges" -> JsonArray(
                        mediaBadges(
                            input.getValue("source").takeUnless { it is JsonNull }?.let {
                                app.pictureshow.core.playback.PlaybackJson.decodeFromJsonElement<
                                    app.pictureshow.core.playback.MediaSourceInfo
                                    >(it)
                            }
                        ).map(::JsonPrimitive)
                    )
                    "controls-restore-last-action" -> JsonPrimitive(
                        app.pictureshow.core.playback.restoresLastAction(
                            input.getValue("hiddenAtMs").jsonPrimitive.content.toLongOrNull(),
                            input.getValue("nowMs").jsonPrimitive.content.toLong()
                        )
                    )
                    "held-seek-step" -> JsonPrimitive(
                        app.pictureshow.core.playback.SeekSteps.heldStepMs(
                            input.getValue("heldMs").jsonPrimitive.long,
                            input.getValue("durationMs").jsonPrimitive.long
                        )
                    )
                    "held-seek-repeat" -> JsonPrimitive(
                        app.pictureshow.core.playback.SeekSteps.allowRepeat(
                            input.getValue("repeatCount").jsonPrimitive.int,
                            input["lastStepAtMs"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.longOrNull,
                            input.getValue("eventTimeMs").jsonPrimitive.long
                        )
                    )
                    "tv-player-back" -> JsonPrimitive(
                        app.pictureshow.core.playback.tvPlayerBackAction(
                            input.getValue("controlsVisible").jsonPrimitive.boolean
                        ).name
                    )
                    "tv-player-back-gate" -> {
                        val gate = app.pictureshow.core.playback.BackPressGate()
                        JsonArray(
                            input.getValue("events").jsonArray.map { step ->
                                val o = step.jsonObject
                                JsonPrimitive(
                                    gate.admit(
                                        app.pictureshow.core.playback.BackPressPath.valueOf(o.getValue("path").jsonPrimitive.content),
                                        o.getValue("nowMs").jsonPrimitive.long
                                    )
                                )
                            }
                        )
                    }
                    "next-episode-will-auto-advance" -> JsonPrimitive(
                        nextEpisodeWillAutoAdvance(
                            input.getValue("countdownSeconds").jsonPrimitive.int,
                            input.getValue("syncParticipating").jsonPrimitive.boolean,
                            input.getValue("accessible").jsonPrimitive.boolean,
                            input.getValue("foreground").jsonPrimitive.boolean,
                            input.getValue("pauseLatched").jsonPrimitive.boolean,
                            input.getValue("deferred").jsonPrimitive.boolean
                        )
                    )
                    "next-episode-countdown-progress" -> JsonPrimitive(
                        nextEpisodeCountdownProgress(
                            input.getValue("remainingMs").jsonPrimitive.long,
                            input.getValue("totalMs").jsonPrimitive.long
                        ).toDouble()
                    )
                    "touch-player-back" -> JsonPrimitive(
                        app.pictureshow.core.playback.touchPlayerBack(
                            input.getValue("sheetOpen").jsonPrimitive.boolean,
                            input.getValue("menuOpen").jsonPrimitive.boolean
                        )
                    )
                    "touch-pip-allowed" -> JsonPrimitive(
                        app.pictureshow.core.playback.pictureInPictureAllowed(
                            app.pictureshow.core.playback.PictureInPictureState(
                                tvInterface = input.getValue("tvInterface").jsonPrimitive.boolean,
                                deviceSupports = input.getValue("deviceSupports").jsonPrimitive.boolean,
                                hasVideo = input.getValue("hasVideo").jsonPrimitive.boolean,
                                error = input.getValue("error").jsonPrimitive.boolean,
                                switching = input.getValue("switching").jsonPrimitive.boolean,
                                exiting = input.getValue("exiting").jsonPrimitive.boolean,
                                atEnd = input.getValue("atEnd").jsonPrimitive.boolean,
                                handedOff = input.getValue("handedOff").jsonPrimitive.boolean
                            )
                        )
                    )
                    "touch-pip-actions" -> JsonArray(
                        app.pictureshow.core.playback.pictureInPictureActions(
                            input.getValue("primary").jsonPrimitive.contentOrNull,
                            input.getValue("canSeekBack").jsonPrimitive.boolean,
                            input.getValue("canSeekForward").jsonPrimitive.boolean
                        ).map { JsonObject(mapOf("action" to JsonPrimitive(it.action), "enabled" to JsonPrimitive(it.enabled))) }
                    )
                    "touch-pip-aspect" -> app.pictureshow.core.playback.pictureInPictureAspect(
                        input.getValue("width").jsonPrimitive.int,
                        input.getValue("height").jsonPrimitive.int,
                        input.getValue("pixelRatio").jsonPrimitive.double
                    ).let { JsonArray(listOf(JsonPrimitive(it.first), JsonPrimitive(it.second))) }
                    "quick-connect-code" -> input.getValue("input").jsonPrimitive.content.let { code ->
                        JsonObject(
                            mapOf(
                                "normalized" to JsonPrimitive(normalizeQuickConnectCode(code)),
                                "valid" to JsonPrimitive(validQuickConnectCode(code))
                            )
                        )
                    }
                    "profile-pin-valid" -> JsonPrimitive(validProfilePin(input.getValue("pin").jsonPrimitive.content))
                    "profile-pin-needed" -> JsonPrimitive(
                        profilePinNeeded(
                            if (input.getValue("hasPin").jsonPrimitive.boolean) {
                                ProfileLock("hash", askOnStart = input.getValue("askOnStart").jsonPrimitive.boolean)
                            } else {
                                null
                            },
                            ProfileUnlockReason.valueOf(input.getValue("reason").jsonPrimitive.content),
                            input.getValue("unlocked").jsonPrimitive.boolean
                        )
                    )
                    "profile-pin-attempt" -> {
                        val now = input.getValue("now").jsonPrimitive.long
                        val next = profilePinAttempt(
                            ProfileLock(
                                "hash",
                                failures = input.getValue("failures").jsonPrimitive.int,
                                failedAt = input.getValue("failedAt").jsonPrimitive.long
                            ),
                            now,
                            input.getValue("correct").jsonPrimitive.boolean
                        )
                        val lockedOut = profilePinLockedOut(next)
                        JsonObject(
                            mapOf(
                                "failures" to JsonPrimitive(next.failures),
                                "failedAt" to JsonPrimitive(next.failedAt),
                                "cooldownMs" to if (lockedOut) JsonNull else JsonPrimitive(profilePinCooldown(next, now)),
                                "lockedOut" to JsonPrimitive(lockedOut)
                            )
                        )
                    }
                    "profile-pin-relock" -> JsonPrimitive(
                        profilePinRelock(
                            input.getValue("backgroundedAt").jsonPrimitive.longOrNull,
                            input.getValue("now").jsonPrimitive.long
                        )
                    )
                    "profile-pin-change" -> JsonPrimitive(
                        profilePinChangeAllowed(
                            if (input.getValue("hasPin").jsonPrimitive.boolean) ProfileLock("hash") else null,
                            input.getValue("pinConfirmed").jsonPrimitive.boolean,
                            input.getValue("passwordProven").jsonPrimitive.boolean
                        )
                    )
                    "profile-pin-away" -> JsonPrimitive(
                        profilePinAwayRuns(
                            input.getValue("sceneVisible").jsonPrimitive.boolean,
                            input.getValue("pictureInPicture").jsonPrimitive.boolean,
                            input.getValue("playing").jsonPrimitive.boolean
                        )
                    )
                    "profile-pin-proof" -> JsonPrimitive(
                        profilePinProofKept(ProfilePinProofEvent.valueOf(input.getValue("event").jsonPrimitive.content))
                    )
                    "access-refusal" -> JsonPrimitive(accessRefusal(input.getValue("signIn").jsonPrimitive.boolean).message)
                    "sync-group-list" -> app.pictureshow.core.sync.syncGroupList(
                        input.getValue("accessAllowed").jsonPrimitive.boolean,
                        input.getValue("policy").jsonPrimitive.content,
                        input.getValue("busy").jsonPrimitive.boolean,
                        input.getValue("failed").jsonPrimitive.boolean,
                        input.getValue("count").jsonPrimitive.int
                    ).let { JsonObject(mapOf("state" to JsonPrimitive(it.state.name), "canCreate" to JsonPrimitive(it.canCreate))) }
                    "quick-connect-approval-result" -> JsonPrimitive(
                        quickConnectApprovalResult(
                            input.getValue("status").jsonPrimitive.int,
                            input.getValue("approved").jsonPrimitive.booleanOrNull
                        ).name
                    )
                    "track-menu-empty" -> app.pictureshow.core.playback.trackMenuEmptyNotice(
                        app.pictureshow.core.playback.MediaStreamType.valueOf(input.getValue("type").jsonPrimitive.content),
                        input.getValue("tracks").jsonPrimitive.content.toInt()
                    ).let { if (it == null) JsonNull else JsonPrimitive(it) }
                    "detail-play-label" -> JsonPrimitive(
                        detailPlayLabel(
                            Json.decodeFromJsonElement(input.getValue("item")),
                            input.getValue("playItem").takeUnless { it is JsonNull }?.let { Json.decodeFromJsonElement<MediaItem>(it) },
                            input["finished"]?.jsonPrimitive?.booleanOrNull ?: false
                        )
                    )
                    "detail-play-item" -> detailPlayItem(
                        Json.decodeFromJsonElement(input.getValue("item")),
                        Json.decodeFromJsonElement(input.getValue("nextUp")),
                        Json.decodeFromJsonElement(input.getValue("episodes"))
                    )?.id?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull
                    "audio-track-index" -> JsonPrimitive(
                        app.pictureshow.core.playback.TrackSelection.audioIndex(
                            Json.decodeFromJsonElement(input.getValue("streams")),
                            input["selected"]?.jsonPrimitive?.intOrNull,
                            input["serverDefault"]?.jsonPrimitive?.intOrNull
                        )
                    )
                    "track-labels" -> JsonArray(
                        app.pictureshow.core.playback.trackLabels(
                            Json.decodeFromJsonElement(input.getValue("streams"))
                        ).map(::JsonPrimitive)
                    )
                    "search-duplicate-labels" -> JsonArray(
                        searchDuplicateLabels(
                            input.getValue("items").jsonArray.map { raw ->
                                val o = raw.jsonObject
                                SearchLabelItem(
                                    id = o.getValue("id").jsonPrimitive.content,
                                    type = o["type"]?.jsonPrimitive?.contentOrNull,
                                    name = o["name"]?.jsonPrimitive?.contentOrNull,
                                    year = o["year"]?.jsonPrimitive?.intOrNull,
                                    seriesName = o["seriesName"]?.jsonPrimitive?.contentOrNull
                                )
                            }
                        ).map(::JsonPrimitive)
                    )
                    "server-label" -> JsonPrimitive(
                        serverLabel(
                            Json.decodeFromJsonElement<Server>(input.getValue("server")),
                            Json.decodeFromJsonElement<List<Server>>(input.getValue("all"))
                        )
                    )
                    "detail-read-failure" -> JsonPrimitive(
                        detailReadHasFailure(
                            input.getValue("readFailed").jsonPrimitive.booleanOrNull!!,
                            input["reason"]?.jsonPrimitive?.contentOrNull,
                            input.getValue("mutationReady").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-read-dependencies" -> JsonPrimitive(
                        detailReadRequiresDependents(input.getValue("type").jsonPrimitive.content)
                    )
                    "detail-confirmed-leaf" -> JsonPrimitive(
                        detailHasConfirmedLeafRead(
                            input.getValue("readSucceeded").jsonPrimitive.booleanOrNull!!,
                            input.getValue("sameUserData").jsonPrimitive.booleanOrNull!!,
                            input.getValue("container").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-session-read" -> JsonPrimitive(
                        detailSessionNeedsRead(
                            input.getValue("newRevision").jsonPrimitive.booleanOrNull!!,
                            input.getValue("refreshed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("container").jsonPrimitive.booleanOrNull!!,
                            input.getValue("alreadyConfirmed").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-finished-line" -> JsonPrimitive(
                        playbackFinishedLine(input["title"]?.jsonPrimitive?.contentOrNull)
                    )
                    "detail-completion-read" -> JsonPrimitive(
                        detailReadCanReplaceCompletion(
                            input.getValue("completionItem").jsonPrimitive.content,
                            input.getValue("completionRead").jsonPrimitive.long,
                            input.getValue("item").jsonPrimitive.content,
                            input.getValue("read").jsonPrimitive.long,
                            input.getValue("succeeded").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-pending-presentation-visible" -> JsonPrimitive(
                        detailPendingPresentationVisible(
                            input.getValue("waiting").jsonPrimitive.booleanOrNull!!,
                            input.getValue("resumed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("published").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-pending-presentation-label" -> JsonPrimitive(
                        detailPendingPresentationLabel(
                            input.getValue("held").jsonPrimitive.booleanOrNull!!,
                            input.getValue("requested").jsonPrimitive.booleanOrNull!!,
                            input.getValue("available").jsonPrimitive.booleanOrNull!!,
                            input.getValue("plain").jsonPrimitive.content,
                            input.getValue("pending").jsonPrimitive.content
                        )
                    )
                    "detail-completion-intent-retained" -> JsonPrimitive(
                        detailCompletionIntentRetained(
                            input.getValue("reportFailed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("reportPending").jsonPrimitive.booleanOrNull!!,
                            input.getValue("rawReadSucceeded").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-retry-cue-can-wait" -> JsonPrimitive(
                        detailRetryCueCanWait(
                            input.getValue("accessibilityEnabled").jsonPrimitive.booleanOrNull!!,
                            input.getValue("elapsedMillis").jsonPrimitive.long
                        )
                    )
                    "detail-completion-presented-played" -> JsonPrimitive(
                        detailCompletionPresentedPlayed(
                            input.getValue("played").jsonPrimitive.booleanOrNull!!,
                            input.getValue("completionIntent").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-played-request-notice" -> detailPlayedRequestNotice(
                        input.getValue("wanted").jsonPrimitive.booleanOrNull!!,
                        input.getValue("current").jsonPrimitive.booleanOrNull!!
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "detail-cold-pending" -> JsonPrimitive(
                        detailNeedsPendingControls(
                            input.getValue("loading").jsonPrimitive.booleanOrNull!!,
                            input.getValue("firstArrival").jsonPrimitive.booleanOrNull!!,
                            input.getValue("canQueue").jsonPrimitive.booleanOrNull!!,
                            input["returningFromPlayback"]?.jsonPrimitive?.booleanOrNull ?: false
                        )
                    )
                    "detail-request-cue-active" -> JsonPrimitive(
                        detailRequestCueRemainsActive(
                            input.getValue("active").jsonPrimitive.booleanOrNull!!,
                            input.getValue("readerLeftAction").jsonPrimitive.booleanOrNull!!,
                            input["requested"]?.jsonPrimitive?.booleanOrNull ?: true,
                            input["presented"]?.jsonPrimitive?.booleanOrNull ?: true
                        )
                    )
                    "detail-requested-label" -> JsonPrimitive(
                        detailRequestedActionLabel(
                            input.getValue("target").jsonPrimitive.content,
                            input.getValue("newlyAccepted").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "catalog-refresh-revision" -> JsonPrimitive(
                        catalogRevisionNeedsRefresh(
                            input["previous"]?.jsonPrimitive?.longOrNull,
                            input.getValue("current").jsonPrimitive.long
                        )
                    )
                    "detail-read-band" -> JsonPrimitive(
                        detailReadBandText(
                            input.getValue("retrying").jsonPrimitive.booleanOrNull!!,
                            input.getValue("reason").jsonPrimitive.content
                        )
                    )
                    "detail-arrival-publication" -> JsonPrimitive(
                        detailArrivalAwaitsAction(
                            input.getValue("loading").jsonPrimitive.booleanOrNull!!,
                            input.getValue("contentRevealed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("returningFromPlayback").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-request-priority" -> JsonPrimitive(
                        detailRequestFeedbackIsUrgent(
                            input.getValue("newlyAccepted").jsonPrimitive.booleanOrNull!!,
                            input.getValue("requested").jsonPrimitive.booleanOrNull!!,
                            input.getValue("available").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "catalog-arrival-animation" -> JsonPrimitive(
                        catalogArrivalUsesAnimation(
                            input.getValue("accessibilityEnabled").jsonPrimitive.booleanOrNull!!,
                            input.getValue("sourceIsPlayback").jsonPrimitive.booleanOrNull!!,
                            input.getValue("destinationIsCatalog").jsonPrimitive.booleanOrNull!!,
                            input["returning"]?.jsonPrimitive?.booleanOrNull ?: false
                        )
                    )
                    "detail-action-state" -> detailActionDescription(
                        input["currentState"]?.jsonPrimitive?.contentOrNull,
                        input.getValue("available").jsonPrimitive.booleanOrNull!!
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "detail-arrival-pending" -> {
                        var pending = true
                        JsonArray(
                            input.getValue("restored").jsonArray.map {
                                pending = detailArrivalStillPending(pending, it.jsonPrimitive.booleanOrNull!!)
                                JsonPrimitive(pending)
                            }
                        )
                    }
                    "detail-retain-season-focus" -> JsonPrimitive(
                        detailRetainsSeasonFocus(
                            input.getValue("selectedSection").jsonPrimitive.content,
                            input.getValue("restored").jsonPrimitive.booleanOrNull!!,
                            input.getValue("semanticsRevealed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("selectedId").jsonPrimitive.content,
                            input.getValue("seasonIds").jsonArray.map { it.jsonPrimitive.content }
                        )
                    )
                    "detail-host-focus-handoff" -> JsonPrimitive(
                        detailSuppressesEmptyHostFocus(
                            input.getValue("ordinaryArrivalWithActions").jsonPrimitive.booleanOrNull!!,
                            input.getValue("handoffFinished").jsonPrimitive.booleanOrNull!!,
                            input.getValue("returningFromPlayback").jsonPrimitive.booleanOrNull!!,
                            input.getValue("recoveryHandoff").jsonPrimitive.booleanOrNull!!,
                            input.getValue("failed").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-metadata-handoff" -> JsonPrimitive(
                        detailMetadataAwaitsHandoff(
                            input.getValue("hasActions").jsonPrimitive.booleanOrNull!!,
                            input.getValue("handoffFinished").jsonPrimitive.booleanOrNull!!,
                            input.getValue("returningFromPlayback").jsonPrimitive.booleanOrNull!!,
                            input.getValue("failed").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-held-label" -> JsonPrimitive(detailHeldActionLabel(input.getValue("target").jsonPrimitive.content))
                    "detail-unavailable-label" -> JsonPrimitive(
                        detailUnavailableActionLabel(input.getValue("target").jsonPrimitive.content)
                    )
                    "detail-read-lifecycle" -> {
                        val lifecycle = DetailReadLifecycle()
                        JsonArray(input.getValue("resumes").jsonArray.map { JsonPrimitive(lifecycle.resumed()) })
                    }
                    "detail-retry-description" -> JsonPrimitive(detailRetryDescription(input.getValue("reason").jsonPrimitive.content))
                    "detail-request-once-feedback" -> {
                        val feedback = DetailRequestFeedback()
                        JsonArray(
                            input.getValue("steps").jsonArray.map { step ->
                                val fields = step.jsonObject
                                val request = fields["request"]?.jsonPrimitive?.longOrNull
                                val cue = feedback.shouldSend(request, fields.getValue("eligible").jsonPrimitive.booleanOrNull!!)
                                if (cue && fields.getValue("submitted").jsonPrimitive.booleanOrNull!!) feedback.submitted(request!!)
                                JsonPrimitive(cue)
                            }
                        )
                    }
                    "detail-quiet-request-rediscovery" -> JsonPrimitive(
                        detailQuietsRequestedRediscoveryChange(
                            input.getValue("action").jsonPrimitive.booleanOrNull!!,
                            input.getValue("onlyLabelChanged").jsonPrimitive.booleanOrNull!!,
                            input.getValue("rediscovery").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-quiet-departing-change" -> JsonPrimitive(
                        detailQuietsDepartingActionChange(
                            input.getValue("handoff").jsonPrimitive.booleanOrNull!!,
                            input.getValue("action").jsonPrimitive.booleanOrNull!!,
                            input.getValue("onlyLabelChanged").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-raw-read-acknowledgement" -> JsonPrimitive(
                        detailReadMatchesAcknowledgement(
                            input["raw"]?.takeUnless { it is JsonNull }?.let { Json.decodeFromJsonElement<ItemUserData>(it) },
                            input["acknowledged"]?.takeUnless { it is JsonNull }?.let { Json.decodeFromJsonElement<ItemUserData>(it) }
                        )
                    )
                    "detail-retry-attempt-succeeded" -> JsonPrimitive(
                        detailRetryAttemptSucceeded(
                            input["baseline"]?.jsonPrimitive?.longOrNull,
                            input.getValue("attempt").jsonPrimitive.longOrNull!!,
                            input.getValue("loading").jsonPrimitive.booleanOrNull!!,
                            input.getValue("failed").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-retry-failure-cue" -> JsonPrimitive(
                        detailRetryFailureNeedsCue(
                            input["baseline"]?.jsonPrimitive?.longOrNull,
                            input.getValue("attempt").jsonPrimitive.longOrNull!!,
                            input.getValue("loading").jsonPrimitive.booleanOrNull!!,
                            input.getValue("failed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("resumed").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-reader-focus-clear" -> JsonPrimitive(
                        detailReaderFocusCanClear(
                            input.getValue("currentPage").jsonPrimitive.booleanOrNull!!,
                            input.getValue("ownedHeader").jsonPrimitive.booleanOrNull!!,
                            input.getValue("sameNativeNode").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-feedback-source" -> JsonPrimitive(
                        detailFeedbackCanSubmit(
                            input["currentPage"]!!.jsonPrimitive.booleanOrNull!!,
                            input["selectedAction"]!!.jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-held-label-presentation" -> JsonPrimitive(
                        detailHeldLabelIsPresentation(
                            input["selectedWhileHeld"]!!.jsonPrimitive.booleanOrNull!!,
                            input["heldLabelRequested"]!!.jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-pending-plain-label" -> JsonPrimitive(
                        detailPendingPlainLabel(
                            input.getValue("target").jsonPrimitive.content,
                            input.getValue("known").jsonPrimitive.booleanOrNull!!,
                            input.getValue("played").jsonPrimitive.booleanOrNull!!,
                            input.getValue("favorite").jsonPrimitive.booleanOrNull!!
                        )
                    )
                    "detail-completion-may-apply" -> JsonPrimitive(
                        detailCompletionMayApply(
                            input.getValue("reportChoiceRevision").jsonPrimitive.longOrNull,
                            input.getValue("currentChoiceRevision").jsonPrimitive.long
                        )
                    )
                    "detail-pending-feedback" -> {
                        val feedback = DetailPendingFeedback()
                        JsonArray(
                            input.getValue("steps").jsonArray.map { step ->
                                val fields = step.jsonObject
                                val cue = feedback.update(
                                    fields.getValue("waiting").jsonPrimitive.booleanOrNull!!,
                                    fields.getValue("graceExpired").jsonPrimitive.booleanOrNull!!,
                                    fields["focused"]?.jsonPrimitive?.contentOrNull,
                                    fields.getValue("resumed").jsonPrimitive.booleanOrNull!!,
                                    fields["cancelled"]?.jsonPrimitive?.booleanOrNull ?: false
                                )
                                if (cue != null && (fields["submitted"]?.jsonPrimitive?.booleanOrNull ?: true)) feedback.submitted()
                                cue?.let(::JsonPrimitive) ?: JsonNull
                            }
                        )
                    }
                    "detail-ready-cue" -> JsonPrimitive(detailReadyCue(input.getValue("label").jsonPrimitive.content))
                    "detail-ready-feedback" -> {
                        val feedback = DetailReadyFeedback()
                        JsonArray(
                            input.getValue("steps").jsonArray.map { step ->
                                val fields = step.jsonObject
                                fields["nativePresented"]?.jsonPrimitive?.contentOrNull?.let(feedback::presented)
                                val cue = feedback.update(
                                    fields.getValue("held").jsonPrimitive.booleanOrNull!!,
                                    fields["focused"]?.jsonPrimitive?.contentOrNull,
                                    fields.getValue("resumed").jsonPrimitive.booleanOrNull!!,
                                    fields["usable"]?.jsonPrimitive?.booleanOrNull ?: true,
                                    fields["presented"]?.jsonPrimitive?.booleanOrNull ?: false,
                                    fields["cancelled"]?.jsonPrimitive?.booleanOrNull ?: false
                                )
                                if (cue != null && (fields["submitted"]?.jsonPrimitive?.booleanOrNull ?: true)) feedback.submitted()
                                cue?.let(::JsonPrimitive) ?: JsonNull
                            }
                        )
                    }
                    "detail-failure-key" -> detailFailureKey(
                        input.getValue("readRecovery").jsonPrimitive.booleanOrNull!!,
                        input.getValue("retrying").jsonPrimitive.booleanOrNull!!,
                        input["writeAttempt"]?.jsonPrimitive?.longOrNull
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "detail-failure-presentation" -> {
                        var previous: DetailFailurePresentation? = null
                        JsonArray(
                            input.getValue("steps").jsonArray.map { step ->
                                val fields = step.jsonObject
                                previous = presentDetailFailure(
                                    previous,
                                    fields["key"]?.jsonPrimitive?.contentOrNull,
                                    fields["message"]?.jsonPrimitive?.contentOrNull
                                )
                                previous?.message?.let(::JsonPrimitive) ?: JsonNull
                            }
                        )
                    }
                    "detail-empty" -> JsonPrimitive(
                        showDetailEmptyState(
                            input["itemType"]?.jsonPrimitive?.contentOrNull,
                            input.getValue("loading").jsonPrimitive.booleanOrNull!!,
                            input.getValue("readSucceeded").jsonPrimitive.booleanOrNull!!,
                            input.getValue("readFailed").jsonPrimitive.booleanOrNull!!,
                            input.getValue("episodeCount").jsonPrimitive.intOrNull!!,
                            input.getValue("seasonCount").jsonPrimitive.intOrNull!!
                        )
                    )
                    "settings" -> settings(input)
                    "validate-bitrate" -> buildJsonObject {
                        put("valid", runCatching { PlaybackPreferences.validateBitrate(input.nullableInt("bitrateMbps")) }.isSuccess)
                    }
                    "default-stream" -> JsonPrimitive(
                        StreamDefaults.choose(
                            Json.decodeFromJsonElement(input.getValue("streams")),
                            app.pictureshow.core.playback.MediaStreamType.valueOf(input.getValue("type").jsonPrimitive.content),
                            input.nullableInt("serverIndex"),
                            input.getValue("preferredLanguage").jsonPrimitive.content
                        )
                    )
                    "resume-start" -> JsonPrimitive(
                        resumeStartPositionMs(
                            input.getValue("ticks").jsonPrimitive.long,
                            input.getValue("resume").jsonPrimitive.booleanOrNull!!,
                            input["explicitPositionMs"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.long
                        )
                    )
                    "caption-language" -> captionSubtitleLanguage(
                        input.getValue("enabled").jsonPrimitive.booleanOrNull!!,
                        input["configuration"]?.takeUnless { it == JsonNull }?.jsonObject?.let(::UserConfiguration),
                        input.getValue("tvLanguage").jsonPrimitive.content
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "track-carry" -> app.pictureshow.core.playback.TrackCarry.choose(
                        app.pictureshow.core.playback.PlaybackJson.decodeFromJsonElement(input.getValue("sources")),
                        app.pictureshow.core.playback.PlaybackJson.decodeFromJsonElement(input.getValue("target")),
                        input.getValue("targetAudio").jsonPrimitive.int,
                        input.getValue("targetSubtitle").jsonPrimitive.int,
                        input.getValue("rememberAudio").jsonPrimitive.boolean,
                        input.getValue("rememberSubtitles").jsonPrimitive.boolean,
                        input["subtitleRules"]?.jsonObject?.let {
                            app.pictureshow.core.playback.TrackCarry.SubtitleRules(
                                it.getValue("mode").jsonPrimitive.content,
                                it.getValue("language").jsonPrimitive.content
                            )
                        }
                    ).let { choice ->
                        buildJsonObject {
                            put("audio", choice.audioIndex?.let(::JsonPrimitive) ?: JsonNull)
                            put("subtitle", choice.subtitleIndex?.let(::JsonPrimitive) ?: JsonNull)
                            put("subtitleComputed", choice.subtitleComputed)
                        }
                    }
                    "track-carry-source" -> JsonArray(
                        app.pictureshow.core.playback.TrackCarry.sources(
                            Json.decodeFromJsonElement(input.getValue("recent")),
                            input.getValue("targetId").jsonPrimitive.content
                        ).map { JsonPrimitive(it.id) }
                    )
                    "caption-index" -> captionSubtitleIndex(
                        Json.decodeFromJsonElement(input.getValue("source")),
                        input.getValue("preferredLanguage").jsonPrimitive.content
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "end-position" -> buildJsonObject {
                        val position = input.getValue("positionMs").jsonPrimitive.long
                        val duration = input.getValue("durationMs").jsonPrimitive.long
                        put("bounded", playbackEndPosition(position, duration))
                        put("completed", completedPlaybackPosition(position, duration))
                    }
                    "active-segment" -> activeSegment(
                        Json.decodeFromJsonElement(input.getValue("segments")),
                        input.getValue("positionMs").jsonPrimitive.long,
                        input.getValue("modes").jsonObject.map { (type, mode) ->
                            SegmentType.valueOf(type) to SegmentMode.valueOf(mode.jsonPrimitive.content)
                        }.toMap()
                    )?.id?.let(::JsonPrimitive) ?: JsonNull
                    "next-trigger" -> nextEpisodeTriggerMs(
                        input.getValue("durationMs").jsonPrimitive.long,
                        Json.decodeFromJsonElement(input.getValue("segments")),
                        input["earlyNext"]?.jsonPrimitive?.booleanOrNull ?: true
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "next-card" -> buildJsonObject {
                        val segments = Json.decodeFromJsonElement<List<MediaSegment>>(input.getValue("segments"))
                        val duration = input.getValue("durationMs").jsonPrimitive.long
                        val position = input.getValue("positionMs").jsonPrimitive.long
                        val early = input.getValue("earlyNext").jsonPrimitive.boolean
                        val putAway = input["putAway"]?.jsonPrimitive?.booleanOrNull ?: false
                        put("card", nextCard(position, duration, segments, early, putAway).name.lowercase())
                        put("completes", nextAdvanceCompletes(position, nextCompletesFromMs(duration, segments, early), ended = false))
                    }
                    "season-watched-shown" -> detailSeasonShownWatched(
                        Json.decodeFromJsonElement<MediaItem>(input.getValue("season")),
                        input.getValue("episodes").jsonArray.map {
                            Json.decodeFromJsonElement<MediaItem>(it)
                        },
                        input.getValue("reportPending").jsonPrimitive.boolean
                    ).let { shown -> buildJsonObject { put("Played", shown.userData.played) } }
                    "stop-rule" -> reportedStop(
                        input.getValue("positionTicks").jsonPrimitive.long,
                        input["runtimeTicks"]?.jsonPrimitive?.long,
                        input.getValue("naturalEnd").jsonPrimitive.boolean,
                        input["video"]?.jsonPrimitive?.boolean ?: true
                    ).let { stop ->
                        buildJsonObject {
                            put("positionTicks", stop.positionTicks)
                            put("ended", stop.ended)
                        }
                    }
                    "reported-stop" -> detailDisplayedUserData(
                        Json.decodeFromJsonElement<ItemUserData>(input.getValue("server")),
                        input["reported"]?.jsonObject?.let {
                            ReportedStop(it.getValue("positionTicks").jsonPrimitive.long, it.getValue("ended").jsonPrimitive.boolean)
                        },
                        input.getValue("reportPending").jsonPrimitive.boolean
                    ).let { shown ->
                        buildJsonObject {
                            put("PlaybackPositionTicks", shown.playbackPositionTicks)
                            put("Played", shown.played)
                            put("IsFavorite", shown.isFavorite)
                            put("PlayCount", shown.playCount)
                        }
                    }
                    "next-overview" -> nextCardOverview(
                        input["overview"]?.jsonPrimitive?.contentOrNull
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "grid-vertical-move" -> gridVerticalTarget(
                        input.getValue("index").jsonPrimitive.int,
                        input.getValue("columns").jsonPrimitive.int,
                        input.getValue("count").jsonPrimitive.int,
                        input.getValue("down").jsonPrimitive.booleanOrNull!!,
                        input["loadingMore"]?.jsonPrimitive?.booleanOrNull ?: false
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "next-countdown" -> nextEpisodeCardSeconds(
                        input.getValue("wallSeconds").jsonPrimitive.long,
                        input.getValue("creditsCountdown").jsonPrimitive.boolean,
                        input.getValue("mediaLeftMs").jsonPrimitive.long,
                        input.getValue("speed").jsonPrimitive.double,
                        input.getValue("autoPlay").jsonPrimitive.boolean,
                        input.getValue("ended").jsonPrimitive.boolean,
                        input.getValue("suspended").jsonPrimitive.boolean
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "next-adjacency" -> nextAdjacency(input, StandardTestDispatcher(testScheduler))
                    "user-configuration" -> userConfiguration(input)
                    else -> error("Unknown application vector operation: $operation")
                }
                assertEquals(vector.getValue("expected"), actual, id)
            } catch (failure: AssertionError) {
                failures += "$id: ${failure.message}"
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                failures += "$id: ${failure::class.simpleName}: ${failure.message}"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n", "Application parity vector failures:\n"))
    }

    private fun settings(input: JsonObject): JsonElement {
        val values = PlaybackPreferences.decode(
            input.nullableInt("bitrateMbps"),
            input["passthrough"]?.jsonPrimitive?.booleanOrNull,
            input["subtitleSize"]?.jsonPrimitive?.contentOrNull,
            input["subtitleBackground"]?.jsonPrimitive?.contentOrNull,
            input["segmentModes"]?.jsonObject.orEmpty().filterKeys { it != "Unknown" }.map { (type, mode) ->
                SegmentType.valueOf(type) to mode.jsonPrimitive.contentOrNull
            }.toMap()
        )
        return buildJsonObject {
            put("bitrateMbps", values.bitrateMbps?.let(::JsonPrimitive) ?: JsonNull)
            put("passthrough", values.passthrough)
            put("subtitleSize", values.subtitleSize.name)
            put("subtitleBackground", values.subtitleBackground.name)
            put("segmentModes", buildJsonObject { values.segmentModes.forEach { (type, mode) -> put(type.name, mode.name) } })
            put("maxStreamingBitrate", values.deviceSettings().maxStreamingBitrate)
            put("passthroughEnabled", values.deviceSettings().passthroughEnabled)
        }
    }

    private fun userConfiguration(input: JsonObject): JsonElement {
        var configuration = UserConfiguration(input.getValue("fields").jsonObject)
        input["change"]?.takeUnless { it == JsonNull }?.jsonObject?.let { change ->
            configuration = configuration.withPreference(
                change.getValue("name").jsonPrimitive.content,
                change.getValue("value").jsonPrimitive.content
            )
        }
        return buildJsonObject {
            put("audioLanguage", configuration.audioLanguage)
            put("subtitleLanguage", configuration.subtitleLanguage)
            put("subtitleMode", configuration.subtitleMode)
            put("fields", configuration.fields)
        }
    }

    private suspend fun nextAdjacency(input: JsonObject, requestDispatcher: CoroutineDispatcher): JsonElement {
        val item = Json.decodeFromJsonElement<MediaItem>(input.getValue("item"))
        var requests = 0
        val http = HttpClient(MockEngine) {
            engine {
                dispatcher = requestDispatcher
                addHandler { request ->
                    requests++
                    assertEquals("/base/Shows/series/Episodes", request.url.encodedPath)
                    assertEquals("current", request.url.parameters["adjacentTo"])
                    assertEquals("false", request.url.parameters["isMissing"])
                    assertEquals("true", request.url.parameters["enableUserData"])
                    assertEquals("Overview", request.url.parameters["fields"])
                    assertEquals("user", request.url.parameters["userId"])
                    respond("{\"Items\":${input.getValue("items")}}")
                }
            }
        }
        try {
            val account = Account(
                Server("server", "Parity", "https://media.example.test/base", "12.0.0"),
                User("user", "Viewer"),
                "fixture-token"
            )
            val result = assertIs<ClientResult.Success<MediaItem?>>(
                PlaybackExtrasClient(http, ClientIdentity("TV", "device")).nextEpisode(account, item)
            )
            assertEquals(if (item.type == "Episode" && !item.seriesId.isNullOrBlank()) 1 else 0, requests)
            return result.value?.id?.let(::JsonPrimitive) ?: JsonNull
        } finally {
            http.close()
        }
    }

    private fun JsonObject.nullableInt(name: String): Int? = this[name]?.jsonPrimitive?.intOrNull
}
