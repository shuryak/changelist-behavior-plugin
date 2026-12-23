package com.github.shuryak.changelistbehavior.ide

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.vcs.changes.ui.ChangesListView
import com.intellij.util.ui.UIUtil
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.MenuElement
import javax.swing.MenuSelectionManager

internal suspend fun Scenario.findTree() {
    val commit = checkNotNull(ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.COMMIT))
    commit.show()
    await("Commit tree") {
        val panel = commit.contentManager.selectedContent?.component ?: return@await false
        val view = UIUtil.findComponentOfType(panel, ChangesListView::class.java) ?: return@await false
        val path = changes.getChange(caller)?.afterRevision?.file ?: return@await false
        if (!view.isShowing || !view.containsFile(path)) return@await false
        tree = view
        true
    }
}

internal suspend fun Scenario.checkMenu() {
    val select = actions.getAction("ChangelistBehavior.SelectOpenedFile") as ToggleAction
    val diff = actions.getAction("ChangelistBehavior.PreferDiff") as ToggleAction
    toggle("SelectOpenedFile", true)
    toggle("PreferDiff", false)
    val header = checkNotNull(ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.COMMIT)).component
    val group = actions.getAction("CommitView.GearActions") as ActionGroup
    val menu = actions.createActionPopupMenu(ActionPlaces.TOOLWINDOW_POPUP, group)
    menu.setTargetComponent(header)
    val popup = menu.component
    popup.show(header, 10, 10)
    try {
        val items = popup.components.filterIsInstance<JMenuItem>()
        val configure = items.single { it.text == "Configure Local Changes" } as JMenu
        val behavior = items.single { it.text == "Changelist Behavior" } as JMenu
        check(items.indexOf(behavior) == items.indexOf(configure) + 1)
        val selection = MenuSelectionManager.defaultManager()
        selection.selectedPath = arrayOf<MenuElement>(popup, configure, configure.popupMenu)
        for (staging in listOf(true, false)) {
            perform(if (staging) "Git.Stage.Enable" else "Git.Stage.Disable", header)
            await("same open menu, staging=$staging") {
                changes.areChangeListsEnabled() != staging && behavior.isEnabled != staging
            }
            check(popup.isShowing && behavior.parent === popup && behavior.isVisible)
            check(select.isSelected(event(select, header)) == !staging)
            check(!diff.isSelected(event(diff, header)))
            if (staging) {
                select.setSelected(event(select, header), false)
                diff.setSelected(event(diff, header), true)
            }
        }
        selection.selectedPath = arrayOf<MenuElement>(popup, behavior, behavior.popupMenu)
        await("enabled submenu") {
            val children = behavior.menuComponents.filterIsInstance<JMenuItem>()
            children.size == 2 && children.all { it.isEnabled }
        }
    } finally {
        MenuSelectionManager.defaultManager().clearSelectedPath()
        popup.isVisible = false
    }
    findTree()
    println("IDE PASS live menu, staging and project preferences")
}
