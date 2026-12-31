# CLAUDE.md

AI 면접 시스템의 면접 서비스(Spring Boot) 레포지토리. 로그인·회원은 `ai-interview-account`가 맡고, 이 레포에는 계정 코드와 테이블이 없다(AIS-101). 멀티레포 구성·의존 관계는 워크스페이스 `CLAUDE.md` 참고.

## 기술 스택

- Java 25, Spring Boot 4.2, Gradle 9 (Wrapper 사용)
- Spring Web MVC, Data JPA, Validation, Actuator, Lombok, Jackson 3 (`tools.jackson.*`)
- Spring Security 7: JWT Resource Server(RS256). 토큰은 계정 서비스가 발급하고, 공개키를 `${ACCOUNT_BASE_URL}/.well-known/jwks.json`에서 받아 확인한다
- PostgreSQL + pgvector, Flyway 마이그레이션
- Kafka(Spring Kafka): 옛 채점 흐름의 도메인 이벤트는 커밋 후(AFTER_COMMIT), 새 채점·리포트 요청과 리포트 알림은 아웃박스로 발행. AI Worker의 채점·리포트 결과를 받아 저장하고, 계정 서비스가 보내는 `user.withdrawn`을 소비해 탈퇴한 회원의 면접 기록을 지운다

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
  - 계정 서비스는 `support/AccountStub`(WireMock)이 대신한다. JWKS를 내려주고 `TestUsers.login()`이 토큰을 만든다. 서명 키는 테스트 JVM마다 새로 만들고 커밋하지 않는다.
  - 테스트 데이터는 공유 DB에 남으므로 회원 번호는 `TestUsers`로 매번 다르게 만든다.
  - 테스트에서는 주기 작업(`app.scheduling.enabled=false`)과 Kafka Consumer(`spring.kafka.listener.auto-startup=false`)를 끈다. Consumer까지 실제로 돌려야 하는 테스트만 `support` 패키지의 `@WithdrawalPipelineTest`(새 채점 흐름 끔)나 `@EventFlowPipelineTest`(켬)로 켠다(각각 별도 컨텍스트). 아웃박스는 테스트가 `EventOutbox.publishPending()`을 직접 불러 보낸다. 분석 타임아웃 로직은 서비스를 직접 호출해 테스트하고, 등록 여부는 `ApplicationContextRunner` 테스트로 확인한다.
  - Kafka 토픽은 테스트끼리 공유하므로 메시지 키(테스트가 만든 sessionId·userId)로 걸러서 본다. (`support/KafkaTestRecords`)

### CI (GitHub Actions)

- `.github/workflows/ci.yml`: `develop` 대상 PR과 `develop` push마다 JDK 25(temurin, Gradle 캐시)로 `./gradlew build`(spotlessCheck + 테스트)를 돌린다. Testcontainers는 러너의 Docker를 쓴다. 실패하면 `build/reports/tests`를 artifact `test-reports`로 올린다.
- 체크 이름은 `test`이고 `develop` 브랜치 보호의 필수 체크다. 실패하면 PR을 병합할 수 없다. 필수 체크이므로 워크플로에 `paths` 필터를 걸지 않는다(문서만 바뀐 PR에서 체크가 안 돌면 병합이 막힌다).
- job 이름을 바꾸면 브랜치 보호의 필수 체크 이름도 같이 바꾼다.
- `develop` push에서는 `test` 통과 뒤 `image` job이 `ghcr.io/dkfxnqlxmrkt/ai-interview-backend`에 같은 이미지를 `develop-<git sha>`·`develop` 태그로 올린다(PR에서는 건너뜀). 로컬 k3d 배포가 `develop` 태그의 digest를 추적한다.

## 로컬 실행

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

