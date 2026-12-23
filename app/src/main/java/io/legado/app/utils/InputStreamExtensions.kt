package io.legado.app.utils

import java.io.InputStream
import java.util.*

fun InputStream?.isJson(): Boolean {
    this ?: return false
    this.use {
        val byteArray = ByteArray(128)
        val firstCount = it.read(byteArray)
        if (firstCount <= 0) return false
        val a = String(byteArray, 0, firstCount).trim()
        // 小于 128 字节时读到的就是全部内容，不能再按尾部长度跳过
        val remaining = it.available()
        if (remaining > 128) {
            it.skip(remaining - 128L)
        }
        val secondCount = it.read(byteArray)
        val b = if (secondCount > 0) String(byteArray, 0, secondCount).trim() else ""
        return (a + b).isJson()
    }
}

fun InputStream?.contains(str: String): Boolean {
    this ?: return false
    this.use {
        val scanner = Scanner(it)
        return scanner.findWithinHorizon(str, 0) != null
    }
}
