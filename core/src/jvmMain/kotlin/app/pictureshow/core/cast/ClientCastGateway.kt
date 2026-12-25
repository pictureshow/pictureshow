/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.cast

import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.JellyfinClient
import app.pictureshow.core.control.CastReceiverFormats
import app.pictureshow.core.control.CastViewedItem
import app.pictureshow.core.control.castDeviceProfile
import app.pictureshow.core.playback.PlayChoices
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import io.ktor.client.HttpClient
import java.security.MessageDigest
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val CAST_DEVICE_ID_LENGTH = 32
private val REVOKE_FINAL_STATUSES = setOf(403, 404)

/** A small server that is scanning or converting takes seconds for a step that is usually instant. */
private const val SIGN_IN_STEP_MS = 8_000L

/** Longer than a viewer waits: a sign-in that arrives too late has to be seen, or nobody could end it. */
private const val SIGN_IN_MS = 45_000L

class ClientCastGateway(
    private val http: HttpClient,
    private val deviceId: suspend () -> String,
    private val version: String,
    private val name: () -> String
) : CastMediaGateway {
    private val liveLock = Mutex()
    private val liveSources = mutableMapOf<Account, MutableList<CastLiveSource>>()
    private val retired = mutableSetOf<Account>()
    private val restoredSources = mutableMapOf<Account, List<CastViewedItem>>()
    private val closedSources = mutableMapOf<Account, MutableSet<CastLiveOwnership>>()
    private val activeReports = mutableMapOf<Account, CastReport>()

    private class CastLiveSource(val decision: PlayDecision)

    private suspend fun clientIdentity() = ClientIdentity(name(), deviceId(), version)

    private suspend fun client() = PlaybackClient(http, clientIdentity())

    override suspend fun following(account: Account, item: CastPlayItem): List<CastPlayItem> {
        val extras = app.pictureshow.core.PlaybackExtrasClient(http, clientIdentity())
        val current = (extras.item(account, item.id) as? ClientResult.Success)?.value ?: return emptyList()
        val next = (extras.nextEpisode(account, current) as? ClientResult.Success)?.value ?: return emptyList()
        return listOf(castPlayItem(account.server, next))
    }

    override suspend fun sessionDevice(account: Account, route: String): String {
        val seed = listOf(deviceId(), route, account.server.id, account.user.id).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return "cast-" + digest.joinToString("") { "%02x".format(it) }.take(CAST_DEVICE_ID_LENGTH)
    }

    /** The server issues it under its own device, on the viewer's approval; no password is kept or asked for. */
    override suspend fun provisionSession(account: Account, deviceId: String): CastSessionIssue {
        val server = JellyfinClient(http, clientIdentity())
        val enabled = server.quickConnectEnabled(account.server)
        if ((enabled as? ClientResult.Success)?.value == false) return CastSessionIssue.QuickConnectOff
        if (enabled is ClientResult.Failure) return CastSessionIssue.Failed
        val issued = server.renewDevice(account, deviceId, SIGN_IN_STEP_MS, SIGN_IN_MS) as? ClientResult.Success
            ?: return CastSessionIssue.Failed
        return CastSessionIssue.Issued(issued.value)
    }

    override suspend fun restoreLiveSources(session: Account, items: List<CastViewedItem>) = liveLock.withLock {
        restoredSources[session] = items
    }

    override suspend fun takeClosedLiveSources(session: Account): Set<CastLiveOwnership> = liveLock.withLock {
        closedSources.remove(session).orEmpty()
    }

    /**
     * 401 says it's already gone. 403 and 404 are the server's final word that it won't do this: asking again changes nothing,
     * and waiting would refuse every cast to that receiver until sign-out. If a token did outlive that, the next login
     * under this device id replaces it (observed on the server). Anything else may be the network, so it stays pending.
     */
    override suspend fun revokeSession(session: Account): Boolean = liveLock.withLock {
        retired += session
        activeReports.remove(session)?.let { stopReport(session, it) }
        // Keep the credential and ownership pending when Close fails, so reconnect can retry it before Logout.
        if (!closeOwned(session)) return@withLock false
        val restored = restoredSources[session].orEmpty()
        for (source in restored) {
            val id = source.ownedLiveStreamId ?: continue
            if (client().closeLiveStream(session, id) !is ClientResult.Success) return@withLock false
        }
        restoredSources.remove(session)
        when (val result = JellyfinClient(http, clientIdentity()).logout(session)) {
            is ClientResult.Success -> true
            is ClientResult.Failure -> result.error.kind == ErrorKind.INVALID_CREDENTIALS || result.error.status in REVOKE_FINAL_STATUSES
        }
    }

    override suspend fun prepare(account: Account, itemId: String, request: CastPlayRequest, startMs: Long): ClientResult<PlayOutcome> =
        liveLock.withLock {
            // Revoke waits for negotiation to finish, closes its result, then invalidates the temporary credential.
            // It must not log out while Open is in flight: the resulting source would have no credential left to close it.
            if (account in retired) {
                return@withLock ClientResult.Failure(ClientError(ErrorKind.EXPIRED, "This Cast viewing has ended."))
            }
            val result = client().prepareFor(
                account,
                itemId,
                castDeviceProfile(music = request.items.firstOrNull { it.id == itemId }?.music == true),
                CastReceiverFormats.MAX_BITRATE,
                PlaybackRequest(
                    startPosition = startMs.milliseconds,
                    mediaSourceId = request.mediaSourceId,
                    audioStreamIndex = request.audioStreamIndex,
                    subtitleStreamIndex = request.subtitleStreamIndex,
                    audio = request.items.firstOrNull { it.id == itemId }?.music == true,
                    // A progressive file leaves embedded audio choice to DMR. Force a server-selected output for explicit audio.
                    enableDirectPlay = request.audioStreamIndex == null,
                    enableDirectStream = request.audioStreamIndex == null
                )
            )
            val decision = ((result as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision
            if (decision?.isLive == true) liveSources.getOrPut(account) { mutableListOf() } += CastLiveSource(decision)
            result
        }

    override suspend fun placeOf(account: Account, itemId: String, versionId: String, shownMs: Long): Long? {
        val extras = app.pictureshow.core.PlaybackExtrasClient(http, clientIdentity())
        val title = (extras.item(account, itemId) as? ClientResult.Success)?.value?.userData ?: return null
        val version = if (versionId == itemId) {
            title
        } else {
            (extras.item(account, versionId) as? ClientResult.Success)?.value?.userData ?: return null
        }
        return PlayChoices.start(shownMs * MS_TO_TICKS, title, version) / MS_TO_TICKS
    }

    private fun CastReport.withLiveSource(account: Account): CastReport {
        val source = liveSources[account]?.lastOrNull {
            it.decision.itemId == itemId && it.decision.playSessionId == playSessionId && it.decision.mediaSourceId == mediaSourceId
        }?.decision
        return copy(
            liveStreamId = liveStreamId ?: source?.mediaSource?.liveStreamId,
            ownedLiveStreamId = ownedLiveStreamId ?: source?.ownedLiveStreamId
        )
    }

    private suspend fun closeOwned(account: Account, report: CastReport? = null): Boolean {
        val sources = liveSources[account].orEmpty().filter {
            report == null ||
                (
                    it.decision.itemId == report.itemId &&
                        it.decision.playSessionId == report.playSessionId &&
                        it.decision.mediaSourceId == report.mediaSourceId
                    )
        }
        var closed = true
        for (source in sources) {
            val id = source.decision.ownedLiveStreamId
            if (id == null || client().closeLiveStream(account, id) is ClientResult.Success) {
                liveSources[account]?.remove(source)
                if (id != null) {
                    closedSources.getOrPut(account) { mutableSetOf() } += CastLiveOwnership(
                        source.decision.itemId,
                        source.decision.mediaSourceId,
                        source.decision.playSessionId,
                        id
                    )
                }
            } else {
                closed = false
            }
        }
        // A reattached viewing carries ownership from app-private storage after process death.
        if (sources.isEmpty() && report?.ownedLiveStreamId != null) {
            closed = client().closeLiveStream(account, report.ownedLiveStreamId) is ClientResult.Success
            if (closed) {
                closedSources.getOrPut(account) { mutableSetOf() } += CastLiveOwnership(
                    report.itemId,
                    report.mediaSourceId,
                    report.playSessionId,
                    report.ownedLiveStreamId
                )
            }
        }
        if (liveSources[account]?.isEmpty() == true) liveSources.remove(account)
        return closed
    }

    private fun CastReport.progress() = PlaybackProgressInfo(
        itemId = itemId,
        mediaSourceId = mediaSourceId,
        playSessionId = playSessionId,
        playMethod = method,
        positionTicks = positionTicks,
        isPaused = paused,
        liveStreamId = liveStreamId
    )

    private suspend fun beginReport(account: Account, report: CastReport): CastReport {
        val current = report.withLiveSource(account)
        val previous = activeReports[account]
        if (previous != null &&
            previous.liveStreamId != null &&
            (
                previous.itemId != current.itemId ||
                    previous.playSessionId != current.playSessionId ||
                    previous.mediaSourceId != current.mediaSourceId
                )
        ) {
            stopReport(account, previous)
            closeOwned(account, previous)
        }
        activeReports[account] = current
        return current
    }

    override suspend fun reportStart(account: Account, report: CastReport) = liveLock.withLock {
        if (account !in retired) client().reportStart(account, beginReport(account, report).progress())
        Unit
    }

    override suspend fun reportProgress(account: Account, report: CastReport) = liveLock.withLock {
        if (account !in retired) client().reportProgress(account, beginReport(account, report).progress())
        Unit
    }

    private suspend fun stopReport(account: Account, report: CastReport) {
        // Nothing of it played there, or a report already said zero. The session ends with the viewing, so nothing lingers.
        if (report.positionTicks <= 0 && report.liveStreamId == null) return
        client().reportStopped(
            account,
            PlaybackStopInfo(
                itemId = report.itemId,
                mediaSourceId = report.mediaSourceId,
                playSessionId = report.playSessionId,
                positionTicks = report.positionTicks,
                liveStreamId = report.liveStreamId
            )
        )
    }

    override suspend fun reportStopped(account: Account, report: CastReport) = liveLock.withLock {
        val current = report.withLiveSource(account)
        stopReport(account, current)
        closeOwned(account, current)
        activeReports.remove(account)
        Unit
    }

    override suspend fun stopEncoding(account: Account, playSessionId: String) {
        client().stopEncoding(account, playSessionId)
    }
}
