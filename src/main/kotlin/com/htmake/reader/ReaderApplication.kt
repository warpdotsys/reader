package com.htmake.reader

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.htmake.reader.api.YueduApi
import io.vertx.core.Vertx
import io.vertx.core.VertxOptions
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
        /*
         * event loop 池固定 4 个。
         *
         * Vert.x 默认是 2 × CPU 核数 —— 这台机器 32 核，于是启动后会有
         * **64 个 vert.x-eventloop 线程**。对一个单用户 / 小团队的阅读服务
         * 来说这完全是浪费：event loop 是异步的，4 个就足以处理成千上万个
         * 连接（今早压测：12 轮全源搜索 + 书架/书源/分组请求，API 全程 200）。
         *
         * worker 池保持默认（20），那是给真正阻塞的任务用的。
         */
        val vertx by lazy {
            Vertx.vertx(
                VertxOptions().setEventLoopPoolSize(4)
            )
        }

        fun vertx() = vertx
    }
}
