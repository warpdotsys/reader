package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.db.DB
import com.htmake.reader.license.LicenseService
import io.legado.app.data.entities.Bookmark
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import mu.KLogger
import mu.KotlinLogging
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

class BookmarkController(coroutineContext: CoroutineContext) :
    BaseController(coroutineContext), CURD<Bookmark> {

    override fun getTableName(): String {
        return "bookmark"
    }

    override fun checker(var1: JsonObject, var2: Bookmark): Boolean {
        return var2.time.equals(var1.getLong("time"))
    }

    override fun preCheck(context: RoutingContext): ReturnData? {
        if (!LicenseService.policy(context.request().host()).feature("bookmarks")) {
            return ReturnData().setErrorMsg("当前许可证未开启书签功能")
        }
        return null
    }

    override fun checkAddQuota(
        context: RoutingContext,
        db: DB<Bookmark>,
        existingCount: Int,
        addingCount: Int
    ): ReturnData? {
        val limit = LicenseService.policy(context.request().host()).bookmarkLimit
        if (limit > 0 && existingCount + addingCount > limit) {
            return ReturnData().setErrorMsg("已达到书签数上限 $limit")
        }
        return null
    }

    override fun beforeSave(context: RoutingContext, var1: Bookmark, db: DB<Bookmark>): ReturnData? {
        val returnData = ReturnData()
        if (var1.bookName.isEmpty()) {
            if (var1.bookAuthor.isEmpty()) {
                return returnData.setErrorMsg("书签信息错误")
            }
        }
        return null
    }

    override suspend fun checkUserAuth(context: RoutingContext): Boolean {
        return checkAuth(context)
    }

    override fun getUserNS(context: RoutingContext): String {
        return getUserNameSpace(context)
    }

    override fun getEntityClass(): Class<Bookmark> {
        return Bookmark::class.java
    }
}
