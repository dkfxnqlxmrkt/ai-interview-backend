# CLAUDE.md

AI 면접 시스템의 Spring Boot 백엔드 레포지토리. 멀티레포 구성·의존 관계는 워크스페이스 `CLAUDE.md` 참고.

## 기술 스택

- Java 25, Spring Boot 4.2, Gradle 9 (Wrapper 사용)
- Spring Web MVC, Data JPA, Validation, Actuator, Lombok, Jackson 3 (`tools.jackson.*`)
- Spring Security 7: JWT Resource Server(HS256), OAuth2 Client(Google)
- PostgreSQL + pgvector, Flyway 마이그레이션
- Kafka(Spring Kafka): 도메인 이벤트를 커밋 후(AFTER_COMMIT) 발행, `report.generated` 소비(재시도·DLQ)
- SSE(`SseEmitter`) 리포트 알림, 이메일 알림(Spring Mail, 기본 꺼짐)

## 검증 명령

커밋·PR 전에 돌린다.

```bash
./gradlew build          # 빌드 + spotlessCheck(포맷 검사) + 테스트. PR 전 필수
./gradlew spotlessCheck  # 포맷 검사만 (Java 변경이 없을 때 등)
./gradlew spotlessApply  # 포맷 고치기
./gradlew test           # 테스트
./gradlew test --tests '*ClassName*'   # 단일 테스트
```

- 테스트: Docker만 실행 중이면 된다. Testcontainers가 `pgvector/pgvector:pg17`·`apache/kafka:3.8.0` 컨테이너를 띄우고 Flyway 마이그레이션까지 적용한다.
  - 통합 테스트는 `@IntegrationTest`(`support` 패키지)를 붙인다. Testcontainers + MockMvc + `test` 프로필(`application-test.yml`)이 적용되고, 같은 설정의 테스트끼리 컨텍스트를 재사용한다.
  - 테스트 데이터는 공유 DB에 남으므로 아이디·이메일은 UUID로 매번 다르게 만든다.
  - 테스트에서는 주기 작업(`app.scheduling.enabled=false`)을 끈다. 하트비트·분석 타임아웃 로직은 서비스를 직접 호출해 테스트하고, 등록 여부는 `ApplicationContextRunner` 테스트로 확인한다.
  - Kafka 토픽은 테스트끼리 공유하므로 메시지 키(테스트가 만든 sessionId·userId)로 걸러서 본다. (`support/KafkaTestRecords`)
  - `@MockitoBean`·`@TestPropertySource`로 컨텍스트를 따로 띄우는 테스트는 `app.notification.consumer-group`을 다르게 준다. 같은 Consumer Group이면 컨텍스트끼리 파티션을 나눠 가져 다른 테스트가 메시지를 받지 못한다.

### CI (GitHub Actions)

- `.github/workflows/ci.yml`: `develop` 대상 PR과 `develop` push마다 JDK 25(temurin, Gradle 캐시)로 `./gradlew build`(spotlessCheck + 테스트)를 돌린다. Testcontainers는 러너의 Docker를 쓴다. 실패하면 `build/reports/tests`를 artifact `test-reports`로 올린다.
- 체크 이름은 `test`이고 `develop` 브랜치 보호의 필수 체크다. 실패하면 PR을 병합할 수 없다. 필수 체크이므로 워크플로에 `paths` 필터를 걸지 않는다(문서만 바뀐 PR에서 체크가 안 돌면 병합이 막힌다).
- job 이름을 바꾸면 브랜치 보호의 필수 체크 이름도 같이 바꾼다.
- `develop` push에서는 `test` 통과 뒤 `image` job이 `ghcr.io/dkfxnqlxmrkt/ai-interview-backend`에 같은 이미지를 `develop-<git sha>`·`develop` 태그로 올린다(PR에서는 건너뜀). 로컬 k3d 배포가 `develop` 태그의 digest를 추적한다.

## 로컬 실행

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

- `local` 프로필 + `localhost:5432` PostgreSQL, `localhost:9092` Kafka(`ai-interview-infra`의 docker compose) 필요. DB 주소는 `application.yml`이 `DB_HOST`(기본 `localhost`)·`DB_PORT`(기본 `5432`)·`DB_NAME`·`DB_USER`로 만들고, Kafka 주소는 `application-local.yml`에 있다.
  - 비밀값은 `../ai-interview-infra/.env` 하나만 채우면 된다(키 목록은 infra `.env.example`, 필수: `DB_NAME`·`DB_USER`(기본 `ai_interview`), `DB_PASSWORD`, `JWT_SECRET`(32바이트 이상), `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`). `local` 프로필만 `spring.config.import: optional:file:../ai-interview-infra/.env[.properties]`로 읽고, 파일이 없으면 무시한다.
  - 같은 키의 OS 환경변수가 있으면 환경변수가 `.env`보다 우선한다(Spring 외부 설정 우선순위: 환경변수 > config 파일·import). `.env`는 properties 형식으로 읽으므로 값을 따옴표로 감싸지 않는다.
  - `local` 외 프로필은 `OAUTH2_REDIRECT_URI`, `CORS_ALLOWED_ORIGINS`, `AI_WORKER_BASE_URL`, `KAFKA_BOOTSTRAP_SERVERS`도 필요하고, 로그가 JSON(설계 문서 4-2 형식)으로 출력된다.
  - 메일(SMTP): `MAIL_HOST`(기본 `localhost`), `MAIL_PORT`(기본 `1025`, 로컬 Mailpit), `MAIL_USERNAME`·`MAIL_PASSWORD`(있을 때만 SMTP 인증), `MAIL_FROM`(기본 `no-reply@ai-interview.localhost`). 가입 인증 코드 메일은 항상 보내므로 SMTP가 없으면 일반 가입이 `503 EMAIL_SEND_FAILED`다. 로컬은 infra compose의 Mailpit(웹 `http://localhost:8025`)에서 받은 메일을 본다.
  - 리포트 완료 이메일 알림(선택): `APP_NOTIFICATION_EMAIL_ENABLED=true`

