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
# webpack 4.47 自带 md4 的 wasm polyfill，Node 17+ 的 OpenSSL 3 也能跑，
# 不需要 --openssl-legacy-provider。这里固定 20，与 CI 保持一致。
FROM node:20-alpine AS web

# .git 被 .dockerignore 排除了（58MB，不该进构建上下文），
# 所以 webpack 在镜像里拿不到 git SHA，版本号会退化成 v6.1.0-nogit。
# 用 build-arg 把 SHA 传进来，镜像里的前端才能追溯到具体 commit：
#   docker build --build-arg GIT_SHA=$(git rev-parse --short HEAD) -t reader .
ARG GIT_SHA=

WORKDIR /src

# 先只拷依赖清单，利用层缓存：源码改动时不必重下依赖
COPY web/package.json web/package-lock.json ./web/
RUN cd web && npm ci --no-audit --no-fund

# 再拷前端源码，以及产物目录下的源资源
# （webpack.prod.js 的 CopyPlugin 会从 ../src/main/resources/web/{bg,img,fonts,...} 复制）
COPY web/ ./web/
COPY src/main/resources/web/ ./src/main/resources/web/

RUN cd web && GIT_SHA="${GIT_SHA}" node node_modules/webpack/bin/webpack.js --config webpack.prod.js \
 && test -f /src/src/main/resources/web/index.html \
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
#   先前端产物再拷源码，源码会把产物覆盖掉（src/main/resources/web/ 里
#   本地只有 bg/img/fonts 等源资源，index.html 和 js/css 是被 .gitignore 的）。
#   所以必须反过来 —— 先拷源码，再把 node 阶段构建出来的产物盖上去。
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
