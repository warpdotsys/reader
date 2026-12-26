package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.entity.User
import com.htmake.reader.license.LicenseService
import com.htmake.reader.license.RssSourcePolicy
import com.htmake.reader.utils.toIntOr
import com.htmake.reader.utils.asJsonArray
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.model.Debug
import io.legado.app.model.rss.Rss
import io.vertx.core.http.HttpMethod
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import mu.KLogger
import mu.KotlinLogging
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

class RssSourceController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    suspend fun getRssSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val userNameSpace = getUserNameSpace(context)
        if (!RssSourcePolicy.featureEnabled(LicenseService.policy(context.request().host()))) {
            return returnData.setErrorMsg("当前许可证未开启 RSS 功能")
        }
        val list = asJsonArray(getUserStorage(userNameSpace, "rssSources"))
        if (list != null) {
            return returnData.setData(list.getList())
        }
        return returnData.setData(arrayListOf<Any>())
    }

    suspend fun canEditRssSource(context: RoutingContext): Boolean {
        if (!RssSourcePolicy.featureEnabled(LicenseService.policy(context.request().host()))) {
            return false
        }
        if (!appConfig.secure) {
            return true
        }
        val userInfo = context.get<User>("userInfo")
        if (userInfo == null) {
            return false
        }
        return userInfo.enable_rss_source
    }

    suspend fun saveRssSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditRssSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val rssSource = RssSource.fromJson(context.bodyAsString).getOrNull()
        if (rssSource == null) {
            return returnData.setErrorMsg("参数错误")
        }
        if (rssSource.sourceUrl.isEmpty()) {
            return returnData.setErrorMsg("RSS链接不能为空")
        }
        if (rssSource.sourceName.isEmpty()) {
            return returnData.setErrorMsg("RSS名称不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        var rssSourceList = asJsonArray(getUserStorage(userNameSpace, "rssSources"))
        if (rssSourceList == null) {
            rssSourceList = JsonArray()
        }
        var existIndex = -1
        for (i in 0 until rssSourceList.size()) {
            val _rssSource =
                RssSource.fromJson(rssSourceList.getJsonObject(i).toString()).getOrNull()
            if (_rssSource != null && _rssSource.sourceUrl.equals(rssSource.sourceUrl)) {
                existIndex = i
                break
            }
        }
        if (existIndex >= 0) {
            val list = rssSourceList.getList()
            list[existIndex] = JsonObject.mapFrom(rssSource)
            rssSourceList = JsonArray(list)
        } else {
            val policy = LicenseService.policy(context.request().host())
            val limit = RssSourcePolicy.effectiveLimit(policy)
            if (RssSourcePolicy.quotaReached(rssSourceList.size(), limit)) {
                return returnData.setErrorMsg("RSS 源已达到许可证上限 $limit")
            }
            rssSourceList.add(JsonObject.mapFrom(rssSource))
        }
        saveUserStorage(userNameSpace, "rssSources", rssSourceList)
        return returnData.setData("")
    }

    suspend fun saveRssSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditRssSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val rssSourceJsonArray = context.bodyAsJsonArray
        if (rssSourceJsonArray == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val userNameSpace = getUserNameSpace(context)
        var rssSourceList: JsonArray =
            asJsonArray(getUserStorage(userNameSpace, "rssSources")) ?: JsonArray()
        for (k in 0 until rssSourceJsonArray.size()) {
            val rssSource =
                RssSource.fromJson(rssSourceJsonArray.getJsonObject(k).toString()).getOrNull()
            if (rssSource == null) continue
            if (rssSource.sourceUrl.isEmpty()) continue
            if (rssSource.sourceName.isEmpty()) continue
            var existIndex = -1
            for (i in 0 until rssSourceList.size()) {
                val _rssSource =
                    RssSource.fromJson(rssSourceList.getJsonObject(i).toString()).getOrNull()
                if (_rssSource != null && _rssSource.sourceUrl.equals(rssSource.sourceUrl)) {
                    existIndex = i
                    break
                }
            }
            if (existIndex >= 0) {
                val list = rssSourceList.getList()
                list[existIndex] = JsonObject.mapFrom(rssSource)
                rssSourceList = JsonArray(list)
                continue
            }
            val policy = LicenseService.policy(context.request().host())
            val limit = RssSourcePolicy.effectiveLimit(policy)
            if (RssSourcePolicy.quotaReached(rssSourceList.size(), limit)) {
                /*
                 * 批量导入必须以整批为单位成功或失败。前面已经进入内存的更新/新增
                 * 只有在全部校验通过后的末尾才落盘；这里若提前保存，会让客户端收到
                 * “超过上限”的同时留下半批数据。
                 */
                return returnData.setErrorMsg("RSS 源已达到许可证上限 $limit")
            }
            rssSourceList.add(JsonObject.mapFrom(rssSource))
        }
        saveUserStorage(userNameSpace, "rssSources", rssSourceList)
        return returnData.setData("")
    }

    suspend fun deleteRssSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditRssSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val rssSource = RssSource.fromJson(context.bodyAsString).getOrNull()
        if (rssSource == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val userNameSpace = getUserNameSpace(context)
        val rssSourceList = asJsonArray(getUserStorage(userNameSpace, "rssSources"))
            ?: JsonArray()
        var existIndex = -1
        for (i in 0 until rssSourceList.size()) {
            val _rssSource =
                RssSource.fromJson(rssSourceList.getJsonObject(i).toString()).getOrNull()
            if (_rssSource != null && _rssSource.sourceUrl.equals(rssSource.sourceUrl)) {
                existIndex = i
                break
            }
        }
        if (existIndex >= 0) {
            rssSourceList.remove(existIndex)
        }
        saveUserStorage(userNameSpace, "rssSources", rssSourceList)
        return returnData.setData("")
    }

    fun getRssSourceByURL(url: String, userNameSpace: String): RssSource? {
        if (url.isEmpty()) {
            return null
        }
        val list = asJsonArray(getUserStorage(userNameSpace, "rssSources")) ?: return null
        for (i in 0 until list.size()) {
            val _rssSource = RssSource.fromJson(list.getJsonObject(i).toString()).getOrNull()
            if (_rssSource != null && _rssSource.sourceUrl.equals(url)) {
                return _rssSource
            }
        }
        return null
    }

    suspend fun getRssArticles(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!RssSourcePolicy.featureEnabled(LicenseService.policy(context.request().host()))) {
            return returnData.setErrorMsg("当前许可证未开启 RSS 功能")
        }
        var sourceUrl: String
        var sortName: String
        var sortUrl: String
        var page: Int
        if (context.request().method() == HttpMethod.POST) {
            sourceUrl = context.bodyAsJson.getString("sourceUrl") ?: ""
            sortName = context.bodyAsJson.getString("sortName", "")
            sortUrl = context.bodyAsJson.getString("sortUrl", "")
            page = context.bodyAsJson.getInteger("page", 1)
        } else {
            sourceUrl = context.queryParam("sourceUrl").firstOrNull() ?: ""
            sortName = context.queryParam("sortName").firstOrNull() ?: ""
            sortUrl = context.queryParam("sortUrl").firstOrNull() ?: ""
            page = context.queryParam("page").firstOrNull().toIntOr(1)
        }
        if (sourceUrl.isEmpty()) {
            return returnData.setErrorMsg("RSS源链接不能为空")
        }
        if (sortUrl.isEmpty()) {
            sortUrl = sourceUrl
        }
        val userNameSpace = getUserNameSpace(context)
        val rssSource = getRssSourceByURL(sourceUrl, userNameSpace)
            ?: return returnData.setErrorMsg("RSS源不存在")
        val rssArtcles = Rss.getArticles(sortName, sortUrl, rssSource, page, Debug)
        return returnData.setData(rssArtcles)
    }

    suspend fun getRssContent(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!RssSourcePolicy.featureEnabled(LicenseService.policy(context.request().host()))) {
            return returnData.setErrorMsg("当前许可证未开启 RSS 功能")
        }
        var sourceUrl: String
        var link: String
        var origin: String
        if (context.request().method() == HttpMethod.POST) {
            sourceUrl = context.bodyAsJson.getString("sourceUrl") ?: ""
            link = context.bodyAsJson.getString("link") ?: ""
            origin = context.bodyAsJson.getString("origin") ?: ""
        } else {
            sourceUrl = context.queryParam("sourceUrl").firstOrNull() ?: ""
            link = context.queryParam("link").firstOrNull() ?: ""
            origin = context.queryParam("origin").firstOrNull() ?: ""
        }
        if (sourceUrl.isEmpty()) {
            return returnData.setErrorMsg("RSS链接不能为空")
        }
        if (link.isEmpty()) {
            return returnData.setErrorMsg("RSS文章链接不能为空")
        }
        if (origin.isEmpty()) {
            return returnData.setErrorMsg("RSS文章来源不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        val rssSource = getRssSourceByURL(sourceUrl, userNameSpace)
            ?: return returnData.setErrorMsg("RSS源不存在")
        val rssArticle = RssArticle(origin = origin, link = link)
        var content = ""
        val ruleContent = rssSource.ruleContent
        if (ruleContent != null) {
            content = Rss.getContent(rssArticle, ruleContent, rssSource, Debug)
        }
        return returnData.setData(content)
    }
}
