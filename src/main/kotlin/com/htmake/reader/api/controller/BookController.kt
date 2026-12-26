package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.entity.User
import com.htmake.reader.license.LicensePayload
import com.htmake.reader.license.LicenseService
import com.htmake.reader.license.LocalBookPolicy
import com.htmake.reader.utils.toIntOr
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.utils.UserMutex
import com.htmake.reader.utils.deleteRecursively
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.withStorageReadLock
import com.htmake.reader.utils.jsonEncode
import com.htmake.reader.utils.toDataClass
import com.htmake.reader.utils.toMap
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.DefaultData
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.EpubResourcePath
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.MD5Utils
import io.vertx.core.buffer.Buffer
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.client.HttpResponse
import io.vertx.ext.web.client.WebClient
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.vertx.kotlin.coroutines.awaitResult
import kotlinx.coroutines.slf4j.MDCContext
import mu.KLogger
import mu.KotlinLogging
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.awt.Dimension
import java.awt.Graphics2D
import java.awt.Image
import java.awt.image.RenderedImage
import org.apache.pdfbox.rendering.ImageType
import com.htmake.reader.utils.unzip
import com.htmake.reader.utils.MongoManager
import com.htmake.reader.utils.asJsonArray
import com.htmake.reader.utils.asJsonObject
import com.htmake.reader.utils.getRelativePath
import com.htmake.reader.utils.readMongoFile
import com.htmake.reader.utils.saveMongoFile
import com.htmake.reader.lib.tts.constant.TtsStyleEnum
import com.htmake.reader.lib.tts.constant.VoiceEnum
import com.htmake.reader.lib.tts.model.SSML
import com.htmake.reader.lib.tts.service.TTSService
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.SearchResult
import io.legado.app.help.BookHelp
import io.legado.app.help.ImageDecoder
import io.legado.app.help.http.HttpTtsEngine
import io.legado.app.model.Debug
import io.legado.app.model.Debugger
import io.legado.app.model.SourceCallBack
import io.legado.app.utils.DataUriUtils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.ZipExtractionException
import io.legado.app.utils.ZipFailureReason
import io.legado.app.utils.ZipUtils
import io.vertx.core.MultiMap
import io.vertx.core.http.HttpServerResponse
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.ag2s.epublib.domain.Author
import me.ag2s.epublib.domain.Date
import me.ag2s.epublib.domain.FileResourceProvider
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.domain.Metadata
import me.ag2s.epublib.util.ResourceUtil
import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.MediaTypes
import me.ag2s.epublib.domain.Resource
import me.ag2s.epublib.epub.EpubWriter
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.rendering.PDFRenderer
import java.awt.image.BufferedImage
import java.awt.RenderingHints
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.function.BiConsumer
import javax.imageio.ImageIO
import com.htmake.reader.utils.parseJsonStringList
import com.htmake.reader.utils.saveStorage
import com.htmake.reader.utils.fillData
import com.htmake.reader.utils.getStorage
import com.htmake.reader.utils.getStorageFile
import com.htmake.reader.utils.replaceFileAtomically
import com.fasterxml.jackson.databind.node.ObjectNode
import kotlin.math.max
import kotlin.jvm.internal.Ref
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.JsonNode
import kotlin.io.use
import kotlinx.coroutines.ensureActive
import okhttp3.Response
import java.net.ConnectException
import java.net.SocketTimeoutException
import com.script.ScriptException
import org.mozilla.javascript.WrappedException
import kotlinx.coroutines.CancellationException
import io.legado.app.exception.NoStackTraceException
import com.htmake.reader.utils.success
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive

private val logger: KLogger = KotlinLogging.logger { }
private val pdfRenderLocks = Array(64) { Any() }
private val archiveAccessLocks = Array(64) { Any() }
private val imageSuffixRegex = Regex("^[a-z0-9]{1,5}$")
private const val PDF_PAGE_TOO_LARGE_MESSAGE = "PDF 页面尺寸过大，无法渲染"
private data class SourceActionTarget(
    val book: Book,
    val source: BookSource,
    val chapter: BookChapter?
)
private val pdfRenderPool = Executors.newFixedThreadPool(
    (System.getProperty("reader.pdf.renderThreads")?.toIntOrNull() ?: 2).coerceIn(1, 8)
) { runnable ->
    Thread(runnable, "pdf-renderer").apply { isDaemon = true }
}.asCoroutineDispatcher()
private val pdfBookLocks = ConcurrentHashMap<String, Mutex>()
private val userBackupLocks = ConcurrentHashMap<String, Mutex>()
private val pdfMaxCacheBytes = System.getProperty("reader.pdf.maxCacheBytes")
    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 128L * 1024 * 1024
private val pdfMaxCacheFiles = System.getProperty("reader.pdf.maxCacheFiles")
    ?.toIntOrNull()?.coerceAtLeast(0) ?: 512
private val pdfMaxPixels = System.getProperty("reader.pdf.maxPixels")
    ?.toLongOrNull()?.coerceAtLeast(1_000_000L) ?: 64_000_000L

private fun pdfRenderLock(path: String): Any {
    return pdfRenderLocks[(path.hashCode() and Int.MAX_VALUE) % pdfRenderLocks.size]
}

private fun pdfBookMutex(userNameSpace: String, bookUrl: String): Mutex {
    val key = (userNameSpace.ifBlank { "default" }) + "|" + bookUrl
    return pdfBookLocks.computeIfAbsent(key) { Mutex() }
}

private fun userBackupMutex(userNameSpace: String): Mutex {
    return userBackupLocks.computeIfAbsent(userNameSpace.ifBlank { "default" }) { Mutex() }
}

private fun isAllowedPdfImageWidth(width: Float): Boolean {
    return BookConfigPatchPolicy.isAllowedPdfImageWidth(width)
}

private fun normalizePdfImageWidth(width: Float): Float {
    return BookConfigPatchPolicy.normalizePdfImageWidth(width)
}

private fun pdfDisplaySize(page: PDPage): Pair<Float, Float> {
    val box = page.cropBox
    val rotation = ((page.rotation % 360) + 360) % 360
    val swapped = rotation == 90 || rotation == 270
    return if (swapped) box.height to box.width else box.width to box.height
}

private fun pdfTargetDimension(page: PDPage, targetWidth: Float): Dimension {
    if (!isAllowedPdfImageWidth(targetWidth)) {
        throw IllegalArgumentException("pdf图片宽度错误")
    }
    val (displayWidth, displayHeight) = pdfDisplaySize(page)
    val widthPx = Math.max(1, targetWidth.toInt())
    val scaledHeight = if (displayWidth.isFinite() && displayWidth > 0f &&
        displayHeight.isFinite() && displayHeight > 0f
    ) {
        displayHeight * targetWidth / displayWidth
    } else {
        targetWidth
    }
    val heightPx = Math.max(1, Math.round(scaledHeight))
    if (widthPx.toLong() * heightPx.toLong() > pdfMaxPixels) {
        throw IllegalArgumentException(PDF_PAGE_TOO_LARGE_MESSAGE)
    }
    return Dimension(widthPx, heightPx)
}

private fun pdfImageHasDimensions(file: File, expected: Dimension): Boolean {
    if (!file.exists() || file.length() <= 0L) return false
    return try {
        ImageIO.createImageInputStream(file)?.use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) {
                false
            } else {
                val reader = readers.next()
                try {
                    reader.input = input
                    reader.getWidth(0) == expected.width && reader.getHeight(0) == expected.height
                } finally {
                    reader.dispose()
                }
            }
        } ?: false
    } catch (e: Exception) {
        false
    }
}

private fun cleanupPdfRenderingTemps(dir: File, onlyIndex: Int? = null) {
    if (!dir.isDirectory) return
    dir.listFiles { file ->
        file.isFile &&
            file.name.startsWith(".output-") &&
            file.name.contains(".rendering-") &&
            file.name.endsWith(".png") &&
            (onlyIndex == null || file.name.startsWith(".output-$onlyIndex.rendering-"))
    }?.forEach { it.delete() }
}

private fun deletePdfPageCache(dir: File) {
    if (!dir.isDirectory) return
    cleanupPdfRenderingTemps(dir)
    dir.listFiles { file ->
        file.isFile && file.name.startsWith("output-") && file.name.endsWith(".png")
    }?.forEach { image ->
        if (!image.delete()) {
            logger.warn("saveBookConfig: failed to remove cached PDF image {}", image)
        }
    }
}

private fun prunePdfPageCache(extractDir: File, keepIndex: Int) {
    if (!extractDir.isDirectory) return
    val files = extractDir.listFiles { file ->
        file.isFile && file.name.startsWith("output-") && file.name.endsWith(".png")
    } ?: return
    if (files.isEmpty()) return
    var totalBytes = files.sumOf { it.length() }
    var totalFiles = files.size
    if (totalBytes <= pdfMaxCacheBytes && totalFiles <= pdfMaxCacheFiles) return
    val keepName = "output-$keepIndex.png"
    val candidates = files
        .filter { it.name != keepName }
        .sortedBy { it.lastModified() }
    for (file in candidates) {
        if (totalBytes <= pdfMaxCacheBytes && totalFiles <= pdfMaxCacheFiles) break
        val size = file.length()
        if (file.delete()) {
            totalBytes -= size
            totalFiles--
        } else {
            logger.warn("prunePdfPageCache: failed to remove cached PDF image {}", file)
        }
    }
}

private fun archiveAccessLock(path: String): Any {
    return archiveAccessLocks[(path.hashCode() and Int.MAX_VALUE) % archiveAccessLocks.size]
}

private fun Throwable.findInCauseChain(predicate: (Throwable) -> Boolean): Throwable? {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 16) {
        if (predicate(current)) {
            return current
        }
        val next = current.cause
        if (next === current) {
            break
        }
        current = next
        depth++
    }
    return null
}

private fun Throwable.zipExtractionFailure(): ZipExtractionException? {
    return findInCauseChain { it is ZipExtractionException } as? ZipExtractionException
}

private fun Throwable.isEncryptedPdfFailure(): Boolean {
    return findInCauseChain { it is InvalidPasswordException } != null
}

private fun ZipFailureReason?.isArchiveSizeLimit(): Boolean {
    return this == ZipFailureReason.ENTRY_COUNT ||
        this == ZipFailureReason.ENTRY_SIZE ||
        this == ZipFailureReason.TOTAL_SIZE ||
        this == ZipFailureReason.COMPRESSION_RATIO
}

private fun localBookParseError(book: Book, cause: Throwable? = null): String {
    val zipFailure = cause?.zipExtractionFailure()
    when (zipFailure?.reason) {
        ZipFailureReason.ENCRYPTED -> {
            return when {
                book.isEpub() -> "Epub 文件受加密或 DRM 保护，暂不支持打开"
                book.isCbz() -> "CBZ 文件已加密，暂不支持打开"
                else -> "文件已加密，暂不支持打开"
            }
        }
        ZipFailureReason.UNSAFE_PATH -> return "压缩包包含不安全路径，已拒绝读取"
        else -> if (zipFailure?.reason.isArchiveSizeLimit()) {
            return "压缩包内容过多或过大，已停止读取"
        }
    }
    if (cause != null && cause.isEncryptedPdfFailure()) {
        return "PDF 已加密，暂不支持打开"
    }
    return when {
        book.isCbz() -> "CBZ书籍解析失败，文件可能已损坏"
        book.isEpub() -> "Epub书籍解析失败，文件可能已损坏"
        book.isPdf() -> "PDF书籍解析失败，文件可能已损坏"
        else -> "本地书籍解析失败，文件可能已损坏"
    }
}

private fun archiveExtractionErrorMessage(label: String, failure: ZipExtractionException): String {
    return when {
        failure.reason == ZipFailureReason.ENCRYPTED && label.equals("Epub", ignoreCase = true) ->
            "Epub 文件受加密或 DRM 保护，暂不支持打开"
        failure.reason == ZipFailureReason.ENCRYPTED ->
            "$label 文件已加密，暂不支持打开"
        failure.reason.isArchiveSizeLimit() ->
            "$label 压缩包内容过多或过大，已停止解压"
        failure.reason == ZipFailureReason.UNSAFE_PATH ->
            "$label 压缩包包含不安全路径，已拒绝解压"
        else -> "${label}书籍解压失败"
    }
}

private fun importBookErrorMessage(fileName: String, cause: Throwable): String {
    if (cause.isEncryptedPdfFailure()) {
        return "导入失败：${fileName} 已加密，暂不支持导入"
    }
    val zipFailure = cause.zipExtractionFailure()
    return when {
        zipFailure?.reason == ZipFailureReason.ENCRYPTED ->
            "导入失败：${fileName} 文件已加密或受 DRM 保护，暂不支持导入"
        zipFailure?.reason.isArchiveSizeLimit() ->
            "导入失败：${fileName} 压缩包内容过多或过大，已停止导入"
        zipFailure?.reason == ZipFailureReason.UNSAFE_PATH ->
            "导入失败：${fileName} 包含不安全路径，已拒绝导入"
        else -> "导入失败：${fileName} 文件损坏或格式不受支持"
    }
}

