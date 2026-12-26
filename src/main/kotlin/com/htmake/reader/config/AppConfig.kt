package com.htmake.reader.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component

@Component
@ConfigurationProperties(prefix = "reader.app")
open class AppConfig {

    open var workDir: String = ""

    open var showUI: Boolean = false

    open var debug: Boolean = false

    open var packaged: Boolean = false

    open var secure: Boolean = false

    open var inviteCode: String = ""

    open var secureKey: String = ""

    /**
     * 设备私钥文件路径。留空时使用 workDir/storage/license/device.key。
     *
     * 验签公钥固定内置在 jar 中，不支持通过配置覆盖。
     */
    open var licenseDeviceKeyPath: String = ""


    open var cacheChapterContent: Boolean = false

    open var userLimit: Int = 15

    open var userBookLimit: Int = 200

    open var debugLog: Boolean = false

    open var autoClearInactiveUser: Int = 0

    open var exportUseReplace: Boolean = false

    open var exportCharset: String = "UTF-8"

    open var exportNoChapterName: Boolean = false

    open var exportPictureFile: Boolean = false

    open var mongoUri: String = ""

    open var mongoDbName: String = "reader"

    open var shelfUpdateInteval: Int = 10

    open var shelfUpdateCron: String = "0 0/10 * * * ?"

    open var remoteWebviewApi: String = ""

    /** 可选：可信反向代理直连 IP/CIDR 列表（逗号/空白分隔）。为空时兼容旧行为信任转发协议头；非空时仅当直连来源命中该列表才信任 X-Forwarded-Proto 等头。 */
    open var trustedProxies: String = ""

    open var defaultUserEnableWebdav: Boolean = false

    open var defaultUserEnableLocalStore: Boolean = false

    open var defaultUserEnableBookSource: Boolean = true

    open var defaultUserEnableRssSource: Boolean = true

    open var defaultUserBookSourceLimit: Int = 200

    open var defaultUserBookLimit: Int = 200

    open var autoBackupUserData: Boolean = false

    open var autoBackupCron: String = "0 50 23 * * ?"

    open var minUserPasswordLength: Int = 8

    open var remoteBookSourceUpdateInterval: Int = 720

    open var remoteBookSourceUpdateCron: String = "0 0/10 * * * ?"
}
