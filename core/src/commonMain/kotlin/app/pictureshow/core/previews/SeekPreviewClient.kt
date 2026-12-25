/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.previews

import app.pictureshow.core.Account
import app.pictureshow.core.ApiTimeouts
import app.pictureshow.core.AuthorizationHeader
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.tr
import io.ktor.client.HttpClient
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The server's "Generate Trickplay Images" task: whether it runs now, and when it runs by itself. */
data class PreviewTask(
    val id: String,
    val running: Boolean,
    val runningPercent: Double?,
    /** Time of day of the first daily trigger, in ticks after midnight server time; null when none is daily. */
    val dailyAtTicks: Long?,
    val maxRuntimeTicks: Long?,
    val triggerCount: Int
)

/** What an admin's Settings shows. [admin] false means nothing else was read: those calls need an admin. */
data class SeekPreviewServer(
    val admin: Boolean,
    val options: PreviewOptions? = null,
    val libraries: List<PreviewLibrary> = emptyList(),
    val task: PreviewTask? = null
) {
    val videoLibraries: List<PreviewLibrary> get() = libraries.filter { SeekPreviewPolicy.isVideoLibrary(it.collectionType) }
    val mode: SeekPreviewMode? get() = options?.let { SeekPreviewPolicy.mode(it, libraries) }
}

/**
 * SET-24 wire calls. Writes re-read the server's current document and change only the named fields, so settings this
 * client doesn't know survive (Jellyfin replaces the whole configuration on save).
 */
