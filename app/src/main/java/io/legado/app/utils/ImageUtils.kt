package io.legado.app.utils

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * 加密图片解密工具
 */
object ImageUtils {

    /**
     * @param isCover 根据这个执行书源中不同的解密规则
     * @return 解密失败返回Null 解密规则为空不处理
     */
    fun decode(
        src: String, bytes: ByteArray, isCover: Boolean,
        source: BaseSource?, book: Book? = null
    ): ByteArray? {
        val ruleJs = getRuleJs(source, isCover)
        if (ruleJs.isNullOrBlank()) return bytes
        // data URL 里通常已是书源规则自己内联好的成品图片（常见做法：JS 里下载并解密后 base64 成 data URL），
        // 再套一次解密规则会二次解密把图片打坏（Ac_fun 源就是异或两次导致正文图片全部解不出来）。
        if (src.startsWith("data:", ignoreCase = true) && isImageBytes(bytes)) return bytes
        //解密库hutool.crypto ByteArray|InputStream -> ByteArray
        val decoded = kotlin.runCatching {
            source?.evalJS(ruleJs) {
                put("book", book)
                put("result", bytes)
                put("src", src)
            } as ByteArray
        }.onFailure {
            AppLog.putDebug("${src}解密错误", it)
        }.getOrNull()
        // 解出来不是图片、原始字节反而是图片：说明这份数据不需要再解（或规则失效），回退原始字节
        if (decoded == null) return if (isImageBytes(bytes)) bytes else null
        if (!isImageBytes(decoded) && isImageBytes(bytes)) return bytes
        return decoded
    }

    fun decode(
        src: String, inputStream: InputStream, isCover: Boolean,
        source: BaseSource?, book: Book? = null
    ): InputStream? {
        val ruleJs = getRuleJs(source, isCover)
        if (ruleJs.isNullOrBlank()) return inputStream
        // 需要对比解密前后的字节，先整段读出；解密规则本身也是整段读取，不额外增加峰值
        val original = inputStream.readBytes()
        if (src.startsWith("data:", ignoreCase = true) && isImageBytes(original)) {
            return ByteArrayInputStream(original)
        }
        //解密库hutool.crypto ByteArray|InputStream -> ByteArray
        val decoded = kotlin.runCatching {
            source?.evalJS(ruleJs) {
                put("book", book)
                put("result", ByteArrayInputStream(original))
                put("src", src)
            } as ByteArray
        }.onFailure {
            AppLog.putDebug("${src}解密错误", it)
        }.getOrNull()
        if (decoded == null) return if (isImageBytes(original)) ByteArrayInputStream(original) else null
        if (!isImageBytes(decoded) && isImageBytes(original)) return ByteArrayInputStream(original)
        return ByteArrayInputStream(decoded)
    }

    /**
     * 对 data: 内联图补跑 imageDecode 规则，仅保留其副作用（返回值被丢弃）。
     *
     * 背景：data: URL 内联图（典型如「番茄段评」书源的段评气泡标记图）的字节已是成品图片，
     * 本项目在字节层面跳过解密（见 [decode] 的 data URL 短路）；但该类书源把 imageDecode
     * 当作"图片加载回调"使用——规则里 `cache.deleteMemory(...)` 清理掉内容处理期
     * `cache.putMemory(...,'1')` 写入的点击守卫，若完全不执行规则，点击段评气泡时守卫命中、
     * 脚本静默早退，评论弹窗永远打不开。因此在跳过字节解密的路径（[BookHelp.saveImage]）
     * 仍要调用本方法。
     */
    fun runDecodeRuleForSideEffect(src: String, source: BaseSource?, book: Book?) {
        if (!src.startsWith("data:", ignoreCase = true)) return
        val ruleJs = getRuleJs(source, isCover = false) ?: return
        val nonNullSource = source ?: return
        runCatching {
            nonNullSource.evalJS(ruleJs) {
                put("book", book)
                put("result", ByteArray(0))
                put("src", src)
            }
        }.onFailure {
            AppLog.putDebug("${src.take(64)}图片解密规则副作用执行失败", it)
        }
    }

    fun skipDecode(source: BaseSource?, isCover: Boolean): Boolean {
        return getRuleJs(source, isCover).isNullOrBlank()
    }

    /**
     * 按文件头判断字节是否已经是可识别的图片。
     *
     * 只做格式签名判断（不解码像素），用于区分「书源已内联成品图片」与「仍需按规则解密的数据」。
     */
    internal fun isImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        fun at(index: Int) = bytes[index].toInt() and 0xFF
        // JPEG
        if (at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF) return true
        // PNG
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return true
        // GIF87a / GIF89a
        if (at(0) == 'G'.code && at(1) == 'I'.code && at(2) == 'F'.code && at(3) == '8'.code) return true
        // BMP
        if (at(0) == 'B'.code && at(1) == 'M'.code) return true
        if (bytes.size >= 12) {
            // WebP: RIFF....WEBP
            if (at(0) == 'R'.code && at(1) == 'I'.code && at(2) == 'F'.code && at(3) == 'F'.code &&
                at(8) == 'W'.code && at(9) == 'E'.code && at(10) == 'B'.code && at(11) == 'P'.code
            ) return true
            // HEIF / AVIF: 4 字节长度 + ftyp
            if (at(4) == 'f'.code && at(5) == 't'.code && at(6) == 'y'.code && at(7) == 'p'.code) return true
        }
        // SVG / XML 文本
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return head.startsWith("<svg", ignoreCase = true) ||
            head.startsWith("<?xml", ignoreCase = true)
    }

    private fun getRuleJs(
        source: BaseSource?, isCover: Boolean
    ): String? {
        return when (source) {
            is BookSource ->
                if (isCover) source.coverDecodeJs
                else source.getContentRule().imageDecode

            is RssSource -> source.coverDecodeJs
            else -> null
        }
    }

}
