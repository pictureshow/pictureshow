/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction

/** Closes a bottom sheet the way a screen reader does, by its grab bar: a sheet has no Done of its own. */
internal fun ComposeTestRule.closeTouchSheet() {
    onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss), useUnmergedTree = true)
        .performSemanticsAction(SemanticsActions.Dismiss) { it() }
}
