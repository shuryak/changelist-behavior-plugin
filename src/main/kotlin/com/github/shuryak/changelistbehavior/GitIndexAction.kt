package com.github.shuryak.changelistbehavior

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.FileStatus
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsException
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesListView
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.StatusBar
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.tree.TreePath

class StageFileAction : GitIndexAction(true)
class UnstageFileAction : GitIndexAction(false)

abstract class GitIndexAction(private val stage: Boolean) : DumbAwareAction() {
    // The selected tree paths distinguish folders from whole changelists.
    final override fun getActionUpdateThread() = ActionUpdateThread.EDT

    final override fun update(e: AnActionEvent) {
        val project = e.project
        val selection = selection(e)
        e.presentation.isEnabled = selection != null
        // Keep both toolbar buttons in place as the selection changes.
        e.presentation.isVisible = selection != null || (e.isFromActionToolbar && project != null &&
            project.changelistsEnabled && ProjectLevelVcsManager.getInstance(project).checkVcsIsActive("Git"))
        e.presentation.text = selection?.title(stage) ?: templatePresentation.text
    }

    final override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        selection(e)?.submit(project, stage)
    }

    private fun selection(e: AnActionEvent): GitSelection? {
        val project = e.project ?: return null
        val tree = e.getData(ChangesListView.DATA_KEY) ?: return null
        return project.gitSelection(tree.selectionPaths?.toList() ?: return null, stage)
    }
}

// A directory can occur in several changelists and in Unversioned Files. Never
// pass its path to Git, which would include files outside this particular subtree.
internal fun Project.gitSelection(rows: List<TreePath>, stage: Boolean): GitSelection? {
    if (!changelistsEnabled) return null
    val changes = ChangeListManager.getInstance(this)
    val files = linkedSetOf<FilePath>()
    val removed = linkedSetOf<FilePath>()
    val entries = mutableSetOf<FilePath>()
    var folder = false
    for (row in rows) {
        val node = row.lastPathComponent as? ChangesBrowserNode<*> ?: return null
        val item = node.userObject
        val contents = if (item is FilePath && item.isDirectory) {
            folder = true
            node.traverseObjectsUnder()
        } else listOf(item)
        val unversioned = row.isUnversioned()
        for (entry in contents) {
            when (entry) {
                is Change -> {
                    if (entry.fileStatus in conflicts) return null
                    val before = entry.beforeRevision?.file
                    val after = entry.afterRevision?.file
                    val path = after ?: before ?: return null
                    // The tree can still contain newly untracked files just after Unstage.
                    if (changes.getChange(path) == null) continue
                    entries.add(path)
                    if (before != null && before != after) removed.add(before)
                    if (after != null) files.add(after)
                }
                is FilePath -> {
                    if (entry.isDirectory) continue
                    if (!stage || !unversioned) return null
                    if (changes.getChange(entry) != null) continue
                    files.add(entry)
                    entries.add(entry)
                }
                else -> return null
            }
        }
    }
    val paths = files + removed
    if (paths.isEmpty() || paths.any { it.isDirectory || it.isNonLocal }) return null
    val vcs = ProjectLevelVcsManager.getInstance(this)
    val root = vcs.getVcsRootObjectFor(paths.first()) ?: return null
    if (root.vcs?.name != "Git" || paths.any { vcs.getVcsRootObjectFor(it) != root }) return null
    return GitSelection(root.path, files, removed, entries.size, folder && rows.size == 1)
}

internal fun TreePath.isUnversioned() = path.any {
    (it as? ChangesBrowserNode<*>)?.userObject === ChangesBrowserNode.UNVERSIONED_FILES_TAG
}

private val conflicts = setOf(
    FileStatus.MERGED_WITH_CONFLICTS,
    FileStatus.MERGED_WITH_BOTH_CONFLICTS,
    FileStatus.MERGED_WITH_PROPERTY_CONFLICTS,
)

@Service(Service.Level.PROJECT)
private class GitIndexService(private val project: Project, private val scope: CoroutineScope) {
    // Keep consecutive requests from competing for the same index lock.
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    fun submit(selection: GitSelection, stage: Boolean) {
        scope.launch(dispatcher) {
            try {
                selection.updateIndex(project, stage)
                withContext(Dispatchers.EDT) {
                    if (!project.isDisposed) StatusBar.Info.set(selection.result(stage), project)
                }
            } catch (error: VcsException) {
                withContext(Dispatchers.EDT) {
                    if (!project.isDisposed) Messages.showErrorDialog(project, error.message.orEmpty(), selection.title(stage))
                }
            } finally {
                if (!project.isDisposed) {
                    VcsDirtyScopeManager.getInstance(project).filePathsDirty(selection.paths, emptyList())
                }
            }
        }
    }
}

internal class GitSelection(
    val root: VirtualFile,
    val files: Set<FilePath>,
    val removed: Set<FilePath>,
    val count: Int,
    val folder: Boolean,
) {
    val paths = files + removed

    fun title(stage: Boolean) = (if (stage) "Stage" else "Unstage") + when {
        folder -> " Folder"
        count == 1 -> " File"
        else -> " Files"
    }
    fun result(stage: Boolean) = (if (stage) "Staged " else "Unstaged ") +
        if (count == 1) paths.first().name else "$count files"

    fun submit(project: Project, stage: Boolean) {
        if (stage && !saveFiles(project)) return
        project.service<GitIndexService>().submit(this, stage)
    }

    private fun saveFiles(project: Project): Boolean {
        val manager = FileDocumentManager.getInstance()
        for (path in files) {
            val file = path.virtualFile ?: continue
            val document = manager.getCachedDocument(file) ?: continue
            if (!manager.isDocumentUnsaved(document)) continue
            manager.saveDocument(document)
            if (manager.isDocumentUnsaved(document)) {
                Messages.showErrorDialog(project, "Could not save ${path.name}. No files were staged.", title(true))
                return false
            }
        }
        return true
    }

    fun updateIndex(project: Project, stage: Boolean) {
        fun run(command: GitCommand, targets: Collection<FilePath>, vararg options: String): String {
            require(targets.isNotEmpty())
            val handler = GitLineHandler(project, root, command)
            handler.addCustomEnvironmentVariable("GIT_LITERAL_PATHSPECS", "1")
            handler.addParameters(*options)
            handler.endOptions()
            handler.addRelativePaths(targets)
            return Git.getInstance().runCommand(handler).getOutputOrThrow()
        }

        // Dirty scopes refresh tracked changes. Git keeps a separate cache for untracked files.
        val untracked = GitRepositoryManager.getInstance(project).getRepositoryForRootQuick(root)?.untrackedFilesHolder
        if (!stage) {
            // A path-limited reset also works before the first commit. Never touch the working tree.
            run(GitCommand.RESET, paths, "--quiet")
            untracked?.markPossiblyUntracked(paths)
            return
        }
        // Git rejects an old path once a rename or deletion has already been staged.
        val deletions = removed.filter { run(GitCommand.LS_FILES, listOf(it), "--deleted").isNotEmpty() }
        val targets = files + deletions
        if (targets.isNotEmpty()) {
            run(GitCommand.ADD, targets, "--all")
            untracked?.removeUntracked(targets)
        }
    }
}
