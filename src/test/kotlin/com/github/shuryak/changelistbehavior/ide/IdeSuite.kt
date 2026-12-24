package com.github.shuryak.changelistbehavior.ide

import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.FileEditorWithTextEditors
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.EditorTabDiffPreview
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesListView
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.nio.file.Path
import kotlin.io.path.writeText

class IdeSuite : ProjectActivity {
    override suspend fun execute(project: Project) {
        val fixture = System.getProperty("changelist.test.project") ?: return
        if (project.basePath != fixture) return
        val code = try {
            val scenario = readAction { Scenario(project) }
            withContext(Dispatchers.EDT) { scenario.run() }
            Path.of(fixture).parent.resolve("passed").writeText("OK")
            println("IDE PASS")
            0
        } catch (error: Throwable) {
            error.printStackTrace()
            1
        }
        val app = ApplicationManager.getApplication()
        app.invokeLater { app.exit(true, true, false, code) }
    }
}

internal val focus get() = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner

internal suspend fun await(description: String, timeoutSeconds: Int = 20, condition: () -> Boolean) {
    repeat(timeoutSeconds * 20) {
        if (condition()) return
        delay(50)
    }
    error("Timed out waiting for $description, focus = $focus")
}

internal class Scenario(val project: Project) {
    val manager = FileEditorManager.getInstance(project)
    val changes = ChangeListManager.getInstance(project)
    val actions = ActionManager.getInstance()
    val caller = file("Caller.java")
    val target = file("Target.java")
    val unchanged = file("Unchanged.java")
    lateinit var tree: ChangesListView
    val selected get() = ((tree.lastSelectedPathComponent as? ChangesBrowserNode<*>)?.userObject as? Change)
        ?.afterRevision?.file?.virtualFile

    private fun file(name: String) = checkNotNull(
        LocalFileSystem.getInstance().findFileByPath("${project.basePath}/src/$name")
    ) { "Missing fixture $name" }

    fun event(action: AnAction, component: Component = tree): AnActionEvent =
        AnActionEvent.createEvent(
            action,
            DataManager.getInstance().getDataContext(component),
            action.templatePresentation.clone(),
            ActionPlaces.MAIN_MENU,
            ActionUiKind.NONE,
            null,
        )

    suspend fun perform(id: String, component: Component = tree) {
        // Opening the first Java file can schedule another indexing pass.
        await("indexing before $id", timeoutSeconds = 90) { !DumbService.isDumb(project) }
        val action = checkNotNull(actions.getAction(id)) { "Missing action $id" }
        check(ActionUtil.performAction(action, event(action, component)).isPerformed) { "Failed to run $id" }
    }

    fun toggle(id: String, state: Boolean) {
        val action = actions.getAction("ChangelistBehavior.$id") as ToggleAction
        val e = event(action)
        action.setSelected(e, state)
        check(action.isSelected(e) == state)
    }

    suspend fun open(file: VirtualFile): Editor {
        val editor = checkNotNull(manager.openTextEditor(OpenFileDescriptor(project, file, 0), true))
        await("editor for ${file.name}") { manager.selectedTextEditor === editor }
        return editor
    }

    fun currentSide(file: VirtualFile): Editor? {
        val tab = manager.selectedEditor as? FileEditorWithTextEditors ?: return null
        val document = FileDocumentManager.getInstance().getDocument(file)
        return tab.embeddedEditors.singleOrNull { it.document === document }
    }

    suspend fun run() {
        val windows = ToolWindowManager.getInstance(project)
        await("Git and Commit", timeoutSeconds = 90) {
            !DumbService.isDumb(project) && changes.getChange(caller) != null &&
                changes.getChange(target) != null && windows.getToolWindow(ToolWindowId.COMMIT) != null
        }
        if (!changes.areChangeListsEnabled()) {
            val header = checkNotNull(windows.getToolWindow(ToolWindowId.COMMIT)).component
            perform("Git.Stage.Disable", header)
            await("Changelists mode") { changes.areChangeListsEnabled() }
        }
        findTree()
        manager.openFiles.forEach(manager::closeFile)
        checkGitIndex()
        checkShowUsages()
        checkEditorTracking()
        checkDiffAndBack(preferDiff = true)
        checkDiffAndBack(preferDiff = false)
        checkFallbacks()
        checkMenu()
    }

    private suspend fun checkEditorTracking() {
        open(caller)
        await("Caller selected") { selected == caller }
        open(target)
        await("Target selected") { selected == target }
        open(unchanged)
        delay(150)
        check(selected == target && !tree.isFocusOwner)
        println("IDE PASS follow editor")
    }

    private suspend fun checkDiffAndBack(preferDiff: Boolean) {
        toggle("PreferDiff", preferDiff)
        manager.openFiles.forEach(manager::closeFile)
        tree.selectFile(caller)
        val context = DataManager.getInstance().getDataContext(tree)
        val preview = DiffDataKeys.EDITOR_TAB_DIFF_PREVIEW.getData(context) as EditorTabDiffPreview
        check(preview.openPreview(true))
        await("Caller diff") { currentSide(caller) != null && manager.selectedEditor?.file == preview.previewFile }
        val original = checkNotNull(manager.selectedEditor)
        val source = currentSide(caller)!!
        val initialOffset = source.document.text.indexOf("value")
        source.caretModel.moveToOffset(initialOffset)
        source.contentComponent.requestFocus()
        perform(IdeActions.ACTION_GOTO_DECLARATION, source.contentComponent)
        if (preferDiff) {
            await("working copy of Target at line 28") {
                manager.selectedEditor?.file is ChainDiffVirtualFile &&
                    currentSide(target)?.caretModel?.logicalPosition?.line == 27
            }
            check(!manager.isFileOpen(target)) { "Opened source in addition to the declaration diff" }
        } else {
            await("source tab for Target") { manager.selectedEditor?.file == target }
        }
        await("Target selected after jump") { selected == target }
        check(original.filesToRefresh.contains(caller) && !original.filesToRefresh.contains(target)) {
            "Following the destination replaced the background Commit preview"
        }

        val duringBack = mutableListOf<VirtualFile>()
        val connection = project.messageBus.connect()
        try {
            connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    event.newEditor?.file?.let(duringBack::add)
                }
            })
            val destination = if (preferDiff) currentSide(target) else manager.selectedTextEditor
            perform(IdeActions.ACTION_GOTO_BACK, checkNotNull(destination).contentComponent)
            await("Back to Caller") {
                manager.selectedEditor === original && selected == caller &&
                    currentSide(caller)?.caretModel?.offset == initialOffset
            }
            check(duringBack.isNotEmpty() && duringBack.all { it == original.file }) {
                "Unexpected tab selection during Back: $duringBack"
            }
        } finally {
            connection.disconnect()
        }
        println("IDE PASS declaration and Back, preferDiff=$preferDiff")
        toggle("PreferDiff", true)
    }
}
