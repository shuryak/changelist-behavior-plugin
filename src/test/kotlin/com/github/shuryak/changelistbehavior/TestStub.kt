package com.github.shuryak.changelistbehavior

import java.lang.reflect.Proxy

internal inline fun <reified T> stub(vararg properties: Pair<String, Any>): T {
    val values = properties.toMap()
    val type = T::class.java
    return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
        values.getValue(method.name)
    } as T
}
