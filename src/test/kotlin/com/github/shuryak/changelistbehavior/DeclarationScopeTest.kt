package com.github.shuryak.changelistbehavior

import com.intellij.openapi.editor.CaretModel
import com.intellij.openapi.editor.Editor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeclarationScopeTest {
    private val scope = DeclarationScope()
    private val source = editorAt(10)

    @Test
    fun onlyTheActionOriginCanRedirectToDiff() {
        assertFalse(scope.matches(source, 10))
        scope.begin(source)
        assertTrue(scope.matches(source, 10))
        assertFalse(scope.matches(editorAt(10), 10))
        assertFalse(scope.matches(source, 11))
        scope.end()
        assertFalse(scope.matches(source, 10))
    }

    @Test
    fun missingOrDisposedEditorClearsThePreviousRequest() {
        scope.begin(source)
        scope.begin(null)
        assertFalse(scope.matches(source, 10))
        val disposed = editorAt(10, disposed = true)
        scope.begin(source)
        scope.begin(disposed)
        assertFalse(scope.matches(source, 10))
        assertFalse(scope.matches(disposed, 10))
    }

    private fun editorAt(offset: Int, disposed: Boolean = false): Editor {
        val caret = stub<CaretModel>("getOffset" to offset)
        return stub("getCaretModel" to caret, "isDisposed" to disposed)
    }
}
