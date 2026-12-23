package com.github.shuryak.changelistbehavior

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.editor.DiffEditorTabFilesManager
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.Pair
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.actions.diff.ChangeDiffRequestProducer
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffContext
import com.intellij.openapi.vcs.changes.ui.ChangeDiffRequestChain
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiInvalidElementAccessException
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.impl.FakePsiElement

class DiffDeclarationHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor): Array<PsiElement>? {
        val project = editor.project ?: return null
        val scope = project.getServiceIfCreated(DeclarationScope::class.java) ?: return null
        if (!scope.matches(editor, offset) || editor.isDisposed || !project.preferDiff || DumbService.isDumb(project)) return null

        val ref = TargetElementUtil.findReference(editor, offset) ?: return null
        val declaration = ref.resolve()?.navigationElement ?: return null
        val file = declaration.containingFile ?: return null
        val local = file.virtualFile?.takeIf { it.isInLocalFileSystem && it.isValid } ?: return null
        val change = ChangeListManager.getInstance(project).getChange(local) ?: return null
        if (change.afterRevision == null || !ChangeDiffRequestProducer.canCreate(project, change)) return null
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return null
        val position = declaration.textOffset.takeIf { it in 0..document.textLength } ?: return null
        return arrayOf(DiffTarget(declaration, local, position, document.getLineNumber(position)))
    }
}

// Returning a navigatable target lets the IDE dispatch navigation, including
// navigation from a diff pane. Never open UI during reference resolution.
private class DiffTarget(
    declaration: PsiElement,
    private val file: VirtualFile,
    private val offset: Int,
    private val line: Int,
) : FakePsiElement() {
    private val pointer = SmartPointerManager.createPointer(declaration)
    private val label = (declaration as? PsiNamedElement)?.name ?: file.name

    override fun getParent() = pointer.element
    override fun getName() = label
    override fun getTextOffset() = offset
    override fun canNavigate() = file.isValid && !pointer.project.isDisposed
    override fun canNavigateToSource() = canNavigate()

    override fun navigate(requestFocus: Boolean) {
        if (!canNavigate()) return
        val project = pointer.project
        val change = if (project.preferDiff) ChangeListManager.getInstance(project).getChange(file) else null
        val producer = if (change?.afterRevision != null) {
            val context = declarationContext(change, line).getChangeContext(change)
            ChangeDiffRequestProducer.create(project, change, context)
        } else null
        if (producer == null) {
            OpenFileDescriptor(project, file, offset).navigate(requestFocus)
            return
        }
        CommandProcessor.getInstance().executeCommand(project, {
            val history = IdeDocumentHistory.getInstance(project)
            history.includeCurrentCommandAsNavigation()
            history.setCurrentCommandHasMoves()
            // The generic Show Diff action may open a window. Keep this navigation
            // in the editor and leave the Commit preview as a separate history entry.
            val chain = ChangeDiffRequestChain(listOf(producer), 0)
            val tab = ChainDiffVirtualFile(chain, file.name)
            DiffEditorTabFilesManager.getInstance(project).openDeclarationTab(tab, requestFocus)
        }, "Go to Declaration in Diff", null)
    }
}

internal fun DiffEditorTabFilesManager.openDeclarationTab(tab: ChainDiffVirtualFile, requestFocus: Boolean) {
    // An open tab can outlive the plugin. LightVirtualFile's Throwable retains
    // the creating class loader, so keep the diagnostic as text before publishing it.
    val trace = PsiInvalidElementAccessException.getCreationTrace(tab)
    if (trace is Throwable) {
        PsiInvalidElementAccessException.setCreationTrace(tab, trace.stackTraceToString())
    }
    showDiffFile(tab, focusEditor = requestFocus, openInEditor = true)
}

internal fun declarationContext(change: Change, line: Int) = ShowDiffContext().apply {
    putChangeContext(change, DiffUserDataKeys.SCROLL_TO_LINE, Pair.create(Side.RIGHT, line))
    putChangeContext(change, DiffUserDataKeys.PREFERRED_FOCUS_SIDE, Side.RIGHT)
}
