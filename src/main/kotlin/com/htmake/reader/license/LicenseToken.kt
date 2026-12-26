package com.htmake.reader.license

import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * RL2 离线许可证验签。
 *
 * 格式：RL2.<kid>.<payload_b64url>.<signature_b64url>
 * 签名对象：ASCII 文本 `RL2.<kid>.<payload_b64url>`。
 * Reader 只保存公钥；没有任何签发、私钥解密、RSA 或远程校验能力。
 */
object LicenseToken {

    const val PROTOCOL_PREFIX = "RL2"
    const val KEY_ID = "reader-2026-01"
    const val PUBLIC_KEY_SPKI_BASE64 =
        "MCowBQYDK2VwAyEAP4PiTCTleVFnTkq//5KlFMQpj0chM4C7TlvyEuRRm8I="

    private val BUILTIN_KEYS: Map<String, String> = mapOf(
        KEY_ID to PUBLIC_KEY_SPKI_BASE64
    )

    const val MAX_TOKEN_BYTES = 262_144
    private const val MAX_PAYLOAD_BYTES = 131_072
    private val KID_RE = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val B64U_RE = Regex("^[A-Za-z0-9_-]+$")

    sealed class VerifyResult {
        data class Ok(
            val keyId: String,
            val payload: LicensePayload,
            val token: String
        ) : VerifyResult()

        data class Bad(
            val code: String,
            val message: String
        ) : VerifyResult()
    }

    fun builtInKeyIds(): Set<String> = BUILTIN_KEYS.keys

    fun verify(token: String): VerifyResult {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return VerifyResult.Bad("invalid_format", "许可证内容为空")
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_TOKEN_BYTES) {
            return VerifyResult.Bad("invalid_format", "许可证文件过大")
        }
        if (!trimmed.startsWith("$PROTOCOL_PREFIX.")) {
            return if (trimmed.startsWith("{") || !trimmed.contains('.')) {
                VerifyResult.Bad("legacy", "旧格式许可证已停用，请使用新的 RL2 许可证")
            } else {
                VerifyResult.Bad("invalid_format", "许可证不是 RL2 格式")
            }
        }
        val parts = trimmed.split('.')
        if (parts.size != 4 || parts[0] != PROTOCOL_PREFIX || !KID_RE.matches(parts[1])) {
            return VerifyResult.Bad("invalid_format", "RL2 许可证格式错误")
        }
        val keyId = parts[1]
        val payloadB64 = parts[2]
        val signatureB64 = parts[3]
        val payloadBytes = decodeB64u(payloadB64)
            ?: return VerifyResult.Bad("invalid_format", "许可证 payload 编码错误")
        val signature = decodeB64u(signatureB64)
            ?: return VerifyResult.Bad("invalid_format", "许可证签名编码错误")
        if (payloadBytes.size > MAX_PAYLOAD_BYTES) {
            return VerifyResult.Bad("invalid_format", "许可证 payload 过大")
        }
        if (signature.size != 64) {
            return VerifyResult.Bad("invalid_signature", "许可证签名长度错误")
        }
        val publicKeyB64 = BUILTIN_KEYS[keyId]
            ?: return VerifyResult.Bad("unknown_key", "未知的签发密钥标识：$keyId")
        val signingInput = "$PROTOCOL_PREFIX.$keyId.$payloadB64".toByteArray(Charsets.US_ASCII)
        val signatureValid = try {
            val publicKey = KeyFactory.getInstance("Ed25519").generatePublic(
                X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64))
            )
            Signature.getInstance("Ed25519").run {
                initVerify(publicKey)
                update(signingInput)
                verify(signature)
            }
        } catch (_: Exception) {
            false
        }
        if (!signatureValid) {
            return VerifyResult.Bad("invalid_signature", "许可证签名校验失败")
        }
        return try {
            val jsonText = decodeUtf8Strict(payloadBytes)
            val payload = LicensePayloadParser.parse(JsonObject(jsonText))
            VerifyResult.Ok(keyId, payload, trimmed)
        } catch (e: LicenseFormatException) {
            VerifyResult.Bad("invalid_payload", e.message ?: "许可证字段不合法")
        } catch (_: Exception) {
            VerifyResult.Bad("invalid_payload", "许可证内容无法解析")
        }
    }

    private fun decodeB64u(value: String): ByteArray? {
        if (value.isEmpty() || value.length % 4 == 1 || !B64U_RE.matches(value)) return null
        return try {
            val decoded = Base64.getUrlDecoder().decode(value)
            val canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(decoded)
            if (canonical != value) null else decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }
}

