/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.*

class DesktopOneWindowTest {
    private val directory = Files.createTempDirectory("pictureshow-one-").toFile()

    @Test fun aSecondStartShowsTheOpenWindowAndEnds() {
        val first = assertNotNull(DesktopOneWindow.claim(directory)?.held)
        val shown = AtomicInteger()
        first.show = { shown.incrementAndGet(); true }
        assertNull(DesktopOneWindow.claim(directory))
        assertEquals(1, shown.get())
        first.close()
        assertNotNull(DesktopOneWindow.claim(directory)?.held).close()
    }

    @Test fun aStartWhileItClosesWaitsAndThenOpens() {
        val first = assertNotNull(DesktopOneWindow.claim(directory)?.held)
        first.show = { false }
        thread { Thread.sleep(500); first.close() }
        assertNotNull(DesktopOneWindow.claim(directory)?.held).close()
    }

    @Test fun theInstallerClosesTheOpenWindowAndWaitsForIt() {
        assertTrue(DesktopOneWindow.closeOpen(directory))
        val first = assertNotNull(DesktopOneWindow.claim(directory)?.held)
        val asked = AtomicInteger()
        first.quit = { if (asked.incrementAndGet() == 1) thread { Thread.sleep(500); first.close() } }
        assertTrue(DesktopOneWindow.closeOpen(directory))
        assertTrue(asked.get() >= 1)
        assertNotNull(DesktopOneWindow.claim(directory)?.held).close()
    }

    @Test fun oneThatNeverAnswersDoesNotKeepTheViewerOut() {
        val first = assertNotNull(DesktopOneWindow.claim(directory)?.held)
        first.show = { false }
        val second = assertNotNull(DesktopOneWindow.claim(directory, patienceMs = 300))
        assertNull(second.held)
        first.close()
    }
}