## 컨테이너 이미지

```bash
docker build -t ai-interview-backend:local .
```

- 멀티 스테이지 `Dockerfile`(JRE 25, 비루트 uid 10001), 허용 목록 `.dockerignore`. 실행 환경변수·측정값은 `docs/docker.md`.
- 헬스 체크: `/actuator/health`, k8s probe용 `/actuator/health/liveness`·`/actuator/health/readiness`(인증 없음).

## 프로젝트 구조

- 기본 패키지: `com.aiinterview.aiinterviewbackend`
- 설정: `src/main/resources/application.yml`, `application-local.yml`
- DB 마이그레이션: `src/main/resources/db/migration/V{n}__{설명}.sql`
- 기능별 패키지: `{feature}/api`(컨트롤러·요청/응답), `{feature}/application`(서비스), `{feature}/domain`(엔티티·리포지토리)
  - `global/error`: `ErrorCode` + `BusinessException`을 던지면 `GlobalExceptionHandler`가 공통 에러 응답으로 변환
  - `global/trace`: `X-Trace-Id` → MDC `traceId`, `global/security`: Security·CORS 설정
  - `global/kafka`: 토픽 선언(`KafkaTopics`), 공통 본문·헤더를 붙여 발행하는 `KafkaEventPublisher`, Consumer 재시도·DLQ(`KafkaConsumerConfig`), 멱등성 기록(`ProcessedEvents`)
  - `global/config`: 스케줄링(`app.scheduling.enabled`), `@Async`(MDC 전달)
  - `notification`: SSE 구독·연결 관리, `report.generated` Consumer, 이메일 발송

## 개발 규칙

### DB / JPA
- 스키마 변경은 반드시 새 Flyway 마이그레이션 파일로 추가한다. 이미 적용된 `V*.sql`은 수정하지 않는다.
- `ddl-auto: validate`이므로 엔티티와 마이그레이션 스키마가 일치해야 한다.
- `open-in-view: false` — 지연 로딩은 트랜잭션(서비스 계층) 안에서 처리한다.

### Kafka
- Kafka 발행은 도메인 이벤트(`publishEvent`) → `@TransactionalEventListener(AFTER_COMMIT)` → `KafkaEventPublisher` 순서로 한다. 도메인 이벤트는 `@Transactional` 메서드 안에서 발행해야 리스너가 실행된다.
- `KafkaTemplate.send().get()`으로 기다리지 않고, 발행 실패는 예외 대신 `ERROR` 로그로만 남긴다. (커밋 후 예외를 던지면 API가 500으로 응답한다)
- 메시지 형식(본문·헤더·키)은 설계 문서 3-3 2장을 따른다.
- Consumer는 비즈니스 로직과 같은 트랜잭션에서 `ProcessedEvents.markProcessed(eventId, consumerGroup)`를 호출하고, `false`면 건너뛴다. SSE·이메일 같은 DB 밖 부수 효과는 커밋 후(AFTER_COMMIT)에 실행한다.
- 계약과 다른 메시지는 `InvalidEventException`을 던진다. 재시도 없이 바로 `<토픽>.dlq`로 간다. 그 밖의 예외는 3회 재시도 후 DLQ로 간다.

### 레포 간 계약
- `src/test/resources/contracts/`(JSON Schema + 예시, 구조는 그 폴더 `README.md`)가 backend·worker·frontend 계약의 기계 검증용 원본이다. worker·frontend CI가 `develop`에서 이 폴더를 받아 검증한다.
- REST 응답·Kafka 이벤트·AI Worker 요청 형식을 바꾸면 같은 PR에서 스키마·예시를 함께 바꾼다(원본 Confluence 문서 → backend → 소비 레포 순서). 계약 테스트는 `contract` 패키지, 검증 헬퍼는 `support/Contracts`.

### 보안
- 비밀번호, API Key, Secret 등은 커밋하지 않는다. `${ENV_VAR}` 형태로 주입한다.
- `.env`, `application-secret*.yml` 등 민감 파일을 읽거나 커밋하지 않는다.
  - `.claude/settings.json` deny는 실제 비밀값 파일(`.env`, `.env.local`, `.env.*.local`, `.env.development`, `.env.production`, `.env.test`, 이웃 레포 포함)만 막는다. 키 목록 원본인 `.env.example`(infra 포함)은 읽을 수 있다. 새 비밀값 파일 이름을 쓰게 되면 deny에 추가한다.

