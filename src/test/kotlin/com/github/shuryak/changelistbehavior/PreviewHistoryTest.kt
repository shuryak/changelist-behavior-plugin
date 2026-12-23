package com.github.shuryak.changelistbehavior

import com.intellij.diff.editor.DiffContentVirtualFile
import com.intellij.diff.util.FileEditorBase
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.FileEditorStateLevel
import com.intellij.openapi.fileEditor.FileEditorWithTextEditors
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.SwingUtilities

class PreviewHistoryTest {
    private val a = LocalFile("a.txt")
    private val b = LocalFile("b.txt")

    @Test
    fun followingBDoesNotLoadBInHiddenPreviewBeforeBack() = SwingUtilities.invokeAndWait {
        val history = PreviewHistory()
        val preview = Preview(a)
        val target = Preview(b)
        val tree = JTree(arrayOf(a.name, b.name))
        tree.setSelectionRow(0)
        val rendered = mutableListOf<VirtualFile>()
        tree.addTreeSelectionListener {
            preview.current = if (tree.isRowSelected(0)) a else b
            rendered.add(preview.current)
        }
        history.remember(preview, preview.file)
        history.follow(tree, target) {
            assertSame(b, it)
            tree.setSelectionRow(1)
        }
        assertTrue(tree.isRowSelected(1))
        assertSame(a, preview.current)
        assertTrue(rendered.isEmpty())
        assertFalse(history.restore(preview))
        history.follow(tree, preview) {
            assertSame(a, it)
            tree.setSelectionRow(0)
        }
        assertEquals(listOf(a), rendered)
        tree.setSelectionRow(1)
        assertEquals(listOf(a, b), rendered)
    }

    @Test
    fun unrelatedDiffDoesNotMuteCommitSelectionListeners() = SwingUtilities.invokeAndWait {
        val history = PreviewHistory()
        val tree = JTree(arrayOf("A", "B"))
        val commit = Preview(a)
        val unrelated = Preview(a)
        var notifications = 0
        tree.addTreeSelectionListener { notifications++ }
        history.remember(unrelated, commit.file)
        history.follow(tree, Preview(b)) { tree.setSelectionRow(1) }
        assertEquals(1, notifications)
        unrelated.current = b
        assertFalse(history.restore(unrelated))
    }

    @Test
    fun preservesListenerOrderingEvenIfSelectionFails() = SwingUtilities.invokeAndWait {
        val history = PreviewHistory()
        val preview = Preview(a)
        val tree = JTree(arrayOf("A", "B"))
        val order = mutableListOf<Int>()
        tree.addTreeSelectionListener { order.add(1) }
        tree.addTreeSelectionListener { order.add(2) }
        tree.setSelectionRow(0)
        val before = order.toList()
        order.clear()
        history.remember(preview, preview.file)
        assertThrows(IllegalStateException::class.java) {
            history.follow(tree, Preview(b)) { error("Tree was rebuilt") }
        }
        tree.setSelectionRow(1)
        assertEquals(before, order)
    }

    @Test
    fun backToReusedCommitPreviewRestoresAOnlyAfterItHasLoaded() {
        val history = PreviewHistory()
        val preview = Preview(a)
        val original = preview.position
        history.remember(preview, preview.file)
        preview.current = b
        preview.position = FileEditorState.INSTANCE
        assertSame(b, history.fileToReveal(preview))

        assertTrue(history.restore(preview))
        assertSame(a, history.fileToReveal(preview))
        assertSame(FileEditorState.INSTANCE, preview.position)
        preview.current = a
        assertSame(a, history.fileToReveal(preview))
        assertSame(original, preview.position)
        preview.current = b
        assertSame(b, history.fileToReveal(preview))
    }

