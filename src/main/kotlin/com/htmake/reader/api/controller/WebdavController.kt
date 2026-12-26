package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.api.WebviewOriginPolicy
import com.htmake.reader.entity.User
import com.htmake.reader.license.LicenseService
import com.htmake.reader.utils.asJsonObject
import com.htmake.reader.utils.deleteRecursively
import com.htmake.reader.utils.genEncryptedPassword
import com.htmake.reader.utils.getStorage
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.globalHandler
import com.htmake.reader.utils.replaceFileAtomically
import com.htmake.reader.utils.toDataClass
import io.legado.app.utils.EncoderUtils
import io.vertx.ext.web.Router
import io.vertx.ext.web.RoutingContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.slf4j.MDCContext
import mu.KLogger
import mu.KotlinLogging
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.CoroutineContext

private const val WEBCLIENT_STAGING_DIR = ".reader-webdav-tmp"
private val logger: KLogger = KotlinLogging.logger { }

private data class ActiveWebdavLock(
    val token: String,
    val expiresAt: Long,
    val depth: String,
    val owner: String = "",
    val rootHref: String = ""
)

/**
 * WebDAV 服务端：把用户书仓目录按 WebDAV 协议暴露给客户端（PROPFIND/MKCOL/PUT/GET/DELETE/MOVE/COPY/LOCK/UNLOCK）。
 * 路由在 init 里挂到 `/reader3/webdav*`，鉴权走 Basic，业务方法都从 URL 推导本地路径。
 */
