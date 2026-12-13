# ---- build stage ------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace

# Resolve dependencies first so they are cached until the pom changes.
COPY pom.xml .
RUN mvn -q -B dependency:go-offline

COPY src ./src
RUN mvn -q -B -DskipTests package \
 && cp target/throttlelink-*.jar /workspace/app.jar

# ---- runtime stage ----------------------------------------------------------
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S app && adduser -S app -G app \
 && mkdir -p /data && chown app:app /data
USER app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar

# SQLite file lives on a volume so links survive container restarts (where the platform keeps volumes).
# Serial GC and a capped heap keep the footprint small enough for 512 MB free-tier instances.
ENV THROTTLELINK_DBPATH=/data/throttlelink.db \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"
VOLUME /data
EXPOSE 8080

# PORT is injected by most cloud platforms; locally it falls back to 8080.
HEALTHCHECK --interval=15s --timeout=3s --start-period=40s --retries=3 \
  CMD wget -qO- "http://localhost:${PORT:-8080}/api/health" || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