    @Test
    fun manualSwitchDuringRestoreDoesNotReopenTheOldFileOrApplyItsPosition() {
        val history = PreviewHistory()
        val preview = Preview(a)
        history.remember(preview, preview.file)
        preview.current = b
        preview.position = FileEditorState.INSTANCE
        assertTrue(history.restore(preview))
        assertSame(a, history.fileToReveal(preview))

        val manual = LocalFile("manual.txt")
        preview.current = manual
        assertSame(manual, history.fileToReveal(preview))
        preview.current = a
        history.fileToReveal(preview)
        assertSame(FileEditorState.INSTANCE, preview.position)
    }

    @Test
    fun repeatedNotificationsWhileLoadingRequestTheSavedFileOnlyOnce() = SwingUtilities.invokeAndWait {
        val history = PreviewHistory()
        val preview = Preview(a)
        val tree = JTree()
        history.remember(preview, preview.file)
        preview.current = b
        assertTrue(history.restore(preview))
        val requests = mutableListOf<VirtualFile>()
        repeat(3) { history.follow(tree, preview) { requests.add(it) } }
        assertEquals(listOf(a), requests)
    }

    @Test
    fun cancelledOrSameTabNavigationDoesNotConsumeTheBookmark() {
        val preview = Preview(a)
        val history = PreviewHistory()
        history.remember(preview, preview.file)
        preview.current = b
        history.beginNavigation(preview)
        assertFalse(history.endNavigation(preview))
        val source = Preview(b)
        history.beginNavigation(source)
        assertFalse(history.endNavigation(null))
        assertFalse(history.endNavigation(preview))
        history.beginNavigation(source)
        assertTrue(history.endNavigation(preview))
    }

    @Test
    fun disablingTheFeatureClearsBothSavedAndPendingPositions() {
        val history = PreviewHistory()
        val first = Preview(a)
        val second = Preview(b)
        history.remember(first, first.file)
        history.remember(second, second.file)
        first.current = b
        second.current = a
        assertTrue(history.restore(first))
        history.clear()
        assertSame(b, history.fileToReveal(first))
        assertFalse(history.restore(second))
    }

    @Test
    fun startingAnotherNavigationCancelsDeferredRestoration() {
        val history = PreviewHistory()
        val preview = Preview(a)
        history.remember(preview, preview.file)
        preview.current = b
        assertTrue(history.restore(preview))
        assertSame(a, history.fileToReveal(preview))
        history.remember(preview, preview.file)
        assertSame(b, history.fileToReveal(preview))
    }

    @Test
    fun unavailablePreviewDoesNotKeepAnOlderBookmark() {
        val history = PreviewHistory()
        val preview = Preview(a)
        history.remember(preview, preview.file)
        preview.loading = true
        history.remember(preview, preview.file)
        preview.loading = false
        preview.current = b
        assertFalse(history.restore(preview))
    }

    @Test
    fun doNotRestoreUnrelatedTabsUnchangedPreviewsOrDeletedFiles() {
        val history = PreviewHistory()
        val preview = Preview(a)
        history.remember(preview, preview.file)
        assertFalse(history.restore(Preview(b)))
        assertFalse(history.restore(preview))
        history.remember(preview, preview.file)
        a.setValid(false)
        preview.current = b
        assertFalse(history.restore(preview))
        assertSame(b, history.fileToReveal(preview))
    }

    private class Preview(var current: VirtualFile) : FileEditorBase(), FileEditorWithTextEditors {
        private val tab: VirtualFile = object : LightVirtualFile("Commit"), DiffContentVirtualFile {}
        var loading = false
        var position = FileEditorState { _, _ -> false }
        override fun getName() = "Commit"
        override fun getFile() = tab
        override fun getComponent() = JPanel()
        override fun getPreferredFocusedComponent() = null
        override fun getFilesToRefresh() = if (loading) emptyList() else listOf(current)
        override fun getEmbeddedEditors() = emptyList<Editor>()
        override fun getState(level: FileEditorStateLevel) = position
        override fun setState(state: FileEditorState) { position = state }
    }
}
