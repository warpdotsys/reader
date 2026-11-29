package io.legado.app.utils

val Throwable.msg: String
    get() {
        val stackTrace = stackTraceToString()
        val lMsg = localizedMessage ?: "noErrorMsg"
        return if (stackTrace.isNotEmpty()) stackTrace else lMsg
    }
