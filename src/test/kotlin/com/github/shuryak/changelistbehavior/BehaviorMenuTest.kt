package com.github.shuryak.changelistbehavior

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities

class BehaviorMenuTest {
    @Test
    fun switchingBothWaysRefreshesTheSameSubmenu() = SwingUtilities.invokeAndWait {
        val popup = JPopupMenu()
        val behavior = JMenu("Changelist Behavior").apply { isEnabled = false }
        val configure = JMenu("Configure Local Changes")
        popup.add(configure)
        popup.add(behavior)
        popup.selectionModel.selectedIndex = 0

        for (enabled in listOf(true, false, true)) {
            refreshBehaviorMenu(popup, behavior.text, enabled)
            assertSame(behavior, popup.getComponent(1))
            assertEquals(enabled, behavior.isEnabled)
            assertTrue(behavior.isVisible)
            assertTrue(configure.isEnabled)
            assertSame(configure, popup.getComponent(popup.selectionModel.selectedIndex))
        }
    }

    @Test
    fun leavesUnrelatedItemsAndNestedMenusUntouched() = SwingUtilities.invokeAndWait {
        val popup = JPopupMenu()
        val item = JMenuItem("Changelist Behavior")
        val nested = JMenu(item.text)
        val unrelated = JMenu("Other").apply { add(nested) }
        popup.add(item)
        popup.add(unrelated)
        refreshBehaviorMenu(popup, item.text, false)
        assertTrue(item.isEnabled)
        assertTrue(nested.isEnabled)
        assertTrue(unrelated.isEnabled)
    }
}
