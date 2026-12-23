package com.github.shuryak.changelistbehavior.ide

import com.intellij.openapi.actionSystem.IdeActions

internal suspend fun Scenario.checkFallbacks() {
    val from = open(caller)
    from.caretModel.moveToOffset(from.document.text.indexOf("Unchanged"))
    perform(IdeActions.ACTION_GOTO_DECLARATION, from.contentComponent)
    await("standard navigation to unchanged file") { manager.selectedEditor?.file == unchanged }
    check(selected == caller)
    toggle("SelectOpenedFile", false)
    tree.selectFile(caller)
    val source = open(caller)
    source.caretModel.moveToOffset(source.document.text.indexOf("value"))
    perform(IdeActions.ACTION_GOTO_DECLARATION, source.contentComponent)
    await("diff without tracking") { currentSide(target) != null }
    check(selected == caller)
    toggle("SelectOpenedFile", true)
    await("tracking restored") { selected == target }
    println("IDE PASS unchanged destination and independent options")
}
