package com.htmake.reader.license

import com.htmake.reader.config.AppConfig
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.utils.getStorageFile
import com.htmake.reader.utils.saveStorage
import java.io.File
import java.net.InetAddress
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

object LicenseService {

    private const val LICENSE_FILE_NAME = "license"
    private const val LICENSE_EXT = ".key"
    private const val BACKUP_NAME = "license.backup.json"

    private sealed class TokenRead {
        object Missing : TokenRead()
        data class Present(val token: String) : TokenRead()
        data class Error(val message: String) : TokenRead()
    }

    data class InstallResult(
        val ok: Boolean,
        val message: String,
        val status: LicenseStatusView
    )

    private data class RateWindow(val timestamps: ArrayDeque<Long> = ArrayDeque())
    private data class DailyCounter(var day: Long = 0L, var value: Long = 0L)

    private val verificationLock = Any()
    @Volatile private var cachedToken: String = ""
    @Volatile private var cachedVerification: LicenseToken.VerifyResult? = null

    private val rateWindows = ConcurrentHashMap<String, RateWindow>()
    private val dailyCounters = ConcurrentHashMap<String, DailyCounter>()

    private val currentVersion: String by lazy {
        runCatching {
            val stream = LicenseService::class.java.getResourceAsStream("/reader-version.properties")
                ?: error("missing reader-version.properties")
            stream.use {
                val properties = Properties()
                properties.load(it)
                properties.getProperty("version", "").trim()
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "3.2.29"
    }

    fun inspect(host: String? = null, now: Long = System.currentTimeMillis()): LicenseStatusView {
        val appConfig = runCatching { SpringContextUtils.getBean("appConfig", AppConfig::class.java) }.getOrNull()
        val baseline = LicenseDefaults.baseline(appConfig)
        val deviceResult = runCatching { DeviceIdentityProvider.getOrCreate() }
        val deviceId = deviceResult.getOrNull()?.deviceId
        val deviceError = deviceResult.exceptionOrNull()?.let { safeMessage(it) }
        return when (val read = readInstalledToken()) {
            TokenRead.Missing -> missingState(baseline, deviceId, deviceError, host)
            is TokenRead.Error -> LicenseStatusView(
                status = "invalid_format",
                message = read.message,
                licensed = false,
                verified = false,
                source = "installed",
                currentDeviceId = deviceId,
                deviceKeyError = deviceError,
                host = host,
                policy = baseline
            )
            is TokenRead.Present -> evaluate(read.token, host, now, baseline, deviceId, deviceError, "installed")
        }
    }

    fun install(token: String, host: String? = null, now: Long = System.currentTimeMillis()): InstallResult {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            return InstallResult(false, "请输入许可证令牌", inspect(host, now))
        }
        val appConfig = runCatching { SpringContextUtils.getBean("appConfig", AppConfig::class.java) }.getOrNull()
        val baseline = LicenseDefaults.baseline(appConfig)
        val deviceResult = runCatching { DeviceIdentityProvider.getOrCreate() }
        val deviceId = deviceResult.getOrNull()?.deviceId
        val deviceError = deviceResult.exceptionOrNull()?.let { safeMessage(it) }
        val candidate = evaluate(trimmed, host, now, baseline, deviceId, deviceError, "installed")
        if (!candidate.licensed) {
            return InstallResult(false, candidate.message, inspect(host, now))
        }
        saveStorage("data", LICENSE_FILE_NAME, value = trimmed, ext = LICENSE_EXT)
        synchronized(verificationLock) {
            cachedToken = trimmed
            cachedVerification = LicenseToken.VerifyResult.Ok(
                candidate.keyId ?: LicenseToken.KEY_ID,
                candidate.license ?: error("validated license missing payload"),
                trimmed
            )
        }
        val installed = inspect(host, now)
        return InstallResult(true, "许可证已更新并生效", installed)
    }

    fun remove(host: String? = null): LicenseStatusView {
        val appConfig = runCatching { SpringContextUtils.getBean("appConfig", AppConfig::class.java) }.getOrNull()
        val storageDir = getStorageFile("data", LICENSE_FILE_NAME, ext = LICENSE_EXT).parentFile
        File(storageDir, "$LICENSE_FILE_NAME$LICENSE_EXT").delete()
        File(storageDir, BACKUP_NAME).delete()
        synchronized(verificationLock) {
            cachedToken = ""
            cachedVerification = null
        }
        val baselineState = missingState(
            LicenseDefaults.baseline(appConfig),
            runCatching { DeviceIdentityProvider.getOrCreate().deviceId }.getOrNull(),
            runCatching { DeviceIdentityProvider.getOrCreate() }.exceptionOrNull()?.let { safeMessage(it) },
            host
        )
        return baselineState
    }

    fun policy(host: String? = null, now: Long = System.currentTimeMillis()): LicensePayload =
        inspect(host, now).policy

    fun featureEnabled(feature: String, host: String? = null): Boolean = policy(host).feature(feature)

    fun effectiveLimit(configured: Int, policyLimit: Int): Int {
        if (policyLimit <= 0) return if (configured <= 0) 0 else configured
        if (configured <= 0) return policyLimit
        return minOf(configured, policyLimit)
    }

    fun userLimit(policy: LicensePayload): Int {
        if (!policy.feature("multiUser")) return 1
        return if (policy.userMaxLimit <= 0) Int.MAX_VALUE else policy.userMaxLimit
    }

    fun effectiveMinPasswordLength(policy: LicensePayload, appConfig: AppConfig?): Int {
        val configured = appConfig?.minUserPasswordLength?.takeIf { it >= 4 } ?: LicenseDefaults.MIN_PASSWORD_LENGTH
        return maxOf(configured, policy.minPasswordLength, 4)
    }

    fun hostAllowed(patterns: List<String>, queryHost: String?): Boolean {
        if (queryHost.isNullOrBlank()) return true
        val query = normalizeQueryHost(queryHost)
        if (query.isEmpty()) return false
        for (rawPattern in patterns) {
            val pattern = rawPattern.trim().lowercase().trimEnd('.')
            if (pattern == "*" || pattern.isEmpty()) return true
            val patternHasPort = hasExplicitPort(pattern)
            val patternHost = stripPort(pattern)
            val queryHostPart = stripPort(query)
            val matched = if (patternHost.startsWith("*.")) {
                val base = patternHost.removePrefix("*.")
                queryHostPart == base || queryHostPart.endsWith(".$base")
            } else {
                patternHost == queryHostPart
            }
            if (matched && (!patternHasPort || explicitPort(pattern) == explicitPort(query))) return true
        }
        return false
    }

    fun originAllowed(policy: LicensePayload, origin: String?): Boolean {
        if (origin.isNullOrBlank()) return true
        val origins = policy.allowedOrigins
        if (origins.isEmpty() || "*" in origins) return true
        val candidate = origin.trim().lowercase().trimEnd('/')
        val scheme = candidate.substringBefore("://", "")
        val candidateHost = if (scheme.isEmpty()) "" else candidate.substringAfter("://").substringBefore('/')
        for (raw in origins) {
            val pattern = raw.trim().lowercase().trimEnd('/')
            if (pattern == "*" || pattern == candidate) return true
            val pScheme = pattern.substringBefore("://", "")
            if (pScheme != scheme) continue
            val pHost = pattern.substringAfter("://", "").substringBefore('/')
            if (pHost.startsWith("*.")) {
                val base = pHost.removePrefix("*.")
                if (candidateHost == base || candidateHost.endsWith(".$base")) return true
            }
        }
        return false
    }

    fun ipAllowed(policy: LicensePayload, ip: String?): Boolean {
        val patterns = policy.allowedIps
        if (patterns.isEmpty() || "*" in patterns) return true
        return matchesIpAllowlist(patterns, ip)
    }

    /**
     * 严格按直连 IP 或 CIDR 列表匹配（不触发 DNS 解析）。
     * 与 [ipAllowed] 区别：空列表返回 `false`，供可信反代白名单等显式配置复用。
     */
    fun matchesIpAllowlist(patterns: List<String>, ip: String?): Boolean {
        if (patterns.isEmpty()) return false
        if ("*" in patterns) return true
        val address = parseIp(ip) ?: return false
        for (item in patterns) {
            if (item == "*") return true
            val slash = item.indexOf('/')
            val networkText = if (slash >= 0) item.substring(0, slash) else item
            val prefix = if (slash >= 0) item.substring(slash + 1).toIntOrNull() ?: -1 else -1
            val candidate = parseIp(networkText) ?: continue
            if (candidate.address.size != address.address.size) continue
            if (slash < 0) {
                if (candidate.address.contentEquals(address.address)) return true
                continue
            }
            if (prefix !in 0..(candidate.address.size * 8)) continue
            if (prefixMatches(address.address, candidate.address, prefix)) return true
        }
        return false
    }

    fun tryConsumeApiRequest(key: String, limitPerMinute: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (limitPerMinute <= 0) return true
        val window = rateWindows.computeIfAbsent(key) { RateWindow() }
        synchronized(window) {
            val cutoff = now - 60_000L
            while (window.timestamps.isNotEmpty() && window.timestamps.first() <= cutoff) {
                window.timestamps.removeFirst()
            }
            if (window.timestamps.size >= limitPerMinute) return false
            window.timestamps.addLast(now)
            return true
        }
    }

    fun tryConsumeTtsChars(key: String, chars: Int, dailyLimit: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (dailyLimit <= 0 || chars <= 0) return true
        val day = now / 86_400_000L
        val counter = dailyCounters.computeIfAbsent(key) { DailyCounter(day, 0L) }
        synchronized(counter) {
            if (counter.day != day) {
                counter.day = day
                counter.value = 0L
            }
            if (counter.value + chars > dailyLimit) return false
            counter.value += chars
            return true
        }
    }

    fun clientVersion(): String = currentVersion

    /**
     * Numeric-core floor check used by `minClientVersion`.
     * `-` / `+` suffixes are build or channel labels and do not truncate the
     * dotted numeric segment that precedes them.
     */
    internal fun clientVersionAtLeast(current: String, required: String): Boolean =
        compareVersions(current, required) >= 0

    fun uploadLimitExceeded(policy: LicensePayload, bytes: Long): Boolean {
        val limit = policy.maxUploadSizeMb
        return limit > 0 && bytes > limit.toLong() * 1024L * 1024L
    }

    fun storageLimitExceeded(policy: LicensePayload, directory: File, incomingBytes: Long = 0L): Boolean {
        val limit = policy.maxStorageMb
        if (limit <= 0) return false
        return directorySizeBytes(directory) + incomingBytes.coerceAtLeast(0L) > limit.toLong() * 1024L * 1024L
    }

    fun directorySizeBytes(directory: File): Long {
        if (!directory.exists()) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(directory)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            try {
                if (java.nio.file.Files.isSymbolicLink(current.toPath())) continue
                if (current.isDirectory) {
                    current.listFiles()?.forEach { stack.addLast(it) }
                } else if (current.isFile) {
                    total += current.length().coerceAtLeast(0L)
                }
            } catch (_: Exception) {
            }
        }
        return total
    }

