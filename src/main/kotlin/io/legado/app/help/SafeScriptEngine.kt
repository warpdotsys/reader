package io.legado.app.help

import mu.KotlinLogging
import org.mozilla.javascript.Callable
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.ScriptRuntime
import org.mozilla.javascript.Wrapper

/**
 * 书源 JS 规则的沙箱。
 *
 * ## 为什么需要
 *
 * 这个项目允许书源在规则里写 JS（`@js:` / `<js>`），在**服务器**上执行。
 * 实测（2026-12-01）确认，一条普通书源规则就能：
 *
 *     var f = Packages.java.nio.file.Files;
 *     var p = Packages.java.nio.file.Paths;
 *     new Packages.java.lang.String(f.readAllBytes(p.get("/etc/passwd")));
 *
 * 直接把容器的 /etc/passwd 读出来。`Packages.java.lang.ProcessBuilder`
 * 同样可达 —— 也就是说这是任意文件读写 + 远程命令执行。
 *
 * 而书源是从社区下载、从别人给的 JSON 导入的。用户以为在导入"阅读规则"，
 * 实际上是在往自己的服务器上装可执行代码。
 *
 * ## 原来的"沙箱"
 *
 * 内置引擎 `com.script.javascript.RhinoClassShutter` 的黑名单只有三条：
 *
 *     java.lang.Runtime / java.io.File / java.security.AccessController
 *
 * 剩下全是敞开的。而且 Rhino 的 `ClassShutter` 只拦「通过 Packages 按名字
 * 解析类」这一条路，对已经拿到的对象再 `.getClass()` 反射是拦不住的。
 *
 * ## 这里的做法
 *
 * 不用内置引擎，自己建 Context：
 *
 * 1. `initSafeStandardObjects()` —— 标准 JS 全局对象，**不含** Packages /
 *    getClass / JavaAdapter / importPackage 这些 Java 入口
 * 2. 再把 `Packages` 作为**白名单代理**塞回去 —— 社区书源大量使用
 *    `Packages.java.util.*`、`Packages.javax.crypto.*`，全禁会废掉 300 多个源
 * 3. 同时挂一个 ClassShutter 作为第二层
 *
 * ## 残余风险（如实说明）
 *
 * Rhino 的 ClassShutter 只作用于「按名字找类」。已经通过绑定传进去的 Java 对象
 * （`java` = AnalyzeUrl 实例、`cache`、`cookie` 等）仍然可以被 `.getClass()`
 * 反射，理论上还能绕。要彻底封死需要把脚本放到独立进程里跑。
 * 这一层挡的是「随手一条规则就能读文件 / 起进程」，不是「国家级对抗」。
 */
object SafeScriptEngine {

    private val logger = KotlinLogging.logger { }

    /** 明确禁止，优先级高于白名单。 */
    private val DENIED = listOf(
        "java.lang.Runtime",
        "java.lang.ProcessBuilder",
        "java.lang.Process",
        "java.lang.Class",
        "java.lang.ClassLoader",
        "java.lang.Thread",
        "java.lang.ThreadGroup",
        "java.lang.reflect.",
        "java.lang.invoke.",
        "java.lang.SecurityManager",
        "java.nio.file.",
        "java.nio.channels.",
        "java.io.File",
        "java.io.FileInputStream",
        "java.io.FileOutputStream",
        "java.io.RandomAccessFile",
        "java.io.FileDescriptor",
        "java.net.Socket",
        "java.net.ServerSocket",
        "java.net.DatagramSocket",
        "java.net.HttpURLConnection",
        "java.net.InetAddress",
        "javax.script.",
        "javax.naming.",
        "org.mozilla.javascript.",
        "sun.",
        "jdk.",
        "com.sun."
    )

