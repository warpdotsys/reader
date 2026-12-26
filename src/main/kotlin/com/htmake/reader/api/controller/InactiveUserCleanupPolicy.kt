package com.htmake.reader.api.controller

object InactiveUserCleanupPolicy {
    const val INVALID_DAYS_MESSAGE = "清理天数必须大于 0"
    private const val DAY_MILLIS = 86_400_000L

    fun validationError(day: Int): String? {
        return if (day <= 0) INVALID_DAYS_MESSAGE else null
    }

    fun cutoffMillis(nowMillis: Long, day: Int): Long {
        require(day > 0) { INVALID_DAYS_MESSAGE }
        return nowMillis - day.toLong() * DAY_MILLIS
    }
}