internal class LicenseFormatException(message: String) : Exception(message)

/**
 * payload 的严格解析器：未知顶层字段、未知 feature、类型错误、超长值全部拒绝。
 */
internal object LicensePayloadParser {

    private val HOST_RE = Regex("^(\\*|(?:\\*\\.)?[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?|\\[[0-9a-f:]+])(?::\\d{1,5})?$", RegexOption.IGNORE_CASE)
    private val DEVICE_RE = Regex("^(\\*|dk-[A-Za-z0-9_-]{20,128})$")
    private val VERSION_RE = Regex("^\\d+(?:\\.\\d+){0,3}(?:[-+][A-Za-z0-9.-]+)?$")
    private val ORIGIN_RE = Regex("^(\\*|https?://(?:\\*\\.)?[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?(?::\\d{1,5})?)$", RegexOption.IGNORE_CASE)
    private val EMAIL_RE = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun parse(obj: JsonObject): LicensePayload {
        val unknown = obj.fieldNames().filter { it !in LicenseSchema.KNOWN_PAYLOAD_KEYS }
        if (unknown.isNotEmpty()) {
            throw LicenseFormatException("许可证包含未知字段：${unknown.joinToString(",")}")
        }

        val version = int(obj, "v", 2, 1, 2)
        if (version != 2) throw LicenseFormatException("只支持 RL2 v2 许可证")

        val id = string(obj, "id", "", 128).trim()
        if (id.isEmpty()) throw LicenseFormatException("许可证缺少 id")
        val type = string(obj, "type", "standard", 64).trim().ifEmpty { "standard" }
        val displayName = string(obj, "displayName", "", 120)
        val issuer = string(obj, "issuer", "", 120)
        val subject = string(obj, "subject", "", 160)
        val email = string(obj, "email", "", 254).trim()
        if (email.isNotEmpty() && !EMAIL_RE.matches(email)) throw LicenseFormatException("联系邮箱格式错误")
        val orderId = string(obj, "orderId", "", 128)
        val issuedAt = long(obj, "issuedAt", 0L, 0L, 8_640_000_000_000_000L)
        if (issuedAt <= 0L) throw LicenseFormatException("许可证缺少有效签发时间")
        val notBefore = long(obj, "notBefore", 0L, 0L, 8_640_000_000_000_000L)
        val expiresAt = long(obj, "expiresAt", 0L, 0L, 8_640_000_000_000_000L)
        val graceSeconds = long(obj, "graceSeconds", 0L, 0L, 31_536_000L)
        if (expiresAt > 0L && expiresAt < issuedAt) throw LicenseFormatException("过期时间早于签发时间")
        if (expiresAt > 0L && notBefore > 0L && notBefore >= expiresAt) throw LicenseFormatException("生效时间不早于过期时间")

        val renewalReminderDays = int(obj, "renewalReminderDays", 30, 0, 3650)
        val renewalUrl = string(obj, "renewalUrl", "", 2048).trim()
        if (renewalUrl.isNotEmpty() && !Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(renewalUrl)) {
            throw LicenseFormatException("续期链接只支持 HTTP(S)")
        }
        val notes = string(obj, "notes", "", 4000)
        val metadata = parseMetadata(obj)
        val minClientVersion = string(obj, "minClientVersion", "", 32).trim()
        if (minClientVersion.isNotEmpty() && !VERSION_RE.matches(minClientVersion)) {
            throw LicenseFormatException("最低客户端版本格式错误")
        }
        val deploymentId = string(obj, "deploymentId", "", 128).trim()

        val hosts = normalizeHosts(stringList(obj, "hosts", listOf("*"), 64, 253))
        val deviceKeys = normalizeDeviceKeys(stringList(obj, "deviceKeys", emptyList(), 64, 160))
        val instances = int(obj, "instances", if ("*" in deviceKeys) 0 else maxOf(1, deviceKeys.size), 0, 100_000)
        if (instances > 0 && "*" !in deviceKeys && deviceKeys.size > instances) {
            throw LicenseFormatException("instances 小于绑定的设备数")
        }

        val allowedOrigins = normalizeOrigins(stringList(obj, "allowedOrigins", emptyList(), 64, 2048))
        val allowedIps = normalizeIps(stringList(obj, "allowedIps", emptyList(), 64, 128))
        val requireHttps = boolean(obj, "requireHttps", false)

        val limits = LicenseSchema.LIMIT_KEYS.associateWith { key ->
            int(obj, key, limitDefault(key), 0, 1_000_000_000)
        }
        val policy = LicenseSchema.POLICY_KEYS.associateWith { key ->
            when (key) {
                "defaultUserEnableWebdav",
                "defaultUserEnableLocalStore",
                "defaultUserEnableBookSource",
                "defaultUserEnableRssSource" -> boolean(obj, key, true)
                "defaultUserBookLimit" -> int(obj, key, LicenseDefaults.DEFAULT_USER_BOOK_LIMIT, 0, 1_000_000_000)
                "defaultUserBookSourceLimit" -> int(obj, key, LicenseDefaults.DEFAULT_USER_BOOK_SOURCE_LIMIT, 0, 1_000_000_000)
                "minPasswordLength" -> int(obj, key, LicenseDefaults.MIN_PASSWORD_LENGTH, 4, 128)
                else -> throw LicenseFormatException("未知默认策略字段：$key")
            }
        }
        val features = parseFeatures(obj)

        return LicensePayload(
            v = version,
            id = id,
            type = type,
            displayName = displayName,
            issuer = issuer,
            subject = subject,
            email = email,
            orderId = orderId,
            issuedAt = issuedAt,
            notBefore = notBefore,
            expiresAt = expiresAt,
            graceSeconds = graceSeconds,
            renewalReminderDays = renewalReminderDays,
            renewalUrl = renewalUrl,
            notes = notes,
            metadata = metadata,
            minClientVersion = minClientVersion,
            deploymentId = deploymentId,
            hosts = hosts,
            deviceKeys = deviceKeys,
            instances = instances,
            allowedOrigins = allowedOrigins,
            allowedIps = allowedIps,
            requireHttps = requireHttps,
            userMaxLimit = limits.getValue("userMaxLimit"),
            userBookLimit = limits.getValue("userBookLimit"),
            userBookSourceLimit = limits.getValue("userBookSourceLimit"),
            rssSourceLimit = limits.getValue("rssSourceLimit"),
            bookGroupLimit = limits.getValue("bookGroupLimit"),
            replaceRuleLimit = limits.getValue("replaceRuleLimit"),
            httpTtsLimit = limits.getValue("httpTtsLimit"),
            bookmarkLimit = limits.getValue("bookmarkLimit"),
            maxUploadSizeMb = limits.getValue("maxUploadSizeMb"),
            maxStorageMb = limits.getValue("maxStorageMb"),
            maxSearchResults = limits.getValue("maxSearchResults"),
            searchConcurrency = limits.getValue("searchConcurrency"),
            shelfRefreshConcurrency = limits.getValue("shelfRefreshConcurrency"),
            cacheBookConcurrency = limits.getValue("cacheBookConcurrency"),
            webdavBackupRetention = limits.getValue("webdavBackupRetention"),
            maxTtsCharsPerDay = limits.getValue("maxTtsCharsPerDay"),
            maxApiRequestsPerMinute = limits.getValue("maxApiRequestsPerMinute"),
            maxSessionsPerUser = limits.getValue("maxSessionsPerUser"),
            features = features,
            defaultUserEnableWebdav = policy.getValue("defaultUserEnableWebdav") as Boolean,
            defaultUserEnableLocalStore = policy.getValue("defaultUserEnableLocalStore") as Boolean,
            defaultUserEnableBookSource = policy.getValue("defaultUserEnableBookSource") as Boolean,
            defaultUserEnableRssSource = policy.getValue("defaultUserEnableRssSource") as Boolean,
            defaultUserBookLimit = policy.getValue("defaultUserBookLimit") as Int,
            defaultUserBookSourceLimit = policy.getValue("defaultUserBookSourceLimit") as Int,
            minPasswordLength = policy.getValue("minPasswordLength") as Int,
        )
    }

