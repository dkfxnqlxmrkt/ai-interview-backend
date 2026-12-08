# CLAUDE.md

AI 면접 시스템의 Spring Boot 백엔드 레포지토리. (멀티레포 구성: AI Worker(FastAPI), React 프론트엔드는 별도 레포)

## 기술 스택

- Java 25, Spring Boot 4.2, Gradle 9 (Wrapper 사용)
- Spring Web MVC, Data JPA, Validation, Actuator, Lombok
- PostgreSQL + pgvector, Flyway 마이그레이션
- 예정: Kafka(이벤트 파이프라인), Spring Security(JWT, Google OAuth 2.0), SSE 알림

## 주요 명령어

```bash
./gradlew build          # 빌드 + 테스트
./gradlew test           # 테스트
./gradlew test --tests '*ClassName*'   # 단일 테스트
./gradlew bootRun --args='--spring.profiles.active=local'   # 로컬 실행 (DB_PASSWORD 환경변수 필요)
```

로컬 실행·`@SpringBootTest`는 `localhost:5432`의 PostgreSQL(`ai_interview` DB)이 필요하다.

## 프로젝트 구조

- 기본 패키지: `com.aiinterview.aiinterviewbackend`
- 설정: `src/main/resources/application.yml`, `application-local.yml`
- DB 마이그레이션: `src/main/resources/db/migration/V{n}__{설명}.sql`

## 개발 규칙

### DB / JPA
- 스키마 변경은 반드시 새 Flyway 마이그레이션 파일로 추가한다. 이미 적용된 `V*.sql`은 수정하지 않는다.
- `ddl-auto: validate`이므로 엔티티와 마이그레이션 스키마가 일치해야 한다.
- `open-in-view: false` — 지연 로딩은 트랜잭션(서비스 계층) 안에서 처리한다.

### 보안
- 비밀번호, API Key, Secret 등은 커밋하지 않는다. `${ENV_VAR}` 형태로 주입한다.
- `.env`, `application-secret*.yml` 등 민감 파일을 읽거나 커밋하지 않는다.

## Git 워크플로

상세 규칙: Confluence AIS 스페이스 "Git 형상관리 및 협업 규칙" (`CONTRIBUTING.md` 참고)

- 브랜치: `develop`에서 분기 → `feature/*`, `fix/*`, `chore/*` (영문 소문자, 하이픈 구분). `hotfix/*`만 `main`에서 분기.
- PR 대상: `develop` (Squash Merge 권장). `develop` → `main`은 Merge Commit.
- 커밋: Conventional Commits — `<type>(<scope>): <subject>`, 제목은 한국어 명령형(`추가`, `수정`, `삭제`).
  - 허용 type: `feat, fix, refactor, docs, test, chore, build, ci, perf, style, revert`
  - scope는 영문 소문자. `.githooks/commit-msg`가 형식을 검사한다 (`git config core.hooksPath .githooks`).
- 하나의 커밋에는 하나의 논리적 변경만 담는다.
- PR 본문은 `.github/pull_request_template.md` 형식을 따르고, 관련 Jira 이슈(`AIS-n`)를 연결한다.

## 이슈 관리

- Jira 프로젝트 / Confluence 스페이스: **AIS (AI 면접 시스템)** 만 참고한다.
