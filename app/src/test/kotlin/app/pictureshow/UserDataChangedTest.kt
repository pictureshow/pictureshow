/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.AccountStore
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.parseUserDataChanged
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** PLAY-62: the server's UserDataChanged message reaches open pages, except where this device's own report is settling. */
class UserDataChangedTest {
    private fun session() = CatalogSession(
        CatalogModelsTest.FakeCatalog(),
        AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
    )

    @Test fun aChangeMadeElsewhereReachesOpenPagesButNotAnItemThisDeviceIsStillReporting() {
        val message = """{"MessageType":"UserDataChanged","Data":{"UserId":"AB-CD","UserDataList":[
            {"ItemId":"E6-00","PlaybackPositionTicks":6000000000,"Played":false,"PlayCount":1,"IsFavorite":false,"Key":"x"},
            {"ItemId":"e7","PlaybackPositionTicks":9000000000,"Played":false},
            {"PlaybackPositionTicks":1}
        ]},"MessageId":"m"}"""
        val change = requireNotNull(parseUserDataChanged(message))
        assertEquals("abcd", change.userId)
        assertEquals(setOf("e600", "e7"), change.items.keys)
        assertEquals(ItemUserData(playbackPositionTicks = 6_000_000_000L, playCount = 1), change.items["e600"])
        assertNull(parseUserDataChanged("""{"MessageType":"Play","Data":{}}"""))
        assertNull(parseUserDataChanged("not json"))

        val catalog = session()
        catalog.playbackPending("e7")
        val before = catalog.changes.value.revision
        catalog.userDataChanged(change.items)
        val after = catalog.changes.value
        assertEquals(before + 1, after.revision)
        assertEquals(6_000_000_000L, after.users["e600"]?.playbackPositionTicks)
        assertNull(after.users["e7"], "this device's own report decides e7 until it settles")
    }
}
