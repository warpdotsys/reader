package com.htmake.reader.api.controller

import java.io.File

internal data class SafeUploadTarget(
    val category: String,
    val fileName: String,
    val file: File
)

/**
 * Resolves an asset upload beneath the current user's assets directory.
 * Category is kept as a single directory segment and any path prefixes sent
 * by clients in the multipart filename are discarded.
 */
internal object UploadPathPolicy {
    fun resolve(
        assetsRoot: File,
        rawCategory: String?,
        rawFileName: String?
    ): SafeUploadTarget? {
        val category = rawCategory?.trim().orEmpty().ifEmpty { "images" }
        if (category.startsWith(".") || !SafePathSegment.isValid(category)) return null

        val fileName = rawFileName
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            .orEmpty()
        if (!SafePathSegment.isValid(fileName)) {
            return null
        }

        val root = try {
            assetsRoot.canonicalFile
        } catch (_: Exception) {
            return null
        }
        val target = try {
            File(root, "$category/$fileName").canonicalFile
        } catch (_: Exception) {
            return null
        }
        if (target == root || !target.toPath().startsWith(root.toPath())) {
            return null
        }
        return SafeUploadTarget(category, fileName, target)
    }

}