- `local` 프로필 + `localhost:5432` PostgreSQL, `localhost:9092` Kafka(`ai-interview-infra`의 docker compose) 필요. DB 주소는 `application.yml`이 `DB_HOST`(기본 `localhost`)·`DB_PORT`(기본 `5432`)·`DB_NAME`으로 만들고, Kafka 주소는 `application-local.yml`에 있다.
  - 포트는 8083이다(`local` 프로필). 계정 서비스가 8080을 쓴다. 토큰을 확인하려면 계정 서비스가 `ACCOUNT_BASE_URL`(기본 `http://localhost:8080`)에 떠 있어야 한다. 없어도 앱은 뜬다.
  - 비밀값은 `../ai-interview-infra/.env` 하나만 채우면 된다(키 목록은 infra `.env.example`, 필수: `DB_PASSWORD`). `local` 프로필만 `spring.config.import: optional:file:../ai-interview-infra/.env[.properties]`로 읽고, 파일이 없으면 무시한다.
  - DB 계정은 면접 전용이다. `INTERVIEW_DB_USER`(기본 `ai_interview_app`)·`INTERVIEW_DB_PASSWORD`(없으면 `DB_PASSWORD`)로 읽는다. `.env`의 `DB_USER`는 PostgreSQL 관리자라 쓰지 않는다. 이 계정은 면접 DB 테이블의 소유자여야 하고(Flyway), `vector` 확장은 관리자가 미리 만들어 둬야 한다.
  - 같은 키의 OS 환경변수가 있으면 환경변수가 `.env`보다 우선한다(Spring 외부 설정 우선순위: 환경변수 > config 파일·import). `.env`는 properties 형식으로 읽으므로 값을 따옴표로 감싸지 않는다.
  - `local` 외 프로필은 `ACCOUNT_BASE_URL`, `CORS_ALLOWED_ORIGINS`, `AI_WORKER_BASE_URL`, `KAFKA_BOOTSTRAP_SERVERS`도 필요하고, 로그가 JSON(설계 문서 4-2 형식)으로 출력된다.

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
  - `global/trace`: `X-Trace-Id` → MDC `traceId`, `global/security`: Security·CORS 설정, 계정 서비스 공개키로 토큰 확인(`JwtDecoderConfig`. 5분마다 새로 받고, 받지 못할 때만 마지막 키를 1시간까지 더 쓴다. `app.account.*`)
  - `global/kafka`: 토픽 선언(`KafkaTopics`), 공통 본문·헤더를 붙여 발행하는 `KafkaEventPublisher`, 브로커 확인까지 기다리는 `KafkaAckSender`, 업무 트랜잭션과 함께 저장해 1초마다 보내는 `EventOutbox`(`event_outbox` 테이블). 토픽 16개(원본 7 + `.dlq` 8 + `user.withdrawn.retry`)를 이 레포가 선언한다. `user.withdrawn`은 계정 서비스가 선언한다
  - `global/config`: 스케줄링(`app.scheduling.enabled`)

## 개발 규칙

### DB / JPA
- 스키마 변경은 반드시 새 Flyway 마이그레이션 파일로 추가한다. 이미 적용된 `V*.sql`은 수정하지 않는다.
- `ddl-auto: validate`이므로 엔티티와 마이그레이션 스키마가 일치해야 한다.
- `open-in-view: false` — 지연 로딩은 트랜잭션(서비스 계층) 안에서 처리한다.