class SeekPreviewClient(private val client: HttpClient, private val identity: ClientIdentity) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(account: Account): ClientResult<SeekPreviewServer> {
        val me = when (val result = get(account, "Users/Me")) {
            is ClientResult.Success -> result.value as? JsonObject ?: return invalid()
            is ClientResult.Failure -> return result
        }
        val admin = ((me["Policy"] as? JsonObject)?.get("IsAdministrator") as? JsonPrimitive)?.booleanOrNull == true
        if (!admin) return ClientResult.Success(SeekPreviewServer(admin = false))
        val configuration = when (val result = get(account, "System/Configuration")) {
            is ClientResult.Success -> result.value as? JsonObject ?: return invalid()
            is ClientResult.Failure -> return result
        }
        val folders = when (val result = get(account, "Library/VirtualFolders")) {
            is ClientResult.Success -> result.value as? JsonArray ?: return invalid()
            is ClientResult.Failure -> return result
        }
        val tasks = (get(account, "ScheduledTasks?isHidden=false") as? ClientResult.Success)?.value as? JsonArray
        return ClientResult.Success(
            SeekPreviewServer(
                admin = true,
                options = options(configuration),
                libraries = folders.mapNotNull { library(it) },
                task = tasks?.firstNotNullOfOrNull { task(it) }
            )
        )
    }

    /** Counts videos in [libraryIds] page by page, reporting the running total so a long count shows it is moving. */
    suspend fun count(
        account: Account,
        libraryIds: List<String>,
        pageSize: Int = 400,
        onPage: (counted: Int, total: Int) -> Unit = { _, _ -> }
    ): ClientResult<List<PreviewItem>> {
        val items = mutableListOf<PreviewItem>()
        var grandTotal = 0
        for (libraryId in libraryIds) {
            var start = 0
            while (true) {
                val path = "Items?parentId=${libraryId.encodeURLParameter()}&recursive=true&mediaTypes=Video&isMissing=false" +
                    "&fields=Trickplay&enableImages=false&enableUserData=false&startIndex=$start&limit=$pageSize"
                val page = when (val result = get(account, path, ApiTimeouts.REQUEST_MILLIS * 3)) {
                    is ClientResult.Success -> result.value as? JsonObject ?: return invalid()
                    is ClientResult.Failure -> return result
                }
                val pageItems = when (val raw = page["Items"]) {
                    null -> emptyList()
                    is JsonArray -> raw
                    else -> return invalid()
                }
                val total = (page["TotalRecordCount"] as? JsonPrimitive)?.intOrNull ?: (start + pageItems.size)
                if (start == 0) grandTotal += total
                pageItems.forEach { element ->
                    val obj = element as? JsonObject ?: return invalid()
                    items += item(obj)
                }
                start += pageItems.size
                onPage(items.size, grandTotal)
                if (pageItems.isEmpty() || start >= total) break
            }
        }
        return ClientResult.Success(items)
    }

    /** Saves [target]'s options (SeekPreviewPolicy.optionsFor) into the server configuration. */
    suspend fun setOptions(account: Account, options: PreviewOptions): ClientResult<Unit> {
        val configuration = when (val result = get(account, "System/Configuration")) {
            is ClientResult.Success -> result.value as? JsonObject ?: return invalid()
            is ClientResult.Failure -> return result
        }
        val trickplay = configuration["TrickplayOptions"] as? JsonObject
            ?: return ClientResult.Failure(ClientError(ErrorKind.INVALID_RESPONSE, tr("This server has no seek preview settings.")))
        val next = JsonObject(
            configuration + (
                "TrickplayOptions" to JsonObject(
                    trickplay + buildMap {
                        options.keyframeOnly?.let { put("EnableKeyFrameOnlyExtraction", JsonPrimitive(it)) }
                        put("TileWidth", JsonPrimitive(options.grid.tileWidth))
                        put("TileHeight", JsonPrimitive(options.grid.tileHeight))
                    }
                )
                )
        )
        return send(account, "System/Configuration", next)
    }

    suspend fun setLibrary(account: Account, libraryId: String, enabled: Boolean): ClientResult<Unit> {
        val folders = when (val result = get(account, "Library/VirtualFolders")) {
            is ClientResult.Success -> result.value as? JsonArray ?: return invalid()
            is ClientResult.Failure -> return result
        }
        val folder = folders.mapNotNull { it as? JsonObject }.firstOrNull { (it["ItemId"] as? JsonPrimitive)?.content == libraryId }
            ?: return ClientResult.Failure(ClientError(ErrorKind.INVALID_RESPONSE, tr("That library is no longer on the server.")))
        val options = folder["LibraryOptions"] as? JsonObject
            ?: return ClientResult.Failure(
                ClientError(ErrorKind.INVALID_RESPONSE, tr("This server didn't return that library's settings."))
            )
        val body = buildJsonObject {
            put("Id", libraryId)
            put("LibraryOptions", JsonObject(options + ("EnableTrickplayImageExtraction" to JsonPrimitive(enabled))))
        }
        return send(account, "Library/VirtualFolders/LibraryOptions", body)
    }

    private fun invalid(): ClientResult.Failure =
        ClientResult.Failure(ClientError(ErrorKind.INVALID_RESPONSE, tr("The server sent an unexpected reply.")))

    /** Gives the task Jellyfin's own default trigger, daily at 3:00, when it has none. */
    suspend fun scheduleNightly(account: Account, taskId: String): ClientResult<Unit> = send(
        account,
        "ScheduledTasks/${taskId.encodeURLPathPart()}/Triggers",
        JsonArray(
            listOf(
                buildJsonObject {
                    put("Type", "DailyTrigger")
                    put("TimeOfDayTicks", NIGHTLY_TICKS)
                }
            )
        )
    )

    private fun options(configuration: JsonObject): PreviewOptions? {
        val trickplay = configuration["TrickplayOptions"] as? JsonObject ?: return null
        fun int(name: String) = (trickplay[name] as? JsonPrimitive)?.intOrNull
        return PreviewOptions(
            keyframeOnly = (trickplay["EnableKeyFrameOnlyExtraction"] as? JsonPrimitive)?.booleanOrNull,
            grid = PreviewGrid(int("TileWidth") ?: 10, int("TileHeight") ?: 10),
            intervalMs = int("Interval") ?: 10_000
        )
    }

    private fun library(element: JsonElement): PreviewLibrary? {
        val folder = element as? JsonObject ?: return null
        val id = (folder["ItemId"] as? JsonPrimitive)?.content ?: return null
        val options = folder["LibraryOptions"] as? JsonObject
        return PreviewLibrary(
            id = id,
            name = (folder["Name"] as? JsonPrimitive)?.content.orEmpty(),
            collectionType = (folder["CollectionType"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            enabled = (options?.get("EnableTrickplayImageExtraction") as? JsonPrimitive)?.booleanOrNull == true
        )
    }

    private fun task(element: JsonElement): PreviewTask? {
        val task = element as? JsonObject ?: return null
        if ((task["Key"] as? JsonPrimitive)?.content != TASK_KEY) return null
        val triggers = (task["Triggers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val daily = triggers.firstOrNull { (it["Type"] as? JsonPrimitive)?.content == "DailyTrigger" }
        return PreviewTask(
            id = (task["Id"] as? JsonPrimitive)?.content ?: return null,
            running = (task["State"] as? JsonPrimitive)?.content == "Running",
            runningPercent = (task["CurrentProgressPercentage"] as? JsonPrimitive)?.doubleOrNull,
            dailyAtTicks = (daily?.get("TimeOfDayTicks") as? JsonPrimitive)?.longOrNull,
            maxRuntimeTicks = (daily?.get("MaxRuntimeTicks") as? JsonPrimitive)?.longOrNull,
            triggerCount = triggers.size
        )
    }

    private fun item(item: JsonObject): PreviewItem {
        val grids = (item["Trickplay"] as? JsonObject).orEmpty().values.flatMap { source ->
            (source as? JsonObject).orEmpty().values.mapNotNull { info ->
                val o = info as? JsonObject ?: return@mapNotNull null
                val w = (o["TileWidth"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val h = (o["TileHeight"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                PreviewGrid(w, h)
            }
        }
        return PreviewItem(
            runTimeTicks = (item["RunTimeTicks"] as? JsonPrimitive)?.longOrNull,
            videoType = (item["VideoType"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            grids = grids.distinct()
        )
    }

    private suspend fun get(account: Account, path: String, timeoutMs: Long = ApiTimeouts.REQUEST_MILLIS): ClientResult<JsonElement> =
        call(account, path, HttpMethod.Get, null, timeoutMs)

    private suspend fun send(account: Account, path: String, body: JsonElement): ClientResult<Unit> =
        when (val result = call(account, path, HttpMethod.Post, body, ApiTimeouts.REQUEST_MILLIS)) {
            is ClientResult.Success -> ClientResult.Success(Unit)
            is ClientResult.Failure -> result
        }

    private suspend fun call(
        account: Account,
        path: String,
        method: HttpMethod,
        body: JsonElement?,
        timeoutMs: Long
    ): ClientResult<JsonElement> = try {
        withTimeoutOrNull(timeoutMs) {
            val response = client.request("${account.server.url.trimEnd('/')}/$path") {
                this.method = method
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(identity.forAccount(account), account.accessToken))
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            }
            val status = response.status.value
            when {
                status in 200..299 -> {
                    val text = response.bodyAsText()
                    ClientResult.Success(if (text.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(text))
                }
                status == 401 -> ClientResult.Failure(
                    ClientError(ErrorKind.INVALID_CREDENTIALS, tr("Sign in again to change this."), status)
                )
                status == 403 -> ClientResult.Failure(ClientError(ErrorKind.SERVER, tr("Only a server admin can change this."), status))
                else -> ClientResult.Failure(
                    ClientError(
                        ErrorKind.SERVER,
                        tr(
                            "The server didn't accept that ({status}). Try again.",
                            "status" to status
                        ),
                        status
                    )
                )
            }
        } ?: ClientResult.Failure(ClientError(ErrorKind.NETWORK, tr("The server didn't answer in time. Try again.")))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ClientResult.Failure(ClientError(ErrorKind.NETWORK, tr("Couldn't reach the server. Try again.")))
    }

    companion object {
        const val TASK_KEY = "RefreshTrickplayImages"

        /** 3:00 in ticks after midnight, Jellyfin's own default for this task. */
        const val NIGHTLY_TICKS = 108_000_000_000L
    }
}
