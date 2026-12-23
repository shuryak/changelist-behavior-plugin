package com.github.shuryak.changelistbehavior.ide

import com.intellij.openapi.ui.popup.util.PopupUtil
import kotlinx.coroutines.delay
import java.awt.Desktop
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JTable
import javax.swing.SwingUtilities

private enum class Gesture(val symbol: String, val row: Int, val line: Int) {
    ENTER("value", 1, 3),
    DOUBLE_CLICK("local", 0, 30),
}

internal suspend fun Scenario.checkShowUsages() {
    for (gesture in Gesture.entries) {
        val editor = open(target)
        val window = SwingUtilities.getWindowAncestor(tree)
        if (!window.isActive && Desktop.isDesktopSupported() &&
            Desktop.getDesktop().isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
            Desktop.getDesktop().requestForeground(true)
        }
        window.toFront()
        editor.contentComponent.requestFocus()
        await("editor before $gesture") { focus === editor.contentComponent }
        editor.caretModel.moveToOffset(editor.document.text.indexOf(gesture.symbol))
        perform("ShowUsages", editor.contentComponent)
        await("Show Usages table for $gesture") { (focus as? JTable)?.rowCount == 2 }
        val table = focus as JTable
        val popup = checkNotNull(PopupUtil.getPopupContainerFor(table))
        if (gesture == Gesture.ENTER) {
            toggle("SelectOpenedFile", false)
            toggle("PreferDiff", false)
            editor.caretModel.moveToOffset(0)
            delay(100)
            check(popup.isVisible) { "Inactive plugin dismissed Show Usages" }
            toggle("PreferDiff", true)
        } else {
            toggle("SelectOpenedFile", true)
            toggle("PreferDiff", false)
        }
        val row = gesture.row
        table.setRowSelectionInterval(row, row)
        delay(350) // Allow the deferred preview to update.
        check(popup.isVisible) { "Browsing closed Show Usages before $gesture" }
        check(manager.selectedTextEditor === editor) { "Browsing opened another editor" }
        await("usage table focus for $gesture") { focus === table }
        if (gesture == Gesture.ENTER) {
            table.dispatchEvent(KeyEvent(table, KeyEvent.KEY_PRESSED, System.currentTimeMillis(),
                0, KeyEvent.VK_ENTER, '\n'))
        } else {
            val cell = table.getCellRect(row, 0, true)
            for (click in 1..2) {
                for (event in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
                    table.dispatchEvent(MouseEvent(table, event, System.currentTimeMillis(), 0,
                        cell.x + cell.width / 2, cell.y + cell.height / 2, click, false, MouseEvent.BUTTON1))
                }
            }
        }
        val destination = if (gesture == Gesture.ENTER) caller else target
        await("Show Usages $gesture") {
            !popup.isVisible && manager.selectedEditor?.file == destination &&
                manager.selectedTextEditor?.caretModel?.logicalPosition?.line == gesture.line - 1
        }
        toggle("SelectOpenedFile", true)
        toggle("PreferDiff", true)
        println("IDE PASS Show Usages $gesture")
    }
}
