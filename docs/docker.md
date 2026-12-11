# 컨테이너 이미지 빌드·실행

`Dockerfile`(레포 루트)로 Core API 이미지를 만든다(AIS-44). k3s 배포(AIS-27)·CI 이미지 빌드(AIS-29)가 이 이미지를 쓴다.

## 구성

| 단계 | 내용 |
| --- | --- |
| `build` | `eclipse-temurin:25-jdk`. 빌드 스크립트만 먼저 복사해 `./gradlew dependencies`로 의존성 레이어를 캐시 → `src/` 복사 → `bootJar -x test` → `java -Djarmode=tools -jar app.jar extract --layers` |
| `runtime` | `eclipse-temurin:25-jre`. Spring Boot 레이어(`dependencies` → `spring-boot-loader` → `snapshot-dependencies` → `application`) 순서로 복사. 비루트 `app`(uid 10001)으로 `java -jar app.jar`, 포트 8080 |

- 이미지 빌드에서는 테스트를 돌리지 않는다. 테스트는 검증 명령 `./gradlew build`에서 돌린다.
- `.dockerignore`는 허용 목록(`gradlew`, `settings.gradle`, `build.gradle`, `gradle/`, `src/main/`)이다. `.env*`·`build/`·`.gradle/`·`.idea/`·`.git`·`src/test/`는 빌드 컨텍스트에 들어가지 않는다.
- 코드만 바뀌면 `application` 레이어(약 225kB)만 새로 만든다. 의존성 레이어(약 87MB)는 `build.gradle`이 바뀔 때만 다시 만든다.
- 이미지에 `HEALTHCHECK`는 없다(JRE 이미지에 curl·wget이 없다). k8s는 매니페스트 probe로 `/actuator/health/liveness`·`/actuator/health/readiness`를 부른다.
- 프로필은 기본(프로필 없음)으로 실행한다. 로그는 JSON(설계 문서 4-2 형식)이다. `local` 프로필은 `localhost` 고정·infra `.env` import라 컨테이너에서 쓰지 않는다.

## 빌드

```bash
docker build -t ai-interview-backend:local .
```

## 환경변수

컨테이너 안에는 infra `.env`가 없다. 설정은 환경변수로 넣는다.

| 키 | 필수 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `DB_HOST` `DB_PORT` | | `localhost` `5432` | PostgreSQL 주소. bridge 네트워크·k3s에서는 넣어야 한다 |
| `DB_NAME` `DB_USER` | | `ai_interview` | infra `.env`와 같은 키 |
| `DB_PASSWORD` | ✓ | | |
| `KAFKA_BOOTSTRAP_SERVERS` | ✓ | | 브로커 주소 |
| `JWT_SECRET` | ✓ | | HS256 키, 32바이트 이상 |
| `GOOGLE_CLIENT_ID` `GOOGLE_CLIENT_SECRET` | ✓ | | Google OAuth2 |
| `OAUTH2_REDIRECT_URI` | ✓ | | 로그인 후 돌아갈 프론트엔드 주소 |
| `CORS_ALLOWED_ORIGINS` | ✓ | | 프론트엔드 Origin |
| `AI_WORKER_BASE_URL` | ✓ | | AI Worker 주소. 기동·헬스 체크에는 Worker가 떠 있지 않아도 된다(질문 생성 요청 때만 호출) |
| `JAVA_TOOL_OPTIONS` | | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` | JVM 옵션. 바꾸면 기본값을 통째로 덮어쓴다. 확정 값은 AIS-27 |
| `SERVER_PORT` | | `8080` | |
| 이메일(선택) | | | `APP_NOTIFICATION_EMAIL_ENABLED=true`, `MAIL_HOST` `MAIL_PORT` `MAIL_USERNAME` `MAIL_PASSWORD` `MAIL_FROM` |

- DB 주소는 `application.yml`의 `jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}`로 만든다. JDBC URL을 통째로 바꿔야 하면 `SPRING_DATASOURCE_URL`이 우선한다.

## 실행

로컬 인프라(`ai-interview-infra` compose)에 붙일 때는 `--network host`를 쓴다. infra Kafka의 advertised listener가 `localhost:9092`라서 bridge 네트워크의 컨테이너는 브로커에 붙지 못한다. 비밀값은 infra `.env`를 `--env-file`로 넘긴다(Docker가 읽으며 이미지에는 들어가지 않는다).

```bash
docker run --rm --network host \
  --env-file ../ai-interview-infra/.env \
  -e KAFKA_BOOTSTRAP_SERVERS=localhost:9092 \
  -e AI_WORKER_BASE_URL=http://localhost:8000 \
  -e OAUTH2_REDIRECT_URI=http://localhost:5173/oauth2/callback \
  -e CORS_ALLOWED_ORIGINS=http://localhost:5173 \
  ai-interview-backend:local

curl localhost:8080/actuator/health            # {"groups":["liveness","readiness"],"status":"UP"}
curl localhost:8080/actuator/health/liveness   # k8s livenessProbe
curl localhost:8080/actuator/health/readiness  # k8s readinessProbe
```

- 호스트 8080 포트를 `bootRun` 등이 쓰고 있으면 `-e SERVER_PORT=18080`처럼 바꾼다.
- `readiness` 그룹은 기본 구성(`readinessState`)이라 DB 상태를 보지 않는다. DB 상태는 `/actuator/health`의 `db`에 들어간다(상세는 인증 없이 보이지 않는다).

## 측정값 (2026-12-12, 12코어 CPU, Docker 29.10, `--network host`, 로컬 infra PostgreSQL·Kafka)

| 항목 | 값 |
| --- | --- |
| 이미지 크기 | 풀린 크기 641MB(베이스 `eclipse-temurin:25-jre` 475MB + 의존성 87MB), `docker save \| gzip` 약 194MB |
| 첫 빌드 시간 | 약 1분 33초(베이스 이미지 받은 뒤, Gradle 캐시 없음) |
| 기동 시간: `docker run` → `/actuator/health` UP | 5.8~8.0초(3회). 로그 `Started ... in 5.3 seconds` |
| 기동 직후 메모리(`docker stats`, 기동 5초 뒤) | 제한 없음(호스트 15GiB): 약 456MiB / `--memory=768m`: 약 348MiB(최대 힙 576MiB) |
