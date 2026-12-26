package com.htmake.reader.license

import com.htmake.reader.config.AppConfig

/**
 * RL2 离线许可证 payload。
 *
 * 字段名与独立签发端 js schema、Reader 前端状态页保持一一对应。
 * Reader 只内置验签公钥；本模型不包含任何私钥、远程校验或邮件试用状态。
 */
data class LicensePayload(
    val v: Int = 2,
    val id: String = "",
    val type: String = "standard",
    val displayName: String = "",
    val issuer: String = "",
    val subject: String = "",
    val email: String = "",
    val orderId: String = "",
    val issuedAt: Long = 0L,
    val notBefore: Long = 0L,
    val expiresAt: Long = 0L,
    val graceSeconds: Long = 0L,
    val renewalReminderDays: Int = 30,
    val renewalUrl: String = "",
    val notes: String = "",
    val metadata: Map<String, Any?> = emptyMap(),
    val minClientVersion: String = "",
    val deploymentId: String = "",
    val hosts: List<String> = listOf("*"),
    val deviceKeys: List<String> = emptyList(),
    val instances: Int = 1,
    val allowedOrigins: List<String> = emptyList(),
    val allowedIps: List<String> = emptyList(),
    val requireHttps: Boolean = false,

    val userMaxLimit: Int = LicenseDefaults.USER_MAX_LIMIT,
    val userBookLimit: Int = LicenseDefaults.USER_BOOK_LIMIT,
    val userBookSourceLimit: Int = LicenseDefaults.USER_BOOK_SOURCE_LIMIT,
    val rssSourceLimit: Int = LicenseDefaults.RSS_SOURCE_LIMIT,
    val bookGroupLimit: Int = LicenseDefaults.BOOK_GROUP_LIMIT,
    val replaceRuleLimit: Int = LicenseDefaults.REPLACE_RULE_LIMIT,
    val httpTtsLimit: Int = LicenseDefaults.HTTP_TTS_LIMIT,
    val bookmarkLimit: Int = LicenseDefaults.BOOKMARK_LIMIT,
    val maxUploadSizeMb: Int = LicenseDefaults.MAX_UPLOAD_SIZE_MB,
    val maxStorageMb: Int = LicenseDefaults.MAX_STORAGE_MB,
    val maxSearchResults: Int = LicenseDefaults.MAX_SEARCH_RESULTS,
    val searchConcurrency: Int = LicenseDefaults.SEARCH_CONCURRENCY,
    val shelfRefreshConcurrency: Int = LicenseDefaults.SHELF_REFRESH_CONCURRENCY,
    val cacheBookConcurrency: Int = LicenseDefaults.CACHE_BOOK_CONCURRENCY,
    val webdavBackupRetention: Int = LicenseDefaults.WEBDAV_BACKUP_RETENTION,
    val maxTtsCharsPerDay: Int = LicenseDefaults.MAX_TTS_CHARS_PER_DAY,
    val maxApiRequestsPerMinute: Int = LicenseDefaults.MAX_API_REQUESTS_PER_MINUTE,
    val maxSessionsPerUser: Int = LicenseDefaults.MAX_SESSIONS_PER_USER,

    val features: Map<String, Boolean> = LicenseDefaults.features(),

    val defaultUserEnableWebdav: Boolean = true,
    val defaultUserEnableLocalStore: Boolean = true,
    val defaultUserEnableBookSource: Boolean = true,
    val defaultUserEnableRssSource: Boolean = true,
    val defaultUserBookLimit: Int = LicenseDefaults.DEFAULT_USER_BOOK_LIMIT,
    val defaultUserBookSourceLimit: Int = LicenseDefaults.DEFAULT_USER_BOOK_SOURCE_LIMIT,
    val minPasswordLength: Int = LicenseDefaults.MIN_PASSWORD_LENGTH,
) {
    fun feature(name: String): Boolean = features[name] ?: true

    fun isPermanent(): Boolean = expiresAt <= 0L

    fun effectiveExpiresAt(): Long = expiresAt
}

/**
 * 签发给管理员看的状态视图；`policy` 始终包含所有实际生效字段。
 * 许可证缺失、无效、过期或绑定不匹配时，`policy` 为未授权公共基线。
 */
data class LicenseStatusView(
    val status: String,
    val message: String,
    val licensed: Boolean,
    val verified: Boolean,
    val source: String,
    val keyId: String? = null,
    val currentDeviceId: String? = null,
    val deviceKeyError: String? = null,
    val host: String? = null,
    val hostValid: Boolean = false,
    val deviceValid: Boolean = false,
    val inGrace: Boolean = false,
    val expiresInSeconds: Long = -1L,
    val graceRemainingSeconds: Long = 0L,
    val daysRemaining: Long = -1L,
    val renewalDue: Boolean = false,
    val renewalUrl: String = "",
    val license: LicensePayload? = null,
    val policy: LicensePayload,
)

