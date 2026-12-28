# 컨테이너 이미지 빌드·실행

`Dockerfile`(레포 루트)로 Core API 이미지를 만든다(AIS-44). k3s 배포(AIS-27)와 CI 이미지 빌드(`develop`은 AIS-73, 운영은 AIS-29)가 이 `Dockerfile`을 쓴다.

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

## CI 이미지와 로컬 k3d 자동 배포

`develop`에 병합하면 사람 손 없이 로컬 k3d까지 반영된다(AIS-73).

1. `develop` push → CI(`.github/workflows/ci.yml`)의 `test` 통과 → `image` job이 linux/amd64 이미지를 빌드한다. PR에서는 `image` job을 건너뛴다.
2. 같은 이미지를 `ghcr.io/dkfxnqlxmrkt/ai-interview-backend`에 태그 2개로 올린다.
   - `develop`: 최신 `develop` 이미지. 배포가 추적하는 태그
   - `develop-<git sha>`: 어느 커밋의 이미지인지 찾거나 특정 커밋으로 고정할 때 쓰는 태그
3. 로컬 k3d의 ArgoCD Image Updater가 `develop` 태그의 digest 변경을 보고 새 이미지를 배포한다. `org.opencontainers.image.revision` 라벨(커밋 sha)이 커밋마다 달라 코드가 같아도 digest가 바뀐다.

공개 패키지라 로그인 없이 받을 수 있다.

```bash
docker pull ghcr.io/dkfxnqlxmrkt/ai-interview-backend:develop
```

클러스터 설치, 배포 확인, 되돌리기는 `ai-interview-gitops`의 `docs/deploy.md`를 따른다. 운영 이미지와 배포는 AIS-29에서 다룬다.

## 환경변수

컨테이너 안에는 infra `.env`가 없다. 설정은 환경변수로 넣는다.

| 키 | 필수 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `DB_HOST` `DB_PORT` | | `localhost` `5432` | PostgreSQL 주소. compose 네트워크(`postgres`)·k3s에서는 넣어야 한다 |
| `DB_NAME` `DB_USER` | | `ai_interview` | infra `.env`와 같은 키 |
| `DB_PASSWORD` | ✓ | | |
| `KAFKA_BOOTSTRAP_SERVERS` | ✓ | | 브로커 주소. compose 네트워크 컨테이너는 `kafka:29092`, 호스트 프로세스는 `localhost:9092` |
| `JWT_PRIVATE_KEY` | ✓ | | Access Token 서명 개인키(RS256). RSA 2048비트 이상, PKCS#8 DER의 Base64 한 줄. 형식이 틀리면 기동하지 않는다 |
| `JWT_ADDITIONAL_PUBLIC_KEYS` | | (빈 값) | 키 교체 때 함께 받는 공개키(새 키·이전 키). X.509 SubjectPublicKeyInfo DER의 Base64, 쉼표로 구분 |
| `GOOGLE_CLIENT_ID` `GOOGLE_CLIENT_SECRET` | ✓ | | Google OAuth2 |
| `OAUTH2_REDIRECT_URI` | ✓ | | 로그인 후 돌아갈 프론트엔드 주소 |
| `CORS_ALLOWED_ORIGINS` | ✓ | | 프론트엔드 Origin |
| `AI_WORKER_BASE_URL` | ✓ | | AI Worker 주소. 기동·헬스 체크에는 Worker가 떠 있지 않아도 된다(질문 생성 요청 때만 호출) |
| `JAVA_TOOL_OPTIONS` | | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` | JVM 옵션. 바꾸면 기본값을 통째로 덮어쓴다. 확정 값은 AIS-27 |
| `SERVER_PORT` | | `8080` | |
| 메일(SMTP) | | `MAIL_HOST`=`localhost`, `MAIL_PORT`=`1025`, `MAIL_FROM`=`no-reply@ai-interview.localhost` | `MAIL_USERNAME` `MAIL_PASSWORD`(있을 때만 SMTP 인증). 가입 인증 코드 메일은 항상 보낸다. 리포트 완료 이메일은 `APP_NOTIFICATION_EMAIL_ENABLED=true`일 때만 |

- DB 주소는 `application.yml`의 `jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}`로 만든다. JDBC URL을 통째로 바꿔야 하면 `SPRING_DATASOURCE_URL`이 우선한다.
- JWT 키는 아래 명령으로 만든다. OpenSSL 3.0의 `genpkey -outform DER`는 PKCS#1을 내므로 `pkcs8`을 거친다. 공개키는 `GET /.well-known/jwks.json`(인증 없음)으로 제공한다. 키 교체 순서는 설계 문서 3-2의 1-1을 따른다.

```bash
# JWT_PRIVATE_KEY
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 | openssl pkcs8 -topk8 -nocrypt -outform DER | base64 -w0
# 개인키에서 JWT_ADDITIONAL_PUBLIC_KEYS에 넣을 공개키 뽑기
printf %s "$JWT_PRIVATE_KEY" | base64 -d | openssl pkey -inform DER -pubout -outform DER | base64 -w0
```

## 실행

### 로컬 인프라와 함께: infra compose `app` 프로필 (기본)

`ai-interview-infra`의 compose `app` 프로필이 이 레포를 빌드해(`build: ../ai-interview-backend` → `ai-interview-backend:local`) postgres·kafka와 같은 네트워크에서 띄운다(AIS-55). 비밀값은 infra `.env`를 `env_file`로 넣고, 컨테이너 안 주소(`DB_HOST=postgres`, `KAFKA_BOOTSTRAP_SERVERS=kafka:29092`, `AI_WORKER_BASE_URL=http://worker:8000`)와 `OAUTH2_REDIRECT_URI`·`CORS_ALLOWED_ORIGINS`(`http://localhost:5173` 기준)는 compose가 넣는다.

