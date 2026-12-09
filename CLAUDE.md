# CLAUDE.md

AI 면접 시스템의 Spring Boot 백엔드 레포지토리. (멀티레포 구성: AI Worker(FastAPI), React 프론트엔드는 별도 레포)

## 기술 스택

- Java 25, Spring Boot 4.2, Gradle 9 (Wrapper 사용)
- Spring Web MVC, Data JPA, Validation, Actuator, Lombok, Jackson 3 (`tools.jackson.*`)
- Spring Security 7: JWT Resource Server(HS256), OAuth2 Client(Google)
- PostgreSQL + pgvector, Flyway 마이그레이션
- Kafka(Spring Kafka): 도메인 이벤트를 커밋 후(AFTER_COMMIT) 발행, `report.generated` 소비(재시도·DLQ)
- SSE(`SseEmitter`) 리포트 알림, 이메일 알림(Spring Mail, 기본 꺼짐)

## 주요 명령어

```bash
./gradlew build          # 빌드 + 테스트
./gradlew test           # 테스트
./gradlew test --tests '*ClassName*'   # 단일 테스트
./gradlew bootRun --args='--spring.profiles.active=local'   # 로컬 실행 (아래 환경변수 필요)
```

- 테스트: Docker만 실행 중이면 된다. Testcontainers가 `pgvector/pgvector:pg17`·`apache/kafka:3.8.0` 컨테이너를 띄우고 Flyway 마이그레이션까지 적용한다.
  - 통합 테스트는 `@IntegrationTest`(`support` 패키지)를 붙인다. Testcontainers + MockMvc + `test` 프로필(`application-test.yml`)이 적용되고, 같은 설정의 테스트끼리 컨텍스트를 재사용한다.
  - 테스트 데이터는 공유 DB에 남으므로 아이디·이메일은 UUID로 매번 다르게 만든다.
  - 테스트에서는 주기 작업(`app.scheduling.enabled=false`)을 끈다. 하트비트·분석 타임아웃 로직은 서비스를 직접 호출해 테스트하고, 등록 여부는 `ApplicationContextRunner` 테스트로 확인한다.
  - Kafka 토픽은 테스트끼리 공유하므로 메시지 키(테스트가 만든 sessionId·userId)로 걸러서 본다. (`support/KafkaTestRecords`)
  - `@MockitoBean`·`@TestPropertySource`로 컨텍스트를 따로 띄우는 테스트는 `app.notification.consumer-group`을 다르게 준다. 같은 Consumer Group이면 컨텍스트끼리 파티션을 나눠 가져 다른 테스트가 메시지를 받지 못한다.
- 로컬 실행: `local` 프로필 + `localhost:5432` PostgreSQL, `localhost:9092` Kafka(`ai-interview-infra`의 docker compose) 필요. 접속 정보는 `application-local.yml`에만 있다.
  - 필수 환경변수: `DB_PASSWORD`, `JWT_SECRET`(32바이트 이상), `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`
  - `local` 외 프로필은 `OAUTH2_REDIRECT_URI`, `CORS_ALLOWED_ORIGINS`, `AI_WORKER_BASE_URL`, `KAFKA_BOOTSTRAP_SERVERS`도 필요하고, 로그가 JSON(설계 문서 4-2 형식)으로 출력된다.
  - 이메일 알림(선택): `APP_NOTIFICATION_EMAIL_ENABLED=true`와 `MAIL_HOST`, `MAIL_PORT`(기본 587), `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`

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

### 보안
- 비밀번호, API Key, Secret 등은 커밋하지 않는다. `${ENV_VAR}` 형태로 주입한다.
- `.env`, `application-secret*.yml` 등 민감 파일을 읽거나 커밋하지 않는다.

## Git 워크플로

Git 규칙은 아래 문서를 따른다. (규칙 원본은 Confluence, 레포 내 요약은 CONTRIBUTING.md — 이 파일에 중복 작성하지 않는다.)

@CONTRIBUTING.md

Claude Code 작업 시 추가 사항:

- 커밋은 `git commit -m`/`-F`로 작성하므로 `.gitmessage.txt` 템플릿이 적용되지 않는다. 위 Commit Convention의 body/footer 형식을 직접 따른다.
- `commit-msg` 훅에서 커밋이 거부되면 메시지를 고쳐 다시 커밋한다. `--no-verify`로 우회하지 않는다.
- `gh pr create`는 PR 템플릿을 자동 적용하지 않으므로 템플릿 항목을 직접 채운다. → `/pr` 스킬 사용
- 작업 사이클 스킬: `/start AIS-n`(이슈 시작·브랜치 생성) → `/commit`(커밋) → `/pr`(PR 생성) → `/finish`(병합 후 정리·Jira 완료)
- Java 파일을 수정하면 PostToolUse 훅이 해당 파일을 Spotless로 자동 포맷한다. 따로 포맷하지 않아도 되며, 훅이 포맷 실패를 보고하면 대부분 문법 오류이므로 해당 위치를 고친다.
- 훅이 파일을 다시 쓰므로, 같은 파일을 이어서 수정할 때는 최신 내용을 다시 읽고 수정한다.

## 이슈 관리

- Jira 프로젝트 / Confluence 스페이스: **AIS (AI 면접 시스템)** 만 참고한다.