    private fun evaluate(
        token: String,
        host: String?,
        now: Long,
        baseline: LicensePayload,
        deviceId: String?,
        deviceError: String?,
        source: String
    ): LicenseStatusView {
        val verification = verifyCached(token)
        if (verification is LicenseToken.VerifyResult.Bad) {
            return LicenseStatusView(
                status = verification.code,
                message = verification.message,
                licensed = false,
                verified = false,
                source = source,
                currentDeviceId = deviceId,
                deviceKeyError = deviceError,
                host = host,
                policy = baseline
            )
        }
        val ok = verification as LicenseToken.VerifyResult.Ok
        val payload = ok.payload
        val hostValid = hostAllowed(payload.hosts, host)
        val anyDevice = "*" in payload.deviceKeys
        val deviceValid = anyDevice || (deviceId != null && deviceId in payload.deviceKeys)
        /*
         * instances 是允许的设备实例数：签发时绑定设备数不能超过它。
         * 读到这里也复核一次，防止手工构造或旧签发端产生的自相矛盾令牌。
         */
        val bindingConsistent = payload.instances <= 0 || anyDevice || payload.deviceKeys.size <= payload.instances
        val expiresAt = payload.expiresAt
        val graceMs = payload.graceSeconds.coerceAtLeast(0L) * 1000L
        val graceEnd = if (expiresAt > 0L) expiresAt + graceMs else 0L
        val expired = expiresAt > 0L && now > graceEnd
        val inGrace = expiresAt > 0L && now > expiresAt && now <= graceEnd
        val notYetValid = payload.notBefore > 0L && now < payload.notBefore
        val clientTooOld = payload.minClientVersion.isNotEmpty() &&
            !clientVersionAtLeast(currentVersion, payload.minClientVersion)

        val (status, message) = when {
            notYetValid -> "not_yet_valid" to "许可证尚未生效（生效时间 ${payload.notBefore}）"
            expired -> "expired" to "许可证已过期，当前回退为未授权公共基线"
            clientTooOld -> "client_too_old" to "许可证要求 Reader $currentVersion 以上版本（最低 ${payload.minClientVersion}）"
            !hostValid -> "host_mismatch" to "许可证未授权当前主机：${host.orEmpty().ifEmpty { "未知" }}"
            !bindingConsistent -> "invalid_binding" to
                "许可证绑定设备数 ${payload.deviceKeys.size} 超过 instances=${payload.instances}"
            !deviceValid -> {
                if (deviceError != null) {
                    "device_key_error" to "无法读取本机设备密钥：$deviceError"
                } else {
                    "device_mismatch" to "许可证未绑定当前设备：${deviceId ?: "未知"}"
                }
            }
            else -> "valid" to if (inGrace) "许可证已到期，但处于 ${payload.graceSeconds} 秒宽限期内" else "许可证有效"
        }
        val licensed = status == "valid"
        val expiresIn = when {
            expiresAt <= 0L -> -1L
            licensed && !inGrace -> ((expiresAt - now).coerceAtLeast(0L) / 1000L)
            else -> 0L
        }
        val graceRemaining = if (inGrace) ((graceEnd - now).coerceAtLeast(0L) / 1000L) else 0L
        val daysRemaining = when {
            expiresAt <= 0L -> -1L
            licensed && !inGrace -> ceil(((expiresAt - now).coerceAtLeast(0L)).toDouble() / 86_400_000.0).toLong()
            else -> 0L
        }
        val renewalDue = licensed && !inGrace && expiresAt > 0L && daysRemaining >= 0L &&
            payload.renewalReminderDays >= 0 && daysRemaining <= payload.renewalReminderDays.toLong()
        val renewalNote = if (renewalDue) {
            "；许可证将在 ${daysRemaining} 天内到期" +
                if (payload.renewalUrl.isNotBlank()) "，续期：${payload.renewalUrl}" else ""
        } else ""
        return LicenseStatusView(
            status = status,
            message = message + renewalNote,
            licensed = licensed,
            verified = true,
            source = source,
            keyId = ok.keyId,
            currentDeviceId = deviceId,
            deviceKeyError = deviceError,
            host = host,
            hostValid = hostValid,
            deviceValid = deviceValid,
            inGrace = licensed && inGrace,
            expiresInSeconds = expiresIn,
            graceRemainingSeconds = graceRemaining,
            daysRemaining = daysRemaining,
            renewalDue = renewalDue,
            renewalUrl = payload.renewalUrl,
            license = payload,
            policy = if (licensed) payload else baseline
        )
    }

