# ---------------------------------------------------------------------------
# DIEWEI 后端镜像（api 与 worker 共用，靠 --spring.profiles.active 区分）
#
# 多阶段构建：builder 里跑 Maven，runtime 只留 JRE + jar。
# 最终镜像不含 Maven、不含源码、不含 .m2，体积从 ~900MB 降到 ~250MB。
#
# 注意：本文件位于 docker/，构建上下文是仓库根（compose 里 context: ..），
# 否则 ../diewei-server 的路径在镜像构建时取不到。
# ---------------------------------------------------------------------------

# --- 阶段 1：构建 ---
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

# 先只拷 POM，利用 Docker 层缓存：源码变动不会导致重新下载依赖。
# 这一步抄的是「依赖不变则跳过」的经典手法，Maven 项目构建耗时的绝大部分在这里。
COPY diewei-server/pom.xml ./pom.xml
COPY diewei-server/.mvn/ ./.mvn/
COPY diewei-server/diewei-common/pom.xml ./diewei-common/pom.xml
COPY diewei-server/diewei-domain/pom.xml ./diewei-domain/pom.xml
COPY diewei-server/diewei-security/pom.xml ./diewei-security/pom.xml
COPY diewei-server/diewei-gateway/pom.xml ./diewei-gateway/pom.xml
COPY diewei-server/diewei-application/pom.xml ./diewei-application/pom.xml
COPY diewei-server/diewei-api/pom.xml ./diewei-api/pom.xml
COPY diewei-server/diewei-admin/pom.xml ./diewei-admin/pom.xml
COPY diewei-server/diewei-worker/pom.xml ./diewei-worker/pom.xml
COPY diewei-server/diewei-boot/pom.xml ./diewei-boot/pom.xml

RUN mvn -B -q -DskipTests dependency:go-offline || true

COPY diewei-server/ ./

# -DskipTests：镜像构建不跑测试，测试是 CI 的职责（阶段 7 接 CI）。
# 在镜像构建里跑测试会让反馈周期从 1 分钟变成 10 分钟，且失败原因被埋在 docker 日志里。
RUN mvn -B -q -DskipTests package

# --- 阶段 2：运行 ---
FROM eclipse-temurin:21-jre-jammy

# tzdata：容器默认 UTC，但 JVM 需要 tz 数据库才能正确解析 Asia/Shanghai（用户时区展示用）
# curl：健康检查与就绪探针
RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata curl \
 && rm -rf /var/lib/apt/lists/*

# 非 root 运行：容器逃逸的成本从「拿到 root」抬高到「拿到 root 再提权」
RUN groupadd --system --gid 1001 diewei \
 && useradd --system --uid 1001 --gid diewei --create-home diewei

WORKDIR /app
COPY --from=builder /build/diewei-boot/target/diewei-boot-*.jar /app/app.jar
RUN chown -R diewei:diewei /app

USER diewei

ENV TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseG1GC -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

# exec 形式 + 不写死 JAVA_OPTS：让 --spring.profiles.active 之类的追加参数能透传。
# 用 sh -c 是为了让 JAVA_OPTS 展开（exec 形式不经过 shell，$JAVA_OPTS 不展开）。
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar \"$@\"", "--"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD curl -fsS http://127.0.0.1:8080/actuator/health || exit 1
