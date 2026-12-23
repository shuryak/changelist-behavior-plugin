package com.github.shuryak.changelistbehavior

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.LangDataKeys
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.usages.UsageView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsagePopupNavigationTest {
    private val usages = stub<UsageView>()
    private val popup = stub<JBPopup>("isDisposed" to false, "isVisible" to true)

    @Test
    fun onlyThePopupOwningTheUsageTableIsEligible() {
        assertTrue(isUsagePopup(context(popup, usages), popup))
        assertFalse(isUsagePopup(context(popup, null), popup))
        assertFalse(isUsagePopup(context(null, usages), popup))
        assertFalse(isUsagePopup(context(stub<JBPopup>(), usages), popup))
    }

    @Test
    fun neverDismissAnAlreadyClosedPopup() {
        val disposed = stub<JBPopup>("isDisposed" to true)
        val hidden = stub<JBPopup>("isDisposed" to false, "isVisible" to false)
        assertFalse(isUsagePopup(context(disposed, usages), disposed))
        assertFalse(isUsagePopup(context(hidden, usages), hidden))
    }

    private fun context(owner: JBPopup?, view: UsageView?) = DataContext { key ->
        when (key) {
            LangDataKeys.POSITION_ADJUSTER_POPUP.name -> owner
            UsageView.USAGE_VIEW_KEY.name -> view
            else -> null
        }
    }
}
