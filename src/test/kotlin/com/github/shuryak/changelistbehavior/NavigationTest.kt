package com.github.shuryak.changelistbehavior

import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DiffContentBase
import com.intellij.diff.contents.EmptyContent
import com.intellij.diff.contents.FileContent
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.editor.DiffEditorTabFilesManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.util.Pair
import com.intellij.openapi.vcs.LocalFilePath
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.CurrentContentRevision
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiInvalidElementAccessException
import com.intellij.testFramework.LightVirtualFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class NavigationTest {
    private val a = LocalFile("a.txt")
    private val b = LocalFile("b.txt")
    private val tab = LightVirtualFile("diff")

    @Test
    fun backFromSourceToTwoSidedDiffRestoresWorkingCopy() {
        val request = SimpleDiffRequest("a.txt", Content(LightVirtualFile("HEAD")), Content(a), "HEAD", "Local")
        assertSame(a, localTarget(tab) { request.filesToRefresh })
        assertSame(b, localTarget(b) { error("Ordinary source tab") })
        assertSame(a, localTarget(tab) { request.filesToRefresh })
    }

    @Test
    fun loadingOrAmbiguousDiffDoesNotPickAnArbitraryFile() {
        assertNull(localTarget(tab) { emptyList() })
        assertNull(localTarget(tab) { listOf(a, b) })
        assertSame(b, localTarget(tab) { listOf(b, b) })
        b.setValid(false)
        assertNull(localTarget(tab) { listOf(b) })
    }

    @Test
    fun nativeHandlerDoesNotCompeteForShortcuts() {
        val descriptor = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/resources/META-INF/plugin.xml"))
        val handler = descriptor.getElementsByTagName("gotoDeclarationHandler").item(0) as Element
        assertEquals(DiffDeclarationHandler::class.java.name, handler.getAttribute("implementation"))
        assertEquals(0, descriptor.getElementsByTagName("actionPromoter").length)
        assertEquals(0, descriptor.getElementsByTagName("keyboard-shortcut").length)
        assertEquals(0, descriptor.getElementsByTagName("mouse-shortcut").length)
        assertEquals(2, descriptor.getElementsByTagName("action").length)
    }

    @Test
    fun behaviorPopupControlsBothChangelistActions() {
        val descriptor = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/resources/META-INF/plugin.xml"))
        val group = descriptor.getElementsByTagName("group").item(0) as Element
        val pluginName = descriptor.getElementsByTagName("name").item(0).textContent
        assertEquals("Changelist Behavior", pluginName)
        assertEquals(BehaviorGroup::class.java.packageName, descriptor.getElementsByTagName("id").item(0).textContent)
        assertEquals(BEHAVIOR_GROUP_ID, group.getAttribute("id"))
        assertEquals(pluginName, group.getAttribute("text"))
        assertEquals("true", group.getAttribute("popup"))
        assertEquals(BehaviorGroup::class.java.name, group.getAttribute("class"))
        val placements = group.getElementsByTagName("add-to-group")
        val commit = (0 until placements.length).map { placements.item(it) as Element }
            .single { it.getAttribute("group-id") == "CommitView.GearActions" }
        assertEquals("after", commit.getAttribute("anchor"))
        assertEquals("Git.Stage.Configure", commit.getAttribute("relative-to-action"))
        val actions = group.getElementsByTagName("action")
        assertEquals(
            listOf(SelectOpenedFileAction::class.java.name, PreferDiffAction::class.java.name),
            (0 until actions.length).map { (actions.item(it) as Element).getAttribute("class") },
        )
    }

    @Test
    fun declarationAlwaysOpensInEditorRegardlessOfFocusOrGlobalPreferences() {
        val manager = RecordingTabManager()
        val diff = declarationTab()
        manager.openDeclarationTab(diff, true)
        manager.openDeclarationTab(diff, false)
        assertEquals(listOf(Triple(diff, true, true), Triple(diff, false, true)), manager.calls)
    }

    @Test
    fun creationTraceIsTextBeforeTheEditorTakesOwnership() {
        val manager = RecordingTabManager()
        val diff = declarationTab()
        // LightVirtualFile normally skips recording the stack in test mode.
        val trace = Throwable("created by plugin")
        PsiInvalidElementAccessException.setCreationTrace(diff, trace)

        manager.openDeclarationTab(diff, true)

        assertEquals(trace.stackTraceToString(), manager.traceAtOpen)
        assertSame(diff, manager.calls.single().first)
    }

    @Test
    fun absentOrAlreadyDetachedCreationTraceIsLeftAlone() {
        val manager = RecordingTabManager()
        val diff = declarationTab()
        assertNull(PsiInvalidElementAccessException.getCreationTrace(diff))
        manager.openDeclarationTab(diff, true)
        assertNull(manager.traceAtOpen)

        val existing = "existing diagnostic"
        PsiInvalidElementAccessException.setCreationTrace(diff, existing)
        manager.openDeclarationTab(diff, true)
        assertSame(existing, manager.traceAtOpen)
    }

    private fun declarationTab(): ChainDiffVirtualFile {
        val request = SimpleDiffRequest("Example", EmptyContent(), EmptyContent(), "HEAD", "Local")
        return ChainDiffVirtualFile(SimpleDiffRequestChain(request), "example.txt")
    }

    private class RecordingTabManager : DiffEditorTabFilesManager {
        val calls = mutableListOf<Triple<VirtualFile, Boolean, Boolean>>()
        var traceAtOpen: Any? = null

        override fun showDiffFile(diffFile: VirtualFile, focusEditor: Boolean): Array<FileEditor> =
            error("The two-argument overload consults the global diff setting")

        override fun showDiffFile(diffFile: VirtualFile, focusEditor: Boolean, openInEditor: Boolean): Array<FileEditor> {
            traceAtOpen = PsiInvalidElementAccessException.getCreationTrace(diffFile)
            calls.add(Triple(diffFile, focusEditor, openInEditor))
            return emptyArray()
        }

        override fun isDiffOpenedInWindow(file: VirtualFile) = false
    }

    @Test
    fun declarationOnLine28UsesWorkingCopyAndZeroBasedLine() {
        val change = Change(null, CurrentContentRevision(LocalFilePath("/repo/target.txt", false)))
        val context = declarationContext(change, 27).getChangeContext(change)
        assertEquals(Pair.create(Side.RIGHT, 27), context[DiffUserDataKeys.SCROLL_TO_LINE])
        assertEquals(Side.RIGHT, context[DiffUserDataKeys.PREFERRED_FOCUS_SIDE])
    }

    private class Content(private val file: VirtualFile) : DiffContentBase(), FileContent {
        override fun getFile() = file
        override fun getContentType() = null
    }
}