    private fun limitDefault(key: String): Int = when (key) {
        "userMaxLimit" -> LicenseDefaults.USER_MAX_LIMIT
        "userBookLimit" -> LicenseDefaults.USER_BOOK_LIMIT
        "userBookSourceLimit" -> LicenseDefaults.USER_BOOK_SOURCE_LIMIT
        "rssSourceLimit" -> LicenseDefaults.RSS_SOURCE_LIMIT
        "bookGroupLimit" -> LicenseDefaults.BOOK_GROUP_LIMIT
        "replaceRuleLimit" -> LicenseDefaults.REPLACE_RULE_LIMIT
        "httpTtsLimit" -> LicenseDefaults.HTTP_TTS_LIMIT
        "bookmarkLimit" -> LicenseDefaults.BOOKMARK_LIMIT
        "maxUploadSizeMb" -> LicenseDefaults.MAX_UPLOAD_SIZE_MB
        "maxStorageMb" -> LicenseDefaults.MAX_STORAGE_MB
        "maxSearchResults" -> LicenseDefaults.MAX_SEARCH_RESULTS
        "searchConcurrency" -> LicenseDefaults.SEARCH_CONCURRENCY
        "shelfRefreshConcurrency" -> LicenseDefaults.SHELF_REFRESH_CONCURRENCY
        "cacheBookConcurrency" -> LicenseDefaults.CACHE_BOOK_CONCURRENCY
        "webdavBackupRetention" -> LicenseDefaults.WEBDAV_BACKUP_RETENTION
        "maxTtsCharsPerDay" -> LicenseDefaults.MAX_TTS_CHARS_PER_DAY
        "maxApiRequestsPerMinute" -> LicenseDefaults.MAX_API_REQUESTS_PER_MINUTE
        "maxSessionsPerUser" -> LicenseDefaults.MAX_SESSIONS_PER_USER
        else -> 0
    }