    private fun missingState(
        baseline: LicensePayload,
        deviceId: String?,
        deviceError: String?,
        host: String?
    ): LicenseStatusView = LicenseStatusView(
        status = "missing",
        message = if (baseline.userMaxLimit <= 0) {
            "未安装许可证，当前使用未授权公共基线"
        } else {
            "未安装许可证，当前使用未授权公共基线：全部功能可用，最多 ${baseline.userMaxLimit} 个用户"
        },
        licensed = false,
        verified = false,
        source = "none",
        currentDeviceId = deviceId,
        deviceKeyError = deviceError,
        host = host,
        hostValid = hostAllowed(baseline.hosts, host),
        deviceValid = true,
        policy = baseline
    )

    private fun verifyCached(token: String): LicenseToken.VerifyResult {
        cachedVerification?.let { if (cachedToken == token) return it }
        synchronized(verificationLock) {
            cachedVerification?.let { if (cachedToken == token) return it }
            val result = LicenseToken.verify(token)
            cachedToken = token
            cachedVerification = result
            return result
        }
    }

    private fun readInstalledToken(): TokenRead {
        return try {
            val file = getStorageFile("data", LICENSE_FILE_NAME, ext = LICENSE_EXT)
            if (!file.isFile) return TokenRead.Missing
            if (file.length() > LicenseToken.MAX_TOKEN_BYTES.toLong()) {
                return TokenRead.Error("许可证文件过大")
            }
            val raw = file.readText(Charsets.UTF_8).trim()
            if (raw.isEmpty()) TokenRead.Missing else TokenRead.Present(raw)
        } catch (e: Exception) {
            TokenRead.Error("读取许可证文件失败：${safeMessage(e)}")
        }
    }

