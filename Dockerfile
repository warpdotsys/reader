# Reader —— 由本仓库源码构建
#
# 三阶段：Node 构建前端 → JDK 21 打 bootJar → JRE 21 运行。
#
# 前端产物不入库（见 .gitignore），所以镜像构建时必须自己先构建出来，
# 否则 src/main/resources/web/ 里只有 bg/img/fonts 等源资源，jar 里没有界面。
#
# 构建：
#   docker build -t reader:3.2.29 .
#
# 敏感配置（secureKey / inviteCode / 账号 / 代理密码）一律不进镜像，
# 运行时用 -e 或 compose 的 env_file 传入。参见 README「部署」一节。

# ---------- 前端构建阶段 ----------
# 现役前端为无构建静态 SPA（web/js + web/css + web/index.html）。
# 通过 node web/build.mjs 同步到 src/main/resources/web/ 并注入资源版本号。
FROM node:20-alpine AS web

# 保留 build-arg 兼容 CI；资源版本号由 web/build.mjs 基于产物内容哈希生成。
ARG GIT_SHA=

WORKDIR /src

COPY web/ ./web/

RUN node web/build.mjs \
 && test -f /src/src/main/resources/web/index.html \
 && test -f /src/src/main/resources/web/js/app.js \
 || (echo "前端产物缺失" && exit 1)

# ---------- 后端构建阶段 ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# 先只拷构建脚本与本地依赖，利用层缓存：
# 源码改动时不必重下 Gradle 发行包和全部依赖
COPY gradle/              ./gradle/
COPY gradlew              ./gradlew
COPY gradlew.bat          ./gradlew.bat
COPY build.gradle.kts     ./
COPY settings.gradle.kts  ./
COPY gradle.properties    ./
COPY src/lib/             ./src/lib/

RUN chmod +x ./gradlew || true

# 顺序很重要：
#   先拷源码，再把 node 阶段通过 node web/build.mjs 生成的产物覆盖到
#   src/main/resources/web/（该目录已从 git 忽略，镜像内统一由 web/ 生成）。
COPY src/                 ./src/
COPY --from=web /src/src/main/resources/web/ ./src/main/resources/web/

# Spring Boot 项目里 `jar` 任务会被 skip，必须用 bootJar
RUN ./gradlew bootJar --no-daemon --console=plain

# ---------- 运行阶段 ----------
FROM eclipse-temurin:21-jre

ENV TZ=Asia/Shanghai \
    LANG=en_US.UTF-8 \
    LANGUAGE=en_US:en \
    LC_ALL=en_US.UTF-8 \
    READER_APP_WORKDIR=/ \
    READER_APP_CACHECHAPTERCONTENT=true \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseG1GC"

WORKDIR /app

# 不写死版本号：之前硬编码 3.2.17，而 gradle.properties 已经到 3.2.29，
# docker build 会因找不到文件而失败
COPY --from=build /src/build/libs/ /tmp/libs/
RUN mkdir -p /app/bin \
 && JAR=$(ls /tmp/libs/reader-*.jar 2>/dev/null | head -1) \
 && test -n "$JAR" || { echo "找不到 reader-*.jar"; ls -la /tmp/libs/; exit 1; } \
 && mv "$JAR" /app/bin/reader.jar \
 && rm -rf /tmp/libs \
 && ls -la /app/bin/reader.jar

# 数据目录外挂：books / covers / cache / logs / 用户数据都在这里
VOLUME ["/storage"]

EXPOSE 8080

ENTRYPOINT ["/__cacert_entrypoint.sh"]
CMD ["java", "-jar", "/app/bin/reader.jar"]
