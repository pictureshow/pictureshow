/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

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
    }

    @Test
    fun removingNamesTheOneDevice() = runBlocking {
        val seen = mutableListOf<String>()
        DevicesClient(http("", HttpStatusCode.NoContent, seen), identity).remove(account, "3")
        assertEquals(listOf("DELETE /Devices 3"), seen)
    }
}
