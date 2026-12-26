package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.db.DB
import com.htmake.reader.license.LicenseService
import io.legado.app.data.entities.ReplaceRule
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import mu.KLogger
import mu.KotlinLogging
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

class ReplaceRuleController(coroutineContext: CoroutineContext) :
    BaseController(coroutineContext), CURD<ReplaceRule> {

    override fun getTableName(): String {
        return "replaceRule"
    }

    override fun checker(var1: JsonObject, var2: ReplaceRule): Boolean {
        /*
         * 用 == 比较而不是 `var2.name.equals(...)`。
         *
         * 原来写的是 `var2.name.equals(...)`：如果请求体里没有 name 字段
         * （比如只传 id 的删除请求），var2.name 是 null，直接抛
         * NullPointerException，用户看到的是「java.lang.NullPointerException」
         * 而不是「缺少 name，无法匹配」。
         *
         * Kotlin 的 == 对 null 两侧都安全，且语义不变（null == null 为 true，
         * null == "x" 为 false）。
         */
        return var2.name == var1.getString("name")
    }

    override fun preCheck(context: RoutingContext): ReturnData? {
        if (!LicenseService.policy(context.request().host()).feature("replaceRules")) {
            return ReturnData().setErrorMsg("当前许可证未开启替换净化规则")
        }
        return null
    }

    override fun checkAddQuota(
        context: RoutingContext,
        db: DB<ReplaceRule>,
        existingCount: Int,
        addingCount: Int
    ): ReturnData? {
        val limit = LicenseService.policy(context.request().host()).replaceRuleLimit
        if (limit > 0 && existingCount + addingCount > limit) {
            return ReturnData().setErrorMsg("已达到替换规则数上限 $limit")
        }
        return null
    }

    override fun beforeSave(context: RoutingContext, var1: ReplaceRule, db: DB<ReplaceRule>): ReturnData? {
        val returnData = ReturnData()
        if (var1.name.isEmpty()) {
            return returnData.setErrorMsg("名称不能为空")
        }
        if (var1.pattern.isEmpty()) {
            return returnData.setErrorMsg("规则不能为空")
        }
        return null
    }

    override suspend fun checkUserAuth(context: RoutingContext): Boolean {
        return checkAuth(context)
    }

    override fun getUserNS(context: RoutingContext): String {
        return getUserNameSpace(context)
    }

    override fun getEntityClass(): Class<ReplaceRule> {
        return ReplaceRule::class.java
    }
}