object LicenseSchema {
    val CORE_KEYS: LinkedHashSet<String> = linkedSetOf(
        "v", "id", "type", "displayName", "issuer", "subject", "email", "orderId",
        "issuedAt", "notBefore", "expiresAt", "graceSeconds", "renewalReminderDays",
        "renewalUrl", "notes", "metadata", "minClientVersion", "deploymentId",
        "hosts", "deviceKeys", "instances", "allowedOrigins", "allowedIps", "requireHttps"
    )

    val LIMIT_KEYS: List<String> = listOf(
        "userMaxLimit", "userBookLimit", "userBookSourceLimit", "rssSourceLimit",
        "bookGroupLimit", "replaceRuleLimit", "httpTtsLimit", "bookmarkLimit",
        "maxUploadSizeMb", "maxStorageMb", "maxSearchResults", "searchConcurrency",
        "shelfRefreshConcurrency", "cacheBookConcurrency", "webdavBackupRetention",
        "maxTtsCharsPerDay", "maxApiRequestsPerMinute", "maxSessionsPerUser"
    )

    val POLICY_KEYS: List<String> = listOf(
        "defaultUserEnableWebdav", "defaultUserEnableLocalStore",
        "defaultUserEnableBookSource", "defaultUserEnableRssSource",
        "defaultUserBookLimit", "defaultUserBookSourceLimit", "minPasswordLength"
    )

    val FEATURE_KEYS: List<String> = listOf(
        "simpleWeb", "multiUser", "userManagement", "allowSelfRegistration",
        "inviteRequired", "openApi", "bookSource", "bookSourceDebug",
        "bookSourceSubscription", "rssSource", "search", "explore", "changeSource",
        "bookSearchContent", "coverProxy", "localBook", "localImport", "fileManager",
        "storageManager", "localStore", "webdav", "webdavBackup", "localBackup",
        "autoBackup", "mongoBackup", "bookGroups", "bookmarks", "replaceRules",
        "serverCache", "exportTxt", "exportEpub", "formatTxt", "formatEpub",
        "formatPdf", "formatCbz", "formatAudio", "formatVideo", "tts", "ttsEdge",
        "ttsCn", "ttsHttp", "remoteWebview", "autoShelfUpdate", "autoSourceSubUpdate"
    )

    val KNOWN_PAYLOAD_KEYS: LinkedHashSet<String> = linkedSetOf<String>().apply {
        addAll(CORE_KEYS)
        addAll(LIMIT_KEYS)
        addAll(POLICY_KEYS)
        add("features")
    }
}

object LicenseDefaults {
    const val USER_MAX_LIMIT = 15
    const val USER_BOOK_LIMIT = 1000
    const val USER_BOOK_SOURCE_LIMIT = 100000
    const val RSS_SOURCE_LIMIT = 500
    const val BOOK_GROUP_LIMIT = 500
    const val REPLACE_RULE_LIMIT = 500
    const val HTTP_TTS_LIMIT = 200
    const val BOOKMARK_LIMIT = 10000
    const val MAX_UPLOAD_SIZE_MB = 100
    const val MAX_STORAGE_MB = 0
    const val MAX_SEARCH_RESULTS = 1000
    const val SEARCH_CONCURRENCY = 64
    const val SHELF_REFRESH_CONCURRENCY = 64
    const val CACHE_BOOK_CONCURRENCY = 16
    const val WEBDAV_BACKUP_RETENTION = 0
    const val MAX_TTS_CHARS_PER_DAY = 0
    const val MAX_API_REQUESTS_PER_MINUTE = 0
    const val MAX_SESSIONS_PER_USER = 0
    const val DEFAULT_USER_BOOK_LIMIT = 200
    const val DEFAULT_USER_BOOK_SOURCE_LIMIT = 1000
    const val MIN_PASSWORD_LENGTH = 8

    /**
     * 未授权基线默认开放全部能力。`inviteRequired` 是额外门槛而不是功能开关，
     * 默认关闭，否则管理员未配置邀请码时“允许自助注册”会变成不可用。
     */
    fun features(): LinkedHashMap<String, Boolean> =
        LicenseSchema.FEATURE_KEYS.associateWithTo(linkedMapOf()) { it != "inviteRequired" }

