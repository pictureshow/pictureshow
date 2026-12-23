/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction

/** Home → the account in the side menu → Switch user, the one way to the chooser once Home has shelves (AUTH-10). */
internal fun ComposeTestRule.switchUser() {
    onNodeWithTag("home:account").performSemanticsAction(SemanticsActions.OnClick) { it() }
    waitForIdle()
    onNodeWithTag("home:account:switch-user").performSemanticsAction(SemanticsActions.OnClick) { it() }
    waitForIdle()
}
