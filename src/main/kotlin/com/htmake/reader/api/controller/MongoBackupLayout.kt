package com.htmake.reader.api.controller

import java.io.File

/**
 * Maps the JSON files used by the legacy MongoDB backup routes onto the exact
 * storage paths used by saveStorage/getStorage.
 *
 * Backup filenames already carry the ".json" suffix. Passing those names to
 * getStorage/saveStorage appended another suffix and addressed files such as
 * `bookshelf.json.json` instead of the real `bookshelf.json`.
 */
internal class MongoBackupLayout(
    storageRoot: File,
    private val backupFileNames: List<String>
) {
    private val dataRoot = File(storageRoot, DATA_PREFIX)

    fun isSafeNamespace(userNameSpace: String): Boolean =
        SafePathSegment.isValid(userNameSpace)

    fun namespaceDataFile(userNameSpace: String, fileName: String): File =
        File(File(dataRoot, userNameSpace), fileName)

    fun usersDataFile(): File = File(dataRoot, USERS_FILE_NAME)

    fun namespaceMongoPath(userNameSpace: String, fileName: String): String =
        "$DATA_PREFIX/$userNameSpace/$fileName"

    fun usersMongoPath(): String = "$DATA_PREFIX/$USERS_FILE_NAME"

    fun collectSnapshot(namespaces: Collection<String>): LinkedHashMap<String, String> {
        val snapshot = linkedMapOf<String, String>()
        for (userNameSpace in namespaces) {
            if (!isSafeNamespace(userNameSpace)) continue
            for (fileName in backupFileNames) {
                val localFile = namespaceDataFile(userNameSpace, fileName)
                if (localFile.isFile) {
                    snapshot[namespaceMongoPath(userNameSpace, fileName)] =
                        localFile.readText(Charsets.UTF_8)
                }
            }
        }
        val usersFile = usersDataFile()
        if (usersFile.isFile) {
            snapshot[usersMongoPath()] = usersFile.readText(Charsets.UTF_8)
        }
        return snapshot
    }

    companion object {
        private const val DATA_PREFIX = "data"
        private const val USERS_FILE_NAME = "users.json"
    }
}