    fun issuerPayload(): LicensePayload = LicensePayload(
        features = features(),
        userMaxLimit = USER_MAX_LIMIT,
        userBookLimit = USER_BOOK_LIMIT,
        userBookSourceLimit = USER_BOOK_SOURCE_LIMIT,
        rssSourceLimit = RSS_SOURCE_LIMIT,
        bookGroupLimit = BOOK_GROUP_LIMIT,
        replaceRuleLimit = REPLACE_RULE_LIMIT,
        httpTtsLimit = HTTP_TTS_LIMIT,
        bookmarkLimit = BOOKMARK_LIMIT,
        maxUploadSizeMb = MAX_UPLOAD_SIZE_MB,
        maxStorageMb = MAX_STORAGE_MB,
        maxSearchResults = MAX_SEARCH_RESULTS,
        searchConcurrency = SEARCH_CONCURRENCY,
        shelfRefreshConcurrency = SHELF_REFRESH_CONCURRENCY,
        cacheBookConcurrency = CACHE_BOOK_CONCURRENCY,
        webdavBackupRetention = WEBDAV_BACKUP_RETENTION,
        maxTtsCharsPerDay = MAX_TTS_CHARS_PER_DAY,
        maxApiRequestsPerMinute = MAX_API_REQUESTS_PER_MINUTE,
        maxSessionsPerUser = MAX_SESSIONS_PER_USER,
        defaultUserBookLimit = DEFAULT_USER_BOOK_LIMIT,
        defaultUserBookSourceLimit = DEFAULT_USER_BOOK_SOURCE_LIMIT,
        minPasswordLength = MIN_PASSWORD_LENGTH,
    )

    /** 未授权时所有功能可用，但限制 15 用户并保留较高的基础配额。 */
    fun baseline(appConfig: AppConfig?): LicensePayload {
        val config = appConfig
        /* 未授权基线固定最多 15 个用户，不能被部署配置里更大的 userLimit 抬高。 */
        val baseUsers = minOf(config?.userLimit?.takeIf { it > 0 } ?: USER_MAX_LIMIT, USER_MAX_LIMIT)
        val baseBookLimit = minOf(config?.userBookLimit?.takeIf { it > 0 } ?: USER_BOOK_LIMIT, USER_BOOK_LIMIT)
        val baseDefaultBook = minOf(
            config?.defaultUserBookLimit?.takeIf { it >= 0 } ?: DEFAULT_USER_BOOK_LIMIT,
            DEFAULT_USER_BOOK_LIMIT
        )
        val baseDefaultSource = minOf(
            config?.defaultUserBookSourceLimit?.takeIf { it > 0 } ?: DEFAULT_USER_BOOK_SOURCE_LIMIT,
            DEFAULT_USER_BOOK_SOURCE_LIMIT
        )
        val baseMinPassword = maxOf(
            config?.minUserPasswordLength?.takeIf { it >= 4 } ?: MIN_PASSWORD_LENGTH,
            MIN_PASSWORD_LENGTH
        )
        return LicensePayload(
            v = 2,
            id = "",
            type = "baseline",
            displayName = "未授权公共基线",
            issuer = "Reader",
            hosts = listOf("*"),
            deviceKeys = listOf("*"),
            instances = 0,
            userMaxLimit = baseUsers,
            userBookLimit = maxOf(baseBookLimit, 1),
            userBookSourceLimit = USER_BOOK_SOURCE_LIMIT,
            rssSourceLimit = RSS_SOURCE_LIMIT,
            bookGroupLimit = BOOK_GROUP_LIMIT,
            replaceRuleLimit = REPLACE_RULE_LIMIT,
            httpTtsLimit = HTTP_TTS_LIMIT,
            bookmarkLimit = BOOKMARK_LIMIT,
            maxUploadSizeMb = MAX_UPLOAD_SIZE_MB,
            maxStorageMb = MAX_STORAGE_MB,
            maxSearchResults = MAX_SEARCH_RESULTS,
            searchConcurrency = SEARCH_CONCURRENCY,
            shelfRefreshConcurrency = SHELF_REFRESH_CONCURRENCY,
            cacheBookConcurrency = CACHE_BOOK_CONCURRENCY,
            webdavBackupRetention = WEBDAV_BACKUP_RETENTION,
            maxTtsCharsPerDay = MAX_TTS_CHARS_PER_DAY,
            maxApiRequestsPerMinute = MAX_API_REQUESTS_PER_MINUTE,
            maxSessionsPerUser = MAX_SESSIONS_PER_USER,
            features = features(),
            defaultUserEnableWebdav = config?.defaultUserEnableWebdav ?: true,
            defaultUserEnableLocalStore = config?.defaultUserEnableLocalStore ?: true,
            defaultUserEnableBookSource = config?.defaultUserEnableBookSource ?: true,
            defaultUserEnableRssSource = config?.defaultUserEnableRssSource ?: true,
            defaultUserBookLimit = baseDefaultBook,
            defaultUserBookSourceLimit = baseDefaultSource,
            minPasswordLength = baseMinPassword
        )
    }
}
