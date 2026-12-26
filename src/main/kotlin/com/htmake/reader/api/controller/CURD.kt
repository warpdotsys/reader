package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.db.DB
import com.htmake.reader.utils.gson
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import mu.KLogger
import mu.KotlinLogging
import io.vertx.ext.web.RoutingContext

private val logger: KLogger = KotlinLogging.logger { }

/**
 * Controller 的通用 CRUD 契约。
 *
 * 默认实现承担鉴权、表定位、保存前钩子与 checker 转发的固定流程，
 * 子类只需给出 [tableName]、[entityClass]、[checkUserAuth] 等少数决策点。
 */
interface CURD<T> {

    fun getTableName(): String

    fun getEntityClass(): Class<T>

    fun convertToEntity(var1: JsonObject): T = var1.mapTo(getEntityClass())

    fun convertToEntityList(var1: String): Array<T> {
        val clazz = java.lang.reflect.Array.newInstance(getEntityClass(), 0).javaClass
        val itemList: Array<T> = gson.fromJson(var1, clazz) as Array<T>
        return itemList
    }

    fun convertRequestBodyListOrNull(context: RoutingContext): Array<T>? {
        val rawBody = context.bodyAsString ?: return null
        if (rawBody.isBlank()) return null
        return try {
            convertToEntityList(rawBody)
        } catch (_: Exception) {
            null
        }
    }

    fun convertRequestBodyObjectOrNull(context: RoutingContext): JsonObject? {
        return try {
            context.bodyAsJson
        } catch (_: Exception) {
            null
        }
    }

    fun onList(var1: JsonArray, userNameSpace: String): JsonArray = var1

    fun checker(var1: JsonObject, var2: T): Boolean

    fun onCheckEnd(var1: T, var2: Boolean, var3: JsonArray) {
    }

    /** 登录之后的统一功能开关检查；返回非空即终止请求。 */
    fun preCheck(context: RoutingContext): ReturnData? = null

    fun beforeSave(context: RoutingContext, val1: T, db: DB<T>): ReturnData? = null

    /** 仅对新增记录调用；existingCount 为已有记录数，addingCount 为本次新增数。 */
    fun checkAddQuota(context: RoutingContext, db: DB<T>, existingCount: Int, addingCount: Int): ReturnData? = null

    fun beforeAdd(val1: T, db: DB<T>): ReturnData? = null

    fun beforeDelete(val1: T, db: DB<T>): ReturnData? = null

    suspend fun checkUserAuth(context: RoutingContext): Boolean

    fun getUserNS(context: RoutingContext): String

    suspend fun list(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkUserAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        preCheck(context)?.let { return it }
        val userNameSpace = getUserNS(context)
        var list = DB.table<T>(userNameSpace, getTableName()).readAll()
        list = onList(list, userNameSpace)
        return returnData.setData(list.list ?: emptyList<Any>())
    }

    suspend fun save(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkUserAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        preCheck(context)?.let { return it }
        val body = convertRequestBodyObjectOrNull(context)
            ?: return returnData.setErrorMsg("参数错误")
        val entity = convertToEntity(body)
        val userNameSpace = getUserNS(context)
        val db = DB.table<T>(userNameSpace, getTableName())
        val existing = db.readAll()
        var exists = false
        for (i in 0 until existing.size()) {
            val json = existing.getValue(i) as? JsonObject ?: continue
            if (checker(json, entity)) { exists = true; break }
        }
        val result = beforeSave(context, entity, db)
        if (result != null) {
            return result
        }
        if (!exists) {
            checkAddQuota(context, db, existing.size(), 1)?.let { return it }
        }
        db.save(entity, this::onCheckEnd) { jsonObject, value -> checker(jsonObject, value) }
        return returnData.setData("")
    }

    suspend fun saveMulti(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkUserAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        preCheck(context)?.let { return it }
        val itemList = convertRequestBodyListOrNull(context)
            ?: return returnData.setErrorMsg("参数错误")
        if (itemList.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        val userNameSpace = getUserNS(context)
        val db = DB.table<T>(userNameSpace, getTableName())
        val existing = db.readAll()
        var newCount = 0
        for (item in itemList) {
            var exists = false
            for (i in 0 until existing.size()) {
                val json = existing.getValue(i) as? JsonObject ?: continue
                if (checker(json, item)) { exists = true; break }
            }
            if (!exists) newCount++
            val result = beforeSave(context, item, db)
            if (result != null) {
                return result
            }
        }
        if (newCount > 0) {
            checkAddQuota(context, db, existing.size(), newCount)?.let { return it }
        }
        db.saveMulti(itemList, this::onCheckEnd) { jsonObject, value -> checker(jsonObject, value) }
        return returnData.setData("")
    }

    suspend fun delete(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkUserAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        preCheck(context)?.let { return it }
        val body = convertRequestBodyObjectOrNull(context)
            ?: return returnData.setErrorMsg("参数错误")
        val entity = convertToEntity(body)
        val userNameSpace = getUserNS(context)
        val db = DB.table<T>(userNameSpace, getTableName())
        val result = beforeDelete(entity, db)
        if (result != null) {
            return result
        }
        db.delete { checker(it, entity) }
        return returnData.setData("")
    }

    suspend fun deleteMulti(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkUserAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        preCheck(context)?.let { return it }
        var itemList = convertRequestBodyListOrNull(context)
            ?: return returnData.setErrorMsg("参数错误")
        val userNameSpace = getUserNS(context)
        val db = DB.table<T>(userNameSpace, getTableName())
        for (item in itemList) {
            val result = beforeDelete(item, db)
            if (result != null) {
                return result
            }
        }
        db.delete { it ->
            for (i in 0 until itemList.size) {
                if (checker(it, itemList[i])) {
                    return@delete true
                }
            }
            return@delete false
        }
        return returnData.setData("")
    }
}
