/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.pictureshow.core.Account
import app.pictureshow.core.CatalogService
import app.pictureshow.core.JellyfinClient
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.SearchService
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.UserConfigurationService
import app.pictureshow.core.music.MusicService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import java.lang.reflect.Modifier
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class PersistentIdentityServiceTest {
    /**
     * Service interfaces give optional reads empty defaults. The app's facade must explicitly override and forward
     * every method of every interface it implements (JellyfinService, CatalogService, SearchService, MusicService,
     * UserConfigurationService, and any added later or pulled out into a parent interface); a missed override
     * quietly returns the default in the real app (as Kotlin generates a delegating bridge to `$DefaultImpls` or
     * inherits a JVM default method).
     */
    @Test
    fun forwardsEveryServiceInterfaceMethodWithoutDefaultFallback() {
        val interfaces = allInterfaces(PersistentIdentityService::class.java)
        val clientInterfaces = allInterfaces(JellyfinClient::class.java)
        assertTrue(
            interfaces.containsAll(clientInterfaces),
            "PersistentIdentityService must implement every JellyfinClient service interface: " +
                "missing=${(clientInterfaces - interfaces.toSet()).map(Class<*>::getSimpleName)}"
        )
        assertTrue(
            interfaces.containsAll(
                listOf(
                    JellyfinService::class.java,
                    CatalogService::class.java,
                    SearchService::class.java,
                    MusicService::class.java,
                    UserConfigurationService::class.java
                )
            ),
            "interfaces found: ${interfaces.map(Class<*>::getSimpleName)}"
        )
        val missing = unforwardedMethods(PersistentIdentityService::class.java, interfaces)
        assertEquals(emptyList(), missing, "PersistentIdentityService must declare every service interface method")

        // When compiled without -Xjvm-default=all, Kotlin generates a bridge in PersistentIdentityService.class that
        // delegates un-overridden methods to <Interface>$DefaultImpls. Reject any DefaultImpls reference in bytecode.
        val bytecode = requireNotNull(
            PersistentIdentityService::class.java.getResourceAsStream("PersistentIdentityService.class")
        ).readBytes().toString(Charsets.ISO_8859_1)
        interfaces.forEach { iface ->
            val marker = "${iface.simpleName}\$DefaultImpls"
            assertFalse(
                bytecode.contains(marker),
                "PersistentIdentityService delegates at least one ${iface.simpleName} method to $marker instead of forwarding it"
            )
        }
    }

    /** F3b finding 8: prove the guard catches a same-name, same-arity default overload (missed when matching count only). */
    private interface OverloadedService {
        fun fetch(id: String): Int = 0

        fun fetch(id: Int): Int = 0
    }

    private class PartialOverloadForwarder : OverloadedService {
        override fun fetch(id: String): Int = 1
    }

    @Test
    fun guardCatchesUnforwardedSameNameSameArityOverload() {
        val missing = unforwardedMethods(
            PartialOverloadForwarder::class.java,
            allInterfaces(PartialOverloadForwarder::class.java)
        )
        assertEquals(listOf("OverloadedService.fetch(int)"), missing)
    }

    @Test
    fun forwardsLibraryResumeNextUpAndFavoritePeopleToHttpClient() = runTest {
        val dir = Files.createTempDirectory("identity-forward").toFile()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val preferences = PreferenceDataStoreFactory.create(scope = scope) { dir.resolve("id.preferences_pb") }
        val paths = mutableListOf<String>()
        val http = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        paths += request.url.encodedPath
                        respond("""{"Items":[],"TotalRecordCount":0}""")
                    }
                }
            )
        )
        try {
            val service = PersistentIdentityService(http, DeviceIdentityStore(preferences), { "Test TV" })
            val account = Account(
                Server("s", "Test", "https://media.example.test", "12"),
                User("u", "Viewer"),
                "token",
                deviceId = "dev-1"
            )
            service.libraryResume(account, "lib-movies")
            service.libraryNextUp(account, "lib-tv")
            service.favoritePeople(account, limit = 10)

            assertTrue(paths.any { it.endsWith("/UserItems/Resume") }, "libraryResume must hit /UserItems/Resume: $paths")
            assertTrue(paths.any { it.endsWith("/Shows/NextUp") }, "libraryNextUp must hit /Shows/NextUp: $paths")
            assertTrue(paths.any { it.endsWith("/Persons") }, "favoritePeople must hit /Persons: $paths")
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun unforwardedMethods(impl: Class<*>, interfaces: List<Class<*>>): List<String> {
        val declared = impl.declaredMethods
            .filter { !it.isSynthetic && !it.isBridge && Modifier.isPublic(it.modifiers) }
            .map { it.name to it.parameterTypes.toList() }
            .toSet()
        return interfaces.flatMap { iface ->
            // getMethods includes what the interface inherits from its own parents.
            iface.methods
                .filter { !it.isSynthetic && !it.isBridge && !Modifier.isStatic(it.modifiers) }
                .map {
                    val params = it.parameterTypes.joinToString(",") { type -> type.simpleName }
                    "${it.declaringClass.simpleName}.${it.name}($params)" to (it.name to it.parameterTypes.toList())
                }
                .filterNot { (_, sig) -> sig in declared }
                .map { it.first }
        }.distinct()
    }

    /** Every interface [type] implements, directly or through other interfaces, in declaration order. */
    private fun allInterfaces(type: Class<*>): List<Class<*>> {
        val found = linkedSetOf<Class<*>>()
        fun visit(iface: Class<*>) {
            if (found.add(iface)) iface.interfaces.forEach(::visit)
        }
        type.interfaces.forEach(::visit)
        return found.toList()
    }
}
