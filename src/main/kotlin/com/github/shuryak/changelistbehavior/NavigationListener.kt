package com.github.shuryak.changelistbehavior

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionResult
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileEditorManager
import java.lang.ref.WeakReference

private const val GOTO_DECLARATION_ONLY = "GotoDeclarationOnly"

// The IDE also queries declaration handlers for hover documentation. Only redirect
// a real navigation command. Its PSI lookup runs on a background thread.
@Service(Service.Level.PROJECT)
internal class DeclarationScope {
    private class Request(editor: Editor) {
        val source = WeakReference(editor)
        val offset = editor.caretModel.offset
    }

    @Volatile private var request: Request? = null

    fun begin(editor: Editor?) {
        request = editor?.takeUnless { it.isDisposed }?.let(::Request)
    }

    fun matches(editor: Editor, offset: Int): Boolean {
        val current = request ?: return false
        return current.source.get() === editor && current.offset == offset
    }

    fun end() {
        request = null
    }
}

class NavigationListener : AnActionListener {
    override fun beforeActionPerformed(action: AnAction, event: AnActionEvent) {
        when (event.actionManager.getId(action)) {
            IdeActions.ACTION_GOTO_DECLARATION, GOTO_DECLARATION_ONLY -> {
                val project = event.project ?: return
                if (project.preferDiff) {
                    project.service<DeclarationScope>().begin(event.getData(CommonDataKeys.EDITOR))
                }
                if (project.followEditor) {
                    project.rememberCommitPreview(FileEditorManager.getInstance(project).selectedEditor)
                }
            }
            IdeActions.ACTION_GOTO_BACK, IdeActions.ACTION_GOTO_FORWARD -> {
                val project = event.project ?: return
                if (project.followEditor) {
                    project.service<PreviewHistory>().beginNavigation(FileEditorManager.getInstance(project).selectedEditor)
                }
            }
        }
    }

    override fun afterActionPerformed(action: AnAction, event: AnActionEvent, result: AnActionResult) {
        when (event.actionManager.getId(action)) {
            IdeActions.ACTION_GOTO_DECLARATION, GOTO_DECLARATION_ONLY ->
                event.project?.takeUnless { it.isDisposed }?.getServiceIfCreated(DeclarationScope::class.java)?.end()
            IdeActions.ACTION_GOTO_BACK, IdeActions.ACTION_GOTO_FORWARD -> {
                val project = event.project?.takeUnless { it.isDisposed } ?: return
                val history = project.getServiceIfCreated(PreviewHistory::class.java) ?: return
                val destination = if (result.isPerformed && project.followEditor) {
                    FileEditorManager.getInstance(project).selectedEditor
                } else null
                if (history.endNavigation(destination)) project.revealEditorFile()
            }
        }
    }
}
