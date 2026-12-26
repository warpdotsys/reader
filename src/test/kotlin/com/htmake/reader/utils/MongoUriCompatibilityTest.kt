package com.htmake.reader.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MongoUriCompatibilityTest {
    @Test
    fun `modern tls options are normalized for the bundled Mongo driver`() {
        assertEquals(
            "mongodb://u:p@h1,h2/db?ssl=true&replicaSet=rs0&authSource=admin&sslInvalidHostNameAllowed=true",
            MongoManager.normalizeMongoUri(
                "mongodb://u:p@h1,h2/db?tls=true&replicaSet=rs0&authSource=admin&tlsAllowInvalidHostnames=true"
            )
        )
    }

    @Test
    fun `tls false and non tls query values remain intact`() {
        assertEquals(
            "mongodb://h/db?ssl=false&appName=a%20b",
            MongoManager.normalizeMongoUri("mongodb://h/db?tls=false&appName=a%20b")
        )
        assertEquals(
            "mongodb://h/db?authSource=admin",
            MongoManager.normalizeMongoUri("mongodb://h/db?authSource=admin")
        )
        assertEquals(
            "mongodb://h/db",
            MongoManager.normalizeMongoUri("mongodb://h/db")
        )
    }
}
