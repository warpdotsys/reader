package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.db.DB
import com.htmake.reader.utils.asJsonArray
import io.legado.app.data.entities.HttpTTS
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import kotlin.coroutines.CoroutineContext

class HttpTTSController(coroutineContext: CoroutineContext) :
    BaseController(coroutineContext), CURD<HttpTTS> {

    override fun getTableName(): String {
        return "httpTTS"
    }

    override fun checker(var1: JsonObject, var2: HttpTTS): Boolean {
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

    override fun beforeSave(var1: HttpTTS, db: DB<HttpTTS>): ReturnData? {
        val returnData = ReturnData()
        if (var1.name.isEmpty()) {
            return returnData.setErrorMsg("名称不能为空")
        }
        if (var1.url.isEmpty()) {
            return returnData.setErrorMsg("链接不能为空")
        }
        return null
    }

    override suspend fun checkUserAuth(context: RoutingContext): Boolean {
        return checkAuth(context)
    }

    override fun getUserNS(context: RoutingContext): String {
        return getUserNameSpace(context)
    }

    override fun getEntityClass(): Class<HttpTTS> {
        return HttpTTS::class.java
    }

    override fun convertToEntity(var1: JsonObject): HttpTTS {
        /*
         * 不要用 `getOrNull()!!`。
         *
         * 请求体缺字段时 fromJson 返回 Failure，getOrNull() 是 null，`!!` 直接抛
         * NullPointerException —— 用户（或调试的人）看到的是
         * 「java.lang.NullPointerException」，既不知道哪个字段缺了，也不知道该怎么办。
         *
         * 兜一个空实体，把「字段对不对」交给 beforeSave 去判：
         *   - save：beforeSave 会回「名称不能为空」这类可读错误
         *   - delete：checker 用 == 比较，空实体匹配不到任何记录，等于什么都没删
         */
        return HttpTTS.fromJson(var1.toString()).getOrNull() ?: HttpTTS()
    }

    override fun convertToEntityList(var1: String): Array<HttpTTS> {
        val list = ArrayList<HttpTTS>()
        asJsonArray(var1)?.forEach {
            list.add(HttpTTS.fromJson(it.toString()).getOrThrow())
        }
        return list.toTypedArray()
    }
}
