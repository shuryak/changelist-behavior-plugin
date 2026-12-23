package com.github.shuryak.changelistbehavior

import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PluginRegistrationTest {
    private val descriptor = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/resources/META-INF/plugin.xml"))

    @Test
    fun editorHistoryAndCommitListenersAreWiredToTheRightBus() {
        assertEquals(
            listOf(AnActionListener::class.java.name to NavigationListener::class.java.name),
            listeners("applicationListeners"),
        )
        assertEquals(
            listOf(
                ChangeListListener::class.java.name to ChangelistMenuListener::class.java.name,
                FileEditorManagerListener::class.java.name to ChangelistListener::class.java.name,
                ToolWindowManagerListener::class.java.name to ChangelistListener::class.java.name,
            ).sortedBy { it.first },
            listeners("projectListeners"),
        )
    }

    @Test
    fun diffLoadingAndUsagePopupSupportAreRegistered() {
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        assertEquals("com.intellij", extensions.getAttribute("defaultExtensionNs"))
        for ((point, implementation) in mapOf(
            "diff.DiffExtension" to DiffReadyListener::class.java,
            "postStartupActivity" to UsagePopupActivity::class.java,
        )) {
            val entries = extensions.getElementsByTagName(point)
            assertEquals(point, 1, entries.length)
            assertEquals(implementation.name, (entries.item(0) as Element).getAttribute("implementation"))
        }
    }

    private fun listeners(bus: String): List<Pair<String, String>> {
        val parent = descriptor.getElementsByTagName(bus).item(0) as? Element ?: return emptyList()
        val nodes = parent.getElementsByTagName("listener")
        return List(nodes.length) {
            val listener = nodes.item(it) as Element
            listener.getAttribute("topic") to listener.getAttribute("class")
        }.sortedBy { it.first }
    }
}
