package io.legado.app.data.entities

import io.legado.app.constant.AppConst
import io.legado.app.help.CacheManager
import io.legado.app.help.JsExtensions
import io.legado.app.help.SafeScriptEngine
import io.legado.app.help.SharedJsLibrary
import io.legado.app.help.http.CookieStore
import io.legado.app.utils.Base64
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.lang.Exception
import com.script.SimpleBindings

interface BaseSource : JsExtensions {

    var concurrentRate: String?
    var loginUrl: String?
    var loginUi: String?
    var header: String?
    var enabledCookieJar: Boolean?
    var jsLib: String?
    val tag: String

    val key: String

    override val source: BaseSource
        get() = this

    val loginJs: String?
        get() {
            val loginJs = loginUrl ?: return null
            return when {
                loginJs.startsWith("@js:") -> loginJs.substring(4)
                loginJs.startsWith("<js>") -> loginJs.substring(4, loginJs.lastIndexOf("<"))
                else -> loginJs
            }
        }

    fun login() {
        loginJs?.let { evalJS(it) }
    }

    fun getHeaderMap(hasLoginHeader: Boolean = false): HashMap<String, String> {
        val map = HashMap<String, String>()
        map["User-Agent"] = AppConst.userAgent
        header?.let { header ->
            val headerStr = when {
                header.startsWith("@js:", true) -> evalJS(header.substring(4)).toString()
                header.startsWith("<js>", true) -> evalJS(header.substring(4, header.lastIndexOf("<"))).toString()
                else -> header
            }
            GSON.fromJsonObject<Map<String, String>>(headerStr).getOrNull()?.let { map.putAll(it) }
        }
        if (hasLoginHeader) {
            getLoginHeaderMap()?.let { map.putAll(it) }
        }
        return map
    }

    val loginHeader: String?
        get() {
            val cache = CacheManager(userNameSpace)
            return cache.get("loginHeader_$key")
        }

    fun getLoginHeaderMap(): Map<String, String>? {
        val header = loginHeader ?: return null
        return GSON.fromJsonObject<Map<String, String>>(header).getOrNull()
    }

    fun putLoginHeader(header: String) {
        val cache = CacheManager(userNameSpace)
        cache.put("loginHeader_$key", header)
    }

    fun removeLoginHeader() {
        val cache = CacheManager(userNameSpace)
        cache.delete("loginHeader_$key")
    }

    val loginInfo: String?
        get() {
            return try {
                val key = AppConst.userAgent.encodeToByteArray()
                val cache = CacheManager(userNameSpace)
                val raw = cache.get("userInfo_$key") ?: return null
                val encodeBytes = EncoderUtils.base64Decode(raw, 0).toByteArray(Charsets.UTF_8)
                val decodeBytes = EncoderUtils.decryptAES(encodeBytes, key) ?: return null
                String(decodeBytes, Charsets.UTF_8)
            } catch (e: Exception) {
                log("获取登陆信息出错 ${e.localizedMessage}")
                null
            }
        }

    fun getLoginInfoMap(): Map<String, String>? =
        GSON.fromJsonObject<Map<String, String>>(loginInfo).getOrNull()

    fun putLoginInfo(info: String): Boolean {
        return try {
            val key = AppConst.userAgent.encodeToByteArray()
            val encodeBytes = EncoderUtils.encryptAES(info.toByteArray(Charsets.UTF_8), key)!!
            val encodeStr = Base64.encodeToString(encodeBytes, 0)
            val cache = CacheManager(userNameSpace)
            cache.put("userInfo_$key", encodeStr)
            true
        } catch (e: Exception) {
            log("保存登陆信息出错 ${e.localizedMessage}")
            false
        }
    }

    fun removeLoginInfo() {
        val cache = CacheManager(userNameSpace)
        cache.delete("userInfo_$key")
    }

    var variable: String?
        get() {
            val cache = CacheManager(userNameSpace)
            return cache.get("sourceVariable_$key")
        }
        set(variable) {
            val cache = CacheManager(userNameSpace)
            if (variable != null) {
                cache.put("sourceVariable_$key", variable)
            } else {
                cache.delete("sourceVariable_$key")
            }
        }

    @Throws(Exception::class)
    fun evalJS(jsStr: String, bindingsConfig: SimpleBindings.() -> Unit = {}): Any? {
        return evalJSDetailed(jsStr, bindingsConfig).value
    }

    fun evalJSDetailed(
        jsStr: String,
        bindingsConfig: SimpleBindings.() -> Unit = {}
    ): SafeScriptEngine.Evaluation {
        val bindings = SimpleBindings()
        bindings.bindingsConfig()
        bindings["java"] = this
        bindings["source"] = this
        bindings["baseUrl"] = key
        bindings["cookie"] = CookieStore(userNameSpace)
        bindings["cache"] = CacheManager(userNameSpace)
        val libraries = try {
            SharedJsLibrary.resolve(jsLib, userNameSpace)
        } catch (e: Throwable) {
            return SafeScriptEngine.Evaluation(null, e)
        }
        /*
         * 走 SafeScriptEngine，不用内置引擎。
         * 内置引擎的黑名单只有 Runtime / File / AccessController 三条，
         * 实测一条普通书源规则就能读 /etc/passwd 并起进程。详见 SafeScriptEngine 注释。
         */
        return SafeScriptEngine.evalDetailed(
            jsStr,
            bindings,
            librarySources = libraries
        )
    }
}
