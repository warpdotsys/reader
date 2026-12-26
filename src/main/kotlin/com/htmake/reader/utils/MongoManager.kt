package com.htmake.reader.utils

import com.htmake.reader.entity.MongoFile
import com.mongodb.MongoClientSettings
import com.mongodb.MongoException
import com.mongodb.client.MongoClient
import com.mongodb.client.MongoClients
import com.mongodb.client.MongoCollection
import com.mongodb.client.MongoDatabase
import org.bson.codecs.configuration.CodecRegistries
import org.bson.codecs.pojo.PojoCodecProvider

object MongoManager {

    private lateinit var mongoClient: MongoClient

    fun isInit(): Boolean {
        return ::mongoClient.isInitialized
    }

    fun connect(uri: String) {
        try {
            mongoClient = MongoClients.create(normalizeMongoUri(uri))
        } catch (e: MongoException) {
            logger.info("mongodb 连接失败，请检查链接({})是否正确", uri)
            e.printStackTrace()
        }
    }

    /**
     * MongoDB 官方连接串已普遍使用 tls=true；项目内 Java 驱动 3.8.2
     * 只识别旧的 ssl 参数，且对未知 tls 参数仅告警后按明文连接。
     * 在交给驱动前做最小规范化，不改变其余参数与顺序。
     */
    internal fun normalizeMongoUri(uri: String): String {
        val queryIndex = uri.indexOf('?')
        if (queryIndex < 0 || queryIndex == uri.lastIndex) return uri
        val prefix = uri.substring(0, queryIndex + 1)
        val query = uri.substring(queryIndex + 1)
        val normalized = query.split('&').joinToString("&") { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) return@joinToString part
            val key = part.substring(0, eq)
            val value = part.substring(eq + 1)
            val normalizedKey = when (key.lowercase()) {
                "tls" -> "ssl"
                "tlsallowinvalidhostnames" -> "sslInvalidHostNameAllowed"
                else -> key
            }
            "$normalizedKey=$value"
        }
        return prefix + normalized
    }

    fun db(db: String): MongoDatabase? {
        if (!isInit()) {
            return null
        }
        val pojoCodecProvider = PojoCodecProvider.builder().automatic(true).build()
        val pojoCodecRegistry = CodecRegistries.fromRegistries(
            MongoClientSettings.getDefaultCodecRegistry(),
            CodecRegistries.fromProviders(pojoCodecProvider)
        )
        return mongoClient.getDatabase(db).withCodecRegistry(pojoCodecRegistry)
    }

    fun fileStorage(db: String, collection: String): MongoCollection<MongoFile>? {
        return db(db)?.getCollection(collection, MongoFile::class.java)
    }
}
