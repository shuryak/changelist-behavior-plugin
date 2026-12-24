package com.github.shuryak.changelistbehavior.ide

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesGroupingSupport
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import javax.swing.tree.TreePath

internal suspend fun Scenario.checkGitIndex() {
    val menu = actions.getAction("ChangesViewPopupMenu") as ActionGroup
    tree.selectFile(caller)
    await("file selected for Git menu") { selected == caller }
    val commit = checkNotNull(ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.COMMIT))
    val buttons = listOf("ChangelistBehavior.Stage", "ChangelistBehavior.Unstage").map {
        checkNotNull(actions.getAction(it))
    }
    check(buttons.all { it.templatePresentation.icon != null })
    fun toolbar() =
        UIUtil.findComponentsOfType(commit.component, JComponent::class.java)
            .filterIsInstance<ActionToolbar>()
            .firstOrNull { it.component.isShowing && it.actions.containsAll(buttons) }
    await("stage and unstage buttons in Commit") { toolbar() != null }
    val bar = checkNotNull(toolbar())
    fun withSelectionMenu(block: (List<JMenuItem>) -> Unit) {
        val popup = actions.createActionPopupMenu(ActionPlaces.CHANGES_VIEW_POPUP, menu)
        popup.setTargetComponent(tree)
        val row = checkNotNull(tree.getPathBounds(tree.selectionPath))
        val component = popup.component
        component.show(tree, row.x, row.y + row.height)
        try {
            block(component.components.filterIsInstance<JMenuItem>())
        } finally {
            MenuSelectionManager.defaultManager().clearSelectedPath()
            component.isVisible = false
        }
    }
    withSelectionMenu { items ->
        val labels = items.map { it.text }
        check("Stage File" in labels && "Unstage File" in labels) { "Missing Git actions in $labels" }
    }

    val root = File(checkNotNull(project.basePath))
    fun git(vararg args: String): String {
        val process = ProcessBuilder("git", *args).directory(root).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { text }
        return text
    }

    suspend fun expectIndex(staged: List<String>) = withContext(Dispatchers.IO) {
        await("Git index $staged") {
            git("diff", "--cached", "--name-only").lines().filter(String::isNotEmpty) == staged
        }
    }

    fun runToolbar(action: String) {
        val button = checkNotNull(actions.getAction("ChangelistBehavior.$action"))
        val event = AnActionEvent.createEvent(
            button, bar.toolbarDataContext, button.templatePresentation.clone(), bar.place, ActionUiKind.TOOLBAR, null,
        )
        check(ActionUtil.performAction(button, event).isPerformed) { "Could not run $action from Commit" }
    }

    suspend fun apply(action: String, vararg files: VirtualFile, staged: List<String> = emptyList()) {
        val rows = files.map { file ->
            await("selected ${file.name}") {
                tree.selectFile(file)
                selected == file || (action == "Stage" && tree.selectedUnversionedFiles.any { it.virtualFile == file })
            }
            checkNotNull(tree.selectionPath)
        }
        tree.selectionPaths = rows.toTypedArray()
        runToolbar(action)
        expectIndex(staged)
    }

    fun fileRow(file: VirtualFile): TreePath? {
        val item = changes.getChange(file) ?: tree.unversionedFiles.firstOrNull { it.virtualFile == file }
        return tree.findNodePathInTree(item ?: return null)
    }

    // The index, the untracked-file cache and the Commit tree update independently.
    suspend fun expectUntracked(untracked: Boolean, vararg files: VirtualFile) {
        await("${files.map { it.name }} in ${if (untracked) "Unversioned Files" else "Changes"}") {
            files.all { file ->
                changes.isUnversioned(file) == untracked &&
                    (changes.getChange(file) == null) == untracked &&
                    tree.unversionedFiles.any { it.virtualFile == file } == untracked &&
                    fileRow(file) != null
            }
        }
    }

    fun folderRow(file: VirtualFile): TreePath? {
        val path = fileRow(file)?.parentPath ?: return null
        val directory = (path.lastPathComponent as? ChangesBrowserNode<*>)?.userObject as? FilePath
        return path.takeIf { directory?.path == file.parent.path }
    }

    suspend fun runFolderMenu(file: VirtualFile, label: String, vararg staged: String, unversioned: Boolean = false) {
        // The VCS status cache may lag behind the tree after a file is staged.
        await("folder of ${file.name} in Commit, unversioned=$unversioned") {
            val folder = folderRow(file) ?: return@await false
            folder.path.any {
                (it as? ChangesBrowserNode<*>)?.userObject === ChangesBrowserNode.UNVERSIONED_FILES_TAG
            } == unversioned
        }
        val path = checkNotNull(folderRow(file))
        tree.collapsePath(path)
        tree.scrollPathToVisible(path)
        tree.selectionPath = path
        withSelectionMenu { items ->
            val command = items.singleOrNull { it.text == label }
            check(command != null && command.isEnabled) { "Missing or disabled $label in ${items.map { it.text }}" }
            if (unversioned) check(items.none { it.text == "Unstage Folder" }) {
                "Unstage Folder should be hidden under Unversioned Files"
            }
            command.doClick(0)
        }
        expectIndex(staged.toList())
    }

    suspend fun hover(file: VirtualFile, vararg expected: String, folder: Boolean = false): List<JButton> {
        var buttons = emptyList<JButton>()
        await("row actions ${expected.toList()} on ${if (folder) file.parent.name else file.name}") {
            val path = (if (folder) folderRow(file) else fileRow(file)) ?: return@await false
            if (folder) tree.collapsePath(path)
            tree.scrollPathToVisible(path)
            val row = tree.getPathBounds(path) ?: return@await false
            val y = row.y + row.height / 2
            tree.dispatchEvent(MouseEvent(tree, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0,
                row.x + 12, y, 0, false))
            buttons = tree.components.filterIsInstance<JButton>().filter {
                it.isShowing && it.bounds.contains(it.x, y) &&
                    SwingUtilities.getDeepestComponentAt(tree, it.x + it.width / 2, y) === it
            }
            buttons.map { it.toolTipText }.toSet() == expected.toSet()
        }
        check(buttons.all { it.x > tree.visibleRect.centerX && tree.visibleRect.contains(it.bounds) })
        return buttons
    }

    val before = withContext(Dispatchers.IO) {
        check(git("status", "--porcelain", "--", "src/Caller.java").startsWith("MM "))
        git("diff", "HEAD", "--", "src")
    }
    hover(caller, "Stage", "Unstage")
    hover(target, "Stage").single().doClick(0)
    withContext(Dispatchers.IO) {
        await("hover stages only Target") { git("diff", "--cached", "--name-only").lines().contains("src/Target.java") }
        check(git("status", "--porcelain", "--", "src/Caller.java").startsWith("MM "))
    }
    check(selected == caller)
    hover(target, "Unstage").single().doClick(0)
    hover(target, "Stage")
    check(selected == caller)
    println("IDE PASS Git row buttons independent of selection")
    open(unchanged)
    apply("Unstage", caller)
    apply("Stage", caller, target, staged = listOf("src/Caller.java", "src/Target.java"))
    check(withContext(Dispatchers.IO) { git("diff", "--cached", "--", "src") } == before)
    apply("Unstage", caller, staged = listOf("src/Target.java"))
    apply("Unstage", target)
    val newFile = checkNotNull(caller.parent.parent.findChild("file[1].txt"))
    hover(newFile, "Stage").single().doClick(0)
    expectIndex(listOf(newFile.name))
    expectUntracked(false, newFile)
    apply("Unstage", newFile)
    expectUntracked(true, newFile)
    val grouping = tree.groupingSupport
    val previous = grouping.groupingKeys.toSet()
    grouping.setGroupingKeys(listOf(ChangesGroupingSupport.DIRECTORY_GROUPING))
    try {
        val one = checkNotNull(caller.parent.findChild("one.txt"))
        val two = checkNotNull(caller.parent.findFileByRelativePath("sub/two.txt"))
        hover(one, "Stage", folder = true).single().doClick(0)
        expectIndex(listOf("src/one.txt", "src/sub/two.txt"))
        expectUntracked(false, one, two)
        hover(caller, "Stage", "Unstage", folder = true)
        tree.selectionPath = checkNotNull(fileRow(caller)).parentPath
        runToolbar("Unstage")
        expectIndex(emptyList())
        expectUntracked(true, one, two)
        hover(caller, "Stage", folder = true).single().doClick(0)
        expectIndex(listOf("src/Caller.java", "src/Target.java"))
        hover(caller, "Unstage", folder = true).single().doClick(0)
        expectIndex(emptyList())

        runFolderMenu(one, "Stage Folder", "src/one.txt", "src/sub/two.txt", unversioned = true)
        expectUntracked(false, one, two)
        runFolderMenu(one, "Unstage Folder")
        expectUntracked(true, one, two)

        val other = changes.addChangeList("Separate task", null)
        try {
            changes.moveChangesTo(other, checkNotNull(changes.getChange(target)))
            await("separate src folders") {
                val left = fileRow(caller)?.parentPath ?: return@await false
                val right = fileRow(target)?.parentPath ?: return@await false
                left != right
            }
            hover(caller, "Stage", folder = true).single().doClick(0)
            expectIndex(listOf("src/Caller.java"))
            hover(caller, "Unstage", folder = true).single().doClick(0)
            expectIndex(emptyList())
            runFolderMenu(target, "Stage Folder", "src/Target.java")
            runFolderMenu(caller, "Stage Folder", "src/Caller.java", "src/Target.java")
            runFolderMenu(caller, "Unstage Folder", "src/Target.java")
            runFolderMenu(target, "Unstage Folder")
            println("IDE PASS Stage Folder and Unstage Folder from the Commit context menu")
        } finally {
            changes.removeChangeList(other)
        }
    } finally {
        grouping.setGroupingKeys(previous)
    }
    // Git finishes before the Commit tree has restored its grouping and changelists.
    await("restored Commit tree") {
        val left = fileRow(caller)?.parentPath ?: return@await false
        val right = fileRow(target)?.parentPath ?: return@await false
        left == right && grouping.groupingKeys == previous
    }
    println("IDE PASS Git actions on collapsed folders")
    check(changes.areChangeListsEnabled())
    manager.closeFile(unchanged)
    check(withContext(Dispatchers.IO) { git("diff", "HEAD", "--", "src") } == before)
    println("IDE PASS Commit toolbar stage and unstage in changelists")
}