    private fun parseFeatures(obj: JsonObject): LinkedHashMap<String, Boolean> {
        val result = LinkedHashMap<String, Boolean>()
        val raw = obj.getValue("features")
        val map: Map<*, *> = when (raw) {
            null -> emptyMap<String, Any?>()
            is JsonObject -> raw.map
            is Map<*, *> -> raw
            else -> throw LicenseFormatException("features 必须是对象")
        }
        val unknown = map.keys.map { it.toString() }.filter { it !in LicenseSchema.FEATURE_KEYS }
        if (unknown.isNotEmpty()) {
            throw LicenseFormatException("features 包含未知字段：${unknown.joinToString(",")}")
        }
        for (key in LicenseSchema.FEATURE_KEYS) {
            val value = map[key]
            if (value == null) {
                result[key] = true
            } else if (value is Boolean) {
                result[key] = value
            } else {
                throw LicenseFormatException("features.$key 必须是布尔值")
            }
        }
        return result
    }

    private fun parseMetadata(obj: JsonObject): Map<String, Any?> {
        val raw = obj.getValue("metadata") ?: return emptyMap()
        val map: Map<*, *> = when (raw) {
            is JsonObject -> raw.map
            is Map<*, *> -> raw
            else -> throw LicenseFormatException("metadata 必须是对象")
        }
        val result = LinkedHashMap<String, Any?>()
        for ((k, v) in map) result[k.toString()] = v
        val size = try { JsonObject(result).encode().toByteArray(Charsets.UTF_8).size } catch (_: Exception) {
            throw LicenseFormatException("metadata 无法序列化")
        }
        if (size > 16_384) throw LicenseFormatException("metadata 超过 16 KiB")
        return result
    }