    private fun normalizeQueryHost(raw: String): String {
        var value = raw.trim().lowercase().trimEnd('.')
        if (value.startsWith("http://")) value = value.removePrefix("http://")
        if (value.startsWith("https://")) value = value.removePrefix("https://")
        value = value.substringBefore('/')
        return value
    }

    private fun hasExplicitPort(pattern: String): Boolean {
        if (pattern.startsWith("[")) return pattern.contains("]:" )
        return pattern.count { it == ':' } == 1
    }

    private fun stripPort(value: String): String {
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            return if (end >= 0) value.substring(0, end + 1) else value
        }
        return value.substringBefore(':')
    }

    private fun explicitPort(value: String): String? {
        if (value.startsWith("[")) {
            val closing = value.indexOf(']')
            return if (closing >= 0 && value.startsWith(":", closing + 1)) {
                value.substring(closing + 2)
            } else {
                null
            }
        }
        return if (value.count { it == ':' } == 1) value.substringAfter(':') else null
    }

    private fun parseIp(value: String?): InetAddress? {
        if (value.isNullOrBlank()) return null
        if (!Regex("^[0-9a-fA-F:.]+$").matches(value)) return null
        return runCatching { InetAddress.getByName(value) }.getOrNull()
    }

    private fun prefixMatches(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
        var bits = prefix
        for (i in a.indices) {
            if (bits <= 0) return true
            val take = minOf(bits, 8)
            val mask = (0xFF shl (8 - take)) and 0xFF
            if ((a[i].toInt() and mask) != (b[i].toInt() and mask)) return false
            bits -= take
        }
        return true
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = numericVersionParts(left)
        val b = numericVersionParts(right)
        val size = maxOf(a.size, b.size, 1)
        for (i in 0 until size) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av < bv) return -1
            if (av > bv) return 1
        }
        return 0
    }

    private fun numericVersionParts(value: String): List<Int> {
        val core = value.takeWhile { it != '-' && it != '+' }
        return core.split('.').mapNotNull { it.toIntOrNull() }
    }

    private fun safeMessage(error: Throwable): String {
        val message = error.message?.trim()
        return if (!message.isNullOrEmpty()) message else error.javaClass.simpleName
    }
}
