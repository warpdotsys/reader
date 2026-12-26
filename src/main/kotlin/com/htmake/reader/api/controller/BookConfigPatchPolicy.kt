package com.htmake.reader.api.controller

internal data class BookConfigPatch(
    val pdfImageWidth: Float? = null,
    val splitLongChapter: Boolean? = null,
    val reverseToc: Boolean? = null,
    val openCredits: Int? = null,
    val closeCredits: Int? = null,
    val playMode: Int? = null,
    val playSpeed: Float? = null,
    val delTag: Long? = null
) {
    val isEmpty: Boolean
        get() = pdfImageWidth == null &&
            splitLongChapter == null &&
            reverseToc == null &&
            openCredits == null &&
            closeCredits == null &&
            playMode == null &&
            playSpeed == null &&
            delTag == null
}

internal data class BookConfigPatchResult(
    val patch: BookConfigPatch? = null,
    val error: String? = null
)

/**
 * Parses the sparse update payload accepted by /book/saveBookConfig.
 *
 * Both fields are optional so older clients that only submit pdfImageWidth keep
 * working, while TXT clients can submit splitLongChapter without carrying an
 * unrelated PDF width. An explicitly supplied invalid field is rejected instead
 * of being silently ignored.
 */
internal object BookConfigPatchPolicy {
    const val DEFAULT_PDF_IMAGE_WIDTH = 800f
    const val MIN_PDF_IMAGE_WIDTH = 64f
    const val MAX_PDF_IMAGE_WIDTH = 4096f
    const val MIN_PLAY_SPEED = 0.5f
    const val MAX_PLAY_SPEED = 3.0f
    const val MIN_CREDITS = 0
    const val MAX_CREDITS = 180
    const val MIN_PLAY_MODE = 0
    const val MAX_PLAY_MODE = 3

    const val EMPTY_ERROR = "参数错误"
    const val PDF_WIDTH_ERROR = "pdf图片宽度错误"
    const val SPLIT_LONG_CHAPTER_ERROR = "长章节拆分配置错误"
    const val REVERSE_TOC_ERROR = "目录倒序配置错误"
    const val PLAY_MODE_ERROR = "播放模式错误"
    const val PLAY_SPEED_ERROR = "播放速度错误"
    const val OPEN_CREDITS_ERROR = "片头跳过时间错误"
    const val CLOSE_CREDITS_ERROR = "片尾跳过时间错误"
    const val DEL_TAG_ERROR = "清理标签配置错误"
    const val MAX_DEL_TAG_MASK = 0xFFFF_FFFFL

    fun parse(values: Map<String, Any?>): BookConfigPatchResult {
        var pdfImageWidth: Float? = null
        var splitLongChapter: Boolean? = null
        var reverseToc: Boolean? = null
        var openCredits: Int? = null
        var closeCredits: Int? = null
        var playMode: Int? = null
        var playSpeed: Float? = null
        var delTag: Long? = null

        if (values.containsKey("pdfImageWidth") && values["pdfImageWidth"] != null) {
            val width = parseFloat(values["pdfImageWidth"])
                ?: return failure(PDF_WIDTH_ERROR)
            if (!isAllowedPdfImageWidth(width)) {
                return failure(PDF_WIDTH_ERROR)
            }
            pdfImageWidth = width
        }

        if (values.containsKey("splitLongChapter") && values["splitLongChapter"] != null) {
            splitLongChapter = parseBoolean(values["splitLongChapter"])
                ?: return failure(SPLIT_LONG_CHAPTER_ERROR)
        }

        if (values.containsKey("reverseToc") && values["reverseToc"] != null) {
            reverseToc = parseBoolean(values["reverseToc"])
                ?: return failure(REVERSE_TOC_ERROR)
        }

        if (values.containsKey("openCredits") && values["openCredits"] != null) {
            openCredits = parseInt(values["openCredits"])
                ?: return failure(OPEN_CREDITS_ERROR)
            if (openCredits !in MIN_CREDITS..MAX_CREDITS) {
                return failure(OPEN_CREDITS_ERROR)
            }
        }

        if (values.containsKey("closeCredits") && values["closeCredits"] != null) {
            closeCredits = parseInt(values["closeCredits"])
                ?: return failure(CLOSE_CREDITS_ERROR)
            if (closeCredits !in MIN_CREDITS..MAX_CREDITS) {
                return failure(CLOSE_CREDITS_ERROR)
            }
        }

        if (values.containsKey("playMode") && values["playMode"] != null) {
            playMode = parseInt(values["playMode"])
                ?: return failure(PLAY_MODE_ERROR)
            if (playMode !in MIN_PLAY_MODE..MAX_PLAY_MODE) {
                return failure(PLAY_MODE_ERROR)
            }
        }

        if (values.containsKey("playSpeed") && values["playSpeed"] != null) {
            playSpeed = parseFloat(values["playSpeed"])
                ?: return failure(PLAY_SPEED_ERROR)
            if (!isAllowedPlaySpeed(playSpeed)) {
                return failure(PLAY_SPEED_ERROR)
            }
        }

        if (values.containsKey("delTag") && values["delTag"] != null) {
            val parsedDelTag = parseLong(values["delTag"])
                ?: return failure(DEL_TAG_ERROR)
            if (parsedDelTag !in 0L..MAX_DEL_TAG_MASK) {
                return failure(DEL_TAG_ERROR)
            }
            delTag = parsedDelTag
        }

        val patch = BookConfigPatch(
            pdfImageWidth = pdfImageWidth,
            splitLongChapter = splitLongChapter,
            reverseToc = reverseToc,
            openCredits = openCredits,
            closeCredits = closeCredits,
            playMode = playMode,
            playSpeed = playSpeed,
            delTag = delTag
        )
        if (patch.isEmpty) {
            return failure(EMPTY_ERROR)
        }
        return BookConfigPatchResult(patch = patch)
    }

    fun isAllowedPdfImageWidth(width: Float): Boolean {
        return width.isFinite() && width >= MIN_PDF_IMAGE_WIDTH && width <= MAX_PDF_IMAGE_WIDTH
    }

    fun normalizePdfImageWidth(width: Float): Float {
        return if (isAllowedPdfImageWidth(width)) width else DEFAULT_PDF_IMAGE_WIDTH
    }

    fun isAllowedPlaySpeed(speed: Float): Boolean {
        return speed.isFinite() && speed >= MIN_PLAY_SPEED && speed <= MAX_PLAY_SPEED
    }

    private fun parseFloat(raw: Any?): Float? {
        return when (raw) {
            is Number -> raw.toFloat().takeIf { it.isFinite() }
            is String -> raw.trim().toFloatOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
    }

    private fun parseLong(raw: Any?): Long? {
        return when (raw) {
            is Byte, is Short, is Int, is Long -> (raw as Number).toLong()
            is Float, is Double -> {
                val value = (raw as Number).toDouble()
                if (value.isFinite() && value == value.toLong().toDouble()) value.toLong() else null
            }
            is String -> raw.trim().toLongOrNull()
            else -> null
        }
    }

    private fun parseBoolean(raw: Any?): Boolean? {
        return when (raw) {
            is Boolean -> raw
            is Number -> when (raw.toInt()) {
                0 -> false
                1 -> true
                else -> null
            }
            is String -> when (raw.trim().lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun parseInt(raw: Any?): Int? {
        val number = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        if (!number.isFinite() || number != number.toLong().toDouble()) return null
        return number.toLong().let { value ->
            if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) null else value.toInt()
        }
    }

    private fun failure(message: String): BookConfigPatchResult {
        return BookConfigPatchResult(error = message)
    }
}
