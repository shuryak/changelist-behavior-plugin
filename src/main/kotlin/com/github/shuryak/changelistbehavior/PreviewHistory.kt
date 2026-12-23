package com.github.shuryak.changelistbehavior

import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.FileEditorStateLevel
import com.intellij.openapi.fileEditor.FileEditorWithTextEditors
import com.intellij.openapi.vfs.VirtualFile
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import javax.swing.JTree

// Commit reuses a single preview tab. Selecting B in the tree can silently change
// the background preview from A to B while IDE history still points to that tab.
@Service(Service.Level.PROJECT)
internal class PreviewHistory {
    private data class Place(val file: VirtualFile, val state: FileEditorState)
    private class Restore(val target: Place, val previous: VirtualFile?) {
        var requested = false
    }

    private val places = WeakHashMap<FileEditor, Place>()
    private val restoring = WeakHashMap<FileEditor, Restore>()
    private var origin: WeakReference<FileEditor>? = null

    fun remember(editor: FileEditorWithTextEditors, previewFile: VirtualFile) {
        // Only this tree's own preview follows its selection. An unrelated diff
        // (e.g. Shelf or Log) must never suppress notifications in Commit.
        if (editor.file !== previewFile) return
        restoring.remove(editor)
        places.remove(editor)
        if (!editor.isValid) return
        val local = editor.localFile() ?: return
        places[editor] = Place(local, editor.getState(FileEditorStateLevel.NAVIGATION))
    }

    fun follow(tree: JTree, editor: FileEditor, select: (VirtualFile) -> Unit) {
        val file = fileToReveal(editor) ?: return
        val preservePreview = !tree.isFocusOwner && editor !in restoring && places.any { (preview, saved) ->
            preview !== editor && preview.isValid && !preview.component.isShowing &&
                saved.file != file && preview.localFile() == saved.file
        }
        if (preservePreview) {
            tree.selectWithoutPreviewUpdate { select(file) }
        } else {
            select(file)
        }
    }

    fun clear() {
        origin = null
        places.clear()
        restoring.clear()
    }

    fun beginNavigation(current: FileEditor?) {
        origin = current?.let { WeakReference(it) }
    }

    // Capture the destination of Back/Forward before another tab can take focus.
    fun endNavigation(destination: FileEditor?): Boolean {
        val previous = origin ?: return false
        origin = null
        return destination != null && destination !== previous.get() && restore(destination)
    }

    internal fun restore(editor: FileEditor): Boolean {
        val saved = places.remove(editor) ?: return false
        if (!saved.file.isValid || !editor.isValid) return false
        val current = editor.localFile()
        if (current == saved.file) return false
        restoring[editor] = Restore(saved, current)
        return true
    }

    fun fileToReveal(editor: FileEditor): VirtualFile? {
        val current = editor.localFile()
        val pending = restoring[editor] ?: return current
        val saved = pending.target
        if (saved.file.isValid && current == saved.file) {
            restoring.remove(editor)
            editor.setState(saved.state)
            return current
        }
        // A different file won the race while the preview was loading.
        if (!saved.file.isValid || (current != null && current != pending.previous)) {
            restoring.remove(editor)
            return current
        }
        if (pending.requested) return null
        pending.requested = true
        return saved.file
    }
}

// The Commit preview queues a reload on every JTree selection event, even when
// hidden. Keep Swing's selection model (and its UI listeners) live, but don't
// forward this one synchronous editor-driven selection as a user action.
private inline fun JTree.selectWithoutPreviewUpdate(select: () -> Unit) {
    val listeners = treeSelectionListeners
    try {
        listeners.forEach { removeTreeSelectionListener(it) }
        select()
    } finally {
        // EventListenerList returns listeners in reverse registration order.
        for (i in listeners.indices.reversed()) addTreeSelectionListener(listeners[i])
    }
}
