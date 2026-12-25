/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import app.pictureshow.core.cast.CastEnvironment
import app.pictureshow.core.cast.CastLink
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastUi
import app.pictureshow.core.cast.ClientCastGateway
import app.pictureshow.core.control.CastSenderVpn
import app.pictureshow.core.control.CastStoredSessions
import app.pictureshow.core.control.CastViewingRecord
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Counts how often the app reaches for Cast, so a test can prove the TV interface never does. */
internal object CastRuntime {
    @Volatile var hostBuilds = 0

    @Volatile var linkBuilds = 0
}

/** Android 17's local-network permission applies from target 37. Below that, the platform grants it through INTERNET. */
private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val LOCAL_NETWORK_TARGET = 37
private const val PREFERENCES = "cast-sender"
private val CastStorageJson = Json { ignoreUnknownKeys = true }

internal fun castSenderHost(context: Context, http: HttpClient, identity: DeviceIdentityStore): CastSenderHost {
    CastRuntime.hostBuilds += 1
    return CastSenderHost(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        AndroidCastEnvironment(context.applicationContext),
        ClientCastGateway(http, identity::getOrCreate, BuildConfig.VERSION_NAME) { deviceDisplayName(context) },
        SystemClock::elapsedRealtime
    ).also { host ->
        org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<app.pictureshow.core.ProfileLockStore>()?.let { lock ->
            host.admitted = { lock.admits(it.key) }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun castStorageDispatcher() = Dispatchers.IO.limitedParallelism(1)

/**
 * Writes run one at a time on [storage], in the order they were asked for, so an older one can never land after a newer
 * one. A commit waits on the disk, which is why none of them happens on the caller's thread.
 */
internal class AndroidCastEnvironment(private val context: Context, private val storage: CoroutineDispatcher = castStorageDispatcher()) :
    CastEnvironment {
    private val stored by lazy { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }
    private val writes = CoroutineScope(SupervisorJob() + storage)

    override val tvInterface: Boolean get() = usesTvInterface(context)

    /** The Cast SDK's floor is the app's own minimum, so every install qualifies. */
    override val osSupported: Boolean get() = true

    /** Only reached once the viewer has opened the chooser or a viewing may be live. */
    override suspend fun services(): String = withContext(Dispatchers.IO) { castServicesState(context) }

    override fun localNetworkAllowed(): Boolean {
        val target = context.applicationInfo.targetSdkVersion
        if (target < LOCAL_NETWORK_TARGET || Build.VERSION.SDK_INT < LOCAL_NETWORK_TARGET) return true
        return context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    override fun senderVpn(): CastSenderVpn = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return CastSenderVpn()
        // A default route says nothing about one server; only a specific range says this address goes through the VPN.
        CastSenderVpn(
            active = true,
            ranges = manager.getLinkProperties(network)?.routes.orEmpty()
                .map { it.destination }
                .filter { it.prefixLength > 0 }
                .mapNotNull { prefix -> prefix.address.hostAddress?.let { "$it/${prefix.prefixLength}" } }
        )
    }.getOrDefault(CastSenderVpn())

    override fun link(): CastLink {
        CastRuntime.linkBuilds += 1
        val main = Handler(Looper.getMainLooper())
        return createPlatformCastLink(context) { main.post(it) }
    }

    override var enabled: Boolean
        get() = stored.getBoolean("enabled", true)
        set(value) = stored.edit { putBoolean("enabled", value) }

    override var mayBeLive: Boolean
        get() = stored.getBoolean("may-be-live", false)
        set(value) = stored.edit { putBoolean("may-be-live", value) }

    /** The same app-private storage as the signed-in account's own token, and excluded from backup the same way. */
    override val sessions: CastStoredSessions
        get() = stored.getString("sessions", null)
            ?.let { runCatching { CastStorageJson.decodeFromString(CastStoredSessions.serializer(), it) }.getOrNull() }
            ?: CastStoredSessions()

    override suspend fun saveSessions(value: CastStoredSessions) = withContext(storage) {
        stored.edit(commit = true) { putString("sessions", CastStorageJson.encodeToString(CastStoredSessions.serializer(), value)) }
    }

    /** Readers see the latest answer at once, though the disk catches up on [storage]. */
    private var viewingNow: Lazy<CastViewingRecord?> = lazy {
        stored.getString("viewing", null)
            ?.let { runCatching { CastStorageJson.decodeFromString(CastViewingRecord.serializer(), it) }.getOrNull() }
    }

    override val viewing: CastViewingRecord? get() = viewingNow.value

    private var controls: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun controlsChanged(ui: CastUi) {
        if (tvInterface) return
        val attached = ui.cast?.let { it.owner.owner.kind == "cast" && it.owner.phase == "active" && it.link == "connected" } == true
        if (attached && controls == null) {
            val connecting = androidx.media3.session.MediaController.Builder(
                context,
                androidx.media3.session.SessionToken(context, android.content.ComponentName(context, MusicPlaybackService::class.java))
            )
                .setConnectionHints(android.os.Bundle().apply { putBoolean(CAST_SESSION_HINT, true) }).buildAsync()
            controls = connecting
            connecting.addListener({
                if (runCatching { connecting.get() }.isFailure && controls === connecting) controls = null
            }, androidx.core.content.ContextCompat.getMainExecutor(context))
        } else if (!attached) {
            controls?.let(androidx.media3.session.MediaController::releaseFuture)
            controls = null
        }
    }

    override suspend fun saveViewing(record: CastViewingRecord) {
        viewingNow = lazyOf(record)
        withContext(storage) {
            stored.edit(commit = true) { putString("viewing", CastStorageJson.encodeToString(CastViewingRecord.serializer(), record)) }
        }
    }

    /** Losing this write to a process death is safe: a reattach finds the session gone and lets go of the record. */
    override fun clearViewing() {
        viewingNow = lazyOf(null)
        writes.launch { stored.edit(commit = true) { remove("viewing") } }
    }
}
