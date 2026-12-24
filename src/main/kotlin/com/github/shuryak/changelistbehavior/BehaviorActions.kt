package com.github.shuryak.changelistbehavior

import com.intellij.ide.DataManager
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.ui.PlaceProvider
import javax.swing.JMenu
import javax.swing.JPopupMenu
import javax.swing.MenuSelectionManager

internal const val BEHAVIOR_GROUP_ID = "ChangelistBehavior.Group"
private const val FOLLOW_EDITOR = "com.github.shuryak.changelistbehavior.enabled"
private const val PREFER_DIFF = "com.github.shuryak.changelistbehavior.preferDiff"

internal val Project.changelistsEnabled: Boolean
    get() = !isDisposed && ChangeListManager.getInstance(this).areChangeListsEnabled()

// Keep preferences intact when the project switches commit modes.
private fun Project.enabled(key: String) =
    !isDisposed && PropertiesComponent.getInstance(this).getBoolean(key, false) && changelistsEnabled

internal val Project.followEditor: Boolean get() = enabled(FOLLOW_EDITOR)
internal val Project.preferDiff: Boolean get() = enabled(PREFER_DIFF)

class BehaviorGroup : DefaultActionGroup(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isVisible = true
        e.presentation.isEnabled = e.project?.changelistsEnabled == true
    }
}

// A toggle can keep the tool window popup open. The IDE updates the toggle
// items in that popup, but does not rerun update() for sibling submenus.
class ChangelistMenuListener(private val project: Project) : ChangeListListener {
    override fun changeListAvailabilityChanged() {
        ApplicationManager.getApplication().invokeLater({
            if (project.isDisposed) return@invokeLater
            project.getServiceIfCreated(PreviewHistory::class.java)?.clear()
            val path = MenuSelectionManager.defaultManager().selectedPath
            val popup = path.firstOrNull() as? JPopupMenu ?: return@invokeLater
            if ((popup as? PlaceProvider)?.place != ActionPlaces.TOOLWINDOW_POPUP) return@invokeLater
            val invoker = popup.invoker ?: return@invokeLater
            val context = DataManager.getInstance().getDataContext(invoker)
            if (CommonDataKeys.PROJECT.getData(context) !== project) return@invokeLater
            val group = ActionManager.getInstance().getAction(BEHAVIOR_GROUP_ID) ?: return@invokeLater
            val title = group.templatePresentation.text ?: return@invokeLater
            refreshBehaviorMenu(popup, title, project.changelistsEnabled)
        }, ModalityState.any())
    }
}

internal fun refreshBehaviorMenu(popup: JPopupMenu, title: String, enabled: Boolean) {
    val menu = popup.components.filterIsInstance<JMenu>().singleOrNull { it.text == title } ?: return
    menu.isEnabled = enabled
}

abstract class ChangelistToggleAction : ToggleAction(), DumbAware {
    protected abstract val key: String

    final override fun getActionUpdateThread() = ActionUpdateThread.BGT

    final override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabled = e.project?.changelistsEnabled == true
    }

    final override fun isSelected(e: AnActionEvent) = e.project?.enabled(key) == true

    final override fun setSelected(e: AnActionEvent, state: Boolean) {
        val project = e.project ?: return
        if (!project.changelistsEnabled) return
        PropertiesComponent.getInstance(project).setValue(key, state, false)
        if (key == FOLLOW_EDITOR) {
            if (state) project.revealEditorFile()
            else project.getServiceIfCreated(PreviewHistory::class.java)?.clear()
        }
    }
}

class SelectOpenedFileAction : ChangelistToggleAction() {
    override val key get() = FOLLOW_EDITOR
}

class PreferDiffAction : ChangelistToggleAction() {
    override val key get() = PREFER_DIFF
}
