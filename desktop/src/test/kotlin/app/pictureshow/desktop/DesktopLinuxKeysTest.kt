/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.awt.event.KeyEvent
import kotlin.test.*

/** The film's own window on Linux reads keys itself; a wrong one there does something else and says nothing. */
class DesktopLinuxKeysTest {
    @Test fun aKeyIsWhatItMeansAndNotWhereItSits() {
        // An on-screen keyboard may give Space the number a real board gives Escape.
        assertEquals(KeyEvent.VK_SPACE, linuxKeyCode(1, 0x20)); assertEquals(' ', linuxKeyChar(1, 0x20, false))
        assertEquals(KeyEvent.VK_RIGHT, linuxKeyCode(2, 0xff53)); assertEquals(KeyEvent.CHAR_UNDEFINED, linuxKeyChar(2, 0xff53, false))
        // French layout: the key where a US board has ; types m.
        assertEquals(KeyEvent.VK_M, linuxKeyCode(39, 'm'.code))
        assertEquals('?', linuxKeyChar(50, '?'.code, true))
        assertEquals(KeyEvent.VK_TAB, linuxKeyCode(15, 0xfe20), "Shift+Tab has a name of its own")
    }

    @Test fun withoutTheLayoutLibraryTheUsBoardStands() {
        assertEquals(KeyEvent.VK_ESCAPE, linuxKeyCode(1, 0)); assertEquals(KeyEvent.VK_SPACE, linuxKeyCode(57, 0)); assertEquals(KeyEvent.VK_LEFT, linuxKeyCode(105, 0))
        assertEquals(KeyEvent.VK_F, linuxKeyCode(33, 0)); assertEquals('?', linuxKeyChar(53, 0, true)); assertEquals(KeyEvent.VK_OPEN_BRACKET, linuxKeyCode(26, 0))
    }
}