    /**
     * 放行的前缀。社区书源实际用到的是：
     *   java.lang.String / StringBuilder / Integer / Long / Double / Math
     *   java.util.*（集合、Base64）
     *   javax.crypto.* / javax.crypto.spec.*（解密正文）
     *   java.net.URL / URLEncoder / URLDecoder
     */
    private val ALLOWED = listOf(
        "java.lang.String",
        "java.lang.StringBuilder",
        "java.lang.CharSequence",
        "java.lang.Integer",
        "java.lang.Long",
        "java.lang.Double",
        "java.lang.Float",
        "java.lang.Boolean",
        "java.lang.Byte",
        "java.lang.Short",
        "java.lang.Character",
        "java.lang.Number",
        "java.lang.Math",
        "java.lang.Object",
        "java.lang.Iterable",
        "java.lang.Comparable",
        "java.lang.Exception",
        "java.util.",
        "java.math.",
        "java.security.MessageDigest",
        "java.security.SecureRandom",
        "java.net.URL",
        "java.net.URI",
        "java.net.URLEncoder",
        "java.net.URLDecoder",
        "java.io.ByteArrayInputStream",
        "java.io.ByteArrayOutputStream",
        "javax.crypto.",
        /*
         * 自家对象必须放行。
         *
         * Rhino 的 ClassShutter 不只在按名字解析 Packages 时被问，把绑定值包成
         * NativeJavaObject 时也会问一次。实测漏了这几条会把 chapter/book/source
         * 这些绑定全拦掉，报
         *   Access to Java class "io.legado.app.data.entities.BookChapter" is prohibited
         * 于是**每一条 JS 规则都失败**，搜索直接崩（BookList 断言内容不可空）。
         */
        "io.legado.app.",
        "io.legato.",
        "com.htmake.reader.",
        "com.script."
    )

    fun isAllowed(className: String): Boolean {
        if (className.isNullOrEmpty()) return false
        for (d in DENIED) {
            if (className == d || className.startsWith(d)) return false
        }
        for (a in ALLOWED) {
            if (className == a || className.startsWith(a)) return true
        }
        return false
    }

    /**
     * 执行一段书源 JS。签名与原来 `SCRIPT_ENGINE.eval(String, Bindings)` 一致，
     * 失败时返回 null 而不是抛出去（和调用方原来的预期一致）。
     */
    fun eval(js: String, bindings: Map<String, Any?>): Any? {
        var cx: Context? = null
        return try {
            cx = Context.enter()
            cx.optimizationLevel = -1          // 解释执行，避免生成字节码
            cx.languageVersion = Context.VERSION_ES6
            cx.setClassShutter { className -> isAllowed(className) }

            // 安全的标准对象：不含 Packages / getClass / importPackage
            val scope = cx.initSafeStandardObjects()

            // 书源大量使用 Packages.xxx，按白名单塞回去
            val packages = FilteredPackages(scope)
            ScriptableObject.putProperty(scope, "Packages", packages)
            ScriptableObject.putProperty(scope, "java", packages)  // 老写法有时直接写 java.util.xxx

            for ((k, v) in bindings) {
                if (v == null) continue
                ScriptableObject.putProperty(scope, k, Context.javaToJS(v, scope))
            }

            cx.evaluateString(scope, js, "<rule>", 1, null)
        } catch (e: Throwable) {
            logger.warn("书源 JS 执行失败：{}", e.toString())
            null
        } finally {
            cx?.let { Context.exit() }
        }
    }

    /**
     * `Packages` 的替代品：只在被访问时按白名单解析类。
     *
     * 逐级访问 `Packages.java.util.Base64` 时，代理必须记住自己已经走到哪一节
     * （`java` → `java.util` → `java.util.Base64`），否则每层都从零开始找不到类。
     */
    private class FilteredPackages(
        private val scope: Scriptable,
        private val prefix: String = ""
    ) : ScriptableObject() {

        init {
            prototype = getObjectPrototype(scope)
            parentScope = scope
        }

        override fun get(name: String, start: Scriptable?): Any {
            val path = if (prefix.isEmpty()) name else "$prefix.$name"
            if (!couldBePrefix(path) && !isAllowed(path)) return NOT_FOUND
            // 先试当成完整的类
            try {
                val cls = Class.forName(path)
                if (!isAllowed(path)) return NOT_FOUND
                return Context.javaToJS(cls, scope)
            } catch (e: Throwable) {
                // 不是类，就是下一层包名
            }
            return if (couldBePrefix(path)) FilteredPackages(scope, path) else NOT_FOUND
        }

        override fun has(name: String, start: Scriptable?): Boolean {
            val path = if (prefix.isEmpty()) name else "$prefix.$name"
            return couldBePrefix(path) || isAllowed(path)
        }

        override fun getClassName(): String = "Packages"

        /** 这个路径是不是「白名单里某个类的前缀」，或者本身是放行的包名。 */
        private fun couldBePrefix(path: String): Boolean {
            if (DENIED.any { path == it.trimEnd('.') || path.startsWith(it) }) return false
            return ALLOWED.any { it.startsWith("$path.") || it == path }
        }
    }
}
