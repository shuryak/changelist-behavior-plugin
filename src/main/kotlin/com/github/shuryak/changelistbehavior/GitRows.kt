package com.github.shuryak.changelistbehavior

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.vcs.changes.ui.ChangesListView
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.util.ui.JBUI
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.beans.PropertyChangeListener
import javax.swing.JButton
import javax.swing.JViewport
import javax.swing.SwingUtilities
import javax.swing.event.ChangeListener
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.event.TreeSelectionListener
import javax.swing.tree.TreePath

class GitRowActivity : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        withContext(Dispatchers.EDT) { project.service<GitRowService>().start() }
    }
}

@Service(Service.Level.PROJECT)
private class GitRowService(private val project: Project) : Disposable {
    private var controls: GitRows? = null
    private var disposed = false

    fun start() {
        val bus = project.messageBus.connect(this)
        bus.subscribe(ToolWindowManagerListener.TOPIC, object : ToolWindowManagerListener {
            override fun stateChanged(toolWindowManager: ToolWindowManager) = refresh()
        })
        bus.subscribe(ChangeListListener.TOPIC, object : ChangeListListener {
            override fun changeListAvailabilityChanged() = refresh()
            override fun changeListUpdateDone() = refresh()
        })
        refresh()
    }

    private fun refresh() {
        val windows = ToolWindowManager.getInstance(project)
        windows.invokeLater {
            if (disposed || project.isDisposed) return@invokeLater
            val tree = if (project.changelistsEnabled) windows.visibleChanges() else null
            if (tree !== controls?.tree) {
                controls?.detach()
                controls = tree?.let(::GitRows)
            }
            controls?.update()
        }
    }

    override fun dispose() {
        disposed = true
        controls?.detach()
        controls = null
    }
}

// Keep the IDE's renderer, checkboxes and selection handling intact. Only the small
// buttons at the right edge are interactive children of the tree.
private class GitRows(val tree: ChangesListView) : MouseAdapter(), TreeExpansionListener {
    private val viewport = tree.parent as? JViewport
    private var hoverY: Int? = null
    private val selected = Row()
    private val hovered = Row()
    private val selection = TreeSelectionListener { update() }
    private val modelChange = PropertyChangeListener { SwingUtilities.invokeLater { update() } }
    private val scroll = ChangeListener { update() }

    init {
        tree.addMouseListener(this)
        tree.addMouseMotionListener(this)
        tree.addTreeSelectionListener(selection)
        tree.addTreeExpansionListener(this)
        tree.addPropertyChangeListener("model", modelChange)
        viewport?.addChangeListener(scroll)
    }

    fun detach() {
        tree.removeMouseListener(this)
        tree.removeMouseMotionListener(this)
        tree.removeTreeSelectionListener(selection)
        tree.removeTreeExpansionListener(this)
        tree.removePropertyChangeListener("model", modelChange)
        viewport?.removeChangeListener(scroll)
        selected.remove()
        hovered.remove()
        tree.repaint()
    }

    override fun treeExpanded(event: TreeExpansionEvent) = update()
    override fun treeCollapsed(event: TreeExpansionEvent) = update()
    override fun mouseEntered(event: MouseEvent) = mouseMoved(event)

    override fun mouseMoved(event: MouseEvent) {
        val y = SwingUtilities.convertPoint(event.component, event.point, tree).y
        hoverY = y - tree.visibleRect.y
        val row = rowAt(y)
        if (row != hovered.path) hovered.show(row)
    }

    override fun mouseExited(event: MouseEvent) {
        val point = SwingUtilities.convertPoint(event.component, event.point, tree)
        if (tree.visibleRect.contains(point)) return
        hoverY = null
        hovered.show(null)
    }

    fun update() {
        if (!tree.isShowing || tree.project.isDisposed) return
        selected.show(tree.selectionPath.takeIf { tree.selectionCount == 1 })
        hovered.show(hoverY?.let { rowAt(it + tree.visibleRect.y) })
    }

    private fun rowAt(y: Int): TreePath? {
        val path = tree.getClosestPathForLocation(0, y) ?: return null
        if (path == selected.path || tree.getPathBounds(path)?.containsY(y) != true) return null
        return path
    }

    private inner class Row {
        var path: TreePath? = null
        private val plus = Button(true)
        private val minus = Button(false)

        fun remove() {
            tree.remove(plus)
            tree.remove(minus)
        }

        fun show(row: TreePath?) {
            path = row
            val rect = row?.let(tree::getPathBounds)
            val visible = tree.visibleRect
            if (row == null || rect == null || !visible.intersects(rect)) return hide()
            val selection = tree.project.gitSelection(listOf(row), stage = true) ?: return hide()
            val repo = GitRepositoryManager.getInstance(tree.project).getRepositoryForRootQuick(selection.root)
                ?: return hide()
            val holder = repo.stagingAreaHolder
            var canStage = row.isUnversioned()
            var canUnstage = false
            if (!canStage) {
                // findRecord scans Git's cached records. Scan only once for a whole folder.
                val statuses = if (selection.folder) {
                    holder.allRecords.asSequence().filter { it.path in selection.paths }
                } else {
                    sequenceOf(holder.findRecord(selection.paths.first()) ?: return hide())
                }
                for (status in statuses) {
                    if (status.isConflicted() || status.isIgnored()) return hide()
                    if (status.getStagedStatus() != null) canUnstage = true
                    if (status.getUnStagedStatus() != null) canStage = true
                }
            }
            val size = minOf(rect.height, JBUI.scale(20))
            var right = visible.x + visible.width - maxOf(tree.insets.right, JBUI.scale(12))
            fun display(button: Button, show: Boolean) {
                if (show) {
                    right -= size
                    button.setBounds(right, rect.y + (rect.height - size) / 2, size, size)
                }
                button.isVisible = show
            }
            display(minus, canUnstage)
            display(plus, canStage)
        }

        private fun hide() {
            plus.isVisible = false
            minus.isVisible = false
        }

        private inner class Button(private val stage: Boolean) : JButton(
            if (stage) AllIcons.General.Add else AllIcons.General.Remove
        ) {
            init {
                isVisible = false
                isFocusable = false
                isOpaque = false
                isRolloverEnabled = true
                toolTipText = if (stage) "Stage" else "Unstage"
                getAccessibleContext().accessibleName = toolTipText
                addMouseListener(this@GitRows)
                addActionListener {
                    val row = path ?: return@addActionListener
                    if (tree.getPathBounds(row)?.containsY(y + height / 2) != true) return@addActionListener
                    tree.project.gitSelection(listOf(row), stage)?.submit(tree.project, stage)
                }
                tree.add(this)
            }

            override fun paintComponent(g: Graphics) {
                val bounds = path?.let(tree::getPathBounds) ?: return
                if (bounds.maxX > x) {
                    g.color = JBUI.CurrentTheme.Tree.background(tree.isPathSelected(path), tree.hasFocus())
                    g.fillRect(0, 0, width, height)
                }
                if (model.isRollover || model.isPressed) {
                    g.color = if (model.isPressed) JBUI.CurrentTheme.ActionButton.pressedBackground()
                    else JBUI.CurrentTheme.ActionButton.hoverBackground()
                    val arc = JBUI.scale(4)
                    g.fillRoundRect(1, 1, width - 2, height - 2, arc, arc)
                }
                icon.paintIcon(this, g, (width - icon.iconWidth) / 2, (height - icon.iconHeight) / 2)
            }

            override fun paintBorder(g: Graphics) = Unit
        }
    }
}

private fun Rectangle.containsY(y: Int) = y in this.y until this.y + height
