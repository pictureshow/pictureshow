/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.graphics.toPixelMap
import app.pictureshow.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.*
import kotlin.test.*

class DesktopHomeFramesTest {
    private val item = MediaItem("movie", "Movie", "Movie")
    private val account = Account(Server("demo", "Demo", "https://media.example.org", "12"), User("viewer", "Viewer"), "fixture")
    private val identity = ClientIdentity("Desktop", "fixture")
    private val tile = TrickplayTile(TrickplayInfo(width = 24, height = 20), sheet = 0, column = 1, row = 0)
    private val target = ResumeTrickplayTarget("source", tile, 1000)

    private fun sheet(): ByteArray {
        val sheet = BufferedImage(48, 20, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        g.color = Color.RED
        g.fillRect(0, 0, 24, 20)
        g.color = Color.BLUE
        g.fillRect(24, 0, 24, 20)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(sheet, "jpeg", it) }.toByteArray()
    }

    @Test fun cropsTheRequestedCellAndUsesOnlyViewerAuthorizedArtwork(): Unit = runBlocking {
        var reads = 0
        HttpClient(MockEngine { request ->
            reads++
            assertEquals(AuthorizationHeader.build(identity.forAccount(account), account.accessToken), request.headers[HttpHeaders.Authorization])
            respond(sheet())
        }).use { client ->
            val frames = DesktopHomeFrames(account, client, identity)
            assertNull(frames.read(item.copy(type = "Playlist"), target))
            assertEquals(0, reads)
            val bitmap = assertNotNull(frames.read(item, target))
            assertEquals(24, bitmap.width)
            assertEquals(20, bitmap.height)
            assertTrue(bitmap.toPixelMap()[12, 10].blue > .9f)
            assertSame(bitmap, frames.cached(HomeFrameKey(item.id, target.sourceId, tile)))
            assertSame(bitmap, frames.read(item, target.copy(positionMs = target.positionMs + 1)))
            assertEquals(1, reads)
            assertNull(frames.read(item, target.copy(tile = tile.copy(column = 2))))
        }
    }

    @Test fun oversizedChunkedSheetsAndCancelledReadsLeaveThePermitUsable(): Unit = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var reads = 0
        HttpClient(MockEngine {
            when (++reads) {
                1 -> { entered.complete(Unit); awaitCancellation() }
                2 -> respond(sheet().copyOf(8 * 1024 * 1024 + 1))
                else -> respond(sheet())
            }
        }).use { client ->
            val frames = DesktopHomeFrames(account, client, identity)
            val pending = launch { frames.read(item, target) }
            entered.await()
            pending.cancelAndJoin()
            assertNull(frames.read(item, target))
            assertNotNull(frames.read(item, target))
        }
    }
}
