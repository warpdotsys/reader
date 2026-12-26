package io.legado.app.help

import kotlinx.coroutines.CancellationException
import mu.KotlinLogging
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Callable
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextAction
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeJavaArray
import org.mozilla.javascript.NativeJavaClass
import org.mozilla.javascript.NativeJavaList
import org.mozilla.javascript.NativeJavaMap
import org.mozilla.javascript.NativeJavaObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.ScriptRuntime
import org.mozilla.javascript.Symbol
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory
import org.mozilla.javascript.Wrapper
import java.util.ArrayDeque
import java.util.Enumeration
import java.util.Optional
import java.util.concurrent.TimeUnit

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

    enum class FailureKind {
        TIMEOUT,
        INSTRUCTION_LIMIT
    }

    class ExecutionException(
        val kind: FailureKind,
        message: String
    ) : RuntimeException(message)

    data class ExecutionLimits(
        val timeoutMillis: Long = 30_000L,
        val maxInstructions: Long = 100_000_000L,
        val observerInterval: Int = 10_000,
        val maxStackDepth: Int = 1_000
    ) {
        companion object {
            val Default = ExecutionLimits()
        }
    }

    data class Evaluation(
        val value: Any?,
        val failure: Throwable?
    ) {
        val isSuccess: Boolean
            get() = failure == null
    }

    private class ExecutionBudget(
        val limits: ExecutionLimits,
        val cancellationCheck: (() -> Unit)?
    ) {
        private val startedAt = System.nanoTime()
        private val deadline = startedAt + TimeUnit.MILLISECONDS.toNanos(
            limits.timeoutMillis.coerceAtLeast(1L)
        )
        private var instructionCount = 0L

        fun check() {
            cancellationCheck?.invoke()
            if (System.nanoTime() >= deadline) {
                throw ExecutionException(
                    FailureKind.TIMEOUT,
                    "书源 JS 执行超过 ${limits.timeoutMillis.coerceAtLeast(1L)}ms"
                )
            }
            if (instructionCount > limits.maxInstructions.coerceAtLeast(1L)) {
                throw ExecutionException(
                    FailureKind.INSTRUCTION_LIMIT,
                    "书源 JS 指令数超过 ${limits.maxInstructions.coerceAtLeast(1L)}"
                )
            }
        }

        fun recordInstructions(count: Int) {
            instructionCount += count
            check()
        }
    }

    private object BudgetContextFactory : ContextFactory() {
        private val budgets = ThreadLocal.withInitial { ArrayDeque<ExecutionBudget>() }

        override fun makeContext(): Context = object : Context(this) {}

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            budgets.get().peekLast()?.recordInstructions(instructionCount)
        }

        fun <T> run(action: ContextAction<T>, executionBudget: ExecutionBudget): T {
            val stack = budgets.get()
            stack.addLast(executionBudget)
            return try {
                super.call(action)
            } finally {
                stack.removeLast()
                if (stack.isEmpty()) budgets.remove()
            }
        }
    }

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
        "java.util.concurrent.",
        "java.util.jar.",
        "java.util.logging.",
        "java.util.prefs.",
        "java.util.zip.",
        "java.util.Formatter",
        "java.util.ResourceBundle",
        "java.util.ServiceLoader",
        "java.util.Timer",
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
        "com.script.",
        "org.jsoup.nodes.",
        "org.jsoup.select.",
        "net.minidev.json."
    )

    /** 只绑定到脚本、但不能靠同名前缀绕过扩展的精确类。 */
    private val EXACT_ALLOWED = setOf(
        "org.jsoup.Jsoup",
        "org.jsoup.helper.HttpConnection\$Response",
        "okhttp3.Response"
    )

    /** Rhino/书源常用的安全包根别名；全部仍经过 isAllowed 过滤。 */
    private val SAFE_PACKAGE_ROOTS = listOf("javax", "org", "net", "okhttp3")

    /**
     * JCA/JCE 会把 Provider 实现藏在高阶能力对象后面（例如 MessageDigest 的
     * 运行时类型是内部委托子类）。脚本仍然只应看见抽象能力，不能看见 Provider
     * 实现类型；包装返回值时把类型收窄到下列基类。
     */
    private val SECURITY_CAPABILITY_TYPES = listOf(
        java.security.MessageDigest::class.java,
        java.security.SecureRandom::class.java,
        javax.crypto.Cipher::class.java,
        javax.crypto.Mac::class.java,
        javax.crypto.SecretKeyFactory::class.java,
        javax.crypto.KeyAgreement::class.java,
        javax.crypto.KeyGenerator::class.java
    )

    /** 只允许为这些明确的 JCA/JCE 运行时实现做能力包装，不开放内部包解析。 */
    private val SECURITY_CAPABILITY_IMPLEMENTATION_PREFIXES = listOf(
        "java.security.",
        "javax.crypto.",
        "sun.security.",
        "com.sun.crypto.provider."
    )

    private fun isResolvable(className: String): Boolean {
        if (className.isNullOrEmpty()) return false
        for (d in DENIED) {
            if (className == d || className.startsWith(d)) return false
        }
        for (a in ALLOWED) {
            /*
             * 只有以 "." 结尾的条目才是包前缀，例如 javax.crypto.。
             * 精确类必须逐字相等；否则 java.security.MessageDigest 会把
             * MessageDigest$Delegate$CloneableDelegate 这类内部实现一起放行。
             */
            if (className == a || (a.endsWith('.') && className.startsWith(a))) return true
        }
        return className in EXACT_ALLOWED
    }

    /**
     * Rhino 初始化宿主对象成员表时还会询问运行时实现类；这些实现类只可作为
     * 已绑定的能力被包装，不能通过 Packages/JavaImporter/importClass 按名字解析。
     */
    fun isAllowed(className: String): Boolean {
        if (isResolvable(className)) return true
        if (className.startsWith("okhttp3.ResponseBody$") ||
            className.startsWith("okhttp3.Headers$") ||
            className.startsWith("okhttp3.MediaType$") ||
            className.startsWith("kotlin.collections.")
        ) {
            return true
        }
        if (SECURITY_CAPABILITY_IMPLEMENTATION_PREFIXES.none { className.startsWith(it) }) {
            return false
        }
        return runCatching {
            val type = Class.forName(
                className,
                false,
                SafeScriptEngine::class.java.classLoader
            )
            securityCapabilityTypeFor(type) != null
        }.getOrDefault(false)
    }

    /**
     * 执行一段书源 JS。签名与原来 `SCRIPT_ENGINE.eval(String, Bindings)` 一致，
     * 失败时返回 null 而不是抛出去（和调用方原来的预期一致）。
     */
    fun eval(js: String, bindings: Map<String, Any?>): Any? =
        evalDetailed(js, bindings).also { result ->
            result.failure?.let { logger.warn("书源 JS 执行失败：{}", it.toString()) }
        }.value

    fun eval(
        js: String,
        bindings: Map<String, Any?>,
        librarySources: List<String>
    ): Any? =
        evalDetailed(js, bindings, librarySources = librarySources).also { result ->
            result.failure?.let { logger.warn("书源 JS 执行失败：{}", it.toString()) }
        }.value

    fun evalDetailed(
        js: String,
        bindings: Map<String, Any?>,
        limits: ExecutionLimits = ExecutionLimits.Default,
        librarySources: List<String> = emptyList(),
        cancellationCheck: (() -> Unit)? = null
    ): Evaluation {
        val budget = ExecutionBudget(limits, cancellationCheck)
        return try {
            BudgetContextFactory.run(
                ContextAction { cx ->
                    configureContext(cx, limits)
                    val scope = createScope(cx, bindings)
                    evaluateLibraries(cx, scope, librarySources, budget)
                    Evaluation(evaluate(cx, scope, js, budget), null)
                },
                budget
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Evaluation(null, e)
        }
    }

    /**
     * 在同一 Rhino 作用域内顺序执行一组绑定。目录 `formatJs` 依赖跨章节
     * 持久化的 `gInt`，逐项调用 [eval] 会丢失该状态。
     */
    fun evalBatch(
        js: String,
        bindings: Map<String, Any?>,
        iterations: List<Map<String, Any?>>,
        limits: ExecutionLimits = ExecutionLimits.Default,
        librarySources: List<String> = emptyList(),
        cancellationCheck: (() -> Unit)? = null
    ): List<Evaluation> {
        if (iterations.isEmpty()) return emptyList()
        val budget = ExecutionBudget(limits, cancellationCheck)
        val results = ArrayList<Evaluation>(iterations.size)
        try {
            BudgetContextFactory.run(
                ContextAction { cx ->
                    configureContext(cx, limits)
                    val scope = createScope(cx, bindings)
                    evaluateLibraries(cx, scope, librarySources, budget)
                    iterations.forEach { values ->
                        results += try {
                            values.forEach { (key, value) ->
                                if (value == null) {
                                    ScriptableObject.deleteProperty(scope, key)
                                } else {
                                    ScriptableObject.putProperty(
                                        scope,
                                        key,
                                        Context.javaToJS(value, scope)
                                    )
                                }
                            }
                            Evaluation(evaluate(cx, scope, js, budget), null)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Evaluation(null, e)
                        }
                    }
                },
                budget
            )
        } catch (e: CancellationException) {
            throw e
        }
        return results
    }

    private fun evaluateLibraries(
        context: Context,
        scope: Scriptable,
        librarySources: List<String>,
        budget: ExecutionBudget
    ) {
        librarySources.forEach { source ->
            if (source.isNotBlank()) {
                evaluate(context, scope, source, budget)
            }
        }
    }

    private fun configureContext(context: Context, limits: ExecutionLimits) {
        context.optimizationLevel = -1          // 解释执行，避免生成字节码
        /*
         * Rhino 1.7.13 在解释模式下会为每次 JS 调用分配解释器 CallFrame；
         * 不设上限时尾递归/深递归可能先耗尽堆并报 OutOfMemoryError，来不及
         * 等到指令观察器回调。先在 Rhino 自己的调用帧层截断，返回可处理的
         * 脚本异常，而不是让单个书源规则拖垮整个 JVM。
         */
        context.maximumInterpreterStackDepth = limits.maxStackDepth.coerceAtLeast(1)
        context.languageVersion = Context.VERSION_ES6
        context.setClassShutter { className -> isAllowed(className) }
        context.wrapFactory = CapabilityWrapFactory
        context.instructionObserverThreshold = limits.observerInterval.coerceIn(100, 1_000_000)
    }

    private fun createScope(context: Context, bindings: Map<String, Any?>): Scriptable {
        // 安全的标准对象：不含 Packages / getClass / importPackage
        val scope = context.initSafeStandardObjects()

        // 书源大量使用 Packages.xxx，按白名单塞回去
        val packages = FilteredPackages(scope)
        ScriptableObject.putProperty(scope, "Packages", packages)
        ScriptableObject.putProperty(scope, "java", FilteredPackages(scope, "java"))
        for (root in SAFE_PACKAGE_ROOTS) {
            ScriptableObject.putProperty(scope, root, FilteredPackages(scope, root))
        }
        ScriptableObject.putProperty(scope, "JavaImporter", SafeJavaImporterFunction(context, scope))
        ScriptableObject.putProperty(scope, "importClass", SafeImportClassFunction(context, scope))

        for ((k, v) in bindings) {
            /*
             * 显式传入 null 的绑定必须仍然存在。事件回调在 result 为空时
             * 常用 `result || ''`；跳过变量会变成 ReferenceError，与 Android
             * 端传入 null 的语义不一致。只有调用方没有放进 Map 的键才保持未定义。
             */
            ScriptableObject.putProperty(
                scope,
                k,
                if (v == null) null else Context.javaToJS(v, scope)
            )
        }
        return scope
    }

    private fun evaluate(
        context: Context,
        scope: Scriptable,
        js: String,
        budget: ExecutionBudget
    ): Any? {
        budget.check()
        val evaluated = context.evaluateString(scope, js, "<rule>", 1, null)
        return normalizeResult(evaluated)
    }

    /**
     * Rhino 调 Java 方法时经常把 String/List 返回值包成 NativeJavaObject。
     * 原来内置脚本引擎会给调用方直接值；这里同样拆掉这层包装，避免正文规则拿到
     * `org.mozilla.javascript.NativeJavaObject@...`。
     */
    private fun normalizeResult(value: Any?): Any? {
        if (value === Undefined.instance) return null
        if (value is OpaqueJavaValue) return value.unwrappedValue()
        if (value !is Wrapper) return value
        /*
         * evalJS 的调用方不只是把结果拼成字符串，还会把 Java API 对象原样拿回来：
         * WebBook 的 loginCheckJs 要求返回 StrResponse，缓存/网络安全 API 也可能
         * 返回集合或自定义对象。Rhino 会把它们包成 NativeJavaObject；若只拆 String/
         * Collection，宿主侧的 `as StrResponse` 或类型判断都会失败。绑定值本身已经
         * 经过 ClassShutter 白名单校验，这里只负责把同一对象交回宿主。
         */
        return value.unwrap()
    }

    private val FORBIDDEN_JAVA_MEMBERS = setOf(
        "class",
        "getClass",
        "getClassLoader",
        "getContextClassLoader",
        "classLoader",
        "forName",
        "wait",
        "notify",
        "notifyAll",
        "clone",
        "finalize",
        "newInstance",
        "setAccessible",
        "trySetAccessible",
        "canAccess",
        "getMethods",
        "getFields",
        "getConstructors",
        "getClasses",
        "getMethod",
        "getField",
        "getConstructor",
        "getSuperclass",
        "getInterfaces",
        "getComponentType",
        "getEnumConstants",
        "getSigners",
        "getProtectionDomain",
        "getModule",
        "getModuleLayer",
        "getResource",
        "getResourceAsStream",
        "getMetaClass",
        "setMetaClass",
        "metaClass",
        "exit",
        "halt",
        "load",
        "loadLibrary",
        "runFinalization"
    )

    private val URL_IO_MEMBERS = setOf(
        "openConnection",
        "openStream",
        "getContent"
    )

    private val RESPONSE_BODY_MEMBERS = setOf(
        "bytes",
        "string",
        "contentType",
        "contentLength",
        "close",
        "toString",
        "hashCode",
        "equals"
    )

    private fun isSafeJavaMemberName(name: String): Boolean {
        if (name in FORBIDDEN_JAVA_MEMBERS) return false
        if (name.startsWith("getDeclared") || name.startsWith("getEnclosing")) return false
        if (name.startsWith("getAnnotation")) return false
        if (name.startsWith("setDeclared")) return false
        return true
    }

    private fun canReadMember(target: Any, name: String): Boolean {
        if (!isSafeJavaMemberName(name)) return false
        if (target is java.net.URL && name in URL_IO_MEMBERS) return false
        if (
            Class.forName("okhttp3.ResponseBody").isInstance(target) &&
            name !in RESPONSE_BODY_MEMBERS
        ) return false
        return true
    }

    private fun securityCapabilityTypeFor(type: Class<*>): Class<*>? =
        SECURITY_CAPABILITY_TYPES.firstOrNull { it.isAssignableFrom(type) }

    private fun staticTypeForExposure(
        staticType: Class<*>?,
        runtimeType: Class<*>,
        fallback: Class<*>
    ): Class<*> {
        if (staticType == null || staticType == Any::class.java) return fallback
        if (!staticType.isAssignableFrom(runtimeType)) return fallback
        return exposedTypeFor(staticType)?.takeIf { it != Any::class.java } ?: fallback
    }

    private fun exposedTypeFor(type: Class<*>): Class<*>? {
        if (type.isPrimitive || type == Any::class.java) return type
        securityCapabilityTypeFor(type)?.let { return it }
        if (
            CharSequence::class.java.isAssignableFrom(type) ||
            Number::class.java.isAssignableFrom(type) ||
            type == Boolean::class.java ||
            type == Boolean::class.javaObjectType ||
            type == Character::class.java ||
            type == Character::class.javaObjectType
        ) {
            return if (isAllowed(type.name)) type else CharSequence::class.java.takeIf {
                CharSequence::class.java.isAssignableFrom(type)
            } ?: Number::class.java.takeIf {
                Number::class.java.isAssignableFrom(type)
            } ?: type
        }
        if (
            Collection::class.java.isAssignableFrom(type) ||
            Map::class.java.isAssignableFrom(type) ||
            Iterable::class.java.isAssignableFrom(type) ||
            Iterator::class.java.isAssignableFrom(type) ||
            Enumeration::class.java.isAssignableFrom(type) ||
            Map.Entry::class.java.isAssignableFrom(type) ||
            Optional::class.java.isAssignableFrom(type)
        ) {
            return when {
                Collection::class.java.isAssignableFrom(type) -> Collection::class.java
                Map::class.java.isAssignableFrom(type) -> Map::class.java
                Iterable::class.java.isAssignableFrom(type) -> Iterable::class.java
                Iterator::class.java.isAssignableFrom(type) -> Iterator::class.java
                Enumeration::class.java.isAssignableFrom(type) -> Enumeration::class.java
                Map.Entry::class.java.isAssignableFrom(type) -> Map.Entry::class.java
                else -> Optional::class.java
            }
        }
        if (
            Class.forName("okhttp3.ResponseBody").isAssignableFrom(type) ||
            Class.forName("okhttp3.Headers").isAssignableFrom(type) ||
            Class.forName("okhttp3.MediaType").isAssignableFrom(type)
        ) {
            return when {
                Class.forName("okhttp3.ResponseBody").isAssignableFrom(type) ->
                    Class.forName("okhttp3.ResponseBody")
                Class.forName("okhttp3.Headers").isAssignableFrom(type) ->
                    Class.forName("okhttp3.Headers")
                else -> Class.forName("okhttp3.MediaType")
            }
        }
        return type.takeIf { isAllowed(it.name) }
    }

    private fun canExposeObjectType(type: Class<*>): Boolean = exposedTypeFor(type) != null

    private fun canExposeArrayComponent(type: Class<*>): Boolean =
        type.isPrimitive || canExposeObjectType(type)

    /**
     * 所有 Java 值与 Java 方法返回值都经过这里。允许类型获得按成员名过滤的
     * 原生包装器；File/Path/Class/反射对象、未知实现类则变成不可调用、不可
     * 传回 Java 构造器的不透明值。
     */
    private object CapabilityWrapFactory : WrapFactory() {
        override fun wrap(
            cx: Context,
            scope: Scriptable,
            value: Any?,
            staticType: Class<*>?
        ): Any? {
            if (value == null || value === Undefined.instance || value is Scriptable) return value
            if (staticType == Void.TYPE) return Undefined.instance
            if (staticType == Character.TYPE) return (value as Character).charValue().code
            if (staticType?.isPrimitive == true) return value
            if (value is Character) return value.toString()
            if (value is String || value is Number || value is Boolean) return value
            if (value is Class<*>) return OpaqueJavaValue(scope, value)
            val runtimeType = value.javaClass
            if (runtimeType.isArray) {
                return if (canExposeArrayComponent(runtimeType.componentType)) {
                    SafeJavaArray(scope, value)
                } else {
                    OpaqueJavaValue(scope, value)
                }
            }
            if (value is List<*>) return SafeNativeJavaList(scope, value)
            if (value is Map<*, *>) return SafeNativeJavaMap(scope, value)
            val exposedType = exposedTypeFor(runtimeType)
            return if (exposedType != null) {
                SafeNativeJavaObject(
                    scope,
                    value,
                    staticTypeForExposure(staticType, runtimeType, exposedType)
                )
            } else {
                OpaqueJavaValue(scope, value)
            }
        }

        override fun wrapAsJavaObject(
            cx: Context,
            scope: Scriptable,
            value: Any?,
            staticType: Class<*>?
        ): Scriptable {
            if (value is Scriptable) return value
            if (value == null) return OpaqueJavaValue(scope, Any())
            if (value is Class<*>) return OpaqueJavaValue(scope, value)
            val runtimeType = value.javaClass
            if (runtimeType.isArray) {
                return if (canExposeArrayComponent(runtimeType.componentType)) {
                    SafeJavaArray(scope, value)
                } else {
                    OpaqueJavaValue(scope, value)
                }
            }
            if (value is String || value is Number || value is Boolean || value is Character) {
                return SafeNativeJavaObject(
                    scope,
                    value,
                    staticTypeForExposure(staticType, runtimeType, runtimeType)
                )
            }
            if (value is List<*>) return SafeNativeJavaList(scope, value)
            if (value is Map<*, *>) return SafeNativeJavaMap(scope, value)
            val exposedType = exposedTypeFor(runtimeType)
            return if (exposedType != null) {
                SafeNativeJavaObject(
                    scope,
                    value,
                    staticTypeForExposure(staticType, runtimeType, exposedType)
                )
            } else {
                OpaqueJavaValue(scope, value)
            }
        }

        override fun wrapNewObject(cx: Context, scope: Scriptable, value: Any?): Scriptable =
            wrapAsJavaObject(cx, scope, value, null)

        override fun wrapJavaClass(
            cx: Context,
            scope: Scriptable,
            javaClass: Class<*>
        ): Scriptable = if (isResolvable(javaClass.name)) {
            SafeNativeJavaClass(scope, javaClass)
        } else {
            OpaqueJavaValue(scope, javaClass)
        }
    }

    private open class SafeNativeJavaObject(
        parent: Scriptable,
        private val target: Any,
        staticType: Class<*>?
    ) : NativeJavaObject(parent, target, staticType ?: target.javaClass) {

        override fun get(name: String, start: Scriptable): Any {
            if (!canReadMember(target, name)) return NOT_FOUND
            return super.get(name, start)
        }

        override fun has(name: String, start: Scriptable): Boolean =
            canReadMember(target, name) && super.has(name, start)

        override fun put(name: String, start: Scriptable, value: Any) {
            if (!canReadMember(target, name)) {
                throw Context.reportRuntimeError("禁止写入 Java 成员：$name")
            }
            super.put(name, start, value)
        }

        override fun delete(name: String) {
            if (canReadMember(target, name)) super.delete(name)
        }

        override fun getIds(): Array<Any> =
            super.getIds().filter { it !is String || canReadMember(target, it) }.toTypedArray()
    }

    private class SafeNativeJavaList(
        parent: Scriptable,
        private val target: List<*>
    ) : NativeJavaList(parent, target) {

        override fun get(name: String, start: Scriptable): Any =
            if (isSafeJavaMemberName(name)) super.get(name, start) else NOT_FOUND

        override fun has(name: String, start: Scriptable): Boolean =
            isSafeJavaMemberName(name) && super.has(name, start)

        override fun put(name: String, start: Scriptable, value: Any) {
            if (!isSafeJavaMemberName(name)) {
                throw Context.reportRuntimeError("禁止写入 Java 成员：$name")
            }
            super.put(name, start, value)
        }

        override fun delete(name: String) {
            if (isSafeJavaMemberName(name)) super.delete(name)
        }

        override fun getIds(): Array<Any> =
            super.getIds().filter { it !is String || isSafeJavaMemberName(it) }.toTypedArray()
    }

    private class SafeNativeJavaMap(
        parent: Scriptable,
        private val target: Map<*, *>
    ) : NativeJavaMap(parent, target) {

        private fun canRead(name: String): Boolean =
            target.containsKey(name) || isSafeJavaMemberName(name)

        override fun get(name: String, start: Scriptable): Any =
            if (canRead(name)) super.get(name, start) else NOT_FOUND

        override fun has(name: String, start: Scriptable): Boolean =
            canRead(name) && super.has(name, start)

        override fun put(name: String, start: Scriptable, value: Any) {
            if (!canRead(name)) {
                throw Context.reportRuntimeError("禁止写入 Java 成员：$name")
            }
            super.put(name, start, value)
        }

        override fun delete(name: String) {
            if (canRead(name)) super.delete(name)
        }

        override fun getIds(): Array<Any> =
            super.getIds().filter { it !is String || canRead(it) }.toTypedArray()
    }

    private class SafeJavaArray(
        parent: Scriptable,
        array: Any
    ) : NativeJavaArray(parent, array) {

        override fun get(name: String, start: Scriptable): Any =
            if (isSafeJavaMemberName(name)) super.get(name, start) else NOT_FOUND

        override fun has(name: String, start: Scriptable): Boolean =
            isSafeJavaMemberName(name) && super.has(name, start)

        override fun put(name: String, start: Scriptable, value: Any) {
            if (!isSafeJavaMemberName(name)) {
                throw Context.reportRuntimeError("禁止写入 Java 成员：$name")
            }
            super.put(name, start, value)
        }

        override fun delete(name: String) {
            if (isSafeJavaMemberName(name)) super.delete(name)
        }

        override fun getIds(): Array<Any> =
            super.getIds().filter { it !is String || isSafeJavaMemberName(it) }.toTypedArray()
    }

    private class SafeNativeJavaClass(
        parent: Scriptable,
        javaClass: Class<*>
    ) : NativeJavaClass(parent, javaClass) {

        override fun get(name: String, start: Scriptable): Any =
            if (isSafeJavaMemberName(name)) super.get(name, start) else NOT_FOUND

        override fun has(name: String, start: Scriptable): Boolean =
            isSafeJavaMemberName(name) && super.has(name, start)

        override fun put(name: String, start: Scriptable, value: Any) {
            if (!isSafeJavaMemberName(name)) {
                throw Context.reportRuntimeError("禁止写入 Java 静态成员：$name")
            }
            super.put(name, start, value)
        }

        override fun getIds(): Array<Any> =
            super.getIds().filter { it !is String || isSafeJavaMemberName(it) }.toTypedArray()
    }

    /**
     * 不实现 Wrapper，因此脚本既拿不到目标的任何成员，也不能把这个值当成 File/
     * Class 等宿主类型传给 Java 构造器。只有在脚本返回宿主时才由 normalizeResult
     * 取出原值，宿主内部仍可按原契约使用。
     */
    private class OpaqueJavaValue(
        parent: Scriptable,
        private val value: Any
    ) : ScriptableObject() {

        init {
            prototype = getObjectPrototype(parent)
            parentScope = parent
        }

        fun unwrappedValue(): Any = value

        override fun getClassName(): String = "OpaqueJavaObject"

        override fun get(name: String, start: Scriptable): Any = NOT_FOUND

        override fun has(name: String, start: Scriptable): Boolean = false

        override fun put(name: String, start: Scriptable, value: Any) {
            throw Context.reportRuntimeError("该 Java 值不可被脚本修改")
        }

        override fun delete(name: String) = Unit

        override fun get(key: Symbol, start: Scriptable): Any = NOT_FOUND

        override fun has(key: Symbol, start: Scriptable): Boolean = false

        override fun put(key: Symbol, start: Scriptable, value: Any) {
            throw Context.reportRuntimeError("该 Java 值不可被脚本修改")
        }

        override fun delete(key: Symbol) = Unit

        override fun getIds(): Array<Any> = emptyArray()

        override fun getDefaultValue(hierarchy: Class<*>?): Any = when (hierarchy) {
            Number::class.java,
            Number::class.javaPrimitiveType,
            Double::class.java,
            Double::class.javaPrimitiveType -> Double.NaN
            Boolean::class.java,
            Boolean::class.javaPrimitiveType -> false
            else -> "[opaque]"
        }
    }

    /**
     * 受控的 JavaImporter：保留 `new JavaImporter(); with (...) {}` 的常见书源写法，
     * 但里面每个标识符仍只从白名单类里解析，不能借 importPackage 绕过 ClassShutter。
     */
    private class SafeJavaImporter(
        cx: Context,
        private val parent: Scriptable,
        initialArgs: Array<Any?>
    ) : ScriptableObject() {

        private val prefixes = ArrayList<String>()
        private val importPackageFunction: BaseFunction

        init {
            prototype = ScriptableObject.getObjectPrototype(parent)
            parentScope = parent
            importPackageFunction = object : BaseFunction(
                this@SafeJavaImporter,
                ScriptableObject.getFunctionPrototype(parent)
            ) {
                override fun getFunctionName(): String = "importPackage"

                override fun call(
                    cx: Context,
                    scope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<Any?>
                ): Any? {
                    val importer = thisObj as? SafeJavaImporter
                        ?: throw Context.reportRuntimeError("importPackage 只能由 JavaImporter 调用")
                    importer.importPackageArgs(args)
                    return Undefined.instance
                }
            }
            importPackageArgs(initialArgs)
        }

        override fun getClassName(): String = "JavaImporter"

        override fun get(name: String, start: Scriptable?): Any {
            if (name == "importPackage") return importPackageFunction
            for (prefix in prefixes.asReversed()) {
                resolveSafeClass(prefix, name, parent)?.let { return it }
            }
            return super.get(name, start)
        }

        override fun has(name: String, start: Scriptable?): Boolean {
            if (name == "importPackage") return true
            if (prefixes.any { resolveSafeClass(it, name, parent) != null }) return true
            return super.has(name, start)
        }

        fun importPackageArgs(args: Array<Any?>) {
            for (arg in args) {
                when (arg) {
                    is FilteredPackages -> {
                        val prefix = arg.packageName
                        if (prefix.isNotEmpty() && prefix !in prefixes) {
                            prefixes.add(prefix)
                        }
                    }
                    is NativeJavaClass -> putImportedClass(arg)
                    else -> throw Context.reportRuntimeError(
                        "msg.not.class.not.pkg: " + Context.toString(arg)
                    )
                }
            }
        }

        private fun putImportedClass(clazz: NativeJavaClass) {
            val javaClass = clazz.classObject
            if (!isResolvable(javaClass.name)) {
                throw Context.reportRuntimeError("msg.not.class: " + javaClass.name)
            }
            ScriptableObject.putProperty(parent, javaClass.simpleName, clazz)
        }
    }

    private class SafeJavaImporterFunction(
        cx: Context,
        private val parent: Scriptable
    ) : BaseFunction(parent, ScriptableObject.getFunctionPrototype(parent)) {
        override fun getFunctionName(): String = "JavaImporter"

        override fun call(
            cx: Context,
            scope: Scriptable,
            thisObj: Scriptable,
            args: Array<Any?>
        ): Any = SafeJavaImporter(cx, parent, args)

        override fun construct(
            cx: Context,
            scope: Scriptable,
            args: Array<Any?>
        ): Scriptable = SafeJavaImporter(cx, parent, args)
    }

    /**
     * Rhino 的 `importClass(org.jsoup.Jsoup)` 写法。只把通过白名单的类写进全局作用域。
     */
    private class SafeImportClassFunction(
        cx: Context,
        private val globalScope: Scriptable
    ) : BaseFunction(globalScope, ScriptableObject.getFunctionPrototype(globalScope)) {
        override fun getFunctionName(): String = "importClass"

        override fun call(
            cx: Context,
            scope: Scriptable,
            thisObj: Scriptable,
            args: Array<Any?>
        ): Any? {
            for (arg in args) {
                val nativeClass = when (arg) {
                    is NativeJavaClass -> arg
                    is Wrapper -> (arg.unwrap() as? Class<*>)?.let {
                        SafeNativeJavaClass(globalScope, it)
                    }
                    else -> null
                } ?: throw Context.reportRuntimeError("msg.not.class: " + Context.toString(arg))
                val javaClass = nativeClass.classObject
                if (!isResolvable(javaClass.name)) {
                    throw Context.reportRuntimeError("msg.not.class: " + javaClass.name)
                }
                ScriptableObject.putProperty(globalScope, javaClass.simpleName, nativeClass)
            }
            return Undefined.instance
        }
    }

    private fun resolveSafeClass(prefix: String, name: String, scope: Scriptable): Any? {
        val className = if (prefix.isEmpty()) name else "$prefix.$name"
        if (!isResolvable(className)) return null
        return try {
            SafeNativeJavaClass(scope, Class.forName(className))
        } catch (_: Throwable) {
            null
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

        val packageName: String
            get() = prefix

        init {
            prototype = getObjectPrototype(scope)
            parentScope = scope
        }

        override fun get(name: String, start: Scriptable?): Any {
            val path = if (prefix.isEmpty()) name else "$prefix.$name"
            if (!couldBePrefix(path) && !isResolvable(path)) return NOT_FOUND
            // 先试当成完整的类
            try {
                val cls = Class.forName(path)
                if (!isResolvable(path)) return NOT_FOUND
                return SafeNativeJavaClass(scope, cls)
            } catch (e: Throwable) {
                // 不是类，就是下一层包名
            }
            /*
             * 白名单里既有精确类，也有整包前缀（如 javax.crypto.）。
             * javax.crypto.spec 本身不是类，但仍是放行包下面的中间包；
             * 只看 couldBePrefix(path) 会把第一层中间包误判成不存在，
             * 导致 Packages.javax.crypto.spec.SecretKeySpec 无法解析。
             */
            return if (couldBePrefix(path) || isResolvable(path)) {
                FilteredPackages(scope, path)
            } else {
                NOT_FOUND
            }
        }

        override fun has(name: String, start: Scriptable?): Boolean {
            val path = if (prefix.isEmpty()) name else "$prefix.$name"
            return couldBePrefix(path) || isResolvable(path)
        }

        override fun getClassName(): String = "Packages"

        /** 这个路径是不是「白名单里某个类的前缀」，或者本身是放行的包名。 */
        private fun couldBePrefix(path: String): Boolean {
            if (DENIED.any { path == it.trimEnd('.') || path.startsWith(it) }) return false
            return ALLOWED.any { it.startsWith("$path.") || it == path }
        }
    }
}