    private fun normalizeHosts(values: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in values) {
            val host = raw.trim().lowercase()
            if (!HOST_RE.matches(host)) throw LicenseFormatException("hosts 格式错误：$raw")
            if (host.contains(':')) {
                val portPart = host.substringAfterLast(':')
                val port = portPart.toIntOrNull()
                if (port == null || port !in 1..65535) throw LicenseFormatException("hosts 端口错误：$raw")
            }
            out.add(host)
        }
        if (out.isEmpty()) throw LicenseFormatException("hosts 不能为空")
        if ("*" in out && out.size > 1) throw LicenseFormatException("hosts 包含 * 时不能再列其他域名")
        return out.toList()
    }

    private fun normalizeDeviceKeys(values: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in values) {
            val key = raw.trim()
            if (!DEVICE_RE.matches(key)) throw LicenseFormatException("deviceKeys 格式错误：$raw")
            out.add(key)
        }
        if (out.isEmpty()) throw LicenseFormatException("许可证至少需要绑定一个设备指纹")
        if ("*" in out && out.size > 1) throw LicenseFormatException("deviceKeys 包含 * 时不能再列其他设备")
        return out.toList()
    }

    private fun normalizeOrigins(values: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in values) {
            val value = raw.trim()
            if (!ORIGIN_RE.matches(value)) throw LicenseFormatException("allowedOrigins 格式错误：$raw")
            /*
             * URL 的协议部分本身带有冒号（https://）。端口只应检查 scheme://
             * 之后的 authority，否则像 https://allowed.example 这样的普通来源
             * 会被误判为端口错误。
             */
            if (value != "*" && value.substringAfter("://").contains(':')) {
                val portText = value.substringAfterLast(':')
                val port = portText.toIntOrNull()
                if (port == null || port !in 1..65535) throw LicenseFormatException("allowedOrigins 端口错误：$raw")
            }
            out.add(value.lowercase())
        }
        if ("*" in out && out.size > 1) throw LicenseFormatException("allowedOrigins 包含 * 时不能再列其他 origin")
        return out.toList()
    }

    private fun normalizeIps(values: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in values) {
            val value = raw.trim()
            if (value == "*") {
                out.add(value)
                continue
            }
            val firstSlash = value.indexOf('/')
            if (firstSlash >= 0 && firstSlash != value.lastIndexOf('/')) {
                throw LicenseFormatException("allowedIps 格式错误：$raw")
            }
            val address = if (firstSlash >= 0) value.substring(0, firstSlash) else value
            val family = IpAddressPolicy.familyOf(address)
                ?: throw LicenseFormatException("allowedIps 格式错误：$raw")
            if (firstSlash >= 0) {
                val prefixText = value.substring(firstSlash + 1)
                val prefix = prefixText
                    .takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                    ?.toIntOrNull()
                    ?: -1
                if (prefix !in 0..family.maxPrefix) {
                    throw LicenseFormatException("allowedIps 掩码错误：$raw")
                }
            }
            out.add(value)
        }
        if ("*" in out && out.size > 1) throw LicenseFormatException("allowedIps 包含 * 时不能再列其他地址")
        return out.toList()
    }

    private fun string(obj: JsonObject, key: String, default: String, max: Int): String {
        val value = if (obj.containsKey(key)) obj.getValue(key) else default
        if (value == null) return default
        if (value !is String) throw LicenseFormatException("$key 必须是字符串")
        if (value.length > max) throw LicenseFormatException("$key 超过长度限制")
        return value
    }

    private fun long(obj: JsonObject, key: String, default: Long, min: Long, max: Long): Long {
        if (!obj.containsKey(key)) return default
        val value = obj.getValue(key)
        if (value !is Number) throw LicenseFormatException("$key 必须是整数")
        val number = value.toDouble()
        if (!number.isFinite() || number % 1.0 != 0.0) throw LicenseFormatException("$key 必须是整数")
        val parsed = value.toLong()
        if (parsed < min || parsed > max) throw LicenseFormatException("$key 超出范围")
        return parsed
    }

    private fun int(obj: JsonObject, key: String, default: Int, min: Int, max: Int): Int {
        val value = long(obj, key, default.toLong(), min.toLong(), max.toLong())
        return value.toInt()
    }

    private fun boolean(obj: JsonObject, key: String, default: Boolean): Boolean {
        if (!obj.containsKey(key)) return default
        val value = obj.getValue(key)
        if (value !is Boolean) throw LicenseFormatException("$key 必须是布尔值")
        return value
    }

    private fun stringList(
        obj: JsonObject,
        key: String,
        default: List<String>,
        maxItems: Int,
        maxLength: Int
    ): List<String> {
        if (!obj.containsKey(key)) return default
        val raw = obj.getValue(key)
        val items: List<Any?> = when (raw) {
            is JsonArray -> raw.list
            is List<*> -> raw
            else -> throw LicenseFormatException("$key 必须是字符串数组")
        }
        if (items.size > maxItems) throw LicenseFormatException("$key 项数过多")
        return items.map {
            if (it !is String) throw LicenseFormatException("$key 每一项必须是字符串")
            if (it.trim().isEmpty()) throw LicenseFormatException("$key 不能包含空值")
            if (it.length > maxLength) throw LicenseFormatException("$key 项过长")
            it.trim()
        }
    }
}
