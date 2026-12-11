# syntax=docker/dockerfile:1
# Core API(Spring Boot) 이미지 (AIS-44). 빌드·실행 방법은 docs/docker.md

# ---- build: Gradle로 bootJar를 만들고 Spring Boot 레이어로 풀어 둔다 ----
FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace

# 의존성 레이어: 빌드 스크립트만 바뀌지 않으면 src 변경 시 다시 받지 않는다.
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew --no-daemon --quiet dependencies > /dev/null

# 테스트는 이미지 빌드에서 돌리지 않는다(검증 명령 ./gradlew build에서 돌린다).
COPY src src
RUN ./gradlew --no-daemon bootJar -x test \
    && cp "$(find build/libs -name '*.jar' ! -name '*-plain.jar')" app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination extracted

# ---- runtime: JRE만 두고 비루트 사용자로 실행한다 ----
FROM eclipse-temurin:25-jre AS runtime
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app

# 자주 바뀌지 않는 순서로 복사해 레이어 캐시를 살린다.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

# JVM 옵션은 JAVA_TOOL_OPTIONS로 바꾼다(docker run -e / k8s env). 확정 값은 AIS-27에서 정한다.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
