package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** AUTH-30, against a server that answers the way Jellyfin 12 does. */
class OwnAccountTest {
    private val account = Account(Server("s", "Test", "https://media.example.test/base", "12.0.0"), User("u", "Sam"), "fake-token")

    @Test
    fun aWrongCurrentPasswordChangesNothing() = runTest {
        var password = "right"
        val asked = mutableListOf<String>()
        val http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    asked += "${request.method.value} ${request.url}"
                    val sent = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    if (sent.getValue("CurrentPw").jsonPrimitive.content == password) {
                        password = sent.getValue("NewPw").jsonPrimitive.content
                        respond("", HttpStatusCode.NoContent)
                    } else {
                        respond("\"Invalid user or password entered.\"", HttpStatusCode.Forbidden)
                    }
                }
            }
        }
        val client = OwnAccountClient(http, ClientIdentity("Phone", "d", "1"))

        val refused = assertIs<ClientResult.Failure>(client.changePassword(account, "wrong", "new"))
        assertEquals(ErrorKind.INVALID_CREDENTIALS, refused.error.kind)
        assertEquals("right", password)
        // Asked once: no second try, and never the way that resets a password.
        assertEquals(listOf("${HttpMethod.Post.value} https://media.example.test/base/Users/Password?userId=u"), asked)

        assertIs<ClientResult.Success<Unit>>(client.changePassword(account, "right", "new"))
        assertEquals("new", password)
        http.close()
    }

    @Test
    fun aServerThatDoesNotSayMayNotIsReadAsNo() = runTest {
        var policy = """{"EnableUserPreferenceAccess":true}"""
        val http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    assertEquals(true, request.headers[HttpHeaders.Authorization]?.contains("fake-token"))
                    respond("""{"Name":"Sam","HasPassword":true,"PrimaryImageTag":"abc","Policy":$policy}""")
                }
            }
        }
        val client = OwnAccountClient(http, ClientIdentity("Phone", "d", "1"))
        assertEquals(true, assertIs<ClientResult.Success<OwnUser>>(client.read(account)).value.allowed)
        policy = "{}"
        assertEquals(false, assertIs<ClientResult.Success<OwnUser>>(client.read(account)).value.allowed)
        http.close()
    }
}
