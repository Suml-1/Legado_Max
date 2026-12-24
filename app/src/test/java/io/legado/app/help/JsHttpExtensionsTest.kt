package io.legado.app.help

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.BaseSource
import org.jsoup.Connection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 回归：书源 JS 里 `java.post(url, body, JSON.stringify(header))` 的字符串请求头重载
 * 必须能被 Rhino 解析并转成 Map，缺失时方法是找不到而直接抛 TypeError。
 */
class JsHttpExtensionsTest {

    private class HeaderProbe : JsHttpExtensions {
        var lastHeaders: Map<String, String>? = null

        var lastPostHeaders: Map<String, String>? = null

        override fun getSource(): BaseSource? = null

        override fun getTag(): String? = null

        override fun get(urlStr: String, headers: Map<String, String>): Connection.Response {
            lastHeaders = headers
            throw IllegalStateException("captured")
        }

        override fun post(urlStr: String, body: String, headers: Map<String, String>): Connection.Response {
            lastPostHeaders = headers
            throw IllegalStateException("captured")
        }
    }

    @Test
    fun jsonStringHeaderResolvesInRhino() {
        val probe = HeaderProbe()
        val bindings = ScriptBindings()
        bindings["java"] = probe
        runCatching {
            RhinoScriptEngine.eval(
                """java.get("https://pd.qq.com/", JSON.stringify({"Referer":"https://pd.qq.com/"}))""",
                bindings,
            )
        }
        assertEquals(mapOf("Referer" to "https://pd.qq.com/"), probe.lastHeaders)

        runCatching {
            RhinoScriptEngine.eval(
                """java.post("https://pd.qq.com/", "{}", JSON.stringify({"Content-Type":"application/json"}))""",
                bindings,
            )
        }
        assertEquals(mapOf("Content-Type" to "application/json"), probe.lastPostHeaders)
    }
}
