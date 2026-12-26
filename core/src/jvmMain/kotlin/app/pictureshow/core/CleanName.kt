/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.join.JoinSession

internal actual fun cleanName(name: String?): String = JoinSession.clean(name)