class WebdavController(
    coroutineContext: CoroutineContext,
    router: Router,
    onHandlerError: (RoutingContext, Exception) -> Unit
) : BaseController(coroutineContext) {

    /** 进程内写锁：覆盖同路径以及 Depth: infinity 的祖先/后代。 */
    private val activeLocks = ConcurrentHashMap<String, ActiveWebdavLock>()

    init {
        router.route("/reader3/webdav*").globalHandler {
            val licensePolicy = LicenseService.policy(it.request().host())
            if (!licensePolicy.feature("webdav")) {
                it.response().setStatusCode(403).end("当前许可证未开启 WebDAV 功能")
                return@globalHandler
            }
            it.addHeadersEndHandler { _ ->
                val res = it.response()
                res.putHeader("DAV", "1,2")
                val origin = it.request().getHeader("Origin")?.trim().orEmpty()
                val secureTransport = WebviewOriginPolicy.transportIsSecure(it.request().isSSL) { name ->
                    it.request().getHeader(name)
                }
                if (origin.isNotEmpty()) {
                    res.putHeader("Vary", "Origin")
                    if (WebviewOriginPolicy.isSameOrigin(origin, it.request().getHeader("Host"), secureTransport)) {
                        res.putHeader("Access-Control-Allow-Origin", origin)
                        res.putHeader("Access-Control-Allow-Credentials", "true")
                    } else {
                        res.putHeader("Access-Control-Allow-Origin", "*")
                    }
                } else {
                    res.putHeader("Access-Control-Allow-Origin", "*")
                }
                res.putHeader(
                    "Access-Control-Allow-Methods",
                    "OPTIONS,HEAD,DELETE,GET,PUT,PROPFIND,PROPPATCH,MKCOL,MOVE,COPY,LOCK,UNLOCK"
                )
                res.putHeader(
                    "Access-Control-Allow-Headers",
                    "Authorization,Content-Type,Depth,Destination,If,Lock-Token,Overwrite,Timeout,Translate"
                )
                res.putHeader("Access-Control-Expose-Headers", "DAV, content-length, Allow, ETag, Last-Modified, Lock-Token")
                res.putHeader("MS-Author-Via", "DAV")
                res.putHeader("Allow", "OPTIONS,HEAD,DELETE,GET,PUT,PROPFIND,PROPPATCH,MKCOL,MOVE,COPY,LOCK,UNLOCK")
                if (appConfig.secure) {
                    res.putHeader("WWW-Authenticate", "Basic realm=\"Default realm\"")
                }
            }
            val rawMethod = it.request().method().name()
            if (!checkAuthorization(it)) {
                if (
                    rawMethod.equals("HEAD") ||
                    rawMethod.equals("PROPFIND") ||
                    rawMethod.equals("PROPPATCH") ||
                    rawMethod.equals("MKCOL") ||
                    rawMethod.equals("PUT") ||
                    rawMethod.equals("GET") ||
                    rawMethod.equals("DELETE") ||
                    rawMethod.equals("MOVE") ||
                    rawMethod.equals("COPY") ||
                    rawMethod.equals("LOCK") ||
                    rawMethod.equals("UNLOCK")
                ) {
                    it.response().setStatusCode(401).end()
                    return@globalHandler
                }
                val authorization = it.request().getHeader("Authorization")
                if (rawMethod.equals("OPTIONS") && authorization != null) {
                    it.response().setStatusCode(401).end()
                    return@globalHandler
                }
            }

            when (rawMethod) {
                "HEAD" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavHead(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "PROPFIND" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavList(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "PROPPATCH" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavProppatch(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "MKCOL" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavMkdir(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "PUT" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavUpload(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "GET" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavDownload(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "DELETE" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavDelete(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "MOVE" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavMove(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "COPY" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavCopy(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "LOCK" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavLock(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "UNLOCK" -> launch(MDCContext() + Dispatchers.IO) {
                    try {
                        webdavUnLock(it)
                    } catch (e: Exception) {
                        onHandlerError(it, e)
                    }
                }

                "OPTIONS" -> it.response().setStatusCode(200).end()
                else -> it.response().setStatusCode(405).end()
            }
        }
    }

    fun checkAuthorization(context: RoutingContext): Boolean {
        if (!appConfig.secure) {
            return true
        }
        val authorization = context.request().getHeader("Authorization")?.trim().orEmpty()
        if (!authorization.startsWith("Basic ", ignoreCase = true)) {
            return false
        }
        val decoded = runCatching {
            EncoderUtils.base64Decode(authorization.substring(6).trim())
        }.getOrNull() ?: return false
        val auth = decoded.split(":", limit = 2)
        if (auth.size < 2 || auth[0].isBlank()) {
            return false
        }
        val username = auth[0]
        val password = auth[1]
        if (!SafePathSegment.isValid(username)) {
            return false
        }
        var userMap: MutableMap<String, Map<String, Any>> = LinkedHashMap()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
        }
        val existedUser = userMap[username]
        if (existedUser == null) {
            return false
        }
        val userInfo = existedUser.toDataClass<User>()
        if (userInfo == null) {
            return false
        }
        val passwordEncrypted = genEncryptedPassword(password, userInfo.salt)
        if (passwordEncrypted != userInfo.password) {
            logger.info("user: {} password error", userInfo.username)
            return false
        }
        if (!userInfo.enable_webdav) {
            logger.info("user: {} enable_webdav: false", userInfo.username)
            return false
        }
        context.put("username", userInfo.username)
        return true
    }

    private fun decodeWebdavPath(raw: String): String {
        return try {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (e: Exception) {
            raw
        }
    }

    private fun requestWebdavPath(context: RoutingContext): String? {
        val rawPath = context.request().path()
        val prefix = "/reader3/webdav"
        if (!rawPath.equals(prefix, true) && !rawPath.startsWith("$prefix/", true)) {
            return null
        }
        return decodeWebdavPath(rawPath.substring(prefix.length))
    }

    private fun isWebdavStagingPath(home: String, file: File): Boolean {
        val staging = File(home, WEBCLIENT_STAGING_DIR).let { candidate ->
            runCatching { candidate.canonicalFile }.getOrElse { candidate.absoluteFile.normalize() }
        }.path
        val target = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile.normalize() }.path
        return target == staging || target.startsWith(staging + File.separator)
    }

    private fun resolveWebdavRequest(
        context: RoutingContext,
        home: String,
        allowRoot: Boolean = true
    ): File? {
        val relative = requestWebdavPath(context) ?: return null
        val resolved = resolveUnder(File(home), relative, allowRoot) ?: return null
        return if (isWebdavStagingPath(home, resolved)) null else resolved
    }

    private fun resolveWebdavDestination(destination: String, home: String): File? {
        return try {
            val rawPath = URI(destination).rawPath ?: return null
            val prefix = "/reader3/webdav"
            if (!rawPath.equals(prefix, true) && !rawPath.startsWith("$prefix/", true)) {
                return null
            }
            val resolved = resolveUnder(
                File(home),
                decodeWebdavPath(rawPath.substring(prefix.length)),
                allowRoot = false
            ) ?: return null
            if (isWebdavStagingPath(home, resolved)) null else resolved
        } catch (e: Exception) {
            null
        }
    }

    private fun lockKey(file: File): String =
        runCatching { file.canonicalPath }
            .getOrElse { file.absoluteFile.normalize().path }

    private fun suppliedLockTokens(context: RoutingContext): Set<String> {
        val conditional = context.request().getHeader("If") ?: ""
        val lockToken = context.request().getHeader("Lock-Token") ?: ""
        val raw = "$conditional $lockToken"
        val tokens = linkedSetOf<String>()
        Regex("""<([^>]+)>""").findAll(raw).forEach { match ->
            val token = match.groupValues[1].trim()
            if (token.startsWith("urn:uuid:", ignoreCase = true)) {
                tokens.add(token.lowercase(Locale.ROOT))
            }
        }
        Regex("""urn:uuid:[0-9a-fA-F-]+""").findAll(raw).forEach { match ->
            tokens.add(match.value.lowercase(Locale.ROOT))
        }
        return tokens
    }

    private fun pruneExpiredLocks(now: Long = System.currentTimeMillis()) {
        val iterator = activeLocks.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.expiresAt <= now) {
                iterator.remove()
            }
        }
    }

    private fun pathIsAtOrBelow(candidateKey: String, rootKey: String): Boolean {
        return candidateKey == rootKey || candidateKey.startsWith(rootKey + File.separator)
    }

    private fun pathIsStrictlyBelow(candidateKey: String, rootKey: String): Boolean {
        return candidateKey.startsWith(rootKey + File.separator)
    }

    private fun removeLocksAtOrBelow(file: File) {
        val rootKey = lockKey(file)
        val iterator = activeLocks.entries.iterator()
        while (iterator.hasNext()) {
            if (pathIsAtOrBelow(iterator.next().key, rootKey)) {
                iterator.remove()
            }
        }
    }

    private fun lockAccessAllowed(
        context: RoutingContext,
        file: File,
        includeDescendants: Boolean = false
    ): Boolean {
        val now = System.currentTimeMillis()
        pruneExpiredLocks(now)
        if (activeLocks.isEmpty()) return true
        val targetKey = lockKey(file)
        val supplied = suppliedLockTokens(context)
        val covering = activeLocks.filter { (lockedPath, lock) ->
            when {
                lockedPath == targetKey -> true
                includeDescendants && pathIsStrictlyBelow(lockedPath, targetKey) -> true
                lock.depth.equals("infinity", ignoreCase = true) &&
                    pathIsStrictlyBelow(targetKey, lockedPath) -> true
                else -> false
            }
        }
        return covering.values.all { it.token in supplied }
    }

    private fun hasOverlappingLock(pathKey: String, depth: String): Boolean {
        return activeLocks.any { (lockedPath, lock) ->
            when {
                lockedPath == pathKey -> true
                lock.depth.equals("infinity", ignoreCase = true) &&
                    pathIsStrictlyBelow(pathKey, lockedPath) -> true
                depth.equals("infinity", ignoreCase = true) &&
                    pathIsStrictlyBelow(lockedPath, pathKey) -> true
                else -> false
            }
        }
    }

    private fun parseLockTimeout(raw: String?): Long =
        WebdavProtocolPolicy.parseTimeoutMillis(raw)

    private fun encodeWebdavSegment(name: String): String {
        return URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }

    private fun escapeXml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun requestHref(context: RoutingContext): String {
        return context.request().absoluteURI().substringBefore('#').substringBefore('?')
    }

    private fun collectionHref(href: String): String = if (href.endsWith("/")) href else "$href/"

    private fun isInsideHome(homeRoot: File, candidate: File): Boolean {
        return try {
            val root = homeRoot.canonicalPath
            val target = candidate.canonicalPath
            target == root || target.startsWith(root + File.separator)
        } catch (_: Exception) {
            false
        }
    }

    private fun parseXmlDocument(bytes: ByteArray): org.w3c.dom.Document {
        if (bytes.isEmpty()) throw IllegalArgumentException("空的 XML 请求体")
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
            runCatching { setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    private fun coveringLocks(file: File, now: Long = System.currentTimeMillis()): List<ActiveWebdavLock> {
        pruneExpiredLocks(now)
        val targetKey = lockKey(file)
        return activeLocks.entries
            .filter { (lockedPath, lock) ->
                lockedPath == targetKey ||
                    (lock.depth.equals("infinity", ignoreCase = true) && pathIsStrictlyBelow(targetKey, lockedPath))
            }
            .map { it.value }
    }

    private fun activeLockXml(lock: ActiveWebdavLock, now: Long = System.currentTimeMillis()): String {
        val remainingSeconds = ((lock.expiresAt - now + 999L) / 1000L).coerceAtLeast(1L)
        val ownerXml = if (lock.owner.isBlank()) {
            "<D:owner />"
        } else {
            "<D:owner><D:href>${escapeXml(lock.owner)}</D:href></D:owner>"
        }
        return """
            <D:activelock>
                <D:locktype><D:write /></D:locktype>
                <D:lockscope><D:exclusive /></D:lockscope>
                <D:depth>${escapeXml(lock.depth)}</D:depth>
                $ownerXml
                <D:timeout>Second-$remainingSeconds</D:timeout>
                <D:locktoken><D:href>${escapeXml(lock.token)}</D:href></D:locktoken>
                <D:lockroot><D:href>${escapeXml(lock.rootHref)}</D:href></D:lockroot>
            </D:activelock>
        """.trimIndent()
    }

    private fun lockDiscoveryXml(file: File, now: Long = System.currentTimeMillis()): String {
        val locks = coveringLocks(file, now)
        if (locks.isEmpty()) return "<D:lockdiscovery />"
        return "<D:lockdiscovery>${locks.joinToString("") { activeLockXml(it, now) }}</D:lockdiscovery>"
    }

    private fun supportedLockXml(): String = """
        <D:supportedlock>
            <D:lockentry>
                <D:lockscope><D:exclusive /></D:lockscope>
                <D:locktype><D:write /></D:locktype>
            </D:lockentry>
        </D:supportedlock>
    """.trimIndent()

    private fun applyEntityHeaders(context: RoutingContext, file: File) {
        val response = context.response()
        if (file.isFile) {
            response.putHeader("Content-Type", WebdavProtocolPolicy.contentType(file))
            response.putHeader("Content-Length", file.length().toString())
        } else {
            response.putHeader("Content-Type", "httpd/unix-directory")
            response.putHeader("Content-Length", "0")
        }
        response.putHeader("Last-Modified", WebdavProtocolPolicy.formatHttpDate(file.lastModified()))
        response.putHeader("ETag", WebdavProtocolPolicy.etag(file))
        response.putHeader("Accept-Ranges", "bytes")
    }

    private data class WebdavListEntry(
        val file: File,
        val href: String,
        val showName: Boolean
    )

    private fun collectWebdavEntries(
        target: File,
        targetHref: String,
        depth: String,
        homeRoot: File
    ): List<WebdavListEntry> {
        val entries = mutableListOf(WebdavListEntry(target, targetHref, false))
        if (!target.isDirectory || depth == "0") return entries

        fun walk(directory: File, directoryHref: String) {
            val children = directory.listFiles()
                ?.filter { child ->
                    !Files.isSymbolicLink(child.toPath()) &&
                        isInsideHome(homeRoot, child) &&
                        !isWebdavStagingPath(homeRoot.path, child)
                }
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                .orEmpty()
            for (child in children) {
                val isDirectory = child.isDirectory
                val childHref = directoryHref + encodeWebdavSegment(child.name) + if (isDirectory) "/" else ""
                entries.add(WebdavListEntry(child, childHref, true))
                if (depth == "infinity" && isDirectory) {
                    walk(child, childHref)
                }
            }
        }
        walk(target, targetHref)
        return entries
    }

    private fun renderPropfindEntry(entry: WebdavListEntry, now: Long): String {
        val file = entry.file
        val href = escapeXml(entry.href)
        val displayName = if (entry.showName) escapeXml(file.name) else ""
        val modifiedInstant = Instant.ofEpochMilli(file.lastModified())
        val modifiedHttp = WebdavProtocolPolicy.formatHttpDate(file.lastModified())
        val modifiedIso = DateTimeFormatter.ISO_INSTANT.format(modifiedInstant)
        val etag = escapeXml(WebdavProtocolPolicy.etag(file))
        val discovery = lockDiscoveryXml(file, now)
        val supported = supportedLockXml()
        val win32Attributes = WebdavProtocolPolicy.win32FileAttributes(file)
        val sharedTail = """
            <D:getetag>$etag</D:getetag>
            <D:creationdate>$modifiedIso</D:creationdate>
            <D:getlastmodified>$modifiedHttp</D:getlastmodified>
            $supported
            $discovery
            <Z:Win32CreationTime>$modifiedHttp</Z:Win32CreationTime>
            <Z:Win32LastAccessTime>$modifiedHttp</Z:Win32LastAccessTime>
            <Z:Win32LastModifiedTime>$modifiedHttp</Z:Win32LastModifiedTime>
            <Z:Win32FileAttributes>$win32Attributes</Z:Win32FileAttributes>
        """.trimIndent()
        val typeSpecific = if (file.isDirectory) {
            """
                <D:resourcetype><D:collection /></D:resourcetype>
                <D:displayname>$displayName</D:displayname>
                <D:getcontenttype>httpd/unix-directory</D:getcontenttype>
            """.trimIndent()
        } else {
            """
                <D:resourcetype />
                <D:displayname>$displayName</D:displayname>
                <D:getcontentlength>${file.length()}</D:getcontentlength>
                <D:getcontenttype>${escapeXml(WebdavProtocolPolicy.contentType(file))}</D:getcontenttype>
            """.trimIndent()
        }
        return """
            <D:response>
                <D:href>$href</D:href>
                <D:propstat>
                    <D:status>HTTP/1.1 200 OK</D:status>
                    <D:prop>
                        $typeSpecific
                        $sharedTail
                    </D:prop>
                </D:propstat>
            </D:response>
        """.trimIndent()
    }

    suspend fun webdavHead(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists()) {
            context.response().setStatusCode(404).end()
            return
        }
        applyEntityHeaders(context, file)
        context.response().setStatusCode(200).end()
    }

    suspend fun webdavList(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists()) {
            context.response().setStatusCode(404).end()
            return
        }
        val depth = WebdavProtocolPolicy.normalizePropfindDepth(context.request().getHeader("Depth")) ?: run {
            context.response().setStatusCode(400).end("Invalid Depth header")
            return
        }
        val baseHref = requestHref(context)
        val targetHref = if (file.isDirectory) collectionHref(baseHref) else baseHref
        val now = System.currentTimeMillis()
        val entries = collectWebdavEntries(file, targetHref, depth, File(home))
        val body = entries.joinToString("\n") { renderPropfindEntry(it, now) }
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:" xmlns:Z="urn:schemas-microsoft-com:">
$body
</D:multistatus>""".trimIndent()
        context.response()
            .putHeader("Content-Type", "application/xml; charset=utf-8")
            .setStatusCode(207)
            .end(xml)
    }

    private data class PropPatchResult(
        val namespace: String,
        val localName: String,
        val status: Int
    )

    private fun statusText(status: Int): String = when (status) {
        200 -> "200 OK"
        403 -> "403 Forbidden"
        409 -> "409 Conflict"
        424 -> "424 Failed Dependency"
        else -> "$status Error"
    }

    private fun renderPropPatchProperty(result: PropPatchResult): String {
        return when (result.namespace) {
            "DAV:" -> "<D:${result.localName} />"
            "urn:schemas-microsoft-com:" -> "<Z:${result.localName} />"
            else -> "<P:${result.localName} xmlns:P=\"${escapeXml(result.namespace)}\" />"
        }
    }

    suspend fun webdavProppatch(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists()) {
            context.response().setStatusCode(404).end()
            return
        }
        if (!lockAccessAllowed(context, file)) {
            context.response().setStatusCode(423).end()
            return
        }
        val bodyBytes = context.getBody()?.bytes ?: ByteArray(0)
        if (bodyBytes.isEmpty()) {
            context.response().setStatusCode(400).end("Missing propertyupdate body")
            return
        }
        if (bodyBytes.size > 1_048_576) {
            context.response().setStatusCode(413).end("PROPPATCH body too large")
            return
        }
        val document = try {
            parseXmlDocument(bodyBytes)
        } catch (_: Exception) {
            context.response().setStatusCode(400).end("Invalid propertyupdate XML")
            return
        }
        val root = document.documentElement
        val rootName = root?.localName ?: root?.nodeName?.substringAfter(':')
        if (!rootName.equals("propertyupdate", ignoreCase = true)) {
            context.response().setStatusCode(400).end("Expected propertyupdate")
            return
        }

        val microsoftNamespace = "urn:schemas-microsoft-com:"
        val microsoftProperties = setOf(
            "Win32CreationTime",
            "Win32LastAccessTime",
            "Win32LastModifiedTime",
            "Win32FileAttributes"
        )
        val results = mutableListOf<PropPatchResult>()
        var lastModifiedCandidate: Long? = null
        var lastModifiedResultIndex: Int? = null

        val actionNodes = root.childNodes
        for (i in 0 until actionNodes.length) {
            val action = actionNodes.item(i) as? Element ?: continue
            val actionName = action.localName ?: action.nodeName.substringAfter(':')
            if (!actionName.equals("set", ignoreCase = true) && !actionName.equals("remove", ignoreCase = true)) {
                continue
            }
            val propContainers = action.childNodes
            for (j in 0 until propContainers.length) {
                val container = propContainers.item(j) as? Element ?: continue
                val containerName = container.localName ?: container.nodeName.substringAfter(':')
                if (!containerName.equals("prop", ignoreCase = true)) continue
                val propertyNodes = container.childNodes
                for (k in 0 until propertyNodes.length) {
                    val property = propertyNodes.item(k) as? Element ?: continue
                    val namespace = property.namespaceURI.orEmpty()
                    val localName = property.localName ?: property.nodeName.substringAfter(':')
                    val setting = actionName.equals("set", ignoreCase = true)
                    var status = 403
                    if (namespace == microsoftNamespace && localName in microsoftProperties) {
                        if (!setting) {
                            status = 200
                        } else if (localName == "Win32FileAttributes") {
                            val value = property.textContent?.trim().orEmpty()
                            status = if (value.matches(Regex("[0-9A-Fa-f]{1,8}"))) 200 else 409
                        } else {
                            val value = WebdavProtocolPolicy.parseHttpDate(property.textContent)
                            if (value == null) {
                                status = 409
                            } else {
                                status = 200
                                if (localName == "Win32LastModifiedTime") {
                                    lastModifiedCandidate = value
                                    lastModifiedResultIndex = results.size
                                }
                            }
                        }
                    } else if (namespace == "DAV:" && localName.equals("getlastmodified", ignoreCase = true)) {
                        if (!setting) {
                            status = 200
                        } else {
                            val value = WebdavProtocolPolicy.parseHttpDate(property.textContent)
                            if (value == null) {
                                status = 409
                            } else {
                                status = 200
                                lastModifiedCandidate = value
                                lastModifiedResultIndex = results.size
                            }
                        }
                    }
                    results.add(PropPatchResult(namespace, localName, status))
                }
            }
        }
        if (results.isEmpty()) {
            context.response().setStatusCode(400).end("propertyupdate has no properties")
            return
        }
        if (lastModifiedCandidate != null && lastModifiedResultIndex != null) {
            if (!file.setLastModified(lastModifiedCandidate)) {
                val index = lastModifiedResultIndex
                results[index] = results[index].copy(status = 409)
            }
        }
        val now = System.currentTimeMillis()
        val href = escapeXml(if (file.isDirectory) collectionHref(requestHref(context)) else requestHref(context))
        val grouped = results.groupBy { it.status }
        val propstats = grouped.entries.sortedBy { it.key }.joinToString("") { (status, props) ->
            val rendered = props.joinToString("") { renderPropPatchProperty(it) }
            """<D:propstat><D:prop>$rendered</D:prop><D:status>HTTP/1.1 ${statusText(status)}</D:status></D:propstat>"""
        }
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:" xmlns:Z="urn:schemas-microsoft-com:">
<D:response>
<D:href>$href</D:href>
$propstats
</D:response>
</D:multistatus>"""
        if (results.any { it.status >= 400 }) {
            logger.debug { "WebDAV PROPPATCH partial failure for ${file.name} at $now" }
        }
        context.response()
            .putHeader("Content-Type", "application/xml; charset=utf-8")
            .setStatusCode(207)
            .end(xml)
    }
    private fun renameEntry(source: File, destination: File): Boolean {
        return try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            runCatching { Files.move(source.toPath(), destination.toPath()) }.isSuccess
        }
    }

    private fun uniqueStagingPath(homeRoot: File, prefix: String): File {
        val stagingRoot = File(homeRoot, WEBCLIENT_STAGING_DIR)
        if (!stagingRoot.exists() && !stagingRoot.mkdirs()) {
            throw IllegalStateException("Unable to create WebDAV staging directory")
        }
        if (!stagingRoot.isDirectory) {
            throw IllegalStateException("WebDAV staging path is not a directory")
        }
        for (attempt in 0..10) {
            val candidate = File(stagingRoot, "$prefix-${UUID.randomUUID()}")
            if (!candidate.exists() && !Files.isSymbolicLink(candidate.toPath())) return candidate
        }
        throw IllegalStateException("Unable to allocate WebDAV staging path")
    }

    private fun cleanupEmptyStagingRoot(homeRoot: File) {
        val stagingRoot = File(homeRoot, WEBCLIENT_STAGING_DIR)
        if (stagingRoot.isDirectory && stagingRoot.list().isNullOrEmpty()) {
            runCatching { Files.deleteIfExists(stagingRoot.toPath()) }
        }
    }

    private fun deleteWebdavEntry(file: File, homeRoot: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) {
            return runCatching { Files.deleteIfExists(file.toPath()) }.getOrDefault(false)
        }
        if (!file.exists()) return true
        if (!isInsideHome(homeRoot, file)) return false
        if (file.isDirectory) {
            val children = file.listFiles().orEmpty()
            for (child in children) {
                if (!deleteWebdavEntry(child, homeRoot)) return false
            }
        }
        return runCatching { Files.deleteIfExists(file.toPath()) }.getOrDefault(false)
    }

    private fun copyWebdavEntry(
        source: File,
        destination: File,
        includeChildren: Boolean,
        homeRoot: File
    ): Boolean {
        if (Files.isSymbolicLink(source.toPath()) || !isInsideHome(homeRoot, source)) return false
        return try {
            if (source.isDirectory) {
                if (destination.exists() || !destination.mkdir()) return false
                if (includeChildren) {
                    val children = source.listFiles().orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }
                    for (child in children) {
                        if (!copyWebdavEntry(child, File(destination, child.name), true, homeRoot)) return false
                    }
                }
                if (!destination.exists() && source.isDirectory) return false
            } else if (source.isFile) {
                if (destination.exists()) return false
                source.inputStream().use { input ->
                    destination.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } else {
                return false
            }
            destination.setLastModified(source.lastModified())
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun parseOverwriteHeader(raw: String?): Boolean? {
        val value = raw?.trim()?.uppercase(Locale.ROOT)
        if (value.isNullOrEmpty()) return true
        return when (value) {
            "T" -> true
            "F" -> false
            else -> null
        }
    }

    private fun hrefForFile(context: RoutingContext, home: String, file: File, isDirectory: Boolean): String {
        val relative = try {
            file.canonicalFile.relativeTo(File(home).canonicalFile).invariantSeparatorsPath
        } catch (_: Exception) {
            ""
        }
        val encoded = relative.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { encodeWebdavSegment(it) }
        val absolute = requestHref(context)
        val prefixIndex = absolute.indexOf("/reader3/webdav", ignoreCase = true)
        val origin = if (prefixIndex >= 0) absolute.substring(0, prefixIndex) else ""
        return origin + "/reader3/webdav/" + encoded + if (isDirectory) "/" else ""
    }

    private fun remapLocksAfterMove(
        source: File,
        destination: File,
        context: RoutingContext,
        home: String
    ) {
        val sourceKey = lockKey(source)
        val destinationKey = lockKey(destination)
        val movedLocks = activeLocks.entries
            .filter { pathIsAtOrBelow(it.key, sourceKey) }
            .map { it.key to it.value }
        removeLocksAtOrBelow(source)
        removeLocksAtOrBelow(destination)
        if (movedLocks.isEmpty()) return
        val homeRoot = File(home)
        for ((oldKey, lock) in movedLocks) {
            val newKey = destinationKey + oldKey.removePrefix(sourceKey)
            val movedFile = File(newKey)
            val isCollection = movedFile.isDirectory || Files.isSymbolicLink(movedFile.toPath()) &&
                runCatching { movedFile.canonicalFile.isDirectory }.getOrDefault(false)
            activeLocks[newKey] = lock.copy(
                rootHref = hrefForFile(context, home, movedFile, isCollection)
            )
        }
        logger.debug { "Remapped ${movedLocks.size} WebDAV lock(s) from $sourceKey to $destinationKey (home=$homeRoot)" }
    }

    private fun replaceDestinationWithStaged(
        staged: File,
        destination: File,
        homeRoot: File,
        destinationExisted: Boolean
    ): Boolean {
        var backup: File? = null
        if (destinationExisted && (destination.exists() || Files.isSymbolicLink(destination.toPath()))) {
            val candidate = uniqueStagingPath(homeRoot, "dav-backup")
            if (!renameEntry(destination, candidate)) return false
            backup = candidate
        }
        if (!renameEntry(staged, destination)) {
            backup?.let { original ->
                if (!renameEntry(original, destination)) {
                    logger.error { "WebDAV rollback failed: destination=$destination backup=$original" }
                }
            }
            return false
        }
        backup?.let { original ->
            if (!deleteWebdavEntry(original, homeRoot)) {
                logger.warn { "WebDAV could not remove replaced backup: ${original.name}" }
            }
        }
        return true
    }
    suspend fun webdavMkdir(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if ((context.getBody()?.length() ?: 0) > 0) {
            context.response().setStatusCode(415).end()
            return
        }
        if (file.exists()) {
            context.response().setStatusCode(405).end()
            return
        }
        val parent = file.parentFile
        if (parent == null || !parent.isDirectory) {
            context.response().setStatusCode(409).end()
            return
        }
        if (!lockAccessAllowed(context, file)) {
            context.response().setStatusCode(423).end()
            return
        }
        try {
            if (file.mkdir()) {
                context.response().setStatusCode(201).end()
            } else {
                context.response().setStatusCode(409).end()
            }
        } catch (e: Exception) {
            context.response().setStatusCode(500).end()
        }
    }

    suspend fun webdavUpload(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home, allowRoot = false) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (file.parentFile == null || !file.parentFile.isDirectory) {
            context.response().setStatusCode(409).end()
            return
        }
        if (file.isDirectory) {
            context.response().setStatusCode(405).end()
            return
        }
        if (!lockAccessAllowed(context, file)) {
            context.response().setStatusCode(423).end()
            return
        }
        val existed = file.exists()
        val policy = LicenseService.policy(context.request().host())
        val bodyBytes = context.getBody()?.bytes ?: ByteArray(0)
        if (LicenseService.uploadLimitExceeded(policy, bodyBytes.size.toLong())) {
            context.response().setStatusCode(413).end("上传文件超过许可证允许的 ${policy.maxUploadSizeMb} MB")
            return
        }
        val userNameSpace = getUserNameSpace(context)
        val saved = StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    policy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    bodyBytes.size.toLong(),
                    listOf(file)
                )
            ) {
                context.response().setStatusCode(507)
                    .end("存储空间超过许可证允许的 ${policy.maxStorageMb} MB")
                return@withUserLock false
            }
            val tempFile = File(
                file.parentFile,
                ".${file.name}.upload-${System.nanoTime()}"
            )
            try {
                tempFile.writeBytes(bodyBytes)
                if (!replaceFileAtomically(tempFile, file)) {
                    context.response().setStatusCode(500).end()
                    return@withUserLock false
                }
                true
            } catch (e: Exception) {
                context.response().setStatusCode(500).end()
                false
            } finally {
                if (tempFile.exists()) {
                    tempFile.deleteRecursively()
                }
            }
        }
        if (!saved) return
        if (file.toString().indexOf("bookProgress") > 0 && file.toString().indexOf(".json") > 0) {
            val bookController = BookController(coroutineContext)
            bookController.syncBookProgressFromWebdav(file, userNameSpace)
        }
        context.response()
            .putHeader("ETag", WebdavProtocolPolicy.etag(file))
            .setStatusCode(if (existed) 204 else 201)
            .end()
    }

    suspend fun webdavDownload(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists()) {
            context.response().setStatusCode(404).end()
            return
        }
        if (file.isDirectory) {
            context.response().setStatusCode(405).end()
            return
        }
        applyEntityHeaders(context, file)
        context.response()
            .putHeader("Cache-Control", "no-cache")
            .putHeader(
                "Content-Disposition",
                "attachment; filename=" + URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
            )
            .sendFile(file.toString())
    }
    suspend fun webdavDelete(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home, allowRoot = false) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            context.response().setStatusCode(404).end()
            return
        }
        if (!lockAccessAllowed(context, file, includeDescendants = true)) {
            context.response().setStatusCode(423).end()
            return
        }
        if (!deleteWebdavEntry(file, File(home))) {
            context.response().setStatusCode(500).end()
            return
        }
        if (file.exists() && !Files.isSymbolicLink(file.toPath())) {
            context.response().setStatusCode(500).end()
            return
        }
        removeLocksAtOrBelow(file)
        context.response().setStatusCode(204).end()
    }
    suspend fun webdavMove(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home, allowRoot = false) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            context.response().setStatusCode(412).end()
            return
        }
        val depthHeader = context.request().getHeader("Depth")
        if (!depthHeader.isNullOrBlank() && !depthHeader.trim().equals("infinity", ignoreCase = true)) {
            context.response().setStatusCode(400).end("MOVE requires Depth: infinity")
            return
        }
        val destination = context.request().getHeader("Destination")
        if (destination.isNullOrBlank()) {
            context.response().setStatusCode(400).end()
            return
        }
        val destinationFile = resolveWebdavDestination(destination, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        val sourceKey = lockKey(file)
        val destinationKey = lockKey(destinationFile)
        if (destinationKey == sourceKey || destinationKey.startsWith(sourceKey + File.separator)) {
            context.response().setStatusCode(403).end()
            return
        }
        if (
            !lockAccessAllowed(context, file, includeDescendants = true) ||
            !lockAccessAllowed(context, destinationFile, includeDescendants = true)
        ) {
            context.response().setStatusCode(423).end()
            return
        }
        val overwrite = parseOverwriteHeader(context.request().getHeader("Overwrite")) ?: run {
            context.response().setStatusCode(400).end("Invalid Overwrite header")
            return
        }
        val destinationExisted = destinationFile.exists() || Files.isSymbolicLink(destinationFile.toPath())
        if (destinationExisted && !overwrite) {
            context.response().setStatusCode(412).end()
            return
        }
        val parent = destinationFile.parentFile
        if (parent == null || !parent.isDirectory) {
            context.response().setStatusCode(409).end()
            return
        }
        val moveUserNameSpace = getUserNameSpace(context)
        return StorageQuotaPolicy.withUserLock(moveUserNameSpace) {
            val copyPolicy = LicenseService.policy(context.request().host())
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    copyPolicy,
                    File(getWorkDir("storage")),
                    moveUserNameSpace,
                    0L,
                    listOf(destinationFile)
                )
            ) {
                context.response().setStatusCode(507)
                    .end("存储空间超过许可证允许的 ${copyPolicy.maxStorageMb} MB")
                return@withUserLock
            }

            var backup: File? = null
            if (destinationExisted) {
                val candidate = uniqueStagingPath(File(home), "dav-replace")
                if (!renameEntry(destinationFile, candidate)) {
                    context.response().setStatusCode(500).end()
                    return@withUserLock
                }
                backup = candidate
            }
            var moved = renameEntry(file, destinationFile)
            if (!moved) {
                val staged = uniqueStagingPath(File(home), "dav-move")
                val copied = copyWebdavEntry(file, staged, includeChildren = true, homeRoot = File(home))
                if (copied && renameEntry(staged, destinationFile)) {
                    if (deleteWebdavEntry(file, File(home))) {
                        moved = true
                    } else if (destinationFile.exists() || Files.isSymbolicLink(destinationFile.toPath())) {
                        deleteWebdavEntry(destinationFile, File(home))
                    }
                }
                if (!moved && staged.exists()) {
                    deleteWebdavEntry(staged, File(home))
                }
            }
            if (!moved) {
                if (destinationFile.exists() || Files.isSymbolicLink(destinationFile.toPath())) {
                    deleteWebdavEntry(destinationFile, File(home))
                }
                backup?.let { original ->
                    if (!renameEntry(original, destinationFile)) {
                        logger.error { "WebDAV MOVE rollback failed: destination=$destinationFile backup=$original" }
                    }
                }
                context.response().setStatusCode(500).end()
                return@withUserLock
            }
            backup?.let { original ->
                if (!deleteWebdavEntry(original, File(home))) {
                    logger.warn { "WebDAV could not remove replaced backup: ${original.name}" }
                }
            }
            remapLocksAfterMove(file, destinationFile, context, home)
            cleanupEmptyStagingRoot(File(home))
            context.response().setStatusCode(if (destinationExisted) 204 else 201).end()
        }
    }
    suspend fun webdavCopy(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home, allowRoot = false) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            context.response().setStatusCode(412).end()
            return
        }
        val depth = WebdavProtocolPolicy.normalizeCopyDepth(context.request().getHeader("Depth")) ?: run {
            context.response().setStatusCode(400).end("Invalid COPY Depth header")
            return
        }
        val destination = context.request().getHeader("Destination")
        if (destination.isNullOrBlank()) {
            context.response().setStatusCode(400).end()
            return
        }
        val destinationFile = resolveWebdavDestination(destination, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        val sourceKey = lockKey(file)
        val destinationKey = lockKey(destinationFile)
        if (destinationKey == sourceKey || destinationKey.startsWith(sourceKey + File.separator)) {
            context.response().setStatusCode(403).end()
            return
        }
        if (!lockAccessAllowed(context, destinationFile, includeDescendants = true)) {
            context.response().setStatusCode(423).end()
            return
        }
        val overwrite = parseOverwriteHeader(context.request().getHeader("Overwrite")) ?: run {
            context.response().setStatusCode(400).end("Invalid Overwrite header")
            return
        }
        val destinationExisted = destinationFile.exists() || Files.isSymbolicLink(destinationFile.toPath())
        if (destinationExisted && !overwrite) {
            context.response().setStatusCode(412).end()
            return
        }
        val parent = destinationFile.parentFile
        if (parent == null || !parent.isDirectory) {
            context.response().setStatusCode(409).end()
            return
        }
        val includeChildren = depth == "infinity"
        val copyUserNameSpace = getUserNameSpace(context)
        return StorageQuotaPolicy.withUserLock(copyUserNameSpace) {
            val copyPolicy = LicenseService.policy(context.request().host())
            // 源文件/目录可能刚被并发 PUT 改写；大小必须和配额判断、复制处在同一用户锁内。
            val incomingBytes = if (file.isDirectory && !includeChildren) 0L else StorageQuotaPolicy.usedBytes(file)
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    copyPolicy,
                    File(getWorkDir("storage")),
                    copyUserNameSpace,
                    incomingBytes,
                    listOf(destinationFile)
                )
            ) {
                context.response().setStatusCode(507)
                    .end("存储空间超过许可证允许的 ${copyPolicy.maxStorageMb} MB")
                return@withUserLock
            }
            val staged = uniqueStagingPath(File(home), "dav-copy")
            if (!copyWebdavEntry(file, staged, includeChildren, File(home))) {
                if (staged.exists()) deleteWebdavEntry(staged, File(home))
                context.response().setStatusCode(500).end()
                return@withUserLock
            }
            if (!replaceDestinationWithStaged(staged, destinationFile, File(home), destinationExisted)) {
                if (staged.exists()) deleteWebdavEntry(staged, File(home))
                context.response().setStatusCode(500).end()
                return@withUserLock
            }
            removeLocksAtOrBelow(destinationFile)
            cleanupEmptyStagingRoot(File(home))
            context.response().setStatusCode(if (destinationExisted) 204 else 201).end()
        }
    }
    suspend fun webdavLock(context: RoutingContext) {
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        val key = lockKey(file)
        val now = System.currentTimeMillis()
        pruneExpiredLocks(now)
        val existing = activeLocks[key]
        val supplied = suppliedLockTokens(context)
        if (existing != null && existing.token !in supplied) {
            context.response().setStatusCode(423).end()
            return
        }
        if (existing == null && !lockAccessAllowed(context, file)) {
            context.response().setStatusCode(423).end()
            return
        }
        val bodyBytes = context.getBody()?.bytes ?: ByteArray(0)
        if (bodyBytes.size > 1_048_576) {
            context.response().setStatusCode(413).end("LOCK body too large")
            return
        }
        if (bodyBytes.isEmpty() && existing == null) {
            context.response().setStatusCode(412).end("Lock refresh requires an existing lock")
            return
        }
        var owner = existing?.owner.orEmpty()
        if (bodyBytes.isNotEmpty()) {
            val document = try {
                parseXmlDocument(bodyBytes)
            } catch (_: Exception) {
                context.response().setStatusCode(400).end("Invalid lockinfo XML")
                return
            }
            val root = document.documentElement
            val rootName = root?.localName ?: root?.nodeName?.substringAfter(':')
            if (!rootName.equals("lockinfo", ignoreCase = true)) {
                context.response().setStatusCode(400).end("Expected lockinfo")
                return
            }
            val exclusive = root.getElementsByTagNameNS("DAV:", "exclusive").length > 0
            val shared = root.getElementsByTagNameNS("DAV:", "shared").length > 0
            val write = root.getElementsByTagNameNS("DAV:", "write").length > 0
            if (!exclusive || shared || !write) {
                context.response().setStatusCode(412).end("Only exclusive write locks are supported")
                return
            }
            owner = root.getElementsByTagNameNS("DAV:", "owner")
                .item(0)
                ?.textContent
                ?.trim()
                .orEmpty()
                .take(1024)
        }
        val isCollection = file.isDirectory || context.request().path().endsWith("/")
        val depthHeader = context.request().getHeader("Depth")
        val normalizedDepth = WebdavProtocolPolicy.normalizeLockDepth(depthHeader, isCollection) ?: run {
            context.response().setStatusCode(400).end("Invalid LOCK Depth header")
            return
        }
        val depth = if (existing != null && bodyBytes.isEmpty() && depthHeader.isNullOrBlank()) {
            existing.depth
        } else {
            normalizedDepth
        }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            val parent = file.parentFile
            if (parent == null || !parent.isDirectory) {
                context.response().setStatusCode(409).end()
                return
            }
        }
        if (existing == null && hasOverlappingLock(key, depth)) {
            context.response().setStatusCode(423).end()
            return
        }
        val timeoutMs = parseLockTimeout(context.request().getHeader("Timeout"))
        val lockToken = existing?.token ?: ("urn:uuid:" + UUID.randomUUID())
        val rootHref = if (isCollection) collectionHref(requestHref(context)) else requestHref(context)
        val lock = ActiveWebdavLock(lockToken, now + timeoutMs, depth, owner, rootHref)
        activeLocks[key] = lock
        val timeout = "Second-" + (timeoutMs / 1000L)
        val ownerXml = if (owner.isBlank()) {
            "<D:owner />"
        } else {
            "<D:owner><D:href>${escapeXml(owner)}</D:href></D:owner>"
        }
        val response = """<?xml version="1.0" encoding="utf-8"?>
<D:prop xmlns:D="DAV:">
    <D:lockdiscovery>
        <D:activelock>
            <D:locktype><D:write /></D:locktype>
            <D:lockscope><D:exclusive /></D:lockscope>
            <D:depth>${escapeXml(depth)}</D:depth>
            $ownerXml
            <D:timeout>$timeout</D:timeout>
            <D:locktoken><D:href>${escapeXml(lockToken)}</D:href></D:locktoken>
            <D:lockroot><D:href>${escapeXml(rootHref)}</D:href></D:lockroot>
        </D:activelock>
    </D:lockdiscovery>
</D:prop>""".trimIndent()
        context.response()
            .putHeader("Content-Type", "application/xml; charset=utf-8")
            .putHeader("Lock-Token", "<$lockToken>")
            .setStatusCode(200)
            .end(response)
    }

    suspend fun webdavUnLock(context: RoutingContext) {
        val lockToken = context.request().getHeader("Lock-Token")
        if (lockToken.isNullOrBlank()) {
            context.response().setStatusCode(400).end()
            return
        }
        val home = getUserWebdavHome(context)
        val file = resolveWebdavRequest(context, home, allowRoot = false) ?: run {
            context.response().setStatusCode(403).end()
            return
        }
        val normalized = lockToken.trim().removePrefix("<").removeSuffix(">").trim()
        if (normalized.isEmpty()) {
            context.response().setStatusCode(400).end()
            return
        }
        val key = lockKey(file)
        val existing = activeLocks[key]
        if (existing == null || existing.expiresAt <= System.currentTimeMillis()) {
            activeLocks.remove(key)
            context.response().setStatusCode(409).end()
            return
        }
        if (!existing.token.equals(normalized, ignoreCase = true)) {
            context.response().setStatusCode(409).end()
            return
        }
        activeLocks.remove(key)
        context.response().putHeader("Lock-Token", "<${existing.token}>").setStatusCode(204).end()
    }
    suspend fun backupToWebdav(context: RoutingContext): ReturnData? {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = LicenseService.policy(context.request().host())
        if (!policy.feature("webdav") || !policy.feature("webdavBackup")) {
            return returnData.setErrorMsg("当前许可证未开启 WebDAV 备份功能")
        }
        if (appConfig.secure) {
            val userInfo = context.get<User>("userInfo")
            if (userInfo == null) {
                return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
            }
            if (!userInfo.enable_webdav) {
                return returnData.setErrorMsg("未开启webdav功能")
            }
        }
        val bookController = BookController(coroutineContext)
        val userNameSpace = getUserNameSpace(context)
        val latestZipFilePath = bookController.getLastBackFileFromWebdav(userNameSpace)
        if (!bookController.saveToWebdav(userNameSpace, latestZipFilePath, policy.webdavBackupRetention)) {
            return returnData.setErrorMsg("备份失败")
        }
        return returnData.setData("")
    }
}