class BookController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    private var bookInfoCache: ACache = ACache.get("bookInfoCache", 2000000L, 10000)

    private val concurrentLoopCount: Int = 8

    private val backupFileNames: Array<String> by lazy {
        arrayOf(
            "bookSource.json",
            "bookshelf.json",
            "bookGroup.json",
            "rssSources.json",
            "replaceRule.json",
            "bookmark.json",
            "userConfig.json",
            "httpTTS.json",
            "remoteBookSourceSub.json",
            "txtTocRule.json"
        )
    }

    private var webClient: WebClient =
        SpringContextUtils.getBean("webClient", WebClient::class.java)

    private fun policyFor(context: RoutingContext) =
        LicenseService.policy(context.request().host())

    private fun getInvalidBookSourceCache(userNameSpace: String): ACache {
        val cacheDir = File(getWorkDir("storage", "cache", "invalidBookSourceCache", userNameSpace))
        val invalidBookSourceCache = ACache.get(cacheDir, 5000000L, 1000000)
        return invalidBookSourceCache
    }

    private fun isInvalidBookSource(bookSource: BookSource, userNameSpace: String): Boolean {
        return getInvalidBookSourceCache(userNameSpace).getAsString(bookSource.bookSourceUrl) != null
    }

    private fun addInvalidBookSource(
        sourceUrl: String,
        invalidInfo: Map<String, Any>,
        userNameSpace: String
    ) {
        getInvalidBookSourceCache(userNameSpace).put(sourceUrl, jsonEncode(invalidInfo), 600)
    }

    private fun getBookChaptersCache(userNameSpace: String): ACache {
        val cacheDir = File(getWorkDir("storage", "cache", "bookChaptersCache", userNameSpace))
        val bookChaptersCache = ACache.get(cacheDir, 5000000L, 1000000)
        return bookChaptersCache
    }

    suspend fun getInvalidBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("bookSource")) {
            return returnData.setErrorMsg("当前许可证未开启书源功能")
        }
        val userNameSpace = getUserNameSpace(context)
        val invalidBookSourceCache = getInvalidBookSourceCache(userNameSpace)
        val cacheDir = File(getWorkDir("storage", "cache", "invalidBookSourceCache", userNameSpace))
        val files = cacheDir.listFiles()
        val invalidBookSourceList = arrayListOf<Map<String, Any>>()
        if (files != null) {
            for (f in files) {
                invalidBookSourceCache.getByHashCode(f.name)?.let { info ->
                    invalidBookSourceList.add(info.toMap())
                }
            }
        }
        return returnData.setData(invalidBookSourceList)
    }

    suspend fun getBookInfo(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        var bookUrl = ""
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url")
                ?: context.bodyAsJson.getJsonObject("searchBook")?.getString("bookUrl") ?: ""
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val authed = checkAuth(context)
        val userNameSpace = getUserNameSpace(context)
        logger.info("getBookInfo with bookUrl: {}", bookUrl)
        var bookInfo: Book? = null
        if (authed) {
            bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        }
        if (bookInfo == null) {
            var bookSource: String? = null
            val cacheInfo = bookInfoCache.getAsString(bookUrl)
            bookInfo = cacheInfo?.toMap()?.toDataClass<Book>()
            if (bookInfo != null) {
                bookSource = getBookSourceString(context, bookInfo.origin)
            }
            if (bookInfo == null) {
                bookSource = getBookSourceString(context)
            }
            if (bookSource.isNullOrEmpty()) {
                /*
                 * 和 getBookContent 里那条一样的问题：书不在书架、缓存也 miss、
                 * 请求又没带书源时，这里给的是「未配置书源」——
                 * 但用户的 2885 个书源配得好好的，问题只是这本书查不到。
                 */
                return returnData.setErrorMsg(
                    "这本书不在你的书架里，也没有可用的书源信息。" +
                        "可以先在书架里重新搜一次，或者换一本。"
                )
            }
            /*
             * **这里原来没有 try** —— 而 getBookContent 里同一个操作（调
             * WebBook(...).getBookInfo）是包了 try 的。同一件事两处写法不一致。
             *
             * 后果：源站不可达时，java.net.ConnectException / SocketTimeoutException
             * 会一路冒到全局处理器，当成 errorMsg 原样给用户看。
             */
            bookInfo = try {
                WebBook(
                    bookSource,
                    appConfig.debugLog,
                    userNameSpace = userNameSpace
                ).getBookInfo(bookUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                /* 和 getBookContent 里那条一致的写法：记日志 + 一句能读的话 */
                logger.warn("获取书籍信息失败 {}：{}", bookUrl, e.toString())
                return returnData.setErrorMsg(
                    "这本书的信息没取回来。可以点重试，或者先把它加入书架再打开"
                )
            }
            bookInfo = mergeBookCacheInfo(bookInfo)
        }
        saveBookInfoCache(arrayListOf(bookInfo!!))
        return returnData.setData(bookInfo)
    }

    suspend fun getBookCover(context: RoutingContext) {
        if (!policyFor(context).feature("coverProxy")) {
            context.response().setStatusCode(403).end("当前许可证未开启封面代理")
            return
        }
        val coverUrl = context.queryParam("path").firstOrNull()?.trim() ?: ""
        if (coverUrl.isEmpty() || DataUriUtils.isDataUri(coverUrl)) {
            context.response().setStatusCode(404).end()
            return
        }
        val userNameSpace = getUserNameSpace(context)
        val requestedOrigin = context.queryParam("origin").firstOrNull()?.trim().orEmpty()
        val requestedBookUrl = context.queryParam("bookUrl").firstOrNull()?.trim().orEmpty()
        var coverBook = requestedBookUrl.takeIf { it.isNotEmpty() }?.let {
            getShelfBookByURL(it, userNameSpace)
        }
        if (coverBook == null) {
            val bookshelf = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
            if (bookshelf != null) {
                for (index in 0 until bookshelf.size()) {
                    val candidate = bookshelf.getJsonObject(index).mapTo(Book::class.java)
                    if (candidate.getDisplayCover()?.trim() == coverUrl) {
                        coverBook = candidate
                        candidate.setRootDir(getWorkDir())
                        candidate.setUserNameSpace(userNameSpace)
                        break
                    }
                }
            }
        }
        val coverOrigin = requestedOrigin.ifEmpty { coverBook?.origin.orEmpty() }
        val coverSource = coverOrigin.takeIf { it.isNotEmpty() }?.let {
            getBookSourceStringBySourceURLOpt(it, userNameSpace)
                ?.let { raw -> BookSource.fromJson(raw).getOrNull() }
        }
        val requestScheme = context.request().scheme()?.lowercase(Locale.ROOT)
            ?.takeIf { it == "http" || it == "https" } ?: "http"
        val remoteUrl = resolveProtocolRelativeUrl(coverUrl, "$requestScheme://localhost")
        if (!isHttpUrl(remoteUrl)) {
            context.response().setStatusCode(404).end()
            return
        }
        val cacheIdentity = if (coverSource == null) {
            coverUrl
        } else {
            coverSource.bookSourceUrl + "\n" + coverUrl
        }
        val md5Encode = MD5Utils.md5Encode(cacheIdentity)
        val cacheDir = File(getWorkDir("storage", "cache", "bookCoverCache"))
        val cachedFile = findCachedImage(
            cacheDir,
            md5Encode,
            BookHelp.getImageSuffix(coverUrl),
            getFileExt(coverUrl, "png")
        )
        if (cachedFile != null) {
            logger.info("send cache: {}", cachedFile)
            val mime = BookHelp.imageMimeType(cachedFile) ?: "application/octet-stream"
            context.response()
                .putHeader("Content-Type", mime)
                .putHeader("Cache-Control", "max-age=86400")
                .sendFile(cachedFile.toString())
            return
        }
        val exceptionHandler = CoroutineExceptionHandler { _, ex ->
            logger.info("get cover error: {}", ex.message)
            if (!context.response().ended()) {
                context.response().setStatusCode(404).end()
            }
        }
        launch(MDCContext() + Dispatchers.IO + exceptionHandler) {
            val result = awaitResult<HttpResponse<Buffer>> { handler ->
                webClient.getAbs(remoteUrl).timeout(3000L).send(handler)
            }
            val status = result.statusCode()
            val rawBytes = if (status in 200..299) result.bodyAsBuffer()?.bytes else null
            val bodyBytes = rawBytes?.let {
                ImageDecoder.decodeCover(remoteUrl, it, coverSource, coverBook)
            }
            if (bodyBytes == null || !BookHelp.isImageBytes(bodyBytes)) {
                if (!context.response().ended()) {
                    context.response().setStatusCode(404).end()
                }
                return@launch
            }
            val actualExt = BookHelp.imageExtension(bodyBytes, BookHelp.getImageSuffix(coverUrl))
            val targetFile = File(cacheDir, "$md5Encode.$actualExt")
            if (!targetFile.parentFile.exists()) targetFile.parentFile.mkdirs()
            targetFile.writeBytes(bodyBytes)
            val mime = BookHelp.imageMimeType(bodyBytes) ?: "application/octet-stream"
            context.response()
                .putHeader("Content-Type", mime)
                .putHeader("Cache-Control", "max-age=86400")
                .sendFile(targetFile.toString())
        }
    }

    suspend fun importBookPreview(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = policyFor(context)
        if (!policy.feature("localImport") || !policy.feature("localBook")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍导入")
        }
        if (context.fileUploads() == null || context.fileUploads().isEmpty()) {
            return returnData.setErrorMsg("请上传书籍文件")
        }
        val uploadBytes = context.fileUploads().sumOf { File(it.uploadedFileName()).length() }
        if (LicenseService.uploadLimitExceeded(policy, uploadBytes)) {
            return returnData.setErrorMsg("上传文件超过许可证允许的 ${policy.maxUploadSizeMb} MB")
        }
        val userNameSpace = getUserNameSpace(context)
        val storageRoot = File(getWorkDir("storage"))
        val fileList = arrayListOf<Map<String, Any>>()
        context.fileUploads().forEach { it ->
            val file = File(it.uploadedFileName())
            logger.info("uploadFile: {} {} {}", it.uploadedFileName(), it.fileName(), file)
            if (file.exists()) {
                var fileName = it.fileName()
                val ext = getFileExt(fileName)
                if (!(ext == "txt" || ext == "epub" || ext == "umd" || ext == "cbz" || ext == "pdf")) {
                    file.deleteRecursively()
                    return returnData.setErrorMsg("不支持导入${ext}格式的书籍文件")
                }
                val formatFeature = when (ext.lowercase()) {
                    "txt", "umd" -> "formatTxt"
                    "epub" -> "formatEpub"
                    "pdf" -> "formatPdf"
                    "cbz" -> "formatCbz"
                    else -> null
                }
                if (formatFeature != null && !policy.feature(formatFeature)) {
                    file.deleteRecursively()
                    return returnData.setErrorMsg("当前许可证未开启 ${ext.uppercase()} 格式导入")
                }
                fileName = FileUtils.getNameExcludeExtension(fileName)
                fileName = AppPattern.fileNameRegex.replace(fileName!!, "")
                fileName = fileName.substring(0, Math.min(50, fileName.length)) + "." + ext
                val localFilePath =
                    Paths.get("storage", "assets", userNameSpace, "book", fileName).toString()
                val localFileUrl = "/assets/$userNameSpace/book/$fileName"
                var filePath = localFilePath
                if (fileName.endsWith(".epub", true)) {
                    filePath = filePath + File.separator + "index.epub"
                }
                if (fileName.endsWith(".cbz", true)) {
                    filePath = filePath + File.separator + "index.cbz"
                }
                if (fileName.endsWith(".pdf", true)) {
                    filePath = filePath + File.separator + "index.pdf"
                }
                val newFile = File(getWorkDir(filePath))
                val archiveStyle = ext == "epub" || ext == "cbz" || ext == "pdf"
                val target = if (archiveStyle) newFile.parentFile else newFile
                val errorMessage = try {
                    StorageQuotaPolicy.withUserLock(userNameSpace) {
                    val targetExisted = target.exists()
                    if (
                        StorageQuotaPolicy.exceedsUserStorage(
                            policy,
                            storageRoot,
                            userNameSpace,
                            file.length(),
                            listOf(newFile)
                        )
                    ) {
                        return@withUserLock "存储空间超过许可证允许的 ${policy.maxStorageMb} MB"
                    }
                    if (
                        !newFile.parentFile.exists() &&
                        !newFile.parentFile.mkdirs() &&
                        !newFile.parentFile.exists()
                    ) {
                        return@withUserLock "导入失败：${fileName} 无法创建存储目录"
                    }
                    try {
                        if (newFile.exists()) {
                            newFile.delete()
                        }
                        logger.info("moveTo: {}", newFile)
                        if (!file.copyRecursively(newFile)) {
                            throw IllegalStateException("复制上传文件失败")
                        }
                        val book = Book.initLocalBook(localFileUrl, localFilePath, getWorkDir(), userNameSpace)
                        book.setUserNameSpace(userNameSpace)
                        val chapters = try {
                            LocalBook.getChapterList(book)
                        } catch (e: TocEmptyException) {
                            arrayListOf<BookChapter>()
                        }
                        fileList.add(mapOf("book" to book, "chapters" to chapters))
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        logger.warn("importBookPreview failed for {}: {}", fileName, e.toString())
                        if (!targetExisted) {
                            target.deleteRecursively()
                        } else if (newFile.exists()) {
                            newFile.deleteRecursively()
                        }
                        importBookErrorMessage(fileName, e)
                    }
                    }
                } finally {
                    file.deleteRecursively()
                }
                if (errorMessage != null) {
                    return returnData.setErrorMsg(errorMessage)
                }
            }
        }
        return returnData.setData(fileList)
    }

    suspend fun getTxtTocRules(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val userNameSpace = getUserNameSpace(context)
        val txtTocRules = getUserStorage(userNameSpace, "txtTocRule")
        val rules: MutableList<TxtTocRule> = arrayListOf()
        rules.addAll(DefaultData.txtTocRules)
        if (txtTocRules != null) {
            val customRule = GSON.fromJsonArray<TxtTocRule>(txtTocRules).getOrNull() ?: emptyList()
            rules.addAll(customRule)
        }
        return returnData.setData(rules)
    }

    suspend fun getChapterListByRule(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val book = context.bodyAsJson.mapTo(Book::class.java)
        if (book.origin.isEmpty()) {
            return returnData.setErrorMsg("未找到书源信息")
        }
        if (!(book.isLocalTxt() || book.isLocalEpub() || book.isLocalPdf())) {
            return returnData.setErrorMsg("非本地txt/epub/pdf书籍")
        }
        val userNameSpace = getUserNameSpace(context)
        book.setRootDir(getWorkDir())
        book.setUserNameSpace(userNameSpace)
        if (book.isLocalBook() && !book.hasSafeLocalBookLocation()) {
            return returnData.setErrorMsg("本地书籍路径不合法")
        }
        val chapterBook = if (book.isLocalBook() && !book.getLocalFile().exists()) {
            var matched: Book? = null
            val bookshelf = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
            if (bookshelf != null) {
                for (i in 0 until bookshelf.size()) {
                    val saved = bookshelf.getJsonObject(i).mapTo(Book::class.java)
                    if (saved.isLocalBook() && saved.name == book.name && saved.author == book.author) {
                        saved.tocUrl = book.tocUrl
                        saved.setRootDir(getWorkDir())
                        saved.setUserNameSpace(userNameSpace)
                        matched = saved
                        break
                    }
                }
            }
            matched ?: book
        } else {
            book
        }
        val chapters = try {
            LocalBook.getChapterList(chapterBook)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn("按规则解析本地目录失败 {}：{}", chapterBook.bookUrl, e.toString())
            return returnData.setErrorMsg(localBookParseError(chapterBook, e))
        }
        return returnData.setData(mapOf("book" to chapterBook, "chapters" to chapters))
    }

    suspend fun refreshLocalBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("localBook")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍功能")
        }
        var bookUrl: String
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("bookUrl") ?: ""
        } else {
            bookUrl = context.queryParam("bookUrl").firstOrNull() ?: ""
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
            ?: return returnData.setErrorMsg("书籍信息错误")
        bookInfo.updateFromLocal(true)
        editShelfBook(bookInfo, userNameSpace) { existBook ->
            existBook.coverUrl = bookInfo.coverUrl
            logger.info("refreshLocalBook: {}", existBook)
            existBook
        }
        return returnData.setData(bookInfo)
    }

    suspend fun getChapterList(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var bookUrl: String
        var refresh = 0
        if (context.request().method() == HttpMethod.POST) {
            val body = context.bodyAsJson
            bookUrl = body.getString("url")
                ?: body.getJsonObject("book")?.getString("bookUrl") ?: ""
            refresh = body.getInteger("refresh", 0)
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        var userNameSpace = getUserNameSpace(context)
        var bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        var bookSource: String? = null
        if (bookInfo == null) {
            var cacheInfo: Book? = bookInfoCache.getAsString(bookUrl)?.toMap()?.toDataClass<Book>()
            if (cacheInfo != null) {
                bookSource = getBookSourceString(context, cacheInfo.origin)
            } else {
                bookSource = getBookSourceString(context)
            }
            if (bookSource.isNullOrEmpty()) {
                /* 书不在书架、缓存也 miss、请求又没带书源 —— 和 getBookContent 同一类，
                   用户看到「未配置书源」会以为自己漏配了。 */
                return returnData.setErrorMsg(
                    "这本书不在你的书架里，也没有可用的书源信息。" +
                        "可以先在书架里重新搜一次，或者换一本。"
                )
            }
            /* 原来没有 try：源站不可达时 ConnectException 会冒到全局处理器 */
            bookInfo = try {
                WebBook(bookSource, appConfig.debugLog, userNameSpace = userNameSpace)
                    .getBookInfo(bookUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.warn("刷新目录时取书籍信息失败 {}：{}", bookUrl, e.toString())
                return returnData.setErrorMsg(
                    "这本书的信息没取回来。可以点重试，或者先把它加入书架再打开"
                )
            }
            bookInfo = mergeBookCacheInfo(bookInfo)
            saveBookInfoCache(arrayListOf<Book>(bookInfo))
        } else {
            bookSource = getBookSourceString(context, bookInfo.origin)
        }
        if (!bookInfo.isLocalBook() && bookSource.isNullOrEmpty()) {
            /*
             * 走到这里说明：书在书架里，但它记录的书源（origin）已经找不到了
             * —— 用户删过书源、或者导入了别人的书架数据。
             * 这跟「没配书源」完全是两回事。
             */
            val originName = bookInfo.originName.ifEmpty { bookInfo.origin }
            return returnData.setErrorMsg(
                if (originName.isEmpty())
                    "这本书没有记录来源书源，刷新不了目录。可以给它换一个书源再试。"
                else
                    "这本书用的书源「$originName」已经找不到了。给它换一个书源，或者把那个书源重新导入。"
            )
        }
        bookInfo.setRootDir(getWorkDir())
        bookInfo.setUserNameSpace(userNameSpace)
        if (bookInfo.isLocalBook()) {
            val localFile = bookInfo.getLocalFile()
            if (!localFile.exists()) {
                logger.info("localFile: {} not exists", localFile)
                return returnData.setErrorMsg("本地书籍源文件不存在")
            }
        }
        logger.info("bookInfo: {}", bookInfo)
        val chapterList = try {
            getLocalChapterList(bookInfo, bookSource ?: "", refresh > 0, getUserNameSpace(context))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (bookInfo.isLocalBook()) {
                logger.warn("解析本地书籍目录失败 {}：{}", bookInfo.bookUrl, e.toString())
                return returnData.setErrorMsg(localBookParseError(bookInfo, e))
            }
            logger.warn("刷新书籍目录失败 {}：{}", bookInfo.bookUrl, e.toString())
            return returnData.setErrorMsg(
                "这本书的目录没取回来。可以点重试，或者换一个书源"
            )
        }
        return returnData.setData(chapterList)
    }

    suspend fun saveBookProgress(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var bookUrl: String
        var chapterIndex: Int
        var durChapterPos: Int? = null
        var durVolumeIndex: Int? = null
        var chapterInVolumeIndex: Int? = null
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url")
                ?: context.bodyAsJson.getJsonObject("searchBook")?.getString("bookUrl") ?: ""
            chapterIndex = context.bodyAsJson.getInteger("index", -1)
            if (context.bodyAsJson.containsKey("durChapterPos")) {
                durChapterPos = context.bodyAsJson.getInteger("durChapterPos", 0)
                    ?.coerceAtLeast(0)
            }
            if (context.bodyAsJson.containsKey("durVolumeIndex")) {
                durVolumeIndex = context.bodyAsJson.getInteger("durVolumeIndex", 0)
                    ?.coerceAtLeast(0)
            }
            if (context.bodyAsJson.containsKey("chapterInVolumeIndex")) {
                chapterInVolumeIndex = context.bodyAsJson.getInteger("chapterInVolumeIndex", 0)
                    ?.coerceAtLeast(0)
            }
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            chapterIndex = context.queryParam("index").firstOrNull().toIntOr(-1)
            context.queryParam("durChapterPos").firstOrNull()?.toIntOrNull()?.let {
                durChapterPos = it.coerceAtLeast(0)
            }
            context.queryParam("durVolumeIndex").firstOrNull()?.toIntOrNull()?.let {
                durVolumeIndex = it.coerceAtLeast(0)
            }
            context.queryParam("chapterInVolumeIndex").firstOrNull()?.toIntOrNull()?.let {
                chapterInVolumeIndex = it.coerceAtLeast(0)
            }
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null || bookInfo.origin.isEmpty()) {
            return returnData.setErrorMsg("书籍未加入书架")
        }
        val bookSource = getBookSourceStringBySourceURLOpt(bookInfo.origin, userNameSpace)
        if (!bookInfo.isLocalBook()) {
            if (bookSource.isNullOrEmpty()) {
                return returnData.setErrorMsg("未配置书源")
            }
        }
        val chapterList = getLocalChapterList(bookInfo, bookSource ?: "", false, userNameSpace)
        if (chapterIndex < 0 || chapterIndex >= chapterList.size) {
            return returnData.setErrorMsg("章节不存在")
        }
        val chapterInfo = chapterList[chapterIndex]
        saveShelfBookProgress(
            bookInfo,
            chapterInfo,
            userNameSpace,
            durChapterPos,
            durVolumeIndex,
            chapterInVolumeIndex
        )
        saveBookProgressToWebdav(bookInfo, chapterInfo, userNameSpace, policyFor(context))
        return returnData.setData("")
    }

    suspend fun getBookContent(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var chapterUrl: String
        var bookUrl: String
        var chapterIndex: Int
        var cache: Int
        var refresh: Int
        var epubContent: Int
        if (context.request().method() == HttpMethod.POST) {
            chapterUrl = context.bodyAsJson.getString("chapterUrl")
                ?: (context.bodyAsJson.getJsonObject("bookChapter")?.getString("url") ?: "")
            bookUrl = context.bodyAsJson.getString("url")
                ?: (context.bodyAsJson.getJsonObject("searchBook")?.getString("bookUrl") ?: "")
            chapterIndex = context.bodyAsJson.getInteger("index", -1)
            cache = context.bodyAsJson.getInteger("cache", 0)
            refresh = context.bodyAsJson.getInteger("refresh", 0)
            epubContent = context.bodyAsJson.getInteger("epubContent", 0)
        } else {
            chapterUrl = context.queryParam("chapterUrl").firstOrNull() ?: ""
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            chapterIndex = context.queryParam("index").firstOrNull().toIntOr(-1)
            cache = context.queryParam("cache").firstOrNull().toIntOr(0)
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
            epubContent = context.queryParam("epubContent").firstOrNull().toIntOr(0)
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        var bookSource = getBookSourceString(context)
        val userNameSpace = getUserNameSpace(context)
        var isInBookShelf = false
        var bookInfo: Book? = null
        var chapterInfo: BookChapter? = null
        var nextChapterUrl: String? = null
        bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo != null && bookInfo.origin.length > 0) {
            isInBookShelf = true
            bookSource = (getBookSourceStringBySourceURLOpt(bookInfo.origin, userNameSpace) ?: "")
        }
        if (chapterUrl.length > 0 && bookInfo == null) {
            bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
            if (bookInfo != null && bookInfo.origin.length > 0) {
                isInBookShelf = true
                bookSource = (getBookSourceStringBySourceURLOpt(bookInfo.origin, userNameSpace) ?: "")
            }
        }
        if (bookInfo == null) {
            val cacheInfo = bookInfoCache.getAsString(bookUrl)?.toMap()?.toDataClass<Book>()
            if (cacheInfo != null) {
                bookSource = getBookSourceString(context, cacheInfo.origin)
            }
            if (chapterUrl.length == 0 && chapterIndex >= 0) {
                if (bookUrl.isEmpty()) {
                    return returnData.setErrorMsg("请输入书籍链接")
                }
                /*
                 * 书不在书架、缓存也 miss、请求里又没带书源时，下面会拿
                 * 空字符串去构造 WebBook，最终抛「未配置书源」。
                 *
                 * 实测：请求一本不存在的书 `url=...&index=0`，界面收到的是
                 *     「未配置书源」
                 * —— 用户书源配得好好的，问题其实是这本书不在了。
                 * 这里先给一句说得清的。
                 */
                if (bookSource.isNullOrEmpty()) {
                    return returnData.setErrorMsg(
                        "这本书不在你的书架里，也没有可用的书源信息。" +
                            "可以先在书架里重新搜一次，或者换一本。"
                    )
                }
                /*
                 * 书不在书架、缓存也 miss 时，这里会去源站拉书籍信息。
                 * 原来没有 try —— 源站不可达就成了
                 *     java.net.ConnectException: Failed to connect to …
                 * 直接冒到全局处理器当成 errorMsg 给用户看。
                 */
                bookInfo = try {
                    mergeBookCacheInfo(
                        WebBook(
                            bookSource ?: "",
                            appConfig.debugLog,
                            userNameSpace = userNameSpace
                        ).getBookInfo(bookUrl)
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.warn("获取书籍信息失败 {}：{}", bookUrl, e.toString())
                    return returnData.setErrorMsg(
                        "这本书的信息没取回来。可以点重试，或者先把它加入书架再打开"
                    )
                }
            }
        }
        val book = bookInfo ?: return returnData.setErrorMsg("获取书籍信息失败")
        val contentPolicy = policyFor(context)
        if (book.isLocalBook() && !LocalBookPolicy.featureEnabled(contentPolicy)) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍功能")
        }
        if (book.type == 1 && !contentPolicy.feature("formatAudio")) {
            return returnData.setErrorMsg("当前许可证未开启音频书籍功能")
        }
        if (book.type == 4 && !contentPolicy.feature("formatVideo")) {
            return returnData.setErrorMsg("当前许可证未开启视频书籍功能")
        }
        if (!book.isLocalBook()) {
            if (bookSource.isNullOrEmpty()) {
                return returnData.setErrorMsg("未配置书源")
            }
        }
        val chapterList = try {
            getLocalChapterList(book, bookSource ?: "", false, userNameSpace)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!book.isLocalBook()) throw e
            logger.warn("解析本地书籍目录失败 {}：{}", book.bookUrl, e.toString())
            return returnData.setErrorMsg(localBookParseError(book, e))
        }
        if (chapterIndex < 0 || chapterIndex >= chapterList.size) {
            return returnData.setErrorMsg("获取章节链接失败")
        }
        chapterInfo = chapterList[chapterIndex]
        if (isInBookShelf && cache != 1) {
            saveShelfBookProgress(book, chapterInfo, userNameSpace)
            saveBookProgressToWebdav(book, chapterInfo, userNameSpace, contentPolicy)
        }
        chapterUrl = chapterInfo.url
        if (chapterIndex + 1 < chapterList.size) {
            val nextChapterInfo = chapterList[chapterIndex + 1]
            nextChapterUrl = nextChapterInfo.url
        }
        if (chapterUrl.length == 0) {
            return returnData.setErrorMsg("获取章节链接失败")
        }
        book.setRootDir(getWorkDir())
        book.setUserNameSpace(userNameSpace)
        if (book.isLocalBook()) {
            val localFile = book.getLocalFile()
            if (!localFile.exists()) {
                val message = "本地源书籍文件不存在"
                updateShelfBookReadError(book, userNameSpace, message)
                return returnData.setErrorMsg(message)
            }
            if (book.isEpub()) {
                val epubRootDir = book.getEpubRootDir()
                val resourceHref = chapterInfo.url.substringBefore("#")
                val chapterFilePath =
                    getWorkDir(book.bookUrl, "index", epubRootDir, resourceHref)
                logger.info("chapterFilePath: {} {}", chapterFilePath, epubRootDir)
                val epubExtractDir = File(getWorkDir(book.bookUrl, "index"))
                val chapterFile = try {
                    synchronized(archiveAccessLock(epubExtractDir.canonicalPath)) {
                        extractEpubChecked(book)
                        var resolved = File(chapterFilePath)
                        if (!resolved.exists()) {
                            extractEpubChecked(book, true)
                            resolved = File(chapterFilePath)
                        }
                        if (!resolved.exists()) {
                            return returnData.setErrorMsg("章节文件不存在")
                        }
                        resolved
                    }
                } catch (e: ZipExtractionException) {
                    return returnData.setErrorMsg(archiveExtractionErrorMessage("Epub", e))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("EPUB 解压失败 {}：{}", book.bookUrl, e.toString())
                    return returnData.setErrorMsg("Epub书籍解压失败")
                }
                val content = if (epubRootDir.length == 0) {
                    book.bookUrl.replace("\\", "/")
                        .replace("storage/data/", "/book-assets/") + "/index/" + resourceHref
                } else {
                    book.bookUrl.replace("\\", "/")
                        .replace("storage/data/", "/book-assets/") + "/index/" + epubRootDir + '/' + resourceHref
                }
                val needsFragmentSlice = chapterInfo.url.contains("#") ||
                    !chapterInfo.startFragmentId.isNullOrBlank() ||
                    !chapterInfo.endFragmentId.isNullOrBlank()
                if (needsFragmentSlice) {
                    val sliced = renderLocalEpubFragmentHtml(book, chapterInfo, epubRootDir)
                        ?: return returnData.setErrorMsg("获取章节内容失败")
                    if (epubContent > 0) {
                        return returnData.setData(
                            mapOf(
                                "url" to "__API_ROOT__$content",
                                "content" to sliced
                            )
                        )
                    }
                    return returnData.setData(sliced)
                }
                if (epubContent > 0) {
                    return returnData.setData(
                        mapOf(
                            "url" to "__API_ROOT__$content",
                            "content" to chapterFile.readText()
                        )
                    )
                }
                return returnData.setData(content)
            }
            if (book.isCbz()) {
                val extractDir = File(getWorkDir(book.bookUrl, "index"))
                val chapterFilePath = getWorkDir(book.bookUrl, "index", chapterInfo.url)
                logger.info("chapterFilePath: {}", chapterFilePath)
                val chapterFile = try {
                    synchronized(archiveAccessLock(extractDir.canonicalPath)) {
                        extractCbzChecked(book, refresh > 0)
                        var resolved = File(chapterFilePath)
                        if (!resolved.exists() && refresh <= 0) {
                            extractCbzChecked(book, true)
                            resolved = File(chapterFilePath)
                        }
                        if (!resolved.exists()) {
                            return returnData.setErrorMsg("章节文件不存在")
                        }
                        resolved
                    }
                } catch (e: ZipExtractionException) {
                    return returnData.setErrorMsg(archiveExtractionErrorMessage("CBZ", e))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("CBZ 解压失败 {}：{}", book.bookUrl, e.toString())
                    return returnData.setErrorMsg("CBZ书籍解压失败")
                }
                val ext = getFileExt(chapterFile.name).toLowerCase(Locale.ROOT)
                val imageExt = listOf("jpg", "jpeg", "gif", "png", "bmp", "webp", "svg")
                var fileUrl = "__API_ROOT__" + book.bookUrl.replace("\\", "/")
                    .replace("storage/data/", "/book-assets/") + "/index/" + chapterInfo.url
                if (!imageExt.contains(ext)) {
                    return returnData.setData(fileUrl)
                }
                if (refresh > 0) fileUrl += "?r=${System.currentTimeMillis()}"
                val alt = escapeImageAlt((book.name + " " + chapterInfo.title).trim())
                return returnData.setData("<img src='$fileUrl' alt='$alt' />")
            }
            if (book.isPdf()) {
                if (!convertPdfToImage(book)) {
                    return returnData.setErrorMsg("PDF生成图片失败")
                }
                return try {
                    returnData.setData(renderPdfChapterContent(book, chapterInfo, refresh > 0))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e.isEncryptedPdfFailure()) {
                        return returnData.setErrorMsg("PDF 已加密，暂不支持打开")
                    }
                    if (e is IllegalArgumentException && e.message == PDF_PAGE_TOO_LARGE_MESSAGE) {
                        return returnData.setErrorMsg(PDF_PAGE_TOO_LARGE_MESSAGE)
                    }
                    logger.warn("PDF 页面渲染失败 {}：{}", book.bookUrl, e.toString())
                    return returnData.setErrorMsg("PDF生成图片失败")
                }
            }
            val bookContent = LocalBook.getContent(book, chapterInfo)
                ?: run {
                    val message = "获取章节内容失败"
                    updateShelfBookReadError(book, userNameSpace, message)
                    return returnData.setErrorMsg(message)
                }
            if (!book.lastReadError.isNullOrBlank()) {
                updateShelfBookReadError(book, userNameSpace, null)
            }
            return returnData.setData(bookContent)
        }
        var chapterCacheFile: File? = null
        if (book.isInShelf && appConfig.cacheChapterContent) {
            val localCacheDir = getChapterCacheDir(book, userNameSpace)
            chapterCacheFile =
                File(localCacheDir.absolutePath + File.separator + chapterIndex + ".txt")
            if (refresh <= 0 && chapterCacheFile.exists()) {
                var content = chapterCacheFile.readText()
                if (!isMediaBookType(book.type) && content.indexOf("<img") >= 0) {
                    content = updateImageLinkInContent(book, chapterInfo, content)
                }
                logger.info("使用缓存的章节内容: {}", chapterCacheFile.toString())
                if (!book.lastReadError.isNullOrBlank()) {
                    updateShelfBookReadError(book, userNameSpace, null)
                }
                return returnData.setData(content)
            }
        }
        /*
         * 取正文失败要给人话。
         *
         * 原来这里直接调用，任何异常冒到全局处理器，用户看到的是
         *     java.net.ConnectException: Failed to connect to …
         * —— 既不知道是哪本书哪一章变了，也不知道该重试还是换源。
         */
        val originalChapterTitle = chapterInfo.title
        val originalChapterImgUrl = chapterInfo.imgUrl
        val originalChapterVariable = chapterInfo.variable
        var content = try {
            WebBook(bookSource ?: "", appConfig.debugLog, userNameSpace = userNameSpace)
                .getBookContent(book, chapterInfo, nextChapterUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn("取正文失败 {} 第{}章：{}", book.bookUrl, chapterIndex, e.toString())
            val message = "这一章没取回来。可以点重试，或者在目录里换一章、换一个书源"
            updateShelfBookReadError(book, userNameSpace, message)
            return returnData.setErrorMsg(message)
        }
        if (
            chapterInfo.title != originalChapterTitle ||
            chapterInfo.imgUrl != originalChapterImgUrl ||
            chapterInfo.variable != originalChapterVariable
        ) {
            persistChapterMetadata(book, chapterInfo, userNameSpace)
        }
        val persistWithinQuota = StorageQuotaPolicy.withUserLock(userNameSpace) {
            val allowed = !StorageQuotaPolicy.exceedsUserStorage(
                contentPolicy,
                File(getWorkDir("storage")),
                userNameSpace,
                content.toByteArray(Charsets.UTF_8).size.toLong(),
                listOfNotNull(chapterCacheFile)
            )
            if (!allowed) {
                logger.warn(
                    "存储空间不足，本章不写入正文/图片缓存: namespace={} book={} chapter={}",
                    userNameSpace,
                    book.bookUrl,
                    chapterIndex
                )
            }
            if (appConfig.cacheChapterContent && chapterCacheFile != null && allowed) {
                chapterCacheFile.writeText(content)
            }
            allowed
        }
        if (!isMediaBookType(book.type)) {
            try {
                val bookSourceObject = BookSource.fromJson(bookSource ?: "").getOrNull() ?: BookSource()
                if (persistWithinQuota) {
                    BookHelp.saveImages(this, bookSourceObject, book, chapterInfo, content) { target, bytes ->
                        persistUserImageWithinQuota(
                            contentPolicy,
                            File(getWorkDir("storage")),
                            userNameSpace,
                            target,
                            bytes
                        )
                    }
                }
                content = updateImageLinkInContent(book, chapterInfo, content)
            } catch (e: Exception) {
                if (!bookSource.isNullOrEmpty()) {
                    val bookSourceObject = BookSource.fromJson(bookSource).getOrNull()
                    if (bookSourceObject != null) {
                        val info = mutableMapOf<String, Any>(
                            "sourceUrl" to bookSourceObject.bookSourceUrl,
                            "time" to System.currentTimeMillis(),
                            "error" to e.toString()
                        )
                        addInvalidBookSource(bookSourceObject.bookSourceUrl, info, userNameSpace)
                    }
                }
                updateShelfBookReadError(book, userNameSpace, e.message ?: e.toString())
                throw e
            }
        }
        if (!book.lastReadError.isNullOrBlank()) {
            updateShelfBookReadError(book, userNameSpace, null)
        }
        return returnData.setData(content)
    }

    private fun renderLocalEpubFragmentHtml(
        book: Book,
        chapter: BookChapter,
        epubRootDir: String
    ): String? {
        val raw = EpubFile.getContent(book, chapter) ?: return null
        val assetRoot = book.bookUrl.replace("\\", "/")
            .replace("storage/data/", "/book-assets/") +
            "/index/" +
            (if (epubRootDir.isBlank()) "" else "$epubRootDir/")
        val imgSrcPattern = Regex(
            "(<img\\b[^>]*?\\bsrc=\")([^\"]*)(\")",
            RegexOption.IGNORE_CASE
        )
        val html = StringBuilder()
        raw.replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val withAbsoluteImages = imgSrcPattern.replace(line) { match ->
                val src = match.groupValues[2]
                val fixed = if (
                    src.isBlank() ||
                    src.startsWith("/") ||
                    EpubResourcePath.isExternal(src)
                ) {
                    src
                } else {
                    assetRoot + src.trimStart('/')
                }
                match.groupValues[1] + fixed + match.groupValues[3]
            }
            html.append("<p class=\"rd-p\">").append(withAbsoluteImages).append("</p>")
        }
        return html.toString()
    }

    private fun isMediaBookType(type: Int): Boolean = type == 1 || type == 4

    private suspend fun resolveSourceActionTarget(
        bookUrl: String,
        chapterIndex: Int,
        requireChapter: Boolean,
        userNameSpace: String
    ): SourceActionTarget {
        if (bookUrl.isBlank()) {
            throw IllegalArgumentException("请输入书籍链接")
        }
        val book = getShelfBookByURL(bookUrl, userNameSpace)
            ?: throw IllegalArgumentException("这本书不在书架中")
        if (book.isLocalBook()) {
            throw IllegalArgumentException("本地书籍没有书源操作")
        }
        if (book.origin.isBlank()) {
            throw IllegalArgumentException("这本书没有可用的书源信息")
        }
        val rawSource = getBookSourceStringBySourceURLOpt(book.origin, userNameSpace)
            ?: throw IllegalArgumentException("找不到这本书使用的书源")
        val source = BookSource.fromJson(rawSource).getOrNull()
            ?: throw IllegalArgumentException("书源数据无法解析")
        book.setRootDir(getWorkDir())
        book.setUserNameSpace(userNameSpace)
        source.setUserNameSpace(userNameSpace)

        val chapter = if (requireChapter || chapterIndex >= 0) {
            if (chapterIndex < 0) {
                throw IllegalArgumentException("章节序号不合法")
            }
            val chapters = getLocalChapterList(book, rawSource, false, userNameSpace)
            if (chapterIndex >= chapters.size) {
                throw IllegalArgumentException("章节不存在，请刷新目录后重试")
            }
            chapters[chapterIndex].also { it.setUserNameSpace(userNameSpace) }
        } else {
            null
        }
        return SourceActionTarget(book, source, chapter)
    }

    private fun invalidatePurchasedChapterCache(
        target: SourceActionTarget,
        userNameSpace: String
    ) {
        val chapter = target.chapter ?: return
        val index = chapter.index
        File(getChapterCacheDir(target.book, userNameSpace), "$index.txt").delete()
        val customDir = File(
            getWorkDir(
                "storage", "data", userNameSpace,
                SafePathSegment.forBook(target.book.name, target.book.author),
                "custom"
            )
        )
        File(customDir, "$index.txt").delete()
        BookHelp.delContent(target.book, chapter)
    }

    suspend fun runPayAction(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val bookUrl = context.bodyAsJson.getString("url")
            ?: context.bodyAsJson.getString("bookUrl")
            ?: ""
        val chapterIndex = context.bodyAsJson.getInteger("index", -1)
        val userNameSpace = getUserNameSpace(context)
        return try {
            val target = resolveSourceActionTarget(
                bookUrl,
                chapterIndex,
                requireChapter = true,
                userNameSpace = userNameSpace
            )
            val chapter = target.chapter
                ?: return returnData.setErrorMsg("章节不存在，请刷新目录后重试")
            val action = SourceCallBack.runPayAction(
                target.source,
                target.book,
                chapter,
                userNameSpace
            )
            when (action) {
                is SourceCallBack.PayActionResult.Url -> returnData.setData(
                    mapOf(
                        "action" to "url",
                        "url" to action.url
                    )
                )
                SourceCallBack.PayActionResult.Reload -> {
                    invalidatePurchasedChapterCache(target, userNameSpace)
                    returnData.setData(mapOf("action" to "reload"))
                }
                SourceCallBack.PayActionResult.Completed ->
                    returnData.setData(mapOf("action" to "completed"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(
                "书源购买操作失败 book={} chapter={}：{}",
                bookUrl,
                chapterIndex,
                e.toString()
            )
            val message = when (e) {
                is IllegalArgumentException, is IllegalStateException ->
                    e.message?.takeIf { it.isNotBlank() } ?: "购买操作无法执行"
                else -> "书源购买操作执行失败，请检查书源或稍后重试"
            }
            returnData.setErrorMsg(message)
        }
    }

    suspend fun dispatchSourceCallback(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val body = context.bodyAsJson
        val event = body.getString("event")?.trim().orEmpty()
        if (!SourceCallBack.isKnownEvent(event)) {
            return returnData.setErrorMsg("不支持的书源事件")
        }
        val bookUrl = body.getString("url")
            ?: body.getString("bookUrl")
            ?: ""
        val sourceUrl = body.getString("bookSourceUrl")
            ?: body.getString("origin")
            ?: ""
        val chapterIndex = body.getInteger("index", -1)
        val result = body.getValue("result")?.toString()
        val userNameSpace = getUserNameSpace(context)
        return try {
            if (bookUrl.isNotBlank()) {
                val shelfBook = getShelfBookByURL(bookUrl, userNameSpace)
                if (shelfBook?.isLocalBook() == true) {
                    return returnData.setData(mapOf("ran" to false))
                }
            }
            val target = if (bookUrl.isNotBlank()) {
                resolveSourceActionTarget(
                    bookUrl,
                    chapterIndex,
                    requireChapter = false,
                    userNameSpace = userNameSpace
                )
            } else {
                if (sourceUrl.isBlank()) {
                    return returnData.setErrorMsg("缺少书籍或书源链接")
                }
                val rawSource = getBookSourceStringBySourceURLOpt(sourceUrl, userNameSpace)
                    ?: return returnData.setErrorMsg("找不到指定的书源")
                val source = BookSource.fromJson(rawSource).getOrNull()
                    ?: return returnData.setErrorMsg("书源数据无法解析")
                source.setUserNameSpace(userNameSpace)
                SourceActionTarget(Book(), source, null)
            }
            val outcome = SourceCallBack.dispatchCallback(
                target.source,
                if (bookUrl.isNotBlank()) target.book else null,
                target.chapter,
                event,
                result,
                userNameSpace
            )
            returnData.setData(mapOf("ran" to outcome.ran))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(
                "书源事件回调失败 event={} book={} source={}：{}",
                event,
                bookUrl,
                sourceUrl,
                e.toString()
            )
            val message = when (e) {
                is IllegalArgumentException, is IllegalStateException ->
                    e.message?.takeIf { it.isNotBlank() } ?: "书源事件回调无法执行"
                else -> "书源事件回调执行失败，请检查书源或稍后重试"
            }
            returnData.setErrorMsg(message)
        }
    }

    suspend fun saveBookContent(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val bookUrl = context.bodyAsJson.getString("url") ?: ""
        val chapterIndex = context.bodyAsJson.getInteger("index", -1)
        val content = context.bodyAsJson.getString("content") ?: ""
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null) {
            return returnData.setErrorMsg("获取书籍信息失败")
        }
        val localCacheDir = getChapterCacheDir(bookInfo, userNameSpace)
        val chapterCacheFile =
            File(localCacheDir.absolutePath + File.separator + chapterIndex + ".txt")
        val customCacheDirPath = getWorkDir(
            "storage",
            "data",
            userNameSpace,
            SafePathSegment.forBook(bookInfo.name, bookInfo.author),
            "custom"
        )
        val customCacheDir = File(customCacheDirPath)
        val cacheFile = File(customCacheDir.absolutePath + File.separator + chapterIndex + ".txt")
        val writePolicy = policyFor(context)
        val contentBytes = content.toByteArray(Charsets.UTF_8).size.toLong()
        return StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    writePolicy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    contentBytes * 2L,
                    listOf(chapterCacheFile, cacheFile)
                )
            ) {
                return@withUserLock returnData.setErrorMsg(
                    "存储空间超过许可证允许的 ${writePolicy.maxStorageMb} MB"
                )
            }
            chapterCacheFile.writeText(content)
            if (!customCacheDir.exists() &&
                !customCacheDir.mkdirs() &&
                !customCacheDir.exists()
            ) {
                return@withUserLock returnData.setErrorMsg("保存失败")
            }
            cacheFile.writeText(content)
            returnData.setData("")
        }
    }

    private fun updateImageLinkInContent(book: Book, chapter: BookChapter, content: String): String {
        val data = StringBuilder("")
        val dataDir = getWorkDir("storage", "data")
        content.split("\n").forEach { text ->
            var text1 = text
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                matcher.group(1)?.let {
                    if (it.indexOf("__API_ROOT__") >= 0) {
                        return@let
                    }
                    val src = it
                    val resolvedSrc = if (DataUriUtils.isDataUri(src)) {
                        src
                    } else {
                        NetworkUtils.getAbsoluteURL(chapter.getAbsoluteURL(), src)
                    }
                    val imageFile = BookHelp.getImage(book, resolvedSrc)
                    if (BookHelp.isImageFile(imageFile)) {
                        val normalizedDataDir = dataDir.replace('\\', '/')
                        val normalizedImagePath = imageFile.path.replace('\\', '/')
                        val imageUrl = "__API_ROOT__" +
                            normalizedImagePath.replace(normalizedDataDir, "/book-assets")
                        text1 = text1.replace(src, imageUrl + "\" data-error=\"" + src)
                    }
                }
            }
            data.append(text1).append("\n")
        }
        return data.toString()
    }

    suspend fun exploreBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("explore")) {
            return returnData.setErrorMsg("当前许可证未开启探索功能")
        }
        val bookSource = getBookSourceString(context)
        if (bookSource.isNullOrEmpty()) {
            return returnData.setErrorMsg("未配置书源")
        }
        var page: Int
        var ruleFindUrl: String
        if (context.request().method() == HttpMethod.POST) {
            ruleFindUrl = context.bodyAsJson.getString("ruleFindUrl") ?: ""
            page = context.bodyAsJson.getInteger("page", 1)
        } else {
            ruleFindUrl = context.queryParam("ruleFindUrl").firstOrNull() ?: ""
            page = context.queryParam("page").firstOrNull().toIntOr(1)
        }
        val userNameSpace = getUserNameSpace(context)
        /*
         * 探索（书海）失败时必须给人话。
         *
         * 原来直接调用，任何异常原样冒到 onHandlerError，用户看到的是
         *     java.lang.NullPointerException: null cannot be cast to non-null
         *     type io.legado.app.help.http.StrResponse
         * —— 既不知道是哪一步没成，也不知道该不该重试。
         */
        val result = try {
            WebBook(bookSource, false, userNameSpace = userNameSpace)
                .exploreBook(ruleFindUrl, page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn("探索失败 {} page={}：{}", ruleFindUrl, page, e.toString())
            /*
             * 界面上只给能读的结论，技术细节留在日志里。
             *
             * 原来把 e.message 拼进去了，结果用户看到的是
             *   这个书源的探索页没打开（null cannot be cast to non-null type
             *   io.legado.app.help.http.StrResponse）
             * —— 前半句有用，后半句是给开发看的。
             */
            return returnData.setErrorMsg(
                "这个书源的探索页没打开。可以换个分类重试，或者换一个书源"
            )
        }
        return returnData.setData(result)
    }

    suspend fun searchBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = policyFor(context)
        if (!policy.feature("search")) {
            return returnData.setErrorMsg("当前许可证未开启搜索功能")
        }
        val bookSource = getBookSourceString(context)
        if (bookSource.isNullOrEmpty()) {
            return returnData.setErrorMsg("未配置书源")
        }
        var key: String
        var page: Int
        if (context.request().method() == HttpMethod.POST) {
            key = context.bodyAsJson.getString("key") ?: ""
            page = context.bodyAsJson.getInteger("page", 1)
        } else {
            key = context.queryParam("key").firstOrNull() ?: ""
            page = context.queryParam("page").firstOrNull().toIntOr(1)
        }
        if (key.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入搜索关键字")
        }
        val userNameSpace = getUserNameSpace(context)
        val result = try {
            WebBook(bookSource, appConfig.debugLog, userNameSpace = userNameSpace)
                .searchBook(key, page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn("搜索失败 key={}：{}", key, e.toString())
            return returnData.setErrorMsg(
                "这个书源搜索失败。可以检查书源规则，或换一个书源重试"
            )
        }
        if (policy.maxSearchResults > 0 && result.size > policy.maxSearchResults) {
            return returnData.setData(result.take(policy.maxSearchResults))
        }
        return returnData.setData(result)
    }

    suspend fun searchBookMulti(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = policyFor(context)
        if (!policy.feature("search")) {
            return returnData.setErrorMsg("当前许可证未开启搜索功能")
        }
        var key: String
        var lastIndex = 0
        var searchSize = 0
        var bookSourceGroup: String
        var concurrentCount: Int
        if (context.request().method() == HttpMethod.POST) {
            key = context.bodyAsJson.getString("key", "")
            bookSourceGroup = context.bodyAsJson.getString("bookSourceGroup", "")
            lastIndex = context.bodyAsJson.getInteger("lastIndex", -1)
            searchSize = context.bodyAsJson.getInteger("searchSize", 20)
            concurrentCount = context.bodyAsJson.getInteger("concurrentCount", 36)
        } else {
            key = context.queryParam("key").firstOrNull() ?: ""
            bookSourceGroup = context.queryParam("bookSourceGroup").firstOrNull() ?: ""
            lastIndex = context.queryParam("lastIndex").firstOrNull().toIntOr(-1)
            searchSize = context.queryParam("searchSize").firstOrNull().toIntOr(20)
            concurrentCount = context.queryParam("concurrentCount").firstOrNull().toIntOr(36)
        }
        var userNameSpace = getUserNameSpace(context)
        val urlMap = BookSourceController(coroutineContext).getBookSourceMap(userNameSpace)
        if (urlMap.size <= 0) {
            return returnData.setErrorMsg("未配置书源")
        }
        if (key.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入搜索关键字")
        }
        var accurate = false
        if (key.startsWith("=", true)) {
            accurate = true
            key = key.replaceFirst("=", "")
        }
        if (key.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入搜索关键字")
        }
        if (lastIndex >= urlMap.size - 1) {
            return returnData.setErrorMsg("没有更多了")
        }
        searchSize = if (searchSize > 0) searchSize else 20
        concurrentCount = if (concurrentCount > 0) concurrentCount else 36
        if (policy.maxSearchResults > 0) searchSize = minOf(searchSize, policy.maxSearchResults)
        if (policy.searchConcurrency > 0) concurrentCount = minOf(concurrentCount, policy.searchConcurrency)
        logger.info("searchBookMulti from lastIndex: {} searchSize: {}", lastIndex, searchSize)
        var isEnd = false
        val requestJob = currentCoroutineContext()[Job]
        context.request().connection().closeHandler {
            logger.info("客户端已断开连接，停止 searchBookMulti")
            isEnd = true
            requestJob?.cancel()
        }
        var resultList = arrayListOf<SearchBook>()
        var resultMap = mutableMapOf<String, Int>()
        val book = Book()
        book.name = key
        var maxSize = urlMap.size
        val scannedTo = AtomicInteger(lastIndex)
        val bookSourceFile = resolveBookSourceFile(userNameSpace)
            ?: return returnData.setErrorMsg("没有可用的书源")
        limitConcurrent(
            concurrentCount, lastIndex + 1, urlMap.size,
            { index ->
                if (index > maxSize) {
                    arrayListOf<SearchBook>()
                } else {
                    scannedTo.accumulateAndGet(index, Math::max)
                    val bookSourceList = parseJsonStringList(
                        bookSourceFile, startIndex = index, endIndex = index,
                        filter = if (bookSourceGroup.isEmpty()) null else { it: ObjectNode ->
                            val group = it.get("bookSourceGroup")?.asText()
                            !group.isNullOrEmpty() && ("$group,").indexOf("$bookSourceGroup,") >= 0
                        }
                    )
                    if (bookSourceList == null || bookSourceList.isEmpty()) {
                        /*
                         * **这里原来是 `maxSize = index` —— 一个坏槽位会截断整次搜索。**
                         *
                         * 循环开头有 `if (index > maxSize) arrayListOf()`，
                         * 所以一旦某个下标解析不出书源（文件里那个位置坏了，
                         * 或者分组筛选不匹配），后面所有源都会被跳过。
                         *
                         * 实测：全源搜索（2885 个源、并发 64、不筛分组）
                         * 在 **180 / 2885** 处停住，`lastIndex` 冻结不再变，
                         * 而界面上只有「已用 N 秒」在涨 —— 用户看不出发生了什么。
                         *
                         * 现在的行为：**跳过这一个下标，继续扫后面的。**
                         * 代价是那个位置本来也解析不出东西，跳过等于没损失。
                         */
                        arrayListOf<SearchBook>()
                    } else {
                        searchBookWithSource(
                            bookSourceList.getString(0), book, accurate, userNameSpace
                        )
                    }
                }
            },
            { list, loopCount ->
                list.forEach {
                    (it as? Collection<*>)?.forEach { b ->
                        val searchBook = b as SearchBook
                        val bookKey = searchBook.name + "_" + searchBook.author
                        if (!resultMap.containsKey(bookKey)) {
                            resultList.add(searchBook)
                            resultMap[bookKey] = 1
                        }
                    }
                }
                logger.info("Loop: {} resultList.size: {}", loopCount, resultList.size)
                !(isEnd || loopCount >= concurrentLoopCount) && resultList.size < searchSize
            }
        )
        val limitedResults = if (searchSize > 0 && resultList.size > searchSize) resultList.take(searchSize) else resultList
        return returnData.setData(mapOf("lastIndex" to scannedTo.get(), "list" to limitedResults))
    }

    suspend fun searchBookMultiSSE(context: RoutingContext) {
        val returnData = ReturnData()
        val response = context.response().putHeader("Content-Type", "text/event-stream")
            .putHeader("Cache-Control", "no-cache").setChunked(true)
        if (!checkAuth(context)) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(
                    returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"), false
                ) + "\n\n"
            )
            return
        }
        val policy = policyFor(context)
        if (!policy.feature("search")) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("当前许可证未开启搜索功能"), false) + "\n\n")
            return
        }
        var key: String
        var lastIndex = 0
        var searchSize = 0
        var bookSourceGroup: String
        var concurrentCount: Int
        if (context.request().method() == HttpMethod.POST) {
            key = context.bodyAsJson.getString("key", "")
            bookSourceGroup = context.bodyAsJson.getString("bookSourceGroup", "")
            lastIndex = context.bodyAsJson.getInteger("lastIndex", -1)
            searchSize = context.bodyAsJson.getInteger("searchSize", 50)
            concurrentCount = context.bodyAsJson.getInteger("concurrentCount", 24)
        } else {
            key = context.queryParam("key").firstOrNull() ?: ""
            bookSourceGroup = context.queryParam("bookSourceGroup").firstOrNull() ?: ""
            lastIndex = context.queryParam("lastIndex").firstOrNull().toIntOr(-1)
            searchSize = context.queryParam("searchSize").firstOrNull().toIntOr(50)
            concurrentCount = context.queryParam("concurrentCount").firstOrNull().toIntOr(24)
        }
        var userNameSpace = getUserNameSpace(context)
        val urlMap = BookSourceController(coroutineContext).getBookSourceMap(userNameSpace)
        if (urlMap.size <= 0) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("未配置书源"), false) + "\n\n")
            return
        }
        if (key.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("请输入搜索关键字"), false) + "\n\n"
            )
            return
        }
        var accurate = false
        if (key.startsWith("=", true)) {
            accurate = true
            key = key.replaceFirst("=", "")
        }
        if (key.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("请输入搜索关键字"), false) + "\n\n"
            )
            return
        }
        if (lastIndex >= urlMap.size - 1) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("没有更多了"), false) + "\n\n")
            return
        }
        searchSize = if (searchSize > 0) searchSize else 50
        concurrentCount = if (concurrentCount > 0) concurrentCount else 24
        if (policy.maxSearchResults > 0) searchSize = minOf(searchSize, policy.maxSearchResults)
        if (policy.searchConcurrency > 0) concurrentCount = minOf(concurrentCount, policy.searchConcurrency)
        logger.info(
            "searchBookMulti from lastIndex: {} concurrentCount: {} searchSize: {}",
            lastIndex, concurrentCount, searchSize
        )
        var isEnd = false
        val requestJob = currentCoroutineContext()[Job]
        val stopRequested = AtomicBoolean(false)
        context.request().connection().closeHandler {
            logger.info("客户端已断开连接，停止 searchBookMultiSSE")
            isEnd = true
            stopRequested.set(true)
            requestJob?.cancel()
        }
        var resultList = arrayListOf<SearchBook>()
        /* 进度包节流用：上次写包的时间 */
        var lastProgressAt = 0L
        val book = Book()
        book.name = key
        var maxSize = urlMap.size
        val progressWatermark = ContiguousIndexWatermark(lastIndex)
        val bookSourceFile = resolveBookSourceFile(userNameSpace)
        if (bookSourceFile == null) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("没有可用的书源"), false) + "\n\n")
            return
        }
        /* 改成流式：每搜完一个书源就立刻 write 一条 SSE，不再攒成一批。
           原来按批交出（一批 concurrentCount 个要等最慢的那个，最多 8 轮），
           所以用户要空白等 20 秒才看到几十本书一起蹦出来。 */
        limitConcurrentStream(
            concurrentCount, lastIndex + 1, urlMap.size,
            { index ->
                if (isEnd || stopRequested.get() || index > maxSize) {
                    null
                } else {
                    val bookSourceList = parseJsonStringList(
                        bookSourceFile, startIndex = index, endIndex = index,
                        filter = if (bookSourceGroup.isEmpty()) null else { it: ObjectNode ->
                            val group = it.get("bookSourceGroup")?.asText()
                            !group.isNullOrEmpty() && ("$group,").indexOf("$bookSourceGroup,") >= 0
                        }
                    )
                    if (bookSourceList == null || bookSourceList.isEmpty()) {
                        /*
                         * **这里原来是 `maxSize = index` —— 一个坏槽位截断整次搜索。**
                         *
                         * 循环上面有 `if (shouldStop || index > maxSize) null`，
                         * 所以一旦某个下标解析不出书源（那个位置坏了，
                         * 或者指定了分组而这个位置不在分组里），
                         * **后面所有源都被跳过，SSE 直接发 end。**
                         *
                         * 实测（2885 个源、并发 64、不筛分组）：
                         *     lastIndex 涨到 **180** 就冻结
                         *     结果数停在 **85**
                         *     界面显示「已扫描 181/2885」，然后搜索结束
                         *     —— 用户以为搜完了，实际只扫了 6%
                         *
                         * 现在：跳过这一个下标，继续扫后面的。
                         */
                        emptyList<SearchBook>()
                    } else {
                        searchBookWithSource(
                            bookSourceList.getString(0), book, accurate, userNameSpace
                        )
                    }
                }
            }
        ) { index, item ->
            val incoming = arrayListOf<SearchBook>()
            (item as? Collection<*>)?.forEach { b -> incoming.add(b as SearchBook) }
            val remaining = (searchSize - resultList.size).coerceAtLeast(0)
            val fitsPage = incoming.size <= remaining
            val loopResult = if (incoming.size > remaining) ArrayList(incoming.subList(0, remaining)) else incoming
            resultList.addAll(loopResult)
            if (fitsPage) {
                progressWatermark.markCompleted(index)
            }
            if (resultList.size >= searchSize) {
                stopRequested.set(true)
            }
            val cursor = progressWatermark.value()
            /*
             * 只有「搜到东西」才写 chunk —— 空结果的源什么都不发。
             *
             * 后果：冷门词（几乎没结果）时，前端在第一次命中之前收不到任何包，
             * `lastIndex` 不前进，界面上的「已扫描 N/总数」一直是 0。
             * 实测搜一个查不到的词：**首块 7257ms**，用户盯着「正在搜索」7 秒。
             *
             * 这里加一个节流的进度包：每个源跑完都检查一次，但最多 400ms 写一条，
             * 避免 2885 个源写 2885 个包。`data` 是空数组，前端已经能正确处理
             * （只更新 lastIndex、不追加书）。
             */
            if (loopResult.isNotEmpty()) {
                response.write(
                    "data: " + jsonEncode(
                        mapOf("lastIndex" to cursor, "data" to loopResult), false
                    ) + "\n\n"
                )
                lastProgressAt = System.currentTimeMillis()
            } else {
                val now = System.currentTimeMillis()
                if (now - lastProgressAt >= 400) {
                    lastProgressAt = now
                    response.write(
                        "data: " + jsonEncode(
                            mapOf("lastIndex" to cursor, "data" to emptyList<SearchBook>()), false
                        ) + "\n\n"
                    )
                }
            }
        }
        val finalCursor = progressWatermark.value()
        response.write("event: end\n")
        response.end(
            "data: " + jsonEncode(
                mapOf("lastIndex" to finalCursor, "isEnd" to (finalCursor >= maxSize - 1)), false
            ) + "\n\n"
        )
    }

    suspend fun searchBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = policyFor(context)
        if (!policy.feature("changeSource")) {
            return returnData.setErrorMsg("当前许可证未开启换源功能")
        }
        var bookUrl: String
        val lastIndex = Ref.IntRef()
        val searchSize = Ref.IntRef()
        val bookSourceGroup = Ref.ObjectRef<String>()
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url") ?: ""
            lastIndex.element = context.bodyAsJson.getInteger("lastIndex", -1)
            searchSize.element = context.bodyAsJson.getInteger("searchSize", 5)
            bookSourceGroup.element = context.bodyAsJson.getString("bookSourceGroup", "")
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            lastIndex.element = context.queryParam("lastIndex").firstOrNull().toIntOr(-1)
            searchSize.element = context.queryParam("searchSize").firstOrNull().toIntOr(5)
            bookSourceGroup.element = context.queryParam("bookSourceGroup").firstOrNull() ?: ""
        }
        val userNameSpace = Ref.ObjectRef<String>()
        userNameSpace.element = getUserNameSpace(context)
        val urlMap = BookSourceController(coroutineContext).getBookSourceMap(userNameSpace.element)
        if (urlMap.size <= 0) {
            return returnData.setErrorMsg("未配置书源")
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        if (lastIndex.element >= urlMap.size - 1) {
            return returnData.setErrorMsg("没有更多了")
        }
        val book = Ref.ObjectRef<Book>()
        book.element = getShelfBookByURL(bookUrl, userNameSpace.element)
        if (book.element == null) {
            book.element = bookInfoCache.getAsString(bookUrl)?.toMap()?.toDataClass<Book>()
        }
        if (book.element == null) {
            return returnData.setErrorMsg("书籍信息错误")
        }
        logger.info("searchBookSource from lastIndex: {}", lastIndex.element)
        val isEnd = Ref.BooleanRef()
        val requestJob = currentCoroutineContext()[Job]
        context.request().connection().closeHandler {
            logger.info("客户端已断开连接，停止 searchBookSource")
            isEnd.element = true
            requestJob?.cancel()
        }
        searchSize.element = if (searchSize.element > 0) searchSize.element else 5
        if (policy.maxSearchResults > 0) {
            searchSize.element = minOf(searchSize.element, policy.maxSearchResults)
        }
        val resultList = Ref.ObjectRef<ArrayList<SearchBook>>()
        resultList.element = arrayListOf()
        val baseConcurrent = Math.max(searchSize.element * 2, 24)
        val concurrentCount = if (policy.searchConcurrency > 0) {
            minOf(baseConcurrent, policy.searchConcurrency)
        } else {
            baseConcurrent
        }
        val maxSize = Ref.IntRef()
        maxSize.element = urlMap.size
        val bookSourceFile = Ref.ObjectRef<File>()
        bookSourceFile.element = resolveBookSourceFile(userNameSpace.element)
            ?: getStorageFile("data", "default", "bookSource")
        limitConcurrent(
            concurrentCount, lastIndex.element + 1, urlMap.size,
            { index ->
                if (index > maxSize.element) {
                    arrayListOf<SearchBook>()
                } else {
                    lastIndex.element = max(lastIndex.element, index)
                    val bookSourceList = parseJsonStringList(
                        bookSourceFile.element!!, startIndex = index, endIndex = index,
                        filter = if (bookSourceGroup.element!!.isEmpty()) null else { it: ObjectNode ->
                            val group = it.get("bookSourceGroup")?.asText()
                            !group.isNullOrEmpty() &&
                                    ("$group,").indexOf(bookSourceGroup.element + ",") >= 0
                        }
                    )
                    if (bookSourceList == null || bookSourceList.isEmpty()) {
                        /*
                         * **和 searchBookMulti 那两处同一个 bug。**
                         *
                         * 上面有 `if (index > maxSize.element) arrayListOf()`，
                         * 所以 `maxSize.element = index` 会让后面所有源被静默跳过。
                         *
                         * 这是「换源」路径（searchBookSource / searchBookSourceSSE）：
                         * **一个解析不出的槽位会让换源少掉后面全部候选源。**
                         * 用户看到的是「只有 14 个源」，而实际可能有几十个。
                         *
                         * 改成跳过这一个下标。
                         */
                        arrayListOf<SearchBook>()
                    } else {
                        searchBookWithSource(
                            bookSourceList.getString(0), book.element!!, false, userNameSpace.element,
                            sameBook = true
                        )
                    }
                }
            },
            { list, loopCount ->
                list.forEach { it ->
                    val collection = it as? Collection<*>
                    collection?.let { c ->
                        @Suppress("UNCHECKED_CAST")
                        resultList.element.addAll(c as Collection<SearchBook>)
                    }
                }
                if (isEnd.element || loopCount >= concurrentLoopCount) {
                    false
                } else {
                    resultList.element.size < searchSize.element
                }
            }
        )
        saveBookSources(book.element!!, resultList.element, userNameSpace.element)
        return returnData.setData(mapOf("lastIndex" to lastIndex.element, "list" to resultList.element))
    }

    suspend fun searchBookSourceSSE(context: RoutingContext) {
        val returnData = ReturnData()
        val response = context.response().putHeader("Content-Type", "text/event-stream")
            .putHeader("Cache-Control", "no-cache").setChunked(true)
        if (!checkAuth(context)) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(
                    returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"), false
                ) + "\n\n"
            )
            return
        }
        val policy = policyFor(context)
        if (!policy.feature("changeSource")) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("当前许可证未开启换源功能"), false) + "\n\n")
            return
        }
        var bookUrl: String
        val lastIndex = Ref.IntRef()
        val searchSize = Ref.IntRef()
        val bookSourceGroup = Ref.ObjectRef<String>()
        var refresh = 0
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url") ?: ""
            lastIndex.element = context.bodyAsJson.getInteger("lastIndex", -1)
            searchSize.element = context.bodyAsJson.getInteger("searchSize", 30)
            bookSourceGroup.element = context.bodyAsJson.getString("bookSourceGroup", "")
            refresh = context.bodyAsJson.getInteger("refresh", 0)
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            lastIndex.element = context.queryParam("lastIndex").firstOrNull().toIntOr(-1)
            searchSize.element = context.queryParam("searchSize").firstOrNull().toIntOr(30)
            bookSourceGroup.element = context.queryParam("bookSourceGroup").firstOrNull() ?: ""
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
        }
        val userNameSpace = Ref.ObjectRef<String>()
        userNameSpace.element = getUserNameSpace(context)
        val urlMap = BookSourceController(coroutineContext).getBookSourceMap(userNameSpace.element)
        if (urlMap.size <= 0) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("未配置书源"), false) + "\n\n")
            return
        }
        if (bookUrl.isEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("请输入书籍链接"), false) + "\n\n"
            )
            return
        }
        val book = Ref.ObjectRef<Book>()
        book.element = getShelfBookByURL(bookUrl, userNameSpace.element)
        if (book.element == null) {
            book.element = bookInfoCache.getAsString(bookUrl)?.toMap()?.toDataClass<Book>()
        }
        if (book.element == null) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("书籍信息错误"), false) + "\n\n"
            )
            return
        }
        if (lastIndex.element >= urlMap.size - 1) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(
                    returnData.setData(mapOf("lastIndex" to lastIndex.element))
                        .setErrorMsg("没有更多了"), false
                ) + "\n\n"
            )
            return
        }
        searchSize.element = if (searchSize.element > 0) searchSize.element else 30
        if (policy.maxSearchResults > 0) {
            searchSize.element = minOf(searchSize.element, policy.maxSearchResults)
        }
        val resultList = Ref.ObjectRef<ArrayList<SearchBook>>()
        resultList.element = arrayListOf()
        val baseConcurrent = Math.max(searchSize.element * 2, 24)
        val concurrentCount = if (policy.searchConcurrency > 0) {
            minOf(baseConcurrent, policy.searchConcurrency)
        } else {
            baseConcurrent
        }
        logger.info(
            "searchBookMulti from lastIndex: {} concurrentCount: {} searchSize: {}",
            lastIndex.element, concurrentCount, searchSize.element
        )
        val isEnd = Ref.BooleanRef()
        val requestJob = currentCoroutineContext()[Job]
        context.request().connection().closeHandler {
            logger.info("客户端已断开连接，停止 searchBookSourceSSE")
            isEnd.element = true
            requestJob?.cancel()
        }
        val bookSourceFile = Ref.ObjectRef<File>()
        bookSourceFile.element = resolveBookSourceFile(userNameSpace.element)
            ?: getStorageFile("data", "default", "bookSource")
        val maxSize = Ref.IntRef()
        maxSize.element = urlMap.size
        val progressWatermark = ContiguousIndexWatermark(lastIndex.element)
        limitConcurrent(
            concurrentCount, lastIndex.element + 1, urlMap.size,
            { index ->
                if (index > maxSize.element) {
                    arrayListOf<SearchBook>()
                } else {
                    lastIndex.element = max(lastIndex.element, index)
                    val bookSourceList = parseJsonStringList(
                        bookSourceFile.element!!, startIndex = index, endIndex = index,
                        filter = if (bookSourceGroup.element!!.isEmpty()) null else { it: ObjectNode ->
                            val group = it.get("bookSourceGroup")?.asText()
                            !group.isNullOrEmpty() &&
                                    ("$group,").indexOf(bookSourceGroup.element + ",") >= 0
                        }
                    )
                    if (bookSourceList == null || bookSourceList.isEmpty()) {
                        /*
                         * **和 searchBookMulti 那两处同一个 bug。**
                         *
                         * 上面有 `if (index > maxSize.element) arrayListOf()`，
                         * 所以 `maxSize.element = index` 会让后面所有源被静默跳过。
                         *
                         * 这是「换源」路径（searchBookSource / searchBookSourceSSE）：
                         * **一个解析不出的槽位会让换源少掉后面全部候选源。**
                         * 用户看到的是「只有 14 个源」，而实际可能有几十个。
                         *
                         * 改成跳过这一个下标。
                         */
                        progressWatermark.markCompleted(index)
                        arrayListOf<SearchBook>()
                    } else {
                        var completed = false
                        try {
                            searchBookWithSource(
                                bookSourceList.getString(0), book.element!!, false, userNameSpace.element,
                                sameBook = true
                            ).also { completed = true }
                        } finally {
                            if (completed) progressWatermark.markCompleted(index)
                        }
                    }
                }
            },
            { list, loopCount ->
                val incoming = arrayListOf<SearchBook>()
                list.forEach { it ->
                    (it as? Collection<*>)?.let { c ->
                        @Suppress("UNCHECKED_CAST")
                        incoming.addAll(c as Collection<SearchBook>)
                    }
                }
                val remaining = (searchSize.element - resultList.element.size).coerceAtLeast(0)
                val loopResult = if (incoming.size > remaining) ArrayList(incoming.subList(0, remaining)) else incoming
                resultList.element.addAll(loopResult)
                val cursor = progressWatermark.value()
                response.write(
                    "data: " + jsonEncode(
                        mapOf("lastIndex" to cursor, "data" to loopResult), false
                    ) + "\n\n"
                )
                logger.info("Loop: {} resultList.size: {}", loopCount, resultList.element.size)
                if (isEnd.element || loopCount >= concurrentLoopCount) {
                    false
                } else {
                    resultList.element.size < searchSize.element
                }
            }
        )
        saveBookSources(book.element!!, resultList.element, userNameSpace.element)
        val finalCursor = progressWatermark.value()
        response.write("event: end\n")
        response.end(
            "data: " + jsonEncode(
                mapOf(
                    "lastIndex" to finalCursor,
                    "isEnd" to (finalCursor >= maxSize.element - 1)
                ), false
            ) + "\n\n"
        )
    }

    suspend fun searchBookWithSource(
        bookSourceString: String,
        book: Book,
        accurate: Boolean = true,
        userNameSpace: String = "default",
        sameBook: Boolean = false
    ): ArrayList<SearchBook> {
        var resultList = arrayListOf<SearchBook>()
        var bookSource = BookSource.fromJson(bookSourceString).getOrNull()
        if (bookSource == null) {
            return resultList
        }
        /* 用户明确停用的书源不得参与聚合搜索、单源检测或换源检索。 */
        if (!bookSource.enabled) {
            return resultList
        }
        if (isInvalidBookSource(bookSource, userNameSpace)) {
            return resultList
        }
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                val result = WebBook(bookSource, false, userNameSpace = userNameSpace)
                    .searchBook(book.name, 1)
                val end = System.currentTimeMillis()
                if (result.isNotEmpty()) {
                    for (_book in result) {
                        if (!isUsableCandidateUrl(_book.bookUrl)) continue
                        if (sameBook) {
                            if (isSameBookCandidate(_book, book)) {
                                _book.time = end - start
                                resultList.add(_book)
                            }
                            continue
                        }
                        if (accurate && _book.name == book.name) {
                            if (book.author.isEmpty() || _book.author == book.author) {
                                _book.time = end - start
                                resultList.add(_book)
                                continue
                            }
                        }
                        if (!accurate && (_book.name.contains(book.name, true) ||
                                _book.author.contains(book.name, true))
                        ) {
                            _book.time = end - start
                            resultList.add(_book)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                /*
                 * 这里必须接 Throwable，不能只接 Exception。
                 *
                 * 书源能跑 JS（见 SafeScriptEngine），一段写坏的规则可以抛
                 * StackOverflowError / OutOfMemoryError / 各种 LinkageError ——
                 * 那些都是 Error，`catch (e: Exception)` 一律漏掉，
                 * 冒到协程作用域就把**整批搜索**取消。
                 *
                 * 单个源坏掉只该影响它自己。CancellationException 要原样抛回去，
                 * 那是正常的取消信号。
                 */
                val info: MutableMap<String, Any> = mutableMapOf(
                    "sourceUrl" to (bookSource.bookSourceUrl ?: ""),
                    "time" to System.currentTimeMillis(),
                    "error" to e.toString()
                )
                addInvalidBookSource(bookSource.bookSourceUrl ?: "", info, userNameSpace)
                logger.warn("书源搜索失败 {}：{}", bookSource.bookSourceUrl, e.toString())
            }
        }
        return resultList
    }

    private fun normalizeMatchText(value: String?): String =
        (value ?: "").replace(Regex("[\\s\\u3000]+"), "").trim()

    private fun isUsableCandidateUrl(url: String?): Boolean {
        val value = url?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (value.contains("org.mozilla.javascript.", true) ||
            value.contains("NativeJavaObject", true)
        ) {
            return false
        }
        return true
    }

    private fun isSameBookCandidate(candidate: SearchBook, target: Book): Boolean {
        if (!isUsableCandidateUrl(candidate.bookUrl)) return false
        val targetName = normalizeMatchText(target.name)
        val candidateName = normalizeMatchText(candidate.name)
        if (targetName.isNotEmpty() && candidateName != targetName) return false
        val targetAuthor = normalizeMatchText(target.author)
        if (targetAuthor.isNotEmpty()) {
            val candidateAuthor = normalizeMatchText(candidate.author)
            if (candidateAuthor.isEmpty()) return false
            if (!candidateAuthor.contains(targetAuthor, true) &&
                !targetAuthor.contains(candidateAuthor, true)
            ) {
                return false
            }
        }
        return true
    }

    suspend fun getAvailableBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = policyFor(context)
        if (!policy.feature("changeSource")) {
            return returnData.setErrorMsg("当前许可证未开启换源功能")
        }
        var bookUrl: String
        var refresh = 0
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url") ?: ""
            refresh = context.bodyAsJson.getInteger("refresh", 0)
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        var userNameSpace = getUserNameSpace(context)
        var book = getShelfBookByURL(bookUrl, userNameSpace)
        if (book == null) {
            book = bookInfoCache.getAsString(bookUrl)?.toMap()?.toDataClass<Book>()
        }
        if (book == null) {
            return returnData.setErrorMsg("书籍信息错误")
        }
        val cachedSourceList = asJsonArray(
            getUserStorage(
                userNameSpace,
                SafePathSegment.forBook(book.name, book.author),
                "bookSource"
            )
        )
        var bookSourceList = cachedSourceList?.let { sourceArray ->
            val validList = JsonArray()
            for (i in 0 until sourceArray.size()) {
                val item = sourceArray.getJsonObject(i)
                val candidate = item.mapTo(SearchBook::class.java)
                if (isSameBookCandidate(candidate, book)) {
                    validList.add(item.map)
                }
            }
            validList
        }
        if (bookSourceList != null && bookSourceList.size() > 0) {
            if (refresh <= 0) {
                return returnData.setData(bookSourceList.getList())
            }
            var resultList = arrayListOf<SearchBook>()
            val baseConcurrent = 16
            val concurrentCount = if (policy.searchConcurrency > 0) {
                minOf(baseConcurrent, policy.searchConcurrency)
            } else {
                baseConcurrent
            }
            limitConcurrent(
                concurrentCount, 0, bookSourceList.size(),
                { index ->
                    val searchBook = bookSourceList.getJsonObject(index)
                        .mapTo(SearchBook::class.java)
                    if (searchBook.origin.equals("loc_book")) {
                        arrayListOf(searchBook)
                    } else {
                        val bookSource =
                            getBookSourceStringBySourceURLOpt(searchBook.origin, userNameSpace)
                        if (bookSource != null) {
                            searchBookWithSource(
                                bookSource, book, userNameSpace = userNameSpace,
                                sameBook = true
                            )
                        } else {
                            arrayListOf<SearchBook>()
                        }
                    }
                },
                { list, _ ->
                    list.forEach { it ->
                        val collection = it as? Collection<*>
                        collection?.let { c ->
                            @Suppress("UNCHECKED_CAST")
                            resultList.addAll(c as Collection<SearchBook>)
                        }
                    }
                    true
                }
            )
            saveBookSources(book, resultList, userNameSpace, true)
            return returnData.setData(resultList)
        }
        return returnData.setData(arrayListOf<SearchBook>())
    }

    suspend fun getBookshelf(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var refresh = 0
        if (context.request().method() == HttpMethod.POST) {
            refresh = context.bodyAsJson.getInteger("refresh", 0)
        } else {
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
        }
        val bookList = getBookShelfBooks(refresh > 0, getUserNameSpace(context), policyFor(context))
        return returnData.setData(bookList)
    }

    suspend fun getShelfBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var url: String
        if (context.request().method() == HttpMethod.POST) {
            url = context.bodyAsJson.getString("url") ?: ""
        } else {
            url = context.queryParam("url").firstOrNull() ?: ""
        }
        if (url.isNullOrEmpty()) {
            return returnData.setErrorMsg("书源链接不能为空")
        }
        val book = getShelfBookByURL(url, getUserNameSpace(context))
        if (book == null) {
            return returnData.setErrorMsg("书籍不存在")
        }
        return returnData.setData(book)
    }

    suspend fun saveBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var book = context.bodyAsJson.mapTo(Book::class.java)
        val policy = policyFor(context)
        if (book.isLocalBook() && !policy.feature("localBook")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍功能")
        }
        if (book.type == 1 && !policy.feature("formatAudio")) {
            return returnData.setErrorMsg("当前许可证未开启音频书籍功能")
        }
        if (book.type == 4 && !policy.feature("formatVideo")) {
            return returnData.setErrorMsg("当前许可证未开启视频书籍功能")
        }
        val userNameSpace = getUserNameSpace(context)
        if (!book.isLocalBook()) {
            val bookSource = getBookSourceStringBySourceURLOpt(book.origin, userNameSpace)
            if (bookSource == null) {
                return returnData.setErrorMsg("书源信息错误")
            }
            if (book.tocUrl.isNullOrEmpty()) {
                book = WebBook(bookSource, appConfig.debugLog, userNameSpace = userNameSpace)
                    .getBookInfo(book)
                book = mergeBookCacheInfo(book)
            }
            saveBookCover(book, userNameSpace, bookSource, policy)
        } else {
            saveLocalBookCover(book, userNameSpace, policy)
        }
        val result = saveBookToShelf(book, userNameSpace, context)
        if (result.second != null) {
            return returnData.setErrorMsg(result.second ?: "")
        }
        return returnData.setData(result.first)
    }

    fun saveBookToShelf(_book: Book, userNameSpace: String, context: RoutingContext): Pair<Book, String?> {
        var book = _book
        if (book.origin.isNullOrEmpty()) {
            return Pair(book, "未找到书源信息")
        }
        if (book.bookUrl.isNullOrEmpty()) {
            return Pair(book, "书籍链接不能为空")
        }
        var bookshelf: JsonArray? = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
        if (bookshelf == null) {
            bookshelf = JsonArray()
        }
        var existIndex = -1
        for (i in 0 until bookshelf.size()) {
            val name = bookshelf.getJsonObject(i).getString("name", "")
            val author = bookshelf.getJsonObject(i).getString("author", "")
            if (name.equals(book.name) && author.equals(book.author)) {
                existIndex = i
                break
            }
        }
        if (existIndex < 0) {
            val userInfo = context.get<User>("userInfo")
            val policy = policyFor(context)
            val bookLimit = LicenseService.effectiveLimit(userInfo?.book_limit ?: 0, policy.userBookLimit)
            if (bookLimit > 0 && bookshelf.size() >= bookLimit) {
                return Pair(book, "你已达到书籍数上限 $bookLimit，请联系管理员")
            }
        }
        if (book.isLocalBook()) {
            book.setRootDir(getWorkDir())
            book.setUserNameSpace(userNameSpace)
            if (book.bookUrl.startsWith("/assets/") || book.bookUrl.startsWith("assets/")) {
                /*
                 * 同样不能只信任 bookUrl 的前缀。这里原来既不校验命名空间、
                 * 也不解析 `..`，后果比 deleteFile 更重：下面会
                 * `copyRecursively` 把目标文件复制进自己的本地书（＝读），
                 * 再 `deleteRecursively` 把它删掉（＝删）。
                 * 实测确认可以用 bookUrl = /assets/别人/../自己/x 读到别人的文件。
                 */
                val assetsRoot = File(getWorkDir("storage", "assets", userNameSpace))
                val rel = book.bookUrl
                    .removePrefix("/assets/" + userNameSpace + "/")
                    .let { if (it == book.bookUrl) book.bookUrl.removePrefix("/assets/") else it }
                    .let { if (it.startsWith(userNameSpace + "/")) it.removePrefix(userNameSpace + "/") else it }
                val tempFile = resolveUnder(assetsRoot, rel)
                if (tempFile == null || !tempFile.exists()) {
                    return Pair(book, "上传书籍不存在")
                }
                val bookStorageSegment = SafePathSegment.forBook(book.name, book.author)
                val relativeLocalFilePath = Paths.get(
                    "storage", "data", userNameSpace,
                    bookStorageSegment, tempFile.name
                ).toString()
                val relativeLocalFileUrl = "storage/data/$userNameSpace/$bookStorageSegment/${tempFile.name}"
                val localFilePath = getWorkDir(relativeLocalFilePath)
                logger.info("localFilePath: {}", localFilePath)
                var localFile = File(localFilePath)
                localFile.deleteRecursively()
                if (!localFile.parentFile.exists()) {
                    localFile.parentFile.mkdirs()
                }
                if (!tempFile.copyRecursively(localFile)) {
                    return Pair(book, "导入本地书籍失败")
                }
                tempFile.deleteRecursively()
                book.bookUrl = relativeLocalFileUrl
                book.originName = relativeLocalFilePath
                if (book.isEpub()) {
                    if (!extractEpub(book)) {
                        return Pair(book, "导入本地Epub书籍失败")
                    }
                } else if (book.isCbz()) {
                    if (!extractCbz(book)) {
                        return Pair(book, "导入本地CBZ书籍失败")
                    }
                } else if (book.isPdf()) {
                    if (!convertPdfToImage(book)) {
                        return Pair(book, "本地PDF书籍转换失败")
                    }
                }
            } else if (book.bookUrl.indexOf("localStore") >= 0) {
                /*
                 * getWorkDir(book.bookUrl) 有个陷阱：bookUrl 是绝对路径时，
                 * Paths.get(基目录, 绝对路径) 会**整个丢掉基目录**，直接用绝对路径。
                 * 所以只要 bookUrl 里含 "localStore" 就能指到 storage 之外去做
                 * exists() 探测（存在性泄露）。这里把范围限死在 storage/localStore。
                 */
                val root = File(getWorkDir("storage", "localStore"))
                val rel = book.bookUrl.substringAfter("localStore/", "")
                val tempFile = if (rel.isEmpty()) null else resolveUnder(root, rel)
                if (tempFile == null || !tempFile.exists()) {
                    return Pair(book, "本地书仓书籍不存在")
                }
                val relativeLocalFileUrl =
                    "storage/data/$userNameSpace/${SafePathSegment.forBook(book.name, book.author)}/${tempFile.name}"
                book.bookUrl = relativeLocalFileUrl
                if (book.isEpub()) {
                    if (!extractEpub(book)) {
                        return Pair(book, "导入本地Epub书籍失败")
                    }
                } else if (book.isCbz()) {
                    if (!extractCbz(book)) {
                        return Pair(book, "导入本地CBZ书籍失败")
                    }
                } else if (book.isPdf()) {
                    if (!convertPdfToImage(book)) {
                        return Pair(book, "本地PDF书籍转换失败")
                    }
                }
            } else if (book.bookUrl.indexOf("webdav") >= 0) {
                /* 同上：限死在「当前用户自己的 webdav 目录」内。 */
                val root = File(getWorkDir("storage", "data", userNameSpace, "webdav"))
                val rel = book.bookUrl.substringAfter("webdav/", "")
                val tempFile = if (rel.isEmpty()) null else resolveUnder(root, rel)
                if (tempFile == null || !tempFile.exists()) {
                    return Pair(book, "webdav书仓书籍不存在")
                }
                val relativeLocalFileUrl =
                    "storage/data/$userNameSpace/${SafePathSegment.forBook(book.name, book.author)}/${tempFile.name}"
                book.bookUrl = relativeLocalFileUrl
                if (book.isEpub()) {
                    if (!extractEpub(book)) {
                        return Pair(book, "导入本地Epub书籍失败")
                    }
                } else if (book.isCbz()) {
                    if (!extractCbz(book)) {
                        return Pair(book, "导入本地CBZ书籍失败")
                    }
                } else if (book.isPdf()) {
                    if (!convertPdfToImage(book)) {
                        return Pair(book, "本地PDF书籍转换失败")
                    }
                }
            }
            if (!book.hasSafeLocalBookLocation()) {
                return Pair(book, "本地书籍路径不合法")
            }
        }
        book.isInShelf = true
        if (existIndex >= 0) {
            var bookList = bookshelf.getList()
            var existBook = bookshelf.getJsonObject(existIndex).mapTo(Book::class.java)
            val tocChanged = book.isLocalBook() && existBook.tocUrl != book.tocUrl
            if (tocChanged) {
                invalidateLocalBookChapterCache(existBook, userNameSpace)
            }
            book.durChapterIndex = existBook.durChapterIndex
            book.durChapterTitle = existBook.durChapterTitle
            book.durChapterTime = existBook.durChapterTime
            book.durChapterPos = existBook.durChapterPos
            book.durVolumeIndex = existBook.durVolumeIndex
            book.chapterInVolumeIndex = existBook.chapterInVolumeIndex
            if (book.readConfig == null) {
                book.readConfig = existBook.readConfig
            }
            val oldCover = existBook.getDisplayCover()?.trim()
            if (isLocalCoverPath(oldCover) && !oldCover.equals(book.getDisplayCover()?.trim())) {
                val cachePath = getWorkDir("storage", oldCover!!)
                FileUtils.deleteFile(cachePath)
            }
            bookList.set(existIndex, JsonObject.mapFrom(book))
            bookshelf = JsonArray(bookList)
        } else {
            bookshelf.add(JsonObject.mapFrom(book))
        }
        val sourceList = listOf(book.toSearchBook())
        saveBookSources(book, sourceList, userNameSpace)
        saveUserStorage(userNameSpace, "bookshelf", bookshelf)
        return Pair(book, null)
    }

    private fun invalidateLocalBookChapterCache(book: Book, userNameSpace: String) {
        try {
            val md5 = MD5Utils.md5Encode(book.bookUrl).toString()
            val cacheFile = getStorageFile(
                "data",
                userNameSpace,
                SafePathSegment.forBook(book.name, book.author),
                md5
            )
            cacheFile.delete()
            File(cacheFile.parentFile, "${cacheFile.name}.backup.json").delete()
        } catch (_: Exception) {
        }
        try {
            book.setRootDir(getWorkDir())
            book.setUserNameSpace(userNameSpace)
            BookHelp.clearContentCache(book)
        } catch (_: Exception) {
        }
    }

    private suspend fun saveLocalBookCover(
        book: Book,
        userNameSpace: String,
        policy: LicensePayload
    ) {
        val coverUrl = book.getDisplayCover()?.trim()
        if (coverUrl.isNullOrEmpty() || isLocalCoverPath(coverUrl)) return
        val md5Encode = MD5Utils.md5Encode(coverUrl).toString()
        val cacheDir = File(getWorkDir("storage", "assets", userNameSpace, "covers"))
        val cachedFile = findCachedImage(
            cacheDir,
            md5Encode,
            BookHelp.getImageSuffix(coverUrl),
            getFileExt(coverUrl, "jpg")
        )
        if (cachedFile != null) {
            book.coverUrl = "/assets/$userNameSpace/covers/${cachedFile.name}"
            return
        }
        val bytes = fetchCoverBytes(coverUrl, book, null) ?: return
        val actualExt = BookHelp.imageExtension(bytes, BookHelp.getImageSuffix(coverUrl))
        val targetFile = File(cacheDir, "$md5Encode.$actualExt")
        StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    policy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    bytes.size.toLong(),
                    listOf(targetFile)
                )
            ) {
                logger.warn("存储空间不足，跳过本地书封面缓存 {}", targetFile)
                return@withUserLock
            }
            if (!targetFile.parentFile.exists() &&
                !targetFile.parentFile.mkdirs() &&
                !targetFile.parentFile.exists()
            ) return@withUserLock
            targetFile.writeBytes(bytes)
            book.coverUrl = "/assets/$userNameSpace/covers/${targetFile.name}"
        }
    }

    private fun persistUserImageWithinQuota(
        policy: LicensePayload,
        storageRoot: File,
        userNameSpace: String,
        targetFile: File,
        bytes: ByteArray
    ): Boolean = StorageQuotaPolicy.withUserLock(userNameSpace) {
        if (
            StorageQuotaPolicy.exceedsUserStorage(
                policy,
                storageRoot,
                userNameSpace,
                bytes.size.toLong(),
                listOf(targetFile)
            )
        ) {
            logger.warn("存储空间不足，跳过正文图片缓存 {}", targetFile)
            return@withUserLock false
        }
        if (
            !targetFile.parentFile.exists() &&
            !targetFile.parentFile.mkdirs() &&
            !targetFile.parentFile.exists()
        ) {
            return@withUserLock false
        }
        targetFile.writeBytes(bytes)
        true
    }

    suspend fun saveBookCover(book: Book, userNameSpace: String, bookSource: String? = null) {
        saveBookCover(book, userNameSpace, bookSource, LicenseService.policy())
    }

    private suspend fun saveBookCover(
        book: Book,
        userNameSpace: String,
        bookSource: String?,
        policy: LicensePayload
    ) {
        val coverUrl = book.getDisplayCover()?.trim()
        if (coverUrl.isNullOrEmpty() || isLocalCoverPath(coverUrl)) return
        val resolvedSource = bookSource ?: getBookSourceStringBySourceURLOpt(book.origin, userNameSpace)
        val md5Encode = MD5Utils.md5Encode(coverUrl).toString()
        val cacheDir = File(getWorkDir("storage", "assets", userNameSpace, "covers"))
        val cachedFile = findCachedImage(
            cacheDir,
            md5Encode,
            BookHelp.getImageSuffix(coverUrl),
            getFileExt(coverUrl, "jpg")
        )
        if (cachedFile != null) {
            book.coverUrl = "/assets/$userNameSpace/covers/${cachedFile.name}"
            return
        }
        val bytes = fetchCoverBytes(coverUrl, book, resolvedSource) ?: return
        val actualExt = BookHelp.imageExtension(bytes, BookHelp.getImageSuffix(coverUrl))
        val targetFile = File(cacheDir, "$md5Encode.$actualExt")
        StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    policy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    bytes.size.toLong(),
                    listOf(targetFile)
                )
            ) {
                logger.warn("存储空间不足，跳过书源封面缓存 {}", targetFile)
                return@withUserLock
            }
            if (!targetFile.parentFile.exists() &&
                !targetFile.parentFile.mkdirs() &&
                !targetFile.parentFile.exists()
            ) return@withUserLock
            targetFile.writeBytes(bytes)
            book.coverUrl = "/assets/$userNameSpace/covers/${targetFile.name}"
        }
    }

    suspend fun setBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("changeSource")) {
            return returnData.setErrorMsg("当前许可证未开启换源功能")
        }
        var bookUrl: String
        var newBookUrl: String
        var bookSourceUrl: String
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("bookUrl") ?: ""
            newBookUrl = context.bodyAsJson.getString("newUrl") ?: ""
            bookSourceUrl = context.bodyAsJson.getString("bookSourceUrl") ?: ""
        } else {
            bookUrl = context.queryParam("bookUrl").firstOrNull() ?: ""
            newBookUrl = context.queryParam("newUrl").firstOrNull() ?: ""
            bookSourceUrl = context.queryParam("bookSourceUrl").firstOrNull() ?: ""
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("书籍链接不能为空")
        }
        if (newBookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("新源书籍链接不能为空")
        }
        if (bookSourceUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("书源链接不能为空")
        }
        var userNameSpace = getUserNameSpace(context)
        var book = getShelfBookByURL(bookUrl, userNameSpace)
        if (book == null) {
            return returnData.setErrorMsg("书籍信息错误")
        }
        var bookSourceString = getBookSourceStringBySourceURLOpt(bookSourceUrl, userNameSpace)
        var searchBook: Book? = null
        /*
         * 候选项可能携带只在搜索阶段得到的规则变量（例如书旗的 bid）。
         * 即使书源本身存在，也必须优先复用与目标链接精确匹配的候选项；
         * 否则重新请求详情时没有这些变量，目录链接会被拼成空参数。
         */
        val localBookSourceList = asJsonArray(
            getUserStorage(
                userNameSpace,
                SafePathSegment.forBook(book.name, book.author),
                "bookSource"
            )
        )
        if (localBookSourceList != null) {
            for (i in 0 until localBookSourceList.size()) {
                val candidate = localBookSourceList.getJsonObject(i)
                    .mapTo(SearchBook::class.java)
                val candidateOrigin = candidate.origin.trim()
                if (candidate.bookUrl.trim() == newBookUrl.trim() &&
                    (candidateOrigin.isEmpty() || candidateOrigin == bookSourceUrl.trim())
                ) {
                    searchBook = candidate.toBook()
                    break
                }
            }
        }
        if (searchBook == null && bookSourceString.isNullOrEmpty()) {
            return returnData.setErrorMsg("书源信息错误")
        }
        var newBookInfo = if (searchBook != null) {
            searchBook
        } else {
            if (bookSourceString.isNullOrEmpty()) {
                return returnData.setErrorMsg("书源信息错误")
            }
            WebBook(bookSourceString, appConfig.debugLog, userNameSpace = userNameSpace)
                .getBookInfo(newBookUrl)
        }
        editShelfBook(book, userNameSpace) { existBook ->
            existBook.origin = newBookInfo.origin
            existBook.originName = newBookInfo.originName
            existBook.bookUrl = newBookInfo.bookUrl
            existBook.tocUrl = newBookInfo.tocUrl
            /*
             * 搜索候选中的 variable 属于当前来源，例如书旗用 bid 生成目录地址。
             * 换源时必须整体替换旧来源变量，避免丢掉新变量或把旧变量带到新源。
             */
            existBook.variable = newBookInfo.variable
            existBook.isInShelf = true
            if (existBook.coverUrl.isNullOrEmpty() && !newBookInfo.coverUrl.isNullOrEmpty()) {
                existBook.coverUrl = newBookInfo.coverUrl
            }
            logger.info("setBookSource: {}", existBook)
            newBookInfo = existBook
            existBook
        }
        /*
         * 换源之后必须把目录刷一遍，否则书架的 bookUrl 已经指向新源、
         * 目录却还是旧源的 —— 阅读进度（durChapterIndex）就会指到错的章节上。
         *
         * 原来这里是**空 catch**：刷新失败也照样返回成功，用户看到「换源成功」，
         * 打开却是错的章，且没有任何提示。
         */
        try {
            getLocalChapterList(newBookInfo, bookSourceString ?: "", true, userNameSpace)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn("换源后刷新目录失败 {}：{}", bookSourceUrl, e.toString())
            return returnData.setErrorMsg(
                "已切换到新书源，但目录没取回来（" + (e.message ?: e.toString()) + "）。" +
                    "可以重试一次，或换一个书源"
            )
        }
        /*
         * 缓存候选项的 SearchBook 通常只有 bookUrl，没有 tocUrl；上面的 getLocalChapterList
         * 会通过 WebBook.getBookInfo 补出 tocUrl 和 variable，但 saveShelfBookLatestChapter
         * 只回写最新章节/总数。不把补出来的字段写回书架，下一次打开又要重复抓详情，且书架
         * 上的 tocUrl 为空。
         */
        editShelfBook(newBookInfo, userNameSpace) { existBook ->
            existBook.tocUrl = newBookInfo.tocUrl
            existBook.variable = newBookInfo.variable
            if (existBook.coverUrl.isNullOrEmpty() && !newBookInfo.coverUrl.isNullOrEmpty()) {
                existBook.coverUrl = newBookInfo.coverUrl
            }
            newBookInfo = existBook
            existBook
        }
        return returnData.setData(newBookInfo)
    }

    suspend fun saveBookConfig(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var bookUrl: String
        val updates = linkedMapOf<String, Any?>()
        val configurableKeys = listOf(
            "pdfImageWidth",
            "splitLongChapter",
            "reverseToc",
            "openCredits",
            "closeCredits",
            "playMode",
            "playSpeed",
            "delTag"
        )
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("bookUrl") ?: ""
            for (key in configurableKeys) {
                if (context.bodyAsJson.containsKey(key)) {
                    updates[key] = context.bodyAsJson.getValue(key)
                }
            }
        } else {
            bookUrl = context.queryParam("bookUrl").firstOrNull() ?: ""
            for (key in configurableKeys) {
                context.queryParam(key).firstOrNull()?.let {
                    updates[key] = it
                }
            }
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("书籍链接不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        val book = getShelfBookByURL(bookUrl, userNameSpace)
        if (book == null) {
            return returnData.setErrorMsg("书籍信息错误")
        }
        val parsed = BookConfigPatchPolicy.parse(updates)
        if (parsed.error != null) {
            return returnData.setErrorMsg(parsed.error ?: BookConfigPatchPolicy.EMPTY_ERROR)
        }
        val patch = parsed.patch ?: return returnData.setErrorMsg(BookConfigPatchPolicy.EMPTY_ERROR)
        val toggleReverseToc = patch.reverseToc != null && patch.reverseToc != book.getReverseToc()
        val newBook = pdfBookMutex(userNameSpace, book.bookUrl).withLock {
            val originalChapters = if (toggleReverseToc) {
                loadShelfChapterList(book, userNameSpace)
            } else {
                null
            }
            val reorderedChapters = originalChapters?.takeIf { it.isNotEmpty() }?.let { chapters ->
                val oldCurrentPosition = chapters.indexOfFirst { it.index == book.durChapterIndex }
                    .takeIf { it >= 0 }
                    ?: book.durChapterIndex.takeIf { it in chapters.indices }
                chapters.asReversed().mapIndexed { index, chapter ->
                    chapter.copy(index = index)
                }.also { list ->
                    if (oldCurrentPosition != null) {
                        book.durChapterIndex = list.lastIndex - oldCurrentPosition
                        list.getOrNull(book.durChapterIndex)?.title?.takeIf { it.isNotEmpty() }?.let {
                            book.durChapterTitle = it
                        }
                    }
                }
            }
            if (reorderedChapters != null) {
                saveShelfChapterList(book, userNameSpace, reorderedChapters)
            }
            val saved = try {
                editShelfBook(book, userNameSpace) { existBook ->
                    patch.pdfImageWidth?.let { existBook.setPdfImageWidth(it) }
                    patch.splitLongChapter?.let { existBook.setSplitLongChapter(it) }
                    patch.reverseToc?.let { existBook.setReverseToc(it) }
                    patch.openCredits?.let { existBook.setOpenCredits(it) }
                    patch.closeCredits?.let { existBook.setCloseCredits(it) }
                    patch.playMode?.let { existBook.setPlayMode(it) }
                    patch.playSpeed?.let { existBook.setPlaySpeed(it) }
                    patch.delTag?.let { existBook.setDelTagMask(it) }
                    if (toggleReverseToc && reorderedChapters != null) {
                        existBook.durChapterIndex = book.durChapterIndex
                        existBook.durChapterTitle = book.durChapterTitle
                    }
                    logger.info("saveBookConfig: {}", existBook)
                    existBook
                }
            } catch (e: Throwable) {
                if (originalChapters != null) {
                    restoreShelfChapterList(book, userNameSpace, originalChapters)
                }
                throw e
            }
            if (saved == null && originalChapters != null) {
                restoreShelfChapterList(book, userNameSpace, originalChapters)
            }
            if (saved != null && reorderedChapters != null) {
                saved.setRootDir(getWorkDir())
                saved.setUserNameSpace(userNameSpace)
                BookHelp.clearContentCache(saved)
            }
            if (saved != null && toggleReverseToc) {
                saveChapterOrderMarker(saved, userNameSpace, saved.getReverseToc())
            }
            if (saved != null && saved.isPdf() && patch.pdfImageWidth != null) {
                deletePdfPageCache(File(getWorkDir(book.bookUrl + File.separator + "index")))
            }
            saved
        }
        val savedBook = newBook ?: return returnData.setErrorMsg("书籍信息错误")
        if (patch.delTag != null && savedBook.isLocalBook()) {
            savedBook.setRootDir(getWorkDir())
            savedBook.setUserNameSpace(userNameSpace)
            BookHelp.clearContentCache(savedBook)
        }
        /*
         * TXT 章节列表会被持久化到用户目录；如果只改 readConfig 而不重建目录，
         * 阅读器仍会读到切换前缓存的分片/原始章节。显式保存拆分开关时同步重建，
         * 同时修复旧版本把 splitLongChapter 固定为 false 时遗留的未拆分目录。
         */
        if (patch.splitLongChapter != null && savedBook.isLocalTxt()) {
            try {
                getLocalChapterList(savedBook, null, true, userNameSpace)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.warn("saveBookConfig: failed to rebuild local TXT toc {}: {}", savedBook.bookUrl, e.toString())
                return returnData.setErrorMsg(
                    "阅读配置已保存，但刷新本地目录失败：" + (e.message ?: e.toString())
                )
            }
        }
        return returnData.setData(savedBook)
    }

    private fun loadChapterOrderMarker(book: Book, userNameSpace: String): Boolean? {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        val raw = getUserStorage(
            userNameSpace,
            SafePathSegment.forBook(book.name, book.author),
            "$md5Encode.order"
        )?.trim()?.lowercase() ?: return null
        return when (raw) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun saveChapterOrderMarker(book: Book, userNameSpace: String, reverseToc: Boolean) {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        saveUserStorage(
            userNameSpace,
            getRelativePath(
                SafePathSegment.forBook(book.name, book.author),
                "$md5Encode.order"
            ),
            if (reverseToc) "true" else "false"
        )
    }

    private suspend fun reconcileCachedChapterOrder(book: Book, userNameSpace: String) {
        val expectedReverse = book.getReverseToc()
        val cachedOrder = loadChapterOrderMarker(book, userNameSpace)
        if ((cachedOrder ?: false) == expectedReverse) return
        pdfBookMutex(userNameSpace, book.bookUrl).withLock {
            val lockedOrder = loadChapterOrderMarker(book, userNameSpace)
            if ((lockedOrder ?: false) == expectedReverse) return@withLock
            val originalChapters = loadShelfChapterList(book, userNameSpace)
                ?.takeIf { it.isNotEmpty() } ?: return@withLock
            val oldCurrentPosition = originalChapters.indexOfFirst {
                it.index == book.durChapterIndex
            }.takeIf { it >= 0 } ?: book.durChapterIndex.takeIf {
                it in originalChapters.indices
            }
            val reorderedChapters = originalChapters.asReversed().mapIndexed { index, chapter ->
                chapter.copy(index = index)
            }
            val remappedIndex = oldCurrentPosition?.let { reorderedChapters.lastIndex - it }
            val remappedChapter = remappedIndex?.let { reorderedChapters.getOrNull(it) }
            val targetReverse = expectedReverse
            try {
                saveShelfChapterList(book, userNameSpace, reorderedChapters)
                saveChapterOrderMarker(book, userNameSpace, targetReverse)
                val saved = editShelfBook(book, userNameSpace) { existBook ->
                    if (remappedIndex != null) {
                        existBook.durChapterIndex = remappedIndex
                        if (remappedChapter != null && remappedChapter.title.isNotEmpty()) {
                            existBook.durChapterTitle = remappedChapter.title
                        }
                    }
                    existBook
                } ?: throw IllegalStateException("书籍信息错误")
                if (remappedIndex != null) {
                    book.durChapterIndex = remappedIndex
                    if (remappedChapter != null && remappedChapter.title.isNotEmpty()) {
                        book.durChapterTitle = remappedChapter.title
                    }
                }
                book.setRootDir(getWorkDir())
                book.setUserNameSpace(userNameSpace)
                BookHelp.clearContentCache(book)
            } catch (e: Throwable) {
                restoreShelfChapterList(book, userNameSpace, originalChapters)
                saveChapterOrderMarker(book, userNameSpace, cachedOrder ?: false)
                logger.warn(
                    "reconcileCachedChapterOrder failed {}: {}",
                    book.bookUrl,
                    e.toString()
                )
            }
        }
    }

    private fun loadShelfChapterList(book: Book, userNameSpace: String): MutableList<BookChapter>? {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        val raw = asJsonArray(
            getUserStorage(
                userNameSpace,
                SafePathSegment.forBook(book.name, book.author),
                md5Encode
            )
        ) ?: return null
        return try {
            ArrayList<BookChapter>(raw.size()).apply {
                for (index in 0 until raw.size()) {
                    add(raw.getJsonObject(index).mapTo(BookChapter::class.java))
                }
            }
        } catch (e: Throwable) {
            logger.warn("saveBookConfig: failed to decode cached chapters {}: {}", book.bookUrl, e.toString())
            null
        }
    }

    private fun saveShelfChapterList(
        book: Book,
        userNameSpace: String,
        chapters: List<BookChapter>
    ) {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        val json = JsonArray().apply {
            chapters.forEach { chapter -> add(JsonObject.mapFrom(chapter)) }
        }
        saveUserStorage(
            userNameSpace,
            getRelativePath(SafePathSegment.forBook(book.name, book.author), md5Encode),
            json
        )
    }

    private fun restoreShelfChapterList(
        book: Book,
        userNameSpace: String,
        chapters: List<BookChapter>
    ) {
        try {
            saveShelfChapterList(book, userNameSpace, chapters)
        } catch (e: Throwable) {
            logger.warn("saveBookConfig: failed to restore cached chapters {}: {}", book.bookUrl, e.toString())
        }
    }

    suspend fun saveBookGroupId(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        var bookUrl: String
        val groupId = Ref.LongRef()
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("bookUrl") ?: ""
            groupId.element = context.bodyAsJson.getLong("groupId", 0)
        } else {
            bookUrl = context.queryParam("bookUrl").firstOrNull() ?: ""
            groupId.element = context.queryParam("groupId").firstOrNull()?.toLong() ?: 0L
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("书籍链接不能为空")
        }
        if (!policyFor(context).feature("bookGroups")) {
            return returnData.setErrorMsg("当前许可证未开启书籍分组功能")
        }
        val userNameSpace = getUserNameSpace(context)
        val book = getShelfBookByURL(bookUrl, userNameSpace)
        if (book == null) {
            return returnData.setErrorMsg("书籍信息错误")
        }
        if (groupId.element <= 0L) {
            return returnData.setErrorMsg("分组信息错误")
        }
        editShelfBook(book, userNameSpace) { existBook ->
            existBook.group = groupId.element
            logger.info("saveBookGroupId: {}", existBook)
            existBook
        }
        book.group = groupId.element
        return returnData.setData(book)
    }

    suspend fun addBookGroupMulti(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val groupId: Long = context.bodyAsJson.getLong("groupId", 0)
        if (groupId <= 0L) {
            return returnData.setErrorMsg("分组信息错误")
        }
        if (!policyFor(context).feature("bookGroups")) {
            return returnData.setErrorMsg("当前许可证未开启书籍分组功能")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookJsonArray = when (val rawBookList = context.bodyAsJson.getValue("bookList")) {
            null -> JsonArray()
            is JsonArray -> rawBookList
            else -> return returnData.setErrorMsg("书籍列表格式错误")
        }
        val books = ArrayList<Book>(bookJsonArray.size())
        for (k in 0 until bookJsonArray.size()) {
            val item = bookJsonArray.getValue(k) as? JsonObject
                ?: return returnData.setErrorMsg("书籍列表格式错误")
            books.add(item.mapTo(Book::class.java))
        }
        for (book in books) {
            editShelfBook(book, userNameSpace) { existBook ->
                existBook.group = existBook.group or groupId
                logger.info("saveBookGroupId: {}", existBook)
                existBook
            }
        }
        return returnData.setData("")
    }

    suspend fun removeBookGroupMulti(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val groupId: Long = context.bodyAsJson.getLong("groupId", 0)
        if (groupId <= 0L) {
            return returnData.setErrorMsg("分组信息错误")
        }
        if (!policyFor(context).feature("bookGroups")) {
            return returnData.setErrorMsg("当前许可证未开启书籍分组功能")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookJsonArray = when (val rawBookList = context.bodyAsJson.getValue("bookList")) {
            null -> JsonArray()
            is JsonArray -> rawBookList
            else -> return returnData.setErrorMsg("书籍列表格式错误")
        }
        val books = ArrayList<Book>(bookJsonArray.size())
        for (k in 0 until bookJsonArray.size()) {
            val item = bookJsonArray.getValue(k) as? JsonObject
                ?: return returnData.setErrorMsg("书籍列表格式错误")
            books.add(item.mapTo(Book::class.java))
        }
        for (book in books) {
            editShelfBook(book, userNameSpace) { existBook ->
                existBook.group = existBook.group xor groupId
                logger.info("saveBookGroupId: {}", existBook)
                existBook
            }
        }
        return returnData.setData("")
    }

    suspend fun deleteBook(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val book = context.bodyAsJson.mapTo(Book::class.java)
        val userNameSpace = getUserNameSpace(context)
        var bookshelf = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
        if (bookshelf == null) {
            bookshelf = JsonArray()
        }
        var existIndex = -1
        var bookName = ""
        var bookAuthor = ""
        var bookUrl = ""
        for (i in 0 until bookshelf.size()) {
            bookName = bookshelf.getJsonObject(i).getString("name", "")
            bookAuthor = bookshelf.getJsonObject(i).getString("author", "")
            bookUrl = bookshelf.getJsonObject(i).getString("bookUrl", "")
            if (bookUrl.equals(book.bookUrl)) {
                existIndex = i
                break
            }
            if (!bookName.equals(book.name) || !bookAuthor.equals(book.author)) continue
            existIndex = i
            break
        }
        if (existIndex < 0) {
            return returnData.setErrorMsg("书架书籍不存在")
        }
        val existBook = bookshelf.getJsonObject(existIndex)
        bookshelf.remove(existIndex)
        saveUserStorage(userNameSpace, "bookshelf", bookshelf)
        val localBookPath = File(getWorkDir("storage", "data", userNameSpace, bookName + '_' + bookAuthor))
        pdfBookMutex(userNameSpace, bookUrl).withLock {
            localBookPath.deleteRecursively()
        }
        val existCover = existBook.getString("coverUrl")
        if (isLocalCoverPath(existCover)) {
            val cachePath = getWorkDir("storage", existCover!!)
            FileUtils.deleteFile(cachePath)
        }
        return returnData.setData("删除书籍成功")
    }

    suspend fun deleteBooks(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val bookJsonArray = context.bodyAsJsonArray
        val userNameSpace = getUserNameSpace(context)
        var bookshelf = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
        if (bookshelf == null) {
            bookshelf = JsonArray()
        }
        val infoMap = buildBookDeleteIndex(bookJsonArray)
        val iterator = bookshelf.iterator()
        while (iterator.hasNext()) {
            val book = iterator.next() as JsonObject
            val bookName = book.getString("name", "")
            val bookAuthor = book.getString("author", "")
            val bookUrl = book.getString("bookUrl", "")
            if (isBookInDeleteIndex(book, infoMap)) {
                iterator.remove()
                val localBookPath =
                    File(getWorkDir("storage", "data", userNameSpace, bookName + '_' + bookAuthor))
                pdfBookMutex(userNameSpace, bookUrl).withLock {
                    localBookPath.deleteRecursively()
                }
            }
        }
        saveUserStorage(userNameSpace, "bookshelf", bookshelf)
        return returnData.setData("")
    }

    suspend fun saveBookInfoCache(bookList: List<Book>): List<Book> {
        if (bookList.size > 0) {
            for (i in 0 until bookList.size) {
                val book = bookList[i]
                bookInfoCache.put(book.bookUrl, jsonEncode(JsonObject.mapFrom(book).map))
            }
        }
        return bookList
    }

    suspend fun mergeBookCacheInfo(book: Book): Book {
        val cacheInfo = bookInfoCache.getAsString(book.bookUrl)?.toMap()?.toDataClass<Book>()
        if (cacheInfo != null) {
            return book.fillData(
                cacheInfo,
                listOf("name", "author", "coverUrl", "tocUrl", "intro", "latestChapterTitle", "wordCount")
            )
        }
        return book
    }

    suspend fun getBookShelfBooks(
        refresh: Boolean = false,
        userNameSpace: String,
        policy: LicensePayload? = null
    ): List<Book> {
        var bookshelf: JsonArray? = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
        if (bookshelf == null) {
            return arrayListOf()
        }
        if (bookshelf.size() == 0) {
            return arrayListOf()
        }
        var bookList = arrayListOf<Book>()
        val effectivePolicy = policy ?: LicenseService.policy()
        val concurrentCount = effectivePolicy.shelfRefreshConcurrency.takeIf { it > 0 } ?: 16
        val mutex = Mutex()
        val syncMutex = Mutex()
        limitConcurrent(
            concurrentCount, 0, bookshelf.size(),
            { index ->
                var book = bookshelf.getJsonObject(index).mapTo(Book::class.java)
                book.isInShelf = true
                if (book.getReverseToc()) {
                    try {
                        reconcileCachedChapterOrder(book, userNameSpace)
                    } catch (e: Exception) {
                        logger.warn("书架加载时修复目录顺序失败 {}: {}", book.bookUrl, e.toString())
                    }
                }
                if (!book.isLocalBook() && book.canUpdate && refresh) {
                    try {
                        var bookSource = getBookSourceStringBySourceURLOpt(book.origin, userNameSpace)
                        if (bookSource != null) {
                            withContext(Dispatchers.IO) {
                                getLocalChapterList(
                                    book,
                                    bookSource,
                                    refresh,
                                    userNameSpace,
                                    false,
                                    mutex
                                )
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                syncMutex.withLock {
                    bookList.add(book)
                }
                true
            })
        return bookList
    }

    suspend fun getLocalChapterList(
        book: Book,
        bookSource: String?,
        refresh: Boolean = false,
        userNameSpace: String,
        debugLog: Boolean = true,
        mutex: Mutex? = null
    ): List<BookChapter> {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        var chapterList: JsonArray? = null
        val bookChaptersCache = getBookChaptersCache(userNameSpace)
        if (book.isInShelf) {
            chapterList = asJsonArray(
                getUserStorage(
                    userNameSpace,
                    SafePathSegment.forBook(book.name, book.author),
                    md5Encode
                )
            )
        } else {
            chapterList = asJsonArray(bookChaptersCache.getAsString(book.name + "_" + book.author + md5Encode))
        }
        if (chapterList == null || refresh) {
            var newChapterList: List<BookChapter>
            book.setRootDir(getWorkDir())
            book.setUserNameSpace(userNameSpace)
            if (book.isLocalBook() && !book.hasSafeLocalBookLocation()) {
                throw IllegalArgumentException("本地书籍路径不合法")
            }
            if (book.isLocalBook()) {
                if (book.isEpub()) {
                    extractEpubChecked(book, refresh)
                }
                if (book.isCbz()) {
                    extractCbzChecked(book, refresh)
                }
                if (book.isPdf() && !convertPdfToImage(book, refresh)) {
                    throw Exception("PDF书籍转换失败")
                }
                newChapterList = LocalBook.getChapterList(book)
            } else {
                try {
                    if (!bookSource.isNullOrEmpty()) {
                        if (book.tocUrl.isBlank()) {
                            WebBook(bookSource, debugLog, userNameSpace = userNameSpace).getBookInfo(book)
                        }
                    }
                    newChapterList = WebBook(bookSource!!, debugLog, userNameSpace = userNameSpace)
                        .getChapterList(book, runPreUpdateJs = true)
                } catch (e: Exception) {
                    if (!bookSource.isNullOrEmpty()) {
                        val bookSourceObject = BookSource.fromJson(bookSource).getOrNull()
                        if (bookSourceObject != null) {
                            val info = mutableMapOf(
                                "sourceUrl" to bookSourceObject.bookSourceUrl,
                                "time" to System.currentTimeMillis(),
                                "error" to e.toString()
                            )
                            addInvalidBookSource(bookSourceObject.bookSourceUrl, info, userNameSpace)
                        }
                    }
                    if (mutex != null) mutex.lock()
                    try {
                        book.lastCheckError = e.toString()
                        editShelfBook(book, userNameSpace) { existBook ->
                            existBook.lastCheckError = e.toString()
                            existBook
                        }
                    } finally {
                        mutex?.unlock()
                    }
                    throw e
                }
            }
            if (book.isLocalBook()) {
                BookHelp.clearContentCache(book)
            }
            if (book.isInShelf) {
                saveUserStorage(
                    userNameSpace,
                    getRelativePath(
                        SafePathSegment.forBook(book.name, book.author),
                        md5Encode
                    ),
                    newChapterList
                )
                saveChapterOrderMarker(book, userNameSpace, book.getReverseToc())
            } else {
                bookChaptersCache.put(book.name + "_" + book.author + md5Encode, jsonEncode(newChapterList), 3600)
            }
            saveShelfBookLatestChapter(book, newChapterList, userNameSpace, mutex)
            return newChapterList
        }
        var localChapterList = arrayListOf<BookChapter>()
        for (i in 0 until chapterList.size()) {
            var _chapter = chapterList.getJsonObject(i).mapTo(BookChapter::class.java)
            localChapterList.add(_chapter)
        }
        return localChapterList
    }

    private fun persistChapterMetadata(
        book: Book,
        chapter: BookChapter,
        userNameSpace: String
    ) {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        val cacheKey = book.name + "_" + book.author + md5Encode
        val stored = if (book.isInShelf) {
            asJsonArray(
                getUserStorage(
                    userNameSpace,
                    getRelativePath(
                        SafePathSegment.forBook(book.name, book.author),
                        md5Encode
                    )
                )
            )
        } else {
            asJsonArray(getBookChaptersCache(userNameSpace).getAsString(cacheKey))
        } ?: return
        var changed = false
        for (index in 0 until stored.size()) {
            val item = stored.getJsonObject(index)
            if (
                item.getInteger("index", -1) == chapter.index ||
                item.getString("url") == chapter.url
            ) {
                stored.set(index, JsonObject.mapFrom(chapter))
                changed = true
                break
            }
        }
        if (!changed) return
        if (book.isInShelf) {
            saveUserStorage(
                userNameSpace,
                getRelativePath(
                    SafePathSegment.forBook(book.name, book.author),
                    md5Encode
                ),
                stored
            )
        } else {
            getBookChaptersCache(userNameSpace).put(cacheKey, jsonEncode(stored), 3600)
        }
    }

    suspend fun getBookSourceString(
        context: RoutingContext,
        sourceUrl: String = "",
        withExploreUrl: Boolean = false
    ): String? {
        var bookSourceString: String? = null
        if (context.request().method() == HttpMethod.POST) {
            /*
             * body 里的 bookSource 有两种传法：对象，或者已经序列化好的字符串。
             * 原来只按对象取（getJsonObject），传字符串会抛
             *     ClassCastException: class java.lang.String cannot be cast to
             *     class io.vertx.core.json.JsonObject
             * 直接把请求打挂。用 getValue + 类型判断，两种都接。
             */
            when (val raw = context.bodyAsJson.getValue("bookSource")) {
                is JsonObject -> bookSourceString = raw.toString()
                is String -> if (raw.isNotBlank()) bookSourceString = raw
                else -> Unit
            }
        }
        val userNameSpace = getUserNameSpace(context)
        if (bookSourceString.isNullOrEmpty()) {
            var bookSourceUrl: String
            if (context.request().method() == HttpMethod.POST) {
                bookSourceUrl = context.bodyAsJson.getString("bookSourceUrl", "")
            } else {
                bookSourceUrl = context.queryParam("bookSourceUrl").firstOrNull() ?: ""
            }
            if (bookSourceUrl.isNotBlank()) {
                bookSourceString = getBookSourceStringBySourceURLOpt(bookSourceUrl, userNameSpace)
            }
        }
        if (bookSourceString.isNullOrEmpty() && !sourceUrl.isNullOrEmpty()) {
            bookSourceString = getBookSourceStringBySourceURLOpt(sourceUrl, userNameSpace)
        }
        return bookSourceString
    }


    fun getBookSourceStringBySourceURLOpt(sourceUrl: String, userNameSpace: String): String? {
        if (sourceUrl.isBlank()) {
            return null
        }
        /*
         * 先在用户自己的书源表里找，**找不到再去 default 找**。
         *
         * 原来只在「用户文件不存在」时才回退。实测踩到：用户目录下那份
         * bookSource.json 被写成了一个「某本书的候选源列表」（SearchBook[]，
         * 没有 bookSourceUrl 字段），文件存在、但永远匹配不到 —— 于是
         *     每一次 saveBookProgress 都返回「未配置书源」，
         * **阅读进度再也存不进服务端**（客户端以为存了，服务端一直是老值）。
         *
         * 文件是否存在不该作为「有没有这条源」的判据，应该真的去找。
         */
        val candidates = listOfNotNull(
            getStorageFile("data", userNameSpace, "bookSource").takeIf { it.exists() },
            getStorageFile("data", "default", "bookSource").takeIf { it.exists() }
        ).distinctBy { it.absolutePath }
        if (candidates.isEmpty()) {
            return null
        }
        val objectMapper = ObjectMapper()
        for (file in candidates) {
            try {
                val factory = objectMapper.factory
                var found: String? = null
                factory.createParser(file).use { parser ->
                    if (parser.nextToken() == JsonToken.START_ARRAY) {
                        while (parser.nextToken() != JsonToken.END_ARRAY) {
                            if (parser.currentToken() == JsonToken.START_OBJECT) {
                                val jsonNode: JsonNode = parser.readValueAsTree()
                                // get("bookSourceUrl") 在条目缺字段时返回 null，再 .asText() 就是 NPE。
                                // 而这里扫的是整份书源表 —— 只要有一条格式不完整，
                                // 每次 saveBookProgress 都会抛，阅读进度就永久存不上。
                                if (sourceUrl == jsonNode.get("bookSourceUrl")?.asText()) {
                                    found = jsonNode.toString()
                                    break
                                }
                            }
                        }
                    }
                }
                if (found != null) {
                    return found
                }
            } catch (e: Exception) {
                // 这一份文件坏了就跳过，换下一份；别让一份坏文件挡住进度保存
                logger.warn("解析书源文件失败 {}：{}", file, e.toString())
            }
        }
        return null
    }

    fun getShelfBookByURL(url: String, userNameSpace: String): Book? {
        if (url.isEmpty()) {
            return null
        }
        val bookshelf = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
        if (bookshelf == null) {
            return null
        }
        for (i in 0 until bookshelf.size()) {
            val _book = bookshelf.getJsonObject(i).map.toDataClass<Book>()
            if (_book.bookUrl.equals(url)) {
                _book.setRootDir(getWorkDir())
                _book.setUserNameSpace(userNameSpace)
                _book.isInShelf = true
                return _book
            }
        }
        return null
    }

    suspend fun saveShelfBookProgress(
        book: Book,
        bookChapter: BookChapter,
        userNameSpace: String,
        durChapterPos: Int? = null,
        durVolumeIndex: Int? = null,
        chapterInVolumeIndex: Int? = null
    ) {
        editShelfBook(book, userNameSpace) { existBook ->
            existBook.durChapterIndex = bookChapter.index
            existBook.durChapterTitle = bookChapter.title
            existBook.durChapterTime = System.currentTimeMillis()
            durChapterPos?.let { existBook.durChapterPos = it }
            durVolumeIndex?.let { existBook.durVolumeIndex = it }
            chapterInVolumeIndex?.let { existBook.chapterInVolumeIndex = it }
            existBook
        }
    }

    private suspend fun updateShelfBookReadError(
        book: Book?,
        userNameSpace: String,
        message: String?
    ) {
        val target = book ?: return
        if (target.lastReadError == message) return
        if (target.isInShelf) {
            editShelfBook(target, userNameSpace) { existBook ->
                existBook.lastReadError = message
                existBook
            }
        }
        target.lastReadError = message
    }

    suspend fun saveShelfBookLatestChapter(
        book: Book,
        bookChapterList: List<BookChapter>,
        userNameSpace: String,
        mutex: Mutex? = null
    ) {
        mutex?.lock()
        try {
            editShelfBook(book, userNameSpace) { existBook ->
                if (bookChapterList.size > 0) {
                    val latestChapter = if (existBook.getReverseToc()) {
                        bookChapterList.first()
                    } else {
                        bookChapterList.last()
                    }
                    existBook.latestChapterTitle = latestChapter.title
                }
                if (bookChapterList.size - existBook.totalChapterNum > 0) {
                    existBook.lastCheckCount = bookChapterList.size - existBook.totalChapterNum
                    existBook.lastCheckTime = System.currentTimeMillis()
                }
                existBook.lastCheckError = null
                existBook.totalChapterNum = bookChapterList.size
                book.latestChapterTitle = existBook.latestChapterTitle
                book.lastCheckCount = existBook.lastCheckCount
                book.lastCheckTime = existBook.lastCheckTime
                book.lastCheckError = existBook.lastCheckError
                book.totalChapterNum = existBook.totalChapterNum
                existBook
            }
        } finally {
            mutex?.unlock()
        }
    }

    suspend fun editShelfBook(
        book: Book,
        userNameSpace: String,
        handler: (Book) -> Book
    ): Book? {
        val mutex = UserMutex.getLocker("$userNameSpace@bookshelf")
        logger.info("wait for lock {}", "$userNameSpace@bookshelf")
        mutex.lock()
        try {
            logger.info("lock success")
            var bookshelf: JsonArray? = asJsonArray(getUserStorage(userNameSpace, "bookshelf"))
            if (bookshelf == null) {
                bookshelf = JsonArray()
            }
            var existIndex = -1
            for (i in 0 until bookshelf.size()) {
                var _book = bookshelf.getJsonObject(i).mapTo(Book::class.java)
                if (book.bookUrl.isNotEmpty() && _book.bookUrl.equals(book.bookUrl)) {
                    existIndex = i
                    break
                }
                if (book.name.isNotEmpty() && _book.name.equals(book.name) &&
                    book.author.isNotEmpty() && _book.author.equals(book.author)
                ) {
                    existIndex = i
                    break
                }
            }
            if (existIndex >= 0) {
                var bookList = bookshelf.getList()
                var existBook = bookshelf.getJsonObject(existIndex).mapTo(Book::class.java)
                existBook = handler(existBook)
                bookList.set(existIndex, JsonObject.mapFrom(existBook))
                bookshelf = JsonArray(bookList)
                saveUserStorage(userNameSpace, "bookshelf", bookshelf)
                return existBook
            }
        } finally {
            mutex.unlock()
        }
        return null
    }

    fun saveBookSources(
        book: Book,
        sourceList: List<SearchBook>,
        userNameSpace: String,
        replace: Boolean = false
    ) {
        if (book.name.isEmpty()) {
            return
        }
        var bookSourceList = JsonArray()
        if (!replace) {
            val localBookSourceList = asJsonArray(
                getUserStorage(
                    userNameSpace,
                    SafePathSegment.forBook(book.name, book.author),
                    "bookSource"
                )
            )
            if (localBookSourceList != null) {
                bookSourceList = localBookSourceList
            }
        }
        fun candidateKey(url: String?, origin: String?): String =
            url.orEmpty().trim() + "\n" + origin.orEmpty().trim()
        val urlMap: MutableMap<String, Int> = linkedMapOf()
        for (i in 0 until bookSourceList.size()) {
            val item = bookSourceList.getJsonObject(i)
            urlMap[candidateKey(item.getString("bookUrl"), item.getString("origin"))] = i
        }
        for (k in 0 until sourceList.size) {
            val searchBook = sourceList[k]
            val key = candidateKey(searchBook.bookUrl, searchBook.origin)
            val existIndex = urlMap.getOrDefault(key, -1)
            if (existIndex >= 0) {
                bookSourceList.set(existIndex, JsonObject.mapFrom(searchBook))
            } else {
                bookSourceList.add(JsonObject.mapFrom(searchBook))
                urlMap[key] = bookSourceList.size() - 1
            }
        }
        saveUserStorage(
            userNameSpace,
            getRelativePath(
                SafePathSegment.forBook(book.name, book.author),
                "bookSource"
            ),
            bookSourceList
        )
    }

    private fun extractEpubChecked(book: Book, force: Boolean = false) {
        val epubExtractDir = File(getWorkDir(book.bookUrl + File.separator + "index"))
        if (force || !epubExtractDir.exists()) {
            var localEpubFile = File(getWorkDir(book.originName + File.separator + "index.epub"))
            if (book.originName.indexOf("localStore") > 0) {
                localEpubFile = File(getWorkDir(book.originName))
            }
            if (book.originName.indexOf("webdav") > 0) {
                localEpubFile = File(getWorkDir(book.originName))
            }
            logger.info("extractEpub from {} to {}", localEpubFile, epubExtractDir)
            ZipUtils.validateEpubArchive(localEpubFile)
            ZipUtils.unzipFileChecked(localEpubFile, epubExtractDir)
        }
    }

    fun extractEpub(book: Book, force: Boolean = false): Boolean {
        return try {
            extractEpubChecked(book, force)
            true
        } catch (e: Exception) {
            logger.warn("extractEpub failed {}：{}", book.bookUrl, e.toString())
            false
        }
    }

    private fun extractCbzChecked(book: Book, force: Boolean = false) {
        val extractDir = File(getWorkDir(book.bookUrl + File.separator + "index"))
        if (force || !extractDir.exists()) {
            var localFile = File(getWorkDir(book.originName + File.separator + "index.cbz"))
            if (book.originName.indexOf("localStore") > 0) {
                localFile = File(getWorkDir(book.originName))
            }
            if (book.originName.indexOf("webdav") > 0) {
                localFile = File(getWorkDir(book.originName))
            }
            ZipUtils.unzipFileChecked(localFile, extractDir)
        }
    }

    fun extractCbz(book: Book, force: Boolean = false): Boolean {
        return try {
            extractCbzChecked(book, force)
            true
        } catch (e: Exception) {
            logger.warn("extractCbz failed {}：{}", book.bookUrl, e.toString())
            false
        }
    }

    fun convertPdfToImage(book: Book, force: Boolean = false): Boolean {
        return true
    }

    private fun escapeImageAlt(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("'", "&#39;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun currentPdfImageWidth(book: Book): Float {
        val userNameSpace = book.getUserNameSpace().ifBlank { "default" }
        val fresh = if (book.bookUrl.isNotEmpty()) {
            getShelfBookByURL(book.bookUrl, userNameSpace)
        } else {
            null
        }
        return normalizePdfImageWidth((fresh ?: book).getPdfImageWidth())
    }

    private fun resolvePdfLocalFile(book: Book): File {
        var localFile = File(getWorkDir(book.originName + File.separator + "index.pdf"))
        if (book.originName.indexOf("localStore") > 0) {
            localFile = File(getWorkDir(book.originName))
        }
        if (book.originName.indexOf("webdav") > 0) {
            localFile = File(getWorkDir(book.originName))
        }
        return localFile
    }

    private fun movePdfTempAtomically(tempOutput: File, output: File) {
        try {
            Files.move(
                tempOutput.toPath(),
                output.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(
                tempOutput.toPath(),
                output.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun renderPdfPageInDocument(
        document: PDDocument,
        renderer: PDFRenderer,
        index: Int,
        force: Boolean,
        targetWidth: Float,
        extractDir: File,
        pruneCache: Boolean,
        cancelled: () -> Boolean
    ) {
        val page = document.getPage(index)
        val expected = pdfTargetDimension(page, targetWidth)
        val output = File(extractDir, "output-$index.png")
        if (!force && output.exists() && pdfImageHasDimensions(output, expected)) {
            output.setLastModified(System.currentTimeMillis())
            if (pruneCache) prunePdfPageCache(extractDir, index)
            return
        }
        if (cancelled()) throw CancellationException("PDF 渲染已取消")
        cleanupPdfRenderingTemps(extractDir, index)
        val tempOutput = File(extractDir, ".output-$index.rendering-${System.nanoTime()}.png")
        try {
            renderPdfPageImage(renderer, index, page, expected, "png", tempOutput)
            if (cancelled()) throw CancellationException("PDF 渲染已取消")
            movePdfTempAtomically(tempOutput, output)
            output.setLastModified(System.currentTimeMillis())
            if (pruneCache) prunePdfPageCache(extractDir, index)
        } catch (e: Throwable) {
            tempOutput.delete()
            throw e
        } finally {
            if (tempOutput.exists()) {
                tempOutput.delete()
            }
        }
    }

    private suspend fun renderPdfChapterContent(
        book: Book,
        chapterInfo: BookChapter,
        force: Boolean
    ): String {
        val mutex = pdfBookMutex(book.getUserNameSpace(), book.bookUrl)
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            val targetWidth = currentPdfImageWidth(book)
            val start = chapterInfo.start
            val end = chapterInfo.end
            if (start == null || end == null || start > end) {
                return@withLock ""
            }
            val extractDir = File(getWorkDir(book.bookUrl + File.separator + "index"))
            if (!extractDir.exists() && !extractDir.mkdirs()) {
                throw IOException("无法创建 PDF 缓存目录")
            }
            cleanupPdfRenderingTemps(extractDir)
            val alt = escapeImageAlt((book.name + " " + chapterInfo.title).trim())
            val imageWidth = targetWidth.toInt()
            val refreshTag = if (force) "&r=${System.currentTimeMillis()}" else ""
            val localFile = resolvePdfLocalFile(book)
            withContext(pdfRenderPool) {
                val renderContext = currentCoroutineContext()
                val cancelled = { !renderContext.isActive }
                if (cancelled()) throw CancellationException("PDF 渲染已取消")
                PDDocument.load(localFile).use { document ->
                    if (cancelled()) throw CancellationException("PDF 渲染已取消")
                    val renderer = PDFRenderer(document)
                    val content = StringBuilder()
                    val endIndex = end.toInt()
                    var i = start.toInt()
                    while (i <= endIndex) {
                        if (cancelled()) throw CancellationException("PDF 渲染已取消")
                        renderPdfPageInDocument(
                            document, renderer, i, force, targetWidth, extractDir,
                            pruneCache = true, cancelled = cancelled
                        )
                        if (cancelled()) throw CancellationException("PDF 渲染已取消")
                        val chapterFile = File(extractDir, "output-$i.png")
                        if (!chapterFile.exists()) {
                            throw IOException("章节文件不存在")
                        }
                        logger.info("chapterFilePath: {}", chapterFile.absolutePath)
                        val fileUrl = "__API_ROOT__" + book.bookUrl.replace("\\", "/")
                            .replace("storage/data/", "/book-assets/") +
                            "/index/output-$i.png?w=$imageWidth$refreshTag"
                        content.append("<img src='$fileUrl' alt='$alt' />")
                        i++
                    }
                    content.toString()
                }
            }
        }
    }

    fun convertPdfPageToImage(book: Book, index: Int, force: Boolean = false) {
        val extractDir = File(getWorkDir(book.bookUrl + File.separator + "index"))
        if (!extractDir.exists() && !extractDir.mkdirs()) {
            throw IOException("无法创建 PDF 缓存目录")
        }
        val output = File(extractDir, "output-$index.png")
        val targetWidth = normalizePdfImageWidth(book.getPdfImageWidth())
        synchronized(pdfRenderLock(output.canonicalPath)) {
            PDDocument.load(resolvePdfLocalFile(book)).use { document ->
                val renderer = PDFRenderer(document)
                renderPdfPageInDocument(
                    document, renderer, index, force, targetWidth, extractDir,
                    pruneCache = false, cancelled = { false }
                )
            }
        }
    }

    private fun renderPdfPageImage(
        renderer: PDFRenderer,
        index: Int,
        page: PDPage,
        expected: Dimension,
        imageFormat: String,
        output: File
    ) {
        val (displayWidth, _) = pdfDisplaySize(page)
        val dpi = if (displayWidth.isFinite() && displayWidth > 0f) {
            72f * (expected.width.toFloat() + 0.5f) / displayWidth
        } else {
            72f
        }
        val rendered = renderer.renderImageWithDPI(index, dpi, ImageType.RGB)
        try {
            val finalImage = BufferedImage(expected.width, expected.height, BufferedImage.TYPE_INT_RGB)
            val graphics = finalImage.createGraphics()
            try {
                if (rendered.width == expected.width && rendered.height == expected.height) {
                    graphics.drawImage(rendered, 0, 0, null)
                } else {
                    graphics.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC
                    )
                    graphics.drawImage(rendered, 0, 0, expected.width, expected.height, null)
                }
            } finally {
                graphics.dispose()
            }
            try {
                if (!ImageIO.write(finalImage, imageFormat, output)) {
                    throw IOException("PDF 图片编码失败")
                }
            } finally {
                finalImage.flush()
            }
        } finally {
            rendered.flush()
        }
    }

    fun savePdfPageToImage(
        document: PDDocument,
        renderer: PDFRenderer,
        index: Int,
        targetWidth: Float,
        imageFormat: String,
        output: File
    ) {
        if (!isAllowedPdfImageWidth(targetWidth)) {
            throw IllegalArgumentException("pdf图片宽度错误")
        }
        val page = document.getPage(index)
        val expected = pdfTargetDimension(page, targetWidth)
        renderPdfPageImage(renderer, index, page, expected, imageFormat, output)
    }

    suspend fun syncBookProgressFromWebdav(progressFilePath: Any, userNameSpace: String) {
        var progressFile: File? = null
        when (progressFilePath) {
            is File -> progressFile = progressFilePath
            is String -> progressFile = File(progressFilePath)
        }
        if (progressFile == null) {
            return
        }
        var book = asJsonObject(progressFile.readText())?.mapTo(Book::class.java)
        if (book != null) {
            editShelfBook(book, userNameSpace) { existBook ->
                existBook.durChapterIndex = book.durChapterIndex
                existBook.durChapterPos = book.durChapterPos
                existBook.durChapterTime = book.durChapterTime
                existBook.durChapterTitle = book.durChapterTitle
                logger.info("syncShelfBookProgress: {}", existBook)
                existBook
            }
        }
    }

    suspend fun saveBookProgressToWebdav(
        book: Book,
        bookChapter: BookChapter,
        userNameSpace: String,
        policy: LicensePayload = LicenseService.policy()
    ) {
        val userHome = getUserWebdavHome(userNameSpace)
        var bookProgressDir = File(userHome + File.separator + "bookProgress")
        if (!bookProgressDir.exists()) {
            bookProgressDir = File(userHome + File.separator + "legado" + File.separator + "bookProgress")
            if (!bookProgressDir.exists()) {
                return
            }
        }
        val progressFile = File(
            bookProgressDir,
            SafePathSegment.forBook(book.name, book.author) + ".json"
        )
        val payload = jsonEncode(
            mapOf(
                "name" to book.name,
                "author" to book.author,
                "durChapterIndex" to bookChapter.index,
                "durChapterPos" to 0,
                "durChapterTime" to System.currentTimeMillis(),
                "durChapterTitle" to bookChapter.title
            ),
            true
        )
        StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    policy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    payload.toByteArray(Charsets.UTF_8).size.toLong(),
                    listOf(progressFile)
                )
            ) {
                logger.warn("存储空间不足，跳过 WebDAV 阅读进度文件写入 {}", progressFile)
                return@withUserLock
            }
            progressFile.writeText(payload)
        }
    }

    suspend fun syncFromWebdav(
        zipFilePath: String,
        userNameSpace: String,
        policy: LicensePayload? = null
    ): Boolean {
        val userDataRoot = File(getWorkDir("storage", "data", userNameSpace))
        val descDirFile = File(
            userDataRoot,
            ".restore-${System.nanoTime()}"
        )
        val restorePolicy = policy ?: LicenseService.policy()
        val storageRoot = File(getWorkDir("storage"))
        var restoredProgressFiles: Array<File> = emptyArray()
        val restored = StorageQuotaPolicy.withUserLock(userNameSpace) {
            val beforeUserBytes = if (restorePolicy.maxStorageMb > 0) {
                StorageQuotaPolicy.userStorageBytes(storageRoot, userNameSpace)
            } else {
                0L
            }
            try {
                val userHome = getUserWebdavHome(userNameSpace)
                val zipFile = File(zipFilePath)
                if (!zipFile.exists()) {
                    return@withUserLock false
                }
                descDirFile.deleteRecursively()
                ZipUtils.unzipFileChecked(zipFile, descDirFile)
                val backupBooksDir = File(descDirFile, "books")
                val hasPayload = backupFileNames.any { File(descDirFile, it).isFile } ||
                    backupBooksDir.isDirectory
                if (!hasPayload) {
                    return@withUserLock false
                }
                if (restorePolicy.maxStorageMb > 0) {
                    val incomingBytes = backupFileNames.sumOf { fileName ->
                        val backupFile = File(descDirFile, fileName)
                        if (backupFile.isFile) backupFile.length() else 0L
                    } + StorageQuotaPolicy.usedBytes(backupBooksDir)
                    val replacedTargets = backupFileNames.map { File(userDataRoot, it) } +
                        listOf(File(userDataRoot, "webdav${File.separator}books"))
                    val projection = StorageQuotaPolicy.projectFromCurrent(
                        restorePolicy,
                        beforeUserBytes,
                        incomingBytes,
                        replacedTargets
                    )
                    if (projection.exceeded) {
                        logger.warn(
                            "恢复包将超过存储空间上限: namespace={} current={} incoming={} replaced={} projected={} limit={}",
                            userNameSpace,
                            projection.currentBytes,
                            projection.incomingBytes,
                            projection.replacedBytes,
                            projection.projectedBytes,
                            projection.limitBytes
                        )
                        return@withUserLock false
                    }
                }
                val syncDataFileList = arrayListOf(*backupFileNames)
                syncDataFileList.forEach { fileName ->
                    val backupFile = File(descDirFile, fileName)
                    if (backupFile.isFile) {
                        val userDataFile = File(userDataRoot, fileName)
                        val tempFile = File(
                            userDataRoot,
                            ".restore-$fileName-${System.nanoTime()}"
                        )
                        try {
                            backupFile.copyTo(tempFile, overwrite = true)
                            if (!replaceFileAtomically(tempFile, userDataFile)) {
                                return@withUserLock false
                            }
                        } finally {
                            if (tempFile.exists()) {
                                tempFile.deleteRecursively()
                            }
                        }
                    }
                }
                if (backupBooksDir.exists()) {
                    val webdavDir = File(userDataRoot, "webdav")
                    if (!webdavDir.exists() && !webdavDir.mkdirs() && !webdavDir.exists()) {
                        return@withUserLock false
                    }
                    val webdavBooksDir = File(webdavDir, "books")
                    val stagedDir = File(webdavDir, ".books-restore-${System.nanoTime()}")
                    val oldDir = File(webdavDir, ".books-old-${System.nanoTime()}")
                    try {
                        if (!backupBooksDir.copyRecursively(stagedDir, overwrite = true)) {
                            return@withUserLock false
                        }
                        if (webdavBooksDir.exists() && !webdavBooksDir.renameTo(oldDir)) {
                            return@withUserLock false
                        }
                        if (!stagedDir.renameTo(webdavBooksDir)) {
                            if (oldDir.exists()) {
                                oldDir.renameTo(webdavBooksDir)
                            }
                            return@withUserLock false
                        }
                        oldDir.deleteRecursively()
                    } finally {
                        stagedDir.deleteRecursively()
                        if (oldDir.exists()) {
                            if (!webdavBooksDir.exists()) {
                                oldDir.renameTo(webdavBooksDir)
                            } else {
                                oldDir.deleteRecursively()
                            }
                        }
                    }
                }
                var bookProgressDir = File(userHome + File.separator + "bookProgress")
                if (!bookProgressDir.exists()) {
                    bookProgressDir =
                        File(userHome + File.separator + "legado" + File.separator + "bookProgress")
                }
                if (bookProgressDir.exists() && bookProgressDir.isDirectory) {
                    restoredProgressFiles = bookProgressDir.listFiles() ?: emptyArray()
                }
                true
            } catch (e: Exception) {
                logger.warn("从 WebDAV 恢复备份失败 {}：{}", zipFilePath, e.toString())
                false
            } finally {
                descDirFile.deleteRecursively()
            }
        }
        if (restored) {
            restoredProgressFiles.forEach { file ->
                syncBookProgressFromWebdav(file, userNameSpace)
            }
        }
        return restored
    }

    suspend fun saveToWebdav(
        userNameSpace: String,
        latestZipFilePath: String? = null,
        retention: Int = LicenseService.policy().webdavBackupRetention
    ): Boolean {
        val userHome = getUserWebdavHome(userNameSpace)
        var legadoHome = userHome
        val _latestZipFilePath = latestZipFilePath ?: getLastBackFileFromWebdav(userNameSpace)
        if (_latestZipFilePath == null) {
            legadoHome = userHome + File.separator + "legado"
        } else if (_latestZipFilePath.indexOf("legado") > 0) {
            legadoHome = userHome + File.separator + "legado"
        }
        val backupFile = createUserBackup(userNameSpace, legadoHome, _latestZipFilePath)
        if (backupFile == null) return false
        applyWebdavBackupRetention(File(legadoHome), retention)
        return true
    }

    private fun applyWebdavBackupRetention(home: File, retention: Int) {
        if (retention <= 0) return
        val reg = Regex("^backup[0-9-]+\\.zip$", RegexOption.IGNORE_CASE)
        val backups = home.listFiles()
            ?.filter { it.isFile && reg.matches(it.name) }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenByDescending { it.name.lowercase(Locale.ROOT) }
                    .thenByDescending { it.name }
            )
            ?: return
        backups.drop(retention).forEach { runCatching { it.delete() } }
    }

    suspend fun createUserBackup(
        userNameSpace: String,
        backupDir: String,
        latestZipFilePath: String? = null
    ): File? {
        return userBackupMutex(userNameSpace).withLock {
            createUserBackupLocked(userNameSpace, backupDir, latestZipFilePath)
        }
    }

    private suspend fun createUserBackupLocked(
        userNameSpace: String,
        backupDir: String,
        latestZipFilePath: String?
    ): File? {
        val today = SimpleDateFormat("yyyy-MM-dd").format(System.currentTimeMillis())
        val descDirFile = File(
            getWorkDir("storage", "data", userNameSpace),
            ".backup-staging-${System.nanoTime()}"
        )
        val backupRoot = File(backupDir)
        var tempZip: File? = null
        descDirFile.deleteRecursively()
        try {
            if (!backupRoot.exists() && !backupRoot.mkdirs() && !backupRoot.exists()) {
                return null
            }
            if (!descDirFile.mkdirs() && !descDirFile.exists()) {
                return null
            }
            if (latestZipFilePath != null) {
                ZipUtils.unzipFileChecked(File(latestZipFilePath), descDirFile)
            }
            val syncDataFileList = arrayListOf(*backupFileNames)
            syncDataFileList.forEach { it ->
                val userDataFile = File(getWorkDir("storage", "data", userNameSpace, it))
                if (userDataFile.isFile) {
                    val backupFile = File(descDirFile, it)
                    backupFile.deleteRecursively()
                    // 与 saveStorage 共用文件级读写锁，避免 Windows 下定时备份复制时
                    // 并发 saveStorage 的 ATOMIC_MOVE 报“另一个程序正在使用此文件”。
                    withStorageReadLock(userDataFile) {
                        if (userDataFile.isFile) {
                            userDataFile.copyTo(backupFile, overwrite = true)
                        }
                    }
                }
            }
            val webdavBooksDir = File(getWorkDir("storage", "data", userNameSpace, "webdav", "books"))
            if (webdavBooksDir.isDirectory) {
                val backupBooksDir = File(descDirFile, "books")
                backupBooksDir.deleteRecursively()
                if (!webdavBooksDir.copyRecursively(backupBooksDir, overwrite = true)) {
                    return null
                }
            }
            tempZip = File.createTempFile("backup$today-", ".tmp", backupRoot)
            val children = descDirFile.listFiles()?.toList() ?: emptyList()
            if (!ZipUtils.zipFiles(children, tempZip, null)) {
                return null
            }
            if (!tempZip.isFile || tempZip.length() <= 3L) {
                return null
            }
            val target = File(backupRoot, "backup$today.zip")
            return if (replaceFileAtomically(tempZip, target)) target else null
        } catch (e: Exception) {
            logger.warn("创建用户备份失败 {}：{}", userNameSpace, e.toString())
        } finally {
            descDirFile.deleteRecursively()
            tempZip?.delete()
        }
        return null
    }

    suspend fun getLastBackFileFromWebdav(userNameSpace: String): String? {
        val userHome = getUserWebdavHome(userNameSpace)
        var legadoHome = File(userHome + File.separator + "legado")
        if (!legadoHome.exists()) {
            legadoHome = File(userHome)
        }
        if (!legadoHome.exists()) {
            return null
        }
        val zipFileReg = Regex("^backup[0-9-]+\\.zip$", RegexOption.IGNORE_CASE)
        return legadoHome.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && zipFileReg.matches(it.name) }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenByDescending { it.name.lowercase(Locale.ROOT) }
                    .thenByDescending { it.name }
            )
            ?.firstOrNull()
            ?.toString()
    }

    suspend fun bookSourceDebugSSE(context: RoutingContext) {
        val returnData = ReturnData()
        val response = context.response()
            .putHeader("Content-Type", "text/event-stream")
            .putHeader("Cache-Control", "no-cache")
            .setChunked(true)
        if (!checkAuth(context)) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(
                    returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"),
                    false
                ) + "\n\n"
            )
            return
        }
        if (!policyFor(context).feature("bookSourceDebug")) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("当前许可证未开启书源调试"), false) + "\n\n")
            return
        }
        val bookSourceUrl = context.queryParam("bookSourceUrl").firstOrNull() ?: ""
        val keyword = context.queryParam("keyword").firstOrNull() ?: ""
        if (bookSourceUrl.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("未配置书源"), false) + "\n\n"
            )
            return
        }
        if (keyword.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("请输入搜索关键词"), false) + "\n\n"
            )
            return
        }
        val userNameSpace = getUserNameSpace(context)
        val bookSourceString = getBookSourceStringBySourceURLOpt(bookSourceUrl, userNameSpace)
        if (bookSourceString.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setErrorMsg("未配置书源"), false) + "\n\n"
            )
            return
        }
        val requestJob = currentCoroutineContext()[Job]
        context.request().connection().closeHandler {
            logger.info("客户端已断开链接，停止 bookSourceDebugSSE")
            requestJob?.cancel()
        }
        logger.info("bookSourceDebugSSE bookSource: {} keyword: {}", bookSourceString, keyword)
        val debugger = Debugger { msg ->
            response.write("data: " + jsonEncode(mapOf("msg" to msg), false) + "\n\n")
        }
        val webBook = WebBook(bookSourceString, userNameSpace = userNameSpace)
        debugger.startDebug(webBook, keyword)
        response.write("event: end\n")
        response.end("data: " + jsonEncode(mapOf("end" to true), false) + "\n\n")
    }

    suspend fun cacheBookSSE(context: RoutingContext) {
        val returnData = ReturnData()
        val response = context.response()
            .putHeader("Content-Type", "text/event-stream")
            .putHeader("Cache-Control", "no-cache")
            .setChunked(true)
        if (!checkAuth(context)) {
            response.write("event: error\n")
            response.end(
                "data: " + jsonEncode(returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"), false) + "\n\n"
            )
            return
        }
        val cachePolicy = policyFor(context)
        if (!cachePolicy.feature("serverCache")) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("当前许可证未开启服务端缓存"), false) + "\n\n")
            return
        }
        var bookUrl: String
        var refresh: Int
        var concurrentCount: Int
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url") ?: context.bodyAsJson.getString("bookUrl") ?: ""
            refresh = context.bodyAsJson.getInteger("refresh", 0)
            concurrentCount = context.bodyAsJson.getInteger("concurrentCount", 24)
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            refresh = context.queryParam("refresh").firstOrNull().toIntOr(0)
            concurrentCount = context.queryParam("concurrentCount").firstOrNull().toIntOr(24)
        }
        if (bookUrl.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("请输入书籍链接"), false) + "\n\n")
            return
        }
        var userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("请先加入书架"), false) + "\n\n")
            return
        }
        if (bookInfo.isLocalBook()) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("本地书籍无需缓存"), false) + "\n\n")
            return
        }
        var bookSource = getBookSourceString(context, bookInfo.origin)
        if (bookSource.isNullOrEmpty()) {
            response.write("event: error\n")
            response.end("data: " + jsonEncode(returnData.setErrorMsg("未配置书源"), false) + "\n\n")
            return
        }
        var chapterList = getLocalChapterList(bookInfo, bookSource, userNameSpace = userNameSpace)

        val cachedChapterContentSet = Ref.ObjectRef<MutableSet<Int>>()
        cachedChapterContentSet.element = linkedSetOf()
        if (refresh <= 0) {
            cachedChapterContentSet.element = getCachedChapterContentSet(bookInfo, userNameSpace)
        }
        val localCacheDir = getChapterCacheDir(bookInfo, userNameSpace)
        val isEnd = Ref.BooleanRef()
        val successCount = Ref.IntRef()
        val failedCount = Ref.IntRef()
        context.request().connection().closeHandler { isEnd.element = true }
        concurrentCount = if (concurrentCount > 0) concurrentCount else 24
        if (cachePolicy.cacheBookConcurrency > 0) {
            concurrentCount = minOf(concurrentCount, cachePolicy.cacheBookConcurrency)
        }
        logger.info("cacheBookSSE concurrentCount: {} refresh: {}", concurrentCount, refresh)
        limitConcurrent(concurrentCount, 0, chapterList.size, handler = { it ->
            val chapterIndex = it
            if (!cachedChapterContentSet.element.contains(chapterIndex)) {
                val chapterInfo = chapterList[chapterIndex]
                var nextChapterUrl: String? = null
                if (chapterIndex + 1 < chapterList.size) {
                    val nextChapterInfo = chapterList[chapterIndex + 1]
                    nextChapterUrl = nextChapterInfo.url
                }
                try {
                    val content = WebBook(bookSource, appConfig.debugLog, userNameSpace = userNameSpace)
                        .getBookContent(bookInfo, chapterInfo, nextChapterUrl)
                    val chapterCacheFile =
                        File(localCacheDir.absolutePath + File.separator + chapterIndex + ".txt")
                    StorageQuotaPolicy.withUserLock(userNameSpace) {
                        if (
                            StorageQuotaPolicy.exceedsUserStorage(
                                cachePolicy,
                                File(getWorkDir("storage")),
                                userNameSpace,
                                content.toByteArray(Charsets.UTF_8).size.toLong(),
                                listOf(chapterCacheFile)
                            )
                        ) {
                            throw IllegalStateException(
                                "存储空间超过许可证允许的 ${cachePolicy.maxStorageMb} MB"
                            )
                        }
                        chapterCacheFile.writeText(content)
                    }
                    BookHelp.saveImages(
                        this,
                        BookSource.fromJson(bookSource).getOrNull() ?: BookSource(),
                        bookInfo, chapterInfo, content
                    ) { target, bytes ->
                        persistUserImageWithinQuota(
                            cachePolicy,
                            File(getWorkDir("storage")),
                            userNameSpace,
                            target,
                            bytes
                        )
                    }
                    successCount.element++
                    cachedChapterContentSet.element.add(chapterIndex)
                } catch (e: Exception) {
                    /*
                     * 一章失败只记一笔，**不能**当成「停止」。
                     *
                     * 原来这里是 `isEnd.element = true` —— 而 isEnd 是「客户端断开、
                     * 该停下来」的标志。两个语义混在一个变量上，后果是：
                     *
                     *   1. 只要有一章失败，末尾 `if (!isEnd.element)` 就不成立，
                     *      前端永远收不到 `event: end` —— 缓存跑完了也不提示「完成」
                     *   2. needContinue 改成每轮检查之后（本轮改动），一章失败会
                     *      直接中断后面所有章节的缓存
                     *
                     * 失败就是失败：failedCount++，接着跑下一章。
                     */
                    failedCount.element++
                    logger.warn("缓存章节失败 index={}：{}", chapterIndex, e.toString())
                }
            }
            chapterIndex
        }, needContinue = { list, loopCount ->
            if (isEnd.element) {
                false
            } else {
                val result = mapOf(
                    "cachedCount" to cachedChapterContentSet.element.size,
                    "successCount" to successCount.element,
                    "failedCount" to failedCount.element
                )
                response.write("data: " + jsonEncode(result, false) + "\n\n")
                /*
                 * 必须 flush。
                 *
                 * 实测：这本书 3099 章、后端跑了 139 批、每批都 write 了一条进度，
                 * 但客户端**一条都没收到** —— 全部堵到 response.end() 才一次性到达
                 * （收到 3 行，时间戳都是 +25.73s）。
                 *
                 * 前端 `message` 监听本来是拿 cachedCount 更新缓存进度的，
                 * 因为收不到，用户在整段缓存期间只看到一个「缓存中」的转圈，
                 * 不知道走了多少、还要多久。
                 */
                logger.info("Loop: {} list.size: {} result: {}", loopCount, list.size, result)
                true
            }
        })
        if (!isEnd.element) {
            response.write("event: end\n")
            response.end(
                "data: " + jsonEncode(
                    returnData.setData(
                        mapOf(
                            "cachedCount" to cachedChapterContentSet.element.size,
                            "successCount" to successCount.element,
                            "failedCount" to failedCount.element
                        )
                    ),
                    false
                ) + "\n\n"
            )
        }
    }

    suspend fun cacheBookOnServer(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val cachePolicy = policyFor(context)
        if (!cachePolicy.feature("serverCache")) {
            return returnData.setErrorMsg("当前许可证未开启服务端缓存")
        }
        val bookUrlList = context.bodyAsJson.getJsonArray("bookUrlList") ?: JsonArray()
        if (bookUrlList.size() <= 0) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val exceptionHandler = CoroutineExceptionHandler { _, ex ->
            logger.info("cacheBookOnServer error: {}", ex.message)
        }
        val userNameSpace = getUserNameSpace(context)
        launch(MDCContext() + Dispatchers.IO + exceptionHandler) {
            cacheBookOnServer(bookUrlList, userNameSpace, cachePolicy)
        }
        return returnData.setData("")
    }

    suspend fun cacheBookOnServer(
        bookUrlList: JsonArray,
        userNameSpace: String,
        policy: LicensePayload = LicenseService.policy()
    ) {
        val storageRoot = File(getWorkDir("storage"))
        for (i in 0 until bookUrlList.size()) {
            val bookUrl = bookUrlList.getString(i)
            val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
            if (bookInfo == null) {
                logger.info("未找到书籍信息: {}", bookUrl)
                continue
            }
            if (bookInfo.isLocalBook()) {
                logger.info("本地书籍跳过缓存: {}", bookUrl)
                continue
            }
            logger.info("开始缓存书籍: {}", bookInfo)
            val bookSource = getBookSourceStringBySourceURLOpt(bookInfo.origin, userNameSpace)
            if (bookSource.isNullOrEmpty()) {
                logger.info("未找到书源信息: {}", bookUrl)
                continue
            }
            val chapterList = getLocalChapterList(bookInfo, bookSource, false, userNameSpace)
            val cachedChapterContentSet = getCachedChapterContentSet(bookInfo, userNameSpace)
            val localCacheDir = getChapterCacheDir(bookInfo, userNameSpace)
            chapterLoop@ for (j in chapterList.indices) {
                if (!cachedChapterContentSet.contains(j)) {
                    val chapterIndex = j
                    val chapterInfo = chapterList[chapterIndex]
                    try {
                        var nextChapterUrl: String? = null
                        if (chapterIndex + 1 < chapterList.size) {
                            val nextChapterInfo = chapterList[chapterIndex + 1]
                            nextChapterUrl = nextChapterInfo.url
                        }
                        val content = WebBook(bookSource, appConfig.debugLog, userNameSpace = userNameSpace)
                            .getBookContent(bookInfo, chapterInfo, nextChapterUrl)
                        val chapterCacheFile =
                            File(localCacheDir.absolutePath + File.separator + chapterIndex + ".txt")
                        val persisted = StorageQuotaPolicy.withUserLock(userNameSpace) {
                            if (
                                StorageQuotaPolicy.exceedsUserStorage(
                                    policy,
                                    storageRoot,
                                    userNameSpace,
                                    content.toByteArray(Charsets.UTF_8).size.toLong(),
                                    listOf(chapterCacheFile)
                                )
                            ) {
                                return@withUserLock false
                            }
                            chapterCacheFile.writeText(content)
                            true
                        }
                        if (!persisted) {
                            logger.warn(
                                "存储空间不足，停止缓存 {}，许可证上限 {} MB",
                                bookInfo.bookUrl,
                                policy.maxStorageMb
                            )
                            break@chapterLoop
                        }
                        BookHelp.saveImages(
                            this,
                            BookSource.fromJson(bookSource).getOrNull() ?: BookSource(),
                            bookInfo, chapterInfo, content
                        ) { target, bytes ->
                            persistUserImageWithinQuota(
                                policy,
                                storageRoot,
                                userNameSpace,
                                target,
                                bytes
                            )
                        }
                        cachedChapterContentSet.add(chapterIndex)
                    } catch (e: Exception) {
                        logger.info("cacheBookOnServer error: {}", e.message)
                    }
                }
            }
            logger.info("缓存书籍完成: {}", bookInfo)
        }
    }

    suspend fun deleteBookCache(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("serverCache")) {
            return returnData.setErrorMsg("当前许可证未开启服务端缓存")
        }
        var bookUrl: String
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url")
                ?: context.bodyAsJson.getString("bookUrl") ?: ""
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
        }
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null) {
            return returnData.setErrorMsg("请先加入书架")
        }
        if (bookInfo.isLocalBook()) {
            return returnData.setErrorMsg("本地书籍无需删除缓存")
        }
        val localCacheDir = getChapterCacheDir(bookInfo, userNameSpace)
        localCacheDir.deleteRecursively()
        return returnData.setData("")
    }

    suspend fun textToSpeech(context: RoutingContext) {
        val response = context.response()
        if (!checkAuth(context)) {
            response.setStatusCode(403).end("未登录")
            return
        }
        val policy = policyFor(context)
        if (!policy.feature("tts")) {
            response.setStatusCode(403).end("当前许可证未开启朗读功能")
            return
        }
        val text = Ref.ObjectRef<String>()
        val type = Ref.ObjectRef<String>()
        var voice: String
        var pitch: String
        var rate: String
        var base64: String
        if (context.request().method() == HttpMethod.POST) {
            text.element = context.bodyAsJson.getString("text") ?: ""
            type.element = context.bodyAsJson.getString("type") ?: ""
            voice = context.bodyAsJson.getString("voice") ?: ""
            pitch = context.bodyAsJson.getString("pitch") ?: ""
            rate = context.bodyAsJson.getString("rate") ?: ""
            base64 = context.bodyAsJson.getString("base64") ?: ""
        } else {
            text.element = context.queryParam("text").firstOrNull() ?: ""
            type.element = context.queryParam("type").firstOrNull() ?: ""
            voice = context.queryParam("voice").firstOrNull() ?: ""
            pitch = context.queryParam("pitch").firstOrNull() ?: ""
            rate = context.queryParam("rate").firstOrNull() ?: ""
            base64 = context.queryParam("base64").firstOrNull() ?: ""
        }
        if (type.element.isNullOrEmpty()) {
            type.element = "edge"
        }
        if (text.element.isNullOrEmpty()) {
            response.setStatusCode(404).end("参数错误")
            return
        }
        val ttsType = type.element!!
        val ttsFeature = when (ttsType) {
            "edge" -> "ttsEdge"
            "textToSpeechCn" -> "ttsCn"
            else -> "ttsHttp"
        }
        if (!policy.feature(ttsFeature)) {
            response.setStatusCode(403).end("当前许可证未开启该朗读引擎")
            return
        }
        if (!LicenseService.tryConsumeTtsChars(
                key = getUserNameSpace(context) + "|" + (context.request().host() ?: ""),
                chars = text.element!!.length,
                dailyLimit = policy.maxTtsCharsPerDay
            )) {
            response.setStatusCode(429).end("已达到许可证规定的每日朗读字数上限")
            return
        }
        val exceptionHandler = CoroutineExceptionHandler { _, ex ->
            logger.info("tts error: {}", ex.message)
            response.setStatusCode(404).end()
        }
        val options = mapOf(
            "voice" to voice,
            "pitch" to pitch,
            "rate" to rate,
            "base64" to base64
        )
        launch(MDCContext() + Dispatchers.IO + exceptionHandler) {
            when (type.element) {
                "edge" -> ttsByEdge(response, text.element!!, options)
                "textToSpeechCn" -> ttsByTextToSpeechCn(response, text.element!!, options)
                else -> ttsByApi(response, text.element!!, getUserNameSpace(context), options)
            }
        }
    }

    suspend fun ttsByEdge(
        response: HttpServerResponse,
        text: String,
        options: Map<String, String>? = null
    ) {
        var voice = VoiceEnum.zh_CN_XiaoxiaoNeural
        var rate = "0"
        var pitch = "0%"
        if (options != null) {
            if ("voice" in options) {
                voice = VoiceEnum.fromSortName(options["voice"] as String)
                    ?: VoiceEnum.zh_CN_XiaoxiaoNeural
            }
            if ("rate" in options) {
                rate = (options["rate"] as String?) ?: "0"
            }
            if ("pitch" in options) {
                pitch = options["pitch"] + "%"
            }
        }
        val ts = TTSService.builder().build()
        val ssml = SSML.builder()
            .synthesisText(text)
            .voice(voice)
            .rate(rate)
            .pitch(pitch)
            .style(TtsStyleEnum.chat)
            .build()
        val mp3byte = ts.sendText(ssml)
        if (options != null && "1".equals(options["base64"])) {
            val returnData = ReturnData()
            response.putHeader("content-type", "application/json; charset=utf-8")
            returnData.setData(Base64.getEncoder().encodeToString(mp3byte))
            response.end(jsonEncode(returnData))
        } else {
            response.putHeader("Content-Type", "audio/mpeg")
            response.end(Buffer.buffer(mp3byte))
        }
    }

    fun getHttpTTSByName(name: String, userNameSpace: String): HttpTTS? {
        if (name.isEmpty()) {
            return null
        }
        val list = asJsonArray(getUserStorage(userNameSpace, "httpTTS"))
        if (list == null) {
            return null
        }
        for (i in 0 until list.size()) {
            val httpTTS = HttpTTS.fromJson(list.getJsonObject(i).toString()).getOrNull()
            if (httpTTS != null) {
                if (httpTTS.name.equals(name)) {
                    return httpTTS
                }
            }
        }
        return null
    }

    suspend fun ttsByApi(
        response: HttpServerResponse,
        text: String,
        userNameSpace: String,
        options: Map<String, String>? = null
    ) {
        val voice = options?.get("voice")
        if (voice.isNullOrEmpty()) {
            response.setStatusCode(404).end()
            return
        }
        val httpTTS = getHttpTTSByName(voice, userNameSpace)
        if (httpTTS == null) {
            response.setStatusCode(404).end()
            return
        }
        var speechRate = options?.get("rate")?.toDouble() ?: 1.0
        speechRate = 5 + (speechRate - 0.5) * 30
        val audio = HttpTtsEngine.fetch(httpTTS, text, speechRate.toInt())
        if (options != null && "1".equals(options["base64"])) {
            val returnData = ReturnData()
            response.putHeader("content-type", "application/json; charset=utf-8")
                .end(jsonEncode(returnData.setData(Base64.getEncoder().encodeToString(audio.bytes))))
        } else {
            response.putHeader("Content-Type", audio.contentType)
                .end(Buffer.buffer(audio.bytes))
        }
    }

    suspend fun getSpeakStream(
        httpTts: HttpTTS,
        speakText: String,
        speechRate: Int
    ): InputStream? {
        return try {
            HttpTtsEngine.fetch(httpTts, speakText, speechRate).bytes.inputStream()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun ttsByTextToSpeechCn(
        response: HttpServerResponse,
        text: String,
        options: Map<String, String>? = null
    ) {
        val map = mutableMapOf(
            "language" to "中文（普通话，简体）",
            "voice" to "zh-CN-XiaoxiaoNeural",
            "text" to text,
            "role" to "0",
            "style" to "0",
            "rate" to "0",
            "pitch" to "0",
            "kbitrate" to "audio-16khz-32kbitrate-mono-mp3",
            "silence" to "",
            "styledegree" to "1",
            "user_id" to "",
            "yzm" to ""
        )
        if (options != null) {
            map.putAll(options)
        }
        val multiMap = MultiMap.caseInsensitiveMultiMap()
        fun add(headers: MultiMap, key: String, value: String) {
            headers.add(key, value)
        }
        map.forEach(multiMap::add)
        val ttsUrl = "https://www.text-to-speech.cn/getSpeek.php"
        val result = awaitResult<HttpResponse<Buffer>> { handler ->
            webClient.postAbs(ttsUrl)
                .timeout(5000L)
                .putHeader("Origin", "https://www.text-to-speech.cn")
                .putHeader("Referer", "https://www.text-to-speech.cn/")
                .putHeader(
                    "User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36"
                )
                .sendForm(multiMap, handler)
        }
        logger.info("res: {}", result)
        if (result != null) {
            val jsonRes = result.bodyAsJsonObject()
            logger.info("jsonRes: {}", jsonRes)
            if (jsonRes != null && jsonRes.getString("download") != null) {
                response.setStatusCode(302)
                    .putHeader("Location", jsonRes.getString("download"))
                    .end()
            } else {
                response.setStatusCode(404).end()
            }
        } else {
            response.setStatusCode(404).end()
        }
    }

    fun getChapterCacheDir(bookInfo: Book, userNameSpace: String): File {
        val md5Encode = MD5Utils.md5Encode(bookInfo.bookUrl).toString()
        val localCacheDirPath =
            getWorkDir(
                "storage",
                "data",
                userNameSpace,
                SafePathSegment.forBook(bookInfo.name, bookInfo.author),
                md5Encode
            )
        val localCacheDir = File(localCacheDirPath)
        if (!localCacheDir.exists()) {
            localCacheDir.mkdirs()
        }
        return localCacheDir
    }

    fun getCachedChapterContentSet(bookInfo: Book, userNameSpace: String): MutableSet<Int> {
        val localCacheDir = getChapterCacheDir(bookInfo, userNameSpace)
        val cachedChapterContentSet: MutableSet<Int> = linkedSetOf()
        localCacheDir.listFiles().forEach { it ->
            if (!it.name.startsWith(".")) {
                if (it.name.endsWith(".txt")) {
                    cachedChapterContentSet.add(it.name.replace(".txt", "").toInt())
                }
            }
        }
        return cachedChapterContentSet
    }

    suspend fun getShelfBookWithCacheInfo(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("serverCache")) {
            return returnData.setErrorMsg("当前许可证未开启服务端缓存")
        }
        val userNameSpace = getUserNameSpace(context)
        val bookList = getBookShelfBooks(false, userNameSpace)
        val result: MutableList<Any> = arrayListOf()
        var i = 0
        while (i < bookList.size) {
            val bookInfo = bookList[i++]
            if (!bookInfo.isLocalBook()) {
                val cachedSet = getCachedChapterContentSet(bookInfo, userNameSpace)
                val bookInfoMap = bookInfo.toMap() as MutableMap<String, Any>
                bookInfoMap.put("cachedChapterCount", cachedSet.size)
                result.add(bookInfoMap)
            } else {
                result.add(bookInfo)
            }
        }
        return returnData.setData(result)
    }

    suspend fun exportBook(context: RoutingContext) {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            context.success(returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"))
            return
        }
        val bookUrl: String
        val isEpub: Int
        if (context.request().method() == HttpMethod.POST) {
            bookUrl = context.bodyAsJson.getString("url")
                ?: context.bodyAsJson.getString("bookUrl") ?: ""
            isEpub = context.bodyAsJson.getInteger("isEpub", 0)
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            isEpub = context.queryParam("isEpub").firstOrNull().toIntOr(0)
        }
        if (bookUrl.isNullOrEmpty()) {
            context.success(returnData.setErrorMsg("请输入书籍链接"))
            return
        }
        val exportPolicy = policyFor(context)
        val exportFeature = if (isEpub > 0) "exportEpub" else "exportTxt"
        if (!exportPolicy.feature(exportFeature)) {
            context.success(
                returnData.setErrorMsg(
                    if (isEpub > 0) "当前许可证未开启 EPUB 导出" else "当前许可证未开启 TXT 导出"
                )
            )
            return
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null) {
            context.success(returnData.setErrorMsg("请先加入书架"))
            return
        }
        if (bookInfo.isLocalBook() && (!bookInfo.isLocalTxt() || isEpub <= 0)) {
            val localFile = bookInfo.getLocalFile()
            context.response()
                .putHeader("Cache-Control", "300")
                .putHeader(
                    "Content-Disposition",
                    "attachment; filename=" + java.net.URLEncoder.encode(localFile.name, "UTF-8")
                )
                .sendFile(localFile.toString())
            return
        }
        val bookSource = getBookSourceString(context, bookInfo.origin) ?: ""
        if (!bookInfo.isLocalBook() && bookSource.isNullOrEmpty()) {
            context.success(returnData.setErrorMsg("未配置书源"))
            return
        }
        val exportDir = File(getWorkDir("storage", "assets", userNameSpace, "export"))
        val bookFile = if (isEpub > 0) {
            exportToEpub(exportDir, bookInfo, bookSource, userNameSpace)
        } else {
            exportToTxt(exportDir, bookInfo, bookSource, userNameSpace)
        }
        context.response()
            .putHeader("Cache-Control", "300")
            .putHeader(
                "Content-Disposition",
                "attachment; filename=" + java.net.URLEncoder.encode(bookFile.name, "UTF-8")
            )
            .sendFile(bookFile.toString())
    }

    suspend fun exportToTxt(
        exportDir: File,
        bookInfo: Book,
        bookSource: String,
        userNameSpace: String
    ): File {
        val filename = "《${bookInfo.name}》作者：${bookInfo.getRealAuthor()}.txt"
        val bookPath = FileUtils.getPath(exportDir, filename)
        val bookFile = FileUtils.createFileWithReplace(bookPath)
        getAllContents(bookInfo, bookSource, userNameSpace) { text, srcList ->
            bookFile.appendText(text, Charset.forName(appConfig.exportCharset))
        }
        return bookFile
    }

    private suspend fun getAllContents(
        book: Book,
        bookSourceString: String,
        userNameSpace: String,
        append: (String, ArrayList<Triple<String, Int, String>>?) -> Unit
    ) {
        val qy =
            "${book.name}\n作者：${book.getRealAuthor()}\n简介：${HtmlFormatter.format(book.getDisplayIntro())}"
        append(qy, null)
        val chapterList = getLocalChapterList(book, bookSourceString, false, userNameSpace)
        val localCacheDir = getChapterCacheDir(book, userNameSpace)
        chapterList.forEachIndexed { index, chapter ->
            val chapterCacheFile =
                File(localCacheDir.absolutePath + File.separator + index + ".txt")
            var content = ""
            if (!appConfig.exportNoChapterName) {
                content += chapter.title + '\n'
            }
            if (chapterCacheFile.exists()) {
                content += chapterCacheFile.readText() + '\n'
            } else {
                content += "暂无缓存内容。\n"
            }
            append("\n\n" + content, null)
        }
    }

    private suspend fun exportToEpub(
        exportDir: File,
        book: Book,
        bookSource: String,
        userNameSpace: String
    ): File {
        val filename = "《${book.name}》作者：${book.getRealAuthor()}.epub"
        val bookPath = FileUtils.getPath(exportDir, filename)
        val bookFile = FileUtils.createFileWithReplace(bookPath)
        val epubBook = EpubBook()
        epubBook.version = "2.0"
        setEpubMetadata(book, epubBook)
        setCover(book, epubBook, bookSource)
        val contentModel = setAssets(book, epubBook)
        setEpubContent(contentModel, book, epubBook, bookSource, userNameSpace)
        java.io.FileOutputStream(bookFile).use { out ->
            EpubWriter().write(epubBook, out)
        }
        return bookFile
    }

    private fun setAssets(book: Book, epubBook: EpubBook): String {
        epubBook.resources.add(
            Resource(
                BookController::class.java.getResource("/epub/fonts.css").readBytes(),
                "Styles/fonts.css"
            )
        )
        epubBook.resources.add(
            Resource(
                BookController::class.java.getResource("/epub/main.css").readBytes(),
                "Styles/main.css"
            )
        )
        epubBook.resources.add(
            Resource(
                BookController::class.java.getResource("/epub/logo.png").readBytes(),
                "Images/logo.png"
            )
        )
        epubBook.addSection(
            "封面", ResourceUtil.createPublicResource(
                book.name, book.getRealAuthor(), book.getDisplayIntro(),
                book.kind, book.wordCount,
                String(
                    BookController::class.java.getResource("/epub/cover.html").readBytes(),
                    Charsets.UTF_8
                ), "Text/cover.html"
            )
        )
        epubBook.addSection(
            "简介", ResourceUtil.createPublicResource(
                book.name, book.getRealAuthor(), book.getDisplayIntro(),
                book.kind, book.wordCount,
                String(
                    BookController::class.java.getResource("/epub/intro.html").readBytes(),
                    Charsets.UTF_8
                ), "Text/intro.html"
            )
        )
        return String(
            BookController::class.java.getResource("/epub/chapter.html").readBytes(),
            Charsets.UTF_8
        )
    }

    private suspend fun setCover(book: Book, epubBook: EpubBook, bookSourceString: String?) {
        val coverUrl = book.getDisplayCover()?.trim()
        if (coverUrl.isNullOrEmpty()) return
        if (isLocalCoverPath(coverUrl)) {
            val coverFile = resolveLocalExportCover(coverUrl) ?: return
            val byteArray = try {
                coverFile.readBytes()
            } catch (_: Exception) {
                return
            }
            if (!BookHelp.isImageBytes(byteArray)) return
            epubBook.coverImage = Resource(byteArray, "Images/cover.jpg")
            return
        }
        val md5Encode = MD5Utils.md5Encode(coverUrl).toString()
        val cacheDir = File(getWorkDir("storage", "cache"))
        val cachedFile = findCachedImage(
            cacheDir,
            md5Encode,
            BookHelp.getImageSuffix(coverUrl),
            getFileExt(coverUrl, "jpg")
        )
        if (cachedFile != null) {
            val byteArray = try {
                cachedFile.readBytes()
            } catch (_: Exception) {
                null
            }
            if (byteArray != null && BookHelp.isImageBytes(byteArray)) {
                epubBook.coverImage = Resource(byteArray, "Images/cover.jpg")
                return
            }
        }
        try {
            fetchCoverBytes(coverUrl, book, bookSourceString)?.let { bytes ->
                epubBook.coverImage = Resource(bytes, "Images/cover.jpg")
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun fetchCoverBytes(
        coverUrl: String,
        book: Book?,
        bookSource: String?
    ): ByteArray? {
        val parsedSource = bookSource?.let { BookSource.fromJson(it).getOrNull() }
        val dataUriBytes = DataUriUtils.decodeImage(coverUrl)
        val remoteUrl = resolveProtocolRelativeUrl(
            coverUrl,
            book?.bookUrl,
            book?.tocUrl,
            book?.origin
        )
        val rawBytes = dataUriBytes ?: run {
            if (!isHttpUrl(remoteUrl)) return null
            if (bookSource != null) {
                try {
                    AnalyzeUrl(
                        remoteUrl,
                        source = parsedSource
                    ).getByteArrayAwait()
                } catch (_: Exception) {
                    null
                }
            } else {
                try {
                    val result = awaitResult<HttpResponse<Buffer>> { handler ->
                        webClient.getAbs(remoteUrl).timeout(3000L).send(handler)
                    }
                    if (result.statusCode() in 200..299) result.bodyAsBuffer()?.bytes else null
                } catch (_: Exception) {
                    null
                }
            }
        } ?: return null
        val bytes = ImageDecoder.decodeCover(coverUrl, rawBytes, parsedSource, book)
        return bytes?.takeIf { BookHelp.isImageBytes(it) }
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", true) || url.startsWith("https://", true)

    private fun isLocalCoverPath(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        return url.startsWith("/") && !url.startsWith("//")
    }

    private fun resolveProtocolRelativeUrl(url: String, vararg bases: String?): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("//")) return trimmed
        var scheme = "http"
        for (base in bases) {
            val text = base?.trim() ?: continue
            if (text.startsWith("https://", true)) {
                scheme = "https"
                break
            }
            if (text.startsWith("http://", true)) {
                scheme = "http"
                break
            }
        }
        return "$scheme:$trimmed"
    }

    private fun findCachedImage(
        cacheDir: File,
        cacheKey: String,
        vararg preferredSuffixes: String?
    ): File? {
        val checked = HashSet<String>()
        fun check(rawSuffix: String?): File? {
            val suffix = rawSuffix?.trim()?.lowercase(Locale.ROOT) ?: return null
            if (!imageSuffixRegex.matches(suffix) || !checked.add(suffix)) return null
            val candidate = File(cacheDir, "$cacheKey.$suffix")
            return candidate.takeIf { BookHelp.isImageFile(it) }
        }
        for (suffix in preferredSuffixes) {
            check(suffix)?.let { return it }
        }
        for (suffix in BookHelp.knownImageSuffixes) {
            check(suffix)?.let { return it }
        }
        return null
    }

    /**
     * 与 /assets 的只读兼容规则保持一致：优先 storage/assets，
     * 主目录不存在或文件无效时回退 storage/data/assets；同时阻止 ../ 逃出资源目录。
     */
    private fun resolveLocalExportCover(coverUrl: String): File? {
        if (!isLocalCoverPath(coverUrl)) return null
        val candidates = arrayListOf<Pair<File, String>>()
        val storageRoot = canonicalOrAbsolute(File(getWorkDir("storage")))
        val primaryRelative = coverUrl.substring(1).replace("/", File.separator)
        if (primaryRelative.isNotEmpty()) {
            candidates.add(storageRoot to primaryRelative)
        }
        if (coverUrl.startsWith("/assets/")) {
            val legacyRoot = canonicalOrAbsolute(File(getWorkDir("storage", "data", "assets")))
            val legacyRelative = coverUrl.removePrefix("/assets/").replace("/", File.separator)
            if (legacyRelative.isNotEmpty()) {
                candidates.add(legacyRoot to legacyRelative)
            }
        }
        for ((root, relative) in candidates) {
            val file = try {
                File(root, relative).canonicalFile
            } catch (_: Exception) {
                continue
            }
            if (file.toPath().startsWith(root.toPath()) && BookHelp.isImageFile(file)) {
                return file
            }
        }
        return null
    }

    private fun canonicalOrAbsolute(file: File): File {
        return try {
            file.canonicalFile
        } catch (_: Exception) {
            file.absoluteFile
        }
    }

    private suspend fun setEpubContent(
        contentModel: String,
        book: Book,
        epubBook: EpubBook,
        bookSourceString: String,
        userNameSpace: String
    ) {
        val chapterList = getLocalChapterList(book, bookSourceString, false, userNameSpace)
        val localCacheDir = getChapterCacheDir(book, userNameSpace)
        chapterList.forEachIndexed { index, chapter ->
            var content = ""
            if (!appConfig.exportNoChapterName) {
                content += chapter.title + '\n'
            }
            if (book.isLocalTxt()) {
                content += LocalBook.getContent(book, chapter) ?: ""
            } else {
                val chapterCacheFile =
                    File(localCacheDir.absolutePath + File.separator + index + ".txt")
                if (chapterCacheFile.exists()) {
                    content += chapterCacheFile.readText() + '\n'
                } else {
                    content += "暂无缓存内容。\n"
                }
            }
            val content1 = fixPic(epubBook, book, content, chapter)
            val title = chapter.title
            epubBook.addSection(
                title, ResourceUtil.createChapterResource(
                    title.replace("🔒", ""),
                    content1, contentModel, "Text/chapter_$index.html"
                )
            )
        }
    }

    private fun fixPic(
        epubBook: EpubBook,
        book: Book,
        content: String,
        chapter: BookChapter
    ): String {
        val data = StringBuilder("")
        content.split("\n").forEach { text ->
            var text1 = text
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                val rawSrc = matcher.group(1) ?: continue
                val src = if (DataUriUtils.isDataUri(rawSrc)) {
                    rawSrc
                } else {
                    NetworkUtils.getAbsoluteURL(chapter.getAbsoluteURL(), rawSrc)
                }
                val vFile = BookHelp.getImage(book, src)
                if (BookHelp.isImageFile(vFile)) {
                    val originalHref = vFile.name
                    val href = "Images/$originalHref"
                    val fp = FileResourceProvider(vFile.parent)
                    val img = LazyResource(fp, href, originalHref)
                    epubBook.resources.add(img)
                    text1 = text1.replace(rawSrc, "../$href")
                }
            }
            data.append(text1).append("\n")
        }
        return data.toString()
    }

    private fun setEpubMetadata(book: Book, epubBook: EpubBook) {
        val metadata = Metadata()
        metadata.titles.add(book.name)
        metadata.authors.add(Author(book.getRealAuthor()))
        metadata.language = "zh"
        metadata.dates.add(Date())
        metadata.publishers.add("Legado")
        metadata.descriptions.add(book.getDisplayIntro())
        epubBook.metadata = metadata
    }

    suspend fun searchBookContent(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val bookSearchPolicy = policyFor(context)
        if (!bookSearchPolicy.feature("bookSearchContent")) {
            return returnData.setErrorMsg("当前许可证未开启书内搜索")
        }
        val bookUrl: String
        val keyword: String
        val lastIndex: Int
        val size: Int
        val lastQueryIndexInChapter: Int
        if (context.request().method() == HttpMethod.POST) {
            val body = try { context.bodyAsJson } catch (_: Exception) { null }
                ?: return returnData.setErrorMsg("参数错误")
            bookUrl = body.getString("url")
                ?: body.getString("bookUrl") ?: ""
            keyword = body.getString("keyword") ?: ""
            lastIndex = body.getInteger("lastIndex", 0) ?: 0
            size = body.getInteger("size", 20) ?: 20
            lastQueryIndexInChapter = body.getInteger("lastQueryIndexInChapter", -1) ?: -1
        } else {
            bookUrl = context.queryParam("url").firstOrNull() ?: ""
            keyword = context.queryParam("keyword").firstOrNull() ?: ""
            lastIndex = context.queryParam("lastIndex").firstOrNull().toIntOr(0)
            size = context.queryParam("size").firstOrNull().toIntOr(20)
            lastQueryIndexInChapter = context.queryParam("lastQueryIndexInChapter").firstOrNull().toIntOr(-1)
        }
        if (bookUrl.isEmpty()) {
            return returnData.setErrorMsg("请输入书籍链接")
        }
        if (keyword.isEmpty()) {
            return returnData.setErrorMsg("请输入搜索关键字")
        }
        var effectiveSize = if (size > 0) size else 20
        if (bookSearchPolicy.maxSearchResults > 0) {
            effectiveSize = minOf(effectiveSize, bookSearchPolicy.maxSearchResults)
        }
        val userNameSpace = getUserNameSpace(context)
        val bookInfo = getShelfBookByURL(bookUrl, userNameSpace)
        if (bookInfo == null) {
            return returnData.setErrorMsg("请先加入书架")
        }
        var bookSource: String? = null
        if (!bookInfo.isLocalBook()) {
            bookSource = getBookSourceString(context, bookInfo.origin)
            if (bookSource.isNullOrEmpty()) {
                return returnData.setErrorMsg("未配置书源")
            }
        }
        val chapterList = try {
            getLocalChapterList(bookInfo, bookSource ?: "", userNameSpace = userNameSpace)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!bookInfo.isLocalBook()) throw e
            logger.warn("书内搜索读取本地目录失败 {}：{}", bookInfo.bookUrl, e.toString())
            return returnData.setErrorMsg(localBookParseError(bookInfo, e))
        }
        if (lastIndex >= chapterList.size) {
            return returnData.setErrorMsg("没有更多了")
        }
        val resumeWithinChapter = lastQueryIndexInChapter >= 0 && lastIndex in chapterList.indices
        val startChapter = if (resumeWithinChapter) lastIndex else (lastIndex + 1).coerceAtLeast(0)
        val effectiveLastQueryIndex = if (resumeWithinChapter) lastQueryIndexInChapter else -1
        val isEnd = Ref.BooleanRef()
        val resultList: MutableList<SearchResult> = arrayListOf()
        context.request().connection().closeHandler { isEnd.element = true }
        logger.info(
            "searchBookContent keyword: {} lastIndex: {} lastQueryIndexInChapter: {}",
            keyword, lastIndex, lastQueryIndexInChapter
        )
        var currentIndex = startChapter
        var pageLastQueryIndex = -1
        var truncatedInChapter = false
        try {
            while (currentIndex < chapterList.size && !isEnd.element) {
                val chapter = chapterList[currentIndex]
                val minQueryIndex = if (currentIndex == startChapter) effectiveLastQueryIndex else -1
                val chapterResult = searchChapter(bookInfo, chapter, keyword, minQueryIndex)
                if (chapterResult.isEmpty()) {
                    currentIndex++
                    continue
                }
                val remaining = effectiveSize - resultList.size
                if (remaining <= 0) break
                if (chapterResult.size > remaining) {
                    resultList.addAll(chapterResult.take(remaining))
                    pageLastQueryIndex = resultList.last().queryIndexInChapter
                    truncatedInChapter = true
                    break
                } else {
                    resultList.addAll(chapterResult)
                }
                currentIndex++
                if (resultList.size >= effectiveSize) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!bookInfo.isLocalBook()) throw e
            logger.warn("书内搜索读取本地正文失败 {}：{}", bookInfo.bookUrl, e.toString())
            return returnData.setErrorMsg(localBookParseError(bookInfo, e))
        }
        val reachedBookEnd = !truncatedInChapter && currentIndex >= chapterList.size
        val nextChapterIndex = when {
            truncatedInChapter -> currentIndex
            reachedBookEnd -> chapterList.size
            else -> currentIndex - 1
        }
        val nextQueryIndex = if (truncatedInChapter) pageLastQueryIndex else -1
        return returnData.setData(
            mapOf(
                "list" to resultList,
                "lastIndex" to nextChapterIndex,
                "lastQueryIndexInChapter" to nextQueryIndex,
                "isEnd" to reachedBookEnd
            )
        )
    }

    suspend fun searchChapter(
        book: Book,
        chapter: BookChapter,
        query: String,
        minQueryIndexExclusive: Int = -1
    ): List<SearchResult> {
        val searchResultsWithinChapter: MutableList<SearchResult> = mutableListOf()
        val chapterContent = BookHelp.getContent(book, chapter)
        if (chapterContent != null) {
            val allPositions = searchPosition(chapterContent, query)
            val positions = allPositions.withIndex()
                .filter { it.value > minQueryIndexExclusive }
            logger.info(
                "positions: total={} after={} remaining={}",
                allPositions.size, minQueryIndexExclusive, positions.size
            )
            positions.forEach { indexed ->
                val index = indexed.index
                val position = indexed.value
                val construct = getResultAndQueryIndex(chapterContent, position, query)
                val result = SearchResult(
                    resultCountWithinChapter = index,
                    resultText = construct.second,
                    chapterTitle = chapter.title,
                    query = query,
                    chapterIndex = chapter.index,
                    queryIndexInResult = construct.first,
                    queryIndexInChapter = position
                )
                searchResultsWithinChapter.add(result)
            }
        }
        return searchResultsWithinChapter
    }

    private suspend fun searchPosition(mContent: String, pattern: String): List<Int> {
        val position: MutableList<Int> = mutableListOf()
        var index = mContent.indexOf(pattern)
        if (index >= 0) {
            while (index >= 0) {
                position.add(index)
                index = mContent.indexOf(pattern, index + 1)
            }
        }
        return position
    }

    private fun getResultAndQueryIndex(
        content: String,
        queryIndexInContent: Int,
        query: String
    ): Pair<Int, String> {
        val length = 20
        var po1 = queryIndexInContent - length
        var po2 = queryIndexInContent + query.length + length
        if (po1 < 0) {
            po1 = 0
        }
        if (po2 > content.length) {
            po2 = content.length
        }
        val queryIndexInResult = queryIndexInContent - po1
        val newText = content.substring(po1, po2)
        return queryIndexInResult to newText
    }

    suspend fun backupToMongodb(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("mongoBackup")) {
            return returnData.setErrorMsg("当前许可证未开启 MongoDB 备份功能")
        }
        if (!MongoManager.isInit()) {
            return returnData.setErrorMsg("请先设置 mongoUri")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val storageRoot = File(getWorkDir("storage"))
        val layout = MongoBackupLayout(storageRoot, backupFileNames.toList())
        val namespaces = linkedSetOf("default")
        if (appConfig.secure) {
            var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
            val userMapJson = asJsonObject(getStorage("data", "users"))
            if (userMapJson != null) {
                userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
            }
            userMap.forEach { it ->
                try {
                    val ns = it.value.getOrDefault("username", "") as String? ?: ""
                    if (ns.isNotEmpty() && layout.isSafeNamespace(ns)) {
                        namespaces.add(ns)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
        for ((mongoPath, content) in layout.collectSnapshot(namespaces)) {
            if (!saveMongoFile(mongoPath, content, durable = true)) {
                return returnData.setErrorMsg("MongoDB 备份失败: $mongoPath")
            }
        }
        return returnData.setData("")
    }

    suspend fun restoreFromMongodb(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!policyFor(context).feature("mongoBackup")) {
            return returnData.setErrorMsg("当前许可证未开启 MongoDB 备份功能")
        }
        if (!MongoManager.isInit()) {
            return returnData.setErrorMsg("请先设置 mongoUri")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val storageRoot = File(getWorkDir("storage"))
        val layout = MongoBackupLayout(storageRoot, backupFileNames.toList())
        val namespaces = linkedSetOf("default")
        if (readMongoFile(layout.usersMongoPath()) != null) {
            val usersFile = layout.usersDataFile()
            if (usersFile.exists()) {
                usersFile.delete()
            }
            getStorage("data", "users")
        }
        if (appConfig.secure) {
            var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
            val userMapJson = asJsonObject(getStorage("data", "users"))
            if (userMapJson != null) {
                userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
            }
            userMap.forEach {
                try {
                    val ns = it.value.getOrDefault("username", "") as String? ?: ""
                    if (ns.isNotEmpty() && layout.isSafeNamespace(ns)) {
                        namespaces.add(ns)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
        for (userNameSpace in namespaces) {
            if (!layout.isSafeNamespace(userNameSpace)) continue
            for (fileName in backupFileNames) {
                val mongoPath = layout.namespaceMongoPath(userNameSpace, fileName)
                if (readMongoFile(mongoPath) == null) continue
                val file = layout.namespaceDataFile(userNameSpace, fileName)
                if (file.exists()) {
                    file.delete()
                }
                getStorage("data", userNameSpace, fileName.removeSuffix(".json"))
            }
        }
        return returnData.setData("")
    }
}
