/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.previews

import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.Server
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SeekPreviewClientTest {
    private val account = Account(Server("s", "Test", "http://localhost/jf", "12"), User("u", "Admin"), "fictional-token")
    private val identity = ClientIdentity("TV", "device")

    private val configuration =
        """{"ServerName":"x","FutureSetting":{"a":1},"TrickplayOptions":{"EnableKeyFrameOnlyExtraction":true,"Interval":10000,""" +
            """"TileWidth":10,"TileHeight":10,"ProcessPriority":"BelowNormal","WidthResolutions":[320]}}"""
    private val folders =
        """[{"Name":"Movies","ItemId":"m","CollectionType":"movies",""" +
            """"LibraryOptions":{"EnableTrickplayImageExtraction":true,"Other":"keep"}},""" +
            """{"Name":"Music","ItemId":"a","CollectionType":"music","LibraryOptions":{}},""" +
            """{"Name":"Home","ItemId":"h","LibraryOptions":{"EnableTrickplayImageExtraction":false}}]"""
    private val tasks =
        """[{"Name":"Scan","Key":"RefreshLibrary","Id":"x","State":"Idle"},""" +
            """{"Name":"Generate Trickplay Images","Key":"RefreshTrickplayImages","Id":"t",""" +
            """"State":"Running","CurrentProgressPercentage":37.5,""" +
            """"Triggers":[{"Type":"DailyTrigger","TimeOfDayTicks":108000000000,"MaxRuntimeTicks":144000000000}]}]"""

    private fun http(
        admin: Boolean,
        seen: MutableList<String>,
        bodies: MutableMap<String, String>,
        test: kotlinx.coroutines.test.TestScope
    ) = HttpClient(MockEngine) {
        engine {
            dispatcher = StandardTestDispatcher(test.testScheduler)
            addHandler { request ->
                val path = request.url.encodedPath.removePrefix("/jf/")
                seen += "${request.method.value} $path"
                if (request.method ==
                    HttpMethod.Post
                ) {
                    bodies[path] = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                }
                when {
                    request.method == HttpMethod.Post -> respond("", HttpStatusCode.NoContent)
                    path == "Users/Me" -> respond("""{"Name":"Admin","Policy":{"IsAdministrator":$admin}}""")
                    path == "System/Configuration" -> respond(configuration)
                    path == "Library/VirtualFolders" -> respond(folders)
                    path == "ScheduledTasks" -> respond(tasks)
                    path == "Items" -> {
                        val start = request.url.parameters["startIndex"]!!.toInt()
                        assertEquals("Trickplay", request.url.parameters["fields"])
                        assertEquals("false", request.url.parameters["isMissing"])
                        if (start == 0) {
                            respond(
                                """{"TotalRecordCount":3,"Items":[{"RunTimeTicks":72000000000,"VideoType":"VideoFile",""" +
                                    """"Trickplay":{"s":{"320":{"TileWidth":10,"TileHeight":10}}}},{"RunTimeTicks":72000000000}]}"""
                            )
                        } else {
                            respond(
                                """{"TotalRecordCount":3,"Items":[{"RunTimeTicks":72000000000,"Trickplay":{"s":{"320":{"TileWidth":8,"TileHeight":8}},"t":{"320":{"TileWidth":8,"TileHeight":8}}}}]}"""
                            )
                        }
                    }
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        }
    }

    @Test fun loadsAdminStateAndSkipsAdminCallsForViewers() = runTest {
        val seen = mutableListOf<String>()
        val bodies = mutableMapOf<String, String>()
        val admin = SeekPreviewClient(http(true, seen, bodies, this), identity)
        val server = assertIs<ClientResult.Success<SeekPreviewServer>>(admin.load(account)).value
        assertTrue(server.admin)
        assertEquals(PreviewOptions(true, PreviewGrid(10, 10), 10_000), server.options)
        assertEquals(listOf("Movies", "Home"), server.videoLibraries.map { it.name })
        assertEquals(SeekPreviewMode.Keyframes, server.mode)
        assertEquals(PreviewTask("t", true, 37.5, 108_000_000_000, 144_000_000_000, 1), server.task)

        seen.clear()
        val viewer = SeekPreviewClient(http(false, seen, bodies, this), identity)
        val read = assertIs<ClientResult.Success<SeekPreviewServer>>(viewer.load(account)).value
        assertFalse(read.admin)
        assertEquals(null, read.mode)
        assertEquals(listOf("GET Users/Me"), seen)
    }

    @Test fun writesChangeOnlyTheirFieldsAndCountPagesEveryItem() = runTest {
        val seen = mutableListOf<String>()
        val bodies = mutableMapOf<String, String>()
        val client = SeekPreviewClient(http(true, seen, bodies, this), identity)

        assertIs<ClientResult.Success<Unit>>(client.setOptions(account, PreviewOptions(false, PreviewGrid(8, 8), 10_000)))
        val saved = Json.parseToJsonElement(bodies.getValue("System/Configuration")).jsonObject
        assertEquals(1, saved.getValue("FutureSetting").jsonObject.getValue("a").jsonPrimitive.int)
        val trickplay = saved.getValue("TrickplayOptions").jsonObject
        assertFalse(trickplay.getValue("EnableKeyFrameOnlyExtraction").jsonPrimitive.boolean)
        assertEquals(8, trickplay.getValue("TileWidth").jsonPrimitive.int)
        assertEquals(8, trickplay.getValue("TileHeight").jsonPrimitive.int)
        assertEquals("BelowNormal", trickplay.getValue("ProcessPriority").jsonPrimitive.content)

        assertIs<ClientResult.Success<Unit>>(client.setLibrary(account, "h", true))
        val library = Json.parseToJsonElement(bodies.getValue("Library/VirtualFolders/LibraryOptions")).jsonObject
        assertEquals("h", library.getValue("Id").jsonPrimitive.content)
        assertTrue(library.getValue("LibraryOptions").jsonObject.getValue("EnableTrickplayImageExtraction").jsonPrimitive.boolean)

        assertIs<ClientResult.Success<Unit>>(client.scheduleNightly(account, "t"))
        assertTrue(bodies.getValue("ScheduledTasks/t/Triggers").contains("\"TimeOfDayTicks\":108000000000"))

        val pages = mutableListOf<Pair<Int, Int>>()
        val items = assertIs<ClientResult.Success<List<PreviewItem>>>(
            client.count(account, listOf("m"), pageSize = 2) { c, t ->
                pages +=
                    c to t
            }
        ).value
        assertEquals(listOf(2 to 3, 3 to 3), pages)
        assertEquals(listOf(listOf(PreviewGrid(10, 10)), emptyList(), listOf(PreviewGrid(8, 8))), items.map { it.grids })
        val progress = SeekPreviewPolicy.progress(items, PreviewOptions(false, PreviewGrid(8, 8), 10_000), SeekPreviewMode.Exact)
        assertEquals(PreviewProgress(eligible = 3, made = 2, exact = 1), progress)
    }

    @Test fun setLibraryRefusesMissingOptionsAndUnexpectedJsonShapesFailCleanly() = runTest {
        var posts = 0
        fun clientFor(reply: (String) -> String) = SeekPreviewClient(
            HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(this@runTest.testScheduler)
                    addHandler { request ->
                        if (request.method == HttpMethod.Post) {
                            posts++
                            return@addHandler respond("", HttpStatusCode.NoContent)
                        }
                        respond(reply(request.url.encodedPath.removePrefix("/jf/")))
                    }
                }
            },
            identity
        )

        val missingOptions = clientFor { path ->
            when (path) {
                "Library/VirtualFolders" -> """[{"Name":"Movies","ItemId":"m","CollectionType":"movies","LibraryOptions":null}]"""
                else -> """{}"""
            }
        }
        val missingResult = assertIs<ClientResult.Failure>(missingOptions.setLibrary(account, "m", true))
        assertEquals(ErrorKind.INVALID_RESPONSE, missingResult.error.kind)
        assertEquals(0, posts, "setLibrary must not POST empty LibraryOptions when the server omitted them")

        val badFolders = clientFor { path ->
            when (path) {
                "Users/Me" -> """{"Policy":{"IsAdministrator":true}}"""
                "System/Configuration" -> configuration
                "Library/VirtualFolders" -> """{}"""
                "Items" -> """{"Items":"not-an-array"}"""
                else -> """[]"""
            }
        }
        assertEquals(ErrorKind.INVALID_RESPONSE, assertIs<ClientResult.Failure>(badFolders.load(account)).error.kind)
        assertEquals(ErrorKind.INVALID_RESPONSE, assertIs<ClientResult.Failure>(badFolders.setLibrary(account, "m", true)).error.kind)
        assertEquals(ErrorKind.INVALID_RESPONSE, assertIs<ClientResult.Failure>(badFolders.count(account, listOf("m"))).error.kind)

        val badRoot = clientFor { """[]""" }
        assertEquals(ErrorKind.INVALID_RESPONSE, assertIs<ClientResult.Failure>(badRoot.load(account)).error.kind)
        assertEquals(
            ErrorKind.INVALID_RESPONSE,
            assertIs<ClientResult.Failure>(badRoot.setOptions(account, PreviewOptions(false, PreviewGrid(8, 8), 10_000))).error.kind
        )
        assertEquals(ErrorKind.INVALID_RESPONSE, assertIs<ClientResult.Failure>(badRoot.count(account, listOf("m"))).error.kind)
        assertEquals(0, posts)
    }
}
