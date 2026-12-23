package com.github.shuryak.changelistbehavior

import com.intellij.testFramework.LightVirtualFile

internal class LocalFile(name: String) : LightVirtualFile(name) {
    override fun isInLocalFileSystem() = true
}