## Git 워크플로

Git 규칙은 아래 문서를 따른다. (규칙 원본은 Confluence, 레포 내 요약은 CONTRIBUTING.md — 이 파일에 중복 작성하지 않는다.)

@CONTRIBUTING.md

Claude Code 작업 시 추가 사항:

- 커밋은 `git commit -m`/`-F`로 작성하므로 `.gitmessage.txt` 템플릿이 적용되지 않는다. 위 Commit Convention의 body/footer 형식을 직접 따른다.
- 작업 사이클: `/aic:start AIS-n` → 구현 → `/aic:commit` → `/aic:pr` → `/aic:finish` (공통 플러그인 `aic`)
- Java 파일을 수정하면 PostToolUse 훅이 해당 파일을 Spotless로 자동 포맷한다. 따로 포맷하지 않아도 되며, 훅이 포맷 실패를 보고하면 대부분 문법 오류이므로 해당 위치를 고친다.
- 훅이 파일을 다시 쓰므로, 같은 파일을 이어서 수정할 때는 최신 내용을 다시 읽고 수정한다.

## 커밋 규칙

- 스테이징 제외: `.env*`(`.env.example` 제외), `application-secret*.yml`, `build/`, `.gradle/`
- 같은 커밋에 둘 것: Flyway 마이그레이션(`V{n}__*.sql`)과 그것을 쓰는 엔티티 변경. `ddl-auto: validate`라 따로 두면 중간 커밋에서 애플리케이션·테스트가 뜨지 않는다.
- scope: 기능 패키지명(`auth`, `admin`, `user`, `interview`, `notification`) 또는 영역(`db`, `kafka`, `claude`, `config`)

## PR 확인 사항

- 리뷰어 주의 항목(`.claude/aic.json`의 `reviewFlags`)에 걸리면 본문 "주요 변경 사항"에 적는다.
  - DB 마이그레이션: 새 파일명과 스키마 변경 요약
  - 설정 파일: 새 설정 키·환경변수와 기본값, 로컬·운영에 필요한 값
  - API 계층·에러 코드: 요청·응답·경로·에러 코드 변경과 프론트엔드·Worker 호환성 (호환되지 않으면 `BREAKING CHANGE`)
  - 보안 설정·빌드 의존성: 바뀐 인증·인가·CORS 규칙, 추가·변경한 의존성
- Docker가 실행 중이 아니어서 테스트를 못 돌렸으면 그 사실을 그대로 적는다. 결과를 추측해 적지 않는다.
- 병합 전 `gh pr checks`로 CI 체크 `test` 통과를 확인한다.
- 테스트 항목 형식: "`./gradlew build` 통과 (테스트 n개)". 일부만 돌렸으면 실제로 돌린 명령을 적는다(예: "`./gradlew spotlessCheck` 통과, 테스트 미실행(설정만 변경)").

## graphify

`graphify-out/`에 지식 그래프(god node, 커뮤니티 구조, 파일 간 관계)가 있다.

규칙:
- `graphify-out/graph.json`이 있으면 코드베이스 질문에서 처음 grep·검색·소스 파일 읽기 전에 그래프를 먼저 쓴다. 코드를 탐색하는 서브에이전트 프롬프트에도 이 규칙을 넣는다.
  - 구조 조회는 `file:line`을 돌려주는 명령을 쓴다: `graphify def NAME`, `graphify callers NAME` / `graphify callees NAME`(호출자의 호출자는 `--depth 3`), `graphify chain FROM TO`, `graphify importers FILE`, `graphify tests NAME`, `graphify outline FILE`. `callers`는 이미 rg로 교차 확인하므로 grep으로 다시 확인하지 않는다.
  - 기능이 여러 파일에 걸친 넓은 질문은 `graphify query "<질문>"`, 관계는 `graphify path "<A>" "<B>"`, 특정 개념은 `graphify explain "<개념>"`을 쓴다.
  - 답이 Markdown 제목 아래에 있으면 `graphify section "<제목>"`으로 그 절만 출력한다(.md를 열지 않는다).
  - 원본 파일은 이 명령들이 가리킨 줄만 읽는다. 이 명령들은 범위를 좁힌 부분 그래프를 돌려줘서 보통 `GRAPH_REPORT.md`나 grep 결과보다 훨씬 작다.
- `graphify-out/wiki/index.md`가 있으면 넓은 탐색에는 원본 소스 대신 그것을 쓴다.
- `graphify-out/GRAPH_REPORT.md`는 넓은 아키텍처 검토나 query·path·explain으로 맥락이 부족할 때만 읽는다.
- 코드를 고친 뒤 `graphify update .`로 그래프를 최신화한다(AST만, API 비용 없음).
- `graphify-out/`은 커밋하지 않는다(`.gitignore`). 그래프가 없으면(새 worktree 등) `graphify update .`로 만든다.
