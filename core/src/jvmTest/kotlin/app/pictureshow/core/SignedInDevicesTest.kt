/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.offline.offlineDownloadSetDevice
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class SignedInDevicesTest {
    private val account = Account(Server("s", "Home", "https://media.example", "12.0.0"), User("aa-1", "Sam"), "key", deviceId = "here")

    private val identity = ClientIdentity("TV", "here", "1")

    private fun http(answer: String, status: HttpStatusCode = HttpStatusCode.OK, seen: MutableList<String> = mutableListOf()) = HttpClient(
        MockEngine { request ->
            seen += "${request.method.value} ${request.url.encodedPath} ${request.url.parameters["id"].orEmpty()}".trim()
            respond(answer, status)
        }
    ) { expectSuccess = false }

    private suspend fun owns(answer: String, status: HttpStatusCode = HttpStatusCode.OK) =
        JellyfinClient(http(answer, status), identity).ownsServer(account)

    /** An owner taken for a guest would be let in by a code anybody in the room can read. */
    @Test
    fun aServerThatDoesNotSayIsNeverANo() = runBlocking {
        assertEquals(true, owns("""{"Policy":{"IsAdministrator":true}}"""))
        assertEquals(false, owns("""{"Policy":{"IsAdministrator":false}}"""))
        assertNull(owns("""{"Policy":{}}"""))
        assertNull(owns("{}"))
        assertNull(owns("", HttpStatusCode.InternalServerError))
    }

    @Test
    fun aViewerSeesTheirOwnDevicesOnly() = runBlocking {
        val seen = mutableListOf<String>()
        val answer = """[{"DeviceId":"1","DeviceName":"Phone","UserId":"aa1","LastActivityDate":"2026-12-20T10:00:00Z"},
            {"DeviceId":"2","DeviceName":"TV","UserId":"bb2","LastActivityDate":"2026-12-24T10:00:00Z"},
            {"DeviceId":"3","DeviceName":"Tablet","UserId":"aa-1","LastActivityDate":"2026-12-23T10:00:00Z"},
            {"DeviceId":"4","DeviceName":"Nobody's"}]"""
        val own = (DevicesClient(http(answer, seen = seen), identity).list(account, owner = false) as ClientResult.Success).value
        assertEquals(listOf("3", "1"), own.map { it.id })
        assertEquals(listOf("GET /Sessions"), seen)
        val lately = DevicesClient(http(answer), identity).list(account, owner = true, lately = true) as ClientResult.Success
        assertEquals(listOf("2", "3", "1"), lately.value.map { it.id })
    }

    @Test
    fun removingNamesTheOneDevice() = runBlocking {
        val seen = mutableListOf<String>()
        val phone = SignedInDevice("3", "Phone", "Pictureshow", "sam", null, "aa1")
        DevicesClient(http("", HttpStatusCode.NoContent, seen), identity).remove(account, phone)
        val downloads = offlineDownloadSetDevice("3", account.server.id, "aa1")
        assertEquals(listOf(downloads, "3").map { "DELETE /Devices $it" }, seen)
        seen.clear()
        DevicesClient(http("", HttpStatusCode.NoContent, seen), identity).remove(account, phone.copy(id = downloads))
        assertEquals(listOf("DELETE /Devices $downloads"), seen)
    }

    /** Most have no sign-in of their own for downloads. Jellyfin 12 answers 400 for one that isn't there, as a proxy may for any. */
    @Test
    fun removingHoldsOnlyWhenItIsGone() = runBlocking {
        val phone = SignedInDevice("3", "Phone", "Pictureshow", "Sam", null, "aa1")

        suspend fun remove(there: Set<String>) = DevicesClient(
            HttpClient(
                MockEngine { request ->
                    val id = request.url.parameters["id"].orEmpty()
                    respond(
                        "",
                        when {
                            request.method.value != "DELETE" && id in there -> HttpStatusCode.OK
                            request.method.value != "DELETE" -> HttpStatusCode.NotFound
                            id == "3" && there.isEmpty() -> HttpStatusCode.NoContent
                            else -> HttpStatusCode.BadRequest
                        }
                    )
                }
            ),
            identity
        ).remove(account, phone) is ClientResult.Success
        assertEquals(listOf(true, false), listOf(remove(there = emptySet()), remove(there = setOf("3"))))
    }

    /** A key left behind would let whoever was removed go on fetching films; one of a namesake is not theirs to lose. */
    @Test
    fun aDeviceAndItsDownloadsAreOne() {
        fun device(id: String, name: String, day: Int) = SignedInDevice(id, name, "Pictureshow", "sam", "2026-12-${day}T10:00:00Z", "aa1")
        val key = offlineDownloadSetDevice("phone", "s", "aa1")
        val list = listOf(
            device(key, "iPhone", 24),
            device("pixel", "Pixel 9", 22),
            device("old", "iPhone", 21),
            device("phone", "iPhone", 20),
            device("pictureshow-dl-1", "Pixel 9", 19),
            device("pictureshow-dl-2", "TV", 18),
            device("tv", "TV", 17),
            device("other-tv", "TV", 16)
        ).withDownloads("s")
        assertEquals(listOf("phone", "pixel", "old", "pictureshow-dl-1", "pictureshow-dl-2", "tv", "other-tv"), list.map { it.id })
        assertEquals("2026-12-24T10:00:00Z", list.first().lastHere)
        val known = KnownDevices(listOf("phone", "pixel", "old", "tv", "other-tv"), sinceMs = 0, wholeMs = 1)
        assertEquals(emptyList(), list.newSince(known, "phone", "Sam", nowMs = 0).new)
    }

    /** A name goes into a question, where line breaks and marks that turn the writing around could say something else. */
    @Test
    fun aNameIsOneLine() {
        val row = DeviceRow("1", name = "Pixel\n9 \u202Eis yours", app = "Pictureshow", user = "Sam", userId = "aa1")
        assertEquals("Pixel9 is yours", signedInDevices(listOf(row)).single().name)
        assertEquals("Pictureshow", signedInDevices(listOf(row.copy(name = " \u200B"))).single().name)
    }

    /** However many there are, nobody is asked about one that was there before; what is gone from the server isn't kept for ever. */
    @Test
    fun aLongListIsKnownWhole() {
        val list = (1..501).map { SignedInDevice("$it", "Phone", "Pictureshow", "sam", null) }
        val known = list.newSince(known = null, here = "here", user = "Sam", nowMs = 0).known
        assertEquals(emptyList(), list.newSince(known, "here", "Sam", nowMs = 1).new)
        val left = emptyList<SignedInDevice>().newSince(known + "last", "here", "Sam", nowMs = 2).known.ids
        assertEquals(500 to "last", left.size to left.last())
    }

    /** Somebody said yes to it here, so asking about it later would only frighten them; a namesake let in elsewhere is another matter. */
    @Test
    fun whoeverWasLetInHereIsKnownByItsIdAndNotByItsName() = runBlocking {
        val store = object : KnownDevicesStore {
            var known: KnownDevices? = KnownDevices(listOf("1"), sinceMs = 0, wholeMs = DAY)

            override fun known(account: Account) = known

            override fun keep(account: Account, known: KnownDevices) {
                this.known = known
            }
        }

        fun row(id: String, name: String) = """{"DeviceId":"$id","Id":"$id","DeviceName":"$name","Name":"$name","Client":"Pictureshow",
            "AppName":"Pictureshow","UserName":"Sam","LastUserName":"Sam","UserId":"aa1","LastUserId":"aa1"}"""

        suspend fun look(answer: String, nowMs: Long) =
            DevicesClient(http(answer), identity).lookForNew(account, owner = true, here = "here", store = store, nowMs = nowMs)
        store.know(account, "3")
        assertEquals(listOf("2"), look("[${row("1", "TV")},${row("3", "iPhone")},${row("2", "iPhone")}]", DAY + 1)?.devices?.map { it.id })
        store.known = null
        // Not the whole list, only the devices that were here lately.
        assertEquals(emptyList(), look("[${row("1", "TV")}]", 3 * DAY)?.devices)
        assertEquals(KnownDevices(listOf("1"), sinceMs = 3 * DAY), store.known, "Better than knowing nobody")
    }

    private companion object {
        const val DAY = 24 * 3_600_000L
    }
}
