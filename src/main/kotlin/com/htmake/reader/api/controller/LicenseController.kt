package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.license.LicenseService
import io.vertx.ext.web.RoutingContext
import kotlin.coroutines.CoroutineContext

/**
 * RL2 离线许可证接口。
 *
 * 只负责“读取当前状态 / 导入 / 移除”。验签、设备指纹、配额与功能策略
 * 都在 LicenseService 完成，不存在远程激活、邮件验证码或签发能力。
 */
class LicenseController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    suspend fun getStatus(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val status = LicenseService.inspect(context.request().host())
        return returnData.setData(status)
    }

    suspend fun importLicense(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (appConfig.secure && appConfig.secureKey.isEmpty()) {
            return returnData.setData("MANAGER_KEY_NOT_CONFIGURED")
                .setErrorMsg("服务端未配置管理密码，无法修改许可证")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val content = context.bodyAsJson?.getString("content")?.trim().orEmpty()
        if (content.isEmpty()) {
            return returnData.setErrorMsg("请输入许可证令牌")
        }
        val result = LicenseService.install(content, context.request().host())
        if (!result.ok) {
            return returnData.setErrorMsg(result.message)
        }
        return returnData.setData(result.status, result.message)
    }

    suspend fun removeLicense(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (appConfig.secure && appConfig.secureKey.isEmpty()) {
            return returnData.setData("MANAGER_KEY_NOT_CONFIGURED")
                .setErrorMsg("服务端未配置管理密码，无法修改许可证")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val status = LicenseService.remove(context.request().host())
        return returnData.setData(status, "许可证已移除")
    }
}
