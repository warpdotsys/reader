import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    java
    application
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.spring") version "2.0.21"
    id("org.springframework.boot") version "3.4.1"
}

group = "com.htmake"
// 版本号唯一源头在 gradle.properties，这里只读取
version = (project.findProperty("version") as String?) ?: "0.0.0"

java {
    // Spring Boot 3 要求 Java 17+，这里直接用 21
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
}

// The reference artifact predates every BOM that would otherwise decide these
// versions. Pin them to what BOOT-INF/lib actually shipped instead of letting
// a transitive POM silently move the runtime.
configurations.all {
    // Spring Boot 3 改用 spring-jcl 做日志桥接，commons-logging 留在类路径上会冲突
    exclude(group = "commons-logging", module = "commons-logging")
    resolutionStrategy {
        eachDependency {
            when {
                requested.group == "io.netty" -> {
                    useVersion("4.1.115.Final")
                    because("reader-pro-3.2.14.jar ships the Vert.x 3.8.5 Netty line")
                }
            }
        }
        force(
            // Kotlin 侧必须和插件版本一致：Gradle 的 Kotlin 插件需要 1.9+ 的
            // kotlin/enums/EnumEntriesKt，锁在 1.5.x 会 NoClassDefFoundError。
            // kotlin-stdlib-common 在 1.9 之后已并入 stdlib，不再单独锁定。
            "org.jetbrains.kotlin:kotlin-stdlib:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.21",
            "org.jetbrains.kotlin:kotlin-reflect:2.0.21",
            "org.slf4j:slf4j-api:2.0.16",
            "org.apache.commons:commons-lang3:3.8.1",
            // jackson 2.9.x 有多个反序列化 CVE，且与 jackson-module-kotlin 2.18 不匹配
            "com.fasterxml.jackson.core:jackson-databind:2.18.2",
            "com.fasterxml.jackson.core:jackson-core:2.18.2",
            "com.fasterxml.jackson.core:jackson-annotations:2.18.2",
            "com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.18.2"
        )
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter:3.4.1")

    implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8")
    implementation("org.jetbrains.kotlin:kotlin-reflect:1.5.21")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:1.5.2")

    // Vert.x 3.8.5 HTTP/WebSocket service
    implementation("io.vertx:vertx-core:4.5.13")
    implementation("io.vertx:vertx-web:4.5.13")
    implementation("io.vertx:vertx-web-client:4.5.13")
    implementation("io.vertx:vertx-auth-common:4.5.13")
    implementation("io.vertx:vertx-lang-kotlin:4.5.13")
    implementation("io.vertx:vertx-lang-kotlin-coroutines:4.5.13")

    // serialization
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.18.2")

    // logging
    implementation("io.github.microutils:kotlin-logging:1.6.24")
    implementation("uk.org.lidalia:sysout-over-slf4j:1.0.2")

    implementation("com.google.guava:guava:28.0-jre")

    // HTTP client stack
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.retrofit2:retrofit:2.6.1")
    implementation("com.julienviet:retrofit-vertx:1.1.3")

    // Rule-engine script host. 必须用 vendored jar：这份 rhino 比 Maven 上的
    // org.mozilla:rhino 多了 com.script.* 那 25 个类（JSR-223 脚本 API 的镜像），
    // 换成 Maven 坐标会 Unresolved reference: ScriptException。
    implementation(fileTree("src/lib") { include("rhino-*.jar") })
    implementation(fileTree("src/lib") { include("xmlpull-*.jar") })

    // source-rule parsing
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("cn.wanghaomiao:JsoupXpath:2.5.0")
    implementation("com.jayway.jsonpath:json-path:2.6.0")
    implementation("org.antlr:antlr4-runtime:4.7.2")

    // crypto helpers
    implementation("cn.hutool:hutool-core:5.8.0.M1")
    implementation("cn.hutool:hutool-crypto:5.8.0.M1")

    implementation("org.mongodb:mongodb-driver-sync:3.8.2")
    implementation("org.apache.pdfbox:pdfbox:2.0.27")

    testImplementation("org.springframework.boot:spring-boot-starter-test:3.4.1")
}

// 恢复期编译引导。传 -PrestoreBootstrap=<解包后的 BOOT-INF/classes 目录> 时，把参考制品的
// 应用类与内嵌依赖挂到 compileOnly 上：尚未迁入的类从制品解析，已迁入的类由本仓库源码提供。
// 这样每一小批源码都能独立编译、独立核验。不传该参数时制品完全不参与构建。
val restoreBootstrap: File? =
    (project.findProperty("restoreBootstrap") as String?)?.let { file(it) }
if (restoreBootstrap != null) {
    require(restoreBootstrap.isDirectory) {
        "-PrestoreBootstrap 必须指向解包后的 BOOT-INF/classes 目录"
    }
    val bootstrapLib = restoreBootstrap.parentFile.resolve("lib")
    dependencies {
        compileOnly(files(restoreBootstrap))
        if (bootstrapLib.isDirectory) {
            compileOnly(fileTree(mapOf("dir" to bootstrapLib, "include" to "*.jar")))
        }
    }
}

tasks.withType<KotlinCompile> {
    kotlinOptions {
        jvmTarget = "21"
        freeCompilerArgs = listOf("-Xsam-conversions=indy")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.withType<JavaCompile> {
    // Restoration surfaces many errors at once; javac's default cap of 100 hides the rest.
    options.compilerArgs.addAll(listOf("-Xmaxerrs", "2000"))
}

application {
    mainClass.set("com.htmake.reader.ReaderApplicationKt")
}

tasks.named<ProcessResources>("processResources") {
    filesMatching("reader-version.properties") {
        expand("version" to project.version.toString())
    }
}
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    mainClass.set("com.htmake.reader.ReaderApplicationKt")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest.attributes(
        mapOf("Implementation-Title" to "Reader Pro", "Implementation-Version" to project.version.toString())
    )
}

// The reference artifact's BOOT-INF/lib is the contract for the dependency set.
// This task fails the build when the resolved runtime classpath drifts from it;
// -PallowParityDrift downgrades a mismatch to a warning while migrating.
tasks.register("verifyDependencyParity") {
    group = "verification"
    description = "Verify the runtime classpath matches the reference artifact's BOOT-INF/lib."

    val recordedList = layout.projectDirectory.file("docs/dependencies.txt")
    val allowDrift = project.hasProperty("allowParityDrift")

    // Gradle's okio module metadata declares the JVM artifact as
    // okio-jvm-2.8.0.jar but downloads it as okio-2.8.0.jar. Same bytes; the
    // artifact name is what the reference JAR recorded.
    val declaredNames = mapOf("okio-2.8.0.jar" to "okio-jvm-2.8.0.jar")

    doLast {
        val expected = recordedList.asFile.readLines().map(String::trim).filter(String::isNotEmpty).toSortedSet()

        val resolved = configurations.getByName("runtimeClasspath").resolvedConfiguration
        val resolvedNames = resolved.resolvedArtifacts
            .map { "${it.name}-${it.moduleVersion.id.version}.jar" }
            .map { declaredNames[it] ?: it }
            .toSortedSet()
        val localNames = resolved.files
            .filter { it.extension == "jar" }
            .map { it.name }
            .filter { it.startsWith("rhino-") || it.startsWith("xmlpull-") }
            .toSortedSet()

        val actual = (resolvedNames + localNames).toSortedSet()
        val missing = expected - actual
        val extra = actual - expected

        logger.lifecycle("recorded artifacts : {}", expected.size)
        logger.lifecycle("resolved artifacts : {}", actual.size)
        if (missing.isNotEmpty()) {
            logger.lifecycle("missing ({}):", missing.size)
            missing.forEach { logger.lifecycle("  - {}", it) }
        }
        if (extra.isNotEmpty()) {
            logger.lifecycle("extra ({}):", extra.size)
            extra.forEach { logger.lifecycle("  + {}", it) }
        }
        if (missing.isEmpty() && extra.isEmpty()) {
            logger.lifecycle("runtime classpath matches the reference artifact exactly")
        } else if (allowDrift) {
            logger.warn("runtime classpath differs from the reference artifact (allowed by -PallowParityDrift)")
        } else {
            throw GradleException(
                "runtime classpath differs from the reference artifact; " +
                    "update docs/dependencies.txt only with an evidence-backed reason"
            )
        }
    }
}

tasks.named("check") {
    dependsOn("verifyDependencyParity")
}

// ---------------------------------------------------------------------------
// 桌面端打包资源同步
//
// Tauri 的 bundle.resources 指向 desktop/resources/reader.jar。
// 用一个任务把它接到 bootJar 上，避免出现「jar 升级了但桌面端还打包旧版本」
// 这种手工同步漏掉的情况。
//
// 首次构建 or jar 变化时自动拷，未变化则跳过（Gradle 增量）。
// ---------------------------------------------------------------------------
val syncDesktopJar by tasks.registering(Copy::class) {
    group = "distribution"
    description = "把 bootJar 产物同步到 desktop/resources/reader.jar"

    val jarTask = tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar")
    from(jarTask.flatMap { it.archiveFile })
    into(layout.projectDirectory.dir("desktop/resources"))
    rename { "reader.jar" }

    // 目标目录不存在时自动建
    doFirst {
        layout.projectDirectory.dir("desktop/resources").asFile.mkdirs()
    }
}

tasks.named("bootJar") {
    finalizedBy(syncDesktopJar)
}
