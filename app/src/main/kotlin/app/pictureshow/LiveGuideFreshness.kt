/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.tr

/** One reference timestamp for the guide and every main Live TV destination. */
internal fun liveGuideFreshness(fetchedAt: Long?, offline: Boolean, time: LiveTime): String? = fetchedAt?.let {
    if (offline) {
        tr("Offline · last loaded {time}", "time" to time.clock(it))
    } else {
        // For translators: when the guide was last read: "Updated 9:41 PM".
        tr("Updated {time}", "time" to time.clock(it))
    }
}
