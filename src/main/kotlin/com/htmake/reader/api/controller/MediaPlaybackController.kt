package com.htmake.reader.api.controller

import com.htmake.reader.api.MediaPlaybackEventStore
import com.htmake.reader.api.ReturnData
import io.vertx.ext.web.RoutingContext
import kotlin.coroutines.CoroutineContext

class MediaPlaybackController(coroutineContext: CoroutineContext) :
    BaseController(coroutineContext) {

    suspend fun pullMediaPlaybackEvent(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val userNameSpace = getUserNameSpace(context)
        val waitMs = context.queryParam("waitMs").firstOrNull()?.trim()?.toLongOrNull() ?: 0L
        return returnData.setData(MediaPlaybackEventStore.default.pull(userNameSpace, waitMs))
    }
}
