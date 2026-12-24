package com.github.shuryak.changelistbehavior

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.editor.DiffContentVirtualFile
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.ide.DataManager
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.FileEditorWithTextEditors
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.EditorTabDiffPreview
import com.intellij.openapi.vcs.changes.ui.ChangesListView
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.util.ui.UIUtil
import javax.swing.JComponent
import javax.swing.SwingUtilities

class ChangelistListener(private val project: Project) : FileEditorManagerListener, ToolWindowManagerListener {
    override fun selectionChanged(event: FileEditorManagerEvent) {
        if (event.newEditor != null) project.dismissUsagePopupAfterNavigation()
        if (!project.followEditor) return
        project.rememberCommitPreview(event.oldEditor)
        if (event.newEditor != null) project.revealEditorFile()
    }

    override fun toolWindowShown(toolWindow: ToolWindow) {
        if (toolWindow.id == ToolWindowId.COMMIT || toolWindow.id == ToolWindowId.VCS) {
            project.revealEditorFile()
        }
    }
}

internal fun Project.rememberCommitPreview(editor: FileEditor?) {
    if (editor !is FileEditorWithTextEditors || !editor.isValid) return
    val tab = editor.file
    if (tab !is DiffContentVirtualFile || tab is ChainDiffVirtualFile) return
    val tree = ToolWindowManager.getInstance(this).visibleChanges() ?: return
    val context = DataManager.getInstance().getDataContext(tree)
    val preview = DiffDataKeys.EDITOR_TAB_DIFF_PREVIEW.getData(context) as? EditorTabDiffPreview ?: return
    service<PreviewHistory>().remember(editor, preview.previewFile)
}

// Returning to a diff may start loading its contents after the tab selection event.
class DiffReadyListener : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        if (request is ContentDiffRequest) context.project?.revealEditorFile(viewer.component)
    }
}

internal fun Project.revealEditorFile(diffComponent: JComponent? = null) {
    if (!followEditor) return
    val manager = ToolWindowManager.getInstance(this)
    manager.invokeLater {
        if (!followEditor) return@invokeLater
        val editor = FileEditorManager.getInstance(this).selectedEditor ?: return@invokeLater
        if (diffComponent != null && !SwingUtilities.isDescendingFrom(diffComponent, editor.component)) return@invokeLater
        val changes = manager.visibleChanges() ?: return@invokeLater
        service<PreviewHistory>().follow(changes, editor) { changes.selectFile(it) }
    }
}

// Commit can also be a tab in Version Control. Never open a hidden tool window.
internal fun ToolWindowManager.visibleChanges(): ChangesListView? =
    visibleChanges(ToolWindowId.COMMIT) ?: visibleChanges(ToolWindowId.VCS)

private fun ToolWindowManager.visibleChanges(id: String): ChangesListView? {
    val window = getToolWindow(id)?.takeIf { it.isVisible } ?: return null
    val panel = window.contentManagerIfCreated?.selectedContent?.component ?: return null
    return UIUtil.findComponentOfType(panel, ChangesListView::class.java)?.takeIf { it.isShowing }
}

internal fun FileEditor.localFile(): VirtualFile? = localTarget(file) {
    if (this is FileEditorWithTextEditors) filesToRefresh else emptyList()
}

internal fun localTarget(tab: VirtualFile?, diffFiles: () -> List<VirtualFile>): VirtualFile? {
    fun local(file: VirtualFile) = file.isValid && file.isInLocalFileSystem && !file.isDirectory
    if (tab != null && tab.isInLocalFileSystem) return tab.takeIf(::local)
    // A comparison of two unrelated local files has no unambiguous target.
    var target: VirtualFile? = null
    for (file in diffFiles()) {
        if (!local(file)) continue
        if (target != null && file != target) return null
        target = file
    }
    return target
}
