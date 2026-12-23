package com.github.shuryak.changelistbehavior

import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.LangDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.usages.UsageView
import java.awt.KeyboardFocusManager
import javax.swing.JTable
import javax.swing.SwingUtilities

class UsagePopupActivity : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        // The editor event multicaster is shared by all projects.
        service<UsageCaretListener>()
    }
}

@Service
internal class UsageCaretListener : CaretListener, Disposable {
    init {
        EditorFactory.getInstance().eventMulticaster.addCaretListener(this, this)
    }

    override fun caretPositionChanged(event: CaretEvent) {
        event.editor.project?.dismissUsagePopupAfterNavigation(event.editor)
    }

    override fun dispose() = Unit
}

// Switching files and jumping within the current editor produce different events.
// Moving through the results can also move a caret in the popup's preview editor.
internal fun Project.dismissUsagePopupAfterNavigation(editor: Editor? = null) {
    val table = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner as? JTable ?: return
    if (isDisposed || !table.isShowing || table.selectedRow < 0) return
    val popup = PopupUtil.getPopupContainerFor(table) ?: return
    if (editor != null) {
        val selected = FileEditorManager.getInstance(this).selectedEditor ?: return
        if (!SwingUtilities.isDescendingFrom(editor.contentComponent, selected.component)) return
    }

    ApplicationManager.getApplication().invokeLater({
        if (isDisposed || !table.isShowing || popup.isDisposed) return@invokeLater
        val manager = DataManager.getInstance()
        val context = manager.getDataContext(table)
        if (!isUsagePopup(context, popup)) return@invokeLater
        val owner = CommonDataKeys.PROJECT.getData(context)
            ?: popup.owner?.let { CommonDataKeys.PROJECT.getData(manager.getDataContext(it)) }
        if (owner === this && (preferDiff || followEditor)) popup.cancel()
    }, ModalityState.any())
}

internal fun isUsagePopup(context: DataContext, popup: JBPopup): Boolean =
    !popup.isDisposed && popup.isVisible &&
        LangDataKeys.POSITION_ADJUSTER_POPUP.getData(context) === popup &&
        UsageView.USAGE_VIEW_KEY.getData(context) != null
