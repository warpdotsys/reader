// Restored from reader-pro-3.2.14.jar; see docs/PROVENANCE.md.
package com.htmake.reader

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.htmake.reader.api.YueduApi
import io.vertx.core.Vertx
import io.vertx.core.http.HttpClientOptions
import io.vertx.core.json.jackson.DatabindCodec
import io.vertx.ext.web.client.WebClient
import io.vertx.ext.web.client.WebClientOptions
import mu.KLogger
import mu.KotlinLogging
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import jakarta.annotation.PostConstruct

private val logger: KLogger = KotlinLogging.logger { }

fun main(args: Array<String>) {
    logger.info("Starting application with args: {}", args)
    SpringApplication.run(ReaderApplication::class.java, *args)
}

@SpringBootApplication(exclude = [MongoAutoConfiguration::class, MongoDataAutoConfiguration::class])
@EnableScheduling
open class ReaderApplication {

    @Autowired
    private lateinit var yueduApi: YueduApi

    @PostConstruct
    open fun deployVerticle() {
        // Vert.x 4 把 Json.mapper / prettyMapper 迁到了 DatabindCodec
        DatabindCodec.mapper().apply {
            registerKotlinModule()
            configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        }
        DatabindCodec.prettyMapper().apply {
            registerKotlinModule()
        }
        vertx().deployVerticle(yueduApi)
    }

    @Bean
    open fun webClient(): WebClient {
        val options = WebClientOptions()
        options.isTryUseCompression = true
        options.logActivity = true
        options.isFollowRedirects = true
        options.isTrustAll = true
        val httpClient = vertx().createHttpClient(HttpClientOptions().setTrustAll(true))
        val webClient = WebClient.wrap(httpClient, options)
        return webClient
    }

    companion object {
        val vertx by lazy { Vertx.vertx() }

        fun vertx() = vertx
    }
}
