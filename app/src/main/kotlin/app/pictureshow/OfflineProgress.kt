/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.offline.OfflineProgressRemote
import app.pictureshow.core.offline.OfflineUserDataWrite
import app.pictureshow.core.tr
import java.io.IOException

internal class OfflineApiProgressRemote(private val api: OfflineApi) : OfflineProgressRemote {
    override suspend fun sameViewer(account: Account) = api.sameViewer(account)
    override suspend fun read(account: Account, itemId: String) = api.userData(account, itemId)
    override suspend fun write(account: Account, itemId: String, write: OfflineUserDataWrite): Int? = try {
        api.writeUserData(account, itemId, write)
        200
    } catch (e: OfflineApiException) {
        e.status
    } catch (e: IOException) {
        null
    }
}

/** What a viewer hears after leaving a local viewing (P-11): progress reached the server, or it's kept here until the server is back. */
internal val OFFLINE_PROGRESS_KEPT get() = tr("Progress saved on this phone. It syncs when your server is back.")