### Kafka
- 새 채점 흐름(설계 문서 3-3의 7장)은 `app.interview.event-flow-enabled`(환경변수 `INTERVIEW_EVENT_FLOW_ENABLED`, 기본 `false`)로 켠다. 켜면 `answer.submitted`·`interview.completed` 대신 `scoring.requested`·`report.requested`를 보낸다. 결과 Consumer와 아웃박스 발행은 끈 상태에서도 돈다.
- `scoring.requested`·`report.requested`·`report.generated`는 `EventOutbox.save`로 업무 트랜잭션 안에서 저장한다. 세션 행을 잠근 트랜잭션에서만 저장해야 탈퇴 처리가 남은 행까지 지운다. 같은 메시지가 두 번 나갈 수 있다(`eventId`·본문은 같다).
- `answer.submitted`·`interview.completed` 발행은 도메인 이벤트(`publishEvent`) → `@TransactionalEventListener(AFTER_COMMIT)` → `KafkaEventPublisher` 순서로 한다. 도메인 이벤트는 `@Transactional` 메서드 안에서 발행해야 리스너가 실행된다.
- `KafkaTemplate.send().get()`으로 기다리지 않고, 발행 실패는 예외 대신 `ERROR` 로그로만 남긴다. (커밋 후 예외를 던지면 API가 500으로 응답한다)
- 메시지 형식(본문·헤더·키)은 설계 문서 3-3 2장을 따른다.
- `user.withdrawn`은 계정 서비스가 선언·발행한다. 토픽이 아직 없어도 앱은 뜨고, 생기면 처음부터 읽는다. 처리에 실패한 메시지를 같은 파티션 번호로 옮기므로 파티션 수(3)가 계정 서비스와 같아야 한다.
- Consumer는 `interview` 패키지에 둘이다. 오류 처리가 서로 달라 컨테이너 팩토리를 나눈다. `CommonErrorHandler` 빈은 탈퇴 전용 하나만 둔다(둘이면 Boot가 어느 것도 적용하지 않는다).
  - `UserWithdrawnConsumer`(그룹 `interview-withdrawal`, `interview-withdrawal-retry`): 실패하면 `user.withdrawn.retry` → `user.withdrawn.dlq`로 옮긴다. DLQ 수동 처리는 `docs/withdrawal-dlq.md`.
  - `AnalysisResultConsumer`(그룹 `interview-scoring-result`, `interview-report-result`): 형식 오류는 바로, 그 밖의 오류는 1·2·4초 뒤 재시도하고, 기다리면 풀리는 DB 오류는 10분(`app.interview.result-retry`)까지 재시도한 뒤 `<원본>.dlq`로 옮긴다. 결과는 여러 번 처리해도 같으므로 원인을 고친 뒤 DLQ의 메시지를 원래 토픽에 그대로 다시 넣으면 된다.
- 회원 정보는 이 DB에 없다. `interview_sessions.user_idx`는 토큰의 `sub`(회원 번호)이고 외래 키가 없다. 면접 시작은 `withdrawn_users`로 탈퇴한 회원을 막는다(`404 USER_NOT_FOUND`). 계정 서비스에 회원을 물어보지 않는다.
- DB의 `processed_events` 테이블은 AI Worker가 멱등성 기록에 쓰므로 지우지 않는다.

### 레포 간 계약
- `src/test/resources/contracts/`(JSON Schema + 예시, 구조는 그 폴더 `README.md`)가 backend·account·worker·notification·frontend 계약의 기계 검증용 원본이다. account·worker·notification·frontend CI가 `develop`에서 이 폴더를 받아 검증한다.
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
- scope: 기능 패키지명(`interview`, `aiworker`) 또는 영역(`db`, `kafka`, `claude`, `config`)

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

`graphify-out/`에 코드 지식 그래프(AST)가 있다. 함수·메서드의 **호출부를 찾을 때** 쓴다. 그 밖의 탐색은 grep·파일 읽기를 그대로 쓴다.

- `graphify callers NAME`: 호출부를 `file:line`으로 보여 준다. 그래프에 없는 호출도 `rg`로 교차 확인해 `graph-miss`로 함께 보여 준다. `ambiguous`가 나오면 `Class.method`나 `FILE:NAME`으로 다시 조회한다.
- 아래 경우에는 결과가 빠질 수 있으니 grep으로 다시 확인한다.
  - 출력에 `rg cross-check skipped`가 있다(`ripgrep`이 설치되지 않음).
  - React 컴포넌트다. JSX 사용처(`<Name`)는 `rg agrees`가 나와도 빠진다.
- 조회하기 전에 그래프가 없거나(새 worktree 등) 코드가 바뀌었으면 `graphify update .`를 실행한다(AST만, API 비용 없음). 코드를 고칠 때마다 돌리지 않는다.
- `graphify-out/`은 커밋하지 않는다(`.gitignore`).