```bash
cd ../ai-interview-infra
docker compose --profile app up -d --build        # postgres·kafka + backend·worker (이미지 빌드 포함)
docker compose --profile app ps                   # backend가 healthy인지 확인
docker compose --profile app logs -f backend

curl localhost:8080/actuator/health            # {"groups":["liveness","readiness"],"status":"UP"}
curl localhost:8080/actuator/health/liveness   # k8s livenessProbe
curl localhost:8080/actuator/health/readiness  # k8s readinessProbe
```

- worker도 함께 뜬다. Ollama 없이 띄우려면 `LLM_PROVIDER=fake docker compose --profile app up -d`. 자세한 명령은 infra `CLAUDE.md`를 따른다.
- 호스트에서 `bootRun`이 8080을 쓰고 있으면 포트 충돌로 뜨지 않는다. 둘 중 하나만 쓴다.
- compose healthcheck는 JRE 이미지에 curl·wget이 없어 `bash`의 `/dev/tcp`로 `/actuator/health/readiness`를 불러 `"status":"UP"`를 확인한다.

### 단독 `docker run`: compose 네트워크에 붙이기

이 레포에서 빌드한 이미지를 직접 띄울 때는 infra compose 네트워크(`ai-interview-infra_default`, compose 프로젝트 이름 = infra 폴더 이름. `docker network ls`로 확인)에 붙인다. infra Kafka가 컨테이너용 리스너 `kafka:29092`를 따로 광고하므로 같은 네트워크의 컨테이너는 이 주소로 브로커에 붙는다. 비밀값은 infra `.env`를 `--env-file`로 넘긴다(Docker가 읽으며 이미지에는 들어가지 않는다).

```bash
docker run --rm --name ai-interview-backend-dev \
  --network ai-interview-infra_default -p 18080:8080 \
  --env-file ../ai-interview-infra/.env \
  -e DB_HOST=postgres \
  -e KAFKA_BOOTSTRAP_SERVERS=kafka:29092 \
  -e AI_WORKER_BASE_URL=http://worker:8000 \
  -e OAUTH2_REDIRECT_URI=http://localhost:5173/oauth2/callback \
  -e CORS_ALLOWED_ORIGINS=http://localhost:5173 \
  ai-interview-backend:local

curl localhost:18080/actuator/health
```

- 호스트 포트는 compose `backend`(8080)·`bootRun`과 겹치지 않게 `-p 18080:8080`처럼 바꾼다. 컨테이너 이름도 compose의 `ai-interview-backend`와 다르게 준다.
- `AI_WORKER_BASE_URL`은 compose `worker`가 떠 있을 때의 주소다. 기동·헬스 체크에는 Worker가 없어도 된다.
- Kafka 브로커는 `kafka:29092`(컨테이너용)를 쓴다. `localhost:9092`는 호스트용 리스너라 compose 네트워크 컨테이너에서는 브로커에 붙지 못한다.

### 호스트 프로세스로 실행

컨테이너 없이 호스트에서 `bootRun`(`local` 프로필)으로 실행하면 지금처럼 `localhost:5432`·`localhost:9092`(호스트용 리스너)에 붙는다. 방법은 레포 `CLAUDE.md`의 "로컬 실행"을 따른다.

### 참고

- `readiness` 그룹은 기본 구성(`readinessState`)이라 DB 상태를 보지 않는다. DB 상태는 `/actuator/health`의 `db`에 들어간다(상세는 인증 없이 보이지 않는다).

## 측정값 (2026-12-12, 12코어 CPU, Docker 29.10, 로컬 infra PostgreSQL·Kafka)

측정 조건: AIS-55 이전(infra Kafka에 컨테이너용 리스너가 없던 때)에 `docker run --network host`로 띄워 잰 값이다. 네트워크 방식만 다르고 이미지는 같으므로 값은 그대로 둔다.

| 항목 | 값 |
| --- | --- |
| 이미지 크기 | 풀린 크기 641MB(베이스 `eclipse-temurin:25-jre` 475MB + 의존성 87MB), `docker save \| gzip` 약 194MB |
| 첫 빌드 시간 | 약 1분 33초(베이스 이미지 받은 뒤, Gradle 캐시 없음) |
| 기동 시간: `docker run` → `/actuator/health` UP | 5.8~8.0초(3회). 로그 `Started ... in 5.3 seconds` |
| 기동 직후 메모리(`docker stats`, 기동 5초 뒤) | 제한 없음(호스트 15GiB): 약 456MiB / `--memory=768m`: 약 348MiB(최대 힙 576MiB) |
