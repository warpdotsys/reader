# Reader —— 由本仓库源码构建
#
# 两阶段：JDK 21 打 bootJar → JRE 21 运行。
#
# 构建：
#   docker build -t reader:3.2.16 .
#
# 敏感配置（secureKey / inviteCode / 账号 / 代理密码）一律不进镜像，
# 运行时用 -e 或 compose 的 env_file 传入。参见 README「部署」一节。

# ---------- 构建阶段 ----------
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

# 再拷源码
COPY src/                 ./src/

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

COPY --from=build /src/build/libs/reader-pro-3.2.14.jar /app/bin/reader.jar

# 数据目录外挂：books / covers / cache / logs / 用户数据都在这里
VOLUME ["/storage"]

EXPOSE 8080

ENTRYPOINT ["/__cacert_entrypoint.sh"]
CMD ["java", "-jar", "/app/bin/reader.jar"]
